package com.example.telecom

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.PowerManager
import android.telecom.Call
import com.example.data.AutoAnswerPreferences
import com.example.data.AutoAnswerSettings
import com.example.telecom.shizuku.ShizukuAudioBridge
import com.example.telecom.shizuku.ShizukuAudioInjectorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

sealed class AutoAnswerStatus {
    data object Idle : AutoAnswerStatus()
    data class Countdown(val secondsRemaining: Int, val totalSeconds: Int) : AutoAnswerStatus()
    data object WaitingForCallActive : AutoAnswerStatus()
    data class PlayingGreeting(
        val audioName: String,
        val speed: Float,
        val volumePercent: Int,
        val progressFraction: Float,
        val viaShizuku: Boolean = true,
        val currentIteration: Int = 1,
        val totalIterations: Int = 1
    ) : AutoAnswerStatus()
    data class WaitingNextRepeat(
        val nextIteration: Int,
        val totalIterations: Int,
        val secondsRemaining: Int
    ) : AutoAnswerStatus()
    data class DirectInjectionFailed(val reason: String) : AutoAnswerStatus()
}

object AutoAnswerController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _status = MutableStateFlow<AutoAnswerStatus>(AutoAnswerStatus.Idle)
    val status: StateFlow<AutoAnswerStatus> = _status.asStateFlow()

    private val _isPreviewPlaying = MutableStateFlow(false)
    val isPreviewPlaying: StateFlow<Boolean> = _isPreviewPlaying.asStateFlow()

    private val _isRecordingGreeting = MutableStateFlow(false)
    val isRecordingGreeting: StateFlow<Boolean> = _isRecordingGreeting.asStateFlow()

    private val _recordingSeconds = MutableStateFlow(0)
    val recordingSeconds: StateFlow<Int> = _recordingSeconds.asStateFlow()

    private var countdownJob: Job? = null
    private var playbackJob: Job? = null
    private var recordingTimerJob: Job? = null

    private var targetRingingCall: Call? = null
    private var autoAnsweredCall: Call? = null
    private var previewPlayer: MediaPlayer? = null
    private var greetingRecorder: MediaRecorder? = null
    private var activeRecordingFile: File? = null

    private var playingViaShizuku: Boolean = false

    /**
     * Called when an incoming call begins ringing. Starts the configured countdown if auto-answer
     * is enabled and a valid audio greeting clip is configured.
     */
    fun onIncomingCallRinging(context: Context, call: Call) {
        val settings = AutoAnswerPreferences.getSettings(context)
        if (!settings.enabled || !settings.hasValidAudioFile) {
            return
        }
        val incomingSimSlot = SimManager.resolveSimInfoForHandle(
            context = context,
            handle = call.details?.accountHandle
        )?.slotNumber
        if (!settings.isEnabledForSimSlot(incomingSimSlot)) {
            return
        }
        if (targetRingingCall == call && (countdownJob?.isActive == true || autoAnsweredCall == call)) {
            return
        }

        cancelForCurrentCall(context)
        targetRingingCall = call
        val totalSec = settings.delaySeconds.coerceIn(
            AutoAnswerPreferences.MIN_DELAY_SECONDS,
            AutoAnswerPreferences.MAX_DELAY_SECONDS
        )

        // Instant answer ("Nghe luôn"): answer immediately without waiting
        if (totalSec == 0) {
            @Suppress("DEPRECATION")
            val stateNow = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
            if (stateNow == Call.STATE_RINGING) {
                autoAnsweredCall = call
                _status.value = AutoAnswerStatus.WaitingForCallActive
                CallManager.answerFromAutoAnswer()
            } else {
                _status.value = AutoAnswerStatus.Idle
            }
            return
        }

        countdownJob = scope.launch {
            for (remaining in totalSec downTo 1) {
                @Suppress("DEPRECATION")
                val state = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
                if (state != Call.STATE_RINGING) {
                    _status.value = AutoAnswerStatus.Idle
                    return@launch
                }
                _status.value = AutoAnswerStatus.Countdown(
                    secondsRemaining = remaining,
                    totalSeconds = totalSec
                )
                delay(1_000L)
            }

            @Suppress("DEPRECATION")
            val finalState = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
            val latestSettings = AutoAnswerPreferences.getSettings(context)
            if (finalState == Call.STATE_RINGING &&
                latestSettings.isEnabledForSimSlot(incomingSimSlot) &&
                latestSettings.hasValidAudioFile
            ) {
                autoAnsweredCall = call
                _status.value = AutoAnswerStatus.WaitingForCallActive
                CallManager.answerFromAutoAnswer()
            } else {
                _status.value = AutoAnswerStatus.Idle
            }
        }
    }

    /**
     * Called when a call becomes active. If this call was answered automatically by
     * [AutoAnswerController], plays the configured audio greeting at the chosen speed & volume.
     */
    fun onCallBecameActive(context: Context, call: Call) {
        if (autoAnsweredCall != call) {
            // User manually answered — cancel any pending countdown cleanly
            if (targetRingingCall == call) {
                cancelCountdownOnly()
            }
            return
        }
        autoAnsweredCall = null
        targetRingingCall = null
        countdownJob?.cancel()
        countdownJob = null

        val settings = AutoAnswerPreferences.getSettings(context)
        if (!settings.hasValidAudioFile) {
            _status.value = AutoAnswerStatus.Idle
            return
        }
        startInCallGreetingPlayback(context, call, settings)
    }

    /**
     * Allows the user to manually trigger the configured greeting audio during any active call.
     */
    fun playGreetingManuallyInCall(context: Context): Boolean {
        val settings = AutoAnswerPreferences.getSettings(context)
        if (!settings.hasValidAudioFile) return false
        val call = CallManager.getActiveCallOrNull() ?: return false
        startInCallGreetingPlayback(context, call, settings)
        return true
    }

    private fun startInCallGreetingPlayback(
        context: Context,
        call: Call,
        settings: AutoAnswerSettings
    ) {
        stopPreview()
        stopInCallPlayer(context)

        val appContext = context.applicationContext
        val audioFile = File(settings.audioFilePath)
        if (!audioFile.exists() || audioFile.length() == 0L) {
            _status.value = AutoAnswerStatus.Idle
            return
        }

        playbackJob = scope.launch {
            // Allow Android Telecom time to settle MODE_IN_CALL audio routing after answer
            delay(950L)

            @Suppress("DEPRECATION")
            val callState = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
            if (callState != Call.STATE_ACTIVE) {
                _status.value = AutoAnswerStatus.Idle
                return@launch
            }

            val speed = settings.playbackSpeed.coerceIn(
                AutoAnswerPreferences.MIN_SPEED,
                AutoAnswerPreferences.MAX_SPEED
            )
            val volPercent = settings.volumePercent.coerceIn(
                AutoAnswerPreferences.MIN_VOLUME_PERCENT,
                AutoAnswerPreferences.MAX_VOLUME_PERCENT
            )
            val normalizedVol = (volPercent / 100f).coerceIn(0.05f, 1.0f)
            val label = settings.audioDisplayName.ifBlank { "Đoạn âm thanh tự động" }

            val totalRepeats = settings.repeatCount.coerceIn(
                AutoAnswerPreferences.MIN_REPEAT_COUNT,
                AutoAnswerPreferences.MAX_REPEAT_COUNT
            )
            val repeatIntervalSec = settings.repeatIntervalSeconds.coerceIn(
                AutoAnswerPreferences.MIN_REPEAT_INTERVAL_SECONDS,
                AutoAnswerPreferences.MAX_REPEAT_INTERVAL_SECONDS
            )

            var allRepeatsFinishedNaturally = true

            for (iteration in 1..totalRepeats) {
                if (!isActive) {
                    allRepeatsFinishedNaturally = false
                    break
                }
                @Suppress("DEPRECATION")
                val activeCheck = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
                if (activeCheck != Call.STATE_ACTIVE) {
                    allRepeatsFinishedNaturally = false
                    break
                }

                val latestBeforePlay = AutoAnswerPreferences.getSettings(appContext)
                val playSpeed = latestBeforePlay.playbackSpeed.coerceIn(
                    AutoAnswerPreferences.MIN_SPEED,
                    AutoAnswerPreferences.MAX_SPEED
                )
                val playVolPercent = latestBeforePlay.volumePercent.coerceIn(
                    AutoAnswerPreferences.MIN_VOLUME_PERCENT,
                    AutoAnswerPreferences.MAX_VOLUME_PERCENT
                )
                val playNormVol = (playVolPercent / 100f).coerceIn(0.05f, 1.0f)

                // Direct Telephony TX injection ONLY — loudspeaker playback is completely disabled
                val shizukuResult = ShizukuAudioBridge.playDirectToTelephony(
                    context = appContext,
                    audioFilePath = audioFile.absolutePath,
                    speed = playSpeed,
                    volume = playNormVol
                )
                if (!shizukuResult.success) {
                    val reason = shizukuResult.errorDetail?.ifBlank { null }
                        ?: "Không mở được tuyến phát trực tiếp vào cuộc gọi (đã tắt hoàn toàn loa ngoài)"
                    _status.value = AutoAnswerStatus.DirectInjectionFailed(reason)
                    return@launch
                }

                playingViaShizuku = true
                _status.value = AutoAnswerStatus.PlayingGreeting(
                    audioName = label,
                    speed = playSpeed,
                    volumePercent = playVolPercent,
                    progressFraction = 0f,
                    viaShizuku = true,
                    currentIteration = iteration,
                    totalIterations = totalRepeats
                )

                delay(250L)
                var lastPositionMs = -1
                var stalledTicks = 0
                var shizukuEndedWithError = false

                while (isActive && playingViaShizuku) {
                    @Suppress("DEPRECATION")
                    val currentCallState = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
                    if (currentCallState != Call.STATE_ACTIVE) {
                        allRepeatsFinishedNaturally = false
                        break
                    }

                    val pbState = withContext(Dispatchers.IO) { ShizukuAudioBridge.getPlaybackState() }
                    if (pbState == ShizukuAudioInjectorService.STATE_COMPLETED ||
                        pbState == ShizukuAudioInjectorService.STATE_IDLE
                    ) {
                        break
                    }
                    if (pbState == ShizukuAudioInjectorService.STATE_ERROR) {
                        shizukuEndedWithError = true
                        break
                    }

                    val isActivelyPlaying = withContext(Dispatchers.IO) { ShizukuAudioBridge.isPlaying() }
                    if (!isActivelyPlaying) {
                        withContext(Dispatchers.IO) { ShizukuAudioBridge.resumeIfPaused() }
                    }

                    val (posMs, durMs) = withContext(Dispatchers.IO) {
                        ShizukuAudioBridge.getPlaybackPositionAndDuration()
                    }
                    if (posMs == lastPositionMs && !isActivelyPlaying) {
                        stalledTicks++
                        if (stalledTicks >= 22) {
                            shizukuEndedWithError = durMs <= 0 || posMs < durMs - 400
                            break
                        }
                    } else {
                        stalledTicks = 0
                        lastPositionMs = posMs
                    }

                    val progress = if (durMs > 0) {
                        (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val latest = AutoAnswerPreferences.getSettings(appContext)
                    _status.value = AutoAnswerStatus.PlayingGreeting(
                        audioName = label,
                        speed = latest.playbackSpeed,
                        volumePercent = latest.volumePercent,
                        progressFraction = progress,
                        viaShizuku = true,
                        currentIteration = iteration,
                        totalIterations = totalRepeats
                    )
                    delay(160L)
                }

                val iterationFinished = playingViaShizuku && !shizukuEndedWithError
                stopInCallPlayer(appContext)
                if (shizukuEndedWithError) {
                    val diag = withContext(Dispatchers.IO) { ShizukuAudioBridge.getLastRouteInfo() }
                    _status.value = AutoAnswerStatus.DirectInjectionFailed(
                        diag.ifBlank { "Luồng phát trực tiếp vào cuộc gọi bị gián đoạn" }
                    )
                    return@launch
                }
                if (!iterationFinished || !allRepeatsFinishedNaturally) {
                    allRepeatsFinishedNaturally = false
                    break
                }

                // Wait the configured repeat interval before the next iteration
                if (iteration < totalRepeats) {
                    if (repeatIntervalSec > 0) {
                        for (secLeft in repeatIntervalSec downTo 1) {
                            @Suppress("DEPRECATION")
                            val stillActive = runCatching { call.state }.getOrDefault(Call.STATE_DISCONNECTED)
                            if (!isActive || stillActive != Call.STATE_ACTIVE) {
                                allRepeatsFinishedNaturally = false
                                break
                            }
                            _status.value = AutoAnswerStatus.WaitingNextRepeat(
                                nextIteration = iteration + 1,
                                totalIterations = totalRepeats,
                                secondsRemaining = secLeft
                            )
                            delay(1_000L)
                        }
                    } else {
                        delay(150L)
                    }
                    if (!allRepeatsFinishedNaturally) break
                }
            }

            _status.value = AutoAnswerStatus.Idle
            if (allRepeatsFinishedNaturally && settings.hangupAfterAudio) {
                delay(500L)
                CallManager.hangup()
            }
        }
    }

    fun cancelCountdownOnly() {
        countdownJob?.cancel()
        countdownJob = null
        targetRingingCall = null
        autoAnsweredCall = null
        if (_status.value is AutoAnswerStatus.Countdown ||
            _status.value is AutoAnswerStatus.WaitingForCallActive
        ) {
            _status.value = AutoAnswerStatus.Idle
        }
    }

    fun cancelForCurrentCall(context: Context?) {
        countdownJob?.cancel()
        countdownJob = null
        playbackJob?.cancel()
        playbackJob = null
        targetRingingCall = null
        autoAnsweredCall = null
        stopInCallPlayer(context)
        _status.value = AutoAnswerStatus.Idle
    }

    fun dismissDirectInjectionError() {
        if (_status.value is AutoAnswerStatus.DirectInjectionFailed) {
            _status.value = AutoAnswerStatus.Idle
        }
    }

    /**
     * Dynamically adjusts playback speed on any active preview or in-call greeting player.
     */
    fun applyLiveSpeed(speed: Float) {
        val clamped = speed.coerceIn(AutoAnswerPreferences.MIN_SPEED, AutoAnswerPreferences.MAX_SPEED)
        applySpeedToPlayer(previewPlayer, clamped)
        if (playingViaShizuku) {
            ShizukuAudioBridge.updateLiveSpeed(clamped)
        }
    }

    /**
     * Dynamically adjusts volume on any active preview or in-call greeting player.
     */
    fun applyLiveVolume(volumePercent: Int) {
        val clamped = volumePercent.coerceIn(
            AutoAnswerPreferences.MIN_VOLUME_PERCENT,
            AutoAnswerPreferences.MAX_VOLUME_PERCENT
        )
        val vol = (clamped / 100f).coerceIn(0.05f, 1.0f)
        runCatching { previewPlayer?.setVolume(vol, vol) }
        if (playingViaShizuku) {
            ShizukuAudioBridge.updateLiveVolume(vol)
        }
    }

    fun togglePreview(context: Context) {
        if (_isPreviewPlaying.value) {
            stopPreview()
            return
        }
        val settings = AutoAnswerPreferences.getSettings(context)
        if (!settings.hasValidAudioFile) return

        stopPreview()
        val speed = settings.playbackSpeed.coerceIn(
            AutoAnswerPreferences.MIN_SPEED,
            AutoAnswerPreferences.MAX_SPEED
        )
        val vol = (settings.volumePercent / 100f).coerceIn(0.05f, 1.0f)
        val player = createConfiguredPlayer(
            context = context.applicationContext,
            filePath = settings.audioFilePath,
            speed = speed,
            volume = vol,
            forInCall = false
        ) ?: return

        previewPlayer = player
        player.setOnCompletionListener {
            scope.launch { stopPreview() }
        }
        player.setOnErrorListener { _, _, _ ->
            scope.launch { stopPreview() }
            true
        }
        runCatching {
            player.start()
            if (abs(speed - 1.0f) > 0.01f) {
                applySpeedToPlayer(player, speed)
            }
            _isPreviewPlaying.value = true
        }.onFailure {
            stopPreview()
        }
    }

    fun stopPreview() {
        val player = previewPlayer
        previewPlayer = null
        _isPreviewPlaying.value = false
        if (player != null) {
            runCatching { if (player.isPlaying) player.stop() }
            runCatching { player.release() }
        }
    }

    /**
     * Starts recording a new custom greeting clip directly in app-private storage.
     * Caller must verify [android.Manifest.permission.RECORD_AUDIO] before calling.
     */
    fun startRecordingGreeting(context: Context): Boolean {
        if (_isRecordingGreeting.value) return true
        stopPreview()

        val appContext = context.applicationContext
        val dir = AutoAnswerPreferences.getAudioDirectory(appContext)
        val outFile = File(dir, "greeting_rec_${System.currentTimeMillis()}.m4a")

        val recorder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        } catch (_: Exception) {
            return false
        }

        return try {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(128_000)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            greetingRecorder = recorder
            activeRecordingFile = outFile
            _isRecordingGreeting.value = true
            _recordingSeconds.value = 0

            recordingTimerJob?.cancel()
            recordingTimerJob = scope.launch {
                val startedAt = System.currentTimeMillis()
                while (isActive && _isRecordingGreeting.value) {
                    val elapsed = ((System.currentTimeMillis() - startedAt) / 1_000L).toInt()
                    _recordingSeconds.value = elapsed
                    // Safety cap at 2 minutes so greeting clips remain concise
                    if (elapsed >= 120) {
                        stopRecordingGreeting(appContext, saveResult = true)
                        break
                    }
                    delay(250L)
                }
            }
            true
        } catch (_: Exception) {
            runCatching { recorder.release() }
            runCatching { outFile.delete() }
            greetingRecorder = null
            activeRecordingFile = null
            _isRecordingGreeting.value = false
            _recordingSeconds.value = 0
            false
        }
    }

    fun stopRecordingGreeting(context: Context, saveResult: Boolean = true): AutoAnswerSettings? {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        val recorder = greetingRecorder
        val recordedFile = activeRecordingFile
        greetingRecorder = null
        activeRecordingFile = null
        _isRecordingGreeting.value = false
        _recordingSeconds.value = 0

        if (recorder != null) {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        if (!saveResult || recordedFile == null || !recordedFile.exists() || recordedFile.length() == 0L) {
            recordedFile?.let { runCatching { it.delete() } }
            return null
        }

        val stamp = SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()).format(Date())
        val displayName = "Lời chào ghi âm $stamp.m4a"
        return AutoAnswerPreferences.saveRecordedGreeting(context, recordedFile, displayName)
    }

    private fun stopInCallPlayer(@Suppress("UNUSED_PARAMETER") context: Context?) {
        if (playingViaShizuku) {
            playingViaShizuku = false
            ShizukuAudioBridge.stopPlayback()
        }
    }

    private fun createConfiguredPlayer(
        context: Context,
        filePath: String,
        speed: Float,
        volume: Float,
        @Suppress("UNUSED_PARAMETER") forInCall: Boolean
    ): MediaPlayer? {
        return try {
            MediaPlayer().apply {
                setWakeMode(context.applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(filePath)
                prepare()
                setVolume(volume, volume)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun applySpeedToPlayer(player: MediaPlayer?, speed: Float) {
        if (player == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = player.playbackParams
                params.speed = speed.coerceIn(AutoAnswerPreferences.MIN_SPEED, AutoAnswerPreferences.MAX_SPEED)
                player.playbackParams = params
            }
        }
    }
}
