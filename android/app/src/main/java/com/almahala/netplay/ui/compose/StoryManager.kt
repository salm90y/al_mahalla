package com.almahala.netplay.ui.compose

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

enum class StoryType {
    PHOTO,
    TEXT,
    AUDIO
}

enum class StoryPrivacyMode(val label: String, val subtitle: String) {
    ALL("جهات اتصالي", "جميع أصدقائك وجهات اتصالك"),
    EXCEPT("باستثناء...", "إخفاء الحالة عن أشخاص محددين"),
    ONLY("المشاركة فقط مع...", "مشاركة الحالة مع أشخاص مختارين فقط")
}

data class UserStory(
    val id: String,
    val userId: String,
    val userName: String,
    val avatarUrl: String,
    val mediaUrl: String,
    val caption: String,
    val timestamp: Long,
    val type: StoryType = StoryType.PHOTO,
    val bgStyleIndex: Int = 0,
    val fontStyleIndex: Int = 0,
    val privacyMode: String = StoryPrivacyMode.ALL.name,
    val viewerNames: List<String> = emptyList(),
    val musicUrl: String = "",
    val musicTitle: String = "",
    val excludedIds: List<String> = emptyList(),
    val allowedIds: List<String> = emptyList()
)

data class ParsedStoryReply(
    val type: StoryType,
    val bgIndex: Int,
    val mediaUrl: String
)

data class StoryUserGroup(
    val userKey: String,
    val userId: String,
    val userName: String,
    val avatarUrl: String,
    val stories: List<UserStory>,
    val latestTimestamp: Long,
    val hasUnviewed: Boolean
)

object StoryManager {
    private const val PREFS_NAME = "user_stories_storage"
    private const val KEY_STORIES = "active_stories_list"
    private const val KEY_VIEWED_IDS = "viewed_story_ids"
    private const val KEY_PRIVACY_MODE = "story_privacy_mode"
    private const val KEY_PRIVACY_EXCEPT = "story_privacy_except_ids"
    private const val KEY_PRIVACY_ONLY = "story_privacy_only_ids"
    private const val EXPIRY_LIMIT_MS = 24 * 60 * 60 * 1000L

    var storyRevision by mutableIntStateOf(0)
        private set

    val textGradients: List<List<Color>> = listOf(
        listOf(Color(0xFF0A6BFF), Color(0xFF38BDF8)),
        listOf(Color(0xFF0F2027), Color(0xFF203A43), Color(0xFF2C5364)),
        listOf(Color(0xFF667EEA), Color(0xFF764BA2)),
        listOf(Color(0xFF11998E), Color(0xFF38EF7D)),
        listOf(Color(0xFFFF512F), Color(0xFFDD2476)),
        listOf(Color(0xFFF7971E), Color(0xFFFFD200)),
        listOf(Color(0xFF141E30), Color(0xFF243B55)),
        listOf(Color(0xFF0575E6), Color(0xFF021B79))
    )

