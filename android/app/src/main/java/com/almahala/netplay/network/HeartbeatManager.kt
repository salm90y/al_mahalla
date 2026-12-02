package com.almahala.netplay.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.almahala.netplay.AppSettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object HeartbeatManager {

    private const val PREFS_PRESENCE = "almahala_presence_state"
    private const val KEY_APP_TASK_ALIVE = "app_task_alive"

    private val handler = Handler(Looper.getMainLooper())

    private var mContext: Context? = null

    private var isRunning = false

    fun setAppTaskAlive(context: Context, alive: Boolean) {
        try {
            (context.applicationContext ?: context)
                .getSharedPreferences(PREFS_PRESENCE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_APP_TASK_ALIVE, alive)
                .apply()
        } catch (_: Throwable) {}
    }

    fun isAppTaskAlive(context: Context): Boolean {
        return try {
            (context.applicationContext ?: context)
                .getSharedPreferences(PREFS_PRESENCE, Context.MODE_PRIVATE)
                .getBoolean(KEY_APP_TASK_ALIVE, false)
        } catch (_: Throwable) {
            false
        }
    }

    private val heartbeatRunnable = object : Runnable {

        override fun run() {
            val context = mContext
            if (context != null) {
                val hasSession = com.almahala.netplay.UserManager.getCurrentUser(context) != null ||
                    !CloudflareClient.getAuthToken(context).isNullOrEmpty()
                if (!hasSession) {
                    isRunning = false
                    return
                }
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        if (AppSettingsManager.isHideOnline(context)) {
                            CloudflareClient.sendOffline(context)
                        } else {
                            CloudflareClient.sendHeartbeat(context)
                            ApiService.post(context, "/api/users/heartbeat", "{}")
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            if (isRunning) {
                handler.postDelayed(this, 15000)
            }
        }
    }

    fun startHeartbeat(context: Context) {
        val appCtx = context.applicationContext ?: context
        mContext = appCtx
        setAppTaskAlive(appCtx, true)
        if (isRunning) return
        isRunning = true
        handler.removeCallbacks(heartbeatRunnable)
        handler.post(heartbeatRunnable)
    }

    fun stopHeartbeat(context: Context? = null, sendOfflineSignal: Boolean = true) {
        isRunning = false
        handler.removeCallbacks(heartbeatRunnable)
        val ctx = context ?: mContext
        if (ctx != null) {
            setAppTaskAlive(ctx, false)
        }
        if (sendOfflineSignal && ctx != null) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    CloudflareClient.sendOfflineSync(ctx)
                } catch (_: Exception) {}
            }
        }
    }
}
