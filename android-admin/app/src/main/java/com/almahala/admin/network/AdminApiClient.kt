package com.almahala.admin.network

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import com.almahala.admin.model.AdminBroadcast
import com.almahala.admin.model.AdminCallActivity
import com.almahala.admin.model.AdminCallRecordItem
import com.almahala.admin.model.AdminCategorizedContent
import com.almahala.admin.model.AdminMediaContentItem
import com.almahala.admin.model.AdminMessageItem
import com.almahala.admin.model.AdminRoomPermissions
import com.almahala.admin.model.AdminStats
import com.almahala.admin.model.AdminUser
import com.almahala.admin.model.AdminPs1GameItem
import com.almahala.admin.model.AdminR2StorageStats
import com.almahala.admin.model.AppUpdateRelease
import com.almahala.admin.model.LiveRoomItem
import com.almahala.admin.model.R2MediaFile
import com.almahala.admin.model.AdminAgoraConfig
import com.almahala.admin.model.AdminBrowserProxyItem
import com.almahala.admin.model.AdminZegoConfig
import com.almahala.admin.model.ZegoDiagnosticEntry
import com.almahala.admin.model.ZegoDiagnosticsBundle
import com.almahala.admin.model.ZegoDiagnosticsSummary
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.ConnectionPool
import java.io.FileInputStream
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

object AdminApiClient {

    data class AdminM3uPlaylist(
        val id: String,
        val name: String,
        val url: String,
        val content: String,
        val channelCount: Int,
        val updatedAt: Long
    ) {
        val roomCategory: String
            get() = id.substringBefore('_').lowercase().ifBlank { "private" }
    }

    const val ALLOWED_MANAGER_EMAIL = "ahmed1986y5@gmail.com"
    private const val PREFS_NAME = "almahala_admin_prefs"
    private const val KEY_AUTH_TOKEN = "admin_auth_token"
    private const val KEY_BASE_URL = "admin_base_url"
    private const val KEY_USER_JSON = "admin_user_json"
    private const val KEY_CACHED_USERS_JSON = "admin_cached_users_json"

