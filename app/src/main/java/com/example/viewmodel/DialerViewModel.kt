package com.example.viewmodel

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.CallRecord
import com.example.data.CallRepository
import com.example.data.CallType
import com.example.data.ContactItem
import com.example.data.T9MatchResult
import com.example.data.T9Matcher
import com.example.sync.AuthAttemptResult
import com.example.sync.BackgroundSyncScheduler
import com.example.sync.GoogleSheetsSyncManager
import com.example.sync.GoogleSyncUiState
import com.example.sync.MultiDeviceSilentSyncScheduler
import com.example.sync.NeedsReauthException
import com.example.sync.SyncMode
import com.example.ui.components.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class DialerTab {
    DIALER,
    HISTORY
}

enum class CallFilter(val labelVi: String) {
    ALL("Tất cả"),
    CONTACTS("Danh bạ"),
    MULTI_DEVICE("Đa thiết bị"),
    MISSED("Gọi nhỡ"),
    OUTGOING("Gọi đi"),
    INCOMING("Gọi đến"),
    REJECTED("Từ chối")
}

@Immutable
sealed interface HistoryListEntry {
    val key: String

    @Immutable
    data class DateHeader(
        override val key: String,
        val label: String
    ) : HistoryListEntry

    @Immutable
    data class CallRow(
        override val key: String,
        val record: CallRecord,
        val displayTitle: String,
        val subtitleNumber: String,
        val isNumberTitle: Boolean,
        val initial: String,
        val avatarSeed: String,
        val timeText: String,
        val durationText: String,
        val statsText: String?
    ) : HistoryListEntry

    @Immutable
    data class ContactRow(
        override val key: String,
        val contact: ContactItem,
        val formattedNumber: String,
        val initial: String
    ) : HistoryListEntry
}

@Immutable
data class HistoryPagesUiState(
    val entriesByFilter: Map<CallFilter, List<HistoryListEntry>> = emptyMap(),
    val countsByFilter: Map<CallFilter, Int> = emptyMap()
)

@Immutable
data class FocusedCallTarget(
    val phoneNumber: String,
    val contactName: String?,
    val preferredSimSlot: Int? = null
)

class DialerViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = CallRepository(
        context = application.applicationContext,
        callHistoryDao = AppDatabase.getInstance(application).callHistoryDao()
    )
    private val syncManager = GoogleSheetsSyncManager.getInstance(application.applicationContext)

    private var toneGenerator: ToneGenerator? = null
    private var toneGeneratorInitAttempted = false

    private val _selectedTab = MutableStateFlow(DialerTab.DIALER)
    val selectedTab: StateFlow<DialerTab> = _selectedTab.asStateFlow()

    private val _dialedDigits = MutableStateFlow("")
    val dialedDigits: StateFlow<String> = _dialedDigits.asStateFlow()

    private val _selectedFilter = MutableStateFlow(CallFilter.ALL)
    val selectedFilter: StateFlow<CallFilter> = _selectedFilter.asStateFlow()

    private val _selectedHistoryIndex = MutableStateFlow(0)
    val selectedHistoryIndex: StateFlow<Int> = _selectedHistoryIndex.asStateFlow()

    private val _selectedT9MatchIndex = MutableStateFlow<Int?>(null)
    val selectedT9MatchIndex: StateFlow<Int?> = _selectedT9MatchIndex.asStateFlow()

    private val _autoT9MatchDismissed = MutableStateFlow(false)
    val autoT9MatchDismissed: StateFlow<Boolean> = _autoT9MatchDismissed.asStateFlow()

    private val _focusedCallTarget = MutableStateFlow<FocusedCallTarget?>(null)
    val focusedCallTarget: StateFlow<FocusedCallTarget?> = _focusedCallTarget.asStateFlow()

    private val _dtmfEnabled = MutableStateFlow(true)
    val dtmfEnabled: StateFlow<Boolean> = _dtmfEnabled.asStateFlow()

    private val _systemCalls = MutableStateFlow<List<CallRecord>>(emptyList())
    private val _contacts = MutableStateFlow<List<ContactItem>>(emptyList())

    private val _selectedCallDetail = MutableStateFlow<CallRecord?>(null)
    val selectedCallDetail: StateFlow<CallRecord?> = _selectedCallDetail.asStateFlow()

    private val _googleSyncState = MutableStateFlow(
        GoogleSyncUiState(deviceName = GoogleSheetsSyncManager.defaultDeviceName())
    )
    val googleSyncState: StateFlow<GoogleSyncUiState> = _googleSyncState.asStateFlow()

    private var debouncedAutoSyncJob: Job? = null
    private var lastSystemCallsLoadMs: Long = 0L
    private var lastContactsLoadMs: Long = 0L
    private var isLoadingContacts = false

    val allCalls: StateFlow<List<CallRecord>> = combine(
        repository.localCalls,
        _systemCalls
    ) { local, system ->
        mergeCallHistory(local, system)
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val filteredCalls: StateFlow<List<CallRecord>> = combine(
        allCalls,
        _selectedFilter
    ) { calls, filter ->
        filterCalls(calls, filter)
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Build Contacts page independently so CallLog updates never re-process thousands of contacts
    private val contactsPageData: StateFlow<Pair<List<HistoryListEntry>, Map<String, String>>> = _contacts
        .combine(MutableStateFlow(Unit)) { contacts, _ ->
            buildContactsPageData(contacts)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList<HistoryListEntry>() to emptyMap()
        )

    // Precompute call category pages off the main thread and combine with cached Contacts page
    val historyPagesState: StateFlow<HistoryPagesUiState> = combine(
        allCalls,
        contactsPageData
    ) { calls, (contactEntries, contactsByNorm) ->
        buildHistoryPagesUiState(calls, contactEntries, contactsByNorm)
    }.flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = HistoryPagesUiState()
        )

    // Full ungrouped call history with freshly resolved contact names
    val resolvedAllCalls: StateFlow<List<CallRecord>> = combine(
        allCalls,
        contactsPageData
    ) { calls, (_, contactsByNorm) ->
        if (contactsByNorm.isEmpty()) {
            calls
        } else {
            calls.map { record ->
                val norm = T9Matcher.normalizePhoneNumber(record.phoneNumber)
                val resolvedName = contactsByNorm[norm]?.takeIf { it.isNotBlank() }
                if (resolvedName != null && resolvedName != record.contactName) {
                    record.copy(contactName = resolvedName)
                } else {
                    record
                }
            }
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val t9Matches: StateFlow<List<T9MatchResult>> = combine(
        _dialedDigits,
        _contacts,
        allCalls
    ) { digits, contacts, calls ->
        T9Matcher.search(digits, contacts, calls)
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    init {
        // 1. Load call log immediately so first screen populates ASAP
        refreshCallLogOnly(force = true)
        // 2. Stagger heavy contact indexing & Google sync slightly so cold start stays 60/120fps
        viewModelScope.launch {
            delay(280L)
            ensureContactsLoaded()
        }
        initializeGoogleSync()
        observeLiveCloudSyncEvents()
        observeCallsForContinuousSync()
        startPeriodicCloudSync()
    }

    private fun observeLiveCloudSyncEvents() {
        viewModelScope.launch {
            syncManager.cloudSyncEvents.collect { result ->
                val devices = result.cloudCalls.map { it.deviceName }.distinct().sorted()
                _googleSyncState.update { current ->
                    current.copy(
                        cloudCalls = result.cloudCalls,
                        deviceNames = devices,
                        lastSyncTimestamp = result.syncedAt
                    )
                }
            }
        }
    }

    private fun initializeGoogleSync() {
        viewModelScope.launch {
            val settings = syncManager.loadSettings()
            val hasSavedAccount = settings.accountEmail.isNotBlank()
            val cachedCalls = if (hasSavedAccount && settings.spreadsheetId.isNotBlank()) {
                syncManager.loadCachedCloudCalls()
            } else {
                emptyList()
            }
            val cachedDevices = cachedCalls.map { it.deviceName }.distinct().sorted()

            _googleSyncState.update {
                it.copy(
                    syncMode = SyncMode.GOOGLE_SHEETS,
                    isSignedIn = hasSavedAccount,
                    needsReauth = false,
                    accountName = settings.accountName,
                    accountEmail = settings.accountEmail,
                    deviceName = settings.deviceName,
                    deviceId = settings.deviceId,
                    spreadsheetId = settings.spreadsheetId,
                    spreadsheetTitle = settings.spreadsheetTitle,
                    sheetTabName = settings.sheetTabName,
                    autoSyncEnabled = settings.autoSyncEnabled,
                    lastSyncTimestamp = settings.lastSyncTimestamp,
                    cloudCalls = cachedCalls,
                    deviceNames = cachedDevices
                )
            }
            if (hasSavedAccount) {
                // Defer WorkManager + silent Google reconnect until after cold-start frames settle
                delay(650L)
                if (settings.autoSyncEnabled && settings.spreadsheetId.isNotBlank()) {
                    BackgroundSyncScheduler.scheduleBackgroundSync(getApplication())
                    MultiDeviceSilentSyncScheduler.syncState(getApplication())
                } else {
                    MultiDeviceSilentSyncScheduler.stop(getApplication())
                }
                trySilentGoogleReconnect()
            } else {
                BackgroundSyncScheduler.cancelAll(getApplication())
            }
        }
    }

    private fun observeCallsForContinuousSync() {
        viewModelScope.launch {
            // Observe authoritative system CallLog emissions instead of allCalls so inserting a
            // temporary Room draft when tapping Call does not prematurely upload a duplicate row.
            _systemCalls.drop(1).collect { calls ->
                val state = _googleSyncState.value
                if (state.isConnectedToSheet && state.autoSyncEnabled && calls.isNotEmpty()) {
                    debouncedAutoSyncJob?.cancel()
                    debouncedAutoSyncJob = viewModelScope.launch {
                        delay(1_500L)
                        syncWithGoogleSheets(silent = true)
                    }
                }
            }
        }
    }

    private fun startPeriodicCloudSync() {
        viewModelScope.launch {
            while (isActive) {
                delay(8_000L)
                val state = _googleSyncState.value
                if (state.isConnectedToSheet &&
                    state.autoSyncEnabled &&
                    !state.isSyncing &&
                    !state.needsReauth
                ) {
                    val settings = syncManager.loadSettings()
                    syncManager.pollNewRemoteCalls(settings)
                }
            }
        }
    }

    fun trySilentGoogleReconnect() {
        viewModelScope.launch {
            when (syncManager.trySilentReconnect()) {
                is AuthAttemptResult.Authorized -> {
                    val profile = syncManager.fetchUserProfile().getOrNull()
                    _googleSyncState.update { current ->
                        current.copy(
                            syncMode = SyncMode.GOOGLE_SHEETS,
                            isSignedIn = true,
                            needsReauth = false,
                            accountName = profile?.first ?: current.accountName,
                            accountEmail = profile?.second ?: current.accountEmail,
                            errorMessage = null
                        )
                    }
                    if (_googleSyncState.value.spreadsheetId.isNotBlank() && _googleSyncState.value.autoSyncEnabled) {
                        BackgroundSyncScheduler.scheduleBackgroundSync(getApplication())
                        MultiDeviceSilentSyncScheduler.syncState(getApplication())
                        syncWithGoogleSheets(silent = true)
                    }
                }
                is AuthAttemptResult.NeedsConsent,
                is AuthAttemptResult.NeedsBrowserAuth -> {
                    // Keep the saved signed-in state & cached multi-device data intact;
                    // show a non-destructive re-verification banner instead of logging the user out.
                    _googleSyncState.update { current ->
                        if (current.accountEmail.isNotBlank()) {
                            current.copy(
                                syncMode = SyncMode.GOOGLE_SHEETS,
                                isSignedIn = true,
                                needsReauth = true
                            )
                        } else {
                            current
                        }
                    }
                }
                is AuthAttemptResult.Error -> {
                    // Transient network/offline error: preserve signed-in state & cached cloud data.
                }
            }
        }
    }

    fun startGoogleSignIn(
        onNeedsConsent: (PendingIntent) -> Unit,
        onNeedsBrowserAuth: (Uri) -> Unit,
        onMessage: (String) -> Unit
    ) {
        viewModelScope.launch {
            _googleSyncState.update { it.copy(isSyncing = true, errorMessage = null) }
            when (val result = syncManager.requestGoogleAuthorization(allowBrowserFallback = true)) {
                is AuthAttemptResult.Authorized -> {
                    completeGoogleSignIn(onMessage)
                }
                is AuthAttemptResult.NeedsConsent -> {
                    _googleSyncState.update { it.copy(isSyncing = false) }
                    onNeedsConsent(result.pendingIntent)
                }
                is AuthAttemptResult.NeedsBrowserAuth -> {
                    _googleSyncState.update { it.copy(isSyncing = false, errorMessage = null) }
                    onNeedsBrowserAuth(result.authUri)
                }
                is AuthAttemptResult.Error -> {
                    _googleSyncState.update {
                        it.copy(isSyncing = false, errorMessage = result.message)
                    }
                    onMessage(result.message)
                }
            }
        }
    }

    fun startGoogleBrowserSignIn(
        onNeedsBrowserAuth: (Uri) -> Unit
    ) {
        viewModelScope.launch {
            _googleSyncState.update { it.copy(isSyncing = false, errorMessage = null) }
            val uri = syncManager.prepareBrowserOAuthUri()
            onNeedsBrowserAuth(uri)
        }
    }

    fun onGoogleBrowserAuthCallback(uri: Uri, onMessage: (String) -> Unit = {}) {
        viewModelScope.launch {
            _googleSyncState.update { it.copy(isSyncing = true, errorMessage = null) }
            val tokenResult = syncManager.handleBrowserAuthCallback(uri)
            if (tokenResult.isSuccess) {
                completeGoogleSignIn(onMessage)
            } else {
                val msg = tokenResult.exceptionOrNull()?.localizedMessage
                    ?: "Đăng nhập Google qua trình duyệt thất bại."
                _googleSyncState.update { it.copy(isSyncing = false, errorMessage = msg) }
                onMessage(msg)
            }
        }
    }

    fun onGoogleAuthIntentResult(data: Intent?, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            _googleSyncState.update { it.copy(isSyncing = true, errorMessage = null) }
            val tokenResult = syncManager.handleAuthorizationIntentResult(data)
            if (tokenResult.isSuccess) {
                completeGoogleSignIn(onMessage)
            } else {
                val msg = tokenResult.exceptionOrNull()?.localizedMessage
                    ?: "Bạn đã hủy đăng nhập Google."
                _googleSyncState.update { it.copy(isSyncing = false, errorMessage = msg) }
                onMessage(msg)
            }
        }
    }

    private suspend fun completeGoogleSignIn(onMessage: (String) -> Unit) {
        val profile = syncManager.fetchUserProfile().getOrNull()
        _googleSyncState.update { current ->
            current.copy(
                syncMode = SyncMode.GOOGLE_SHEETS,
                isSignedIn = true,
                needsReauth = false,
                isSyncing = false,
                accountName = profile?.first ?: current.accountName,
                accountEmail = profile?.second ?: current.accountEmail,
                errorMessage = null
            )
        }
        onMessage("Đã đăng nhập Google thành công")
        if (_googleSyncState.value.spreadsheetId.isNotBlank() && _googleSyncState.value.autoSyncEnabled) {
            BackgroundSyncScheduler.scheduleBackgroundSync(getApplication())
            MultiDeviceSilentSyncScheduler.syncState(getApplication())
            syncWithGoogleSheets(silent = true, syncAll = false)
        }
    }

    fun signOutGoogle(onMessage: (String) -> Unit) {
        viewModelScope.launch {
            BackgroundSyncScheduler.cancelAll(getApplication())
            syncManager.signOut()
            _googleSyncState.update {
                it.copy(
                    syncMode = SyncMode.GOOGLE_SHEETS,
                    isSignedIn = false,
                    needsReauth = false,
                    accountName = "",
                    accountEmail = "",
                    cloudCalls = emptyList(),
                    deviceNames = emptyList(),
                    selectedDeviceFilter = null,
                    lastSyncSummary = "",
                    errorMessage = null
                )
            }
            onMessage("Đã đăng xuất tài khoản Google")
        }
    }

    fun updateDeviceName(newName: String, onMessage: (String) -> Unit) {
        val cleaned = newName.trim().ifEmpty { GoogleSheetsSyncManager.defaultDeviceName() }.take(40)
        viewModelScope.launch {
            syncManager.updateDeviceName(cleaned)
            _googleSyncState.update { it.copy(deviceName = cleaned) }
            onMessage("Đã đặt tên thiết bị: $cleaned")
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            syncManager.updateAutoSync(enabled)
            _googleSyncState.update { it.copy(autoSyncEnabled = enabled) }
            if (enabled && _googleSyncState.value.isConnectedToSheet) {
                BackgroundSyncScheduler.scheduleBackgroundSync(getApplication())
                MultiDeviceSilentSyncScheduler.syncState(getApplication())
                syncWithGoogleSheets(silent = true)
            } else {
                BackgroundSyncScheduler.cancelAll(getApplication())
            }
        }
    }

    fun createNewGoogleSheet(onMessage: (String) -> Unit) {
        viewModelScope.launch {
            _googleSyncState.update { it.copy(isSyncing = true, errorMessage = null) }
            val result = syncManager.createNewSpreadsheet()
            result.onSuccess { (id, title, tabName) ->
                _googleSyncState.update {
                    it.copy(
                        spreadsheetId = id,
                        spreadsheetTitle = title,
                        sheetTabName = tabName,
                        isSyncing = false,
                        errorMessage = null
                    )
                }
                if (_googleSyncState.value.autoSyncEnabled) {
                    BackgroundSyncScheduler.scheduleBackgroundSync(getApplication())
                    MultiDeviceSilentSyncScheduler.syncState(getApplication())
                }
                onMessage("Đã tạo Google Sheet mới (tự động đồng bộ hôm nay)")
                syncWithGoogleSheets(silent = false, syncAll = false, onMessage = onMessage)
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Không thể tạo Google Sheet"
                _googleSyncState.update { it.copy(isSyncing = false, errorMessage = msg) }
                onMessage(msg)
            }
        }
    }

    fun connectExistingGoogleSheet(rawInput: String, onMessage: (String) -> Unit) {
        viewModelScope.launch {
            _googleSyncState.update { it.copy(isSyncing = true, errorMessage = null) }
            val result = syncManager.connectExistingSpreadsheet(rawInput)
            result.onSuccess { (id, title, tabName) ->
                _googleSyncState.update {
                    it.copy(
                        spreadsheetId = id,
                        spreadsheetTitle = title,
                        sheetTabName = tabName,
                        isSyncing = false,
                        errorMessage = null
                    )
                }
                if (_googleSyncState.value.autoSyncEnabled) {
                    BackgroundSyncScheduler.scheduleBackgroundSync(getApplication())
                    MultiDeviceSilentSyncScheduler.syncState(getApplication())
                }
                onMessage("Đã kết nối bảng tính \"$title\"")
                syncWithGoogleSheets(silent = false, syncAll = false, onMessage = onMessage)
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Không thể kết nối Google Sheet"
                _googleSyncState.update { it.copy(isSyncing = false, errorMessage = msg) }
                onMessage(msg)
            }
        }
    }

    fun syncWithGoogleSheets(
        silent: Boolean = false,
        syncAll: Boolean = false,
        onMessage: ((String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val current = _googleSyncState.value
            if (!current.isConnectedToSheet || current.isSyncing) return@launch
            if (silent && !current.autoSyncEnabled) return@launch

            _googleSyncState.update { it.copy(isSyncing = true, errorMessage = if (silent) it.errorMessage else null) }
            val settings = syncManager.loadSettings()
            val authoritativeCalls = _systemCalls.value.ifEmpty { allCalls.value }
            val callsToSync = if (syncAll) {
                authoritativeCalls
            } else {
                val todayStartMs = startOfTodayMillis()
                authoritativeCalls.filter { it.timestamp >= todayStartMs }
            }
            val result = syncManager.syncBidirectional(
                localCalls = callsToSync,
                settings = settings
            )
            result.onSuccess { syncResult ->
                val devices = syncResult.cloudCalls
                    .map { it.deviceName }
                    .distinct()
                    .sorted()
                val scopeLabel = if (syncAll) "tất cả" else "hôm nay"
                val summary = if (syncResult.uploadedCount > 0) {
                    "Đã đồng bộ $scopeLabel (+${syncResult.uploadedCount} mới) • Tổng ${syncResult.cloudCalls.size} dòng (${devices.size} thiết bị)"
                } else {
                    "Đã cập nhật ($scopeLabel) • Tổng ${syncResult.cloudCalls.size} cuộc gọi (${devices.size} thiết bị)"
                }
                _googleSyncState.update { state ->
                    val keptFilter = state.selectedDeviceFilter?.takeIf { it in devices }
                    state.copy(
                        isSyncing = false,
                        needsReauth = false,
                        lastSyncTimestamp = syncResult.syncedAt,
                        lastSyncSummary = summary,
                        errorMessage = null,
                        cloudCalls = syncResult.cloudCalls,
                        deviceNames = devices,
                        selectedDeviceFilter = keptFilter
                    )
                }
                if (!silent) {
                    onMessage?.invoke(summary)
                }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Đồng bộ Google Sheets thất bại"
                val reauthRequired = err is NeedsReauthException
                _googleSyncState.update {
                    it.copy(
                        isSyncing = false,
                        needsReauth = it.needsReauth || reauthRequired,
                        errorMessage = if (silent && !reauthRequired) it.errorMessage else msg
                    )
                }
                if (!silent) {
                    onMessage?.invoke(msg)
                }
            }
        }
    }

    private fun startOfTodayMillis(): Long {
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun selectDeviceFilter(deviceName: String?) {
        _googleSyncState.update { it.copy(selectedDeviceFilter = deviceName) }
    }

    fun selectTab(tab: DialerTab) {
        _selectedTab.value = tab
    }

    fun selectFilter(filter: CallFilter) {
        if (_selectedFilter.value != filter) {
            _focusedCallTarget.value = null
        }
        _selectedFilter.value = filter
        if (filter == CallFilter.CONTACTS && _contacts.value.isEmpty()) {
            viewModelScope.launch { ensureContactsLoaded() }
        }
    }

    fun selectPreviousFilter() {
        val entries = CallFilter.entries
        val currentIdx = entries.indexOf(_selectedFilter.value)
        val prevIdx = if (currentIdx <= 0) entries.lastIndex else currentIdx - 1
        _focusedCallTarget.value = null
        _selectedFilter.value = entries[prevIdx]
    }

    fun selectNextFilter() {
        val entries = CallFilter.entries
        val currentIdx = entries.indexOf(_selectedFilter.value)
        val nextIdx = if (currentIdx >= entries.lastIndex) 0 else currentIdx + 1
        _focusedCallTarget.value = null
        _selectedFilter.value = entries[nextIdx]
    }

    fun setFocusedCallTarget(
        phoneNumber: String,
        contactName: String?,
        preferredSimSlot: Int? = null
    ) {
        val cleaned = phoneNumber.trim()
        if (cleaned.isEmpty()) return
        _focusedCallTarget.value = FocusedCallTarget(
            phoneNumber = cleaned,
            contactName = contactName?.takeIf { it.isNotBlank() },
            preferredSimSlot = preferredSimSlot
        )
    }

    fun clearFocusedCallTarget() {
        _focusedCallTarget.value = null
    }

    fun moveHistorySelectionUp() {
        val current = _selectedHistoryIndex.value
        if (current > 0) {
            _selectedHistoryIndex.value = current - 1
        }
    }

    fun moveHistorySelectionDown(maxCount: Int) {
        if (maxCount <= 0) return
        val current = _selectedHistoryIndex.value
        if (current < maxCount - 1) {
            _selectedHistoryIndex.value = current + 1
        }
    }

    fun setHistorySelection(index: Int) {
        _selectedHistoryIndex.value = index.coerceAtLeast(0)
    }

    fun getSelectedCallRecord(): CallRecord? {
        val list = filteredCalls.value
        if (list.isEmpty()) return null
        val clamped = _selectedHistoryIndex.value.coerceIn(0, list.lastIndex)
        return list[clamped]
    }

    fun selectT9Match(index: Int?) {
        _selectedT9MatchIndex.value = index
        if (index != null) {
            _autoT9MatchDismissed.value = false
        }
    }

    fun dismissAutoT9Match() {
        _selectedT9MatchIndex.value = null
        _autoT9MatchDismissed.value = true
    }

    fun moveT9SelectionUp() {
        val matches = t9Matches.value
        if (matches.isEmpty()) return
        val current = _selectedT9MatchIndex.value
        _selectedT9MatchIndex.value = when {
            current == null -> 0
            current > 0 -> current - 1
            else -> 0
        }
        _autoT9MatchDismissed.value = false
    }

    fun moveT9SelectionDown() {
        val matches = t9Matches.value
        if (matches.isEmpty()) return
        val current = _selectedT9MatchIndex.value
        _selectedT9MatchIndex.value = when {
            current == null -> 0
            current < matches.lastIndex -> current + 1
            else -> matches.lastIndex
        }
        _autoT9MatchDismissed.value = false
    }

    fun resolveActiveT9Match(
        digits: String = _dialedDigits.value,
        matches: List<T9MatchResult> = t9Matches.value,
        selectedIndex: Int? = _selectedT9MatchIndex.value,
        autoDismissed: Boolean = _autoT9MatchDismissed.value
    ): T9MatchResult? {
        val cleaned = digits.trim()
        if (cleaned.isEmpty() || matches.isEmpty()) return null
        if (selectedIndex != null && selectedIndex in matches.indices) {
            return matches[selectedIndex]
        }
        if (autoDismissed) return null
        // Auto-target top T9 name match ONLY for pure T9 letter queries (digits 2-9, len >= 2)
        // so direct phone numbers (0xxx, +84xxx), hotlines (113, 198, 900), and USSD (*101#) always dial verbatim.
        val isPureT9Letters = cleaned.length >= 2 && cleaned.all { it in '2'..'9' }
        if (isPureT9Letters) {
            val normalizedDialed = T9Matcher.normalizePhoneNumber(cleaned)
            val exactNumberMatch = matches.any {
                T9Matcher.normalizePhoneNumber(it.phoneNumber) == normalizedDialed
            }
            if (!exactNumberMatch) {
                val topNameMatch = matches.firstOrNull { isT9NameMatch(it) }
                if (topNameMatch != null) return topNameMatch
            }
        }
        return null
    }

    fun resolveCurrentCallTarget(
        digits: String = _dialedDigits.value,
        matches: List<T9MatchResult> = t9Matches.value,
        selectedIndex: Int? = _selectedT9MatchIndex.value,
        autoDismissed: Boolean = _autoT9MatchDismissed.value
    ): Pair<String, String?>? {
        val cleaned = digits.trim()
        if (cleaned.isEmpty()) return null
        val activeMatch = resolveActiveT9Match(cleaned, matches, selectedIndex, autoDismissed)
        if (activeMatch != null) {
            return activeMatch.phoneNumber to activeMatch.displayName
        }
        val normalizedDialed = T9Matcher.normalizePhoneNumber(cleaned)
        val exactMatch = matches.firstOrNull {
            T9Matcher.normalizePhoneNumber(it.phoneNumber) == normalizedDialed
        }
        return cleaned to exactMatch?.displayName
    }

    private fun isT9NameMatch(match: T9MatchResult): Boolean {
        return match.matchReason.contains("T9", ignoreCase = true)
    }

    fun toggleDtmf() {
        _dtmfEnabled.value = !_dtmfEnabled.value
    }

    fun onKeyPress(key: String) {
        if (_dialedDigits.value.length >= 64) return
        if (_contacts.value.isEmpty()) {
            viewModelScope.launch { ensureContactsLoaded() }
        }
        _focusedCallTarget.value = null
        _selectedT9MatchIndex.value = null
        _autoT9MatchDismissed.value = false
        _dialedDigits.value += key
        if (_dtmfEnabled.value) {
            playDtmfTone(key)
        }
    }

    fun onHardwareKeyPress(key: String) {
        if (_selectedTab.value != DialerTab.DIALER) {
            _selectedTab.value = DialerTab.DIALER
        }
        onKeyPress(key)
    }

    fun replaceLastDigitWithPlus() {
        _selectedT9MatchIndex.value = null
        _autoT9MatchDismissed.value = false
        val current = _dialedDigits.value
        if (current.endsWith("0")) {
            _dialedDigits.value = current.dropLast(1) + "+"
        } else if (current.length < 64) {
            _dialedDigits.value = current + "+"
        }
    }

    fun onBackspace() {
        val current = _dialedDigits.value
        if (current.isNotEmpty()) {
            _selectedT9MatchIndex.value = null
            _autoT9MatchDismissed.value = false
            _dialedDigits.value = current.dropLast(1)
        }
    }

    fun onClearDigits() {
        _selectedT9MatchIndex.value = null
        _autoT9MatchDismissed.value = false
        _dialedDigits.value = ""
    }

    fun loadNumberIntoDialer(phoneNumber: String) {
        _selectedT9MatchIndex.value = null
        _autoT9MatchDismissed.value = false
        _dialedDigits.value = T9Matcher.normalizePhoneNumber(phoneNumber)
        _selectedTab.value = DialerTab.DIALER
    }

    fun openCallDetail(record: CallRecord) {
        _selectedCallDetail.value = record
    }

    fun closeCallDetail() {
        _selectedCallDetail.value = null
    }

    fun recordOutgoingCall(
        phoneNumber: String,
        explicitName: String? = null,
        simSlot: Int? = null,
        simLabel: String? = null
    ) {
        val normalized = T9Matcher.normalizePhoneNumber(phoneNumber)
        if (normalized.isEmpty()) return
        val resolvedName = explicitName
            ?: _contacts.value.firstOrNull { it.normalizedNumber == normalized }?.name
            ?: allCalls.value.firstOrNull {
                T9Matcher.normalizePhoneNumber(it.phoneNumber) == normalized && !it.contactName.isNullOrBlank()
            }?.contactName

        viewModelScope.launch {
            repository.recordOutgoingCall(
                phoneNumber = normalized,
                contactName = resolvedName,
                simSlot = simSlot,
                simLabel = simLabel
            )
        }
    }

    fun deleteCallRecord(record: CallRecord, onResult: ((Boolean) -> Unit)? = null) {
        if (_selectedCallDetail.value?.id == record.id) {
            _selectedCallDetail.value = null
        }
        viewModelScope.launch {
            val deleted = repository.deleteSingleCall(record)
            if (deleted && record.isFromSystemLog) {
                _systemCalls.update { list -> list.filterNot { it.id == record.id } }
                refreshCallLogOnly(force = true)
            }
            onResult?.invoke(deleted)
        }
    }

    fun deleteAllCallsForNumber(phoneNumber: String, onResult: ((Int) -> Unit)? = null) {
        val targetNorm = T9Matcher.normalizePhoneNumber(phoneNumber)
        if (_selectedCallDetail.value != null) {
            _selectedCallDetail.value = null
        }
        viewModelScope.launch {
            val deletedCount = repository.deleteAllCallsForPhoneNumber(phoneNumber)
            if (deletedCount > 0 && targetNorm.isNotEmpty()) {
                val targetLocal = targetNorm.removePrefix("+84").let { if (it.startsWith("0")) it else "0$it" }
                _systemCalls.update { list ->
                    list.filterNot { item ->
                        val norm = T9Matcher.normalizePhoneNumber(item.phoneNumber)
                        val itemLocal = norm.removePrefix("+84").let { if (it.startsWith("0")) it else "0$it" }
                        norm == targetNorm || itemLocal == targetLocal
                    }
                }
                refreshCallLogOnly(force = true)
            }
            onResult?.invoke(deletedCount)
        }
    }

    private fun refreshCallLogOnly(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastSystemCallsLoadMs) < 1_500L) return
        lastSystemCallsLoadMs = now
        viewModelScope.launch {
            _systemCalls.value = repository.loadSystemCallLog()
        }
    }

    private suspend fun ensureContactsLoaded(force: Boolean = false) {
        if (isLoadingContacts) return
        val now = System.currentTimeMillis()
        val shouldReload = force ||
            _contacts.value.isEmpty() ||
            (now - lastContactsLoadMs) > 60_000L
        if (!shouldReload) return
        isLoadingContacts = true
        try {
            _contacts.value = repository.loadDeviceContacts()
            lastContactsLoadMs = System.currentTimeMillis()
        } finally {
            isLoadingContacts = false
        }
    }

    fun refreshSystemData(forceContacts: Boolean = false) {
        refreshCallLogOnly(force = forceContacts)
        viewModelScope.launch {
            ensureContactsLoaded(force = forceContacts)
        }
    }

    private fun mergeCallHistory(
        local: List<CallRecord>,
        system: List<CallRecord>
    ): List<CallRecord> {
        if (system.isEmpty()) return local.sortedByDescending { it.timestamp }
        if (local.isEmpty()) return system.sortedByDescending { it.timestamp }

        // O(N + M) index of system call timestamps by normalized phone number to avoid O(N * M) scan
        val systemTimestampsByNumber = HashMap<String, MutableList<Long>>(system.size)
        for (sysItem in system) {
            val norm = T9Matcher.normalizePhoneNumber(sysItem.phoneNumber)
            systemTimestampsByNumber.getOrPut(norm) { ArrayList(2) }.add(sysItem.timestamp)
        }

        // Avoid showing a duplicate local outgoing entry if the system CallLog already captured
        // the exact same number within 15 seconds.
        val filteredLocal = local.filter { localItem ->
            val localNorm = T9Matcher.normalizePhoneNumber(localItem.phoneNumber)
            val timestamps = systemTimestampsByNumber[localNorm]
            timestamps == null || timestamps.none { ts ->
                kotlin.math.abs(ts - localItem.timestamp) <= 15_000L
            }
        }
        return (system + filteredLocal).sortedByDescending { it.timestamp }
    }

    fun saveContact(
        name: String,
        phoneNumber: String,
        onResult: (Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val saved = repository.saveContact(name, phoneNumber)
            if (saved) {
                refreshSystemData(forceContacts = true)
            }
            onResult(saved)
        }
    }

    private fun filterCalls(calls: List<CallRecord>, filter: CallFilter): List<CallRecord> {
        return when (filter) {
            CallFilter.ALL -> calls
            CallFilter.CONTACTS, CallFilter.MULTI_DEVICE -> emptyList()
            CallFilter.MISSED -> calls.filter { it.callType == CallType.MISSED }
            CallFilter.OUTGOING -> calls.filter { it.callType == CallType.OUTGOING }
            CallFilter.INCOMING -> calls.filter { it.callType == CallType.INCOMING }
            CallFilter.REJECTED -> calls.filter { it.callType == CallType.REJECTED }
        }
    }

    private fun buildContactsPageData(
        contacts: List<ContactItem>
    ): Pair<List<HistoryListEntry>, Map<String, String>> {
        if (contacts.isEmpty()) return emptyList<HistoryListEntry>() to emptyMap()

        val contactsByNorm = HashMap<String, String>(contacts.size)
        val contactEntries = ArrayList<HistoryListEntry>(contacts.size + 28)
        var currentLetter: String? = null
        for (contact in contacts) {
            if (contact.normalizedNumber.isNotEmpty() && !contactsByNorm.containsKey(contact.normalizedNumber)) {
                contactsByNorm[contact.normalizedNumber] = contact.name
            }
            val firstChar = contact.name.trim().firstOrNull()?.uppercaseChar()
            val letter = if (firstChar != null && firstChar.isLetter()) {
                T9Matcher.normalizeVietnamese(firstChar.toString()).uppercase(Locale.getDefault())
            } else {
                "#"
            }
            if (letter != currentLetter) {
                currentLetter = letter
                contactEntries.add(
                    HistoryListEntry.DateHeader(
                        key = "contact_header_$letter",
                        label = letter
                    )
                )
            }
            val initial = contact.name.firstOrNull { it.isLetterOrDigit() }
                ?.uppercaseChar()?.toString() ?: "#"
            contactEntries.add(
                HistoryListEntry.ContactRow(
                    key = "contact_${contact.id}_${contact.normalizedNumber}",
                    contact = contact,
                    formattedNumber = T9Matcher.formatPhoneNumber(contact.phoneNumber),
                    initial = initial
                )
            )
        }
        return contactEntries to contactsByNorm
    }

    private fun buildHistoryPagesUiState(
        allCalls: List<CallRecord>,
        contactEntries: List<HistoryListEntry>,
        contactsByNorm: Map<String, String>
    ): HistoryPagesUiState {
        val entriesMap = HashMap<CallFilter, List<HistoryListEntry>>(CallFilter.entries.size)
        val countsMap = HashMap<CallFilter, Int>(CallFilter.entries.size)

        entriesMap[CallFilter.CONTACTS] = contactEntries
        countsMap[CallFilter.CONTACTS] = contactsByNorm.size

        if (allCalls.isEmpty()) {
            for (filter in CallFilter.entries) {
                if (filter != CallFilter.CONTACTS) {
                    entriesMap[filter] = emptyList()
                    countsMap[filter] = 0
                }
            }
            return HistoryPagesUiState(
                entriesByFilter = entriesMap,
                countsByFilter = countsMap
            )
        }

        // Single pass: compute normalized numbers & per-number outgoing/incoming stats
        val outgoingCounts = HashMap<String, Int>(allCalls.size)
        val incomingCounts = HashMap<String, Int>(allCalls.size)
        val normalizedById = HashMap<Long, String>(allCalls.size)

        for (record in allCalls) {
            val norm = T9Matcher.normalizePhoneNumber(record.phoneNumber)
            normalizedById[record.id] = norm
            when (record.callType) {
                CallType.OUTGOING -> outgoingCounts[norm] = (outgoingCounts[norm] ?: 0) + 1
                CallType.INCOMING -> incomingCounts[norm] = (incomingCounts[norm] ?: 0) + 1
                else -> Unit
            }
        }

        val todayCal = Calendar.getInstance()
        val todayYear = todayCal.get(Calendar.YEAR)
        val todayDay = todayCal.get(Calendar.DAY_OF_YEAR)

        val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yesterdayYear = yesterdayCal.get(Calendar.YEAR)
        val yesterdayDay = yesterdayCal.get(Calendar.DAY_OF_YEAR)

        val reusableCal = Calendar.getInstance()
        val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

        for (filter in CallFilter.entries) {
            if (filter == CallFilter.CONTACTS || filter == CallFilter.MULTI_DEVICE) continue
            val pageCalls = filterCalls(allCalls, filter)
            countsMap[filter] = pageCalls.size
            if (pageCalls.isEmpty()) {
                entriesMap[filter] = emptyList()
                continue
            }

            val flatList = ArrayList<HistoryListEntry>(pageCalls.size + 8)
            var currentHeader: String? = null
            var groupLatest: CallRecord? = null
            var groupNorm: String? = null
            var groupCount = 0

            fun flushGroup(header: String) {
                val rawRec = groupLatest ?: return
                val norm = groupNorm.orEmpty()
                val resolvedName = rawRec.contactName?.takeIf { it.isNotBlank() }
                    ?: contactsByNorm[norm]
                val rec = if (resolvedName != null && rawRec.contactName != resolvedName) {
                    rawRec.copy(contactName = resolvedName)
                } else {
                    rawRec
                }
                val formattedPhone = T9Matcher.formatPhoneNumber(rec.phoneNumber)
                val isNumberTitle = rec.contactName.isNullOrBlank()
                val baseTitle = if (isNumberTitle) formattedPhone else rec.contactName!!
                val displayTitle = if (groupCount > 1) "$baseTitle ($groupCount)" else baseTitle
                val subtitleNumber = if (!isNumberTitle) formattedPhone else rec.callType.labelVi
                val initial = baseTitle.firstOrNull { it.isLetterOrDigit() }
                    ?.uppercaseChar()?.toString() ?: "#"
                val outCount = outgoingCounts[norm] ?: 0
                val inCount = incomingCounts[norm] ?: 0
                val statsText = if (outCount > 0 || inCount > 0) {
                    "Gọi: $outCount • Nhận: $inCount"
                } else {
                    null
                }
                flatList.add(
                    HistoryListEntry.CallRow(
                        key = "${filter.name}_${header}_${rec.id}_$groupCount",
                        record = rec,
                        displayTitle = displayTitle,
                        subtitleNumber = subtitleNumber,
                        isNumberTitle = isNumberTitle,
                        initial = initial,
                        avatarSeed = baseTitle,
                        timeText = timeFormat.format(Date(rec.timestamp)),
                        durationText = formatDuration(rec.durationSeconds, rec.callType),
                        statsText = statsText
                    )
                )
            }

            for (record in pageCalls) {
                reusableCal.timeInMillis = record.timestamp
                val year = reusableCal.get(Calendar.YEAR)
                val day = reusableCal.get(Calendar.DAY_OF_YEAR)
                val header = when {
                    year == todayYear && day == todayDay -> "Hôm nay"
                    year == yesterdayYear && day == yesterdayDay -> "Hôm qua"
                    else -> dateFormat.format(Date(record.timestamp))
                }
                val norm = normalizedById[record.id] ?: T9Matcher.normalizePhoneNumber(record.phoneNumber)

                if (header != currentHeader) {
                    if (currentHeader != null) {
                        flushGroup(currentHeader)
                        groupLatest = null
                    }
                    currentHeader = header
                    flatList.add(
                        HistoryListEntry.DateHeader(
                            key = "header_${filter.name}_$header",
                            label = header
                        )
                    )
                    groupLatest = record
                    groupNorm = norm
                    groupCount = 1
                } else if (norm == groupNorm) {
                    groupCount++
                } else {
                    flushGroup(header)
                    groupLatest = record
                    groupNorm = norm
                    groupCount = 1
                }
            }
            if (currentHeader != null && groupLatest != null) {
                flushGroup(currentHeader)
            }

            entriesMap[filter] = flatList
        }

        return HistoryPagesUiState(
            entriesByFilter = entriesMap,
            countsByFilter = countsMap
        )
    }

    private fun playDtmfTone(key: String) {
        val tone = when (key) {
            "0", "+" -> ToneGenerator.TONE_DTMF_0
            "1" -> ToneGenerator.TONE_DTMF_1
            "2" -> ToneGenerator.TONE_DTMF_2
            "3" -> ToneGenerator.TONE_DTMF_3
            "4" -> ToneGenerator.TONE_DTMF_4
            "5" -> ToneGenerator.TONE_DTMF_5
            "6" -> ToneGenerator.TONE_DTMF_6
            "7" -> ToneGenerator.TONE_DTMF_7
            "8" -> ToneGenerator.TONE_DTMF_8
            "9" -> ToneGenerator.TONE_DTMF_9
            "*" -> ToneGenerator.TONE_DTMF_S
            "#" -> ToneGenerator.TONE_DTMF_P
            else -> return
        }
        if (!toneGeneratorInitAttempted) {
            toneGeneratorInitAttempted = true
            toneGenerator = runCatching {
                ToneGenerator(AudioManager.STREAM_DTMF, 65)
            }.getOrNull()
        }
        runCatching { toneGenerator?.startTone(tone, 90) }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { toneGenerator?.release() }
        toneGenerator = null
    }
}
