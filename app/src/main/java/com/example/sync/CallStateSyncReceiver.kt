package com.example.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.example.telecom.IncomingCallFlashController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Listens for phone call state changes and triggers incoming call flash alerts
 * as well as near-instant missed/ended call upload (~1.5s) via goAsync() + expedited WorkManager fallback.
 */
class CallStateSyncReceiver : BroadcastReceiver() {

    companion object {
        @Volatile
        private var wasInCallOrRinging: Boolean = false

        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                wasInCallOrRinging = true
                IncomingCallFlashController.startBlinking(context)
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                wasInCallOrRinging = true
                IncomingCallFlashController.stopBlinking(context)
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                wasInCallOrRinging = false
                IncomingCallFlashController.stopBlinking(context)

                val appContext = context.applicationContext
                // Always arm expedited WorkManager fallback in case the network is briefly offline
                BackgroundSyncScheduler.enqueueImmediateCallEndSync(appContext)

                // Immediately push the missed/ended call in ~1.5s using goAsync() so other devices
                // get alerted in seconds instead of waiting on background job scheduling.
                val pendingResult = goAsync()
                receiverScope.launch {
                    try {
                        BackgroundSyncScheduler.pushRecentCallsDirect(appContext)
                    } catch (_: Exception) {
                        // Expedited WorkManager fallback will retry automatically
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}
