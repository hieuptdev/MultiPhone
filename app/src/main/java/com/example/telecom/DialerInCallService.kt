package com.example.telecom

import android.content.Intent
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import com.example.sync.BackgroundSyncScheduler
import com.example.telecom.shizuku.ShizukuAudioBridge

class DialerInCallService : InCallService() {
    override fun onCreate() {
        super.onCreate()
        IncomingCallNotificationManager.ensureChannel(this)
        ShizukuAudioBridge.init(this)
        CallManager.attachService(this)
    }

    override fun onDestroy() {
        IncomingCallNotificationManager.cancelCallNotification(this)
        CallManager.detachService(this)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        @Suppress("DEPRECATION")
        super.onCallAudioStateChanged(audioState)
        if (audioState != null) {
            CallManager.onAudioStateChanged(audioState)
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallManager.attachService(this)
        CallManager.onCallAdded(call)

        @Suppress("DEPRECATION")
        val isIncomingRinging = (call.state == Call.STATE_RINGING)
        val userActivelyUsingPhone = IncomingCallNotificationManager.isUserActivelyUsingPhone(this)

        if (isIncomingRinging && userActivelyUsingPhone) {
            // While actively using the phone, show ONLY 1 compact Google-style incoming call card
            // instead of interrupting the user with the full-screen call activity.
            val cardPosted = IncomingCallNotificationManager.showIncomingCallCard(
                context = this,
                phoneNumber = CallManager.callerNumber.value,
                callerName = CallManager.callerName.value,
                isUpdate = false
            )
            // Fallback to full screen only if notifications are blocked so the user can still answer.
            if (!cardPosted) {
                launchFullScreenCallActivity()
            }
        } else if (isIncomingRinging) {
            // Screen is off or locked: post high-priority fullScreenIntent card and open full-screen call UI.
            IncomingCallNotificationManager.showIncomingCallCard(
                context = this,
                phoneNumber = CallManager.callerNumber.value,
                callerName = CallManager.callerName.value,
                isUpdate = false
            )
            launchFullScreenCallActivity()
        } else {
            // Outgoing or already-active call: ensure full-screen call controls are brought to front.
            launchFullScreenCallActivity()
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        IncomingCallNotificationManager.cancelCallNotification(this)
        CallManager.onCallRemoved(call)

        if (calls.isEmpty()) {
            BackgroundSyncScheduler.triggerImmediateUploadAsync(applicationContext)
            BackgroundSyncScheduler.enqueueImmediateCallEndSync(applicationContext)
        }
    }

    private fun launchFullScreenCallActivity() {
        CallManager.markFullScreenOpened()
        val callScreenIntent = Intent(this, OngoingCallActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        val launched = runCatching {
            startActivity(callScreenIntent)
            true
        }.getOrDefault(false)
        if (!launched) {
            IncomingCallNotificationManager.showOngoingCallCard(
                context = this,
                phoneNumber = CallManager.callerNumber.value,
                callerName = CallManager.callerName.value,
                connectedAtMs = CallManager.connectedAtMs.value
            )
        }
    }
}
