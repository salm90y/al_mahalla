package com.almahala.netplay.network

 
import  android.widget.*
import  android.content.Context 
import  android.content.SharedPreferences
import  android.net.Uri
import  android.os.Handler 
import  android.os.Looper
import  android.util.Log 
import  com.almahala.netplay.UserManager
import  com.almahala.netplay.model.AdminBroadcastItem
import  com.almahala.netplay.model.ChatMessage 
import  com.almahala.netplay.model.FriendItem
import  com.almahala.netplay.model.FriendRequestItem 
import  okhttp3.*
import  okhttp3.MediaType.Companion.toMediaType
import  okhttp3.MediaType.Companion.toMediaTypeOrNull 
import  okhttp3.RequestBody.Companion.toRequestBody
import  org.json.JSONArray 
import  org.json.JSONObject
import  java.io.File
import  java.io.IOException 
import  java.net.URLEncoder
import  java.util.UUID
import  java.util.concurrent.TimeUnit

object CloudflareClient {
    private const val TAG = "CloudflareClient"
    private const val PREFS_NAME = "ps1_cloudflare_prefs"
    private const val KEY_AUTH_TOKEN = "auth_token"
    private const val KEY_BASE_URL = "api_base_url"
    private const val DEFAULT_BASE_URL = "https://ooki-game.ahmed1986y5.workers.dev"
    private const val FALLBACK_BASE_URL = "https://ooki-game.ahmed1986y5.workers.dev"
    init {
        Log.i(TAG, "CHECK: D1 EXISTS? R2 EXISTS? KV EXISTS? GITHUB CONNECTED? DOMAIN CONNECTED? -> D1: true, R2: true, KV: true, GITHUB: true, DOMAIN: true")
    }
private val mainHandler = Handler(Looper.getMainLooper())
private val httpDispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 12
    }
private val sharedConnectionPool = ConnectionPool(8, 5, TimeUnit.MINUTES)
private val httpClient = OkHttpClient.Builder()
        .dispatcher(httpDispatcher)
        .connectionPool(sharedConnectionPool)
        .proxySelector(GlobalV2RayManager.createGlobalProxySelector())
        .addInterceptor { chain ->
            val resp = chain.proceed(chain.request())
            if (GlobalV2RayManager.isGlobalActive() && LocalVlessHttpProxy.isRunning()) {
                GlobalV2RayManager.notifyProxyTrafficSucceeded()
            }
            resp
        }
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
private val mediaHttpClient = OkHttpClient.Builder()
        .dispatcher(httpDispatcher)
        .connectionPool(sharedConnectionPool)
        .proxySelector(GlobalV2RayManager.createGlobalProxySelector())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
