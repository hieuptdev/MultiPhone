package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.CallRecord
import com.example.data.CallType
import com.example.data.T9Matcher
import com.example.ui.theme.AmberRejected
import com.example.ui.theme.CoralMissed
import com.example.ui.theme.SpaceGroteskFontFamily
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Immutable
data class FullCallHistoryEntry(
    val key: String,
    val phoneNumber: String,
    val contactName: String?,
    val callType: CallType,
    val timestamp: Long,
    val durationSeconds: Long,
    val deviceName: String? = null,
    val simSlot: Int? = null,
    val simLabel: String? = null,
    val sourceRecord: CallRecord? = null
)

private enum class FullHistoryTypeFilter(val labelVi: String, val type: CallType?) {
    ALL("Tất cả", null),
    OUTGOING("Gọi đi", CallType.OUTGOING),
    INCOMING("Gọi đến", CallType.INCOMING),
    MISSED("Gọi nhỡ", CallType.MISSED),
    REJECTED("Từ chối", CallType.REJECTED)
}

@Immutable
private sealed interface FullHistoryListRow {
    val key: String

    @Immutable
    data class DayHeader(
        override val key: String,
        val dateLabel: String,
        val callCount: Int,
        val totalDurationSeconds: Long
    ) : FullHistoryListRow

    @Immutable
    data class CallEntryRow(
        override val key: String,
        val entry: FullCallHistoryEntry,
        val formattedNumber: String,
        val displayTitle: String,
        val isNumberTitle: Boolean,
        val dateText: String,
        val timeText: String,
        val durationText: String
    ) : FullHistoryListRow
}

@Immutable
private data class MonthOption(
    val key: String,
    val label: String,
    val count: Int
)

private val DayMonthYearFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
}

private val TimeWithSecondsFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
}

private val MonthKeyFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM", Locale.US)
}

