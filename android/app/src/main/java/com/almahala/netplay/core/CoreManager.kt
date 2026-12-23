package com.almahala.netplay.core
import android.widget.*
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream

class CoreManager(private val context: Context) {
    private val tag = "CoreManager"
    private var isCoreLoaded = false
    private var isGameLoaded = false
    private var loadedCoreId = ""
    private var lastUserError = ""
    /**
     * Extracts or downloads the matching official Libretro Android core
     * (PS1, Sega Genesis/Mega Drive, SNES, NES, GBA, or custom) and loads it
     * only when a game is actually started.
     */
    @Synchronized
    fun loadCore(
        customCoreUrl: String = "",
        emulatorId: String = "ps1",
        coreFileName: String = "pcsx_rearmed_libretro_android.so",
        onStatus: ((String) -> Unit)? = null
    ): Boolean {
        lastUserError = ""
        val cleanEmuId = emulatorId.trim().lowercase().ifBlank { "ps1" }
        val cleanCoreName = File(coreFileName.trim().ifBlank { "${cleanEmuId}_libretro_android.so" }).name
            .let { if (it.endsWith(".so", true)) it else "$it.so" }

        if (isCoreLoaded && loadedCoreId == cleanEmuId) {
            return true
        }
        if (isCoreLoaded || isGameLoaded) {
            runCatching { NativeCoreBridge.safeUnloadGame() }
            isGameLoaded = false
            isCoreLoaded = false
            loadedCoreId = ""
        }

        if (!NativeCoreBridge.ensureLoaded()) {
            lastUserError = "تعذر تحميل جسر المحاكي"
            return false
        }
        val systemDir = File(context.filesDir, "system")
        val saveDir = File(context.filesDir, "saves")
        if (!systemDir.exists() && !systemDir.mkdirs()) {
            lastUserError = "تعذر إنشاء مجلد BIOS"
            return false
        }
        if (!saveDir.exists() && !saveDir.mkdirs()) {
            lastUserError = "تعذر إنشاء مجلد الحفظ"
            return false
        }
        if (!NativeCoreBridge.safeSetDirectories(systemDir.absolutePath, saveDir.absolutePath)) {
            lastUserError = NativeCoreBridge.lastError().ifBlank { "تعذر إعداد مجلدات المحاكي" }
            return false
        }
        val abi = selectSupportedAbi()
        val coreDir = File(context.filesDir, "cores")
        if (!coreDir.exists() && !coreDir.mkdirs()) {
            lastUserError = "تعذر إنشاء مجلد المحركات"
            return false
        }
        val packagedCore = File(coreDir, cleanCoreName)
        if (!packagedCore.isFile || packagedCore.length() < 50_000L) {
            val assetName = "cores/$abi/$cleanCoreName"
            var assetExtracted = false
            try {
                context.assets.open(assetName).use { input ->
                    val part = File(coreDir, "$cleanCoreName.part")
                    FileOutputStream(part).use { output -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
                    if (packagedCore.exists()) packagedCore.delete()
                    part.renameTo(packagedCore)
                }
                packagedCore.setReadable(true, false)
                packagedCore.setExecutable(true, false)
                assetExtracted = true
            } catch (_: Exception) {
                // Not in assets - download on demand
            }
            if (!assetExtracted) {
                onStatus?.invoke("جاري تحميل محرك ${cleanEmuId.uppercase()}...")
                val success = downloadCoreSync(packagedCore, abi, customCoreUrl, cleanEmuId, cleanCoreName)
                if (!success) {
                    lastUserError = "تعذر تحميل محرك ${cleanEmuId.uppercase()} — يرجى التحقق من اتصال الإنترنت"
                    return false
                }
            }
        }
        if (!packagedCore.isFile || packagedCore.length() == 0L) {
            lastUserError = "محرك ${cleanEmuId.uppercase()} تالف أو فارغ"
            Log.e(tag, lastUserError)
            return false
        }
        isCoreLoaded = NativeCoreBridge.safeLoadCore(packagedCore.absolutePath)
        if (!isCoreLoaded) {
            // Core might be corrupted or wrong ABI; delete and re-download clean copy
            onStatus?.invoke("جاري تحديث محرك ${cleanEmuId.uppercase()}...")
            runCatching { packagedCore.delete() }
            if (downloadCoreSync(packagedCore, abi, customCoreUrl, cleanEmuId, cleanCoreName)) {
                isCoreLoaded = NativeCoreBridge.safeLoadCore(packagedCore.absolutePath)
            }
            if (!isCoreLoaded && customCoreUrl.isNotBlank()) {
                runCatching { packagedCore.delete() }
                if (downloadCoreSync(packagedCore, abi, "", cleanEmuId, cleanCoreName)) {
                    isCoreLoaded = NativeCoreBridge.safeLoadCore(packagedCore.absolutePath)
                }
            }
        }
        if (isCoreLoaded) {
            loadedCoreId = cleanEmuId
        } else {
            lastUserError = NativeCoreBridge.lastError().ifBlank { "تعذر تهيئة محرك ${cleanEmuId.uppercase()}" }
            Log.e(tag, lastUserError)
        }
        return isCoreLoaded
    }

    private fun openStreamWithRedirects(urlStr: String): java.io.InputStream {
        var currentUrl = urlStr
        repeat(4) {
            val conn = (java.net.URL(currentUrl).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "AlMahala-RetroPlayer/1.0")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (loc.isBlank()) throw java.io.IOException("Redirect location empty ($code)")
                currentUrl = java.net.URL(java.net.URL(currentUrl), loc).toString()
            } else if (code in 200..299) {
                return conn.inputStream
            } else {
                conn.disconnect()
                throw java.io.IOException("HTTP $code")
            }
        }
        throw java.io.IOException("Too many redirects")
    }

