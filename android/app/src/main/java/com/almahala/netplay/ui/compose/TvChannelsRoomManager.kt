package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.ui.graphics.Color
import com.almahala.netplay.UserManager
import com.almahala.netplay.network.CloudflareClient
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class TvChannelItem(
    val id: String,
    val title: String,
    val name: String,
    val logo: String,
    val streamUrl: String,
    val category: String,
    val isLive: Boolean = true,
    val rating: String = "9.5"
)

data class PublicTvRoom(
    val roomId: String,
    val roomCode: String,
    val title: String,
    val hostName: String,
    val hostId: String = "",
    val hostAvatarBg: Color = Color(0xFF0284C7),
    val currentChannelTitle: String,
    val streamUrl: String,
    val logoUrl: String = "https://images.unsplash.com/photo-1593784991095-a205069470b6?w=600&auto=format&fit=crop&q=80",
    val viewersCount: Int = 1,
    val isLive: Boolean = true,
    val durationText: String = "بث فضائي حي",
    val privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC,
    val createdAt: Long = System.currentTimeMillis()
)

object TvChannelsRoomManager {
    private const val TAG = "TvChannelsRoomManager"
    private const val PREFS_NAME = "ps1_tv_real_rooms"
    private const val KEY_LOCAL_ROOMS = "active_tv_real_rooms_json"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    // No bundled/demo channels. The catalog is populated only from administrator-managed playlists.
    val DEFAULT_TV_CHANNELS = emptyList<TvChannelItem>()

    val activeRealRooms = mutableListOf<PublicTvRoom>()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun Request.Builder.withAuthHeaders(context: Context): Request.Builder {
        val token = CloudflareClient.getAuthToken(context)
        val uid = CloudflareClient.getCurrentUserId(context)
        val username = CloudflareClient.getCurrentUsername(context)
        if (!token.isNullOrBlank()) addHeader("Authorization", "Bearer " + token)
        if (uid.isNotBlank()) addHeader("X-User-Id", uid)
        if (username.isNotBlank()) addHeader("X-User-Name", username)
        return this
    }

    private fun parsePrivacyMode(raw: String): RoomPrivacyMode = when (raw.trim().uppercase()) {
        "PUBLIC" -> RoomPrivacyMode.PUBLIC
        "FRIENDS" -> RoomPrivacyMode.FRIENDS
        "ONLY_ME" -> RoomPrivacyMode.ONLY_ME
        "PRIVATE", "INVITE_ONLY" -> RoomPrivacyMode.INVITE_ONLY
        else -> RoomPrivacyMode.FRIENDS
    }

    private fun toApiPrivacyMode(mode: RoomPrivacyMode): String = when (mode) {
        RoomPrivacyMode.PUBLIC -> "PUBLIC"
        RoomPrivacyMode.FRIENDS -> "FRIENDS"
        RoomPrivacyMode.INVITE_ONLY, RoomPrivacyMode.ONLY_ME -> "PRIVATE"
    }

