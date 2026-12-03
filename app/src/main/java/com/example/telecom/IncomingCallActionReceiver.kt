package com.example.telecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles background actions from the Google-style CallStyle notification card
 * (Decline / Hangup) without opening any Activity or interrupting the user's current app.
 */
class IncomingCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_DECLINE_CALL,
            ACTION_HANGUP_CALL -> {
                IncomingCallFlashController.stopBlinking(context)
                IncomingCallNotificationManager.cancelCallNotification(context)
                CallManager.hangup()
            }
        }
    }

    companion object {
        const val ACTION_DECLINE_CALL = "com.example.telecom.ACTION_DECLINE_CALL"
        const val ACTION_HANGUP_CALL = "com.example.telecom.ACTION_HANGUP_CALL"
    }
}
