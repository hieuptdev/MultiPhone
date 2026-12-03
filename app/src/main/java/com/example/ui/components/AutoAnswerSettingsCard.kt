package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AutoAnswerPreferences
import com.example.telecom.AutoAnswerController
import com.example.telecom.SimManager
import com.example.telecom.shizuku.ShizukuAudioBridge
import com.example.telecom.shizuku.ShizukuStatus
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.Sim2Blue
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AutoAnswerSettingsCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by remember(context) {
        AutoAnswerPreferences.observeSettings(context)
    }.collectAsStateWithLifecycle()
    val isPreviewPlaying by AutoAnswerController.isPreviewPlaying.collectAsStateWithLifecycle()
    val isRecordingGreeting by AutoAnswerController.isRecordingGreeting.collectAsStateWithLifecycle()
    val recordingSeconds by AutoAnswerController.recordingSeconds.collectAsStateWithLifecycle()
    val shizukuStatus by ShizukuAudioBridge.status.collectAsStateWithLifecycle()
    val shizukuDiagnostic by ShizukuAudioBridge.lastDiagnostic.collectAsStateWithLifecycle()

    var isImportingAudio by remember { mutableStateOf(false) }
    var isBindingShizuku by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }

    var availableSims by remember { mutableStateOf(SimManager.getAvailableSims(context)) }

    LaunchedEffect(Unit) {
        ShizukuAudioBridge.init(context)
        availableSims = SimManager.getAvailableSims(context)
    }

    var speedSlider by remember { mutableFloatStateOf(settings.playbackSpeed) }
    var volumeSlider by remember { mutableFloatStateOf(settings.volumePercent.toFloat()) }
    var repeatCountText by remember { mutableStateOf(settings.repeatCount.toString()) }
    var repeatIntervalText by remember { mutableStateOf(settings.repeatIntervalSeconds.toString()) }

    LaunchedEffect(settings.playbackSpeed) {
        if (abs(speedSlider - settings.playbackSpeed) > 0.01f) {
            speedSlider = settings.playbackSpeed
        }
    }
    LaunchedEffect(settings.volumePercent) {
        if (abs(volumeSlider - settings.volumePercent.toFloat()) >= 1f) {
            volumeSlider = settings.volumePercent.toFloat()
        }
    }
    LaunchedEffect(settings.repeatCount) {
        if (repeatCountText.toIntOrNull() != settings.repeatCount) {
            repeatCountText = settings.repeatCount.toString()
        }
    }
    LaunchedEffect(settings.repeatIntervalSeconds) {
        if (repeatIntervalText.toIntOrNull() != settings.repeatIntervalSeconds) {
            repeatIntervalText = settings.repeatIntervalSeconds.toString()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            AutoAnswerController.stopPreview()
            if (AutoAnswerController.isRecordingGreeting.value) {
                AutoAnswerController.stopRecordingGreeting(context, saveResult = true)
            }
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        AutoAnswerController.stopPreview()
        isImportingAudio = true
        feedbackMessage = null
        scope.launch {
            val result = AutoAnswerPreferences.importAudioFromUri(context, uri)
            isImportingAudio = false
            result.onSuccess { updated ->
                feedbackIsError = false
                feedbackMessage = "Đã lưu tệp: ${updated.audioDisplayName}"
            }.onFailure { err ->
                feedbackIsError = true
                feedbackMessage = err.localizedMessage ?: "Không thể chọn tệp âm thanh này."
            }
        }
    }

    val recordPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val started = AutoAnswerController.startRecordingGreeting(context)
            if (!started) {
                feedbackIsError = true
                feedbackMessage = "Không thể khởi động micro để ghi âm lời chào."
            } else {
                feedbackMessage = null
            }
        } else {
            feedbackIsError = true
            feedbackMessage = "Cần cấp quyền Micro để ghi âm lời chào trực tiếp."
        }
    }

    val hasAudio = settings.hasValidAudioFile
    val speedFormatted = formatSpeedLabel(speedSlider)
    val volumeDisplay = volumeSlider.roundToInt().coerceIn(
        AutoAnswerPreferences.MIN_VOLUME_PERCENT,
        AutoAnswerPreferences.MAX_VOLUME_PERCENT
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(
            width = 1.dp,
            color = if (settings.enabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Master Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.RecordVoiceOver,
                    contentDescription = null,
                    tint = if (settings.enabled && hasAudio) Sim1Green else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Trả lời tự động bằng âm thanh",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val delaySummary = if (settings.delaySeconds == 0) {
                        "Nghe luôn"
                    } else {
                        "Nghe sau ${settings.delaySeconds}s"
                    }
                    val repeatSummary = if (settings.repeatCount > 1) {
                        " • Lặp ${settings.repeatCount}x"
                    } else {
                        ""
                    }
                    Text(
                        text = when {
                            settings.enabled && hasAudio ->
                                "Đang bật • $delaySummary$repeatSummary • $speedFormatted • $volumeDisplay%"
                            settings.enabled ->
                                "Đang bật • Hãy chọn hoặc ghi âm đoạn lời chào bên dưới"
                            hasAudio ->
                                "Đang tắt • Đã lưu: ${settings.audioDisplayName}"
                            else ->
                                "Tự bắt máy và phát đoạn âm thanh bạn cài đặt khi có cuộc gọi đến"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (settings.enabled && hasAudio) {
                            Sim1Green
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { enabled ->
                        AutoAnswerPreferences.setEnabled(context, enabled)
                        if (!enabled) {
                            AutoAnswerController.stopPreview()
                        }
                    },
                    modifier = Modifier.testTag("settings_auto_answer_switch")
                )
            }

            AnimatedVisibility(
                visible = settings.enabled || hasAudio || isRecordingGreeting,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Audio File / Greeting Source Card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (settings.enabled && !hasAudio) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isRecordingGreeting) {
                                                MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                            } else if (hasAudio) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isImportingAudio) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isRecordingGreeting) {
                                                Icons.Filled.FiberManualRecord
                                            } else {
                                                Icons.Filled.AudioFile
                                            },
                                            contentDescription = null,
                                            tint = if (isRecordingGreeting) {
                                                MaterialTheme.colorScheme.error
                                            } else if (hasAudio) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when {
                                            isRecordingGreeting ->
                                                "Đang ghi âm lời chào (${formatSeconds(recordingSeconds)})"
                                            hasAudio -> settings.audioDisplayName
                                            else -> "Chưa có đoạn âm thanh lời chào"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (isRecordingGreeting) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            isRecordingGreeting ->
                                                "Nhấn \"Dừng ghi\" để lưu đoạn lời chào tự động"
                                            hasAudio && settings.audioDurationMs > 0L ->
                                                "Thời lượng: ${formatDurationMs(settings.audioDurationMs)}"
                                            hasAudio -> "Sẵn sàng phát khi có cuộc gọi đến"
                                            else -> "Chọn tệp MP3/M4A/WAV hoặc ghi âm trực tiếp"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (hasAudio && !isRecordingGreeting) {
                                    IconButton(
                                        onClick = {
                                            AutoAnswerController.stopPreview()
                                            AutoAnswerPreferences.clearAudioFile(context)
                                            feedbackMessage = null
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("auto_answer_clear_audio_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = "Xóa đoạn âm thanh",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            // Action buttons: Pick File | Record Greeting | Preview
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        if (isRecordingGreeting) {
                                            AutoAnswerController.stopRecordingGreeting(context, saveResult = false)
                                        }
                                        audioPickerLauncher.launch(arrayOf("audio/*"))
                                    },
                                    enabled = !isImportingAudio,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("auto_answer_pick_audio_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Chọn file",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        if (isRecordingGreeting) {
                                            val saved = AutoAnswerController.stopRecordingGreeting(
                                                context = context,
                                                saveResult = true
                                            )
                                            if (saved != null) {
                                                feedbackIsError = false
                                                feedbackMessage = "Đã lưu bản ghi âm lời chào"
                                            }
                                        } else {
                                            val granted = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (granted) {
                                                val started = AutoAnswerController.startRecordingGreeting(context)
                                                if (!started) {
                                                    feedbackIsError = true
                                                    feedbackMessage = "Không thể khởi động micro để ghi âm."
                                                } else {
                                                    feedbackMessage = null
                                                }
                                            } else {
                                                recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        }
                                    },
                                    enabled = !isImportingAudio,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isRecordingGreeting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("auto_answer_record_button")
                                ) {
                                    Icon(
                                        imageVector = if (isRecordingGreeting) Icons.Filled.Stop else Icons.Filled.Mic,
                                        contentDescription = null,
                                        tint = if (isRecordingGreeting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isRecordingGreeting) "Dừng ghi" else "Ghi âm",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isRecordingGreeting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (hasAudio && !isRecordingGreeting) {
                                FilledTonalButton(
                                    onClick = { AutoAnswerController.togglePreview(context) },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("auto_answer_preview_button")
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isPreviewPlaying) {
                                            "Dừng nghe thử ($speedFormatted • $volumeDisplay%)"
                                        } else {
                                            "Nghe thử âm thanh ($speedFormatted • $volumeDisplay%)"
                                        },
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }

                            if (!feedbackMessage.isNullOrBlank()) {
                                Text(
                                    text = feedbackMessage.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (feedbackIsError) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        Sim1Green
                                    }
                                )
                            }
                        }
                    }

                    // 2. Playback Speed Control (0.5x - 2.0x)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Speed,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Tốc độ phát âm thanh",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = speedFormatted,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                        .testTag("auto_answer_speed_value")
                                )
                            }
                        }

                        Slider(
                            value = speedSlider,
                            onValueChange = { raw ->
                                val stepped = ((raw * 20f).roundToInt() / 20f).coerceIn(
                                    AutoAnswerPreferences.MIN_SPEED,
                                    AutoAnswerPreferences.MAX_SPEED
                                )
                                speedSlider = stepped
                                AutoAnswerController.applyLiveSpeed(stepped)
                            },
                            onValueChangeFinished = {
                                AutoAnswerPreferences.setPlaybackSpeed(context, speedSlider)
                                AutoAnswerController.applyLiveSpeed(speedSlider)
                            },
                            valueRange = AutoAnswerPreferences.MIN_SPEED..AutoAnswerPreferences.MAX_SPEED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auto_answer_speed_slider")
                        )

                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = AutoAnswerPreferences.SPEED_PRESETS,
                                key = { "speed_$it" }
                            ) { preset ->
                                val selected = abs(speedSlider - preset) < 0.03f
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        speedSlider = preset
                                        AutoAnswerPreferences.setPlaybackSpeed(context, preset)
                                        AutoAnswerController.applyLiveSpeed(preset)
                                    },
                                    label = {
                                        Text(
                                            text = formatSpeedLabel(preset),
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.testTag("auto_answer_speed_chip_${(preset * 100).roundToInt()}")
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    // 3. Playback Volume Control (10% - 100%)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        volumeDisplay <= 25 -> Icons.AutoMirrored.Filled.VolumeMute
                                        volumeDisplay <= 65 -> Icons.AutoMirrored.Filled.VolumeDown
                                        else -> Icons.AutoMirrored.Filled.VolumeUp
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Âm lượng phát",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "$volumeDisplay%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                        .testTag("auto_answer_volume_value")
                                )
                            }
                        }

                        Slider(
                            value = volumeSlider,
                            onValueChange = { raw ->
                                val stepped = ((raw / 5f).roundToInt() * 5).coerceIn(
                                    AutoAnswerPreferences.MIN_VOLUME_PERCENT,
                                    AutoAnswerPreferences.MAX_VOLUME_PERCENT
                                )
                                volumeSlider = stepped.toFloat()
                                AutoAnswerController.applyLiveVolume(stepped)
                            },
                            onValueChangeFinished = {
                                val finalVol = volumeSlider.roundToInt().coerceIn(
                                    AutoAnswerPreferences.MIN_VOLUME_PERCENT,
                                    AutoAnswerPreferences.MAX_VOLUME_PERCENT
                                )
                                AutoAnswerPreferences.setVolumePercent(context, finalVol)
                                AutoAnswerController.applyLiveVolume(finalVol)
                            },
                            valueRange = AutoAnswerPreferences.MIN_VOLUME_PERCENT.toFloat()..AutoAnswerPreferences.MAX_VOLUME_PERCENT.toFloat(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auto_answer_volume_slider")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    // 4. Per-SIM Auto-Answer Toggle
                    val simSlotsToShow = remember(availableSims) {
                        if (availableSims.isNotEmpty()) {
                            availableSims.map { (it.slotIndex + 1) to it.label }
                        } else {
                            listOf(1 to "SIM 1", 2 to "SIM 2")
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SimCard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Áp dụng tự trả lời theo SIM",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                simSlotsToShow.forEachIndexed { idx, (slotNum, slotLabel) ->
                                    val isChecked = if (slotNum == 2) settings.sim2Enabled else settings.sim1Enabled
                                    val simTint = if (slotNum == 2) Sim2Blue else Sim1Green
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isChecked) simTint else MaterialTheme.colorScheme.outlineVariant)
                                            )
                                            Text(
                                                text = slotLabel,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Switch(
                                            checked = isChecked,
                                            onCheckedChange = { enabled ->
                                                if (slotNum == 2) {
                                                    AutoAnswerPreferences.setSim2Enabled(context, enabled)
                                                } else {
                                                    AutoAnswerPreferences.setSim1Enabled(context, enabled)
                                                }
                                            },
                                            modifier = Modifier.testTag("auto_answer_sim${slotNum}_switch")
                                        )
                                    }
                                    if (idx < simSlotsToShow.lastIndex) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )
                                    }
                                }
                            }
                        }

                        val anySimEnabled = simSlotsToShow.any { (slotNum, _) ->
                            if (slotNum == 2) settings.sim2Enabled else settings.sim1Enabled
                        }
                        if (!anySimEnabled) {
                            Text(
                                text = "Tất cả SIM đang tắt — bật ít nhất 1 SIM để tự động nghe máy.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    // 5. Ringing Delay Presets (including 0s = Instant Answer / "Nghe luôn")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Timer,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Thời gian tự động nghe máy",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = AutoAnswerPreferences.DELAY_PRESETS_SECONDS,
                                key = { "delay_$it" }
                            ) { sec ->
                                val isInstant = sec == 0
                                FilterChip(
                                    selected = settings.delaySeconds == sec,
                                    onClick = { AutoAnswerPreferences.setDelaySeconds(context, sec) },
                                    leadingIcon = if (isInstant) {
                                        {
                                            Icon(
                                                imageVector = Icons.Filled.Bolt,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    label = {
                                        Text(
                                            text = if (isInstant) "Nghe luôn" else "${sec} giây",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.testTag("auto_answer_delay_chip_$sec")
                                )
                            }
                        }

                        if (settings.delaySeconds == 0) {
                            Text(
                                text = "Sẽ bắt máy ngay lập tức khi có cuộc gọi đến mà không cần đợi chuông.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Sim1Green
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    // 6. Repeat Count & Repeat Interval Controls
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Repeat,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Lặp lại đoạn âm thanh",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = repeatCountText,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(2)
                                    repeatCountText = digits
                                    digits.toIntOrNull()?.let { parsed ->
                                        if (parsed >= AutoAnswerPreferences.MIN_REPEAT_COUNT) {
                                            AutoAnswerPreferences.setRepeatCount(context, parsed)
                                        }
                                    }
                                },
                                label = { Text("Số lần phát") },
                                suffix = { Text("lần") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auto_answer_repeat_count_input")
                            )

                            OutlinedTextField(
                                value = repeatIntervalText,
                                onValueChange = { raw ->
                                    val digits = raw.filter { it.isDigit() }.take(3)
                                    repeatIntervalText = digits
                                    digits.toIntOrNull()?.let { parsed ->
                                        AutoAnswerPreferences.setRepeatIntervalSeconds(context, parsed)
                                    }
                                },
                                label = { Text("Nghỉ giữa lần lặp") },
                                suffix = { Text("giây") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auto_answer_repeat_interval_input")
                            )
                        }

                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = AutoAnswerPreferences.REPEAT_COUNT_PRESETS,
                                key = { "repeat_$it" }
                            ) { count ->
                                FilterChip(
                                    selected = settings.repeatCount == count,
                                    onClick = {
                                        repeatCountText = count.toString()
                                        AutoAnswerPreferences.setRepeatCount(context, count)
                                    },
                                    label = {
                                        Text(
                                            text = if (count == 1) "1 lần (không lặp)" else "$count lần",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.testTag("auto_answer_repeat_chip_$count")
                                )
                            }
                        }

                        Text(
                            text = if (settings.repeatCount <= 1) {
                                "Phát 1 lần duy nhất sau khi bắt máy."
                            } else if (settings.repeatIntervalSeconds == 0) {
                                "Phát liên tiếp ${settings.repeatCount} lần không nghỉ giữa các lần."
                            } else {
                                "Phát ${settings.repeatCount} lần, cách nhau ${settings.repeatIntervalSeconds} giây giữa mỗi lần lặp."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    // 5. Shizuku Direct Telephony Injection (Exclusive — Loudspeaker playback disabled)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (shizukuStatus is ShizukuStatus.Ready) {
                                Sim1Green.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Bolt,
                                    contentDescription = null,
                                    tint = if (shizukuStatus is ShizukuStatus.Ready) {
                                        Sim1Green
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Phát trực tiếp vào cuộc gọi qua Shizuku",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Chỉ phát trực tiếp MP3/âm thanh vào tuyến thoại TYPE_TELEPHONY (đã tắt hoàn toàn loa ngoài)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val (statusText, statusColor) = when (val st = shizukuStatus) {
                                    is ShizukuStatus.Ready -> {
                                        val uidLabel = if (st.uid == 0) "Root (UID 0)" else "ADB Shell (UID ${st.uid})"
                                        val routeNote = when {
                                            !st.serviceBound -> " • Sẵn sàng kết nối dịch vụ"
                                            st.hasTelephonyDevice -> " • Đã tìm thấy tuyến Telephony TX"
                                            else -> " • Không tìm thấy cổng Telephony TX"
                                        }
                                        "Shizuku sẵn sàng • $uidLabel$routeNote" to Sim1Green
                                    }
                                    is ShizukuStatus.NeedsPermission -> {
                                        val msg = if (st.shouldOpenManager) {
                                            "Quyền Shizuku đã bị từ chối trước đó • Nhấn nút bên dưới để cấp lại trong Shizuku"
                                        } else {
                                            "Shizuku đang chạy • Nhấn \"Cấp quyền Shizuku\" để cho phép phát trực tiếp"
                                        }
                                        msg to MaterialTheme.colorScheme.primary
                                    }
                                    ShizukuStatus.NotRunning ->
                                        "Shizuku chưa khởi động • Hãy mở Shizuku và nhấn Bắt đầu" to MaterialTheme.colorScheme.error
                                    ShizukuStatus.NotInstalled ->
                                        "Chưa cài ứng dụng Shizuku trên máy" to MaterialTheme.colorScheme.error
                                }

                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = statusColor
                                )

                                if (shizukuDiagnostic.isNotBlank()) {
                                    val isDirectOk = shizukuDiagnostic.startsWith("Đã phát trực tiếp")
                                    Text(
                                        text = "Lần phát gần nhất: $shizukuDiagnostic",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isDirectOk) {
                                            Sim1Green
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        },
                                        modifier = Modifier.testTag("auto_answer_shizuku_diagnostic_text")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    when (val st = shizukuStatus) {
                                        is ShizukuStatus.NeedsPermission -> {
                                            FilledTonalButton(
                                                onClick = { ShizukuAudioBridge.requestPermission(context) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("auto_answer_shizuku_grant_button")
                                            ) {
                                                Text(
                                                    text = if (st.shouldOpenManager) "Mở Shizuku cấp quyền" else "Cấp quyền Shizuku",
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        }
                                        ShizukuStatus.NotRunning -> {
                                            FilledTonalButton(
                                                onClick = { ShizukuAudioBridge.openShizukuApp(context) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("auto_answer_shizuku_open_button")
                                            ) {
                                                Text("Mở Shizuku", style = MaterialTheme.typography.labelLarge)
                                            }
                                        }
                                        is ShizukuStatus.Ready -> {
                                            if (!st.serviceBound) {
                                                FilledTonalButton(
                                                    onClick = {
                                                        scope.launch {
                                                            isBindingShizuku = true
                                                            ShizukuAudioBridge.ensureBound(context)
                                                            isBindingShizuku = false
                                                        }
                                                    },
                                                    enabled = !isBindingShizuku,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp)
                                                        .testTag("auto_answer_shizuku_test_bind_button")
                                                ) {
                                                    if (isBindingShizuku) {
                                                        CircularProgressIndicator(
                                                            strokeWidth = 2.dp,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text("Đang kết nối...")
                                                    } else {
                                                        Text("Kiểm tra tuyến thoại", style = MaterialTheme.typography.labelLarge)
                                                    }
                                                }
                                            }
                                        }
                                        ShizukuStatus.NotInstalled -> Unit
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            val refreshed = ShizukuAudioBridge.refreshStatus(context)
                                            if (refreshed is ShizukuStatus.Ready && !refreshed.serviceBound) {
                                                scope.launch {
                                                    isBindingShizuku = true
                                                    ShizukuAudioBridge.ensureBound(context)
                                                    isBindingShizuku = false
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("auto_answer_shizuku_refresh_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Refresh,
                                            contentDescription = "Làm mới trạng thái Shizuku",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Làm mới", style = MaterialTheme.typography.labelLarge)
                                    }
                                }

                                Text(
                                    text = "Chế độ phát loa ngoài đã được tắt hoàn toàn. Nếu tuyến thoại trực tiếp không khả dụng, ứng dụng sẽ dừng phát và hiển thị lý do chi tiết.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Tự ngắt máy sau khi phát xong",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Nếu tắt, cuộc gọi sẽ giữ máy để bạn tiếp tục nói chuyện",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.hangupAfterAudio,
                            onCheckedChange = { AutoAnswerPreferences.setHangupAfterAudio(context, it) },
                            modifier = Modifier.testTag("auto_answer_hangup_switch")
                        )
                    }
                }
            }
        }
    }
}

private fun formatSpeedLabel(speed: Float): String {
    val hundredths = (speed * 100f).roundToInt()
    return when {
        hundredths % 100 == 0 -> "${hundredths / 100}.0x"
        hundredths % 10 == 0 -> String.format(Locale.US, "%.1fx", speed)
        else -> String.format(Locale.US, "%.2fx", speed)
    }
}

private fun formatDurationMs(durationMs: Long): String {
    val totalSec = (durationMs / 1_000L).coerceAtLeast(1L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

private fun formatSeconds(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
}