    private fun parseRoomJson(obj: JSONObject): PublicTvRoom {
        val stream = obj.optString("streamUrl", "")
        return PublicTvRoom(
            roomId = obj.optString("roomId"),
            roomCode = obj.optString("roomCode"),
            title = obj.optString("title", "غرفة قنوات تلفزيونية"),
            hostName = obj.optString("hostName", "مضيف الغرفة"),
            hostId = obj.optString("hostId", ""),
            currentChannelTitle = obj.optString("currentChannelTitle", "بث مباشر"),
            streamUrl = stream,
            logoUrl = obj.optString("logoUrl", ""),
            viewersCount = obj.optInt("viewersCount", 1).coerceAtLeast(1),
            isLive = obj.optBoolean("isLive", true),
            privacyMode = parsePrivacyMode(obj.optString("privacyMode", obj.optString("privacy", "FRIENDS"))),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }

    fun isAppOwner(context: Context): Boolean {
        return try {
            MoviesRoomManager.isAppOwner(context)
        } catch (_: Throwable) {
            false
        }
    }

    fun updateRoomChannel(context: Context, roomId: String, streamUrl: String, channelTitle: String, logoUrl: String) {
        val inMemIndex = activeRealRooms.indexOfFirst { it.roomId == roomId }
        if (inMemIndex >= 0) {
            val r = activeRealRooms[inMemIndex]
            val updated = r.copy(streamUrl = streamUrl, currentChannelTitle = channelTitle, logoUrl = logoUrl)
            activeRealRooms[inMemIndex] = updated
            saveRoomLocally(context, updated)
        } else {
            val localList = loadRoomsLocally(context).toMutableList()
            val loc = localList.find { it.roomId == roomId }
            if (loc != null) {
                val updated = loc.copy(streamUrl = streamUrl, currentChannelTitle = channelTitle, logoUrl = logoUrl)
                saveRoomLocally(context, updated)
            }
        }

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply {
            put("roomId", roomId)
            put("streamUrl", streamUrl)
            put("channelTitle", channelTitle)
            put("logoUrl", logoUrl)
        }
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/update")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) { response.close() }
        })
    }

    fun deleteRoom(context: Context, roomId: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        activeRealRooms.removeAll { it.roomId == roomId }
        try {
            val remaining = loadRoomsLocally(context).filter { it.roomId != roomId }
            val arr = JSONArray()
            remaining.take(20).forEach { r ->
                val o = JSONObject().apply {
                    put("roomId", r.roomId)
                    put("roomCode", r.roomCode)
                    put("title", r.title)
                    put("hostName", r.hostName)
                    put("hostId", r.hostId)
                    put("currentChannelTitle", r.currentChannelTitle)
                    put("streamUrl", r.streamUrl)
                    put("logoUrl", r.logoUrl)
                    put("viewersCount", r.viewersCount)
                    put("privacyMode", r.privacyMode.name)
                    put("createdAt", r.createdAt)
                }
                arr.put(o)
            }
            getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
        } catch (_: Exception) {}

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply { put("roomId", roomId) }
        val reqBuilder = Request.Builder()
            .url("$baseUrl/api/tv/rooms/delete")
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
        val token = CloudflareClient.getAuthToken(context)
        val uid = CloudflareClient.getCurrentUserId(context)
        val uname = CloudflareClient.getCurrentUsername(context)
        if (!token.isNullOrBlank()) reqBuilder.addHeader("Authorization", "Bearer $token")
        if (uid.isNotBlank()) reqBuilder.addHeader("X-User-Id", uid)
        if (uname.isNotBlank()) reqBuilder.addHeader("X-User-Name", uname)

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(false, "تعذر الاتصال بالخادم لحذف الغرفة") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    mainHandler.post {
                        if (resp.isSuccessful) {
                            onComplete(true, "تم حذف وإنهاء الغرفة للجميع")
                        } else {
                            onComplete(false, "تعذر حذف الغرفة (${resp.code})")
                        }
                    }
                }
            }
        })
    }

    fun createRealRoom(
        context: Context,
        title: String,
        initialStreamUrl: String,
        initialChannelTitle: String,
        initialLogoUrl: String,
        privacyMode: RoomPrivacyMode,
        onSuccess: (PublicTvRoom) -> Unit,
        onError: (String) -> Unit
    ) {
        val myUserId = CloudflareClient.getCurrentUserId(context)
        val myUserName = CloudflareClient.getCurrentUsername(context).ifBlank { "مشاهد المحلة" }

        val cleanTitle = title.trim().ifBlank { "غرفة قنوات $myUserName" }
        val randomNum = Random.nextInt(1000, 9999)
        val roomCode = "#TV-$randomNum"
        val roomId = "tv_room_${System.currentTimeMillis()}_$randomNum"

        val finalUrl = initialStreamUrl.trim()
        val finalChannel = initialChannelTitle.trim().ifBlank { "اختر قناة من مكتبة الأدمن" }
        val finalLogo = initialLogoUrl.trim()

        val colors = listOf(Color(0xFF0284C7), Color(0xFF2563EB), Color(0xFF0D9488), Color(0xFF7C3AED), Color(0xFFDB2777))
        val avatarBg = colors[Random.nextInt(colors.size)]

        val newRoom = PublicTvRoom(
            roomId = roomId,
            roomCode = roomCode,
            title = cleanTitle,
            hostName = myUserName,
            hostId = myUserId,
            hostAvatarBg = avatarBg,
            currentChannelTitle = finalChannel,
            streamUrl = finalUrl,
            logoUrl = finalLogo,
            viewersCount = 1,
            isLive = true,
            durationText = "بث فضائي حي",
            privacyMode = privacyMode,
            createdAt = System.currentTimeMillis()
        )

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonPayload = JSONObject().apply {
            put("roomId", roomId)
            put("roomCode", roomCode)
            put("title", cleanTitle)
            put("hostName", myUserName)
            put("hostId", myUserId)
            put("currentChannelTitle", finalChannel)
            put("streamUrl", finalUrl)
            put("logoUrl", finalLogo)
            put("privacyMode", toApiPrivacyMode(privacyMode))
        }

        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/create")
            .withAuthHeaders(context)
            .post(jsonPayload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onError("تعذر إنشاء الغرفة على الخادم: " + e.message) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val body = resp.body?.string().orEmpty()
                    try {
                        val json = JSONObject(body)
                        val roomObj = json.optJSONObject("room")
                        if (resp.isSuccessful && json.optBoolean("success", false) && roomObj != null) {
                            val serverRoom = parseRoomJson(roomObj)
                            activeRealRooms.removeAll { it.roomId == newRoom.roomId || it.roomCode == newRoom.roomCode }
                            activeRealRooms.add(0, serverRoom)
                            saveRoomLocally(context, serverRoom)
                            mainHandler.post { onSuccess(serverRoom) }
                        } else {
                            val serverError = json.optString("error").ifBlank { "فشل إنشاء الغرفة" }
                            val requestId = json.optString("requestId").takeIf { it.isNotBlank() }
                            val detail = "$serverError (HTTP ${resp.code})" + (requestId?.let { " | رقم التتبع: $it" } ?: "")
                            mainHandler.post { onError(detail) }
                        }
                    } catch (e: Exception) {
                        mainHandler.post { onError("استجابة الخادم غير صالحة: " + e.message) }
                    }
                }
            }
        })
    }

    fun verifyRoomByCode(
        context: Context,
        inputCode: String,
        onFound: (PublicTvRoom) -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanInput = inputCode.trim().uppercase()
        val formattedCode = if (cleanInput.startsWith("#")) cleanInput else "#$cleanInput"

        // Never trust a local cache as permission to enter a private room.

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/verify?code=" + java.net.URLEncoder.encode(formattedCode, "UTF-8"))
            .withAuthHeaders(context)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onError("تعذر التحقق من رمز الغرفة، تأكد من الاتصال") }
            }
            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.body?.string().orEmpty()
                mainHandler.post {
                    try {
                        val json = JSONObject(bodyStr)
                        if (json.optBoolean("success", false) && json.has("roomId")) {
                            val matched = parseRoomJson(json)
                            saveRoomLocally(context, matched)
                            activeRealRooms.removeAll { it.roomId == matched.roomId }
                            activeRealRooms.add(0, matched)
                            onFound(matched)
                        } else {
                            onError("لم يتم العثور على غرفة بهذا الرمز، تأكد من صحة الرمز")
                        }
                    } catch (e: Exception) {
                        onError("لم يتم العثور على غرفة نشطة برمز: $formattedCode")
                    }
                }
            }
        })
    }

    fun fetchRealPublicRooms(context: Context, onComplete: (List<PublicTvRoom>) -> Unit) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val isOwner = isAppOwner(context)
        val endpoint = if (isOwner) "$baseUrl/api/tv/rooms/all" else "$baseUrl/api/tv/rooms/active"
        val request = Request.Builder()
            .url(endpoint)
            .withAuthHeaders(context)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    val uid = CloudflareClient.getCurrentUserId(context)
                    val uname = CloudflareClient.getCurrentUsername(context)
                    val local = loadRoomsLocally(context).filter { room ->
                        isOwner || room.privacyMode == RoomPrivacyMode.PUBLIC ||
                            (uid.isNotBlank() && room.hostId.equals(uid, ignoreCase = true)) ||
                            (uname.isNotBlank() && room.hostName.equals(uname, ignoreCase = true))
                    }
                    val merged = (activeRealRooms.filter { it.privacyMode == RoomPrivacyMode.PUBLIC || isOwner } + local + getPreseededDefaultRooms()).distinctBy { it.roomId }
                    onComplete(merged)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string().orEmpty()
                mainHandler.post {
                    val serverList = mutableListOf<PublicTvRoom>()
                    try {
                        val arr = JSONArray(body)
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            serverList.add(parseRoomJson(obj))
                        }
                    } catch (_: Exception) {}

                    val uid = CloudflareClient.getCurrentUserId(context)
                    val uname = CloudflareClient.getCurrentUsername(context)
                    val serverIds = serverList.map { it.roomId }.toSet()
                    val localSafe = loadRoomsLocally(context).filter { room ->
                        isOwner || room.privacyMode == RoomPrivacyMode.PUBLIC ||
                            (uid.isNotBlank() && room.hostId.equals(uid, ignoreCase = true)) ||
                            (uname.isNotBlank() && room.hostName.equals(uname, ignoreCase = true))
                    }
                    val merged = (serverList + localSafe + getPreseededDefaultRooms()).distinctBy { it.roomId }.let { list ->
                        if (isOwner) list else list.filter { room ->
                            room.roomId in serverIds || room.privacyMode == RoomPrivacyMode.PUBLIC ||
                                (uid.isNotBlank() && room.hostId.equals(uid, ignoreCase = true)) ||
                                (uname.isNotBlank() && room.hostName.equals(uname, ignoreCase = true))
                        }
                    }
                    onComplete(merged)
                }
            }
        })
    }

    fun getRoomLatest(context: Context, roomId: String, onComplete: (PublicTvRoom?) -> Unit) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val encodedId = java.net.URLEncoder.encode(roomId, "UTF-8")
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/verify?id=$encodedId")
            .withAuthHeaders(context)
            .get()
            .build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(null) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val body = resp.body?.string().orEmpty()
                    try {
                        val json = JSONObject(body)
                        if (resp.isSuccessful && json.optBoolean("success", false)) {
                            val room = parseRoomJson(json)
                            saveRoomLocally(context, room)
                            activeRealRooms.removeAll { it.roomId == room.roomId }
                            activeRealRooms.add(0, room)
                            mainHandler.post { onComplete(room) }
                            return
                        }
                    } catch (_: Exception) {}
                    mainHandler.post { onComplete(null) }
                }
            }
        })
    }

    private fun getPreseededDefaultRooms(): List<PublicTvRoom> = emptyList()

    private fun saveRoomLocally(context: Context, room: PublicTvRoom) {
        try {
            val list = loadRoomsLocally(context).toMutableList()
            list.removeAll { it.roomId == room.roomId }
            list.add(0, room)
            val arr = JSONArray()
            list.take(20).forEach { r ->
                val o = JSONObject().apply {
                    put("roomId", r.roomId)
                    put("roomCode", r.roomCode)
                    put("title", r.title)
                    put("hostName", r.hostName)
                    put("hostId", r.hostId)
                    put("currentChannelTitle", r.currentChannelTitle)
                    put("streamUrl", r.streamUrl)
                    put("logoUrl", r.logoUrl)
                    put("viewersCount", r.viewersCount)
                    put("privacyMode", r.privacyMode.name)
                    put("createdAt", r.createdAt)
                }
                arr.put(o)
            }
            getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    fun getRebroadcastStreamUrl(context: Context, originalUrl: String): String {
        val trimmed = originalUrl.trim()
        if (trimmed.isEmpty()) return ""
        val baseUrl = CloudflareClient.getBaseUrl(context)
        return try {
            "$baseUrl/api/tv/stream/proxy?url=" + java.net.URLEncoder.encode(trimmed, "UTF-8")
        } catch (_: Exception) {
            trimmed
        }
    }

    fun searchChannelsFromCloudflare(
        context: Context,
        query: String = "",
        category: String = "الكل",
        onResult: (List<TvChannelItem>) -> Unit
    ) {
        // Legacy tv_channels rows are intentionally not exposed. The screen reads
        // administrator-managed playlists directly from /api/admin/m3u/playlists.
        onResult(emptyList())
    }

    fun loadRoomsLocally(context: Context): List<PublicTvRoom> {
        val prefs = getPrefs(context)
        val clearLegacyMediaOnce = !prefs.getBoolean("legacy_media_reset_v1", false)
        val raw = prefs.getString(KEY_LOCAL_ROOMS, null)
        if (raw == null) {
            if (clearLegacyMediaOnce) prefs.edit().putBoolean("legacy_media_reset_v1", true).apply()
            return emptyList()
        }
        val list = mutableListOf<PublicTvRoom>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val parsed = PublicTvRoom(
                    roomId = o.getString("roomId"),
                    roomCode = o.optString("roomCode", ""),
                    title = o.getString("title"),
                    hostName = o.getString("hostName"),
                    hostId = o.optString("hostId", ""),
                    currentChannelTitle = o.optString("currentChannelTitle", "اختر قناة من مكتبة الأدمن"),
                    streamUrl = o.optString("streamUrl", ""),
                    logoUrl = o.optString("logoUrl", ""),
                    viewersCount = o.optInt("viewersCount", 1),
                    privacyMode = try { RoomPrivacyMode.valueOf(o.optString("privacyMode", "PUBLIC")) } catch (_: Exception) { RoomPrivacyMode.PUBLIC },
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
                // Remove stale bundled streams on the first read after upgrade only.
                // Preserve administrator-selected streams on every subsequent cache read.
                list.add(
                    if (clearLegacyMediaOnce) parsed.copy(
                        currentChannelTitle = "اختر قناة من مكتبة الأدمن",
                        streamUrl = "",
                        logoUrl = ""
                    ) else parsed
                )
            }
        } catch (_: Exception) {}
        if (clearLegacyMediaOnce) {
            val sanitized = JSONArray()
            list.take(20).forEach { room ->
                sanitized.put(JSONObject().apply {
                    put("roomId", room.roomId)
                    put("roomCode", room.roomCode)
                    put("title", room.title)
                    put("hostName", room.hostName)
                    put("hostId", room.hostId)
                    put("currentChannelTitle", room.currentChannelTitle)
                    put("streamUrl", room.streamUrl)
                    put("logoUrl", room.logoUrl)
                    put("viewersCount", room.viewersCount)
                    put("privacyMode", room.privacyMode.name)
                    put("createdAt", room.createdAt)
                })
            }
            prefs.edit()
                .putString(KEY_LOCAL_ROOMS, sanitized.toString())
                .putBoolean("legacy_media_reset_v1", true)
                .apply()
        }
        return list
    }
}
