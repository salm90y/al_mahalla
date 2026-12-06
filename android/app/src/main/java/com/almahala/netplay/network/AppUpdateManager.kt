package com.almahala.netplay.network

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.FileProvider
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val id: String,
    val versionCode: Long,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val fileSize: Long,
    val fileName: String,
    val createdAt: Long,
    val apkKey: String = ""
)

object AppUpdateManager {
    private const val TAG = "AppUpdateManager"
    private const val PRIMARY_WORKER_URL = "https://ooki-game.ahmed1986y5.workers.dev"
    private const val SECONDARY_WORKER_URL = "https://al-mahalla.ahmed1986y.com"

    private val mainHandler = Handler(Looper.getMainLooper())

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val apkDownloadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val latestUpdateState = mutableStateOf<AppUpdateInfo?>(null)
    val hasUpdateAvailableState = mutableStateOf(false)
    val isCheckingState = mutableStateOf(false)
    val startupPromptDismissed = mutableStateOf(false)

    @Volatile
    private var lastCheckAtMs: Long = 0L

    private fun buildCandidateBaseUrls(context: Context): List<String> {
        val list = linkedSetOf<String>()
        val configured = CloudflareClient.getBaseUrl(context).trim().trimEnd('/')
        if (configured.startsWith("https://")) {
            list.add(configured)
        }
        list.add(PRIMARY_WORKER_URL)
        list.add(SECONDARY_WORKER_URL)
        return list.toList()
    }

    private fun isTrustedApkUrl(rawUrl: String, context: Context): Boolean {
        return try {
            val uri = Uri.parse(rawUrl)
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase().orEmpty()
            if (host.isEmpty()) return false
            val configuredHost = try {
                Uri.parse(CloudflareClient.getBaseUrl(context)).host?.lowercase().orEmpty()
            } catch (_: Exception) {
                ""
            }
            host == "ooki-game.ahmed1986y5.workers.dev" ||
                host == "al-mahalla.ahmed1986y.com" ||
                (configuredHost.isNotEmpty() && host == configuredHost)
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveAbsoluteApkUrl(
        rawUrl: String,
        apkKey: String,
        respondingBaseUrl: String,
        context: Context
    ): String {
        val trimmed = rawUrl.trim()
        val candidate = when {
            trimmed.startsWith("/") -> "${respondingBaseUrl.trimEnd('/')}$trimmed"
            trimmed.isNotBlank() -> trimmed
            apkKey.isNotBlank() -> "${respondingBaseUrl.trimEnd('/')}/api/app/update/download?key=${URLEncoder.encode(apkKey, "UTF-8")}"
            else -> ""
        }
        if (candidate.isNotBlank() && isTrustedApkUrl(candidate, context)) {
            return candidate
        }
        if (apkKey.isNotBlank()) {
            val fallback = "${respondingBaseUrl.trimEnd('/')}/api/app/update/download?key=${URLEncoder.encode(apkKey, "UTF-8")}"
            if (isTrustedApkUrl(fallback, context)) return fallback
        }
        return ""
    }

    private fun JSONObject.optStringAny(vararg keys: String): String {
        for (k in keys) {
            val v = optString(k, "").trim()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
        }
        return ""
    }

    private fun JSONObject.optLongAny(defaultValue: Long, vararg keys: String): Long {
        for (k in keys) {
            if (has(k) && !isNull(k)) {
                val parsed = optLong(k, Long.MIN_VALUE)
                if (parsed != Long.MIN_VALUE) return parsed
            }
        }
        return defaultValue
    }

    private fun compareSemanticVersions(remoteName: String, localName: String): Int {
        val rParts = remoteName.trim().trimStart('v', 'V').split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        val lParts = localName.trim().trimStart('v', 'V').split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        if (rParts.isEmpty() || lParts.isEmpty()) return 0
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    private fun isUpdateNewerThanInstalled(context: Context, info: AppUpdateInfo): Boolean {
        val installedCode = AppInfoHelper.getVersionCode(context)
        val installedName = AppInfoHelper.getVersionName(context)
        if (info.versionCode > installedCode) return true
        if (info.versionCode == installedCode || info.versionCode <= 0L) {
            return compareSemanticVersions(info.versionName, installedName) > 0
        }
        return false
    }

    fun checkForUpdate(
        context: Context,
        force: Boolean = false,
        onResult: ((AppUpdateInfo?, Boolean, String?) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        val now = System.currentTimeMillis()
        if (!force && latestUpdateState.value != null && now - lastCheckAtMs < 60_000L) {
            val cached = latestUpdateState.value
            val hasNew = cached != null && isUpdateNewerThanInstalled(appCtx, cached)
            hasUpdateAvailableState.value = hasNew
            mainHandler.post { onResult?.invoke(cached, hasNew, null) }
            return
        }

        if (isCheckingState.value && !force) {
            return
        }

        isCheckingState.value = true
        val bases = buildCandidateBaseUrls(appCtx)

        fun tryBase(index: Int, lastErr: String?) {
            if (index >= bases.size) {
                mainHandler.post {
                    isCheckingState.value = false
                    onResult?.invoke(latestUpdateState.value, hasUpdateAvailableState.value, lastErr ?: "تعذر التحقق من التحديثات")
                }
                return
            }
            val base = bases[index]
            val req = Request.Builder()
                .url("$base/api/app/update/latest?t=${System.currentTimeMillis()}")
                .get()
                .build()

            apiClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    tryBase(index + 1, e.message)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val bodyStr = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful || bodyStr.isBlank()) {
                            tryBase(index + 1, "HTTP ${resp.code}")
                            return
                        }
                        try {
                            val json = JSONObject(bodyStr)
                            if (!json.optBoolean("success", false)) {
                                tryBase(index + 1, json.optString("error", "خطأ غير معروف"))
                                return
                            }
                            val updObj = json.optJSONObject("update")
                            if (updObj == null) {
                                lastCheckAtMs = System.currentTimeMillis()
                                mainHandler.post {
                                    latestUpdateState.value = null
                                    hasUpdateAvailableState.value = false
                                    isCheckingState.value = false
                                    onResult?.invoke(null, false, null)
                                }
                                return
                            }

                            val apkKey = updObj.optStringAny("apk_key", "apkKey")
                            val rawApkUrl = updObj.optStringAny("apk_url", "apkUrl")
                            val resolvedApkUrl = resolveAbsoluteApkUrl(rawApkUrl, apkKey, base, appCtx)
                            if (resolvedApkUrl.isBlank()) {
                                tryBase(index + 1, "رابط التحديث غير صالح")
                                return
                            }

                            val info = AppUpdateInfo(
                                id = updObj.optStringAny("id"),
                                versionCode = updObj.optLongAny(0L, "version_code", "versionCode"),
                                versionName = updObj.optStringAny("version_name", "versionName").ifBlank { "1.0.0" },
                                releaseNotes = updObj.optStringAny("release_notes", "releaseNotes"),
                                apkUrl = resolvedApkUrl,
                                fileSize = updObj.optLongAny(0L, "file_size", "fileSize"),
                                fileName = updObj.optStringAny("file_name", "fileName").ifBlank { "almahala-update.apk" },
                                createdAt = updObj.optLongAny(0L, "created_at", "createdAt"),
                                apkKey = apkKey
                            )

                            val hasNew = isUpdateNewerThanInstalled(appCtx, info)
                            lastCheckAtMs = System.currentTimeMillis()

                            mainHandler.post {
                                latestUpdateState.value = info
                                hasUpdateAvailableState.value = hasNew
                                isCheckingState.value = false
                                onResult?.invoke(info, hasNew, null)
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Parse update response failed: ${e.message}")
                            tryBase(index + 1, e.message)
                        }
                    }
                }
            })
        }

        tryBase(0, null)
    }

