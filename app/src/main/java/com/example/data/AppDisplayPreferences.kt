package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppThemeMode(val storageValue: String, val label: String) {
    SYSTEM("system", "Theo máy"),
    LIGHT("light", "Sáng"),
    DARK("dark", "Tối");

    companion object {
        fun fromStorage(value: String?): AppThemeMode {
            return entries.firstOrNull { it.storageValue == value } ?: SYSTEM
        }
    }
}

enum class AppThemeColorPreset(
    val storageValue: String,
    val label: String,
    val seedArgb: Int?
) {
    DYNAMIC("dynamic", "Hình nền", null),
    GOOGLE_GREEN("google_green", "Xanh lá", 0xFF1E8E3E.toInt()),
    GOOGLE_BLUE("google_blue", "Xanh dương", 0xFF1A73E8.toInt()),
    VIOLET("violet", "Tím", 0xFF7C3AED.toInt()),
    ROSE("rose", "Đỏ hồng", 0xFFE11D48.toInt()),
    AMBER("amber", "Cam vàng", 0xFFD97706.toInt()),
    TEAL("teal", "Xanh ngọc", 0xFF0D9488.toInt()),
    SLATE("slate", "Tối giản", 0xFF475569.toInt()),
    CUSTOM("custom", "Tự chọn", null);

    companion object {
        fun fromStorage(value: String?): AppThemeColorPreset {
            return entries.firstOrNull { it.storageValue == value } ?: DYNAMIC
        }
    }
}

object AppDisplayPreferences {
    private const val PREFS_NAME = "app_display_prefs"
    private const val KEY_FONT_SCALE_PERCENT = "font_scale_percent"
    private const val KEY_HIGH_REFRESH_RATE = "high_refresh_rate_enabled"
    private const val KEY_FLASH_ON_INCOMING_CALL = "flash_on_incoming_call_enabled"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_THEME_COLOR_PRESET = "theme_color_preset"
    private const val KEY_CUSTOM_SEED_COLOR = "custom_theme_seed_color"

    const val DEFAULT_CUSTOM_SEED_COLOR = 0xFF1E8E3E.toInt()

    const val SYSTEM_DEFAULT_PERCENT = 0
    const val MIN_FONT_PERCENT = 70
    const val MAX_FONT_PERCENT = 150
    val PRESET_FONT_PERCENTS = listOf(80, 90, 100, 115, 130, 145)

    @Volatile
    private var fontStateFlow: MutableStateFlow<Int>? = null

    @Volatile
    private var refreshRateStateFlow: MutableStateFlow<Boolean>? = null

    @Volatile
    private var flashOnIncomingStateFlow: MutableStateFlow<Boolean>? = null

    @Volatile
    private var themeModeStateFlow: MutableStateFlow<AppThemeMode>? = null

    @Volatile
    private var themeColorPresetStateFlow: MutableStateFlow<AppThemeColorPreset>? = null

    @Volatile
    private var customSeedColorStateFlow: MutableStateFlow<Int>? = null