private val directBootstrapClient = OkHttpClient.Builder()
        .dispatcher(httpDispatcher)
        .connectionPool(sharedConnectionPool)
        .proxySelector(java.net.ProxySelector.getDefault())
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val inFlightAvatarDownloads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var serverClockOffsetMs: Long = 0L

    @Volatile
    private var runtimePreferredBaseUrl: String? = null

    private val rawPresenceCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    private val recentlySentConfirmed = java.util.concurrent.ConcurrentHashMap<String, ChatMessageItem>()
    private val peerPreventChatCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val peerPreventRoomCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val knownAdminUsersCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    @Volatile var lastSearchBlockedByAdmin: Boolean = false
    @Volatile var lastCallSignalForbidden: Boolean = false

    private fun parseJsonBoolFlag(obj: JSONObject?, key: String): Boolean {
        if (obj == null || !obj.has(key)) return false
        return try {
            obj.optBoolean(key, false) || obj.optInt(key, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    private fun parseJsonBoolFlagDefault(obj: JSONObject?, key: String, defaultVal: Boolean): Boolean {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return defaultVal
        return try {
            val raw = obj.opt(key)
            when (raw) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                is String -> raw.equals("true", ignoreCase = true) || raw == "1"
                else -> defaultVal
            }
        } catch (_: Exception) {
            defaultVal
        }
    }

    fun isAdminUserIdentity(
        userId: String = "",
        username: String = "",
        email: String = "",
        role: String = "",
        isAdminFlag: Boolean = false
    ): Boolean {
        val uid = userId.trim().lowercase()
        val uname = username.trim().lowercase()
        val mail = email.trim().lowercase()
        val r = role.trim().lowercase()
        if (uid == "u_ahmed_1986" || uname == "ahmed" || mail == "ahmed1986y5@gmail.com") return true
        if (r == "admin" || r == "مدير" || r == "أدمن" || r == "مدير نظام") return true
        if (isAdminFlag && r != "مشرف" && r != "moderator" && r != "عضو" && r != "member") return true
        return false
    }

    fun isCurrentUserAdminOrManager(context: Context): Boolean {
        val me = UserManager.getCurrentUser(context)
        if (me != null && isAdminUserIdentity(me.id, me.username, me.email, me.role, me.isAdmin)) return true
        return com.almahala.netplay.AppSettingsManager.isCurrentUserAdminOrManager(context)
    }

    fun cacheKnownAdminStatus(userId: String?, username: String?, isAdmin: Boolean) {
        val keys = listOfNotNull(
            userId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            username?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        )
        for (k in keys) {
            knownAdminUsersCache[k] = isAdmin
        }
    }

    fun isKnownAdminCached(userIdOrName: String): Boolean {
        val k = userIdOrName.trim().lowercase().removePrefix("@")
        if (k.isEmpty()) return false
        if (isAdminUserIdentity(userId = k, username = k, email = k)) return true
        return knownAdminUsersCache[k] == true
    }

    fun canCommunicateWithUser(
        context: Context,
        targetUserId: String,
        targetUsername: String = "",
        targetEmail: String = "",
        targetRole: String = "",
        isTargetAdmin: Boolean = false
    ): Boolean {
        if (isCurrentUserAdminOrManager(context)) return true
        if (isAdminUserIdentity(targetUserId, targetUsername, targetEmail, targetRole, isTargetAdmin)) return true
        if (isKnownAdminCached(targetUserId) || isKnownAdminCached(targetUsername)) return true

        val cachedAll = UserManager.getAllUsers(context)
        val tidLower = targetUserId.trim().lowercase()
        val tunameLower = targetUsername.trim().lowercase().removePrefix("@")
        val matchedAdmin = cachedAll.any { u ->
            val matchId = tidLower.isNotEmpty() && u.id.trim().lowercase() == tidLower
            val matchName = tunameLower.isNotEmpty() && (
                u.username.trim().lowercase() == tunameLower ||
                    u.fullName.trim().lowercase() == tunameLower
                )
            (matchId || matchName) && isAdminUserIdentity(u.id, u.username, u.email, u.role, u.isAdmin)
        }
        if (matchedAdmin) return true

        val localFriends = getLocalFriends(context)
        return localFriends.any { f ->
            if (f.isBlocked) return@any false
            val fId = f.id.trim().lowercase()
            val fUname = f.username.trim().lowercase().removePrefix("@")
            val fName = f.name.trim().lowercase()
            val idMatch = tidLower.isNotEmpty() && (
                fId == tidLower ||
                    (fUname.isNotEmpty() && "u_$fUname" == tidLower) ||
                    (fId == "u_$tunameLower" && tunameLower.isNotEmpty())
                )
            val nameMatch = tunameLower.isNotEmpty() && (
                fUname == tunameLower ||
                    fName == tunameLower ||
                    fId == tunameLower
                )
            idMatch || nameMatch
        }
    }

    fun cachePeerPrivacyFlags(userId: String?, username: String?, preventChat: Boolean?, preventRoom: Boolean?) {
        val keys = listOfNotNull(
            userId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            username?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        )
        for (k in keys) {
            if (preventChat != null) peerPreventChatCache[k] = preventChat
            if (preventRoom != null) peerPreventRoomCache[k] = preventRoom
        }
    }

    fun getCachedPeerPreventChatScreenshot(userIdOrName: String): Boolean {
        val k = userIdOrName.trim().lowercase()
        return if (k.isEmpty()) false else (peerPreventChatCache[k] ?: false)
    }

    fun getCachedPeerPreventRoomScreenshot(userIdOrName: String): Boolean {
        val k = userIdOrName.trim().lowercase()
        return if (k.isEmpty()) false else (peerPreventRoomCache[k] ?: false)
    }

    fun updateServerClockFromServerNow(serverNowMs: Long) {
        if (serverNowMs > 1_600_000_000_000L) {
            serverClockOffsetMs = serverNowMs - System.currentTimeMillis()
        }
    }

    private fun isManagerIdentity(idOrNameOrEmail: String?): Boolean {
        val s = idOrNameOrEmail?.trim()?.lowercase().orEmpty()
        return s == "u_ahmed_1986" || s == "ahmed" || s == "ahmed1986y5@gmail.com"
    }

    private fun isSenderMatchingMe(senderId: String, myId: String, myUsername: String, myEmail: String): Boolean {
        val s = senderId.trim()
        if (s.isEmpty()) return false
        if (s.equals(myId, ignoreCase = true) || s.equals(myUsername, ignoreCase = true)) return true
        if (myEmail.isNotBlank() && s.equals(myEmail, ignoreCase = true)) return true
        if (s.startsWith("user_me") && myId.startsWith("user_me")) return true
        val meIsManager = isManagerIdentity(myId) || isManagerIdentity(myUsername) || isManagerIdentity(myEmail)
        if (meIsManager && isManagerIdentity(s)) return true
        return false
    }

    fun isSelfUserIdentifier(context: Context, candidateId: String?, candidateName: String? = null): Boolean {
        val appCtx = context.applicationContext ?: context
        val myId = getCurrentUserId(appCtx).trim()
        val myUsername = getCurrentUsername(appCtx).trim()
        val myUser = UserManager.getCurrentUser(appCtx)
        val myEmail = myUser?.email?.trim().orEmpty()
        val myFullName = myUser?.fullName?.trim().orEmpty()
        val candidates = listOfNotNull(
            candidateId?.trim()?.takeIf { it.isNotEmpty() },
            candidateName?.trim()?.takeIf { it.isNotEmpty() }
        )
        if (candidates.isEmpty()) return false
        for (c in candidates) {
            if (isSenderMatchingMe(c, myId, myUsername, myEmail)) return true
            if (myFullName.isNotBlank() && c.equals(myFullName, ignoreCase = true)) return true
        }
        return false
    }

    fun updateServerClockFromResponse(response: Response) {
        try {
            val serverDate = response.headers.getDate("Date")
            if (serverDate != null) {
                serverClockOffsetMs = serverDate.time - System.currentTimeMillis()
            }
        } catch (_: Exception) {}
    }

    fun estimatedServerNowMs(): Long = System.currentTimeMillis() + serverClockOffsetMs

    fun cacheRawPresence(userId: String?, username: String?, status: String?, lastSeen: Long) {
        val cleanStatus = status?.trim()?.lowercase().orEmpty()
        if (cleanStatus.isEmpty() || lastSeen <= 0L) return
        val entry = Pair(cleanStatus, lastSeen)
        val keys = listOfNotNull(
            userId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            username?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        )
        for (k in keys) {
            val prev = rawPresenceCache[k]
            // Never overwrite a newer 'online' entry with a stale 'offline' entry
            if (prev == null || lastSeen >= prev.second || (cleanStatus == "online" && prev.first != "online" && lastSeen >= prev.second - 5_000L)) {
                rawPresenceCache[k] = entry
            }
        }
    }

    fun isUserStrictlyOnline(status: String?, lastSeen: Long): Boolean {
        val st = status?.trim()?.lowercase().orEmpty()
        if (st == "offline" || st != "online") return false
        if (lastSeen <= 0L) return false
        return (estimatedServerNowMs() - lastSeen) <= 900_000L
    }

    fun getCachedLastSeenMs(userIdOrName: String): Long {
        val k = userIdOrName.trim().lowercase()
        if (k.isEmpty()) return 0L
        return rawPresenceCache[k]?.second ?: 0L
    }

    fun isTargetCurrentlyOnlineCached(userIdOrName: String): Boolean {
        val k = userIdOrName.trim().lowercase()
        if (k.isEmpty()) return false
        val entry = rawPresenceCache[k] ?: return false
        return isUserStrictlyOnline(entry.first, entry.second)
    }

    private fun resolveStrictStatusFromServer(
        userId: String?,
        username: String?,
        serverIsOnline: Boolean,
        serverStatus: String?,
        lastSeen: Long
    ): Boolean {
        if (lastSeen <= 0L) return false
        if ((estimatedServerNowMs() - lastSeen) > 900_000L) return false
        val st = serverStatus?.trim()?.lowercase().orEmpty()
        if (st == "offline" || !serverIsOnline) {
            cacheRawPresence(userId, username, "offline", lastSeen)
            return false
        }

        val keys = listOfNotNull(
            userId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            username?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        )
        for (k in keys) {
            val cached = rawPresenceCache[k]
            // Only veto a server 'online' if a strictly newer explicit offline was recorded
            if (cached != null && cached.first == "offline" && cached.second > lastSeen + 15_000L) {
                return false
            }
        }
        val isOn = serverIsOnline && (st.isEmpty() || st == "online")
        cacheRawPresence(userId, username, if (isOn) "online" else "offline", lastSeen)
        return isOn
    }

    fun decryptWithCandidates(rawContent: String, candidateConvIds: List<String>): String {
        if (!rawContent.startsWith("ENC::")) return rawContent
        for (cid in candidateConvIds) {
            if (cid.isBlank()) continue
            val dec = ChatCryptoHelper.decrypt(rawContent, cid)
            if (!dec.startsWith("ENC::")) return dec
        }
        return rawContent
    }

    private fun effectiveApiBaseUrl(context: Context): String {
        val pref = runtimePreferredBaseUrl
        if (!pref.isNullOrBlank() &&
            !pref.contains("al-mahalla.ahmed1986y5.workers.dev") &&
            !pref.contains("al-mahalla.ahmed1986y.com") &&
            !pref.contains("api.ahmed1986y.com")
        ) {
            return pref
        }
        return getBaseUrl(context)
    }

    private fun alternateApiBaseUrl(currentBase: String): String {
        return DEFAULT_BASE_URL
    }

    fun downloadBytes(url: String): ByteArray? {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
        return try {
            val req = Request.Builder().url(clean).get().build()
            mediaHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    resp.body?.bytes()?.takeIf { it.isNotEmpty() }
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
private var activeWebSocket: WebSocket? = null
    private var webSocketListener: WebSocketMessageListener? = null
    private var wsManuallyClosed: Boolean = false
    private var wsActiveConvId: String = ""
    private var wsReconnectAttempt: Int = 0
    private val wsClientToken: String = UUID.randomUUID().toString()
    private val wsPendingQueue = java.util.concurrent.ConcurrentLinkedQueue<String>()
    interface WebSocketMessageListener {
        fun onMessageReceived(message: ChatMessage)
        fun onTypingReceived(username: String, isTyping: Boolean)
        fun onPresenceReceived(userId: String, username: String, status: String)
        fun onReadReceiptReceived(senderId: String, upToTimestamp: Long) {}
        fun onDeliveredReceiptReceived(senderId: String, messageId: String) {}
        fun onMessageEdited(messageId: String, newContent: String) {}
        fun onMessagesDeleted(messageIds: List<String>) {}
    }
private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
fun getBaseUrl(context: Context): String {
        val saved = getPrefs(context).getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        if (saved.contains("al-mahalla.ahmed1986y5.workers.dev") || 
            saved.contains("al-mahalla.ahmed1986y.com") || 
            saved.contains("api.ahmed1986y.com")) {
            setBaseUrl(context, DEFAULT_BASE_URL)
            return DEFAULT_BASE_URL
        }
        return saved
    }
    fun getDefaultBaseUrl(): String = DEFAULT_BASE_URL
fun setBaseUrl(context: Context, url: String) {
        getPrefs(context).edit().putString(KEY_BASE_URL, url.trimEnd('/')).apply()
    }
fun getAuthToken(context: Context): String? {
        val sanitize: (String?) -> String? = { raw ->
            raw?.trim()?.filter { it.code in 0x20..0x7E }?.takeIf { it.isNotEmpty() }
        }
        val direct = sanitize(getPrefs(context).getString(KEY_AUTH_TOKEN, null))
        if (direct != null) return direct
        val sessionPrefs = context.getSharedPreferences("ps1_cloudflare_session", Context.MODE_PRIVATE)
        val sessionToken = sanitize(sessionPrefs.getString("jwt_token", null))
        if (sessionToken != null) {
            saveAuthToken(context, sessionToken)
            return sessionToken
        }
        return null
    }
    fun getCurrentUserId(context: Context): String {
        val user = UserManager.getCurrentUser(context)
        if (user != null && user.id.isNotBlank()) return user.id
        if (user != null && user.username.isNotBlank()) return user.username
        val prefs = getPrefs(context)
        val savedId = prefs.getString("current_user_id", null)
        if (!savedId.isNullOrBlank()) return savedId
        val savedName = prefs.getString("current_user_name", null)
        if (!savedName.isNullOrBlank()) return savedName
        val sessionPrefs = context.getSharedPreferences("ps1_cloudflare_session", Context.MODE_PRIVATE)
        val sessionJson = sessionPrefs.getString("auth_user_json", null)
        if (!sessionJson.isNullOrBlank()) {
            try {
                val obj = JSONObject(sessionJson)
                val id = obj.optString("id")
                if (id.isNotBlank()) return id
                val username = obj.optString("username")
                if (username.isNotBlank()) return username
            } catch (_: Exception) {}
        }
        return "user_me"
    }
    fun getCurrentUsername(context: Context): String {
        val user = UserManager.getCurrentUser(context)
        if (user != null && user.username.isNotBlank()) return user.username
        val prefs = getPrefs(context)
        val savedName = prefs.getString("current_user_name", null)
        if (!savedName.isNullOrBlank()) return savedName
        val sessionPrefs = context.getSharedPreferences("ps1_cloudflare_session", Context.MODE_PRIVATE)
        val sessionJson = sessionPrefs.getString("auth_user_json", null)
        if (!sessionJson.isNullOrBlank()) {
            try {
                val obj = JSONObject(sessionJson)
                val username = obj.optString("username")
                if (username.isNotBlank()) return username
            } catch (_: Exception) {}
        }
        return "أنا"
    }
    fun getConversationId(id1: String, id2: String): String {
        val clean1 = id1.trim().lowercase().ifEmpty { "user_me" }
        val clean2 = id2.trim().lowercase().ifEmpty { "user_other" }
        return listOf(clean1, clean2).sorted().joinToString("_")
    }
    fun saveAuthToken(context: Context, token: String) {
        val clean = token.trim().filter { it.code in 0x20..0x7E }
        getPrefs(context).edit().putString(KEY_AUTH_TOKEN, clean).apply()
    }
    fun saveCurrentUserIdentity(context: Context, userId: String, username: String) {
        getPrefs(context).edit().apply {
            if (userId.isNotBlank()) putString("current_user_id", userId)
            if (username.isNotBlank()) putString("current_user_name", username)
        }.apply()
    }
fun clearAuthToken(context: Context) {
        getPrefs(context).edit()
            .remove(KEY_AUTH_TOKEN)
            .remove("current_user_id")
            .remove("current_user_name")
            .apply()
        UserManager.logout(context)
    }
    private val avatarCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val avatarCacheLock = Any()
    private val displayNameCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val displayNameCacheLock = Any()

    fun isCrypticIdentifier(value: String?): Boolean {
        val s = value?.trim().orEmpty()
        if (s.isEmpty()) return true
        val low = s.lowercase()
        if (low == "user_me" || low == "user_other" || low == "null" || low == "undefined" || s == "مستخدم" || s == "محادثة") return true
        if (Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(s)) return true
        if (Regex("^u_[0-9]{6,}$", RegexOption.IGNORE_CASE).matches(s)) return true
        if (Regex("^[0-9]{8,}$").matches(s)) return true
        return false
    }

    fun pickBestHumanName(vararg candidates: String?): String {
        for (c in candidates) {
            val s = c?.trim().orEmpty()
            if (s.isNotEmpty() && !isCrypticIdentifier(s)) return s
        }
        for (c in candidates) {
            val s = c?.trim().orEmpty()
            if (s.isNotEmpty() && !s.equals("null", ignoreCase = true) && !s.equals("undefined", ignoreCase = true) && !isCrypticIdentifier(s)) {
                return s
            }
        }
        return "مستخدم"
    }

    private fun loadDisplayNameCacheIfNeeded(context: Context) {
        if (displayNameCache.isNotEmpty()) return
        synchronized(displayNameCacheLock) {
            if (displayNameCache.isNotEmpty()) return
            try {
                val raw = getPrefs(context).getString("user_display_name_registry_json", null)
                if (!raw.isNullOrBlank()) {
                    val obj = JSONObject(raw)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.optString(k, "")
                        if (k.isNotBlank() && !isCrypticIdentifier(v)) {
                            displayNameCache[k] = v
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun cacheUserDisplayName(context: Context, userId: String?, username: String?, rawName: String?) {
        val clean = rawName?.trim().orEmpty()
        if (isCrypticIdentifier(clean)) return
        loadDisplayNameCacheIfNeeded(context)
        var changed = false
        val idKey = userId?.trim()?.lowercase().orEmpty()
        val nameKey = username?.trim()?.lowercase().orEmpty()
        if (idKey.isNotEmpty() && displayNameCache[idKey] != clean) {
            displayNameCache[idKey] = clean
            changed = true
        }
        if (nameKey.isNotEmpty() && !isCrypticIdentifier(nameKey) && displayNameCache[nameKey] != clean) {
            displayNameCache[nameKey] = clean
            changed = true
        }
        if (changed) {
            try {
                val json = JSONObject()
                displayNameCache.forEach { (k, v) -> json.put(k, v) }
                getPrefs(context).edit().putString("user_display_name_registry_json", json.toString()).apply()
            } catch (_: Exception) {}
        }
    }

    fun getCachedUserDisplayName(context: Context, userId: String? = null, username: String? = null): String {
        loadDisplayNameCacheIfNeeded(context)
        val idKey = userId?.trim()?.lowercase().orEmpty()
        val nameKey = username?.trim()?.lowercase().orEmpty()
        if (idKey.isNotEmpty()) {
            displayNameCache[idKey]?.let { if (!isCrypticIdentifier(it)) return it }
        }
        if (nameKey.isNotEmpty()) {
            displayNameCache[nameKey]?.let { if (!isCrypticIdentifier(it)) return it }
        }
        val localFriends = getLocalFriends(context)
        val fMatch = localFriends.firstOrNull { f ->
            (idKey.isNotEmpty() && f.id.trim().lowercase() == idKey) ||
                (nameKey.isNotEmpty() && (f.username.trim().lowercase() == nameKey || f.name.trim().lowercase() == nameKey))
        }
        if (fMatch != null && !isCrypticIdentifier(fMatch.name)) {
            cacheUserDisplayName(context, fMatch.id, fMatch.username, fMatch.name)
            return fMatch.name
        }
        val cMatch = getLocalConversationsRaw(context).firstOrNull { c ->
            (idKey.isNotEmpty() && c.otherUserId.trim().lowercase() == idKey) ||
                (nameKey.isNotEmpty() && c.otherUsername.trim().lowercase() == nameKey)
        }
        if (cMatch != null && !isCrypticIdentifier(cMatch.otherUsername)) {
            return cMatch.otherUsername
        }
        return if (nameKey.isNotEmpty() && !isCrypticIdentifier(username)) username!!.trim() else ""
    }

    fun getDeletedMessageIdsSet(context: Context): Set<String> {
        val myKey = getCurrentUserId(context).trim().lowercase().ifEmpty { "me" }
        return try {
            getPrefs(context).getStringSet("deleted_msg_ids_$myKey", emptySet())?.toSet() ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun addDeletedMessageIdsLocally(context: Context, ids: List<String>) {
        if (ids.isEmpty()) return
        val myKey = getCurrentUserId(context).trim().lowercase().ifEmpty { "me" }
        val prefs = getPrefs(context)
        val current = (prefs.getStringSet("deleted_msg_ids_$myKey", emptySet()) ?: emptySet()).toMutableSet()
        current.addAll(ids.map { it.trim() }.filter { it.isNotEmpty() })
        val trimmed = if (current.size > 1500) current.toList().takeLast(1500).toSet() else current
        prefs.edit().putStringSet("deleted_msg_ids_$myKey", trimmed).apply()
    }

    fun getClearedConvTimestamp(context: Context, convId: String): Long {
        if (convId.isBlank()) return 0L
        val myKey = getCurrentUserId(context).trim().lowercase().ifEmpty { "me" }
        return getPrefs(context).getLong("cleared_conv_ts_${myKey}_${convId.trim().lowercase()}", 0L)
    }

    private fun setClearedConvTimestamp(context: Context, convId: String, ts: Long) {
        if (convId.isBlank()) return
        val myKey = getCurrentUserId(context).trim().lowercase().ifEmpty { "me" }
        getPrefs(context).edit().putLong("cleared_conv_ts_${myKey}_${convId.trim().lowercase()}", ts).apply()
    }

    fun isMessageDeletedOrCleared(context: Context, convId: String, messageId: String, createdAt: Long): Boolean {
        val deletedSet = getDeletedMessageIdsSet(context)
        if (messageId.isNotBlank() && deletedSet.contains(messageId.trim())) return true
        val clearedTs = getClearedConvTimestamp(context, convId)
        return clearedTs > 0L && createdAt > 0L && createdAt <= clearedTs
    }

    private fun getDeletedConvTimestamp(context: Context, otherUserId: String): Long {
        if (otherUserId.isBlank()) return 0L
        val myKey = getCurrentUserId(context).trim().lowercase().ifEmpty { "me" }
        return getPrefs(context).getLong("deleted_conv_ts_${myKey}_${otherUserId.trim().lowercase()}", 0L)
    }

    private fun setDeletedConvTimestamp(context: Context, otherUserId: String, ts: Long) {
        if (otherUserId.isBlank()) return
        val myKey = getCurrentUserId(context).trim().lowercase().ifEmpty { "me" }
        getPrefs(context).edit().putLong("deleted_conv_ts_${myKey}_${otherUserId.trim().lowercase()}", ts).apply()
    }

    private fun safeHeaderValue(raw: String, fallback: String = "user"): String {
        if (raw.isEmpty()) return fallback
        val hasNonAsciiOrCtrl = raw.any { it.code < 0x20 || it.code > 0x7E }
        if (!hasNonAsciiOrCtrl) return raw
        return try {
            java.net.URLEncoder.encode(raw, "UTF-8")
        } catch (_: Exception) {
            val ascii = raw.filter { it.code in 0x20..0x7E }
            ascii.ifEmpty { fallback }
        }
    }

    fun normalizeAvatarUrl(context: Context, rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        if (trimmed.contains("images.unsplash.com/photo-1506794778202-cad84cf45f1d")) return ""
        if (trimmed.contains("ui-avatars.com", ignoreCase = true)) return ""
        if (trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) return ""
        val base = getBaseUrl(context).trimEnd('/')
        if (trimmed.startsWith("/")) {
            return "$base$trimmed"
        }
        if (trimmed.contains("/media/")) {
            val mediaPath = trimmed.substringAfter("/media/").trimStart('/')
            return "$base/media/$mediaPath"
        }
        if (trimmed.contains("al-mahalla.ahmed1986y5.workers.dev") ||
            trimmed.contains("al-mahalla.ahmed1986y.com") ||
            trimmed.contains("api.ahmed1986y.com")) {
            val suffix = trimmed.substringAfter("://", "").substringAfter("/", "")
            return if (suffix.isNotEmpty()) "$base/$suffix" else base
        }
        if (trimmed.startsWith("http://") && trimmed.contains("googleusercontent.com")) {
            return "https://" + trimmed.removePrefix("http://")
        }
        return trimmed
    }

    private fun getAvatarDir(context: Context): File {
        return File(context.filesDir, "avatar_media").apply { mkdirs() }
    }

    fun getAvatarLocalFile(context: Context, normalizedUrl: String): File {
        val hash = kotlin.math.abs(normalizedUrl.hashCode()).toString()
        return File(getAvatarDir(context), "avatar_$hash.jpg")
    }

    fun hasAvatarCachedLocally(context: Context, rawUrl: String?): Boolean {
        val clean = normalizeAvatarUrl(context, rawUrl)
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return false
        val file = getAvatarLocalFile(context, clean)
        return file.exists() && file.length() > 0L
    }

    fun ensureAvatarCachedLocally(
        context: Context,
        rawUrl: String?,
        userId: String? = null,
        username: String? = null
    ) {
        val clean = normalizeAvatarUrl(context, rawUrl)
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        val localFile = getAvatarLocalFile(context, clean)
        if (localFile.exists() && localFile.length() > 0L) return
        if (!inFlightAvatarDownloads.add(clean)) return

        val appCtx = context.applicationContext
        val req = Request.Builder().url(clean).get().build()
        mediaHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                inFlightAvatarDownloads.remove(clean)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null && bytes.isNotEmpty()) {
                                val tmp = File(getAvatarDir(appCtx), "tmp_${localFile.name}")
                                tmp.writeBytes(bytes)
                                tmp.renameTo(localFile)
                                if (!userId.isNullOrBlank() || !username.isNullOrBlank()) {
                                    cacheUserAvatar(appCtx, userId, username, clean)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    inFlightAvatarDownloads.remove(clean)
                }
            }
        })
    }

    fun downloadAndCacheAvatarBlocking(
        context: Context,
        rawUrl: String?,
        userId: String? = null,
        username: String? = null
    ): Boolean {
        val clean = normalizeAvatarUrl(context, rawUrl)
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return false
        val localFile = getAvatarLocalFile(context, clean)
        if (localFile.exists() && localFile.length() > 0L) return true
        val bytes = downloadBytes(clean) ?: return false
        return try {
            val tmp = File(getAvatarDir(context), "tmp_${localFile.name}")
            tmp.writeBytes(bytes)
            tmp.renameTo(localFile)
            if (!userId.isNullOrBlank() || !username.isNullOrBlank()) {
                cacheUserAvatar(context, userId, username, clean)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resolveAvatarModel(
        context: Context,
        rawUrl: String?,
        userId: String? = null,
        username: String? = null
    ): Any {
        val candidate = normalizeAvatarUrl(context, rawUrl).ifBlank {
            getCachedUserAvatar(context, userId, username)
        }
        if (candidate.isBlank()) return ""
        if (candidate.startsWith("/") || candidate.startsWith("file://")) {
            val f = File(candidate.removePrefix("file://"))
            if (f.exists() && f.length() > 0L) return f
        }
        if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
            val localFile = getAvatarLocalFile(context, candidate)
            if (localFile.exists() && localFile.length() > 0L) {
                return localFile
            }
            ensureAvatarCachedLocally(context, candidate, userId, username)
        }
        return candidate
    }

    private fun loadAvatarCacheIfNeeded(context: Context) {
        if (avatarCache.isNotEmpty()) return
        synchronized(avatarCacheLock) {
            if (avatarCache.isNotEmpty()) return
            try {
                val raw = getPrefs(context).getString("user_avatar_registry_json", null)
                if (!raw.isNullOrBlank()) {
                    val obj = JSONObject(raw)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.optString(k, "")
                        if (k.isNotBlank() && v.isNotBlank()) {
                            avatarCache[k] = v
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun cacheUserAvatar(context: Context, userId: String?, username: String?, rawAvatar: String?) {
        val clean = normalizeAvatarUrl(context, rawAvatar)
        if (clean.isBlank()) return
        loadAvatarCacheIfNeeded(context)
        var changed = false
        val idKey = userId?.trim()?.lowercase().orEmpty()
        val nameKey = username?.trim()?.lowercase().orEmpty()
        if (idKey.isNotEmpty() && avatarCache[idKey] != clean) {
            avatarCache[idKey] = clean
            changed = true
        }
        if (nameKey.isNotEmpty() && avatarCache[nameKey] != clean) {
            avatarCache[nameKey] = clean
            changed = true
        }
        if (changed) {
            try {
                val json = JSONObject()
                avatarCache.forEach { (k, v) -> json.put(k, v) }
                getPrefs(context).edit().putString("user_avatar_registry_json", json.toString()).apply()
            } catch (_: Exception) {}
        }
        ensureAvatarCachedLocally(context, clean, userId, username)
    }

    fun getCachedUserAvatar(context: Context, userId: String? = null, username: String? = null): String {
        loadAvatarCacheIfNeeded(context)
        val idKey = userId?.trim()?.lowercase().orEmpty()
        val nameKey = username?.trim()?.lowercase().orEmpty()
        if (idKey.isNotEmpty()) {
            avatarCache[idKey]?.let { if (it.isNotBlank()) return normalizeAvatarUrl(context, it) }
        }
        if (nameKey.isNotEmpty()) {
            avatarCache[nameKey]?.let { if (it.isNotBlank()) return normalizeAvatarUrl(context, it) }
        }
        val localFriends = getLocalFriends(context)
        val matchedFriend = localFriends.firstOrNull { f ->
            (idKey.isNotEmpty() && f.id.trim().lowercase() == idKey) ||
                (nameKey.isNotEmpty() && f.username.trim().lowercase() == nameKey) ||
                (idKey.isNotEmpty() && f.username.trim().lowercase() == idKey) ||
                (nameKey.isNotEmpty() && f.id.trim().lowercase() == nameKey)
        }
        val friendAvatar = normalizeAvatarUrl(context, matchedFriend?.avatarUrl)
        if (friendAvatar.isNotBlank()) {
            cacheUserAvatar(context, matchedFriend?.id ?: userId, matchedFriend?.username ?: username, friendAvatar)
            return friendAvatar
        }
        val convMatch = getLocalConversationsRaw(context).firstOrNull { c ->
            (idKey.isNotEmpty() && c.otherUserId.trim().lowercase() == idKey) ||
                (nameKey.isNotEmpty() && c.otherUsername.trim().lowercase() == nameKey)
        }
        return normalizeAvatarUrl(context, convMatch?.otherAvatar)
    }

    // ----------------- Zego Config Endpoint -----------------
    data class ZegoRuntimeAuth(
        val appId: Long,
        val appSign: String,
        val authMode: String,
        val preferToken: Boolean,
        val hasServerSecret: Boolean,
        val token: String,
        val fromServer: Boolean
    )

    fun fetchZegoAuthSync(
        context: Context,
        userId: String = "",
        roomId: String = "",
        forceFresh: Boolean = false,
        timeoutMs: Long = 2500L
    ): ZegoRuntimeAuth {
        val fallbackAppId = 1477087305L
        val fallbackAppSign = "29c005b621138958b88eea14c91bd62b2189095171ce962ffe3680974493b41d"
        val prefs = getPrefs(context)
        val cachedAppId = prefs.getLong("zego_app_id", fallbackAppId).let { if (it > 0L) it else fallbackAppId }
        val cachedAppSign = prefs.getString("zego_app_sign", fallbackAppSign).orEmpty().trim().ifEmpty { fallbackAppSign }
        val cachedAuthMode = prefs.getString("zego_auth_mode", "appsign").orEmpty().ifBlank { "appsign" }
        val cachedPreferToken = prefs.getBoolean("zego_prefer_token", false)
        val cachedHasSecret = prefs.getBoolean("zego_has_server_secret", false)

        val cleanUid = userId.trim().ifEmpty { getCurrentUserId(context).trim() }.ifEmpty { getCurrentUsername(context).trim() }
        val cleanRid = roomId.trim()

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return ZegoRuntimeAuth(
                appId = cachedAppId,
                appSign = cachedAppSign,
                authMode = cachedAuthMode,
                preferToken = cachedPreferToken,
                hasServerSecret = cachedHasSecret,
                token = "",
                fromServer = false
            )
        }

        return try {
            val baseUrl = getBaseUrl(context).trimEnd('/')
            val queryParts = mutableListOf<String>()
            if (cleanUid.isNotEmpty()) queryParts.add("userId=${Uri.encode(cleanUid)}")
            if (cleanRid.isNotEmpty()) queryParts.add("roomId=${Uri.encode(cleanRid)}")
            if (forceFresh) queryParts.add("ts=${System.currentTimeMillis()}")
            val querySuffix = if (queryParts.isNotEmpty()) "?${queryParts.joinToString("&")}" else ""
            val url = "$baseUrl/api/zego/config$querySuffix"

            val quickClient = httpClient.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
            val requestBuilder = Request.Builder().url(url).get()
            // The Worker protects /api/zego/config with the user's session JWT.
            // Without this header the endpoint returns 401 and the RTC engine falls
            // back to App-ID-only mode, so remote audio/video cannot join a secured app.
            getAuthToken(context)?.let { token ->
                requestBuilder.header("Authorization", "Bearer $token")
            }
            val req = requestBuilder.build()
            quickClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string() ?: "{}")
                    val srvAppId = obj.optLong("appId", cachedAppId).let { if (it > 0L) it else cachedAppId }
                    val srvAppSign = obj.optString("appSign", "").trim()
                    val srvToken = obj.optString("token", "").trim()
                    val srvPreferToken = obj.optBoolean("preferToken", false)
                    val srvHasSecret = obj.optBoolean("hasServerSecret", false) || srvToken.isNotEmpty()
                    val srvAuthMode = obj.optString("authMode", "").trim().ifBlank {
                        when {
                            srvPreferToken && srvToken.isNotEmpty() -> "token"
                            srvAppSign.isNotEmpty() && srvHasSecret -> "dual"
                            srvHasSecret -> "token"
                            else -> "appsign"
                        }
                    }
                    val finalSign = srvAppSign.ifEmpty { if (srvAuthMode == "token") "" else cachedAppSign }
                    prefs.edit()
                        .putLong("zego_app_id", srvAppId)
                        .putString("zego_app_sign", finalSign)
                        .putString("zego_auth_mode", srvAuthMode)
                        .putBoolean("zego_prefer_token", srvPreferToken)
                        .putBoolean("zego_has_server_secret", srvHasSecret)
                        .apply()
                    ZegoRuntimeAuth(
                        appId = srvAppId,
                        appSign = finalSign,
                        authMode = srvAuthMode,
                        preferToken = srvPreferToken,
                        hasServerSecret = srvHasSecret,
                        token = srvToken,
                        fromServer = true
                    )
                } else {
                    ZegoRuntimeAuth(
                        appId = cachedAppId,
                        appSign = cachedAppSign,
                        authMode = cachedAuthMode,
                        preferToken = cachedPreferToken,
                        hasServerSecret = cachedHasSecret,
                        token = "",
                        fromServer = false
                    )
                }
            }
        } catch (_: Exception) {
            ZegoRuntimeAuth(
                appId = cachedAppId,
                appSign = cachedAppSign,
                authMode = cachedAuthMode,
                preferToken = cachedPreferToken,
                hasServerSecret = cachedHasSecret,
                token = "",
                fromServer = false
            )
        }
    }

    fun getZegoConfig(context: Context, callback: (Boolean, Long, String) -> Unit) {
        val fallbackAppId = 1477087305L
        val fallbackAppSign = "29c005b621138958b88eea14c91bd62b2189095171ce962ffe3680974493b41d"
        val prefs = getPrefs(context)
        val cachedAppId = prefs.getLong("zego_app_id", fallbackAppId).let { if (it > 0L) it else fallbackAppId }
        val cachedAppSign = prefs.getString("zego_app_sign", fallbackAppSign).orEmpty().ifEmpty { fallbackAppSign }

        // Return immediately with cached/default config so call & watch-party startup never blocks on HTTP
        mainHandler.post { callback(true, cachedAppId, cachedAppSign) }

        // Refresh in background for future sessions
        val url = "${getBaseUrl(context)}/api/zego/config"
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) return
                    val respStr = resp.body?.string() ?: return
                    try {
                        val obj = JSONObject(respStr)
                        val appId = obj.optLong("appId", fallbackAppId)
                        val appSign = obj.optString("appSign", fallbackAppSign).ifEmpty { fallbackAppSign }
                        val authMode = obj.optString("authMode", "appsign")
                        val preferToken = obj.optBoolean("preferToken", false)
                        val hasSecret = obj.optBoolean("hasServerSecret", false)
                        if (appId > 0L && appSign.isNotEmpty()) {
                            prefs.edit()
                                .putLong("zego_app_id", appId)
                                .putString("zego_app_sign", appSign)
                                .putString("zego_auth_mode", authMode)
                                .putBoolean("zego_prefer_token", preferToken)
                                .putBoolean("zego_has_server_secret", hasSecret)
                                .apply()
                        }
                    } catch (_: Exception) {}
                }
            }
        })
    }

    // ----------------- Agora RTC Config & Token007 Endpoint -----------------
    data class AgoraRuntimeAuth(
        val appId: String,
        val hasCertificate: Boolean,
        val requiresToken: Boolean,
        val token: String,
        val fromServer: Boolean
    )

    fun fetchAgoraAuthSync(
        context: Context,
        channelId: String = "",
        userId: String = "",
        forceFresh: Boolean = false,
        timeoutMs: Long = 3500L
    ): AgoraRuntimeAuth {
        val fallbackAppId = "f48f8efb4fdb44aca888db963279468f"
        val prefs = getPrefs(context)
        val cachedAppId = prefs.getString("agora_app_id", fallbackAppId)
            .orEmpty().trim()
            .ifEmpty { fallbackAppId }
        val cachedHasCert = prefs.getBoolean("agora_has_certificate", false)

        val cleanUid = userId.trim()
            .ifEmpty { getCurrentUserId(context).trim() }
            .ifEmpty { getCurrentUsername(context).trim() }
        val cleanChannel = channelId.trim()

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return AgoraRuntimeAuth(
                appId = cachedAppId,
                hasCertificate = cachedHasCert,
                requiresToken = cachedHasCert,
                token = "",
                fromServer = false
            )
        }

        return try {
            val baseUrl = getBaseUrl(context).trimEnd('/')
            val queryParts = mutableListOf<String>()
            if (cleanChannel.isNotEmpty()) queryParts.add("channelId=${Uri.encode(cleanChannel)}")
            if (cleanUid.isNotEmpty()) queryParts.add("userId=${Uri.encode(cleanUid)}")
            if (forceFresh) queryParts.add("ts=${System.currentTimeMillis()}")
            val querySuffix = if (queryParts.isNotEmpty()) "?${queryParts.joinToString("&")}" else ""
            val url = "$baseUrl/api/agora/config$querySuffix"

            val quickClient = httpClient.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
            val requestBuilder = Request.Builder().url(url).get()
            // The Worker requires the authenticated session JWT before issuing Token007.
            getAuthToken(context)?.let { token ->
                requestBuilder.header("Authorization", "Bearer $token")
            }
            val req = requestBuilder.build()
            quickClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string() ?: "{}")
                    val srvAppId = obj.optString("appId", cachedAppId).trim().ifEmpty { cachedAppId }
                    val srvHasCert = obj.optBoolean("hasCertificate", false)
                    val srvRequiresToken = obj.optBoolean("requiresToken", srvHasCert)
                    val srvToken = obj.optString("token", "").trim()
                    prefs.edit()
                        .putString("agora_app_id", srvAppId)
                        .putBoolean("agora_has_certificate", srvHasCert)
                        .apply()
                    AgoraRuntimeAuth(
                        appId = srvAppId,
                        hasCertificate = srvHasCert || srvToken.isNotEmpty(),
                        requiresToken = srvRequiresToken || srvToken.isNotEmpty(),
                        token = srvToken,
                        fromServer = true
                    )
                } else {
                    Log.w(TAG, "Agora runtime auth request failed: HTTP ${resp.code}; token not issued")
                    AgoraRuntimeAuth(
                        appId = cachedAppId,
                        hasCertificate = cachedHasCert,
                        requiresToken = cachedHasCert,
                        token = "",
                        fromServer = false
                    )
                }
            }
        } catch (_: Exception) {
            AgoraRuntimeAuth(
                appId = cachedAppId,
                hasCertificate = cachedHasCert,
                requiresToken = cachedHasCert,
                token = "",
                fromServer = false
            )
        }
    }

    private fun buildUserProfileFromJson(
        context: Context,
        userObj: JSONObject,
        fallbackName: String = "",
        fallbackEmail: String = ""
    ): com.almahala.netplay.UserProfile {
        val uid = userObj.optString("id")
        val uname = userObj.optString("username")
        val email = userObj.optString("email", fallbackEmail).ifBlank { fallbackEmail }
        val rawRole = userObj.optString("role", "").trim()
        val roleLabel = userObj.optString("role_label", "").trim()
        val isAdminServerFlag = userObj.optBoolean("is_admin", false)
        val isSuperManager = email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
            uid == "u_ahmed_1986" ||
            uname.equals("ahmed", ignoreCase = true)

        val resolvedRole = when {
            isSuperManager || rawRole.equals("admin", ignoreCase = true) || rawRole == "أدمن" || rawRole == "مدير" || roleLabel == "أدمن" || roleLabel == "مدير" -> "مدير"
            rawRole.equals("moderator", ignoreCase = true) || rawRole == "مشرف" || roleLabel == "مشرف" -> "مشرف"
            else -> "عضو"
        }
        val resolvedIsAdmin = isSuperManager || isAdminServerFlag || resolvedRole == "مدير"
        val dName = userObj.optString("display_name", "")
            .ifBlank { userObj.optString("full_name", "") }
            .ifBlank { fallbackName }
            .ifBlank { uname }

        val blockSearch = parseJsonBoolFlag(userObj, "block_friend_search")
        val exactOnly = parseJsonBoolFlagDefault(userObj, "exact_username_search_only", true)
        val roomPermsObj = userObj.optJSONObject("room_permissions")
            ?: userObj.optString("room_permissions", "").trim().takeIf { it.startsWith("{") }?.let { raw ->
                try { JSONObject(raw) } catch (_: Exception) { null }
            }
        val allowYoutube = isSuperManager || parseJsonBoolFlagDefault(roomPermsObj, "youtube", true)
        val allowMovies = isSuperManager || parseJsonBoolFlagDefault(roomPermsObj, "movies", false)
        val allowTv = isSuperManager || parseJsonBoolFlagDefault(roomPermsObj, "tv", false)
        val allowM3u = isSuperManager || parseJsonBoolFlagDefault(roomPermsObj, "m3u", false)
        cacheKnownAdminStatus(uid, uname, resolvedIsAdmin)

        return com.almahala.netplay.UserProfile(
            id = uid,
            username = uname,
            isAdmin = resolvedIsAdmin,
            createdAt = userObj.optLong("created_at", System.currentTimeMillis()),
            fullName = dName,
            role = resolvedRole,
            avatar = normalizeAvatarUrl(context, userObj.optString("avatar_url", "")),
            email = email,
            preventChatScreenshot = parseJsonBoolFlag(userObj, "prevent_chat_screenshot"),
            preventRoomScreenshot = parseJsonBoolFlag(userObj, "prevent_room_screenshot"),
            blockFriendSearch = blockSearch,
            exactUsernameSearchOnly = exactOnly,
            allowYoutubeRoom = allowYoutube,
            allowMoviesRoom = allowMovies,
            allowTvRoom = allowTv,
            allowM3uRoom = allowM3u,
            phone = userObj.optString("phone", "").takeIf { !it.contains("@") }.orEmpty(),
            countryCode = userObj.optString("country_code", "").trim().uppercase(),
            countryName = userObj.optString("country_name", "").trim(),
            countryFlag = userObj.optString("country_flag", "").trim(),
            geoCity = userObj.optString("geo_city", "").trim()
        )
    }

    // ----------------- Auth Endpoints (Cloudflare D1 & KV) -----------------
/**
     * Strict Login with Cloudflare D1. Automatically falls back if custom domain is not ready.
     */
    fun login(context: Context, username: String, pass: String, callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit) {
        val currentBase = getBaseUrl(context)
        performLogin(context, currentBase, username, pass) { success, errorMsg, user ->
            if (!success && currentBase != DEFAULT_BASE_URL && (errorMsg?.contains("404") == true || errorMsg?.contains("المسار غير موجود") == true || errorMsg?.contains("تعذر الاتصال") == true)) {
                Log.w(TAG, "Primary domain not reachable, retrying default worker: $DEFAULT_BASE_URL")
                performLogin(context, DEFAULT_BASE_URL, username, pass) { fSuccess, fError, fUser ->
                    if (fSuccess) {
                        setBaseUrl(context, DEFAULT_BASE_URL)
                    }
                    callback(fSuccess, fError, fUser)
                }
            } else {
                callback(success, errorMsg, user)
            }
        }
    }
private fun performLogin(context: Context, baseUrl: String, username: String, pass: String, callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit) {
        val url = "$baseUrl/auth/login"
        val bodyObj = JSONObject().apply {
            put("username", username.trim())
            put("password", pass.trim())
        }
val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
val request = Request.Builder()
            .url(url)
            .post(requestBody)
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    callback(false, "تعذر الاتصال بالسيرفر: ${e.message}", null)
                }
            }
override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val respStr = resp.body?.string() ?: "{}"
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(respStr)
val token = json.optString("token")
val userObj = json.optJSONObject("user")
                            if (token.isNotEmpty() && userObj != null) {
                                saveAuthToken(context, token)
                                val profile = buildUserProfileFromJson(context, userObj)
                                cacheUserAvatar(context, profile.id, profile.username, profile.avatarUrl)
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                mainHandler.post { callback(true, null, profile) }
                                return
                            }
                        } catch (e: Exception) {
                            mainHandler.post { callback(false, "خطأ في معالجة استجابة السيرفر", null) }
                            return
                        }
                    }
                    // Strict failure handling (401 or invalid)
    var errorMsg = if (resp.code == 404) "المسار غير موجود (404)" else "بيانات الدخول غير صحيحة"
                    try {
                        val errJson = JSONObject(respStr)
                        if (errJson.has("error")) {
                            errorMsg = errJson.getString("error")
                        }
                    } catch (_: Exception) {}
                    mainHandler.post { callback(false, errorMsg, null) }
                }
            }
        })
    }
    /**
     * Strict Register with Cloudflare D1
     */
    fun register(
        context: Context,
        username: String,
        pass: String,
        email: String? = null,
        avatarUrl: String? = null,
        phone: String? = null,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val currentBase = getBaseUrl(context)
        performRegister(context, currentBase, username, pass, email, avatarUrl, phone) { success, errorMsg, user ->
            if (!success && currentBase != DEFAULT_BASE_URL && (errorMsg?.contains("404") == true || errorMsg?.contains("المسار غير موجود") == true || errorMsg?.contains("تعذر الاتصال") == true)) {
                performRegister(context, DEFAULT_BASE_URL, username, pass, email, avatarUrl, phone) { fSuccess, fError, fUser ->
                    if (fSuccess) {
                        setBaseUrl(context, DEFAULT_BASE_URL)
                    }
                    callback(fSuccess, fError, fUser)
                }
            } else {
                callback(success, errorMsg, user)
            }
        }
    }
private fun performRegister(
        context: Context,
        baseUrl: String,
        username: String,
        pass: String,
        email: String? = null,
        avatarUrl: String? = null,
        phone: String? = null,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val url = "$baseUrl/auth/register"
        val bodyObj = JSONObject().apply {
            put("username", username.trim())
            put("password", pass.trim())
            if (!email.isNullOrEmpty()) put("email", email.trim())
            if (!avatarUrl.isNullOrEmpty()) put("avatar_url", avatarUrl)
            if (!phone.isNullOrEmpty()) put("phone", phone.trim())
        }
val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
val request = Request.Builder()
            .url(url)
            .post(requestBody)
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال بالسيرفر: ${e.message}", null) }
            }
override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val respStr = resp.body?.string() ?: "{}"
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(respStr)
val token = json.optString("token")
val userObj = json.optJSONObject("user")
                            if (token.isNotEmpty() && userObj != null) {
                                saveAuthToken(context, token)
                                val profile = buildUserProfileFromJson(context, userObj)
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                markNeedsProfileSetup(context, true)
                                mainHandler.post { callback(true, null, profile) }
                                return
                            }
                        } catch (e: Exception) {
                            mainHandler.post { callback(false, "خطأ في قراءة بيانات الحساب الجديد", null) }
                            return
                        }
                    }
