package com.almahala.netplay.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Live diagnostic reporter uploading real-time Zego audio/video lifecycle snapshots
 * to /api/zego/diagnostics so the Admin app can monitor rooms without Logcat,
 * while surfacing exact server upload results in Compose state for the in-app Diagnostic Card.
 */
object ZegoTelemetryReporter {
    private const val TAG = "ZegoTelemetryReporter"
    private const val DEFAULT_WORKER_URL = "https://ooki-game.ahmed1986y5.workers.dev"
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var lastSignature: String = ""
    @Volatile
    private var lastSentAtMs: Long = 0L

    var lastUploadStatusState by mutableStateOf("NOT_SENT")
        private set
    var lastUploadHttpCodeState by mutableIntStateOf(0)
        private set
    var lastUploadTimestampState by mutableLongStateOf(0L)
        private set
    var lastUploadTargetUrlState by mutableStateOf("")
        private set

    private fun updateUploadStatus(status: String, httpCode: Int = 0, targetUrl: String = "") {
        val updateBlock = {
            lastUploadStatusState = status
            lastUploadHttpCodeState = httpCode
            lastUploadTimestampState = System.currentTimeMillis()
            if (targetUrl.isNotBlank()) {
                lastUploadTargetUrlState = targetUrl
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            updateBlock()
        } else {
            mainHandler.post(updateBlock)
        }
    }

    private fun resolveAudioRouteSummary(context: Context): String {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return "AUDIO_SERVICE_UNAVAILABLE"
            val modeName = when (am.mode) {
                AudioManager.MODE_NORMAL -> "MODE_NORMAL"
                AudioManager.MODE_RINGTONE -> "MODE_RINGTONE"
                AudioManager.MODE_IN_CALL -> "MODE_IN_CALL"
                AudioManager.MODE_IN_COMMUNICATION -> "MODE_IN_COMMUNICATION"
                else -> "MODE_${am.mode}"
            }
            @Suppress("DEPRECATION")
            val speakerOn = am.isSpeakerphoneOn
            val commDev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.communicationDevice?.let { "${it.type}:${it.productName}" } ?: "none"
            } else {
                "legacy"
            }
            "mode=$modeName | speaker=$speakerOn | micMute=${am.isMicrophoneMute} | comm=$commDev"
        } catch (e: Throwable) {
            "audio_err=${e.message ?: "unknown"}"
        }
    }

    fun resolvePermissionsStatus(context: Context): String {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        return "MIC: ${if (hasMic) "GRANTED" else "DENIED"} | CAM: ${if (hasCam) "GRANTED" else "DENIED"}"
    }

    fun report(
        context: Context,
        userId: String,
        userName: String,
        roomId: String,
        roomType: String,
        zegoConfigStatus: String,
        loginResult: String,
        loginErrorCode: Int,
        publishStatus: String,
        publishErrorCode: Int,
        playStatus: String,
        playErrorCode: Int,
        videoResolution: String = "0x0",
        forceImmediate: Boolean = false
    ) {
        val appCtx = context.applicationContext ?: context
        val cleanRoomId = roomId.trim()
        val cleanUserId = userId.trim()
            .ifEmpty { CloudflareClient.getCurrentUserId(appCtx).trim() }
            .ifEmpty { CloudflareClient.getCurrentUsername(appCtx).trim() }

        if (cleanRoomId.isEmpty() || cleanUserId.isEmpty()) {
            val reason = "SKIPPED (missing roomId='${cleanRoomId}' or userId='${cleanUserId}')"
            Log.w(TAG, reason)
            updateUploadStatus(reason, 0)
            return
        }

        val cleanUserName = userName.trim().ifEmpty {
            CloudflareClient.getCurrentUsername(appCtx).trim().ifEmpty { cleanUserId }
        }
        val cleanRoomType = roomType.trim().ifEmpty { "unknown" }
        val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val androidVersion = Build.VERSION.RELEASE?.trim().orEmpty().ifEmpty { Build.VERSION.SDK_INT.toString() }
        val permissionsStatus = resolvePermissionsStatus(appCtx)
        val audioRoute = resolveAudioRouteSummary(appCtx)
        val now = System.currentTimeMillis()

        val hasAnyError = loginErrorCode != 0 || publishErrorCode != 0 || playErrorCode != 0 ||
            zegoConfigStatus.contains("MISSING", ignoreCase = true)
        val signature = "$cleanRoomId|$cleanUserId|$permissionsStatus|$zegoConfigStatus|$loginResult|$loginErrorCode|$publishStatus|$publishErrorCode|$playStatus|$playErrorCode|$videoResolution|$audioRoute"
        if (!forceImmediate && !hasAnyError && signature == lastSignature && (now - lastSentAtMs) < 1200L) {
            return
        }
        lastSignature = signature
        lastSentAtMs = now

        val payload = JSONObject().apply {
            put("userId", cleanUserId)
            put("userName", cleanUserName)
            put("roomId", cleanRoomId)
            put("roomType", cleanRoomType)
            put("deviceModel", deviceModel)
            put("androidVersion", androidVersion)
            put("permissionsStatus", permissionsStatus)
            put("zegoConfigStatus", zegoConfigStatus.trim())
            put("loginResult", loginResult.trim())
            put("loginErrorCode", loginErrorCode)
            put("publishStatus", publishStatus.trim())
            put("publishErrorCode", publishErrorCode)
            put("playStatus", playStatus.trim())
            put("playErrorCode", playErrorCode)
            put("videoResolution", videoResolution.trim().ifEmpty { "0x0" })
            put("audioRoute", audioRoute)
            put("timestamp", now)
        }

        val primaryBase = CloudflareClient.getBaseUrl(appCtx).trimEnd('/').ifEmpty { DEFAULT_WORKER_URL }
        val token = CloudflareClient.getAuthToken(appCtx)
        val bodyJson = payload.toString()

        fun dispatchToBase(targetBase: String, allowFallbackRetry: Boolean) {
            val endpoint = "$targetBase/api/zego/diagnostics"
            updateUploadStatus("SENDING...", 0, endpoint)
            try {
                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .addHeader("X-User-Id", cleanUserId)
                    .post(bodyJson.toRequestBody(jsonMediaType))
                if (!token.isNullOrBlank()) {
                    reqBuilder.addHeader("Authorization", "Bearer $token")
                }

                client.newCall(reqBuilder.build()).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val errMsg = e.message ?: e.javaClass.simpleName
                        Log.w(TAG, "Telemetry upload IO failed ($endpoint): $errMsg")
                        if (allowFallbackRetry && !targetBase.equals(DEFAULT_WORKER_URL, ignoreCase = true)) {
                            dispatchToBase(DEFAULT_WORKER_URL, false)
                        } else {
                            updateUploadStatus("FAILED (Network): $errMsg", 0, endpoint)
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            val rawResp = try {
                                resp.body?.string()?.trim().orEmpty()
                            } catch (_: Throwable) {
                                ""
                            }
                            if (resp.isSuccessful) {
                                updateUploadStatus("SUCCESS (HTTP ${resp.code})", resp.code, endpoint)
                            } else {
                                var detail = rawResp.take(200)
                                if (rawResp.startsWith("{")) {
                                    try {
                                        val j = JSONObject(rawResp)
                                        val jErr = j.optString("error", "").trim()
                                        if (jErr.isNotEmpty()) detail = jErr
                                    } catch (_: Throwable) {}
                                }
                                Log.w(TAG, "Telemetry server rejected ($endpoint) HTTP ${resp.code}: $detail")
                                if (allowFallbackRetry && !targetBase.equals(DEFAULT_WORKER_URL, ignoreCase = true) &&
                                    (resp.code == 404 || resp.code >= 500)
                                ) {
                                    dispatchToBase(DEFAULT_WORKER_URL, false)
                                } else {
                                    val fullMsg = if (detail.isNotEmpty()) {
                                        "FAILED (HTTP ${resp.code}): $detail"
                                    } else {
                                        "FAILED (HTTP ${resp.code}): ${resp.message}"
                                    }
                                    updateUploadStatus(fullMsg, resp.code, endpoint)
                                }
                            }
                        }
                    }
                })
            } catch (e: Throwable) {
                val errMsg = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "Telemetry dispatch error ($endpoint): $errMsg")
                updateUploadStatus("FAILED (Dispatch): $errMsg", 0, endpoint)
            }
        }

        dispatchToBase(primaryBase, allowFallbackRetry = true)
    }
}
