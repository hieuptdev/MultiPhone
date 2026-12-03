package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.T9Matcher
import com.example.telecom.SimAccountOption
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.Sim2Blue
import com.example.ui.theme.SpaceGroteskFontFamily

/**
 * Clean Material 3 SIM chooser shown when placing a call from Call History on a Dual-SIM device.
 * Supports both touch taps and hardware keypad shortcuts (1 / 2 or D-pad + Enter).
 */
@Composable
fun SimPickerDialog(
    phoneNumber: String,
    contactName: String?,
    availableSims: List<SimAccountOption>,
    preferredSimSlot: Int? = null,
    onSelectSim: (SimAccountOption) -> Unit,
    onDismiss: () -> Unit
) {
    val orderedSims = remember(availableSims) {
        availableSims.distinctBy { it.slotIndex }.sortedBy { it.slotIndex }
    }
    val formattedNumber = remember(phoneNumber) {
        T9Matcher.formatPhoneNumber(phoneNumber)
    }
    val headerTitle = contactName?.takeIf { it.isNotBlank() } ?: formattedNumber

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (keyEvent.key) {
                        Key.One, Key.NumPad1 -> {
                            orderedSims.firstOrNull { it.slotIndex == 0 }?.let {
                                onSelectSim(it)
                                return@onPreviewKeyEvent true
                            }
                        }
                        Key.Two, Key.NumPad2 -> {
                            orderedSims.firstOrNull { it.slotIndex == 1 }?.let {
                                onSelectSim(it)
                                return@onPreviewKeyEvent true
                            }
                        }
                        else -> Unit
                    }
                    false
                }
                .testTag("history_sim_picker_dialog"),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Chọn SIM để gọi",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (!contactName.isNullOrBlank()) {
                            "$headerTitle • $formattedNumber"
                        } else {
                            formattedNumber
                        },
                        fontFamily = SpaceGroteskFontFamily,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                orderedSims.forEach { sim ->
                    val slotNum = sim.slotIndex + 1
                    val accentColor = if (slotNum == 2) Sim2Blue else Sim1Green
                    val isRecentSim = preferredSimSlot != null && preferredSimSlot == slotNum
                    var isRowFocused by remember { mutableStateOf(false) }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .onFocusChanged { isRowFocused = it.hasFocus }
                            .clickable { onSelectSim(sim) }
                            .testTag("sim_picker_option_sim$slotNum"),
                        shape = RoundedCornerShape(18.dp),
                        color = if (isRowFocused) {
                            accentColor.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(
                            width = if (isRowFocused || isRecentSim) 1.5.dp else 1.dp,
                            color = if (isRowFocused) {
                                accentColor
                            } else if (isRecentSim) {
                                accentColor.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(accentColor.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SimCard,
                                    contentDescription = "SIM $slotNum",
                                    tint = accentColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "SIM $slotNum",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (isRecentSim) {
                                        Box(
                                            modifier = Modifier
                                                .background(accentColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "Cuộc gọi này",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = accentColor,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = sim.carrierName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(accentColor),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Call,
                                    contentDescription = "Gọi bằng SIM $slotNum",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("sim_picker_cancel_button")
                    ) {
                        Text(
                            text = "Hủy",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}
