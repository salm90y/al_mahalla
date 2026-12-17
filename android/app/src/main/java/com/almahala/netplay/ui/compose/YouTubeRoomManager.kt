package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

// ----------------------------------------------------
// SHARED REAL DATA MODELS FOR YOUTUBE ROOMS
// ----------------------------------------------------
enum class RoomPrivacyMode {
    PUBLIC,
    FRIENDS,
    INVITE_ONLY,
    ONLY_ME
}

data class PublicYouTubeRoom(
    val roomId: String,
    val roomCode: String,
    val title: String,
    val hostName: String,
    val hostId: String = "",
    val hostAvatarBg: Color = Color(0xFF2563EB),
    val currentVideoTitle: String,
    val videoId: String,
    val thumbnailUrl: String = "https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=600&auto=format&fit=crop&q=80",
    val viewersCount: Int = 1,
    val isLive: Boolean = true,
    val durationText: String = "مباشر",
    val privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC,
    val createdAt: Long = System.currentTimeMillis(),
    val isInvited: Boolean = false,
    val invitedByName: String = "",
    val isFriendRoom: Boolean = false
)

data class VisitedYouTubeRoom(
    val roomId: String,
    val roomCode: String,
    val title: String,
    val hostName: String,
    val hostId: String = "",
    val currentVideoTitle: String = "",
    val videoId: String = "",
    val thumbnailUrl: String = "",
    val privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC,
    val visitedAt: Long = System.currentTimeMillis()
)

data class RoomInviteItem(
    val id: String,
    val roomId: String,
    val roomType: String = "youtube",
    val roomCode: String,
    val roomTitle: String,
    val inviterId: String,
    val inviterName: String,
    val inviteeId: String,
    val privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC,
    val status: String = "pending",
    val createdAt: Long = System.currentTimeMillis()
)

enum class RoomMemberRole {
    HOST,
    MODERATOR,
    MEMBER
}

data class RoomMemberPermissions(
    val userId: String,
    val role: RoomMemberRole = RoomMemberRole.MEMBER,
    val canChangeVideo: Boolean = false,
    val isMutedVoice: Boolean = false,
    val isMutedChat: Boolean = false,
    val isKicked: Boolean = false
)

object YouTubeRoomManager {
    private const val TAG = "YouTubeRoomManager"
    private const val PREFS_NAME = "ps1_yt_real_rooms"
    private const val KEY_LOCAL_ROOMS = "active_real_rooms_json"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
    private val createRoomHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
    val sharedSyncHttpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(12, TimeUnit.SECONDS)
        .build()

    private val roomsLock = Any()

    // In-memory list of genuine real active rooms (Thread-safe for UI & background updates)
    val activeRealRooms = CopyOnWriteArrayList<PublicYouTubeRoom>()

    // Reactive pending room invitations shared across RootAppShell & RoomsScreen
    val pendingInvitesState = mutableStateListOf<RoomInviteItem>()

    private fun removeMatchingActiveRooms(predicate: (PublicYouTubeRoom) -> Boolean) {
        synchronized(roomsLock) {
            val toRemove = activeRealRooms.filter(predicate)
            if (toRemove.isNotEmpty()) {
                activeRealRooms.removeAll(toRemove.toSet())
            }
        }
    }