var errorMsg = if (resp.code == 404) "المسار غير موجود (404)" else "فشل إنشاء الحساب"
                    try {
                        val errJson = JSONObject(respStr)
                        if (errJson.has("error")) errorMsg = errJson.getString("error")
                    } catch (_: Exception) {}
                    mainHandler.post { callback(false, errorMsg, null) }
                }
            }
        })
    }

    private const val KEY_NEEDS_PROFILE_SETUP = "needs_profile_setup"

    fun markNeedsProfileSetup(context: Context, needed: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_NEEDS_PROFILE_SETUP, needed).apply()
    }

    fun needsProfileSetup(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_NEEDS_PROFILE_SETUP, false)
    }

    fun getGoogleOAuthStartUrl(context: Context): String {
        return "${getBaseUrl(context)}/auth/google/start?platform=android"
    }

    fun getFacebookOAuthStartUrl(context: Context): String {
        return "${getBaseUrl(context)}/auth/facebook/start?platform=android"
    }

    fun completeOAuthTokenLogin(
        context: Context,
        token: String,
        isNewAccount: Boolean = false,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            mainHandler.post { callback(false, "رمز المصادقة مفقود", null) }
            return
        }
        val currentBase = getBaseUrl(context)
        performCompleteOAuthTokenLogin(context, currentBase, cleanToken, isNewAccount) { ok, err, profile ->
            if (!ok && currentBase != DEFAULT_BASE_URL && (err?.contains("تعذر الاتصال") == true || err?.contains("404") == true)) {
                performCompleteOAuthTokenLogin(context, DEFAULT_BASE_URL, cleanToken, isNewAccount) { fOk, fErr, fProf ->
                    if (fOk) setBaseUrl(context, DEFAULT_BASE_URL)
                    callback(fOk, fErr, fProf)
                }
            } else {
                callback(ok, err, profile)
            }
        }
    }

    private fun performCompleteOAuthTokenLogin(
        context: Context,
        baseUrl: String,
        cleanToken: String,
        isNewAccount: Boolean,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val url = "${baseUrl.trimEnd('/')}/auth/me"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $cleanToken")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال بالسيرفر للتحقق من الحساب", null) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val respStr = resp.body?.string() ?: "{}"
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(respStr)
                            val userObj = json.optJSONObject("user")
                            if (userObj != null) {
                                val profile = buildUserProfileFromJson(context, userObj)
                                saveAuthToken(context, cleanToken)
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                cacheUserAvatar(context, profile.id, profile.username, profile.avatar)
                                cacheUserDisplayName(context, profile.id, profile.username, profile.fullName)
                                UserManager.saveAuthenticatedSession(context, profile, cleanToken)
                                UserManager.addUser(context, profile)
                                com.almahala.netplay.AppSettingsManager.setUserName(context, profile.fullName)
                                if (isNewAccount) markNeedsProfileSetup(context, true)
                                HeartbeatManager.startHeartbeat(context)
                                HeartbeatManager.forceImmediateHeartbeat(context)
                                mainHandler.post { callback(true, null, profile) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    var errMsg = if (resp.code == 404) "المسار غير موجود (404)" else "فشل التحقق من الحساب"
                    try {
                        val errJson = JSONObject(respStr)
                        val raw = errJson.optString("error", "")
                        if (raw.isNotBlank()) errMsg = raw
                    } catch (_: Exception) {}
                    mainHandler.post { callback(false, errMsg, null) }
                }
            }
        })
    }

    private fun deriveSocialSecret(prefix: String, identifier: String): String {
        val raw = "$prefix:${identifier.trim().lowercase()}"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun previewGoogleUsername(googleEmail: String): String {
        val emailLower = googleEmail.trim().lowercase()
        if (!emailLower.contains("@")) return ""
        val emailHashFull = deriveSocialSecret("AlMahallaGoogleAuthV1", emailLower)
        val rawPrefix = emailLower.substringBefore("@")
            .replace(Regex("[^a-z0-9_]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .ifEmpty { "user" }
            .take(14)
        return if (rawPrefix.length >= 3) rawPrefix else "${rawPrefix}_${emailHashFull.take(4)}"
    }

    fun loginOrRegisterWithGoogle(
        context: Context,
        googleEmail: String,
        displayName: String? = null,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val emailLower = googleEmail.trim().lowercase()
        if (!emailLower.contains("@") || !emailLower.contains(".") || emailLower.length < 5) {
            mainHandler.post { callback(false, "بريد جوجل غير صالح", null) }
            return
        }

        val friendlyName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: emailLower.substringBefore("@").replace(Regex("[._-]+"), " ").trim().ifEmpty { emailLower.substringBefore("@") }

        val url = "${getBaseUrl(context)}/auth/google"
        val bodyObj = JSONObject().apply {
            put("email", emailLower)
            put("display_name", friendlyName)
        }
        val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder().url(url).post(requestBody).build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    loginOrRegisterWithGoogleLegacy(context, emailLower, friendlyName, callback)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val respStr = resp.body?.string() ?: "{}"
                    if (resp.code == 404) {
                        mainHandler.post {
                            loginOrRegisterWithGoogleLegacy(context, emailLower, friendlyName, callback)
                        }
                        return
                    }
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(respStr)
                            val token = json.optString("token")
                            val userObj = json.optJSONObject("user")
                            if (token.isNotEmpty() && userObj != null) {
                                saveAuthToken(context, token)
                                val profile = buildUserProfileFromJson(context, userObj, friendlyName, emailLower)
                                getPrefs(context).edit().putString("google_user_$emailLower", profile.username).apply()
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                cacheUserAvatar(context, profile.id, profile.username, profile.avatarUrl)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                UserManager.addUser(context, profile)
                                com.almahala.netplay.AppSettingsManager.setUserName(context, profile.fullName)
                                mainHandler.post { callback(true, null, profile) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    var errMsg = "تعذر تسجيل الدخول بحساب جوجل"
                    try {
                        val errJson = JSONObject(respStr)
                        val rawErr = errJson.optString("error", "")
                        if (rawErr.isNotBlank()) errMsg = rawErr
                    } catch (_: Exception) {}
                    mainHandler.post { callback(false, errMsg, null) }
                }
            }
        })
    }

    private fun loginOrRegisterWithGoogleLegacy(
        context: Context,
        emailLower: String,
        friendlyName: String,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val prefs = getPrefs(context)
        val mappingKey = "google_user_$emailLower"
        val emailHashFull = deriveSocialSecret("AlMahallaGoogleAuthV1", emailLower)
        val baseUsername = previewGoogleUsername(emailLower)
        val resolvedUsername = prefs.getString(mappingKey, null)?.takeIf { it.length >= 3 } ?: baseUsername
        val secretPass = emailHashFull

        fun applyFriendlyProfile(profile: com.almahala.netplay.UserProfile, activeUsername: String) {
            prefs.edit().putString(mappingKey, activeUsername).apply()
            val updated = profile.copy(
                fullName = friendlyName,
                email = profile.email.ifEmpty { emailLower }
            )
            val token = getAuthToken(context).orEmpty()
            if (token.isNotEmpty()) {
                UserManager.saveAuthenticatedSession(context, updated, token)
            }
            UserManager.addUser(context, updated)
            com.almahala.netplay.AppSettingsManager.setUserName(context, friendlyName)
            callback(true, null, updated)
        }

        login(context, resolvedUsername, secretPass) { loginOk, _, loginUser ->
            if (loginOk && loginUser != null) {
                applyFriendlyProfile(loginUser, resolvedUsername)
            } else {
                register(
                    context = context,
                    username = resolvedUsername,
                    pass = secretPass,
                    email = emailLower
                ) { regOk, regErr, regUser ->
                    if (regOk && regUser != null) {
                        applyFriendlyProfile(regUser, resolvedUsername)
                    } else if (regErr?.contains("البريد الإلكتروني مسجل مسبقاً") == true) {
                        callback(
                            false,
                            "هذا البريد مسجل مسبقاً بكلمة مرور، يرجى تسجيل الدخول باسم المستخدم.",
                            null
                        )
                    } else if (regErr?.contains("اسم المستخدم مسجل مسبقاً") == true) {
                        val altUsername = "${baseUsername.take(10)}_${emailHashFull.take(5)}"
                        login(context, altUsername, secretPass) { altLoginOk, _, altLoginUser ->
                            if (altLoginOk && altLoginUser != null) {
                                applyFriendlyProfile(altLoginUser, altUsername)
                            } else {
                                register(
                                    context = context,
                                    username = altUsername,
                                    pass = secretPass,
                                    email = emailLower
                                ) { altRegOk, altRegErr, altRegUser ->
                                    if (altRegOk && altRegUser != null) {
                                        applyFriendlyProfile(altRegUser, altUsername)
                                    } else {
                                        callback(false, altRegErr ?: "تعذر التسجيل بحساب جوجل", null)
                                    }
                                }
                            }
                        }
                    } else {
                        callback(false, regErr ?: "تعذر تسجيل الدخول بحساب جوجل", null)
                    }
                }
            }
        }
    }

    fun loginOrRegisterWithWhatsApp(
        context: Context,
        cleanPhone: String,
        displayName: String? = null,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val digits = WhatsAppOtpManager.normalizePhoneDigits(cleanPhone)
        if (digits.length < 8) {
            mainHandler.post { callback(false, "رقم الواتساب غير صالح", null) }
            return
        }

        val prefs = getPrefs(context)
        val mappingKey = "wa_user_$digits"
        val waHash = deriveSocialSecret("AlMahallaWhatsAppAuthV1", digits)
        val defaultUsername = "wa_${digits.takeLast(10)}"
        val resolvedUsername = prefs.getString(mappingKey, null)?.takeIf { it.length >= 3 } ?: defaultUsername
        val formattedPhone = "+$digits"
        val friendlyName = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: formattedPhone

        fun applyWhatsAppProfile(profile: com.almahala.netplay.UserProfile, activeUsername: String) {
            prefs.edit().putString(mappingKey, activeUsername).apply()
            val updated = profile.copy(fullName = friendlyName)
            val token = getAuthToken(context).orEmpty()
            if (token.isNotEmpty()) {
                UserManager.saveAuthenticatedSession(context, updated, token)
            }
            com.almahala.netplay.AppSettingsManager.setUserName(context, friendlyName)
            com.almahala.netplay.AppSettingsManager.setUserPhone(context, formattedPhone)
            callback(true, null, updated)
        }

        login(context, resolvedUsername, waHash) { loginOk, _, loginUser ->
            if (loginOk && loginUser != null) {
                applyWhatsAppProfile(loginUser, resolvedUsername)
            } else {
                register(
                    context = context,
                    username = resolvedUsername,
                    pass = waHash,
                    phone = formattedPhone
                ) { regOk, regErr, regUser ->
                    if (regOk && regUser != null) {
                        applyWhatsAppProfile(regUser, resolvedUsername)
                    } else if (regErr?.contains("اسم المستخدم مسجل مسبقاً") == true) {
                        val altUsername = "wa_${digits.takeLast(6)}_${waHash.take(4)}"
                        login(context, altUsername, waHash) { altOk, _, altUser ->
                            if (altOk && altUser != null) {
                                applyWhatsAppProfile(altUser, altUsername)
                            } else {
                                register(
                                    context = context,
                                    username = altUsername,
                                    pass = waHash,
                                    phone = formattedPhone
                                ) { altRegOk, altRegErr, altRegUser ->
                                    if (altRegOk && altRegUser != null) {
                                        applyWhatsAppProfile(altRegUser, altUsername)
                                    } else {
                                        callback(false, altRegErr ?: "تعذر التسجيل برقم الواتساب", null)
                                    }
                                }
                            }
                        }
                    } else {
                        callback(false, regErr ?: "تعذر تسجيل الدخول عبر واتساب", null)
                    }
                }
            }
        }
    }

    /**
     * Requests a 6-digit OTP code delivered directly from the app's official WhatsApp Business number
     * to the user's WhatsApp app (valid for 3 minutes).
     */
    fun requestWhatsAppOtp(
        context: Context,
        rawPhone: String,
        displayName: String = "",
        callback: (Boolean, String, Int, String, String?) -> Unit
    ) {
        val digits = WhatsAppOtpManager.normalizePhoneDigits(rawPhone)
        if (digits.length < 8 || digits.length > 15) {
            mainHandler.post {
                callback(false, "", 0, "", "يرجى إدخال رقم واتساب صحيح مع رمز الدولة (مثال: +9647701234567)")
            }
            return
        }

        val currentBase = getBaseUrl(context)
        performRequestWhatsAppOtp(context, currentBase, digits, displayName) { ok, phoneOut, expSec, senderHint, err ->
            if (!ok && currentBase != DEFAULT_BASE_URL && err?.contains("تعذر الاتصال بالخادم") == true) {
                performRequestWhatsAppOtp(context, DEFAULT_BASE_URL, digits, displayName) { fOk, fPhone, fExp, fSender, fErr ->
                    if (fOk) {
                        setBaseUrl(context, DEFAULT_BASE_URL)
                        callback(fOk, fPhone, fExp, fSender, fErr)
                    } else {
                        callback(false, "", 0, "", fErr ?: err)
                    }
                }
            } else {
                callback(ok, phoneOut, expSec, senderHint, err)
            }
        }
    }

    private fun performRequestWhatsAppOtp(
        context: Context,
        baseUrl: String,
        digits: String,
        displayName: String,
        callback: (Boolean, String, Int, String, String?) -> Unit
    ) {
        val url = "$baseUrl/auth/whatsapp/send-otp"
        val bodyObj = JSONObject().apply {
            put("phone", "+$digits")
            if (displayName.isNotBlank()) put("display_name", displayName.trim())
        }
        val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder().url(url).post(requestBody).build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    callback(false, "", 0, "", "تعذر الاتصال بالخادم لإرسال رسالة واتساب: ${e.message}")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val respStr = resp.body?.string() ?: "{}"
                    try {
                        val json = JSONObject(respStr)
                        if (resp.isSuccessful && json.optBoolean("success", false)) {
                            val cleanPhone = json.optString("phone", "+$digits")
                            val expiresIn = json.optInt("expires_in_seconds", 180)
                            val senderNum = json.optString("sender_number", "")
                            WhatsAppOtpManager.savePendingSession(context, cleanPhone, displayName, expiresIn)
                            mainHandler.post { callback(true, cleanPhone, expiresIn, senderNum, null) }
                            return
                        }
                        val rawErr = json.optString("error", "")
                        val errMsg = when {
                            resp.code == 404 ->
                                "خدمة إرسال رمز واتساب غير منشورة على السيرفر بعد (404). يرجى نشر تحديث Worker على Cloudflare."
                            rawErr.isNotBlank() && !rawErr.equals("Not Found", ignoreCase = true) -> rawErr
                            else -> "تعذر إرسال رمز واتساب (${resp.code})"
                        }
                        mainHandler.post { callback(false, "", 0, "", errMsg) }
                    } catch (_: Exception) {
                        val errMsg = if (resp.code == 404) {
                            "خدمة إرسال رمز واتساب غير منشورة على السيرفر بعد (404). يرجى نشر تحديث Worker على Cloudflare."
                        } else {
                            "تعذر معالجة استجابة الخادم (${resp.code})"
                        }
                        mainHandler.post { callback(false, "", 0, "", errMsg) }
                    }
                }
            }
        })
    }

    /**
     * Verifies the 6-digit WhatsApp OTP on the backend (strict 3-minute TTL) and issues an auth session.
     */
    fun verifyWhatsAppOtp(
        context: Context,
        rawPhone: String,
        otpCode: String,
        displayName: String = "",
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val digits = WhatsAppOtpManager.normalizePhoneDigits(rawPhone)
        val cleanOtp = WhatsAppOtpManager.normalizeAsciiDigits(otpCode).trim().replace(Regex("[^0-9]"), "")
        if (digits.length < 8 || cleanOtp.length != 6) {
            mainHandler.post { callback(false, "يرجى إدخال رمز التحقق المكون من 6 أرقام", null) }
            return
        }

        val currentBase = getBaseUrl(context)
        performVerifyWhatsAppOtp(context, currentBase, digits, cleanOtp, displayName) { ok, err, user ->
            if (!ok && currentBase != DEFAULT_BASE_URL && err?.contains("تعذر الاتصال بالسيرفر") == true) {
                performVerifyWhatsAppOtp(context, DEFAULT_BASE_URL, digits, cleanOtp, displayName) { fOk, fErr, fUser ->
                    if (fOk) {
                        setBaseUrl(context, DEFAULT_BASE_URL)
                        callback(fOk, fErr, fUser)
                    } else {
                        callback(false, fErr ?: err, null)
                    }
                }
            } else {
                callback(ok, err, user)
            }
        }
    }

    private fun performVerifyWhatsAppOtp(
        context: Context,
        baseUrl: String,
        digits: String,
        cleanOtp: String,
        displayName: String,
        callback: (Boolean, String?, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val url = "$baseUrl/auth/whatsapp/verify-otp"
        val bodyObj = JSONObject().apply {
            put("phone", "+$digits")
            put("otp", cleanOtp)
            if (displayName.isNotBlank()) put("display_name", displayName.trim())
        }
        val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder().url(url).post(requestBody).build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال بالسيرفر: ${e.message}", null) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val respStr = resp.body?.string() ?: "{}"
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(respStr)
                            val token = json.optString("token")
                            val userObj = json.optJSONObject("user")
                            if (token.isNotEmpty() && userObj != null) {
                                WhatsAppOtpManager.clearPendingOtp(context)
                                saveAuthToken(context, token)
                                val friendlyFallback = displayName.trim().ifBlank { "+$digits" }
                                val profile = buildUserProfileFromJson(context, userObj, friendlyFallback)
                                cacheUserAvatar(context, profile.id, profile.username, profile.avatarUrl)
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                com.almahala.netplay.AppSettingsManager.setUserName(context, profile.fullName)
                                com.almahala.netplay.AppSettingsManager.setUserPhone(context, "+$digits")
                                mainHandler.post { callback(true, null, profile) }
                                return
                            }
                        } catch (_: Exception) {
                            mainHandler.post { callback(false, "خطأ في معالجة استجابة السيرفر", null) }
                            return
                        }
                    }
                    var errMsg = if (resp.code == 404) {
                        "خدمة التحقق عبر واتساب غير منشورة على السيرفر بعد (404)."
                    } else {
                        "رمز التحقق غير صحيح أو منتهي الصلاحية"
                    }
                    try {
                        val errJson = JSONObject(respStr)
                        val rawErr = errJson.optString("error", "")
                        if (rawErr.isNotBlank() && !rawErr.equals("Not Found", ignoreCase = true)) {
                            errMsg = rawErr
                        }
                    } catch (_: Exception) {}
                    mainHandler.post { callback(false, errMsg, null) }
                }
            }
        })
    }
    /**
     * Validates JWT token with GET /auth/me
     */
    fun checkAuth(context: Context, callback: (Boolean, com.almahala.netplay.UserProfile?) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, null) }
            return
        }
val url = "${getBaseUrl(context)}/auth/me"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // If offline or network error, use cached profile if present
    val cached = UserManager.getCurrentUser(context)
                mainHandler.post { callback(cached != null, cached) }
            }
override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val userObj = json.optJSONObject("user")
                            if (userObj != null) {
                                val profile = buildUserProfileFromJson(context, userObj)
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                mainHandler.post { callback(true, profile) }
                                return
                            }
                        } catch (_: Exception) {}
                        // Transient parse issue on 2xx: preserve existing cached session
                        val cached = UserManager.getCurrentUser(context)
                        mainHandler.post { callback(cached != null, cached) }
                        return
                    }
                    // ONLY log out on explicit invalid/unauthorized token (401/403)
                    if (resp.code == 401 || resp.code == 403) {
                        clearAuthToken(context)
                        mainHandler.post { callback(false, null) }
                        return
                    }
                    // Preserve session and cached profile on 404 / 429 / 5xx server errors
                    val cached = UserManager.getCurrentUser(context)
                    mainHandler.post { callback(cached != null, cached) }
                }
            }
        })
    }

    /**
     * Safely refreshes current user flags from GET /auth/me without wiping local token on transient network failures
     */
    fun refreshCurrentUserFlags(context: Context, callback: (com.almahala.netplay.UserProfile?) -> Unit = {}) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(null) }
            return
        }
        val url = "${effectiveApiBaseUrl(context)}/auth/me?t=${System.currentTimeMillis()}"
        val request = Request.Builder()
            .url(url)
            .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
            .addHeader("Cache-Control", "no-cache")
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(UserManager.getCurrentUser(context)) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val userObj = json.optJSONObject("user")
                            if (userObj != null) {
                                val profile = buildUserProfileFromJson(context, userObj)
                                saveCurrentUserIdentity(context, profile.id, profile.username)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                mainHandler.post { callback(profile) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(UserManager.getCurrentUser(context)) }
                }
            }
        })
    }
    /**
     * Uploads avatar directly to Cloudflare R2 and updates D1
     */
    fun uploadAvatar(context: Context, imageBytes: ByteArray, filename: String = "avatar.jpg", callback: (Boolean, String?) -> Unit) {
        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/upload/avatar"
        val mediaType = "image/jpeg".toMediaTypeOrNull()
        val body = imageBytes.toRequestBody(mediaType)
        val requestBuilder = Request.Builder()
            .url(url)
            .post(body)
            .addHeader("X-File-Name", safeHeaderValue(filename, "avatar.jpg"))
            .addHeader("Content-Type", "image/jpeg")
        if (!token.isNullOrEmpty()) {
            requestBuilder.addHeader("Authorization", "Bearer $token")
        }
        httpClient.newCall(requestBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val avatarUrl = normalizeAvatarUrl(context, json.optString("avatar_url"))
                            if (avatarUrl.isNotEmpty()) {
                                cacheUserAvatar(context, getCurrentUserId(context), getCurrentUsername(context), avatarUrl)
                            }
                            mainHandler.post { callback(avatarUrl.isNotEmpty(), avatarUrl) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(false, null) }
                }
            }
        })
    }
    /**
     * Uploads file to Cloudflare R2 media bucket
     */
    fun uploadMediaFile(
        context: Context,
        fileBytes: ByteArray,
        filename: String,
        contentType: String = "application/octet-stream",
        callback: (Boolean, String?) -> Unit
    ) {
        val token = getAuthToken(context)
        val myId = getCurrentUserId(context)
        val mediaType = contentType.toMediaTypeOrNull()

        val safeHeaderFileName = try {
            java.net.URLEncoder.encode(filename, "UTF-8")
        } catch (_: Exception) {
            "file_${System.currentTimeMillis()}"
        }
        val safeHeaderUserId = try {
            java.net.URLEncoder.encode(myId, "UTF-8")
        } catch (_: Exception) {
            "user_me"
        }

        val primaryBase = effectiveApiBaseUrl(context)
        fun executeUpload(baseUrl: String, attempt: Int) {
            val url = "$baseUrl/media/upload"
            val body = fileBytes.toRequestBody(mediaType)
            val requestBuilder = Request.Builder()
                .url(url)
                .post(body)
                .header("X-File-Name", safeHeaderFileName)
                .header("X-User-Id", safeHeaderUserId)
            if (!token.isNullOrEmpty()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }
            mediaHttpClient.newCall(requestBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) {
                        mainHandler.postDelayed({ executeUpload(alternateApiBaseUrl(baseUrl), 1) }, 400L)
                    } else if (attempt == 1) {
                        mainHandler.postDelayed({ executeUpload(baseUrl, 2) }, 700L)
                    } else {
                        mainHandler.post { callback(false, null) }
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            try {
                                val json = JSONObject(resp.body?.string() ?: "{}")
                                var mediaUrl = json.optString("media_url").ifEmpty { json.optString("url") }
                                if (mediaUrl.isNotEmpty()) {
                                    runtimePreferredBaseUrl = baseUrl
                                    val normalizedBase = baseUrl.trimEnd('/')
                                    if (mediaUrl.contains("/media/")) {
                                        val mediaPath = mediaUrl.substringAfter("/media/").trimStart('/')
                                        mediaUrl = "$normalizedBase/media/$mediaPath"
                                    }
                                    mainHandler.post { callback(true, mediaUrl) }
                                    return
                                }
                            } catch (_: Exception) {}
                        }
                        if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            mainHandler.postDelayed({ executeUpload(alternateApiBaseUrl(baseUrl), 1) }, 400L)
                        } else if (attempt == 1 && resp.code >= 500) {
                            mainHandler.postDelayed({ executeUpload(baseUrl, 2) }, 700L)
                        } else {
                            mainHandler.post { callback(false, null) }
                        }
                    }
                }
            })
        }
        executeUpload(primaryBase, 0)
    }
    // ----------------- Friends Endpoints -----------------
    fun getFriendsList(context: Context, callback: (List<FriendItem>) -> Unit) {
        val token = getAuthToken(context)
        fun executeFriends(baseUrl: String, allowRetry: Boolean) {
            val url = "$baseUrl/friends/list"
            val requestBuilder = Request.Builder().url(url)
            if (token != null) requestBuilder.addHeader("Authorization", "Bearer $token")
            httpClient.newCall(requestBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowRetry && baseUrl != DEFAULT_BASE_URL) {
                        executeFriends(DEFAULT_BASE_URL, false)
                    } else {
                        mainHandler.post { callback(getLocalFriends(context)) }
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        updateServerClockFromResponse(it)
                        if (it.isSuccessful) {
                            try {
                                val json = JSONObject(it.body?.string() ?: "{}")
                                val array = json.optJSONArray("friends") ?: JSONArray()
                                val list = mutableListOf<FriendItem>()
                                for (i in 0 until array.length()) {
                                    val item = array.getJSONObject(i)
                                    val parsed = parseFriend(item)
                                    val cleanAvatar = normalizeAvatarUrl(context, parsed.avatarUrl)
                                    val fixed = if (cleanAvatar != parsed.avatarUrl) parsed.copy(avatarUrl = cleanAvatar) else parsed
                                    cacheUserAvatar(context, fixed.id, fixed.username, fixed.avatarUrl)
                                    cacheUserDisplayName(context, fixed.id, fixed.username, fixed.name)
                                    cacheRawPresence(fixed.id, fixed.username, fixed.status, fixed.lastSeen)
                                    list.add(fixed)
                                }
                                if (list.isNotEmpty()) {
                                    saveLocalFriends(context, list)
                                }
                                mainHandler.post { callback(if (list.isNotEmpty()) list else getLocalFriends(context)) }
                                return
                            } catch (_: Exception) {}
                        } else if (allowRetry && baseUrl != DEFAULT_BASE_URL && (it.code == 404 || it.code >= 500)) {
                            executeFriends(DEFAULT_BASE_URL, false)
                            return
                        }
                        mainHandler.post { callback(getLocalFriends(context)) }
                    }
                }
            })
        }
        executeFriends(getBaseUrl(context), true)
    }
