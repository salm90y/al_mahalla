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
    val createdAt: Long = System.currentTimeMillis(),
    val isInvited: Boolean = false,
    val invitedByName: String = "",
    val isFriendRoom: Boolean = false
)

object TvChannelsRoomManager {
    private const val TAG = "TvChannelsRoomManager"
    private const val PREFS_NAME = "ps1_tv_real_rooms"
    private const val KEY_LOCAL_ROOMS = "active_tv_real_rooms_json"
    private const val KEY_DELETED_ROOMS = "deleted_tv_room_ids_set"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    const val M3U_SOURCE_URL = "http://maxshowplayer.site:2052/get.php?username=13968296781874&password=20098269331298&type=m3u&output=mpegts"
    const val M3U_BASE_URL = "http://maxshowplayer.site:2052"

    // Pre-seeded comprehensive TV Channels catalog directly from the user's authentic M3U playlist & verified live feeds
    val DEFAULT_TV_CHANNELS = listOf(
        TvChannelItem(
            id = "tv_quran",
            title = "قناة القرآن الكريم (الشارقة / مكة المكرمة مباشر)",
            name = "القرآن الكريم مباشر",
            logo = "https://images.unsplash.com/photo-1591604129939-f1efa4d9f7fa?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://live.kwikmotion.com/smcquranlive/quranradiolive/playlist.m3u8",
            category = "قنوات إسلامية"
        ),
        TvChannelItem(
            id = "tv_jazeera",
            title = "قناة الجزيرة الإخبارية HD مباشر",
            name = "Al Jazeera Arabic",
            logo = "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://live-hls-web-aja.getaj.net/AJA/index.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_skynews",
            title = "سكاي نيوز عربية HD مباشر",
            name = "Sky News Arabia",
            logo = "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://live-stream.skynewsarabia.com/c-horizontal-channel/horizontal-stream/index.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_mbc1",
            title = "MBC 1 HD - البث الفضائي الرسمي",
            name = "MBC 1 HD",
            logo = "https://images.unsplash.com/photo-1522869635100-9f4c5e86aa37?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-1-na/eec141533c90dd34722c503a296dd0d8/index.m3u8",
            category = "قنوات منوعة"
        ),
        TvChannelItem(
            id = "tv_trt_arabi",
            title = "قناة TRT عربي الإخبارية HD",
            name = "TRT Arabi HD",
            logo = "https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://tv-trtarabi.medya.trt.com.tr/master.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_mbc_bollywood",
            title = "MBC Bollywood HD",
            name = "MBC Bollywood",
            logo = "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://shd-gcp-live.edgenextcdn.net/live/bitmovin-mbc-bollywood/546eb40d7dcf9a209255dd2496903764/index.m3u8",
            category = "قنوات سينمائية"
        ),
        TvChannelItem(
            id = "tv_jazeera_eng",
            title = "Al Jazeera English HD Live",
            name = "Al Jazeera English",
            logo = "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80",
            streamUrl = "https://live-hls-web-aje.getaj.net/AJE/index.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_bein_news",
            title = "beIN SPORTS الإخبارية المفتوحة HD",
            name = "beIN SPORTS News",
            logo = "https://images.unsplash.com/photo-1508098682722-e99c43a406b2?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/501.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_bein_1",
            title = "beIN SPORTS 1 HD Premium",
            name = "beIN SPORTS 1",
            logo = "https://images.unsplash.com/photo-1574629810360-7efbbe195018?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/502.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_bein_2",
            title = "beIN SPORTS 2 HD Premium",
            name = "beIN SPORTS 2",
            logo = "https://images.unsplash.com/photo-1518091043644-c1d4457512c6?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/503.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_bein_3",
            title = "beIN SPORTS 3 HD Premium",
            name = "beIN SPORTS 3",
            logo = "https://images.unsplash.com/photo-1489944440615-453fc2b6a9a9?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/504.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_ssc_1",
            title = "SSC Sports 1 HD (الدوري السعودي)",
            name = "SSC 1 HD",
            logo = "https://images.unsplash.com/photo-1431324155629-1a6deb1dec8d?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/505.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_alkass_1",
            title = "قناة الكأس 1 HD مباشر",
            name = "Alkass One HD",
            logo = "https://images.unsplash.com/photo-1511886929837-354d827aae26?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/506.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_ontime_1",
            title = "ON Time Sports 1 HD",
            name = "ON Time Sports",
            logo = "https://images.unsplash.com/photo-1522778119026-d647f0596c20?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/507.m3u8",
            category = "قنوات رياضية"
        ),
        TvChannelItem(
            id = "tv_mbc_masr",
            title = "MBC مصر HD",
            name = "MBC مصر",
            logo = "https://images.unsplash.com/photo-1518791841217-8f162f1e1131?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/602.m3u8",
            category = "قنوات منوعة"
        ),
        TvChannelItem(
            id = "tv_mbc_action",
            title = "MBC Action HD - أفلام وأكشن",
            name = "MBC Action",
            logo = "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/603.m3u8",
            category = "قنوات سينمائية"
        ),
        TvChannelItem(
            id = "tv_mbc_max",
            title = "MBC Max HD - هوليوود سينما",
            name = "MBC Max",
            logo = "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/604.m3u8",
            category = "قنوات سينمائية"
        ),
        TvChannelItem(
            id = "tv_mbc_drama",
            title = "MBC Drama HD - المسلسلات الحصرية",
            name = "MBC Drama",
            logo = "https://images.unsplash.com/photo-1578632767115-351597cf2477?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/605.m3u8",
            category = "قنوات منوعة"
        ),
        TvChannelItem(
            id = "tv_arabiya",
            title = "قناة العربية الإخبارية HD مباشر",
            name = "Al Arabiya News",
            logo = "https://images.unsplash.com/photo-1504711434969-e33886168f5c?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/701.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_hadath",
            title = "قناة الحدث الإخبارية HD",
            name = "Al Hadath",
            logo = "https://images.unsplash.com/photo-1586339949916-3e9457bef6d3?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/702.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_natgeo",
            title = "ناشيونال جيوغرافيك أبوظبي الوثائقية",
            name = "National Geographic Abu Dhabi",
            logo = "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/801.m3u8",
            category = "قنوات وثائقية"
        ),
        TvChannelItem(
            id = "tv_discovery",
            title = "ديسكفري بالعربية (Discovery Channel)",
            name = "Discovery Arabic",
            logo = "https://images.unsplash.com/photo-1451187580459-43490279c0fa?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/802.m3u8",
            category = "قنوات وثائقية"
        ),
        TvChannelItem(
            id = "tv_rotana_cinema",
            title = "روتانا سينما HD - مش حتقدر تغمض عينيك",
            name = "Rotana Cinema",
            logo = "https://images.unsplash.com/photo-1440404653325-ab127d49abc1?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/901.m3u8",
            category = "قنوات سينمائية"
        ),
        TvChannelItem(
            id = "tv_rotana_classic",
            title = "روتانا كلاسيك - روائع زمن الفن الجميل",
            name = "Rotana Classic",
            logo = "https://images.unsplash.com/photo-1485846234645-a62644f84728?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/903.m3u8",
            category = "قنوات سينمائية"
        ),
        TvChannelItem(
            id = "tv_iraqiya",
            title = "قناة العراقية الإخبارية HD",
            name = "العراقية الإخبارية",
            logo = "https://images.unsplash.com/photo-1526470608268-f674ce90ebd4?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/902.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_sharqiya",
            title = "قناة الشرقية نيوز HD",
            name = "Al Sharqiya News",
            logo = "https://images.unsplash.com/photo-1585829365295-ab7cd400c167?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/904.m3u8",
            category = "قنوات إخبارية"
        ),
        TvChannelItem(
            id = "tv_spacetoon",
            title = "سبيستون (Spacetoon - كوكب المغامرات)",
            name = "Spacetoon Kids",
            logo = "https://images.unsplash.com/photo-1534447677768-be436bb09401?w=600&auto=format&fit=crop&q=80",
            streamUrl = "http://maxshowplayer.site:2052/live/13968296781874/20098269331298/905.m3u8",
            category = "قنوات منوعة"
        )
    )