    fun getActiveRoomsSnapshot(): List<PublicYouTubeRoom> {
        return synchronized(roomsLock) { activeRealRooms.toList() }
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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

    /**
     * Check if current user is the application owner
     */
    fun isAppOwner(context: Context): Boolean {
        val u = UserManager.getCurrentUser(context)
        val name = (u?.username ?: CloudflareClient.getCurrentUsername(context)).trim()
        val email = (u?.email ?: "").trim()
        val role = (u?.role ?: "").trim()
        val uid = (u?.id ?: CloudflareClient.getCurrentUserId(context)).trim()
        return email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
               uid == "u_ahmed_1986" ||
               role == "مدير" ||
               role == "أدمن" ||
               name.equals("ahmed", ignoreCase = true) ||
               name.equals("ahmed1986y5", ignoreCase = true) ||
               name.equals("ahmed1986", ignoreCase = true)
    }

    /**
     * Update room's currently playing video in memory, local storage and backend
     */
    fun updateRoomVideo(context: Context, roomId: String, videoId: String, videoTitle: String) {
        val thumb = "https://img.youtube.com/vi/$videoId/hqdefault.jpg"

        // 1. In-memory thread-safe update
        synchronized(roomsLock) {
            val inMemIndex = activeRealRooms.indexOfFirst { it.roomId == roomId }
            if (inMemIndex >= 0) {
                val r = activeRealRooms[inMemIndex]
                val updated = r.copy(videoId = videoId, currentVideoTitle = videoTitle, thumbnailUrl = thumb)
                activeRealRooms[inMemIndex] = updated
                saveRoomLocally(context, updated)
            } else {
                // Check local storage
                val localList = loadRoomsLocally(context).toMutableList()
                val loc = localList.find { it.roomId == roomId }
                if (loc != null) {
                    val updated = loc.copy(videoId = videoId, currentVideoTitle = videoTitle, thumbnailUrl = thumb)
                    saveRoomLocally(context, updated)
                }
            }
        }

        // 2. Remote update on Cloudflare Worker (with fallback to default Worker URL)
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val fallbackUrl = CloudflareClient.getDefaultBaseUrl()
        val jsonBody = JSONObject().apply {
            put("roomId", roomId)
            put("videoId", videoId)
            put("videoTitle", videoTitle)
        }
        fun sendUpdate(targetBase: String, allowFallback: Boolean) {
            val request = Request.Builder()
                .url("$targetBase/api/youtube/rooms/update")
                .withAuthHeaders(context)
                .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && targetBase != fallbackUrl) {
                        sendUpdate(fallbackUrl, false)
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    val code = response.code
                    response.close()
                    if (allowFallback && targetBase != fallbackUrl && (code == 404 || code >= 500)) {
                        sendUpdate(fallbackUrl, false)
                    }
                }
            })
        }
        sendUpdate(baseUrl, baseUrl != fallbackUrl)
    }

    /**
     * Create a real room with an authentic 6-digit room code
     */
    fun createRealRoom(
        context: Context,
        title: String,
        privacyMode: RoomPrivacyMode,
        initialVideoId: String = "",
        initialVideoTitle: String = "بانتظار اختيار فيديو",
        onComplete: (Result<PublicYouTubeRoom>) -> Unit
    ) {
        val hostName = CloudflareClient.getCurrentUsername(context).ifBlank { "أحمد" }
        val hostId = CloudflareClient.getCurrentUserId(context)
        val cleanTitle = if (title.isBlank()) "غرفة $hostName" else title.trim()

        val codeNum = Random.nextInt(100000, 999999)
        val roomCode = "#YT-$codeNum"
        val roomId = "yt_room_$codeNum"

        val room = PublicYouTubeRoom(
            roomId = roomId,
            roomCode = roomCode,
            title = cleanTitle,
            hostName = hostName,
            hostId = hostId,
            hostAvatarBg = Color(0xFF2563EB),
            currentVideoTitle = initialVideoTitle,
            videoId = initialVideoId,
            thumbnailUrl = if (initialVideoId.isNotBlank()) "https://img.youtube.com/vi/$initialVideoId/hqdefault.jpg" else "",
            viewersCount = 1,
            isLive = true,
            durationText = "مباشر",
            privacyMode = privacyMode,
            createdAt = System.currentTimeMillis()
        )

        saveRoomLocally(context, room)
        mainHandler.post {
            try {
                synchronized(roomsLock) {
                    removeMatchingActiveRooms { it.roomId == room.roomId || it.roomCode == room.roomCode }
                    activeRealRooms.add(0, room)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Non-fatal activeRealRooms local add warning: ${t.message}")
            }
        }

        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finishOnce(target: PublicYouTubeRoom) {
            if (completed.compareAndSet(false, true)) {
                mainHandler.post { onComplete(Result.success(target)) }
            }
        }

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val fallbackUrl = CloudflareClient.getDefaultBaseUrl()
        val jsonBody = JSONObject().apply {
            put("roomId", room.roomId)
            put("roomCode", room.roomCode)
            put("title", room.title)
            put("hostName", room.hostName)
            put("hostId", hostId)
            put("videoId", room.videoId)
            put("videoTitle", room.currentVideoTitle)
            put("privacyMode", privacyMode.name)
        }

        fun sendCreate(targetBase: String, allowFallback: Boolean) {
            val request = Request.Builder()
                .url("$targetBase/api/youtube/rooms/create")
                .withAuthHeaders(context)
                .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            createRoomHttpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && targetBase != fallbackUrl) {
                        sendCreate(fallbackUrl, false)
                    } else {
                        finishOnce(room)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (allowFallback && targetBase != fallbackUrl && (resp.code == 404 || resp.code >= 500)) {
                            sendCreate(fallbackUrl, false)
                            return
                        }
                        try {
                            val body = resp.body?.string().orEmpty()
                            val obj = JSONObject(body)
                            if (obj.optBoolean("success", false)) {
                                val rObj = obj.optJSONObject("room")
                                if (rObj != null) {
                                    val resolvedVid = rObj.optString("videoId", room.videoId).ifBlank { room.videoId }
                                    val serverRoom = PublicYouTubeRoom(
                                        roomId = rObj.optString("roomId", room.roomId).ifBlank { room.roomId },
                                        roomCode = rObj.optString("roomCode", room.roomCode).ifBlank { room.roomCode },
                                        title = rObj.optString("title", room.title).ifBlank { room.title },
                                        hostName = rObj.optString("hostName", room.hostName).ifBlank { room.hostName },
                                        hostId = rObj.optString("hostId", room.hostId).ifBlank { room.hostId },
                                        hostAvatarBg = Color(0xFFDC2626),
                                        currentVideoTitle = rObj.optString("currentVideoTitle", room.currentVideoTitle),
                                        videoId = resolvedVid,
                                        thumbnailUrl = if (resolvedVid.isNotBlank()) "https://img.youtube.com/vi/$resolvedVid/hqdefault.jpg" else "",
                                        viewersCount = rObj.optInt("viewersCount", 1),
                                        isLive = true,
                                        durationText = "مباشر",
                                        privacyMode = privacyMode,
                                        createdAt = rObj.optLong("createdAt", System.currentTimeMillis())
                                    )
                                    synchronized(roomsLock) {
                                        val existingList = loadRoomsLocally(context).toMutableList()
                                        existingList.removeAll { it.roomId == room.roomId || it.roomCode == room.roomCode }
                                        saveRoomsListLocally(context, existingList)
                                        saveRoomLocally(context, serverRoom)
                                    }
                                    mainHandler.post {
                                        try {
                                            synchronized(roomsLock) {
                                                removeMatchingActiveRooms {
                                                    it.roomId == room.roomId ||
                                                        it.roomId == serverRoom.roomId ||
                                                        it.roomCode == room.roomCode ||
                                                        it.roomCode == serverRoom.roomCode
                                                }
                                                activeRealRooms.add(0, serverRoom)
                                            }
                                        } catch (t: Throwable) {
                                            Log.w(TAG, "Non-fatal activeRealRooms server update warning: ${t.message}")
                                        }
                                    }
                                    finishOnce(serverRoom)
                                    return
                                }
                            }
                        } catch (_: Exception) {}
                        finishOnce(room)
                    }
                }
            })
        }
        sendCreate(baseUrl, baseUrl != fallbackUrl)
    }

    /**
     * Fetch all REAL active rooms (App owner sees all; regular users see public + invited + friends rooms)
     */
    fun fetchRealPublicRooms(
        context: Context,
        onComplete: (List<PublicYouTubeRoom>) -> Unit
    ) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val isOwner = isAppOwner(context)
        val currentUid = CloudflareClient.getCurrentUserId(context)
        val currentUname = CloudflareClient.getCurrentUsername(context)
        val encodedUid = Uri.encode(currentUid)
        val endpoint = if (isOwner) "$baseUrl/api/youtube/rooms/all" else "$baseUrl/api/youtube/rooms/public?userId=$encodedUid"

        val request = Request.Builder()
            .url(endpoint)
            .withAuthHeaders(context)
            .get()
            .build()

        fun isVisibleLocalRoom(room: PublicYouTubeRoom): Boolean {
            if (isOwner) return true
            if (room.privacyMode == RoomPrivacyMode.PUBLIC) return true
            if (room.isInvited || room.isFriendRoom) return true
            val isMine = (currentUid.isNotBlank() && room.hostId.equals(currentUid, ignoreCase = true)) ||
                (currentUname.isNotBlank() && room.hostName.equals(currentUname, ignoreCase = true))
            return isMine
        }

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    val local = loadRoomsLocally(context).filter { isVisibleLocalRoom(it) }
                    onComplete(local)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val resultList = mutableListOf<PublicYouTubeRoom>()
                    try {
                        val body = resp.body?.string().orEmpty()
                        val obj = JSONObject(body)
                        if (obj.optBoolean("success", false)) {
                            val arr = obj.optJSONArray("rooms") ?: JSONArray()
                            for (i in 0 until arr.length()) {
                                val rObj = arr.getJSONObject(i)
                                val pMode = try {
                                    RoomPrivacyMode.valueOf(rObj.optString("privacyMode", "PUBLIC"))
                                } catch (_: Exception) {
                                    RoomPrivacyMode.PUBLIC
                                }
                                val vId = rObj.optString("videoId", "")
                                resultList.add(
                                    PublicYouTubeRoom(
                                        roomId = rObj.optString("roomId"),
                                        roomCode = rObj.optString("roomCode"),
                                        title = rObj.optString("title"),
                                        hostName = rObj.optString("hostName"),
                                        hostId = rObj.optString("hostId"),
                                        hostAvatarBg = Color(0xFF2563EB),
                                        currentVideoTitle = rObj.optString("currentVideoTitle"),
                                        videoId = vId,
                                        thumbnailUrl = if (vId.isNotBlank()) "https://img.youtube.com/vi/$vId/hqdefault.jpg" else "",
                                        viewersCount = rObj.optInt("viewersCount", 1),
                                        isLive = rObj.optBoolean("isLive", true),
                                        durationText = "مباشر",
                                        privacyMode = pMode,
                                        createdAt = rObj.optLong("createdAt", System.currentTimeMillis()),
                                        isInvited = rObj.optBoolean("isInvited", false),
                                        invitedByName = rObj.optString("invitedByName", ""),
                                        isFriendRoom = rObj.optBoolean("isFriendRoom", false)
                                    )
                                )
                            }
                        }
                    } catch (_: Exception) {}

                    // Clean up local cache if authoritative server succeeded with empty or updated list:
                    // Keep only local rooms visible to user that aren't stale deleted rooms if network returned cleanly
                    val local = loadRoomsLocally(context).filter { isVisibleLocalRoom(it) }
                    for (loc in local) {
                        val existingIdx = resultList.indexOfFirst { it.roomId == loc.roomId || it.roomCode == loc.roomCode }
                        if (existingIdx < 0 && !resp.isSuccessful) {
                            resultList.add(loc)
                        }
                    }

                    val finalRooms = if (isOwner) resultList else resultList.filter { isVisibleLocalRoom(it) }

                    // Save verified authoritative rooms from server locally
                    if (resp.isSuccessful) {
                        saveRoomsListLocally(context, finalRooms)
                    } else {
                        finalRooms.forEach { saveRoomLocally(context, it) }
                    }

                    mainHandler.post {
                        synchronized(roomsLock) {
                            activeRealRooms.clear()
                            activeRealRooms.addAll(finalRooms)
                        }
                        onComplete(finalRooms)
                    }
                }
            }
        })
    }

    /**
     * Fetch latest authoritative room details by roomId
     */
    fun getRoomLatest(
        context: Context,
        roomId: String,
        onComplete: (PublicYouTubeRoom?) -> Unit
    ) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val fallbackUrl = CloudflareClient.getDefaultBaseUrl()
        val encId = Uri.encode(roomId.trim())
        fun fetchLatest(targetBase: String, allowFallback: Boolean) {
            val request = Request.Builder()
                .url("$targetBase/api/youtube/rooms/get?id=$encId")
                .withAuthHeaders(context)
                .get()
                .build()

            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && targetBase != fallbackUrl) {
                        fetchLatest(fallbackUrl, false)
                    } else {
                        mainHandler.post {
                            val loc = loadRoomsLocally(context).find { it.roomId == roomId }
                            onComplete(loc)
                        }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (allowFallback && targetBase != fallbackUrl && (resp.code == 404 || resp.code >= 500)) {
                            fetchLatest(fallbackUrl, false)
                            return
                        }
                        val statusCode = resp.code
                        try {
                            val body = resp.body?.string().orEmpty()
                            val obj = JSONObject(body)
                            if (obj.optBoolean("success", false)) {
                                val rObj = obj.optJSONObject("room")
                                if (rObj != null) {
                                    val pMode = try {
                                        RoomPrivacyMode.valueOf(rObj.optString("privacyMode", "PUBLIC"))
                                    } catch (_: Exception) {
                                        RoomPrivacyMode.PUBLIC
                                    }
                                    val vId = rObj.optString("videoId", "")
                                    val room = PublicYouTubeRoom(
                                        roomId = rObj.optString("roomId"),
                                        roomCode = rObj.optString("roomCode"),
                                        title = rObj.optString("title"),
                                        hostName = rObj.optString("hostName"),
                                        hostId = rObj.optString("hostId"),
                                        hostAvatarBg = Color(0xFF2563EB),
                                        currentVideoTitle = rObj.optString("currentVideoTitle"),
                                        videoId = vId,
                                        thumbnailUrl = if (vId.isNotEmpty()) "https://img.youtube.com/vi/$vId/hqdefault.jpg" else rObj.optString("thumbnailUrl"),
                                        viewersCount = rObj.optInt("viewersCount", 1),
                                        isLive = rObj.optBoolean("isLive", true),
                                        durationText = "مباشر",
                                        privacyMode = pMode,
                                        createdAt = rObj.optLong("createdAt", System.currentTimeMillis())
                                    )
                                    saveRoomLocally(context, room)
                                    mainHandler.post { onComplete(room) }
                                    return
                                }
                            }
                        } catch (_: Exception) {}
                        if (statusCode == 403 || statusCode == 404) {
                            activeRealRooms.removeAll { it.roomId == roomId }
                            saveRoomsListLocally(context, loadRoomsLocally(context).filter { it.roomId != roomId })
                            mainHandler.post { onComplete(null) }
                            return
                        }
                        mainHandler.post {
                            val loc = loadRoomsLocally(context).find { it.roomId == roomId }
                            onComplete(loc)
                        }
                    }
                }
            })
        }
        fetchLatest(baseUrl, baseUrl != fallbackUrl)
    }

    /**
     * Join Room by Code with STRICT validation (App Owner can force enter).
     */
    fun joinRealRoomByCode(
        context: Context,
        inputCode: String,
        forceOwnerBypass: Boolean = false,
        onComplete: (Result<PublicYouTubeRoom>) -> Unit
    ) {
        val digitsOnly = inputCode.replace(Regex("[^0-9]"), "")
        if (digitsOnly.length < 5 && !forceOwnerBypass) {
            onComplete(Result.failure(IllegalArgumentException("رمز الغرفة غير صحيح أو ناقص. يجب أن يتكون من 6 أرقام.")))
            return
        }

        // Query Cloudflare backend directly so deleted/ended rooms cannot be re-entered from stale local cache
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val fallbackUrl = CloudflareClient.getDefaultBaseUrl()
        val encCode = Uri.encode(digitsOnly)
        fun queryCode(targetBase: String, allowFallback: Boolean) {
            val request = Request.Builder()
                .url("$targetBase/api/youtube/rooms/get?code=$encCode")
                .withAuthHeaders(context)
                .get()
                .build()

            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && targetBase != fallbackUrl) {
                        queryCode(fallbackUrl, false)
                    } else {
                        mainHandler.post {
                            onComplete(Result.failure(IllegalArgumentException("تعذر الاتصال بالخادم للتحقق من رمز الغرفة.")))
                        }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (allowFallback && targetBase != fallbackUrl && (resp.code == 404 || resp.code >= 500)) {
                            queryCode(fallbackUrl, false)
                            return
                        }
                        try {
                            val body = resp.body?.string().orEmpty()
                            val obj = JSONObject(body)
                            if (obj.optBoolean("success", false)) {
                                val rObj = obj.optJSONObject("room")
                                if (rObj != null) {
                                    val pMode = try {
                                        RoomPrivacyMode.valueOf(rObj.optString("privacyMode", "PUBLIC"))
                                    } catch (_: Exception) {
                                        RoomPrivacyMode.PUBLIC
                                    }
                                    val vId = rObj.optString("videoId", "")
                                    val room = PublicYouTubeRoom(
                                        roomId = rObj.optString("roomId"),
                                        roomCode = rObj.optString("roomCode"),
                                        title = rObj.optString("title"),
                                        hostName = rObj.optString("hostName"),
                                        hostId = rObj.optString("hostId"),
                                        hostAvatarBg = Color(0xFF2563EB),
                                        currentVideoTitle = rObj.optString("currentVideoTitle"),
                                        videoId = vId,
                                        thumbnailUrl = if (vId.isNotBlank()) "https://img.youtube.com/vi/$vId/hqdefault.jpg" else "",
                                        viewersCount = rObj.optInt("viewersCount", 1),
                                        isLive = rObj.optBoolean("isLive", true),
                                        durationText = "مباشر",
                                        privacyMode = pMode,
                                        createdAt = rObj.optLong("createdAt", System.currentTimeMillis())
                                    )
                                    saveRoomLocally(context, room)
                                    mainHandler.post { onComplete(Result.success(room)) }
                                    return
                                }
                            }
                        } catch (_: Exception) {}
                        mainHandler.post {
                            onComplete(Result.failure(IllegalArgumentException("رمز الغرفة غير صحيح أو الغرفة غير موجودة")))
                        }
                    }
                }
            })
        }
        queryCode(baseUrl, baseUrl != fallbackUrl)
    }

    private fun saveRoomsListLocally(context: Context, list: List<PublicYouTubeRoom>) {
        synchronized(roomsLock) {
            try {
                val arr = JSONArray()
                list.take(30).forEach { r ->
                    val o = JSONObject().apply {
                        put("roomId", r.roomId)
                        put("roomCode", r.roomCode)
                        put("title", r.title)
                        put("hostName", r.hostName)
                        put("hostId", r.hostId)
                        put("currentVideoTitle", r.currentVideoTitle)
                        put("videoId", r.videoId)
                        put("thumbnailUrl", r.thumbnailUrl)
                        put("viewersCount", r.viewersCount)
                        put("privacyMode", r.privacyMode.name)
                        put("createdAt", r.createdAt)
                        put("isInvited", r.isInvited)
                        put("invitedByName", r.invitedByName)
                        put("isFriendRoom", r.isFriendRoom)
                    }
                    arr.put(o)
                }
                getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
            } catch (_: Exception) {}
        }
    }

    private fun saveRoomLocally(context: Context, room: PublicYouTubeRoom) {
        synchronized(roomsLock) {
            try {
                val list = loadRoomsLocally(context).toMutableList()
                list.removeAll { it.roomId == room.roomId || it.roomCode == room.roomCode }
                list.add(0, room)
                saveRoomsListLocally(context, list)
            } catch (_: Exception) {}
        }
    }

    fun loadRoomsLocally(context: Context): List<PublicYouTubeRoom> {
        return synchronized(roomsLock) {
            val result = mutableListOf<PublicYouTubeRoom>()
            try {
                val raw = getPrefs(context).getString(KEY_LOCAL_ROOMS, null) ?: return@synchronized emptyList()
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pMode = try {
                        RoomPrivacyMode.valueOf(o.optString("privacyMode", "PUBLIC"))
                    } catch (_: Exception) {
                        RoomPrivacyMode.PUBLIC
                    }
                    result.add(
                        PublicYouTubeRoom(
                            roomId = o.optString("roomId"),
                            roomCode = o.optString("roomCode"),
                            title = o.optString("title"),
                            hostName = o.optString("hostName"),
                            hostId = o.optString("hostId"),
                            hostAvatarBg = Color(0xFF2563EB),
                            currentVideoTitle = o.optString("currentVideoTitle"),
                            videoId = o.optString("videoId"),
                            thumbnailUrl = o.optString("thumbnailUrl"),
                            viewersCount = o.optInt("viewersCount", 1),
                            isLive = true,
                            durationText = "مباشر",
                            privacyMode = pMode,
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                            isInvited = o.optBoolean("isInvited", false),
                            invitedByName = o.optString("invitedByName", ""),
                            isFriendRoom = o.optBoolean("isFriendRoom", false)
                        )
                    )
                }
            } catch (_: Exception) {}
            result
        }
    }

    // ====================================================
    // VISITED ROOMS HISTORY (Per-Account Storage)
    // ====================================================
    private fun visitedRoomsKey(context: Context): String {
        val uid = CloudflareClient.getCurrentUserId(context).ifBlank { "default_user" }
        return "visited_rooms_$uid"
    }

    fun recordVisitedRoom(
        context: Context,
        roomId: String,
        roomCode: String,
        title: String,
        hostName: String = "",
        hostId: String = "",
        videoId: String = "",
        currentVideoTitle: String = "",
        privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC
    ) {
        if (roomId.isBlank() || roomId == "yt_room_default") return
        synchronized(roomsLock) {
            try {
                val list = getVisitedRooms(context).toMutableList()
                list.removeAll { it.roomId == roomId }
                val thumb = if (videoId.isNotBlank()) "https://img.youtube.com/vi/$videoId/hqdefault.jpg" else ""
                list.add(
                    0,
                    VisitedYouTubeRoom(
                        roomId = roomId,
                        roomCode = roomCode,
                        title = title.ifBlank { "غرفة يوتيوب" },
                        hostName = hostName.ifBlank { "مضيف" },
                        hostId = hostId,
                        currentVideoTitle = currentVideoTitle,
                        videoId = videoId,
                        thumbnailUrl = thumb,
                        privacyMode = privacyMode,
                        visitedAt = System.currentTimeMillis()
                    )
                )
                saveVisitedRooms(context, list.take(40))
            } catch (_: Exception) {}
        }
    }

    fun recordVisitedRoom(context: Context, room: PublicYouTubeRoom) {
        recordVisitedRoom(
            context = context,
            roomId = room.roomId,
            roomCode = room.roomCode,
            title = room.title,
            hostName = room.hostName,
            hostId = room.hostId,
            videoId = room.videoId,
            currentVideoTitle = room.currentVideoTitle,
            privacyMode = room.privacyMode
        )
    }

    private fun saveVisitedRooms(context: Context, list: List<VisitedYouTubeRoom>) {
        val arr = JSONArray()
        list.forEach { v ->
            arr.put(
                JSONObject().apply {
                    put("roomId", v.roomId)
                    put("roomCode", v.roomCode)
                    put("title", v.title)
                    put("hostName", v.hostName)
                    put("hostId", v.hostId)
                    put("currentVideoTitle", v.currentVideoTitle)
                    put("videoId", v.videoId)
                    put("thumbnailUrl", v.thumbnailUrl)
                    put("privacyMode", v.privacyMode.name)
                    put("visitedAt", v.visitedAt)
                }
            )
        }
        getPrefs(context).edit().putString(visitedRoomsKey(context), arr.toString()).apply()
    }

    fun getVisitedRooms(context: Context): List<VisitedYouTubeRoom> {
        return synchronized(roomsLock) {
            val result = mutableListOf<VisitedYouTubeRoom>()
            try {
                val raw = getPrefs(context).getString(visitedRoomsKey(context), null) ?: return@synchronized emptyList()
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pMode = try {
                        RoomPrivacyMode.valueOf(o.optString("privacyMode", "PUBLIC"))
                    } catch (_: Exception) {
                        RoomPrivacyMode.PUBLIC
                    }
                    result.add(
                        VisitedYouTubeRoom(
                            roomId = o.optString("roomId"),
                            roomCode = o.optString("roomCode"),
                            title = o.optString("title"),
                            hostName = o.optString("hostName"),
                            hostId = o.optString("hostId"),
                            currentVideoTitle = o.optString("currentVideoTitle"),
                            videoId = o.optString("videoId"),
                            thumbnailUrl = o.optString("thumbnailUrl"),
                            privacyMode = pMode,
                            visitedAt = o.optLong("visitedAt", System.currentTimeMillis())
                        )
                    )
                }
            } catch (_: Exception) {}
            result
        }
    }

    fun removeVisitedRoom(context: Context, roomId: String) {
        synchronized(roomsLock) {
            try {
                val updated = getVisitedRooms(context).filterNot { it.roomId == roomId }
                saveVisitedRooms(context, updated)
            } catch (_: Exception) {}
        }
    }

    // ====================================================
    // ROOM INVITATIONS (Send, Fetch Pending, Respond)
    // ====================================================
    fun inviteFriendToRoom(
        context: Context,
        roomId: String,
        roomTitle: String,
        roomCode: String,
        privacyMode: RoomPrivacyMode,
        friendId: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val inviterName = CloudflareClient.getCurrentUsername(context).ifBlank { "صديق" }
        val inferredType = when {
            roomId.startsWith("mov_", ignoreCase = true) || roomCode.startsWith("#MOV", ignoreCase = true) -> "movies"
            roomId.startsWith("tv_", ignoreCase = true) || roomCode.startsWith("#TV", ignoreCase = true) -> "tv"
            roomId.startsWith("m3u_", ignoreCase = true) || roomCode.startsWith("#M3U", ignoreCase = true) -> "m3u"
            else -> "youtube"
        }
        val jsonBody = JSONObject().apply {
            put("roomId", roomId)
            put("roomType", inferredType)
            put("roomTitle", roomTitle)
            put("roomCode", roomCode)
            put("privacyMode", privacyMode.name)
            put("inviteeId", friendId)
            put("inviterName", inviterName)
        }
        val request = Request.Builder()
            .url("$baseUrl/api/youtube/rooms/invite")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(false, "تعذر إرسال الدعوة حالياً") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val ok = resp.isSuccessful
                    mainHandler.post {
                        if (ok) {
                            onComplete(true, "تم إرسال الدعوة بنجاح")
                        } else {
                            onComplete(false, "تعذر إرسال الدعوة")
                        }
                    }
                }
            }
        })
    }

    fun fetchPendingRoomInvites(
        context: Context,
        onComplete: (List<RoomInviteItem>) -> Unit
    ) {
        val uid = CloudflareClient.getCurrentUserId(context)
        if (uid.isBlank() || uid == "user_me") {
            mainHandler.post { onComplete(emptyList()) }
            return
        }
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val request = Request.Builder()
            .url("$baseUrl/api/youtube/rooms/invites")
            .withAuthHeaders(context)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(emptyList()) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val list = mutableListOf<RoomInviteItem>()
                    try {
                        val body = resp.body?.string().orEmpty()
                        val obj = JSONObject(body)
                        if (obj.optBoolean("success", false)) {
                            val arr = obj.optJSONArray("invites") ?: JSONArray()
                            for (i in 0 until arr.length()) {
                                val item = arr.getJSONObject(i)
                                val pMode = try {
                                    RoomPrivacyMode.valueOf(item.optString("privacyMode", "PUBLIC"))
                                } catch (_: Exception) {
                                    RoomPrivacyMode.PUBLIC
                                }
                                val rId = item.optString("roomId")
                                val rCode = item.optString("roomCode")
                                val rType = item.optString("roomType", "").trim().lowercase().ifBlank {
                                    when {
                                        rId.startsWith("mov_", ignoreCase = true) || rCode.startsWith("#MOV", ignoreCase = true) -> "movies"
                                        rId.startsWith("tv_", ignoreCase = true) || rCode.startsWith("#TV", ignoreCase = true) -> "tv"
                                        rId.startsWith("m3u_", ignoreCase = true) || rCode.startsWith("#M3U", ignoreCase = true) -> "m3u"
                                        else -> "youtube"
                                    }
                                }
                                list.add(
                                    RoomInviteItem(
                                        id = item.optString("id"),
                                        roomId = rId,
                                        roomType = rType,
                                        roomCode = rCode,
                                        roomTitle = item.optString("roomTitle", "غرفة مشاهدة"),
                                        inviterId = item.optString("inviterId"),
                                        inviterName = item.optString("inviterName", "صديق"),
                                        inviteeId = item.optString("inviteeId"),
                                        privacyMode = pMode,
                                        status = item.optString("status", "pending"),
                                        createdAt = item.optLong("createdAt", System.currentTimeMillis())
                                    )
                                )
                            }
                        }
                    } catch (_: Exception) {}
                    mainHandler.post {
                        if (resp.isSuccessful) {
                            pendingInvitesState.clear()
                            pendingInvitesState.addAll(list)
                        }
                        onComplete(list)
                    }
                }
            }
        })
    }

    fun respondToRoomInvite(
        context: Context,
        inviteId: String,
        action: String,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        mainHandler.post {
            pendingInvitesState.removeAll { it.id == inviteId }
        }
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply {
            put("inviteId", inviteId)
            put("action", action)
        }
        val request = Request.Builder()
            .url("$baseUrl/api/youtube/rooms/invites/respond")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete?.invoke(false) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    mainHandler.post { onComplete?.invoke(resp.isSuccessful) }
                }
            }
        })
    }

    /**
     * Delete room locally and terminate on backend (Host or Admin / App Owner)
     */
    fun deleteRoomAsHostOrOwner(
        context: Context,
        roomId: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        try {
            synchronized(roomsLock) {
                removeMatchingActiveRooms { it.roomId == roomId }
                val list = loadRoomsLocally(context).toMutableList()
                list.removeAll { it.roomId == roomId }
                saveRoomsListLocally(context, list)
            }
            removeVisitedRoom(context, roomId)

            val baseUrl = CloudflareClient.getBaseUrl(context)
            val jsonBody = JSONObject().apply {
                put("roomId", roomId)
            }
            val request = Request.Builder()
                .url("$baseUrl/api/youtube/rooms/delete")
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
                                onComplete(false, "فشل حذف الغرفة (${resp.code})")
                            }
                        }
                    }
                }
            })
        } catch (_: Exception) {
            mainHandler.post { onComplete(false, "حدث خطأ غير متوقع") }
        }
    }

    /**
     * Delete room locally and inform backend
     */
    fun deleteRoomLocally(context: Context, roomId: String) {
        deleteRoomAsHostOrOwner(context, roomId) { _, _ -> }
    }
}

