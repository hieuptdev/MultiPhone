package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.CallRecord
import com.example.data.ContactItem
import com.example.sync.CloudCallRecord
import com.example.sync.GoogleSyncUiState
import com.example.sync.MultiDeviceSilentSyncScheduler
import com.example.ui.components.CallHistoryItem
import com.example.ui.components.CloudCallHistoryItem
import com.example.ui.components.ContactListItem
import com.example.ui.theme.Sim1Green
import com.example.viewmodel.CallFilter
import com.example.viewmodel.HistoryListEntry
import com.example.viewmodel.HistoryPagesUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun HistoryScreen(
    historyPagesState: HistoryPagesUiState,
    googleSyncState: GoogleSyncUiState,
    selectedFilter: CallFilter,
    hasSystemPermissions: Boolean,
    isDefaultDialer: Boolean,
    onSelectFilter: (CallFilter) -> Unit,
    onRequestPermissions: () -> Unit,
    onRequestDefaultDialer: () -> Unit,
    onOpenRecordings: () -> Unit,
    onOpenGoogleSync: () -> Unit,
    onOpenSettings: () -> Unit,
    onSyncGoogleNow: () -> Unit,
    onSelectDeviceFilter: (String?) -> Unit,
    onAddContact: () -> Unit,
    onOpenCallDetail: (CallRecord) -> Unit,
    onSelectContact: (ContactItem) -> Unit,
    onSaveCloudCallContact: (String, String?) -> Unit,
    onCallBack: (String, String?, Int?) -> Unit,
    onItemFocused: (String, String?, Int?) -> Unit = { _, _, _ -> },
    odooEnabled: Boolean = false,
    onPushCloudCallToOdoo: (String, String?) -> Unit = { _, _ -> },
    onOpenCloudCallDetail: ((CloudCallRecord) -> Unit)? = null,
    onOpenFullCallHistory: () -> Unit = {},
    compactHeader: Boolean = false,
    modifier: Modifier = Modifier
) {
    val filters = CallFilter.entries
    val scope = rememberCoroutineScope()
    val initialPage = remember { filters.indexOf(selectedFilter).coerceAtLeast(0) }
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { filters.size }
    )

    // Crisp 160ms glide tuned for 120Hz displays
    val fastGlideSpec = remember {
        tween<Float>(durationMillis = 160, easing = FastOutSlowInEasing)
    }
    val pagerFlingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        snapPositionalThreshold = 0.2f,
        snapAnimationSpec = fastGlideSpec
    )

    // Keep beyondViewportPageCount = 0 on cold start for zero startup stutter,
    // then pre-warm 1 adjacent page (only 20 ultra-flat rows) after startup settles for locked 120fps swipes.
    var prewarmAdjacentPage by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(450L)
        prewarmAdjacentPage = true
    }

    // Sync external filter updates (e.g. D-pad Left/Right) -> pager cleanly
    LaunchedEffect(selectedFilter) {
        val targetIndex = filters.indexOf(selectedFilter)
        if (targetIndex >= 0 && !pagerState.isScrollInProgress && pagerState.currentPage != targetIndex) {
            if (abs(targetIndex - pagerState.currentPage) == 1) {
                pagerState.animateScrollToPage(page = targetIndex, animationSpec = fastGlideSpec)
            } else {
                pagerState.scrollToPage(targetIndex)
            }
        }
    }

    // Sync settled page after user touch swipe -> ViewModel
    val latestOnSelectFilter by rememberUpdatedState(onSelectFilter)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                latestOnSelectFilter(filters[settled])
            }
    }

    // Use currentPage in derivedStateOf so pixel-by-pixel drag offsets never recompose header/chips
    val activePageIndex by remember {
        derivedStateOf { pagerState.currentPage.coerceIn(0, filters.lastIndex) }
    }
    val activeFilter = filters[activePageIndex]
    val currentFilteredCount = historyPagesState.countsByFilter[activeFilter] ?: 0

    Column(
        modifier = modifier.fillMaxSize()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = 8.dp,
                    top = if (compactHeader) 4.dp else 12.dp,
                    bottom = if (compactHeader) 4.dp else 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val isContactsTab = activeFilter == CallFilter.CONTACTS
                val isMultiDeviceTab = activeFilter == CallFilter.MULTI_DEVICE
                Text(
                    text = when {
                        isContactsTab -> "Danh bạ"
                        isMultiDeviceTab -> "Đa thiết bị"
                        else -> "Lịch sử cuộc gọi"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        isContactsTab -> "$currentFilteredCount liên hệ"
                        isMultiDeviceTab -> if (googleSyncState.isConnectedToSheet) {
                            "${googleSyncState.cloudCalls.size} cuộc gọi • ${googleSyncState.deviceNames.size} thiết bị"
                        } else {
                            "Đồng bộ Google Sheets"
                        }
                        isDefaultDialer -> "$currentFilteredCount cuộc gọi • Mặc định"
                        else -> "$currentFilteredCount cuộc gọi"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if ((isDefaultDialer && !isContactsTab && !isMultiDeviceTab) ||
                        (isMultiDeviceTab && googleSyncState.isConnectedToSheet)
                    ) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onOpenGoogleSync,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("history_google_sync_button")
                ) {
                    Icon(
                        imageVector = when {
                            googleSyncState.isSyncing -> Icons.Filled.CloudSync
                            googleSyncState.isConnectedToSheet -> Icons.Filled.CloudDone
                            else -> Icons.Filled.CloudOff
                        },
                        contentDescription = "Đồng bộ Google Sheets",
                        tint = if (googleSyncState.isConnectedToSheet) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                IconButton(
                    onClick = onAddContact,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("history_add_contact_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PersonAdd,
                        contentDescription = "Thêm liên hệ mới",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(
                    onClick = onOpenRecordings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("history_recordings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = "Bản ghi âm cuộc gọi",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("history_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Cài đặt",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Default Dialer prompt banner (only shown when not yet default)
        if (!isDefaultDialer) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = 14.dp,
                            vertical = if (compactHeader) 6.dp else 10.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ứng dụng gọi mặc định",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!compactHeader) {
                            Text(
                                text = "Đặt T9 Dialer làm trình gọi mặc định của máy.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Button(
                        onClick = onRequestDefaultDialer,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("set_default_dialer_button")
                    ) {
                        Text(
                            text = "Đặt mặc định",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(if (compactHeader) 2.dp else 4.dp))
        }

        // Filter Chips synced with HorizontalPager + pinned Full Call History button
        val filterListState = rememberLazyListState()
        LaunchedEffect(activePageIndex) {
            filterListState.animateScrollToItem(activePageIndex)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LazyRow(
                state = filterListState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = filters,
                    key = { it.name }
                ) { filter ->
                    val selected = filter == activeFilter
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onSelectFilter(filter)
                            val idx = filters.indexOf(filter)
                            if (idx >= 0 && idx != pagerState.currentPage) {
                                scope.launch {
                                    if (abs(idx - pagerState.currentPage) == 1) {
                                        pagerState.animateScrollToPage(
                                            page = idx,
                                            animationSpec = fastGlideSpec
                                        )
                                    } else {
                                        // Direct jump skips composing intermediate pages for zero lag
                                        pagerState.scrollToPage(idx)
                                    }
                                }
                            }
                        },
                        label = {
                            Text(
                                text = filter.labelVi,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = MaterialTheme.colorScheme.surface,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                    )
                }
            }

            Surface(
                onClick = onOpenFullCallHistory,
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .padding(end = 12.dp)
                    .height(48.dp)
                    .testTag("history_full_log_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = "Lịch sử toàn bộ cuộc gọi",
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Toàn bộ",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(if (compactHeader) 4.dp else 8.dp))

        // Permission sync banner if needed
        if (!hasSystemPermissions) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.sync_permission_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.sync_permission_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onRequestPermissions,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("grant_sync_permission_button")
                    ) {
                        Text(
                            text = stringResource(R.string.grant_permission),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

        // 120Hz-tuned HorizontalPager: 0 off-screen on cold start, 1 pre-warmed page after 450ms
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = if (prewarmAdjacentPage) 1 else 0,
            flingBehavior = pagerFlingBehavior,
            key = { filters[it].name },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("history_category_pager")
        ) { page ->
            val pageFilter = filters[page]
            if (pageFilter == CallFilter.MULTI_DEVICE) {
                MultiDeviceHistoryPage(
                    googleSyncState = googleSyncState,
                    odooEnabled = odooEnabled,
                    onOpenGoogleSync = onOpenGoogleSync,
                    onSyncGoogleNow = onSyncGoogleNow,
                    onSelectDeviceFilter = onSelectDeviceFilter,
                    onCallBack = { number, name -> onCallBack(number, name, null) },
                    onSaveContact = onSaveCloudCallContact,
                    onPushToOdoo = onPushCloudCallToOdoo,
                    onOpenDetail = onOpenCloudCallDetail,
                    onItemFocused = onItemFocused
                )
            } else {
                val entries = historyPagesState.entriesByFilter[pageFilter].orEmpty()
                HistoryCategoryPage(
                    pageFilter = pageFilter,
                    entries = entries,
                    onAddContact = onAddContact,
                    onOpenCallDetail = onOpenCallDetail,
                    onSelectContact = onSelectContact,
                    onCallBack = onCallBack,
                    onItemFocused = onItemFocused
                )
            }
        }
    }
}

@Composable
private fun MultiDeviceHistoryPage(
    googleSyncState: GoogleSyncUiState,
    odooEnabled: Boolean,
    onOpenGoogleSync: () -> Unit,
    onSyncGoogleNow: () -> Unit,
    onSelectDeviceFilter: (String?) -> Unit,
    onCallBack: (String, String?) -> Unit,
    onSaveContact: (String, String?) -> Unit,
    onPushToOdoo: ((String, String?) -> Unit),
    onOpenDetail: ((CloudCallRecord) -> Unit)?,
    onItemFocused: (String, String?, Int?) -> Unit
) {
    if (!googleSyncState.isConnectedToSheet) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 3.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.TableChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(52.dp)
                    )
                    Text(
                        text = "Đồng bộ nhiều thiết bị lên Google Sheets",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Đăng nhập Google để tự động lưu lịch sử cuộc gọi của từng máy lên chung một Google Sheet và xem theo tên từng thiết bị.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onOpenGoogleSync,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("multi_device_setup_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Devices,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = if (googleSyncState.isSignedIn) {
                                "Chọn hoặc tạo Google Sheet"
                            } else {
                                "Đăng nhập Google & Kết nối Sheets"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
        return
    }

    val filteredCloudCalls = remember(googleSyncState.cloudCalls, googleSyncState.selectedDeviceFilter) {
        val selected = googleSyncState.selectedDeviceFilter
        if (selected.isNullOrBlank()) {
            googleSyncState.cloudCalls
        } else {
            googleSyncState.cloudCalls.filter { it.deviceName == selected }
        }
    }

    val isSilentSyncActive by MultiDeviceSilentSyncScheduler.isActiveFlow.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact connected Sheet status strip (in-app live sync status only, zero status-bar notification)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudDone,
                    contentDescription = null,
                    tint = if (isSilentSyncActive) Sim1Green else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = googleSyncState.spreadsheetTitle.ifBlank { "Google Sheet đã kết nối" },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isSilentSyncActive) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(Sim1Green, CircleShape)
                            )
                        }
                        Text(
                            text = if (isSilentSyncActive) {
                                "Máy này: ${googleSyncState.deviceName} • Lắng nghe ngầm"
                            } else {
                                "Máy này: ${googleSyncState.deviceName}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSilentSyncActive) Sim1Green else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                TextButton(
                    onClick = onSyncGoogleNow,
                    enabled = !googleSyncState.isSyncing,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("multi_device_sync_now_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        text = if (googleSyncState.isSyncing) "Đang..." else "Đồng bộ",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                IconButton(
                    onClick = onOpenGoogleSync,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("multi_device_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Cài đặt Google Sheets",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Non-destructive re-auth banner when saved Google session needs user confirmation
        if (googleSyncState.needsReauth) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Phiên Google cần xác nhận lại để tiếp tục đồng bộ mới.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onOpenGoogleSync,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("multi_device_reauth_button")
                    ) {
                        Text(
                            text = "Xác nhận",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // Device Name Filter Chips
        if (googleSyncState.deviceNames.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "device_all") {
                    FilterChip(
                        selected = googleSyncState.selectedDeviceFilter == null,
                        onClick = { onSelectDeviceFilter(null) },
                        label = {
                            Text(
                                text = "Tất cả (${googleSyncState.cloudCalls.size})",
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondary,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier.testTag("device_filter_all")
                    )
                }
                items(
                    items = googleSyncState.deviceNames,
                    key = { "device_$it" }
                ) { devName ->
                    FilterChip(
                        selected = googleSyncState.selectedDeviceFilter == devName,
                        onClick = { onSelectDeviceFilter(devName) },
                        label = {
                            Text(
                                text = devName,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondary,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier.testTag("device_filter_$devName")
                    )
                }
            }
        }

        if (filteredCloudCalls.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Chưa có dữ liệu cuộc gọi đồng bộ.\nNhấn \"Đồng bộ\" để đẩy cuộc gọi từ máy này lên Google Sheets.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            val listState = rememberLazyListState()
            val callBackDesc = stringResource(R.string.call_back)
            var visibleLimit by remember(googleSyncState.selectedDeviceFilter) {
                mutableIntStateOf(PAGE_WINDOW_SIZE)
            }
            val totalCount = filteredCloudCalls.size
            val visibleCalls = remember(filteredCloudCalls, visibleLimit) {
                if (filteredCloudCalls.size <= visibleLimit) {
                    filteredCloudCalls
                } else {
                    filteredCloudCalls.subList(0, visibleLimit)
                }
            }

            LaunchedEffect(listState, totalCount) {
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                    .distinctUntilChanged()
                    .collect { lastVisibleIndex ->
                        if (lastVisibleIndex >= visibleLimit - PAGE_PREFETCH_THRESHOLD && visibleLimit < totalCount) {
                            visibleLimit = (visibleLimit + PAGE_INCREMENT_SIZE).coerceAtMost(totalCount)
                        }
                    }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("multi_device_calls_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 6.dp,
                    bottom = 88.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = visibleCalls,
                    key = { it.syncKey },
                    contentType = { "cloud_call_row" }
                ) { cloudRecord ->
                    CloudCallHistoryItem(
                        record = cloudRecord,
                        showOdooPush = odooEnabled,
                        onCall = onCallBack,
                        onSaveContact = onSaveContact,
                        onPushToOdoo = onPushToOdoo,
                        onOpenDetail = onOpenDetail,
                        onFocused = onItemFocused,
                        callBackDescription = callBackDesc
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryCategoryPage(
    pageFilter: CallFilter,
    entries: List<HistoryListEntry>,
    onAddContact: () -> Unit,
    onOpenCallDetail: (CallRecord) -> Unit,
    onSelectContact: (ContactItem) -> Unit,
    onCallBack: (String, String?, Int?) -> Unit,
    onItemFocused: (String, String?, Int?) -> Unit
) {
    if (entries.isEmpty()) {
        val isContactsTab = pageFilter == CallFilter.CONTACTS
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (isContactsTab) Icons.Filled.Contacts else Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(56.dp)
                )
                Text(
                    text = if (isContactsTab) "Chưa có liên hệ nào" else stringResource(R.string.empty_history_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = if (isContactsTab) {
                        "Thêm liên hệ mới hoặc cấp quyền Danh bạ để đồng bộ số điện thoại từ máy."
                    } else {
                        stringResource(R.string.empty_history_subtitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (isContactsTab) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = onAddContact,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("empty_contacts_add_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "Thêm liên hệ mới",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    } else {
        val listState = rememberLazyListState()
        val callBackDesc = stringResource(R.string.call_back)
        val callActionDesc = stringResource(R.string.call_action)
        var visibleLimit by remember(pageFilter) { mutableIntStateOf(PAGE_WINDOW_SIZE) }
        val totalCount = entries.size
        val visibleEntries = remember(entries, visibleLimit) {
            if (entries.size <= visibleLimit) {
                entries
            } else {
                entries.subList(0, visibleLimit)
            }
        }

        LaunchedEffect(listState, totalCount) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                .distinctUntilChanged()
                .collect { lastVisibleIndex ->
                    if (lastVisibleIndex >= visibleLimit - PAGE_PREFETCH_THRESHOLD && visibleLimit < totalCount) {
                        visibleLimit = (visibleLimit + PAGE_INCREMENT_SIZE).coerceAtMost(totalCount)
                    }
                }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(if (pageFilter == CallFilter.CONTACTS) "contacts_list" else "full_call_history_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 88.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                items = visibleEntries,
                key = { it.key },
                contentType = { entry ->
                    when (entry) {
                        is HistoryListEntry.DateHeader -> "date_header"
                        is HistoryListEntry.CallRow -> "call_row"
                        is HistoryListEntry.ContactRow -> "contact_row"
                    }
                }
            ) { entry ->
                when (entry) {
                    is HistoryListEntry.DateHeader -> {
                        Text(
                            text = entry.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp)
                        )
                    }
                    is HistoryListEntry.CallRow -> {
                        CallHistoryItem(
                            row = entry,
                            onOpenDetail = onOpenCallDetail,
                            onCallBack = onCallBack,
                            onFocused = onItemFocused,
                            callBackDescription = callBackDesc
                        )
                    }
                    is HistoryListEntry.ContactRow -> {
                        ContactListItem(
                            row = entry,
                            onSelect = onSelectContact,
                            onCall = { number, name -> onCallBack(number, name, null) },
                            onFocused = onItemFocused,
                            callActionDescription = callActionDesc
                        )
                    }
                }
            }
        }
    }
}

private const val PAGE_WINDOW_SIZE = 20
private const val PAGE_INCREMENT_SIZE = 25
private const val PAGE_PREFETCH_THRESHOLD = 8
