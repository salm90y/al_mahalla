package com.almahala.netplay.ui.compose

import android.content.Context
import android.util.Log
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object YouTubeSearchEngine {
    private const val TAG = "YouTubeSearchEngine"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val workerEdgeHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    // 1. Live Real-time YouTube Autocomplete Suggestions (Google Suggest API)
    suspend fun getLiveSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        try {
            val encodedQuery = URLEncoder.encode(q, "UTF-8")
            val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=ar&q=$encodedQuery"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36")
                .header("Accept-Language", "ar,en;q=0.9")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val jsonArray = JSONArray(body)
                if (jsonArray.length() > 1) {
                    val suggestionsArray = jsonArray.getJSONArray(1)
                    val result = mutableListOf<String>()
                    for (i in 0 until suggestionsArray.length()) {
                        val text = suggestionsArray.optString(i, "")
                        if (text.isNotEmpty()) {
                            result.add(text)
                        }
                    }
                    return@withContext result
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get live suggestions: ${e.message}")
        }
        return@withContext emptyList()
    }

    // 2. Live Real-time YouTube Search Results (+20-30 real videos without any restriction)
    suspend fun searchRealYouTube(query: String): List<YouTubeVideoItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty() || q == "الكل") return@withContext emptyList()

        // Strategy A: YouTube InnerTube JSON API (Fastest, direct JSON, no HTML parsing needed)
        try {
            val innerTubeResults = searchViaInnerTube(q)
            if (innerTubeResults.isNotEmpty()) {
                return@withContext innerTubeResults
            }
        } catch (e: Exception) {
            Log.w(TAG, "InnerTube search fallback triggered: ${e.message}")
        }

        // Strategy B: YouTube HTML search with multiline regex
        try {
            val htmlResults = searchViaHtml(q)
            if (htmlResults.isNotEmpty()) {
                return@withContext htmlResults
            }
        } catch (e: Exception) {
            Log.e(TAG, "HTML search failed: ${e.message}")
        }

        return@withContext emptyList()
    }

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var cachedVisitorFetchedAt: Long = 0L

    private fun getOrFetchVisitorData(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val existing = cachedVisitorData
        if (!forceRefresh && !existing.isNullOrBlank() && (now - cachedVisitorFetchedAt) < 10 * 60 * 1000L) {
            return existing
        }
        if (forceRefresh) {
            cachedVisitorData = null
            cachedVisitorFetchedAt = 0L
        }
        // Try official InnerTube visitor_id endpoint first
        try {
            val payload = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "ANDROID_VR")
                        put("clientVersion", "1.62.27")
                        put("hl", "ar")
                        put("gl", "IQ")
                    })
                })
            }
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip")
                .header("X-YouTube-Client-Name", "28")
                .header("X-YouTube-Client-Version", "1.62.27")
                .header("Content-Type", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val vd = JSONObject(body).optJSONObject("responseContext")?.optString("visitorData", "").orEmpty()
                    if (vd.isNotBlank()) {
                        cachedVisitorData = vd
                        cachedVisitorFetchedAt = now
                        return vd
                    }
                }
            }
        } catch (_: Exception) {}

        // Fallback: extract visitorData from nocookie embed HTML
        try {
            val req = Request.Builder()
                .url("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
                .header("Accept-Language", "ar,en;q=0.9")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    val m = Regex("\"visitorData\"\\s*:\\s*\"([^\"]+)\"").find(html)
                    val vd = m?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    if (vd.isNotBlank()) {
                        cachedVisitorData = vd
                        cachedVisitorFetchedAt = now
                        return vd
                    }
                }
            }
        } catch (_: Exception) {}

        return cachedVisitorData
    }

    private fun searchViaInnerTube(query: String): List<YouTubeVideoItem> {
        val url = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
        val visitorData = getOrFetchVisitorData()
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20250312.01.00")
                    put("hl", "ar")
                    put("gl", "IQ")
                    if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                })
            })
            put("query", query)
        }

        val requestBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val reqBuilder = Request.Builder()
            .url(url)
            .post(requestBody)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .header("Content-Type", "application/json")
            .header("Accept-Language", "ar,en;q=0.9")
            .header("Cookie", "PREF=hl=ar&gl=IQ; CONSENT=YES+cb")
        if (!visitorData.isNullOrBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string() ?: return emptyList()
            val json = JSONObject(body)
            return parseYouTubeInitialData(json)
        }
    }

    private fun searchViaHtml(query: String): List<YouTubeVideoItem> {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val url = "https://www.youtube.com/results?search_query=$encodedQuery"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .header("Accept-Language", "ar,en;q=0.9")
            .header("Cookie", "PREF=hl=ar&gl=IQ; CONSENT=YES+cb")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val html = response.body?.string() ?: return emptyList()

            // Support both single-line and multiline ytInitialData JSON
            val pattern = Regex("""ytInitialData\s*=\s*(\{[\s\S]+?\});\s*</script>""")
            val match = pattern.find(html)
            if (match != null) {
                val jsonStr = match.groupValues[1]
                val json = JSONObject(jsonStr)
                return parseYouTubeInitialData(json)
            }
        }
        return emptyList()
    }

    private fun parseYouTubeInitialData(json: JSONObject): List<YouTubeVideoItem> {
        val results = mutableListOf<YouTubeVideoItem>()
        try {
            val contents = json.optJSONObject("contents")
                ?.optJSONObject("twoColumnSearchResultsRenderer")
                ?.optJSONObject("primaryContents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents") ?: return emptyList()

            for (i in 0 until contents.length()) {
                val section = contents.optJSONObject(i)?.optJSONObject("itemSectionRenderer") ?: continue
                val items = section.optJSONArray("contents") ?: continue
                for (j in 0 until items.length()) {
                    val item = items.optJSONObject(j) ?: continue

                    // Direct video renderer
                    val v = item.optJSONObject("videoRenderer") ?: item.optJSONObject("compactVideoRenderer")
                    if (v != null) {
                        parseSingleVideo(v)?.let { results.add(it) }
                    }

                    // Shelf renderer (items inside shelves)
                    val shelfItems = item.optJSONObject("shelfRenderer")
                        ?.optJSONObject("content")
                        ?.optJSONObject("verticalListRenderer")
                        ?.optJSONArray("items")
                    if (shelfItems != null) {
                        for (k in 0 until shelfItems.length()) {
                            val subV = shelfItems.optJSONObject(k)?.optJSONObject("videoRenderer")
                            if (subV != null) {
                                parseSingleVideo(subV)?.let { results.add(it) }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing YouTube data: ${e.message}")
        }
        return results
    }

    private fun parseSingleVideo(v: JSONObject): YouTubeVideoItem? {
        val videoId = v.optString("videoId")
        if (videoId.isNullOrEmpty()) return null

        val titleObj = v.optJSONObject("title")
        val title = titleObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: titleObj?.optString("simpleText") ?: "فيديو يوتيوب"

        val ownerObj = v.optJSONObject("ownerText") ?: v.optJSONObject("shortBylineText")
        val channel = ownerObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: ownerObj?.optString("simpleText") ?: "قناة يوتيوب"

        val lengthObj = v.optJSONObject("lengthText")
        val duration = lengthObj?.optString("simpleText") ?: "فيديو"

        val viewObj = v.optJSONObject("viewCountText")
        val views = viewObj?.optString("simpleText")
            ?: viewObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            ?: "مشاهدات عالية"

        val pubObj = v.optJSONObject("publishedTimeText")
        val time = pubObj?.optString("simpleText") ?: "مؤخراً"

        val thumbUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        return YouTubeVideoItem(
            id = videoId,
            title = title,
            channelTitle = channel,
            duration = duration,
            viewCount = views,
            publishedTime = time,
            thumbnailUrl = thumbUrl,
            category = "يوتيوب",
            isLive = duration.contains("بث") || duration.contains("مباشر") || duration.contains("Live", ignoreCase = true)
        )
    }

    data class ResolvedYouTubeStream(
        val url: String,
        val userAgent: String,
        val isHls: Boolean,
        val qualityLabel: String = "",
        val fallbackProxyUrl: String = ""
    )

    private data class CachedStreamEntry(
        val stream: ResolvedYouTubeStream,
        val cachedAtMs: Long
    )

    private const val STREAM_CACHE_TTL_MS = 20 * 60 * 1000L
    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, CachedStreamEntry>()
    private val inFlightResolves = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<ResolvedYouTubeStream?>>()

    private val fastPlayerHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    private val fastProbeHttpClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .callTimeout(3500, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    fun invalidateCachedStream(videoId: String) {
        val cleanId = videoId.trim()
        if (cleanId.isNotEmpty()) {
            streamCache.remove(cleanId)
        }
    }

    private data class InnerTubePlayerClient(
        val clientName: String,
        val clientVersion: String,
        val clientIdHeader: String,
        val userAgent: String,
        val osName: String? = null,
        val osVersion: String? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: Int? = null,
        val includeThirdPartyEmbed: Boolean = false
    )

    suspend fun resolveDirectStreamUrl(
        videoId: String,
        youtubeCookies: String? = null
    ): ResolvedYouTubeStream? = resolveDirectStreamUrl(null, videoId, youtubeCookies)

    // 3. Resolve a direct playable stream URL quickly via parallel client races + cache + Worker Edge
    suspend fun resolveDirectStreamUrl(
        context: Context?,
        videoId: String,
        youtubeCookies: String? = null
    ): ResolvedYouTubeStream? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return@withContext null

        val cached = streamCache[cleanId]
        if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS) {
            return@withContext cached.stream
        }

        val existingInFlight = inFlightResolves[cleanId]
        if (existingInFlight != null) {
            return@withContext try {
                existingInFlight.await()
            } catch (_: Throwable) {
                null
            }
        }

        val deferred = kotlinx.coroutines.CompletableDeferred<ResolvedYouTubeStream?>()
        val raced = inFlightResolves.putIfAbsent(cleanId, deferred)
        if (raced != null) {
            return@withContext try {
                raced.await()
            } catch (_: Throwable) {
                null
            }
        }

        try {
            val resolved = resolveDirectStreamUrlInternal(context, cleanId, youtubeCookies)
            if (resolved != null) {
                streamCache[cleanId] = CachedStreamEntry(resolved, System.currentTimeMillis())
            }
            deferred.complete(resolved)
            resolved
        } catch (t: Throwable) {
            deferred.complete(null)
            null
        } finally {
            inFlightResolves.remove(cleanId, deferred)
        }
    }

    private suspend fun resolveDirectStreamUrlInternal(
        context: Context?,
        cleanId: String,
        youtubeCookies: String?
    ): ResolvedYouTubeStream? = coroutineScope {
        val visitorData = cachedVisitorData ?: getOrFetchVisitorData(forceRefresh = false)
        val rawCookies = youtubeCookies?.trim().orEmpty()
        val sapisidHash = if (rawCookies.isNotEmpty()) computeSapisidHash(rawCookies) else null
        // NEVER send unauthenticated/bot-flagged WebView cookies to mobile/VR InnerTube APIs
        val authenticatedCookies = if (sapisidHash != null) rawCookies else null

        val tier1Clients = listOf(
            InnerTubePlayerClient(
                clientName = "ANDROID_VR",
                clientVersion = "1.62.27",
                clientIdHeader = "28",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                osName = "Android",
                osVersion = "12L",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                androidSdkVersion = 32
            ),
            InnerTubePlayerClient(
                clientName = "IOS",
                clientVersion = "20.11.6",
                clientIdHeader = "5",
                userAgent = "com.google.ios.youtube/20.11.6 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2"
            ),
            InnerTubePlayerClient(
                clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                clientVersion = "2.0",
                clientIdHeader = "85",
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                includeThirdPartyEmbed = true
            )
        )

        val tier2Clients = buildList {
            add(
                InnerTubePlayerClient(
                    clientName = "ANDROID_VR",
                    clientVersion = "1.60.19",
                    clientIdHeader = "28",
                    userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                    osName = "Android",
                    osVersion = "12L",
                    deviceMake = "Oculus",
                    deviceModel = "Quest 3",
                    androidSdkVersion = 32
                )
            )
            add(
                InnerTubePlayerClient(
                    clientName = "WEB_EMBEDDED_PLAYER",
                    clientVersion = "1.20250312.01.00",
                    clientIdHeader = "56",
                    userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
                    includeThirdPartyEmbed = true
                )
            )
            add(
                InnerTubePlayerClient(
                    clientName = "ANDROID",
                    clientVersion = "20.14.43",
                    clientIdHeader = "3",
                    userAgent = "com.google.android.youtube/20.14.43 (Linux; U; Android 15) gzip",
                    osName = "Android",
                    osVersion = "15",
                    androidSdkVersion = 35
                )
            )
            if (sapisidHash != null) {
                add(
                    InnerTubePlayerClient(
                        clientName = "WEB",
                        clientVersion = "2.20250312.01.00",
                        clientIdHeader = "1",
                        userAgent = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
                    )
                )
            }
        }

        // Launch Worker Edge resolver independently so it is NOT killed at 2.2s while still fetching
        val workerEdgeDeferred: CompletableDeferred<ResolvedYouTubeStream?>? = if (context != null) {
            CompletableDeferred<ResolvedYouTubeStream?>().also { edgeOut ->
                launch {
                    val res = try {
                        resolveViaWorkerEdge(context, cleanId)
                    } catch (_: Throwable) {
                        null
                    }
                    edgeOut.complete(res)
                }
            }
        } else null

        // Race Tier 1 InnerTube clients concurrently
        val winner = CompletableDeferred<ResolvedYouTubeStream?>()
        val tasks = mutableListOf<Job>()
        val remaining = java.util.concurrent.atomic.AtomicInteger(tier1Clients.size + if (workerEdgeDeferred != null) 1 else 0)

        for (client in tier1Clients) {
            tasks.add(
                launch {
                    val res = try {
                        fetchPlayerStreamForClient(cleanId, client, authenticatedCookies, sapisidHash, visitorData).stream
                    } catch (_: Throwable) {
                        null
                    }
                    if (res != null) {
                        winner.complete(res)
                    } else if (remaining.decrementAndGet() == 0) {
                        winner.complete(null)
                    }
                }
            )
        }
        if (workerEdgeDeferred != null) {
            tasks.add(
                launch {
                    val res = workerEdgeDeferred.await()
                    if (res != null) {
                        winner.complete(res)
                    } else if (remaining.decrementAndGet() == 0) {
                        winner.complete(null)
                    }
                }
            )
        }

        val firstWinner = withTimeoutOrNull(4500L) { winner.await() }
        tasks.forEach { it.cancel() }
        if (firstWinner != null) {
            return@coroutineScope firstWinner
        }

        // Tier 2 fast parallel fallback with refreshed visitorData (while Worker Edge keeps running if still in-flight!)
        val freshVisitor = getOrFetchVisitorData(forceRefresh = true)
        val tier2Winner = CompletableDeferred<ResolvedYouTubeStream?>()
        val tier2Remaining = java.util.concurrent.atomic.AtomicInteger(tier2Clients.size + if (workerEdgeDeferred != null) 1 else 0)
        val tier2Tasks = tier2Clients.map { client ->
            launch {
                val res = try {
                    fetchPlayerStreamForClient(cleanId, client, authenticatedCookies, sapisidHash, freshVisitor).stream
                } catch (_: Throwable) {
                    null
                }
                if (res != null) {
                    tier2Winner.complete(res)
                } else if (tier2Remaining.decrementAndGet() == 0) {
                    tier2Winner.complete(null)
                }
            }
        }.toMutableList()
        if (workerEdgeDeferred != null) {
            tier2Tasks.add(
                launch {
                    val res = workerEdgeDeferred.await()
                    if (res != null) {
                        tier2Winner.complete(res)
                    } else if (tier2Remaining.decrementAndGet() == 0) {
                        tier2Winner.complete(null)
                    }
                }
            )
        }
        val secondWinner = withTimeoutOrNull(5500L) { tier2Winner.await() }
        tier2Tasks.forEach { it.cancel() }
        if (secondWinner != null) {
            return@coroutineScope secondWinner
        }
        // Final chance: wait briefly for Worker Edge relay which bypasses phone IP bot checks
        return@coroutineScope if (workerEdgeDeferred != null) {
            withTimeoutOrNull(3500L) { workerEdgeDeferred.await() }
        } else null
    }

    private fun resolveViaWorkerEdge(context: Context, videoId: String): ResolvedYouTubeStream? {
        return try {
            val baseUrl = CloudflareClient.getBaseUrl(context)
            val req = Request.Builder()
                .url("$baseUrl/api/youtube/resolve?v=${URLEncoder.encode(videoId, "UTF-8")}")
                .get()
                .build()
            workerEdgeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string() ?: return null)
                if (!json.optBoolean("success", false)) return null
                val directUrl = json.optString("directUrl", "").trim()
                val proxyUrl = json.optString("proxyUrl", "").trim()
                val ua = json.optString("userAgent", "Mozilla/5.0").ifBlank { "Mozilla/5.0" }
                val isHls = json.optBoolean("isHls", false)
                val qLabel = json.optString("qualityLabel", "HD")

                // Prefer directUrl ONLY when it probes cleanly; otherwise return Worker proxyUrl immediately
                // (Google often binds googlevideo directUrls to the Worker IP, so proxyUrl always bypasses bot/IP blocks)
                if (directUrl.isNotBlank() && !isHls && probeStreamPlayable(directUrl, ua, isHls)) {
                    return ResolvedYouTubeStream(
                        url = directUrl,
                        userAgent = ua,
                        isHls = isHls,
                        qualityLabel = qLabel,
                        fallbackProxyUrl = proxyUrl
                    )
                }
                if (proxyUrl.isNotBlank()) {
                    return ResolvedYouTubeStream(
                        url = proxyUrl,
                        userAgent = ua,
                        isHls = isHls,
                        qualityLabel = qLabel,
                        fallbackProxyUrl = proxyUrl
                    )
                }
                if (directUrl.isNotBlank()) {
                    return ResolvedYouTubeStream(
                        url = directUrl,
                        userAgent = ua,
                        isHls = isHls,
                        qualityLabel = qLabel,
                        fallbackProxyUrl = proxyUrl
                    )
                }
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Worker YouTube resolve fallback warning: ${e.message}")
            null
        }
    }

    private fun extractCookieValue(cookies: String, key: String): String? {
        return cookies.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter("=")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun computeSapisidHash(cookies: String, origin: String = "https://www.youtube.com"): String? {
        val sapisid = extractCookieValue(cookies, "SAPISID")
            ?: extractCookieValue(cookies, "__Secure-3PAPISID")
            ?: extractCookieValue(cookies, "__Secure-1PAPISID")
            ?: return null
        val timestamp = System.currentTimeMillis() / 1000L
        val input = "$timestamp $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val sha1Hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${timestamp}_${sha1Hex}"
    }

    private data class ClientAttemptResult(
        val stream: ResolvedYouTubeStream? = null,
        val botBlocked: Boolean = false
    )

    private fun fetchPlayerStreamForClient(
        videoId: String,
        client: InnerTubePlayerClient,
        cookies: String?,
        sapisidHash: String?,
        visitorData: String?
    ): ClientAttemptResult {
        val url = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        val clientJson = JSONObject().apply {
            put("clientName", client.clientName)
            put("clientVersion", client.clientVersion)
            put("hl", "ar")
            put("gl", "IQ")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
            client.osName?.let { put("osName", it) }
            client.osVersion?.let { put("osVersion", it) }
            client.deviceMake?.let { put("deviceMake", it) }
            client.deviceModel?.let { put("deviceModel", it) }
            client.androidSdkVersion?.let { put("androidSdkVersion", it) }
        }
        val contextJson = JSONObject().apply {
            put("client", clientJson)
            if (client.includeThirdPartyEmbed) {
                put("thirdParty", JSONObject().apply {
                    put("embedUrl", "https://www.youtube-nocookie.com/")
                })
            }
        }
        val payload = JSONObject().apply {
            put("context", contextJson)
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val reqBuilder = Request.Builder()
            .url(url)
            .post(body)
            .header("User-Agent", client.userAgent)
            .header("X-YouTube-Client-Name", client.clientIdHeader)
            .header("X-YouTube-Client-Version", client.clientVersion)
            .header("Origin", "https://www.youtube.com")
            .header("X-Origin", "https://www.youtube.com")
            .header("Content-Type", "application/json")
            .header("Accept-Language", "ar,en;q=0.9")

        if (!visitorData.isNullOrBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        }
        if (!cookies.isNullOrBlank()) {
            reqBuilder.header("Cookie", cookies)
        }
        if (!sapisidHash.isNullOrBlank()) {
            reqBuilder.header("Authorization", sapisidHash)
        }

        fastPlayerHttpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return ClientAttemptResult()
            val raw = response.body?.string() ?: return ClientAttemptResult()
            val json = JSONObject(raw)
            val playability = json.optJSONObject("playabilityStatus")
            val status = playability?.optString("status") ?: ""
            if (!status.equals("OK", ignoreCase = true)) {
                val reason = playability?.optString("reason").orEmpty()
                val blocked = status.equals("LOGIN_REQUIRED", ignoreCase = true) ||
                    reason.contains("bot", ignoreCase = true) ||
                    reason.contains("Sign in", ignoreCase = true)
                return ClientAttemptResult(botBlocked = blocked)
            }

            val streamingData = json.optJSONObject("streamingData") ?: return ClientAttemptResult()
            val candidates = mutableListOf<ResolvedYouTubeStream>()

            val formats = streamingData.optJSONArray("formats")
            if (formats != null) {
                val mp4Items = mutableListOf<Pair<Int, ResolvedYouTubeStream>>()
                for (i in 0 until formats.length()) {
                    val fmt = formats.optJSONObject(i) ?: continue
                    val streamUrl = fmt.optString("url", "")
                    if (streamUrl.isBlank()) continue
                    val mime = fmt.optString("mimeType", "")
                    if (!mime.contains("video/mp4", ignoreCase = true)) continue
                    val itag = fmt.optInt("itag", 0)
                    val qLabel = fmt.optString("qualityLabel", "")
                    val score = when (itag) {
                        22 -> 100 // 720p muxed MP4
                        18 -> 80  // 360p muxed MP4
                        else -> if (fmt.optInt("audioChannels", 0) > 0) 60 else 10
                    }
                    if (score > 10) {
                        mp4Items.add(score to ResolvedYouTubeStream(streamUrl, client.userAgent, isHls = false, qualityLabel = qLabel))
                    }
                }
                mp4Items.sortedByDescending { it.first }.forEach { candidates.add(it.second) }
            }

            val hlsUrl = streamingData.optString("hlsManifestUrl", "")
            if (hlsUrl.isNotBlank()) {
                candidates.add(ResolvedYouTubeStream(hlsUrl, client.userAgent, isHls = true, qualityLabel = "HLS"))
            }

            for (candidate in candidates) {
                if (probeStreamPlayable(candidate.url, candidate.userAgent, candidate.isHls)) {
                    return ClientAttemptResult(stream = candidate)
                }
            }
        }
        return ClientAttemptResult()
    }

    private fun probeStreamPlayable(streamUrl: String, userAgent: String, isHls: Boolean): Boolean {
        return try {
            val reqBuilder = Request.Builder()
                .url(streamUrl)
                .get()
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
            if (!isHls) {
                reqBuilder.header("Range", "bytes=0-1023")
            }
            fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                resp.code in 200..299
            }
        } catch (_: Exception) {
            false
        }
    }
}