// ----------------------------------------------------
// ADVANCED REAL-TIME WEBSOCKET SYNC CLIENT
// ----------------------------------------------------
class YouTubeSyncWebSocket(
    private val context: Context,
    private val roomId: String,
    private val isStealthMode: Boolean = false,
    private val onVideoChangeReceived: (videoId: String, videoTitle: String) -> Unit,
    private val onPlaybackStateReceived: (isPlaying: Boolean, positionSec: Float) -> Unit,
    private val onChatMessageReceived: (YouTubeChatMessage) -> Unit,
    private val onStateRequested: ((client: YouTubeSyncWebSocket) -> Unit)? = null,
    private val onVideoChangeRequested: ((requesterId: String, requesterName: String, videoId: String, videoTitle: String) -> Unit)? = null,
    private val onVideoChangeRequestRejected: (() -> Unit)? = null,
    private val onMemberActionReceived: ((targetUserId: String, actionType: String) -> Unit)? = null,
    private val onVoiceStateReceived: ((userId: String, username: String, isTalking: Boolean) -> Unit)? = null,
    private val onCameraStateReceived: ((userId: String, username: String, isCameraActive: Boolean, isFront: Boolean) -> Unit)? = null,
    private val onPresenceReceived: ((userId: String, username: String, status: String) -> Unit)? = null,
    private val onMemberHelloReceived: ((userId: String, username: String, role: String, hasCameraActive: Boolean, isFrontCamera: Boolean, isTalking: Boolean, avatarUrl: String) -> Unit)? = null,
    private val onConnectionStateChanged: ((isConnected: Boolean) -> Unit)? = null,
    private val onVoiceLevelReceived: ((userId: String, isTalking: Boolean, voiceLevel: Float) -> Unit)? = null,
    private val onCameraLayoutReceived: ((layoutMode: String, boxSize: String, boxShape: String) -> Unit)? = null,
    private val onRoomClosed: (() -> Unit)? = null,
    private val onRoomPrivacyReceived: ((userId: String, preventRoomScreenshot: Boolean) -> Unit)? = null,
    private val onVideoAudioShareStateReceived: ((isShared: Boolean, senderId: String) -> Unit)? = null,
    private val onVideoChangeDetailed: ((videoId: String, videoTitle: String, senderId: String, explicitControl: Boolean) -> Unit)? = null,
    private val onPlaybackStateDetailed: ((isPlaying: Boolean, positionSec: Float, senderId: String, explicitControl: Boolean) -> Unit)? = null,
    private val onStateRequestedDetailed: ((client: YouTubeSyncWebSocket, requesterId: String) -> Unit)? = null,
    private val onVideoChangeWithState: ((videoId: String, videoTitle: String, senderId: String, explicitControl: Boolean, isPlaying: Boolean?, positionSec: Float?) -> Unit)? = null,
    private val isHostControllerProvider: (() -> Boolean)? = null,
    private val onMasterSyncReceived: ((
        videoId: String,
        videoTitle: String,
        senderId: String,
        explicitControl: Boolean,
        isPlaying: Boolean?,
        positionSec: Float?,
        masterPositionSec: Float?,
        lastUpdatedServerMs: Long?,
        serverTimeMs: Long?,
        playbackRate: Float?
    ) -> Unit)? = null
) {
    private var webSocket: WebSocket? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clientToken: String = UUID.randomUUID().toString()
    private val outgoingQueue = ConcurrentLinkedQueue<String>()
    private var isManuallyClosed: Boolean = false
    private var isSocketOpen: Boolean = false
    private var reconnectAttempt: Int = 0
    @Volatile private var connectedAsHost: Boolean? = null
    private val client = YouTubeRoomManager.sharedSyncHttpClient

    fun connect() {
        isManuallyClosed = false
        reconnectAttempt = 0
        openSocket()
    }

    fun ensureRoleConnection(isHostController: Boolean) {
        if (isManuallyClosed) return
        val expected = !isStealthMode && isHostController
        val prev = connectedAsHost
        if (prev != null && prev != expected) {
            try {
                webSocket?.close(1000, "Role Sync")
                webSocket = null
            } catch (_: Exception) {}
            isSocketOpen = false
            openSocket()
        }
    }

    private fun openSocket() {
        if (isManuallyClosed) return
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val wsBase = baseUrl.replace("https://", "wss://").replace("http://", "ws://")
        val rawUid = CloudflareClient.getCurrentUserId(context)
        val userId = if (isStealthMode) "stealth_${System.currentTimeMillis()}" else rawUid
        val username = if (isStealthMode) "مجهول" else CloudflareClient.getCurrentUsername(context)
        val cleanRoomId = roomId.ifBlank { "global_yt_lobby" }
        val isHostNow = !isStealthMode && (isHostControllerProvider?.invoke() ?: false)
        connectedAsHost = isHostNow

        val wsUrl = "$wsBase/ws/${Uri.encode(cleanRoomId)}?userId=${Uri.encode(userId)}&username=${Uri.encode(username)}&stealth=$isStealthMode&isHost=$isHostNow"

        val request = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (this@YouTubeSyncWebSocket.webSocket !== webSocket) return
                isSocketOpen = true
                reconnectAttempt = 0
                Log.i("YTSync", "Connected to watch-party room: $cleanRoomId (Stealth: $isStealthMode)")
                mainHandler.post { onConnectionStateChanged?.invoke(true) }

                while (true) {
                    val queued = outgoingQueue.poll() ?: break
                    webSocket.send(queued)
                }

                requestCurrentState(allowStealth = true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (this@YouTubeSyncWebSocket.webSocket !== webSocket) return
                try {
                    val obj = JSONObject(text)
                    val incomingToken = obj.optString("clientToken", "")
                    if (incomingToken.isNotEmpty() && incomingToken == clientToken) return

                    val senderId = obj.optString("senderId", "")
                    val myId = CloudflareClient.getCurrentUserId(context)
                    if (incomingToken.isEmpty() && senderId != "server" && senderId == myId && myId.isNotBlank() && myId != "user_me") {
                        return
                    }

                    when (obj.optString("type")) {
                        "presence" -> {
                            val uId = obj.optString("userId", "")
                            val uName = obj.optString("username", "")
                            val status = obj.optString("status", "online")
                            if (uId.isNotEmpty() && uId != myId && !uId.startsWith("stealth_")) {
                                mainHandler.post { onPresenceReceived?.invoke(uId, uName, status) }
                            }
                        }
                        "yt_member_hello" -> {
                            val uId = obj.optString("userId", senderId)
                            val uName = obj.optString("username", obj.optString("senderName", "مشاهد"))
                            val role = obj.optString("role", "مشاهد")
                            val hasCam = obj.optBoolean("hasCameraActive", false)
                            val isFront = obj.optBoolean("isFrontCamera", true)
                            val isTalking = obj.optBoolean("isTalking", false)
                            val vLevel = obj.optDouble("voiceLevel", if (isTalking) 0.8 else 0.15).toFloat()
                            val avatarUrl = obj.optString("avatarUrl", "")
                            val preventShot = obj.optBoolean("preventRoomScreenshot", false)
                            if (uId.isNotEmpty() && uId != myId && !uId.startsWith("stealth_")) {
                                mainHandler.post {
                                    onMemberHelloReceived?.invoke(uId, uName, role, hasCam, isFront, isTalking, avatarUrl)
                                    onVoiceLevelReceived?.invoke(uId, isTalking, vLevel)
                                    onRoomPrivacyReceived?.invoke(uId, preventShot)
                                }
                            }
                        }
                        "yt_video_change" -> {
                            val targetUserId = obj.optString("targetUserId", "").trim()
                            if (targetUserId.isNotEmpty() &&
                                myId.isNotBlank() &&
                                myId != "user_me" &&
                                !targetUserId.equals(myId, ignoreCase = true) &&
                                !(isStealthMode && targetUserId.startsWith("stealth_"))
                            ) {
                                return
                            }
                            val vId = obj.optString("videoId")
                            val vTitle = obj.optString("videoTitle")
                            val hasPos = obj.has("positionSec")
                            val hasPlaying = obj.has("isPlaying")
                            val pos = obj.optDouble("positionSec", 0.0).toFloat()
                            val playing = obj.optBoolean("isPlaying", true)
                            val explicit = obj.optBoolean("explicitControl", false)
                            val masterPos = if (obj.has("masterPosition")) obj.optDouble("masterPosition", pos.toDouble()).toFloat() else (if (hasPos) pos else null)
                            val lastUpdatedServerMs = if (obj.has("lastUpdatedServerTime")) obj.optLong("lastUpdatedServerTime", 0L).takeIf { it > 0L } else null
                            val serverTimeMs = if (obj.has("serverTime")) obj.optLong("serverTime", 0L).takeIf { it > 0L } else null
                            val playbackRate = if (obj.has("playbackRate")) obj.optDouble("playbackRate", if (playing) 1.0 else 0.0).toFloat() else null
                            if (vId.isNotEmpty()) {
                                mainHandler.post {
                                    if (onMasterSyncReceived != null) {
                                        onMasterSyncReceived.invoke(
                                            vId,
                                            vTitle,
                                            senderId,
                                            explicit,
                                            if (hasPlaying) playing else null,
                                            if (hasPos) pos else null,
                                            masterPos,
                                            lastUpdatedServerMs,
                                            serverTimeMs,
                                            playbackRate
                                        )
                                    } else if (onVideoChangeWithState != null) {
                                        onVideoChangeWithState.invoke(
                                            vId,
                                            vTitle,
                                            senderId,
                                            explicit,
                                            if (hasPlaying) playing else null,
                                            if (hasPos) pos else null
                                        )
                                    } else {
                                        if (onVideoChangeDetailed != null) {
                                            onVideoChangeDetailed.invoke(vId, vTitle, senderId, explicit)
                                        } else {
                                            onVideoChangeReceived(vId, vTitle)
                                        }
                                        if (hasPos || hasPlaying) {
                                            if (onPlaybackStateDetailed != null) {
                                                onPlaybackStateDetailed.invoke(playing, pos, senderId, explicit)
                                            } else {
                                                onPlaybackStateReceived(playing, pos)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        "yt_playback_state" -> {
                            val targetUserId = obj.optString("targetUserId", "").trim()
                            if (targetUserId.isNotEmpty() &&
                                myId.isNotBlank() &&
                                myId != "user_me" &&
                                !targetUserId.equals(myId, ignoreCase = true) &&
                                !(isStealthMode && targetUserId.startsWith("stealth_"))
                            ) {
                                return
                            }
                            val vId = obj.optString("videoId", "")
                            val vTitle = obj.optString("videoTitle", "")
                            val isPlaying = obj.optBoolean("isPlaying", true)
                            val pos = obj.optDouble("positionSec", 0.0).toFloat()
                            val explicit = obj.optBoolean("explicitControl", false)
                            val masterPos = if (obj.has("masterPosition")) obj.optDouble("masterPosition", pos.toDouble()).toFloat() else pos
                            val lastUpdatedServerMs = if (obj.has("lastUpdatedServerTime")) obj.optLong("lastUpdatedServerTime", 0L).takeIf { it > 0L } else null
                            val serverTimeMs = if (obj.has("serverTime")) obj.optLong("serverTime", 0L).takeIf { it > 0L } else null
                            val playbackRate = if (obj.has("playbackRate")) obj.optDouble("playbackRate", if (isPlaying) 1.0 else 0.0).toFloat() else null
                            mainHandler.post {
                                if (onMasterSyncReceived != null) {
                                    onMasterSyncReceived.invoke(
                                        vId,
                                        vTitle,
                                        senderId,
                                        explicit,
                                        isPlaying,
                                        pos,
                                        masterPos,
                                        lastUpdatedServerMs,
                                        serverTimeMs,
                                        playbackRate
                                    )
                                    return@post
                                }
                                if (vId.isNotEmpty()) {
                                    if (onVideoChangeWithState != null) {
                                        onVideoChangeWithState.invoke(vId, vTitle, senderId, explicit, isPlaying, pos)
                                        return@post
                                    }
                                    if (onVideoChangeDetailed != null) {
                                        onVideoChangeDetailed.invoke(vId, vTitle, senderId, explicit)
                                    } else {
                                        onVideoChangeReceived(vId, vTitle)
                                    }
                                }
                                if (onPlaybackStateDetailed != null) {
                                    onPlaybackStateDetailed.invoke(isPlaying, pos, senderId, explicit)
                                } else {
                                    onPlaybackStateReceived(isPlaying, pos)
                                }
                            }
                        }
                        "yt_chat_message" -> {
                            val msgText = obj.optString("text", "")
                            val sName = obj.optString("senderName", "مشاهد")
                            val time = obj.optString("time", "الآن")
                            val msg = YouTubeChatMessage(
                                id = obj.optString("id", "${System.currentTimeMillis()}"),
                                sender = sName,
                                text = msgText,
                                time = time,
                                isMe = false,
                                avatarColor = Color(0xFF2563EB)
                            )
                            mainHandler.post { onChatMessageReceived(msg) }
                        }
                        "yt_request_state" -> {
                            if (isStealthMode) return
                            val reqId = obj.optString("requesterId", senderId)
                            val reqName = obj.optString("requesterName", obj.optString("senderName", "مشاهد"))
                            mainHandler.post {
                                if (reqId.isNotEmpty() && reqId != myId && !reqId.startsWith("stealth_")) {
                                    onPresenceReceived?.invoke(reqId, reqName, "online")
                                }
                                if (onStateRequestedDetailed != null) {
                                    onStateRequestedDetailed.invoke(this@YouTubeSyncWebSocket, reqId)
                                } else {
                                    onStateRequested?.invoke(this@YouTubeSyncWebSocket)
                                }
                            }
                        }
                        "yt_video_request" -> {
                            val reqId = obj.optString("requesterId")
                            val reqName = obj.optString("requesterName")
                            val reqVideoId = obj.optString("videoId")
                            val reqVideoTitle = obj.optString("videoTitle")
                            mainHandler.post {
                                onVideoChangeRequested?.invoke(reqId, reqName, reqVideoId, reqVideoTitle)
                            }
                        }
                        "yt_video_reject" -> {
                            val targetId = obj.optString("targetUserId")
                            if (targetId == myId) {
                                mainHandler.post { onVideoChangeRequestRejected?.invoke() }
                            }
                        }
                        "yt_member_action" -> {
                            val targetId = obj.optString("targetUserId")
                            val actionType = obj.optString("actionType")
                            mainHandler.post { onMemberActionReceived?.invoke(targetId, actionType) }
                        }
                        "yt_voice_state" -> {
                            val uId = obj.optString("userId")
                            if (uId.startsWith("stealth_")) return
                            val uName = obj.optString("username")
                            val isTalking = obj.optBoolean("isTalking", false)
                            val vLevel = obj.optDouble("voiceLevel", if (isTalking) 0.85 else 0.15).toFloat()
                            mainHandler.post {
                                onVoiceStateReceived?.invoke(uId, uName, isTalking)
                                if (uId.isNotEmpty()) {
                                    onVoiceLevelReceived?.invoke(uId, isTalking, vLevel)
                                }
                            }
                        }
                        "yt_camera_state" -> {
                            val uId = obj.optString("userId")
                            if (uId.startsWith("stealth_")) return
                            val uName = obj.optString("username")
                            val isCam = obj.optBoolean("isCameraActive", false)
                            val isFront = obj.optBoolean("isFront", true)
                            mainHandler.post { onCameraStateReceived?.invoke(uId, uName, isCam, isFront) }
                        }
                        "yt_camera_layout" -> {
                            val layoutMode = obj.optString("layoutMode", "")
                            val boxSize = obj.optString("boxSize", "")
                            val boxShape = obj.optString("boxShape", "")
                            if (layoutMode.isNotEmpty() || boxSize.isNotEmpty() || boxShape.isNotEmpty()) {
                                mainHandler.post { onCameraLayoutReceived?.invoke(layoutMode, boxSize, boxShape) }
                            }
                        }
                        "yt_room_privacy" -> {
                            val uId = obj.optString("userId", senderId)
                            val preventShot = obj.optBoolean("preventRoomScreenshot", false)
                            if (uId.isNotEmpty() && uId != myId && !uId.startsWith("stealth_")) {
                                mainHandler.post { onRoomPrivacyReceived?.invoke(uId, preventShot) }
                            }
                        }
                        "yt_video_audio_state" -> {
                            val uId = obj.optString("userId", senderId)
                            val isShared = obj.optBoolean("isShared", false)
                            if (uId != myId) {
                                mainHandler.post { onVideoAudioShareStateReceived?.invoke(isShared, uId) }
                            }
                        }
                        "yt_room_closed" -> {
                            mainHandler.post { onRoomClosed?.invoke() }
                        }
                    }
                } catch (e: Exception) {
                    Log.w("YTSync", "Failed parsing sync event: ${e.message}")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (this@YouTubeSyncWebSocket.webSocket !== webSocket) return
                isSocketOpen = false
                mainHandler.post { onConnectionStateChanged?.invoke(false) }
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (this@YouTubeSyncWebSocket.webSocket !== webSocket) return
                isSocketOpen = false
                Log.w("YTSync", "WebSocket error: ${t.message}")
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

    private fun safeSend(payload: JSONObject, allowInStealth: Boolean = false) {
        if (isStealthMode && !allowInStealth) return
        try {
            payload.put("clientToken", clientToken)
            if (!payload.has("senderId")) {
                payload.put(
                    "senderId",
                    if (isStealthMode) "stealth_sync_${System.currentTimeMillis()}" else CloudflareClient.getCurrentUserId(context)
                )
            }
            val msgStr = payload.toString()
            val sent = if (isSocketOpen) (webSocket?.send(msgStr) == true) else false
            if (!sent) {
                if (outgoingQueue.size > 40) outgoingQueue.poll()
                outgoingQueue.offer(msgStr)
            }
        } catch (_: Exception) {}
    }

    fun requestCurrentState(allowStealth: Boolean = false) {
        if (isStealthMode && !allowStealth) return
        val payload = JSONObject().apply {
            put("type", "yt_request_state")
            put("requesterId", if (isStealthMode) "stealth_sync_${System.currentTimeMillis()}" else CloudflareClient.getCurrentUserId(context))
            put("requesterName", if (isStealthMode) "stealth" else CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload, allowInStealth = allowStealth)
    }

    fun broadcastMemberHello(
        role: String,
        hasCameraActive: Boolean,
        isFrontCamera: Boolean,
        isTalking: Boolean,
        voiceLevel: Float = if (isTalking) 0.85f else 0.15f,
        avatarUrl: String = com.almahala.netplay.UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, CloudflareClient.getCurrentUserId(context), CloudflareClient.getCurrentUsername(context)),
        preventRoomScreenshot: Boolean = com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context)
    ) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_member_hello")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("username", CloudflareClient.getCurrentUsername(context))
            put("role", role)
            put("hasCameraActive", hasCameraActive)
            put("isFrontCamera", isFrontCamera)
            put("isTalking", isTalking)
            put("voiceLevel", voiceLevel.toDouble())
            put("avatarUrl", avatarUrl)
            put("preventRoomScreenshot", preventRoomScreenshot)
        }
        safeSend(payload)
    }

    fun broadcastRoomPrivacyState(preventRoomScreenshot: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_room_privacy")
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("preventRoomScreenshot", preventRoomScreenshot)
        }
        safeSend(payload)
    }

    fun broadcastCameraLayout(layoutMode: String, boxSize: String, boxShape: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_camera_layout")
            put("layoutMode", layoutMode)
            put("boxSize", boxSize)
            put("boxShape", boxShape)
        }
        safeSend(payload)
    }

    fun broadcastVideoChange(
        videoId: String,
        videoTitle: String,
        positionSec: Float = 0f,
        isPlaying: Boolean = true,
        explicitControl: Boolean = false,
        targetUserId: String = ""
    ) {
        if (isStealthMode) return
        if (isHostControllerProvider != null && !isHostControllerProvider.invoke()) return
        val payload = JSONObject().apply {
            put("type", "yt_video_change")
            put("videoId", videoId)
            put("videoTitle", videoTitle)
            if (positionSec >= 0f) {
                put("positionSec", positionSec.toDouble())
                put("isPlaying", isPlaying)
            }
            if (explicitControl) {
                put("explicitControl", true)
            }
            if (targetUserId.isNotBlank()) {
                put("targetUserId", targetUserId)
            }
        }
        safeSend(payload)
    }

    fun broadcastPlaybackState(
        isPlaying: Boolean,
        positionSec: Float,
        explicitControl: Boolean = false,
        videoId: String = "",
        videoTitle: String = "",
        targetUserId: String = ""
    ) {
        if (isStealthMode) return
        if (isHostControllerProvider != null && !isHostControllerProvider.invoke()) return
        val payload = JSONObject().apply {
            put("type", "yt_playback_state")
            put("isPlaying", isPlaying)
            put("positionSec", positionSec.toDouble())
            if (videoId.isNotBlank()) put("videoId", videoId)
            if (videoTitle.isNotBlank()) put("videoTitle", videoTitle)
            if (explicitControl) {
                put("explicitControl", true)
            }
            if (targetUserId.isNotBlank()) {
                put("targetUserId", targetUserId)
            }
        }
        safeSend(payload)
    }

    fun broadcastChatMessage(text: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_chat_message")
            put("id", "${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
            put("text", text)
            put("senderName", CloudflareClient.getCurrentUsername(context))
            put("time", "الآن")
        }
        safeSend(payload)
    }

    fun requestVideoChange(videoId: String, videoTitle: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_video_request")
            put("videoId", videoId)
            put("videoTitle", videoTitle)
            put("requesterId", CloudflareClient.getCurrentUserId(context))
            put("requesterName", CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload)
    }

    fun rejectVideoChange(requesterId: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_video_reject")
            put("targetUserId", requesterId)
        }
        safeSend(payload)
    }

    fun broadcastMemberAction(targetUserId: String, actionType: String) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_member_action")
            put("targetUserId", targetUserId)
            put("actionType", actionType)
        }
        safeSend(payload)
    }

    fun broadcastVoiceState(isTalking: Boolean, voiceLevel: Float = if (isTalking) 0.85f else 0.15f) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_voice_state")
            put("isTalking", isTalking)
            put("voiceLevel", voiceLevel.toDouble())
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("username", CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload)
    }

    fun broadcastCameraState(isCameraActive: Boolean, isFront: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_camera_state")
            put("isCameraActive", isCameraActive)
            put("isFront", isFront)
            put("userId", CloudflareClient.getCurrentUserId(context))
            put("username", CloudflareClient.getCurrentUsername(context))
        }
        safeSend(payload)
    }

    fun broadcastVideoAudioShareState(isShared: Boolean) {
        if (isStealthMode) return
        val payload = JSONObject().apply {
            put("type", "yt_video_audio_state")
            put("isShared", isShared)
            put("userId", CloudflareClient.getCurrentUserId(context))
        }
        safeSend(payload)
    }

    fun disconnect() {
        isManuallyClosed = true
        isSocketOpen = false
        outgoingQueue.clear()
        try {
            webSocket?.close(1000, "User Left Room")
            webSocket = null
        } catch (_: Exception) {}
    }
}
