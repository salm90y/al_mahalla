package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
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

data class PublicMoviesRoom(
    val roomId: String,
    val roomCode: String,
    val title: String,
    val hostName: String,
    val hostId: String = "",
    val hostAvatarBg: Color = Color(0xFF2563EB),
    val currentMovieTitle: String,
    val streamUrl: String,
    val posterUrl: String = "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
    val viewersCount: Int = 1,
    val isLive: Boolean = true,
    val durationText: String = "مباشر",
    val privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC,
    val createdAt: Long = System.currentTimeMillis()
)

object MoviesRoomManager {
    private const val TAG = "MoviesRoomManager"
    private const val PREFS_NAME = "ps1_movies_real_rooms"
    private const val KEY_LOCAL_ROOMS = "active_movies_real_rooms_json"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    // In-memory list of genuine real active rooms
    val activeRealRooms = mutableListOf<PublicMoviesRoom>()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isAppOwner(context: Context): Boolean {
        return try {
            val u = UserManager.getCurrentUser(context) ?: return false
            val role = u.role.trim().lowercase()
            u.id.trim().equals("u_ahmed_1986", ignoreCase = true) ||
                role in setOf("admin", "أدمن", "مدير", "manager", "superadmin")
        } catch (_: Throwable) {
            false
        }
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

    fun updateRoomMovie(context: Context, roomId: String, streamUrl: String, movieTitle: String, posterUrl: String) {
        val inMemIndex = activeRealRooms.indexOfFirst { it.roomId == roomId }
        if (inMemIndex >= 0) {
            val r = activeRealRooms[inMemIndex]
            val updated = r.copy(streamUrl = streamUrl, currentMovieTitle = movieTitle, posterUrl = posterUrl)
            activeRealRooms[inMemIndex] = updated
            saveRoomLocally(context, updated)
        } else {
            val localList = loadRoomsLocally(context).toMutableList()
            val loc = localList.find { it.roomId == roomId }
            if (loc != null) {
                val updated = loc.copy(streamUrl = streamUrl, currentMovieTitle = movieTitle, posterUrl = posterUrl)
                saveRoomLocally(context, updated)
            }
        }

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply {
            put("roomId", roomId)
            put("streamUrl", streamUrl)
            put("movieTitle", movieTitle)
            put("posterUrl", posterUrl)
        }
        val request = Request.Builder()
            .url("$baseUrl/api/movies/rooms/update")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) { response.close() }
        })
    }

    fun createRealRoom(
        context: Context,
        title: String,
        privacyMode: RoomPrivacyMode,
        initialStreamUrl: String = "",
        initialMovieTitle: String = "اختر فيلماً من مكتبة الأدمن",
        initialPosterUrl: String = "",
        onComplete: (Result<PublicMoviesRoom>) -> Unit
    ) {
        val hostName = CloudflareClient.getCurrentUsername(context).ifBlank { "مضيف الغرفة" }
        val hostId = CloudflareClient.getCurrentUserId(context)
        val cleanTitle = if (title.isBlank()) "سينما $hostName" else title.trim()

        val codeNum = Random.nextInt(100000, 999999)
        val roomCode = "#MOV-$codeNum"
        val roomId = "mov_room_$codeNum"

        val room = PublicMoviesRoom(
            roomId = roomId,
            roomCode = roomCode,
            title = cleanTitle,
            hostName = hostName,
            hostId = hostId,
            hostAvatarBg = Color(0xFF2563EB),
            currentMovieTitle = initialMovieTitle,
            streamUrl = initialStreamUrl,
            posterUrl = initialPosterUrl,
            viewersCount = 1,
            isLive = true,
            privacyMode = privacyMode,
            createdAt = System.currentTimeMillis()
        )

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply {
            put("roomId", roomId)
            put("roomCode", roomCode)
            put("title", cleanTitle)
            put("hostName", hostName)
            put("hostId", hostId)
            put("streamUrl", initialStreamUrl)
            put("movieTitle", initialMovieTitle)
            put("posterUrl", initialPosterUrl)
            put("privacy", toApiPrivacyMode(privacyMode))
            put("privacyMode", toApiPrivacyMode(privacyMode))
        }

        val request = Request.Builder()
            .url("$baseUrl/api/movies/rooms/create")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(Result.failure(IOException("تعذر إنشاء غرفة الأفلام على الخادم: " + e.message, e))) }
            }
            override fun onResponse(call: Call, response: Response) {
                var body: String? = null
                try {
                    body = response.body?.string()
                    if (response.isSuccessful && !body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val rObj = json.optJSONObject("room")
                        if (rObj != null) {
                            val serverRoom = parseRoomJson(rObj)
                            activeRealRooms.removeAll { it.roomId == room.roomId }
                            activeRealRooms.add(0, serverRoom)
                            saveRoomLocally(context, serverRoom)
                            mainHandler.post { onComplete(Result.success(serverRoom)) }
                            return
                        }
                    }
                } catch (e: Exception) {
                    mainHandler.post { onComplete(Result.failure(IOException("استجابة إنشاء غرفة الأفلام غير صالحة: " + e.message, e))) }
                    return
                }
                val serverError = try { JSONObject(body.orEmpty()).optString("error").takeIf { it.isNotBlank() } } catch (_: Exception) { null }
                val requestId = try { JSONObject(body.orEmpty()).optString("requestId").takeIf { it.isNotBlank() } } catch (_: Exception) { null }
                val detail = serverError ?: body.orEmpty().take(240).ifBlank { "استجابة فارغة من الخادم" }
                mainHandler.post { onComplete(Result.failure(IOException("فشل إنشاء غرفة الأفلام (HTTP ${response.code}): ${detail}" + (requestId?.let { " | رقم التتبع: $it" } ?: "")))) }
            }
        })
    }

    fun fetchRealPublicRooms(context: Context, onResult: (List<PublicMoviesRoom>) -> Unit) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val isOwner = isAppOwner(context)
        val endpoint = if (isOwner) "$baseUrl/api/movies/rooms/all" else "$baseUrl/api/movies/rooms/public"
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
                    onResult(local)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val list = mutableListOf<PublicMoviesRoom>()
                try {
                    val body = response.body?.string()
                    if (response.isSuccessful && !body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val arr = json.optJSONArray("rooms") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            list.add(parseRoomJson(obj))
                        }
                    }
                } catch (_: Exception) {}

                mainHandler.post {
                    val uid = CloudflareClient.getCurrentUserId(context)
                    val uname = CloudflareClient.getCurrentUsername(context)
                    val serverIds = list.map { it.roomId }.toSet()
                    val localSafe = loadRoomsLocally(context).filter { room ->
                        isOwner || room.privacyMode == RoomPrivacyMode.PUBLIC ||
                            (uid.isNotBlank() && room.hostId.equals(uid, ignoreCase = true)) ||
                            (uname.isNotBlank() && room.hostName.equals(uname, ignoreCase = true))
                    }
                    val combined = (list + localSafe).distinctBy { it.roomId }.let { merged ->
                        if (isOwner) merged else merged.filter { room ->
                            room.roomId in serverIds || room.privacyMode == RoomPrivacyMode.PUBLIC ||
                                (uid.isNotBlank() && room.hostId.equals(uid, ignoreCase = true)) ||
                                (uname.isNotBlank() && room.hostName.equals(uname, ignoreCase = true))
                        }
                    }
                    activeRealRooms.clear()
                    activeRealRooms.addAll(combined)
                    onResult(combined)
                }
            }
        })
    }

    fun getRoomByCodeOrId(context: Context, query: String, onResult: (PublicMoviesRoom?) -> Unit) {
        val clean = query.trim().replace("#", "").replace("MOV-", "").replace("mov-", "")
        
        // Room visibility is always verified by the server; local cache is not authorization.

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val url = if (clean.all { it.isDigit() }) {
            "$baseUrl/api/movies/rooms/get?code=$clean"
        } else {
            "$baseUrl/api/movies/rooms/get?id=${query.trim()}"
        }

        val request = Request.Builder().url(url).withAuthHeaders(context).get().build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onResult(null) }
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.body?.string()
                    if (response.isSuccessful && !body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        if (json.optBoolean("success", false)) {
                            val rObj = json.optJSONObject("room")
                            if (rObj != null) {
                                val r = parseRoomJson(rObj)
                                saveRoomLocally(context, r)
                                mainHandler.post { onResult(r) }
                                return
                            }
                        }
                    }
                } catch (_: Exception) {}
                mainHandler.post { onResult(null) }
            }
        })
    }

    fun getRoomLatest(context: Context, roomId: String, onComplete: (PublicMoviesRoom?) -> Unit) {
        getRoomByCodeOrId(context, roomId, onComplete)
    }

    private fun Request.Builder.withAuthHeaders(context: Context): Request.Builder {
        val token = CloudflareClient.getAuthToken(context)
        val uid = CloudflareClient.getCurrentUserId(context)
        val uname = CloudflareClient.getCurrentUsername(context)
        if (!token.isNullOrBlank()) {
            addHeader("Authorization", "Bearer $token")
        }
        if (uid.isNotBlank()) {
            addHeader("X-User-Id", uid)
        }
        if (uname.isNotBlank()) {
            addHeader("X-User-Name", uname)
        }
        return this
    }

    fun deleteRoomLocally(context: Context, roomId: String) {
        deleteRoom(context, roomId)
    }

    fun deleteRoomAsHostOrOwner(context: Context, roomId: String, onComplete: (Boolean, String) -> Unit) {
        activeRealRooms.removeAll { it.roomId == roomId }
        val currentLocal = loadRoomsLocally(context).filter { it.roomId != roomId }
        saveAllRoomsLocally(context, currentLocal)

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply { put("roomId", roomId) }
        val request = Request.Builder()
            .url("$baseUrl/api/movies/rooms/delete")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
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

    fun deleteRoom(context: Context, roomId: String, onComplete: () -> Unit = {}) {
        deleteRoomAsHostOrOwner(context, roomId) { _, _ ->
            onComplete()
        }
    }

    fun saveRoomLocally(context: Context, room: PublicMoviesRoom) {
        val current = loadRoomsLocally(context).toMutableList()
        val idx = current.indexOfFirst { it.roomId == room.roomId }
        if (idx >= 0) current[idx] = room else current.add(0, room)
        saveAllRoomsLocally(context, current)
    }

    fun loadRoomsLocally(context: Context): List<PublicMoviesRoom> {
        val prefs = getPrefs(context)
        val clearLegacyMediaOnce = !prefs.getBoolean("legacy_media_reset_v1", false)
        val raw = prefs.getString(KEY_LOCAL_ROOMS, null)
        if (raw == null) {
            if (clearLegacyMediaOnce) prefs.edit().putBoolean("legacy_media_reset_v1", true).apply()
            return emptyList()
        }
        val list = mutableListOf<PublicMoviesRoom>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val parsed = parseRoomJson(arr.getJSONObject(i))
                // Clear stale pre-migration streams once only. Do not erase a new
                // administrator-selected movie every time the local room cache is read.
                list.add(
                    if (clearLegacyMediaOnce) parsed.copy(
                        currentMovieTitle = "اختر فيلماً من مكتبة الأدمن",
                        streamUrl = "",
                        posterUrl = ""
                    ) else parsed
                )
            }
        } catch (_: Exception) {}
        if (clearLegacyMediaOnce) {
            saveAllRoomsLocally(context, list)
            prefs.edit().putBoolean("legacy_media_reset_v1", true).apply()
        }
        return list
    }

    private fun saveAllRoomsLocally(context: Context, rooms: List<PublicMoviesRoom>) {
        try {
            val arr = JSONArray()
            rooms.take(30).forEach { r ->
                val obj = JSONObject().apply {
                    put("roomId", r.roomId)
                    put("roomCode", r.roomCode)
                    put("title", r.title)
                    put("hostName", r.hostName)
                    put("hostId", r.hostId)
                    put("currentMovieTitle", r.currentMovieTitle)
                    put("streamUrl", r.streamUrl)
                    put("posterUrl", r.posterUrl)
                    put("viewersCount", r.viewersCount)
                    put("isLive", r.isLive)
                    put("durationText", r.durationText)
                    put("privacyMode", r.privacyMode.name)
                    put("createdAt", r.createdAt)
                }
                arr.put(obj)
            }
            getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun parseRoomJson(obj: JSONObject): PublicMoviesRoom {
        val privStr = obj.optString("privacyMode", obj.optString("privacy", "PUBLIC"))
        val priv = parsePrivacyMode(privStr)
        return PublicMoviesRoom(
            roomId = obj.optString("roomId", "mov_room_${Random.nextInt(1000, 9999)}"),
            roomCode = obj.optString("roomCode", "#MOV-${Random.nextInt(100000, 999999)}"),
            title = obj.optString("title", "سينما الأفلام والمسلسلات"),
            hostName = obj.optString("hostName", "المضيف"),
            hostId = obj.optString("hostId", ""),
            hostAvatarBg = Color(0xFF2563EB),
            currentMovieTitle = obj.optString("currentMovieTitle", obj.optString("movieTitle", "اختر فيلماً من مكتبة الأدمن")),
            streamUrl = obj.optString("streamUrl", ""),
            posterUrl = obj.optString("posterUrl", ""),
            viewersCount = obj.optInt("viewersCount", 1).coerceAtLeast(1),
            isLive = obj.optBoolean("isLive", true),
            durationText = obj.optString("durationText", "مباشر"),
            privacyMode = priv,
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

class MoviesSyncWebSocket(
    private val context: Context,
    private val roomId: String,
    private val isStealthMode: Boolean = false,
    private val onMovieChangeReceived: (streamUrl: String, title: String, posterUrl: String) -> Unit,
    private val onPlaybackStateReceived: (isPlaying: Boolean, positionSec: Float) -> Unit,
    private val onChatMessageReceived: (MoviesChatMessage) -> Unit,
    private val onStateRequested: ((MoviesSyncWebSocket) -> Unit)? = null,
    private val onMemberActionReceived: ((targetId: String, action: String) -> Unit)? = null,
    private val onVoiceStateReceived: ((userId: String, userName: String, isTalking: Boolean) -> Unit)? = null,
    private val onCameraStateReceived: ((userId: String, userName: String, isCamActive: Boolean, isFront: Boolean) -> Unit)? = null,
    private val onPresenceReceived: ((userId: String, userName: String, status: String) -> Unit)? = null,
    private val onMemberHelloReceived: ((userId: String, userName: String, role: String, hasCamActive: Boolean, isFront: Boolean, isTalking: Boolean) -> Unit)? = null,
    private val onRoomPrivacyReceived: ((userId: String, preventRoomScreenshot: Boolean) -> Unit)? = null,
    private val onRoomClosed: (() -> Unit)? = null
) {
    private var webSocket: WebSocket? = null
    @Volatile private var lastMemberHello: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    fun connect() {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val wsBase = baseUrl.replace("https://", "wss://").replace("http://", "ws://")
        val userId = if (isStealthMode) "stealth_${System.currentTimeMillis()}" else CloudflareClient.getCurrentUserId(context)
        val username = if (isStealthMode) "مجهول" else CloudflareClient.getCurrentUsername(context)
        val cleanRoomId = roomId.ifBlank { "global_movies_lobby" }

        val wsUrl = "$wsBase/ws/${Uri.encode(cleanRoomId)}?userId=${Uri.encode(userId)}&username=${Uri.encode(username)}&stealth=$isStealthMode"
        val requestBuilder = Request.Builder().url(wsUrl)
        val authToken = CloudflareClient.getAuthToken(context)
        val authUserId = CloudflareClient.getCurrentUserId(context)
        val authUsername = CloudflareClient.getCurrentUsername(context)
        if (!authToken.isNullOrBlank()) requestBuilder.addHeader("Authorization", "Bearer " + authToken)
        if (authUserId.isNotBlank()) requestBuilder.addHeader("X-User-Id", authUserId)
        if (authUsername.isNotBlank()) requestBuilder.addHeader("X-User-Name", authUsername)
        val request = requestBuilder.build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i("MoviesSync", "Connected to movies room: $cleanRoomId (stealth=$isStealthMode)")
                if (!isStealthMode) {
                    // Re-register the member after reconnect; the Durable Object may have
                    // rebuilt its in-memory room roster during a connection recovery.
                    lastMemberHello?.let { webSocket.send(it) }
                    requestCurrentState()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    val senderId = obj.optString("senderId", "")
                    val myId = CloudflareClient.getCurrentUserId(context)
                    if (senderId == myId || senderId.startsWith("stealth_")) return

                    when (obj.optString("type")) {
                        "presence", "presence_room" -> {
                            val uId = obj.optString("userId", "")
                            val uName = obj.optString("username", "")
                            val status = obj.optString("status", "online")
                            if (uId.isNotEmpty() && uId != myId && !uId.startsWith("stealth_")) {
                                mainHandler.post { onPresenceReceived?.invoke(uId, uName, status) }
                            }
                        }
                        "movie_member_hello", "yt_member_hello" -> {
                            val uId = obj.optString("userId", senderId)
                            val uName = obj.optString("userName", obj.optString("username", "مشاهد"))
                            val role = obj.optString("role", "مشاهد")
                            val hasCam = obj.optBoolean("hasCameraActive", false)
                            val isFront = obj.optBoolean("isFrontCamera", true)
                            val isTalking = obj.optBoolean("isTalking", false)
                            val preventShot = obj.optBoolean("preventRoomScreenshot", false)
                            if (uId.isNotEmpty() && uId != myId && !uId.startsWith("stealth_")) {
                                mainHandler.post {
                                    onMemberHelloReceived?.invoke(uId, uName, role, hasCam, isFront, isTalking)
                                    onRoomPrivacyReceived?.invoke(uId, preventShot)
                                }
                            }
                        }
                        "movie_room_privacy" -> {
                            val uId = obj.optString("userId", senderId)
                            val preventShot = obj.optBoolean("preventRoomScreenshot", false)
                            if (uId.isNotEmpty() && uId != myId && !uId.startsWith("stealth_")) {
                                mainHandler.post { onRoomPrivacyReceived?.invoke(uId, preventShot) }
                            }
                        }
                        "movie_change" -> {
                            val stream = obj.optString("streamUrl")
                            val title = obj.optString("title")
                            val poster = obj.optString("posterUrl")
                            if (stream.isNotEmpty()) {
                                mainHandler.post { onMovieChangeReceived(stream, title, poster) }
                            }
                        }
                        "movie_playback_state" -> {
                            val isPlaying = obj.optBoolean("isPlaying", true)
                            val pos = obj.optDouble("positionSec", 0.0).toFloat()
                            mainHandler.post { onPlaybackStateReceived(isPlaying, pos) }
                        }
                        "movie_chat_message" -> {
                            val msgText = obj.optString("text", "")
                            val sName = obj.optString("senderName", "مشاهد")
                            val time = obj.optString("time", "الآن")
                            val msg = MoviesChatMessage(
                                id = obj.optString("id", "${System.currentTimeMillis()}"),
                                sender = sName,
                                text = msgText,
                                time = time,
                                isMe = false,
                                avatarColor = Color(0xFF2563EB)
                            )
                            mainHandler.post { onChatMessageReceived(msg) }
                        }
                        "request_state" -> {
                            if (isStealthMode) return
                            val reqId = obj.optString("requesterId", senderId)
                            val reqName = obj.optString("requesterName", "مشاهد")
                            mainHandler.post {
                                if (reqId.isNotEmpty() && reqId != myId && !reqId.startsWith("stealth_")) {
                                    onPresenceReceived?.invoke(reqId, reqName, "online")
                                }
                                onStateRequested?.invoke(this@MoviesSyncWebSocket)
                            }
                        }
                        "member_action" -> {
                            val targetId = obj.optString("targetId", "")
                            val action = obj.optString("action", "")
                            mainHandler.post { onMemberActionReceived?.invoke(targetId, action) }
                        }
                        "voice_state" -> {
                            val uId = obj.optString("userId", senderId)
                            if (uId.startsWith("stealth_")) return
                            val uName = obj.optString("userName", "")
                            val isTalking = obj.optBoolean("isTalking", false)
                            mainHandler.post { onVoiceStateReceived?.invoke(uId, uName, isTalking) }
                        }
                        "camera_state" -> {
                            val uId = obj.optString("userId", senderId)
                            if (uId.startsWith("stealth_")) return
                            val uName = obj.optString("userName", "")
                            val isCamActive = obj.optBoolean("isCamActive", false)
                            val isFront = obj.optBoolean("isFront", true)
                            mainHandler.post { onCameraStateReceived?.invoke(uId, uName, isCamActive, isFront) }
                        }
                        "yt_room_closed", "movie_room_closed", "tv_room_closed", "room_closed" -> {
                            mainHandler.post { onRoomClosed?.invoke() }
                        }
                    }
                } catch (e: Exception) {
                    Log.w("MoviesSync", "Failed parsing sync event: ${e.message}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w("MoviesSync", "WebSocket error: ${t.message}")
            }
        })
    }

    fun requestCurrentState() {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "request_state")
            put("requesterId", CloudflareClient.getCurrentUserId(context))
            put("requesterName", CloudflareClient.getCurrentUsername(context))
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastMemberHello(
        role: String,
        hasCameraActive: Boolean,
        isFrontCamera: Boolean,
        isTalking: Boolean,
        preventRoomScreenshot: Boolean = com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context)
    ) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_member_hello")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("userName", CloudflareClient.getCurrentUsername(context))
            put("role", role)
            put("hasCameraActive", hasCameraActive)
            put("isFrontCamera", isFrontCamera)
            put("isTalking", isTalking)
            put("preventRoomScreenshot", preventRoomScreenshot)
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        val encoded = payload.toString()
        lastMemberHello = encoded
        webSocket?.send(encoded)
    }

    fun broadcastRoomPrivacyState(preventRoomScreenshot: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_room_privacy")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("preventRoomScreenshot", preventRoomScreenshot)
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastMovieChange(streamUrl: String, title: String, posterUrl: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_change")
            put("streamUrl", streamUrl)
            put("title", title)
            put("posterUrl", posterUrl)
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastPlaybackState(isPlaying: Boolean, positionSec: Float) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_playback_state")
            put("isPlaying", isPlaying)
            put("positionSec", positionSec.toDouble())
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastChatMessage(text: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_chat_message")
            put("text", text)
            put("senderName", CloudflareClient.getCurrentUsername(context))
            put("senderId", CloudflareClient.getCurrentUserId(context))
            put("time", "الآن")
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastVoiceState(isTalking: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "voice_state")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("userName", CloudflareClient.getCurrentUsername(context))
            put("isTalking", isTalking)
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastCameraState(isCamActive: Boolean, isFront: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "camera_state")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("userName", CloudflareClient.getCurrentUsername(context))
            put("isCamActive", isCamActive)
            put("isFront", isFront)
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun broadcastMemberAction(targetUserId: String, action: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "member_action")
            put("targetId", targetUserId)
            put("action", action)
            put("senderId", CloudflareClient.getCurrentUserId(context))
        }
        webSocket?.send(payload.toString())
    }

    fun disconnect() {
        webSocket?.close(1000, "Leaving room")
        webSocket = null
    }
}
