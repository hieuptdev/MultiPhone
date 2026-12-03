package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CallRecord
import com.example.data.T9Matcher
import com.example.telecom.SimAccountOption
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.Sim2Blue
import com.example.ui.theme.SpaceGroteskFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallDetailSheet(
    record: CallRecord,
    showOdooPush: Boolean = false,
    canDelete: Boolean = true,
    deviceName: String? = null,
    historyCountForNumber: Int = 0,
    availableSims: List<SimAccountOption> = emptyList(),
    onDismiss: () -> Unit,
    onCallBack: () -> Unit,
    onCallBackWithSim: ((SimAccountOption) -> Unit)? = null,
    onViewFullHistory: (() -> Unit)? = null,
    onSaveContact: () -> Unit,
    onPushToOdoo: () -> Unit = {},
    onLoadToKeypad: () -> Unit,
    onCopyNumber: () -> Unit,
    onDelete: () -> Unit,
    onDeleteAllForNumber: () -> Unit = onDelete
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val displayTitle = record.contactName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.unknown_caller)
    val formattedNumber = T9Matcher.formatPhoneNumber(record.phoneNumber)
    val (typeIcon, typeColor) = callTypeIconAndColor(record.callType)
    val avatarColor = avatarColorFor(displayTitle)
    val initial = displayTitle.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"
    var showDeleteConfirm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(avatarColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = initial,
                        fontFamily = SpaceGroteskFontFamily,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = avatarColor
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = formattedNumber,
                        fontFamily = SpaceGroteskFontFamily,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Metadata Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DetailRow(
                        label = "Loại cuộc gọi",
                        value = record.callType.labelVi,
                        valueColor = typeColor,
                        leadingIcon = {
                            Icon(
                                imageVector = typeIcon,
                                contentDescription = null,
                                tint = typeColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DetailRow(
                        label = "Thời gian",
                        value = formatFullDateTime(record.timestamp)
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DetailRow(
                        label = "Thời lượng",
                        value = formatDuration(record.durationSeconds, record.callType)
                    )
                    if (record.simSlot != null || !record.simLabel.isNullOrBlank()) {
                        val simTint = record.simSlot?.let { simBadgeColor(it) }
                            ?: MaterialTheme.colorScheme.primary
                        val simText = record.simLabel?.takeIf { it.isNotBlank() }
                            ?: record.simSlot?.let { "SIM $it" }.orEmpty()
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailRow(
                            label = "SIM sử dụng",
                            value = simText,
                            valueColor = simTint,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.SimCard,
                                    contentDescription = null,
                                    tint = simTint,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DetailRow(
                        label = if (deviceName != null) "Thiết bị đồng bộ" else "Nguồn nhật ký",
                        value = deviceName ?: if (record.isFromSystemLog) "Nhật ký hệ thống" else "Lịch sử T9 Dialer"
                    )
                }
            }

            // Primary Action: Adaptive Call Back (Dual-SIM buttons if 2 SIMs, or single existing SIM)
            val detectedSims = remember(availableSims) {
                availableSims.distinctBy { it.slotIndex }.sortedBy { it.slotIndex }
            }
            if (detectedSims.size >= 2 && onCallBackWithSim != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    detectedSims.take(2).forEach { sim ->
                        val slotNum = sim.slotIndex + 1
                        val simColor = if (slotNum == 2) Sim2Blue else Sim1Green
                        Button(
                            onClick = { onCallBackWithSim(sim) },
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp)
                                .testTag("detail_call_back_sim${slotNum}_button"),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = simColor,
                                contentColor = Color.White
                            )
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Call,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "SIM $slotNum",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    text = sim.carrierName,
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else {
                val singleSim = detectedSims.firstOrNull()
                val singleSlotNum = singleSim?.let { it.slotIndex + 1 }
                val singleBg = when (singleSlotNum) {
                    1 -> Sim1Green
                    2 -> Sim2Blue
                    else -> MaterialTheme.colorScheme.primary
                }
                val singleFg = if (singleSlotNum != null) Color.White else MaterialTheme.colorScheme.onPrimary
                Button(
                    onClick = {
                        if (singleSim != null && onCallBackWithSim != null) {
                            onCallBackWithSim(singleSim)
                        } else {
                            onCallBack()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("detail_call_back_button"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = singleBg,
                        contentColor = singleFg
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (singleSim != null) {
                            "Gọi lại • SIM $singleSlotNum (${singleSim.carrierName})"
                        } else {
                            stringResource(R.string.call_back)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Full call history for this number (date/month & duration of every call)
            if (onViewFullHistory != null) {
                FilledTonalButton(
                    onClick = onViewFullHistory,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_full_history_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (historyCountForNumber > 0) {
                            "Lịch sử toàn bộ cuộc gọi ($historyCountForNumber)"
                        } else {
                            "Lịch sử toàn bộ cuộc gọi"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Save to Contacts action (for both unsaved and saved called numbers)
            FilledTonalButton(
                onClick = onSaveContact,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("detail_save_contact_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.PersonAdd,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (record.contactName.isNullOrBlank()) {
                        "Lưu số này vào danh bạ"
                    } else {
                        "Lưu vào danh bạ"
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }

            if (showOdooPush) {
                FilledTonalButton(
                    onClick = onPushToOdoo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_push_odoo_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.CloudUpload,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Nhập lên Odoo",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Secondary Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onLoadToKeypad,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_load_t9_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Dialpad,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Nhập T9", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onCopyNumber,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_copy_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Sao chép", style = MaterialTheme.typography.labelLarge)
                }
            }

            // Delete call history option (supports both system CallLog and local history)
            if (canDelete) {
                TextButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_delete_button"),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Xóa số này khỏi lịch sử",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            icon = {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    text = "Xóa lịch sử cuộc gọi",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Chọn cách xóa cho số $formattedNumber khỏi lịch sử cuộc gọi trên máy:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            showDeleteConfirm = false
                            onDeleteAllForNumber()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("detail_delete_all_number_confirm_button")
                    ) {
                        Text(
                            text = "Xóa tất cả lịch sử của số này",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            showDeleteConfirm = false
                            onDelete()
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("detail_delete_single_confirm_button")
                    ) {
                        Text(
                            text = "Chỉ xóa cuộc gọi này",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("detail_delete_cancel_button")
                ) {
                    Text("Hủy")
                }
            }
        )
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            leadingIcon?.invoke()
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = valueColor
            )
        }
    }
}
