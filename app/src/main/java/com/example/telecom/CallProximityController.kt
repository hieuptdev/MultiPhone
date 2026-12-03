package com.example.telecom

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState

/**
 * Controls hardware proximity screen-off behavior during active voice calls using
 * [PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK].
 *
 * Automatically turns the screen off (and blocks accidental cheek touches) when the phone is
 * held near the ear, and automatically disables itself when Speakerphone, Bluetooth, or a wired
 * headset is active or when the call ends.
 */
object CallProximityController {
    private const val WAKE_LOCK_TAG = "T9Dialer:ProximityScreenOff"
    private const val MAX_HOLD_TIMEOUT_MS = 4L * 60L * 60L * 1000L // 4-hour safety cap

    @Volatile
    private var proximityWakeLock: PowerManager.WakeLock? = null

    fun update(
        context: Context?,
        callState: Int,
        isSpeakerOn: Boolean,
        audioRoute: Int
    ) {
        val shouldAcquire = isCallActiveForProximity(callState) &&
            !isSpeakerOn &&
            isEarpieceRoute(audioRoute)

        if (shouldAcquire && context != null) {
            acquire(context)
        } else {
            val waitForNoProximity = callState == Call.STATE_DISCONNECTED ||
                callState == Call.STATE_DISCONNECTING
            release(waitForNoProximity = waitForNoProximity)
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquire(context: Context) {
        synchronized(this) {
            val powerManager = context.applicationContext
                .getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return

            if (!powerManager.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                return
            }

            val wakeLock = proximityWakeLock ?: powerManager.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                WAKE_LOCK_TAG
            ).apply {
                setReferenceCounted(false)
            }.also { proximityWakeLock = it }

            if (!wakeLock.isHeld) {
                runCatching {
                    wakeLock.acquire(MAX_HOLD_TIMEOUT_MS)
                }
            }
        }
    }

    fun release(waitForNoProximity: Boolean = false) {
        synchronized(this) {
            val wakeLock = proximityWakeLock ?: return
            if (wakeLock.isHeld) {
                runCatching {
                    if (waitForNoProximity) {
                        wakeLock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
                    } else {
                        wakeLock.release()
                    }
                }
            }
        }
    }

    private fun isCallActiveForProximity(state: Int): Boolean {
        return state == Call.STATE_DIALING ||
            state == Call.STATE_CONNECTING ||
            state == Call.STATE_ACTIVE ||
            state == Call.STATE_PULLING_CALL
    }

    private fun isEarpieceRoute(route: Int): Boolean {
        return route == CallAudioState.ROUTE_EARPIECE || route == 0
    }
}
