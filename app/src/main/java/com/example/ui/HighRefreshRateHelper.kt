package com.example.ui

import android.app.Activity
import android.os.Build
import android.view.Display
import kotlin.math.roundToInt

object HighRefreshRateHelper {

    fun applyRefreshRate(activity: Activity, enableHighRefreshRate: Boolean) {
        val window = activity.window ?: return
        val display = getDisplayCompat(activity) ?: return
        val attrs = window.attributes

        if (enableHighRefreshRate) {
            val bestMode = findBestHighRefreshMode(display)
            if (bestMode != null) {
                attrs.preferredDisplayModeId = bestMode.modeId
                attrs.preferredRefreshRate = bestMode.refreshRate
            } else {
                attrs.preferredRefreshRate = 120f
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                runCatching { window.frameRateBoostOnTouchEnabled = true }
            }
        } else {
            attrs.preferredDisplayModeId = 0
            attrs.preferredRefreshRate = 0f
        }

        runCatching {
            window.attributes = attrs
        }
    }

    fun getMaxSupportedRefreshRateHz(activity: Activity): Int {
        val display = getDisplayCompat(activity) ?: return 60
        val best = findBestHighRefreshMode(display)
        return (best?.refreshRate ?: display.refreshRate).roundToInt().coerceAtLeast(60)
    }

    fun getCurrentRefreshRateHz(activity: Activity): Int {
        val display = getDisplayCompat(activity) ?: return 60
        return display.refreshRate.roundToInt().coerceAtLeast(60)
    }

    private fun findBestHighRefreshMode(display: Display): Display.Mode? {
        val currentMode = runCatching { display.mode }.getOrNull() ?: return null
        val supported = runCatching { display.supportedModes }.getOrNull() ?: return null
        val sameResolution = supported.filter { mode ->
            mode.physicalWidth == currentMode.physicalWidth &&
                mode.physicalHeight == currentMode.physicalHeight
        }
        val candidates = sameResolution.ifEmpty { supported.toList() }
        // Prefer 120Hz (or highest available refresh rate supported by the display)
        return candidates.maxByOrNull { it.refreshRate }
    }

    private fun getDisplayCompat(activity: Activity): Display? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activity.display }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching { activity.windowManager.defaultDisplay }.getOrNull()
        }
    }
}