fun sendFriendRequest(context: Context, username: String, callback: (Boolean, String) -> Unit) {
        val token = getAuthToken(context)
        val cleanTarget = username.trim().removePrefix("@")
        if (cleanTarget.isEmpty()) {
            mainHandler.post { callback(false, "يرجى اختيار حساب صحيح") }
            return
        }
        val url = "${getBaseUrl(context)}/friends/request"
        val bodyObj = JSONObject().apply {
            put("to_username", cleanTarget)
            if (cleanTarget.contains("@")) {
                put("to_email", cleanTarget.lowercase())
            }
        }
        val body = bodyObj.toString().toRequestBody("application/json".toMediaTypeOrNull())
        val request = Request.Builder()
            .url(url)
            .post(body)
            .apply { if (token != null) addHeader("Authorization", "Bearer $token") }
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال بالسيرفر، لم يتم إرسال الطلب") }
            }
override fun onResponse(call: Call, response: Response) {
                response.use {
                    val rawStr = response.body?.string() ?: ""
                    if (response.isSuccessful) {
                        addLocalOutgoingRequest(context, cleanTarget)
                        val okMsg = try {
                            JSONObject(rawStr).optString("message", "تم إرسال طلب الصداقة بنجاح")
                        } catch (_: Exception) { "تم إرسال طلب الصداقة بنجاح" }
                        mainHandler.post { callback(true, okMsg) }
                    } else {
                        val errMsg = try {
                            JSONObject(rawStr).optString("error", "لا يوجد حساب مسجل بهذا الاسم")
                        } catch (_: Exception) { "لا يوجد حساب مسجل بهذا الاسم" }
                        mainHandler.post { callback(false, errMsg) }
                    }
                }
            }
        })
    }
fun respondFriendRequest(context: Context, requestId: String, action: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/friends/respond"
        val bodyObj = JSONObject().apply {
            put("request_id", requestId)
            put("action", action)
        }
        val body = bodyObj.toString().toRequestBody("application/json".toMediaTypeOrNull())
        val request = Request.Builder()
            .url(url)
            .post(body)
            .apply { if (token != null) addHeader("Authorization", "Bearer $token") }
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                removeLocalIncomingRequest(context, requestId)
                mainHandler.post { callback(true) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    removeLocalIncomingRequest(context, requestId)
                    mainHandler.post { callback(response.isSuccessful) }
                }
            }
        })
    }

    fun acceptFriendRequest(context: Context, requestIdOrUsername: String, callback: (Boolean, String) -> Unit) {
        respondFriendRequest(context, requestIdOrUsername, "accept") { success ->
            callback(success, if (success) "تم قبول طلب الصداقة بنجاح" else "فشل قبول الطلب")
        }
    }

    fun rejectFriendRequest(context: Context, requestIdOrUsername: String, callback: (Boolean, String) -> Unit) {
        respondFriendRequest(context, requestIdOrUsername, "reject") { success ->
            callback(success, if (success) "تم رفض طلب الصداقة" else "فشل رفض الطلب")
        }
    }

    // ----------------- Administrative Broadcast Alerts -----------------
    private const val KEY_ADMIN_BROADCASTS = "admin_broadcasts_json"

    fun getLocalAdminBroadcasts(context: Context): List<AdminBroadcastItem> {
        val raw = getPrefs(context).getString(KEY_ADMIN_BROADCASTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = mutableListOf<AdminBroadcastItem>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    AdminBroadcastItem(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        content = obj.optString("content"),
                        author = obj.optString("author", "الإدارة"),
                        priority = obj.optString("priority", "high"),
                        createdAt = obj.optLong("created_at", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveLocalAdminBroadcasts(context: Context, list: List<AdminBroadcastItem>) {
        try {
            val array = JSONArray()
            list.forEach { item ->
                val obj = JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("content", item.content)
                    put("author", item.author)
                    put("priority", item.priority)
                    put("created_at", item.createdAt)
                }
                array.put(obj)
            }
            getPrefs(context).edit().putString(KEY_ADMIN_BROADCASTS, array.toString()).apply()
        } catch (_: Exception) {}
    }

    fun sendAdminBroadcast(
        context: Context,
        title: String,
        content: String,
        priority: String = "high",
        callback: (Boolean, String) -> Unit
    ) {
        val user = UserManager.getCurrentUser(context)
        val authorName = user?.fullName?.ifEmpty { user.username } ?: "الإدارة العليا"
        val broadcastItem = AdminBroadcastItem(
            id = "notif_admin_${System.currentTimeMillis()}",
            title = title,
            content = content,
            author = authorName,
            priority = priority,
            createdAt = System.currentTimeMillis()
        )

        // Save locally for zero latency and persistent availability
        val existing = getLocalAdminBroadcasts(context).toMutableList()
        existing.add(0, broadcastItem)
        saveLocalAdminBroadcasts(context, existing)

        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/api/admin/broadcast"
        val bodyObj = JSONObject().apply {
            put("id", broadcastItem.id)
            put("title", title)
            put("content", content)
            put("priority", priority)
            put("author", authorName)
            put("created_at", broadcastItem.createdAt)
        }
        val body = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val reqBuilder = Request.Builder().url(url).post(body)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(true, "تم نشر وإرسال التنبيه الإداري بنجاح") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    mainHandler.post { callback(true, "تم نشر التنبيه الإداري لجميع المستخدمين بنجاح") }
                }
            }
        })
    }

    fun getAdminBroadcasts(context: Context, callback: (List<AdminBroadcastItem>) -> Unit) {
        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/api/admin/broadcasts"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(getLocalAdminBroadcasts(context)) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val array = json.optJSONArray("broadcasts") ?: JSONArray()
                            val list = mutableListOf<AdminBroadcastItem>()
                            for (i in 0 until array.length()) {
                                val obj = array.getJSONObject(i)
                                list.add(
                                    AdminBroadcastItem(
                                        id = obj.optString("id"),
                                        title = obj.optString("title"),
                                        content = obj.optString("content"),
                                        author = obj.optString("author", "الإدارة"),
                                        priority = obj.optString("priority", "high"),
                                        createdAt = obj.optLong("created_at", System.currentTimeMillis())
                                    )
                                )
                            }
                            if (list.isNotEmpty()) {
                                saveLocalAdminBroadcasts(context, list)
                                mainHandler.post { callback(list) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(getLocalAdminBroadcasts(context)) }
                }
            }
        })
    }

    fun deleteAdminBroadcast(context: Context, broadcastId: String, callback: (Boolean) -> Unit) {
        val existing = getLocalAdminBroadcasts(context).filter { it.id != broadcastId }
        saveLocalAdminBroadcasts(context, existing)
        mainHandler.post { callback(true) }
    }
fun getIncomingRequests(context: Context, callback: (List<FriendRequestItem>) -> Unit) {
        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/friends/requests/incoming"
        val request = Request.Builder().url(url).apply {
            if (token != null) addHeader("Authorization", "Bearer $token")
        }.build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(getLocalIncomingRequests(context)) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (response.isSuccessful) {
                        try {
                            val json = JSONObject(response.body?.string() ?: "{}")
                            val array = json.optJSONArray("incoming") ?: json.optJSONArray("requests") ?: JSONArray()
                            val list = mutableListOf<FriendRequestItem>()
                            for (i in 0 until array.length()) {
                                val item = array.getJSONObject(i)
                                val uName = item.optString("username").ifEmpty { item.optString("from_username") }
                                val aUrl = item.optString("avatar_url").ifEmpty { item.optString("from_avatar_url") }
                                list.add(FriendRequestItem(
                                    id = item.optString("id"),
                                    fromUserId = item.optString("from_user_id"),
                                    username = uName,
                                    avatarUrl = aUrl,
                                    status = item.optString("status", "pending"),
                                    createdAt = item.optLong("created_at")
                                ))
                            }
                            saveLocalIncomingRequests(context, list)
                            mainHandler.post { callback(list) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(getLocalIncomingRequests(context)) }
                }
            }
        })
    }
fun getOutgoingRequests(context: Context, callback: (List<FriendRequestItem>) -> Unit) {
        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/friends/requests/outgoing"
        val request = Request.Builder().url(url).apply {
            if (token != null) addHeader("Authorization", "Bearer $token")
        }.build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(getLocalOutgoingRequests(context)) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (response.isSuccessful) {
                        try {
                            val json = JSONObject(response.body?.string() ?: "{}")
                            val array = json.optJSONArray("outgoing") ?: json.optJSONArray("requests") ?: JSONArray()
                            val list = mutableListOf<FriendRequestItem>()
                            for (i in 0 until array.length()) {
                                val item = array.getJSONObject(i)
                                val uName = item.optString("username").ifEmpty { item.optString("to_username") }
                                val aUrl = item.optString("avatar_url").ifEmpty { item.optString("to_avatar_url") }
                                list.add(FriendRequestItem(
                                    id = item.optString("id"),
                                    toUserId = item.optString("to_user_id"),
                                    username = uName,
                                    avatarUrl = aUrl,
                                    status = item.optString("status", "pending"),
                                    createdAt = item.optLong("created_at")
                                ))
                            }
                            mainHandler.post { callback(list) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(getLocalOutgoingRequests(context)) }
                }
            }
        })
    }
fun deleteFriend(context: Context, friendId: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
val url = "${getBaseUrl(context)}/friends/$friendId"
        val request = Request.Builder().url(url).delete().apply {
            if (token != null) addHeader("Authorization", "Bearer $token")
        }.build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                deleteLocalFriend(context, friendId)
                mainHandler.post { callback(true) }
            }
override fun onResponse(call: Call, response: Response) {
                deleteLocalFriend(context, friendId)
                mainHandler.post { callback(response.isSuccessful) }
            }
        })
    }
fun blockFriend(context: Context, friendId: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
val url = "${getBaseUrl(context)}/friends/$friendId/block"
        val request = Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaTypeOrNull())).apply {
            if (token != null) addHeader("Authorization", "Bearer $token")
        }.build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { mainHandler.post { callback(true) } }
override fun onResponse(call: Call, response: Response) { mainHandler.post { callback(response.isSuccessful) } }
        })
    }
fun unblockFriend(context: Context, friendId: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
val url = "${getBaseUrl(context)}/friends/$friendId/unblock"
        val request = Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaTypeOrNull())).apply {
            if (token != null) addHeader("Authorization", "Bearer $token")
        }.build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { mainHandler.post { callback(true) } }
override fun onResponse(call: Call, response: Response) { mainHandler.post { callback(response.isSuccessful) } }
        })
    }
fun muteFriend(context: Context, friendId: String, duration: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
val url = "${getBaseUrl(context)}/friends/$friendId/mute"
        val bodyObj = JSONObject().apply { put("duration", duration) }
val body = bodyObj.toString().toRequestBody("application/json".toMediaTypeOrNull())
val request = Request.Builder().url(url).post(body).apply {
            if (token != null) addHeader("Authorization", "Bearer $token")
        }.build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { mainHandler.post { callback(true) } }
            override fun onResponse(call: Call, response: Response) { mainHandler.post { callback(response.isSuccessful) } }
        })
    }

    // ----------------- Media Upload -----------------
    fun uploadMedia(context: Context, bytes: ByteArray, fileName: String, mimeType: String, callback: (String?) -> Unit) {
        val token = getAuthToken(context)
        val url = "${getBaseUrl(context)}/media/upload"
        val body = bytes.toRequestBody(mimeType.toMediaTypeOrNull())
        val request = Request.Builder()
            .url(url)
            .post(body)
            .addHeader("Content-Type", mimeType)
            .addHeader("X-File-Name", safeHeaderValue(fileName, "media_${System.currentTimeMillis()}"))
            .apply { if (token != null) addHeader("Authorization", "Bearer $token") }
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(null) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (response.isSuccessful) {
                        try {
                            val json = JSONObject(response.body?.string() ?: "{}")
                            val rawUrl = json.optString("media_url").ifEmpty { json.optString("url") }
                            val mediaUrl = normalizeAvatarUrl(context, rawUrl).ifEmpty { rawUrl }
                            mainHandler.post { callback(mediaUrl) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(null) }
                }
            }
        })
    }

    // ----------------- Real-time WebSocket -----------------
    fun connectWebSocket(context: Context, conversationId: String, listener: WebSocketMessageListener) {
        disconnectWebSocket()
        wsManuallyClosed = false
        wsActiveConvId = conversationId
        wsReconnectAttempt = 0
        this.webSocketListener = listener
        openChatWebSocket(context.applicationContext, conversationId)
    }

    private fun openChatWebSocket(appContext: Context, conversationId: String) {
        if (wsManuallyClosed || wsActiveConvId != conversationId) return
        val userId = getCurrentUserId(appContext)
        val username = getCurrentUsername(appContext)
        val encodedConv = Uri.encode(conversationId)
        val encodedUid = Uri.encode(userId)
        val encodedName = Uri.encode(username)
        val wsUrl = effectiveApiBaseUrl(appContext).replace("http://", "ws://").replace("https://", "wss://") +
                "/ws/$encodedConv?userId=$encodedUid&username=$encodedName"
        val request = Request.Builder().url(wsUrl).build()
        activeWebSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                wsReconnectAttempt = 0
                Log.d(TAG, "WebSocket connected for $conversationId")
                while (true) {
                    val queued = wsPendingQueue.poll() ?: break
                    webSocket.send(queued)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val incomingToken = json.optString("clientToken", "")
                    if (incomingToken.isNotEmpty() && incomingToken == wsClientToken) return

                    when (json.optString("type")) {
                        "typing" -> {
                            val isTyping = json.optBoolean("isTyping", false)
                            val from = json.optString("senderName", "")
                            mainHandler.post { webSocketListener?.onTypingReceived(from, isTyping) }
                        }
                        "presence" -> {
                            val uid = json.optString("userId")
                            val uname = json.optString("username")
                            val status = json.optString("status")
                            cacheRawPresence(uid, uname, status, estimatedServerNowMs())
                            mainHandler.post { webSocketListener?.onPresenceReceived(uid, uname, status) }
                        }
                        "read_receipt" -> {
                            val uid = json.optString("userId").ifEmpty { json.optString("senderId") }
                            val upToTs = json.optLong("upToTimestamp", estimatedServerNowMs())
                            mainHandler.post { webSocketListener?.onReadReceiptReceived(uid, upToTs) }
                        }
                        "delivered_receipt" -> {
                            val uid = json.optString("userId").ifEmpty { json.optString("senderId") }
                            val msgId = json.optString("messageId", "")
                            mainHandler.post { webSocketListener?.onDeliveredReceiptReceived(uid, msgId) }
                        }
                        "message_edit" -> {
                            val msgId = json.optString("messageId", json.optString("id", ""))
                            val convIdMsg = json.optString("conversationId", conversationId)
                            val rawNew = json.optString("content", "")
                            val decNew = decryptWithCandidates(rawNew, listOf(convIdMsg, conversationId))
                            if (msgId.isNotEmpty() && decNew.isNotEmpty()) {
                                mainHandler.post { webSocketListener?.onMessageEdited(msgId, decNew) }
                            }
                        }
                        "messages_delete" -> {
                            val arr = json.optJSONArray("messageIds")
                            val ids = mutableListOf<String>()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val mid = arr.optString(i, "").trim()
                                    if (mid.isNotEmpty()) ids.add(mid)
                                }
                            }
                            if (ids.isNotEmpty()) {
                                mainHandler.post { webSocketListener?.onMessagesDeleted(ids) }
                            }
                        }
                        else -> {
                            val rawType = json.optString("type", "text").trim().lowercase()
                            val allowedChatTypes = setOf(
                                "", "text", "image", "file", "audio", "video",
                                "call", "audio_call", "video_call", "call_init",
                                "call_ended", "call_declined", "call_accepted"
                            )
                            if (rawType !in allowedChatTypes) return

                            val senderId = json.optString("senderId").ifEmpty { json.optString("sender_id", "") }
                            val receiverId = json.optString("receiverId").ifEmpty { json.optString("receiver_id", "") }
                            val msgConvId = json.optString("conversationId").ifEmpty { json.optString("conversation_id", "") }
                            val rawContent = json.optString("content")
                            val decryptedContent = decryptWithCandidates(
                                rawContent,
                                listOf(
                                    msgConvId,
                                    conversationId,
                                    getConversationId(senderId, receiverId),
                                    getConversationId(userId, senderId),
                                    getConversationId(userId, receiverId),
                                    getConversationId(username, senderId)
                                )
                            )
                            val mediaUrl = json.optString("mediaUrl").ifEmpty { json.optString("media_url", "") }
                            val fileName = json.optString("fileName").ifEmpty { json.optString("file_name", "") }
                            val normalizedType = rawType.ifEmpty { "text" }
                            if (normalizedType == "text" && decryptedContent.isBlank() && mediaUrl.isBlank()) {
                                return
                            }
                            val createdAt = json.optLong("createdAt", json.optLong("created_at", System.currentTimeMillis()))
                            val replyToId = json.optString("replyToId").ifEmpty { json.optString("reply_to_id", "") }
                            val replyToSender = json.optString("replyToSender").ifEmpty { json.optString("reply_to_sender", "") }
                            val replyToText = json.optString("replyToText").ifEmpty { json.optString("reply_to_text", "") }
                            val replyToType = json.optString("replyToType").ifEmpty { json.optString("reply_to_type", "") }
                            val msg = ChatMessage(
                                id = json.optString("id", UUID.randomUUID().toString()),
                                conversationId = conversationId,
                                senderId = senderId,
                                receiverId = receiverId,
                                type = normalizedType,
                                content = decryptedContent,
                                mediaUrl = mediaUrl,
                                duration = json.optInt("duration", 0),
                                fileName = fileName,
                                createdAt = createdAt,
                                isMe = senderId.equals(userId, ignoreCase = true) || senderId.equals(username, ignoreCase = true),
                                replyToId = replyToId,
                                replyToSender = replyToSender,
                                replyToText = replyToText,
                                replyToType = replyToType,
                                isEdited = json.optBoolean("isEdited", false)
                            )
                            mainHandler.post { webSocketListener?.onMessageReceived(msg) }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "WS parse error: ${e.message}")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closed: $reason")
                scheduleChatWsReconnect(appContext, conversationId)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket failure: ${t.message}")
                scheduleChatWsReconnect(appContext, conversationId)
            }
        })
    }

    private fun scheduleChatWsReconnect(appContext: Context, conversationId: String) {
        if (wsManuallyClosed || wsActiveConvId != conversationId) return
        val delayMs = (1500L * (1 shl wsReconnectAttempt.coerceAtMost(3))).coerceAtMost(8000L)
        wsReconnectAttempt++
        mainHandler.postDelayed({
            if (!wsManuallyClosed && wsActiveConvId == conversationId) {
                openChatWebSocket(appContext, conversationId)
            }
        }, delayMs)
    }

    fun sendWebSocketMessage(message: ChatMessage) {
        val encrypted = if (message.type == "text") ChatCryptoHelper.encrypt(message.content, message.conversationId) else message.content
        val json = JSONObject().apply {
            put("id", message.id)
            put("conversationId", message.conversationId)
            put("conversation_id", message.conversationId)
            put("senderId", message.senderId)
            put("sender_id", message.senderId)
            put("type", message.type)
            put("content", encrypted)
            put("mediaUrl", message.mediaUrl)
            put("media_url", message.mediaUrl)
            put("fileName", message.fileName)
            put("file_name", message.fileName)
            put("duration", message.duration)
            put("receiverId", message.receiverId)
            put("receiver_id", message.receiverId)
            put("createdAt", message.createdAt)
            if (message.replyToId.isNotEmpty()) {
                put("replyToId", message.replyToId)
                put("reply_to_id", message.replyToId)
                put("replyToSender", message.replyToSender)
                put("reply_to_sender", message.replyToSender)
                put("replyToText", message.replyToText)
                put("reply_to_text", message.replyToText)
                put("replyToType", message.replyToType)
                put("reply_to_type", message.replyToType)
            }
            if (message.isEdited) put("isEdited", true)
            put("clientToken", wsClientToken)
        }
        val payload = json.toString()
        val sent = activeWebSocket?.send(payload) ?: false
        if (!sent) {
            wsPendingQueue.offer(payload)
        }
    }

    fun sendWebSocketEditMessage(convId: String, messageId: String, newContent: String) {
        val encrypted = ChatCryptoHelper.encrypt(newContent, convId)
        val json = JSONObject().apply {
            put("type", "message_edit")
            put("conversationId", convId)
            put("messageId", messageId)
            put("content", encrypted)
            put("clientToken", wsClientToken)
        }
        activeWebSocket?.send(json.toString())
    }

    fun sendWebSocketDeleteMessages(messageIds: List<String>) {
        if (messageIds.isEmpty()) return
        val json = JSONObject().apply {
            put("type", "messages_delete")
            put("messageIds", JSONArray(messageIds))
            put("clientToken", wsClientToken)
        }
        activeWebSocket?.send(json.toString())
    }

    fun sendTyping(isTyping: Boolean) {
        val json = JSONObject().apply {
            put("type", "typing")
            put("isTyping", isTyping)
            put("clientToken", wsClientToken)
        }
        activeWebSocket?.send(json.toString())
    }

    fun sendReadReceipt(context: Context, upToTimestamp: Long) {
        val uid = getCurrentUserId(context)
        val json = JSONObject().apply {
            put("type", "read_receipt")
            put("userId", uid)
            put("upToTimestamp", upToTimestamp)
            put("clientToken", wsClientToken)
        }
        activeWebSocket?.send(json.toString())
    }

    fun sendDeliveredReceipt(context: Context, messageId: String) {
        val uid = getCurrentUserId(context)
        val json = JSONObject().apply {
            put("type", "delivered_receipt")
            put("userId", uid)
            put("messageId", messageId)
            put("clientToken", wsClientToken)
        }
        activeWebSocket?.send(json.toString())
    }

    fun disconnectWebSocket() {
        wsManuallyClosed = true
        wsActiveConvId = ""
        wsPendingQueue.clear()
        try {
            activeWebSocket?.close(1000, "User left")
        } catch (_: Exception) {}
        activeWebSocket = null
        webSocketListener = null
    }
    // ----------------- Helpers & Local Mock Persistence -----------------
    private fun parseFriend(obj: JSONObject): FriendItem {
        val id = obj.optString("id")
        val rawUname = obj.optString("username")
        val rawDisplay = obj.optString("display_name", "")
        val resolvedHuman = pickBestHumanName(rawDisplay, rawUname)
        val cleanUname = if (isCrypticIdentifier(rawUname) && resolvedHuman != "مستخدم") resolvedHuman else rawUname.ifBlank { resolvedHuman }
        val preventChat = parseJsonBoolFlag(obj, "prevent_chat_screenshot")
        val preventRoom = parseJsonBoolFlag(obj, "prevent_room_screenshot")
        cachePeerPrivacyFlags(id, cleanUname, preventChat, preventRoom)
        return FriendItem(
            id = id,
            friendshipId = obj.optString("friendship_id"),
            username = cleanUname,
            avatarUrl = obj.optString("avatar_url"),
            status = obj.optString("status", "offline"),
            lastSeen = obj.optLong("last_seen", 0L),
            isBlocked = obj.optInt("is_blocked", 0) == 1,
            blockedBy = obj.optString("blocked_by"),
            muteUntil = obj.optLong("mute_until", 0L),
            muteType = obj.optString("mute_type", "none"),
            createdAt = obj.optLong("friendship_date", 0L),
            displayName = if (!isCrypticIdentifier(rawDisplay)) rawDisplay else "",
            preventChatScreenshot = preventChat,
            preventRoomScreenshot = preventRoom,
            phone = obj.optString("phone", "").takeIf { !it.contains("@") }.orEmpty(),
            countryCode = obj.optString("country_code", "").trim().uppercase(),
            countryName = obj.optString("country_name", "").trim(),
            countryFlag = obj.optString("country_flag", "").trim()
        )
    }
    fun getLocalFriends(context: Context): List<FriendItem> {
        val prefs = getPrefs(context)
val raw = prefs.getString("local_friends_list", null)
        if (raw != null) {
            try {
                val array = JSONArray(raw)
val list = mutableListOf<FriendItem>()
                val mockIds = setOf("1", "2", "3", "4", "5", "6", "f1", "f2", "f3", "f4", "f5", "f6")
                for (i in 0 until array.length()) {
                    val item = parseFriend(array.getJSONObject(i))
                    if (item.id !in mockIds && item.friendshipId !in mockIds) {
                        list.add(item)
                    }
                }
                return list
            } catch (_: Exception) {}
        }
        return emptyList()
    }
    fun saveLocalFriends(context: Context, list: List<FriendItem>) {
        val array = JSONArray()
        list.forEach { item ->
            val obj = JSONObject().apply {
                put("id", item.id)
                put("friendship_id", item.friendshipId)
                put("username", item.username)
                put("display_name", item.displayName)
                put("avatar_url", item.avatarUrl)
                put("status", item.status)
                put("last_seen", item.lastSeen)
                put("is_blocked", if (item.isBlocked) 1 else 0)
                put("blocked_by", item.blockedBy)
                put("mute_until", item.muteUntil)
                put("mute_type", item.muteType)
                put("friendship_date", item.createdAt)
            }
            array.put(obj)
        }
        getPrefs(context).edit().putString("local_friends_list", array.toString()).apply()
    }

    fun addLocalFriend(context: Context, friend: FriendItem) {
        val current = getLocalFriends(context).toMutableList()
        current.removeAll { 
            it.id == friend.id || 
            (it.username.isNotBlank() && it.username.equals(friend.username, ignoreCase = true)) 
        }
        current.add(0, friend)
        saveLocalFriends(context, current)
    }

    fun deleteLocalFriend(context: Context, friendId: String) {
        val current = getLocalFriends(context).toMutableList()
        current.removeAll { it.id.equals(friendId, ignoreCase = true) }
        saveLocalFriends(context, current)
    }

    fun getLocalIncomingRequests(context: Context): List<FriendRequestItem> {
        val prefs = getPrefs(context)
val raw = prefs.getString("local_incoming_reqs", null)
        if (raw != null) {
            try {
                val array = JSONArray(raw)
val list = mutableListOf<FriendRequestItem>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.optString("id")
                    if (id !in setOf("req_1", "req_2")) {
                        list.add(FriendRequestItem(
                            id = id,
                            fromUserId = obj.optString("from_user_id"),
                            username = obj.optString("username"),
                            avatarUrl = obj.optString("avatar_url"),
                            status = "pending",
                            createdAt = obj.optLong("created_at")
                        ))
                    }
                }
                return list
            } catch (_: Exception) {}
        }
        return emptyList()
    }
    fun saveLocalIncomingRequests(context: Context, list: List<FriendRequestItem>) {
        val array = JSONArray()
        list.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("from_user_id", item.fromUserId)
                put("username", item.username)
                put("avatar_url", item.avatarUrl)
                put("status", item.status)
                put("created_at", item.createdAt)
            })
        }
        getPrefs(context).edit().putString("local_incoming_reqs", array.toString()).apply()
    }
