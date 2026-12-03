package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.telecom.SimAccountOption
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.Sim2Blue
import com.example.ui.theme.SpaceGroteskFontFamily

private data class T9KeySpec(
    val digit: String,
    val letters: String,
    val longPressChar: String? = null,
    val isSymbol: Boolean = false
)

// Authentic iOS dial pad mapping (clean blank sub-label on 1, '+' under 0)
private val T9Rows = listOf(
    listOf(
        T9KeySpec("1", ""),
        T9KeySpec("2", "ABC"),
        T9KeySpec("3", "DEF")
    ),
    listOf(
        T9KeySpec("4", "GHI"),
        T9KeySpec("5", "JKL"),
        T9KeySpec("6", "MNO")
    ),
    listOf(
        T9KeySpec("7", "PQRS"),
        T9KeySpec("8", "TUV"),
        T9KeySpec("9", "WXYZ")
    ),
    listOf(
        T9KeySpec("*", "", isSymbol = true),
        T9KeySpec("0", "+", longPressChar = "+"),
        T9KeySpec("#", "", isSymbol = true)
    )
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun T9Keypad(
    canCall: Boolean,
    hasDigits: Boolean,
    availableSims: List<SimAccountOption> = emptyList(),
    onKeyPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onClearAll: () -> Unit,
    onCallClick: () -> Unit,
    onCallWithSim: ((SimAccountOption?) -> Unit)? = null,
    compact: Boolean = false,
    reserveLeftFabSlot: Boolean = !compact,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val detectedSims = remember(availableSims) {
        availableSims.distinctBy { it.slotIndex }.sortedBy { it.slotIndex }
    }

    val containerShape = if (compact) {
        RoundedCornerShape(24.dp)
    } else {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    }
    val horizontalPad = if (compact) 12.dp else 20.dp
    val topPad = if (compact) 10.dp else 18.dp
    val bottomPad = if (compact) 14.dp else 20.dp
    val rowSpacing = if (compact) 8.dp else 14.dp
    val bottomControlHeight = if (compact) 48.dp else 54.dp

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = containerShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = if (compact) 6.dp else 12.dp,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!compact) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    thickness = 0.5.dp
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = horizontalPad,
                        end = horizontalPad,
                        top = topPad,
                        bottom = bottomPad
                    ),
                verticalArrangement = Arrangement.spacedBy(rowSpacing),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // iOS-style centered 3x4 circular keypad grid
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = if (compact) 280.dp else 312.dp),
                    verticalArrangement = Arrangement.spacedBy(rowSpacing),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    T9Rows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            row.forEach { spec ->
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    IosDialKeyButton(
                                        spec = spec,
                                        compact = compact,
                                        onPress = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onKeyPress(spec.digit)
                                        },
                                        onLongPress = spec.longPressChar?.let { lp ->
                                            {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onKeyPress(lp)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(if (compact) 2.dp else 4.dp))

                // Bottom Action Row:
                // [Optional Fixed Left Hide-Keypad Slot] | [SIM 1 Green / SIM 2 Blue Capsule] | [Auto-hiding Backspace]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)
                ) {
                    if (reserveLeftFabSlot) {
                        // Reserved slot aligned 1:1 with the fixed circular bottom-left toggle button
                        Spacer(modifier = Modifier.width(bottomControlHeight))
                    }

                    // Adaptive Call Capsule:
                    // - 2 active SIMs: Dual-SIM split capsule (SIM 1 Green / SIM 2 Blue)
                    // - 1 active SIM: Single call button for ONLY the existing SIM (SIM 1 or SIM 2)
                    // - 0 active SIMs: Single clean Gọi button
                    val simContentColor = Color.White

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(bottomControlHeight),
                        shape = CircleShape,
                        shadowElevation = if (canCall) 4.dp else 1.dp,
                        color = Color.Transparent
                    ) {
                        when {
                            detectedSims.size >= 2 -> {
                                val firstSim = detectedSims[0]
                                val secondSim = detectedSims[1]
                                val firstSlotNum = firstSim.slotIndex + 1
                                val secondSlotNum = secondSim.slotIndex + 1
                                val firstBaseColor = if (firstSlotNum == 2) Sim2Blue else Sim1Green
                                val secondBaseColor = if (secondSlotNum == 1) Sim1Green else Sim2Blue
                                val firstBg = if (canCall) firstBaseColor else firstBaseColor.copy(alpha = 0.55f)
                                val secondBg = if (canCall) secondBaseColor else secondBaseColor.copy(alpha = 0.55f)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SimHalfCallButton(
                                        simTitle = "SIM $firstSlotNum",
                                        carrierName = firstSim.carrierName,
                                        enabled = canCall,
                                        compact = compact,
                                        backgroundColor = firstBg,
                                        contentColor = simContentColor,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (onCallWithSim != null) onCallWithSim(firstSim) else onCallClick()
                                        },
                                        testTag = "t9_call_sim${firstSlotNum}_button",
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    )

                                    Box(
                                        modifier = Modifier
                                            .width(1.5.dp)
                                            .fillMaxHeight()
                                            .background(Color.White.copy(alpha = 0.35f))
                                    )

                                    SimHalfCallButton(
                                        simTitle = "SIM $secondSlotNum",
                                        carrierName = secondSim.carrierName,
                                        enabled = canCall,
                                        compact = compact,
                                        backgroundColor = secondBg,
                                        contentColor = simContentColor,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (onCallWithSim != null) onCallWithSim(secondSim) else onCallClick()
                                        },
                                        testTag = "t9_call_sim${secondSlotNum}_button",
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    )
                                }
                            }

                            detectedSims.size == 1 -> {
                                val onlySim = detectedSims.first()
                                val slotNum = onlySim.slotIndex + 1
                                val baseColor = if (slotNum == 2) Sim2Blue else Sim1Green
                                val bg = if (canCall) baseColor else baseColor.copy(alpha = 0.55f)

                                SimHalfCallButton(
                                    simTitle = "SIM $slotNum",
                                    carrierName = onlySim.carrierName,
                                    enabled = canCall,
                                    compact = compact,
                                    backgroundColor = bg,
                                    contentColor = simContentColor,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (onCallWithSim != null) onCallWithSim(onlySim) else onCallClick()
                                    },
                                    testTag = "t9_call_sim${slotNum}_button",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                )
                            }

                            else -> {
                                val bg = if (canCall) Sim1Green else Sim1Green.copy(alpha = 0.55f)
                                SimHalfCallButton(
                                    simTitle = stringResource(R.string.call_action),
                                    carrierName = "",
                                    enabled = canCall,
                                    compact = compact,
                                    backgroundColor = bg,
                                    contentColor = simContentColor,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onCallClick()
                                    },
                                    testTag = "t9_call_single_button",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                )
                            }
                        }
                    }

                    // Right Backspace slot: keeps symmetrical iOS alignment and hides automatically when empty
                    Box(
                        modifier = Modifier.size(bottomControlHeight),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = hasDigits,
                            enter = fadeIn(tween(130)) + scaleIn(tween(130), initialScale = 0.82f),
                            exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.82f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .combinedClickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = ripple(bounded = true),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onBackspace()
                                        },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onClearAll()
                                        }
                                    )
                                    .testTag("t9_backspace_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Backspace,
                                    contentDescription = stringResource(R.string.delete_digit),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(if (compact) 22.dp else 24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SimHalfCallButton(
    simTitle: String,
    carrierName: String,
    enabled: Boolean,
    compact: Boolean,
    backgroundColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(backgroundColor)
            .combinedClickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = contentColor),
                onClick = onClick
            )
            .padding(horizontal = if (compact) 4.dp else 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Call,
                    contentDescription = simTitle,
                    tint = contentColor,
                    modifier = Modifier.size(if (compact) 13.dp else 14.dp)
                )
                Text(
                    text = simTitle,
                    fontSize = if (compact) 12.sp else 13.sp,
                    lineHeight = if (compact) 14.sp else 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 1
                )
            }
            if (carrierName.isNotBlank()) {
                Text(
                    text = carrierName,
                    fontSize = if (compact) 9.sp else 10.sp,
                    lineHeight = if (compact) 11.sp else 12.sp,
                    color = contentColor.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IosDialKeyButton(
    spec: T9KeySpec,
    compact: Boolean,
    onPress: () -> Unit,
    onLongPress: (() -> Unit)?
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 700f),
        label = "ios_key_scale_${spec.digit}"
    )

    val restBg = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f)
    val pressedBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val bgColor by animateColorAsState(
        targetValue = if (isPressed) pressedBg else restBg,
        animationSpec = tween(durationMillis = if (isPressed) 45 else 180),
        label = "ios_key_bg_${spec.digit}"
    )

    val keySize = if (compact) 50.dp else 74.dp

    Box(
        modifier = Modifier
            .scale(scale)
            .size(keySize)
            .clip(CircleShape)
            .background(bgColor)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onPress,
                onLongClick = onLongPress
            )
            .testTag("t9_key_${spec.digit}"),
        contentAlignment = Alignment.Center
    ) {
        if (spec.isSymbol) {
            Text(
                text = spec.digit,
                fontFamily = SpaceGroteskFontFamily,
                fontSize = if (compact) {
                    if (spec.digit == "*") 24.sp else 20.sp
                } else {
                    if (spec.digit == "*") 36.sp else 28.sp
                },
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = if (compact) 24.sp else 36.sp
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = spec.digit,
                    fontFamily = SpaceGroteskFontFamily,
                    fontSize = if (compact) 21.sp else 32.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = if (compact) 22.sp else 34.sp
                )
                Text(
                    text = spec.letters.ifEmpty { " " },
                    fontSize = if (compact) 8.sp else 10.sp,
                    lineHeight = if (compact) 9.sp else 12.sp,
                    letterSpacing = if (spec.letters == "+") 0.sp else 1.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 1
                )
            }
        }
    }
}
