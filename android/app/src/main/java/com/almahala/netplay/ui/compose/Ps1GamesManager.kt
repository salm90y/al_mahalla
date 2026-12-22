package com.almahala.netplay.ui.compose

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.almahala.netplay.network.CloudflareClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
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
    val createdAt: Long = 0L,
    val localPath: String = "",
    val localCoverPath: String = "",
    val isDownloaded: Boolean = false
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
    private const val KEY_SYNCED_BIOS_SIG = "synced_bios_sig_v1"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val supportedExtensions = setOf("bin", "iso", "chd", "pbp", "cue", "img", "ccd", "m3u")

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
        put("created_at", item.createdAt)
        put("local_path", item.localPath)
        put("local_cover_path", item.localCoverPath)
        put("is_downloaded", item.isDownloaded)
    }

    private fun fromJson(o: JSONObject, baseUrl: String): Ps1GameItem {
        val rawCover = o.optString("cover_url").ifBlank { o.optString("coverUrl") }.trim()
        val rawRom = o.optString("rom_url").ifBlank { o.optString("romUrl") }.trim()
        val coverUrl = if (rawCover.startsWith("/")) "${baseUrl.trimEnd('/')}$rawCover" else rawCover
        val romUrl = if (rawRom.startsWith("/")) "${baseUrl.trimEnd('/')}$rawRom" else rawRom
        val localPath = o.optString("local_path").trim()
        val localFile = if (localPath.isNotBlank()) File(localPath) else null
        val exists = localFile != null && localFile.isFile && localFile.length() > 0L
        return Ps1GameItem(
            id = o.optString("id"),
            title = o.optString("title").ifBlank { o.optString("file_name", "لعبة PS1") },
            description = o.optString("description"),
            coverUrl = coverUrl,
            romUrl = romUrl,
            fileName = o.optString("file_name").ifBlank { o.optString("fileName") },
            fileSize = o.optLong("file_size", o.optLong("fileSize", localFile?.length() ?: 0L)),
            category = o.optString("category", "كلاسيك").ifBlank { "كلاسيك" },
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
                Ps1GameItem(
                    id = "local_${f.name.hashCode()}",
                    title = f.nameWithoutExtension.replace('_', ' ').trim().ifBlank { f.name },
                    description = "لعبة محفوظة محلياً على جهازك",
                    fileName = f.name,
                    fileSize = f.length(),
                    category = "محلي",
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
        val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
        val reqBuilder = Request.Builder()
            .url("$baseUrl/api/ps1/games")
            .get()
        CloudflareClient.getAuthToken(context)?.takeIf { it.isNotBlank() }?.let { token ->
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        httpClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val cached = getCachedCatalog(context)
                mainHandler.post {
                    callback(false, cached, "تعذر الاتصال بخادم الألعاب: ${e.message ?: "خطأ في الشبكة"}")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = response.use { it.body?.string() ?: "{}" }
                if (!response.isSuccessful) {
                    val cached = getCachedCatalog(context)
                    mainHandler.post {
                        callback(false, cached, "تعذر جلب قائمة الألعاب (${response.code})")
                    }
                    return
                }
                try {
                    val json = JSONObject(bodyStr)
                    val arr = json.optJSONArray("games") ?: JSONArray()
                    val downloadedById = getDownloadedGames(context).associateBy { it.id }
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
                    prefs(context).edit().putString(KEY_CATALOG_CACHE, cacheArr.toString()).apply()
                    mainHandler.post { callback(true, parsed, null) }
                } catch (t: Throwable) {
                    val cached = getCachedCatalog(context)
                    mainHandler.post { callback(false, cached, "بيانات الألعاب غير صالحة") }
                }
            }
        })
    }

    fun downloadGame(
        context: Context,
        game: Ps1GameItem,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
        onFinished: (success: Boolean, updatedGame: Ps1GameItem?, error: String?) -> Unit
    ): Call? {
        if (game.romUrl.isBlank()) {
            onFinished(false, null, "رابط تحميل اللعبة غير متوفر")
            return null
        }
        val romsDir = getRomsDir(context)
        val safeName = sanitizeFileName(
            game.fileName.ifBlank { "${game.id}.bin" }
        )
        val finalFile = File(romsDir, "${sanitizeFileName(game.id, "")}_$safeName")
        val partFile = File(romsDir, "${finalFile.name}.part")

        val reqBuilder = Request.Builder().url(game.romUrl).get()
        CloudflareClient.getAuthToken(context)?.takeIf {
            it.isNotBlank() && game.romUrl.startsWith(CloudflareClient.getBaseUrl(context))
        }?.let { token ->
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

        val call = httpClient.newCall(reqBuilder.build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runCatching { partFile.delete() }
                val msg = if (call.isCanceled()) "تم إلغاء التحميل" else "فشل تحميل اللعبة: ${e.message ?: "خطأ في الشبكة"}"
                mainHandler.post { onFinished(false, null, msg) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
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
                        if (finalFile.exists()) finalFile.delete()
                        if (!partFile.renameTo(finalFile)) {
                            partFile.copyTo(finalFile, overwrite = true)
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
                            localPath = finalFile.absolutePath,
                            localCoverPath = cachedCoverPath,
                            fileSize = finalFile.length(),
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
                        val msg = if (call.isCanceled()) "تم إلغاء التحميل" else "خطأ أثناء حفظ ملف اللعبة: ${t.message ?: t.javaClass.simpleName}"
                        mainHandler.post { onFinished(false, null, msg) }
                    }
                }
            }
        })
        return call
    }

    fun deleteDownloadedGame(context: Context, game: Ps1GameItem): Boolean {
        return try {
            if (game.localPath.isNotBlank()) {
                val f = File(game.localPath)
                if (f.exists()) f.delete()
                val autoCue = File(f.parentFile, f.nameWithoutExtension + ".cue")
                if (autoCue.exists()) autoCue.delete()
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
        CloudflareClient.getAuthToken(context)?.takeIf { it.isNotBlank() }?.let { token ->
            reqBuilder.addHeader("Authorization", "Bearer $token")
        }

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

                        if (!targetBios.isFile || targetBios.length() < 64 * 1024L || prevSig != sig) {
                            val biosReq = Request.Builder().url(cfg.biosUrl).get().build()
                            runCatching {
                                httpClient.newCall(biosReq).execute().use { bResp ->
                                    if (bResp.isSuccessful) {
                                        val bytes = bResp.body?.bytes()
                                        if (bytes != null && bytes.size >= 64 * 1024) {
                                            targetBios.writeBytes(bytes)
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
}
