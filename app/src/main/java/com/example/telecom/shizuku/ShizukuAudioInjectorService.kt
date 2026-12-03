package com.example.telecom.shizuku

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService running directly under UID 2000 (com.android.shell) or UID 0 (root).
 *
 * Unlike MediaPlayer (which delegates playback to UID 1013 mediaserver and cannot reliably bind to
 * incall_music / AUDIO_DEVICE_OUT_TELEPHONY_TX), this service decodes the user's audio file with
 * MediaExtractor + MediaCodec into raw 16-bit PCM and streams it directly via an AudioTrack opened
 * inside the privileged UID 2000 process with setPreferredDevice(TYPE_TELEPHONY) BEFORE play().
 *
 * It explicitly verifies audioTrack.routedDevice?.type == TYPE_TELEPHONY so that on devices whose
 * vendor Audio HAL blocks software Telephony TX routing, the app immediately detects it and falls
 * back to loudspeaker mode instead of sending silence to the remote caller.
 */
@Keep
class ShizukuAudioInjectorService : IShizukuAudioInjector.Stub {

    companion object {
        // Hidden @SystemApi constant android.media.AudioAttributes.USAGE_CALL_ASSISTANT = 17
        private const val USAGE_CALL_ASSISTANT = 17

        const val STATE_IDLE = 0
        const val STATE_PLAYING = 1
        const val STATE_COMPLETED = 2
        const val STATE_ERROR = 3
    }

    private val serviceContext: Context?
    private val privilegedContext: Context?
    private val playerLock = Any()

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var playbackThread: Thread? = null

    private val stopRequested = AtomicBoolean(false)

    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var playbackState: Int = STATE_IDLE

    @Volatile
    private var cachedDurationMs: Int = 0

    @Volatile
    private var currentPositionMs: Int = 0

    @Volatile
    private var activeSpeed: Float = 1.0f

    @Volatile
    private var activeVolume: Float = 1.0f

    @Volatile
    private var lastRouteInfo: String = ""

    @Volatile
    private var cachedWinningProfile: WinningRouteProfile? = null

    @Keep
    constructor() : super() {
        val base = resolveSystemContextFallback()
        serviceContext = base
        privilegedContext = resolvePrivilegedContext(base)
    }

    @Keep
    constructor(context: Context?) : super() {
        val base = context ?: resolveSystemContextFallback()
        serviceContext = base
        privilegedContext = resolvePrivilegedContext(base)
    }

    override fun destroy() {
        stopPlayback()
        exitProcess(0)
    }

    override fun getProcessUid(): Int = Process.myUid()

    override fun hasTelephonyOutputDevice(): Boolean {
        return findTelephonyOutputDevices().isNotEmpty()
    }

    override fun getLastRouteInfo(): String = lastRouteInfo

