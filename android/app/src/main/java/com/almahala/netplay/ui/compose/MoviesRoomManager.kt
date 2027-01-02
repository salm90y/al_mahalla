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
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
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
    val createdAt: Long = System.currentTimeMillis(),
    val isInvited: Boolean = false,
    val invitedByName: String = "",
    val isFriendRoom: Boolean = false
)

object MoviesRoomManager {
    private const val TAG = "MoviesRoomManager"
    private const val PREFS_NAME = "ps1_movies_real_rooms"
    private const val KEY_LOCAL_ROOMS = "active_movies_real_rooms_json"
    private const val KEY_DELETED_ROOMS = "deleted_movies_room_ids_set"

    private val mainHandler = Handler(Looper.getMainLooper())
    val sharedSyncHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    val DEFAULT_OFFICIAL_MOVIES_ROOMS = listOf(
        PublicMoviesRoom(
            roomId = "mov_main_cinema",
            roomCode = "#MOV-CINEMA",
            title = "سينما الأفلام والمسلسلات الرسمية",
            hostName = "إدارة المحلة",
            hostId = "u_ahmed_1986",
            hostAvatarBg = Color(0xFF2563EB),
            currentMovieTitle = "ولاد رزق 3: القاضية (2024)",
            streamUrl = "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4",
            posterUrl = "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
            viewersCount = 1,
            isLive = true,
            durationText = "مباشر 4K",
            privacyMode = RoomPrivacyMode.PUBLIC
        )
    )

    val activeRealRooms = mutableListOf<PublicMoviesRoom>()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isAppOwner(context: Context): Boolean {
        return try {
            val u = UserManager.getCurrentUser(context)
            val name = (u?.username ?: CloudflareClient.getCurrentUsername(context)).trim()
            val email = (u?.email ?: "").trim()
            val role = (u?.role ?: "").trim()
            val uid = (u?.id ?: CloudflareClient.getCurrentUserId(context)).trim()
            email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
                uid == "u_ahmed_1986" ||
                role == "مدير" ||
                role == "أدمن" ||
                name.equals("ahmed", ignoreCase = true) ||
                name.equals("ahmed1986y5", ignoreCase = true) ||
                name.equals("ahmed1986", ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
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

    /**
     * User room creation is strictly disabled; rooms are managed centrally by Admin.
     */
    fun createRealRoom(
        context: Context,
        title: String,
        privacyMode: RoomPrivacyMode,
        initialStreamUrl: String = "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4",
        initialMovieTitle: String = "ولاد رزق 3: القاضية",
        initialPosterUrl: String = "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
        onComplete: (Result<PublicMoviesRoom>) -> Unit
    ) {
        mainHandler.post {
            onComplete(Result.failure(Exception("إنشاء غرف الأفلام متاح من تطبيق الإدارة فقط")))
        }
    }

    private fun isRoomVisibleToUser(room: PublicMoviesRoom, currentUserId: String, currentUserName: String, isOwner: Boolean): Boolean {
        if (isOwner) return true
        val isMine = (currentUserId.isNotBlank() && room.hostId.equals(currentUserId, ignoreCase = true)) ||
            (currentUserName.isNotBlank() && room.hostName.equals(currentUserName, ignoreCase = true))
        return room.privacyMode == RoomPrivacyMode.PUBLIC || room.isInvited || room.isFriendRoom || isMine
    }

    fun fetchRealPublicRooms(context: Context, onResult: (List<PublicMoviesRoom>) -> Unit) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val isOwner = isAppOwner(context)
        val uid = CloudflareClient.getCurrentUserId(context)
        val uname = CloudflareClient.getCurrentUsername(context)
        val endpoint = if (isOwner) {
            "$baseUrl/api/movies/rooms/all?userId=${Uri.encode(uid)}"
        } else {
            "$baseUrl/api/movies/rooms/public?userId=${Uri.encode(uid)}"
        }
        val request = Request.Builder()
            .url(endpoint)
            .withAuthHeaders(context)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    val deletedIds = getDeletedRoomIds(context)
                    val local = loadRoomsLocally(context).filterNot { it.roomId in deletedIds }
                    val fallback = if ("__all_movies__" in deletedIds) emptyList() else DEFAULT_OFFICIAL_MOVIES_ROOMS.filterNot { it.roomId in deletedIds }
                    val combined = (local.ifEmpty { fallback })
                        .distinctBy { it.roomId }
                        .filter { isRoomVisibleToUser(it, uid, uname, isOwner) }
                    activeRealRooms.clear()
                    activeRealRooms.addAll(combined)
                    onResult(combined)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val list = mutableListOf<PublicMoviesRoom>()
                val isOk = response.isSuccessful
                try {
                    val body = response.body?.string()
                    if (isOk && !body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val arr = json.optJSONArray("rooms") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            list.add(parseRoomJson(obj))
                        }
                    }
                } catch (_: Exception) {}

                mainHandler.post {
                    val deletedIds = getDeletedRoomIds(context)
                    val combined = if (isOk) {
                        val cleanServer = list.filterNot { it.roomId in deletedIds }.distinctBy { it.roomId }
                        saveAllRoomsLocally(context, cleanServer)
                        cleanServer.filter { isRoomVisibleToUser(it, uid, uname, isOwner) }
                    } else {
                        val local = loadRoomsLocally(context).filterNot { it.roomId in deletedIds }
                        local.distinctBy { it.roomId }.filter { isRoomVisibleToUser(it, uid, uname, isOwner) }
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
        val deletedIds = getDeletedRoomIds(context)
        val localMatch = activeRealRooms.filterNot { it.roomId in deletedIds }.find {
            it.roomCode.replace("#", "").replace("MOV-", "").equals(clean, ignoreCase = true) ||
                it.roomId.equals(query.trim(), ignoreCase = true)
        } ?: loadRoomsLocally(context).filterNot { it.roomId in deletedIds }.find {
            it.roomCode.replace("#", "").replace("MOV-", "").equals(clean, ignoreCase = true) ||
                it.roomId.equals(query.trim(), ignoreCase = true)
        } ?: if ("__all_movies__" in deletedIds) null else DEFAULT_OFFICIAL_MOVIES_ROOMS.filterNot { it.roomId in deletedIds }.find {
            it.roomCode.replace("#", "").replace("MOV-", "").equals(clean, ignoreCase = true) ||
                it.roomId.equals(query.trim(), ignoreCase = true)
        }

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val fallbackUrl = CloudflareClient.getDefaultBaseUrl()
        val trimmedQuery = query.trim()
        val looksLikeRoomId = trimmedQuery.startsWith("mov_", ignoreCase = true)
        val pathSegment = if (looksLikeRoomId) {
            "/api/movies/rooms/get?id=${Uri.encode(trimmedQuery)}"
        } else {
            "/api/movies/rooms/get?code=${Uri.encode(trimmedQuery)}"
        }

        fun fetchRoom(targetBase: String, allowFallback: Boolean) {
            val request = Request.Builder()
                .url("$targetBase$pathSegment")
                .withAuthHeaders(context)
                .get()
                .build()
            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && targetBase != fallbackUrl) {
                        fetchRoom(fallbackUrl, false)
                    } else {
                        mainHandler.post { onResult(localMatch) }
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    if (allowFallback && targetBase != fallbackUrl && (response.code == 404 || response.code >= 500)) {
                        response.close()
                        fetchRoom(fallbackUrl, false)
                        return
                    }
                    val statusCode = response.code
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
                    if (statusCode == 403 || statusCode == 404) {
                        activeRealRooms.removeAll { it.roomId.equals(trimmedQuery, true) || it.roomCode.replace("#", "").replace("MOV-", "").equals(clean, true) }
                        saveAllRoomsLocally(context, loadRoomsLocally(context).filter { !it.roomId.equals(trimmedQuery, true) && !it.roomCode.replace("#", "").replace("MOV-", "").equals(clean, true) })
                        mainHandler.post { onResult(null) }
                        return
                    }
                    mainHandler.post { onResult(localMatch) }
                }
            })
        }
        fetchRoom(baseUrl, baseUrl != fallbackUrl)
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

    fun getDeletedRoomIds(context: Context): Set<String> {
        return try {
            getPrefs(context).getStringSet(KEY_DELETED_ROOMS, emptySet())?.toSet() ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun addDeletedRoomIds(context: Context, ids: Collection<String>) {
        try {
            val next = getDeletedRoomIds(context).toMutableSet()
            next.addAll(ids.filter { it.isNotBlank() })
            getPrefs(context).edit().putStringSet(KEY_DELETED_ROOMS, next).apply()
        } catch (_: Exception) {}
    }

    fun deleteRoomAsHostOrOwner(context: Context, roomId: String, onComplete: (Boolean, String) -> Unit) {
        addDeletedRoomIds(context, listOf(roomId))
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
                mainHandler.post { onComplete(true, "تم حذف الغرفة محلياً (سيتم مزامنة الحذف عند عودة الاتصال)") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    mainHandler.post {
                        if (resp.isSuccessful) {
                            onComplete(true, "تم حذف وإنهاء الغرفة نهائياً للجميع")
                        } else if (resp.code == 401 || resp.code == 403) {
                            onComplete(true, "تم حذف الغرفة محلياً (تعذر الحذف من الخادم: ${resp.code})")
                        } else {
                            onComplete(true, "تم حذف الغرفة نهائياً")
                        }
                    }
                }
            }
        })
    }

