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

    fun getLoadedCoreId(): String = loadedCoreId

    companion object {
        private val GENESIS_EXTS = setOf("md", "gen", "smd", "sms", "gg", "sg", "32x")
        private val SNES_EXTS = setOf("sfc", "smc", "fig")
        private val NES_EXTS = setOf("nes", "fds")
        private val GBA_EXTS = setOf("gba")
        private val GBC_EXTS = setOf("gb", "gbc")
        private val N64_EXTS = setOf("n64", "z64", "v64")
        private val NDS_EXTS = setOf("nds", "dsi", "ids")
        private val DREAMCAST_EXTS = setOf("cdi", "gdi")
        private val PS2_EXTS = setOf("elf", "isz", "zso")

        fun defaultCoreFileFor(platformId: String): String = when (platformId.trim().lowercase()) {
            "ps1" -> "pcsx_rearmed_libretro_android.so"
            "ps2", "play" -> "play_libretro_android.so"
            "ps2_lrps2", "pcsx2", "lrps2" -> "pcsx2_libretro_android.so"
            "genesis", "sega", "megadrive" -> "genesis_plus_gx_libretro_android.so"
            "snes" -> "snes9x_libretro_android.so"
            "nes" -> "fceumm_libretro_android.so"
            "gba" -> "mgba_libretro_android.so"
            "gbc" -> "gambatte_libretro_android.so"
            "n64" -> "mupen64plus_next_gles3_libretro_android.so"
            "nds", "ds" -> "melonds_libretro_android.so"
            "nds_desmume" -> "desmume_libretro_android.so"
            "dreamcast", "dc", "naomi" -> "flycast_libretro_android.so"
            "atari2600" -> "stella_libretro_android.so"
            "psp" -> "ppsspp_libretro_android.so"
            "arcade", "fbneo" -> "fbneo_libretro_android.so"
            "arcade_mame", "mame" -> "mame2003_plus_libretro_android.so"
            else -> "${platformId.trim().lowercase()}_libretro_android.so"
        }

        fun detectRomPlatformFromHeader(file: File): String? {
            if (!file.isFile || file.length() < 512L) return null
            val ext = file.extension.lowercase()
            when {
                ext in GENESIS_EXTS -> return "genesis"
                ext in SNES_EXTS -> return "snes"
                ext in NES_EXTS -> return "nes"
                ext in GBA_EXTS -> return "gba"
                ext in GBC_EXTS -> return "gbc"
                ext in N64_EXTS -> return "n64"
                ext in NDS_EXTS -> return "nds"
                ext in DREAMCAST_EXTS -> return "dreamcast"
                ext in PS2_EXTS -> return "ps2"
                ext == "a26" -> return "atari2600"
                ext == "cso" -> return "psp"
            }
            return try {
                java.io.RandomAccessFile(file, "r").use { raf ->
                    val len = raf.length()
                    val head = ByteArray(minOf(576L, len).toInt())
                    raf.readFully(head)

                    // NES magic: "NES\x1A"
                    if (head.size >= 4 && head[0] == 'N'.code.toByte() && head[1] == 'E'.code.toByte() &&
                        head[2] == 'S'.code.toByte() && head[3] == 0x1A.toByte()
                    ) {
                        return@use "nes"
                    }

                    // N64 big/byte-swapped/little endian magic
                    if (head.size >= 4) {
                        val b0 = head[0].toInt() and 0xFF
                        val b1 = head[1].toInt() and 0xFF
                        val b2 = head[2].toInt() and 0xFF
                        val b3 = head[3].toInt() and 0xFF
                        if ((b0 == 0x80 && b1 == 0x37 && b2 == 0x12 && b3 == 0x40) ||
                            (b0 == 0x37 && b1 == 0x80 && b2 == 0x40 && b3 == 0x12) ||
                            (b0 == 0x40 && b1 == 0x12 && b2 == 0x37 && b3 == 0x80)
                        ) {
                            return@use "n64"
                        }
                    }

                    // Sega Genesis / Mega Drive / 32X / SSF / Everdrive header at 0x100..0x120
                    if (head.size >= 0x120) {
                        val sig100 = String(head, 0x100, 32, Charsets.ISO_8859_1).uppercase()
                        if (sig100.contains("SEGA")) {
                            return@use "genesis"
                        }
                    }
                    // Sega CD disc header at 0x000..0x020
                    val sig000 = String(head, 0, minOf(48, head.size), Charsets.ISO_8859_1).uppercase()
                    if (sig000.contains("SEGADISCSYSTEM") || sig000.contains("SEGA CD")) {
                        return@use "genesis"
                    }
                    // Interleaved SMD header
                    if (len >= 16896L && (len - 512L) % 16384L == 0L && head.size >= 10 &&
                        (head[8].toInt() and 0xFF) == 0xAA && (head[9].toInt() and 0xFF) == 0xBB
                    ) {
                        return@use "genesis"
                    }

                    // Raw PS1 CD MODE2/2352 sync pattern: 00 FF FF FF FF FF FF FF FF FF FF 00
                    val isRawCdSync = head.size >= 12 &&
                        head[0] == 0x00.toByte() &&
                        (1..10).all { (head[it].toInt() and 0xFF) == 0xFF } &&
                        head[11] == 0x00.toByte()
                    if (isRawCdSync) {
                        return@use "ps1"
                    }

                    // Inspect ISO-9660 Primary Volume Descriptor + Root Directory SYSTEM.CNF
                    // Note: Retail PS2 DVDs ALSO put "PLAYSTATION" (without "2") at 0x8008!
                    // The reliable discriminator is SYSTEM.CNF: BOOT2 -> PS2, BOOT -> PS1.
                    var sawPlaystationPvd = false
                    if (len > 0x8800L) {
                        val pvd = ByteArray(2048)
                        raf.seek(0x8000L)
                        raf.readFully(pvd)
                        val isIso9660 = pvd[0].toInt() == 1 &&
                            pvd[1] == 'C'.code.toByte() && pvd[2] == 'D'.code.toByte() &&
                            pvd[3] == '0'.code.toByte() && pvd[4] == '0'.code.toByte() &&
                            pvd[5] == '1'.code.toByte() && pvd[6].toInt() == 1
                        if (isIso9660) {
                            val sysId = String(pvd, 8, 32, Charsets.ISO_8859_1).uppercase()
                            if (sysId.contains("PLAYSTATION 2")) return@use "ps2"
                            if (sysId.contains("PSP GAME")) return@use "psp"
                            if (sysId.contains("SEGA SEGAKATANA") || sysId.contains("DREAMCAST")) return@use "dreamcast"
                            if (sysId.contains("PLAYSTATION")) sawPlaystationPvd = true

                            fun le32(buf: ByteArray, off: Int): Long {
                                return (buf[off].toLong() and 0xFFL) or
                                    ((buf[off + 1].toLong() and 0xFFL) shl 8) or
                                    ((buf[off + 2].toLong() and 0xFFL) shl 16) or
                                    ((buf[off + 3].toLong() and 0xFFL) shl 24)
                            }
                            val rootLba = le32(pvd, 156 + 2)
                            val rootSize = le32(pvd, 156 + 10).coerceIn(0L, 256L * 1024L)
                            if (rootLba > 0L && rootSize >= 34L && rootLba * 2048L + rootSize <= len) {
                                val rootBuf = ByteArray(rootSize.toInt())
                                raf.seek(rootLba * 2048L)
                                raf.readFully(rootBuf)
                                var pos = 0
                                while (pos + 33 < rootBuf.size) {
                                    val recLen = rootBuf[pos].toInt() and 0xFF
                                    if (recLen == 0) {
                                        // Advance to next 2048-byte sector boundary
                                        val nextSector = ((pos / 2048) + 1) * 2048
                                        if (nextSector <= pos || nextSector >= rootBuf.size) break
                                        pos = nextSector
                                        continue
                                    }
                                    if (pos + recLen > rootBuf.size) break
                                    val nameLen = rootBuf[pos + 32].toInt() and 0xFF
                                    if (nameLen > 0 && pos + 33 + nameLen <= rootBuf.size) {
                                        val name = String(rootBuf, pos + 33, nameLen, Charsets.ISO_8859_1).uppercase()
                                        if (name.startsWith("SYSTEM.CNF")) {
                                            val cnfLba = le32(rootBuf, pos + 2)
                                            val cnfSize = le32(rootBuf, pos + 10).coerceIn(1L, 4096L)
                                            if (cnfLba > 0L && cnfLba * 2048L + cnfSize <= len) {
                                                val cnfBytes = ByteArray(cnfSize.toInt())
                                                raf.seek(cnfLba * 2048L)
                                                raf.readFully(cnfBytes)
                                                val cnfStr = String(cnfBytes, Charsets.ISO_8859_1).uppercase()
                                                if (cnfStr.contains("BOOT2")) return@use "ps2"
                                                if (cnfStr.contains("BOOT") && cnfStr.contains("CDROM")) return@use "ps1"
                                            }
                                            break
                                        }
                                    }
                                    pos += recLen
                                }
                            }
                        }
                    }

                    // Fallback raw-sector PVD check (e.g. Mode2/2352 images)
                    if (!sawPlaystationPvd && len > 0x9320L + 32L) {
                        raf.seek(0x9320L)
                        val pvd = ByteArray(32)
                        raf.readFully(pvd)
                        val pvdStr = String(pvd, Charsets.ISO_8859_1).uppercase()
                        if (pvdStr.contains("PLAYSTATION 2") || pvdStr.contains("BOOT2")) return@use "ps2"
                        if (pvdStr.contains("PSP GAME")) return@use "psp"
                        if (pvdStr.contains("SEGA SEGAKATANA") || pvdStr.contains("DREAMCAST")) return@use "dreamcast"
                        if (pvdStr.contains("PLAYSTATION")) sawPlaystationPvd = true
                    }

                    // ELF executable magic (\x7FELF) is commonly a PS2 homebrew/game image
                    if (ext == "elf" || (head.size >= 4 && head[0] == 0x7F.toByte() &&
                            head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte())
                    ) {
                        return@use "ps2"
                    }

                    // Large PS2 DVD ISO (> 730 MB) — exceeds physical PS1 CD capacity
                    if (ext == "iso" && len > 730L * 1024L * 1024L) {
                        return@use "ps2"
                    }

                    if (sawPlaystationPvd) {
                        return@use if (len > 730L * 1024L * 1024L) "ps2" else "ps1"
                    }

                    // Ambiguous .bin <= 16 MB without CD sync pattern is almost certainly a cartridge ROM (Sega Genesis)
                    if (ext == "bin" && len <= 16L * 1024L * 1024L) {
                        return@use "genesis"
                    }
                    null
                }
            } catch (_: Throwable) {
                null
            }
        }
    }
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
        prepareEmulatorAccessories(cleanEmuId, systemDir, saveDir, onStatus)
        val abi = selectSupportedAbi()
        if ((cleanEmuId == "ps2" || cleanEmuId == "play") && abi != "arm64-v8a" && abi != "x86_64") {
            lastUserError = "محاكي PS2 (Play!) يتطلب هاتفاً بنظام 64-بت (arm64-v8a)"
            return false
        }
        val coreDir = File(context.filesDir, "cores")
        if (!coreDir.exists() && !coreDir.mkdirs()) {
            lastUserError = "تعذر إنشاء مجلد المحركات"
            return false
        }
        val packagedCore = File(coreDir, cleanCoreName)
        val assetZipName = "cores/$abi/$cleanCoreName.zip"
        val stampFile = File(coreDir, "$cleanCoreName.asset_stamp")
        val bundledZipSize = runCatching {
            context.assets.openFd(assetZipName).use { it.length }
        }.getOrElse {
            runCatching {
                context.assets.open(assetZipName).use { it.available().toLong() }
            }.getOrDefault(-1L)
        }
        val expectedStamp = if (bundledZipSize > 0L) "zip:$abi:$bundledZipSize" else ""
        val needsAssetRefresh = expectedStamp.isNotBlank() &&
            (!stampFile.isFile || runCatching { stampFile.readText().trim() }.getOrDefault("") != expectedStamp)
        if (!packagedCore.isFile || packagedCore.length() < 50_000L || needsAssetRefresh) {
            val assetName = "cores/$abi/$cleanCoreName"
            var assetExtracted = false
            // 1) Try raw .so asset
            try {
                context.assets.open(assetName).use { input ->
                    val part = File(coreDir, "$cleanCoreName.part")
                    FileOutputStream(part).use { output -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
                    if (packagedCore.exists()) packagedCore.delete()
                    part.renameTo(packagedCore)
                }
                packagedCore.setReadable(true, false)
                packagedCore.setExecutable(true, false)
                assetExtracted = packagedCore.isFile && packagedCore.length() >= 50_000L
            } catch (_: Exception) {
                // Not stored as raw .so
            }
            // 2) Try bundled .so.zip asset (e.g. genesis_plus_gx_libretro_android.so.zip)
            if (!assetExtracted) {
                try {
                    val part = File(coreDir, "$cleanCoreName.part")
                    context.assets.open(assetZipName).use { input ->
                        java.util.zip.ZipInputStream(input.buffered()).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory && entry.name.endsWith(".so", ignoreCase = true)) {
                                    FileOutputStream(part).use { output -> zis.copyTo(output, DEFAULT_BUFFER_SIZE) }
                                    break
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                    }
                    if (part.isFile && part.length() >= 50_000L) {
                        if (packagedCore.exists()) packagedCore.delete()
                        if (!part.renameTo(packagedCore)) {
                            part.copyTo(packagedCore, overwrite = true)
                            part.delete()
                        }
                        packagedCore.setReadable(true, false)
                        packagedCore.setExecutable(true, false)
                        if (expectedStamp.isNotBlank()) runCatching { stampFile.writeText(expectedStamp) }
                        assetExtracted = true
                        Log.i(tag, "Extracted bundled zip core: $assetZipName (${packagedCore.length()} bytes)")
                    } else {
                        runCatching { part.delete() }
                    }
                } catch (_: Exception) {
                    // Not bundled in assets — download on demand
                }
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
        val initialCoreErr = if (!isCoreLoaded) NativeCoreBridge.lastError() else ""
        val isInitException = initialCoreErr.contains("استثناء داخلي")
        if (!isCoreLoaded && !isInitException) {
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
        val requestedEmuId = emulatorId.trim().lowercase().ifBlank { "ps1" }.let {
            when (it) {
                "sega", "megadrive" -> "genesis"
                "ds" -> "nds"
                "dc", "naomi" -> "dreamcast"
                "play", "pcsx2", "lrps2" -> "ps2"
                "fbneo" -> "arcade"
                else -> it
            }
        }
        val file = File(romPath)
        val ext = file.extension.lowercase()
        val detectedEmuId = if (file.isFile && file.length() >= 512L) detectRomPlatformFromHeader(file) else null
        // Never silently downgrade an explicitly declared PS2 game to PS1 unless file is genuinely small CD-sized (<730MB)
        val allowAutoSwitch = !(requestedEmuId == "ps2" && detectedEmuId == "ps1" && file.length() > 730L * 1024L * 1024L)
        val shouldSwitchCore = allowAutoSwitch && detectedEmuId != null && detectedEmuId != requestedEmuId &&
            (ext == "bin" || ext == "img" || ext == "iso" || ext == "elf" ||
                ext in GENESIS_EXTS || ext in SNES_EXTS || ext in NES_EXTS ||
                ext in GBA_EXTS || ext in GBC_EXTS || ext in N64_EXTS ||
                ext in NDS_EXTS || ext in DREAMCAST_EXTS || ext in PS2_EXTS)
        var cleanEmuId = if (shouldSwitchCore) detectedEmuId!! else requestedEmuId
        var effectiveCoreUrl = if (cleanEmuId == requestedEmuId) customCoreUrl else ""
        var effectiveCoreFileName = if (cleanEmuId == requestedEmuId && coreFileName.isNotBlank()) coreFileName else defaultCoreFileFor(cleanEmuId)

        if (shouldSwitchCore) {
            Log.i(tag, "Auto-switched ROM platform: $requestedEmuId -> $cleanEmuId for ${file.name}")
            onStatus?.invoke(
                if (cleanEmuId == "genesis") "تم التعرف على لعبة سيجا — جاري تشغيل Genesis Plus GX..."
                else "تم التعرف على منصة ${cleanEmuId.uppercase()} — جاري التجهيز..."
            )
        } else {
            onStatus?.invoke("جاري تهيئة المحرك...")
        }

        val minBytes = if (cleanEmuId == "ps1" || cleanEmuId == "ps2") 2048L else 512L
        if (!file.isFile || file.length() < minBytes) {
            lastUserError = "ملف اللعبة غير صالح أو ناقص"
            return false
        }

        // Resolve playable disc path BEFORE loading core so extracted ZIP contents can confirm PS1 vs PS2 accurately!
        var actualPath = when (cleanEmuId) {
            "ps1" -> when (ext) {
                "zip" -> resolvePlayableDiscPathFromZip(
                    file,
                    priorityExts = listOf("m3u", "cue", "ccd", "chd", "pbp", "iso"),
                    onStatus = onStatus
                ) ?: run {
                    if (lastUserError.isBlank()) lastUserError = "لم يتم العثور على ملف تشغيل PS1 صالح داخل الأرشيف المضغوط"
                    return false
                }
                "img", "bin" -> {
                    val cue = File(file.parentFile, file.nameWithoutExtension + ".cue")
                    if (!cue.isFile || cue.length() == 0L) {
                        if (createCueForRawPs1Image(file, cue)) cue.absolutePath else file.absolutePath
                    } else cue.absolutePath
                }
                "cue", "ccd", "iso", "chd", "pbp", "m3u" -> file.absolutePath
                else -> {
                    lastUserError = "صيغة PS1 غير مدعومة: .$ext"
                    return false
                }
            }
            "ps2" -> when (ext) {
                "zip" -> resolvePlayableDiscPathFromZip(
                    file,
                    priorityExts = listOf("iso", "chd", "cso", "isz", "cue", "elf"),
                    onStatus = onStatus
                ) ?: run {
                    if (lastUserError.isBlank()) lastUserError = "لم يتم العثور على ملف تشغيل PS2 صالح (ISO / CHD / CSO / ISZ / CUE / ELF) داخل الأرشيف المضغوط"
                    return false
                }
                "bin", "img" -> {
                    val cue = File(file.parentFile, file.nameWithoutExtension + ".cue")
                    if (!cue.isFile || cue.length() == 0L) {
                        if (createCueForRawPs1Image(file, cue)) {
                            cue.absolutePath
                        } else {
                            lastUserError = "ملف BIN/IMG بدون ملف CUE غير مدعوم مباشرة في محاكي PS2 — يُنصح بصيغة ISO أو CHD أو CSO"
                            return false
                        }
                    } else cue.absolutePath
                }
                "zso" -> {
                    lastUserError = "صيغة ZSO غير مدعومة في محاكي Play! — حوّل اللعبة إلى ISO أو CHD أو CSO"
                    return false
                }
                "elf", "iso", "cso", "isz", "cue", "chd" -> file.absolutePath
                else -> {
                    lastUserError = "صيغة PS2 غير مدعومة في محاكي Play!: .$ext (المدعوم: ISO, CHD, CSO, ISZ, CUE, ELF)"
                    return false
                }
            }
            "nds" -> when (ext) {
                "zip" -> resolvePlayableDiscPathFromZip(
                    file,
                    priorityExts = listOf("nds", "dsi", "ids"),
                    onStatus = onStatus
                ) ?: run {
                    if (lastUserError.isBlank()) lastUserError = "لم يتم العثور على ملف لعبة Nintendo DS صالح (.nds / .dsi / .ids) داخل الأرشيف المضغوط"
                    return false
                }
                "nds", "dsi", "ids" -> file.absolutePath
                else -> {
                    lastUserError = "صيغة Nintendo DS غير مدعومة: .$ext (المدعوم: NDS, DSi, IDS, ZIP)"
                    return false
                }
            }
            else -> file.absolutePath
        }

        // Re-check platform after ZIP extraction (e.g. a PS2 ISO uploaded inside a .zip labeled ps1!)
        if (ext == "zip" && (cleanEmuId == "ps1" || cleanEmuId == "ps2")) {
            val extractedFile = File(actualPath)
            val extractedPlatform = detectRomPlatformFromHeader(extractedFile)
            if (extractedPlatform != null && extractedPlatform != cleanEmuId &&
                (extractedPlatform == "ps2" || extractedPlatform == "psp" || extractedPlatform == "ps1")
            ) {
                Log.i(tag, "Post-extract platform switch: $cleanEmuId -> $extractedPlatform for ${extractedFile.name}")
                cleanEmuId = extractedPlatform
                effectiveCoreUrl = ""
                effectiveCoreFileName = defaultCoreFileFor(cleanEmuId)
                onStatus?.invoke("تم التعرف على لعبة ${cleanEmuId.uppercase()} بعد فك الضغط — جاري التجهيز...")
            }
        }

        // Thoroughly audit PS2 disc/file BEFORE launching Play! so BootFromCDROM() never throws uncaught SIGABRT
        if (cleanEmuId == "ps2") {
            val f = File(actualPath)
            writePs2BootTraceHeader(f)
            val auditErr = auditPs2GameFile(f)
            if (auditErr != null) {
                appendPs2BootTrace("AUDIT=FAIL REASON=$auditErr")
                lastUserError = auditErr
                Log.e(tag, "PS2 game audit failed for $actualPath: $auditErr")
                return false
            }
            appendPs2BootTrace("AUDIT=OK FILE=${f.name} SIZE_MB=${f.length() / (1024L * 1024L)}")
        }

        if ((!isCoreLoaded || loadedCoreId != cleanEmuId) && !loadCore(effectiveCoreUrl, cleanEmuId, effectiveCoreFileName, onStatus)) {
            return false
        }
        onStatus?.invoke("جاري تشغيل اللعبة...")
        isGameLoaded = NativeCoreBridge.safeLoadGame(actualPath)
        if (!isGameLoaded && ext == "bin" && cleanEmuId == "ps1") {
            // Safe automatic fallback: if PS1 core rejected an ambiguous .bin ROM, try Genesis Plus GX
            onStatus?.invoke("جاري تجربة محاكي سيجا (Genesis Plus GX)...")
            if (loadCore("", "genesis", defaultCoreFileFor("genesis"), onStatus)) {
                isGameLoaded = NativeCoreBridge.safeLoadGame(file.absolutePath)
                if (isGameLoaded) {
                    loadedCoreId = "genesis"
                    lastUserError = ""
                    return true
                }
            }
        }
        if (!isGameLoaded && ext == "bin" && cleanEmuId == "genesis") {
            // Opposite fallback: if Genesis core rejected an ambiguous .bin, try PS1
            onStatus?.invoke("جاري تجربة محاكي PS1...")
            if (loadCore("", "ps1", defaultCoreFileFor("ps1"), onStatus)) {
                val cue = File(file.parentFile, file.nameWithoutExtension + ".cue")
                val ps1Path = if (!cue.isFile && createCueForRawPs1Image(file, cue)) cue.absolutePath else file.absolutePath
                isGameLoaded = NativeCoreBridge.safeLoadGame(ps1Path)
                if (isGameLoaded) {
                    loadedCoreId = "ps1"
                    lastUserError = ""
                    return true
                }
            }
        }
        if (!isGameLoaded && (cleanEmuId == "arcade" || cleanEmuId == "fbneo")) {
            // Safe automatic fallback: if FBNeo rejected an Arcade ROM set, try MAME 2003-Plus
            onStatus?.invoke("جاري تجربة محاكي MAME 2003-Plus الاحتياطي للآركيد...")
            if (loadCore("", "arcade_mame", defaultCoreFileFor("arcade_mame"), onStatus)) {
                isGameLoaded = NativeCoreBridge.safeLoadGame(file.absolutePath)
                if (isGameLoaded) {
                    loadedCoreId = "arcade_mame"
                    lastUserError = ""
                    return true
                }
            }
        }
        if (!isGameLoaded && cleanEmuId == "nds") {
            // Safe automatic fallback: if melonDS rejected an NDS ROM, try DeSmuME
            onStatus?.invoke("جاري تجربة محاكي DeSmuME الاحتياطي...")
            if (loadCore("", "nds_desmume", defaultCoreFileFor("nds_desmume"), onStatus)) {
                isGameLoaded = NativeCoreBridge.safeLoadGame(file.absolutePath)
                if (isGameLoaded) {
                    loadedCoreId = "nds_desmume"
                    lastUserError = ""
                    return true
                }
            }
        }
        if (!isGameLoaded) {
            val nativeErr = NativeCoreBridge.lastError()
            lastUserError = if (nativeErr.isNotBlank()) nativeErr else "تعذر تشغيل ملف اللعبة على هذا المحاكي"
            Log.e(tag, "Native loadGame failed for $actualPath: $lastUserError")
        }
        return isGameLoaded
    }

    /**
     * Audits a PS2 game file before passing it to Play! libretro.
     * Play! validates ISO/SYSTEM.CNF/BOOT2/CSO/CHD/ELF lazily on frame 1 inside retro_run() and throws
     * uncaught C++ exceptions on invalid files. Returning a clear Arabic reason prevents silent crashes.
     */
    private fun auditPs2GameFile(file: File): String? {
        if (!file.isFile) return "ملف اللعبة غير موجود على الجهاز — أعد اختياره أو تنزيله"
        val len = file.length()
        if (len < 64L * 1024L) return "ملف اللعبة صغير جداً أو تالف (${len / 1024} KB)"
        val freeBytes = runCatching { context.filesDir.usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (freeBytes < 32L * 1024L * 1024L) {
            return "المساحة الحرة غير كافية لتشغيل PS2 (المتوفر ${freeBytes / (1024L * 1024L)} MB — المطلوب 32 MB على الأقل)"
        }
        val ext = file.extension.lowercase()
        return try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                when (ext) {
                    "iso" -> {
                        if (len < 1024L * 1024L) return@use "ملف ISO ناقص أو غير مكتمل (${len / 1024} KB)"
                        if (len < 0x8800L) return@use "ملف ISO مقطوع قبل ترويسة ISO-9660"
                        val pvd = ByteArray(2048)
                        raf.seek(0x8000L)
                        raf.readFully(pvd)
                        val isIso9660 = pvd[0].toInt() == 1 &&
                            pvd[1] == 'C'.code.toByte() && pvd[2] == 'D'.code.toByte() &&
                            pvd[3] == '0'.code.toByte() && pvd[4] == '0'.code.toByte() &&
                            pvd[5] == '1'.code.toByte() && pvd[6].toInt() == 1
                        if (!isIso9660) {
                            return@use "ملف ISO غير صالح كقرص DVD (ISO-9660 غير موجود عند 0x8000) — قد يكون التحميل ناقصاً أو بصيغة BIN/RAW"
                        }
                        val sysId = String(pvd, 8, 32, Charsets.ISO_8859_1).uppercase()
                        if (sysId.contains("PSP GAME")) {
                            return@use "هذا الملف لعبة PSP وليس PS2 — اختر منصة PSP (PPSSPP) لتشغيله بسلاسة عالية"
                        }
                        fun le32(buf: ByteArray, off: Int): Long =
                            (buf[off].toLong() and 0xFFL) or
                                ((buf[off + 1].toLong() and 0xFFL) shl 8) or
                                ((buf[off + 2].toLong() and 0xFFL) shl 16) or
                                ((buf[off + 3].toLong() and 0xFFL) shl 24)
                        val rootLba = le32(pvd, 156 + 2)
                        val rootSize = le32(pvd, 156 + 10).coerceIn(0L, 512L * 1024L)
                        val rootOff = rootLba * 2048L
                        if (rootLba <= 0L || rootSize < 34L || rootOff + rootSize > len) {
                            return@use "ملف ISO مقطوع أو جدول المجلدات خارج حجم الملف (${len / (1024L * 1024L)} MB) — أعد تحميل اللعبة كاملة"
                        }
                        val rootBuf = ByteArray(rootSize.toInt())
                        raf.seek(rootOff)
                        raf.readFully(rootBuf)
                        var pos = 0
                        var foundCnf = false
                        var cnfStr = ""
                        while (pos + 33 < rootBuf.size) {
                            val recLen = rootBuf[pos].toInt() and 0xFF
                            if (recLen == 0) {
                                val nextSector = ((pos / 2048) + 1) * 2048
                                if (nextSector <= pos || nextSector >= rootBuf.size) break
                                pos = nextSector
                                continue
                            }
                            if (pos + recLen > rootBuf.size) break
                            val nameLen = rootBuf[pos + 32].toInt() and 0xFF
                            if (nameLen > 0 && pos + 33 + nameLen <= rootBuf.size) {
                                val name = String(rootBuf, pos + 33, nameLen, Charsets.ISO_8859_1).uppercase()
                                if (name.startsWith("SYSTEM.CNF")) {
                                    foundCnf = true
                                    val cnfLba = le32(rootBuf, pos + 2)
                                    val cnfSize = le32(rootBuf, pos + 10).coerceIn(1L, 8192L)
                                    val cnfOff = cnfLba * 2048L
                                    if (cnfLba <= 0L || cnfOff + cnfSize > len) {
                                        return@use "ملف SYSTEM.CNF داخل ISO مقطوع — حجم الملف (${len / (1024L * 1024L)} MB) غير مكتمل"
                                    }
                                    val cnfBytes = ByteArray(cnfSize.toInt())
                                    raf.seek(cnfOff)
                                    raf.readFully(cnfBytes)
                                    cnfStr = String(cnfBytes, Charsets.ISO_8859_1)
                                    break
                                }
                            }
                            pos += recLen
                        }
                        if (!foundCnf) {
                            return@use "ملف ISO لا يحتوي على SYSTEM.CNF — القرص غير صالح أو التحميل ناقص أو ليست لعبة PS2"
                        }
                        val upperCnf = cnfStr.uppercase()
                        if (!upperCnf.contains("BOOT2")) {
                            if (upperCnf.contains("BOOT") && upperCnf.contains("CDROM")) {
                                return@use "هذا الملف قرص PS1 (BOOT) وليس PS2 (BOOT2) — شغّله على منصة PS1"
                            }
                            return@use "ملف SYSTEM.CNF داخل القرص لا يحتوي على BOOT2 — ليست صورة PS2 صالحة"
                        }
                        val bootLine = cnfStr.lines().firstOrNull { it.uppercase().contains("BOOT2") }?.trim().orEmpty()
                        Log.i(tag, "PS2 ISO audit OK: ${file.name} (${len / (1024L * 1024L)} MB) | $bootLine")
                        null
                    }
                    "cso" -> {
                        if (len < 24L) return@use "ملف CSO تالف أو صغير جداً"
                        val hdr = ByteArray(24)
                        raf.readFully(hdr)
                        val magic = String(hdr, 0, 4, Charsets.ISO_8859_1)
                        if (magic != "CISO") return@use "ملف CSO غير صالح (التوقيع ليس CISO)"
                        val ver = hdr[20].toInt() and 0xFF
                        if (ver > 1) return@use "إصدار CSO غير مدعوم (v$ver) — محاكي Play! يدعم CSOv1 أو ISO فقط"
                        val totalBytes = (0..7).fold(0L) { acc, i -> acc or ((hdr[8 + i].toLong() and 0xFFL) shl (8 * i)) }
                        val blockSize = (0..3).fold(0L) { acc, i -> acc or ((hdr[16 + i].toLong() and 0xFFL) shl (8 * i)) }
                        if (blockSize < 2048L || (blockSize and (blockSize - 1L)) != 0L) {
                            return@use "حجم إطار CSO غير صالح — أعد ضغط اللعبة بصيغة ISO أو CHD"
                        }
                        if (totalBytes <= 0L) return@use "حجم القرص داخل ترويسة CSO غير صالح"
                        Log.i(tag, "PS2 CSO audit OK: ${file.name} (file=${len / (1024L * 1024L)}MB, raw=${totalBytes / (1024L * 1024L)}MB, block=$blockSize)")
                        null
                    }
                    "chd" -> {
                        if (len < 16L) return@use "ملف CHD تالف أو صغير جداً"
                        val hdr = ByteArray(16)
                        raf.readFully(hdr)
                        val magic = String(hdr, 0, 8, Charsets.ISO_8859_1)
                        if (magic != "MComprHD") return@use "ملف CHD غير صالح (التوقيع ليس MComprHD)"
                        val ver = ((hdr[12].toInt() and 0xFF) shl 24) or ((hdr[13].toInt() and 0xFF) shl 16) or
                            ((hdr[14].toInt() and 0xFF) shl 8) or (hdr[15].toInt() and 0xFF)
                        if (ver !in 1..5) return@use "إصدار CHD غير مدعوم (v$ver) — يُنصح بتحويله إلى ISO أو CHD v5"
                        Log.i(tag, "PS2 CHD audit OK: ${file.name} (v$ver, ${len / (1024L * 1024L)} MB)")
                        null
                    }
                    "elf" -> {
                        val hdr = ByteArray(8)
                        raf.readFully(hdr)
                        if (hdr[0] != 0x7F.toByte() || hdr[1] != 'E'.code.toByte() ||
                            hdr[2] != 'L'.code.toByte() || hdr[3] != 'F'.code.toByte()
                        ) {
                            return@use "ملف ELF غير صالح"
                        }
                        if (hdr[4].toInt() != 1) {
                            return@use "ملف ELF ليس بنية 32-بت MIPS الخاصة بـ PS2"
                        }
                        null
                    }
                    "cue" -> {
                        val text = runCatching { file.readText() }.getOrDefault("")
                        if (text.isBlank()) return@use "ملف CUE فارغ"
                        val fileMatch = Regex("FILE\\s+\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(text)
                            ?: Regex("FILE\\s+(\\S+)", RegexOption.IGNORE_CASE).find(text)
                        val refName = fileMatch?.groupValues?.getOrNull(1)?.trim()
                        if (refName.isNullOrBlank()) return@use "ملف CUE لا يشير إلى أي ملف بيانات (BIN/ISO)"
                        val trackFile = File(file.parentFile, File(refName).name)
                        if (!trackFile.isFile || trackFile.length() == 0L) {
                            return@use "ملف البيانات المرتبط بـ CUE مفقود: ${File(refName).name} — استخدم ملف ISO واحد مباشر"
                        }
                        null
                    }
                    else -> null
                }
            }
        } catch (e: Exception) {
            "تعذر فحص ملف PS2: ${e.message ?: "خطأ في القراءة"}"
        }
    }

    private fun extractBundledSystemPack(assetZipPath: String, targetRoot: File, markerName: String, stripPrefix: String = "") {
        val marker = File(targetRoot, markerName)
        if (marker.isFile) return
        try {
            if (!targetRoot.exists()) targetRoot.mkdirs()
            val canonicalRoot = targetRoot.canonicalPath + File.separator
            context.assets.open(assetZipPath).use { input ->
                java.util.zip.ZipInputStream(input.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        var name = entry.name.replace('\\', '/')
                        if (stripPrefix.isNotBlank() && name.startsWith(stripPrefix)) {
                            name = name.removePrefix(stripPrefix)
                        }
                        if (name.isNotBlank() && !entry.isDirectory) {
                            val outFile = File(targetRoot, name)
                            if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                                outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                                FileOutputStream(outFile).use { out -> zis.copyTo(out, DEFAULT_BUFFER_SIZE) }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            runCatching { marker.writeText("ok") }
            Log.i(tag, "Extracted support pack: $assetZipPath -> ${targetRoot.absolutePath}")
        } catch (e: Exception) {
            Log.w(tag, "Support pack unavailable ($assetZipPath): ${e.message}")
        }
    }

    private fun ensurePpssppAssets(systemDir: File, onStatus: ((String) -> Unit)?) {
        val ppssppDir = File(systemDir, "PPSSPP")
        val atlasCheck = File(ppssppDir, "ppge_atlas.zim")
        if (atlasCheck.isFile && atlasCheck.length() > 10_000L) return
        val marker = File(ppssppDir, ".assets_ok")
        if (marker.isFile) return
        onStatus?.invoke("جاري تحميل ملحقات PPSSPP الرسمية...")
        try {
            if (!ppssppDir.exists()) ppssppDir.mkdirs()
            val canonicalRoot = systemDir.canonicalPath + File.separator
            openStreamWithRedirects("https://buildbot.libretro.com/assets/system/PPSSPP.zip").use { input ->
                java.util.zip.ZipInputStream(input.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.isNotBlank()) {
                            val cleanName = entry.name.replace('\\', '/')
                            val outFile = File(systemDir, cleanName)
                            if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                                outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                                FileOutputStream(outFile).use { out -> zis.copyTo(out, DEFAULT_BUFFER_SIZE) }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            runCatching { marker.writeText("ok") }
            Log.i(tag, "Downloaded PPSSPP official assets to ${ppssppDir.absolutePath}")
        } catch (e: Exception) {
            Log.w(tag, "Could not download PPSSPP assets: ${e.message}")
        }
    }

    private fun prepareEmulatorAccessories(
        emuId: String,
        systemDir: File,
        saveDir: File,
        onStatus: ((String) -> Unit)?
    ) {
        when (emuId) {
            "arcade", "fbneo", "arcade_mame" -> {
                File(systemDir, "fbneo").mkdirs()
                File(systemDir, "mame2003-plus").mkdirs()
                extractBundledSystemPack(
                    assetZipPath = "system_packs/fbneo_hiscore.zip",
                    targetRoot = systemDir,
                    markerName = ".fbneo_hiscore_ok",
                    stripPrefix = "fbneo/"
                )
            }
            "ps2", "play", "ps2_lrps2", "pcsx2" -> {
                File(systemDir, "pcsx2/bios").mkdirs()
                File(systemDir, "pcsx2/resources").mkdirs()
                File(saveDir, "Play Data Files").mkdirs()
                File(saveDir, "Play Data Files/bios").mkdirs()
                extractBundledSystemPack(
                    assetZipPath = "system_packs/lrps2_resources.zip",
                    targetRoot = systemDir,
                    markerName = ".lrps2_resources_ok",
                    stripPrefix = "pcsx2/"
                )
            }
            "dreamcast", "dc", "naomi" -> {
                File(systemDir, "dc").mkdirs()
            }
            "nds", "ds", "nds_desmume" -> {
                val melonDir = File(systemDir, "melonDS").apply { mkdirs() }
                // Mirror optional DS / DSi BIOS & firmware files between system/ and system/melonDS/
                // so both melonDS and DeSmuME find them automatically regardless of upload path.
                val ndsBiosNames = listOf(
                    "bios7.bin", "bios9.bin", "firmware.bin",
                    "dsi_bios7.bin", "dsi_bios9.bin", "dsi_firmware.bin", "dsi_nand.bin"
                )
                for (name in ndsBiosNames) {
                    val rootFile = File(systemDir, name)
                    val subFile = File(melonDir, name)
                    runCatching {
                        if (rootFile.isFile && rootFile.length() > 0L && (!subFile.isFile || subFile.length() == 0L)) {
                            rootFile.copyTo(subFile, overwrite = true)
                        } else if (subFile.isFile && subFile.length() > 0L && (!rootFile.isFile || rootFile.length() == 0L)) {
                            subFile.copyTo(rootFile, overwrite = true)
                        }
                        Unit
                    }
                }
            }
            "psp" -> {
                ensurePpssppAssets(systemDir, onStatus)
                writeManagedPpssppIni(context, saveDir, systemDir)
            }
        }
    }

    fun hasNdsBios(ctx: Context = context): Boolean {
        val sys = File(ctx.filesDir, "system")
        val melon = File(sys, "melonDS")
        return (File(sys, "bios7.bin").isFile || File(melon, "bios7.bin").isFile) &&
            (File(sys, "bios9.bin").isFile || File(melon, "bios9.bin").isFile)
    }

    fun hasDsiBios(ctx: Context = context): Boolean {
        val sys = File(ctx.filesDir, "system")
        val melon = File(sys, "melonDS")
        return (File(sys, "dsi_bios7.bin").isFile || File(melon, "dsi_bios7.bin").isFile) &&
            (File(sys, "dsi_bios9.bin").isFile || File(melon, "dsi_bios9.bin").isFile) &&
            (File(sys, "dsi_nand.bin").isFile || File(melon, "dsi_nand.bin").isFile)
    }

    /**
     * Writes/updates a clean managed ppsspp.ini so PPSSPP libretro runs at exact real-time 1.0x speed
     * (preventing PES/FIFA football speed-up bugs) and applies the user's Games Room Settings automatically.
     */
    fun writeManagedPpssppIni(
        ctx: Context = context,
        saveDir: File = File(ctx.filesDir, "saves"),
        systemDir: File = File(ctx.filesDir, "system"),
        resScaleOverride: Int? = null,
        frameSkipOverride: Int? = null,
        anisoOverride: Int? = null,
        texScaleOverride: Int? = null,
        speedPercentOverride: Int? = null
    ) {
        val prefs = ctx.applicationContext.getSharedPreferences("almahala_game_controls_v1", Context.MODE_PRIVATE)
        val resScale = (resScaleOverride ?: prefs.getInt("psp_res_scale", 2)).coerceIn(1, 4)
        val frameSkip = (frameSkipOverride ?: prefs.getInt("psp_frameskip", 0)).coerceIn(0, 2)
        val anisoRaw = anisoOverride ?: prefs.getInt("psp_aniso", 4)
        val anisoLevel = when (anisoRaw) {
            16 -> 4
            8 -> 3
            4 -> 2
            2 -> 1
            else -> 0
        }
        val texScale = (texScaleOverride ?: prefs.getInt("psp_tex_scale", 1)).coerceIn(1, 3)
        val speedPct = (speedPercentOverride ?: prefs.getInt("game_speed_pct", 100)).coerceIn(60, 100)
        val maxFpsCap = when {
            speedPct <= 75 -> 45
            speedPct <= 83 -> 50
            speedPct <= 90 -> 54
            else -> 60
        }

        val managedSections: Map<String, Map<String, String>> = linkedMapOf(
            "General" to linkedMapOf(
                "FirstRun" to "False",
                "CheckForNewVersion" to "False",
                "ShowFrameCounter" to "0",
                "AutoSaveSymbolMap" to "False",
                "FastForwardMode" to "0"
            ),
            "CPU" to linkedMapOf(
                "CPUCore" to "1",
                "SeparateIOThread" to "True",
                "IOTimingMethod" to "0",
                "FastMemoryAccess" to "True",
                "LockedCPUSpeed" to "0"
            ),
            "Graphics" to linkedMapOf(
                "RenderingMode" to "1",
                "InternalResolution" to resScale.toString(),
                "FrameSkip" to frameSkip.toString(),
                "FrameSkipType" to "0",
                "AutoFrameSkip" to "False",
                "FrameRate" to maxFpsCap.toString(),
                "FrameRate2" to "-1",
                "Unthrottled" to "False",
                "AlternativeSpeed" to "0",
                "VSync" to "True",
                "VSyncInterval" to "False",
                "HardwareTransform" to "True",
                "SoftwareSkinning" to "True",
                "VertexCache" to "True",
                "LazyTextureCaching" to "True",
                "RetainChangedTextures" to "True",
                "DisableSlowFramebufEffects" to "False",
                "AnisotropyLevel" to anisoLevel.toString(),
                "TexScalingLevel" to texScale.toString(),
                "TexScalingType" to "0",
                "TextureFiltering" to "1",
                "SmallDisplayZoomType" to "2",
                "BufferGraphicsCommands" to "1"
            ),
            "Sound" to linkedMapOf(
                "Enable" to "True",
                "AudioLatency" to "1"
            )
        )

        val targets = listOf(
            File(saveDir, "PSP/SYSTEM/ppsspp.ini"),
            File(systemDir, "PPSSPP/PSP/SYSTEM/ppsspp.ini")
        )
        for (iniFile in targets) {
            runCatching {
                iniFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                mergePpssppIniFile(iniFile, managedSections)
            }.onFailure {
                Log.w(tag, "Failed writing managed ppsspp.ini to ${iniFile.absolutePath}: ${it.message}")
            }
        }
    }

    private fun mergePpssppIniFile(file: File, updates: Map<String, Map<String, String>>) {
        val sectionOrder = mutableListOf<String>()
        val data = linkedMapOf<String, LinkedHashMap<String, String>>()
        if (file.isFile) {
            var currentSection = ""
            file.readLines(Charsets.UTF_8).forEach { rawLine ->
                val line = rawLine.trim()
                if (line.startsWith("[") && line.endsWith("]")) {
                    currentSection = line.substring(1, line.length - 1).trim()
                    if (currentSection.isNotEmpty() && !data.containsKey(currentSection)) {
                        sectionOrder.add(currentSection)
                        data[currentSection] = linkedMapOf()
                    }
                } else if (currentSection.isNotEmpty() && line.contains("=") && !line.startsWith("#") && !line.startsWith(";")) {
                    val idx = line.indexOf('=')
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isNotEmpty()) data[currentSection]?.put(k, v)
                }
            }
        }
        for ((section, kv) in updates) {
            val map = data.getOrPut(section) {
                sectionOrder.add(section)
                linkedMapOf()
            }
            for ((k, v) in kv) {
                map[k] = v
            }
        }
        val sb = StringBuilder()
        for (section in sectionOrder) {
            val map = data[section] ?: continue
            sb.append('[').append(section).append("]\n")
            for ((k, v) in map) {
                sb.append(k).append(" = ").append(v).append('\n')
            }
            sb.append('\n')
        }
        file.writeText(sb.toString(), Charsets.UTF_8)
    }

    private fun resolvePlayableDiscPathFromZip(
        zipFile: File,
        priorityExts: List<String>,
        onStatus: ((String) -> Unit)? = null
    ): String? {
        return try {
            val safeFolderName = zipFile.nameWithoutExtension
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .take(80)
                .ifBlank { "disc_zip" }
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
            for (targetExt in priorityExts) {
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

    private fun ps2BootTraceFile(): File = File(File(context.filesDir, "saves"), "ps2_boot_trace.txt")

    private fun writePs2BootTraceHeader(gameFile: File) {
        runCatching {
            val f = ps2BootTraceFile()
            f.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val freeMb = runCatching { context.filesDir.usableSpace / (1024L * 1024L) }.getOrDefault(-1L)
            f.writeText(
                "PS2_TRACE_START ts=${System.currentTimeMillis()} android=${Build.VERSION.SDK_INT} abi=${selectSupportedAbi()} " +
                    "device=${Build.MANUFACTURER} ${Build.MODEL} freeMB=$freeMb file=${gameFile.name} sizeMB=${gameFile.length() / (1024L * 1024L)}\n"
            )
        }
    }

    private fun appendPs2BootTrace(line: String) {
        runCatching {
            ps2BootTraceFile().appendText("$line\n")
        }
    }

    fun readLastPs2CrashReport(): String? {
        return runCatching {
            val f = ps2BootTraceFile()
            if (!f.isFile) return@runCatching null
            val txt = f.readText().trim()
            if (txt.isBlank()) return@runCatching null
            // No report needed if the last launch completed frame 3 cleanly
            if (txt.contains("STAGE=retro_run_frame3_COMPLETE") || txt.contains("AUDIT=FAIL")) return@runCatching null
            val lines = txt.lines().filter { it.isNotBlank() }
            val lastStage = lines.lastOrNull { it.startsWith("STAGE=") || it.startsWith("CRASH_SIGNAL=") }
                ?: lines.lastOrNull().orEmpty()
            val humanReason = when {
                txt.contains("CRASH_SIGNAL=SIGABRT") -> "توقف مفاجئ بإشارة SIGABRT"
                txt.contains("CRASH_SIGNAL=SIGBUS") -> "توقف مفاجئ بإشارة SIGBUS"
                lastStage.contains("retro_init_START") -> "انهيار داخل تهيئة نواة Play! (retro_init)"
                lastStage.contains("retro_load_game_START") -> "انهيار أثناء فتح ملف اللعبة داخل Play!"
                lastStage.contains("context_reset_START") -> "انهيار أثناء تهيئة رسوميات OpenGL ES 3.0 في Play!"
                lastStage.contains("retro_run_frame1_START") -> "انهيار في أول إطار داخل محرك Play! (JIT/SIGSEGV/BIOS/ملف ISO)"
                lastStage.contains("retro_run_frame") -> "انهيار أثناء تشغيل الإطارات الأولى داخل Play!"
                lastStage.contains("dlopen") -> "انهيار أثناء تحميل مكتبة play_libretro_android.so"
                else -> "توقف غير متوقع في المرحلة: $lastStage"
            }
            val header = lines.firstOrNull().orEmpty()
            "تشخيص آخر إغلاق لـ PS2:\n$humanReason\n($lastStage)\n$header\nإذا تكرر الخلل على هذا الهاتف مع ألعاب كبيرة مثل PES 2010، يمكنك تشغيل اللعبة عبر تطبيق AetherSX2 أو NetherSX2."
        }.getOrNull()
    }

    fun clearLastPs2CrashTrace() {
        runCatching { ps2BootTraceFile().delete() }
    }

    fun unload() {
        if (isGameLoaded || isCoreLoaded) NativeCoreBridge.safeUnloadGame()
        isGameLoaded = false
        isCoreLoaded = false
        loadedCoreId = ""
    }
}