    private fun downloadCoreSync(
        targetFile: File,
        abi: String,
        customCoreUrl: String = "",
        emulatorId: String = "ps1",
        coreFileName: String = "pcsx_rearmed_libretro_android.so"
    ): Boolean {
        val cleanCoreName = if (coreFileName.endsWith(".so", true)) coreFileName else "$coreFileName.so"
        val r2Ps1UrlStr = "https://ooki-game.ahmed1986y5.workers.dev/r2/ps1-core/pcsx_rearmed_libretro_android.so.zip"
        val buildbotUrlStr = "https://buildbot.libretro.com/nightly/android/latest/$abi/$cleanCoreName.zip"
        val resolvedCustomUrl = customCoreUrl.trim()
            .replace("{abi}", abi, ignoreCase = true)
            .replace("%7Babi%7D", abi, ignoreCase = true)
        val candidates = buildList {
            if (resolvedCustomUrl.isNotBlank()) add(resolvedCustomUrl)
            if (emulatorId.equals("ps1", ignoreCase = true)) add(r2Ps1UrlStr)
            add(buildbotUrlStr)
        }.distinct()

        for (urlStr in candidates) {
            val tempFile = File(targetFile.parentFile, "${targetFile.name}.part")
            try {
                val isRawSo = urlStr.substringBefore('?').lowercase().endsWith(".so")
                openStreamWithRedirects(urlStr).use { inputStream ->
                    if (isRawSo) {
                        FileOutputStream(tempFile).use { out -> inputStream.copyTo(out) }
                    } else {
                        var extractedSo = false
                        java.util.zip.ZipInputStream(inputStream.buffered()).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory && entry.name.endsWith(".so", ignoreCase = true)) {
                                    FileOutputStream(tempFile).use { out -> zis.copyTo(out) }
                                    extractedSo = true
                                    break
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                        if (!extractedSo) {
                            runCatching { tempFile.delete() }
                        }
                    }
                    Unit
                }
                if (tempFile.isFile && tempFile.length() >= 80_000L) {
                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                    targetFile.setReadable(true, false)
                    targetFile.setExecutable(true, false)
                    Log.i(tag, "Successfully fetched core from $urlStr (${targetFile.length()} bytes)")
                    return true
                } else {
                    runCatching { tempFile.delete() }
                }
            } catch (e: Exception) {
                runCatching { tempFile.delete() }
                Log.w(tag, "Could not fetch core from $urlStr, trying fallback... ${e.message}")
            }
        }
        return false
    }
private fun selectSupportedAbi(): String {
        val is64BitProcess = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            android.os.Process.is64Bit()
        } else {
            runCatching { context.applicationInfo.nativeLibraryDir?.contains("arm64") == true }.getOrDefault(false)
        }
        val supported = Build.SUPPORTED_ABIS.map { it.lowercase() }
        return if (is64BitProcess) {
            when {
                supported.contains("arm64-v8a") -> "arm64-v8a"
                supported.contains("x86_64") -> "x86_64"
                supported.contains("armeabi-v7a") -> "armeabi-v7a"
                else -> supported.firstOrNull() ?: "arm64-v8a"
            }
        } else {
            when {
                supported.contains("armeabi-v7a") -> "armeabi-v7a"
                supported.contains("x86") -> "x86"
                else -> "armeabi-v7a"
            }
        }
    }
    @Synchronized
    fun loadGame(
        romPath: String,
        customCoreUrl: String = "",
        emulatorId: String = "ps1",
        coreFileName: String = "pcsx_rearmed_libretro_android.so",
        onStatus: ((String) -> Unit)? = null
    ): Boolean {
        lastUserError = ""
        val cleanEmuId = emulatorId.trim().lowercase().ifBlank { "ps1" }
        onStatus?.invoke("جاري تهيئة المحرك...")
        if ((!isCoreLoaded || loadedCoreId != cleanEmuId) && !loadCore(customCoreUrl, cleanEmuId, coreFileName, onStatus)) {
            return false
        }
        val file = File(romPath)
        val minBytes = if (cleanEmuId == "ps1") 2048L else 512L
        if (!file.isFile || file.length() < minBytes) {
            lastUserError = "ملف اللعبة غير صالح أو ناقص"
            return false
        }
        val ext = file.extension.lowercase()
        val actualPath = if (cleanEmuId == "ps1") {
            when (ext) {
                "zip" -> {
                    resolvePlayablePs1PathFromZip(file, onStatus) ?: run {
                        if (lastUserError.isBlank()) lastUserError = "لم يتم العثور على ملف تشغيل PS1 صالح داخل الأرشيف المضغوط"
                        return false
                    }
                }
                "img", "bin" -> {
                    val cue = File(file.parentFile, file.nameWithoutExtension + ".cue")
                    if (!cue.isFile || cue.length() == 0L) {
                        if (createCueForRawPs1Image(file, cue)) {
                            cue.absolutePath
                        } else {
                            file.absolutePath
                        }
                    } else {
                        cue.absolutePath
                    }
                }
                "cue", "ccd", "iso", "chd", "pbp", "m3u" -> file.absolutePath
                else -> {
                    lastUserError = "صيغة PS1 غير مدعومة: .$ext"
                    return false
                }
            }
        } else {
            file.absolutePath
        }
        onStatus?.invoke("جاري تشغيل اللعبة...")
        isGameLoaded = NativeCoreBridge.safeLoadGame(actualPath)
        if (!isGameLoaded) {
            val nativeErr = NativeCoreBridge.lastError()
            lastUserError = if (nativeErr.isNotBlank()) nativeErr else "تعذر تشغيل ملف اللعبة على هذا المحاكي"
            Log.e(tag, "Native loadGame failed for $actualPath: $lastUserError")
        }
        return isGameLoaded
    }

    private fun resolvePlayablePs1PathFromZip(
        zipFile: File,
        onStatus: ((String) -> Unit)? = null
    ): String? {
        return try {
            val safeFolderName = zipFile.nameWithoutExtension
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .take(80)
                .ifBlank { "ps1_zip" }
            val extractDir = File(context.filesDir, "roms/extracted/${safeFolderName}_${zipFile.length()}")
            val doneMarker = File(extractDir, ".extracted_ok")

            if (!doneMarker.isFile || !extractDir.isDirectory) {
                if (extractDir.exists()) extractDir.deleteRecursively()
                if (!extractDir.mkdirs()) {
                    lastUserError = "تعذر إنشاء مجلد فك ضغط اللعبة"
                    return null
                }
                val canonicalRoot = extractDir.canonicalPath + File.separator
                val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "txt", "nfo")
                onStatus?.invoke("جاري فك ضغط ملفات اللعبة...")
                java.util.zip.ZipFile(zipFile).use { zf ->
                    val entries = zf.entries().toList().filter { !it.isDirectory }
                    val playableEntries = entries.filter {
                        val ext = it.name.substringAfterLast('.', "").lowercase()
                        ext !in imageExts
                    }.ifEmpty { entries }
                    val totalBytes = playableEntries.sumOf { it.size.coerceAtLeast(0L) }.coerceAtLeast(1L)
                    var extractedBytes = 0L
                    var lastReportPct = -1
                    val buffer = ByteArray(64 * 1024)

                    for (entry in playableEntries) {
                        val normalizedName = entry.name.replace('\\', '/')
                        val outFile = File(extractDir, normalizedName)
                        if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                            throw SecurityException("Unsafe zip entry: ${entry.name}")
                        }
                        outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                        zf.getInputStream(entry).use { zin ->
                            java.io.BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                                while (true) {
                                    val count = zin.read(buffer)
                                    if (count == -1) break
                                    bos.write(buffer, 0, count)
                                    extractedBytes += count
                                    val pct = ((extractedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    if (pct != lastReportPct && (pct % 5 == 0 || pct == 100)) {
                                        lastReportPct = pct
                                        onStatus?.invoke("جاري فك ضغط اللعبة... $pct%")
                                    }
                                }
                            }
                        }
                    }
                }
                runCatching { doneMarker.writeText("ok") }
            }

            val allExtracted = extractDir.walkTopDown().filter { it.isFile && it.length() > 0L }.toList()
            val byPriority = listOf("m3u", "cue", "ccd", "chd", "pbp", "iso")
            for (targetExt in byPriority) {
                val hit = allExtracted.firstOrNull { it.extension.equals(targetExt, ignoreCase = true) }
                if (hit != null) return hit.absolutePath
            }
            val rawDisc = allExtracted
                .filter {
                    (it.extension.equals("bin", ignoreCase = true) || it.extension.equals("img", ignoreCase = true)) &&
                        it.length() >= 2048L
                }
                .maxByOrNull { it.length() }
            if (rawDisc != null) {
                val cue = File(rawDisc.parentFile, rawDisc.nameWithoutExtension + ".cue")
                if (!cue.isFile || cue.length() == 0L) {
                    if (!createCueForRawPs1Image(rawDisc, cue)) {
                        return rawDisc.absolutePath
                    }
                }
                return cue.absolutePath
            }
            null
        } catch (e: Throwable) {
            Log.e(tag, "Failed to extract PS1 zip ROM", e)
            lastUserError = "تعذر فك ضغط ملف اللعبة: ${e.message ?: e.javaClass.simpleName}"
            null
        }
    }

    private fun createCueForRawPs1Image(imageFile: File, cueFile: File): Boolean {
        return try {
            val len = imageFile.length()
            val trackMode = when {
                len > 0L && len % 2352L == 0L -> "MODE2/2352"
                len > 0L && len % 2048L == 0L -> "MODE1/2048"
                else -> return false
            }
            val escaped = imageFile.name.replace("\"", "\\\"")
            cueFile.writeText(
                "FILE \"$escaped\" BINARY\n" +
                    "  TRACK 01 $trackMode\n" +
                    "    INDEX 01 00:00:00\n",
                Charsets.US_ASCII
            )
            cueFile.isFile && cueFile.length() > 0L
        } catch (e: Exception) {
            Log.e(tag, "Failed to create CUE", e)
            false
        }
    }
    fun saveCustomBios(sourceInputStream: java.io.InputStream, targetFileName: String): Boolean {
        return try {
            val systemDir = File(context.filesDir, "system")
            if (!systemDir.exists() && !systemDir.mkdirs()) return false
            val biosFile = File(systemDir, File(targetFileName).name)
            FileOutputStream(biosFile).use { output -> sourceInputStream.copyTo(output, DEFAULT_BUFFER_SIZE) }
            Log.i(tag, "BIOS saved: ${biosFile.absolutePath} (${biosFile.length()} bytes)")
            true
        } catch (e: Exception) {
            Log.e(tag, "Failed to save BIOS", e)
            lastUserError = "تعذر حفظ BIOS: ${e.javaClass.simpleName}"
            false
        }
    }

    fun importAndLoadRom(sourceInputStream: java.io.InputStream, originalFileName: String): Boolean {
        return try {
            val romsDir = File(context.filesDir, "roms")
            if (!romsDir.exists() && !romsDir.mkdirs()) {
                lastUserError = "تعذر إنشاء مجلد الألعاب"
                return false
            }
            val safeName = File(originalFileName).name
            val romFile = File(romsDir, safeName)
            FileOutputStream(romFile).use { output -> sourceInputStream.copyTo(output, DEFAULT_BUFFER_SIZE) }
            Log.i(tag, "ROM imported: ${romFile.absolutePath} (${romFile.length()} bytes)")
            loadGame(romFile.absolutePath)
        } catch (e: Exception) {
            Log.e(tag, "Failed to import ROM", e)
            lastUserError = "تعذر نسخ ملف اللعبة: ${e.javaClass.simpleName}"
            false
        }
    }

    fun getLastError(): String = lastUserError.ifBlank { NativeCoreBridge.lastError() }

    fun unload() {
        if (isGameLoaded || isCoreLoaded) NativeCoreBridge.safeUnloadGame()
        isGameLoaded = false
        isCoreLoaded = false
        loadedCoreId = ""
    }
}