    private fun cacheApkFileName(update: AppUpdateInfo): String {
        val stamp = if (update.createdAt > 0L) "_${update.createdAt}" else ""
        return "almahala_v${update.versionCode}$stamp.apk"
    }

    fun getDownloadedApkIfValid(context: Context, update: AppUpdateInfo): File? {
        return try {
            val dir = File(context.cacheDir, "app_updates")
            val target = File(dir, cacheApkFileName(update))
            if (!target.exists() || target.length() < 1024L) return null
            if (update.fileSize > 0L && target.length() != update.fileSize) return null
            if (!hasZipMagicHeader(target)) return null
            target
        } catch (_: Exception) {
            null
        }
    }

    private fun hasZipMagicHeader(file: File): Boolean {
        return try {
            file.inputStream().use { input ->
                val b0 = input.read()
                val b1 = input.read()
                b0 == 0x50 && b1 == 0x4B
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun buildDownloadUrlCandidates(context: Context, update: AppUpdateInfo): List<String> {
        val urls = linkedSetOf<String>()
        val bases = buildCandidateBaseUrls(context)
        if (update.apkKey.isNotBlank()) {
            val encodedKey = URLEncoder.encode(update.apkKey, "UTF-8")
            for (b in bases) {
                val u = "${b.trimEnd('/')}/api/app/update/download?key=$encodedKey"
                if (isTrustedApkUrl(u, context)) urls.add(u)
            }
        }
        if (update.apkUrl.isNotBlank() && isTrustedApkUrl(update.apkUrl, context)) {
            urls.add(update.apkUrl)
            try {
                val parsed = Uri.parse(update.apkUrl)
                val suffix = buildString {
                    append(parsed.encodedPath.orEmpty())
                    val q = parsed.encodedQuery
                    if (!q.isNullOrBlank()) {
                        append("?")
                        append(q)
                    }
                }
                if (suffix.startsWith("/")) {
                    for (b in bases) {
                        val alt = "${b.trimEnd('/')}$suffix"
                        if (isTrustedApkUrl(alt, context)) urls.add(alt)
                    }
                }
            } catch (_: Exception) {}
        }
        return urls.toList()
    }

    fun downloadUpdateApk(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (success: Boolean, file: File?, error: String?) -> Unit
    ) {
        val appCtx = context.applicationContext ?: context
        val downloadUrls = buildDownloadUrlCandidates(appCtx, update)
        if (downloadUrls.isEmpty()) {
            mainHandler.post { onComplete(false, null, "مصدر رابط التحديث غير موثوق") }
            return
        }

        val existing = getDownloadedApkIfValid(appCtx, update)
        if (existing != null) {
            mainHandler.post {
                onProgress(100, existing.length(), existing.length())
                onComplete(true, existing, null)
            }
            return
        }

        val targetName = cacheApkFileName(update)

        fun tryDownload(index: Int, lastErr: String?) {
            if (index >= downloadUrls.size) {
                mainHandler.post {
                    onComplete(false, null, lastErr ?: "تعذر تنزيل ملف التحديث من الخادم")
                }
                return
            }

            val targetUrl = downloadUrls[index]
            val req = Request.Builder()
                .url(targetUrl)
                .addHeader("Accept-Encoding", "identity")
                .get()
                .build()

            apkDownloadClient.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    tryDownload(index + 1, "فشل تنزيل التحديث: ${e.message ?: "خطأ في الشبكة"}")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            tryDownload(index + 1, "فشل تنزيل التحديث (رمز ${resp.code})")
                            return
                        }
                        val body = resp.body
                        if (body == null) {
                            tryDownload(index + 1, "ملف التحديث فارغ")
                            return
                        }

                        val dir = File(appCtx.cacheDir, "app_updates")
                        if (!dir.exists()) {
                            dir.mkdirs()
                        } else {
                            dir.listFiles()?.forEach { old ->
                                try {
                                    if (old.name != targetName) {
                                        old.delete()
                                    }
                                } catch (_: Exception) {}
                            }
                        }

                        val partFile = File(dir, "$targetName.part")
                        val finalFile = File(dir, targetName)
                        if (partFile.exists()) partFile.delete()
                        if (finalFile.exists()) finalFile.delete()

                        val headerTotal = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                            ?: body.contentLength().takeIf { it > 0L }
                            ?: update.fileSize
                        var downloaded = 0L
                        var lastPercent = -1
                        var lastEmitAt = 0L

                        try {
                            body.byteStream().use { input ->
                                FileOutputStream(partFile).use { output ->
                                    val buffer = ByteArray(16 * 1024)
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        output.write(buffer, 0, read)
                                        downloaded += read
                                        val now = System.currentTimeMillis()
                                        val pct = if (headerTotal > 0L) {
                                            ((downloaded * 100L) / headerTotal).toInt().coerceIn(0, 99)
                                        } else {
                                            0
                                        }
                                        if (pct != lastPercent || now - lastEmitAt > 120L) {
                                            lastPercent = pct
                                            lastEmitAt = now
                                            val snapDl = downloaded
                                            val snapTot = headerTotal
                                            mainHandler.post { onProgress(pct, snapDl, snapTot) }
                                        }
                                    }
                                    output.flush()
                                }
                            }

                            val actualLen = partFile.length()
                            if (actualLen < 1024L || !hasZipMagicHeader(partFile)) {
                                partFile.delete()
                                tryDownload(index + 1, "الملف المنزّل ليس حزمة APK صالحة")
                                return
                            }
                            if (update.fileSize > 0L && actualLen != update.fileSize) {
                                partFile.delete()
                                tryDownload(index + 1, "اكتمل التنزيل بشكل غير مكتمل ($actualLen / ${update.fileSize})")
                                return
                            }

                            if (!partFile.renameTo(finalFile)) {
                                partFile.copyTo(finalFile, overwrite = true)
                                partFile.delete()
                            }

                            mainHandler.post {
                                onProgress(100, finalFile.length(), finalFile.length())
                                onComplete(true, finalFile, null)
                            }
                        } catch (e: Exception) {
                            try { partFile.delete() } catch (_: Exception) {}
                            tryDownload(index + 1, "حدث خطأ أثناء حفظ ملف التحديث: ${e.message}")
                        }
                    }
                }
            })
        }

        tryDownload(0, null)
    }

    fun canInstallPackages(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            try {
                context.packageManager.canRequestPackageInstalls()
            } catch (_: Exception) {
                true
            }
    }

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Cannot open unknown sources settings: ${e.message}")
            }
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) return false
        if (!canInstallPackages(context)) {
            openUnknownSourcesSettings(context)
            return false
        }
        return try {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(viewIntent)
                true
            } catch (_: Exception) {
                @Suppress("DEPRECATION")
                val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    data = apkUri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "installApk error: ${e.message}", e)
            false
        }
    }
}