    fun observeFontScalePercent(context: Context): StateFlow<Int> {
        val existing = fontStateFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            fontStateFlow ?: MutableStateFlow(readSavedPercent(context)).also { fontStateFlow = it }
        }.asStateFlow()
    }

    fun getFontScalePercent(context: Context): Int {
        return observeFontScalePercent(context).value
    }

    fun setFontScalePercent(context: Context, percent: Int) {
        val normalized = if (percent <= 0) {
            SYSTEM_DEFAULT_PERCENT
        } else {
            percent.coerceIn(MIN_FONT_PERCENT, MAX_FONT_PERCENT)
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_FONT_SCALE_PERCENT, normalized)
            .apply()

        val flow = fontStateFlow
        if (flow != null) {
            flow.value = normalized
        } else {
            synchronized(this) {
                val created = fontStateFlow ?: MutableStateFlow(normalized).also { fontStateFlow = it }
                created.value = normalized
            }
        }
    }

    fun observeHighRefreshRate(context: Context): StateFlow<Boolean> {
        val existing = refreshRateStateFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            refreshRateStateFlow ?: MutableStateFlow(readSavedHighRefreshRate(context)).also {
                refreshRateStateFlow = it
            }
        }.asStateFlow()
    }

    fun isHighRefreshRateEnabled(context: Context): Boolean {
        return observeHighRefreshRate(context).value
    }

    fun setHighRefreshRateEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HIGH_REFRESH_RATE, enabled)
            .apply()

        val flow = refreshRateStateFlow
        if (flow != null) {
            flow.value = enabled
        } else {
            synchronized(this) {
                val created = refreshRateStateFlow ?: MutableStateFlow(enabled).also {
                    refreshRateStateFlow = it
                }
                created.value = enabled
            }
        }
    }

    fun observeFlashOnIncomingCall(context: Context): StateFlow<Boolean> {
        val existing = flashOnIncomingStateFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            flashOnIncomingStateFlow ?: MutableStateFlow(readSavedFlashOnIncoming(context)).also {
                flashOnIncomingStateFlow = it
            }
        }.asStateFlow()
    }

    fun isFlashOnIncomingCallEnabled(context: Context): Boolean {
        return observeFlashOnIncomingCall(context).value
    }

    fun setFlashOnIncomingCallEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FLASH_ON_INCOMING_CALL, enabled)
            .apply()

        val flow = flashOnIncomingStateFlow
        if (flow != null) {
            flow.value = enabled
        } else {
            synchronized(this) {
                val created = flashOnIncomingStateFlow ?: MutableStateFlow(enabled).also {
                    flashOnIncomingStateFlow = it
                }
                created.value = enabled
            }
        }
    }

    fun observeThemeMode(context: Context): StateFlow<AppThemeMode> {
        val existing = themeModeStateFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            themeModeStateFlow ?: MutableStateFlow(readSavedThemeMode(context)).also {
                themeModeStateFlow = it
            }
        }.asStateFlow()
    }

    fun setThemeMode(context: Context, mode: AppThemeMode) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.storageValue)
            .apply()

        val flow = themeModeStateFlow
        if (flow != null) {
            flow.value = mode
        } else {
            synchronized(this) {
                val created = themeModeStateFlow ?: MutableStateFlow(mode).also {
                    themeModeStateFlow = it
                }
                created.value = mode
            }
        }
    }

    fun observeThemeColorPreset(context: Context): StateFlow<AppThemeColorPreset> {
        val existing = themeColorPresetStateFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            themeColorPresetStateFlow ?: MutableStateFlow(readSavedThemeColorPreset(context)).also {
                themeColorPresetStateFlow = it
            }
        }.asStateFlow()
    }

    fun setThemeColorPreset(context: Context, preset: AppThemeColorPreset) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_COLOR_PRESET, preset.storageValue)
            .apply()

        val flow = themeColorPresetStateFlow
        if (flow != null) {
            flow.value = preset
        } else {
            synchronized(this) {
                val created = themeColorPresetStateFlow ?: MutableStateFlow(preset).also {
                    themeColorPresetStateFlow = it
                }
                created.value = preset
            }
        }
    }

    fun observeCustomSeedColor(context: Context): StateFlow<Int> {
        val existing = customSeedColorStateFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            customSeedColorStateFlow ?: MutableStateFlow(readSavedCustomSeedColor(context)).also {
                customSeedColorStateFlow = it
            }
        }.asStateFlow()
    }

    fun setCustomSeedColor(context: Context, argb: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CUSTOM_SEED_COLOR, argb)
            .apply()

        val flow = customSeedColorStateFlow
        if (flow != null) {
            flow.value = argb
        } else {
            synchronized(this) {
                val created = customSeedColorStateFlow ?: MutableStateFlow(argb).also {
                    customSeedColorStateFlow = it
                }
                created.value = argb
            }
        }
    }

    fun resetThemeToDefaults(context: Context) {
        setThemeMode(context, AppThemeMode.SYSTEM)
        setThemeColorPreset(context, AppThemeColorPreset.DYNAMIC)
    }

    private fun readSavedPercent(context: Context): Int {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_FONT_SCALE_PERCENT, SYSTEM_DEFAULT_PERCENT)
        return if (saved in MIN_FONT_PERCENT..MAX_FONT_PERCENT) saved else SYSTEM_DEFAULT_PERCENT
    }

    private fun readSavedHighRefreshRate(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIGH_REFRESH_RATE, true)
    }

    private fun readSavedFlashOnIncoming(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FLASH_ON_INCOMING_CALL, false)
    }

    private fun readSavedThemeMode(context: Context): AppThemeMode {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.storageValue)
        return AppThemeMode.fromStorage(raw)
    }

    private fun readSavedThemeColorPreset(context: Context): AppThemeColorPreset {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_COLOR_PRESET, AppThemeColorPreset.DYNAMIC.storageValue)
        return AppThemeColorPreset.fromStorage(raw)
    }

    private fun readSavedCustomSeedColor(context: Context): Int {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_CUSTOM_SEED_COLOR, DEFAULT_CUSTOM_SEED_COLOR)
    }
}
