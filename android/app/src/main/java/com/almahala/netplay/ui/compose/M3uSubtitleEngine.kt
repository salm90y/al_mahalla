package com.almahala.netplay.ui.compose

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import com.almahala.netplay.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.min

data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String
)

enum class SubtitleFontOption(val id: String, val label: String) {
    TAJAWAL_BOLD("tajawal_bold", "تجوال عريض"),
    TAJAWAL_MEDIUM("tajawal_medium", "تجوال متوسط"),
    TAJAWAL_REGULAR("tajawal_regular", "تجوال عادي"),
    TAJAWAL_BLACK("tajawal_black", "تجوال سميك"),
    SANS_SERIF("sans", "نظامي"),
    SERIF("serif", "كلاسيكي"),
    MONOSPACE("mono", "تقني"),
    CURSIVE("cursive", "فني");

    fun toComposeFontFamily(): FontFamily = when (this) {
        TAJAWAL_REGULAR -> FontFamily(Font(R.font.tajawal_regular))
        TAJAWAL_MEDIUM -> FontFamily(Font(R.font.tajawal_medium))
        TAJAWAL_BOLD -> FontFamily(Font(R.font.tajawal_bold))
        TAJAWAL_BLACK -> FontFamily(Font(R.font.tajawal_black))
        SANS_SERIF -> FontFamily.SansSerif
        SERIF -> FontFamily.Serif
        MONOSPACE -> FontFamily.Monospace
        CURSIVE -> FontFamily.Cursive
    }

    companion object {
        fun fromId(id: String?): SubtitleFontOption =
            values().firstOrNull { it.id == id } ?: TAJAWAL_BOLD
    }
}

enum class SubtitleAlignOption(val id: String, val label: String) {
    RIGHT("right", "يمين"),
    CENTER("center", "وسط"),
    LEFT("left", "يسار");

    fun toTextAlign(): TextAlign = when (this) {
        RIGHT -> TextAlign.Right
        CENTER -> TextAlign.Center
        LEFT -> TextAlign.Left
    }

    companion object {
        fun fromId(id: String?): SubtitleAlignOption =
            values().firstOrNull { it.id == id } ?: CENTER
    }
}

data class SubtitleStyleConfig(
    val fontOption: SubtitleFontOption = SubtitleFontOption.TAJAWAL_BOLD,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val fontSizeSp: Float = 14.5f,
    val isBold: Boolean = true,
    val isItalic: Boolean = false,
    val outlineDp: Float = 1.6f,
    val outlineColorArgb: Long = 0xFF000000L,
    val textOpacity: Float = 1.0f,
    val bgColorArgb: Long = 0xFF000000L,
    val bgOpacity: Float = 0.56f,
    val cornerRadiusDp: Float = 8f,
    val paddingHorizontalDp: Float = 10f,
    val paddingVerticalDp: Float = 4f,
    val maxWidthFraction: Float = 0.92f,
    val bottomOffsetDp: Float = 12f,
    val alignment: SubtitleAlignOption = SubtitleAlignOption.CENTER,
    val lineSpacingMultiplier: Float = 1.22f,
    val autoFetchEnabled: Boolean = true,
    val syncWithRoom: Boolean = true
) {
    fun textColor(): Color = Color(textColorArgb).copy(alpha = textOpacity.coerceIn(0.2f, 1f))
    fun bgColor(): Color = Color(bgColorArgb).copy(alpha = bgOpacity.coerceIn(0f, 1f))
    fun outlineColor(): Color = Color(outlineColorArgb).copy(alpha = (textOpacity * 0.95f).coerceIn(0f, 1f))
}

data class ParsedMediaIdentity(
    val rawTitle: String,
    val cleanTitle: String,
    val searchQueries: List<String>,
    val year: Int?,
    val season: Int?,
    val episode: Int?,
    val isSeries: Boolean,
    val imdbId: String?,
    val releaseHints: Set<String>
)

data class MediaSearchMatch(
    val imdbId: String,
    val title: String,
    val year: Int?,
    val isSeries: Boolean,
    val posterUrl: String = "",
    val score: Int = 0
)

data class SubtitleTrackCandidate(
    val id: String,
    val label: String,
    val sourceName: String,
    val lang: String,
    val isArabic: Boolean,
    val url: String,
    val releaseName: String = "",
    val matchScore: Int = 0,
    val scoreReason: String = "",
    val isEmbeddedHls: Boolean = false
)

data class SubtitleSyncAdvice(
    val subtitleDurationSec: Float,
    val videoDurationSec: Float,
    val recommendedScale: Float,
    val ratioLabel: String,
    val isMismatchDetected: Boolean,
    val message: String
)

data class ActiveCueWindow(
    val text: String,
    val nextBoundaryInMs: Long
)

object M3uSubtitlePreferences {
    private const val PREF_NAME = "almahala_m3u_subtitles_prefs"

    fun load(context: Context): SubtitleStyleConfig {
        val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return SubtitleStyleConfig(
            fontOption = SubtitleFontOption.fromId(sp.getString("font_id", SubtitleFontOption.TAJAWAL_BOLD.id)),
            textColorArgb = sp.getLong("text_color", 0xFFFFFFFFL),
            fontSizeSp = sp.getFloat("font_size", 14.5f).coerceIn(10f, 30f),
            isBold = sp.getBoolean("is_bold", true),
            isItalic = sp.getBoolean("is_italic", false),
            outlineDp = sp.getFloat("outline_dp", 1.6f).coerceIn(0f, 4f),
            outlineColorArgb = sp.getLong("outline_color", 0xFF000000L),
            textOpacity = sp.getFloat("text_opacity", 1.0f).coerceIn(0.25f, 1.0f),
            bgColorArgb = sp.getLong("bg_color", 0xFF000000L),
            bgOpacity = sp.getFloat("bg_opacity", 0.56f).coerceIn(0.0f, 1.0f),
            cornerRadiusDp = sp.getFloat("corner_radius", 8f).coerceIn(0f, 22f),
            paddingHorizontalDp = sp.getFloat("pad_h", 10f).coerceIn(2f, 24f),
            paddingVerticalDp = sp.getFloat("pad_v", 4f).coerceIn(1f, 16f),
            maxWidthFraction = sp.getFloat("max_w", 0.92f).coerceIn(0.50f, 0.98f),
            bottomOffsetDp = sp.getFloat("bottom_offset", 12f).coerceIn(0f, 110f),
            alignment = SubtitleAlignOption.fromId(sp.getString("alignment", SubtitleAlignOption.CENTER.id)),
            lineSpacingMultiplier = sp.getFloat("line_spacing", 1.22f).coerceIn(1.0f, 1.7f),
            autoFetchEnabled = sp.getBoolean("auto_fetch", true),
            syncWithRoom = sp.getBoolean("sync_room", true)
        )
    }

    fun save(context: Context, style: SubtitleStyleConfig) {
        val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit()
            .putString("font_id", style.fontOption.id)
            .putLong("text_color", style.textColorArgb)
            .putFloat("font_size", style.fontSizeSp)
            .putBoolean("is_bold", style.isBold)
            .putBoolean("is_italic", style.isItalic)
            .putFloat("outline_dp", style.outlineDp)
            .putLong("outline_color", style.outlineColorArgb)
            .putFloat("text_opacity", style.textOpacity)
            .putLong("bg_color", style.bgColorArgb)
            .putFloat("bg_opacity", style.bgOpacity)
            .putFloat("corner_radius", style.cornerRadiusDp)
            .putFloat("pad_h", style.paddingHorizontalDp)
            .putFloat("pad_v", style.paddingVerticalDp)
            .putFloat("max_w", style.maxWidthFraction)
            .putFloat("bottom_offset", style.bottomOffsetDp)
            .putString("alignment", style.alignment.id)
            .putFloat("line_spacing", style.lineSpacingMultiplier)
            .putBoolean("auto_fetch", style.autoFetchEnabled)
            .putBoolean("sync_room", style.syncWithRoom)
            .apply()
    }

    fun loadEnabled(context: Context): Boolean {
        val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return sp.getBoolean("subtitles_enabled", true)
    }

    fun saveEnabled(context: Context, enabled: Boolean) {
        val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().putBoolean("subtitles_enabled", enabled).apply()
    }
}

