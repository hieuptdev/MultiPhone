package com.example.telecom

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CallRecordingFile(
    val file: File,
    val phoneNumber: String,
    val timestampMs: Long,
    val sizeBytes: Long
)

object CallRecorder {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _startedAtMs = MutableStateFlow<Long?>(null)
    val startedAtMs: StateFlow<Long?> = _startedAtMs.asStateFlow()

    fun getRecordingsDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        val dir = File(base, "CallRecordings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun startRecording(context: Context, phoneNumber: String): Boolean {
        if (_isRecording.value) return true
        val safeNumber = phoneNumber.filter { it.isDigit() || it == '+' }.ifBlank { "unknown" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val outFile = File(getRecordingsDir(context), "CALL_${safeNumber}_${stamp}.m4a")

        val sourcesToTry = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )

        for (source in sourcesToTry) {
            val started = runCatching {
                val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(context)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }
                mr.setAudioSource(source)
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioEncodingBitRate(96000)
                mr.setAudioSamplingRate(44100)
                mr.setOutputFile(outFile.absolutePath)
                mr.prepare()
                mr.start()
                recorder = mr
                currentFile = outFile
                _isRecording.value = true
                _startedAtMs.value = System.currentTimeMillis()
                true
            }.getOrDefault(false)

            if (started) return true
            releaseRecorderQuietly()
            if (outFile.exists()) outFile.delete()
        }
        return false
    }

    fun stopRecording(): File? {
        val savedFile = currentFile
        if (_isRecording.value) {
            runCatching { recorder?.stop() }
        }
        releaseRecorderQuietly()
        _isRecording.value = false
        _startedAtMs.value = null
        currentFile = null
        return savedFile?.takeIf { it.exists() && it.length() > 0 }
    }

    private fun releaseRecorderQuietly() {
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
    }

    fun listRecordings(context: Context): List<CallRecordingFile> {
        val dir = getRecordingsDir(context)
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("m4a", ignoreCase = true) && it.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                val parts = file.nameWithoutExtension.split("_")
                val number = parts.getOrNull(1)?.takeIf { it != "unknown" } ?: "Không rõ số"
                CallRecordingFile(
                    file = file,
                    phoneNumber = number,
                    timestampMs = file.lastModified(),
                    sizeBytes = file.length()
                )
            }
            .orEmpty()
    }

    fun deleteRecording(file: File): Boolean {
        return runCatching { file.delete() }.getOrDefault(false)
    }
}