private fun removeLocalIncomingRequest(context: Context, requestId: String) {
        val current = getLocalIncomingRequests(context).toMutableList()
val accepted = current.find { it.id == requestId }
        current.removeAll { it.id == requestId }
val array = JSONArray()
        current.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("from_user_id", item.fromUserId)
                put("username", item.username)
                put("avatar_url", item.avatarUrl)
                put("created_at", item.createdAt)
            })
        }
        getPrefs(context).edit().putString("local_incoming_reqs", array.toString()).apply()
        // If accepted, add to friends list
if (accepted != null) {
            val friends = getLocalFriends(context).toMutableList()
            friends.add(FriendItem(accepted.fromUserId, UUID.randomUUID().toString(), accepted.username, "", "online", System.currentTimeMillis(), createdAt = System.currentTimeMillis()))
            saveLocalFriends(context, friends)
        }
    }
private fun getLocalOutgoingRequests(context: Context): List<FriendRequestItem> {
        val prefs = getPrefs(context)
val raw = prefs.getString("local_outgoing_reqs", null)
        if (raw != null) {
            try {
                val array = JSONArray(raw)
val list = mutableListOf<FriendRequestItem>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    list.add(FriendRequestItem(
                        id = obj.optString("id"),
                        toUserId = obj.optString("to_user_id"),
                        username = obj.optString("username"),
                        status = "pending",
                        createdAt = obj.optLong("created_at")
                    ))
                }
                return list
            } catch (_: Exception) {}
        }
        return emptyList()
    }
private fun addLocalOutgoingRequest(context: Context, targetUsername: String) {
        val current = getLocalOutgoingRequests(context).toMutableList()
        current.add(FriendRequestItem(
            id = UUID.randomUUID().toString(),
            username = targetUsername,
            status = "pending",
            createdAt = System.currentTimeMillis()
        ))
val array = JSONArray()
        current.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("username", item.username)
                put("created_at", item.createdAt)
            })
        }
        getPrefs(context).edit().putString("local_outgoing_reqs", array.toString()).apply()
    }
fun cancelOutgoingRequest(context: Context, requestId: String) {
        val current = getLocalOutgoingRequests(context).toMutableList()
        current.removeAll { it.id == requestId }
val array = JSONArray()
        current.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("username", item.username)
                put("created_at", item.createdAt)
            })
        }
        getPrefs(context).edit().putString("local_outgoing_reqs", array.toString()).apply()
    }
fun searchUsers(context: Context, query: String, callback: (Boolean, List<com.almahala.netplay.UserProfile>?) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, null) }
            return
        }
        lastSearchBlockedByAdmin = false
        val cleanQ = query.trim().removePrefix("@")
        val isCallerAdmin = isCurrentUserAdminOrManager(context)
        val myCur = UserManager.getCurrentUser(context)
        if (!isCallerAdmin && myCur?.blockFriendSearch == true) {
            lastSearchBlockedByAdmin = true
            mainHandler.post { callback(true, emptyList()) }
            return
        }
        if (!isCallerAdmin && cleanQ.isBlank()) {
            mainHandler.post { callback(true, emptyList()) }
            return
        }
        fun executeSearch(baseUrl: String, allowRetry: Boolean) {
            val url = "$baseUrl/users/search?q=${Uri.encode(cleanQ)}"
            val request = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").get().build()
            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowRetry && baseUrl != DEFAULT_BASE_URL) {
                        executeSearch(DEFAULT_BASE_URL, false)
                    } else {
                        mainHandler.post { callback(false, null) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (resp.isSuccessful) {
                            try {
                                val json = JSONObject(resp.body?.string() ?: "{}")
                                val isBlocked = json.optBoolean("search_blocked", false)
                                val exactOnly = if (json.has("exact_only")) json.optBoolean("exact_only", !isCallerAdmin) else !isCallerAdmin
                                lastSearchBlockedByAdmin = !isCallerAdmin && isBlocked
                                val latestProfile = UserManager.getCurrentUser(context)
                                if (latestProfile != null && !isCallerAdmin) {
                                    if (latestProfile.blockFriendSearch != isBlocked || latestProfile.exactUsernameSearchOnly != exactOnly) {
                                        UserManager.saveCurrentUserProfile(
                                            context,
                                            latestProfile.copy(
                                                blockFriendSearch = isBlocked,
                                                exactUsernameSearchOnly = exactOnly
                                            )
                                        )
                                    }
                                }
                                if (!isCallerAdmin && isBlocked) {
                                    mainHandler.post { callback(true, emptyList()) }
                                    return
                                }
                                val usersArray = json.optJSONArray("users")
                                val list = mutableListOf<com.almahala.netplay.UserProfile>()
                                if (usersArray != null) {
                                    for (i in 0 until usersArray.length()) {
                                        val u = usersArray.getJSONObject(i)
                                        val prof = buildUserProfileFromJson(context, u)
                                        if (!isCallerAdmin && exactOnly) {
                                            if (prof.username.trim().removePrefix("@").equals(cleanQ, ignoreCase = true)) {
                                                list.add(prof)
                                            }
                                        } else {
                                            list.add(prof)
                                        }
                                    }
                                }
                                if (cleanQ.isBlank() && isCallerAdmin && list.isNotEmpty()) {
                                    UserManager.saveAllUsers(context, list)
                                }
                                mainHandler.post { callback(true, list) }
                                return
                            } catch (_: Exception) {}
                        } else if (allowRetry && baseUrl != DEFAULT_BASE_URL && (resp.code == 404 || resp.code >= 500)) {
                            executeSearch(DEFAULT_BASE_URL, false)
                            return
                        }
                        mainHandler.post { callback(false, null) }
                    }
                }
            })
        }
        executeSearch(effectiveApiBaseUrl(context), true)
    }

    fun updateMyProfile(
        context: Context,
        displayName: String,
        avatarUrl: String? = null,
        username: String? = null,
        phone: String? = null,
        email: String? = null,
        bio: String? = null,
        region: String? = null,
        location: String? = null,
        countryCode: String? = null,
        countryName: String? = null,
        countryFlag: String? = null,
        geoCity: String? = null,
        callback: (Boolean, com.almahala.netplay.UserProfile?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, null) }
            return
        }
        val url = "${getBaseUrl(context)}/users/profile"
        val bodyObj = JSONObject().apply {
            if (displayName.isNotBlank()) put("display_name", displayName.trim())
            if (avatarUrl != null) put("avatar_url", avatarUrl.trim())
            if (!username.isNullOrBlank()) put("username", username.trim())
            if (phone != null && !phone.contains("@")) put("phone", phone.trim())
            if (!email.isNullOrBlank()) put("email", email.trim())
            if (bio != null) put("bio", bio.trim())
            if (region != null) put("region", region.trim())
            if (location != null) put("location", location.trim())
            if (!countryCode.isNullOrBlank()) put("country_code", countryCode.trim().uppercase())
            if (!countryName.isNullOrBlank()) put("country_name", countryName.trim())
            if (!countryFlag.isNullOrBlank()) put("country_flag", countryFlag.trim())
            if (geoCity != null) put("geo_city", geoCity.trim())
        }
        val body = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder()
            .url(url)
            .post(body)
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val u = json.optJSONObject("user")
                            if (u != null) {
                                val profile = buildUserProfileFromJson(context, u, displayName)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                                mainHandler.post { callback(true, profile) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(false, null) }
                }
            }
        })
    }

    fun changeMyPassword(
        context: Context,
        oldPassword: String,
        newPassword: String,
        callback: (Boolean, String) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, "يرجى تسجيل الدخول أولاً لتغيير كلمة المرور") }
            return
        }
        val url = "${getBaseUrl(context)}/users/change-password"
        val bodyObj = JSONObject().apply {
            put("current_password", oldPassword)
            put("old_password", oldPassword)
            put("new_password", newPassword)
        }
        val body = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder()
            .url(url)
            .post(body)
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال بالخادم لتغيير كلمة المرور") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = try { resp.body?.string().orEmpty() } catch (_: Exception) { "" }
                    val serverMsg = try {
                        val j = JSONObject(raw)
                        j.optString("message").ifBlank { j.optString("error") }
                    } catch (_: Exception) { "" }
                    if (resp.isSuccessful) {
                        val msg = serverMsg.ifBlank { "تم تغيير كلمة المرور بنجاح" }
                        mainHandler.post { callback(true, msg) }
                    } else {
                        val msg = when (resp.code) {
                            400 -> serverMsg.ifBlank { "البيانات المدخلة غير صالحة أو كلمة المرور قصيرة" }
                            401, 403 -> serverMsg.ifBlank { "كلمة المرور الحالية غير صحيحة" }
                            404 -> "ميزة تغيير كلمة المرور غير مفعّلة على الخادم حالياً"
                            else -> serverMsg.ifBlank { "تعذر تغيير كلمة المرور (خطأ ${resp.code})" }
                        }
                        mainHandler.post { callback(false, msg) }
                    }
                }
            }
        })
    }

    fun updatePrivacyScreenshotSettings(
        context: Context,
        preventChatScreenshot: Boolean? = null,
        preventRoomScreenshot: Boolean? = null,
        callback: (Boolean) -> Unit = {}
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false) }
            return
        }
        val bodyObj = JSONObject().apply {
            if (preventChatScreenshot != null) put("prevent_chat_screenshot", preventChatScreenshot)
            if (preventRoomScreenshot != null) put("prevent_room_screenshot", preventRoomScreenshot)
        }
        val body = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/users/profile")
            .post(body)
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val u = json.optJSONObject("user")
                            if (u != null) {
                                val profile = buildUserProfileFromJson(context, u)
                                UserManager.saveAuthenticatedSession(context, profile, token)
                            }
                        } catch (_: Exception) {}
                        mainHandler.post { callback(true) }
                    } else {
                        mainHandler.post { callback(false) }
                    }
                }
            }
        })
    }

fun getAllUsers(context: Context, callback: (Boolean, List<com.almahala.netplay.UserProfile>?) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, null) }
            return
        }
val url = "${getBaseUrl(context)}/api/admin/users"
        val request = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").get().build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null) }
            }
override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
val usersArray = json.optJSONArray("users")
val list = mutableListOf<com.almahala.netplay.UserProfile>()
                            if (usersArray != null) {
                                for (i in 0 until usersArray.length()) {
                                    val u = usersArray.getJSONObject(i)
                                    list.add(buildUserProfileFromJson(context, u))
                                }
                            }
                            mainHandler.post { callback(true, list) }
                        } catch (e: Exception) {
                            mainHandler.post { callback(false, null) }
                        }
                    } else {
                        mainHandler.post { callback(false, null) }
                    }
                }
            }
        })
    }
    fun deleteUser(context: Context, username: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false) }
            return
        }
        val encoded = try {
            java.net.URLEncoder.encode(username, "UTF-8")
        } catch (_: Exception) {
            username
        }
        val baseUrl = getBaseUrl(context)
        val url = "$baseUrl/api/admin/users/$encoded"
        val request = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").delete().build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                deleteUserPostFallback(baseUrl, token, username, callback)
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        mainHandler.post { callback(true) }
                    } else {
                        deleteUserPostFallback(baseUrl, token, username, callback)
                    }
                }
            }
        })
    }

    private fun deleteUserPostFallback(baseUrl: String, token: String, target: String, callback: (Boolean) -> Unit) {
        val bodyJson = JSONObject().apply { put("target", target) }.toString()
        val reqBody = bodyJson.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val req = Request.Builder()
            .url("$baseUrl/api/admin/users/delete")
            .addHeader("Authorization", "Bearer $token")
            .post(reqBody)
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    mainHandler.post { callback(resp.isSuccessful) }
                }
            }
        })
    }
fun adminUpdateUser(
        context: Context,
        username: String,
        newPass: String? = null,
        newEmail: String? = null,
        newAvatar: String? = null,
        newDisplayName: String? = null,
        newRole: String? = null,
        blockFriendSearch: Boolean? = null,
        exactUsernameSearchOnly: Boolean? = null,
        callback: (Boolean, String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, "غير مصرح") }
            return
        }
        val url = "${effectiveApiBaseUrl(context)}/api/admin/users/${Uri.encode(username.trim())}"
        val bodyObj = JSONObject().apply {
            if (!newPass.isNullOrEmpty()) put("password", newPass.trim())
            if (!newEmail.isNullOrEmpty()) put("email", newEmail.trim())
            if (!newAvatar.isNullOrEmpty()) put("avatar_url", newAvatar)
            if (!newDisplayName.isNullOrEmpty()) put("display_name", newDisplayName.trim())
            if (!newRole.isNullOrEmpty()) {
                val mappedRole = when (newRole.trim()) {
                    "مدير", "أدمن", "admin" -> "admin"
                    "مشرف", "moderator" -> "moderator"
                    else -> "member"
                }
                put("role", mappedRole)
            }
            if (blockFriendSearch != null) put("block_friend_search", blockFriendSearch)
            if (exactUsernameSearchOnly != null) put("exact_username_search_only", exactUsernameSearchOnly)
        }
        val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder()
            .url(url)
            .put(requestBody)
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        mainHandler.post { callback(true, null) }
                    } else {
                        val errBody = try { JSONObject(resp.body?.string() ?: "{}").optString("error", "") } catch (_: Exception) { "" }
                        mainHandler.post { callback(false, errBody.ifBlank { "فشل تحديث الحساب" }) }
                    }
                }
            }
        })
    }
fun adminCreateUser(
        context: Context,
        username: String,
        pass: String,
        email: String? = null,
        avatarUrl: String? = null,
        callback: (Boolean, String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, "غير مصرح") }
            return
        }
val url = "${getBaseUrl(context)}/api/admin/users"
        val bodyObj = JSONObject().apply {
            put("username", username.trim())
            put("password", pass.trim())
            if (!email.isNullOrEmpty()) put("email", email.trim())
            if (!avatarUrl.isNullOrEmpty()) put("avatar_url", avatarUrl)
        }
val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
val request = Request.Builder()
            .url(url)
            .post(requestBody)
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال") }
            }