object SubtitleSmartEngine {
    private const val TAG = "M3uSubtitleEngine"
    private const val RLM = "\u200F"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(14, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val knownNoiseTokens = listOf(
        // Arabic streaming site junk
        "مشاهدة فيلم", "مشاهدة مسلسل", "مشاهدة انمي", "مشاهدة حلقة", "مشاهدة",
        "تحميل فيلم", "تحميل مسلسل", "تحميل ومشاهدة", "تحميل مباشر", "تحميل",
        "مترجم اون لاين", "مترجمة اون لاين", "مترجم كامل", "مترجمة كاملة",
        "مترجم عربي", "مترجم", "مترجمة", "مدبلج", "مدبلجة", "كامل", "كاملة",
        "اون لاين", "اونلاين", "أون لاين", "أونلاين", "بجودة عالية", "بجوده عاليه",
        "جودة عالية", "بدون اعلانات", "نسخة أصلية", "نسخة اصلية", "حصريا", "حصرياً",
        "فيلم", "فلم", "مسلسل", "انمي", "أنمي", "عرب سيد", "عربسيد", "ماي سيما",
        "ايجي بست", "إيجي بست", "فاصل اعلاني", "فاصل إعلاني", "اكوام", "أكوام",
        "سيما كلوب", "سيما فور يو", "سيما فور اب", "سيما ناو", "توب سينما", "شاهد فور يو",
        "لاروزا", "ايموشن", "بث مباشر", "سيرفر", "السيرفر", "تحديث", "مشغل",
        // English streaming / release junk
        "watch online free", "watch online", "full movie", "hd online", "stream online",
        "free download", "direct download", "english subtitles", "arabic subtitles",
        "subtitled", "egybest", "mycima", "wecima", "faselhd", "akwam", "arabseed",
        "cimaclub", "cima4u", "cima4up", "cimanow", "topcinema", "shahid4u", "laroza",
        "fmovies", "123movies", "putlocker", "soap2day", "yesmovies", "flixtor",
        "hdtv", "hdrip", "webrip", "web-dl", "webdl", "bluray", "blu-ray", "bdrip",
        "brrip", "dvdrip", "dvdscr", "hdcam", "camrip", "telesync", "remux", "proper",
        "repack", "extended", "unrated", "directors cut", "imax", "nf", "amzn", "dsnp",
        "atvp", "hmax", "hulu", "yts", "yify", "rarbg", "evo", "psa", "ntg", "tgx",
        "x264", "x265", "h264", "h265", "hevc", "avc", "aac", "ac3", "dts", "ddp5",
        "dd5", "5.1", "7.1", "10bit", "hdr", "hdr10", "dv", "2160p", "1440p", "1080p",
        "720p", "480p", "360p", "4k", "uhd", "fhd", "hd", "sd", "mp4", "mkv", "m3u8",
        "avi", "webm", "dual audio", "multi", "esub", "msub", "dubbed", "subbed"
    )

    private val releaseHintKeywords = setOf(
        "bluray", "bdrip", "brrip", "web-dl", "webdl", "webrip", "hdrip", "hdtv",
        "dvdrip", "remux", "2160p", "1080p", "720p", "480p", "x264", "x265", "hevc",
        "yts", "yify", "rarbg", "psa", "evo", "ntg", "amzn", "nf", "dsnp", "atvp",
        "extended", "unrated", "imax", "proper", "repack"
    )

    private val knownFpsRatios = listOf(
        0.95904f to "25→23.976 fps",
        1.04271f to "23.976→25 fps",
        0.96000f to "25→24 fps",
        1.04167f to "24→25 fps",
        0.99900f to "24→23.976 fps",
        1.00100f to "23.976→24 fps"
    )

    fun extractIdentity(rawTitle: String, streamUrl: String = ""): ParsedMediaIdentity {
        val combinedRaw = listOf(rawTitle, extractTitleFromUrl(streamUrl))
            .filter { it.isNotBlank() }
            .joinToString(" | ")

        // 1. Check explicit IMDb ID
        val imdbId = Regex("""\b(tt\d{7,8})\b""", RegexOption.IGNORE_CASE)
            .find("$rawTitle $streamUrl")?.groupValues?.getOrNull(1)?.lowercase()

        // 2. Detect Season / Episode (Arabic or English)
        var season: Int? = null
        var episode: Int? = null
        val sePatterns = listOf(
            Regex("""[Ss](\d{1,2})[\s._-]*[Ee](\d{1,3})"""),
            Regex("""\b(\d{1,2})x(\d{1,3})\b""", RegexOption.IGNORE_CASE),
            Regex("""Season\s*(\d{1,2})\s*Episode\s*(\d{1,3})""", RegexOption.IGNORE_CASE),
            Regex("""الموسم\s*(\d{1,2}).*?الحلقة\s*(\d{1,3})""")
        )
        for (p in sePatterns) {
            val m = p.find(combinedRaw)
            if (m != null) {
                season = m.groupValues[1].toIntOrNull()
                episode = m.groupValues[2].toIntOrNull()
                break
            }
        }
        if (episode == null) {
            val epOnly = Regex("""(?:Episode|Ep|الحلقة)\s*(\d{1,3})""", RegexOption.IGNORE_CASE).find(combinedRaw)
            if (epOnly != null) {
                episode = epOnly.groupValues[1].toIntOrNull()
                if (season == null) season = 1
            }
        }
        val isSeries = (season != null && episode != null) ||
            combinedRaw.contains("مسلسل") ||
            combinedRaw.contains("الحلقة") ||
            combinedRaw.contains("Season ", ignoreCase = true)

        // 3. Extract release hints from title & URL
        val lowerAll = "$rawTitle $streamUrl".lowercase()
        val hints = releaseHintKeywords.filter { lowerAll.contains(it) }.toSet()

        // 4. Extract release year (1920..2030)
        val yearMatch = Regex("""(?:^|[\s._(\[-])((?:19[2-9]\d|20[0-3]\d))(?:[\s._)\]-]|$)""")
            .findAll(rawTitle.ifBlank { combinedRaw })
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull()

        // 5. Pick the best title segment & clean it aggressively
        val candidates = mutableListOf<String>()
        rawTitle.split('|', '—', '–', '•', '»', '«', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { seg ->
                val cleaned = cleanTitleSegment(seg, yearMatch)
                if (cleaned.length >= 2) candidates.add(cleaned)
            }

        val urlTitle = extractTitleFromUrl(streamUrl)
        if (urlTitle.isNotBlank()) {
            val cleanedUrl = cleanTitleSegment(urlTitle, yearMatch)
            if (cleanedUrl.length >= 2) candidates.add(cleanedUrl)
        }

        val englishFocused = candidates.mapNotNull { c ->
            val lat = extractDominantLatinPhrase(c)
            lat?.takeIf { it.length >= 2 }
        }

        val primaryCleaned = cleanTitleSegment(rawTitle, yearMatch).ifBlank {
            englishFocused.firstOrNull().orEmpty()
        }.ifBlank {
            candidates.firstOrNull().orEmpty()
        }.ifBlank {
            rawTitle.trim()
        }

        val queryList = LinkedHashSet<String>()
        englishFocused.forEach { queryList.add(it) }
        if (primaryCleaned.isNotBlank()) queryList.add(primaryCleaned)
        candidates.forEach { queryList.add(it) }

        // Add trimmed first 3 words variant for long messy titles
        englishFocused.firstOrNull()?.split(Regex("""\s+"""))?.let { words ->
            if (words.size >= 4) queryList.add(words.take(3).joinToString(" "))
            if (words.size >= 3) queryList.add(words.take(2).joinToString(" "))
        }

        return ParsedMediaIdentity(
            rawTitle = rawTitle,
            cleanTitle = englishFocused.firstOrNull() ?: primaryCleaned,
            searchQueries = queryList.map { it.trim() }.filter { it.length >= 2 }.take(6),
            year = yearMatch,
            season = season,
            episode = episode,
            isSeries = isSeries,
            imdbId = imdbId,
            releaseHints = hints
        )
    }

    private fun extractTitleFromUrl(streamUrl: String): String {
        if (streamUrl.isBlank()) return ""
        return runCatching {
            val path = streamUrl.substringBefore('?').substringBefore('#')
            val last = path.substringAfterLast('/')
                .replace(Regex("""\.(mp4|mkv|webm|m3u8|ts|avi|flv)$""", RegexOption.IGNORE_CASE), "")
            val parent = path.substringBeforeLast('/').substringAfterLast('/')
            val generic = setOf("index", "master", "playlist", "video", "stream", "play", "hls", "v", "live", "chunklist", "manifest", "embed")
            val chosen = if (last.lowercase() in generic || last.length < 4 || last.all { it.isDigit() }) {
                if (parent.lowercase() !in generic && parent.length >= 4 && !parent.all { it.isDigit() }) parent else ""
            } else {
                last
            }
            java.net.URLDecoder.decode(chosen, "UTF-8")
                .replace('.', ' ')
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
        }.getOrDefault("")
    }

    private fun cleanTitleSegment(input: String, year: Int?): String {
        var s = input
            .replace(Regex("""\.(mp4|mkv|webm|m3u8|ts|avi|srt|vtt)$""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""[_\.]+"""), " ")
            .replace(Regex("""\[[^\]]*\]"""), " ")
            .replace(Regex("""\{[^}]*\}"""), " ")
            .replace(Regex("""[Ss]\d{1,2}\s*[Ee]\d{1,3}.*$"""), " ")
            .replace(Regex("""الموسم\s*\d+.*$"""), " ")
            .replace(Regex("""الحلقة\s*\d+.*$"""), " ")
            .replace(Regex("""Episode\s*\d+.*$""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\(\s*\d{4}\s*\)"""), " ")

        if (year != null) {
            s = s.replace(Regex("""\b$year\b.*$"""), " ")
        }

        // Remove known Arabic/English boilerplate tokens (longest first!)
        val sortedNoise = knownNoiseTokens.sortedByDescending { it.length }
        for (noise in sortedNoise) {
            val pattern = if (noise.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                Regex("""\b${Regex.escape(noise)}\b""", RegexOption.IGNORE_CASE)
            } else {
                Regex(Regex.escape(noise))
            }
            s = s.replace(pattern, " ")
        }

        s = s.replace(Regex("""[^\p{L}\p{N}\s:'&!-]"""), " ")
            .replace(Regex("""\s+-\s*$"""), "")
            .replace(Regex("""^\s*-\s+"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return s
    }

    private fun extractDominantLatinPhrase(text: String): String? {
        val matches = Regex("""[A-Za-z0-9][A-Za-z0-9:'&!\s-]{1,}""").findAll(text)
            .map { it.value.trim() }
            .filter { cand ->
                val letters = cand.count { it.isLetter() }
                letters >= 2 && cand.lowercase() !in releaseHintKeywords
            }
            .sortedByDescending { it.count { ch -> ch.isLetter() } }
            .toList()
        return matches.firstOrNull()?.replace(Regex("""\s{2,}"""), " ")?.trim()
    }

    fun searchMediaMatches(
        query: String,
        yearHint: Int?,
        preferSeries: Boolean
    ): List<MediaSearchMatch> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val encoded = try { URLEncoder.encode(q, "UTF-8") } catch (_: Exception) { return emptyList() }
        val results = LinkedHashMap<String, MediaSearchMatch>()

        // 1. Stremio Cinemeta v3 (free, no API key)
        val types = if (preferSeries) listOf("series", "movie") else listOf("movie", "series")
        for (type in types) {
            val url = "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
            val body = httpGetString(url) ?: continue
            runCatching {
                val metas = JSONObject(body).optJSONArray("metas") ?: return@runCatching
                for (i in 0 until min(metas.length(), 10)) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("imdb_id").ifBlank { m.optString("id") }.trim()
                    if (!id.startsWith("tt")) continue
                    val name = m.optString("name").trim()
                    if (name.isBlank()) continue
                    val relYear = parseYear(m.optString("releaseInfo").ifBlank { m.optString("year") })
                    val poster = m.optString("poster").trim()
                    val isSer = m.optString("type").equals("series", true) || type == "series"
                    val score = scoreMediaMatch(q, name, yearHint, relYear, preferSeries, isSer)
                    val prev = results[id]
                    if (prev == null || score > prev.score) {
                        results[id] = MediaSearchMatch(id, name, relYear, isSer, poster, score)
                    }
                }
            }
        }

        // 2. IMDb Suggestion API (ultra-fast fallback, handles Arabic/fuzzy titles)
        val imdbSugUrl = "https://v3.sg.media-imdb.com/suggestion/x/$encoded.json"
        httpGetString(imdbSugUrl)?.let { body ->
            runCatching {
                val arr = JSONObject(body).optJSONArray("d") ?: return@runCatching
                for (i in 0 until min(arr.length(), 10)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim()
                    if (!id.startsWith("tt")) continue
                    val name = item.optString("l").trim()
                    if (name.isBlank()) continue
                    val qType = item.optString("q").lowercase()
                    val isSer = qType.contains("series") || qType.contains("tv") || qType.contains("mini")
                    val relYear = item.optInt("y", 0).takeIf { it in 1900..2035 }
                    val poster = item.optJSONObject("i")?.optString("imageUrl").orEmpty()
                    val score = scoreMediaMatch(q, name, yearHint, relYear, preferSeries, isSer)
                    val prev = results[id]
                    if (prev == null || score > prev.score) {
                        results[id] = MediaSearchMatch(id, name, relYear, isSer, poster, score)
                    }
                }
            }
        }

        return results.values.sortedByDescending { it.score }
    }

    private fun parseYear(raw: String): Int? =
        Regex("""\b(19[2-9]\d|20[0-3]\d)\b""").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun scoreMediaMatch(
        query: String,
        candidate: String,
        yearHint: Int?,
        candidateYear: Int?,
        preferSeries: Boolean,
        isSeries: Boolean
    ): Int {
        val qNorm = query.lowercase().replace(Regex("""[^\p{L}\p{N}\s]"""), " ").trim()
        val cNorm = candidate.lowercase().replace(Regex("""[^\p{L}\p{N}\s]"""), " ").trim()
        var score = 0
        if (qNorm == cNorm) score += 120
        else if (cNorm.startsWith(qNorm) || qNorm.startsWith(cNorm)) score += 75
        else if (cNorm.contains(qNorm) || qNorm.contains(cNorm)) score += 50

        val qTokens = qNorm.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()
        val cTokens = cNorm.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()
        if (qTokens.isNotEmpty() && cTokens.isNotEmpty()) {
            val overlap = qTokens.intersect(cTokens).size
            score += ((overlap.toFloat() / qTokens.size.toFloat()) * 45f).toInt()
        }

        if (yearHint != null && candidateYear != null) {
            val diff = abs(yearHint - candidateYear)
            score += when {
                diff == 0 -> 40
                diff == 1 -> 18
                diff >= 3 -> -15
                else -> 0
            }
        }
        if (preferSeries == isSeries) score += 15
        return score
    }

    private val arabicUrlTokenRegex = Regex(
        """(?:^|[/_.\-?&=])(ara|ar|arb|egy|arabic|ar[-_][a-z]{2})(?:[/_.\-&=]|$)""",
        RegexOption.IGNORE_CASE
    )

    private val nonArabicUrlTokenRegex = Regex(
        """(?:^|[/_.\-?&=])(eng|english|en[-_][a-z]{2}|fra|fre|french|spa|spanish|deu|ger|german|ita|italian|por|pob|portuguese|tur|turkish|rus|russian|fas|per|persian|farsi|heb|hebrew|hin|hindi|ind|indonesian|pol|polish|nld|dut|dutch|swe|nor|dan|fin|ell|gre|greek|ron|rum|ces|cze|kor|jpn|zho|chi)(?:[/_.\-&=]|$)""",
        RegexOption.IGNORE_CASE
    )

    fun isArabicLanguageTag(rawLang: String): Boolean {
        val lang = rawLang.trim().lowercase(Locale.ROOT)
        if (lang.isEmpty()) return false
        return lang == "ara" || lang == "ar" || lang == "arb" || lang == "egy" ||
            lang.startsWith("ar-") || lang.startsWith("ar_") || lang.contains("arabic")
    }

    fun isArabicSubtitleUrl(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        if (arabicUrlTokenRegex.containsMatchIn(lower)) return true
        return false
    }

    fun isExplicitlyNonArabicUrl(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty() || isArabicSubtitleUrl(lower)) return false
        return nonArabicUrlTokenRegex.containsMatchIn(lower)
    }

    /**
     * Verifies that downloaded subtitle cues genuinely contain Arabic script (guards against
     * mislabeled OpenSubtitles files and English tracks with false URL substring matches).
     */
    fun isContentActuallyArabic(cues: List<SubtitleCue>): Boolean {
        if (cues.isEmpty()) return false
        val sample = cues.take(45)
        var arabicLetters = 0
        var latinLetters = 0
        for (cue in sample) {
            for (ch in cue.text) {
                when {
                    ch in '\u0600'..'\u06FF' || ch in '\u0750'..'\u077F' || ch in '\u08A0'..'\u08FF' -> arabicLetters++
                    ch in 'A'..'Z' || ch in 'a'..'z' -> latinLetters++
                }
            }
        }
        return arabicLetters >= 15 && arabicLetters >= latinLetters
    }

    fun fetchOpenSubtitlesV3Tracks(
        imdbId: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        releaseHints: Set<String>
    ): List<SubtitleTrackCandidate> {
        val cleanId = imdbId.trim().lowercase()
        if (!cleanId.startsWith("tt")) return emptyList()
        val endpoint = if (isSeries && season != null && episode != null) {
            "https://opensubtitles-v3.strem.io/subtitles/series/$cleanId:$season:$episode.json"
        } else {
            "https://opensubtitles-v3.strem.io/subtitles/movie/$cleanId.json"
        }
        val body = httpGetString(endpoint) ?: return emptyList()
        val out = mutableListOf<SubtitleTrackCandidate>()
        runCatching {
            val subs = JSONObject(body).optJSONArray("subtitles") ?: return@runCatching
            for (i in 0 until subs.length()) {
                val obj = subs.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                if (url.isBlank()) continue
                val lang = obj.optString("lang").trim().lowercase()
                val movieRelease = obj.optString("movieReleaseName", "")
                val subFileName = obj.optString("subtitleFileName", "")
                val releaseFormat = obj.optString("releaseFormat", "")
                val labelHint = movieRelease
                    .ifBlank { subFileName }
                    .ifBlank { obj.optString("release", "") }
                    .ifBlank { obj.optString("title", "") }
                    .ifBlank { obj.optString("name", "") }
                    .ifBlank { url.substringAfterLast('/').substringBefore('?') }
                val isArabic = isArabicLanguageTag(lang) ||
                    subFileName.contains("arabic", true) ||
                    movieRelease.contains("arabic", true) ||
                    labelHint.any { it in '\u0600'..'\u06FF' }
                val id = obj.optString("id").ifBlank { "os_${i}_${url.hashCode()}" }
                val subEncoding = obj.optString("SubEncoding", "").lowercase()
                var score = 0
                if (isArabic) score += 300
                if (subEncoding.contains("utf") || url.contains("utf8", true)) score += 15
                if (subEncoding.contains("1256")) score += 10
                val lowerMeta = "$url $movieRelease $subFileName $releaseFormat $labelHint".lowercase()
                var matchedHintCount = 0
                for (hint in releaseHints) {
                    if (lowerMeta.contains(hint)) {
                        score += 22
                        matchedHintCount++
                    }
                }
                val reason = buildString {
                    if (isArabic) append("عربي")
                    else append(lang.uppercase(Locale.ROOT).ifBlank { "أخرى" })
                    if (releaseFormat.isNotBlank()) append(" • $releaseFormat")
                    if (matchedHintCount > 0) append(" • مطابقة ×$matchedHintCount")
                }
                out.add(
                    SubtitleTrackCandidate(
                        id = "osv3_$id",
                        label = if (isArabic) "ترجمة عربية #${out.count { it.isArabic } + 1}" else "ترجمة ($lang) #${i + 1}",
                        sourceName = "OpenSubtitles",
                        lang = if (isArabic) "ar" else lang,
                        isArabic = isArabic,
                        url = url,
                        releaseName = labelHint.take(90),
                        matchScore = score,
                        scoreReason = reason
                    )
                )
            }
        }
        return out
            .distinctBy { it.url }
            .sortedByDescending { it.matchScore }
    }

    fun probeHlsEmbeddedSubtitles(m3u8Url: String): List<SubtitleTrackCandidate> {
        if (!m3u8Url.contains(".m3u8", ignoreCase = true)) return emptyList()
        val body = httpGetString(m3u8Url) ?: return emptyList()
        if (!body.contains("TYPE=SUBTITLES", ignoreCase = true)) return emptyList()
        val out = mutableListOf<SubtitleTrackCandidate>()
        body.lineSequence().forEachIndexed { idx, rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-MEDIA", ignoreCase = true) && line.contains("TYPE=SUBTITLES", ignoreCase = true)) {
                val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)?.trim() ?: return@forEachIndexed
                val lang = Regex("LANGUAGE=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty().lowercase()
                val name = Regex("NAME=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val resolved = resolveRelativeUrl(m3u8Url, uri) ?: return@forEachIndexed
                val isArabic = isArabicLanguageTag(lang) ||
                    name.contains("عرب") ||
                    name.contains("arabic", true) ||
                    isArabicSubtitleUrl(uri)
                out.add(
                    SubtitleTrackCandidate(
                        id = "hls_sub_$idx",
                        label = name.ifBlank { if (isArabic) "ترجمة عربية مدمجة" else "ترجمة مدمجة ($lang)" },
                        sourceName = "HLS مدمج",
                        lang = if (isArabic) "ar" else lang,
                        isArabic = isArabic,
                        url = resolved,
                        releaseName = "مسار مدمج في البث الأصلي",
                        matchScore = if (isArabic) 550 else 50,
                        scoreReason = if (isArabic) "عربي مدمج • تزامن مثالي 100%" else "مدمج في البث (غير عربي)",
                        isEmbeddedHls = true
                    )
                )
            }
        }
        return out.sortedByDescending { it.matchScore }
    }

    /**
     * Fetches human-verified Arabic (and English timing-fallback) subtitles from YTS-Subs.com (zero API key!).
     * Especially strong for classic/old films (1940s–2020s) where OpenSubtitles v3 often has few Arabic tracks.
     */
    fun fetchYtsSubsTracks(
        imdbId: String,
        releaseHints: Set<String>
    ): List<SubtitleTrackCandidate> {
        val cleanId = imdbId.trim().lowercase(Locale.ROOT)
        if (!cleanId.startsWith("tt")) return emptyList()
        val pageUrl = "https://yts-subs.com/movie-imdb/$cleanId"
        val html = httpGetString(pageUrl) ?: return emptyList()
        if (!html.contains("sub-lang", ignoreCase = true)) return emptyList()

        val rowRegex = Regex("""<tr[^>]*data-id="[^"]+"[\s\S]*?</tr>""", RegexOption.IGNORE_CASE)
        val langRegex = Regex("""class="sub-lang">\s*([^<]+?)\s*<""", RegexOption.IGNORE_CASE)
        val ratingRegex = Regex("""class="label[^"]*">\s*(-?\d+)\s*<""", RegexOption.IGNORE_CASE)
        val slugRegexTight = Regex("href=\"(/subtitles/[^\"]+)\"", RegexOption.IGNORE_CASE)
        val linkTextRegex = Regex("""href="/subtitles/[^"]+"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)

        val out = mutableListOf<SubtitleTrackCandidate>()
        var arCount = 0
        var enCount = 0
        val seenZipUrls = HashSet<String>()

        for (match in rowRegex.findAll(html)) {
            val row = match.value
            val langRaw = langRegex.find(row)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val langLower = langRaw.lowercase(Locale.ROOT)
            val isArabic = langLower.contains("arabic") || isArabicLanguageTag(langLower)
            val isEnglish = langLower == "english" || langLower == "eng" || langLower == "en"
            if (!isArabic && !isEnglish) continue

            val slugPath = slugRegexTight.find(row)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val cleanSlugPath = slugPath.trimEnd('/')
            val zipUrl = "https://subtitles.yts-subs.com$cleanSlugPath.zip"
            if (!seenZipUrls.add(zipUrl)) continue

            val rating = ratingRegex.find(row)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val rawName = linkTextRegex.find(row)?.groupValues?.getOrNull(1).orEmpty()
                .replace(Regex("""<[^>]+>"""), " ")
                .replace(Regex("""^\s*subtitle\s*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .ifBlank { cleanSlugPath.substringAfterLast('/') }

            val lowerMeta = "$rawName $cleanSlugPath".lowercase(Locale.ROOT)
            var matchedHintCount = 0
            for (hint in releaseHints) {
                if (lowerMeta.contains(hint)) matchedHintCount++
            }

            if (isArabic) {
                arCount++
                val score = 320 + rating.coerceIn(-10, 30) * 3 + matchedHintCount * 22
                val reason = buildString {
                    append("عربي • YTS")
                    if (rating != 0) append(" ★$rating")
                    if (matchedHintCount > 0) append(" • مطابقة ×$matchedHintCount")
                }
                out.add(
                    SubtitleTrackCandidate(
                        id = "yts_ar_${cleanSlugPath.hashCode()}",
                        label = "ترجمة عربية YTS #$arCount",
                        sourceName = "YTS-Subs",
                        lang = "ar",
                        isArabic = true,
                        url = zipUrl,
                        releaseName = rawName.take(90),
                        matchScore = score,
                        scoreReason = reason
                    )
                )
            } else if (enCount < 5) {
                enCount++
                val score = 110 + rating.coerceIn(-10, 25) * 2 + matchedHintCount * 20
                out.add(
                    SubtitleTrackCandidate(
                        id = "yts_en_${cleanSlugPath.hashCode()}",
                        label = "إنجليزي YTS #$enCount (للترجمة الفورية)",
                        sourceName = "YTS-Subs",
                        lang = "en",
                        isArabic = false,
                        url = zipUrl,
                        releaseName = rawName.take(90),
                        matchScore = score,
                        scoreReason = "مصدر توقيت للترجمة العربية الفورية"
                    )
                )
            }
        }
        return out.sortedWith(
            compareByDescending<SubtitleTrackCandidate> { it.isArabic }
                .thenByDescending { it.matchScore }
        )
    }

    /**
     * Zero-key batch English -> Arabic translator keeping exact 1:1 cue order so timestamps stay 100% locked.
     */
    fun translateBatchEnToAr(texts: List<String>): List<String>? {
        if (texts.isEmpty()) return emptyList()
        val markerPrefix = "ZZQ"
        val joined = texts.mapIndexed { idx, s ->
            val cleaned = s.replace("\n", " // ").replace(markerPrefix, "").trim()
            "$markerPrefix${idx}X $cleaned"
        }.joinToString("\n")
        val encoded = try { URLEncoder.encode(joined, "UTF-8") } catch (_: Exception) { return null }

        // Endpoint 1: Google GTX (fast, accurate natural Arabic on user mobile IPs)
        val gtxUrl = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=ar&dt=t&q=$encoded"
        val gtxOut = httpGetString(gtxUrl)?.let { parseGoogleGtxResponse(it) }
        if (!gtxOut.isNullOrBlank()) {
            val mapped = splitMarkedTranslations(gtxOut, markerPrefix, texts.size)
            if (mapped != null) return mapped
        }

        // Endpoint 2: Google Chrome dict-ex endpoint
        val c5Url = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=en&tl=ar&q=$encoded"
        val c5Out = httpGetString(c5Url)?.let { parseGoogleClients5Response(it) }
        if (!c5Out.isNullOrBlank()) {
            val mapped = splitMarkedTranslations(c5Out, markerPrefix, texts.size)
            if (mapped != null) return mapped
        }

        return null
    }

    fun translateSingleEnToAr(text: String): String? {
        val cleaned = text.replace("\n", " ").trim()
        if (cleaned.isBlank()) return ""
        val enc = try { URLEncoder.encode(cleaned, "UTF-8") } catch (_: Exception) { return null }

        val gtx = httpGetString("https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=ar&dt=t&q=$enc")
            ?.let { parseGoogleGtxResponse(it) }?.trim()
        if (!gtx.isNullOrBlank() && gtx.any { it in '\u0600'..'\u06FF' }) return formatTranslatedArabic(gtx)

        val mm = httpGetString("https://api.mymemory.translated.net/get?q=$enc&langpair=en|ar")
            ?.let { body ->
                runCatching {
                    JSONObject(body).optJSONObject("responseData")?.optString("translatedText")?.trim()
                }.getOrNull()
            }
        if (!mm.isNullOrBlank() && mm.any { it in '\u0600'..'\u06FF' }) return formatTranslatedArabic(mm)
        return null
    }

    private fun parseGoogleGtxResponse(body: String): String? = runCatching {
        val root = JSONArray(body)
        val sentences = root.optJSONArray(0) ?: return@runCatching null
        val sb = StringBuilder()
        for (i in 0 until sentences.length()) {
            val part = sentences.optJSONArray(i)?.optString(0).orEmpty()
            sb.append(part)
        }
        sb.toString()
    }.getOrNull()

    private fun parseGoogleClients5Response(body: String): String? = runCatching {
        val root = JSONArray(body)
        if (root.length() == 0) return@runCatching null
        val first = root.opt(0)
        when (first) {
            is String -> first
            is JSONArray -> first.optString(0)
            else -> null
        }
    }.getOrNull()

    private fun splitMarkedTranslations(raw: String, markerPrefix: String, expectedCount: Int): List<String>? {
        val markerRegex = Regex("""$markerPrefix\s*(\d+)\s*X\s*""", RegexOption.IGNORE_CASE)
        val hits = markerRegex.findAll(raw).toList()
        if (hits.size < (expectedCount * 3) / 4) return null
        val result = Array<String?>(expectedCount) { null }
        for (i in hits.indices) {
            val idx = hits[i].groupValues[1].toIntOrNull() ?: continue
            if (idx !in 0 until expectedCount) continue
            val start = hits[i].range.last + 1
            val end = if (i + 1 < hits.size) hits[i + 1].range.first else raw.length
            val piece = raw.substring(start, end).trim()
            if (piece.isNotBlank()) {
                result[idx] = formatTranslatedArabic(piece)
            }
        }
        val arabicHits = result.count { !it.isNullOrBlank() && it.any { ch -> ch in '\u0600'..'\u06FF' } }
        return if (arabicHits >= (expectedCount + 1) / 2) {
            result.map { it.orEmpty() }
        } else {
            null
        }
    }

    private fun formatTranslatedArabic(raw: String): String {
        return raw
            .replace(" // ", "\n")
            .replace("//", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n") { line ->
                if (line.any { it in '\u0600'..'\u06FF' } && !line.startsWith(RLM)) "$RLM$line" else line
            }
            .trim()
    }

    fun fetchAndParseSubtitles(url: String, isEmbeddedHls: Boolean = false): List<SubtitleCue> {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return emptyList()
        return if (isEmbeddedHls && cleanUrl.contains(".m3u8", ignoreCase = true)) {
            fetchAndParseHlsSubtitlePlaylist(cleanUrl)
        } else {
            val bytes = httpGetBytes(cleanUrl) ?: return emptyList()
            val text = decodeSubtitleBytes(bytes)
            if (text.contains("#EXTM3U", ignoreCase = true) && text.contains("#EXTINF", ignoreCase = true)) {
                parseHlsSubtitlePlaylistText(cleanUrl, text)
            } else {
                parseAnySubtitleText(text)
            }
        }
    }

    private fun fetchAndParseHlsSubtitlePlaylist(playlistUrl: String): List<SubtitleCue> {
        val playlistText = httpGetString(playlistUrl) ?: return emptyList()
        return parseHlsSubtitlePlaylistText(playlistUrl, playlistText)
    }

    private fun parseHlsSubtitlePlaylistText(playlistUrl: String, playlistText: String): List<SubtitleCue> {
        val allCues = mutableListOf<SubtitleCue>()
        val segUrls = playlistText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { resolveRelativeUrl(playlistUrl, it) }
            .take(120) // Safety cap for huge playlists
            .toList()
        for (segUrl in segUrls) {
            val bytes = httpGetBytes(segUrl) ?: continue
            val parsed = parseAnySubtitleText(decodeSubtitleBytes(bytes))
            allCues.addAll(parsed)
        }
        return normalizeCues(allCues)
    }

    private fun extractFirstSubtitleFromZip(rawBytes: ByteArray): ByteArray? {
        return runCatching {
            val entries = mutableListOf<Pair<String, ByteArray>>()
            ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name.orEmpty()
                    val lower = name.lowercase(Locale.ROOT)
                    if (!entry.isDirectory &&
                        !lower.contains("__macosx") &&
                        (lower.endsWith(".srt") || lower.endsWith(".vtt") || lower.endsWith(".ass") || lower.endsWith(".ssa"))
                    ) {
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (total < 3_000_000) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            total += r
                        }
                        val data = out.toByteArray()
                        if (data.size >= 250) {
                            entries.add(name to data)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (entries.isEmpty()) return@runCatching null
            val preferred = entries.firstOrNull { (name, _) ->
                isArabicSubtitleUrl(name) || name.contains("عرب")
            }
            (preferred ?: entries.maxByOrNull { it.second.size })?.second
        }.getOrNull()
    }

    fun decodeSubtitleBytes(rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) return ""
        val afterArchive = when {
            rawBytes.size >= 4 &&
                rawBytes[0] == 0x50.toByte() &&
                rawBytes[1] == 0x4B.toByte() &&
                rawBytes[2] == 0x03.toByte() &&
                rawBytes[3] == 0x04.toByte() -> {
                extractFirstSubtitleFromZip(rawBytes) ?: return ""
            }
            rawBytes.size >= 2 &&
                rawBytes[0] == 0x1F.toByte() &&
                rawBytes[1] == 0x8B.toByte() -> {
                runCatching {
                    GZIPInputStream(ByteArrayInputStream(rawBytes)).use { it.readBytes() }
                }.getOrDefault(rawBytes)
            }
            else -> rawBytes
        }
        val bytes = afterArchive

        // Check BOM markers first
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        // Always check UTF-8 Arabic count vs Windows-1256 (CP1256) Arabic count so CP1256 Arabic never garbles!
        val utf8Text = String(bytes, Charsets.UTF_8)
        val replacementCount = utf8Text.count { it == '\uFFFD' }
        val utf8ArabicCount = utf8Text.count { it in '\u0600'..'\u06FF' }

        if (utf8ArabicCount >= 20 && replacementCount == 0) {
            return utf8Text
        }

        val cp1256Decoded = runCatching {
            String(bytes, Charset.forName("windows-1256"))
        }.getOrNull()
        val cp1256ArabicCount = cp1256Decoded?.count { it in '\u0600'..'\u06FF' } ?: 0

        if (cp1256Decoded != null && cp1256ArabicCount >= 15 && cp1256ArabicCount > utf8ArabicCount * 2) {
            return cp1256Decoded
        }

        if (replacementCount == 0) {
            return utf8Text
        }
        return cp1256Decoded ?: utf8Text
    }

    fun parseAnySubtitleText(raw: String): List<SubtitleCue> {
        val text = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n").trim()
        if (text.isEmpty()) return emptyList()
        return when {
            text.startsWith("WEBVTT", ignoreCase = true) -> parseSrtOrVtt(text, isVtt = true)
            text.contains("[Events]", ignoreCase = true) && text.contains("Dialogue:", ignoreCase = true) -> parseAssSsa(text)
            else -> parseSrtOrVtt(text, isVtt = false)
        }
    }

    private fun parseSrtOrVtt(text: String, isVtt: Boolean): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val timeLineRegex = Regex("""(\d{1,2}:)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}:)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
        val blocks = text.split(Regex("""\n{2,}"""))
        var nextIdx = 1
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            if (isVtt && (lines[0].startsWith("WEBVTT", true) || lines[0].startsWith("NOTE") || lines[0].startsWith("STYLE"))) {
                continue
            }
            val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIdx < 0) continue
            val m = timeLineRegex.find(lines[timeLineIdx]) ?: continue
            val startMs = parseTimestampMs(
                h = m.groupValues[1].trimEnd(':'),
                min = m.groupValues[2],
                sec = m.groupValues[3],
                ms = m.groupValues[4]
            )
            val endMs = parseTimestampMs(
                h = m.groupValues[5].trimEnd(':'),
                min = m.groupValues[6],
                sec = m.groupValues[7],
                ms = m.groupValues[8]
            )
            if (endMs <= startMs) continue
            val bodyLines = lines.drop(timeLineIdx + 1)
            val cleanedText = cleanCueText(bodyLines.joinToString("\n"))
            if (cleanedText.isBlank()) continue
            cues.add(SubtitleCue(nextIdx++, startMs, endMs, cleanedText))
        }
        return normalizeCues(cues)
    }

    private fun parseAssSsa(text: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val assTimeRegex = Regex("""(\d+):(\d{2}):(\d{2})[.,](\d{1,3})""")
        var idx = 1
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("Dialogue:", ignoreCase = true)) continue
            val payload = trimmed.substringAfter(':')
            val parts = payload.split(',', limit = 10)
            if (parts.size < 10) continue
            val sm = assTimeRegex.find(parts[1].trim()) ?: continue
            val em = assTimeRegex.find(parts[2].trim()) ?: continue
            val startMs = parseTimestampMs(sm.groupValues[1], sm.groupValues[2], sm.groupValues[3], sm.groupValues[4], isCentis = sm.groupValues[4].length == 2)
            val endMs = parseTimestampMs(em.groupValues[1], em.groupValues[2], em.groupValues[3], em.groupValues[4], isCentis = em.groupValues[4].length == 2)
            if (endMs <= startMs) continue
            val rawDialogue = parts[9].replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
            val cleaned = cleanCueText(rawDialogue)
            if (cleaned.isBlank()) continue
            cues.add(SubtitleCue(idx++, startMs, endMs, cleaned))
        }
        return normalizeCues(cues)
    }

    private fun parseTimestampMs(
        h: String,
        min: String,
        sec: String,
        ms: String,
        isCentis: Boolean = false
    ): Long {
        val hours = h.toLongOrNull() ?: 0L
        val minutes = min.toLongOrNull() ?: 0L
        val seconds = sec.toLongOrNull() ?: 0L
        val millis = when {
            isCentis -> (ms.toLongOrNull() ?: 0L) * 10L
            ms.length == 1 -> (ms.toLongOrNull() ?: 0L) * 100L
            ms.length == 2 -> (ms.toLongOrNull() ?: 0L) * 10L
            else -> ms.take(3).toLongOrNull() ?: 0L
        }
        return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis
    }

    private fun cleanCueText(raw: String): String {
        val stripped = raw
            .replace(Regex("""\{[^}]*\}"""), "") // ASS override tags
            .replace(Regex("""<[^>]+>"""), "")   // HTML/VTT tags
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n") { line ->
                // Add RTL mark for Arabic lines so punctuation stays on the right edge cleanly
                if (line.any { it in '\u0600'..'\u06FF' } && !line.startsWith(RLM)) "$RLM$line" else line
            }
        return stripped.trim()
    }

    private fun normalizeCues(cues: List<SubtitleCue>): List<SubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        return cues
            .distinctBy { "${it.startMs}_${it.endMs}_${it.text}" }
            .sortedBy { it.startMs }
            .mapIndexed { idx, cue -> cue.copy(index = idx + 1) }
    }

    /**
     * O(log N) binary-search cue resolver with offset + FPS timeScale support.
     * Equation: subtitleTimeMs = (videoTimeMs - offsetMs) / timeScale
     */
    fun findActiveCueText(
        cues: List<SubtitleCue>,
        videoTimeMs: Long,
        offsetMs: Long,
        timeScale: Float
    ): String {
        if (cues.isEmpty()) return ""
        val safeScale = timeScale.coerceIn(0.8f, 1.25f)
        val subTimeMs = ((videoTimeMs - offsetMs).toDouble() / safeScale.toDouble()).toLong()
        var low = 0
        var high = cues.lastIndex
        var hitIndex = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val cue = cues[mid]
            if (cue.startMs <= subTimeMs) {
                hitIndex = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (hitIndex < 0) return ""
        val matchedLines = mutableListOf<String>()
        val scanStart = (hitIndex - 3).coerceAtLeast(0)
        for (i in scanStart..hitIndex) {
            val c = cues[i]
            if (subTimeMs in c.startMs..c.endMs) {
                matchedLines.add(c.text)
            }
        }
        return matchedLines.distinct().joinToString("\n")
    }

    /**
     * Zero-polling cue-edge window resolver.
     * Returns the exact active subtitle text AND the exact milliseconds until the next cue start/end boundary,
     * so the UI overlay can sleep peacefully between lines (0 wasted CPU, 0 frame drops, exact lip-sync edge).
     */
    fun findActiveCueWindow(
        cues: List<SubtitleCue>,
        videoTimeMs: Long,
        offsetMs: Long,
        timeScale: Float
    ): ActiveCueWindow {
        if (cues.isEmpty()) return ActiveCueWindow("", 1200L)
        val safeScale = timeScale.coerceIn(0.8f, 1.25f).toDouble()
        val subTimeMs = ((videoTimeMs - offsetMs).toDouble() / safeScale).toLong()

        var low = 0
        var high = cues.lastIndex
        var hitIndex = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= subTimeMs) {
                hitIndex = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        var nextEdgeSubMs = Long.MAX_VALUE
        var firstText: String? = null
        var multiBuilder: StringBuilder? = null

        if (hitIndex >= 0) {
            val scanStart = (hitIndex - 3).coerceAtLeast(0)
            for (i in scanStart..hitIndex) {
                val c = cues[i]
                if (subTimeMs >= c.startMs && subTimeMs < c.endMs) {
                    if (c.endMs < nextEdgeSubMs) nextEdgeSubMs = c.endMs
                    if (firstText == null) {
                        firstText = c.text
                    } else if (firstText != c.text) {
                        if (multiBuilder == null) {
                            multiBuilder = StringBuilder(firstText)
                        }
                        if (!multiBuilder.contains(c.text)) {
                            multiBuilder.append('\n').append(c.text)
                        }
                    }
                }
            }
        }

        val nextIdx = hitIndex + 1
        if (nextIdx in cues.indices) {
            val nextStart = cues[nextIdx].startMs
            if (nextStart > subTimeMs && nextStart < nextEdgeSubMs) {
                nextEdgeSubMs = nextStart
            }
        }

        val resolvedText = multiBuilder?.toString() ?: firstText.orEmpty()
        val nextVideoDelayMs = if (nextEdgeSubMs == Long.MAX_VALUE) {
            1200L
        } else {
            val edgeVideoMs = (nextEdgeSubMs.toDouble() * safeScale).toLong() + offsetMs
            (edgeVideoMs - videoTimeMs).coerceIn(24L, 1200L)
        }
        return ActiveCueWindow(text = resolvedText, nextBoundaryInMs = nextVideoDelayMs)
    }

    /**
     * Smart FPS / Duration Drift Detector: compares subtitle end timestamp against video duration.
     */
    fun analyzeDurationSync(cues: List<SubtitleCue>, videoDurationSec: Float): SubtitleSyncAdvice? {
        if (cues.size < 10 || videoDurationSec < 120f) return null
        val subEndSec = cues.last().endMs / 1000f
        if (subEndSec < 120f) return null
        val ratio = videoDurationSec / subEndSec
        if (abs(ratio - 1.0f) <= 0.015f) {
            return SubtitleSyncAdvice(
                subtitleDurationSec = subEndSec,
                videoDurationSec = videoDurationSec,
                recommendedScale = 1.0f,
                ratioLabel = "تطابق قياسي",
                isMismatchDetected = false,
                message = "مدة الترجمة متوافقة تماماً مع مدة الفيلم (${formatStreamTime(subEndSec)})"
            )
        }
        val closestFps = knownFpsRatios.minByOrNull { abs(it.first - ratio) }
        return if (closestFps != null && abs(closestFps.first - ratio) <= 0.018f) {
            SubtitleSyncAdvice(
                subtitleDurationSec = subEndSec,
                videoDurationSec = videoDurationSec,
                recommendedScale = closestFps.first,
                ratioLabel = closestFps.second,
                isMismatchDetected = true,
                message = "اكتُشف فرق إطارات (${closestFps.second}) بين الفيلم والترجمة — اضغط للمزامنة التلقائية"
            )
        } else {
            null
        }
    }

    private fun resolveRelativeUrl(baseUrl: String, relative: String): String? {
        if (relative.startsWith("http://", true) || relative.startsWith("https://", true)) return relative
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrNull()
    }

    private fun httpGetString(url: String): String? {
        val bytes = httpGetBytes(url) ?: return null
        return String(bytes, Charsets.UTF_8)
    }

    private fun httpGetBytes(url: String): ByteArray? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36")
            .header("Accept", "*/*")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "Subtitle HTTP ${resp.code} for $url")
                return@use null
            }
            resp.body?.bytes()
        }
    }.getOrNull()
}

/**
 * Reactive M3U Room Subtitle Controller holding active cues, smart matches, sync state, and style preferences.
 */
object M3uSubtitleManager {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeJob: Job? = null
    private var initializedPrefs = false

    var style by mutableStateOf(SubtitleStyleConfig())
        private set

    var isEnabled by mutableStateOf(true)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var statusMessage by mutableStateOf("")
        private set

    var errorText by mutableStateOf<String?>(null)
        private set

    var detectedIdentity by mutableStateOf<ParsedMediaIdentity?>(null)
        private set

    val searchMatches = mutableStateListOf<MediaSearchMatch>()
    val candidates = mutableStateListOf<SubtitleTrackCandidate>()
    var activeCandidate by mutableStateOf<SubtitleTrackCandidate?>(null)
        private set

    val cues = mutableStateListOf<SubtitleCue>()
    var immutableCues by mutableStateOf<List<SubtitleCue>>(emptyList())
        private set
    data class BrowserSubtitleCandidateMeta(
        val url: String,
        val label: String = "",
        val lang: String = "",
        val isArabic: Boolean = false
    )

    val capturedBrowserSubUrls = mutableStateListOf<String>()
    val capturedBrowserSubMeta = mutableStateMapOf<String, BrowserSubtitleCandidateMeta>()

    var offsetMs by mutableLongStateOf(0L)
        private set
    var timeScale by mutableFloatStateOf(1.0f)
        private set
    var syncEpoch by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    @Volatile private var userManuallySetScale = false

    var syncAdvice by mutableStateOf<SubtitleSyncAdvice?>(null)
        private set

    var lastResolvedStreamKey by mutableStateOf("")
        private set

    private fun bumpSyncEpoch() {
        syncEpoch = syncEpoch + 1
    }

    private fun replaceCues(newCues: List<SubtitleCue>) {
        cues.clear()
        if (newCues.isNotEmpty()) {
            cues.addAll(newCues)
        }
        immutableCues = if (newCues.isEmpty()) emptyList() else newCues.toList()
        bumpSyncEpoch()
    }

    private fun maybeAutoCalibrateFps(loadedCues: List<SubtitleCue>, videoDurationSec: Float) {
        val advice = SubtitleSmartEngine.analyzeDurationSync(loadedCues, videoDurationSec)
        syncAdvice = advice
        if (advice != null && advice.isMismatchDetected && !userManuallySetScale) {
            val ratio = if (advice.subtitleDurationSec > 1f) advice.videoDurationSec / advice.subtitleDurationSec else 1f
            if (abs(ratio - advice.recommendedScale) <= 0.014f) {
                timeScale = advice.recommendedScale.coerceIn(0.85f, 1.20f)
                statusMessage = "تمت المزامنة التلقائية للإطارات (${advice.ratioLabel})"
                bumpSyncEpoch()
            }
        }
    }

    fun ensurePrefsLoaded(context: Context) {
        if (!initializedPrefs) {
            initializedPrefs = true
            style = M3uSubtitlePreferences.load(context)
            isEnabled = M3uSubtitlePreferences.loadEnabled(context)
        }
    }

    fun updateStyle(context: Context, next: SubtitleStyleConfig) {
        style = next
        M3uSubtitlePreferences.save(context, next)
    }

    fun resetStyle(context: Context) {
        val defaults = SubtitleStyleConfig(
            autoFetchEnabled = style.autoFetchEnabled,
            syncWithRoom = style.syncWithRoom
        )
        updateStyle(context, defaults)
    }

    fun registerBrowserSubtitleUrl(url: String) {
        registerBrowserSubtitleCandidate(url, "", "")
    }

    fun registerBrowserSubtitleCandidate(rawUrl: String, label: String = "", lang: String = "") {
        val clean = rawUrl.trim()
        if (clean.isBlank()) return
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) return
        val lower = clean.lowercase().substringBefore('?').substringBefore('#')
        val cleanLabel = label.trim().take(48)
        val cleanLang = lang.trim().lowercase().take(12)
        val hasSubExt = lower.endsWith(".srt") || lower.endsWith(".vtt") || lower.endsWith(".ass") || lower.endsWith(".ssa")
        val hasSubHint = clean.contains("subtitle", true) || cleanLabel.isNotBlank() || cleanLang.isNotBlank()
        if (!hasSubExt && !hasSubHint) return

        val isArabic = cleanLang.startsWith("ar") ||
            cleanLabel.contains("عرب", ignoreCase = true) ||
            cleanLabel.contains("arabic", ignoreCase = true) ||
            SubtitleSmartEngine.isArabicSubtitleUrl(clean)

        mainHandler.post {
            capturedBrowserSubMeta[clean] = BrowserSubtitleCandidateMeta(
                url = clean,
                label = cleanLabel,
                lang = cleanLang,
                isArabic = isArabic
            )
            val existingIdx = capturedBrowserSubUrls.indexOfFirst { it.equals(clean, ignoreCase = true) }
            if (existingIdx >= 0) {
                if (isArabic && existingIdx > 0) {
                    capturedBrowserSubUrls.removeAt(existingIdx)
                    capturedBrowserSubUrls.add(0, clean)
                }
            } else {
                if (isArabic) {
                    capturedBrowserSubUrls.add(0, clean)
                } else {
                    capturedBrowserSubUrls.add(clean)
                }
                if (capturedBrowserSubUrls.size > 20) {
                    val removed = capturedBrowserSubUrls.removeAt(capturedBrowserSubUrls.lastIndex)
                    capturedBrowserSubMeta.remove(removed)
                }
            }
        }
    }

    private var activeTranslateJob: Job? = null
    private val translatedCueCache = LinkedHashMap<String, List<SubtitleCue>>(8)

    fun clearForRoomExit() {
        activeJob?.cancel()
        activeTranslateJob?.cancel()
        isLoading = false
        statusMessage = ""
        errorText = null
        detectedIdentity = null
        searchMatches.clear()
        candidates.clear()
        activeCandidate = null
        replaceCues(emptyList())
        capturedBrowserSubUrls.clear()
        capturedBrowserSubMeta.clear()
        offsetMs = 0L
        timeScale = 1.0f
        userManuallySetScale = false
        syncAdvice = null
        lastResolvedStreamKey = ""
    }

    fun disableCurrentSubtitle() {
        activeJob?.cancel()
        activeTranslateJob?.cancel()
        isLoading = false
        isEnabled = false
        activeCandidate = null
        replaceCues(emptyList())
        offsetMs = 0L
        timeScale = 1.0f
        userManuallySetScale = false
        syncAdvice = null
        statusMessage = "الترجمة متوقفة"
    }

    fun setSubtitleEnabled(context: Context, enabled: Boolean) {
        isEnabled = enabled
        M3uSubtitlePreferences.saveEnabled(context, enabled)
        if (!enabled) {
            activeJob?.cancel()
            activeTranslateJob?.cancel()
            isLoading = false
            statusMessage = "الترجمة متوقفة"
        }
        bumpSyncEpoch()
    }

    fun setSubtitleEnabled(enabled: Boolean) {
        isEnabled = enabled
        if (!enabled) {
            activeJob?.cancel()
            activeTranslateJob?.cancel()
            isLoading = false
            statusMessage = "الترجمة متوقفة"
        }
        bumpSyncEpoch()
    }

    fun adjustOffset(deltaMs: Long) {
        offsetMs = (offsetMs + deltaMs).coerceIn(-120_000L, 120_000L)
        bumpSyncEpoch()
    }

    fun setExactOffset(ms: Long) {
        offsetMs = ms.coerceIn(-120_000L, 120_000L)
        bumpSyncEpoch()
    }

    fun setExactTimeScale(scale: Float) {
        userManuallySetScale = true
        timeScale = scale.coerceIn(0.85f, 1.20f)
        bumpSyncEpoch()
    }

    fun applyRecommendedScale() {
        val rec = syncAdvice?.recommendedScale ?: return
        userManuallySetScale = true
        timeScale = rec.coerceIn(0.85f, 1.20f)
        statusMessage = "تم تطبيق مزامنة الإطارات (${String.format(Locale.US, "%.4f×", timeScale)})"
        bumpSyncEpoch()
    }

    fun tapToSyncCue(cue: SubtitleCue, currentVideoMs: Long) {
        val scaledCueStart = (cue.startMs.toDouble() * timeScale.toDouble()).toLong()
        offsetMs = (currentVideoMs - scaledCueStart).coerceIn(-120_000L, 120_000L)
        statusMessage = "تمت المزامنة بدقة مع: \"${cue.text.replace("\n", " ").take(26)}\""
        bumpSyncEpoch()
    }

    fun refreshSyncAdvice(videoDurationSec: Float) {
        maybeAutoCalibrateFps(immutableCues, videoDurationSec)
    }

    fun autoResolveForStream(
        context: Context,
        streamUrl: String,
        rawTitle: String,
        videoDurationSec: Float,
        isLive: Boolean,
        extraSubtitleUrls: List<String> = emptyList(),
        forceReload: Boolean = false,
        onAutoTrackSelected: ((SubtitleTrackCandidate) -> Unit)? = null
    ) {
        ensurePrefsLoaded(context)
        if (!forceReload && (!style.autoFetchEnabled || !isEnabled)) return
        val cleanUrl = streamUrl.trim()
        val cleanTitle = rawTitle.trim()
        if (cleanUrl.isBlank()) return
        if (isLive && extraSubtitleUrls.isEmpty() && capturedBrowserSubUrls.isEmpty() && !cleanUrl.contains(".m3u8", true)) {
            return
        }

        val streamKey = "${cleanUrl.substringBefore('?').lowercase()}|${cleanTitle.lowercase()}"
        if (!forceReload && streamKey == lastResolvedStreamKey && (isLoading || immutableCues.isNotEmpty())) {
            return
        }
        lastResolvedStreamKey = streamKey

        activeJob?.cancel()
        activeTranslateJob?.cancel()
        if (forceReload) {
            isEnabled = true
            M3uSubtitlePreferences.saveEnabled(context, true)
        }
        isLoading = true
        errorText = null
        statusMessage = "جاري البحث الشامل عن ترجمة عربية في كل المصادر..."
        replaceCues(emptyList())
        candidates.clear()
        searchMatches.clear()
        activeCandidate = null
        offsetMs = 0L
        timeScale = 1.0f
        userManuallySetScale = false
        syncAdvice = null

        val extraSnapshot = (extraSubtitleUrls + capturedBrowserSubUrls.toList()).distinct()

        activeJob = scope.launch {
            val identity = withContext(Dispatchers.Default) {
                SubtitleSmartEngine.extractIdentity(cleanTitle, cleanUrl)
            }
            detectedIdentity = identity

            val foundCandidates = mutableListOf<SubtitleTrackCandidate>()

            // 1. Sniffed browser subtitle files (.srt/.vtt/.ass) — prioritize site-declared Arabic metadata
            extraSnapshot.forEachIndexed { i, subUrl ->
                val meta = capturedBrowserSubMeta[subUrl]
                val looksArabic = meta?.isArabic == true || SubtitleSmartEngine.isArabicSubtitleUrl(subUrl)
                val looksNonArabic = !looksArabic && (
                    (meta != null && meta.lang.isNotBlank() && !meta.lang.startsWith("ar")) ||
                        SubtitleSmartEngine.isExplicitlyNonArabicUrl(subUrl)
                    )
                val labelHint = meta?.label?.takeIf { it.isNotBlank() }
                foundCandidates.add(
                    SubtitleTrackCandidate(
                        id = "sniffed_$i",
                        label = when {
                            labelHint != null -> labelHint
                            looksArabic -> "ترجمة عربية داخل الموقع #${i + 1}"
                            looksNonArabic -> "ترجمة الموقع (${meta?.lang?.uppercase().orEmpty().ifBlank { "أجنبية" }}) #${i + 1}"
                            else -> "ترجمة ملتقطة من الموقع #${i + 1}"
                        },
                        sourceName = "مُلتقط من الموقع",
                        lang = when {
                            looksArabic -> "ar"
                            !meta?.lang.isNullOrBlank() -> meta!!.lang
                            looksNonArabic -> "en"
                            else -> "auto"
                        },
                        isArabic = looksArabic,
                        url = subUrl,
                        releaseName = subUrl.substringAfterLast('/').substringBefore('?').take(70),
                        matchScore = when {
                            looksArabic -> 650
                            looksNonArabic -> 165
                            else -> 135
                        },
                        scoreReason = when {
                            looksArabic -> "عربي مباشر من داخل صفحة الفيلم"
                            looksNonArabic -> "توقيت مطابق — متاح للترجمة الفورية للعربية"
                            else -> "لغة غير معروفة (سيتم التحقق)"
                        }
                    )
                )
            }

            // 2. Embedded HLS subtitle tracks inside master .m3u8
            val hlsTracks = withContext(Dispatchers.IO) {
                SubtitleSmartEngine.probeHlsEmbeddedSubtitles(cleanUrl)
            }
            foundCandidates.addAll(hlsTracks)

            // 3. Auto-resolve IMDb IDs across Cinemeta + IMDb Suggestion (zero API key!)
            val resolvedMatches = mutableListOf<MediaSearchMatch>()
            withContext(Dispatchers.IO) {
                if (!identity.imdbId.isNullOrBlank()) {
                    resolvedMatches.add(
                        MediaSearchMatch(
                            imdbId = identity.imdbId,
                            title = identity.cleanTitle.ifBlank { identity.imdbId },
                            year = identity.year,
                            isSeries = identity.isSeries,
                            score = 500
                        )
                    )
                } else {
                    for (q in identity.searchQueries) {
                        val m = SubtitleSmartEngine.searchMediaMatches(q, identity.year, identity.isSeries)
                        if (m.isNotEmpty()) {
                            resolvedMatches.addAll(m)
                            if (m.first().score >= 95) break
                        }
                    }
                }
            }

            val topMatches = resolvedMatches
                .distinctBy { it.imdbId }
                .sortedByDescending { it.score }
                .take(8)
            if (topMatches.isNotEmpty()) {
                searchMatches.clear()
                searchMatches.addAll(topMatches)
            }

            // 4. Multi-source Arabic harvest: OpenSubtitles v3 + YTS-Subs.com (classic & modern movies!)
            for (matchObj in topMatches.take(5)) {
                val isSer = matchObj.isSeries || identity.isSeries
                statusMessage = "جاري البحث عن ترجمة عربية لـ ${matchObj.title}..."
                val osTracks = withContext(Dispatchers.IO) {
                    SubtitleSmartEngine.fetchOpenSubtitlesV3Tracks(
                        imdbId = matchObj.imdbId,
                        isSeries = isSer,
                        season = identity.season,
                        episode = identity.episode,
                        releaseHints = identity.releaseHints
                    )
                }
                foundCandidates.addAll(osTracks)

                if (!isSer) {
                    val ytsTracks = withContext(Dispatchers.IO) {
                        SubtitleSmartEngine.fetchYtsSubsTracks(
                            imdbId = matchObj.imdbId,
                            releaseHints = identity.releaseHints
                        )
                    }
                    foundCandidates.addAll(ytsTracks)
                }

                if (foundCandidates.any { it.isArabic }) {
                    break
                }
            }

            val ranked = foundCandidates
                .distinctBy { it.url }
                .sortedWith(
                    compareByDescending<SubtitleTrackCandidate> { it.isArabic }
                        .thenByDescending { it.matchScore }
                )

            candidates.clear()
            candidates.addAll(ranked)

            // TIER 1: Human-verified Arabic subtitles across ALL sources (OpenSubtitles + YTS-Subs + HLS + Sniffed)
            val arabicQueue = ranked.filter { it.isArabic }.take(12)
            val untaggedQueue = ranked.filter { !it.isArabic && (it.lang == "auto" || it.lang.isBlank()) }.take(2)

            for (cand in arabicQueue + untaggedQueue) {
                statusMessage = "جاري التحقق من: ${cand.label}..."
                val loadedCues = withContext(Dispatchers.IO) {
                    SubtitleSmartEngine.fetchAndParseSubtitles(cand.url, cand.isEmbeddedHls)
                }
                if (loadedCues.isNotEmpty() && SubtitleSmartEngine.isContentActuallyArabic(loadedCues)) {
                    val verifiedCand = if (!cand.isArabic) {
                        cand.copy(
                            isArabic = true,
                            lang = "ar",
                            label = "ترجمة عربية (${cand.sourceName})",
                            scoreReason = "تم التحقق: نص عربي فعلي ✓"
                        )
                    } else cand
                    activeCandidate = verifiedCand
                    replaceCues(loadedCues)
                    maybeAutoCalibrateFps(loadedCues, videoDurationSec)
                    statusMessage = "جاهز: ${verifiedCand.label} (${loadedCues.size} سطر)"
                    errorText = null
                    isLoading = false
                    onAutoTrackSelected?.invoke(verifiedCand)
                    return@launch
                }
            }

            // TIER 2: Frame-locked Live English -> Arabic Translation Fallback!
            // If no human Arabic .srt exists (rare/old movie), take the BEST synced English track
            // and translate it live into natural Arabic with 100% IDENTICAL startMs/endMs timestamps!
            val englishFallback = ranked.firstOrNull {
                !it.isArabic && (
                    it.lang.startsWith("en", true) ||
                        it.sourceName == "مُلتقط من الموقع" ||
                        it.isEmbeddedHls
                    )
            }
            if (englishFallback != null) {
                statusMessage = "لا يوجد ملف عربي — جاري تحميل التوقيت الإنجليزي وترجمته فوراً للعربية..."
                val sourceCues = withContext(Dispatchers.IO) {
                    SubtitleSmartEngine.fetchAndParseSubtitles(englishFallback.url, englishFallback.isEmbeddedHls)
                }
                if (sourceCues.isNotEmpty()) {
                    isLoading = false
                    errorText = null
                    startLiveEnToArTranslation(
                        sourceTrack = englishFallback,
                        sourceCues = sourceCues,
                        videoDurationSec = videoDurationSec
                    )
                    return@launch
                }
            }

            isLoading = false
            val arCount = ranked.count { it.isArabic }
            statusMessage = when {
                arCount > 0 -> "تعذر تحميل الترجمات العربية (${arCount}) — جرّب اختيار نسخة أخرى من الاستوديو"
                identity.cleanTitle.isNotBlank() -> "لم يُعثر على ترجمة عربية لـ \"${identity.cleanTitle}\" — جرّب تعديل الاسم بالإنجليزية"
                else -> "اكتب اسم الفيلم بالإنجليزية للبحث عن ترجمة عربية"
            }
            errorText = "ابحث باسم الفيلم بالإنجليزية في الاستوديو أو اختر ملف .srt عربي من الهاتف"
        }
    }

    /**
     * Translates a synced English cue list into Arabic in rolling batches starting RIGHT at the
     * current playback timestamp, preserving 100% identical startMs/endMs lip-sync timing.
     */
    private fun startLiveEnToArTranslation(
        sourceTrack: SubtitleTrackCandidate,
        sourceCues: List<SubtitleCue>,
        videoDurationSec: Float,
        onReady: ((SubtitleTrackCandidate) -> Unit)? = null
    ) {
        activeTranslateJob?.cancel()
        val cacheKey = sourceTrack.url
        val virtualCand = sourceTrack.copy(
            id = "auto_tr_${cacheKey.hashCode()}",
            label = "ترجمة عربية فورية (${sourceTrack.sourceName})",
            lang = "ar",
            isArabic = true,
            scoreReason = "مترجمة لحظياً بنفس توقيت النسخة الإنجليزية ⚡"
        )
        activeCandidate = virtualCand

        val cached = translatedCueCache[cacheKey]
        if (cached != null && cached.isNotEmpty()) {
            replaceCues(cached)
            maybeAutoCalibrateFps(cached, videoDurationSec)
            statusMessage = "جاهز (مترجمة للعربية • ${cached.size} سطر)"
            onReady?.invoke(virtualCand)
            return
        }

        // Keep an array where only translated Arabic cues are exposed (no raw English flashing!)
        val translatedMap = arrayOfNulls<SubtitleCue>(sourceCues.size)
        val total = sourceCues.size
        val nowMs = MediaStreamPlaybackHolder.getExactPlaybackPositionMs()
        val startIdx = sourceCues.indexOfFirst { it.endMs >= nowMs }.takeIf { it >= 0 } ?: 0

        val batchSize = 18
        val orderedRanges = mutableListOf<IntRange>()
        // Priority 1: from current playback position forward
        var p = startIdx
        while (p < total) {
            orderedRanges.add(p until min(p + batchSize, total))
            p += batchSize
        }
        // Priority 2: earlier cues before current playback position
        var b = startIdx - batchSize
        while (b >= 0) {
            orderedRanges.add(b until (b + batchSize).coerceAtMost(startIdx))
            b -= batchSize
        }
        val remStart = if (startIdx % batchSize != 0) 0 else -1
        if (remStart == 0 && orderedRanges.none { it.first == 0 }) {
            val firstEnd = (startIdx % batchSize).coerceAtMost(startIdx)
            if (firstEnd > 0) orderedRanges.add(0 until firstEnd)
        }

        statusMessage = "جاري الترجمة العربية الفورية (0/$total)..."
        onReady?.invoke(virtualCand)

        activeTranslateJob = scope.launch {
            var doneCount = 0
            for (range in orderedRanges) {
                if (!isEnabled) break
                val batchTexts = range.map { sourceCues[it].text }
                val translatedBatch = withContext(Dispatchers.IO) {
                    SubtitleSmartEngine.translateBatchEnToAr(batchTexts) ?: run {
                        // Graceful single-cue fallback for the first urgent batch only
                        if (doneCount < 36) {
                            val fallback = batchTexts.map { line -> SubtitleSmartEngine.translateSingleEnToAr(line).orEmpty() }
                            if (fallback.any { s -> s.any { ch -> ch in '\u0600'..'\u06FF' } }) fallback else null
                        } else null
                    }
                }
                if (translatedBatch == null) {
                    if (doneCount == 0) {
                        statusMessage = "خدمة الترجمة الفورية مشغولة مؤقتاً — جرّب اختيار نسخة عربية من YTS/OpenSubtitles"
                        errorText = "تعذر الاتصال بخدمة الترجمة الفورية — ابحث في الاستوديو عن ترجمة عربية جاهزة"
                    }
                    break
                }
                var updatedAny = false
                range.forEachIndexed { offset, cueIdx ->
                    val arText = translatedBatch.getOrNull(offset).orEmpty().trim()
                    if (arText.isNotEmpty() && arText.any { it in '\u0600'..'\u06FF' }) {
                        val orig = sourceCues[cueIdx]
                        translatedMap[cueIdx] = SubtitleCue(orig.index, orig.startMs, orig.endMs, arText)
                        doneCount++
                        updatedAny = true
                    }
                }
                if (updatedAny) {
                    val snapshot = translatedMap.filterNotNull().sortedBy { it.startMs }
                    replaceCues(snapshot)
                    if (doneCount <= batchSize) {
                        maybeAutoCalibrateFps(sourceCues, videoDurationSec)
                    }
                    statusMessage = "ترجمة عربية فورية متزامنة ($doneCount/$total سطر)"
                }
            }
            if (doneCount > 0) {
                val finalList = translatedMap.filterNotNull().sortedBy { it.startMs }
                if (translatedCueCache.size >= 8) {
                    val oldestKey = translatedCueCache.keys.firstOrNull()
                    if (oldestKey != null) translatedCueCache.remove(oldestKey)
                }
                translatedCueCache[cacheKey] = finalList
                statusMessage = "جاهز: ترجمة عربية متزامنة ($doneCount سطر)"
            }
        }
    }

    fun manualSearch(
        query: String,
        yearText: String,
        seasonText: String,
        episodeText: String,
        isSeries: Boolean
    ) {
        val cleanQ = query.trim()
        if (cleanQ.length < 2) {
            errorText = "اكتب اسم الفيلم أو المسلسل (حرفين على الأقل)"
            return
        }
        val year = yearText.trim().toIntOrNull()
        val season = seasonText.trim().toIntOrNull()
        val episode = episodeText.trim().toIntOrNull()

        activeJob?.cancel()
        isLoading = true
        errorText = null
        statusMessage = "جاري البحث عن \"$cleanQ\"..."

        activeJob = scope.launch {
            val matches = withContext(Dispatchers.IO) {
                if (cleanQ.startsWith("tt", true) && cleanQ.length >= 7) {
                    listOf(MediaSearchMatch(cleanQ.lowercase(), cleanQ, year, isSeries, score = 200))
                } else {
                    SubtitleSmartEngine.searchMediaMatches(cleanQ, year, isSeries)
                }
            }
            searchMatches.clear()
            searchMatches.addAll(matches.take(8))

            val best = matches.firstOrNull()
            if (best == null) {
                isLoading = false
                statusMessage = "لا توجد نتائج لـ \"$cleanQ\""
                errorText = "جرّب كتابة الاسم الإنجليزي للفيلم"
                return@launch
            }
            detectedIdentity = ParsedMediaIdentity(
                rawTitle = cleanQ,
                cleanTitle = best.title,
                searchQueries = listOf(cleanQ),
                year = best.year ?: year,
                season = season ?: detectedIdentity?.season,
                episode = episode ?: detectedIdentity?.episode,
                isSeries = best.isSeries,
                imdbId = best.imdbId,
                releaseHints = detectedIdentity?.releaseHints ?: emptySet()
            )
            fetchTracksForMatch(best, season ?: detectedIdentity?.season, episode ?: detectedIdentity?.episode)
        }
    }

    fun selectMediaMatch(match: MediaSearchMatch, season: Int?, episode: Int?) {
        activeJob?.cancel()
        isLoading = true
        errorText = null
        statusMessage = "جاري جلب الترجمات العربية لـ ${match.title}..."
        activeJob = scope.launch {
            fetchTracksForMatch(match, season, episode)
        }
    }

    private suspend fun fetchTracksForMatch(match: MediaSearchMatch, season: Int?, episode: Int?) {
        val osTracks = withContext(Dispatchers.IO) {
            SubtitleSmartEngine.fetchOpenSubtitlesV3Tracks(
                imdbId = match.imdbId,
                isSeries = match.isSeries,
                season = if (match.isSeries) (season ?: 1) else null,
                episode = if (match.isSeries) (episode ?: 1) else null,
                releaseHints = detectedIdentity?.releaseHints ?: emptySet()
            )
        }
        val ytsTracks = if (!match.isSeries) {
            withContext(Dispatchers.IO) {
                SubtitleSmartEngine.fetchYtsSubsTracks(
                    imdbId = match.imdbId,
                    releaseHints = detectedIdentity?.releaseHints ?: emptySet()
                )
            }
        } else emptyList()
        val keepLocal = candidates.filter { it.sourceName == "مُلتقط من الموقع" || it.sourceName == "HLS مدمج" || it.sourceName == "ملف محلي" }
        val combined = (keepLocal + ytsTracks + osTracks)
            .distinctBy { it.url }
            .sortedWith(
                compareByDescending<SubtitleTrackCandidate> { it.isArabic }
                    .thenByDescending { it.matchScore }
            )
        candidates.clear()
        candidates.addAll(combined)
        isLoading = false
        val arCount = combined.count { it.isArabic }
        statusMessage = if (arCount > 0) "تم العثور على $arCount ترجمة عربية لـ ${match.title} (OpenSubtitles + YTS)" else "لا توجد ترجمة عربية جاهزة لـ ${match.title} — تتوفر ${combined.size} نسخة للترجمة الفورية"
    }

    fun selectCandidate(
        candidate: SubtitleTrackCandidate,
        videoDurationSec: Float,
        onLoaded: ((SubtitleTrackCandidate) -> Unit)? = null
    ) {
        activeJob?.cancel()
        activeTranslateJob?.cancel()
        isEnabled = true
        isLoading = true
        errorText = null
        statusMessage = "جاري تحميل ${candidate.label}..."
        activeJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                SubtitleSmartEngine.fetchAndParseSubtitles(candidate.url, candidate.isEmbeddedHls)
            }
            isLoading = false
            if (loaded.isEmpty()) {
                errorText = "تعذر قراءة ملف الترجمة أو أنه فارغ — جرّب نسخة أخرى"
                statusMessage = "فشل تحميل الترجمة"
                return@launch
            }
            activeCandidate = candidate
            offsetMs = 0L
            timeScale = 1.0f
            userManuallySetScale = false
            replaceCues(loaded)
            maybeAutoCalibrateFps(loaded, videoDurationSec)
            statusMessage = "نشط: ${candidate.label} (${loaded.size} سطر)"
            onLoaded?.invoke(candidate)
        }
    }

    fun loadFromCustomUrl(
        url: String,
        videoDurationSec: Float,
        label: String = "رابط ترجمة مخصص",
        onLoaded: ((SubtitleTrackCandidate) -> Unit)? = null
    ) {
        val clean = url.trim()
        if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
            errorText = "أدخل رابط ترجمة صحيح يبدأ بـ http:// أو https://"
            return
        }
        val cand = SubtitleTrackCandidate(
            id = "custom_${clean.hashCode()}",
            label = label,
            sourceName = "رابط مخصص",
            lang = "ar",
            isArabic = true,
            url = clean,
            releaseName = clean.substringAfterLast('/').substringBefore('?').take(80),
            matchScore = 999,
            scoreReason = "مُضاف يدوياً",
            isEmbeddedHls = clean.contains(".m3u8", true)
        )
        candidates.removeAll { it.url == clean }
        candidates.add(0, cand)
        selectCandidate(cand, videoDurationSec, onLoaded)
    }

    fun loadFromLocalUri(
        context: Context,
        uri: Uri,
        displayName: String,
        videoDurationSec: Float
    ) {
        activeJob?.cancel()
        activeTranslateJob?.cancel()
        isEnabled = true
        isLoading = true
        errorText = null
        statusMessage = "جاري قراءة ملف الترجمة المحلي..."
        activeJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching emptyList()
                    val decoded = SubtitleSmartEngine.decodeSubtitleBytes(bytes)
                    SubtitleSmartEngine.parseAnySubtitleText(decoded)
                }.getOrDefault(emptyList())
            }
            isLoading = false
            if (loaded.isEmpty()) {
                errorText = "تعذر تحليل الملف — تأكد أنه بصيغة .srt أو .vtt أو .ass"
                statusMessage = "ملف ترجمة غير صالح"
                return@launch
            }
            val cand = SubtitleTrackCandidate(
                id = "local_${System.currentTimeMillis()}",
                label = displayName.ifBlank { "ملف ترجمة محلي" },
                sourceName = "ملف محلي",
                lang = "ar",
                isArabic = true,
                url = uri.toString(),
                releaseName = "محفوظ على الجهاز",
                matchScore = 1000,
                scoreReason = "ملف محلي"
            )
            activeCandidate = cand
            candidates.removeAll { it.sourceName == "ملف محلي" }
            candidates.add(0, cand)
            offsetMs = 0L
            timeScale = 1.0f
            userManuallySetScale = false
            replaceCues(loaded)
            maybeAutoCalibrateFps(loaded, videoDurationSec)
            statusMessage = "نشط محلياً: ${cand.label} (${loaded.size} سطر)"
        }
    }

    fun applyRemoteRoomSubtitle(
        url: String,
        label: String,
        lang: String,
        remoteOffsetMs: Long,
        remoteTimeScale: Float,
        remoteEnabled: Boolean,
        isEmbeddedHls: Boolean,
        videoDurationSec: Float
    ) {
        if (!remoteEnabled) {
            isEnabled = false
            bumpSyncEpoch()
            return
        }
        offsetMs = remoteOffsetMs.coerceIn(-120_000L, 120_000L)
        timeScale = remoteTimeScale.coerceIn(0.85f, 1.20f)
        userManuallySetScale = true
        bumpSyncEpoch()
        if (url.isBlank()) return
        if (activeCandidate?.url == url && immutableCues.isNotEmpty()) {
            isEnabled = true
            bumpSyncEpoch()
            return
        }
        val cand = SubtitleTrackCandidate(
            id = "room_${url.hashCode()}",
            label = label.ifBlank { "ترجمة الغرفة المتزامنة" },
            sourceName = "مزامنة الغرفة",
            lang = lang.ifBlank { "ar" },
            isArabic = lang.startsWith("ar", true) || label.contains("عرب"),
            url = url,
            releaseName = "مشترك مع أعضاء الغرفة",
            matchScore = 950,
            scoreReason = "مزامنة المضيف ⚡",
            isEmbeddedHls = isEmbeddedHls
        )
        selectCandidate(cand, videoDurationSec) {
            offsetMs = remoteOffsetMs.coerceIn(-120_000L, 120_000L)
            timeScale = remoteTimeScale.coerceIn(0.85f, 1.20f)
            userManuallySetScale = true
            bumpSyncEpoch()
        }
    }
}
