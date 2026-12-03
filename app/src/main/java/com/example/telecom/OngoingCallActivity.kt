package com.example.telecom

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.telecom.Call
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppDisplayPreferences
import com.example.data.AutoAnswerPreferences
import com.example.data.T9Matcher
import com.example.ui.HighRefreshRateHelper
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.T9DialerTheme
import kotlinx.coroutines.delay
import java.util.Locale

private val IosRed = Color(0xFFFF3B30)
private val IosGreen = Color(0xFF34C759)
private val IosGlassCircle = Color.White.copy(alpha = 0.16f)

private val InCallT9Rows = listOf(
    listOf("1" to "", "2" to "ABC", "3" to "DEF"),
    listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
    listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
    listOf("*" to "", "0" to "+", "#" to "")
)

class OngoingCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        if (!CallManager.hasActiveOrPendingCall() &&
            CallManager.callState.value == Call.STATE_DISCONNECTED
        ) {
            finishAndRemoveTask()
            return
        }
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        HighRefreshRateHelper.applyRefreshRate(
            this,
            AppDisplayPreferences.isHighRefreshRateEnabled(this)
        )
        setContent {
            T9DialerTheme {
                OngoingCallScreen(onFinished = { finishAndRemoveTask() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        CallManager.markFullScreenOpened()
        IncomingCallNotificationManager.cancelCallNotification(this)
        HighRefreshRateHelper.applyRefreshRate(
            this,
            AppDisplayPreferences.isHighRefreshRateEnabled(this)
        )
    }

    private fun handleIncomingIntent(intent: Intent?) {
        CallManager.markFullScreenOpened()
        IncomingCallNotificationManager.cancelCallNotification(this)
        if (intent?.action == ACTION_ANSWER_FROM_CARD &&
            CallManager.callState.value == Call.STATE_RINGING
        ) {
            CallManager.answer()
        }
    }

    companion object {
        const val ACTION_ANSWER_FROM_CARD = "com.example.telecom.ACTION_ANSWER_FROM_CARD"
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Support physical T9 keypad DTMF input directly during a call
        val dtmfChar = mapKeyToDtmf(keyCode, event)
        if (dtmfChar != null) {
            if (event.repeatCount == 0) {
                CallManager.sendDtmf(dtmfChar)
            }
            return true
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_ENDCALL,
            KeyEvent.KEYCODE_SOFT_RIGHT -> {
                CallManager.hangup()
                true
            }
            KeyEvent.KEYCODE_CALL -> {
                if (CallManager.callState.value == Call.STATE_RINGING) {
                    CallManager.answer()
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun mapKeyToDtmf(keyCode: Int, event: KeyEvent): Char? {
        val byCode = when (keyCode) {
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> '0'
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> '1'
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> '2'
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> '3'
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> '4'
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> '5'
            KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> '6'
            KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> '7'
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> '8'
            KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> '9'
            KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> '*'
            KeyEvent.KEYCODE_POUND -> '#'
            else -> null
        }
        if (byCode != null) return byCode
        val ch = event.unicodeChar.toChar()
        return if (ch in '0'..'9' || ch == '*' || ch == '#') ch else null
    }
}

@Composable
private fun OngoingCallScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val number by CallManager.callerNumber.collectAsStateWithLifecycle()
    val callerName by CallManager.callerName.collectAsStateWithLifecycle()
    val state by CallManager.callState.collectAsStateWithLifecycle()
    val connectedAt by CallManager.connectedAtMs.collectAsStateWithLifecycle()
    val isMuted by CallManager.isMuted.collectAsStateWithLifecycle()
    val isSpeakerOn by CallManager.isSpeakerOn.collectAsStateWithLifecycle()
    val isOnHold by CallManager.isOnHold.collectAsStateWithLifecycle()
    val dtmfDigits by CallManager.dtmfDigits.collectAsStateWithLifecycle()
    val isRecording by CallRecorder.isRecording.collectAsStateWithLifecycle()
    val recStartedAt by CallRecorder.startedAtMs.collectAsStateWithLifecycle()
    val autoAnswerStatus by AutoAnswerController.status.collectAsStateWithLifecycle()
    val autoAnswerSettings by remember(context) {
        AutoAnswerPreferences.observeSettings(context)
    }.collectAsStateWithLifecycle()

    var showKeypad by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    var recSeconds by remember { mutableLongStateOf(0L) }

    val recordPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            CallRecorder.startRecording(context, number)
        }
    }

    LaunchedEffect(connectedAt, state) {
        if (state == Call.STATE_ACTIVE && connectedAt != null) {
            while (true) {
                elapsedSeconds = ((System.currentTimeMillis() - connectedAt!!) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            elapsedSeconds = 0L
        }
    }

    LaunchedEffect(isRecording, recStartedAt) {
        if (isRecording && recStartedAt != null) {
            while (true) {
                recSeconds = ((System.currentTimeMillis() - recStartedAt!!) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            recSeconds = 0L
        }
    }

    LaunchedEffect(state) {
        if (state == Call.STATE_DISCONNECTED && !CallManager.hasActiveOrPendingCall()) {
            delay(400L)
            if (CallManager.callState.value == Call.STATE_DISCONNECTED && !CallManager.hasActiveOrPendingCall()) {
                onFinished()
            }
        }
    }

    val statusText = when (state) {
        Call.STATE_DIALING, Call.STATE_CONNECTING -> "đang gọi..."
        Call.STATE_RINGING -> "cuộc gọi đến"
        Call.STATE_ACTIVE -> String.format("%02d:%02d", elapsedSeconds / 60, elapsedSeconds % 60)
        Call.STATE_HOLDING -> "đang giữ máy"
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "cuộc gọi kết thúc"
        else -> "đang kết nối..."
    }

    // Dynamic wallpaper-tinted Material 3 expressive backdrop (darkened for crisp contrast)
    val callScheme = MaterialTheme.colorScheme
    val topBackdrop = androidx.compose.ui.graphics.lerp(
        start = Color(0xFF101318),
        stop = callScheme.primaryContainer,
        fraction = 0.42f
    )
    val midBackdrop = androidx.compose.ui.graphics.lerp(
        start = Color(0xFF0D1016),
        stop = callScheme.secondaryContainer,
        fraction = 0.25f
    )
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        topBackdrop,
                        midBackdrop,
                        Color(0xFF0B0E14)
                    )
                )
            )
    ) {
        val isLandscape = maxWidth > maxHeight
        val isCompactHeight = maxHeight < 520.dp

        val headerSection: @Composable (Modifier) -> Unit = { headerModifier ->
            val formattedNumber = T9Matcher.formatPhoneNumber(number).ifBlank { "Đang gọi" }
            val resolvedName = callerName?.trim()?.takeIf { it.isNotEmpty() }
            val displayText = when {
                dtmfDigits.isNotEmpty() -> dtmfDigits
                resolvedName != null -> resolvedName
                else -> formattedNumber
            }
            val (mainFontSize, mainLineHeight) = when {
                displayText.length > 24 -> (if (isLandscape) 19.sp else 21.sp) to (if (isLandscape) 24.sp else 26.sp)
                displayText.length > 14 -> (if (isLandscape) 23.sp else 26.sp) to (if (isLandscape) 28.sp else 31.sp)
                else -> (if (isLandscape) 28.sp else 34.sp) to (if (isLandscape) 33.sp else 40.sp)
            }
            val digitsScrollState = rememberScrollState()
            LaunchedEffect(displayText) {
                digitsScrollState.animateScrollTo(digitsScrollState.maxValue)
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = headerModifier.animateContentSize(animationSpec = tween(160))
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.72f)
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (isLandscape) 130.dp else 156.dp)
                        .verticalScroll(digitsScrollState),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = displayText,
                        fontFamily = SpaceGroteskFontFamily,
                        fontSize = mainFontSize,
                        lineHeight = mainLineHeight,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        softWrap = true,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (dtmfDigits.isNotEmpty() || resolvedName != null) {
                    Text(
                        text = formattedNumber,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }

                if (isRecording) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = IosRed.copy(alpha = 0.24f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FiberManualRecord,
                                contentDescription = null,
                                tint = IosRed,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "Ghi âm ${String.format("%02d:%02d", recSeconds / 60, recSeconds % 60)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White
                            )
                        }
                    }
                }

                // Auto-answer countdown / active audio greeting indicator & override
                when (val aaStatus = autoAnswerStatus) {
                    is AutoAnswerStatus.Countdown -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = IosGreen.copy(alpha = 0.24f)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.RecordVoiceOver,
                                    contentDescription = null,
                                    tint = IosGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Tự trả lời sau ${aaStatus.secondsRemaining}s",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White
                                )
                                TextButton(
                                    onClick = { AutoAnswerController.cancelCountdownOnly() },
                                    modifier = Modifier.testTag("in_call_cancel_auto_answer_button")
                                ) {
                                    Text(
                                        text = "Hủy",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                    is AutoAnswerStatus.PlayingGreeting -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.RecordVoiceOver,
                                        contentDescription = null,
                                        tint = IosGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        val repeatTag = if (aaStatus.totalIterations > 1) {
                                            " (Lần ${aaStatus.currentIteration}/${aaStatus.totalIterations})"
                                        } else {
                                            ""
                                        }
                                        Text(
                                            text = if (aaStatus.viaShizuku) {
                                                "Đang phát trực tiếp qua Shizuku$repeatTag"
                                            } else {
                                                "Đang phát lời chào tự động$repeatTag"
                                            },
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${aaStatus.audioName} • ${String.format(Locale.US, "%.2gx", aaStatus.speed)} • ${aaStatus.volumePercent}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.78f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = IosRed.copy(alpha = 0.85f),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable { AutoAnswerController.cancelForCurrentCall(context) }
                                            .testTag("in_call_stop_auto_answer_audio_button")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Stop,
                                                contentDescription = "Dừng phát",
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Dừng",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { aaStatus.progressFraction },
                                    color = IosGreen,
                                    trackColor = Color.White.copy(alpha = 0.2f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(50))
                                )
                            }
                        }
                    }
                    is AutoAnswerStatus.WaitingNextRepeat -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color.White.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.RecordVoiceOver,
                                    contentDescription = null,
                                    tint = IosGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Lặp lần ${aaStatus.nextIteration}/${aaStatus.totalIterations} sau ${aaStatus.secondsRemaining}s",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White
                                )
                                TextButton(
                                    onClick = { AutoAnswerController.cancelForCurrentCall(context) },
                                    modifier = Modifier.testTag("in_call_stop_repeat_wait_button")
                                ) {
                                    Text(
                                        text = "Dừng",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                    AutoAnswerStatus.WaitingForCallActive -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = IosGreen.copy(alpha = 0.22f)
                        ) {
                            Text(
                                text = "Đang tự động bắt máy...",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                    is AutoAnswerStatus.DirectInjectionFailed -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = IosRed.copy(alpha = 0.24f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Chưa phát trực tiếp vào cuộc gọi được",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Text(
                                    text = aaStatus.reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = { AutoAnswerController.playGreetingManuallyInCall(context) },
                                        modifier = Modifier.testTag("in_call_retry_direct_audio_button")
                                    ) {
                                        Text(
                                            text = "Thử lại",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                    TextButton(
                                        onClick = { AutoAnswerController.dismissDirectInjectionError() },
                                        modifier = Modifier.testTag("in_call_dismiss_direct_audio_error_button")
                                    ) {
                                        Text(
                                            text = "Đóng",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White.copy(alpha = 0.8f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    AutoAnswerStatus.Idle -> {
                        if (state == Call.STATE_ACTIVE && autoAnswerSettings.hasValidAudioFile) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { AutoAnswerController.playGreetingManuallyInCall(context) }
                                    .testTag("in_call_play_greeting_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = "Phát lời chào",
                                        tint = IosGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Phát âm thanh lời chào",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val controlsSection: @Composable (Boolean) -> Unit = { compactControls ->
            val circleSize = if (compactControls) 56.dp else 70.dp
            val dtmfKeySize = if (compactControls) 48.dp else 68.dp
            val dtmfSpacing = if (compactControls) 8.dp else 12.dp

            if (state == Call.STATE_RINGING) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (compactControls) 8.dp else 36.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IosCallActionCircle(
                        icon = Icons.Filled.CallEnd,
                        label = "Từ chối",
                        containerColor = IosRed,
                        contentColor = Color.White,
                        circleSize = circleSize,
                        onClick = { CallManager.hangup() },
                        testTag = "in_call_reject_button"
                    )
                    IosCallActionCircle(
                        icon = Icons.Filled.Call,
                        label = "Chấp nhận",
                        containerColor = IosGreen,
                        contentColor = Color.White,
                        circleSize = circleSize,
                        onClick = { CallManager.answer() },
                        testTag = "in_call_answer_button"
                    )
                }
            } else if (showKeypad) {
                // iOS Translucent In-Call T9 DTMF Keypad
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = if (compactControls) 4.dp else 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(dtmfSpacing)
                ) {
                    InCallT9Rows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            row.forEach { (digit, letters) ->
                                Box(
                                    modifier = Modifier
                                        .size(dtmfKeySize)
                                        .clip(CircleShape)
                                        .background(IosGlassCircle)
                                        .clickable { CallManager.sendDtmf(digit.first()) }
                                        .testTag("in_call_dtmf_$digit"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = digit,
                                            fontFamily = SpaceGroteskFontFamily,
                                            fontSize = if (compactControls) 20.sp else 26.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White,
                                            lineHeight = if (compactControls) 22.sp else 28.sp
                                        )
                                        if (letters.isNotEmpty()) {
                                            Text(
                                                text = letters,
                                                fontSize = if (compactControls) 8.sp else 9.sp,
                                                letterSpacing = 1.sp,
                                                color = Color.White.copy(alpha = 0.72f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(if (compactControls) 2.dp else 6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Spacer(modifier = Modifier.size(if (compactControls) 52.dp else 64.dp))

                        Box(
                            modifier = Modifier
                                .size(if (compactControls) 52.dp else 68.dp)
                                .clip(CircleShape)
                                .background(IosRed)
                                .clickable { CallManager.hangup() }
                                .testTag("in_call_hangup_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CallEnd,
                                contentDescription = "Kết thúc",
                                tint = Color.White,
                                modifier = Modifier.size(if (compactControls) 26.dp else 32.dp)
                            )
                        }

                        TextButton(
                            onClick = { showKeypad = false },
                            modifier = Modifier.size(if (compactControls) 52.dp else 64.dp)
                        ) {
                            Text(
                                text = "Ẩn",
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White
                            )
                        }
                    }
                }
            } else {
                // Iconic iOS 17/18 2x3 Bottom Control Grid
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = if (compactControls) 4.dp else 28.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compactControls) 12.dp else 22.dp)
                ) {
                    // Row 1: Loa ngoài | Ghi âm | Tắt tiếng
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        IosCallActionCircle(
                            icon = Icons.AutoMirrored.Filled.VolumeUp,
                            label = "Loa ngoài",
                            containerColor = if (isSpeakerOn) Color.White else IosGlassCircle,
                            contentColor = if (isSpeakerOn) Color(0xFF111318) else Color.White,
                            circleSize = circleSize,
                            onClick = { CallManager.toggleSpeaker() },
                            testTag = "in_call_speaker_button"
                        )
                        IosCallActionCircle(
                            icon = if (isRecording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                            label = if (isRecording) "Dừng ghi" else "Ghi âm",
                            containerColor = if (isRecording) IosRed else IosGlassCircle,
                            contentColor = if (isRecording) Color.White else IosRed,
                            circleSize = circleSize,
                            onClick = {
                                if (isRecording) {
                                    CallRecorder.stopRecording()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        CallRecorder.startRecording(context, number)
                                    } else {
                                        recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            testTag = "in_call_record_button"
                        )
                        IosCallActionCircle(
                            icon = if (isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            label = "Tắt tiếng",
                            containerColor = if (isMuted) Color.White else IosGlassCircle,
                            contentColor = if (isMuted) Color(0xFF111318) else Color.White,
                            circleSize = circleSize,
                            onClick = { CallManager.toggleMute() },
                            testTag = "in_call_mute_button"
                        )
                    }

                    // Row 2: Giữ máy | Kết thúc (Red) | Bàn phím
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        IosCallActionCircle(
                            icon = Icons.Filled.Pause,
                            label = "Giữ máy",
                            containerColor = if (isOnHold) Color.White else IosGlassCircle,
                            contentColor = if (isOnHold) Color(0xFF111318) else Color.White,
                            circleSize = circleSize,
                            onClick = { CallManager.toggleHold() },
                            testTag = "in_call_hold_button"
                        )
                        IosCallActionCircle(
                            icon = Icons.Filled.CallEnd,
                            label = "Kết thúc",
                            containerColor = IosRed,
                            contentColor = Color.White,
                            circleSize = circleSize,
                            onClick = { CallManager.hangup() },
                            testTag = "in_call_hangup_button"
                        )
                        IosCallActionCircle(
                            icon = Icons.Filled.Dialpad,
                            label = "Bàn phím",
                            containerColor = IosGlassCircle,
                            contentColor = Color.White,
                            circleSize = circleSize,
                            onClick = { showKeypad = true },
                            testTag = "in_call_keypad_button"
                        )
                    }
                }
            }
        }

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    headerSection(Modifier.fillMaxWidth())
                }
                Box(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    controlsSection(true)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                headerSection(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = if (isCompactHeight) 8.dp else 28.dp)
                )
                controlsSection(isCompactHeight)
            }
        }
    }
}

@Composable
private fun IosCallActionCircle(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    circleSize: androidx.compose.ui.unit.Dp = 70.dp,
    onClick: () -> Unit,
    testTag: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (circleSize < 64.dp) 5.dp else 8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(circleSize)
                .clip(CircleShape)
                .background(containerColor)
                .clickable(onClick = onClick)
                .testTag(testTag),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(if (circleSize < 64.dp) 24.dp else 30.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
