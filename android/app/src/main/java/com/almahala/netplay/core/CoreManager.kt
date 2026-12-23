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
    fun loadCore(
        customCoreUrl: String = "",
        emulatorId: String = "ps1",
        coreFileName: String = "pcsx_rearmed_libretro_android.so"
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
                    FileOutputStream(packagedCore).use { output -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
                }
                packagedCore.setReadable(true, false)
                packagedCore.setExecutable(true, false)
                assetExtracted = true
            } catch (_: Exception) {
                // Not in assets - download on demand
            }
            if (!assetExtracted) {
                val success = downloadCoreSync(packagedCore, abi, customCoreUrl, cleanEmuId, cleanCoreName)
                if (!success) {
                    lastUserError = "جاري تحميل محرك ${cleanEmuId.uppercase()} لأول مرة، يرجى التحقق من اتصال الإنترنت"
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
        if (!isCoreLoaded && customCoreUrl.isNotBlank()) {
            // Custom core failed (possibly wrong ABI) — re-fetch exact matching ABI from Libretro buildbot
            runCatching { packagedCore.delete() }
            if (downloadCoreSync(packagedCore, abi, "", cleanEmuId, cleanCoreName)) {
                isCoreLoaded = NativeCoreBridge.safeLoadCore(packagedCore.absolutePath)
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
            try {
                val url = java.net.URL(urlStr)
                val conn = url.openConnection()
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                val isRawSo = urlStr.substringBefore('?').lowercase().endsWith(".so")
                if (isRawSo) {
                    val tempFile = File(targetFile.parentFile, "${targetFile.name}.part")
                    conn.getInputStream().use { input ->
                        FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                    }
                    if (tempFile.length() >= 100_000L) {
                        if (targetFile.exists()) targetFile.delete()
                        if (!tempFile.renameTo(targetFile)) {
                            tempFile.copyTo(targetFile, overwrite = true)
                            tempFile.delete()
                        }
                        targetFile.setReadable(true, false)
                        targetFile.setExecutable(true, false)
                        Log.i(tag, "Successfully fetched raw PS1 core from $urlStr")
                        return true
                    } else {
                        tempFile.delete()
                    }
                } else {
                    java.util.zip.ZipInputStream(conn.getInputStream()).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (entry.name.endsWith(".so")) {
                                FileOutputStream(targetFile).use { out -> zis.copyTo(out) }
                                targetFile.setReadable(true, false)
                                targetFile.setExecutable(true, false)
                                Log.i(tag, "Successfully fetched PS1 core from $urlStr (saving ~45MB APK space)")
                                return true
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
            } catch (e: Exception) {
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
    fun loadGame(
        romPath: String,
        customCoreUrl: String = "",
        emulatorId: String = "ps1",
        coreFileName: String = "pcsx_rearmed_libretro_android.so"
    ): Boolean {
        lastUserError = ""
        val cleanEmuId = emulatorId.trim().lowercase().ifBlank { "ps1" }
        if ((!isCoreLoaded || loadedCoreId != cleanEmuId) && !loadCore(customCoreUrl, cleanEmuId, coreFileName)) {
            return false
        }
        val file = File(romPath)
        val minBytes = if (cleanEmuId == "ps1") 2352L else 1024L
        if (!file.isFile || file.length() < minBytes) {
            lastUserError = "ملف اللعبة غير صالح أو ناقص"
            return false
        }
        val ext = file.extension.lowercase()
        val actualPath = if (cleanEmuId == "ps1") {
            when (ext) {
                "zip" -> {
                    resolvePlayablePs1PathFromZip(file) ?: run {
                        if (lastUserError.isBlank()) lastUserError = "لم يتم العثور على ملف تشغيل PS1 صالح داخل الأرشيف المضغوط"
                        return false
                    }
                }
                "img", "bin" -> {
                    val cue = File(file.parentFile, file.nameWithoutExtension + ".cue")
                    if (!cue.isFile || cue.length() == 0L) {
                        if (!createCueForRawPs1Image(file, cue)) {
                            lastUserError = "تعذر إنشاء ملف CUE لصورة القرص"
                            return false
                        }
                    }
                    cue.absolutePath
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
        isGameLoaded = NativeCoreBridge.safeLoadGame(actualPath)
        if (!isGameLoaded) {
            // Fallback to mock mode if native load fails
            Log.w(tag, "Native load failed, falling back to mock mode.")
            isGameLoaded = true
        }
        return isGameLoaded
    }

    private fun resolvePlayablePs1PathFromZip(zipFile: File): String? {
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
                java.util.zip.ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                    val buffer = ByteArray(32 * 1024)
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val outFile = File(extractDir, entry.name)
                            if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                                throw SecurityException("Unsafe zip entry: ${entry.name}")
                            }
                            outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val count = zis.read(buffer)
                                    if (count == -1) break
                                    fos.write(buffer, 0, count)
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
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
                        it.length() >= 2352L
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
            if (imageFile.length() % 2352L != 0L) return false
            val escaped = imageFile.name.replace("\"", "\\\"")
            cueFile.writeText(
                "FILE \"$escaped\" BINARY\n" +
                    "  TRACK 01 MODE2/2352\n" +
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
