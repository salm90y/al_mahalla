package com.almahala.netplay.ui.compose

import android.content.Context
import android.util.Log
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class MovieItem(
    val id: String,
    val title: String,
    val name: String,
    val poster: String,
    val streamUrl: String,
    val category: String,
    val duration: String = "2:00:00",
    val year: String = "2024",
    val isSeries: Boolean = false,
    val rating: String = "8.8"
)

object MoviesSearchEngine {
    private const val TAG = "MoviesSearchEngine"
    private const val PREFS_NAME = "ps1_m3u_cache_prefs"
    private const val KEY_M3U_CACHE = "cached_m3u_items_json"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    // No hard-coded catalog or provider credentials. All movie and series entries
    // are loaded from administrator-managed M3U playlists.
    val REAL_M3U_CATALOG = emptyList<MovieItem>()

    // Dynamic Live M3U Parser
    fun parseM3uContent(content: String): List<MovieItem> {
        val results = mutableListOf<MovieItem>()
        try {
            val reader = BufferedReader(StringReader(content))
            var line: String? = reader.readLine()
            var currentTitle = ""
            var currentLogo = ""
            var currentGroup = "أفلام ومسلسلات"
            var count = 0

            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.startsWith("#EXTINF:")) {
                    // Extract tvg-logo
                    val logoMatch = Regex("""tvg-logo="([^"]*)"""").find(trimmed)
                    currentLogo = logoMatch?.groupValues?.get(1) ?: ""

                    // Extract group-title
                    val groupMatch = Regex("""group-title="([^"]*)"""").find(trimmed)
                    currentGroup = groupMatch?.groupValues?.get(1) ?: "أفلام ومسلسلات"

                    // Extract title (everything after the last comma)
                    val commaIdx = trimmed.lastIndexOf(',')
                    currentTitle = if (commaIdx >= 0 && commaIdx < trimmed.length - 1) {
                        trimmed.substring(commaIdx + 1).trim()
                    } else {
                        "فلم / مسلسل"
                    }
                } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                    if (currentTitle.isNotEmpty()) {
                        count++
                        val isSer = currentGroup.contains("مسلسل", ignoreCase = true) ||
                                    currentGroup.contains("series", ignoreCase = true) ||
                                    currentTitle.contains("حلقة", ignoreCase = true)
                        results.add(
                            MovieItem(
                                id = "m3u_$count",
                                title = currentTitle,
                                name = currentTitle,
                                poster = currentLogo.ifBlank { "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80" },
                                streamUrl = trimmed,
                                category = currentGroup,
                                isSeries = isSer,
                                year = "2024"
                            )
                        )
                    }
                    currentTitle = ""
                    currentLogo = ""
                }
                line = reader.readLine()
            }
        } catch (e: Exception) {
            Log.e(TAG, "M3U parse error: ${e.message}")
        }
        return results
    }

    suspend fun searchMovies(context: Context, query: String): List<MovieItem> = withContext(Dispatchers.IO) {
        // Purge the previous bundled/provider cache. Content is now administrator-managed only.
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_M3U_CACHE)
            .apply()
        emptyList()
    }

    private fun loadCachedMovies(context: Context): List<MovieItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_M3U_CACHE, null) ?: return emptyList()
        val list = mutableListOf<MovieItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    MovieItem(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        name = o.optString("name"),
                        poster = o.optString("poster"),
                        streamUrl = o.optString("streamUrl"),
                        category = o.optString("category"),
                        duration = o.optString("duration", "2:00:00"),
                        year = o.optString("year", "2024"),
                        isSeries = o.optBoolean("isSeries", false),
                        rating = o.optString("rating", "8.8")
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    private fun saveCachedMovies(context: Context, items: List<MovieItem>) {
        try {
            val arr = JSONArray()
            items.take(150).forEach { item ->
                val o = JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("name", item.name)
                    put("poster", item.poster)
                    put("streamUrl", item.streamUrl)
                    put("category", item.category)
                    put("duration", item.duration)
                    put("year", item.year)
                    put("isSeries", item.isSeries)
                    put("rating", item.rating)
                }
                arr.put(o)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_M3U_CACHE, arr.toString()).apply()
        } catch (_: Exception) {}
    }
}
