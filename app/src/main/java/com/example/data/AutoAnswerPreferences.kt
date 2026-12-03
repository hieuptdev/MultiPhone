package com.example.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class AutoAnswerSettings(
    val enabled: Boolean = false,
    val sim1Enabled: Boolean = true,
    val sim2Enabled: Boolean = true,
    val delaySeconds: Int = AutoAnswerPreferences.DEFAULT_DELAY_SECONDS,
    val audioFilePath: String = "",
    val audioDisplayName: String = "",
    val audioDurationMs: Long = 0L,
    val playbackSpeed: Float = AutoAnswerPreferences.DEFAULT_SPEED,
    val volumePercent: Int = AutoAnswerPreferences.DEFAULT_VOLUME_PERCENT,
    val repeatCount: Int = AutoAnswerPreferences.DEFAULT_REPEAT_COUNT,
    val repeatIntervalSeconds: Int = AutoAnswerPreferences.DEFAULT_REPEAT_INTERVAL_SECONDS,
    val autoEnableSpeaker: Boolean = true,
    val hangupAfterAudio: Boolean = false,
    val useShizukuDirectInjection: Boolean = false
) {
    val hasValidAudioFile: Boolean
        get() = audioFilePath.isNotBlank() && File(audioFilePath).let { it.exists() && it.length() > 0L }

    fun isEnabledForSimSlot(slotNumber: Int?): Boolean {
        if (!enabled) return false
        return when (slotNumber) {
            1 -> sim1Enabled
            2 -> sim2Enabled
            else -> sim1Enabled || sim2Enabled
        }
    }
}

object AutoAnswerPreferences {
    private const val PREFS_NAME = "auto_answer_audio_prefs"
    private const val AUDIO_DIR_NAME = "auto_answer_audio"

    private const val KEY_ENABLED = "auto_answer_enabled"
    private const val KEY_SIM1_ENABLED = "auto_answer_sim1_enabled"
    private const val KEY_SIM2_ENABLED = "auto_answer_sim2_enabled"
    private const val KEY_DELAY_SECONDS = "auto_answer_delay_seconds"
    private const val KEY_AUDIO_FILE_PATH = "auto_answer_audio_path"
    private const val KEY_AUDIO_DISPLAY_NAME = "auto_answer_audio_name"
    private const val KEY_AUDIO_DURATION_MS = "auto_answer_audio_duration_ms"
    private const val KEY_PLAYBACK_SPEED = "auto_answer_playback_speed"
    private const val KEY_VOLUME_PERCENT = "auto_answer_volume_percent"
    private const val KEY_REPEAT_COUNT = "auto_answer_repeat_count"
    private const val KEY_REPEAT_INTERVAL_SECONDS = "auto_answer_repeat_interval_seconds"
    private const val KEY_AUTO_ENABLE_SPEAKER = "auto_answer_auto_speaker"
    private const val KEY_HANGUP_AFTER_AUDIO = "auto_answer_hangup_after"
    private const val KEY_USE_SHIZUKU_DIRECT = "auto_answer_use_shizuku_direct"

    const val MIN_DELAY_SECONDS = 0
    const val MAX_DELAY_SECONDS = 30
    const val DEFAULT_DELAY_SECONDS = 3
    val DELAY_PRESETS_SECONDS = listOf(0, 2, 3, 5, 8, 10)

    const val MIN_REPEAT_COUNT = 1
    const val MAX_REPEAT_COUNT = 99
    const val DEFAULT_REPEAT_COUNT = 1
    val REPEAT_COUNT_PRESETS = listOf(1, 2, 3, 5)

    const val MIN_REPEAT_INTERVAL_SECONDS = 0
    const val MAX_REPEAT_INTERVAL_SECONDS = 300
    const val DEFAULT_REPEAT_INTERVAL_SECONDS = 2
    val REPEAT_INTERVAL_PRESETS = listOf(0, 2, 5, 10)

    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.0f
    const val DEFAULT_SPEED = 1.0f
    val SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    const val MIN_VOLUME_PERCENT = 10
    const val MAX_VOLUME_PERCENT = 100
    const val DEFAULT_VOLUME_PERCENT = 100

    private const val MAX_IMPORT_BYTES = 25L * 1024L * 1024L // 25 MB safety cap

    @Volatile
    private var settingsFlow: MutableStateFlow<AutoAnswerSettings>? = null

    fun observeSettings(context: Context): StateFlow<AutoAnswerSettings> {
        val existing = settingsFlow
        if (existing != null) return existing.asStateFlow()

        return synchronized(this) {
            settingsFlow ?: MutableStateFlow(readSettings(context)).also { settingsFlow = it }
        }.asStateFlow()
    }

    fun getSettings(context: Context): AutoAnswerSettings {
        return observeSettings(context).value
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        updateSettings(context) { it.copy(enabled = enabled) }
    }

