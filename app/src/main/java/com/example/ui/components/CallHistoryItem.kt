package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CallRecord
import com.example.data.CallType
import com.example.data.ContactItem
import com.example.data.T9Matcher
import com.example.sync.CloudCallRecord
import com.example.ui.theme.AmberRejected
import com.example.ui.theme.AvatarColors
import com.example.ui.theme.CoralMissed
import com.example.ui.theme.Sim1Green
import com.example.ui.theme.Sim2Blue
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.viewmodel.HistoryListEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val DeviceBadgeShape = RoundedCornerShape(8.dp)

private val ShortTimeFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
}

private val FullDateTimeFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss • dd/MM/yyyy", Locale.getDefault())
}

@Immutable
data class PhoneCallStats(
    val outgoingCount: Int = 0,
    val incomingCount: Int = 0
)

private fun Modifier.flatCardBackground(
    fillColor: Color,
    borderColor: Color,
    borderWidthDp: Float = 0.8f
): Modifier = drawBehind {
    val radiusPx = 18.dp.toPx()
    val corner = CornerRadius(radiusPx, radiusPx)
    drawRoundRect(color = fillColor, cornerRadius = corner)
    drawRoundRect(
        color = borderColor,
        cornerRadius = corner,
        style = Stroke(width = borderWidthDp.dp.toPx())
    )
}

@Composable
fun CallHistoryItem(
    row: HistoryListEntry.CallRow,
    onOpenDetail: (CallRecord) -> Unit,
    onCallBack: (String, String?, Int?) -> Unit,
    onFocused: ((String, String?, Int?) -> Unit)? = null,
    modifier: Modifier = Modifier,
    callBackDescription: String = stringResource(R.string.call_back)
) {
    val record = row.record
    val avatarColor = avatarColorFor(row.avatarSeed)
    val (typeIcon, typeColor) = callTypeIconAndColor(record.callType)
    var isCursorFocused by remember { mutableStateOf(false) }

    CallHistoryItemContent(
        recordId = record.id,
        displayTitle = row.displayTitle,
        subtitleNumber = row.subtitleNumber,
        isNumberTitle = row.isNumberTitle,
        callType = record.callType,
        typeIcon = typeIcon,
        typeColor = typeColor,
        initial = row.initial,
        avatarColor = avatarColor,
        timeText = row.timeText,
        durationText = row.durationText,
        statsText = row.statsText,
        simSlot = record.simSlot,
        simLabel = record.simLabel,
        isFocused = isCursorFocused,
        callBackDescription = callBackDescription,
        onItemClick = { onOpenDetail(record) },
        onCallClick = { onCallBack(record.phoneNumber, record.contactName, record.simSlot) },
        modifier = modifier.onFocusChanged { focusState ->
            isCursorFocused = focusState.hasFocus
            if (focusState.hasFocus) {
                onFocused?.invoke(record.phoneNumber, record.contactName, record.simSlot)
            }
        }
    )
}

@Composable
fun CallHistoryItem(
    record: CallRecord,
    groupCount: Int = 1,
    stats: PhoneCallStats = PhoneCallStats(),
    isFocused: Boolean = false,
    onItemClick: () -> Unit,
    onCallClick: () -> Unit,
    modifier: Modifier = Modifier,
    callBackDescription: String = stringResource(R.string.call_back)
) {
    val isNumberTitle = record.contactName.isNullOrBlank()
    val formattedPhone = remember(record.phoneNumber) {
        T9Matcher.formatPhoneNumber(record.phoneNumber)
    }
    val baseTitle = if (isNumberTitle) formattedPhone else record.contactName!!
    val displayTitle = if (groupCount > 1) "$baseTitle ($groupCount)" else baseTitle
    val subtitleNumber = if (!isNumberTitle) formattedPhone else record.callType.labelVi
    val avatarColor = avatarColorFor(baseTitle)
    val initial = baseTitle.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"
    val (typeIcon, typeColor) = callTypeIconAndColor(record.callType)
    val timeText = remember(record.timestamp) { formatTimeShort(record.timestamp) }
    val durationText = remember(record.durationSeconds, record.callType) {
        formatDuration(record.durationSeconds, record.callType)
    }
    val statsText = if (stats.outgoingCount > 0 || stats.incomingCount > 0) {
        "Gọi: ${stats.outgoingCount} • Nhận: ${stats.incomingCount}"
    } else {
        null
    }

    CallHistoryItemContent(
        recordId = record.id,
        displayTitle = displayTitle,
        subtitleNumber = subtitleNumber,
        isNumberTitle = isNumberTitle,
        callType = record.callType,
        typeIcon = typeIcon,
        typeColor = typeColor,
        initial = initial,
        avatarColor = avatarColor,
        timeText = timeText,
        durationText = durationText,
        statsText = statsText,
        simSlot = record.simSlot,
        simLabel = record.simLabel,
        isFocused = isFocused,
        callBackDescription = callBackDescription,
        onItemClick = onItemClick,
        onCallClick = onCallClick,
        modifier = modifier
    )
}

