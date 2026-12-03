package com.example.telecom

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.example.data.AppDisplayPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Controls the rear camera LED flash to blink in a rhythmic double-pulse pattern
 * while an incoming call is ringing, using Android CameraManager.setTorchMode (no CAMERA permission needed on API 23+).
 */
object IncomingCallFlashController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private const val PULSE_ON_MS = 210L
    private const val PULSE_SHORT_GAP_MS = 150L
    private const val PULSE_LONG_GAP_MS = 620L
    private const val MAX_RING_BLINK_DURATION_MS = 90_000L

    private val lock = Any()
    private var blinkJob: Job? = null
    private var testJob: Job? = null
    private var activeCameraId: String? = null

    fun hasFlashHardware(context: Context): Boolean {
        return findFlashCameraId(context) != null
    }

    fun startBlinking(context: Context) {
        val appContext = context.applicationContext
        if (!AppDisplayPreferences.isFlashOnIncomingCallEnabled(appContext)) {
            stopBlinking(appContext)
            return
        }

        val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return
        val cameraId = findFlashCameraId(appContext) ?: return

        synchronized(lock) {
            if (blinkJob?.isActive == true) return
            testJob?.cancel()
            testJob = null
            activeCameraId = cameraId
            val startedAt = System.currentTimeMillis()

            blinkJob = scope.launch {
                try {
                    while (isActive && System.currentTimeMillis() - startedAt < MAX_RING_BLINK_DURATION_MS) {
                        if (!AppDisplayPreferences.isFlashOnIncomingCallEnabled(appContext)) break

                        // Double-pulse incoming call flash cadence
                        setTorchSafely(cameraManager, cameraId, true)
                        delay(PULSE_ON_MS)
                        setTorchSafely(cameraManager, cameraId, false)
                        delay(PULSE_SHORT_GAP_MS)

                        if (!isActive) break
                        setTorchSafely(cameraManager, cameraId, true)
                        delay(PULSE_ON_MS)
                        setTorchSafely(cameraManager, cameraId, false)
                        delay(PULSE_LONG_GAP_MS)
                    }
                } finally {
                    setTorchSafely(cameraManager, cameraId, false)
                }
            }
        }
    }

    fun stopBlinking(context: Context? = null) {
        val cameraIdToTurnOff: String?
        synchronized(lock) {
            blinkJob?.cancel()
            blinkJob = null
            cameraIdToTurnOff = activeCameraId
            activeCameraId = null
        }

        if (context != null) {
            val appContext = context.applicationContext
            val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            val targetId = cameraIdToTurnOff ?: findFlashCameraId(appContext)
            if (cameraManager != null && targetId != null) {
                setTorchSafely(cameraManager, targetId, false)
            }
        }
    }

    /**
     * Runs a brief 2-pulse preview blink when the user taps "Thử nháy" in Settings.
     */
    fun testFlashOnce(context: Context) {
        val appContext = context.applicationContext
        val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return
        val cameraId = findFlashCameraId(appContext) ?: return

        synchronized(lock) {
            if (blinkJob?.isActive == true) return
            testJob?.cancel()
            testJob = scope.launch {
                try {
                    repeat(2) { idx ->
                        setTorchSafely(cameraManager, cameraId, true)
                        delay(180L)
                        setTorchSafely(cameraManager, cameraId, false)
                        if (idx == 0) delay(150L)
                    }
                } finally {
                    setTorchSafely(cameraManager, cameraId, false)
                }
            }
        }
    }

    private fun findFlashCameraId(context: Context): String? {
        val cameraManager = context.applicationContext
            .getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        return runCatching {
            var fallbackId: String? = null
            for (id in cameraManager.cameraIdList) {
                val characteristics = cameraManager.getCameraCharacteristics(id)
                val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    return@runCatching id
                }
                if (fallbackId == null) {
                    fallbackId = id
                }
            }
            fallbackId
        }.getOrNull()
    }

    private fun setTorchSafely(cameraManager: CameraManager, cameraId: String, enabled: Boolean) {
        runCatching {
            cameraManager.setTorchMode(cameraId, enabled)
        }
    }
}