    const val DEFAULT_BASE_URL = "https://ooki-game.ahmed1986y5.workers.dev"
    const val FALLBACK_BASE_URL = "https://ooki-game.ahmed1986y5.workers.dev"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val jsonMediaType = "application/json; charset=utf-8".toMediaTypeOrNull()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private val apkUploadClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(10, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .build()

    // High-throughput parallel client for large game multipart uploads (3x10MB concurrent chunks)
    private val fastMultipartUploadClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.MINUTES)
        .writeTimeout(12, TimeUnit.MINUTES)
        .callTimeout(15, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .build()

    private fun getPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBaseUrl(context: Context): String {
        val saved = getPrefs(context).getString(KEY_BASE_URL, DEFAULT_BASE_URL)?.trim()?.trimEnd('/') ?: DEFAULT_BASE_URL
        if (saved.isBlank() ||
            saved.contains("al-mahalla.ahmed1986y.com", ignoreCase = true) ||
            saved.contains("api.ahmed1986y.com", ignoreCase = true) ||
            saved.contains("al-mahalla.ahmed1986y5.workers.dev", ignoreCase = true)
        ) {
            setBaseUrl(context, DEFAULT_BASE_URL)
            return DEFAULT_BASE_URL
        }
        return saved
    }

    fun setBaseUrl(context: Context, url: String) {
        getPrefs(context).edit().putString(KEY_BASE_URL, url.trimEnd('/')).apply()
    }

    fun getAuthToken(context: Context): String? =
        getPrefs(context).getString(KEY_AUTH_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun saveSession(context: Context, token: String, user: AdminUser) {
        val obj = JSONObject().apply {
            put("id", user.id)
            put("username", user.username)
            put("display_name", user.displayName)
            put("email", user.email)
            put("phone", user.phone)
            put("avatar_url", user.avatarUrl)
            put("status", user.status)
            put("role", user.role)
            put("is_banned", if (user.isBanned) 1 else 0)
            put("ban_reason", user.banReason)
            put("auth_provider", user.authProvider)
            put("email_verified", user.emailVerified)
            put("created_at", user.createdAt)
            put("last_seen", user.lastSeen)
            put("room_permissions", JSONObject().apply {
                put("youtube", user.roomPermissions.youtube)
                put("movies", user.roomPermissions.movies)
                put("tv", user.roomPermissions.tv)
                put("m3u", user.roomPermissions.m3u)
            })
        }
        getPrefs(context).edit()
            .putString(KEY_AUTH_TOKEN, token)
            .putString(KEY_USER_JSON, obj.toString())
            .apply()
    }

    fun getCachedAdminUser(context: Context): AdminUser? {
        val raw = getPrefs(context).getString(KEY_USER_JSON, null) ?: return null
        return try {
            val u = parseUser(JSONObject(raw))
            if (u.email.equals(ALLOWED_MANAGER_EMAIL, ignoreCase = true)) u else null
        } catch (_: Exception) {
            null
        }
    }

    private fun userToJson(user: AdminUser): JSONObject = JSONObject().apply {
        put("id", user.id)
        put("username", user.username)
        put("display_name", user.displayName)
        put("email", user.email)
        put("phone", user.phone)
        put("avatar_url", user.avatarUrl)
        put("status", user.status)
        put("role", user.role)
        put("is_banned", if (user.isBanned) 1 else 0)
        put("ban_reason", user.banReason)
        put("auth_provider", user.authProvider)
        put("email_verified", user.emailVerified)
        put("created_at", user.createdAt)
        put("last_seen", user.lastSeen)
        put("hidden_from_search", if (user.hiddenFromSearch) 1 else 0)
        put("room_permissions", JSONObject().apply {
            put("youtube", user.roomPermissions.youtube)
            put("movies", user.roomPermissions.movies)
            put("tv", user.roomPermissions.tv)
            put("m3u", user.roomPermissions.m3u)
        })
    }

    fun saveCachedUsers(context: Context, users: List<AdminUser>) {
        if (users.isEmpty()) return
        try {
            val arr = JSONArray()
            users.forEach { arr.put(userToJson(it)) }
            getPrefs(context).edit().putString(KEY_CACHED_USERS_JSON, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    fun getCachedUsers(context: Context): List<AdminUser> {
        val raw = getPrefs(context).getString(KEY_CACHED_USERS_JSON, null) ?: return emptyList()
        return try {
            parseDedupedUsers(JSONArray(raw))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun logout(context: Context) {
        getPrefs(context).edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_USER_JSON)
            .apply()
    }

    fun getGoogleOAuthStartUrl(context: Context): String =
        "${getBaseUrl(context)}/auth/google/start?platform=android&app=admin"

    fun completeOAuthTokenLogin(
        context: Context,
        token: String,
        callback: (Boolean, String?, AdminUser?) -> Unit
    ) {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            mainHandler.post { callback(false, "رمز التحقق غير موجود", null) }
            return
        }

        executeWithFallback(
            context = context,
            path = "/auth/me",
            method = "GET",
            tokenOverride = cleanToken
        ) { ok, respStr, err ->
            if (!ok) {
                callback(false, err ?: "تعذر التحقق من حساب Google", null)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(respStr)
                val userObj = json.optJSONObject("user")
                if (userObj == null) {
                    callback(false, "لم يتم العثور على بيانات الحساب", null)
                    return@executeWithFallback
                }
                val user = parseUser(userObj)
                if (!user.email.equals(ALLOWED_MANAGER_EMAIL, ignoreCase = true)) {
                    logout(context)
                    callback(
                        false,
                        "مرفوض: هذا التطبيق مخصص لحساب المدير $ALLOWED_MANAGER_EMAIL فقط",
                        null
                    )
                    return@executeWithFallback
                }
                saveSession(context, cleanToken, user)
                callback(true, null, user)
            } catch (_: Exception) {
                callback(false, "خطأ في قراءة استجابة السيرفر", null)
            }
        }
    }

    fun verifyStoredSession(context: Context, callback: (Boolean, AdminUser?) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, null) }
            return
        }
        val cachedSelf = getCachedAdminUser(context)
        completeOAuthTokenLogin(context, token) { ok, err, user ->
            if (ok && user != null) {
                callback(true, user)
            } else {
                val errStr = err.orEmpty()
                val explicitAuthRejected =
                    errStr.contains("(401)") ||
                    errStr.contains("(403)") ||
                    errStr.contains("مرفوض:") ||
                    errStr.contains("Unauthorized", ignoreCase = true) ||
                    errStr.contains("غير مصرح")
                if (explicitAuthRejected) {
                    logout(context)
                    callback(false, null)
                } else if (cachedSelf != null) {
                    // Transient network/server glitch: preserve session & cached directory instead of logging out
                    callback(true, cachedSelf)
                } else {
                    callback(false, null)
                }
            }
        }
    }

    fun fetchStats(
        context: Context,
        callback: (Boolean, AdminStats?, List<AdminUser>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/stats", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, null, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(body)
                val s = json.optJSONObject("stats") ?: JSONObject()
                val stats = AdminStats(
                    usersTotal = s.optInt("users_total", 0),
                    usersOnline = s.optInt("users_online", 0),
                    usersBanned = s.optInt("users_banned", 0),
                    usersAdmins = s.optInt("users_admins", 0),
                    usersModerators = s.optInt("users_moderators", 0),
                    usersMembers = s.optInt("users_members", 0),
                    totalMessages = s.optInt("total_messages", 0),
                    totalConversations = s.optInt("total_conversations", 0),
                    totalFriendships = s.optInt("total_friendships", 0),
                    activeCalls = s.optInt("active_calls", 0),
                    totalTvChannels = s.optInt("total_tv_channels", 0),
                    totalBroadcasts = s.optInt("total_broadcasts", 0),
                    activeRoomsTotal = s.optInt("active_rooms_total", 0),
                    activeYtRooms = s.optInt("active_yt_rooms", 0),
                    activeMovieRooms = s.optInt("active_movie_rooms", 0),
                    activeTvRooms = s.optInt("active_tv_rooms", 0),
                    totalRoomViewers = s.optInt("total_room_viewers", 0),
                    r2TotalFiles = s.optInt("r2_total_files", 0),
                    r2TotalBytes = s.optLong("r2_total_bytes", 0L),
                    r2AvatarsCount = s.optInt("r2_avatars_count", 0),
                    r2AvatarsBytes = s.optLong("r2_avatars_bytes", 0L),
                    r2ChatMediaCount = s.optInt("r2_chat_media_count", 0),
                    r2ChatMediaBytes = s.optLong("r2_chat_media_bytes", 0L),
                    r2OtherCount = s.optInt("r2_other_count", 0),
                    r2OtherBytes = s.optLong("r2_other_bytes", 0L),
                    d1Healthy = s.optBoolean("d1_healthy", true),
                    d1Error = s.optString("d1_error", ""),
                    d1Source = s.optString("d1_source", "d1"),
                    r2Healthy = s.optBoolean("r2_healthy", true),
                    kvHealthy = s.optBoolean("kv_healthy", true),
                    serverTime = s.optLong("server_time", System.currentTimeMillis())
                )
                val recentArr = json.optJSONArray("recent_users") ?: JSONArray()
                val recent = mutableListOf<AdminUser>()
                for (i in 0 until recentArr.length()) {
                    recent.add(parseUser(recentArr.getJSONObject(i)))
                }
                callback(true, stats, recent, null)
            } catch (_: Exception) {
                callback(false, null, emptyList(), "تعذر تحليل الإحصائيات")
            }
        }
    }

    fun fetchUsers(
        context: Context,
        callback: (Boolean, List<AdminUser>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/users", "GET") { ok, body, err ->
            val cached = getCachedUsers(context)
            if (!ok) {
                if (cached.isNotEmpty()) {
                    callback(true, cached, null)
                } else {
                    callback(false, emptyList(), err)
                }
                return@executeWithFallback
            }
            try {
                val json = JSONObject(body)
                val d1Healthy = json.optBoolean("d1_healthy", true)
                val arr = json.optJSONArray("users") ?: JSONArray()
                val list = parseDedupedUsers(arr)
                val canSave = list.isNotEmpty() && (
                    list.size >= cached.size ||
                    (d1Healthy && list.size > 1) ||
                    cached.size <= 1
                )
                if (canSave) {
                    saveCachedUsers(context, list)
                    callback(true, list, null)
                } else if (cached.isNotEmpty()) {
                    val merged = (list + cached).distinctBy { it.id.ifBlank { it.email.ifBlank { it.username } }.lowercase() }
                    saveCachedUsers(context, merged)
                    callback(true, merged, null)
                } else if (!d1Healthy && list.isEmpty()) {
                    callback(false, emptyList(), "قاعدة البيانات مشغولة مؤقتاً")
                } else {
                    callback(true, list, null)
                }
            } catch (_: Exception) {
                if (cached.isNotEmpty()) {
                    callback(true, cached, null)
                } else {
                    callback(false, emptyList(), "تعذر قراءة قائمة الحسابات")
                }
            }
        }
    }

    fun forceSyncUsers(
        context: Context,
        callback: (Boolean, List<AdminUser>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/sync", "POST", "{}") { ok, body, _ ->
            if (!ok) {
                fetchUsers(context, callback)
                return@executeWithFallback
            }
            val cached = getCachedUsers(context)
            try {
                val json = JSONObject(body)
                val d1Healthy = json.optBoolean("d1_healthy", true)
                val arr = json.optJSONArray("users") ?: JSONArray()
                val list = parseDedupedUsers(arr)
                val canSave = list.isNotEmpty() && (
                    list.size >= cached.size ||
                    (d1Healthy && list.size > 1) ||
                    cached.size <= 1
                )
                if (canSave) {
                    saveCachedUsers(context, list)
                    callback(true, list, null)
                } else if (cached.isNotEmpty()) {
                    val merged = (list + cached).distinctBy { it.id.ifBlank { it.email.ifBlank { it.username } }.lowercase() }
                    saveCachedUsers(context, merged)
                    callback(true, merged, null)
                } else {
                    callback(true, list, null)
                }
            } catch (_: Exception) {
                fetchUsers(context, callback)
            }
        }
    }

    private fun parseDedupedUsers(arr: JSONArray): List<AdminUser> {
        val seen = LinkedHashMap<String, AdminUser>()
        for (i in 0 until arr.length()) {
            val u = parseUser(arr.getJSONObject(i))
            val key = u.id.ifBlank { u.email.ifBlank { u.username } }.lowercase()
            if (key.isNotBlank() && !seen.containsKey(key)) {
                seen[key] = u
            }
        }
        return seen.values.toList()
    }

    fun createUser(
        context: Context,
        username: String,
        displayName: String,
        password: String,
        email: String,
        phone: String,
        role: String,
        roomPermissions: AdminRoomPermissions? = null,
        callback: (Boolean, AdminUser?, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("username", username.trim())
            put("display_name", displayName.trim().ifBlank { username.trim() })
            put("password", password.trim())
            if (email.isNotBlank()) put("email", email.trim())
            if (phone.isNotBlank()) put("phone", phone.trim())
            put("role", role)
            if (roomPermissions != null) {
                put("room_permissions", JSONObject().apply {
                    put("youtube", roomPermissions.youtube)
                    put("movies", roomPermissions.movies)
                    put("tv", roomPermissions.tv)
                    put("m3u", roomPermissions.m3u)
                })
            }
        }
        executeWithFallback(context, "/api/admin/users", "POST", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, null, err ?: "فشل إنشاء الحساب")
                return@executeWithFallback
            }
            try {
                val json = JSONObject(resp)
                val uObj = json.optJSONObject("user")
                callback(true, if (uObj != null) parseUser(uObj) else null, null)
            } catch (_: Exception) {
                callback(true, null, null)
            }
        }
    }

    fun updateUser(
        context: Context,
        targetIdOrUsername: String,
        displayName: String?,
        email: String?,
        phone: String?,
        newPassword: String?,
        role: String?,
        isBanned: Boolean?,
        banReason: String?,
        hiddenFromSearch: Boolean? = null,
        roomPermissions: AdminRoomPermissions? = null,
        callback: (Boolean, String?) -> Unit
    ) {
        updateUserWithResult(
            context = context,
            targetIdOrUsername = targetIdOrUsername,
            displayName = displayName,
            email = email,
            phone = phone,
            newPassword = newPassword,
            role = role,
            isBanned = isBanned,
            banReason = banReason,
            hiddenFromSearch = hiddenFromSearch,
            roomPermissions = roomPermissions
        ) { ok, _, err ->
            callback(ok, err)
        }
    }

    fun updateUserWithResult(
        context: Context,
        targetIdOrUsername: String,
        displayName: String?,
        email: String?,
        phone: String?,
        newPassword: String?,
        role: String?,
        isBanned: Boolean?,
        banReason: String?,
        hiddenFromSearch: Boolean? = null,
        roomPermissions: AdminRoomPermissions? = null,
        callback: (Boolean, AdminUser?, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            if (displayName != null) put("display_name", displayName.trim())
            if (email != null) put("email", email.trim())
            if (phone != null) put("phone", phone.trim())
            if (!newPassword.isNullOrBlank()) put("password", newPassword.trim())
            if (role != null) put("role", role)
            if (isBanned != null) {
                put("is_banned", if (isBanned) 1 else 0)
                if (isBanned) put("ban_reason", banReason?.trim().orEmpty())
            }
            if (hiddenFromSearch != null) {
                put("hidden_from_search", if (hiddenFromSearch) 1 else 0)
            }
            if (roomPermissions != null) {
                put("room_permissions", JSONObject().apply {
                    put("youtube", roomPermissions.youtube)
                    put("movies", roomPermissions.movies)
                    put("tv", roomPermissions.tv)
                    put("m3u", roomPermissions.m3u)
                })
            }
        }
        val encoded = URLEncoder.encode(targetIdOrUsername, "UTF-8")
        executeWithFallback(context, "/api/admin/users/$encoded", "PUT", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, null, err ?: "تعذر حفظ التعديلات على السيرفر")
                return@executeWithFallback
            }
            try {
                val json = JSONObject(resp)
                val successFlag = json.optBoolean("success", false)
                val uObj = json.optJSONObject("user")
                if (!successFlag || uObj == null) {
                    val serverErr = json.optString("error", "").ifBlank { err ?: "لم يؤكد السيرفر حفظ التعديلات" }
                    callback(false, null, serverErr)
                    return@executeWithFallback
                }
                callback(true, parseUser(uObj), null)
            } catch (_: Exception) {
                callback(false, null, "استجابة غير صالحة من السيرفر أثناء الحفظ")
            }
        }
    }

    fun banUser(
        context: Context,
        targetIdOrUsername: String,
        reason: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(targetIdOrUsername, "UTF-8")
        val body = JSONObject().apply {
            put("reason", reason.ifBlank { "تم حظر الحساب من قبل الإدارة" })
        }
        executeWithFallback(context, "/api/admin/users/$encoded/ban", "POST", body.toString()) { ok, _, err ->
            callback(ok, err)
        }
    }

    fun unbanUser(
        context: Context,
        targetIdOrUsername: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(targetIdOrUsername, "UTF-8")
        executeWithFallback(context, "/api/admin/users/$encoded/unban", "POST", "{}") { ok, _, err ->
            callback(ok, err)
        }
    }

    fun deleteUser(
        context: Context,
        targetIdOrUsername: String,
        username: String = "",
        email: String = "",
        callback: (Boolean, String?) -> Unit
    ) {
        val cleanTarget = targetIdOrUsername.trim().ifBlank { username.trim() }.ifBlank { email.trim() }
        val encoded = URLEncoder.encode(cleanTarget, "UTF-8")
        executeWithFallback(context, "/api/admin/users/$encoded", "DELETE") { ok, _, err ->
            if (ok) {
                callback(true, null)
            } else {
                val body = JSONObject().apply {
                    put("target", cleanTarget)
                    if (username.isNotBlank()) put("username", username.trim())
                    if (email.isNotBlank()) put("email", email.trim())
                }
                executeWithFallback(context, "/api/admin/users/delete", "POST", body.toString()) { pOk, _, pErr ->
                    callback(pOk, pErr ?: err)
                }
            }
        }
    }

    fun fetchBroadcasts(
        context: Context,
        callback: (Boolean, List<AdminBroadcast>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/broadcasts", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("broadcasts") ?: JSONArray()
                val list = mutableListOf<AdminBroadcast>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        AdminBroadcast(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            content = o.optString("content"),
                            author = o.optString("author", "الإدارة العليا"),
                            priority = o.optString("priority", "high"),
                            targetType = o.optString("target_type", "all"),
                            createdAt = o.optLong("created_at", System.currentTimeMillis())
                        )
                    )
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر قراءة الإشعارات")
            }
        }
    }

    fun sendBroadcast(
        context: Context,
        title: String,
        content: String,
        priority: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("title", title.trim())
            put("content", content.trim())
            put("priority", priority)
            put("author", "المحله ادمن")
            put("created_at", System.currentTimeMillis())
        }
        executeWithFallback(context, "/api/admin/broadcast", "POST", body.toString()) { ok, _, err ->
            callback(ok, err)
        }
    }

    fun deleteBroadcast(
        context: Context,
        id: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(id, "UTF-8")
        executeWithFallback(context, "/api/admin/broadcasts/$encoded", "DELETE") { ok, _, err ->
            callback(ok, err)
        }
    }

    data class PickedApkDetails(
        val fileName: String,
        val fileSize: Long,
        val isValidZip: Boolean,
        val packageName: String = "",
        val versionCode: Long = 0L,
        val versionName: String = ""
    )

    fun inspectPickedApkDetails(context: Context, uri: Uri): PickedApkDetails {
        val (name, size, isValidZip) = inspectPickedApk(context, uri)
        if (!isValidZip) return PickedApkDetails(name, size, false)

        var detectedPkg = ""
        var detectedCode = 0L
        var detectedName = ""
        val tempFile = File(context.cacheDir, "inspect_apk_${System.currentTimeMillis()}.apk")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r == -1) break
                        output.write(buf, 0, r)
                    }
                    output.flush()
                }
            }
            val actualSize = if (size > 0L) size else tempFile.length()
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    tempFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(tempFile.absolutePath, 0)
            }
            if (pkgInfo != null) {
                detectedPkg = pkgInfo.packageName.orEmpty()
                detectedName = pkgInfo.versionName.orEmpty()
                detectedCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }
            }
            return PickedApkDetails(
                fileName = name,
                fileSize = actualSize,
                isValidZip = true,
                packageName = detectedPkg,
                versionCode = detectedCode,
                versionName = detectedName
            )
        } catch (_: Exception) {
            return PickedApkDetails(name, size, true)
        } finally {
            try { tempFile.delete() } catch (_: Exception) {}
        }
    }

    fun inspectPickedApk(context: Context, uri: Uri): Triple<String, Long, Boolean> {
        var name = "almahala-update.apk"
        var size = -1L
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        val n = cursor.getString(nameIdx)
                        if (!n.isNullOrBlank()) name = n
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {}
        if (size <= 0L) {
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            } catch (_: Exception) {}
        }
        var isApkZipHeader = false
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val hdr = ByteArray(2)
                if (input.read(hdr) == 2 && hdr[0] == 0x50.toByte() && hdr[1] == 0x4B.toByte()) {
                    isApkZipHeader = true
                }
            }
        } catch (_: Exception) {}
        return Triple(name, size, isApkZipHeader)
    }

    fun fetchAppUpdates(
        context: Context,
        callback: (Boolean, List<AppUpdateRelease>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/app-update/list", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("updates") ?: JSONArray()
                val list = mutableListOf<AppUpdateRelease>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(parseAppUpdateRelease(context, o))
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر قراءة سجل التحديثات")
            }
        }
    }

    fun deleteAppUpdate(
        context: Context,
        id: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(id, "UTF-8")
        executeWithFallback(context, "/api/admin/app-update/$encoded", "DELETE") { ok, _, err ->
            callback(ok, err)
        }
    }

    fun uploadAndPublishAppUpdate(
        context: Context,
        apkUri: Uri,
        fileName: String,
        fileSize: Long,
        versionCode: Int,
        versionName: String,
        releaseNotes: String,
        onProgress: (Int, Long, Long) -> Unit,
        callback: (Boolean, AppUpdateRelease?, String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, null, "جلسة الإدارة غير صالحة") }
            return
        }
        thread(name = "AdminApkUpload") {
            val appCtx = context.applicationContext
            val primaryBase = getBaseUrl(appCtx)
            val candidateBases = listOf(primaryBase, DEFAULT_BASE_URL).distinct()
            try {
                val (_, detectedSize, validZip) = inspectPickedApk(appCtx, apkUri)
                if (!validZip) {
                    mainHandler.post { callback(false, null, "الملف المختار ليس ملف APK صالحاً") }
                    return@thread
                }
                val totalSize = if (fileSize > 0L) fileSize else detectedSize.coerceAtLeast(0L)

                var lastErr: String? = null
                for (baseUrl in candidateBases) {
                    try {
                        if (totalSize > 45L * 1024L * 1024L) {
                            val mpResult = uploadLargeApkMultipartSync(
                                context = appCtx,
                                baseUrl = baseUrl,
                                token = token,
                                apkUri = apkUri,
                                fileName = fileName,
                                totalSize = totalSize,
                                versionCode = versionCode,
                                versionName = versionName,
                                releaseNotes = releaseNotes,
                                onProgress = onProgress
                            )
                            if (mpResult.first != null) {
                                setBaseUrl(appCtx, baseUrl)
                                mainHandler.post {
                                    onProgress(100, totalSize, totalSize)
                                    callback(true, mpResult.first, null)
                                }
                                return@thread
                            } else {
                                lastErr = mpResult.second
                                if (!mpResult.third) break
                                continue
                            }
                        }

                        val streamBody = object : RequestBody() {
                            override fun contentType(): MediaType? =
                                "application/vnd.android.package-archive".toMediaTypeOrNull()

                            override fun contentLength(): Long = if (totalSize > 0L) totalSize else -1L

                            override fun writeTo(sink: BufferedSink) {
                                val input = appCtx.contentResolver.openInputStream(apkUri)
                                    ?: throw IOException("تعذر فتح ملف التحديث")
                                input.use { stream ->
                                    val buf = ByteArray(64 * 1024)
                                    var sent = 0L
                                    var lastUiAt = 0L
                                    while (true) {
                                        val read = stream.read(buf)
                                        if (read == -1) break
                                        sink.write(buf, 0, read)
                                        sent += read
                                        val now = System.currentTimeMillis()
                                        if (now - lastUiAt >= 120L || (totalSize > 0L && sent >= totalSize)) {
                                            lastUiAt = now
                                            val pct = if (totalSize > 0L) ((sent * 100L) / totalSize).toInt().coerceIn(0, 99) else 0
                                            mainHandler.post { onProgress(pct, sent, totalSize) }
                                        }
                                    }
                                }
                            }
                        }

                        val req = Request.Builder()
                            .url("$baseUrl/api/admin/app-update/upload")
                            .addHeader("Authorization", "Bearer $token")
                            .addHeader("X-Admin-App", "true")
                            .addHeader("X-Version-Code", versionCode.toString())
                            .addHeader("X-Version-Name", URLEncoder.encode(versionName.trim(), "UTF-8"))
                            .addHeader("X-Release-Notes", URLEncoder.encode(releaseNotes.trim(), "UTF-8"))
                            .addHeader("X-File-Name", URLEncoder.encode(fileName.trim(), "UTF-8"))
                            .post(streamBody)
                            .build()

                        apkUploadClient.newCall(req).execute().use { resp ->
                            val raw = resp.body?.string() ?: "{}"
                            if (resp.isSuccessful) {
                                val json = JSONObject(raw)
                                val upd = json.optJSONObject("update")?.let { parseAppUpdateRelease(appCtx, it) }
                                setBaseUrl(appCtx, baseUrl)
                                mainHandler.post {
                                    onProgress(100, totalSize, totalSize)
                                    callback(true, upd, null)
                                }
                                return@thread
                            } else {
                                val msg = try {
                                    JSONObject(raw).optString("error", "").ifBlank { "فشل رفع التحديث (${resp.code})" }
                                } catch (_: Exception) {
                                    "فشل رفع التحديث (${resp.code})"
                                }
                                lastErr = msg
                                if (resp.code in 400..499 && resp.code != 404 && resp.code != 408 && resp.code != 413) {
                                    mainHandler.post { callback(false, null, msg) }
                                    return@thread
                                }
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = "تعذر رفع التحديث: ${e.message ?: "خطأ في الشبكة"}"
                    }
                }
                mainHandler.post { callback(false, null, lastErr ?: "تعذر رفع التحديث") }
            } catch (e: Exception) {
                mainHandler.post { callback(false, null, "تعذر رفع التحديث: ${e.message ?: "خطأ في الشبكة"}") }
            }
        }
    }

    private fun uploadLargeApkMultipartSync(
        context: Context,
        baseUrl: String,
        token: String,
        apkUri: Uri,
        fileName: String,
        totalSize: Long,
        versionCode: Int,
        versionName: String,
        releaseNotes: String,
        onProgress: (Int, Long, Long) -> Unit
    ): Triple<AppUpdateRelease?, String?, Boolean> {
        val startJson = JSONObject().apply {
            put("version_code", versionCode)
            put("version_name", versionName.trim())
            put("file_name", fileName.trim())
        }
        val startReq = Request.Builder()
            .url("$baseUrl/api/admin/app-update/multipart/start")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post(startJson.toString().toRequestBody(jsonMediaType))
            .build()

        var uploadId = ""
        var apkKey = ""
        var resolvedFileName = fileName
        apkUploadClient.newCall(startReq).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                    .ifBlank { "فشل بدء رفع التحديث (${resp.code})" }
                val canRetry = resp.code == 404 || resp.code >= 500
                return Triple(null, msg, canRetry)
            }
            val j = JSONObject(raw)
            uploadId = j.optString("upload_id")
            apkKey = j.optString("apk_key")
            resolvedFileName = j.optString("file_name", fileName)
        }
        if (uploadId.isBlank() || apkKey.isBlank()) {
            return Triple(null, "لم يتم استلام معرف الرفع من الخادم", true)
        }

        val partSize = 15 * 1024 * 1024
        val partsArr = JSONArray()
        var totalSent = 0L
        val input = context.contentResolver.openInputStream(apkUri)
            ?: throw IOException("تعذر قراءة ملف APK")
        input.use { stream ->
            val buf = ByteArray(partSize)
            var partNumber = 1
            while (true) {
                var filled = 0
                while (filled < partSize) {
                    val r = stream.read(buf, filled, partSize - filled)
                    if (r == -1) break
                    filled += r
                }
                if (filled <= 0) break

                val partBody = buf.toRequestBody("application/octet-stream".toMediaTypeOrNull(), 0, filled)
                val partUrl = "$baseUrl/api/admin/app-update/multipart/part?apkKey=${URLEncoder.encode(apkKey, "UTF-8")}&uploadId=${URLEncoder.encode(uploadId, "UTF-8")}&partNumber=$partNumber"
                val partReq = Request.Builder()
                    .url(partUrl)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .post(partBody)
                    .build()

                apkUploadClient.newCall(partReq).execute().use { pResp ->
                    val pRaw = pResp.body?.string() ?: "{}"
                    if (!pResp.isSuccessful) {
                        val msg = runCatching { JSONObject(pRaw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع الجزء $partNumber" }
                        val canRetry = pResp.code == 404 || pResp.code >= 500
                        return Triple(null, msg, canRetry)
                    }
                    val pj = JSONObject(pRaw)
                    partsArr.put(JSONObject().apply {
                        put("partNumber", pj.optInt("partNumber", partNumber))
                        put("etag", pj.optString("etag"))
                    })
                }
                totalSent += filled
                val pct = if (totalSize > 0L) ((totalSent * 100L) / totalSize).toInt().coerceIn(0, 99) else 50
                mainHandler.post { onProgress(pct, totalSent, totalSize) }
                partNumber++
            }
        }

        val completeJson = JSONObject().apply {
            put("apk_key", apkKey)
            put("upload_id", uploadId)
            put("version_code", versionCode)
            put("version_name", versionName.trim())
            put("release_notes", releaseNotes.trim())
            put("file_name", resolvedFileName)
            put("file_size", totalSent)
            put("parts", partsArr)
        }
        val completeReq = Request.Builder()
            .url("$baseUrl/api/admin/app-update/multipart/complete")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post(completeJson.toString().toRequestBody(jsonMediaType))
            .build()

        apkUploadClient.newCall(completeReq).execute().use { cResp ->
            val raw = cResp.body?.string() ?: "{}"
            if (cResp.isSuccessful) {
                val upd = JSONObject(raw).optJSONObject("update")?.let { parseAppUpdateRelease(context, it) }
                return Triple(upd, null, false)
            } else {
                val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                    .ifBlank { "فشل إتمام نشر التحديث (${cResp.code})" }
                return Triple(null, msg, cResp.code == 404 || cResp.code >= 500)
            }
        }
    }

    private fun parseAppUpdateRelease(context: Context, o: JSONObject): AppUpdateRelease {
        val rawUrl = o.optString("apk_url").ifBlank { o.optString("apkUrl") }
        return AppUpdateRelease(
            id = o.optString("id"),
            versionCode = o.optInt("version_code", o.optInt("versionCode", 0)),
            versionName = o.optString("version_name").ifBlank { o.optString("versionName") },
            releaseNotes = o.optString("release_notes").ifBlank { o.optString("releaseNotes") },
            apkKey = o.optString("apk_key").ifBlank { o.optString("apkKey") },
            apkUrl = normalizeMediaUrl(context, rawUrl),
            fileSize = o.optLong("file_size", o.optLong("fileSize", 0L)),
            fileName = o.optString("file_name").ifBlank { o.optString("fileName", "almahala-update.apk") },
            publishedBy = o.optString("published_by").ifBlank { o.optString("publishedBy") },
            createdAt = o.optLong("created_at", o.optLong("createdAt", 0L))
        )
    }

    fun fetchMediaFiles(
        context: Context,
        callback: (Boolean, List<R2MediaFile>, Long, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/media?limit=150", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), 0L, err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(body)
                val arr = json.optJSONArray("files") ?: JSONArray()
                val list = mutableListOf<R2MediaFile>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        R2MediaFile(
                            key = o.optString("key"),
                            size = o.optLong("size", 0L),
                            uploaded = o.optLong("uploaded", 0L),
                            category = o.optString("category", "other"),
                            url = normalizeMediaUrl(context, o.optString("url"))
                        )
                    )
                }
                callback(true, list, json.optLong("total_bytes", 0L), null)
            } catch (_: Exception) {
                callback(false, emptyList(), 0L, "تعذر جلب ملفات R2")
            }
        }
    }

    fun deleteMediaFile(
        context: Context,
        key: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(key, "UTF-8")
        executeWithFallback(context, "/api/admin/media?key=$encoded", "DELETE") { ok, _, err ->
            callback(ok, err)
        }
    }

    fun fetchCategorizedContent(
        context: Context,
        userIdFilter: String? = null,
        callback: (Boolean, AdminCategorizedContent?, String?) -> Unit
    ) {
        val path = if (!userIdFilter.isNullOrBlank()) {
            "/api/admin/content?userId=${URLEncoder.encode(userIdFilter.trim(), "UTF-8")}"
        } else {
            "/api/admin/content"
        }
        executeWithFallback(context, path, "GET") { ok, body, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(body)

                fun parseMediaList(arr: JSONArray?, defaultKind: String): List<AdminMediaContentItem> {
                    if (arr == null) return emptyList()
                    val list = mutableListOf<AdminMediaContentItem>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val convId = o.optString("conversation_id", "")
                        val rawCaption = o.optString("caption", "")
                        val decryptedCaption = if (convId.isNotBlank()) AdminCryptoHelper.decrypt(rawCaption, convId) else rawCaption
                        list.add(
                            AdminMediaContentItem(
                                id = o.optString("id"),
                                kind = o.optString("kind", defaultKind),
                                conversationId = convId,
                                senderId = o.optString("sender_id"),
                                senderName = o.optString("sender_name", o.optString("sender_id")),
                                receiverId = o.optString("receiver_id"),
                                receiverName = o.optString("receiver_name", o.optString("receiver_id")),
                                url = normalizeMediaUrl(context, o.optString("url")),
                                r2Key = o.optString("r2_key"),
                                fileName = o.optString("file_name"),
                                fileSize = o.optLong("file_size", 0L),
                                durationSec = o.optInt("duration", 0),
                                caption = decryptedCaption,
                                createdAt = o.optLong("created_at", 0L)
                            )
                        )
                    }
                    return list
                }

                fun parseMessagesList(arr: JSONArray?): List<AdminMessageItem> {
                    if (arr == null) return emptyList()
                    val list = mutableListOf<AdminMessageItem>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val convId = o.optString("conversation_id", "")
                        val rawC = o.optString("raw_content", o.optString("content", ""))
                        val serverContent = o.optString("content", "")
                        val finalText = if (serverContent.startsWith("ENC::")) {
                            AdminCryptoHelper.decrypt(serverContent, convId)
                        } else if (serverContent.isBlank() && rawC.startsWith("ENC::")) {
                            AdminCryptoHelper.decrypt(rawC, convId)
                        } else {
                            serverContent
                        }
                        list.add(
                            AdminMessageItem(
                                id = o.optString("id"),
                                conversationId = convId,
                                senderId = o.optString("sender_id"),
                                senderName = o.optString("sender_name", o.optString("sender_id")),
                                receiverId = o.optString("receiver_id"),
                                receiverName = o.optString("receiver_name", o.optString("receiver_id")),
                                type = o.optString("type", "text"),
                                content = finalText,
                                rawContent = rawC,
                                mediaUrl = normalizeMediaUrl(context, o.optString("media_url", "")),
                                fileName = o.optString("file_name", ""),
                                locationLat = o.optDouble("location_lat", 0.0),
                                locationLng = o.optDouble("location_lng", 0.0),
                                createdAt = o.optLong("created_at", 0L)
                            )
                        )
                    }
                    return list
                }

                fun parseCallList(arr: JSONArray?, defaultVideo: Boolean): List<AdminCallRecordItem> {
                    if (arr == null) return emptyList()
                    val list = mutableListOf<AdminCallRecordItem>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        list.add(
                            AdminCallRecordItem(
                                roomId = o.optString("room_id"),
                                callerId = o.optString("caller_id"),
                                callerName = o.optString("caller_name", o.optString("caller_id")),
                                receiverId = o.optString("receiver_id"),
                                receiverName = o.optString("receiver_name", o.optString("receiver_id")),
                                isVideo = o.optBoolean("is_video", defaultVideo),
                                status = o.optString("status"),
                                duration = o.optString("duration"),
                                createdAt = o.optLong("created_at", 0L),
                                updatedAt = o.optLong("updated_at", o.optLong("created_at", 0L))
                            )
                        )
                    }
                    return list
                }

                val bundle = AdminCategorizedContent(
                    filterUserId = userIdFilter?.takeIf { it.isNotBlank() },
                    images = parseMediaList(json.optJSONArray("images"), "image"),
                    videos = parseMediaList(json.optJSONArray("videos"), "video"),
                    voices = parseMediaList(json.optJSONArray("voices"), "voice"),
                    messages = parseMessagesList(json.optJSONArray("messages")),
                    files = parseMediaList(json.optJSONArray("files"), "file"),
                    voiceCalls = parseCallList(json.optJSONArray("voice_calls"), false),
                    videoCalls = parseCallList(json.optJSONArray("video_calls"), true)
                )
                callback(true, bundle, null)
            } catch (_: Exception) {
                callback(false, null, "تعذر قراءة المحتوى المصنف")
            }
        }
    }

    fun fetchConversationThread(
        context: Context,
        conversationId: String,
        callback: (Boolean, List<AdminMessageItem>, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(conversationId, "UTF-8")
        executeWithFallback(context, "/api/admin/conversations/$encoded", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("messages") ?: JSONArray()
                val list = mutableListOf<AdminMessageItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val convId = o.optString("conversation_id", conversationId)
                    val rawC = o.optString("raw_content", o.optString("content", ""))
                    val serverContent = o.optString("content", "")
                    val finalText = if (serverContent.startsWith("ENC::")) {
                        AdminCryptoHelper.decrypt(serverContent, convId)
                    } else if (serverContent.isBlank() && rawC.startsWith("ENC::")) {
                        AdminCryptoHelper.decrypt(rawC, convId)
                    } else {
                        serverContent
                    }
                    list.add(
                        AdminMessageItem(
                            id = o.optString("id"),
                            conversationId = convId,
                            senderId = o.optString("sender_id"),
                            senderName = o.optString("sender_name", o.optString("sender_id")),
                            receiverId = o.optString("receiver_id"),
                            receiverName = o.optString("receiver_name", o.optString("receiver_id")),
                            type = o.optString("type", "text"),
                            content = finalText,
                            rawContent = rawC,
                            mediaUrl = normalizeMediaUrl(context, o.optString("media_url", "")),
                            fileName = o.optString("file_name", ""),
                            createdAt = o.optLong("created_at", 0L)
                        )
                    )
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر تحميل المحادثة")
            }
        }
    }

    fun deleteMessage(
        context: Context,
        messageId: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(messageId, "UTF-8")
        executeWithFallback(context, "/api/admin/messages/$encoded", "DELETE") { ok, _, err ->
            callback(ok, err)
        }
    }

    fun downloadMediaBytes(
        context: Context,
        rawUrl: String,
        callback: (Boolean, ByteArray?, String?, String?) -> Unit
    ) {
        val resolvedUrl = normalizeMediaUrl(context, rawUrl)
        if (resolvedUrl.isBlank()) {
            mainHandler.post { callback(false, null, null, "الرابط غير صالح") }
            return
        }
        val reqBuilder = Request.Builder().url(resolvedUrl)
        val token = getAuthToken(context)
        if (!token.isNullOrBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, null, "تعذر تحميل الملف") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        mainHandler.post { callback(false, null, null, "فشل التحميل (${resp.code})") }
                        return
                    }
                    val bytes = resp.body?.bytes()
                    val mime = resp.header("Content-Type")
                    mainHandler.post { callback(true, bytes, mime, null) }
                }
            }
        })
    }

    fun normalizeMediaUrl(context: Context, raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val base = getBaseUrl(context)
        return when {
            trimmed.startsWith("/") -> "$base$trimmed"
            trimmed.startsWith("https://api.ahmed1986y.com", ignoreCase = true) ->
                base + trimmed.substring("https://api.ahmed1986y.com".length)
            trimmed.startsWith("http://api.ahmed1986y.com", ignoreCase = true) ->
                base + trimmed.substring("http://api.ahmed1986y.com".length)
            else -> trimmed
        }
    }

    fun fetchAdminM3uPlaylists(
        context: Context,
        callback: (Boolean, List<AdminM3uPlaylist>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/m3u/playlists", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("playlists") ?: JSONArray()
                val items = (0 until arr.length()).mapNotNull { index ->
                    val item = arr.optJSONObject(index) ?: return@mapNotNull null
                    AdminM3uPlaylist(
                        id = item.optString("id"),
                        name = item.optString("name", "قائمة M3U"),
                        url = item.optString("url"),
                        content = item.optString("content"),
                        channelCount = item.optInt("channel_count", 0),
                        updatedAt = item.optLong("updated_at", 0L)
                    )
                }
                callback(true, items, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر قراءة قوائم M3U")
            }
        }
    }

    fun saveAdminM3uPlaylist(
        context: Context,
        category: String,
        name: String,
        url: String,
        content: String,
        channelCount: Int,
        callback: (Boolean, AdminM3uPlaylist?, String?) -> Unit
    ) {
        val safeCategory = category.lowercase().takeIf { it in setOf("tv", "movies", "private") } ?: "private"
        val body = JSONObject().apply {
            put("id", "${safeCategory}_${System.currentTimeMillis()}")
            put("name", name.trim().ifBlank { "قائمة مشاهدة" })
            put("url", url.trim())
            put("content", content)
            put("channel_count", channelCount)
        }
        executeWithFallback(context, "/api/admin/m3u/playlists", "POST", body.toString()) { ok, response, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val item = JSONObject(response).optJSONObject("playlist")
                val parsed = item?.let {
                    AdminM3uPlaylist(
                        id = it.optString("id"),
                        name = it.optString("name"),
                        url = it.optString("url"),
                        content = it.optString("content"),
                        channelCount = it.optInt("channel_count", channelCount),
                        updatedAt = it.optLong("updated_at", System.currentTimeMillis())
                    )
                }
                callback(true, parsed, null)
            } catch (_: Exception) {
                callback(true, null, null)
            }
        }
    }

    fun deleteAdminM3uPlaylist(
        context: Context,
        id: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val encoded = URLEncoder.encode(id, "UTF-8")
        executeWithFallback(context, "/api/admin/m3u/playlists/$encoded", "DELETE") { ok, _, err ->
            callback(ok, err)
        }
    }

    fun fetchLiveRooms(
        context: Context,
        callback: (Boolean, List<LiveRoomItem>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/rooms", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("rooms") ?: JSONArray()
                val list = mutableListOf<LiveRoomItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        LiveRoomItem(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            host = o.optString("host"),
                            type = o.optString("type"),
                            typeLabel = o.optString("type_label"),
                            viewers = o.optInt("viewers", 1),
                            createdAt = o.optLong("created_at", 0L),
                            isPrivate = o.optBoolean("is_private", false)
                        )
                    )
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر جلب الغرف النشطة")
            }
        }
    }

    fun closeLiveRoom(
        context: Context,
        roomId: String,
        type: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("room_id", roomId)
            put("type", type)
        }
        executeWithFallback(context, "/api/admin/rooms/close", "POST", body.toString()) { ok, _, err ->
            callback(ok, err)
        }
    }

    fun closeAllLiveRooms(
        context: Context,
        type: String = "all",
        callback: (Boolean, Int, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("type", type)
        }
        executeWithFallback(context, "/api/admin/rooms/close-all", "POST", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, 0, err)
                return@executeWithFallback
            }
            val closedCount = runCatching { JSONObject(resp).optInt("closed_count", 0) }.getOrDefault(0)
            callback(true, closedCount, null)
        }
    }

    fun fetchRecentCalls(
        context: Context,
        callback: (Boolean, List<AdminCallActivity>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/activity", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("calls") ?: JSONArray()
                val list = mutableListOf<AdminCallActivity>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        AdminCallActivity(
                            roomId = o.optString("room_id"),
                            callerId = o.optString("caller_id"),
                            callerName = o.optString("caller_name"),
                            receiverId = o.optString("receiver_id"),
                            isVideo = o.optInt("is_video", 0) == 1,
                            status = o.optString("status"),
                            duration = o.optString("duration"),
                            createdAt = o.optLong("created_at", 0L)
                        )
                    )
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر جلب سجل المكالمات")
            }
        }
    }

    fun fetchZegoDiagnostics(
        context: Context,
        limit: Int = 200,
        callback: (Boolean, ZegoDiagnosticsBundle?, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/zego/diagnostics?limit=$limit", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(body)
                val sumObj = json.optJSONObject("summary") ?: JSONObject()
                val summary = ZegoDiagnosticsSummary(
                    activeRoomsCount = sumObj.optInt("active_rooms_count", 0),
                    totalLogs = sumObj.optInt("total_logs", 0),
                    successRate = sumObj.optDouble("success_rate", 100.0),
                    errorCount = sumObj.optInt("error_count", 0),
                    topErrorCode = sumObj.optInt("top_error_code", 0),
                    d1Healthy = sumObj.optBoolean("d1_healthy", true),
                    serverTime = sumObj.optLong("server_time", System.currentTimeMillis())
                )
                val arr = json.optJSONArray("logs") ?: JSONArray()
                val entries = mutableListOf<ZegoDiagnosticEntry>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    entries.add(
                        ZegoDiagnosticEntry(
                            id = o.optString("id", ""),
                            userId = o.optString("user_id", o.optString("userId", "")),
                            userName = o.optString("user_name", o.optString("userName", "")),
                            roomId = o.optString("room_id", o.optString("roomId", "")),
                            roomType = o.optString("room_type", o.optString("roomType", "unknown")),
                            deviceModel = o.optString("device_model", o.optString("deviceModel", "")),
                            androidVersion = o.optString("android_version", o.optString("androidVersion", "")),
                            permissionsStatus = o.optString("permissions_status", o.optString("permissionsStatus", "")),
                            zegoConfigStatus = o.optString("zego_config_status", o.optString("zegoConfigStatus", "")),
                            loginResult = o.optString("login_result", o.optString("loginResult", "")),
                            loginErrorCode = o.optInt("login_error_code", o.optInt("loginErrorCode", 0)),
                            publishStatus = o.optString("publish_status", o.optString("publishStatus", "")),
                            publishErrorCode = o.optInt("publish_error_code", o.optInt("publishErrorCode", 0)),
                            playStatus = o.optString("play_status", o.optString("playStatus", "")),
                            playErrorCode = o.optInt("play_error_code", o.optInt("playErrorCode", 0)),
                            videoResolution = o.optString("video_resolution", o.optString("videoResolution", "0x0")),
                            audioRoute = o.optString("audio_route", o.optString("audioRoute", "")),
                            timestamp = o.optLong("timestamp", 0L)
                        )
                    )
                }
                callback(true, ZegoDiagnosticsBundle(summary = summary, logs = entries), null)
            } catch (_: Exception) {
                callback(false, null, "تعذر قراءة تقارير تشخيص Zego")
            }
        }
    }

    fun clearZegoDiagnostics(
        context: Context,
        callback: (Boolean, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/zego/diagnostics", "DELETE") { ok, _, err ->
            callback(ok, err)
        }
    }

    fun fetchAdminZegoConfig(
        context: Context,
        callback: (Boolean, AdminZegoConfig?, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/zego/config", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val obj = JSONObject(body)
                callback(true, parseAdminZegoConfig(obj), null)
            } catch (_: Exception) {
                callback(false, null, "تعذر قراءة إعدادات Zego")
            }
        }
    }

    fun updateAdminZegoConfig(
        context: Context,
        appId: Long? = null,
        appSign: String? = null,
        serverSecret: String? = null,
        preferToken: Boolean? = null,
        clearServerSecret: Boolean = false,
        reset: Boolean = false,
        callback: (Boolean, AdminZegoConfig?, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            if (reset) {
                put("reset", true)
            } else {
                if (appId != null && appId > 0L) put("appId", appId)
                if (appSign != null) put("appSign", appSign.trim())
                if (!serverSecret.isNullOrBlank()) put("serverSecret", serverSecret.trim())
                if (preferToken != null) put("preferToken", preferToken)
                if (clearServerSecret) put("clearServerSecret", true)
            }
        }
        executeWithFallback(context, "/api/admin/zego/config", "POST", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val obj = JSONObject(resp)
                callback(true, parseAdminZegoConfig(obj), null)
            } catch (_: Exception) {
                callback(false, null, "تم الحفظ لكن تعذر قراءة الاستجابة")
            }
        }
    }

    private fun parseAdminZegoConfig(obj: JSONObject): AdminZegoConfig {
        return AdminZegoConfig(
            appId = obj.optLong("appId", 1477087305L),
            appSign = obj.optString("appSign", ""),
            hasAppSign = obj.optBoolean("hasAppSign", obj.optString("appSign", "").isNotBlank()),
            hasServerSecret = obj.optBoolean("hasServerSecret", false),
            serverSecretMasked = obj.optString("serverSecretMasked", ""),
            preferToken = obj.optBoolean("preferToken", false),
            authMode = obj.optString("authMode", "appsign"),
            source = obj.optString("source", "default"),
            updatedAt = obj.optLong("updatedAt", 0L)
        )
    }

    fun fetchAdminAgoraConfig(
        context: Context,
        callback: (Boolean, AdminAgoraConfig?, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/agora/config", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val obj = JSONObject(body)
                callback(true, parseAdminAgoraConfig(obj), null)
            } catch (_: Exception) {
                callback(false, null, "تعذر قراءة إعدادات Agora")
            }
        }
    }

    fun updateAdminAgoraConfig(
        context: Context,
        appId: String? = null,
        appCertificate: String? = null,
        clearCertificate: Boolean = false,
        reset: Boolean = false,
        callback: (Boolean, AdminAgoraConfig?, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            if (reset) {
                put("reset", true)
            } else {
                if (!appId.isNullOrBlank()) put("appId", appId.trim())
                if (!appCertificate.isNullOrBlank()) put("appCertificate", appCertificate.trim())
                if (clearCertificate) put("clearCertificate", true)
            }
        }
        executeWithFallback(context, "/api/admin/agora/config", "POST", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val obj = JSONObject(resp)
                callback(true, parseAdminAgoraConfig(obj), null)
            } catch (_: Exception) {
                callback(false, null, "تم الحفظ لكن تعذر قراءة الاستجابة")
            }
        }
    }

    private fun parseAdminAgoraConfig(obj: JSONObject): AdminAgoraConfig {
        return AdminAgoraConfig(
            appId = obj.optString("appId", "f48f8efb4fdb44aca888db963279468f"),
            hasCertificate = obj.optBoolean("hasCertificate", false),
            certificateMasked = obj.optString("certificateMasked", ""),
            requiresToken = obj.optBoolean("requiresToken", false),
            source = obj.optString("source", "default"),
            updatedAt = obj.optLong("updatedAt", 0L)
        )
    }

    // ----------------- Admin Room Media Management (Movies .m3u / TV .m3u / Private M3U .m3u/.ts/.m3u8/.mp4) -----------------
    fun fetchRoomMediaList(
        context: Context,
        targetFilter: String = "",
        callback: (Boolean, List<com.almahala.admin.model.AdminRoomMediaItem>, String?) -> Unit
    ) {
        val qs = if (targetFilter.isNotBlank()) "?target=${URLEncoder.encode(targetFilter.trim(), "UTF-8")}" else ""
        executeWithFallback(context, "/api/admin/room-media/list$qs", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("items") ?: JSONArray()
                val list = mutableListOf<com.almahala.admin.model.AdminRoomMediaItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(parseRoomMediaItem(context, o))
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر قراءة قائمة ملفات الغرف")
            }
        }
    }

    fun saveRoomMediaSource(
        context: Context,
        targetRoom: String,
        title: String,
        fileType: String,
        streamUrl: String,
        m3uContent: String,
        invitedUserIds: List<String>,
        callback: (Boolean, com.almahala.admin.model.AdminRoomMediaItem?, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("target_room", targetRoom.trim().lowercase())
            put("title", title.trim())
            put("file_type", fileType.trim().lowercase())
            put("stream_url", streamUrl.trim())
            put("m3u_content", m3uContent)
            put("invited_user_ids", JSONArray(invitedUserIds))
        }
        executeWithFallback(context, "/api/admin/room-media/save", "POST", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, null, err)
                return@executeWithFallback
            }
            try {
                val itemObj = JSONObject(resp).optJSONObject("item")
                val parsed = itemObj?.let { parseRoomMediaItem(context, it) }
                callback(true, parsed, null)
            } catch (_: Exception) {
                callback(true, null, null)
            }
        }
    }

    fun uploadRoomMediaFromUri(
        context: Context,
        fileUri: Uri,
        targetRoom: String,
        title: String,
        invitedUserIds: List<String>,
        onProgress: (Int, Long, Long) -> Unit,
        callback: (Boolean, com.almahala.admin.model.AdminRoomMediaItem?, String?) -> Unit
    ) {
        val appCtx = context.applicationContext
        val token = getAuthToken(appCtx)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, null, "انتهت جلسة المدير") }
            return
        }
        thread(start = true) {
            try {
                var detectedName = "media_${System.currentTimeMillis()}"
                var detectedSize = -1L
                appCtx.contentResolver.query(fileUri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) detectedName = cursor.getString(nameIdx) ?: detectedName
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) detectedSize = cursor.getLong(sizeIdx)
                    }
                }
                if (detectedSize <= 0L) {
                    appCtx.contentResolver.openAssetFileDescriptor(fileUri, "r")?.use { afd ->
                        if (afd.length > 0L) detectedSize = afd.length
                    }
                }
                val lowerName = detectedName.lowercase()
                val ext = lowerName.substringAfterLast('.', "").ifBlank { "m3u" }
                val allowed = if (targetRoom == "m3u_private") setOf("m3u", "ts", "m3u8", "mp4") else setOf("m3u")
                if (!allowed.contains(ext)) {
                    val hint = if (targetRoom == "m3u_private") "(.m3u, .ts, .m3u8, .mp4)" else "(.m3u فقط)"
                    mainHandler.post { callback(false, null, "صيغة الملف غير متوافقة مع هذا القسم $hint") }
                    return@thread
                }

                val safeTitle = title.trim().ifBlank { detectedName.substringBeforeLast('.') }
                val baseUrl = getBaseUrl(appCtx)

                // Files larger than 12 MB use R2 multipart upload cleanly
                if (detectedSize > 12L * 1024L * 1024L) {
                    val mpRes = uploadLargeRoomMediaMultipartSync(
                        context = appCtx,
                        baseUrl = baseUrl,
                        token = token,
                        fileUri = fileUri,
                        fileName = detectedName,
                        totalSize = detectedSize,
                        targetRoom = targetRoom,
                        title = safeTitle,
                        fileType = ext,
                        invitedUserIds = invitedUserIds,
                        onProgress = onProgress
                    )
                    mainHandler.post {
                        if (mpRes.first != null) {
                            onProgress(100, detectedSize, detectedSize)
                            callback(true, mpRes.first, null)
                        } else {
                            callback(false, null, mpRes.second ?: "تعذر رفع الملف الكبير")
                        }
                    }
                    return@thread
                }

                val streamBody = object : RequestBody() {
                    override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
                    override fun contentLength(): Long = if (detectedSize > 0L) detectedSize else -1L
                    override fun writeTo(sink: BufferedSink) {
                        val input = appCtx.contentResolver.openInputStream(fileUri)
                            ?: throw IOException("تعذر فتح الملف المختار")
                        input.use { stream ->
                            val buf = ByteArray(64 * 1024)
                            var sent = 0L
                            var lastUiAt = 0L
                            while (true) {
                                val read = stream.read(buf)
                                if (read == -1) break
                                sink.write(buf, 0, read)
                                sent += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiAt >= 100L || (detectedSize > 0L && sent >= detectedSize)) {
                                    lastUiAt = now
                                    val pct = if (detectedSize > 0L) ((sent * 100L) / detectedSize).toInt().coerceIn(0, 99) else 50
                                    mainHandler.post { onProgress(pct, sent, detectedSize.coerceAtLeast(sent)) }
                                }
                            }
                        }
                    }
                }

                val req = Request.Builder()
                    .url("$baseUrl/api/admin/room-media/upload")
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-Target-Room", targetRoom)
                    .addHeader("X-Media-Title", URLEncoder.encode(safeTitle, "UTF-8"))
                    .addHeader("X-File-Name", URLEncoder.encode(detectedName, "UTF-8"))
                    .addHeader("X-Invited-Users", URLEncoder.encode(JSONArray(invitedUserIds).toString(), "UTF-8"))
                    .post(streamBody)
                    .build()

                apkUploadClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (resp.isSuccessful) {
                        val parsed = JSONObject(raw).optJSONObject("item")?.let { parseRoomMediaItem(appCtx, it) }
                        mainHandler.post {
                            onProgress(100, detectedSize.coerceAtLeast(1L), detectedSize.coerceAtLeast(1L))
                            callback(true, parsed, null)
                        }
                    } else {
                        val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع الملف (${resp.code})" }
                        mainHandler.post { callback(false, null, msg) }
                    }
                }
            } catch (e: Exception) {
                mainHandler.post { callback(false, null, "تعذر رفع الملف: ${e.message ?: "خطأ في الشبكة"}") }
            }
        }
    }

    private fun uploadLargeRoomMediaMultipartSync(
        context: Context,
        baseUrl: String,
        token: String,
        fileUri: Uri,
        fileName: String,
        totalSize: Long,
        targetRoom: String,
        title: String,
        fileType: String,
        invitedUserIds: List<String>,
        onProgress: (Int, Long, Long) -> Unit
    ): Pair<com.almahala.admin.model.AdminRoomMediaItem?, String?> {
        val startJson = JSONObject().apply {
            put("target_room", targetRoom)
            put("file_name", fileName)
        }
        val startReq = Request.Builder()
            .url("$baseUrl/api/admin/room-media/multipart/start")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post(startJson.toString().toRequestBody(jsonMediaType))
            .build()

        var uploadId = ""
        var r2Key = ""
        apkUploadClient.newCall(startReq).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                    .ifBlank { "فشل بدء رفع الملف (${resp.code})" }
                return Pair(null, msg)
            }
            val j = JSONObject(raw)
            uploadId = j.optString("upload_id")
            r2Key = j.optString("r2_key")
        }
        if (uploadId.isBlank() || r2Key.isBlank()) {
            return Pair(null, "لم يتم استلام معرف الرفع من الخادم")
        }

        val partSize = 6 * 1024 * 1024 // 6MB chunks (>5MB R2 minimum)
        val partsArr = JSONArray()
        var totalSent = 0L
        val input = context.contentResolver.openInputStream(fileUri)
            ?: return Pair(null, "تعذر قراءة الملف")
        input.use { stream ->
            val buf = ByteArray(partSize)
            var partNumber = 1
            while (true) {
                var filled = 0
                while (filled < partSize) {
                    val r = stream.read(buf, filled, partSize - filled)
                    if (r == -1) break
                    filled += r
                }
                if (filled <= 0) break

                val partBody = buf.toRequestBody("application/octet-stream".toMediaTypeOrNull(), 0, filled)
                val partUrl = "$baseUrl/api/admin/room-media/multipart/part?r2Key=${URLEncoder.encode(r2Key, "UTF-8")}&uploadId=${URLEncoder.encode(uploadId, "UTF-8")}&partNumber=$partNumber"
                val partReq = Request.Builder()
                    .url(partUrl)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .post(partBody)
                    .build()

                apkUploadClient.newCall(partReq).execute().use { pResp ->
                    val pRaw = pResp.body?.string() ?: "{}"
                    if (!pResp.isSuccessful) {
                        val msg = runCatching { JSONObject(pRaw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع الجزء $partNumber" }
                        return Pair(null, msg)
                    }
                    val pj = JSONObject(pRaw)
                    partsArr.put(JSONObject().apply {
                        put("partNumber", pj.optInt("partNumber", partNumber))
                        put("etag", pj.optString("etag"))
                    })
                }
                totalSent += filled
                val pct = if (totalSize > 0L) ((totalSent * 100L) / totalSize).toInt().coerceIn(0, 99) else 50
                mainHandler.post { onProgress(pct, totalSent, totalSize) }
                partNumber++
            }
        }

        val completeJson = JSONObject().apply {
            put("r2_key", r2Key)
            put("upload_id", uploadId)
            put("target_room", targetRoom)
            put("title", title)
            put("file_type", fileType)
            put("file_size", totalSent)
            put("invited_user_ids", JSONArray(invitedUserIds))
            put("parts", partsArr)
        }
        val completeReq = Request.Builder()
            .url("$baseUrl/api/admin/room-media/multipart/complete")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post(completeJson.toString().toRequestBody(jsonMediaType))
            .build()

        apkUploadClient.newCall(completeReq).execute().use { cResp ->
            val raw = cResp.body?.string() ?: "{}"
            if (cResp.isSuccessful) {
                val parsed = JSONObject(raw).optJSONObject("item")?.let { parseRoomMediaItem(context, it) }
                return Pair(parsed, null)
            } else {
                val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                    .ifBlank { "فشل إتمام رفع الملف (${cResp.code})" }
                return Pair(null, msg)
            }
        }
    }

    fun deleteRoomMedia(
        context: Context,
        id: String,
        callback: (Boolean, String?) -> Unit
    ) {
        val body = JSONObject().apply { put("id", id) }
        executeWithFallback(context, "/api/admin/room-media/delete", "POST", body.toString()) { ok, _, err ->
            callback(ok, err)
        }
    }

    // ----------------- Admin Movie Sites Management (M3U Room Dropdown) -----------------
    private fun parseMovieSiteItem(o: JSONObject): com.almahala.admin.model.AdminMovieSite {
        return com.almahala.admin.model.AdminMovieSite(
            id = o.optString("id", ""),
            name = o.optString("name", ""),
            url = o.optString("url", ""),
            isEnabled = o.optBoolean("isEnabled", true),
            sortOrder = o.optInt("sortOrder", 0),
            updatedAt = o.optLong("updatedAt", 0L)
        )
    }

    fun fetchMovieSites(
        context: Context,
        callback: (Boolean, List<com.almahala.admin.model.AdminMovieSite>, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/movie-sites", "GET") { ok, body, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(body).optJSONArray("sites") ?: JSONArray()
                val list = mutableListOf<com.almahala.admin.model.AdminMovieSite>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(parseMovieSiteItem(o))
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(false, emptyList(), "تعذر قراءة قائمة مواقع الأفلام")
            }
        }
    }

    fun saveMovieSite(
        context: Context,
        id: String = "",
        name: String,
        url: String,
        isEnabled: Boolean = true,
        sortOrder: Int = 0,
        callback: (Boolean, List<com.almahala.admin.model.AdminMovieSite>, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            if (id.isNotBlank()) put("id", id.trim())
            put("name", name.trim())
            put("url", url.trim())
            put("isEnabled", isEnabled)
            put("sortOrder", sortOrder)
        }
        executeWithFallback(context, "/api/admin/movie-sites", "POST", body.toString()) { ok, resp, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(resp).optJSONArray("sites") ?: JSONArray()
                val list = mutableListOf<com.almahala.admin.model.AdminMovieSite>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(parseMovieSiteItem(o))
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(true, emptyList(), null)
            }
        }
    }

    fun deleteMovieSite(
        context: Context,
        id: String,
        callback: (Boolean, List<com.almahala.admin.model.AdminMovieSite>, String?) -> Unit
    ) {
        val encodedId = URLEncoder.encode(id.trim(), "UTF-8")
        executeWithFallback(context, "/api/admin/movie-sites/$encodedId", "DELETE") { ok, resp, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(resp).optJSONArray("sites") ?: JSONArray()
                val list = mutableListOf<com.almahala.admin.model.AdminMovieSite>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(parseMovieSiteItem(o))
                }
                callback(true, list, null)
            } catch (_: Exception) {
                callback(true, emptyList(), null)
            }
        }
    }

    @Volatile
    var lastGlobalAppV2RayMode: Boolean = false

    fun fetchBrowserProxies(
        context: Context,
        callback: (Boolean, List<AdminBrowserProxyItem>, String?, String?) -> Unit
    ) {
        executeWithFallback(context, "/api/admin/proxies", "GET", null) { ok, raw, err ->
            if (!ok) {
                callback(false, emptyList(), null, err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(raw)
                val arr = json.optJSONArray("proxies") ?: JSONArray()
                val activeId = json.optString("activeId", "")
                lastGlobalAppV2RayMode = json.optBoolean("globalAppMode", false)
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, list, activeId, null)
            } catch (e: Exception) {
                callback(false, emptyList(), null, e.message ?: "تعذر تحليل قائمة البروكسي")
            }
        }
    }

    fun setGlobalAppV2RayMode(
        context: Context,
        enabled: Boolean,
        callback: (Boolean, Boolean, List<AdminBrowserProxyItem>, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("globalAppMode", enabled)
            put("enabled", enabled)
        }
        executeWithFallback(context, "/api/admin/proxies/global-mode", "POST", body.toString()) { ok, raw, err ->
            if (!ok) {
                callback(false, lastGlobalAppV2RayMode, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(raw)
                val nextMode = json.optBoolean("globalAppMode", enabled)
                lastGlobalAppV2RayMode = nextMode
                val arr = json.optJSONArray("proxies") ?: JSONArray()
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, nextMode, list, null)
            } catch (e: Exception) {
                callback(false, lastGlobalAppV2RayMode, emptyList(), e.message ?: "تعذر تحديث الوضع العام")
            }
        }
    }

    fun saveBrowserProxy(
        context: Context,
        id: String? = null,
        type: String,
        host: String,
        port: Int,
        username: String,
        password: String,
        vpsUrl: String,
        label: String,
        proxyLink: String = "",
        activate: Boolean = true,
        uuid: String = "",
        network: String = "",
        security: String = "",
        sni: String = "",
        wsHost: String = "",
        wsPath: String = "",
        encryption: String = "none",
        flow: String = "",
        fingerprint: String = "",
        publicKey: String = "",
        shortId: String = "",
        alpn: String = "",
        isEnabled: Boolean = true,
        callback: (Boolean, List<AdminBrowserProxyItem>, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            if (!id.isNullOrBlank()) put("id", id.trim())
            put("type", type.trim().lowercase())
            put("host", host.trim())
            put("port", port)
            put("username", username.trim())
            put("password", password)
            put("vpsUrl", vpsUrl.trim())
            put("label", label.trim())
            if (proxyLink.isNotBlank()) put("proxyLink", proxyLink.trim())
            if (type.equals("vless", ignoreCase = true) || uuid.isNotBlank()) {
                put("uuid", uuid.trim())
                if (network.isNotBlank()) put("network", network.trim())
                if (security.isNotBlank()) put("security", security.trim())
                put("sni", sni.trim())
                put("wsHost", wsHost.trim())
                put("wsPath", wsPath.trim())
                put("encryption", encryption.trim().ifBlank { "none" })
                if (flow.isNotBlank()) put("flow", flow.trim())
                if (fingerprint.isNotBlank()) put("fingerprint", fingerprint.trim())
                if (publicKey.isNotBlank()) put("publicKey", publicKey.trim())
                if (shortId.isNotBlank()) put("shortId", shortId.trim())
                if (alpn.isNotBlank()) put("alpn", alpn.trim())
            }
            put("isEnabled", isEnabled)
            put("activate", activate)
        }
        executeWithFallback(context, "/api/admin/proxies", "POST", body.toString()) { ok, raw, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val json = JSONObject(raw)
                val arr = json.optJSONArray("proxies") ?: JSONArray()
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, list, null)
            } catch (e: Exception) {
                callback(false, emptyList(), e.message)
            }
        }
    }

    fun activateBrowserProxy(
        context: Context,
        id: String,
        active: Boolean,
        callback: (Boolean, List<AdminBrowserProxyItem>, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("id", id)
            put("active", active)
        }
        executeWithFallback(context, "/api/admin/proxies/activate", "POST", body.toString()) { ok, raw, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(raw).optJSONArray("proxies") ?: JSONArray()
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, list, null)
            } catch (e: Exception) {
                callback(false, emptyList(), e.message)
            }
        }
    }

    fun testBrowserProxy(
        context: Context,
        id: String,
        callback: (Boolean, Boolean, Int, String, List<AdminBrowserProxyItem>) -> Unit
    ) {
        val body = JSONObject().apply { put("id", id) }
        executeWithFallback(context, "/api/admin/proxies/test", "POST", body.toString()) { ok, raw, err ->
            if (!ok) {
                callback(false, false, 0, err ?: "فشل الفحص", emptyList())
                return@executeWithFallback
            }
            try {
                val json = JSONObject(raw)
                val checkOk = json.optBoolean("ok", false)
                val latencyMs = json.optInt("latencyMs", 0)
                val detail = json.optString("detail", "")
                val arr = json.optJSONArray("proxies") ?: JSONArray()
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, checkOk, latencyMs, detail, list)
            } catch (e: Exception) {
                callback(false, false, 0, e.message ?: "فشل الفحص", emptyList())
            }
        }
    }

    fun deleteBrowserProxy(
        context: Context,
        id: String,
        callback: (Boolean, List<AdminBrowserProxyItem>, String?) -> Unit
    ) {
        val body = JSONObject().apply { put("id", id) }
        executeWithFallback(context, "/api/admin/proxies/delete", "POST", body.toString()) { ok, raw, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(raw).optJSONArray("proxies") ?: JSONArray()
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, list, null)
            } catch (e: Exception) {
                callback(false, emptyList(), e.message)
            }
        }
    }

    fun toggleBrowserProxyEnabled(
        context: Context,
        id: String,
        isEnabled: Boolean,
        callback: (Boolean, List<AdminBrowserProxyItem>, String?) -> Unit
    ) {
        val body = JSONObject().apply {
            put("id", id)
            put("isEnabled", isEnabled)
        }
        executeWithFallback(context, "/api/admin/proxies/toggle", "POST", body.toString()) { ok, raw, err ->
            if (!ok) {
                callback(false, emptyList(), err)
                return@executeWithFallback
            }
            try {
                val arr = JSONObject(raw).optJSONArray("proxies") ?: JSONArray()
                val list = mutableListOf<AdminBrowserProxyItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(parseBrowserProxyItem(it)) }
                }
                callback(true, list, null)
            } catch (e: Exception) {
                callback(false, emptyList(), e.message)
            }
        }
    }

    private fun parseBrowserProxyItem(o: JSONObject): AdminBrowserProxyItem {
        val checkOk = if (o.isNull("lastCheckOk")) null else o.optBoolean("lastCheckOk", false)
        return AdminBrowserProxyItem(
            id = o.optString("id", ""),
            label = o.optString("label", ""),
            type = o.optString("type", "socks5").lowercase().ifBlank { "socks5" },
            host = o.optString("host", ""),
            port = o.optInt("port", 1080),
            username = o.optString("username", ""),
            password = o.optString("password", ""),
            vpsUrl = o.optString("vpsUrl", ""),
            uuid = o.optString("uuid", ""),
            network = o.optString("network", ""),
            security = o.optString("security", ""),
            sni = o.optString("sni", ""),
            wsHost = o.optString("wsHost", ""),
            wsPath = o.optString("wsPath", ""),
            encryption = o.optString("encryption", "none").ifBlank { "none" },
            flow = o.optString("flow", ""),
            fingerprint = o.optString("fingerprint", ""),
            publicKey = o.optString("publicKey", ""),
            shortId = o.optString("shortId", ""),
            alpn = o.optString("alpn", ""),
            rawUri = o.optString("rawUri", ""),
            isEnabled = if (o.has("isEnabled")) o.optBoolean("isEnabled", true) else true,
            isActive = o.optBoolean("isActive", false),
            lastLatencyMs = o.optInt("lastLatencyMs", 0),
            lastCheckOk = checkOk,
            lastCheckedAt = o.optLong("lastCheckedAt", 0L),
            createdAt = o.optLong("createdAt", 0L),
            updatedAt = o.optLong("updatedAt", 0L)
        )
    }

    private fun parseRoomMediaItem(context: Context, o: JSONObject): com.almahala.admin.model.AdminRoomMediaItem {
        val itemsArr = o.optJSONArray("items")
        val invArr = o.optJSONArray("invited_user_ids")
        val invited = mutableListOf<String>()
        if (invArr != null) {
            for (i in 0 until invArr.length()) {
                val s = invArr.optString(i).trim()
                if (s.isNotEmpty()) invited.add(s)
            }
        }
        return com.almahala.admin.model.AdminRoomMediaItem(
            id = o.optString("id"),
            targetRoom = o.optString("target_room", "movies"),
            title = o.optString("title", ""),
            fileType = o.optString("file_type", "m3u"),
            sourceType = o.optString("source_type", "url"),
            streamUrl = normalizeMediaUrl(context, o.optString("stream_url", "")),
            r2Key = o.optString("r2_key", ""),
            itemsCount = itemsArr?.length() ?: o.optInt("items_count", 0),
            invitedUserIds = invited,
            linkedRoomId = o.optString("linked_room_id", ""),
            fileSize = o.optLong("file_size", 0L),
            createdBy = o.optString("created_by", ""),
            createdAt = o.optLong("created_at", 0L),
            updatedAt = o.optLong("updated_at", 0L)
        )
    }

    private fun executeWithFallback(
        context: Context,
        path: String,
        method: String,
        jsonBody: String? = null,
        tokenOverride: String? = null,
        callback: (Boolean, String, String?) -> Unit
    ) {
        val primary = getBaseUrl(context)
        val altBase = DEFAULT_BASE_URL
        executeSingle(context, primary, path, method, jsonBody, tokenOverride) { ok, resp, err, shouldRetryFallback ->
            if (!ok && shouldRetryFallback && !primary.equals(altBase, ignoreCase = true)) {
                executeSingle(context, altBase, path, method, jsonBody, tokenOverride) { fOk, fResp, fErr, _ ->
                    if (fOk) setBaseUrl(context, altBase)
                    mainHandler.post { callback(fOk, fResp, fErr) }
                }
            } else {
                mainHandler.post { callback(ok, resp, err) }
            }
        }
    }

    private fun executeSingle(
        context: Context,
        baseUrl: String,
        path: String,
        method: String,
        jsonBody: String?,
        tokenOverride: String?,
        callback: (Boolean, String, String?, Boolean) -> Unit
    ) {
        val token = tokenOverride ?: getAuthToken(context)
        val reqBuilder = Request.Builder()
            .url("$baseUrl$path")
            .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
            .addHeader("X-Admin-App", "true")
            .addHeader("Cache-Control", "no-cache")
        if (!token.isNullOrBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        val requestBody = jsonBody?.toRequestBody(jsonMediaType)
        when (method.uppercase()) {
            "POST" -> reqBuilder.post(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "PUT" -> reqBuilder.put(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "DELETE" -> if (requestBody != null) reqBuilder.delete(requestBody) else reqBuilder.delete()
            else -> reqBuilder.get()
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(false, "", "تعذر الاتصال بالسيرفر، تأكد من الإنترنت", true)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (resp.isSuccessful) {
                        callback(true, raw, null, false)
                    } else {
                        var msg = "خطأ من السيرفر (${resp.code})"
                        try {
                            val errObj = JSONObject(raw)
                            val eMsg = errObj.optString("error", "")
                            if (eMsg.isNotBlank()) msg = eMsg
                        } catch (_: Exception) {}
                        val retryFallback = (resp.code == 404 || resp.code >= 500)
                        callback(false, raw, msg, retryFallback)
                    }
                }
            }
        })
    }

    private fun parseUser(u: JSONObject): AdminUser {
        val uname = u.optString("username", "")
        val email = u.optString("email", "")
        val rawRole = u.optString("role", "")
        val normalizedRole = when {
            email.equals(ALLOWED_MANAGER_EMAIL, ignoreCase = true) || uname.equals("ahmed", ignoreCase = true) -> "admin"
            rawRole.equals("admin", ignoreCase = true) || rawRole == "أدمن" || rawRole == "مدير" -> "admin"
            rawRole.equals("moderator", ignoreCase = true) || rawRole == "مشرف" -> "moderator"
            else -> "member"
        }
        val rawProvider = u.optString("auth_provider", "").trim()
        val oauthSub = u.optString("oauth_sub", "").trim()
        val resolvedProvider = when {
            rawProvider.isNotBlank() && !rawProvider.equals("local", ignoreCase = true) -> rawProvider.lowercase()
            oauthSub.isNotBlank() -> "google"
            rawProvider.isNotBlank() -> rawProvider.lowercase()
            else -> "local"
        }
        val uid = u.optString("id", "")
        val isSuperMgr = email.equals(ALLOWED_MANAGER_EMAIL, ignoreCase = true) ||
            uname.equals("ahmed", ignoreCase = true) ||
            uid == "u_ahmed_1986"
        val permsObj = u.optJSONObject("room_permissions")
            ?: u.optString("room_permissions", "").trim().takeIf { it.startsWith("{") }?.let {
                runCatching { JSONObject(it) }.getOrNull()
            }
        val parsedRoomPerms = if (isSuperMgr) {
            AdminRoomPermissions(youtube = true, movies = true, tv = true, m3u = true)
        } else {
            AdminRoomPermissions(
                youtube = permsObj?.optBoolean("youtube", true) ?: true,
                movies = permsObj?.optBoolean("movies", false) ?: false,
                tv = permsObj?.optBoolean("tv", false) ?: false,
                m3u = permsObj?.optBoolean("m3u", false) ?: false
            )
        }
        return AdminUser(
            id = uid,
            username = uname,
            displayName = u.optString("display_name", "").ifBlank { uname },
            email = email,
            phone = u.optString("phone", ""),
            avatarUrl = normalizeAvatar(u.optString("avatar_url", "")),
            status = u.optString("status", "offline"),
            role = normalizedRole,
            isBanned = u.optInt("is_banned", 0) == 1 || u.optBoolean("is_banned", false),
            banReason = u.optString("ban_reason", ""),
            authProvider = resolvedProvider,
            emailVerified = u.optInt("email_verified", 0) == 1 || u.optBoolean("email_verified", false),
            createdAt = u.optLong("created_at", 0L),
            lastSeen = u.optLong("last_seen", 0L),
            hiddenFromSearch = u.optInt("hidden_from_search", 0) == 1 || u.optBoolean("hidden_from_search", false),
            roomPermissions = parsedRoomPerms
        )
    }

    private fun normalizeAvatar(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return when {
            trimmed.startsWith("/") -> "$DEFAULT_BASE_URL$trimmed"
            trimmed.startsWith("https://api.ahmed1986y.com", ignoreCase = true) ->
                DEFAULT_BASE_URL + trimmed.substring("https://api.ahmed1986y.com".length)
            trimmed.startsWith("http://api.ahmed1986y.com", ignoreCase = true) ->
                DEFAULT_BASE_URL + trimmed.substring("http://api.ahmed1986y.com".length)
            else -> trimmed
        }
    }

    // =========================================================================
    // PS1 GAMES CATALOG MANAGEMENT (Admin App -> Cloudflare D1 / KV / R2)
    // =========================================================================
    fun inspectPickedFileNameAndSize(context: Context, uri: Uri): Pair<String, Long> {
        var name = "ps1_file.bin"
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        val n = cursor.getString(nameIdx)
                        if (!n.isNullOrBlank()) name = n
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }
        if (size <= 0L) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    val len = afd.length
                    if (len > 0L) size = len
                }
            }
        }
        return name to size
    }

    data class AutoRomMetadataResult(
        val suggestedTitle: String,
        val coverUri: Uri?,
        val coverFileName: String
    )

    data class BatchDetectedGame(
        val id: String,
        val title: String,
        val platform: String,
        val romUri: Uri,
        val romFileName: String,
        val romSize: Long,
        val coverUri: Uri? = null,
        val coverFileName: String = "",
        val isTempFile: Boolean = false,
        val included: Boolean = true
    )

    private val batchRomExtensions = setOf(
        "bin", "iso", "img", "chd", "pbp", "cue", "cso", "mdf",
        "gen", "md", "smd", "gg", "sms", "sg",
        "sfc", "smc", "fig",
        "nes", "fds", "unf",
        "gba", "gbc", "gb",
        "z64", "n64", "v64",
        "a26", "a78", "lnx",
        "pce", "ngp", "ngc"
    )
    private val batchImageExtensions = setOf("jpg", "jpeg", "png", "webp")

    fun detectPlatformFromExtensionOrFolder(
        fileName: String,
        parentFolder: String = "",
        defaultPlatform: String = "ps1"
    ): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val folder = parentFolder.lowercase()
        return when (ext) {
            "gen", "md", "smd", "sms", "gg", "sg" -> "genesis"
            "sfc", "smc", "fig" -> "snes"
            "nes", "fds", "unf" -> "nes"
            "gba" -> "gba"
            "gbc" -> "gbc"
            "gb" -> "gb"
            "z64", "n64", "v64" -> "n64"
            "a26", "a78" -> "atari2600"
            "cso" -> "psp"
            "chd", "pbp", "iso", "img", "cue", "mdf" -> {
                if (folder.contains("psp")) "psp" else "ps1"
            }
            "bin" -> when {
                folder.contains("sega") || folder.contains("genesis") || folder.contains("mega") || folder.contains("سيجا") -> "genesis"
                folder.contains("snes") || folder.contains("super") -> "snes"
                folder.contains("nes") -> "nes"
                folder.contains("gba") -> "gba"
                folder.contains("n64") -> "n64"
                folder.contains("atari") -> "atari2600"
                folder.contains("psp") -> "psp"
                else -> "ps1"
            }
            else -> when {
                folder.contains("sega") || folder.contains("genesis") || folder.contains("mega") || folder.contains("سيجا") -> "genesis"
                folder.contains("snes") || folder.contains("super nintendo") -> "snes"
                folder.contains("nes") || folder.contains("famicom") -> "nes"
                folder.contains("gba") -> "gba"
                folder.contains("gbc") -> "gbc"
                folder.contains("gb") -> "gb"
                folder.contains("n64") -> "n64"
                folder.contains("psp") -> "psp"
                folder.contains("atari") -> "atari2600"
                folder.contains("arcade") || folder.contains("mame") || folder.contains("neogeo") -> "arcade"
                folder.contains("ps1") || folder.contains("psx") || folder.contains("playstation") -> "ps1"
                else -> defaultPlatform.trim().lowercase().ifBlank { "ps1" }
            }
        }
    }

    private fun normalizeBaseKeyForMatch(name: String): String {
        return name.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.', name)
            .lowercase()
            .replace(Regex("\\([^)]*\\)"), "")
            .replace(Regex("\\[[^\\]]*\\]"), "")
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF]+"), "")
            .trim()
    }

    private fun extractBatchTempDir(context: Context): File {
        val dir = File(context.cacheDir, "batch_games_extract")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun clearBatchTempFiles(context: Context) {
        runCatching {
            File(context.cacheDir, "batch_games_extract").deleteRecursively()
        }
    }

    fun extractBatchGamesFromZip(
        context: Context,
        zipUri: Uri,
        defaultPlatform: String = "ps1"
    ): List<BatchDetectedGame> {
        val appCtx = context.applicationContext ?: context
        val workDir = File(extractBatchTempDir(appCtx), "pack_${System.currentTimeMillis()}").apply { mkdirs() }
        val extractedRoms = mutableListOf<Triple<File, String, String>>() // file, entryPath, parentFolder
        val extractedCovers = mutableListOf<Triple<File, String, String>>() // file, entryPath, parentFolder
        val maxEntries = 250
        val maxCoverBytes = 10L * 1024L * 1024L

        fun saveStreamToFile(input: java.io.InputStream, dest: File, maxBytes: Long = Long.MAX_VALUE): Long {
            var total = 0L
            dest.parentFile?.mkdirs()
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    total += r
                    if (total > maxBytes) {
                        out.close()
                        dest.delete()
                        return -1L
                    }
                    out.write(buf, 0, r)
                }
            }
            return total
        }

        fun isUsefulRomEntry(path: String): Boolean {
            val low = path.lowercase()
            if (low.contains("__macosx/") || low.startsWith(".")) return false
            val base = low.substringAfterLast('/').substringAfterLast('\\')
            if (base.startsWith(".")) return false
            val ext = base.substringAfterLast('.', "")
            if (ext !in batchRomExtensions && ext != "zip") return false
            return true
        }

        fun safeExtractName(entryPath: String, index: Int): String {
            val base = entryPath.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^a-zA-Z0-9._()\\- \\u0600-\\u06FF]"), "_")
                .trim()
                .ifBlank { "game_$index.bin" }
            return "${index}_$base"
        }

        // First try random-access ZipFile via /proc/self/fd (fast and handles large packs cleanly)
        var parsedViaZipFile = false
        runCatching {
            appCtx.contentResolver.openFileDescriptor(zipUri, "r")?.use { pfd ->
                ZipFile("/proc/self/fd/${pfd.fd}").use { zf ->
                    parsedViaZipFile = true
                    var idx = 0
                    val entries = zf.entries()
                    while (entries.hasMoreElements() && idx < maxEntries) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val entryName = entry.name.replace('\\', '/')
                        if (entryName.contains("..")) continue
                        val parentFolder = entryName.substringBeforeLast('/', "")
                        val ext = entryName.substringAfterLast('.', "").lowercase()
                        if (ext in batchImageExtensions && !entryName.lowercase().contains("__macosx/")) {
                            if (entry.size in 128L..maxCoverBytes) {
                                val outFile = File(workDir, "covers/${safeExtractName(entryName, idx)}")
                                val written = zf.getInputStream(entry).use { saveStreamToFile(it, outFile, maxCoverBytes) }
                                if (written >= 128L) {
                                    extractedCovers.add(Triple(outFile, entryName, parentFolder))
                                }
                            }
                            idx++
                        } else if (isUsefulRomEntry(entryName)) {
                            val outFile = File(workDir, "roms/${safeExtractName(entryName, idx)}")
                            val written = zf.getInputStream(entry).use { saveStreamToFile(it, outFile) }
                            if (written > 1024L) {
                                extractedRoms.add(Triple(outFile, entryName, parentFolder))
                            }
                            idx++
                        }
                    }
                }
            }
        }

        if (!parsedViaZipFile) {
            runCatching {
                appCtx.contentResolver.openInputStream(zipUri)?.use { rawIn ->
                    ZipInputStream(rawIn.buffered()).use { zis ->
                        var idx = 0
                        var entry = zis.nextEntry
                        while (entry != null && idx < maxEntries) {
                            if (!entry.isDirectory) {
                                val entryName = entry.name.replace('\\', '/')
                                if (!entryName.contains("..")) {
                                    val parentFolder = entryName.substringBeforeLast('/', "")
                                    val ext = entryName.substringAfterLast('.', "").lowercase()
                                    if (ext in batchImageExtensions && !entryName.lowercase().contains("__macosx/")) {
                                        val outFile = File(workDir, "covers/${safeExtractName(entryName, idx)}")
                                        val written = saveStreamToFile(zis, outFile, maxCoverBytes)
                                        if (written >= 128L) {
                                            extractedCovers.add(Triple(outFile, entryName, parentFolder))
                                        }
                                    } else if (isUsefulRomEntry(entryName)) {
                                        val outFile = File(workDir, "roms/${safeExtractName(entryName, idx)}")
                                        val written = saveStreamToFile(zis, outFile)
                                        if (written > 1024L) {
                                            extractedRoms.add(Triple(outFile, entryName, parentFolder))
                                        }
                                    }
                                    idx++
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
            }
        }

        // Skip duplicate .cue companions if a matching .bin/.img/.iso exists (keep the main playable file; or prefer .chd/.iso/.pbp)
        val nonCueKeys = extractedRoms
            .filter { !it.second.lowercase().endsWith(".cue") }
            .map { "${it.third.lowercase()}|${normalizeBaseKeyForMatch(it.second)}" }
            .toSet()

        val filteredRoms = extractedRoms.filter { (_, entryPath, parent) ->
            val low = entryPath.lowercase()
            if (low.endsWith(".cue")) {
                val key = "${parent.lowercase()}|${normalizeBaseKeyForMatch(entryPath)}"
                key !in nonCueKeys
            } else true
        }

        // If the ZIP actually contained just ONE single game ROM (e.g. a single-game zip), treat the ZIP itself as that game?
        // Only keep extracted items when >= 1 ROM found.
        return filteredRoms.mapIndexed { idx, (romFile, entryPath, parentFolder) ->
            val displayName = entryPath.substringAfterLast('/')
            val folderLeaf = parentFolder.substringAfterLast('/')
            val romKey = normalizeBaseKeyForMatch(displayName)
            val matchedCover = extractedCovers.firstOrNull { (_, cPath, _) ->
                normalizeBaseKeyForMatch(cPath) == romKey
            } ?: if (folderLeaf.isNotBlank()) {
                extractedCovers.firstOrNull { (_, _, cParent) ->
                    cParent.equals(parentFolder, ignoreCase = true)
                }
            } else null
            val detectedPlatform = detectPlatformFromExtensionOrFolder(displayName, parentFolder, defaultPlatform)
            val cleanTitle = cleanGameTitleFromFilename(displayName, folderLeaf)
            BatchDetectedGame(
                id = "zip_${System.currentTimeMillis()}_$idx",
                title = cleanTitle.ifBlank { displayName.substringBeforeLast('.') },
                platform = detectedPlatform,
                romUri = Uri.fromFile(romFile),
                romFileName = displayName,
                romSize = romFile.length(),
                coverUri = matchedCover?.first?.let { Uri.fromFile(it) },
                coverFileName = matchedCover?.second?.substringAfterLast('/').orEmpty(),
                isTempFile = true,
                included = true
            )
        }
    }

    fun extractBatchGamesFromFolder(
        context: Context,
        treeUri: Uri,
        defaultPlatform: String = "ps1"
    ): List<BatchDetectedGame> {
        val appCtx = context.applicationContext ?: context
        val foundRoms = mutableListOf<Triple<Uri, String, String>>() // uri, fileName, folderPath
        val foundSizes = mutableMapOf<String, Long>()
        val foundCovers = mutableListOf<Triple<Uri, String, String>>()
        val maxDepth = 4
        val maxItems = 300

        fun walk(parentDocId: String, folderPath: String, depth: Int) {
            if (depth > maxDepth || (foundRoms.size + foundCovers.size) >= maxItems) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val proj = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            runCatching {
                appCtx.contentResolver.query(childrenUri, proj, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext() && (foundRoms.size + foundCovers.size) < maxItems) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2).orEmpty()
                        val size = if (!cursor.isNull(3)) cursor.getLong(3) else 0L
                        if (name.startsWith(".")) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val nextPath = if (folderPath.isBlank()) name else "$folderPath/$name"
                            walk(docId, nextPath, depth + 1)
                        } else {
                            val ext = name.substringAfterLast('.', "").lowercase()
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            if (ext in batchImageExtensions) {
                                foundCovers.add(Triple(docUri, name, folderPath))
                            } else if (ext in batchRomExtensions || ext == "zip") {
                                foundRoms.add(Triple(docUri, name, folderPath))
                                foundSizes[docUri.toString()] = size
                            }
                        }
                    }
                }
            }
        }

        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        val rootFolderName = rootDocId.substringAfter(':', rootDocId).substringAfterLast('/').trim()
        walk(rootDocId, rootFolderName, 0)

        val nonCueKeys = foundRoms
            .filter { !it.second.lowercase().endsWith(".cue") }
            .map { "${it.third.lowercase()}|${normalizeBaseKeyForMatch(it.second)}" }
            .toSet()

        val filteredRoms = foundRoms.filter { (_, name, folder) ->
            if (name.lowercase().endsWith(".cue")) {
                "${folder.lowercase()}|${normalizeBaseKeyForMatch(name)}" !in nonCueKeys
            } else true
        }

        return filteredRoms.mapIndexed { idx, (uri, name, folderPath) ->
            val folderLeaf = folderPath.substringAfterLast('/')
            val romKey = normalizeBaseKeyForMatch(name)
            val matchedCover = foundCovers.firstOrNull { (_, cName, _) ->
                normalizeBaseKeyForMatch(cName) == romKey
            } ?: foundCovers.firstOrNull { (_, _, cFolder) ->
                cFolder.equals(folderPath, ignoreCase = true)
            }
            val size = foundSizes[uri.toString()] ?: inspectPickedFileNameAndSize(appCtx, uri).second
            val detectedPlatform = detectPlatformFromExtensionOrFolder(name, folderPath, defaultPlatform)
            BatchDetectedGame(
                id = "dir_${System.currentTimeMillis()}_$idx",
                title = cleanGameTitleFromFilename(name, folderLeaf).ifBlank { name.substringBeforeLast('.') },
                platform = detectedPlatform,
                romUri = uri,
                romFileName = name,
                romSize = size,
                coverUri = matchedCover?.first,
                coverFileName = matchedCover?.second.orEmpty(),
                isTempFile = false,
                included = true
            )
        }
    }

    fun extractBatchGamesFromUris(
        context: Context,
        uris: List<Uri>,
        defaultPlatform: String = "ps1"
    ): List<BatchDetectedGame> {
        val appCtx = context.applicationContext ?: context
        val results = mutableListOf<BatchDetectedGame>()
        val looseRoms = mutableListOf<Triple<Uri, String, Long>>()
        val looseCovers = mutableListOf<Pair<Uri, String>>()

        for (uri in uris) {
            val (name, size) = inspectPickedFileNameAndSize(appCtx, uri)
            val ext = name.substringAfterLast('.', "").lowercase()
            when {
                ext in batchImageExtensions -> looseCovers.add(uri to name)
                ext == "zip" -> {
                    val extracted = extractBatchGamesFromZip(appCtx, uri, defaultPlatform)
                    if (extracted.size > 1) {
                        results.addAll(extracted)
                    } else if (extracted.size == 1) {
                        results.add(extracted.first())
                    } else {
                        looseRoms.add(Triple(uri, name, size))
                    }
                }
                ext in batchRomExtensions -> looseRoms.add(Triple(uri, name, size))
            }
        }

        looseRoms.forEachIndexed { idx, (uri, name, size) ->
            val key = normalizeBaseKeyForMatch(name)
            val matchedCover = looseCovers.firstOrNull { (_, cName) -> normalizeBaseKeyForMatch(cName) == key }
            val detectedPlatform = detectPlatformFromExtensionOrFolder(name, "", defaultPlatform)
            results.add(
                BatchDetectedGame(
                    id = "multi_${System.currentTimeMillis()}_$idx",
                    title = cleanGameTitleFromFilename(name).ifBlank { name.substringBeforeLast('.') },
                    platform = detectedPlatform,
                    romUri = uri,
                    romFileName = name,
                    romSize = size,
                    coverUri = matchedCover?.first,
                    coverFileName = matchedCover?.second.orEmpty(),
                    isTempFile = false,
                    included = true
                )
            )
        }
        return results
    }

    fun cleanGameTitleFromFilename(rawName: String, fallbackFolderName: String = ""): String {
        val baseNoExt = rawName.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.', rawName)
            .trim()
        val genericNames = setOf("track01", "track 01", "track_01", "game", "rom", "disc1", "disc 1", "disk1", "cd1", "data", "image", "ps1_file")
        val sourceName = if (baseNoExt.lowercase() in genericNames && fallbackFolderName.isNotBlank()) {
            fallbackFolderName.trim()
        } else {
            baseNoExt
        }
        var cleaned = sourceName
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("\\[[^\\]]*\\]"), " ")
            .replace(Regex("[._]+"), " ")
            .replace(Regex("\\s*-\\s*$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) {
            cleaned = sourceName.replace(Regex("[._]+"), " ").replace(Regex("\\s+"), " ").trim()
        }
        return cleaned.take(100)
    }

    fun extractGameMetadataAndCoverFromRom(
        context: Context,
        romUri: Uri,
        fileName: String
    ): AutoRomMetadataResult {
        val appCtx = context.applicationContext ?: context
        val imageExts = setOf("jpg", "jpeg", "png", "webp")
        var folderHint = ""
        val maxCoverBytes = 10L * 1024L * 1024L

        fun imagePriorityScore(entryName: String): Int {
            val low = entryName.substringAfterLast('/').substringAfterLast('\\').lowercase()
            return when {
                low.contains("cover") || low.contains("front") || low.contains("boxart") || low.contains("box") -> 0
                low.contains("poster") || low.contains("folder") || low.contains("thumb") -> 1
                else -> 2
            }
        }

        fun saveCoverBytes(bytes: ByteArray, suggestedName: String): Pair<Uri, String>? {
            if (bytes.size < 128 || bytes.size > maxCoverBytes) return null
            val ext = suggestedName.substringAfterLast('.', "jpg").lowercase().let {
                if (it in imageExts) it else "jpg"
            }
            val dir = File(appCtx.cacheDir, "auto_covers").apply { if (!exists()) mkdirs() }
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(15)?.forEach {
                runCatching { it.delete() }
            }
            val cleanOutName = "cover_${System.currentTimeMillis()}.$ext"
            val outFile = File(dir, cleanOutName)
            FileOutputStream(outFile).use { it.write(bytes) }
            return Uri.fromFile(outFile) to cleanOutName
        }

        fun copyUriToAutoCover(srcUri: Uri, suggestedName: String): Pair<Uri, String>? {
            return runCatching {
                appCtx.contentResolver.openInputStream(srcUri)?.use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(chunk)
                        if (read == -1) break
                        total += read
                        if (total > maxCoverBytes) return@runCatching null
                        buffer.write(chunk, 0, read)
                    }
                    saveCoverBytes(buffer.toByteArray(), suggestedName)
                }
            }.getOrNull()
        }

        var foundCover: Pair<Uri, String>? = null

        // Derive folder hint from file path / DocumentId
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(appCtx, romUri)) DocumentsContract.getDocumentId(romUri) else null
        }.getOrNull()
        if (!docId.isNullOrBlank()) {
            val pathPart = docId.substringAfter(':', docId).trimEnd('/')
            val parent = pathPart.substringBeforeLast('/', "")
            if (parent.isNotBlank()) {
                folderHint = parent.substringAfterLast('/')
            }
        } else if ("file".equals(romUri.scheme, ignoreCase = true)) {
            folderHint = File(romUri.path.orEmpty()).parentFile?.name.orEmpty()
        }

        // 1) Look inside .zip ROM archives (random-access ZipFile via /proc/self/fd first for instant lookup on 400MB+ files)
        if (fileName.lowercase().endsWith(".zip")) {
            runCatching {
                appCtx.contentResolver.openFileDescriptor(romUri, "r")?.use { pfd ->
                    val fdPath = "/proc/self/fd/${pfd.fd}"
                    ZipFile(fdPath).use { zf ->
                        val best = zf.entries().asSequence()
                            .filter { e ->
                                !e.isDirectory &&
                                    e.size in 128L..maxCoverBytes &&
                                    e.name.substringAfterLast('.', "").lowercase() in imageExts
                            }
                            .minByOrNull { imagePriorityScore(it.name) }
                        if (best != null) {
                            val bytes = zf.getInputStream(best).use { it.readBytes() }
                            foundCover = saveCoverBytes(bytes, best.name.substringAfterLast('/').substringAfterLast('\\'))
                        }
                    }
                }
            }
            if (foundCover == null) {
                // Bounded ZipInputStream fallback only if /proc/self/fd failed (reads up to 64 entries / small archives)
                runCatching {
                    appCtx.contentResolver.openInputStream(romUri)?.use { rawIn ->
                        ZipInputStream(rawIn.buffered()).use { zis ->
                            var checked = 0
                            var entry = zis.nextEntry
                            while (entry != null && checked < 64) {
                                checked++
                                val ext = entry.name.substringAfterLast('.', "").lowercase()
                                if (!entry.isDirectory && ext in imageExts && entry.size <= maxCoverBytes) {
                                    val bytes = zis.readBytes()
                                    foundCover = saveCoverBytes(bytes, entry.name.substringAfterLast('/').substringAfterLast('\\'))
                                    if (foundCover != null) break
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                    }
                }
            }
        }

        // 2) Direct File sibling folder lookup (if file:// or /storage path exposed)
        if (foundCover == null && "file".equals(romUri.scheme, ignoreCase = true)) {
            runCatching {
                val parentDir = File(romUri.path.orEmpty()).parentFile
                if (parentDir != null && parentDir.isDirectory) {
                    val siblingImg = parentDir.listFiles()
                        ?.filter { it.isFile && it.length() in 128L..maxCoverBytes && it.extension.lowercase() in imageExts }
                        ?.minByOrNull { imagePriorityScore(it.name) }
                    if (siblingImg != null) {
                        foundCover = copyUriToAutoCover(Uri.fromFile(siblingImg), siblingImg.name)
                    }
                }
            }
        }

        // 3) External storage sibling folder lookup via docId path OR MediaStore.Images matching same folder
        if (foundCover == null && !docId.isNullOrBlank()) {
            val rawRelPath = docId.substringAfter(':', "")
            val relParent = rawRelPath.substringBeforeLast('/', "")
            if (relParent.isNotBlank()) {
                // Try direct filesystem access first if user granted storage or public Download/Games dir is readable
                runCatching {
                    val candidateDirs = listOf(
                        File("/storage/emulated/0/$relParent"),
                        File(relParent)
                    )
                    for (dir in candidateDirs) {
                        if (dir.isDirectory) {
                            val imgFile = dir.listFiles()
                                ?.filter { it.isFile && it.length() in 128L..maxCoverBytes && it.extension.lowercase() in imageExts }
                                ?.minByOrNull { imagePriorityScore(it.name) }
                            if (imgFile != null) {
                                foundCover = copyUriToAutoCover(Uri.fromFile(imgFile), imgFile.name)
                                if (foundCover != null) break
                            }
                        }
                    }
                }

                // Try MediaStore.Images query filtered to matching RELATIVE_PATH (Android 10+) or DATA prefix
                if (foundCover == null) {
                    runCatching {
                        val proj = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.SIZE)
                        } else {
                            @Suppress("DEPRECATION")
                            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATA, MediaStore.Images.Media.SIZE)
                        }
                        val folderSuffix = "${relParent.trimEnd('/')}/"
                        val matches = mutableListOf<Triple<Uri, String, Int>>()
                        appCtx.contentResolver.query(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            proj,
                            null,
                            null,
                            "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
                        )?.use { c ->
                            val idCol = c.getColumnIndex(MediaStore.Images.Media._ID)
                            val nameCol = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                            val sizeCol = c.getColumnIndex(MediaStore.Images.Media.SIZE)
                            val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                c.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                            } else {
                                @Suppress("DEPRECATION")
                                c.getColumnIndex(MediaStore.Images.Media.DATA)
                            }
                            while (c.moveToNext()) {
                                val pathVal = if (pathCol >= 0) c.getString(pathCol).orEmpty() else ""
                                val isSameFolder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    pathVal.equals(folderSuffix, ignoreCase = true) || pathVal.trimEnd('/').endsWith("/${relParent.substringAfterLast('/')}", ignoreCase = true)
                                } else {
                                    File(pathVal).parentFile?.absolutePath?.endsWith(relParent, ignoreCase = true) == true
                                }
                                if (isSameFolder && idCol >= 0) {
                                    val imgName = if (nameCol >= 0) c.getString(nameCol).orEmpty() else "cover.jpg"
                                    val imgSize = if (sizeCol >= 0) c.getLong(sizeCol) else 1024L
                                    if (imgSize in 128L..maxCoverBytes) {
                                        val contentUri = android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol))
                                        matches.add(Triple(contentUri, imgName, imagePriorityScore(imgName)))
                                    }
                                }
                            }
                        }
                        val bestMatch = matches.minByOrNull { it.third }
                        if (bestMatch != null) {
                            foundCover = copyUriToAutoCover(bestMatch.first, bestMatch.second)
                        }
                    }
                }
            }
        }

        val cleanTitle = cleanGameTitleFromFilename(fileName, folderHint)
        return AutoRomMetadataResult(
            suggestedTitle = cleanTitle,
            coverUri = foundCover?.first,
            coverFileName = foundCover?.second.orEmpty()
        )
    }

    private fun parsePs1Game(context: Context, o: JSONObject): AdminPs1GameItem {
        val rawCover = o.optString("cover_url").ifBlank { o.optString("coverUrl") }
        val rawRom = o.optString("rom_url").ifBlank { o.optString("romUrl") }
        return AdminPs1GameItem(
            id = o.optString("id"),
            title = o.optString("title"),
            description = o.optString("description"),
            coverKey = o.optString("cover_key").ifBlank { o.optString("coverKey") },
            coverUrl = normalizeMediaUrl(context, rawCover),
            romKey = o.optString("rom_key").ifBlank { o.optString("romKey") },
            romUrl = normalizeMediaUrl(context, rawRom),
            fileName = o.optString("file_name").ifBlank { o.optString("fileName") },
            fileSize = o.optLong("file_size", o.optLong("fileSize", 0L)),
            category = o.optString("category", "كلاسيك").ifBlank { "كلاسيك" },
            platform = o.optString("platform", "ps1").trim().lowercase().ifBlank { "ps1" },
            publishedBy = o.optString("published_by").ifBlank { o.optString("publishedBy") },
            createdAt = o.optLong("created_at", o.optLong("createdAt", 0L))
        )
    }

    fun fetchPs1Games(
        context: Context,
        callback: (success: Boolean, games: List<AdminPs1GameItem>, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, emptyList(), "انتهت جلسة المدير")
            return
        }
        val appCtx = context.applicationContext ?: context
        val primaryBase = getBaseUrl(appCtx).trimEnd('/')

        fun runRequest(baseUrl: String, allowFallback: Boolean) {
            val req = Request.Builder()
                .url("$baseUrl/api/admin/ps1-games")
                .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                .addHeader("Cache-Control", "no-cache")
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Admin-App", "true")
                .get()
                .build()

            httpClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && !baseUrl.equals(DEFAULT_BASE_URL, ignoreCase = true)) {
                        runRequest(DEFAULT_BASE_URL, false)
                        return
                    }
                    mainHandler.post { callback(false, emptyList(), "تعذر الاتصال بالخادم: ${e.message ?: "خطأ"}") }
                }

                override fun onResponse(call: Call, response: Response) {
                    val raw = response.use { it.body?.string() ?: "{}" }
                    if (!response.isSuccessful) {
                        if (allowFallback && (response.code == 404 || response.code >= 500) && !baseUrl.equals(DEFAULT_BASE_URL, ignoreCase = true)) {
                            runRequest(DEFAULT_BASE_URL, false)
                            return
                        }
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "تعذر جلب الألعاب (${response.code})" }
                        mainHandler.post { callback(false, emptyList(), err) }
                        return
                    }
                    try {
                        val list = mutableListOf<AdminPs1GameItem>()
                        val arr = JSONObject(raw).optJSONArray("games") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val item = parsePs1Game(appCtx, obj)
                            if (item.id.isNotBlank() && item.title.isNotBlank()) {
                                list.add(item)
                            }
                        }
                        mainHandler.post { callback(true, list, null) }
                    } catch (t: Throwable) {
                        mainHandler.post { callback(false, emptyList(), "بيانات الألعاب غير صالحة: ${t.message ?: "خطأ"}") }
                    }
                }
            })
        }

        runRequest(primaryBase, true)
    }

    fun deletePs1Game(
        context: Context,
        gameId: String,
        callback: (success: Boolean, error: String?) -> Unit
    ) {
        val appCtx = context.applicationContext ?: context
        val token = getAuthToken(appCtx)
        if (token.isNullOrBlank()) {
            callback(false, "انتهت جلسة المدير")
            return
        }
        val primaryBase = getBaseUrl(appCtx).trimEnd('/')

        fun runDelete(baseUrl: String, allowFallback: Boolean) {
            val req = Request.Builder()
                .url("$baseUrl/api/admin/ps1-games/${URLEncoder.encode(gameId, "UTF-8")}")
                .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                .addHeader("Cache-Control", "no-cache")
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Admin-App", "true")
                .delete()
                .build()

            httpClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && !baseUrl.equals(DEFAULT_BASE_URL, ignoreCase = true)) {
                        runDelete(DEFAULT_BASE_URL, false)
                        return
                    }
                    mainHandler.post { callback(false, "تعذر الحذف: ${e.message ?: "خطأ"}") }
                }

                override fun onResponse(call: Call, response: Response) {
                    val raw = response.use { it.body?.string() ?: "{}" }
                    if (response.isSuccessful) {
                        mainHandler.post { callback(true, null) }
                    } else {
                        if (allowFallback && (response.code == 404 || response.code >= 500) && !baseUrl.equals(DEFAULT_BASE_URL, ignoreCase = true)) {
                            runDelete(DEFAULT_BASE_URL, false)
                            return
                        }
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل حذف اللعبة (${response.code})" }
                        mainHandler.post { callback(false, err) }
                    }
                }
            })
        }

        runDelete(primaryBase, true)
    }

    fun publishPs1Game(
        context: Context,
        title: String,
        description: String,
        category: String,
        coverUri: Uri?,
        coverUrlInput: String,
        romUri: Uri?,
        romUrlInput: String,
        onProgress: (percent: Int, sentBytes: Long, totalBytes: Long, stageLabel: String) -> Unit,
        callback: (success: Boolean, game: AdminPs1GameItem?, error: String?) -> Unit,
        platform: String = "ps1"
    ) {
        val appCtx = context.applicationContext ?: context
        val token = getAuthToken(appCtx)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            callback(false, null, "يرجى إدخال اسم اللعبة")
            return
        }
        if (romUri == null && romUrlInput.trim().isEmpty()) {
            callback(false, null, "يرجى اختيار ملف اللعبة أو وضع رابط تحميل مباشر")
            return
        }
        val baseUrl = getBaseUrl(appCtx).trimEnd('/')

        thread(name = "ps1_admin_publish") {
            var activeUploadId = ""
            var activeRomKey = ""

            fun abortMultipartBestEffort() {
                if (activeUploadId.isBlank() || activeRomKey.isBlank()) return
                runCatching {
                    val abortBody = JSONObject().apply {
                        put("rom_key", activeRomKey)
                        put("upload_id", activeUploadId)
                    }
                    val abortReq = Request.Builder()
                        .url("$baseUrl/api/admin/ps1-games/multipart/abort")
                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .post(abortBody.toString().toRequestBody(jsonMediaType))
                        .build()
                    httpClient.newCall(abortReq).execute().close()
                }
            }

            try {
                var uploadedCoverKey = ""
                var resolvedCoverUrl = coverUrlInput.trim()

                // Step 1: Upload cover image to R2 if picked from gallery
                if (coverUri != null) {
                    mainHandler.post { onProgress(2, 0L, 0L, "جاري رفع صورة الغلاف...") }
                    val (coverName, _) = inspectPickedFileNameAndSize(appCtx, coverUri)
                    val coverBytes = appCtx.contentResolver.openInputStream(coverUri)?.use { it.readBytes() }
                        ?: throw IOException("تعذر قراءة صورة الغلاف")
                    val coverReq = Request.Builder()
                        .url("$baseUrl/api/admin/ps1-games/cover")
                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .addHeader("X-File-Name", URLEncoder.encode(coverName, "UTF-8"))
                        .post(coverBytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                        .build()
                    apkUploadClient.newCall(coverReq).execute().use { resp ->
                        val raw = resp.body?.string() ?: "{}"
                        if (!resp.isSuccessful) {
                            val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                                .ifBlank { "فشل رفع صورة الغلاف (${resp.code})" }
                            mainHandler.post { callback(false, null, err) }
                            return@thread
                        }
                        val j = JSONObject(raw)
                        uploadedCoverKey = j.optString("cover_key")
                        resolvedCoverUrl = j.optString("cover_url", resolvedCoverUrl)
                    }
                }

                // Step 2: External ROM URL path (instant save)
                if (romUri == null) {
                    mainHandler.post { onProgress(75, 0L, 0L, "جاري حفظ بيانات اللعبة...") }
                    val cleanRomUrl = romUrlInput.trim()
                    val guessedFileName = cleanRomUrl.substringAfterLast('/').substringBefore('?').ifBlank { "ps1_game.bin" }
                    val body = JSONObject().apply {
                        put("title", cleanTitle)
                        put("description", description.trim())
                        put("category", category.trim().ifBlank { "كلاسيك" })
                        put("platform", platform.trim().lowercase().ifBlank { "ps1" })
                        put("cover_key", uploadedCoverKey)
                        put("cover_url", resolvedCoverUrl)
                        put("rom_url", cleanRomUrl)
                        put("file_name", guessedFileName)
                        put("file_size", 0L)
                    }
                    val req = Request.Builder()
                        .url("$baseUrl/api/admin/ps1-games")
                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .post(body.toString().toRequestBody(jsonMediaType))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string() ?: "{}"
                        if (!resp.isSuccessful) {
                            val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                                .ifBlank { "فشل حفظ اللعبة (${resp.code})" }
                            mainHandler.post { callback(false, null, err) }
                            return@thread
                        }
                        val saved = JSONObject(raw).optJSONObject("game")?.let { parsePs1Game(appCtx, it) }
                        mainHandler.post {
                            onProgress(100, 0L, 0L, "تم النشر بنجاح")
                            callback(true, saved, null)
                        }
                        return@thread
                    }
                }

                // Step 3: Direct ROM file upload to R2 (single for <= 40MB, resilient multipart for > 40MB)
                val (romFileName, romSize) = inspectPickedFileNameAndSize(appCtx, romUri)
                val singleLimit = 40L * 1024L * 1024L

                if (romSize in 1L..singleLimit) {
                    mainHandler.post { onProgress(5, 0L, romSize, "جاري رفع ملف اللعبة...") }
                    val reqBody = object : RequestBody() {
                        override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
                        override fun contentLength(): Long = romSize
                        override fun writeTo(sink: BufferedSink) {
                            val stream = appCtx.contentResolver.openInputStream(romUri)
                                ?: throw IOException("تعذر قراءة ملف اللعبة")
                            stream.use { input ->
                                val buf = ByteArray(64 * 1024)
                                var sent = 0L
                                var lastPct = -1
                                while (true) {
                                    val r = input.read(buf)
                                    if (r == -1) break
                                    sink.write(buf, 0, r)
                                    sent += r
                                    val pct = if (romSize > 0L) ((sent * 95L) / romSize).toInt().coerceIn(5, 98) else 50
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        mainHandler.post { onProgress(pct, sent, romSize, "جاري رفع ملف اللعبة...") }
                                    }
                                }
                            }
                        }
                    }
                    val req = Request.Builder()
                        .url("$baseUrl/api/admin/ps1-games/upload")
                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .addHeader("X-Game-Title", URLEncoder.encode(cleanTitle, "UTF-8"))
                        .addHeader("X-Game-Description", URLEncoder.encode(description.trim(), "UTF-8"))
                        .addHeader("X-Game-Category", URLEncoder.encode(category.trim().ifBlank { "كلاسيك" }, "UTF-8"))
                        .addHeader("X-Game-Platform", URLEncoder.encode(platform.trim().lowercase().ifBlank { "ps1" }, "UTF-8"))
                        .addHeader("X-Cover-Key", URLEncoder.encode(uploadedCoverKey, "UTF-8"))
                        .addHeader("X-Cover-Url", URLEncoder.encode(resolvedCoverUrl, "UTF-8"))
                        .addHeader("X-File-Name", URLEncoder.encode(romFileName, "UTF-8"))
                        .post(reqBody)
                        .build()

                    apkUploadClient.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string() ?: "{}"
                        if (!resp.isSuccessful) {
                            val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                                .ifBlank { "فشل رفع ملف اللعبة (${resp.code})" }
                            mainHandler.post { callback(false, null, err) }
                            return@thread
                        }
                        val saved = JSONObject(raw).optJSONObject("game")?.let { parsePs1Game(appCtx, it) }
                        mainHandler.post {
                            onProgress(100, romSize, romSize, "تم النشر بنجاح")
                            callback(true, saved, null)
                        }
                        return@thread
                    }
                } else {
                    // Resilient R2 Multipart upload for large PS1 ISOs/BINs/CHDs/ZIPs (400MB+)
                    mainHandler.post { onProgress(4, 0L, romSize, "جاري تهيئة رفع الملف الكبير...") }
                    val startBody = JSONObject().apply {
                        put("title", cleanTitle)
                        put("file_name", romFileName)
                    }
                    val startReq = Request.Builder()
                        .url("$baseUrl/api/admin/ps1-games/multipart/start")
                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .post(startBody.toString().toRequestBody(jsonMediaType))
                        .build()

                    var gameId = ""
                    var resolvedFileName = romFileName
                    apkUploadClient.newCall(startReq).execute().use { resp ->
                        val raw = resp.body?.string() ?: "{}"
                        if (!resp.isSuccessful) {
                            val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                                .ifBlank { "فشل بدء رفع اللعبة (${resp.code})" }
                            mainHandler.post { callback(false, null, err) }
                            return@thread
                        }
                        val j = JSONObject(raw)
                        activeUploadId = j.optString("upload_id")
                        activeRomKey = j.optString("rom_key")
                        gameId = j.optString("game_id")
                        resolvedFileName = j.optString("file_name", romFileName)
                    }

                    // 8 MB part size (> 5 MB R2 minimum, much safer over mobile networks)
                    val partSize = 8 * 1024 * 1024
                    val partsArr = JSONArray()
                    var totalSent = 0L
                    val estimatedTotalParts = if (romSize > 0L) ((romSize + partSize - 1) / partSize).toInt().coerceAtLeast(1) else 0
                    val input = appCtx.contentResolver.openInputStream(romUri)
                        ?: throw IOException("تعذر قراءة ملف اللعبة")
                    input.use { stream ->
                        val buf = ByteArray(partSize)
                        var partNumber = 1
                        while (true) {
                            var filled = 0
                            while (filled < partSize) {
                                val r = stream.read(buf, filled, partSize - filled)
                                if (r == -1) break
                                filled += r
                            }
                            if (filled <= 0) break

                            var partSuccess = false
                            var lastPartErr = "فشل رفع الجزء $partNumber"
                            val partUrl = "$baseUrl/api/admin/ps1-games/multipart/part?romKey=${URLEncoder.encode(activeRomKey, "UTF-8")}&uploadId=${URLEncoder.encode(activeUploadId, "UTF-8")}&partNumber=$partNumber"

                            for (attempt in 1..3) {
                                try {
                                    val partBody = buf.toRequestBody("application/octet-stream".toMediaTypeOrNull(), 0, filled)
                                    val partReq = Request.Builder()
                                        .url(partUrl)
                                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                                        .addHeader("Authorization", "Bearer $token")
                                        .addHeader("X-Admin-App", "true")
                                        .post(partBody)
                                        .build()
                                    apkUploadClient.newCall(partReq).execute().use { pResp ->
                                        val pRaw = pResp.body?.string() ?: "{}"
                                        if (pResp.isSuccessful) {
                                            val pj = JSONObject(pRaw)
                                            partsArr.put(JSONObject().apply {
                                                put("partNumber", pj.optInt("partNumber", partNumber))
                                                put("etag", pj.optString("etag"))
                                            })
                                            partSuccess = true
                                        } else {
                                            val err = runCatching { JSONObject(pRaw).optString("error") }.getOrNull().orEmpty()
                                                .ifBlank { "فشل رفع الجزء $partNumber (${pResp.code})" }
                                            lastPartErr = err
                                            if (pResp.code in 400..499 && pResp.code != 408 && pResp.code != 429) {
                                                throw IOException(err)
                                            }
                                        }
                                    }
                                    if (partSuccess) break
                                } catch (e: IOException) {
                                    lastPartErr = e.message ?: lastPartErr
                                    if (attempt >= 3) break
                                }
                                runCatching { Thread.sleep((800L * attempt)) }
                            }

                            if (!partSuccess) {
                                abortMultipartBestEffort()
                                mainHandler.post { callback(false, null, lastPartErr) }
                                return@thread
                            }

                            totalSent += filled
                            val pct = if (romSize > 0L) ((totalSent * 95L) / romSize).toInt().coerceIn(5, 96) else 50
                            val stageText = if (estimatedTotalParts > 0) {
                                "جاري رفع الجزء $partNumber من $estimatedTotalParts..."
                            } else {
                                "جاري رفع أجزاء اللعبة ($partNumber)..."
                            }
                            mainHandler.post { onProgress(pct, totalSent, romSize, stageText) }
                            partNumber++
                        }
                    }

                    if (partsArr.length() == 0 || totalSent < 1024L) {
                        abortMultipartBestEffort()
                        mainHandler.post { callback(false, null, "ملف اللعبة فارغ أو تعذر قراءته") }
                        return@thread
                    }

                    mainHandler.post { onProgress(98, totalSent, totalSent, "جاري تثبيت وحفظ اللعبة في المتجر...") }

                    val completeJson = JSONObject().apply {
                        put("rom_key", activeRomKey)
                        put("upload_id", activeUploadId)
                        put("game_id", gameId)
                        put("title", cleanTitle)
                        put("description", description.trim())
                        put("category", category.trim().ifBlank { "كلاسيك" })
                        put("platform", platform.trim().lowercase().ifBlank { "ps1" })
                        put("cover_key", uploadedCoverKey)
                        put("cover_url", resolvedCoverUrl)
                        put("file_name", resolvedFileName)
                        put("file_size", totalSent)
                        put("parts", partsArr)
                    }

                    var completedSaved: AdminPs1GameItem? = null
                    var completeSuccess = false
                    var lastCompleteErr = "فشل إتمام حفظ اللعبة"

                    for (attempt in 1..3) {
                        try {
                            val completeReq = Request.Builder()
                                .url("$baseUrl/api/admin/ps1-games/multipart/complete")
                                .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                                .addHeader("Authorization", "Bearer $token")
                                .addHeader("X-Admin-App", "true")
                                .post(completeJson.toString().toRequestBody(jsonMediaType))
                                .build()
                            apkUploadClient.newCall(completeReq).execute().use { cResp ->
                                val raw = cResp.body?.string() ?: "{}"
                                if (cResp.isSuccessful) {
                                    completedSaved = JSONObject(raw).optJSONObject("game")?.let { parsePs1Game(appCtx, it) }
                                    completeSuccess = true
                                } else {
                                    lastCompleteErr = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                                        .ifBlank { "فشل إتمام رفع اللعبة (${cResp.code})" }
                                    if (cResp.code in 400..499 && cResp.code != 408 && cResp.code != 429) {
                                        throw IOException(lastCompleteErr)
                                    }
                                }
                            }
                            if (completeSuccess) break
                        } catch (e: IOException) {
                            lastCompleteErr = e.message ?: lastCompleteErr
                            if (attempt >= 3) break
                        }
                        runCatching { Thread.sleep(1000L * attempt) }
                    }

                    if (!completeSuccess) {
                        abortMultipartBestEffort()
                        mainHandler.post { callback(false, null, lastCompleteErr) }
                        return@thread
                    }

                    mainHandler.post {
                        onProgress(100, totalSent, totalSent, "تم النشر بنجاح")
                        callback(true, completedSaved, null)
                    }
                }
            } catch (t: Throwable) {
                abortMultipartBestEffort()
                mainHandler.post {
                    callback(false, null, "خطأ أثناء إضافة اللعبة: ${t.message ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    data class FastPublishResult(
        val success: Boolean,
        val game: AdminPs1GameItem? = null,
        val error: String? = null,
        val cancelled: Boolean = false
    )

    private fun isNetworkAvailableNow(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            true
        }
    }

    private fun waitForNetworkBriefly(context: Context, cancelFlag: AtomicBoolean, maxWaitMs: Long = 45_000L): Boolean {
        val start = System.currentTimeMillis()
        while (!cancelFlag.get() && (System.currentTimeMillis() - start) < maxWaitMs) {
            if (isNetworkAvailableNow(context)) return true
            runCatching { Thread.sleep(1500L) }
        }
        return isNetworkAvailableNow(context)
    }

    /**
     * High-speed, background-resilient game uploader called from AdminUploadForegroundService.
     * - For files > 30 MB: uses 10 MB R2 multipart chunks with 3 concurrent worker threads (~3x faster, <=30MB peak RAM).
     * - Random-access FileChannel reads when URI is seekable (zero temp copy); safe sequential fallback otherwise.
     * - Retries each chunk up to 6 times with exponential backoff and brief network-recovery wait.
     * - Only aborts the R2 multipart session on explicit user cancellation or permanent non-retryable failure.
     */
    fun publishPs1GameFastBlocking(
        context: Context,
        title: String,
        description: String,
        category: String,
        platform: String,
        coverUri: Uri?,
        coverUrlInput: String,
        romUri: Uri?,
        romUrlInput: String,
        cancelFlag: AtomicBoolean,
        onProgress: (percent: Int, sentBytes: Long, totalBytes: Long, stageLabel: String, speedBps: Long, etaSec: Long) -> Unit
    ): FastPublishResult {
        val appCtx = context.applicationContext ?: context
        val token = getAuthToken(appCtx) ?: return FastPublishResult(false, error = "انتهت جلسة المدير")
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return FastPublishResult(false, error = "يرجى إدخال اسم اللعبة")
        if (romUri == null && romUrlInput.trim().isEmpty()) {
            return FastPublishResult(false, error = "يرجى اختيار ملف اللعبة أو وضع رابط تحميل مباشر")
        }
        val baseUrl = getBaseUrl(appCtx).trimEnd('/')

        var activeUploadId = ""
        var activeRomKey = ""

        fun abortMultipartBestEffort() {
            if (activeUploadId.isBlank() || activeRomKey.isBlank()) return
            runCatching {
                val abortBody = JSONObject().apply {
                    put("rom_key", activeRomKey)
                    put("upload_id", activeUploadId)
                }
                val abortReq = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-games/multipart/abort")
                    .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .post(abortBody.toString().toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(abortReq).execute().close()
            }
        }

        val uploadStartedMs = System.currentTimeMillis()
        fun emitProgress(pct: Int, sent: Long, total: Long, stage: String) {
            val elapsedMs = (System.currentTimeMillis() - uploadStartedMs).coerceAtLeast(1L)
            val speedBps = if (sent > 0L) (sent * 1000L) / elapsedMs else 0L
            val etaSec = if (speedBps > 0L && total > sent) (total - sent) / speedBps else -1L
            mainHandler.post { onProgress(pct, sent, total, stage, speedBps, etaSec) }
        }

        try {
            if (cancelFlag.get()) return FastPublishResult(false, cancelled = true, error = "تم إلغاء الرفع")

            var uploadedCoverKey = ""
            var resolvedCoverUrl = coverUrlInput.trim()

            // Step 1: Cover upload
            if (coverUri != null) {
                emitProgress(2, 0L, 0L, "جاري رفع صورة الغلاف...")
                val (coverName, _) = inspectPickedFileNameAndSize(appCtx, coverUri)
                val coverBytes = appCtx.contentResolver.openInputStream(coverUri)?.use { it.readBytes() }
                    ?: return FastPublishResult(false, error = "تعذر قراءة صورة الغلاف")
                val coverReq = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-games/cover")
                    .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-File-Name", URLEncoder.encode(coverName, "UTF-8"))
                    .post(coverBytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                    .build()
                apkUploadClient.newCall(coverReq).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع صورة الغلاف (${resp.code})" }
                        return FastPublishResult(false, error = err)
                    }
                    val j = JSONObject(raw)
                    uploadedCoverKey = j.optString("cover_key")
                    resolvedCoverUrl = j.optString("cover_url", resolvedCoverUrl)
                }
            }

            if (cancelFlag.get()) return FastPublishResult(false, cancelled = true, error = "تم إلغاء الرفع")

            // Step 2: External URL (instant save)
            if (romUri == null) {
                emitProgress(75, 0L, 0L, "جاري حفظ بيانات اللعبة...")
                val cleanRomUrl = romUrlInput.trim()
                val guessedFileName = cleanRomUrl.substringAfterLast('/').substringBefore('?').ifBlank { "ps1_game.bin" }
                val body = JSONObject().apply {
                    put("title", cleanTitle)
                    put("description", description.trim())
                    put("category", category.trim().ifBlank { "كلاسيك" })
                    put("platform", platform.trim().lowercase().ifBlank { "ps1" })
                    put("cover_key", uploadedCoverKey)
                    put("cover_url", resolvedCoverUrl)
                    put("rom_url", cleanRomUrl)
                    put("file_name", guessedFileName)
                    put("file_size", 0L)
                }
                val req = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-games")
                    .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل حفظ اللعبة (${resp.code})" }
                        return FastPublishResult(false, error = err)
                    }
                    val saved = JSONObject(raw).optJSONObject("game")?.let { parsePs1Game(appCtx, it) }
                    emitProgress(100, 0L, 0L, "تم النشر بنجاح")
                    return FastPublishResult(true, game = saved)
                }
            }

            // Step 3: ROM upload (single request for <= 30 MB, fast parallel multipart for > 30 MB)
            val (romFileName, inspectedSize) = inspectPickedFileNameAndSize(appCtx, romUri)
            val singleLimit = 30L * 1024L * 1024L
            val progressStartMs = System.currentTimeMillis()
            fun emitRomProgress(pct: Int, sent: Long, total: Long, stage: String) {
                val elapsedMs = (System.currentTimeMillis() - progressStartMs).coerceAtLeast(1L)
                val speedBps = if (sent > 0L) (sent * 1000L) / elapsedMs else 0L
                val etaSec = if (speedBps > 0L && total > sent) (total - sent) / speedBps else -1L
                mainHandler.post { onProgress(pct, sent, total, stage, speedBps, etaSec) }
            }

            if (inspectedSize in 1L..singleLimit) {
                emitRomProgress(5, 0L, inspectedSize, "جاري رفع ملف اللعبة...")
                val reqBody = object : RequestBody() {
                    override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
                    override fun contentLength(): Long = inspectedSize
                    override fun writeTo(sink: BufferedSink) {
                        val stream = appCtx.contentResolver.openInputStream(romUri)
                            ?: throw IOException("تعذر قراءة ملف اللعبة")
                        stream.use { input ->
                            val buf = ByteArray(128 * 1024)
                            var sent = 0L
                            var lastPostMs = 0L
                            while (true) {
                                if (cancelFlag.get()) throw IOException("تم إلغاء الرفع")
                                val r = input.read(buf)
                                if (r == -1) break
                                sink.write(buf, 0, r)
                                sent += r
                                val now = System.currentTimeMillis()
                                if (now - lastPostMs >= 300L || sent == inspectedSize) {
                                    lastPostMs = now
                                    val pct = ((sent * 96L) / inspectedSize).toInt().coerceIn(5, 98)
                                    emitRomProgress(pct, sent, inspectedSize, "جاري رفع ملف اللعبة...")
                                }
                            }
                        }
                    }
                }
                val req = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-games/upload")
                    .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-Game-Title", URLEncoder.encode(cleanTitle, "UTF-8"))
                    .addHeader("X-Game-Description", URLEncoder.encode(description.trim(), "UTF-8"))
                    .addHeader("X-Game-Category", URLEncoder.encode(category.trim().ifBlank { "كلاسيك" }, "UTF-8"))
                    .addHeader("X-Game-Platform", URLEncoder.encode(platform.trim().lowercase().ifBlank { "ps1" }, "UTF-8"))
                    .addHeader("X-Cover-Key", URLEncoder.encode(uploadedCoverKey, "UTF-8"))
                    .addHeader("X-Cover-Url", URLEncoder.encode(resolvedCoverUrl, "UTF-8"))
                    .addHeader("X-File-Name", URLEncoder.encode(romFileName, "UTF-8"))
                    .post(reqBody)
                    .build()

                fastMultipartUploadClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع ملف اللعبة (${resp.code})" }
                        return FastPublishResult(false, error = err, cancelled = cancelFlag.get())
                    }
                    val saved = JSONObject(raw).optJSONObject("game")?.let { parsePs1Game(appCtx, it) }
                    emitRomProgress(100, inspectedSize, inspectedSize, "تم النشر بنجاح")
                    return FastPublishResult(true, game = saved)
                }
            }

            // Large file path: High-Speed Parallel R2 Multipart Upload (3 workers × 10 MB = 30 MB peak RAM)
            emitRomProgress(3, 0L, inspectedSize, "جاري تهيئة الرفع السريع...")
            val startBody = JSONObject().apply {
                put("title", cleanTitle)
                put("file_name", romFileName)
            }
            val startReq = Request.Builder()
                .url("$baseUrl/api/admin/ps1-games/multipart/start")
                .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Admin-App", "true")
                .post(startBody.toString().toRequestBody(jsonMediaType))
                .build()

            var gameId = ""
            var resolvedFileName = romFileName
            fastMultipartUploadClient.newCall(startReq).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل بدء رفع اللعبة (${resp.code})" }
                    return FastPublishResult(false, error = err)
                }
                val j = JSONObject(raw)
                activeUploadId = j.optString("upload_id")
                activeRomKey = j.optString("rom_key")
                gameId = j.optString("game_id")
                resolvedFileName = j.optString("file_name", romFileName)
            }

            val partSize = 10 * 1024 * 1024 // 10 MB per chunk (> 5 MB R2 minimum)
            val concurrency = 3
            val totalUploadedBytes = AtomicLong(0L)
            val completedParts = AtomicInteger(0)
            val fatalError = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val partsSyncList = java.util.Collections.synchronizedList(mutableListOf<Pair<Int, String>>())

            // Helper: upload one chunk with up to 6 retries + backoff + brief network-recovery wait
            fun uploadSinglePart(partNumber: Int, data: ByteArray, length: Int, totalPartsEstimate: Int): Boolean {
                val partUrl = "$baseUrl/api/admin/ps1-games/multipart/part?romKey=${URLEncoder.encode(activeRomKey, "UTF-8")}&uploadId=${URLEncoder.encode(activeUploadId, "UTF-8")}&partNumber=$partNumber"
                var lastErr = "فشل رفع الجزء $partNumber"
                val maxAttempts = 6
                val backoffs = longArrayOf(1000L, 2000L, 4000L, 7000L, 10000L, 15000L)

                for (attempt in 1..maxAttempts) {
                    if (cancelFlag.get() || fatalError.get() != null) return false
                    if (!isNetworkAvailableNow(appCtx)) {
                        emitRomProgress(
                            if (inspectedSize > 0L) ((totalUploadedBytes.get() * 95L) / inspectedSize).toInt().coerceIn(3, 96) else 50,
                            totalUploadedBytes.get(),
                            inspectedSize,
                            "بانتظار عودة الشبكة لإكمال الجزء $partNumber..."
                        )
                        if (!waitForNetworkBriefly(appCtx, cancelFlag, 60_000L)) {
                            lastErr = "انقطع الاتصال بالإنترنت أثناء رفع الجزء $partNumber"
                            break
                        }
                    }
                    try {
                        val partBody = data.toRequestBody("application/octet-stream".toMediaTypeOrNull(), 0, length)
                        val partReq = Request.Builder()
                            .url(partUrl)
                            .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                            .addHeader("Authorization", "Bearer $token")
                            .addHeader("X-Admin-App", "true")
                            .post(partBody)
                            .build()
                        fastMultipartUploadClient.newCall(partReq).execute().use { pResp ->
                            val pRaw = pResp.body?.string() ?: "{}"
                            if (pResp.isSuccessful) {
                                val pj = JSONObject(pRaw)
                                val etag = pj.optString("etag")
                                if (etag.isNotBlank()) {
                                    partsSyncList.add(pj.optInt("partNumber", partNumber) to etag)
                                    val sentNow = totalUploadedBytes.addAndGet(length.toLong())
                                    val doneParts = completedParts.incrementAndGet()
                                    val pct = if (inspectedSize > 0L) ((sentNow * 95L) / inspectedSize).toInt().coerceIn(4, 96) else 50
                                    val stage = if (totalPartsEstimate > 0) {
                                        "رفع سريع متوازٍ ($doneParts/$totalPartsEstimate)"
                                    } else {
                                        "رفع سريع متوازٍ ($doneParts جزء)"
                                    }
                                    emitRomProgress(pct, sentNow, inspectedSize, stage)
                                    return true
                                } else {
                                    lastErr = "استجابة غير مكتملة للجزء $partNumber"
                                }
                            } else {
                                val err = runCatching { JSONObject(pRaw).optString("error") }.getOrNull().orEmpty()
                                    .ifBlank { "فشل رفع الجزء $partNumber (${pResp.code})" }
                                lastErr = err
                                if (pResp.code in 400..499 && pResp.code != 408 && pResp.code != 429) {
                                    fatalError.compareAndSet(null, err)
                                    return false
                                }
                            }
                        }
                    } catch (e: IOException) {
                        lastErr = e.message ?: lastErr
                    } catch (t: Throwable) {
                        lastErr = t.message ?: t.javaClass.simpleName
                    }
                    if (attempt < maxAttempts && !cancelFlag.get() && fatalError.get() == null) {
                        runCatching { Thread.sleep(backoffs[(attempt - 1).coerceIn(0, backoffs.lastIndex)]) }
                    }
                }
                fatalError.compareAndSet(null, lastErr)
                return false
            }

            // Detect if ROM URI supports fast random-access FileChannel reads for parallel uploading
            var usedRandomAccess = false
            val pfd = runCatching { appCtx.contentResolver.openFileDescriptor(romUri, "r") }.getOrNull()
            val fdSize = pfd?.statSize ?: -1L
            val actualSize = if (fdSize > 0L) fdSize else inspectedSize

            if (pfd != null && actualSize > 0L) {
                val canSeek = runCatching {
                    FileInputStream(pfd.fileDescriptor).use { fis ->
                        val ch = fis.channel
                        ch.position(0)
                        ch.size() > 0L
                    }
                }.getOrDefault(false)
                pfd.close()

                if (canSeek) {
                    usedRandomAccess = true
                    val totalParts = ((actualSize + partSize - 1L) / partSize).toInt().coerceAtLeast(1)
                    val nextPartIdx = AtomicInteger(0)
                    val executor = Executors.newFixedThreadPool(concurrency)
                    val futures = mutableListOf<Future<*>>()
                    try {
                        repeat(concurrency) {
                            futures.add(executor.submit {
                                val workerPfd = appCtx.contentResolver.openFileDescriptor(romUri, "r")
                                    ?: run {
                                        fatalError.compareAndSet(null, "تعذر قراءة ملف اللعبة بالتوازي")
                                        return@submit
                                    }
                                workerPfd.use { wp ->
                                    FileInputStream(wp.fileDescriptor).use { fis ->
                                        val ch = fis.channel
                                        val chunkBuf = ByteArray(partSize)
                                        while (!cancelFlag.get() && fatalError.get() == null) {
                                            val idx = nextPartIdx.getAndIncrement()
                                            if (idx >= totalParts) break
                                            val partNumber = idx + 1
                                            val offset = idx.toLong() * partSize.toLong()
                                            val expectedLen = minOf(partSize.toLong(), actualSize - offset).toInt()
                                            if (expectedLen <= 0) break

                                            var filled = 0
                                            val bb = ByteBuffer.wrap(chunkBuf, 0, expectedLen)
                                            while (filled < expectedLen) {
                                                val read = ch.read(bb, offset + filled)
                                                if (read <= 0) break
                                                filled += read
                                            }
                                            if (filled <= 0) {
                                                fatalError.compareAndSet(null, "تعذر قراءة الجزء $partNumber")
                                                break
                                            }
                                            if (!uploadSinglePart(partNumber, chunkBuf, filled, totalParts)) break
                                        }
                                    }
                                }
                            })
                        }
                        futures.forEach { f -> runCatching { f.get() } }
                    } finally {
                        executor.shutdownNow()
                    }
                }
            } else {
                runCatching { pfd?.close() }
            }

            // Fallback sequential streaming reader (100% compatible with non-seekable SAF providers)
            if (!usedRandomAccess && fatalError.get() == null && !cancelFlag.get()) {
                val estimatedParts = if (inspectedSize > 0L) ((inspectedSize + partSize - 1L) / partSize).toInt().coerceAtLeast(1) else 0
                val stream = appCtx.contentResolver.openInputStream(romUri)
                    ?: return run {
                        abortMultipartBestEffort()
                        FastPublishResult(false, error = "تعذر قراءة ملف اللعبة")
                    }
                stream.use { input ->
                    val buf = ByteArray(partSize)
                    var partNumber = 1
                    while (!cancelFlag.get() && fatalError.get() == null) {
                        var filled = 0
                        while (filled < partSize) {
                            val r = input.read(buf, filled, partSize - filled)
                            if (r == -1) break
                            filled += r
                        }
                        if (filled <= 0) break
                        if (!uploadSinglePart(partNumber, buf, filled, estimatedParts)) break
                        partNumber++
                    }
                }
            }

            if (cancelFlag.get()) {
                abortMultipartBestEffort()
                return FastPublishResult(false, cancelled = true, error = "تم إلغاء الرفع")
            }
            val errFound = fatalError.get()
            if (errFound != null) {
                abortMultipartBestEffort()
                return FastPublishResult(false, error = errFound)
            }

            val totalSent = totalUploadedBytes.get()
            if (partsSyncList.isEmpty() || totalSent < 1024L) {
                abortMultipartBestEffort()
                return FastPublishResult(false, error = "ملف اللعبة فارغ أو تعذر قراءته")
            }

            // Sort parts ascending by partNumber (required by Cloudflare R2 CompleteMultipartUpload)
            val sortedParts = partsSyncList.sortedBy { it.first }
            val partsArr = JSONArray()
            for ((pn, etag) in sortedParts) {
                partsArr.put(JSONObject().apply {
                    put("partNumber", pn)
                    put("etag", etag)
                })
            }

            emitRomProgress(98, totalSent, totalSent, "جاري تثبيت وحفظ اللعبة في المتجر...")
            val completeJson = JSONObject().apply {
                put("rom_key", activeRomKey)
                put("upload_id", activeUploadId)
                put("game_id", gameId)
                put("title", cleanTitle)
                put("description", description.trim())
                put("category", category.trim().ifBlank { "كلاسيك" })
                put("platform", platform.trim().lowercase().ifBlank { "ps1" })
                put("cover_key", uploadedCoverKey)
                put("cover_url", resolvedCoverUrl)
                put("file_name", resolvedFileName)
                put("file_size", totalSent)
                put("parts", partsArr)
            }

            var completedSaved: AdminPs1GameItem? = null
            var completeOk = false
            var lastCompleteErr = "فشل إتمام حفظ اللعبة"
            for (attempt in 1..4) {
                if (cancelFlag.get()) {
                    abortMultipartBestEffort()
                    return FastPublishResult(false, cancelled = true, error = "تم إلغاء الرفع")
                }
                try {
                    val completeReq = Request.Builder()
                        .url("$baseUrl/api/admin/ps1-games/multipart/complete")
                        .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .post(completeJson.toString().toRequestBody(jsonMediaType))
                        .build()
                    fastMultipartUploadClient.newCall(completeReq).execute().use { cResp ->
                        val raw = cResp.body?.string() ?: "{}"
                        if (cResp.isSuccessful) {
                            completedSaved = JSONObject(raw).optJSONObject("game")?.let { parsePs1Game(appCtx, it) }
                            completeOk = true
                        } else {
                            lastCompleteErr = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                                .ifBlank { "فشل إتمام رفع اللعبة (${cResp.code})" }
                            if (cResp.code in 400..499 && cResp.code != 408 && cResp.code != 429) {
                                abortMultipartBestEffort()
                                return FastPublishResult(false, error = lastCompleteErr)
                            }
                        }
                    }
                    if (completeOk) break
                } catch (e: IOException) {
                    lastCompleteErr = e.message ?: lastCompleteErr
                }
                runCatching { Thread.sleep(1500L * attempt) }
            }

            if (!completeOk) {
                abortMultipartBestEffort()
                return FastPublishResult(false, error = lastCompleteErr)
            }

            emitRomProgress(100, totalSent, totalSent, "تم النشر بنجاح")
            return FastPublishResult(true, game = completedSaved)
        } catch (t: Throwable) {
            if (cancelFlag.get()) {
                abortMultipartBestEffort()
                return FastPublishResult(false, cancelled = true, error = "تم إلغاء الرفع")
            }
            abortMultipartBestEffort()
            return FastPublishResult(false, error = "خطأ أثناء إضافة اللعبة: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun fetchR2StorageStats(
        context: Context,
        forceRefresh: Boolean = false,
        callback: (success: Boolean, stats: AdminR2StorageStats?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val suffix = if (forceRefresh) "?refresh=1" else ""
        val req = Request.Builder()
            .url("$baseUrl/api/admin/r2-storage$suffix")
            .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .get()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "تعذر قراءة مساحة Cloudflare R2: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "تعذر قراءة مساحة Cloudflare R2 (${resp.code})" }
                        mainHandler.post { callback(false, null, err) }
                        return
                    }
                    val parsed = runCatching {
                        val j = JSONObject(raw)
                        AdminR2StorageStats(
                            usedBytes = j.optLong("used_bytes", 0L),
                            freeLimitBytes = j.optLong("free_limit_bytes", 10L * 1024L * 1024L * 1024L),
                            remainingBytes = j.optLong("remaining_bytes", 10L * 1024L * 1024L * 1024L),
                            usedPercent = j.optDouble("used_percent", 0.0).toFloat().coerceIn(0f, 100f),
                            objectCount = j.optInt("object_count", 0),
                            gamesBytes = j.optLong("games_bytes", 0L),
                            gamesCount = j.optInt("games_count", 0),
                            assetsBytes = j.optLong("assets_bytes", 0L),
                            assetsCount = j.optInt("assets_count", 0),
                            otherBytes = j.optLong("other_bytes", 0L),
                            otherCount = j.optInt("other_count", 0),
                            truncated = j.optBoolean("truncated", false),
                            updatedAt = j.optLong("updated_at", 0L)
                        )
                    }.getOrNull()
                    mainHandler.post {
                        if (parsed != null) callback(true, parsed, null)
                        else callback(false, null, "استجابة غير صالحة لمساحة R2")
                    }
                }
            }
        })
    }

    private fun parsePs1Config(context: Context, o: JSONObject): com.almahala.admin.model.AdminPs1EmulatorConfig {
        return com.almahala.admin.model.AdminPs1EmulatorConfig(
            biosKey = o.optString("bios_key"),
            biosUrl = normalizeMediaUrl(context, o.optString("bios_url")),
            biosFileName = o.optString("bios_file_name"),
            biosFileSize = o.optLong("bios_file_size", 0L),
            coreKey = o.optString("core_key"),
            coreUrl = normalizeMediaUrl(context, o.optString("core_url")),
            coreFileName = o.optString("core_file_name"),
            coreFileSize = o.optLong("core_file_size", 0L),
            autoSyncBios = o.optBoolean("auto_sync_bios", true),
            audioEnabled = o.optBoolean("audio_enabled", true),
            defaultVolume = o.optDouble("default_volume", 1.0).toFloat().coerceIn(0f, 1f),
            frameSkip = o.optInt("frame_skip", 0).coerceIn(0, 4),
            hapticsDefault = o.optBoolean("haptics_default", true),
            updatedBy = o.optString("updated_by"),
            updatedAt = o.optLong("updated_at", 0L)
        )
    }

    fun fetchPs1Config(
        context: Context,
        callback: (success: Boolean, config: com.almahala.admin.model.AdminPs1EmulatorConfig?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val req = Request.Builder()
            .url("$baseUrl/api/admin/ps1-config")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .get()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "تعذر جلب إعدادات المحاكي: ${e.message ?: "خطأ"}") }
            }
            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "تعذر جلب الإعدادات (${response.code})" }
                    mainHandler.post { callback(false, null, err) }
                    return
                }
                val parsed = runCatching {
                    JSONObject(raw).optJSONObject("config")?.let { parsePs1Config(context, it) }
                }.getOrNull()
                mainHandler.post { callback(true, parsed ?: com.almahala.admin.model.AdminPs1EmulatorConfig(), null) }
            }
        })
    }

    fun savePs1Config(
        context: Context,
        biosUrl: String,
        coreUrl: String,
        autoSyncBios: Boolean,
        audioEnabled: Boolean,
        defaultVolume: Float,
        frameSkip: Int,
        hapticsDefault: Boolean,
        callback: (success: Boolean, config: com.almahala.admin.model.AdminPs1EmulatorConfig?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val body = JSONObject().apply {
            put("bios_url", biosUrl.trim())
            put("core_url", coreUrl.trim())
            put("auto_sync_bios", autoSyncBios)
            put("audio_enabled", audioEnabled)
            put("default_volume", defaultVolume.coerceIn(0f, 1f).toDouble())
            put("frame_skip", frameSkip.coerceIn(0, 4))
            put("haptics_default", hapticsDefault)
        }
        val req = Request.Builder()
            .url("$baseUrl/api/admin/ps1-config")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "فشل حفظ الإعدادات: ${e.message ?: "خطأ"}") }
            }
            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل حفظ الإعدادات (${response.code})" }
                    mainHandler.post { callback(false, null, err) }
                    return
                }
                val parsed = runCatching {
                    JSONObject(raw).optJSONObject("config")?.let { parsePs1Config(context, it) }
                }.getOrNull()
                mainHandler.post { callback(true, parsed, null) }
            }
        })
    }

    fun uploadPs1Bios(
        context: Context,
        biosUri: Uri,
        callback: (success: Boolean, config: com.almahala.admin.model.AdminPs1EmulatorConfig?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        thread(name = "ps1_bios_upload") {
            try {
                val (fileName, _) = inspectPickedFileNameAndSize(context, biosUri)
                val bytes = context.contentResolver.openInputStream(biosUri)?.use { it.readBytes() }
                    ?: throw IOException("تعذر قراءة ملف BIOS")
                val req = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-config/bios/upload")
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-File-Name", URLEncoder.encode(fileName.ifBlank { "SCPH1001.BIN" }, "UTF-8"))
                    .post(bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                    .build()
                apkUploadClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع ملف BIOS (${resp.code})" }
                        mainHandler.post { callback(false, null, err) }
                        return@thread
                    }
                    val parsed = runCatching {
                        JSONObject(raw).optJSONObject("config")?.let { parsePs1Config(context, it) }
                    }.getOrNull()
                    mainHandler.post { callback(true, parsed, null) }
                }
            } catch (t: Throwable) {
                mainHandler.post { callback(false, null, "خطأ أثناء رفع BIOS: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun deletePs1Bios(
        context: Context,
        callback: (success: Boolean, config: com.almahala.admin.model.AdminPs1EmulatorConfig?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val req = Request.Builder()
            .url("$baseUrl/api/admin/ps1-config/bios")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .delete()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "فشل حذف ملف BIOS: ${e.message ?: "خطأ"}") }
            }
            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل حذف ملف BIOS (${response.code})" }
                    mainHandler.post { callback(false, null, err) }
                    return
                }
                val parsed = runCatching {
                    JSONObject(raw).optJSONObject("config")?.let { parsePs1Config(context, it) }
                }.getOrNull()
                mainHandler.post { callback(true, parsed, null) }
            }
        })
    }

    fun uploadPs1Core(
        context: Context,
        coreUri: Uri,
        onProgress: (percent: Int) -> Unit,
        callback: (success: Boolean, config: com.almahala.admin.model.AdminPs1EmulatorConfig?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        thread(name = "ps1_core_upload") {
            try {
                val (fileName, fileSize) = inspectPickedFileNameAndSize(context, coreUri)
                val reqBody = object : RequestBody() {
                    override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
                    override fun contentLength(): Long = if (fileSize > 0L) fileSize else -1L
                    override fun writeTo(sink: BufferedSink) {
                        val stream = context.contentResolver.openInputStream(coreUri)
                            ?: throw IOException("تعذر قراءة ملف المحرك")
                        stream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sent = 0L
                            var lastPct = -1
                            while (true) {
                                val r = input.read(buf)
                                if (r == -1) break
                                sink.write(buf, 0, r)
                                sent += r
                                val pct = if (fileSize > 0L) ((sent * 98L) / fileSize).toInt().coerceIn(2, 98) else 50
                                if (pct != lastPct) {
                                    lastPct = pct
                                    mainHandler.post { onProgress(pct) }
                                }
                            }
                        }
                    }
                }
                val req = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-config/core/upload")
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-File-Name", URLEncoder.encode(fileName.ifBlank { "pcsx_rearmed_libretro_android.so.zip" }, "UTF-8"))
                    .post(reqBody)
                    .build()
                apkUploadClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع ملف المحرك (${resp.code})" }
                        mainHandler.post { callback(false, null, err) }
                        return@thread
                    }
                    val parsed = runCatching {
                        JSONObject(raw).optJSONObject("config")?.let { parsePs1Config(context, it) }
                    }.getOrNull()
                    mainHandler.post {
                        onProgress(100)
                        callback(true, parsed, null)
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post { callback(false, null, "خطأ أثناء رفع المحرك: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    // =========================================================================
    // MULTI-CONSOLE EMULATORS REGISTRY (PS1, Sega, SNES, NES, GBA, Custom)
    // =========================================================================
    private fun parseEmulatorItem(context: Context, o: JSONObject): com.almahala.admin.model.AdminEmulatorItem {
        val rawCore = o.optString("core_url")
        val rawBios = o.optString("bios_url")
        return com.almahala.admin.model.AdminEmulatorItem(
            id = o.optString("id").trim().lowercase(),
            name = o.optString("name"),
            shortName = o.optString("short_name").ifBlank { o.optString("id").uppercase() },
            coreFileName = o.optString("core_file_name"),
            coreKey = o.optString("core_key"),
            coreUrl = normalizeMediaUrl(context, rawCore),
            coreFileSize = o.optLong("core_file_size", 0L),
            biosKey = o.optString("bios_key"),
            biosUrl = normalizeMediaUrl(context, rawBios),
            biosFileName = o.optString("bios_file_name"),
            biosFileSize = o.optLong("bios_file_size", 0L),
            extensions = o.optString("extensions"),
            accentColor = o.optString("accent_color", "#2563EB").ifBlank { "#2563EB" },
            requiresBios = o.optBoolean("requires_bios", false),
            enabled = o.optBoolean("enabled", true),
            isBuiltin = o.optBoolean("is_builtin", false),
            updatedAt = o.optLong("updated_at", 0L)
        )
    }

    fun fetchEmulators(
        context: Context,
        callback: (success: Boolean, emulators: List<com.almahala.admin.model.AdminEmulatorItem>, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, emptyList(), "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val req = Request.Builder()
            .url("$baseUrl/api/admin/emulators")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .get()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, emptyList(), "تعذر جلب المحاكيات: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل جلب المحاكيات (${response.code})" }
                    mainHandler.post { callback(false, emptyList(), err) }
                    return
                }
                val list = runCatching {
                    val arr = JSONObject(raw).optJSONArray("emulators") ?: org.json.JSONArray()
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let { parseEmulatorItem(context, it) }
                    }
                }.getOrDefault(emptyList())
                mainHandler.post { callback(true, list, null) }
            }
        })
    }

    fun saveEmulator(
        context: Context,
        id: String,
        name: String,
        shortName: String,
        coreFileName: String,
        coreUrl: String,
        extensions: String,
        requiresBios: Boolean,
        enabled: Boolean,
        callback: (success: Boolean, emulator: com.almahala.admin.model.AdminEmulatorItem?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val payload = JSONObject().apply {
            put("id", id.trim().lowercase())
            put("name", name.trim())
            put("short_name", shortName.trim().ifBlank { id.trim().uppercase() })
            put("core_file_name", coreFileName.trim())
            put("core_url", coreUrl.trim())
            put("extensions", extensions.trim())
            put("requires_bios", requiresBios)
            put("enabled", enabled)
        }
        val req = Request.Builder()
            .url("$baseUrl/api/admin/emulators")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "تعذر حفظ المحاكي: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل حفظ المحاكي (${response.code})" }
                    mainHandler.post { callback(false, null, err) }
                    return
                }
                val parsed = runCatching {
                    JSONObject(raw).optJSONObject("emulator")?.let { parseEmulatorItem(context, it) }
                }.getOrNull()
                mainHandler.post { callback(true, parsed, null) }
            }
        })
    }

    fun uploadEmulatorAsset(
        context: Context,
        emulatorId: String,
        isCore: Boolean,
        fileUri: Uri,
        onProgress: (percent: Int) -> Unit,
        callback: (success: Boolean, emulator: com.almahala.admin.model.AdminEmulatorItem?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, null, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val segment = if (isCore) "core" else "bios"
        thread(name = "emu_asset_upload_$emulatorId") {
            try {
                val (fileName, fileSize) = inspectPickedFileNameAndSize(context, fileUri)
                val reqBody = object : RequestBody() {
                    override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
                    override fun contentLength(): Long = if (fileSize > 0L) fileSize else -1L
                    override fun writeTo(sink: BufferedSink) {
                        val stream = context.contentResolver.openInputStream(fileUri)
                            ?: throw IOException("تعذر قراءة الملف المختار")
                        stream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var sent = 0L
                            var lastPct = -1
                            while (true) {
                                val r = input.read(buf)
                                if (r == -1) break
                                sink.write(buf, 0, r)
                                sent += r
                                val pct = if (fileSize > 0L) ((sent * 98L) / fileSize).toInt().coerceIn(2, 98) else 50
                                if (pct != lastPct) {
                                    lastPct = pct
                                    mainHandler.post { onProgress(pct) }
                                }
                            }
                        }
                    }
                }
                val req = Request.Builder()
                    .url("$baseUrl/api/admin/emulators/${URLEncoder.encode(emulatorId, "UTF-8")}/$segment/upload")
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-File-Name", URLEncoder.encode(fileName.ifBlank { "${emulatorId}_$segment.bin" }, "UTF-8"))
                    .post(reqBody)
                    .build()
                apkUploadClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع الملف (${resp.code})" }
                        mainHandler.post { callback(false, null, err) }
                        return@thread
                    }
                    val parsed = runCatching {
                        JSONObject(raw).optJSONObject("emulator")?.let { parseEmulatorItem(context, it) }
                    }.getOrNull()
                    mainHandler.post {
                        onProgress(100)
                        callback(true, parsed, null)
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post { callback(false, null, "خطأ أثناء رفع الملف: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun deleteEmulator(
        context: Context,
        emulatorId: String,
        callback: (success: Boolean, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            callback(false, "انتهت جلسة المدير")
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val req = Request.Builder()
            .url("$baseUrl/api/admin/emulators/${URLEncoder.encode(emulatorId, "UTF-8")}")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .delete()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر حذف المحاكي: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (response.isSuccessful) {
                    mainHandler.post { callback(true, null) }
                } else {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل حذف المحاكي (${response.code})" }
                    mainHandler.post { callback(false, err) }
                }
            }
        })
    }

    /**
     * Reads `assets/cores/cores_manifest.json` bundled inside the Admin APK, ensures each
     * emulator profile is registered on the server, and uploads every bundled `.so.zip`
     * core binary directly to Cloudflare R2 with the matching `X-Core-Abi` header.
     */
    fun syncBundledCoresToServer(
        context: Context,
        onProgress: (percent: Int, label: String) -> Unit,
        callback: (success: Boolean, uploadedCount: Int, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, 0, "انتهت جلسة المدير") }
            return
        }
        val appCtx = context.applicationContext
        val baseUrl = getBaseUrl(appCtx).trimEnd('/')
        thread(name = "sync_bundled_cores") {
            try {
                val manifestRaw = appCtx.assets.open("cores/cores_manifest.json").bufferedReader().use { it.readText() }
                val emulatorsArr = JSONObject(manifestRaw).optJSONArray("emulators") ?: JSONArray()

                data class UploadTask(
                    val emuId: String,
                    val shortName: String,
                    val abi: String,
                    val assetPath: String,
                    val fileName: String
                )

                val tasks = mutableListOf<UploadTask>()
                for (i in 0 until emulatorsArr.length()) {
                    val emu = emulatorsArr.optJSONObject(i) ?: continue
                    val id = emu.optString("id").trim().lowercase()
                    val shortName = emu.optString("short_name", id.uppercase())
                    val bundled = emu.optJSONObject("bundled_assets") ?: continue
                    val abiKeys = bundled.keys()
                    while (abiKeys.hasNext()) {
                        val abi = abiKeys.next()
                        val info = bundled.optJSONObject(abi) ?: continue
                        val assetPath = info.optString("asset_path").trim()
                        if (assetPath.isNotBlank()) {
                            val fileName = assetPath.substringAfterLast('/')
                            tasks.add(UploadTask(id, shortName, abi, assetPath, fileName))
                        }
                    }
                }

                if (tasks.isEmpty()) {
                    mainHandler.post { callback(false, 0, "لم يتم العثور على ملفات أنوية مدمجة") }
                    return@thread
                }

                // Register/sync all 10 emulator metadata entries first so uploads attach cleanly
                val totalSteps = emulatorsArr.length() + tasks.size
                var completedSteps = 0

                for (i in 0 until emulatorsArr.length()) {
                    val emu = emulatorsArr.optJSONObject(i) ?: continue
                    val id = emu.optString("id").trim().lowercase()
                    val name = emu.optString("name", id.uppercase())
                    val shortName = emu.optString("short_name", id.uppercase())
                    val coreFile = emu.optString("core_file_name")
                    val coreUrlTemplate = emu.optString("core_url_template")
                    val extensions = emu.optString("extensions")
                    val accentColor = emu.optString("accent_color", "#2563EB")
                    val requiresBios = emu.optBoolean("requires_bios", false)

                    val pct = ((completedSteps * 100) / totalSteps).coerceIn(1, 95)
                    mainHandler.post { onProgress(pct, "تهيئة تعريف المحاكي: $shortName...") }

                    val payload = JSONObject().apply {
                        put("id", id)
                        put("name", name)
                        put("short_name", shortName)
                        put("core_file_name", coreFile)
                        put("core_url", coreUrlTemplate)
                        put("extensions", extensions)
                        put("accent_color", accentColor)
                        put("requires_bios", requiresBios)
                        put("enabled", true)
                    }
                    val regReq = Request.Builder()
                        .url("$baseUrl/api/admin/emulators")
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .post(payload.toString().toRequestBody(jsonMediaType))
                        .build()
                    runCatching { httpClient.newCall(regReq).execute().use { } }
                    completedSteps++
                }

                var uploadedCount = 0
                var lastErr: String? = null
                for (task in tasks) {
                    val pct = ((completedSteps * 100) / totalSteps).coerceIn(5, 98)
                    mainHandler.post { onProgress(pct, "رفع ${task.shortName} (${task.abi})...") }
                    try {
                        val bytes = appCtx.assets.open(task.assetPath).use { it.readBytes() }
                        val body = bytes.toRequestBody("application/zip".toMediaTypeOrNull())
                        val req = Request.Builder()
                            .url("$baseUrl/api/admin/emulators/${URLEncoder.encode(task.emuId, "UTF-8")}/core/upload")
                            .addHeader("Authorization", "Bearer $token")
                            .addHeader("X-Admin-App", "true")
                            .addHeader("X-Core-Abi", task.abi)
                            .addHeader("X-File-Name", URLEncoder.encode(task.fileName, "UTF-8"))
                            .post(body)
                            .build()
                        apkUploadClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                uploadedCount++
                            } else {
                                val raw = resp.body?.string() ?: "{}"
                                lastErr = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                                    .orEmpty()
                                    .ifBlank { "فشل رفع ${task.shortName} (${task.abi}): ${resp.code}" }
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = "تعذر رفع ${task.shortName} (${task.abi}): ${e.message ?: "خطأ شبكة"}"
                    }
                    completedSteps++
                }

                mainHandler.post {
                    onProgress(100, "اكتمل الرفع ($uploadedCount/${tasks.size})")
                    if (uploadedCount > 0) {
                        callback(true, uploadedCount, if (uploadedCount < tasks.size) lastErr else null)
                    } else {
                        callback(false, 0, lastErr ?: "فشل رفع الملفات المدمجة للسيرفر")
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    callback(false, 0, "خطأ أثناء قراءة المحاكيات المدمجة: ${t.message ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    /**
     * Triggers `POST /api/admin/emulators/sync-all` so Cloudflare Worker mirrors all 10 official
     * Libretro Android cores (including PSP & Arcade) directly from buildbot.libretro.com into R2.
     */
    fun syncAllEmulatorsServerSide(
        context: Context,
        callback: (success: Boolean, syncedCount: Int, emulators: List<com.almahala.admin.model.AdminEmulatorItem>, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, 0, emptyList(), "انتهت جلسة المدير") }
            return
        }
        val baseUrl = getBaseUrl(context).trimEnd('/')
        val req = Request.Builder()
            .url("$baseUrl/api/admin/emulators/sync-all")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Admin-App", "true")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        apkUploadClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, 0, emptyList(), "تعذر المزامنة من السيرفر: ${e.message}") }
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "فشل مزامنة المحاكيات (${response.code})" }
                    mainHandler.post { callback(false, 0, emptyList(), err) }
                    return
                }
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                val syncedArr = json.optJSONArray("synced") ?: JSONArray()
                var syncedOk = 0
                for (i in 0 until syncedArr.length()) {
                    if (syncedArr.optJSONObject(i)?.optBoolean("ok", false) == true) syncedOk++
                }
                val emuArr = json.optJSONArray("emulators") ?: JSONArray()
                val emuList = (0 until emuArr.length()).mapNotNull { i ->
                    emuArr.optJSONObject(i)?.let { parseEmulatorItem(context, it) }
                }
                mainHandler.post { callback(true, syncedOk, emuList, null) }
            }
        })
    }

    data class BundledBiosInfo(
        val id: String,
        val status: String,
        val license: String,
        val description: String,
        val optionalRetailNote: String,
        val uploadFileName: String,
        val fileCount: Int
    )

    fun loadBundledBiosStatus(context: Context): Map<String, BundledBiosInfo> {
        return runCatching {
            val raw = context.applicationContext.assets.open("bios/bios_manifest.json")
                .bufferedReader().use { it.readText() }
            val arr = JSONObject(raw).optJSONArray("emulators") ?: JSONArray()
            val map = LinkedHashMap<String, BundledBiosInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim().lowercase()
                if (id.isBlank()) continue
                val filesArr = o.optJSONArray("files") ?: JSONArray()
                map[id] = BundledBiosInfo(
                    id = id,
                    status = o.optString("status", "not_required"),
                    license = o.optString("license"),
                    description = o.optString("description"),
                    optionalRetailNote = o.optString("optional_retail_note"),
                    uploadFileName = o.optString("upload_file_name"),
                    fileCount = filesArr.length()
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    /**
     * Uploads the legally bundled MIT-licensed PCSX-Redux `openbios.bin` (512 KB)
     * to the global PS1 configuration endpoint (`POST /api/admin/ps1-config/bios/upload`).
     */
    fun uploadBundledPs1OpenBios(
        context: Context,
        callback: (success: Boolean, config: com.almahala.admin.model.AdminPs1EmulatorConfig?, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, null, "انتهت جلسة المدير") }
            return
        }
        val appCtx = context.applicationContext
        val baseUrl = getBaseUrl(appCtx).trimEnd('/')
        thread(name = "ps1_bundled_openbios_upload") {
            try {
                val bytes = appCtx.assets.open("bios/ps1/openbios.bin").use { it.readBytes() }
                val req = Request.Builder()
                    .url("$baseUrl/api/admin/ps1-config/bios/upload")
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Admin-App", "true")
                    .addHeader("X-File-Name", URLEncoder.encode("openbios.bin", "UTF-8"))
                    .post(bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                    .build()
                apkUploadClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty()
                            .ifBlank { "فشل رفع OpenBIOS (${resp.code})" }
                        mainHandler.post { callback(false, null, err) }
                        return@thread
                    }
                    val cfg = runCatching {
                        JSONObject(raw).optJSONObject("config")?.let { parsePs1Config(appCtx, it) }
                    }.getOrNull()
                    val emuReq = Request.Builder()
                        .url("$baseUrl/api/admin/emulators/ps1/bios/upload")
                        .addHeader("Authorization", "Bearer $token")
                        .addHeader("X-Admin-App", "true")
                        .addHeader("X-File-Name", URLEncoder.encode("openbios.bin", "UTF-8"))
                        .post(bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                        .build()
                    runCatching { apkUploadClient.newCall(emuReq).execute().use { } }
                    mainHandler.post { callback(true, cfg, null) }
                }
            } catch (t: Throwable) {
                mainHandler.post { callback(false, null, "تعذر رفع OpenBIOS المدمج: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    /**
     * Reads `assets/bios/bios_manifest.json` and uploads every bundled open-source BIOS file
     * (`ps1/openbios.bin`, `gba/gba_bios.bin`, and `gbc/gb_bios.bin`+`gbc_bios.bin` packed as a zip)
     * directly to Cloudflare R2 via `POST /api/admin/emulators/:id/bios/upload`.
     */
    fun syncBundledBiosToServer(
        context: Context,
        onProgress: (percent: Int, label: String) -> Unit,
        callback: (success: Boolean, uploadedCount: Int, error: String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrBlank()) {
            mainHandler.post { callback(false, 0, "انتهت جلسة المدير") }
            return
        }
        val appCtx = context.applicationContext
        val baseUrl = getBaseUrl(appCtx).trimEnd('/')
        thread(name = "sync_bundled_bios") {
            try {
                val manifestRaw = appCtx.assets.open("bios/bios_manifest.json").bufferedReader().use { it.readText() }
                val emulatorsArr = JSONObject(manifestRaw).optJSONArray("emulators") ?: JSONArray()

                data class BiosUploadTask(
                    val emuId: String,
                    val shortName: String,
                    val uploadFileName: String,
                    val assetPaths: List<Pair<String, String>>
                )

                val tasks = mutableListOf<BiosUploadTask>()
                for (i in 0 until emulatorsArr.length()) {
                    val emu = emulatorsArr.optJSONObject(i) ?: continue
                    val filesArr = emu.optJSONArray("files") ?: continue
                    if (filesArr.length() == 0) continue
                    val id = emu.optString("id").trim().lowercase()
                    val shortName = emu.optString("short_name", id.uppercase())
                    val uploadName = emu.optString("upload_file_name").ifBlank { "${id}_bios.bin" }
                    val paths = mutableListOf<Pair<String, String>>()
                    for (j in 0 until filesArr.length()) {
                        val fObj = filesArr.optJSONObject(j) ?: continue
                        val ap = fObj.optString("asset_path").trim()
                        val fn = fObj.optString("file_name").trim().ifBlank { ap.substringAfterLast('/') }
                        if (ap.isNotBlank()) paths.add(ap to fn)
                    }
                    if (paths.isNotEmpty()) {
                        tasks.add(BiosUploadTask(id, shortName, uploadName, paths))
                    }
                }

                if (tasks.isEmpty()) {
                    mainHandler.post { callback(false, 0, "لم يتم العثور على ملفات BIOS مدمجة") }
                    return@thread
                }

                var uploadedCount = 0
                var lastErr: String? = null
                for ((idx, task) in tasks.withIndex()) {
                    val pct = (((idx) * 100) / tasks.size).coerceIn(5, 95)
                    mainHandler.post { onProgress(pct, "رفع BIOS لـ ${task.shortName} (${task.uploadFileName})...") }
                    try {
                        val payloadBytes: ByteArray
                        val contentType: String
                        if (task.assetPaths.size == 1 && !task.uploadFileName.endsWith(".zip", true)) {
                            payloadBytes = appCtx.assets.open(task.assetPaths[0].first).use { it.readBytes() }
                            contentType = "application/octet-stream"
                        } else {
                            val baos = java.io.ByteArrayOutputStream()
                            java.util.zip.ZipOutputStream(baos).use { zos ->
                                for ((ap, fn) in task.assetPaths) {
                                    val entryBytes = appCtx.assets.open(ap).use { it.readBytes() }
                                    zos.putNextEntry(java.util.zip.ZipEntry(fn))
                                    zos.write(entryBytes)
                                    zos.closeEntry()
                                }
                            }
                            payloadBytes = baos.toByteArray()
                            contentType = "application/zip"
                        }

                        val req = Request.Builder()
                            .url("$baseUrl/api/admin/emulators/${URLEncoder.encode(task.emuId, "UTF-8")}/bios/upload")
                            .addHeader("Authorization", "Bearer $token")
                            .addHeader("X-Admin-App", "true")
                            .addHeader("X-File-Name", URLEncoder.encode(task.uploadFileName, "UTF-8"))
                            .post(payloadBytes.toRequestBody(contentType.toMediaTypeOrNull()))
                            .build()
                        apkUploadClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                uploadedCount++
                                if (task.emuId == "ps1") {
                                    val cfgReq = Request.Builder()
                                        .url("$baseUrl/api/admin/ps1-config/bios/upload")
                                        .addHeader("Authorization", "Bearer $token")
                                        .addHeader("X-Admin-App", "true")
                                        .addHeader("X-File-Name", URLEncoder.encode(task.uploadFileName, "UTF-8"))
                                        .post(payloadBytes.toRequestBody(contentType.toMediaTypeOrNull()))
                                        .build()
                                    runCatching { apkUploadClient.newCall(cfgReq).execute().use { } }
                                }
                            } else {
                                val raw = resp.body?.string() ?: "{}"
                                lastErr = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                                    .orEmpty()
                                    .ifBlank { "فشل رفع BIOS لـ ${task.shortName} (${resp.code})" }
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = "تعذر رفع BIOS لـ ${task.shortName}: ${e.message ?: "خطأ شبكة"}"
                    }
                }

                mainHandler.post {
                    onProgress(100, "اكتمل رفع ملفات BIOS ($uploadedCount/${tasks.size})")
                    if (uploadedCount > 0) {
                        callback(true, uploadedCount, if (uploadedCount < tasks.size) lastErr else null)
                    } else {
                        callback(false, 0, lastErr ?: "فشل رفع ملفات BIOS المدمجة")
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    callback(false, 0, "خطأ أثناء قراءة ملفات BIOS المدمجة: ${t.message ?: t.javaClass.simpleName}")
                }
            }
        }
    }
}