    fun setSim1Enabled(context: Context, enabled: Boolean) {
        updateSettings(context) { it.copy(sim1Enabled = enabled) }
    }

    fun setSim2Enabled(context: Context, enabled: Boolean) {
        updateSettings(context) { it.copy(sim2Enabled = enabled) }
    }

    fun setDelaySeconds(context: Context, seconds: Int) {
        val clamped = seconds.coerceIn(MIN_DELAY_SECONDS, MAX_DELAY_SECONDS)
        updateSettings(context) { it.copy(delaySeconds = clamped) }
    }

    fun setRepeatCount(context: Context, count: Int) {
        val clamped = count.coerceIn(MIN_REPEAT_COUNT, MAX_REPEAT_COUNT)
        updateSettings(context) { it.copy(repeatCount = clamped) }
    }

    fun setRepeatIntervalSeconds(context: Context, seconds: Int) {
        val clamped = seconds.coerceIn(MIN_REPEAT_INTERVAL_SECONDS, MAX_REPEAT_INTERVAL_SECONDS)
        updateSettings(context) { it.copy(repeatIntervalSeconds = clamped) }
    }

    fun setPlaybackSpeed(context: Context, speed: Float) {
        val rounded = ((speed * 20f).toInt() / 20f).coerceIn(MIN_SPEED, MAX_SPEED)
        updateSettings(context) { it.copy(playbackSpeed = rounded) }
    }

