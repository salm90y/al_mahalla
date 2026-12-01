package com.almahala.netplay.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles direct notification action buttons (e.g. Decline call from lockscreen/notification shade).
 */
class CallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val appCtx = context.applicationContext ?: context
        when (intent.action) {
            ACTION_DECLINE_CALL -> {
                val roomId = intent.getStringExtra("roomId") ?: return
                val callerId = intent.getStringExtra("callerId") ?: ""
                val isVideo = intent.getBooleanExtra("isVideo", false)
                CallSignalingManager.declineIncomingCall(
                    context = appCtx,
                    callerId = callerId,
                    roomId = roomId,
                    isVideo = isVideo
                )
            }
        }
    }

    companion object {
        const val ACTION_DECLINE_CALL = "com.almahala.netplay.ACTION_DECLINE_CALL"
    }
}