private val MonthDisplayFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM/yyyy", Locale.getDefault())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullCallHistorySheet(
    title: String,
    subtitle: String?,
    entries: List<FullCallHistoryEntry>,
    isPerNumberMode: Boolean,
    onDismiss: () -> Unit,
    onCallBack: (String, String?) -> Unit,
    onSelectEntry: ((FullCallHistoryEntry) -> Unit)? = null,
    onDeleteRecord: ((CallRecord) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTypeFilter by remember { mutableStateOf(FullHistoryTypeFilter.ALL) }
    var selectedMonthKey by remember { mutableStateOf<String?>(null) }

    val sortedEntries = remember(entries) {
        entries.sortedByDescending { it.timestamp }
    }

    // Distinct months available for quick jump filtering
    val monthOptions = remember(sortedEntries) {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        val keyFmt = MonthKeyFormatter.get()!!
        val dispFmt = MonthDisplayFormatter.get()!!
        for (item in sortedEntries) {
            if (item.timestamp <= 0L) continue
            val d = Date(item.timestamp)
            val mKey = keyFmt.format(d)
            val prev = counts[mKey]
            if (prev == null) {
                counts[mKey] = "Tháng ${dispFmt.format(d)}" to 1
            } else {
                counts[mKey] = prev.first to (prev.second + 1)
            }
        }
        counts.entries.map { (k, pair) ->
            MonthOption(key = k, label = pair.first, count = pair.second)
        }
    }

    // Reset selected month if it no longer exists (e.g. after deletions)
    LaunchedEffect(monthOptions) {
        if (selectedMonthKey != null && monthOptions.none { it.key == selectedMonthKey }) {
            selectedMonthKey = null
        }
    }

    val monthFilteredEntries = remember(sortedEntries, selectedMonthKey) {
        val targetMonth = selectedMonthKey
        if (targetMonth == null) {
            sortedEntries
        } else {
            val keyFmt = MonthKeyFormatter.get()!!
            sortedEntries.filter { it.timestamp > 0L && keyFmt.format(Date(it.timestamp)) == targetMonth }
        }
    }

    val typeCounts = remember(monthFilteredEntries) {
        var outgoing = 0
        var incoming = 0
        var missed = 0
        var rejected = 0
        for (item in monthFilteredEntries) {
            when (item.callType) {
                CallType.OUTGOING -> outgoing++
                CallType.INCOMING -> incoming++
                CallType.MISSED -> missed++
                CallType.REJECTED -> rejected++
            }
        }
        mapOf(
            FullHistoryTypeFilter.ALL to monthFilteredEntries.size,
            FullHistoryTypeFilter.OUTGOING to outgoing,
            FullHistoryTypeFilter.INCOMING to incoming,
            FullHistoryTypeFilter.MISSED to missed,
            FullHistoryTypeFilter.REJECTED to rejected
        )
    }

    val filteredEntries = remember(monthFilteredEntries, selectedTypeFilter) {
        val targetType = selectedTypeFilter.type
        if (targetType == null) {
            monthFilteredEntries
        } else {
            monthFilteredEntries.filter { it.callType == targetType }
        }
    }

    val summaryStats = remember(filteredEntries) {
        var totalDuration = 0L
        var outgoing = 0
        var incoming = 0
        var missed = 0
        var rejected = 0
        for (item in filteredEntries) {
            if (item.callType == CallType.OUTGOING || item.callType == CallType.INCOMING) {
                totalDuration += item.durationSeconds.coerceAtLeast(0L)
            }
            when (item.callType) {
                CallType.OUTGOING -> outgoing++
                CallType.INCOMING -> incoming++
                CallType.MISSED -> missed++
                CallType.REJECTED -> rejected++
            }
        }
        SummaryStats(
            totalCalls = filteredEntries.size,
            totalDurationSeconds = totalDuration,
            outgoingCount = outgoing,
            incomingCount = incoming,
            missedCount = missed,
            rejectedCount = rejected
        )
    }

    val displayRows = remember(filteredEntries) {
        buildUngroupedRowsByDate(filteredEntries)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            fontFamily = if (isPerNumberMode) SpaceGroteskFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("full_history_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Đóng lịch sử toàn bộ cuộc gọi",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Summary Stats Card: Total calls, Total duration, Breakdown
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Tổng số cuộc gọi",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${summaryStats.totalCalls} cuộc gọi",
                                fontFamily = SpaceGroteskFontFamily,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("full_history_total_calls_text")
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AccessTime,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Tổng thời lượng",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = formatTotalDuration(summaryStats.totalDurationSeconds),
                                fontFamily = SpaceGroteskFontFamily,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("full_history_total_duration_text")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatBadgePill(
                            label = "Đi: ${summaryStats.outgoingCount}",
                            color = MaterialTheme.colorScheme.primary
                        )
                        StatBadgePill(
                            label = "Đến: ${summaryStats.incomingCount}",
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        StatBadgePill(
                            label = "Nhỡ: ${summaryStats.missedCount}",
                            color = MaterialTheme.colorScheme.error
                        )
                        if (summaryStats.rejectedCount > 0) {
                            StatBadgePill(
                                label = "Từ chối: ${summaryStats.rejectedCount}",
                                color = AmberRejected
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Type filter chips
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = FullHistoryTypeFilter.entries,
                    key = { it.name }
                ) { filter ->
                    val count = typeCounts[filter] ?: 0
                    val isSelected = selectedTypeFilter == filter
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedTypeFilter = filter },
                        label = {
                            Text(
                                text = "${filter.labelVi} ($count)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.testTag("full_history_type_filter_${filter.name.lowercase()}")
                    )
                }
            }

            // Month filter chips (when calls span more than 1 month)
            if (monthOptions.size > 1) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "month_all") {
                        FilterChip(
                            selected = selectedMonthKey == null,
                            onClick = { selectedMonthKey = null },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.CalendarMonth,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = "Tất cả tháng",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            modifier = Modifier.testTag("full_history_month_all")
                        )
                    }
                    items(
                        items = monthOptions,
                        key = { "month_${it.key}" }
                    ) { month ->
                        FilterChip(
                            selected = selectedMonthKey == month.key,
                            onClick = { selectedMonthKey = month.key },
                            label = {
                                Text(
                                    text = "${month.label} (${month.count})",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            modifier = Modifier.testTag("full_history_month_${month.key}")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Main ungrouped call log list
            if (displayRows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.size(52.dp)
                        )
                        Text(
                            text = "Không có cuộc gọi nào",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Thử chọn bộ lọc loại cuộc gọi hoặc tháng khác để xem toàn bộ lịch sử.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val listState = rememberLazyListState()
                var visibleLimit by remember(selectedTypeFilter, selectedMonthKey) {
                    mutableIntStateOf(FULL_HISTORY_PAGE_SIZE)
                }
                val totalRows = displayRows.size
                val visibleRows = remember(displayRows, visibleLimit) {
                    if (displayRows.size <= visibleLimit) {
                        displayRows
                    } else {
                        displayRows.subList(0, visibleLimit)
                    }
                }

                LaunchedEffect(listState, totalRows) {
                    snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                        .distinctUntilChanged()
                        .collect { lastVisible ->
                            if (lastVisible >= visibleLimit - 12 && visibleLimit < totalRows) {
                                visibleLimit = (visibleLimit + FULL_HISTORY_PAGE_INCREMENT).coerceAtMost(totalRows)
                            }
                        }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("full_history_sheet_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = visibleRows,
                        key = { it.key },
                        contentType = { row ->
                            when (row) {
                                is FullHistoryListRow.DayHeader -> "day_header"
                                is FullHistoryListRow.CallEntryRow -> "call_entry_row"
                            }
                        }
                    ) { row ->
                        when (row) {
                            is FullHistoryListRow.DayHeader -> {
                                DaySummaryHeader(row = row)
                            }
                            is FullHistoryListRow.CallEntryRow -> {
                                FullCallEntryCard(
                                    row = row,
                                    isPerNumberMode = isPerNumberMode,
                                    onClick = {
                                        if (onSelectEntry != null) {
                                            onSelectEntry(row.entry)
                                        } else {
                                            onCallBack(row.entry.phoneNumber, row.entry.contactName)
                                        }
                                    },
                                    onCallBack = {
                                        onCallBack(row.entry.phoneNumber, row.entry.contactName)
                                    },
                                    onDelete = row.entry.sourceRecord?.let { rec ->
                                        onDeleteRecord?.let { del -> { del(rec) } }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatBadgePill(
    label: String,
    color: Color
) {
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1
        )
    }
}

@Composable
private fun DaySummaryHeader(
    row: FullHistoryListRow.DayHeader
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = row.dateLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = if (row.totalDurationSeconds > 0L) {
                "${row.callCount} cuộc • ${formatCompactDuration(row.totalDurationSeconds)}"
            } else {
                "${row.callCount} cuộc"
            },
            fontFamily = SpaceGroteskFontFamily,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1
        )
    }
}

@Composable
private fun FullCallEntryCard(
    row: FullHistoryListRow.CallEntryRow,
    isPerNumberMode: Boolean,
    onClick: () -> Unit,
    onCallBack: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val entry = row.entry
    val (typeIcon, typeColor) = callTypeIconAndColor(entry.callType)
    val colorScheme = MaterialTheme.colorScheme

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(0.8.dp, colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("full_history_row_${entry.key}")
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Call type badge
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(typeColor.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = typeIcon,
                    contentDescription = entry.callType.labelVi,
                    tint = typeColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (isPerNumberMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = entry.callType.labelVi,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (entry.callType == CallType.MISSED) CoralMissed else colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!entry.deviceName.isNullOrBlank()) {
                            val badgeColor = avatarColorFor(entry.deviceName)
                            Row(
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Smartphone,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = entry.deviceName,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = row.displayTitle,
                        fontFamily = SpaceGroteskFontFamily,
                        fontSize = if (row.isNumberTitle) 17.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (entry.callType == CallType.MISSED) CoralMissed else colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!row.isNumberTitle) {
                        Text(
                            text = "${row.formattedNumber} • ${entry.callType.labelVi}",
                            fontFamily = SpaceGroteskFontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = entry.callType.labelVi,
                            style = MaterialTheme.typography.bodySmall,
                            color = typeColor,
                            maxLines = 1
                        )
                    }
                }

                // SIM + carrier name badge (full label for quick visual scanning)
                if ((entry.simSlot != null && entry.simSlot > 0) || !entry.simLabel.isNullOrBlank()) {
                    SimBadgePill(
                        simSlot = entry.simSlot ?: 1,
                        labelOverride = entry.simLabel
                    )
                }

                // Exact date/month + time
                Text(
                    text = "${row.dateText} • ${row.timeText}",
                    fontFamily = SpaceGroteskFontFamily,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Duration pill
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AccessTime,
                        contentDescription = null,
                        tint = if (entry.durationSeconds > 0L && (entry.callType == CallType.INCOMING || entry.callType == CallType.OUTGOING)) {
                            colorScheme.primary
                        } else {
                            colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Thời lượng: ${row.durationText}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (entry.durationSeconds > 0L && (entry.callType == CallType.INCOMING || entry.callType == CallType.OUTGOING)) {
                            colorScheme.primary
                        } else {
                            colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }
            }

            if (isPerNumberMode && onDelete != null) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("full_history_delete_${entry.key}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Xóa cuộc gọi này",
                        tint = colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else if (!isPerNumberMode) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button, onClick = onCallBack)
                        .testTag("full_history_call_${entry.key}"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Call,
                            contentDescription = "Gọi lại",
                            tint = colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Immutable
private data class SummaryStats(
    val totalCalls: Int,
    val totalDurationSeconds: Long,
    val outgoingCount: Int,
    val incomingCount: Int,
    val missedCount: Int,
    val rejectedCount: Int
)

private fun buildUngroupedRowsByDate(
    entries: List<FullCallHistoryEntry>
): List<FullHistoryListRow> {
    if (entries.isEmpty()) return emptyList()

    val todayCal = Calendar.getInstance()
    val todayYear = todayCal.get(Calendar.YEAR)
    val todayDay = todayCal.get(Calendar.DAY_OF_YEAR)

    val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val yesterdayYear = yesterdayCal.get(Calendar.YEAR)
    val yesterdayDay = yesterdayCal.get(Calendar.DAY_OF_YEAR)

    val cal = Calendar.getInstance()
    val dateFmt = DayMonthYearFormatter.get()!!
    val timeFmt = TimeWithSecondsFormatter.get()!!

    // Preserve descending chronological order while grouping by day key
    val dayBuckets = LinkedHashMap<String, MutableList<FullCallHistoryEntry>>()
    val dayHeaderLabels = HashMap<String, String>()

    for (entry in entries) {
        val ts = entry.timestamp.coerceAtLeast(0L)
        cal.timeInMillis = ts
        val year = cal.get(Calendar.YEAR)
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val dateStr = dateFmt.format(Date(ts))
        val dayKey = "${year}_$dayOfYear"

        if (!dayHeaderLabels.containsKey(dayKey)) {
            dayHeaderLabels[dayKey] = when {
                year == todayYear && dayOfYear == todayDay -> "Hôm nay • $dateStr"
                year == yesterdayYear && dayOfYear == yesterdayDay -> "Hôm qua • $dateStr"
                else -> "${vietnameseDayOfWeek(cal.get(Calendar.DAY_OF_WEEK))} • $dateStr"
            }
        }
        dayBuckets.getOrPut(dayKey) { ArrayList() }.add(entry)
    }

    val rows = ArrayList<FullHistoryListRow>(entries.size + dayBuckets.size)
    for ((dayKey, dayEntries) in dayBuckets) {
        var dayDuration = 0L
        for (item in dayEntries) {
            if (item.callType == CallType.OUTGOING || item.callType == CallType.INCOMING) {
                dayDuration += item.durationSeconds.coerceAtLeast(0L)
            }
        }
        rows.add(
            FullHistoryListRow.DayHeader(
                key = "day_$dayKey",
                dateLabel = dayHeaderLabels[dayKey].orEmpty(),
                callCount = dayEntries.size,
                totalDurationSeconds = dayDuration
            )
        )
        for (entry in dayEntries) {
            val formattedNum = T9Matcher.formatPhoneNumber(entry.phoneNumber)
            val isNumberTitle = entry.contactName.isNullOrBlank()
            val title = if (isNumberTitle) formattedNum else entry.contactName!!
            val d = Date(entry.timestamp.coerceAtLeast(0L))
            rows.add(
                FullHistoryListRow.CallEntryRow(
                    key = "entry_${entry.key}",
                    entry = entry,
                    formattedNumber = formattedNum,
                    displayTitle = title,
                    isNumberTitle = isNumberTitle,
                    dateText = dateFmt.format(d),
                    timeText = timeFmt.format(d),
                    durationText = formatDuration(entry.durationSeconds, entry.callType)
                )
            )
        }
    }
    return rows
}

private fun vietnameseDayOfWeek(dayOfWeek: Int): String = when (dayOfWeek) {
    Calendar.SUNDAY -> "Chủ Nhật"
    Calendar.MONDAY -> "Thứ Hai"
    Calendar.TUESDAY -> "Thứ Ba"
    Calendar.WEDNESDAY -> "Thứ Tư"
    Calendar.THURSDAY -> "Thứ Năm"
    Calendar.FRIDAY -> "Thứ Sáu"
    Calendar.SATURDAY -> "Thứ Bảy"
    else -> ""
}

fun formatTotalDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0 giây"
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return when {
        hours > 0 -> "${hours} giờ ${minutes} phút ${secs} giây"
        minutes > 0 -> "${minutes} phút ${secs} giây"
        else -> "$secs giây"
    }
}

private fun formatCompactDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0s"
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return when {
        hours > 0 -> "${hours}g ${minutes}p"
        minutes > 0 -> "${minutes}p ${secs}s"
        else -> "${secs}s"
    }
}

private const val FULL_HISTORY_PAGE_SIZE = 40
private const val FULL_HISTORY_PAGE_INCREMENT = 40