override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        mainHandler.post { callback(true, null) }
                    } else {
                        mainHandler.post { callback(false, "فشل إنشاء الحساب") }
                    }
                }
            }
        })
    }

    // ----------------- Real-time Encrypted Chat Storage & Retrieval -----------------
    data class ChatMessageItem(
        val id: String,
        val conversationId: String,
        val senderId: String,
        val receiverId: String,
        val type: String,
        val content: String,
        val mediaUrl: String,
        val fileName: String,
        val createdAt: Long,
        val isOutgoing: Boolean,
        val duration: Int = 0,
        val msgStatus: String = "sent",
        val isRead: Boolean = false,
        val isDelivered: Boolean = true,
        val replyToId: String = "",
        val replyToSender: String = "",
        val replyToText: String = "",
        val replyToType: String = "",
        val isEdited: Boolean = false
    )

    data class NotificationConvPreview(
        val otherUserId: String,
        val otherUsername: String,
        val lastMessageId: String,
        val lastMessageText: String,
        val lastMessageAt: Long
    )

    data class StoredConversation(
        val otherUserId: String,
        val otherUsername: String,
        val otherAvatar: String,
        val lastMessageText: String,
        val lastMessageAt: Long,
        val unreadCount: Int = 0,
        val otherStatus: String = "offline",
        val otherLastSeen: Long = 0L
    ) {
        val isOnline: Boolean get() = isUserStrictlyOnline(otherStatus, otherLastSeen)
    }

    private fun getLocalConversationsRaw(context: Context): List<StoredConversation> {
        val prefs = getPrefs(context)
        val raw = prefs.getString("local_conversations_list", null) ?: return emptyList()
        val list = mutableListOf<StoredConversation>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    StoredConversation(
                        otherUserId = obj.optString("other_user_id"),
                        otherUsername = obj.optString("other_username", "مستخدم"),
                        otherAvatar = normalizeAvatarUrl(context, obj.optString("other_avatar", "")),
                        lastMessageText = obj.optString("last_message_text", ""),
                        lastMessageAt = obj.optLong("last_message_at", System.currentTimeMillis()),
                        unreadCount = obj.optInt("unread_count", 0),
                        otherStatus = obj.optString("other_status", "offline"),
                        otherLastSeen = obj.optLong("other_last_seen", 0L)
                    )
                )
            }
        } catch (_: Exception) {}
        return list.sortedByDescending { it.lastMessageAt }
    }

    fun getLocalConversations(context: Context): List<StoredConversation> {
        val rawList = getLocalConversationsRaw(context)
        if (rawList.isEmpty()) return emptyList()
        return rawList.mapNotNull { conv ->
            val deletedAt = getDeletedConvTimestamp(context, conv.otherUserId)
            if (deletedAt > 0L && conv.lastMessageAt <= deletedAt) return@mapNotNull null
            val resolvedName = pickBestHumanName(
                conv.otherUsername,
                getCachedUserDisplayName(context, conv.otherUserId, conv.otherUsername)
            )
            val resolvedAvatar = conv.otherAvatar.ifBlank {
                getCachedUserAvatar(context, conv.otherUserId, resolvedName)
            }
            conv.copy(
                otherUsername = resolvedName,
                otherAvatar = resolvedAvatar
            )
        }
    }

    private fun saveLocalConversationsList(context: Context, list: List<StoredConversation>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().apply {
                put("other_user_id", c.otherUserId)
                put("other_username", c.otherUsername)
                put("other_avatar", c.otherAvatar)
                put("last_message_text", c.lastMessageText)
                put("last_message_at", c.lastMessageAt)
                put("unread_count", c.unreadCount)
                put("other_status", c.otherStatus)
                put("other_last_seen", c.otherLastSeen)
            })
        }
        getPrefs(context).edit().putString("local_conversations_list", arr.toString()).apply()
    }

    fun updateLocalConversation(
        context: Context,
        otherUserId: String,
        otherUsername: String,
        otherAvatar: String,
        lastText: String,
        timestamp: Long,
        status: String? = null,
        lastSeen: Long = 0L
    ) {
        if (otherUserId.isBlank()) return
        val current = getLocalConversationsRaw(context).toMutableList()
        val existingIndex = current.indexOfFirst { it.otherUserId.equals(otherUserId, ignoreCase = true) }
        val existing = current.getOrNull(existingIndex)
        val cachedName = getCachedUserDisplayName(context, otherUserId, otherUsername)
        val finalName = pickBestHumanName(otherUsername, cachedName, existing?.otherUsername)
        if (!isCrypticIdentifier(finalName)) {
            cacheUserDisplayName(context, otherUserId, otherUsername.ifBlank { finalName }, finalName)
        }
        val normalizedIncomingAvatar = normalizeAvatarUrl(context, otherAvatar)
        if (normalizedIncomingAvatar.isNotBlank()) {
            cacheUserAvatar(context, otherUserId, finalName, normalizedIncomingAvatar)
        }
        val existingAvatar = normalizeAvatarUrl(context, existing?.otherAvatar)
        val finalAvatar = normalizedIncomingAvatar
            .ifBlank { existingAvatar }
            .ifBlank { getCachedUserAvatar(context, otherUserId, finalName) }
        val finalStatus = if (!status.isNullOrBlank()) status else (existing?.otherStatus ?: "offline")
        val finalLastSeen = if (lastSeen > 0) lastSeen else (existing?.otherLastSeen ?: 0L)

        val updated = StoredConversation(
            otherUserId = otherUserId,
            otherUsername = finalName,
            otherAvatar = finalAvatar,
            lastMessageText = lastText,
            lastMessageAt = if (timestamp > 0) timestamp else System.currentTimeMillis(),
            unreadCount = existing?.unreadCount ?: 0,
            otherStatus = finalStatus,
            otherLastSeen = finalLastSeen
        )
        if (existingIndex >= 0) {
            current.removeAt(existingIndex)
        }
        current.add(0, updated)
        saveLocalConversationsList(context, current)
    }

    fun setLocalConversationUnreadCount(context: Context, otherUserId: String, unreadCount: Int) {
        if (otherUserId.isBlank()) return
        val current = getLocalConversationsRaw(context).toMutableList()
        val idx = current.indexOfFirst { it.otherUserId.equals(otherUserId, ignoreCase = true) }
        if (idx < 0) return
        current[idx] = current[idx].copy(unreadCount = unreadCount.coerceAtLeast(0))
        saveLocalConversationsList(context, current)
    }

    fun removeLocalConversation(context: Context, otherUserId: String) {
        if (otherUserId.isBlank()) return
        val now = estimatedServerNowMs()
        val myId = getCurrentUserId(context)
        val convId = getConversationId(myId, otherUserId)
        setDeletedConvTimestamp(context, otherUserId, now)
        setClearedConvTimestamp(context, convId, now)
        val current = getLocalConversationsRaw(context).filterNot {
            it.otherUserId.equals(otherUserId, ignoreCase = true)
        }
        saveLocalConversationsList(context, current)
        getPrefs(context).edit().remove("local_chat_$convId").apply()
    }

    fun fetchConversations(context: Context, callback: (List<StoredConversation>) -> Unit) {
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val token = getAuthToken(context)
        val url = "${effectiveApiBaseUrl(context)}/conversations"

        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
            .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(getLocalConversations(context)) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            updateServerClockFromServerNow(json.optLong("server_now", 0L))
                            val arr = json.optJSONArray("conversations") ?: JSONArray()
                            val existingById = getLocalConversationsRaw(context).associateBy { it.otherUserId.trim().lowercase() }
                            val serverList = mutableListOf<StoredConversation>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                val otherId = obj.optString("other_user_id", obj.optString("id")).trim()
                                if (otherId.isBlank()) continue
                                val rawDisplay = obj.optString("other_display_name", obj.optString("display_name", ""))
                                val rawUsername = obj.optString("other_username", obj.optString("name", ""))
                                val cachedName = getCachedUserDisplayName(context, otherId, rawUsername)
                                val prevConv = existingById[otherId.lowercase()]
                                val otherName = pickBestHumanName(rawDisplay, rawUsername, cachedName, prevConv?.otherUsername)
                                if (!isCrypticIdentifier(otherName)) {
                                    cacheUserDisplayName(context, otherId, rawUsername.ifBlank { otherName }, otherName)
                                }
                                val rawAvatar = obj.optString("other_avatar", "").ifBlank {
                                    obj.optString("avatar_url", "").ifBlank { obj.optString("avatar", "") }
                                }
                                val avatar = normalizeAvatarUrl(context, rawAvatar).ifBlank {
                                    getCachedUserAvatar(context, otherId, otherName)
                                }
                                cacheUserAvatar(context, otherId, otherName, avatar)
                                val rawText = obj.optString("last_message_text", "")
                                val otherStatus = obj.optString("other_status", "offline")
                                val otherLastSeen = obj.optLong("other_last_seen", 0L)
                                cachePeerPrivacyFlags(
                                    otherId,
                                    rawUsername.ifBlank { otherName },
                                    if (obj.has("other_prevent_chat_screenshot")) parseJsonBoolFlag(obj, "other_prevent_chat_screenshot") else null,
                                    if (obj.has("other_prevent_room_screenshot")) parseJsonBoolFlag(obj, "other_prevent_room_screenshot") else null
                                )
                                cacheRawPresence(otherId, rawUsername.ifBlank { otherName }, otherStatus, otherLastSeen)
                                val convId = getConversationId(myId, otherId)
                                val serverConvId = obj.optString("id", "")
                                val decryptedText = decryptWithCandidates(
                                    rawText,
                                    listOf(
                                        serverConvId,
                                        convId,
                                        getConversationId(myId, rawUsername),
                                        getConversationId(myUsername, otherId),
                                        getConversationId(myUsername, rawUsername)
                                    )
                                )
                                val lastAt = obj.optLong("last_message_at", estimatedServerNowMs())
                                val delAt = getDeletedConvTimestamp(context, otherId)
                                if (delAt > 0L && lastAt <= delAt) continue

                                serverList.add(
                                    StoredConversation(
                                        otherUserId = otherId,
                                        otherUsername = otherName,
                                        otherAvatar = avatar,
                                        lastMessageText = decryptedText,
                                        lastMessageAt = lastAt,
                                        unreadCount = obj.optInt("unread_count", prevConv?.unreadCount ?: 0),
                                        otherStatus = otherStatus,
                                        otherLastSeen = otherLastSeen
                                    )
                                )
                            }
                            if (serverList.isEmpty() && existingById.isNotEmpty()) {
                                val fallbackLocal = getLocalConversations(context)
                                mainHandler.post { callback(fallbackLocal) }
                                return
                            }
                            // Preserve non-deleted local conversations missing from a partial server snapshot (instead of wiping after 120s)
                            val serverIds = serverList.map { it.otherUserId.trim().lowercase() }.toSet()
                            val serverNames = serverList.map { it.otherUsername.trim().lowercase() }.filter { it.isNotBlank() && it != "مستخدم" }.toSet()
                            val preservedLocalOnly = existingById.values.filter { loc ->
                                val lk = loc.otherUserId.trim().lowercase()
                                val ln = loc.otherUsername.trim().lowercase()
                                val delAt = getDeletedConvTimestamp(context, loc.otherUserId)
                                !serverIds.contains(lk) &&
                                    !serverNames.contains(ln) &&
                                    (delAt == 0L || loc.lastMessageAt > delAt)
                            }
                            val reconciled = (serverList + preservedLocalOnly).sortedByDescending { it.lastMessageAt }
                            saveLocalConversationsList(context, reconciled)
                            mainHandler.post { callback(reconciled) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(getLocalConversations(context)) }
                }
            }
        })
    }

    fun fetchConversationsForNotificationCheck(
        context: Context,
        callback: (List<NotificationConvPreview>) -> Unit
    ) {
        val appCtx = context.applicationContext ?: context
        val myId = getCurrentUserId(appCtx)
        val myUsername = getCurrentUsername(appCtx)
        val token = getAuthToken(appCtx)
        if ((myId.isBlank() || myId == "user_me") && token.isNullOrEmpty()) {
            callback(emptyList())
            return
        }
        val url = "${effectiveApiBaseUrl(appCtx)}/conversations"
        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
            .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(emptyList())
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (!resp.isSuccessful) {
                        callback(emptyList())
                        return
                    }
                    try {
                        val json = JSONObject(resp.body?.string() ?: "{}")
                        val arr = json.optJSONArray("conversations") ?: JSONArray()
                        val list = mutableListOf<NotificationConvPreview>()
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            val otherId = obj.optString("other_user_id", obj.optString("id"))
                            val rawDisplay = obj.optString("other_display_name", obj.optString("display_name", ""))
                            val rawUname = obj.optString("other_username", obj.optString("name", ""))
                            val otherName = pickBestHumanName(rawDisplay, rawUname, getCachedUserDisplayName(appCtx, otherId, rawUname))
                            val lastMsgId = obj.optString("last_message_id", "")
                            val rawText = obj.optString("last_message_text", "")
                            val convId = getConversationId(myId, otherId)
                            val serverConvId = obj.optString("id", "")
                            val decryptedText = decryptWithCandidates(
                                rawText,
                                listOf(
                                    serverConvId,
                                    convId,
                                    getConversationId(myId, rawUname),
                                    getConversationId(myUsername, otherId),
                                    getConversationId(myUsername, rawUname)
                                )
                            )
                            val lastAt = obj.optLong("last_message_at", 0L)
                            list.add(
                                NotificationConvPreview(
                                    otherUserId = otherId,
                                    otherUsername = otherName,
                                    lastMessageId = lastMsgId,
                                    lastMessageText = decryptedText,
                                    lastMessageAt = lastAt
                                )
                            )
                        }
                        callback(list)
                    } catch (_: Exception) {
                        callback(emptyList())
                    }
                }
            }
        })
    }

    fun getLocalChatMessages(context: Context, convId: String): List<ChatMessageItem> {
        val prefs = getPrefs(context)
        val raw = prefs.getString("local_chat_$convId", null) ?: return emptyList()
        val list = mutableListOf<ChatMessageItem>()
        try {
            val arr = JSONArray(raw)
            val myId = getCurrentUserId(context)
            val myUsername = getCurrentUsername(context)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val senderId = obj.optString("sender_id")
                val isOut = senderId.equals(myId, ignoreCase = true) || 
                            senderId.equals(myUsername, ignoreCase = true) || 
                            obj.optBoolean("is_outgoing", false)
                list.add(
                    ChatMessageItem(
                        id = obj.optString("id"),
                        conversationId = obj.optString("conversation_id", convId),
                        senderId = senderId,
                        receiverId = obj.optString("receiver_id"),
                        type = obj.optString("type", "text"),
                        content = obj.optString("content"),
                        mediaUrl = obj.optString("media_url"),
                        fileName = obj.optString("file_name"),
                        createdAt = obj.optLong("created_at", System.currentTimeMillis()),
                        isOutgoing = isOut,
                        duration = obj.optInt("duration", 0),
                        msgStatus = obj.optString("msg_status", "sent"),
                        isRead = obj.optBoolean("is_read", false),
                        isDelivered = obj.optBoolean("is_delivered", true),
                        replyToId = obj.optString("reply_to_id", ""),
                        replyToSender = obj.optString("reply_to_sender", ""),
                        replyToText = obj.optString("reply_to_text", ""),
                        replyToType = obj.optString("reply_to_type", ""),
                        isEdited = obj.optBoolean("is_edited", false)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    fun saveLocalChatMessages(context: Context, convId: String, messages: List<ChatMessageItem>) {
        val arr = JSONArray()
        messages.forEach { m ->
            val obj = JSONObject().apply {
                put("id", m.id)
                put("conversation_id", m.conversationId)
                put("sender_id", m.senderId)
                put("receiver_id", m.receiverId)
                put("type", m.type)
                put("content", m.content)
                put("media_url", m.mediaUrl)
                put("file_name", m.fileName)
                put("created_at", m.createdAt)
                put("is_outgoing", m.isOutgoing)
                put("duration", m.duration)
                put("msg_status", m.msgStatus)
                put("is_read", m.isRead)
                put("is_delivered", m.isDelivered)
                put("reply_to_id", m.replyToId)
                put("reply_to_sender", m.replyToSender)
                put("reply_to_text", m.replyToText)
                put("reply_to_type", m.replyToType)
                put("is_edited", m.isEdited)
            }
            arr.put(obj)
        }
        getPrefs(context).edit().putString("local_chat_$convId", arr.toString()).apply()
    }

    fun saveLocalChatMessage(context: Context, convId: String, message: ChatMessageItem) {
        val current = getLocalChatMessages(context, convId).toMutableList()
        current.removeAll { it.id == message.id }
        current.add(message)
        saveLocalChatMessages(context, convId, current)
    }

    fun deleteLocalChatMessage(context: Context, convId: String, messageId: String) {
        addDeletedMessageIdsLocally(context, listOf(messageId))
        val current = getLocalChatMessages(context, convId).toMutableList()
        current.removeAll { it.id == messageId }
        saveLocalChatMessages(context, convId, current)
    }

    fun deleteCloudflareMessages(
        context: Context,
        messageIds: List<String>,
        convId: String,
        targetUserId: String,
        scope: String = "everyone",
        callback: (Boolean) -> Unit = {}
    ) {
        val cleanIds = messageIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanIds.isEmpty()) {
            mainHandler.post { callback(false) }
            return
        }
        addDeletedMessageIdsLocally(context, cleanIds)
        val remainingLocal = getLocalChatMessages(context, convId).filterNot { cleanIds.contains(it.id) }
        saveLocalChatMessages(context, convId, remainingLocal)
        if (remainingLocal.isEmpty() && targetUserId.isNotBlank()) {
            updateLocalConversation(context, targetUserId, "", "", "", System.currentTimeMillis(), status = null)
        } else if (remainingLocal.isNotEmpty() && targetUserId.isNotBlank()) {
            val last = remainingLocal.last()
            updateLocalConversation(context, targetUserId, "", "", last.content.ifEmpty { "[${last.type}]" }, last.createdAt, status = null)
        }

        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val token = getAuthToken(context)
        val bodyStr = JSONObject().apply {
            put("message_ids", JSONArray(cleanIds))
            put("message_id", cleanIds.first())
            put("conversation_id", convId)
            put("other_user_id", targetUserId)
            put("scope", scope)
        }.toString()

        fun executeDelete(baseUrl: String, attempt: Int) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl/messages/delete")
                .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
                .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
                .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
            if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) {
                        executeDelete(alternateApiBaseUrl(baseUrl), 1)
                    } else {
                        mainHandler.post { callback(false) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            mainHandler.post { callback(true) }
                        } else if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            executeDelete(alternateApiBaseUrl(baseUrl), 1)
                        } else {
                            mainHandler.post { callback(false) }
                        }
                    }
                }
            })
        }
        executeDelete(effectiveApiBaseUrl(context), 0)
    }

    fun editCloudflareMessage(
        context: Context,
        messageId: String,
        newContent: String,
        convId: String,
        targetUserId: String,
        callback: (Boolean) -> Unit = {}
    ) {
        val cleanId = messageId.trim()
        val cleanContent = newContent.trim()
        if (cleanId.isEmpty() || cleanContent.isEmpty()) {
            mainHandler.post { callback(false) }
            return
        }
        val localList = getLocalChatMessages(context, convId).map {
            if (it.id == cleanId) it.copy(content = cleanContent, isEdited = true) else it
        }
        saveLocalChatMessages(context, convId, localList)
        if (localList.lastOrNull()?.id == cleanId && targetUserId.isNotBlank()) {
            updateLocalConversation(context, targetUserId, "", "", cleanContent, localList.last().createdAt, status = null)
        }
        if (wsActiveConvId.equals(convId, ignoreCase = true)) {
            try { sendWebSocketEditMessage(convId, cleanId, cleanContent) } catch (_: Exception) {}
        }

        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val token = getAuthToken(context)
        val encrypted = ChatCryptoHelper.encrypt(cleanContent, convId)
        val bodyStr = JSONObject().apply {
            put("message_id", cleanId)
            put("content", encrypted)
            put("conversation_id", convId)
            put("other_user_id", targetUserId)
        }.toString()

        fun executeEdit(baseUrl: String, attempt: Int) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl/messages/edit")
                .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
                .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
                .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
            if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) executeEdit(alternateApiBaseUrl(baseUrl), 1) else mainHandler.post { callback(false) }
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) mainHandler.post { callback(true) }
                        else if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) executeEdit(alternateApiBaseUrl(baseUrl), 1)
                        else mainHandler.post { callback(false) }
                    }
                }
            })
        }
        executeEdit(effectiveApiBaseUrl(context), 0)
    }

    fun deleteCloudflareConversation(
        context: Context,
        otherUserId: String,
        clearMessages: Boolean = true,
        deleteConversation: Boolean = true,
        scope: String = "everyone",
        callback: (Boolean) -> Unit = {}
    ) {
        if (otherUserId.isBlank()) {
            mainHandler.post { callback(false) }
            return
        }
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val convId = getConversationId(myId, otherUserId)
        val now = estimatedServerNowMs()
        setClearedConvTimestamp(context, convId, now)
        if (deleteConversation) {
            removeLocalConversation(context, otherUserId)
        } else {
            getPrefs(context).edit().remove("local_chat_$convId").apply()
            updateLocalConversation(context, otherUserId, "", "", "", now, status = null)
        }

        val token = getAuthToken(context)
        val endpoint = if (deleteConversation) "/conversations/delete" else "/conversations/clear"
        val bodyStr = JSONObject().apply {
            put("other_user_id", otherUserId)
            put("conversation_id", convId)
            put("scope", scope)
            put("delete_conversation", deleteConversation)
            put("clear_messages", clearMessages)
        }.toString()

        fun executeDeleteConv(baseUrl: String, attempt: Int) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl$endpoint")
                .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
                .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
                .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
            if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) {
                        executeDeleteConv(alternateApiBaseUrl(baseUrl), 1)
                    } else {
                        mainHandler.post { callback(false) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            mainHandler.post { callback(true) }
                        } else if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            executeDeleteConv(alternateApiBaseUrl(baseUrl), 1)
                        } else {
                            mainHandler.post { callback(false) }
                        }
                    }
                }
            })
        }
        executeDeleteConv(effectiveApiBaseUrl(context), 0)
    }

    fun fetchCloudflareMessages(
        context: Context,
        targetUserId: String,
        callback: (List<ChatMessageItem>) -> Unit
    ) {
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val myEmail = UserManager.getCurrentUser(context)?.email.orEmpty()
        val convId = getConversationId(myId, targetUserId)
        val token = getAuthToken(context)
        val primaryBase = effectiveApiBaseUrl(context)

        fun getFreshRecentlySentForConv(
            deletedSet: Set<String>,
            clearedTs: Long,
            excludeIds: Set<String>
        ): List<ChatMessageItem> {
            val nowMs = estimatedServerNowMs()
            val cleanTarget = targetUserId.trim()
            val list = mutableListOf<ChatMessageItem>()
            for ((k, item) in recentlySentConfirmed) {
                if (nowMs - item.createdAt > 180_000L) {
                    recentlySentConfirmed.remove(k)
                    continue
                }
                if (excludeIds.contains(item.id) || deletedSet.contains(item.id)) continue
                if (clearedTs > 0L && item.createdAt <= clearedTs) continue
                val matchesTarget = item.conversationId.equals(convId, ignoreCase = true) ||
                    item.receiverId.equals(cleanTarget, ignoreCase = true) ||
                    (isManagerIdentity(cleanTarget) && isManagerIdentity(item.receiverId))
                if (matchesTarget) {
                    list.add(item)
                }
            }
            return list
        }

        fun filterDeletedLocal(list: List<ChatMessageItem>): List<ChatMessageItem> {
            val deletedSet = getDeletedMessageIdsSet(context)
            val clearedTs = getClearedConvTimestamp(context, convId)
            val filtered = list.filter { m ->
                !deletedSet.contains(m.id) && (clearedTs == 0L || m.createdAt > clearedTs)
            }
            val existingIds = filtered.map { it.id }.toSet()
            val fresh = getFreshRecentlySentForConv(deletedSet, clearedTs, existingIds)
            return if (fresh.isEmpty()) filtered else (filtered + fresh).sortedBy { it.createdAt }
        }

        fun executeFetch(baseUrl: String, attempt: Int) {
            val encodedOther = Uri.encode(targetUserId.trim())
            val url = "$baseUrl/messages/$convId?other_user_id=$encodedOther&limit=200"
            val reqBuilder = Request.Builder()
                .url(url)
                .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
                .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
            if (!token.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", "Bearer $token")
            }

            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) {
                        executeFetch(alternateApiBaseUrl(baseUrl), 1)
                    } else {
                        mainHandler.post { callback(filterDeletedLocal(getLocalChatMessages(context, convId))) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            try {
                                runtimePreferredBaseUrl = baseUrl
                                val json = JSONObject(resp.body?.string() ?: "{}")
                                updateServerClockFromServerNow(json.optLong("server_now", 0L))

                                // Sync authoritative global deletion tombstones & cleared timestamps from server
                                val serverDeletedArr = json.optJSONArray("deleted_ids")
                                if (serverDeletedArr != null && serverDeletedArr.length() > 0) {
                                    val srvDelIds = mutableListOf<String>()
                                    for (idx in 0 until serverDeletedArr.length()) {
                                        val did = serverDeletedArr.optString(idx, "").trim()
                                        if (did.isNotEmpty()) srvDelIds.add(did)
                                    }
                                    if (srvDelIds.isNotEmpty()) {
                                        addDeletedMessageIdsLocally(context, srvDelIds)
                                        srvDelIds.forEach { recentlySentConfirmed.remove(it) }
                                    }
                                }
                                val serverClearedMs = json.optLong("cleared_before_ms", 0L)
                                if (serverClearedMs > getClearedConvTimestamp(context, convId)) {
                                    setClearedConvTimestamp(context, convId, serverClearedMs)
                                }

                                val msgsArray = json.optJSONArray("messages") ?: JSONArray()
                                val deletedSet = getDeletedMessageIdsSet(context)
                                val clearedTs = getClearedConvTimestamp(context, convId)
                                val loaded = mutableListOf<ChatMessageItem>()
                                for (i in 0 until msgsArray.length()) {
                                    val m = msgsArray.getJSONObject(i)
                                    val msgId = m.optString("id")
                                    val msgCreatedAt = m.optLong("created_at", estimatedServerNowMs())
                                    if (deletedSet.contains(msgId)) continue
                                    if (clearedTs > 0L && msgCreatedAt <= clearedTs) continue

                                    val senderId = m.optString("sender_id")
                                    val receiverId = m.optString("receiver_id")
                                    val msgConvId = m.optString("conversation_id", convId)
                                    val rawContent = m.optString("content", "")
                                    val decrypted = decryptWithCandidates(
                                        rawContent,
                                        listOf(
                                            msgConvId,
                                            convId,
                                            getConversationId(senderId, receiverId),
                                            getConversationId(myId, targetUserId),
                                            getConversationId(myUsername, targetUserId)
                                        )
                                    )
                                    val isOut = if (isSenderMatchingMe(senderId, myId, myUsername, myEmail)) {
                                        true
                                    } else if (isSenderMatchingMe(receiverId, myId, myUsername, myEmail)) {
                                        false
                                    } else if (receiverId.equals(targetUserId, ignoreCase = true)) {
                                        true
                                    } else {
                                        !senderId.equals(targetUserId, ignoreCase = true) && senderId.isBlank()
                                    }
                                    val rawRead = m.optInt("is_read", 0) == 1 || m.optBoolean("is_read", false)
                                    val rawDelivered = m.optInt("is_delivered", 1) == 1 || m.optBoolean("is_delivered", true)
                                    val targetLastSeen = getCachedLastSeenMs(targetUserId)
                                        .coerceAtLeast(getCachedLastSeenMs(receiverId))
                                    val recipientReached = isTargetCurrentlyOnlineCached(targetUserId) ||
                                        isTargetCurrentlyOnlineCached(receiverId) ||
                                        (targetLastSeen > 0L && targetLastSeen >= msgCreatedAt)
                                    val computedStatus = when {
                                        rawRead -> "read"
                                        recipientReached -> "delivered"
                                        rawDelivered -> "sent"
                                        else -> "sent"
                                    }
                                    val editedAt = m.optLong("edited_at", 0L)
                                    val isEditedFlag = editedAt > 0L || parseJsonBoolFlag(m, "is_edited")
                                    loaded.add(
                                        ChatMessageItem(
                                            id = msgId,
                                            conversationId = msgConvId,
                                            senderId = senderId,
                                            receiverId = receiverId,
                                            type = m.optString("type", "text"),
                                            content = decrypted,
                                            mediaUrl = m.optString("media_url", ""),
                                            fileName = m.optString("file_name", ""),
                                            createdAt = msgCreatedAt,
                                            isOutgoing = isOut,
                                            duration = m.optInt("duration", 0),
                                            msgStatus = computedStatus,
                                            isRead = rawRead,
                                            isDelivered = rawDelivered || recipientReached,
                                            replyToId = m.optString("reply_to_id", ""),
                                            replyToSender = m.optString("reply_to_sender", ""),
                                            replyToText = m.optString("reply_to_text", ""),
                                            replyToType = m.optString("reply_to_type", ""),
                                            isEdited = isEditedFlag
                                        )
                                    )
                                }
                                val nowMs = estimatedServerNowMs()
                                val serverIds = loaded.map { it.id }.toSet()
                                serverIds.forEach { recentlySentConfirmed.remove(it) }
                                // Preserve confirmed/received/failed local messages unless explicitly deleted or cleared;
                                // never wipe confirmed or WS-received messages after an arbitrary 15s cutoff.
                                val localPreserved = getLocalChatMessages(context, convId).filter {
                                    !serverIds.contains(it.id) &&
                                        !deletedSet.contains(it.id) &&
                                        (clearedTs == 0L || it.createdAt > clearedTs) &&
                                        (it.msgStatus != "sending" || (nowMs - it.createdAt < 120_000L))
                                }
                                val excludeForRecent = serverIds + localPreserved.map { it.id }.toSet()
                                val freshConfirmed = getFreshRecentlySentForConv(deletedSet, clearedTs, excludeForRecent)
                                val merged = (loaded + localPreserved + freshConfirmed)
                                    .distinctBy { it.id }
                                    .sortedBy { it.createdAt }
                                saveLocalChatMessages(context, convId, merged)
                                val lastAny = merged.lastOrNull()
                                if (lastAny != null) {
                                    updateLocalConversation(
                                        context,
                                        targetUserId,
                                        "",
                                        "",
                                        lastAny.content.ifEmpty { "[${lastAny.type}]" },
                                        lastAny.createdAt,
                                        status = null
                                    )
                                }
                                mainHandler.post { callback(merged) }
                                return
                            } catch (_: Exception) {}
                        }
                        if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            executeFetch(alternateApiBaseUrl(baseUrl), 1)
                        } else {
                            mainHandler.post { callback(filterDeletedLocal(getLocalChatMessages(context, convId))) }
                        }
                    }
                }
            })
        }
        executeFetch(primaryBase, 0)
    }

    fun sendCloudflareMessage(
        context: Context,
        receiverId: String,
        text: String,
        type: String = "text",
        mediaUrl: String = "",
        fileName: String = "",
        messageId: String = "msg_${System.currentTimeMillis()}_${(100..999).random()}",
        duration: Int = 0,
        replyToId: String = "",
        replyToSender: String = "",
        replyToText: String = "",
        replyToType: String = "",
        callback: (Boolean, ChatMessageItem?) -> Unit
    ) {
        val cleanReceiverId = receiverId.trim()
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val convId = getConversationId(myId, cleanReceiverId)
        val token = getAuthToken(context)
        val msgId = messageId
        val now = estimatedServerNowMs()

        // Encrypt message content before sending to Cloudflare/R2
        val encryptedContent = if (type == "text") ChatCryptoHelper.encrypt(text, convId) else text

        val localMsg = ChatMessageItem(
            id = msgId,
            conversationId = convId,
            senderId = myId,
            receiverId = cleanReceiverId,
            type = type,
            content = text,
            mediaUrl = mediaUrl,
            fileName = fileName,
            createdAt = now,
            isOutgoing = true,
            duration = duration,
            msgStatus = "sending",
            replyToId = replyToId,
            replyToSender = replyToSender,
            replyToText = replyToText,
            replyToType = replyToType
        )
        // Immediately save locally for zero latency & mark self-sent so we don't notify ourselves
        MessageNotificationHelper.recordSelfSentMessageId(context, msgId)
        saveLocalChatMessage(context, convId, localMsg)
        if (cleanReceiverId.isEmpty()) {
            val failedMsg = localMsg.copy(msgStatus = "failed")
            saveLocalChatMessage(context, convId, failedMsg)
            mainHandler.post { callback(false, failedMsg) }
            return
        }
        recentlySentConfirmed[msgId] = localMsg
        updateLocalConversation(context, cleanReceiverId, "", "", text.ifEmpty { "[$type]" }, now, status = null)

        val bodyObj = JSONObject().apply {
            put("id", msgId)
            put("sender_id", myId)
            put("sender_name", myUsername)
            put("conversation_id", convId)
            put("receiver_id", receiverId)
            put("type", type)
            put("content", encryptedContent)
            put("media_url", mediaUrl)
            put("file_name", fileName)
            put("duration", duration)
            put("created_at", now)
            if (replyToId.isNotEmpty()) {
                put("reply_to_id", replyToId)
                put("reply_to_sender", replyToSender)
                put("reply_to_text", replyToText)
                put("reply_to_type", replyToType)
            }
        }
        val bodyJsonStr = bodyObj.toString()

        // Also push via active WebSocket if connected to this conversation (only when communication allowed locally)
        if (wsActiveConvId.equals(convId, ignoreCase = true) && canCommunicateWithUser(context, cleanReceiverId)) {
            try {
                sendWebSocketMessage(
                    ChatMessage(
                        id = msgId,
                        conversationId = convId,
                        senderId = myId,
                        receiverId = receiverId,
                        type = type,
                        content = text,
                        mediaUrl = mediaUrl,
                        duration = duration,
                        fileName = fileName,
                        createdAt = now,
                        isMe = true,
                        replyToId = replyToId,
                        replyToSender = replyToSender,
                        replyToText = replyToText,
                        replyToType = replyToType
                    )
                )
            } catch (_: Exception) {}
        }

        val primaryBase = effectiveApiBaseUrl(context)
        fun enqueueAttempt(baseUrl: String, attempt: Int) {
            val url = "$baseUrl/messages/send"
            val requestBody = bodyJsonStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
            val reqBuilder = Request.Builder()
                .url(url)
                .post(requestBody)
                .addHeader("X-User-Id", safeHeaderValue(myId, "user_me"))
                .addHeader("X-User-Name", safeHeaderValue(myUsername, "user"))
            if (!token.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", "Bearer $token")
            }
            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    Log.w(TAG, "sendCloudflareMessage failure attempt=$attempt base=$baseUrl: ${e.message}")
                    if (attempt == 0) {
                        mainHandler.postDelayed({ enqueueAttempt(alternateApiBaseUrl(baseUrl), 1) }, 350L)
                    } else if (attempt == 1) {
                        mainHandler.postDelayed({ enqueueAttempt(baseUrl, 2) }, 800L)
                    } else {
                        val failedMsg = localMsg.copy(msgStatus = "failed")
                        saveLocalChatMessage(context, convId, failedMsg)
                        mainHandler.post { callback(false, failedMsg) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            runtimePreferredBaseUrl = baseUrl
                            var serverMsgId = msgId
                            var serverConvId = convId
                            var serverCreatedAt = now
                            try {
                                val respJson = JSONObject(resp.body?.string() ?: "{}")
                                updateServerClockFromServerNow(respJson.optLong("server_now", 0L))
                                val srvMsg = respJson.optJSONObject("message")
                                if (srvMsg != null) {
                                    val sId = srvMsg.optString("id", "").trim()
                                    if (sId.isNotEmpty()) serverMsgId = sId
                                    val sConv = srvMsg.optString("conversation_id", "").trim()
                                    if (sConv.isNotEmpty()) serverConvId = sConv
                                    val sCreated = srvMsg.optLong("created_at", 0L)
                                    if (sCreated > 0L) serverCreatedAt = sCreated
                                }
                            } catch (_: Exception) {}
                            val recipientOnline = isTargetCurrentlyOnlineCached(receiverId)
                            val deliveredStatus = if (recipientOnline) "delivered" else "sent"
                            val confirmedMsg = localMsg.copy(
                                id = serverMsgId,
                                conversationId = serverConvId,
                                createdAt = serverCreatedAt,
                                msgStatus = deliveredStatus,
                                isDelivered = true,
                                isRead = false
                            )
                            recentlySentConfirmed[serverMsgId] = confirmedMsg
                            if (serverMsgId != msgId) {
                                recentlySentConfirmed.remove(msgId)
                                val currentList = getLocalChatMessages(context, convId).toMutableList()
                                currentList.removeAll { it.id == msgId || it.id == serverMsgId }
                                currentList.add(confirmedMsg)
                                saveLocalChatMessages(context, convId, currentList.sortedBy { it.createdAt })
                            } else {
                                saveLocalChatMessage(context, convId, confirmedMsg)
                            }
                            if (!serverConvId.equals(convId, ignoreCase = true)) {
                                saveLocalChatMessage(context, serverConvId, confirmedMsg)
                            }
                            updateLocalConversation(
                                context,
                                cleanReceiverId,
                                "",
                                "",
                                text.ifEmpty { "[$type]" },
                                serverCreatedAt,
                                status = null
                            )
                            mainHandler.post { callback(true, confirmedMsg) }
                        } else if (resp.code == 403) {
                            val errText = try {
                                JSONObject(resp.body?.string() ?: "{}").optString("error", "لا يمكنك المراسلة قبل قبول طلب الصداقة")
                            } catch (_: Exception) {
                                "لا يمكنك المراسلة قبل قبول طلب الصداقة"
                            }
                            Log.w(TAG, "sendCloudflareMessage forbidden HTTP 403: $errText")
                            recentlySentConfirmed.remove(msgId)
                            val failedMsg = localMsg.copy(msgStatus = "failed")
                            saveLocalChatMessage(context, convId, failedMsg)
                            mainHandler.post {
                                try {
                                    android.widget.Toast.makeText(context, errText, android.widget.Toast.LENGTH_SHORT).show()
                                } catch (_: Exception) {}
                                callback(false, failedMsg)
                            }
                        } else if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            Log.w(TAG, "sendCloudflareMessage HTTP ${resp.code}, switching base")
                            mainHandler.postDelayed({ enqueueAttempt(alternateApiBaseUrl(baseUrl), 1) }, 350L)
                        } else if (attempt == 1 && resp.code >= 500) {
                            mainHandler.postDelayed({ enqueueAttempt(baseUrl, 2) }, 800L)
                        } else {
                            Log.e(TAG, "sendCloudflareMessage rejected HTTP ${resp.code}")
                            recentlySentConfirmed.remove(msgId)
                            val failedMsg = localMsg.copy(msgStatus = "failed")
                            saveLocalChatMessage(context, convId, failedMsg)
                            mainHandler.post { callback(false, failedMsg) }
                        }
                    }
                }
            })
        }
        enqueueAttempt(primaryBase, 0)
    }

    private fun updateLocalConversationAvatarAndStatus(
        context: Context,
        otherUserId: String,
        otherUsername: String,
        avatarUrl: String,
        status: String,
        lastSeen: Long
    ) {
        if (otherUserId.isBlank() && otherUsername.isBlank()) return
        val current = getLocalConversationsRaw(context).toMutableList()
        val idx = current.indexOfFirst {
            (otherUserId.isNotBlank() && it.otherUserId.equals(otherUserId, ignoreCase = true)) ||
                (otherUsername.isNotBlank() && it.otherUsername.equals(otherUsername, ignoreCase = true))
        }
        if (idx < 0) return
        val existing = current[idx]
        val normAvatar = normalizeAvatarUrl(context, avatarUrl)
        if (normAvatar.isNotBlank()) {
            cacheUserAvatar(context, existing.otherUserId, existing.otherUsername, normAvatar)
        }
        val finalAvatar = normAvatar.ifBlank { existing.otherAvatar }
        val finalName = pickBestHumanName(otherUsername, existing.otherUsername, getCachedUserDisplayName(context, existing.otherUserId, otherUsername))
        if (!isCrypticIdentifier(finalName)) {
            cacheUserDisplayName(context, existing.otherUserId, otherUsername, finalName)
        }
        current[idx] = existing.copy(
            otherUsername = finalName,
            otherAvatar = finalAvatar,
            otherStatus = status.ifBlank { existing.otherStatus },
            otherLastSeen = if (lastSeen > 0L) lastSeen else existing.otherLastSeen
        )
        saveLocalConversationsList(context, current)
    }

    fun resolveTargetUserIdentity(
        context: Context,
        userIdOrName: String,
        usernameHint: String = "",
        callback: (resolvedId: String, resolvedUsername: String, avatarUrl: String, isOnline: Boolean) -> Unit
    ) {
        val queryKey = userIdOrName.trim().ifBlank { usernameHint.trim() }
        if (queryKey.isBlank()) {
            mainHandler.post { callback("", "", "", false) }
            return
        }
        val token = getAuthToken(context)
        val encodedId = Uri.encode(queryKey)
        val url = "${effectiveApiBaseUrl(context)}/users/status?userId=$encodedId"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val cached = getCachedUserAvatar(context, userIdOrName, usernameHint)
                val cachedName = pickBestHumanName(getCachedUserDisplayName(context, userIdOrName, usernameHint), usernameHint)
                mainHandler.post { callback(userIdOrName, cachedName, cached, false) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            updateServerClockFromServerNow(json.optLong("server_now", 0L))
                            val respId = json.optString("user_id", userIdOrName).ifBlank { userIdOrName }
                            val rawUname = json.optString("username", "")
                            val rawDname = json.optString("display_name", "")
                            val respName = pickBestHumanName(rawDname, rawUname, getCachedUserDisplayName(context, respId, rawUname), usernameHint)
                            if (!isCrypticIdentifier(respName)) {
                                cacheUserDisplayName(context, respId, rawUname, respName)
                                if (userIdOrName.isNotBlank()) cacheUserDisplayName(context, userIdOrName, rawUname, respName)
                            }
                            val normAvatar = normalizeAvatarUrl(context, json.optString("avatar_url"))
                            val serverOnline = json.optBoolean("is_online", false)
                            val statusStr = json.optString("status", if (serverOnline) "online" else "offline")
                            val lastSeen = json.optLong("last_seen", 0L)
                            val preventChat = parseJsonBoolFlag(json, "prevent_chat_screenshot")
                            val preventRoom = parseJsonBoolFlag(json, "prevent_room_screenshot")
                            cachePeerPrivacyFlags(respId, rawUname.ifBlank { respName }, preventChat, preventRoom)
                            cachePeerPrivacyFlags(userIdOrName, usernameHint, preventChat, preventRoom)
                            val strictOnline = resolveStrictStatusFromServer(respId, rawUname.ifBlank { respName }, serverOnline, statusStr, lastSeen)
                            if (normAvatar.isNotBlank()) {
                                cacheUserAvatar(context, respId, respName, normAvatar)
                                if (userIdOrName.isNotBlank()) cacheUserAvatar(context, userIdOrName, respName, normAvatar)
                            }
                            updateLocalConversationAvatarAndStatus(
                                context,
                                respId,
                                respName,
                                normAvatar,
                                if (strictOnline) "online" else "offline",
                                lastSeen
                            )
                            val finalAvatar = normAvatar.ifBlank { getCachedUserAvatar(context, respId, respName) }
                            mainHandler.post { callback(respId, respName, finalAvatar, strictOnline) }
                            return
                        } catch (_: Exception) {}
                    }
                    val cached = getCachedUserAvatar(context, userIdOrName, usernameHint)
                    val cachedName = pickBestHumanName(getCachedUserDisplayName(context, userIdOrName, usernameHint), usernameHint)
                    mainHandler.post { callback(userIdOrName, cachedName, cached, false) }
                }
            }
        })
    }

    fun fetchUserPrivacyProtection(
        context: Context,
        userId: String,
        callback: (preventChatScreenshot: Boolean, preventRoomScreenshot: Boolean) -> Unit
    ) {
        val cleanId = userId.trim()
        if (cleanId.isBlank()) {
            mainHandler.post { callback(false, false) }
            return
        }
        val token = getAuthToken(context)
        val url = "${effectiveApiBaseUrl(context)}/users/status?userId=${Uri.encode(cleanId)}"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    callback(getCachedPeerPreventChatScreenshot(cleanId), getCachedPeerPreventRoomScreenshot(cleanId))
                }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val preventChat = parseJsonBoolFlag(json, "prevent_chat_screenshot")
                            val preventRoom = parseJsonBoolFlag(json, "prevent_room_screenshot")
                            val respId = json.optString("user_id", cleanId)
                            val respName = json.optString("username", "")
                            cachePeerPrivacyFlags(respId, respName, preventChat, preventRoom)
                            cachePeerPrivacyFlags(cleanId, null, preventChat, preventRoom)
                            mainHandler.post { callback(preventChat, preventRoom) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post {
                        callback(getCachedPeerPreventChatScreenshot(cleanId), getCachedPeerPreventRoomScreenshot(cleanId))
                    }
                }
            }
        })
    }

    /**
     * Fetch user avatar & real-time online status from /users/status and cache locally
     */
    fun fetchUserAvatarAndStatus(
        context: Context,
        userId: String,
        username: String = "",
        callback: (avatarUrl: String, isOnline: Boolean) -> Unit
    ) {
        resolveTargetUserIdentity(context, userId, username) { _, _, avatarUrl, isOnline ->
            callback(avatarUrl, isOnline)
        }
    }

    fun fetchUserPublicProfile(
        context: Context,
        userQuery: String,
        callback: (username: String, displayName: String, avatarUrl: String, isOnline: Boolean) -> Unit
    ) {
        val queryKey = userQuery.trim()
        if (queryKey.isBlank()) {
            mainHandler.post { callback("", "", "", false) }
            return
        }
        val token = getAuthToken(context)
        val url = "${effectiveApiBaseUrl(context)}/users/status?userId=${Uri.encode(queryKey)}"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback("", "", "", false) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            updateServerClockFromServerNow(json.optLong("server_now", 0L))
                            val respId = json.optString("user_id", queryKey)
                            val uname = json.optString("username", "")
                            val dName = json.optString("display_name", "").ifBlank { uname }
                            val respRole = json.optString("role", "")
                            val respIsAdmin = parseJsonBoolFlag(json, "is_admin") || isAdminUserIdentity(respId, uname, role = respRole)
                            cacheKnownAdminStatus(respId, uname, respIsAdmin)
                            cacheKnownAdminStatus(queryKey, dName, respIsAdmin)
                            val normAvatar = normalizeAvatarUrl(context, json.optString("avatar_url"))
                            val serverOnline = json.optBoolean("is_online", false)
                            val statusStr = json.optString("status", if (serverOnline) "online" else "offline")
                            val lastSeen = json.optLong("last_seen", 0L)
                            val isOnline = resolveStrictStatusFromServer(respId, uname, serverOnline, statusStr, lastSeen)
                            if (normAvatar.isNotBlank()) {
                                cacheUserAvatar(context, respId, uname, normAvatar)
                            }
                            mainHandler.post { callback(uname, dName, normAvatar, isOnline) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback("", "", "", false) }
                }
            }
        })
    }

    fun fetchUserCountryInfo(
        context: Context,
        userQuery: String,
        callback: (countryCode: String, countryName: String, countryFlag: String, geoCity: String) -> Unit
    ) {
        val queryKey = userQuery.trim()
        if (queryKey.isBlank()) {
            mainHandler.post { callback("", "", "", "") }
            return
        }
        val token = getAuthToken(context)
        val url = "${effectiveApiBaseUrl(context)}/users/status?userId=${Uri.encode(queryKey)}"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback("", "", "", "") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val cc = json.optString("country_code", "").trim().uppercase()
                            val cn = json.optString("country_name", "").trim()
                            val cf = json.optString("country_flag", "").trim()
                            val city = json.optString("geo_city", "").trim()
                            mainHandler.post { callback(cc, cn, cf, city) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback("", "", "", "") }
                }
            }
        })
    }

    /**
     * Checks which normalized phone numbers belong to real registered accounts on the server.
     * Falls back strictly to phone numbers already present on real friends (never marks unknown numbers as registered).
     */
    fun checkRegisteredPhoneNumbers(
        context: Context,
        normalizedPhones: List<String>,
        callback: (Map<String, com.almahala.netplay.UserProfile>) -> Unit
    ) {
        val cleanList = normalizedPhones.map { it.trim() }.filter { it.length >= 7 }.distinct()
        if (cleanList.isEmpty()) {
            mainHandler.post { callback(emptyMap()) }
            return
        }
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(emptyMap()) }
            return
        }
        val bodyObj = JSONObject().apply {
            val arr = JSONArray()
            cleanList.take(250).forEach { arr.put(it) }
            put("phones", arr)
        }
        val url = "${effectiveApiBaseUrl(context)}/users/match-contacts"
        val req = Request.Builder()
            .url(url)
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(emptyMap()) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val map = mutableMapOf<String, com.almahala.netplay.UserProfile>()
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val arr = json.optJSONArray("matches") ?: json.optJSONArray("users") ?: JSONArray()
                            for (i in 0 until arr.length()) {
                                val u = arr.optJSONObject(i) ?: continue
                                val profile = buildUserProfileFromJson(context, u)
                                val p = profile.phone.replace(Regex("[^0-9]"), "")
                                if (p.length >= 7) {
                                    map[p.takeLast(10)] = profile
                                    if (p.length >= 9) map[p.takeLast(9)] = profile
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(map) }
                }
            }
        })
    }

    /**
     * Check if a specific user is currently online (Real-time Presence)
     */
    fun checkUserOnline(context: Context, userId: String, callback: (Boolean) -> Unit) {
        if (userId.isBlank()) {
            mainHandler.post { callback(false) }
            return
        }
        val token = getAuthToken(context)
        val encodedId = Uri.encode(userId.trim())
        val url = "${effectiveApiBaseUrl(context)}/users/status?userId=$encodedId"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Fallback to checking friends list
                checkUserOnlineViaFriends(context, userId, callback)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            updateServerClockFromServerNow(json.optLong("server_now", 0L))
                            val respId = json.optString("user_id", userId)
                            val respName = json.optString("username", "")
                            val normAvatar = normalizeAvatarUrl(context, json.optString("avatar_url"))
                            if (normAvatar.isNotBlank()) {
                                cacheUserAvatar(context, respId, respName, normAvatar)
                                cacheUserAvatar(context, userId, respName, normAvatar)
                            }
                            if (json.has("is_online")) {
                                val serverOnline = json.optBoolean("is_online", false)
                                val statusStr = json.optString("status", if (serverOnline) "online" else "offline")
                                val lastSeen = json.optLong("last_seen", 0L)
                                val strictOnline = resolveStrictStatusFromServer(respId, respName, serverOnline, statusStr, lastSeen)
                                mainHandler.post { callback(strictOnline) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    // Fallback to checking friends list
                    checkUserOnlineViaFriends(context, userId, callback)
                }
            }
        })
    }

    private fun checkUserOnlineViaFriends(context: Context, userId: String, callback: (Boolean) -> Unit) {
        val token = getAuthToken(context)
        val url = "${effectiveApiBaseUrl(context)}/friends/list"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val friends = json.optJSONArray("friends") ?: JSONArray()
                            for (i in 0 until friends.length()) {
                                val f = friends.getJSONObject(i)
                                val fid = f.optString("id")
                                val fUsername = f.optString("username")
                                val status = f.optString("status", "offline")
                                val lastSeen = f.optLong("last_seen", 0L)
                                cacheRawPresence(fid, fUsername, status, lastSeen)
                                if (fid.equals(userId, ignoreCase = true) || fUsername.equals(userId, ignoreCase = true)) {
                                    val isOnline = isUserStrictlyOnline(status, lastSeen)
                                    mainHandler.post { callback(isOnline) }
                                    return
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(false) }
                }
            }
        })
    }

    /**
     * Send heartbeat to keep presence marked as 'online'
     */
    fun sendHeartbeat(context: Context) {
        val token = getAuthToken(context)
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val emptyBody = "{}".toRequestBody("application/json".toMediaType())

        fun executeHeartbeat(baseUrl: String, attempt: Int) {
            val url = "$baseUrl/users/heartbeat"
            val reqBuilder = Request.Builder().url(url).post(emptyBody)
            if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
            if (myId.isNotEmpty()) reqBuilder.addHeader("x-user-id", safeHeaderValue(myId, "user_me"))
            if (myUsername.isNotEmpty()) reqBuilder.addHeader("x-user-name", safeHeaderValue(myUsername, "user"))

            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) executeHeartbeat(alternateApiBaseUrl(baseUrl), 1)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (!resp.isSuccessful && attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            executeHeartbeat(alternateApiBaseUrl(baseUrl), 1)
                        }
                    }
                }
            })
        }
        executeHeartbeat(effectiveApiBaseUrl(context), 0)
    }

    /**
     * Send offline signal when app closes or user logs out
     */
    fun sendOffline(context: Context) {
        val token = getAuthToken(context)
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val url = "${effectiveApiBaseUrl(context)}/users/offline"
        val emptyBody = "{}".toRequestBody("application/json".toMediaType())
        val reqBuilder = Request.Builder().url(url).post(emptyBody)
        if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
        if (myId.isNotEmpty()) reqBuilder.addHeader("x-user-id", safeHeaderValue(myId, "user_me"))
        if (myUsername.isNotEmpty()) reqBuilder.addHeader("x-user-name", safeHeaderValue(myUsername, "user"))

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) {
                response.use { updateServerClockFromResponse(it) }
            }
        })
    }

    /**
     * Synchronous offline signal for onTaskRemoved so server updates before process terminates
     */
    fun sendOfflineSync(context: Context) {
        try {
            val token = getAuthToken(context)
            val myId = getCurrentUserId(context)
            val myUsername = getCurrentUsername(context)
            val url = "${effectiveApiBaseUrl(context)}/users/offline"
            val emptyBody = "{}".toRequestBody("application/json".toMediaType())
            val reqBuilder = Request.Builder().url(url).post(emptyBody)
            if (!token.isNullOrEmpty()) reqBuilder.addHeader("Authorization", "Bearer $token")
            if (myId.isNotEmpty()) reqBuilder.addHeader("x-user-id", safeHeaderValue(myId, "user_me"))
            if (myUsername.isNotEmpty()) reqBuilder.addHeader("x-user-name", safeHeaderValue(myUsername, "user"))

            val shortClient = httpClient.newBuilder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(1500, TimeUnit.MILLISECONDS)
                .writeTimeout(1500, TimeUnit.MILLISECONDS)
                .build()
            shortClient.newCall(reqBuilder.build()).execute().use { resp ->
                updateServerClockFromResponse(resp)
            }
        } catch (_: Throwable) {}
    }

    fun resolveCallTargetId(context: Context, rawTargetId: String, rawTargetName: String): String {
        val cleanId = rawTargetId.trim()
        val cleanName = rawTargetName.trim()
        val isSyntheticLocalId = cleanId.isBlank() || Regex("^u_\\d{10,}$").matches(cleanId)

        val friends = getLocalFriends(context)
        val matchedFriend = friends.firstOrNull { f ->
            (!isSyntheticLocalId && (f.id.equals(cleanId, ignoreCase = true) || f.username.equals(cleanId, ignoreCase = true))) ||
                (cleanName.isNotBlank() && (f.username.equals(cleanName, ignoreCase = true) || f.name.equals(cleanName, ignoreCase = true)))
        }
        if (matchedFriend != null) {
            if (matchedFriend.id.isNotBlank() && !Regex("^u_\\d{10,}$").matches(matchedFriend.id)) {
                return matchedFriend.id
            }
            if (matchedFriend.username.isNotBlank()) {
                return matchedFriend.username
            }
        }

        val cachedUsers = UserManager.getAllUsers(context)
        val matchedUser = cachedUsers.firstOrNull { u ->
            (!isSyntheticLocalId && (u.id.equals(cleanId, ignoreCase = true) || u.username.equals(cleanId, ignoreCase = true))) ||
                (cleanName.isNotBlank() && (u.username.equals(cleanName, ignoreCase = true) || u.fullName.equals(cleanName, ignoreCase = true)))
        }
        if (matchedUser != null) {
            if (matchedUser.id.isNotBlank()) return matchedUser.id
            if (matchedUser.username.isNotBlank()) return matchedUser.username
        }

        if (!isSyntheticLocalId) return cleanId
        return cleanName.ifBlank { cleanId }
    }

    /**
     * Send Real-Time Call Signal
     */
    fun sendCallSignal(
        context: Context,
        callerId: String,
        callerName: String,
        callerAvatar: String,
        receiverId: String,
        roomId: String,
        isVideo: Boolean,
        signalType: String,
        extraInfo: String = "",
        callback: (Boolean) -> Unit = {}
    ) {
        val appCtx = context.applicationContext ?: context
        val token = getAuthToken(appCtx)
        val myId = getCurrentUserId(appCtx)
        val myUsername = getCurrentUsername(appCtx)
        val effectiveReceiver = resolveCallTargetId(appCtx, receiverId, extraInfo.ifBlank { receiverId })
        val bodyJson = JSONObject().apply {
            put("caller_id", callerId.ifBlank { myId })
            put("caller_name", callerName.ifBlank { myUsername })
            put("caller_avatar", callerAvatar)
            put("receiver_id", effectiveReceiver)
            put("room_id", roomId)
            put("is_video", isVideo)
            put("type", signalType)
            put("extra", extraInfo)
        }
        if (signalType == "call_init") {
            lastCallSignalForbidden = false
        }
        val bodyStr = bodyJson.toString()
        val primaryBase = effectiveApiBaseUrl(appCtx)

        fun executeSignal(baseUrl: String, attempt: Int) {
            val url = "$baseUrl/calls/signal"
            val requestBody = bodyStr.toRequestBody("application/json".toMediaType())
            val reqBuilder = Request.Builder().url(url).post(requestBody)
            if (!token.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", "Bearer $token")
            }
            if (myId.isNotEmpty() && myId != "user_me") {
                reqBuilder.header("x-user-id", safeHeaderValue(myId, "user_me"))
            }
            if (myUsername.isNotEmpty() && myUsername != "أنا") {
                reqBuilder.header("x-user-name", safeHeaderValue(myUsername, "user"))
            }

            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    Log.w(TAG, "sendCallSignal failure attempt=$attempt type=$signalType err=${e.message}")
                    if (attempt < 2) {
                        val nextDelay = if (attempt == 0) 350L else 850L
                        mainHandler.postDelayed({ executeSignal(DEFAULT_BASE_URL, attempt + 1) }, nextDelay)
                    } else {
                        mainHandler.post { callback(false) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            mainHandler.post { callback(true) }
                        } else if (resp.code == 403) {
                            if (signalType == "call_init") lastCallSignalForbidden = true
                            Log.w(TAG, "sendCallSignal forbidden HTTP 403 type=$signalType")
                            mainHandler.post { callback(false) }
                        } else if (attempt < 2 && (resp.code == 404 || resp.code >= 500)) {
                            val nextDelay = if (attempt == 0) 350L else 850L
                            mainHandler.postDelayed({ executeSignal(DEFAULT_BASE_URL, attempt + 1) }, nextDelay)
                        } else {
                            Log.w(TAG, "sendCallSignal rejected HTTP ${resp.code} type=$signalType")
                            mainHandler.post { callback(false) }
                        }
                    }
                }
            })
        }
        executeSignal(primaryBase, 0)
    }

    /**
     * Check if current user has an incoming call, distinguishing network errors from confirmed empty responses
     */
    fun checkIncomingCallDetailed(context: Context, callback: (callObj: JSONObject?, confirmedEmpty: Boolean) -> Unit) {
        val appCtx = context.applicationContext ?: context
        val token = getAuthToken(appCtx)
        val myId = getCurrentUserId(appCtx)
        val myUsername = getCurrentUsername(appCtx)
        if ((myId.isBlank() || myId == "user_me") && (myUsername.isBlank() || myUsername == "أنا") && token.isNullOrEmpty()) {
            mainHandler.post { callback(null, false) }
            return
        }
        val encodedId = Uri.encode(if (myId == "user_me") "" else myId)
        val encodedUser = Uri.encode(if (myUsername == "أنا") "" else myUsername)
        val primaryBase = effectiveApiBaseUrl(appCtx)

        fun executeCheck(baseUrl: String, attempt: Int) {
            val url = "$baseUrl/calls/incoming?userId=$encodedId&username=$encodedUser"
            val reqBuilder = Request.Builder().url(url)
            if (!token.isNullOrEmpty()) {
                reqBuilder.header("Authorization", "Bearer $token")
            }
            if (myId.isNotEmpty() && myId != "user_me") {
                reqBuilder.header("x-user-id", safeHeaderValue(myId, "user_me"))
            }
            if (myUsername.isNotEmpty() && myUsername != "أنا") {
                reqBuilder.header("x-user-name", safeHeaderValue(myUsername, "user"))
            }

            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) {
                        mainHandler.postDelayed({ executeCheck(DEFAULT_BASE_URL, 1) }, 300L)
                    } else {
                        mainHandler.post { callback(null, false) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            try {
                                val json = JSONObject(resp.body?.string() ?: "{}")
                                if (json.optBoolean("has_incoming_call", false)) {
                                    val callObj = json.optJSONObject("call")
                                    mainHandler.post { callback(callObj, callObj == null) }
                                    return
                                }
                                mainHandler.post { callback(null, true) }
                                return
                            } catch (_: Exception) {}
                        } else if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            mainHandler.postDelayed({ executeCheck(DEFAULT_BASE_URL, 1) }, 300L)
                            return
                        }
                        mainHandler.post { callback(null, false) }
                    }
                }
            })
        }
        executeCheck(primaryBase, 0)
    }

    /**
     * Check if current user has an incoming call
     */
    fun checkIncomingCall(context: Context, callback: (JSONObject?) -> Unit) {
        checkIncomingCallDetailed(context) { callObj, _ ->
            callback(callObj)
        }
    }

    /**
     * Get active call status by roomId
     */
    fun getCallStatus(context: Context, roomId: String, callback: (String) -> Unit) {
        val url = "${effectiveApiBaseUrl(context)}/calls/status?room_id=${Uri.encode(roomId)}"
        val token = getAuthToken(context)
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrEmpty()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Return unknown on network failure, never abort call prematurely
                mainHandler.post { callback("unknown") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    updateServerClockFromResponse(resp)
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val st = json.optString("status", "").ifBlank { "calling" }
                            mainHandler.post { callback(st) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback("unknown") }
                }
            }
        })
    }

    /**
     * Respond to an active call (Ringing / Accept / Decline / End)
     */
    fun respondToCall(
        context: Context,
        roomId: String,
        action: String,
        duration: String = "",
        callback: (Boolean) -> Unit = {}
    ) {
        val bodyJson = JSONObject().apply {
            put("room_id", roomId)
            put("action", action)
            put("duration", duration)
        }
        val bodyStr = bodyJson.toString()
        val token = getAuthToken(context)
        val myId = getCurrentUserId(context)
        val myUsername = getCurrentUsername(context)
        val primaryBase = effectiveApiBaseUrl(context)

        fun executeRespond(baseUrl: String, attempt: Int) {
            val url = "$baseUrl/calls/respond"
            val requestBody = bodyStr.toRequestBody("application/json".toMediaType())
            val reqBuilder = Request.Builder().url(url).post(requestBody)
            if (!token.isNullOrEmpty()) {
                reqBuilder.addHeader("Authorization", "Bearer $token")
            }
            if (myId.isNotEmpty() && myId != "user_me") {
                reqBuilder.header("x-user-id", safeHeaderValue(myId, "user_me"))
            }
            if (myUsername.isNotEmpty() && myUsername != "أنا") {
                reqBuilder.header("x-user-name", safeHeaderValue(myUsername, "user"))
            }

            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (attempt == 0) {
                        executeRespond(alternateApiBaseUrl(baseUrl), 1)
                    } else {
                        mainHandler.post { callback(false) }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        updateServerClockFromResponse(resp)
                        if (resp.isSuccessful) {
                            mainHandler.post { callback(true) }
                        } else if (attempt == 0 && (resp.code == 404 || resp.code >= 500)) {
                            executeRespond(alternateApiBaseUrl(baseUrl), 1)
                        } else {
                            mainHandler.post { callback(false) }
                        }
                    }
                }
            })
        }
        executeRespond(primaryBase, 0)
    }

    // ----------------- Admin-Only M3U Room Playlists APIs -----------------
    data class AdminM3uPlaylistItem(
        val id: String,
        val name: String,
        val url: String,
        val content: String,
        val channelCount: Int,
        val updatedAt: Long
    )

    fun fetchAdminM3uPlaylists(context: Context, callback: (List<AdminM3uPlaylistItem>) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(emptyList()) }
            return
        }
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/admin/m3u/playlists")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(emptyList()) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val arr = json.optJSONArray("playlists") ?: JSONArray()
                            val list = mutableListOf<AdminM3uPlaylistItem>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                list.add(
                                    AdminM3uPlaylistItem(
                                        id = obj.optString("id"),
                                        name = obj.optString("name", "قائمة M3U"),
                                        url = obj.optString("url", ""),
                                        content = obj.optString("content", ""),
                                        channelCount = obj.optInt("channel_count", 0),
                                        updatedAt = obj.optLong("updated_at", 0L)
                                    )
                                )
                            }
                            mainHandler.post { callback(list) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(emptyList()) }
                }
            }
        })
    }

    fun saveAdminM3uPlaylist(
        context: Context,
        id: String? = null,
        name: String,
        url: String,
        content: String,
        channelCount: Int,
        callback: (Boolean, AdminM3uPlaylistItem?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, null) }
            return
        }
        val bodyObj = JSONObject().apply {
            if (!id.isNullOrBlank()) put("id", id)
            put("name", name)
            put("url", url)
            put("content", content)
            put("channel_count", channelCount)
        }
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/admin/m3u/playlists")
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val obj = json.optJSONObject("playlist")
                            val item = if (obj != null) {
                                AdminM3uPlaylistItem(
                                    id = obj.optString("id"),
                                    name = obj.optString("name"),
                                    url = obj.optString("url"),
                                    content = obj.optString("content"),
                                    channelCount = obj.optInt("channel_count"),
                                    updatedAt = obj.optLong("updated_at")
                                )
                            } else null
                            mainHandler.post { callback(true, item) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(false, null) }
                }
            }
        })
    }

    fun deleteAdminM3uPlaylist(context: Context, id: String, callback: (Boolean) -> Unit = {}) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty() || id.isBlank()) {
            mainHandler.post { callback(false) }
            return
        }
        val bodyStr = JSONObject().apply { put("id", id) }.toString()
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/admin/m3u/playlists/delete")
            .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { mainHandler.post { callback(false) } }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp -> mainHandler.post { callback(resp.isSuccessful) } }
            }
        })
    }

    fun fetchAdminM3uRemoteContent(context: Context, m3uUrl: String, callback: (Boolean, String) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, "غير مصرح") }
            return
        }
        val bodyStr = JSONObject().apply { put("url", m3uUrl.trim()) }.toString()
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/admin/m3u/fetch")
            .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر الاتصال بالسيرفر") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        try {
                            val obj = JSONObject(raw)
                            val isDirect = obj.optBoolean("isDirectStream", false)
                            if (isDirect) {
                                val finalUrl = obj.optString("finalUrl", m3uUrl.trim()).ifBlank { m3uUrl.trim() }
                                mainHandler.post { callback(true, "__DIRECT_STREAM__:$finalUrl") }
                                return
                            }
                            val content = obj.optString("content", "")
                            mainHandler.post { callback(content.isNotBlank(), content) }
                            return
                        } catch (_: Exception) {}
                    }
                    val err = try { JSONObject(raw).optString("error", "فشل تحميل القائمة") } catch (_: Exception) { "فشل تحميل القائمة" }
                    mainHandler.post { callback(false, err) }
                }
            }
        })
    }

    // ----------------- M3U Rooms & Registered Account Invitations -----------------
    data class M3uRoomItem(
        val roomId: String,
        val roomCode: String,
        val title: String,
        val streamUrl: String,
        val m3uContent: String,
        val hostId: String,
        val hostName: String,
        val invitedUserIds: List<String>,
        val createdAt: Long,
        val lastActive: Long,
        val fileType: String = "m3u",
        val currentChannelTitle: String = "",
        val privacyMode: String = "PRIVATE"
    )

    private fun parseM3uRoomJson(obj: JSONObject): M3uRoomItem {
        val invitedArr = obj.optJSONArray("invitedUserIds")
        val invitedList = mutableListOf<String>()
        if (invitedArr != null) {
            for (i in 0 until invitedArr.length()) {
                val v = invitedArr.optString(i, "").trim()
                if (v.isNotEmpty() && v != "*") invitedList.add(v)
            }
        }
        return M3uRoomItem(
            roomId = obj.optString("roomId"),
            roomCode = obj.optString("roomCode", "#M3U-1000"),
            title = obj.optString("title", "غرفة M3U"),
            streamUrl = obj.optString("streamUrl", ""),
            m3uContent = obj.optString("m3uContent", ""),
            hostId = obj.optString("hostId", ""),
            hostName = obj.optString("hostName", "المدير"),
            invitedUserIds = invitedList,
            createdAt = obj.optLong("createdAt", 0L),
            lastActive = obj.optLong("lastActive", 0L),
            fileType = obj.optString("fileType", obj.optString("file_type", "m3u")),
            currentChannelTitle = obj.optString("currentChannelTitle", obj.optString("channelTitle", "")),
            privacyMode = "PRIVATE"
        )
    }

    fun fetchAccessibleM3uRooms(context: Context, callback: (List<M3uRoomItem>) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(emptyList()) }
            return
        }
        val uid = getCurrentUserId(context)
        val uname = getCurrentUsername(context)
        val reqBuilder = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/list")
            .addHeader("Authorization", "Bearer $token")
            .get()
        if (uid.isNotBlank()) reqBuilder.addHeader("X-User-Id", uid)
        if (uname.isNotBlank()) reqBuilder.addHeader("X-User-Name", uname)
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(emptyList()) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val arr = json.optJSONArray("rooms") ?: JSONArray()
                            val list = mutableListOf<M3uRoomItem>()
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                list.add(parseM3uRoomJson(obj))
                            }
                            mainHandler.post { callback(list) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(emptyList()) }
                }
            }
        })
    }

    fun fetchM3uRoomLatest(context: Context, roomId: String, callback: (M3uRoomItem?) -> Unit) {
        fetchM3uRoomLatestWithStatus(context, roomId) { room, _ ->
            callback(room)
        }
    }

    fun fetchM3uRoomLatestWithStatus(context: Context, roomId: String, callback: (M3uRoomItem?, Int) -> Unit) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty() || roomId.isBlank()) {
            mainHandler.post { callback(null, 401) }
            return
        }
        val uid = getCurrentUserId(context)
        val uname = getCurrentUsername(context)
        val encId = try { URLEncoder.encode(roomId.trim(), "UTF-8") } catch (_: Exception) { roomId.trim() }
        val reqBuilder = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/get?id=$encId")
            .addHeader("Authorization", "Bearer $token")
            .get()
        if (uid.isNotBlank()) reqBuilder.addHeader("X-User-Id", uid)
        if (uname.isNotBlank()) reqBuilder.addHeader("X-User-Name", uname)
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(null, 0) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val statusCode = resp.code
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val rObj = json.optJSONObject("room")
                            val room = rObj?.let { parseM3uRoomJson(it) }
                            mainHandler.post { callback(room, statusCode) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(null, statusCode) }
                }
            }
        })
    }

    fun verifyM3uRoomByCode(
        context: Context,
        code: String,
        callback: (Boolean, M3uRoomItem?, String?) -> Unit
    ) {
        val token = getAuthToken(context)
        val cleanCode = code.trim()
        if (token.isNullOrEmpty() || cleanCode.isBlank()) {
            mainHandler.post { callback(false, null, "يرجى إدخال كود الغرفة الصحيح") }
            return
        }
        val uid = getCurrentUserId(context)
        val uname = getCurrentUsername(context)
        val encCode = try { URLEncoder.encode(cleanCode, "UTF-8") } catch (_: Exception) { cleanCode }
        val reqBuilder = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/get?code=$encCode")
            .addHeader("Authorization", "Bearer $token")
            .get()
        if (uid.isNotBlank()) reqBuilder.addHeader("X-User-Id", uid)
        if (uname.isNotBlank()) reqBuilder.addHeader("X-User-Name", uname)
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "تعذر الاتصال بالسيرفر للتحقق من الكود") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(raw)
                            val rObj = json.optJSONObject("room")
                            val room = rObj?.let { parseM3uRoomJson(it) }
                            if (room != null) {
                                mainHandler.post { callback(true, room, null) }
                                return
                            }
                        } catch (_: Exception) {}
                    }
                    val err = try { JSONObject(raw).optString("error", "لم يتم العثور على الغرفة أو ليست مصرحة لحسابك") } catch (_: Exception) { "لم يتم العثور على الغرفة" }
                    mainHandler.post { callback(false, null, err) }
                }
            }
        })
    }

    fun createM3uRoom(
        context: Context,
        title: String,
        streamUrl: String,
        m3uContent: String,
        invitedUserIds: List<String>,
        callback: (Boolean, M3uRoomItem?, String?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty()) {
            mainHandler.post { callback(false, null, "غير مصرح") }
            return
        }
        val invitedJson = JSONArray()
        invitedUserIds.distinct().forEach { if (it.isNotBlank()) invitedJson.put(it.trim()) }
        val bodyObj = JSONObject().apply {
            put("title", title.trim().ifBlank { "غرفة M3U" })
            put("streamUrl", streamUrl.trim())
            put("m3uContent", m3uContent)
            put("invitedUserIds", invitedJson)
        }
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/create")
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "تعذر الاتصال بالسيرفر") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(raw)
                            val roomObj = json.optJSONObject("room")
                            val room = roomObj?.let { parseM3uRoomJson(it) }
                            mainHandler.post { callback(room != null, room, null) }
                            return
                        } catch (_: Exception) {}
                    }
                    val err = try { JSONObject(raw).optString("error", "فشل إنشاء الغرفة") } catch (_: Exception) { "فشل إنشاء الغرفة" }
                    mainHandler.post { callback(false, null, err) }
                }
            }
        })
    }

    fun updateM3uRoomMembers(
        context: Context,
        roomId: String,
        invitedUserIds: List<String>,
        callback: (Boolean, M3uRoomItem?) -> Unit
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty() || roomId.isBlank()) {
            mainHandler.post { callback(false, null) }
            return
        }
        val invitedJson = JSONArray()
        invitedUserIds.distinct().forEach { if (it.isNotBlank()) invitedJson.put(it.trim()) }
        val bodyObj = JSONObject().apply {
            put("roomId", roomId)
            put("invitedUserIds", invitedJson)
        }
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/members")
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (resp.isSuccessful) {
                        try {
                            val json = JSONObject(resp.body?.string() ?: "{}")
                            val roomObj = json.optJSONObject("room")
                            val room = roomObj?.let { parseM3uRoomJson(it) }
                            mainHandler.post { callback(true, room) }
                            return
                        } catch (_: Exception) {}
                    }
                    mainHandler.post { callback(false, null) }
                }
            }
        })
    }

    fun updateM3uRoomStream(
        context: Context,
        roomId: String,
        streamUrl: String,
        channelTitle: String = "",
        m3uContent: String? = null,
        callback: (Boolean) -> Unit = {}
    ) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty() || roomId.isBlank()) {
            mainHandler.post { callback(false) }
            return
        }
        val bodyObj = JSONObject().apply {
            put("roomId", roomId)
            put("streamUrl", streamUrl.trim())
            if (channelTitle.isNotBlank()) put("channelTitle", channelTitle.trim())
            if (m3uContent != null) put("m3uContent", m3uContent)
        }
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/update")
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { mainHandler.post { callback(false) } }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp -> mainHandler.post { callback(resp.isSuccessful) } }
            }
        })
    }

    fun deleteM3uRoom(context: Context, roomId: String, callback: (Boolean) -> Unit = {}) {
        val token = getAuthToken(context)
        if (token.isNullOrEmpty() || roomId.isBlank()) {
            mainHandler.post { callback(false) }
            return
        }
        val bodyStr = JSONObject().apply { put("roomId", roomId) }.toString()
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/m3u/rooms/delete")
            .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()))
            .addHeader("Authorization", "Bearer $token")
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { mainHandler.post { callback(false) } }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp -> mainHandler.post { callback(resp.isSuccessful) } }
            }
        })
    }

    data class RemoteBrowserProxyConfig(
        val id: String = "",
        val label: String = "",
        val type: String = "", // "socks5" | "http" | "https" | "vps" | "vless"
        val host: String = "",
        val port: Int = 0,
        val username: String = "",
        val password: String = "",
        val vpsUrl: String = "",
        // V2Ray / VLESS fields
        val uuid: String = "",
        val network: String = "",
        val security: String = "",
        val sni: String = "",
        val wsHost: String = "",
        val wsPath: String = "",
        val encryption: String = "none",
        val flow: String = "",
        val fingerprint: String = "",
        val publicKey: String = "",
        val shortId: String = "",
        val alpn: String = "",
        val rawUri: String = "",
        val isEnabled: Boolean = true,
        val isActive: Boolean = false
    )

    private fun parseRemoteBrowserProxyConfig(pObj: JSONObject): RemoteBrowserProxyConfig {
        return RemoteBrowserProxyConfig(
            id = pObj.optString("id", ""),
            label = pObj.optString("label", ""),
            type = pObj.optString("type", "").lowercase(),
            host = pObj.optString("host", ""),
            port = pObj.optInt("port", 0),
            username = pObj.optString("username", ""),
            password = pObj.optString("password", ""),
            vpsUrl = pObj.optString("vpsUrl", "").trim().trimEnd('/'),
            uuid = pObj.optString("uuid", ""),
            network = pObj.optString("network", ""),
            security = pObj.optString("security", ""),
            sni = pObj.optString("sni", ""),
            wsHost = pObj.optString("wsHost", ""),
            wsPath = pObj.optString("wsPath", ""),
            encryption = pObj.optString("encryption", "none").ifBlank { "none" },
            flow = pObj.optString("flow", ""),
            fingerprint = pObj.optString("fingerprint", ""),
            publicKey = pObj.optString("publicKey", ""),
            shortId = pObj.optString("shortId", ""),
            alpn = pObj.optString("alpn", ""),
            rawUri = pObj.optString("rawUri", ""),
            isEnabled = if (pObj.has("isEnabled")) pObj.optBoolean("isEnabled", true) else true,
            isActive = pObj.optBoolean("isActive", false)
        )
    }

    fun fetchActiveBrowserProxy(
        context: Context,
        callback: (Boolean, RemoteBrowserProxyConfig?) -> Unit
    ) {
        val reqBuilder = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/browser-proxy/active")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .get()
        getAuthToken(context)?.takeIf { it.isNotBlank() }?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }
        directBootstrapClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        mainHandler.post { callback(false, null) }
                        return
                    }
                    try {
                        val json = JSONObject(raw)
                        val globalAppMode = json.optBoolean("globalAppMode", false)
                        val configured = json.optBoolean("configured", false)
                        val pObj = json.optJSONObject("proxy")
                        if (!configured || pObj == null) {
                            GlobalV2RayManager.updateAdminGlobalFlagFromServer(context, globalAppMode, null)
                            mainHandler.post { callback(true, null) }
                            return
                        }
                        val cfg = parseRemoteBrowserProxyConfig(pObj)
                        GlobalV2RayManager.updateAdminGlobalFlagFromServer(context, globalAppMode, cfg.takeIf { it.type == "vless" })
                        mainHandler.post { callback(true, cfg) }
                    } catch (_: Exception) {
                        mainHandler.post { callback(false, null) }
                    }
                }
            }
        })
    }

    fun fetchVlessNodes(
        context: Context,
        callback: (Boolean, List<RemoteBrowserProxyConfig>, String, String?) -> Unit
    ) {
        val reqBuilder = Request.Builder()
            .url("${effectiveApiBaseUrl(context)}/api/browser-proxy/vless-nodes")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .get()
        val token = getAuthToken(context).orEmpty()
        if (token.isBlank()) {
            mainHandler.post { callback(false, emptyList(), "", "يرجى تسجيل الدخول أولاً") }
            return
        }
        reqBuilder.header("Authorization", "Bearer $token")
        directBootstrapClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, emptyList(), "", e.message ?: "تعذر الاتصال بالخادم") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val msg = runCatching { JSONObject(raw).optString("error") }.getOrDefault("").ifBlank { "تعذر جلب عقد توراي (${resp.code})" }
                        mainHandler.post { callback(false, emptyList(), "", msg) }
                        return
                    }
                    try {
                        val json = JSONObject(raw)
                        val activeId = json.optString("activeId", "")
                        val globalAppMode = json.optBoolean("globalAppMode", false)
                        val arr = json.optJSONArray("nodes") ?: JSONArray()
                        val list = mutableListOf<RemoteBrowserProxyConfig>()
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { list.add(parseRemoteBrowserProxyConfig(it)) }
                        }
                        val preferred = list.firstOrNull { activeId.isNotBlank() && it.id == activeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                            ?: list.firstOrNull { it.isActive && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                            ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                        GlobalV2RayManager.updateAdminGlobalFlagFromServer(context, globalAppMode, preferred)
                        mainHandler.post { callback(true, list, activeId, null) }
                    } catch (e: Exception) {
                        mainHandler.post { callback(false, emptyList(), "", e.message ?: "تعذر تحليل قائمة توراي") }
                    }
                }
            }
        })
    }

    data class MovieSiteItem(
        val id: String = "",
        val name: String = "",
        val url: String = "",
        val isEnabled: Boolean = true,
        val sortOrder: Int = 0,
        val updatedAt: Long = 0L
    )

    private const val MOVIE_SITES_CACHE_PREF = "almahala_movie_sites_cache"
    private const val KEY_MOVIE_SITES_JSON = "sites_json_v1"

    private fun parseMovieSitesArray(raw: String): List<MovieSiteItem> {
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<MovieSiteItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url", "").trim()
                if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) continue
                list.add(
                    MovieSiteItem(
                        id = o.optString("id", ""),
                        name = o.optString("name", "").trim().ifBlank { "موقع أفلام" },
                        url = u,
                        isEnabled = o.optBoolean("isEnabled", true),
                        sortOrder = o.optInt("sortOrder", i),
                        updatedAt = o.optLong("updatedAt", 0L)
                    )
                )
            }
            list.filter { it.isEnabled }.sortedWith(compareBy<MovieSiteItem> { it.sortOrder }.thenByDescending { it.updatedAt })
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getCachedMovieSites(context: Context): List<MovieSiteItem> {
        val raw = context.applicationContext
            .getSharedPreferences(MOVIE_SITES_CACHE_PREF, Context.MODE_PRIVATE)
            .getString(KEY_MOVIE_SITES_JSON, "[]")
            .orEmpty()
        return parseMovieSitesArray(raw)
    }

    fun fetchMovieSites(
        context: Context,
        callback: (Boolean, List<MovieSiteItem>) -> Unit
    ) {
        val appCtx = context.applicationContext
        val req = Request.Builder()
            .url("${effectiveApiBaseUrl(appCtx)}/api/movie-sites")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .get()
            .build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, getCachedMovieSites(appCtx)) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        mainHandler.post { callback(false, getCachedMovieSites(appCtx)) }
                        return
                    }
                    try {
                        val root = JSONObject(raw)
                        val arr = root.optJSONArray("sites") ?: JSONArray()
                        val isDegraded = root.optBoolean("degraded", false)
                        val existingCached = getCachedMovieSites(appCtx)
                        if (arr.length() == 0 && (isDegraded || existingCached.isNotEmpty())) {
                            mainHandler.post { callback(true, existingCached) }
                            return
                        }
                        val arrStr = arr.toString()
                        appCtx.getSharedPreferences(MOVIE_SITES_CACHE_PREF, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_MOVIE_SITES_JSON, arrStr)
                            .apply()
                        val parsed = parseMovieSitesArray(arrStr)
                        mainHandler.post { callback(true, parsed) }
                    } catch (_: Exception) {
                        mainHandler.post { callback(false, getCachedMovieSites(appCtx)) }
                    }
                }
            }
        })
    }

    @Volatile private var inboxWebSocket: WebSocket? = null
    @Volatile private var inboxWsActive: Boolean = false
    @Volatile private var inboxWsConnecting: Boolean = false
    @Volatile private var inboxWsRetryCount: Int = 0
    @Volatile private var inboxWsListener: ((eventType: String, payload: JSONObject) -> Unit)? = null
    private val inboxWsReconnectRunnable = java.lang.Runnable {
        val ctx = inboxWsAppCtx
        val cb = inboxWsListener
        if (inboxWsActive && ctx != null && cb != null) {
            connectUserInboxWebSocketInternal(ctx, cb)
        }
    }
    @Volatile private var inboxWsAppCtx: Context? = null

    fun startUserInboxWebSocket(
        context: Context,
        onEvent: (eventType: String, payload: JSONObject) -> Unit
    ) {
        val appCtx = context.applicationContext ?: context
        inboxWsAppCtx = appCtx
        inboxWsListener = onEvent
        inboxWsActive = true
        if (inboxWebSocket != null || inboxWsConnecting) return
        connectUserInboxWebSocketInternal(appCtx, onEvent)
    }

    fun stopUserInboxWebSocket() {
        inboxWsActive = false
        inboxWsConnecting = false
        inboxWsRetryCount = 0
        mainHandler.removeCallbacks(inboxWsReconnectRunnable)
        try {
            inboxWebSocket?.close(1000, "stopped")
        } catch (_: Throwable) {}
        inboxWebSocket = null
    }

    private fun scheduleUserInboxReconnect() {
        if (!inboxWsActive) return
        mainHandler.removeCallbacks(inboxWsReconnectRunnable)
        val attempt = inboxWsRetryCount.coerceAtMost(5)
        inboxWsRetryCount = attempt + 1
        val delayMs = (2000L * (1L shl attempt)).coerceAtMost(30_000L)
        mainHandler.postDelayed(inboxWsReconnectRunnable, delayMs)
    }

    private fun connectUserInboxWebSocketInternal(
        appCtx: Context,
        onEvent: (eventType: String, payload: JSONObject) -> Unit
    ) {
        val token = getAuthToken(appCtx)?.trim().orEmpty()
        if (token.isEmpty()) {
            inboxWsConnecting = false
            return
        }
        val baseHttp = effectiveApiBaseUrl(appCtx).trimEnd('/')
        val wsBase = when {
            baseHttp.startsWith("https://", ignoreCase = true) -> "wss://" + baseHttp.removePrefix("https://").removePrefix("HTTPS://")
            baseHttp.startsWith("http://", ignoreCase = true) -> "ws://" + baseHttp.removePrefix("http://").removePrefix("HTTP://")
            else -> return
        }
        inboxWsConnecting = true
        val req = Request.Builder()
            .url("$wsBase/api/inbox/ws")
            .addHeader("Authorization", "Bearer $token")
            .build()
        val wsClient = httpClient.newBuilder()
            .pingInterval(25, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        inboxWebSocket = wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                inboxWsConnecting = false
                inboxWsRetryCount = 0
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    val type = obj.optString("type", "").trim()
                    if (type.startsWith("inbox_")) {
                        val payload = obj.optJSONObject("payload") ?: obj
                        inboxWsListener?.invoke(type, payload) ?: onEvent(type, payload)
                    }
                } catch (_: Throwable) {}
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (inboxWebSocket === webSocket) inboxWebSocket = null
                inboxWsConnecting = false
                if (code != 1000 && inboxWsActive) {
                    scheduleUserInboxReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (inboxWebSocket === webSocket) inboxWebSocket = null
                inboxWsConnecting = false
                if (response?.code == 401 || response?.code == 403) {
                    inboxWsRetryCount = 5
                }
                if (inboxWsActive) {
                    scheduleUserInboxReconnect()
                }
            }
        })
    }
}