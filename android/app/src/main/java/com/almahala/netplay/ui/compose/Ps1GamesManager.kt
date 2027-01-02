package com.almahala.netplay.ui.compose

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.almahala.netplay.network.CloudflareClient
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Ps1GameItem(
    val id: String,
    val title: String,
    val description: String = "",
    val coverUrl: String = "",
    val romUrl: String = "",
    val fileName: String = "",
    val fileSize: Long = 0L,
    val category: String = "كلاسيك",
    val platform: String = "ps1",
    val createdAt: Long = 0L,
    val localPath: String = "",
    val localCoverPath: String = "",
    val isDownloaded: Boolean = false
)

data class EmulatorPlatform(
    val id: String,
    val name: String,
    val shortName: String,
    val coreFileName: String,
    val coreUrl: String = "",
    val biosUrl: String = "",
    val biosFileName: String = "",
    val biosFileSize: Long = 0L,
    val extensions: String = "",
    val accentColorHex: String = "#2563EB",
    val requiresBios: Boolean = false,
    val enabled: Boolean = true,
    val updatedAt: Long = 0L
)

data class Ps1RoomItem(
    val roomId: String,
    val roomCode: String,
    val title: String,
    val platform: String = "ps1",
    val currentGameTitle: String = "",
    val coverUrl: String = "",
    val hostId: String = "",
    val hostName: String = "لاعب المحلة",
    val privacyMode: RoomPrivacyMode = RoomPrivacyMode.PUBLIC,
    val membersCount: Int = 1,
    val createdAt: Long = 0L
)

data class Ps1EmulatorConfig(
    val biosUrl: String = "",
    val biosFileName: String = "",
    val biosFileSize: Long = 0L,
    val coreUrl: String = "",
    val coreFileName: String = "",
    val autoSyncBios: Boolean = true,
    val audioEnabled: Boolean = true,
    val defaultVolume: Float = 1.0f,
    val frameSkip: Int = 0,
    val hapticsDefault: Boolean = true,
    val updatedAt: Long = 0L
)