@Composable
private fun CallHistoryItemContent(
    recordId: Long,
    displayTitle: String,
    subtitleNumber: String,
    isNumberTitle: Boolean,
    callType: CallType,
    typeIcon: ImageVector,
    typeColor: Color,
    initial: String,
    avatarColor: Color,
    timeText: String,
    durationText: String,
    statsText: String?,
    simSlot: Int?,
    simLabel: String?,
    isFocused: Boolean,
    callBackDescription: String,
    onItemClick: () -> Unit,
    onCallClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val cardColor = if (isFocused) {
        colorScheme.primaryContainer.copy(alpha = 0.72f)
    } else {
        colorScheme.surfaceContainerLow
    }
    val borderColor = if (isFocused) {
        colorScheme.primary
    } else {
        colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    // Zero-clip single-pass GPU card for locked 120Hz scrolling
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("call_history_item_$recordId")
            .flatCardBackground(
                fillColor = cardColor,
                borderColor = borderColor,
                borderWidthDp = if (isFocused) 1.8f else 0.8f
            )
            .clickable(onClick = onItemClick)
            .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(avatarColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                fontFamily = SpaceGroteskFontFamily,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = displayTitle,
                fontFamily = SpaceGroteskFontFamily,
                fontSize = if (isNumberTitle) 20.sp else 17.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                color = if (callType == CallType.MISSED) {
                    CoralMissed
                } else {
                    colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = typeIcon,
                    contentDescription = callType.labelVi,
                    tint = typeColor,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = subtitleNumber,
                    fontFamily = SpaceGroteskFontFamily,
                    fontSize = if (!isNumberTitle) 14.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = "• $timeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            val hasSimBadge = (simSlot != null && simSlot > 0) || !simLabel.isNullOrBlank()
            if (hasSimBadge) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SimBadgePill(
                        simSlot = simSlot ?: 1,
                        labelOverride = simLabel,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (durationText.isNotEmpty()) {
                        Text(
                            text = durationText,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    }
                }
                if (statsText != null) {
                    Text(
                        text = statsText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.primary,
                        maxLines = 1
                    )
                }
            } else if (durationText.isNotEmpty() || statsText != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (durationText.isNotEmpty()) {
                        Text(
                            text = durationText,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    }
                    if (statsText != null) {
                        Text(
                            text = statsText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.primary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        QuickCallButton(
            contentDescription = callBackDescription,
            testTag = "call_back_button_$recordId",
            primaryColor = colorScheme.primary,
            onPrimaryColor = colorScheme.onPrimary,
            onClick = onCallClick
        )
    }
}

@Composable
fun ContactListItem(
    row: HistoryListEntry.ContactRow,
    onSelect: (ContactItem) -> Unit,
    onCall: (String, String?) -> Unit,
    onFocused: ((String, String?, Int?) -> Unit)? = null,
    modifier: Modifier = Modifier,
    callActionDescription: String = stringResource(R.string.call_action)
) {
    val contact = row.contact
    val avatarColor = avatarColorFor(contact.name)
    val colorScheme = MaterialTheme.colorScheme
    var isCursorFocused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                isCursorFocused = focusState.hasFocus
                if (focusState.hasFocus) {
                    onFocused?.invoke(contact.phoneNumber, contact.name, null)
                }
            }
            .testTag("contact_item_${contact.id}_${contact.normalizedNumber}")
            .flatCardBackground(
                fillColor = if (isCursorFocused) {
                    colorScheme.primaryContainer.copy(alpha = 0.72f)
                } else {
                    colorScheme.surfaceContainerLow
                },
                borderColor = if (isCursorFocused) {
                    colorScheme.primary
                } else {
                    colorScheme.outlineVariant.copy(alpha = 0.45f)
                },
                borderWidthDp = if (isCursorFocused) 1.8f else 0.8f
            )
            .clickable { onSelect(contact) }
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(avatarColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = row.initial,
                fontFamily = SpaceGroteskFontFamily,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = contact.name,
                fontFamily = SpaceGroteskFontFamily,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = row.formattedNumber,
                fontFamily = SpaceGroteskFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        QuickCallButton(
            contentDescription = callActionDescription,
            testTag = "contact_call_button_${contact.id}",
            primaryColor = colorScheme.primary,
            onPrimaryColor = colorScheme.onPrimary,
            onClick = { onCall(contact.phoneNumber, contact.name) }
        )
    }
}

@Composable
fun CloudCallHistoryItem(
    record: CloudCallRecord,
    showOdooPush: Boolean = false,
    onCall: (String, String?) -> Unit,
    onSaveContact: (String, String?) -> Unit,
    onPushToOdoo: ((String, String?) -> Unit)? = null,
    onOpenDetail: ((CloudCallRecord) -> Unit)? = null,
    onFocused: ((String, String?, Int?) -> Unit)? = null,
    modifier: Modifier = Modifier,
    callBackDescription: String = stringResource(R.string.call_back)
) {
    val isNumberTitle = record.contactName.isNullOrBlank()
    val displayTitle = if (isNumberTitle) record.formattedNumber else record.contactName!!
    val subtitleNumber = if (!isNumberTitle) record.formattedNumber else record.callType.labelVi
    val avatarColor = avatarColorFor(displayTitle)
    val deviceBadgeColor = avatarColorFor(record.deviceName)
    val (typeIcon, typeColor) = callTypeIconAndColor(record.callType)
    val colorScheme = MaterialTheme.colorScheme
    var isCursorFocused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                isCursorFocused = focusState.hasFocus
                if (focusState.hasFocus) {
                    onFocused?.invoke(record.phoneNumber, record.contactName, null)
                }
            }
            .testTag("cloud_call_item_${record.syncKey}")
            .flatCardBackground(
                fillColor = if (isCursorFocused) {
                    colorScheme.primaryContainer.copy(alpha = 0.72f)
                } else {
                    colorScheme.surfaceContainerLow
                },
                borderColor = if (isCursorFocused) {
                    colorScheme.primary
                } else {
                    colorScheme.outlineVariant.copy(alpha = 0.45f)
                },
                borderWidthDp = if (isCursorFocused) 1.8f else 0.8f
            )
            .clickable {
                if (onOpenDetail != null) {
                    onOpenDetail(record)
                } else {
                    onSaveContact(record.phoneNumber, record.contactName)
                }
            }
            .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(avatarColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = record.initial,
                fontFamily = SpaceGroteskFontFamily,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier
                    .background(deviceBadgeColor.copy(alpha = 0.16f), DeviceBadgeShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Smartphone,
                    contentDescription = null,
                    tint = deviceBadgeColor,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = record.deviceName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = deviceBadgeColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = displayTitle,
                fontFamily = SpaceGroteskFontFamily,
                fontSize = if (isNumberTitle) 19.sp else 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                color = if (record.callType == CallType.MISSED) {
                    CoralMissed
                } else {
                    colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = typeIcon,
                    contentDescription = record.callType.labelVi,
                    tint = typeColor,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = subtitleNumber,
                    fontFamily = SpaceGroteskFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (record.formattedTime.isNotBlank()) {
                    Text(
                        text = "• ${record.formattedTime}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (record.durationText.isNotEmpty()) {
                Text(
                    text = record.durationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1
                )
            }
        }

        if (showOdooPush && onPushToOdoo != null) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button) {
                        onPushToOdoo(record.phoneNumber, record.contactName)
                    }
                    .testTag("cloud_call_push_odoo_${record.syncKey}"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(colorScheme.tertiaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.CloudUpload,
                        contentDescription = "Nhập lên Odoo",
                        tint = colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        QuickCallButton(
            contentDescription = callBackDescription,
            testTag = "cloud_call_back_${record.syncKey}",
            primaryColor = colorScheme.primary,
            onPrimaryColor = colorScheme.onPrimary,
            onClick = { onCall(record.phoneNumber, record.contactName) }
        )
    }
}

@Composable
private fun QuickCallButton(
    contentDescription: String,
    testTag: String,
    primaryColor: Color,
    onPrimaryColor: Color,
    onClick: () -> Unit
) {
    // 48dp accessible touch target with zero clip layers
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(primaryColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Call,
                contentDescription = contentDescription,
                tint = onPrimaryColor,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun simBadgeColor(simSlot: Int): Color = when (simSlot) {
    1 -> Sim1Green
    2 -> Sim2Blue
    else -> MaterialTheme.colorScheme.secondary
}

@Composable
fun SimBadgePill(
    simSlot: Int,
    labelOverride: String? = null,
    modifier: Modifier = Modifier
) {
    val badgeColor = simBadgeColor(simSlot)
    val badgeText = labelOverride?.takeIf { it.isNotBlank() } ?: "SIM $simSlot"
    Row(
        modifier = modifier
            .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.SimCard,
            contentDescription = null,
            tint = badgeColor,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = badgeText,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = badgeColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun callTypeIconAndColor(type: CallType): Pair<ImageVector, Color> = when (type) {
    CallType.INCOMING -> Icons.AutoMirrored.Filled.CallReceived to MaterialTheme.colorScheme.tertiary
    CallType.OUTGOING -> Icons.AutoMirrored.Filled.CallMade to MaterialTheme.colorScheme.primary
    CallType.MISSED -> Icons.AutoMirrored.Filled.CallMissed to MaterialTheme.colorScheme.error
    CallType.REJECTED -> Icons.Filled.Block to AmberRejected
}

fun avatarColorFor(seed: String): Color {
    val index = abs(seed.hashCode()) % AvatarColors.size
    return AvatarColors[index]
}

fun formatTimeShort(timestamp: Long): String {
    return ShortTimeFormatter.get()!!.format(Date(timestamp))
}

fun formatFullDateTime(timestamp: Long): String {
    return FullDateTimeFormatter.get()!!.format(Date(timestamp))
}

fun formatDuration(seconds: Long, type: CallType): String {
    if (type == CallType.MISSED) return "Không trả lời"
    if (type == CallType.REJECTED) return "Đã từ chối"
    if (seconds <= 0L) return "0 giây"
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return when {
        hours > 0 -> "${hours}g ${minutes}p ${secs}s"
        minutes > 0 -> "${minutes} phút ${secs} giây"
        else -> "$secs giây"
    }
}