    fun setVolumePercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(MIN_VOLUME_PERCENT, MAX_VOLUME_PERCENT)
        updateSettings(context) { it.copy(volumePercent = clamped) }
    }

    fun setAutoEnableSpeaker(context: Context, enabled: Boolean) {
        updateSettings(context) { it.copy(autoEnableSpeaker = enabled) }
    }

    fun setHangupAfterAudio(context: Context, enabled: Boolean) {
        updateSettings(context) { it.copy(hangupAfterAudio = enabled) }
    }

    fun setUseShizukuDirectInjection(context: Context, enabled: Boolean) {
        updateSettings(context) { it.copy(useShizukuDirectInjection = enabled) }
    }

    fun getAudioDirectory(context: Context): File {
        return File(context.applicationContext.filesDir, AUDIO_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * Copies a user-selected audio document URI (via Storage Access Framework) into app-private
     * storage so background auto-answering works reliably even when the screen is locked or after reboot.
     */
    suspend fun importAudioFromUri(context: Context, uri: Uri): Result<AutoAnswerSettings> =
        withContext(Dispatchers.IO) {
            runCatching {
                val appContext = context.applicationContext
                val displayName = resolveDisplayName(appContext, uri) ?: "audio_tra_loi_tu_dong.mp3"
                val extension = displayName.substringAfterLast('.', "")
                    .lowercase()
                    .filter { it.isLetterOrDigit() }
                    .takeIf { it.isNotBlank() && it.length <= 5 }
                    ?: "mp3"

                val audioDir = getAudioDirectory(appContext)
                val targetFile = File(audioDir, "greeting_${System.currentTimeMillis()}.$extension")

                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var totalRead = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count <= 0) break
                            totalRead += count
                            if (totalRead > MAX_IMPORT_BYTES) {
                                runCatching { targetFile.delete() }
                                error("Tệp âm thanh vượt quá giới hạn 25MB.")
                            }
                            output.write(buffer, 0, count)
                        }
                        output.flush()
                    }
                } ?: error("Không thể đọc tệp âm thanh đã chọn.")

                if (!targetFile.exists() || targetFile.length() == 0L) {
                    runCatching { targetFile.delete() }
                    error("Tệp âm thanh rỗng hoặc không hợp lệ.")
                }

                val durationMs = probeAudioDurationMs(targetFile.absolutePath)
                if (durationMs <= 0L) {
                    runCatching { targetFile.delete() }
                    error("Định dạng tệp không phải âm thanh được hỗ trợ.")
                }

                deleteOtherAudioFiles(audioDir, keepFile = targetFile)

                updateSettings(appContext) { current ->
                    current.copy(
                        audioFilePath = targetFile.absolutePath,
                        audioDisplayName = displayName,
                        audioDurationMs = durationMs
                    )
                }
            }
        }

    fun saveRecordedGreeting(
        context: Context,
        recordedFile: File,
        displayName: String
    ): AutoAnswerSettings {
        val appContext = context.applicationContext
        val durationMs = probeAudioDurationMs(recordedFile.absolutePath)
        val audioDir = getAudioDirectory(appContext)
        deleteOtherAudioFiles(audioDir, keepFile = recordedFile)
        return updateSettings(appContext) { current ->
            current.copy(
                audioFilePath = recordedFile.absolutePath,
                audioDisplayName = displayName,
                audioDurationMs = durationMs
            )
        }
    }

    fun clearAudioFile(context: Context) {
        val appContext = context.applicationContext
        val currentPath = getSettings(appContext).audioFilePath
        if (currentPath.isNotBlank()) {
            runCatching { File(currentPath).delete() }
        }
        updateSettings(appContext) { current ->
            current.copy(
                audioFilePath = "",
                audioDisplayName = "",
                audioDurationMs = 0L
            )
        }
    }

    private fun deleteOtherAudioFiles(dir: File, keepFile: File) {
        dir.listFiles()?.forEach { file ->
            if (file.absolutePath != keepFile.absolutePath) {
                runCatching { file.delete() }
            }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotBlank() } else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun probeAudioDurationMs(filePath: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(filePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            raw?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun updateSettings(
        context: Context,
        transform: (AutoAnswerSettings) -> AutoAnswerSettings
    ): AutoAnswerSettings {
        val appContext = context.applicationContext
        val current = getSettings(appContext)
        val updated = transform(current)
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, updated.enabled)
            .putBoolean(KEY_SIM1_ENABLED, updated.sim1Enabled)
            .putBoolean(KEY_SIM2_ENABLED, updated.sim2Enabled)
            .putInt(KEY_DELAY_SECONDS, updated.delaySeconds)
            .putString(KEY_AUDIO_FILE_PATH, updated.audioFilePath)
            .putString(KEY_AUDIO_DISPLAY_NAME, updated.audioDisplayName)
            .putLong(KEY_AUDIO_DURATION_MS, updated.audioDurationMs)
            .putFloat(KEY_PLAYBACK_SPEED, updated.playbackSpeed)
            .putInt(KEY_VOLUME_PERCENT, updated.volumePercent)
            .putInt(KEY_REPEAT_COUNT, updated.repeatCount)
            .putInt(KEY_REPEAT_INTERVAL_SECONDS, updated.repeatIntervalSeconds)
            .putBoolean(KEY_AUTO_ENABLE_SPEAKER, updated.autoEnableSpeaker)
            .putBoolean(KEY_HANGUP_AFTER_AUDIO, updated.hangupAfterAudio)
            .putBoolean(KEY_USE_SHIZUKU_DIRECT, updated.useShizukuDirectInjection)
            .apply()

        val flow = settingsFlow
        if (flow != null) {
            flow.value = updated
        } else {
            synchronized(this) {
                val created = settingsFlow ?: MutableStateFlow(updated).also { settingsFlow = it }
                created.value = updated
            }
        }
        return updated
    }

    private fun readSettings(context: Context): AutoAnswerSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_AUDIO_FILE_PATH, "").orEmpty()
        val fileExists = path.isNotBlank() && File(path).let { it.exists() && it.length() > 0L }
        return AutoAnswerSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            sim1Enabled = prefs.getBoolean(KEY_SIM1_ENABLED, true),
            sim2Enabled = prefs.getBoolean(KEY_SIM2_ENABLED, true),
            delaySeconds = prefs.getInt(KEY_DELAY_SECONDS, DEFAULT_DELAY_SECONDS)
                .coerceIn(MIN_DELAY_SECONDS, MAX_DELAY_SECONDS),
            audioFilePath = if (fileExists) path else "",
            audioDisplayName = if (fileExists) prefs.getString(KEY_AUDIO_DISPLAY_NAME, "").orEmpty() else "",
            audioDurationMs = if (fileExists) prefs.getLong(KEY_AUDIO_DURATION_MS, 0L).coerceAtLeast(0L) else 0L,
            playbackSpeed = prefs.getFloat(KEY_PLAYBACK_SPEED, DEFAULT_SPEED)
                .coerceIn(MIN_SPEED, MAX_SPEED),
            volumePercent = prefs.getInt(KEY_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT)
                .coerceIn(MIN_VOLUME_PERCENT, MAX_VOLUME_PERCENT),
            repeatCount = prefs.getInt(KEY_REPEAT_COUNT, DEFAULT_REPEAT_COUNT)
                .coerceIn(MIN_REPEAT_COUNT, MAX_REPEAT_COUNT),
            repeatIntervalSeconds = prefs.getInt(KEY_REPEAT_INTERVAL_SECONDS, DEFAULT_REPEAT_INTERVAL_SECONDS)
                .coerceIn(MIN_REPEAT_INTERVAL_SECONDS, MAX_REPEAT_INTERVAL_SECONDS),
            autoEnableSpeaker = prefs.getBoolean(KEY_AUTO_ENABLE_SPEAKER, true),
            hangupAfterAudio = prefs.getBoolean(KEY_HANGUP_AFTER_AUDIO, false),
            useShizukuDirectInjection = prefs.getBoolean(KEY_USE_SHIZUKU_DIRECT, false)
        )
    }
}