object Ps1GamesManager {
    private const val PREFS_NAME = "ps1_games_library_prefs"
    private const val KEY_DOWNLOADED = "downloaded_games_v1"
    private const val KEY_CATALOG_CACHE = "catalog_games_cache_v1"
    private const val KEY_EMU_CONFIG = "emulator_config_v1"
    private const val KEY_EMULATORS_CACHE = "emulators_registry_v1"
    private const val KEY_ROOMS_CACHE = "ps1_rooms_local_v1"
    private const val KEY_SYNCED_BIOS_SIG = "synced_bios_sig_v1"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val supportedExtensions = setOf(
        "bin", "iso", "chd", "pbp", "cue", "img", "ccd", "m3u",
        "md", "gen", "smd", "sms", "gg", "smc", "sfc", "fig",
        "nes", "fds", "gba", "gbc", "gb", "n64", "z64", "v64",
        "nds", "dsi", "ids", "cdi", "gdi", "elf", "isz", "zso",
        "a26", "cso", "7z", "zip"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun getRomsDir(context: Context): File {
        val dir = File(context.filesDir, "roms")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getCoversDir(context: Context): File {
        val dir = File(context.filesDir, "ps1_covers")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "غير محدد"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format("%.2f GB", gb)
            mb >= 1.0 -> String.format("%.1f MB", mb)
            else -> String.format("%.0f KB", kb.coerceAtLeast(1.0))
        }
    }

    private fun sanitizeFileName(raw: String, fallbackExt: String = ".bin"): String {
        val cleaned = raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(120)
        if (cleaned.isBlank()) return "ps1_game_${System.currentTimeMillis()}$fallbackExt"
        return if (cleaned.contains(".")) cleaned else "$cleaned$fallbackExt"
    }

    private fun toJson(item: Ps1GameItem): JSONObject = JSONObject().apply {
        put("id", item.id)
        put("title", item.title)
        put("description", item.description)
        put("cover_url", item.coverUrl)
        put("rom_url", item.romUrl)
        put("file_name", item.fileName)
        put("file_size", item.fileSize)
        put("category", item.category)
        put("platform", item.platform)
        put("created_at", item.createdAt)
        put("local_path", item.localPath)
        put("local_cover_path", item.localCoverPath)
        put("is_downloaded", item.isDownloaded)
    }

    private fun normalizeCatalogUrl(raw: String, baseUrl: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val cleanBase = baseUrl.trimEnd('/')
        val legacyPrefixes = listOf(
            "https://al-mahalla.ahmed1986y.com",
            "http://al-mahalla.ahmed1986y.com",
            "https://api.ahmed1986y.com",
            "http://api.ahmed1986y.com",
            "https://al-mahalla.ahmed1986y5.workers.dev",
            "http://al-mahalla.ahmed1986y5.workers.dev"
        )
        for (prefix in legacyPrefixes) {
            if (trimmed.startsWith(prefix, ignoreCase = true)) {
                return cleanBase + trimmed.substring(prefix.length)
            }
        }
        return if (trimmed.startsWith("/")) "$cleanBase$trimmed" else trimmed
    }

    fun cleanDisplayTitle(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val decoded = runCatching {
            if (trimmed.contains("%")) java.net.URLDecoder.decode(trimmed, "UTF-8") else trimmed
        }.getOrDefault(trimmed)
        return decoded
            .replace(Regex("\\+(?=[A-Za-z0-9(\\[])"), " ")
            .replace(Regex("(?<=[A-Za-z0-9)\\]])\\+"), " ")
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun detectGamePlatform(
        fileName: String,
        fileSize: Long,
        declaredPlatform: String,
        localPath: String = ""
    ): String {
        val cleanDeclared = declaredPlatform.trim().lowercase().let {
            if (it == "sega" || it == "megadrive") "genesis" else it.ifBlank { "ps1" }
        }
        if (localPath.isNotBlank()) {
            val localFile = File(localPath)
            val fromHeader = com.almahala.netplay.core.CoreManager.detectRomPlatformFromHeader(localFile)
            if (!fromHeader.isNullOrBlank()) return fromHeader
        }
        val low = cleanDisplayTitle(fileName).lowercase()
        val ext = low.substringAfterLast('.', "")
        return when {
            ext in setOf("md", "gen", "smd", "sms", "gg", "sg", "32x") -> "genesis"
            ext in setOf("sfc", "smc", "fig") -> "snes"
            ext in setOf("nes", "fds") -> "nes"
            ext == "gba" -> "gba"
            ext in setOf("gb", "gbc") -> "gbc"
            ext in setOf("n64", "z64", "v64") -> "n64"
            ext in setOf("nds", "dsi", "ids") -> "nds"
            ext in setOf("cdi", "gdi") -> "dreamcast"
            ext in setOf("elf", "isz", "zso") -> "ps2"
            ext == "a26" -> "atari2600"
            ext == "cso" -> "psp"
            cleanDeclared == "ps1" && ext == "iso" && fileSize > 800L * 1024L * 1024L -> "ps2"
            cleanDeclared == "ps1" && ext == "bin" && (
                (fileSize in 1L..(16L * 1024L * 1024L)) ||
                    low.contains("sega") || low.contains("genesis") || low.contains("mega drive") ||
                    low.contains("megadrive") || low.contains("umk3") || low.contains("mortal kombat") ||
                    low.contains("streets of rage") || low.contains("sonic") || low.contains("shinobi") ||
                    low.contains("golden axe") || low.contains("comix zone") || low.contains("tracks")
                ) -> "genesis"
            else -> cleanDeclared
        }
    }

    private fun fromJson(o: JSONObject, baseUrl: String): Ps1GameItem {
        val rawCover = o.optString("cover_url").ifBlank { o.optString("coverUrl") }.trim()
        val rawRom = o.optString("rom_url").ifBlank { o.optString("romUrl") }.trim()
        val coverUrl = normalizeCatalogUrl(rawCover, baseUrl)
        val romUrl = normalizeCatalogUrl(rawRom, baseUrl)
        val localPath = o.optString("local_path").trim()
        val localFile = if (localPath.isNotBlank()) File(localPath) else null
        val exists = localFile != null && localFile.isFile && localFile.length() > 0L
        val rawFileName = o.optString("file_name").ifBlank { o.optString("fileName") }
        val resolvedSize = o.optLong("file_size", o.optLong("fileSize", localFile?.length() ?: 0L))
        val rawTitle = o.optString("title").ifBlank { rawFileName.ifBlank { "لعبة" } }
        val cleanTitle = cleanDisplayTitle(rawTitle).ifBlank { rawTitle }
        val resolvedPlatform = detectGamePlatform(
            fileName = rawFileName.ifBlank { rawTitle },
            fileSize = resolvedSize,
            declaredPlatform = o.optString("platform", "ps1"),
            localPath = if (exists) localPath else ""
        )
        return Ps1GameItem(
            id = o.optString("id"),
            title = cleanTitle,
            description = o.optString("description"),
            coverUrl = coverUrl,
            romUrl = romUrl,
            fileName = rawFileName,
            fileSize = resolvedSize,
            category = o.optString("category", "كلاسيك").ifBlank { "كلاسيك" },
            platform = resolvedPlatform,
            createdAt = o.optLong("created_at", o.optLong("createdAt", 0L)),
            localPath = if (exists) localPath else "",
            localCoverPath = o.optString("local_cover_path"),
            isDownloaded = exists
        )
    }

    private fun saveDownloadedList(context: Context, list: List<Ps1GameItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        prefs(context).edit().putString(KEY_DOWNLOADED, arr.toString()).apply()
    }

    fun getDownloadedGames(context: Context): List<Ps1GameItem> {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val raw = prefs(context).getString(KEY_DOWNLOADED, "[]") ?: "[]"
        val stored = mutableListOf<Ps1GameItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val item = fromJson(obj, baseUrl)
                if (item.isDownloaded && item.localPath.isNotBlank()) {
                    stored.add(item)
                }
            }
        } catch (_: Throwable) {}

        val knownPaths = stored.map { it.localPath }.toMutableSet()
        val romsDir = getRomsDir(context)
        val extraLocal = romsDir.listFiles()
            ?.filter { f ->
                f.isFile && f.length() >= 2352L &&
                    f.extension.lowercase() in supportedExtensions &&
                    !f.name.endsWith(".part") &&
                    f.absolutePath !in knownPaths &&
                    !(f.extension.lowercase() == "cue" && File(f.parentFile, f.nameWithoutExtension + ".bin").exists()) &&
                    !(f.extension.lowercase() == "cue" && File(f.parentFile, f.nameWithoutExtension + ".img").exists())
            }
            ?.map { f ->
                val detectedPlat = detectGamePlatform(
                    fileName = f.name,
                    fileSize = f.length(),
                    declaredPlatform = "ps1",
                    localPath = f.absolutePath
                )
                Ps1GameItem(
                    id = "local_${f.name.hashCode()}",
                    title = cleanDisplayTitle(f.nameWithoutExtension).ifBlank { f.name },
                    description = "لعبة محفوظة محلياً على جهازك",
                    fileName = f.name,
                    fileSize = f.length(),
                    category = "محلي",
                    platform = detectedPlat,
                    createdAt = f.lastModified(),
                    localPath = f.absolutePath,
                    isDownloaded = true
                )
            }
            ?: emptyList()

        return (stored + extraLocal).sortedByDescending { it.createdAt }
    }