    fun deleteAllRoomsAsOwner(context: Context, onComplete: (Boolean, String) -> Unit) {
        val currentIds = (activeRealRooms.map { it.roomId } + loadRoomsLocally(context).map { it.roomId } + DEFAULT_OFFICIAL_MOVIES_ROOMS.map { it.roomId } + "__all_movies__").distinct()
        addDeletedRoomIds(context, currentIds)
        activeRealRooms.clear()
        saveAllRoomsLocally(context, emptyList())

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply { put("deleteAll", true); put("roomId", "*") }
        val request = Request.Builder()
            .url("$baseUrl/api/movies/rooms/delete-all")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(true, "تم مسح جميع الغرف محلياً") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    mainHandler.post {
                        if (resp.isSuccessful) {
                            onComplete(true, "تم حذف جميع غرف الأفلام والمسلسلات نهائياً")
                        } else {
                            onComplete(true, "تم مسح الغرف محلياً (${resp.code})")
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
        val raw = getPrefs(context).getString(KEY_LOCAL_ROOMS, null) ?: return emptyList()
        val list = mutableListOf<PublicMoviesRoom>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(parseRoomJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {}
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
                    put("isInvited", r.isInvited)
                    put("invitedByName", r.invitedByName)
                    put("isFriendRoom", r.isFriendRoom)
                }
                arr.put(obj)
            }
            getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun parseRoomJson(obj: JSONObject): PublicMoviesRoom {
        val privStr = obj.optString("privacyMode", obj.optString("privacy", "PUBLIC"))
        val priv = try { RoomPrivacyMode.valueOf(privStr) } catch (_: Exception) { RoomPrivacyMode.PUBLIC }
        return PublicMoviesRoom(
            roomId = obj.optString("roomId", "mov_room_${Random.nextInt(1000, 9999)}"),
            roomCode = obj.optString("roomCode", "#MOV-${Random.nextInt(100000, 999999)}"),
            title = obj.optString("title", "سينما الأفلام والمسلسلات"),
            hostName = obj.optString("hostName", "إدارة المحلة"),
            hostId = obj.optString("hostId", ""),
            hostAvatarBg = Color(0xFF2563EB),
            currentMovieTitle = obj.optString("currentMovieTitle", obj.optString("movieTitle", "ولاد رزق 3")),
            streamUrl = obj.optString("streamUrl", "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4"),
            posterUrl = obj.optString("posterUrl", "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80"),
            viewersCount = obj.optInt("viewersCount", 1).coerceAtLeast(1),
            isLive = obj.optBoolean("isLive", true),
            durationText = obj.optString("durationText", "مباشر"),
            privacyMode = priv,
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            isInvited = obj.optBoolean("isInvited", false),
            invitedByName = obj.optString("invitedByName", ""),
            isFriendRoom = obj.optBoolean("isFriendRoom", false)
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
    private val onRoomClosed: (() -> Unit)? = null,
    private val onConnectionStateChanged: ((isConnected: Boolean) -> Unit)? = null,
    private val onVoiceLevelReceived: ((userId: String, isTalking: Boolean, voiceLevel: Float) -> Unit)? = null,
    private val onCameraLayoutReceived: ((layoutMode: String, boxSize: String, boxShape: String) -> Unit)? = null,
    private val onVideoAudioShareStateReceived: ((isShared: Boolean, senderId: String) -> Unit)? = null,
    private val onMemberAvatarHelloReceived: ((userId: String, avatarUrl: String) -> Unit)? = null,
    private val onMemberPermissionHelloReceived: ((userId: String, canChangeVideo: Boolean) -> Unit)? = null,
    private val onMovieStreamMetaReceived: ((streamUrl: String, referer: String, origin: String, userAgent: String, vlessNodeId: String) -> Unit)? = null,
    private val onNetplayGameReceived: ((
        gameId: String,
        title: String,
        platform: String,
        romUrl: String,
        coverUrl: String,
        fileName: String,
        fileSize: Long,
        category: String,
        isRunning: Boolean,
        isPaused: Boolean,
        hostId: String,
        seq: Long
    ) -> Unit)? = null,
    private val onNetplaySlotsReceived: ((
        p1UserId: String,
        p1UserName: String,
        p2UserId: String,
        p2UserName: String
    ) -> Unit)? = null,
    private val onNetplayInputReceived: ((
        senderId: String,
        playerSlot: Int,
        mask: Int,
        frameSeq: Long
    ) -> Unit)? = null,
    private val onNetplayStateSyncReceived: ((
        gameId: String,
        stateBase64: String,
        isGzipped: Boolean,
        frameSeq: Long,
        hostId: String
    ) -> Unit)? = null,
    private val onNetplaySlotRequestReceived: ((
        requesterId: String,
        requesterName: String,
        requestedSlot: Int
    ) -> Unit)? = null,
    private val onNetplayResyncRequested: ((requesterId: String) -> Unit)? = null,
    @Volatile private var isHostHint: Boolean = false,
    private val onNetplayRestartReceived: ((gameId: String, frameSeq: Long) -> Unit)? = null,
    private val onNetplayHeartbeatReceived: ((gameId: String, frameSeq: Long, isRunning: Boolean, isPaused: Boolean) -> Unit)? = null,
    private val onNetplayFrameMirrorReceived: ((gameId: String, jpegBase64: String, frameSeq: Long) -> Unit)? = null,
    private val onNetplayNeedMirrorReceived: ((requesterId: String) -> Unit)? = null,
    private val onSubtitleStateReceived: ((
        url: String,
        label: String,
        lang: String,
        offsetMs: Long,
        timeScale: Float,
        enabled: Boolean,
        isEmbeddedHls: Boolean
    ) -> Unit)? = null,
    private val onNetplayStateReadyReceived: ((
        gameId: String,
        stateId: String,
        frameSeq: Long,
        crc32: String,
        sizeBytes: Long,
        isGzipped: Boolean,
        hostId: String
    ) -> Unit)? = null,
    private val onNetplayInputSeqReceived: ((
        senderId: String,
        playerSlot: Int,
        mask: Int,
        frameSeq: Long,
        inputSeq: Long
    ) -> Unit)? = null,
    private val onSyncPongReceived: ((rttMs: Long, serverTimeMs: Long) -> Unit)? = null
) {
    @Volatile var lastNetplayGameSenderId: String = ""
        private set
    private val netplayGameSenderQueue = ConcurrentLinkedQueue<String>()
    fun consumeNextNetplayGameSenderId(): String = netplayGameSenderQueue.poll() ?: lastNetplayGameSenderId
    private var webSocket: WebSocket? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clientToken: String = UUID.randomUUID().toString()
    private val outgoingQueue = ConcurrentLinkedQueue<String>()
    private var isManuallyClosed: Boolean = false
    private var isSocketOpen: Boolean = false
    private var reconnectAttempt: Int = 0
    private val client = MoviesRoomManager.sharedSyncHttpClient

    fun updateHostHint(nextIsHost: Boolean) {
        if (isHostHint == nextIsHost) return
        isHostHint = nextIsHost
        if (!isManuallyClosed && webSocket != null) {
            isSocketOpen = false
            try { webSocket?.close(1000, "Role updated") } catch (_: Exception) {}
            webSocket = null
            reconnectAttempt = 0
            openSocket()
        }
    }

    fun connect() {
        isManuallyClosed = false
        reconnectAttempt = 0
        openSocket()
    }

    private fun openSocket() {
        if (isManuallyClosed) return
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val wsBase = baseUrl.replace("https://", "wss://").replace("http://", "ws://")
        val userId = if (isStealthMode) "stealth_${System.currentTimeMillis()}" else CloudflareClient.getCurrentUserId(context)
        val username = if (isStealthMode) "مجهول" else CloudflareClient.getCurrentUsername(context)
        val cleanRoomId = roomId.ifBlank { "global_movies_lobby" }

        val wsUrl = "$wsBase/ws/${Uri.encode(cleanRoomId)}?userId=${Uri.encode(userId)}&username=${Uri.encode(username)}&stealth=$isStealthMode&isHost=${isHostHint && !isStealthMode}"
        val request = Request.Builder().url(wsUrl).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isSocketOpen = true
                reconnectAttempt = 0
                Log.i("MoviesSync", "Connected to room: $cleanRoomId (stealth=$isStealthMode)")
                mainHandler.post { onConnectionStateChanged?.invoke(true) }

                while (true) {
                    val queued = outgoingQueue.poll() ?: break
                    webSocket.send(queued)
                }

                if (!isStealthMode) {
                    requestCurrentState()
                    if (onNetplayGameReceived != null || onNetplaySlotsReceived != null) {
                        requestNetplayState()
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    val incomingToken = obj.optString("clientToken", "")
                    if (incomingToken.isNotEmpty() && incomingToken == clientToken) return

                    val senderId = obj.optString("senderId", "")
                    val myId = CloudflareClient.getCurrentUserId(context)
                    if (incomingToken.isEmpty() && senderId != "server" && senderId.equals(myId, ignoreCase = true) && myId.isNotBlank() && myId != "user_me") {
                        return
                    }

                    when (obj.optString("type")) {
                        "sync_pong" -> {
                            val sentAt = obj.optLong("clientSentAt", 0L)
                            val srvTime = obj.optLong("serverTime", 0L)
                            if (sentAt > 0L) {
                                val rtt = (System.currentTimeMillis() - sentAt).coerceIn(0L, 10_000L)
                                onSyncPongReceived?.invoke(rtt, srvTime)
                            }
                        }
                        "presence" -> {
                            val uId = obj.optString("userId", "")
                            val uName = obj.optString("username", "")
                            val status = obj.optString("status", "online")
                            if (uId.isNotEmpty() && !uId.equals(myId, ignoreCase = true) && !uId.startsWith("stealth_")) {
                                mainHandler.post { onPresenceReceived?.invoke(uId, uName, status) }
                            }
                        }
                        "movie_member_hello" -> {
                            val uId = obj.optString("userId", senderId)
                            val uName = obj.optString("userName", obj.optString("username", "مشاهد"))
                            val role = obj.optString("role", "مشاهد")
                            val hasCam = obj.optBoolean("hasCameraActive", false)
                            val isFront = obj.optBoolean("isFrontCamera", true)
                            val isTalking = obj.optBoolean("isTalking", false)
                            val vLevel = obj.optDouble("voiceLevel", if (isTalking) 0.8 else 0.15).toFloat()
                            val avatarUrl = obj.optString("avatarUrl", "")
                            val preventShot = obj.optBoolean("preventRoomScreenshot", false)
                            val canChangeVideo = obj.optBoolean("canChangeVideo", false)
                            if (uId.isNotEmpty() && !uId.equals(myId, ignoreCase = true) && !uId.startsWith("stealth_")) {
                                mainHandler.post {
                                    onMemberHelloReceived?.invoke(uId, uName, role, hasCam, isFront, isTalking)
                                    onMemberPermissionHelloReceived?.invoke(uId, canChangeVideo)
                                    onVoiceLevelReceived?.invoke(uId, isTalking, vLevel)
                                    onRoomPrivacyReceived?.invoke(uId, preventShot)
                                    if (avatarUrl.isNotBlank()) {
                                        onMemberAvatarHelloReceived?.invoke(uId, avatarUrl)
                                    }
                                }
                            }
                        }
                        "movie_room_privacy" -> {
                            val uId = obj.optString("userId", senderId)
                            val preventShot = obj.optBoolean("preventRoomScreenshot", false)
                            if (uId.isNotEmpty() && !uId.equals(myId, ignoreCase = true) && !uId.startsWith("stealth_")) {
                                mainHandler.post { onRoomPrivacyReceived?.invoke(uId, preventShot) }
                            }
                        }
                        "movie_change" -> {
                            val stream = obj.optString("streamUrl")
                            val title = obj.optString("title")
                            val poster = obj.optString("posterUrl")
                            val referer = obj.optString("referer", "")
                            val origin = obj.optString("origin", "")
                            val userAgent = obj.optString("userAgent", "")
                            val vlessNodeId = obj.optString("vlessNodeId", "")
                            val hasPos = obj.has("positionSec")
                            val pos = obj.optDouble("positionSec", 0.0).toFloat()
                            val playing = obj.optBoolean("isPlaying", true)
                            if (stream.isNotEmpty()) {
                                mainHandler.post {
                                    if (referer.isNotBlank() || origin.isNotBlank() || userAgent.isNotBlank() || vlessNodeId.isNotBlank()) {
                                        onMovieStreamMetaReceived?.invoke(stream, referer, origin, userAgent, vlessNodeId)
                                    }
                                    onMovieChangeReceived(stream, title, poster)
                                    if (hasPos && pos > 0f) {
                                        onPlaybackStateReceived(playing, pos)
                                    }
                                }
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
                                id = obj.optString("id", "${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"),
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
                                if (reqId.isNotEmpty() && !reqId.equals(myId, ignoreCase = true) && !reqId.startsWith("stealth_")) {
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
                            val vLevel = obj.optDouble("voiceLevel", if (isTalking) 0.85 else 0.15).toFloat()
                            mainHandler.post {
                                onVoiceStateReceived?.invoke(uId, uName, isTalking)
                                if (uId.isNotEmpty()) {
                                    onVoiceLevelReceived?.invoke(uId, isTalking, vLevel)
                                }
                            }
                        }
                        "camera_state" -> {
                            val uId = obj.optString("userId", senderId)
                            if (uId.startsWith("stealth_")) return
                            val uName = obj.optString("userName", "")
                            val isCamActive = obj.optBoolean("isCamActive", false)
                            val isFront = obj.optBoolean("isFront", true)
                            mainHandler.post { onCameraStateReceived?.invoke(uId, uName, isCamActive, isFront) }
                        }
                        "camera_layout" -> {
                            val layoutMode = obj.optString("layoutMode", "")
                            val boxSize = obj.optString("boxSize", "")
                            val boxShape = obj.optString("boxShape", "")
                            if (layoutMode.isNotEmpty() || boxSize.isNotEmpty() || boxShape.isNotEmpty()) {
                                mainHandler.post { onCameraLayoutReceived?.invoke(layoutMode, boxSize, boxShape) }
                            }
                        }
                        "video_audio_state" -> {
                            val uId = obj.optString("userId", senderId)
                            val isShared = obj.optBoolean("isShared", false)
                            if (!uId.equals(myId, ignoreCase = true)) {
                                mainHandler.post { onVideoAudioShareStateReceived?.invoke(isShared, uId) }
                            }
                        }
                        "netplay_input" -> {
                            // Ultra-low-latency path: invoke directly on OkHttp reader thread (no mainHandler wait)
                            val slot = obj.optInt("playerSlot", 0)
                            val mask = obj.optInt("mask", 0)
                            val frameSeq = obj.optLong("frameSeq", 0L)
                            val inputSeq = obj.optLong("inputSeq", 0L)
                            if (slot == 1 || slot == 2) {
                                if (onNetplayInputSeqReceived != null) {
                                    onNetplayInputSeqReceived.invoke(senderId, slot, mask, frameSeq, inputSeq)
                                } else {
                                    onNetplayInputReceived?.invoke(senderId, slot, mask, frameSeq)
                                }
                            }
                        }
                        "netplay_game" -> {
                            val gameId = obj.optString("gameId", "")
                            val title = obj.optString("title", "لعبة")
                            val platform = obj.optString("platform", "ps1")
                            val romUrl = obj.optString("romUrl", "")
                            val coverUrl = obj.optString("coverUrl", "")
                            val fileName = obj.optString("fileName", "")
                            val fileSize = obj.optLong("fileSize", 0L)
                            val category = obj.optString("category", "كلاسيك")
                            val isRunning = obj.optBoolean("isRunning", false)
                            val isPaused = obj.optBoolean("isPaused", false)
                            val hostId = obj.optString("hostId", senderId)
                            val seq = obj.optLong("seq", 0L)
                            lastNetplayGameSenderId = senderId
                            netplayGameSenderQueue.offer(senderId)
                            mainHandler.post {
                                onNetplayGameReceived?.invoke(
                                    gameId, title, platform, romUrl, coverUrl,
                                    fileName, fileSize, category, isRunning, isPaused, hostId, seq
                                )
                            }
                        }
                        "netplay_slots" -> {
                            val p1Id = obj.optString("p1UserId", "")
                            val p1Name = obj.optString("p1UserName", "")
                            val p2Id = obj.optString("p2UserId", "")
                            val p2Name = obj.optString("p2UserName", "")
                            mainHandler.post {
                                onNetplaySlotsReceived?.invoke(p1Id, p1Name, p2Id, p2Name)
                            }
                        }
                        "netplay_state_sync" -> {
                            val gameId = obj.optString("gameId", "")
                            val stateB64 = obj.optString("stateBase64", "")
                            val isGzip = obj.optBoolean("isGzipped", true)
                            val frameSeq = obj.optLong("frameSeq", 0L)
                            val hostId = obj.optString("hostId", senderId)
                            if (gameId.isNotBlank() && stateB64.isNotBlank()) {
                                onNetplayStateSyncReceived?.invoke(gameId, stateB64, isGzip, frameSeq, hostId)
                            }
                        }
                        "netplay_state_ready" -> {
                            val gameId = obj.optString("gameId", "")
                            val stateId = obj.optString("stateId", "")
                            val frameSeq = obj.optLong("frameSeq", 0L)
                            val crc32 = obj.optString("crc32", "")
                            val sizeBytes = obj.optLong("sizeBytes", 0L)
                            val isGzip = obj.optBoolean("isGzipped", true)
                            val hostId = obj.optString("hostId", senderId)
                            if (gameId.isNotBlank() && stateId.isNotBlank()) {
                                onNetplayStateReadyReceived?.invoke(gameId, stateId, frameSeq, crc32, sizeBytes, isGzip, hostId)
                            }
                        }
                        "netplay_slot_req" -> {
                            val reqId = obj.optString("requesterId", senderId)
                            val reqName = obj.optString("requesterName", obj.optString("senderName", "لاعب"))
                            val slot = obj.optInt("requestedSlot", 0)
                            if (reqId.isNotBlank() && (slot == 1 || slot == 2)) {
                                mainHandler.post {
                                    onNetplaySlotRequestReceived?.invoke(reqId, reqName, slot)
                                }
                            }
                        }
                        "netplay_resync_req" -> {
                            val reqId = obj.optString("requesterId", senderId)
                            if (reqId.isNotBlank() && !reqId.equals(myId, ignoreCase = true) && !reqId.startsWith("stealth_")) {
                                mainHandler.post { onNetplayResyncRequested?.invoke(reqId) }
                            }
                        }
                        "netplay_restart" -> {
                            val gId = obj.optString("gameId", "")
                            val fSeq = obj.optLong("frameSeq", 0L)
                            mainHandler.post { onNetplayRestartReceived?.invoke(gId, fSeq) }
                        }
                        "netplay_heartbeat" -> {
                            val gId = obj.optString("gameId", "")
                            val fSeq = obj.optLong("frameSeq", 0L)
                            val running = obj.optBoolean("isRunning", true)
                            val paused = obj.optBoolean("isPaused", false)
                            onNetplayHeartbeatReceived?.invoke(gId, fSeq, running, paused)
                        }
                        "netplay_frame_mirror" -> {
                            val gId = obj.optString("gameId", "")
                            val jpg = obj.optString("jpegBase64", "")
                            val fSeq = obj.optLong("frameSeq", 0L)
                            if (jpg.isNotBlank()) {
                                onNetplayFrameMirrorReceived?.invoke(gId, jpg, fSeq)
                            }
                        }
                        "netplay_need_mirror" -> {
                            val reqId = obj.optString("requesterId", senderId)
                            if (reqId.isNotBlank() && !reqId.equals(myId, ignoreCase = true)) {
                                onNetplayNeedMirrorReceived?.invoke(reqId)
                            }
                        }
                        "movie_subtitle_state" -> {
                            val subUrl = obj.optString("url", "")
                            val subLabel = obj.optString("label", "")
                            val subLang = obj.optString("lang", "ar")
                            val subOffsetMs = obj.optLong("offsetMs", 0L)
                            val subTimeScale = obj.optDouble("timeScale", 1.0).toFloat()
                            val subEnabled = obj.optBoolean("enabled", true)
                            val subEmbedded = obj.optBoolean("isEmbeddedHls", false)
                            mainHandler.post {
                                onSubtitleStateReceived?.invoke(subUrl, subLabel, subLang, subOffsetMs, subTimeScale, subEnabled, subEmbedded)
                            }
                        }
                        "yt_room_closed", "movie_room_closed", "tv_room_closed", "room_closed" -> {
                            mainHandler.post { onRoomClosed?.invoke() }
                        }
                    }
                } catch (e: Exception) {
                    Log.w("MoviesSync", "Failed parsing sync event: ${e.message}")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isSocketOpen = false
                mainHandler.post { onConnectionStateChanged?.invoke(false) }
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isSocketOpen = false
                Log.w("MoviesSync", "WebSocket error: ${t.message}")
                mainHandler.post { onConnectionStateChanged?.invoke(false) }
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (isManuallyClosed) return
        val delayMs = (1500L * (1 shl reconnectAttempt.coerceAtMost(3))).coerceAtMost(8000L)
        reconnectAttempt++
        mainHandler.postDelayed({
            if (!isManuallyClosed) {
                openSocket()
            }
        }, delayMs)
    }

    private fun safeSend(payload: JSONObject) {
        if (isStealthMode) return
        try {
            payload.put("clientToken", clientToken)
            if (!payload.has("senderId")) {
                payload.put("senderId", CloudflareClient.getCurrentUserId(context))
            }
            val msgStr = payload.toString()
            val sent = if (isSocketOpen) (webSocket?.send(msgStr) == true) else false
            if (!sent) {
                if (outgoingQueue.size > 40) outgoingQueue.poll()
                outgoingQueue.offer(msgStr)
            }
        } catch (_: Exception) {}
    }

    fun requestCurrentState() {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "request_state")
            put("requesterId", CloudflareClient.getCurrentUserId(context))
            put("requesterName", CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload)
    }

    fun broadcastMemberHello(
        role: String,
        hasCameraActive: Boolean,
        isFrontCamera: Boolean,
        isTalking: Boolean,
        preventRoomScreenshot: Boolean = com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context),
        voiceLevel: Float = if (isTalking) 0.85f else 0.15f,
        avatarUrl: String = UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, CloudflareClient.getCurrentUserId(context), CloudflareClient.getCurrentUsername(context)),
        canChangeVideo: Boolean = false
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
            put("voiceLevel", voiceLevel.toDouble())
            put("avatarUrl", avatarUrl)
            put("preventRoomScreenshot", preventRoomScreenshot)
            put("canChangeVideo", canChangeVideo)
        }
        safeSend(payload)
    }

    fun broadcastRoomPrivacyState(preventRoomScreenshot: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_room_privacy")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("preventRoomScreenshot", preventRoomScreenshot)
        }
        safeSend(payload)
    }

    fun broadcastCameraLayout(layoutMode: String, boxSize: String, boxShape: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "camera_layout")
            put("layoutMode", layoutMode)
            put("boxSize", boxSize)
            put("boxShape", boxShape)
        }
        safeSend(payload)
    }

    fun broadcastVideoAudioShareState(isShared: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "video_audio_state")
            put("isShared", isShared)
            put("userId", CloudflareClient.getCurrentUserId(context))
        }
        safeSend(payload)
    }

    fun broadcastMovieChange(
        streamUrl: String,
        title: String,
        posterUrl: String,
        positionSec: Float = 0f,
        isPlaying: Boolean = true,
        referer: String = "",
        origin: String = "",
        userAgent: String = "",
        vlessNodeId: String = ""
    ) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_change")
            put("streamUrl", streamUrl)
            put("title", title)
            put("posterUrl", posterUrl)
            if (positionSec > 0f) {
                put("positionSec", positionSec.toDouble())
                put("isPlaying", isPlaying)
            }
            if (referer.isNotBlank()) put("referer", referer)
            if (origin.isNotBlank()) put("origin", origin)
            if (userAgent.isNotBlank()) put("userAgent", userAgent)
            if (vlessNodeId.isNotBlank()) put("vlessNodeId", vlessNodeId)
        }
        safeSend(payload)
    }

    fun broadcastPlaybackState(isPlaying: Boolean, positionSec: Float) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_playback_state")
            put("isPlaying", isPlaying)
            put("positionSec", positionSec.toDouble())
        }
        safeSend(payload)
    }

    fun broadcastSubtitleState(
        url: String,
        label: String,
        lang: String,
        offsetMs: Long,
        timeScale: Float,
        enabled: Boolean,
        isEmbeddedHls: Boolean = false
    ) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_subtitle_state")
            put("url", url)
            put("label", label)
            put("lang", lang)
            put("offsetMs", offsetMs)
            put("timeScale", timeScale.toDouble())
            put("enabled", enabled)
            put("isEmbeddedHls", isEmbeddedHls)
        }
        safeSend(payload)
    }

    fun broadcastChatMessage(text: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "movie_chat_message")
            put("id", "${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
            put("text", text)
            put("senderName", CloudflareClient.getCurrentUsername(context))
            put("time", "الآن")
        }
        safeSend(payload)
    }

    fun broadcastVoiceState(isTalking: Boolean, voiceLevel: Float = if (isTalking) 0.85f else 0.15f) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "voice_state")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("userName", CloudflareClient.getCurrentUsername(context))
            put("isTalking", isTalking)
            put("voiceLevel", voiceLevel.toDouble())
        }
        safeSend(payload)
    }

    fun broadcastCameraState(isCamActive: Boolean, isFront: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "camera_state")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("userName", CloudflareClient.getCurrentUsername(context))
            put("isCamActive", isCamActive)
            put("isFront", isFront)
        }
        safeSend(payload)
    }

    fun broadcastMemberAction(targetUserId: String, action: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "member_action")
            put("targetId", targetUserId)
            put("action", action)
        }
        safeSend(payload)
    }

    fun requestNetplayState() {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "netplay_request_state")
            put("requesterId", CloudflareClient.getCurrentUserId(context))
            put("requesterName", CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload)
    }

    fun broadcastNetplayGame(
        gameId: String,
        title: String,
        platform: String,
        romUrl: String,
        coverUrl: String,
        fileName: String,
        fileSize: Long,
        category: String,
        isRunning: Boolean,
        isPaused: Boolean = false,
        hostId: String = CloudflareClient.getCurrentUserId(context)
    ) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "netplay_game")
            put("gameId", gameId)
            put("title", title)
            put("platform", platform)
            put("romUrl", romUrl)
            put("coverUrl", coverUrl)
            put("fileName", fileName)
            put("fileSize", fileSize)
            put("category", category)
            put("isRunning", isRunning)
            put("isPaused", isPaused)
            put("hostId", hostId)
            put("startedAt", System.currentTimeMillis())
        }
        safeSend(payload)
    }

    fun broadcastNetplaySlots(
        p1UserId: String,
        p1UserName: String,
        p2UserId: String,
        p2UserName: String
    ) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "netplay_slots")
            put("p1UserId", p1UserId)
            put("p1UserName", p1UserName)
            put("p2UserId", p2UserId)
            put("p2UserName", p2UserName)
        }
        safeSend(payload)
    }

    fun sendSyncPing() {
        if (!isSocketOpen) return
        try {
            val payload = JSONObject().apply {
                put("type", "sync_ping")
                put("clientSentAt", System.currentTimeMillis())
            }
            webSocket?.send(payload.toString())
        } catch (_: Exception) {}
    }

    fun sendNetplayInput(playerSlot: Int, mask: Int, frameSeq: Long, inputSeq: Long = 0L) {
        // Hot path: never queue stale inputs while socket is closed
        if (isStealthMode || !isSocketOpen) return
        if (playerSlot != 1 && playerSlot != 2) return
        try {
            val payload = JSONObject().apply {
                put("type", "netplay_input")
                put("clientToken", clientToken)
                put("senderId", CloudflareClient.getCurrentUserId(context))
                put("playerSlot", playerSlot)
                put("mask", mask)
                put("frameSeq", frameSeq)
                if (inputSeq > 0L) put("inputSeq", inputSeq)
            }
            webSocket?.send(payload.toString())
        } catch (_: Exception) {}
    }

    fun sendNetplayStateSync(
        gameId: String,
        stateBase64: String,
        isGzipped: Boolean,
        frameSeq: Long,
        targetUserId: String = ""
    ) {
        if (isStealthMode || !isSocketOpen) return
        try {
            val payload = JSONObject().apply {
                put("type", "netplay_state_sync")
                put("clientToken", clientToken)
                put("senderId", CloudflareClient.getCurrentUserId(context))
                put("hostId", CloudflareClient.getCurrentUserId(context))
                put("gameId", gameId)
                put("stateBase64", stateBase64)
                put("isGzipped", isGzipped)
                put("frameSeq", frameSeq)
                if (targetUserId.isNotBlank()) {
                    put("targetUserId", targetUserId)
                }
            }
            webSocket?.send(payload.toString())
        } catch (_: Exception) {}
    }

    fun requestNetplaySlot(requestedSlot: Int) {
        if (isStealthMode) return
        if (requestedSlot != 1 && requestedSlot != 2) return
        val payload = JSONObject().apply {
            put("type", "netplay_slot_req")
            put("requesterId", CloudflareClient.getCurrentUserId(context))
            put("requesterName", CloudflareClient.getCurrentUsername(context))
            put("requestedSlot", requestedSlot)
        }
        safeSend(payload)
    }

    fun requestNetplayResync() {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "netplay_resync_req")
            put("requesterId", CloudflareClient.getCurrentUserId(context))
            put("requesterName", CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload)
    }

    fun broadcastNetplayRestart(gameId: String, frameSeq: Long) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "netplay_restart")
            put("gameId", gameId)
            put("frameSeq", frameSeq)
        }
        safeSend(payload)
    }

    fun sendNetplayHeartbeat(gameId: String, frameSeq: Long, isRunning: Boolean, isPaused: Boolean) {
        if (isStealthMode || !isSocketOpen) return
        try {
            val payload = JSONObject().apply {
                put("type", "netplay_heartbeat")
                put("clientToken", clientToken)
                put("senderId", CloudflareClient.getCurrentUserId(context))
                put("gameId", gameId)
                put("frameSeq", frameSeq)
                put("isRunning", isRunning)
                put("isPaused", isPaused)
            }
            webSocket?.send(payload.toString())
        } catch (_: Exception) {}
    }

    fun sendNetplayFrameMirror(gameId: String, jpegBase64: String, frameSeq: Long) {
        if (isStealthMode || !isSocketOpen) return
        try {
            val payload = JSONObject().apply {
                put("type", "netplay_frame_mirror")
                put("clientToken", clientToken)
                put("senderId", CloudflareClient.getCurrentUserId(context))
                put("gameId", gameId)
                put("frameSeq", frameSeq)
                put("jpegBase64", jpegBase64)
            }
            webSocket?.send(payload.toString())
        } catch (_: Exception) {}
    }

    fun requestNetplayMirror() {
        if (isStealthMode || !isSocketOpen) return
        try {
            val payload = JSONObject().apply {
                put("type", "netplay_need_mirror")
                put("clientToken", clientToken)
                put("senderId", CloudflareClient.getCurrentUserId(context))
                put("requesterId", CloudflareClient.getCurrentUserId(context))
            }
            webSocket?.send(payload.toString())
        } catch (_: Exception) {}
    }

    fun uploadBinaryNetplayState(
        gameId: String,
        compressedBytes: ByteArray,
        isGzipped: Boolean,
        frameSeq: Long,
        crc32Hex: String,
        targetUserId: String = "",
        onResult: ((Boolean) -> Unit)? = null
    ) {
        if (isStealthMode || compressedBytes.isEmpty()) {
            onResult?.invoke(false)
            return
        }
        val cleanRoomId = roomId.ifBlank { "global_movies_lobby" }
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val url = "$baseUrl/api/netplay/state/${Uri.encode(cleanRoomId)}"
        val myId = CloudflareClient.getCurrentUserId(context)
        val token = CloudflareClient.getAuthToken(context)
        val body = compressedBytes.toRequestBody("application/octet-stream".toMediaType())
        val reqBuilder = Request.Builder()
            .url(url)
            .post(body)
            .addHeader("X-Game-Id", gameId)
            .addHeader("X-Frame-Seq", frameSeq.toString())
            .addHeader("X-Crc32", crc32Hex)
            .addHeader("X-Gzipped", if (isGzipped) "true" else "false")
            .addHeader("X-Host-Id", myId)
        if (targetUserId.isNotBlank()) {
            reqBuilder.addHeader("X-Target-User-Id", targetUserId)
        }
        if (!token.isNullOrBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }
        client.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult?.invoke(false)
            }
            override fun onResponse(call: Call, response: Response) {
                val ok = response.use { it.isSuccessful }
                onResult?.invoke(ok)
            }
        })
    }

    fun downloadBinaryNetplayState(
        stateId: String = "",
        onResult: (ok: Boolean, gameId: String, frameSeq: Long, crc32Hex: String, isGzipped: Boolean, bytes: ByteArray?) -> Unit
    ) {
        val cleanRoomId = roomId.ifBlank { "global_movies_lobby" }
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val qs = if (stateId.isNotBlank()) "?stateId=${Uri.encode(stateId)}" else ""
        val url = "$baseUrl/api/netplay/state/${Uri.encode(cleanRoomId)}$qs"
        val token = CloudflareClient.getAuthToken(context)
        val reqBuilder = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .get()
        if (!token.isNullOrBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }
        val req = reqBuilder.build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult(false, "", 0L, "", true, null)
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        onResult(false, "", 0L, "", true, null)
                        return
                    }
                    val bytes = runCatching { resp.body?.bytes() }.getOrNull()
                    if (bytes == null || bytes.isEmpty()) {
                        onResult(false, "", 0L, "", true, null)
                        return
                    }
                    val gameId = runCatching {
                        java.net.URLDecoder.decode(resp.header("X-Game-Id").orEmpty(), "UTF-8")
                    }.getOrDefault(resp.header("X-Game-Id").orEmpty())
                    val frameSeq = resp.header("X-Frame-Seq")?.toLongOrNull() ?: 0L
                    val crcHex = resp.header("X-Crc32").orEmpty()
                    val isGzip = resp.header("X-Gzipped") != "false"
                    onResult(true, gameId, frameSeq, crcHex, isGzip, bytes)
                }
            }
        })
    }

    fun disconnect() {
        isManuallyClosed = true
        isSocketOpen = false
        outgoingQueue.clear()
        try {
            webSocket?.close(1000, "Leaving room")
            webSocket = null
        } catch (_: Exception) {}
    }
}
