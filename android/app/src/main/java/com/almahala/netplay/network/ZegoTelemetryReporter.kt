package com.almahala.netplay.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.util.Log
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
 * to /api/zego/diagnostics so the Admin app can monitor rooms without Logcat.
 */
object ZegoTelemetryReporter {
    private const val TAG = "ZegoTelemetryReporter"
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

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
        val cleanUserId = userId.trim().ifEmpty { CloudflareClient.getCurrentUserId(appCtx).trim() }
        if (cleanRoomId.isEmpty() || cleanUserId.isEmpty()) return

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
            zegoConfigStatus.equals("MISSING", ignoreCase = true)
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

        try {
            val baseUrl = CloudflareClient.getBaseUrl(appCtx).trimEnd('/')
            val token = CloudflareClient.getAuthToken(appCtx)
            val reqBuilder = Request.Builder()
                .url("$baseUrl/api/zego/diagnostics")
                .addHeader("X-User-Id", cleanUserId)
                .post(payload.toString().toRequestBody(jsonMediaType))
            if (!token.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $token")
            }

            client.newCall(reqBuilder.build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    Log.w(TAG, "Telemetry upload failed: ${e.message}")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                }
            })
        } catch (e: Throwable) {
            Log.w(TAG, "Telemetry dispatch error: ${e.message}")
        }
    }
}