    fun getCachedCatalog(context: Context): List<Ps1GameItem> {
        val baseUrl = CloudflareClient.getBaseUrl(context)
        val downloadedById = getDownloadedGames(context).associateBy { it.id }
        val raw = prefs(context).getString(KEY_CATALOG_CACHE, "[]") ?: "[]"
        val out = mutableListOf<Ps1GameItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val base = fromJson(obj, baseUrl)
                val dl = downloadedById[base.id]
                out.add(
                    if (dl != null) base.copy(
                        localPath = dl.localPath,
                        localCoverPath = dl.localCoverPath,
                        fileSize = if (base.fileSize > 0L) base.fileSize else dl.fileSize,
                        isDownloaded = true
                    ) else base
                )
            }
        } catch (_: Throwable) {}
        return out
    }

    fun fetchCatalog(
        context: Context,
        callback: (success: Boolean, games: List<Ps1GameItem>, error: String?) -> Unit
    ) {
        val appCtx = context.applicationContext ?: context
        val primaryBase = CloudflareClient.getBaseUrl(appCtx).trimEnd('/')
        val defaultBase = CloudflareClient.getDefaultBaseUrl().trimEnd('/')

        fun runRequest(baseUrl: String, allowFallback: Boolean) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl/api/ps1/games")
                .cacheControl(CacheControl.FORCE_NETWORK)
                .addHeader("Cache-Control", "no-cache")
                .get()
            httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (allowFallback && !baseUrl.equals(defaultBase, ignoreCase = true)) {
                        runRequest(defaultBase, false)
                        return
                    }
                    val cached = getCachedCatalog(appCtx)
                    mainHandler.post {
                        callback(false, cached, "تعذر الاتصال بخادم الألعاب: ${e.message ?: "خطأ في الشبكة"}")
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val bodyStr = response.use { it.body?.string() ?: "{}" }
                    if (!response.isSuccessful) {
                        if (allowFallback && (response.code == 404 || response.code >= 500) && !baseUrl.equals(defaultBase, ignoreCase = true)) {
                            runRequest(defaultBase, false)
                            return
                        }
                        val cached = getCachedCatalog(appCtx)
                        mainHandler.post {
                            callback(false, cached, "تعذر جلب قائمة الألعاب (${response.code})")
                        }
                        return
                    }
                    try {
                        val json = JSONObject(bodyStr)
                        val arr = json.optJSONArray("games") ?: JSONArray()
                        val downloadedById = getDownloadedGames(appCtx).associateBy { it.id }
                        val parsed = mutableListOf<Ps1GameItem>()
                        val cacheArr = JSONArray()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val base = fromJson(obj, baseUrl)
                            if (base.id.isBlank() || base.title.isBlank()) continue
                            cacheArr.put(obj)
                            val dl = downloadedById[base.id]
                            parsed.add(
                                if (dl != null) base.copy(
                                    localPath = dl.localPath,
                                    localCoverPath = dl.localCoverPath,
                                    fileSize = if (base.fileSize > 0L) base.fileSize else dl.fileSize,
                                    isDownloaded = true
                                ) else base
                            )
                        }
                        prefs(appCtx).edit().putString(KEY_CATALOG_CACHE, cacheArr.toString()).apply()
                        mainHandler.post { callback(true, parsed, null) }
                    } catch (_: Throwable) {
                        val cached = getCachedCatalog(appCtx)
                        mainHandler.post { callback(false, cached, "بيانات الألعاب غير صالحة") }
                    }
                }
            })
        }

        runRequest(primaryBase, true)
    }

    fun downloadGame(
        context: Context,
        game: Ps1GameItem,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
        onFinished: (success: Boolean, updatedGame: Ps1GameItem?, error: String?) -> Unit
    ): Call? {
        val activeBase = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val defaultBase = CloudflareClient.getDefaultBaseUrl().trimEnd('/')
        val resolvedRomUrl = normalizeCatalogUrl(game.romUrl, activeBase)
        if (resolvedRomUrl.isBlank()) {
            onFinished(false, null, "رابط تحميل اللعبة غير متوفر")
            return null
        }
        val fallbackRomUrl = run {
            val candidate = if (game.romUrl.startsWith("/")) {
                normalizeCatalogUrl(game.romUrl, defaultBase)
            } else if (resolvedRomUrl.startsWith(activeBase, ignoreCase = true) && !activeBase.equals(defaultBase, ignoreCase = true)) {
                defaultBase + resolvedRomUrl.substring(activeBase.length)
            } else {
                ""
            }
            if (candidate.isNotBlank() && !candidate.equals(resolvedRomUrl, ignoreCase = true)) candidate else ""
        }
        val romsDir = getRomsDir(context)
        val safeName = sanitizeFileName(
            game.fileName.ifBlank { "${game.id}.bin" }
        )
        val finalFile = File(romsDir, "${sanitizeFileName(game.id, "")}_$safeName")
        val partFile = File(romsDir, "${finalFile.name}.part")

        var primaryCall: Call? = null
        fun runDownloadAttempt(targetUrl: String, allowFallback: Boolean): Call {
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .addHeader("Cache-Control", "no-cache")
                .get()

            val call = httpClient.newCall(reqBuilder.build())
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    val wasCanceled = call.isCanceled() || (primaryCall?.isCanceled() == true)
                    if (!wasCanceled && allowFallback && fallbackRomUrl.isNotBlank()) {
                        runDownloadAttempt(fallbackRomUrl, false)
                        return
                    }
                    runCatching { partFile.delete() }
                    val msg = if (wasCanceled) "تم إلغاء التحميل" else "فشل تحميل اللعبة: ${e.message ?: "خطأ في الشبكة"}"
                    mainHandler.post { onFinished(false, null, msg) }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val wasCanceled = call.isCanceled() || (primaryCall?.isCanceled() == true)
                        if (!resp.isSuccessful) {
                            if (!wasCanceled && allowFallback && fallbackRomUrl.isNotBlank() && (resp.code == 404 || resp.code >= 500)) {
                                runDownloadAttempt(fallbackRomUrl, false)
                                return
                            }
                            runCatching { partFile.delete() }
                            mainHandler.post { onFinished(false, null, "تعذر تحميل ملف اللعبة (${resp.code})") }
                            return
                        }
                    val body = resp.body
                    if (body == null) {
                        mainHandler.post { onFinished(false, null, "استجابة التحميل فارغة") }
                        return
                    }
                    try {
                        val contentLen = body.contentLength()
                        val expectedTotal = when {
                            contentLen > 0L -> contentLen
                            game.fileSize > 0L -> game.fileSize
                            else -> 0L
                        }
                        var totalRead = 0L
                        var lastPct = -1
                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    if (call.isCanceled()) throw IOException("canceled")
                                    val r = input.read(buf)
                                    if (r == -1) break
                                    output.write(buf, 0, r)
                                    totalRead += r
                                    val pct = if (expectedTotal > 0L) {
                                        ((totalRead * 100L) / expectedTotal).toInt().coerceIn(0, 99)
                                    } else {
                                        0
                                    }
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        mainHandler.post { onProgress(pct, totalRead, expectedTotal) }
                                    }
                                }
                                output.flush()
                            }
                        }
                        if (totalRead < 1024L) {
                            runCatching { partFile.delete() }
                            mainHandler.post { onFinished(false, null, "ملف اللعبة المحمل صغير جداً أو غير صالح") }
                            return
                        }
                        val cdHeader = resp.header("Content-Disposition").orEmpty()
                        val cdFileName = Regex("""filename="?([^";\r\n]+)"?""", RegexOption.IGNORE_CASE)
                            .find(cdHeader)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                        val serverExt = cdFileName.substringAfterLast('.', "").lowercase()
                            .takeIf { it.matches(Regex("[a-z0-9]{1,6}")) }.orEmpty()
                        val localExt = finalFile.extension.lowercase()
                        val resolvedFinalFile = if (serverExt.isNotBlank() && serverExt != localExt) {
                            File(romsDir, finalFile.nameWithoutExtension + "." + serverExt)
                        } else {
                            finalFile
                        }
                        if (resolvedFinalFile.exists()) resolvedFinalFile.delete()
                        if (!partFile.renameTo(resolvedFinalFile)) {
                            partFile.copyTo(resolvedFinalFile, overwrite = true)
                            partFile.delete()
                        }

                        // Best-effort offline cache of cover image
                        var cachedCoverPath = ""
                        if (game.coverUrl.isNotBlank()) {
                            try {
                                val coverReq = Request.Builder().url(game.coverUrl).get().build()
                                httpClient.newCall(coverReq).execute().use { cResp ->
                                    if (cResp.isSuccessful) {
                                        val bytes = cResp.body?.bytes()
                                        if (bytes != null && bytes.size > 64) {
                                            val cFile = File(getCoversDir(context), "${sanitizeFileName(game.id, "")}_cover.img")
                                            cFile.writeBytes(bytes)
                                            cachedCoverPath = cFile.absolutePath
                                        }
                                    }
                                }
                            } catch (_: Throwable) {}
                        }

                        val downloadedItem = game.copy(
                            localPath = resolvedFinalFile.absolutePath,
                            localCoverPath = cachedCoverPath,
                            fileName = if (serverExt.isNotBlank() && serverExt != localExt) {
                                game.fileName.substringBeforeLast('.') + "." + serverExt
                            } else game.fileName,
                            fileSize = resolvedFinalFile.length(),
                            isDownloaded = true,
                            createdAt = if (game.createdAt > 0L) game.createdAt else System.currentTimeMillis()
                        )
                        val existing = getDownloadedGames(context)
                            .filterNot { it.id == downloadedItem.id || it.localPath == downloadedItem.localPath }
                        saveDownloadedList(context, listOf(downloadedItem) + existing)
                        mainHandler.post {
                            onProgress(100, finalFile.length(), finalFile.length())
                            onFinished(true, downloadedItem, null)
                        }
                    } catch (t: Throwable) {
                        runCatching { partFile.delete() }
                        val msg = if (call.isCanceled() || (primaryCall?.isCanceled() == true)) "تم إلغاء التحميل" else "خطأ أثناء حفظ ملف اللعبة: ${t.message ?: t.javaClass.simpleName}"
                        mainHandler.post { onFinished(false, null, msg) }
                    }
                }
            }
        })
        return call
        }
        primaryCall = runDownloadAttempt(resolvedRomUrl, true)
        return primaryCall
    }

    fun deleteDownloadedGame(context: Context, game: Ps1GameItem): Boolean {
        return try {
            if (game.localPath.isNotBlank()) {
                val f = File(game.localPath)
                val safeExtractedPrefix = f.nameWithoutExtension.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
                if (f.exists()) f.delete()
                val autoCue = File(f.parentFile, f.nameWithoutExtension + ".cue")
                if (autoCue.exists()) autoCue.delete()
                val extractedRoot = File(context.filesDir, "roms/extracted")
                if (extractedRoot.isDirectory && safeExtractedPrefix.isNotBlank()) {
                    extractedRoot.listFiles()
                        ?.filter { it.isDirectory && it.name.startsWith("${safeExtractedPrefix}_") }
                        ?.forEach { it.deleteRecursively() }
                }
            }
            if (game.localCoverPath.isNotBlank()) {
                val cf = File(game.localCoverPath)
                if (cf.exists()) cf.delete()
            }
            val next = getDownloadedGames(context)
                .filterNot { it.id == game.id || (game.localPath.isNotBlank() && it.localPath == game.localPath) }
            saveDownloadedList(context, next)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getCachedEmulatorConfig(context: Context): Ps1EmulatorConfig {
        val raw = prefs(context).getString(KEY_EMU_CONFIG, null) ?: return Ps1EmulatorConfig()
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        return runCatching {
            val o = JSONObject(raw)
            val rawBios = o.optString("bios_url").trim()
            val rawCore = o.optString("core_url").trim()
            Ps1EmulatorConfig(
                biosUrl = if (rawBios.startsWith("/")) "$baseUrl$rawBios" else rawBios,
                biosFileName = o.optString("bios_file_name").trim(),
                biosFileSize = o.optLong("bios_file_size", 0L),
                coreUrl = if (rawCore.startsWith("/")) "$baseUrl$rawCore" else rawCore,
                coreFileName = o.optString("core_file_name").trim(),
                autoSyncBios = o.optBoolean("auto_sync_bios", true),
                audioEnabled = o.optBoolean("audio_enabled", true),
                defaultVolume = o.optDouble("default_volume", 1.0).toFloat().coerceIn(0f, 1f),
                frameSkip = o.optInt("frame_skip", 0).coerceIn(0, 4),
                hapticsDefault = o.optBoolean("haptics_default", true),
                updatedAt = o.optLong("updated_at", 0L)
            )
        }.getOrDefault(Ps1EmulatorConfig())
    }

    fun hasLocalBios(context: Context): Boolean {
        val systemDir = File(context.filesDir, "system")
        return systemDir.listFiles()?.any { it.isFile && it.length() >= 64 * 1024L } == true
    }

    fun fetchAndSyncEmulatorConfig(
        context: Context,
        onComplete: ((config: Ps1EmulatorConfig, biosReady: Boolean) -> Unit)? = null
    ) {
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val reqBuilder = Request.Builder().url("$baseUrl/api/ps1/config").get()

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val cached = getCachedEmulatorConfig(context)
                val ready = hasLocalBios(context)
                mainHandler.post { onComplete?.invoke(cached, ready) }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val cached = getCachedEmulatorConfig(context)
                    val ready = hasLocalBios(context)
                    mainHandler.post { onComplete?.invoke(cached, ready) }
                    return
                }
                try {
                    val cfgObj = JSONObject(bodyStr).optJSONObject("config") ?: JSONObject()
                    prefs(context).edit().putString(KEY_EMU_CONFIG, cfgObj.toString()).apply()
                    val cfg = getCachedEmulatorConfig(context)

                    // Silently download BIOS configured by Admin if needed
                    if (cfg.autoSyncBios && cfg.biosUrl.isNotBlank()) {
                        val safeBiosName = sanitizeFileName(
                            cfg.biosFileName.ifBlank { "SCPH1001.BIN" },
                            ".BIN"
                        )
                        val systemDir = File(context.filesDir, "system").apply { if (!exists()) mkdirs() }
                        val targetBios = File(systemDir, safeBiosName)
                        val sig = "${cfg.biosUrl}|${cfg.biosFileSize}|${cfg.updatedAt}"
                        val prevSig = prefs(context).getString(KEY_SYNCED_BIOS_SIG, "")

                        if (!targetBios.isFile || targetBios.length() < 256L || prevSig != sig) {
                            val biosReq = Request.Builder().url(cfg.biosUrl).get().build()
                            runCatching {
                                httpClient.newCall(biosReq).execute().use { bResp ->
                                    if (bResp.isSuccessful) {
                                        val bytes = bResp.body?.bytes()
                                        if (bytes != null && bytes.size >= 256) {
                                            saveBiosWithAliases(systemDir, safeBiosName, "ps1", bytes)
                                            prefs(context).edit().putString(KEY_SYNCED_BIOS_SIG, sig).apply()
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val ready = hasLocalBios(context)
                    mainHandler.post { onComplete?.invoke(cfg, ready) }
                } catch (_: Throwable) {
                    val cached = getCachedEmulatorConfig(context)
                    val ready = hasLocalBios(context)
                    mainHandler.post { onComplete?.invoke(cached, ready) }
                }
            }
        })
    }

    fun ensurePs1BiosReadyBlocking(context: Context) {
        if (hasLocalBios(context)) return
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val reqBuilder = Request.Builder().url("$baseUrl/api/ps1/config").get()
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val bodyStr = resp.body?.string() ?: "{}"
                val cfgObj = JSONObject(bodyStr).optJSONObject("config") ?: return@use
                prefs(context).edit().putString(KEY_EMU_CONFIG, cfgObj.toString()).apply()
                val cfg = getCachedEmulatorConfig(context)
                if (cfg.autoSyncBios && cfg.biosUrl.isNotBlank()) {
                    val safeBiosName = sanitizeFileName(cfg.biosFileName.ifBlank { "SCPH1001.BIN" }, ".BIN")
                    val systemDir = File(context.filesDir, "system").apply { if (!exists()) mkdirs() }
                    httpClient.newCall(Request.Builder().url(cfg.biosUrl).get().build()).execute().use { bResp ->
                        if (bResp.isSuccessful) {
                            val bytes = bResp.body?.bytes()
                            if (bytes != null && bytes.size >= 256) {
                                saveBiosWithAliases(systemDir, safeBiosName, "ps1", bytes)
                                val sig = "${cfg.biosUrl}|${cfg.biosFileSize}|${cfg.updatedAt}"
                                prefs(context).edit().putString(KEY_SYNCED_BIOS_SIG, sig).apply()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun saveBiosWithAliases(
        sysDir: File,
        safeName: String,
        emulatorId: String,
        bytes: ByteArray
    ) {
        val target = File(sysDir, safeName)
        target.writeBytes(bytes)
        if (safeName.endsWith(".zip", true)) {
            val sysCanonical = sysDir.canonicalPath + File.separator
            java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val entryName = File(entry.name).name
                        if (entryName.isNotBlank()) {
                            val outFile = File(sysDir, entryName)
                            if (outFile.canonicalPath.startsWith(sysCanonical)) {
                                outFile.outputStream().use { zis.copyTo(it) }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        // pcsx_rearmed scans for scph* filenames; if openbios.bin is used and no scph* exists, alias scph5501.bin
        if (emulatorId.equals("ps1", true) && safeName.equals("openbios.bin", true)) {
            val hasRetailScph = sysDir.listFiles()?.any {
                it.isFile && it.name.lowercase().startsWith("scph") && it.length() >= 256 * 1024L
            } == true
            if (!hasRetailScph) {
                File(sysDir, "scph5501.bin").writeBytes(bytes)
            }
        }
        // Genesis Plus GX optional BIOS aliases (Mega Drive/Genesis runs BIOS-free; CD/MD BIOS optional)
        if ((emulatorId.equals("genesis", true) || emulatorId.equals("sega", true)) && !safeName.endsWith(".zip", true)) {
            val lowName = safeName.lowercase()
            if (lowName.contains("bios_md") || lowName.contains("genesis_bios") || lowName.contains("md_bios")) {
                File(sysDir, "bios_MD.bin").writeBytes(bytes)
            } else if (lowName.contains("cd_u") || lowName.contains("segacd_u") || lowName.contains("us_scd")) {
                File(sysDir, "bios_CD_U.bin").writeBytes(bytes)
            } else if (lowName.contains("cd_e") || lowName.contains("eu_mcd")) {
                File(sysDir, "bios_CD_E.bin").writeBytes(bytes)
            } else if (lowName.contains("cd_j") || lowName.contains("jp_mcd")) {
                File(sysDir, "bios_CD_J.bin").writeBytes(bytes)
            }
        }
        // FinalBurn Neo Arcade keeps BIOS zips intact inside system/fbneo/ AND system/
        if (emulatorId.equals("arcade", true) || emulatorId.equals("fbneo", true)) {
            val fbneoDir = File(sysDir, "fbneo").apply { if (!exists()) mkdirs() }
            File(fbneoDir, safeName).writeBytes(bytes)
        }
        // PS2 (Play! / optional LRPS2) stores optional retail BIOS inside system/pcsx2/bios/ AND saves/Play Data Files/bios/
        if (emulatorId.equals("ps2", true) || emulatorId.equals("play", true) || emulatorId.equals("pcsx2", true)) {
            val ps2BiosDirs = listOfNotNull(
                File(sysDir, "pcsx2/bios").apply { if (!exists()) mkdirs() },
                sysDir.parentFile?.let { File(it, "saves/Play Data Files/bios").apply { if (!exists()) mkdirs() } }
            )
            ps2BiosDirs.forEach { ps2BiosDir ->
                File(ps2BiosDir, safeName).writeBytes(bytes)
                if (safeName.endsWith(".zip", true)) {
                    val canonical = ps2BiosDir.canonicalPath + File.separator
                    runCatching {
                        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory) {
                                    val entryName = File(entry.name).name
                                    val outFile = File(ps2BiosDir, entryName)
                                    if (entryName.isNotBlank() && outFile.canonicalPath.startsWith(canonical)) {
                                        outFile.outputStream().use { zis.copyTo(it) }
                                    }
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                    }
                }
            }
        }
        // Dreamcast (Flycast) stores optional BIOS inside system/dc/
        if (emulatorId.equals("dreamcast", true) || emulatorId.equals("dc", true)) {
            val dcDir = File(sysDir, "dc").apply { if (!exists()) mkdirs() }
            File(dcDir, safeName).writeBytes(bytes)
            if (safeName.endsWith(".zip", true)) {
                val canonical = dcDir.canonicalPath + File.separator
                runCatching {
                    java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val entryName = File(entry.name).name
                                val outFile = File(dcDir, entryName)
                                if (entryName.isNotBlank() && outFile.canonicalPath.startsWith(canonical)) {
                                    outFile.outputStream().use { zis.copyTo(it) }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
            }
        }
        // Nintendo DS / DSi (melonDS & DeSmuME) stores optional BIOS inside system/melonDS/ AND system/
        if (emulatorId.equals("nds", true) || emulatorId.equals("ds", true)) {
            val ndsDirs = listOf(
                File(sysDir, "melonDS").apply { if (!exists()) mkdirs() },
                sysDir
            )
            val ndsCanonical = File(sysDir, "melonDS").canonicalPath + File.separator
            val sysCanonical = sysDir.canonicalPath + File.separator
            if (safeName.endsWith(".zip", true)) {
                runCatching {
                    java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val entryName = File(entry.name).name
                                if (entryName.isNotBlank()) {
                                    val entryBytes = zis.readBytes()
                                    val outMelon = File(ndsDirs[0], entryName)
                                    val outSys = File(ndsDirs[1], entryName)
                                    if (outMelon.canonicalPath.startsWith(ndsCanonical)) {
                                        outMelon.writeBytes(entryBytes)
                                    }
                                    if (outSys.canonicalPath.startsWith(sysCanonical)) {
                                        outSys.writeBytes(entryBytes)
                                    }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
            } else {
                val outMelon = File(ndsDirs[0], safeName)
                if (outMelon.canonicalPath.startsWith(ndsCanonical)) {
                    outMelon.writeBytes(bytes)
                }
            }
        }
    }

    // =========================================================================
    // MULTI-CONSOLE EMULATORS REGISTRY (PS1, PS2, Sega, SNES, NES, GBA, NDS, Dreamcast, PSP, Arcade)
    // =========================================================================
    fun getBuiltinEmulators(): List<EmulatorPlatform> = listOf(
        EmulatorPlatform("ps1", "بلايستيشن 1 (PS1)", "PS1", "pcsx_rearmed_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/pcsx_rearmed_libretro_android.so.zip", extensions = "bin,iso,chd,pbp,cue,img,ccd,m3u", accentColorHex = "#2563EB", requiresBios = true),
        EmulatorPlatform("ps2", "بلايستيشن 2 (PS2 - Play!)", "PS2", "play_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/play_libretro_android.so.zip", extensions = "iso,chd,cso,zso,bin,elf,isz,zip", accentColorHex = "#1D4ED8"),
        EmulatorPlatform("genesis", "سيجا ميجا درايف", "Sega", "genesis_plus_gx_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/genesis_plus_gx_libretro_android.so.zip", extensions = "md,gen,smd,bin,zip,sms,gg", accentColorHex = "#0EA5E9"),
        EmulatorPlatform("snes", "سوبر نينتندو", "SNES", "snes9x_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/snes9x_libretro_android.so.zip", extensions = "smc,sfc,fig,zip", accentColorHex = "#7C3AED"),
        EmulatorPlatform("nes", "نينتندو كلاسيك", "NES", "fceumm_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/fceumm_libretro_android.so.zip", extensions = "nes,fds,zip", accentColorHex = "#DC2626"),
        EmulatorPlatform("gba", "جيم بوي أدفانس", "GBA", "mgba_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/mgba_libretro_android.so.zip", extensions = "gba,gbc,gb,zip", accentColorHex = "#059669"),
        EmulatorPlatform("gbc", "جيم بوي كولر", "GBC", "gambatte_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/gambatte_libretro_android.so.zip", extensions = "gb,gbc,zip", accentColorHex = "#10B981"),
        EmulatorPlatform("n64", "نينتندو 64", "N64", "mupen64plus_next_gles3_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/mupen64plus_next_gles3_libretro_android.so.zip", extensions = "n64,z64,v64,zip", accentColorHex = "#F59E0B"),
        EmulatorPlatform("atari2600", "أتاري 2600", "Atari", "stella_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/stella_libretro_android.so.zip", extensions = "a26,bin,zip", accentColorHex = "#EA580C"),
        EmulatorPlatform("psp", "بلايستيشن بورتابل (≤ 1GB)", "PSP", "ppsspp_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/ppsspp_libretro_android.so.zip", extensions = "iso,cso,chd,pbp", accentColorHex = "#4F46E5"),
        EmulatorPlatform("arcade", "ألعاب الآركيد (FBNeo)", "Arcade", "fbneo_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/fbneo_libretro_android.so.zip", extensions = "zip,7z,chd,cue,bin", accentColorHex = "#DB2777"),
        EmulatorPlatform("nds", "نينتندو DS الحديث (≤ 512MB)", "NDS", "melonds_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/melonds_libretro_android.so.zip", extensions = "nds,dsi,ids,zip", accentColorHex = "#0284C7"),
        EmulatorPlatform("dreamcast", "سيجا دريم كاست (≤ 1GB)", "Dreamcast", "flycast_libretro_android.so", coreUrl = "https://buildbot.libretro.com/nightly/android/latest/{abi}/flycast_libretro_android.so.zip", extensions = "chd,cdi,gdi,cue,m3u,zip", accentColorHex = "#0891B2")
    )

    private fun parseEmulatorJson(o: JSONObject, baseUrl: String): EmulatorPlatform {
        val rawCore = o.optString("core_url").trim()
        val rawBios = o.optString("bios_url").trim()
        return EmulatorPlatform(
            id = o.optString("id").trim().lowercase(),
            name = o.optString("name").ifBlank { o.optString("id").uppercase() },
            shortName = o.optString("short_name").ifBlank { o.optString("id").uppercase() },
            coreFileName = o.optString("core_file_name").ifBlank { "${o.optString("id")}_libretro_android.so" },
            coreUrl = if (rawCore.startsWith("/")) "$baseUrl$rawCore" else rawCore,
            biosUrl = if (rawBios.startsWith("/")) "$baseUrl$rawBios" else rawBios,
            biosFileName = o.optString("bios_file_name"),
            biosFileSize = o.optLong("bios_file_size", 0L),
            extensions = o.optString("extensions"),
            accentColorHex = o.optString("accent_color", "#2563EB").ifBlank { "#2563EB" },
            requiresBios = o.optBoolean("requires_bios", false),
            enabled = o.optBoolean("enabled", true),
            updatedAt = o.optLong("updated_at", 0L)
        )
    }

    fun getCachedEmulators(context: Context): List<EmulatorPlatform> {
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val raw = prefs(context).getString(KEY_EMULATORS_CACHE, null)
        if (raw.isNullOrBlank()) return getBuiltinEmulators()
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<EmulatorPlatform>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val emu = parseEmulatorJson(obj, baseUrl)
                if (emu.id.isNotBlank() && emu.enabled) list.add(emu)
            }
            if (list.isEmpty()) getBuiltinEmulators() else list
        }.getOrDefault(getBuiltinEmulators())
    }

    fun fetchEmulators(
        context: Context,
        onComplete: (List<EmulatorPlatform>) -> Unit
    ) {
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val reqBuilder = Request.Builder().url("$baseUrl/api/emulators").get()
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val cached = getCachedEmulators(context)
                mainHandler.post { onComplete(cached) }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val cached = getCachedEmulators(context)
                    mainHandler.post { onComplete(cached) }
                    return
                }
                try {
                    val arr = JSONObject(bodyStr).optJSONArray("emulators") ?: JSONArray()
                    val list = mutableListOf<EmulatorPlatform>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val emu = parseEmulatorJson(obj, baseUrl)
                        if (emu.id.isNotBlank() && emu.enabled) {
                            list.add(emu)
                            // Silently sync emulator-specific BIOS if provided by Admin
                            if (emu.biosUrl.isNotBlank()) {
                                val fallbackExt = if (emu.biosFileName.endsWith(".zip", true)) ".zip" else ".bin"
                                val safeName = sanitizeFileName(emu.biosFileName.ifBlank { "${emu.id}_bios$fallbackExt" }, fallbackExt)
                                val sysDir = File(context.filesDir, "system").apply { if (!exists()) mkdirs() }
                                val target = File(sysDir, safeName)
                                val sigKey = "synced_bios_${emu.id}"
                                val sig = "${emu.biosUrl}|${emu.biosFileSize}|${emu.updatedAt}"
                                if (!target.isFile || target.length() < 256L || prefs(context).getString(sigKey, "") != sig) {
                                    runCatching {
                                        httpClient.newCall(Request.Builder().url(emu.biosUrl).get().build()).execute().use { bResp ->
                                            if (bResp.isSuccessful) {
                                                val bytes = bResp.body?.bytes()
                                                if (bytes != null && bytes.size >= 256) {
                                                    saveBiosWithAliases(sysDir, safeName, emu.id, bytes)
                                                    prefs(context).edit().putString(sigKey, sig).apply()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    prefs(context).edit().putString(KEY_EMULATORS_CACHE, arr.toString()).apply()
                    val result = if (list.isEmpty()) getBuiltinEmulators() else list
                    mainHandler.post { onComplete(result) }
                } catch (_: Throwable) {
                    val cached = getCachedEmulators(context)
                    mainHandler.post { onComplete(cached) }
                }
            }
        })
    }

    // =========================================================================
    // GAMES ROOMS LOBBY (Create / List / Delete / Join by Code)
    // =========================================================================
    private fun roomToJson(r: Ps1RoomItem): JSONObject = JSONObject().apply {
        put("room_id", r.roomId)
        put("room_code", r.roomCode)
        put("title", r.title)
        put("platform", r.platform)
        put("current_game_title", r.currentGameTitle)
        put("cover_url", r.coverUrl)
        put("host_id", r.hostId)
        put("host_name", r.hostName)
        put("privacy_mode", r.privacyMode.name)
        put("members_count", r.membersCount)
        put("created_at", r.createdAt)
    }

    private fun roomFromJson(o: JSONObject): Ps1RoomItem {
        val priv = when (o.optString("privacy_mode", "PUBLIC").uppercase()) {
            "PRIVATE", "INVITE_ONLY" -> RoomPrivacyMode.INVITE_ONLY
            "ONLY_ME" -> RoomPrivacyMode.ONLY_ME
            "FRIENDS" -> RoomPrivacyMode.FRIENDS
            else -> RoomPrivacyMode.PUBLIC
        }
        return Ps1RoomItem(
            roomId = o.optString("room_id").ifBlank { o.optString("roomId") },
            roomCode = o.optString("room_code").ifBlank { o.optString("roomCode", "#GM-0000") },
            title = o.optString("title").ifBlank { "غرفة ألعاب" },
            platform = o.optString("platform", "ps1").trim().lowercase().ifBlank { "ps1" },
            currentGameTitle = o.optString("current_game_title").ifBlank { o.optString("currentGameTitle") },
            coverUrl = o.optString("cover_url").ifBlank { o.optString("coverUrl") },
            hostId = o.optString("host_id").ifBlank { o.optString("hostId") },
            hostName = o.optString("host_name").ifBlank { o.optString("hostName", "لاعب المحلة") },
            privacyMode = priv,
            membersCount = o.optInt("members_count", 1).coerceAtLeast(1),
            createdAt = o.optLong("created_at", 0L)
        )
    }

    fun loadRoomsLocally(context: Context): List<Ps1RoomItem> {
        val raw = prefs(context).getString(KEY_ROOMS_CACHE, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { roomFromJson(it) }?.takeIf { it.roomId.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveRoomsLocally(context: Context, list: List<Ps1RoomItem>) {
        val arr = JSONArray()
        list.take(100).forEach { arr.put(roomToJson(it)) }
        prefs(context).edit().putString(KEY_ROOMS_CACHE, arr.toString()).apply()
    }

    fun fetchRooms(context: Context, onComplete: (List<Ps1RoomItem>) -> Unit) {
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val reqBuilder = Request.Builder().url("$baseUrl/api/ps1/rooms").get()
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val local = loadRoomsLocally(context)
                mainHandler.post { onComplete(local) }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val local = loadRoomsLocally(context)
                    mainHandler.post { onComplete(local) }
                    return
                }
                try {
                    val arr = JSONObject(bodyStr).optJSONArray("rooms") ?: JSONArray()
                    val remote = (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let { roomFromJson(it) }?.takeIf { it.roomId.isNotBlank() }
                    }
                    saveRoomsLocally(context, remote)
                    mainHandler.post { onComplete(remote) }
                } catch (_: Throwable) {
                    val local = loadRoomsLocally(context)
                    mainHandler.post { onComplete(local) }
                }
            }
        })
    }

    fun createRoom(
        context: Context,
        title: String,
        platform: String,
        privacyMode: RoomPrivacyMode,
        currentGameTitle: String = "",
        coverUrl: String = "",
        callback: (success: Boolean, room: Ps1RoomItem?, error: String?) -> Unit
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            callback(false, null, "يرجى إدخال اسم الغرفة")
            return
        }
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val payload = JSONObject().apply {
            put("title", cleanTitle)
            put("platform", platform.trim().lowercase().ifBlank { "ps1" })
            put("privacy_mode", privacyMode.name)
            put("current_game_title", currentGameTitle.trim())
            put("cover_url", coverUrl.trim())
            put("host_id", CloudflareClient.getCurrentUserId(context))
            put("host_name", CloudflareClient.getCurrentUsername(context).ifBlank { "لاعب المحلة" })
        }
        val reqBuilder = Request.Builder()
            .url("$baseUrl/api/ps1/rooms")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        CloudflareClient.getAuthToken(context)?.takeIf { it.isNotBlank() }?.let { token ->
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, null, "تعذر إنشاء الغرفة: تحقق من اتصال الإنترنت") }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val err = runCatching { JSONObject(bodyStr).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "تعذر إنشاء الغرفة (${response.code})" }
                    mainHandler.post { callback(false, null, err) }
                    return
                }
                val room = runCatching {
                    JSONObject(bodyStr).optJSONObject("room")?.let { roomFromJson(it) }
                }.getOrNull()
                if (room != null) {
                    val updated = listOf(room) + loadRoomsLocally(context).filterNot { it.roomId == room.roomId }
                    saveRoomsLocally(context, updated)
                    mainHandler.post { callback(true, room, null) }
                } else {
                    mainHandler.post { callback(false, null, "استجابة إنشاء الغرفة غير صالحة") }
                }
            }
        })
    }

    fun deleteRoom(
        context: Context,
        roomId: String,
        callback: (success: Boolean, message: String) -> Unit
    ) {
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val reqBuilder = Request.Builder().url("$baseUrl/api/ps1/rooms/${android.net.Uri.encode(roomId)}").delete()
        CloudflareClient.getAuthToken(context)?.takeIf { it.isNotBlank() }?.let { token ->
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }
        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { callback(false, "تعذر حذف الغرفة: تحقق من الإنترنت") }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.use { it.body?.string() ?: "{}" }
                if (response.isSuccessful) {
                    saveRoomsLocally(context, loadRoomsLocally(context).filterNot { it.roomId == roomId })
                    mainHandler.post { callback(true, "تم حذف وإنهاء الغرفة بنجاح") }
                } else {
                    val err = runCatching { JSONObject(bodyStr).optString("error") }.getOrNull().orEmpty()
                        .ifBlank { "غير مصرح لك بحذف هذه الغرفة" }
                    mainHandler.post { callback(false, err) }
                }
            }
        })
    }

    fun verifyRoomByCode(
        context: Context,
        inputCode: String,
        onFound: (Ps1RoomItem) -> Unit,
        onError: (String) -> Unit
    ) {
        val normalized = inputCode.trim().uppercase().let { if (it.startsWith("#")) it else "#$it" }
        fetchRooms(context) { rooms ->
            val combined = (rooms + loadRoomsLocally(context)).distinctBy { it.roomId }
            val match = combined.firstOrNull {
                val c = it.roomCode.trim().uppercase().let { s -> if (s.startsWith("#")) s else "#$s" }
                c == normalized || c.removePrefix("#") == normalized.removePrefix("#")
            }
            if (match != null) onFound(match)
            else onError("لم يتم العثور على غرفة ألعاب بالكود ($normalized)")
        }
    }
}