    private fun getPrefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun bumpRevision() {
        storyRevision++
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i).trim()
            if (v.isNotBlank()) out.add(v)
        }
        return out
    }

    private fun listToJsonArray(items: List<String>): JSONArray {
        return JSONArray().apply {
            items.forEach { put(it) }
        }
    }

    fun encodeStoryReplyType(story: UserStory): String {
        val safeUrl = if (story.type == StoryType.PHOTO) {
            story.mediaUrl.replace("|", "")
        } else {
            ""
        }
        return "STORY:${story.type.name}|${story.bgStyleIndex}|$safeUrl"
    }

    fun parseStoryReply(replyToType: String): ParsedStoryReply? {
        if (!replyToType.startsWith("STORY:")) return null
        val payload = replyToType.removePrefix("STORY:")
        val parts = payload.split("|", limit = 3)
        val type = runCatching { StoryType.valueOf(parts.getOrNull(0).orEmpty()) }
            .getOrDefault(StoryType.PHOTO)
        val bgIndex = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val mediaUrl = parts.getOrNull(2).orEmpty()
        return ParsedStoryReply(type = type, bgIndex = bgIndex, mediaUrl = mediaUrl)
    }

    fun summarizeStoryForReply(story: UserStory): String {
        return when (story.type) {
            StoryType.PHOTO -> story.caption.trim().ifBlank { "صورة" }
            StoryType.TEXT -> story.caption.trim().ifBlank { "حالة نصية" }
            StoryType.AUDIO -> story.caption.trim().ifBlank { "حالة صوتية" }
        }
    }

    fun canUserViewStory(
        context: Context,
        story: UserStory,
        viewerId: String,
        viewerName: String
    ): Boolean {
        val cleanViewerId = viewerId.trim()
        val cleanViewerName = viewerName.trim()
        val isOwner = (cleanViewerId.isNotBlank() && story.userId.equals(cleanViewerId, ignoreCase = true)) ||
            (cleanViewerName.isNotBlank() && story.userName.equals(cleanViewerName, ignoreCase = true))
        if (isOwner) return true
        val mode = runCatching { StoryPrivacyMode.valueOf(story.privacyMode) }
            .getOrDefault(StoryPrivacyMode.ALL)
        return when (mode) {
            StoryPrivacyMode.ALL -> true
            StoryPrivacyMode.EXCEPT -> {
                val blocked = story.excludedIds.ifEmpty { emptyList() }.map { it.trim().lowercase() }.toSet()
                if (blocked.isEmpty()) true
                else {
                    val matchesId = cleanViewerId.isNotBlank() && blocked.contains(cleanViewerId.lowercase())
                    val matchesName = cleanViewerName.isNotBlank() && blocked.contains(cleanViewerName.lowercase())
                    !matchesId && !matchesName
                }
            }
            StoryPrivacyMode.ONLY -> {
                val allowed = story.allowedIds.map { it.trim().lowercase() }.toSet()
                if (allowed.isEmpty()) false
                else {
                    (cleanViewerId.isNotBlank() && allowed.contains(cleanViewerId.lowercase())) ||
                        (cleanViewerName.isNotBlank() && allowed.contains(cleanViewerName.lowercase()))
                }
            }
        }
    }

    private fun persistStories(context: Context, list: List<UserStory>) {
        val array = JSONArray()
        list.forEach { s ->
            val obj = JSONObject().apply {
                put("id", s.id)
                put("userId", s.userId)
                put("userName", s.userName)
                put("avatarUrl", s.avatarUrl)
                put("mediaUrl", s.mediaUrl)
                put("caption", s.caption)
                put("timestamp", s.timestamp)
                put("type", s.type.name)
                put("bgStyleIndex", s.bgStyleIndex)
                put("fontStyleIndex", s.fontStyleIndex)
                put("privacyMode", s.privacyMode)
                put("viewerNames", listToJsonArray(s.viewerNames))
                put("musicUrl", s.musicUrl)
                put("musicTitle", s.musicTitle)
                put("excludedIds", listToJsonArray(s.excludedIds))
                put("allowedIds", listToJsonArray(s.allowedIds))
            }
            array.put(obj)
        }
        getPrefs(context).edit().putString(KEY_STORIES, array.toString()).apply()
        bumpRevision()
    }

    fun getAllStories(context: Context): List<UserStory> {
        val raw = getPrefs(context).getString(KEY_STORIES, null) ?: return emptyList()
        val list = mutableListOf<UserStory>()
        var expiredRemoved = false
        try {
            val array = JSONArray(raw)
            val now = System.currentTimeMillis()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val time = obj.optLong("timestamp", 0L)
                if (time == 0L || now - time < EXPIRY_LIMIT_MS) {
                    val typeStr = obj.optString("type", StoryType.PHOTO.name)
                    val parsedType = runCatching { StoryType.valueOf(typeStr) }.getOrDefault(StoryType.PHOTO)
                    list.add(
                        UserStory(
                            id = obj.optString("id"),
                            userId = obj.optString("userId"),
                            userName = obj.optString("userName"),
                            avatarUrl = obj.optString("avatarUrl"),
                            mediaUrl = obj.optString("mediaUrl"),
                            caption = obj.optString("caption"),
                            timestamp = time,
                            type = parsedType,
                            bgStyleIndex = obj.optInt("bgStyleIndex", 0),
                            fontStyleIndex = obj.optInt("fontStyleIndex", 0),
                            privacyMode = obj.optString("privacyMode", StoryPrivacyMode.ALL.name),
                            viewerNames = jsonArrayToList(obj.optJSONArray("viewerNames")),
                            musicUrl = obj.optString("musicUrl", ""),
                            musicTitle = obj.optString("musicTitle", ""),
                            excludedIds = jsonArrayToList(obj.optJSONArray("excludedIds")),
                            allowedIds = jsonArrayToList(obj.optJSONArray("allowedIds"))
                        )
                    )
                } else {
                    expiredRemoved = true
                }
            }
            if (expiredRemoved) {
                persistStories(context, list)
            }
        } catch (_: Exception) {}
        return list.sortedByDescending { it.timestamp }
    }

    fun saveStory(
        context: Context,
        userId: String,
        userName: String,
        avatarUrl: String,
        mediaUrl: String,
        caption: String,
        type: StoryType = StoryType.PHOTO,
        bgStyleIndex: Int = 0,
        fontStyleIndex: Int = 0,
        privacyMode: StoryPrivacyMode = getPrivacyMode(context),
        musicUrl: String = "",
        musicTitle: String = "",
        excludedIds: List<String> = if (privacyMode == StoryPrivacyMode.EXCEPT) getPrivacyExcludedIds(context).toList() else emptyList(),
        allowedIds: List<String> = if (privacyMode == StoryPrivacyMode.ONLY) getPrivacyOnlyIds(context).toList() else emptyList()
    ): UserStory {
        val current = getAllStories(context).toMutableList()
        val newStory = UserStory(
            id = "story_${System.currentTimeMillis()}_${(100..999).random()}",
            userId = userId,
            userName = userName,
            avatarUrl = avatarUrl,
            mediaUrl = mediaUrl,
            caption = caption,
            timestamp = System.currentTimeMillis(),
            type = type,
            bgStyleIndex = bgStyleIndex,
            fontStyleIndex = fontStyleIndex,
            privacyMode = privacyMode.name,
            viewerNames = emptyList(),
            musicUrl = musicUrl,
            musicTitle = musicTitle,
            excludedIds = excludedIds,
            allowedIds = allowedIds
        )
        current.add(0, newStory)
        persistStories(context, current)
        return newStory
    }

    fun findStoryById(context: Context, storyId: String): UserStory? {
        if (storyId.isBlank()) return null
        return getAllStories(context).firstOrNull { it.id == storyId }
    }

    fun deleteStory(context: Context, storyId: String) {
        val current = getAllStories(context).toMutableList()
        val changed = current.removeAll { it.id == storyId }
        if (changed) {
            persistStories(context, current)
        }
    }

    fun getViewedIds(context: Context): Set<String> {
        return getPrefs(context).getStringSet(KEY_VIEWED_IDS, emptySet())?.toSet() ?: emptySet()
    }

    fun isViewed(context: Context, storyId: String): Boolean {
        return getViewedIds(context).contains(storyId)
    }

    fun markStoryViewed(context: Context, storyId: String, viewerName: String = "") {
        val prefs = getPrefs(context)
        val currentViewed = prefs.getStringSet(KEY_VIEWED_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
        val addedViewed = currentViewed.add(storyId)
        if (addedViewed) {
            prefs.edit().putStringSet(KEY_VIEWED_IDS, currentViewed).apply()
        }
        val cleanViewer = viewerName.trim()
        if (cleanViewer.isNotBlank()) {
            val all = getAllStories(context).toMutableList()
            val idx = all.indexOfFirst { it.id == storyId }
            if (idx >= 0) {
                val existing = all[idx]
                if (existing.viewerNames.none { it.equals(cleanViewer, ignoreCase = true) }) {
                    all[idx] = existing.copy(viewerNames = existing.viewerNames + cleanViewer)
                    persistStories(context, all)
                    return
                }
            }
        }
        if (addedViewed) {
            bumpRevision()
        }
    }

    private fun visibleStories(context: Context): List<UserStory> {
        val viewerId = com.almahala.netplay.network.CloudflareClient.getCurrentUserId(context)
        val viewerName = com.almahala.netplay.AppSettingsManager.userNameState.value
        return getAllStories(context).filter { canUserViewStory(context, it, viewerId, viewerName) }
    }

    fun getStoriesForUser(context: Context, userId: String, userName: String): List<UserStory> {
        return visibleStories(context).filter {
            (userId.isNotBlank() && it.userId.equals(userId, ignoreCase = true)) ||
                (userName.isNotBlank() && it.userName.equals(userName, ignoreCase = true))
        }.sortedBy { it.timestamp }
    }

    fun getStoryForUser(context: Context, userId: String, userName: String): UserStory? {
        return visibleStories(context).firstOrNull {
            (userId.isNotBlank() && it.userId.equals(userId, ignoreCase = true)) ||
                (userName.isNotBlank() && it.userName.equals(userName, ignoreCase = true))
        }
    }

    fun hasActiveStory(context: Context, userId: String, userName: String): Boolean {
        val _rev = storyRevision
        return getStoryForUser(context, userId, userName) != null
    }

    fun hasUnviewedStory(context: Context, userId: String, userName: String): Boolean {
        val _rev = storyRevision
        val viewed = getViewedIds(context)
        val userStories = getStoriesForUser(context, userId, userName)
        return userStories.any { !viewed.contains(it.id) }
    }

    fun getStoriesGroupedByUser(context: Context): List<StoryUserGroup> {
        val viewed = getViewedIds(context)
        val all = visibleStories(context)
        val grouped = LinkedHashMap<String, MutableList<UserStory>>()
        all.forEach { story ->
            val key = story.userId.trim().lowercase().ifBlank { story.userName.trim().lowercase() }
            if (key.isNotBlank()) {
                grouped.getOrPut(key) { mutableListOf() }.add(story)
            }
        }
        return grouped.map { (key, list) ->
            val sortedAsc = list.sortedBy { it.timestamp }
            val latest = sortedAsc.last()
            StoryUserGroup(
                userKey = key,
                userId = latest.userId,
                userName = latest.userName,
                avatarUrl = latest.avatarUrl,
                stories = sortedAsc,
                latestTimestamp = latest.timestamp,
                hasUnviewed = sortedAsc.any { !viewed.contains(it.id) }
            )
        }.sortedByDescending { it.latestTimestamp }
    }

    fun getPrivacyMode(context: Context): StoryPrivacyMode {
        val raw = getPrefs(context).getString(KEY_PRIVACY_MODE, StoryPrivacyMode.ALL.name)
        return runCatching { StoryPrivacyMode.valueOf(raw ?: StoryPrivacyMode.ALL.name) }
            .getOrDefault(StoryPrivacyMode.ALL)
    }

    fun setPrivacyMode(context: Context, mode: StoryPrivacyMode) {
        getPrefs(context).edit().putString(KEY_PRIVACY_MODE, mode.name).apply()
        bumpRevision()
    }

    fun getPrivacyExcludedIds(context: Context): Set<String> =
        getPrefs(context).getStringSet(KEY_PRIVACY_EXCEPT, emptySet())?.toSet() ?: emptySet()

    fun setPrivacyExcludedIds(context: Context, ids: Set<String>) {
        getPrefs(context).edit().putStringSet(KEY_PRIVACY_EXCEPT, ids).apply()
        bumpRevision()
    }

    fun getPrivacyOnlyIds(context: Context): Set<String> =
        getPrefs(context).getStringSet(KEY_PRIVACY_ONLY, emptySet())?.toSet() ?: emptySet()

    fun setPrivacyOnlyIds(context: Context, ids: Set<String>) {
        getPrefs(context).edit().putStringSet(KEY_PRIVACY_ONLY, ids).apply()
        bumpRevision()
    }

    fun formatRelativeArabicTime(timestamp: Long): String {
        if (timestamp <= 0L) return "الآن"
        val diff = (System.currentTimeMillis() - timestamp).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        val hours = diff / 3_600_000L
        return when {
            minutes < 1L -> "الآن"
            minutes == 1L -> "منذ دقيقة"
            minutes == 2L -> "منذ دقيقتين"
            minutes in 3L..10L -> "منذ $minutes دقائق"
            minutes < 60L -> "منذ $minutes دقيقة"
            hours == 1L -> "منذ ساعة"
            hours == 2L -> "منذ ساعتين"
            hours in 3L..10L -> "منذ $hours ساعات"
            else -> "منذ $hours ساعة"
        }
    }
}