    override fun playToTelephony(
        audioFd: ParcelFileDescriptor?,
        speed: Float,
        volume: Float
    ): String {
        if (audioFd == null) {
            lastRouteInfo = "NULL_FD"
            return "ERR:NULL_FD"
        }

        stopPlayback()

        val clampedSpeed = speed.coerceIn(0.5f, 2.0f)
        val clampedVol = volume.coerceIn(0.05f, 1.0f)
        val telephonyDevices = findTelephonyOutputDevices()
        if (telephonyDevices.isEmpty()) {
            runCatching { audioFd.close() }
            lastRouteInfo = "${deviceModelTag()}: Không tìm thấy cổng xuất TYPE_TELEPHONY trong Audio HAL"
            return "ERR:NO_TELEPHONY_DEVICE"
        }

        // Duplicate Binder FD so our streaming thread owns it until completion
        val heldFd = try {
            val duped = ParcelFileDescriptor.dup(audioFd.fileDescriptor)
            runCatching { audioFd.close() }
            duped
        } catch (t: Throwable) {
            runCatching { audioFd.close() }
            lastRouteInfo = "FD_DUP:${t.message.orEmpty().take(50)}"
            return "ERR:FD_DUP"
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(heldFd.fileDescriptor)
        } catch (t: Throwable) {
            runCatching { extractor.release() }
            runCatching { heldFd.close() }
            lastRouteInfo = "EXTRACTOR:${t.message.orEmpty().take(50)}"
            return "ERR:EXTRACTOR"
        }

        var audioTrackIndex = -1
        var inputFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) {
                audioTrackIndex = i
                inputFormat = fmt
                break
            }
        }

        if (audioTrackIndex < 0 || inputFormat == null) {
            runCatching { extractor.release() }
            runCatching { heldFd.close() }
            lastRouteInfo = "NO_AUDIO_TRACK"
            return "ERR:NO_AUDIO_TRACK"
        }

        extractor.selectTrack(audioTrackIndex)
        val mime = inputFormat.getString(MediaFormat.KEY_MIME).orEmpty()
        val sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 48_000)
        } else {
            16_000
        }
        val channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
        } else {
            1
        }
        val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
            inputFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
        } else {
            0L
        }

        // Open a real PCM AudioTrack directly routed to TYPE_TELEPHONY using device-adaptive probing
        val openResult = openVerifiedTelephonyAudioTrack(
            telephonyDevices = telephonyDevices,
            sourceSampleRate = sampleRate,
            sourceChannelCount = channelCount,
            speed = clampedSpeed,
            volume = clampedVol
        )

        if (openResult.track == null) {
            runCatching { extractor.release() }
            runCatching { heldFd.close() }
            lastRouteInfo = openResult.diagnostic
            return "ERR:${openResult.diagnostic}"
        }

        val track = openResult.track
        val codec = try {
            MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }
        } catch (t: Throwable) {
            runCatching { track.stop() }
            runCatching { track.release() }
            runCatching { extractor.release() }
            runCatching { heldFd.close() }
            lastRouteInfo = "CODEC:${t.message.orEmpty().take(50)}"
            return "ERR:CODEC"
        }

        stopRequested.set(false)
        synchronized(playerLock) {
            activeTrack = track
            activeSpeed = clampedSpeed
            activeVolume = clampedVol
            cachedDurationMs = (durationUs / 1_000L).toInt().coerceAtLeast(0)
            currentPositionMs = 0
            playbackState = STATE_PLAYING
            lastRouteInfo = openResult.routeLabel
            acquireWakeLockLocked()
        }

        val worker = Thread({
            streamDecodedPcmToTrack(
                extractor = extractor,
                codec = codec,
                track = track,
                heldFd = heldFd,
                initialSourceRate = sampleRate,
                initialSourceChannels = channelCount,
                targetSampleRate = openResult.sampleRate,
                targetChannelCount = openResult.channelCount
            )
        }, "ShizukuTelephonyTxThread").apply {
            priority = Thread.MAX_PRIORITY
        }

        synchronized(playerLock) {
            playbackThread = worker
        }
        worker.start()

        return "OK:${openResult.routeLabel}"
    }

    private data class ContextCandidate(
        val id: String,
        val context: Context?,
        val applySetContext: Boolean
    )

    private data class WinningRouteProfile(
        val contextId: String,
        val attrName: String,
        val sampleRate: Int,
        val channelCount: Int,
        val deviceId: Int
    )

    private data class TrackOpenResult(
        val track: AudioTrack?,
        val routeLabel: String,
        val diagnostic: String,
        val sampleRate: Int = 16_000,
        val channelCount: Int = 1
    )

    private data class ProbeOutcome(
        val track: AudioTrack?,
        val buildFailed: Boolean,
        val routedLabel: String?,
        val failureReason: String
    )

    private fun openVerifiedTelephonyAudioTrack(
        telephonyDevices: List<AudioDeviceInfo>,
        sourceSampleRate: Int,
        sourceChannelCount: Int,
        speed: Float,
        volume: Float
    ): TrackOpenResult {
        val isMtk = isMediaTekDevice()
        val contextCandidates = buildAdaptiveContextCandidates()
        val primaryDevice = telephonyDevices.first()

        // Enable vendor incall_music hints across available AudioManagers (QCOM/Tensor/MTK)
        val audioManagers = listOfNotNull(
            privilegedContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager,
            serviceContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ).distinct()
        var audioMode = -1
        for (am in audioManagers) {
            if (audioMode < 0) {
                audioMode = runCatching { am.mode }.getOrDefault(-1)
            }
            runCatching { am.setParameters("incall_music_enabled=true") }
            if (isMtk) {
                runCatching { am.setParameters("SET_INCALL_MUSIC_ENABLED=1") }
            }
        }

        val advertisedRates = runCatching { primaryDevice.sampleRates.toList() }.getOrDefault(emptyList())
        val advertisedChannels = runCatching { primaryDevice.channelCounts.toList() }.getOrDefault(emptyList())

        val candidateRates = LinkedHashSet<Int>().apply {
            val preferredOrder = if (isMtk) {
                listOf(48_000, 16_000, 8_000, 44_100)
            } else {
                listOf(16_000, 48_000, 8_000)
            }
            preferredOrder.forEach { r ->
                if (advertisedRates.isEmpty() || r in advertisedRates) add(r)
            }
            advertisedRates.filter { it in 8_000..48_000 }.forEach { add(it) }
            preferredOrder.forEach { add(it) }
            add(sourceSampleRate.coerceIn(8_000, 48_000))
        }.take(4)

        // Include BOTH mono (1ch) and stereo (2ch) so devices whose incall_music HAL requires
        // stereo (common on MediaTek/TCL) work even when the input clip is mono, and vice versa.
        val candidateChannelCounts = LinkedHashSet<Int>().apply {
            if (isMtk) {
                if (advertisedChannels.isEmpty() || 2 in advertisedChannels) add(2)
                if (advertisedChannels.isEmpty() || 1 in advertisedChannels) add(1)
            } else {
                if (advertisedChannels.isEmpty() || 1 in advertisedChannels) add(1)
                if (advertisedChannels.isEmpty() || 2 in advertisedChannels) add(2)
            }
            if (sourceChannelCount in 1..2) add(sourceChannelCount)
            add(1)
            add(2)
        }.toList()

        val callAssistAttrs = buildCallAssistantAttributes()
        @Suppress("DEPRECATION")
        val legacyMusicAttrs = runCatching {
            AudioAttributes.Builder()
                .setLegacyStreamType(AudioManager.STREAM_MUSIC)
                .build()
        }.getOrNull()
        @Suppress("DEPRECATION")
        val legacyVoiceAttrs = runCatching {
            AudioAttributes.Builder()
                .setLegacyStreamType(AudioManager.STREAM_VOICE_CALL)
                .build()
        }.getOrNull()

        val baseAttrs = linkedMapOf<String, AudioAttributes?>(
            "CALL_ASSISTANT" to callAssistAttrs,
            "VOICE_COMM" to AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            "MEDIA_INCALL" to AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            "LEGACY_MUSIC" to legacyMusicAttrs,
            "VOICE_SIGNALLING" to AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            "LEGACY_VOICE" to legacyVoiceAttrs
        )

        // Reorder attributes slightly for MediaTek vs Pixel/Qualcomm
        val attrOrder = if (isMtk) {
            listOf("CALL_ASSISTANT", "MEDIA_INCALL", "VOICE_COMM", "LEGACY_MUSIC", "VOICE_SIGNALLING", "LEGACY_VOICE")
        } else {
            listOf("CALL_ASSISTANT", "VOICE_COMM", "MEDIA_INCALL", "VOICE_SIGNALLING", "LEGACY_MUSIC")
        }
        val attrCandidates = attrOrder.mapNotNull { key ->
            val a = baseAttrs[key]
            if (a != null) key to a else null
        }

        // Fast path: reuse the previously winning device profile immediately if available
        cachedWinningProfile?.let { cached ->
            val ctxCand = contextCandidates.firstOrNull { it.id == cached.contextId }
            val attrs = baseAttrs[cached.attrName]
            val targetDev = telephonyDevices.firstOrNull { it.id == cached.deviceId } ?: primaryDevice
            if (ctxCand != null && attrs != null) {
                val probe = tryOpenSingleTrack(
                    ctxCandidate = ctxCand,
                    attrName = cached.attrName,
                    attrs = attrs,
                    telephonyDevice = targetDev,
                    targetRate = cached.sampleRate,
                    targetCh = cached.channelCount,
                    speed = speed,
                    volume = volume,
                    settleMs = if (isMtk) 95L else 70L
                )
                if (probe.track != null) {
                    return TrackOpenResult(
                        track = probe.track,
                        routeLabel = "TELEPHONY_TX_${ctxCand.id}_${cached.attrName}_${cached.sampleRate}Hz_${cached.channelCount}ch",
                        diagnostic = "OK",
                        sampleRate = cached.sampleRate,
                        channelCount = cached.channelCount
                    )
                }
            }
        }

        val settleMs = if (isMtk) 95L else 70L
        val contextSummaries = mutableListOf<String>()
        var lastRoutedName: String? = null
        var firstSuccessCtxSummary = ""

        for (ctxCand in contextCandidates) {
            var contextBuildFailures = 0
            var contextBuildSuccesses = 0
            var contextNote = ""

            for (device in telephonyDevices) {
                for (targetCh in candidateChannelCounts) {
                    for (targetRate in candidateRates) {
                        for ((attrName, attrs) in attrCandidates) {
                            val probe = tryOpenSingleTrack(
                                ctxCandidate = ctxCand,
                                attrName = attrName,
                                attrs = attrs,
                                telephonyDevice = device,
                                targetRate = targetRate,
                                targetCh = targetCh,
                                speed = speed,
                                volume = volume,
                                settleMs = settleMs
                            )

                            if (probe.track != null) {
                                cachedWinningProfile = WinningRouteProfile(
                                    contextId = ctxCand.id,
                                    attrName = attrName,
                                    sampleRate = targetRate,
                                    channelCount = targetCh,
                                    deviceId = device.id
                                )
                                return TrackOpenResult(
                                    track = probe.track,
                                    routeLabel = "TELEPHONY_TX_${ctxCand.id}_${attrName}_${targetRate}Hz_${targetCh}ch",
                                    diagnostic = "OK",
                                    sampleRate = targetRate,
                                    channelCount = targetCh
                                )
                            }

                            if (probe.routedLabel != null) {
                                lastRoutedName = probe.routedLabel
                                contextBuildSuccesses++
                                if (firstSuccessCtxSummary.isEmpty()) {
                                    firstSuccessCtxSummary = "${ctxCand.id}/$attrName->${probe.routedLabel}"
                                }
                            }
                            if (contextNote.isEmpty() || probe.routedLabel != null) {
                                contextNote = probe.failureReason
                            }

                            if (probe.buildFailed) {
                                contextBuildFailures++
                                // Fast-fail: if 2 distinct attribute types fail at build() for this
                                // Context strategy (e.g. AppOps/AttributionSource rejected on this ROM),
                                // skip straight to the next Context strategy instead of looping further.
                                if (contextBuildSuccesses == 0 && contextBuildFailures >= 2) {
                                    break
                                }
                            }
                        }
                        if (contextBuildSuccesses == 0 && contextBuildFailures >= 2) break
                    }
                    if (contextBuildSuccesses == 0 && contextBuildFailures >= 2) break
                }
                if (contextBuildSuccesses == 0 && contextBuildFailures >= 2) break
            }

            if (contextNote.isNotBlank()) {
                contextSummaries.add("${ctxCand.id}:$contextNote")
            }
        }

        val summary = when {
            firstSuccessCtxSummary.isNotBlank() ->
                "hệ thống ép ra $lastRoutedName ($firstSuccessCtxSummary)"
            contextSummaries.isNotEmpty() ->
                contextSummaries.take(3).joinToString(" | ")
            else ->
                "không khởi tạo được AudioTrack"
        }
        return TrackOpenResult(
            track = null,
            routeLabel = "",
            diagnostic = "${deviceModelTag()} HAL từ chối Telephony TX ($summary; mode=$audioMode; mtk=$isMtk; callAssist=${callAssistAttrs != null})"
        )
    }

    private fun tryOpenSingleTrack(
        ctxCandidate: ContextCandidate,
        attrName: String,
        attrs: AudioAttributes,
        telephonyDevice: AudioDeviceInfo,
        targetRate: Int,
        targetCh: Int,
        speed: Float,
        volume: Float,
        settleMs: Long
    ): ProbeOutcome {
        val channelMask = if (targetCh >= 2) {
            AudioFormat.CHANNEL_OUT_STEREO
        } else {
            AudioFormat.CHANNEL_OUT_MONO
        }
        val minBuf = AudioTrack.getMinBufferSize(
            targetRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            return ProbeOutcome(null, false, null, "minBuf=$minBuf@${targetRate}Hz")
        }
        val bufferSize = (minBuf * 2).coerceAtLeast(4096)

        val buildResult = runCatching {
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(targetRate)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ctxCandidate.applySetContext &&
                ctxCandidate.context != null
            ) {
                builder.setContext(ctxCandidate.context)
            }
            builder.build()
        }

        val candidateTrack = buildResult.getOrNull()
        if (candidateTrack == null) {
            val err = buildResult.exceptionOrNull()
            return ProbeOutcome(
                track = null,
                buildFailed = true,
                routedLabel = null,
                failureReason = "build($attrName):${err?.javaClass?.simpleName}"
            )
        }

        if (candidateTrack.state != AudioTrack.STATE_INITIALIZED) {
            val st = candidateTrack.state
            runCatching { candidateTrack.release() }
            return ProbeOutcome(null, true, null, "init($attrName)=$st")
        }

        val prefResult = runCatching { candidateTrack.setPreferredDevice(telephonyDevice) }
        val preferredAccepted = prefResult.getOrDefault(false)
        if (!preferredAccepted && attrName != "CALL_ASSISTANT") {
            runCatching { candidateTrack.release() }
            return ProbeOutcome(null, false, null, "pref($attrName)=false")
        }

        runCatching { candidateTrack.setVolume(volume) }
        val playResult = runCatching {
            candidateTrack.play()
            val probeFrames = (targetRate / 25) * targetCh
            val probeBuf = ShortArray(probeFrames.coerceAtLeast(320))
            candidateTrack.write(probeBuf, 0, probeBuf.size)
            true
        }
        if (!playResult.getOrDefault(false)) {
            val err = playResult.exceptionOrNull()
            runCatching { candidateTrack.release() }
            return ProbeOutcome(null, false, null, "play($attrName):${err?.javaClass?.simpleName}")
        }

        runCatching { Thread.sleep(settleMs) }
        val actualRouted = runCatching { candidateTrack.routedDevice }.getOrNull()
        val routedLabel = deviceTypeLabel(actualRouted?.type)

        if (actualRouted?.type == AudioDeviceInfo.TYPE_TELEPHONY) {
            if (abs(speed - 1.0f) > 0.01f) {
                applyTrackSpeed(candidateTrack, speed)
            }
            return ProbeOutcome(candidateTrack, false, routedLabel, "OK")
        }

        runCatching { candidateTrack.stop() }
        runCatching { candidateTrack.release() }
        return ProbeOutcome(null, false, routedLabel, "routed($attrName)=$routedLabel")
    }


    private fun streamDecodedPcmToTrack(
        extractor: MediaExtractor,
        codec: MediaCodec,
        track: AudioTrack,
        heldFd: ParcelFileDescriptor,
        initialSourceRate: Int,
        initialSourceChannels: Int,
        targetSampleRate: Int,
        targetChannelCount: Int
    ) {
        val bufferInfo = MediaCodec.BufferInfo()
        var inputEos = false
        var outputEos = false
        var endedWithError = false
        var sourceRate = initialSourceRate
        var sourceChannels = initialSourceChannels

        try {
            while (!stopRequested.get() && !outputEos) {
                if (!inputEos) {
                    val inIndex = codec.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex)
                        if (inBuffer != null) {
                            val sampleSize = extractor.readSampleData(inBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputEos = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIndex, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            val newRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (newRate in 8_000..96_000) {
                                sourceRate = newRate
                            }
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            sourceChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0 && !stopRequested.get()) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val pcmBytes = ByteArray(bufferInfo.size)
                            outBuffer.get(pcmBytes)

                            // Convert little-endian PCM16 bytes to shorts
                            val sampleCount = pcmBytes.size / 2
                            val rawShorts = ShortArray(sampleCount)
                            java.nio.ByteBuffer.wrap(pcmBytes)
                                .order(ByteOrder.LITTLE_ENDIAN)
                                .asShortBuffer()
                                .get(rawShorts)

                            // Convert channel layout & resample to match the Telephony TX AudioTrack profile
                            val outputShorts = convertPcm16ToTarget(
                                input = rawShorts,
                                srcRate = sourceRate,
                                srcChannels = sourceChannels,
                                dstRate = targetSampleRate,
                                dstChannels = targetChannelCount
                            )

                            var offset = 0
                            while (offset < outputShorts.size && !stopRequested.get()) {
                                val written = track.write(
                                    outputShorts,
                                    offset,
                                    outputShorts.size - offset,
                                    AudioTrack.WRITE_BLOCKING
                                )
                                if (written <= 0) {
                                    endedWithError = true
                                    break
                                }
                                offset += written
                            }

                            if (bufferInfo.presentationTimeUs > 0L) {
                                val posMs = (bufferInfo.presentationTimeUs / 1_000L).toInt()
                                currentPositionMs = posMs
                                if (posMs > cachedDurationMs) {
                                    cachedDurationMs = posMs
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                        if (endedWithError) break
                    }
                }
            }

            // Let the tail audio drain cleanly before stopping
            if (!stopRequested.get() && !endedWithError) {
                runCatching { Thread.sleep(180L) }
            }
        } catch (_: Throwable) {
            endedWithError = !stopRequested.get()
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
            runCatching { heldFd.close() }
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
            }
            runCatching { track.release() }

            synchronized(playerLock) {
                if (activeTrack === track) {
                    activeTrack = null
                }
                if (playbackThread === Thread.currentThread()) {
                    playbackThread = null
                }
                playbackState = when {
                    stopRequested.get() -> STATE_IDLE
                    endedWithError -> STATE_ERROR
                    else -> STATE_COMPLETED
                }
                releaseWakeLockLocked()
            }
        }
    }

    override fun setLiveSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        synchronized(playerLock) {
            activeSpeed = clamped
            applyTrackSpeed(activeTrack, clamped)
        }
    }

    override fun setLiveVolume(volume: Float) {
        val clamped = volume.coerceIn(0.05f, 1.0f)
        synchronized(playerLock) {
            activeVolume = clamped
            runCatching { activeTrack?.setVolume(clamped) }
        }
    }

    override fun stopPlayback() {
        stopRequested.set(true)
        val trackToStop: AudioTrack?
        val threadToInterrupt: Thread?
        synchronized(playerLock) {
            trackToStop = activeTrack
            threadToInterrupt = playbackThread
            activeTrack = null
            playbackThread = null
            playbackState = STATE_IDLE
            currentPositionMs = 0
            cachedDurationMs = 0
            releaseWakeLockLocked()
        }
        if (trackToStop != null) {
            runCatching { trackToStop.pause() }
            runCatching { trackToStop.flush() }
            runCatching { trackToStop.stop() }
        }
        if (threadToInterrupt != null && threadToInterrupt !== Thread.currentThread()) {
            runCatching { threadToInterrupt.interrupt() }
            runCatching { threadToInterrupt.join(400L) }
        }
    }

    override fun isPlaying(): Boolean {
        return playbackState == STATE_PLAYING &&
            runCatching { activeTrack?.playState == AudioTrack.PLAYSTATE_PLAYING }.getOrDefault(false)
    }

    override fun getCurrentPositionMs(): Int = currentPositionMs

    override fun getDurationMs(): Int = cachedDurationMs

    override fun getPlaybackState(): Int = playbackState

    override fun resumeIfPaused(): Boolean {
        synchronized(playerLock) {
            val track = activeTrack ?: return false
            if (playbackState != STATE_PLAYING) return false
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) return true
            return runCatching {
                track.play()
                if (abs(activeSpeed - 1.0f) > 0.01f) {
                    applyTrackSpeed(track, activeSpeed)
                }
                true
            }.getOrDefault(false)
        }
    }

    private fun applyTrackSpeed(track: AudioTrack?, speed: Float) {
        if (track == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = track.playbackParams
                params.speed = speed
                track.playbackParams = params
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLockLocked() {
        releaseWakeLockLocked()
        val ctx = privilegedContext ?: serviceContext
        val pm = ctx?.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "T9Dialer:ShizukuAudioTx")
            wl.setReferenceCounted(false)
            wl.acquire(5 * 60 * 1000L)
            wakeLock = wl
        }
    }

    private fun releaseWakeLockLocked() {
        val wl = wakeLock
        wakeLock = null
        if (wl != null) {
            runCatching { if (wl.isHeld) wl.release() }
        }
    }

    private fun findTelephonyOutputDevices(): List<AudioDeviceInfo> {
        val ctx = privilegedContext ?: serviceContext
        val am = ctx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
        return runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.type == AudioDeviceInfo.TYPE_TELEPHONY }
        }.getOrDefault(emptyList())
    }

    private fun isMediaTekDevice(): Boolean {
        val hw = Build.HARDWARE.lowercase()
        val board = Build.BOARD.lowercase()
        val mfg = Build.MANUFACTURER.lowercase()
        val model = Build.MODEL.lowercase()
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { Build.SOC_MANUFACTURER.lowercase() }.getOrDefault("")
        } else {
            ""
        }
        return hw.startsWith("mt") ||
            board.startsWith("mt") ||
            soc.contains("mediatek") ||
            soc.contains("mtk") ||
            mfg.contains("tcl") ||
            model.contains("508n")
    }

    private fun deviceModelTag(): String = "${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})"

    private fun buildAdaptiveContextCandidates(): List<ContextCandidate> {
        val list = mutableListOf<ContextCandidate>()
        val base = serviceContext ?: resolveSystemContextFallback()
        val uid = Process.myUid()
        val targetPkg = when (uid) {
            2000 -> "com.android.shell"
            0, 1000 -> "android"
            else -> base?.packageName.orEmpty()
        }
        val pkgBase = if (base != null && targetPkg.isNotBlank()) {
            runCatching { base.createPackageContext(targetPkg, Context.CONTEXT_IGNORE_SECURITY) }
                .getOrNull() ?: base
        } else {
            base
        }

        // 1. Shell AttributionSource with explicit PID (proven on Pixel 7 / AOSP 12-17)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pkgBase != null && targetPkg.isNotBlank()) {
            buildAttributionSourceForUid(uid, targetPkg, includePid = true)?.let { attr ->
                list.add(
                    ContextCandidate(
                        id = "SHELL_PID",
                        context = ShellAttributionContextWrapperApi31(pkgBase, targetPkg, attr),
                        applySetContext = true
                    )
                )
            }
            // 2. Shell AttributionSource without explicit PID (avoids strict PID-token checks on some MTK/Android 13-14 ROMs)
            buildAttributionSourceForUid(uid, targetPkg, includePid = false)?.let { attr ->
                list.add(
                    ContextCandidate(
                        id = "SHELL_NOPID",
                        context = ShellAttributionContextWrapperApi31(pkgBase, targetPkg, attr),
                        applySetContext = true
                    )
                )
            }
        }

        // 3. No explicit setContext() — lets AudioTrack use native process UID directly (works on many OEM/MTK ROMs)
        list.add(ContextCandidate(id = "NO_CTX", context = null, applySetContext = false))

        // 4. Raw system context ("android")
        resolveSystemContextFallback()?.let { sysCtx ->
            list.add(ContextCandidate(id = "SYS_CTX", context = sysCtx, applySetContext = true))
        }

        // 5. Raw package-override wrapper without custom AttributionSource
        if (pkgBase != null && targetPkg.isNotBlank()) {
            list.add(
                ContextCandidate(
                    id = "PKG_WRAP",
                    context = ShellPackageContextWrapper(pkgBase, targetPkg),
                    applySetContext = true
                )
            )
        }

        // 6. Original Shizuku service context
        if (serviceContext != null) {
            list.add(ContextCandidate(id = "RAW_SVC", context = serviceContext, applySetContext = true))
        }

        return list
    }

    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi")
    private fun buildCallAssistantAttributes(): AudioAttributes? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val builder = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            val method = AudioAttributes.Builder::class.java.getMethod(
                "setSystemUsage",
                Int::class.javaPrimitiveType
            )
            method.invoke(builder, USAGE_CALL_ASSISTANT)
            builder.build()
        }.getOrNull()
    }

    private fun resolvePrivilegedContext(base: Context?): Context? {
        val root = base ?: resolveSystemContextFallback() ?: return null
        val uid = Process.myUid()
        val targetPkg = when (uid) {
            2000 -> "com.android.shell"
            0, 1000 -> "android"
            else -> return root
        }
        val pkgBase = runCatching {
            root.createPackageContext(targetPkg, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: runCatching {
            resolveSystemContextFallback()?.createPackageContext(targetPkg, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: root

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val shellAttr = buildAttributionSourceForUid(uid, targetPkg, includePid = true)
            if (shellAttr != null) {
                return ShellAttributionContextWrapperApi31(pkgBase, targetPkg, shellAttr)
            }
        }
        return ShellPackageContextWrapper(pkgBase, targetPkg)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi")
    private fun buildAttributionSourceForUid(
        uid: Int,
        packageName: String,
        includePid: Boolean
    ): AttributionSource? {
        // Strategy 1: AttributionSource.Builder(int uid) (@SystemApi)
        runCatching {
            val builderClass = Class.forName("android.content.AttributionSource\$Builder")
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(uid)
            builderClass.getMethod("setPackageName", String::class.java).invoke(builder, packageName)
            if (includePid) {
                runCatching {
                    builderClass.getMethod("setPid", Int::class.javaPrimitiveType)
                        .invoke(builder, Process.myPid())
                }
            }
            val built = builderClass.getMethod("build").invoke(builder) as? AttributionSource
            if (built != null) return built
        }

        // Strategy 2: Direct AttributionSource(int uid, int pid, String packageName, String attributionTag)
        if (includePid) {
            runCatching {
                val ctor = AttributionSource::class.java.getDeclaredConstructor(
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    String::class.java,
                    String::class.java
                )
                ctor.isAccessible = true
                return ctor.newInstance(uid, Process.myPid(), packageName, null)
            }
        }

        // Strategy 3: Direct AttributionSource(int uid, String packageName, String attributionTag)
        runCatching {
            val ctor = AttributionSource::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                String::class.java,
                String::class.java
            )
            ctor.isAccessible = true
            return ctor.newInstance(uid, packageName, null)
        }

        return null
    }

    private open class ShellPackageContextWrapper(
        base: Context,
        private val overridePkg: String
    ) : ContextWrapper(base) {
        override fun getPackageName(): String = overridePkg

        @RequiresApi(Build.VERSION_CODES.Q)
        override fun getOpPackageName(): String = overridePkg

        override fun getApplicationContext(): Context = this
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class ShellAttributionContextWrapperApi31(
        base: Context,
        overridePkg: String,
        private val shellAttributionSource: AttributionSource
    ) : ShellPackageContextWrapper(base, overridePkg) {
        override fun getAttributionSource(): AttributionSource = shellAttributionSource
    }

    @SuppressLint("PrivateApi")
    private fun resolveSystemContextFallback(): Context? {
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getMethod("currentActivityThread").invoke(null)
                ?: atClass.getMethod("systemMain").invoke(null)
            atClass.getMethod("getSystemContext").invoke(currentAt) as? Context
        }.getOrNull()
    }

    private fun convertPcm16ToTarget(
        input: ShortArray,
        srcRate: Int,
        srcChannels: Int,
        dstRate: Int,
        dstChannels: Int
    ): ShortArray {
        if (input.isEmpty()) return input
        val safeSrcCh = srcChannels.coerceIn(1, 2)
        val safeDstCh = dstChannels.coerceIn(1, 2)
        val safeSrcRate = srcRate.coerceAtLeast(8_000)
        val safeDstRate = dstRate.coerceAtLeast(8_000)

        if (safeSrcRate == safeDstRate && safeSrcCh == safeDstCh) {
            return input
        }

        // Step 1: Channel conversion (stereo <-> mono)
        val srcFrames = input.size / safeSrcCh
        if (srcFrames <= 0) return ShortArray(0)

        val channelConverted = when {
            safeSrcCh == safeDstCh -> input
            safeSrcCh == 2 && safeDstCh == 1 -> {
                ShortArray(srcFrames) { i ->
                    val left = input[i * 2].toInt()
                    val right = input[i * 2 + 1].toInt()
                    ((left + right) / 2).toShort()
                }
            }
            else -> {
                // Mono -> Stereo
                ShortArray(srcFrames * 2) { idx ->
                    input[idx / 2]
                }
            }
        }

        if (safeSrcRate == safeDstRate) {
            return channelConverted
        }

        // Step 2: Linear interpolation resampler from safeSrcRate to safeDstRate
        val dstFrames = ((srcFrames.toLong() * safeDstRate) / safeSrcRate).toInt().coerceAtLeast(1)
        val ratio = safeSrcRate.toDouble() / safeDstRate.toDouble()
        val output = ShortArray(dstFrames * safeDstCh)

        for (outFrame in 0 until dstFrames) {
            val srcPos = outFrame * ratio
            val idx0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
            val idx1 = (idx0 + 1).coerceIn(0, srcFrames - 1)
            val frac = srcPos - idx0

            for (ch in 0 until safeDstCh) {
                val s0 = channelConverted[idx0 * safeDstCh + ch].toInt()
                val s1 = channelConverted[idx1 * safeDstCh + ch].toInt()
                val interp = (s0 + (s1 - s0) * frac).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                output[outFrame * safeDstCh + ch] = interp.toShort()
            }
        }
        return output
    }

    private fun deviceTypeLabel(type: Int?): String = when (type) {
        AudioDeviceInfo.TYPE_TELEPHONY -> "TYPE_TELEPHONY"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "EARPIECE"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HEADPHONES"
        null -> "NONE"
        else -> "TYPE_$type"
    }
}