    val activeRealRooms = mutableListOf<PublicTvRoom>()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun Request.Builder.withAuthHeaders(context: Context): Request.Builder {
        val token = CloudflareClient.getAuthToken(context)
        val uid = CloudflareClient.getCurrentUserId(context)
        val uname = CloudflareClient.getCurrentUsername(context)
        if (!token.isNullOrBlank()) addHeader("Authorization", "Bearer $token")
        if (uid.isNotBlank()) addHeader("X-User-Id", uid)
        if (uname.isNotBlank()) addHeader("X-User-Name", uname)
        return this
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

    private fun saveAllRoomsLocally(context: Context, rooms: List<PublicTvRoom>) {
        try {
            val arr = JSONArray()
            rooms.take(30).forEach { r ->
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
                    put("isInvited", r.isInvited)
                    put("invitedByName", r.invitedByName)
                    put("isFriendRoom", r.isFriendRoom)
                }
                arr.put(o)
            }
            getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
        } catch (_: Exception) {}
    }

    fun deleteRoom(context: Context, roomId: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        addDeletedRoomIds(context, listOf(roomId))
        activeRealRooms.removeAll { it.roomId == roomId }
        val remaining = loadRoomsLocally(context).filter { it.roomId != roomId }
        saveAllRoomsLocally(context, remaining)

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply { put("roomId", roomId) }
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/delete")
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
        val currentIds = (activeRealRooms.map { it.roomId } + loadRoomsLocally(context).map { it.roomId } + getPreseededDefaultRooms().map { it.roomId } + "__all_tv__").distinct()
        addDeletedRoomIds(context, currentIds)
        activeRealRooms.clear()
        saveAllRoomsLocally(context, emptyList())

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val jsonBody = JSONObject().apply { put("deleteAll", true); put("roomId", "*") }
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/delete-all")
            .withAuthHeaders(context)
            .post(jsonBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(true, "تم مسح جميع غرف القنوات محلياً") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    mainHandler.post {
                        if (resp.isSuccessful) {
                            onComplete(true, "تم حذف جميع غرف القنوات التلفزيونية نهائياً")
                        } else {
                            onComplete(true, "تم مسح الغرف محلياً (${resp.code})")
                        }
                    }
                }
            }
        })
    }

    /**
     * User room creation is strictly disabled; rooms are managed centrally by Admin.
     */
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
        mainHandler.post {
            onError("إنشاء غرف القنوات التلفزيونية متاح من تطبيق الإدارة فقط")
        }
    }

    private fun parseTvRoomJson(obj: JSONObject, fallbackCode: String = "#TV-1000"): PublicTvRoom {
        val privStr = obj.optString("privacyMode", obj.optString("privacy", "PUBLIC"))
        val privMode = try { RoomPrivacyMode.valueOf(privStr) } catch (_: Exception) { RoomPrivacyMode.PUBLIC }
        return PublicTvRoom(
            roomId = obj.optString("roomId", "tv_remote"),
            roomCode = obj.optString("roomCode", fallbackCode),
            title = obj.optString("title", "غرفة قنوات تلفزيونية"),
            hostName = obj.optString("hostName", "إدارة المحلة"),
            hostId = obj.optString("hostId", ""),
            currentChannelTitle = obj.optString("currentChannelTitle", obj.optString("channelTitle", "بث مباشر")),
            streamUrl = obj.optString("streamUrl", DEFAULT_TV_CHANNELS[0].streamUrl),
            logoUrl = obj.optString("logoUrl", DEFAULT_TV_CHANNELS[0].logo),
            viewersCount = obj.optInt("viewersCount", 1).coerceAtLeast(1),
            isLive = true,
            privacyMode = privMode,
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            isInvited = obj.optBoolean("isInvited", false),
            invitedByName = obj.optString("invitedByName", ""),
            isFriendRoom = obj.optBoolean("isFriendRoom", false)
        )
    }

    private fun isRoomVisibleToUser(room: PublicTvRoom, currentUserId: String, currentUserName: String, isOwner: Boolean): Boolean {
        if (isOwner) return true
        val isMine = (currentUserId.isNotBlank() && room.hostId.equals(currentUserId, ignoreCase = true)) ||
            (currentUserName.isNotBlank() && room.hostName.equals(currentUserName, ignoreCase = true))
        return room.privacyMode == RoomPrivacyMode.PUBLIC || room.isInvited || room.isFriendRoom || isMine
    }

    fun verifyRoomByCode(
        context: Context,
        inputCode: String,
        onFound: (PublicTvRoom) -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanInput = inputCode.trim().uppercase()
        val formattedCode = if (cleanInput.startsWith("#")) cleanInput else "#$cleanInput"

        val deletedIds = getDeletedRoomIds(context)
        val localMatch = activeRealRooms.filterNot { it.roomId in deletedIds }.find { it.roomCode.equals(formattedCode, ignoreCase = true) }
            ?: loadRoomsLocally(context).filterNot { it.roomId in deletedIds }.find { it.roomCode.equals(formattedCode, ignoreCase = true) }
            ?: if ("__all_tv__" in deletedIds) null else getPreseededDefaultRooms().filterNot { it.roomId in deletedIds }.find { it.roomCode.equals(formattedCode, ignoreCase = true) }

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/verify?code=" + java.net.URLEncoder.encode(formattedCode, "UTF-8"))
            .withAuthHeaders(context)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    if (localMatch != null) onFound(localMatch)
                    else onError("تعذر التحقق من رمز الغرفة، تأكد من الاتصال")
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.body?.string().orEmpty()
                mainHandler.post {
                    try {
                        val json = JSONObject(bodyStr)
                        if (json.optBoolean("success", false) || json.has("roomId") || json.has("room")) {
                            val targetObj = json.optJSONObject("room") ?: json
                            val matched = parseTvRoomJson(targetObj, formattedCode)
                            saveRoomLocally(context, matched)
                            onFound(matched)
                            return@post
                        }
                    } catch (_: Exception) {}
                    if (localMatch != null) {
                        onFound(localMatch)
                    } else {
                        onError("لم يتم العثور على غرفة نشطة برمز: $formattedCode")
                    }
                }
            }
        })
    }

    fun fetchRealPublicRooms(context: Context, onComplete: (List<PublicTvRoom>) -> Unit) {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val isOwner = isAppOwner(context)
        val uid = CloudflareClient.getCurrentUserId(context)
        val uname = CloudflareClient.getCurrentUsername(context)
        val uidEnc = try { java.net.URLEncoder.encode(uid, "UTF-8") } catch (_: Exception) { uid }
        val endpoint = if (isOwner) "$baseUrl/api/tv/rooms/all?userId=$uidEnc" else "$baseUrl/api/tv/rooms/active?userId=$uidEnc"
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
                    val fallback = if ("__all_tv__" in deletedIds) emptyList() else getPreseededDefaultRooms().filterNot { it.roomId in deletedIds }
                    val merged = local.ifEmpty { fallback }
                        .distinctBy { it.roomId }
                        .filter { isRoomVisibleToUser(it, uid, uname, isOwner) }
                    activeRealRooms.clear()
                    activeRealRooms.addAll(merged)
                    onComplete(merged)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val isOk = response.isSuccessful
                val body = response.body?.string().orEmpty()
                mainHandler.post {
                    val serverList = mutableListOf<PublicTvRoom>()
                    try {
                        val trimmed = body.trim()
                        val arr = if (trimmed.startsWith("{")) {
                            JSONObject(trimmed).optJSONArray("rooms") ?: JSONArray()
                        } else if (trimmed.startsWith("[")) {
                            JSONArray(trimmed)
                        } else {
                            JSONArray()
                        }
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            serverList.add(parseTvRoomJson(obj))
                        }
                    } catch (_: Exception) {}

                    val deletedIds = getDeletedRoomIds(context)
                    val merged = if (isOk) {
                        val cleanServer = serverList.filterNot { it.roomId in deletedIds }.distinctBy { it.roomId }
                        saveAllRoomsLocally(context, cleanServer)
                        cleanServer.filter { isRoomVisibleToUser(it, uid, uname, isOwner) }
                    } else {
                        val local = loadRoomsLocally(context).filterNot { it.roomId in deletedIds }
                        local.distinctBy { it.roomId }.filter { isRoomVisibleToUser(it, uid, uname, isOwner) }
                    }
                    activeRealRooms.clear()
                    activeRealRooms.addAll(merged)
                    onComplete(merged)
                }
            }
        })
    }

    fun getRoomLatest(context: Context, roomId: String, onComplete: (PublicTvRoom?) -> Unit) {
        val deletedIds = getDeletedRoomIds(context)
        val localFallback = activeRealRooms.filterNot { it.roomId in deletedIds }.find { it.roomId == roomId }
            ?: loadRoomsLocally(context).filterNot { it.roomId in deletedIds }.find { it.roomId == roomId }
            ?: if ("__all_tv__" in deletedIds) null else getPreseededDefaultRooms().filterNot { it.roomId in deletedIds }.find { it.roomId == roomId }

        val baseUrl = CloudflareClient.getBaseUrl(context)
        val encId = try { java.net.URLEncoder.encode(roomId.trim(), "UTF-8") } catch (_: Exception) { roomId.trim() }
        val request = Request.Builder()
            .url("$baseUrl/api/tv/rooms/get?id=$encId")
            .withAuthHeaders(context)
            .get()
            .build()

        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onComplete(localFallback) }
            }
            override fun onResponse(call: Call, response: Response) {
                val statusCode = response.code
                val body = response.body?.string().orEmpty()
                mainHandler.post {
                    try {
                        if (statusCode == 403 || statusCode == 404) {
                            activeRealRooms.removeAll { it.roomId == roomId }
                            try {
                                val filtered = loadRoomsLocally(context).filterNot { it.roomId == roomId }
                                val arr = JSONArray()
                                filtered.take(20).forEach { r ->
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
                                        put("isInvited", r.isInvited)
                                        put("invitedByName", r.invitedByName)
                                        put("isFriendRoom", r.isFriendRoom)
                                    }
                                    arr.put(o)
                                }
                                getPrefs(context).edit().putString(KEY_LOCAL_ROOMS, arr.toString()).apply()
                            } catch (_: Exception) {}
                            onComplete(null)
                            return@post
                        }
                        if (response.isSuccessful && body.isNotBlank()) {
                            val json = JSONObject(body)
                            val roomObj = json.optJSONObject("room") ?: if (json.has("roomId")) json else null
                            if (roomObj != null) {
                                val parsed = parseTvRoomJson(roomObj)
                                saveRoomLocally(context, parsed)
                                onComplete(parsed)
                                return@post
                            }
                        }
                    } catch (_: Exception) {}
                    onComplete(localFallback)
                }
            }
        })
    }

    private fun getPreseededDefaultRooms(): List<PublicTvRoom> {
        return listOf(
            PublicTvRoom(
                roomId = "tv_main_sports",
                roomCode = "#TV-SPORTS",
                title = "بث القنوات الرياضية الكبرى (beIN Sports)",
                hostName = "إدارة المحلة",
                hostAvatarBg = Color(0xFF0284C7),
                currentChannelTitle = "beIN SPORTS News HD",
                streamUrl = DEFAULT_TV_CHANNELS[2].streamUrl,
                logoUrl = DEFAULT_TV_CHANNELS[2].logo,
                viewersCount = 18,
                isLive = true
            ),
            PublicTvRoom(
                roomId = "tv_main_quran",
                roomCode = "#TV-QURAN",
                title = "بث الحرمين الشريفين المباشر 24/7",
                hostName = "خادم الحرمين",
                hostAvatarBg = Color(0xFF059669),
                currentChannelTitle = "قناة القرآن الكريم (مكة المكرمة مباشر)",
                streamUrl = DEFAULT_TV_CHANNELS[0].streamUrl,
                logoUrl = DEFAULT_TV_CHANNELS[0].logo,
                viewersCount = 35,
                isLive = true
            ),
            PublicTvRoom(
                roomId = "tv_main_entertainment",
                roomCode = "#TV-MBC",
                title = "قنوات الترفيه والمسلسلات العربية (MBC)",
                hostName = "إدارة المحلة",
                hostAvatarBg = Color(0xFF7C3AED),
                currentChannelTitle = "MBC 1 HD",
                streamUrl = DEFAULT_TV_CHANNELS[3].streamUrl,
                logoUrl = DEFAULT_TV_CHANNELS[3].logo,
                viewersCount = 12,
                isLive = true
            )
        )
    }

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
                    put("isInvited", r.isInvited)
                    put("invitedByName", r.invitedByName)
                    put("isFriendRoom", r.isFriendRoom)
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
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val qTrim = query.trim()
        val qEnc = try { java.net.URLEncoder.encode(qTrim, "UTF-8") } catch (_: Exception) { "" }
        val catEnc = try { java.net.URLEncoder.encode(category.trim(), "UTF-8") } catch (_: Exception) { "" }

        // First check Admin-pushed TV M3U feed (/api/room-media/tv) then Worker /api/tv/channels
        val adminFeedReq = Request.Builder().url("$baseUrl/api/room-media/tv").get().build()
        httpClient.newCall(adminFeedReq).enqueue(object : Callback {
            private fun fetchChannelsAndMerge(adminItems: List<TvChannelItem>) {
                val url = "$baseUrl/api/tv/channels?q=$qEnc&category=$catEnc"
                val request = Request.Builder().url(url).get().build()
                httpClient.newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        mainHandler.post {
                            val merged = (adminItems + DEFAULT_TV_CHANNELS).distinctBy { it.streamUrl.trim().lowercase() }.filter {
                                (qTrim.isBlank() || it.name.contains(qTrim, true) || it.title.contains(qTrim, true)) &&
                                    (category == "الكل" || it.category == category)
                            }
                            onResult(merged)
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val body = response.body?.string().orEmpty()
                        mainHandler.post {
                            val serverList = mutableListOf<TvChannelItem>()
                            try {
                                val json = JSONObject(body)
                                val arr = json.optJSONArray("channels") ?: JSONArray()
                                for (i in 0 until arr.length()) {
                                    val o = arr.getJSONObject(i)
                                    val su = o.optString("stream_url", o.optString("streamUrl", "")).trim()
                                    if (su.isNotEmpty()) {
                                        serverList.add(
                                            TvChannelItem(
                                                id = o.optString("id", "ch_$i"),
                                                name = o.optString("name", "قناة فضائية"),
                                                title = o.optString("title", "قناة فضائية"),
                                                category = o.optString("category", "قنوات فضائية"),
                                                logo = o.optString("logo_url", DEFAULT_TV_CHANNELS[0].logo),
                                                streamUrl = su
                                            )
                                        )
                                    }
                                }
                            } catch (_: Exception) {}

                            val merged = (adminItems + serverList + DEFAULT_TV_CHANNELS)
                                .distinctBy { it.streamUrl.trim().lowercase() }
                                .filter {
                                    (qTrim.isBlank() || it.name.contains(qTrim, true) || it.title.contains(qTrim, true) || it.category.contains(qTrim, true)) &&
                                        (category == "الكل" || it.category == category)
                                }
                            onResult(if (merged.isNotEmpty()) merged else adminItems + DEFAULT_TV_CHANNELS)
                        }
                    }
                })
            }

            override fun onFailure(call: Call, e: IOException) {
                fetchChannelsAndMerge(emptyList())
            }

            override fun onResponse(call: Call, response: Response) {
                val adminItems = mutableListOf<TvChannelItem>()
                try {
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful && body.isNotBlank()) {
                        val json = JSONObject(body)
                        val arr = json.optJSONArray("items") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val su = o.optString("streamUrl", o.optString("stream_url", "")).trim()
                            if (su.isNotEmpty()) {
                                val name = o.optString("name", o.optString("title", "قناة"))
                                adminItems.add(
                                    TvChannelItem(
                                        id = o.optString("id", "adm_tv_$i"),
                                        title = o.optString("title", name),
                                        name = name,
                                        logo = o.optString("poster", o.optString("logo", DEFAULT_TV_CHANNELS[0].logo)),
                                        streamUrl = su,
                                        category = o.optString("category", o.optString("group", "قنوات الإدارة 📡"))
                                    )
                                )
                            }
                        }
                    }
                } catch (_: Exception) {}
                fetchChannelsAndMerge(adminItems)
            }
        })
    }

    fun loadRoomsLocally(context: Context): List<PublicTvRoom> {
        val list = mutableListOf<PublicTvRoom>()
        try {
            val raw = getPrefs(context).getString(KEY_LOCAL_ROOMS, null) ?: return emptyList()
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(parseTvRoomJson(o))
            }
        } catch (_: Exception) {}
        return list
    }
}
