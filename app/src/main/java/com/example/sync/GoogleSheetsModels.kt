package com.example.sync

import androidx.compose.runtime.Immutable
import com.example.data.CallType

@Immutable
data class CloudCallRecord(
    val syncKey: String,
    val deviceName: String,
    val contactName: String?,
    val phoneNumber: String,
    val formattedNumber: String,
    val callType: CallType,
    val formattedTime: String,
    val durationSeconds: Long,
    val durationText: String,
    val timestamp: Long,
    val initial: String
)

enum class SyncMode {
    CUSTOM_API,
    GOOGLE_SHEETS
}

@Immutable
data class GoogleSyncUiState(
    val syncMode: SyncMode = SyncMode.GOOGLE_SHEETS,
    val customApiUrl: String = "",
    val hasCustomApiKey: Boolean = false,
    val isSignedIn: Boolean = false,
    val needsReauth: Boolean = false,
    val accountName: String = "",
    val accountEmail: String = "",
    val deviceName: String = "",
    val deviceId: String = "",
    val spreadsheetId: String = "",
    val spreadsheetTitle: String = "",
    val sheetTabName: String = "CallHistory",
    val autoSyncEnabled: Boolean = true,
    val isSyncing: Boolean = false,
    val lastSyncTimestamp: Long = 0L,
    val lastSyncSummary: String = "",
    val errorMessage: String? = null,
    val cloudCalls: List<CloudCallRecord> = emptyList(),
    val deviceNames: List<String> = emptyList(),
    val selectedDeviceFilter: String? = null
) {
    val isConnectedToSheet: Boolean
        get() = when (syncMode) {
            SyncMode.CUSTOM_API -> customApiUrl.isNotBlank()
            SyncMode.GOOGLE_SHEETS -> isSignedIn && spreadsheetId.isNotBlank()
        }

    val activeConnectionLabel: String
        get() = when (syncMode) {
            SyncMode.CUSTOM_API -> {
                val host = CustomApiSyncClient.extractDisplayHost(customApiUrl)
                if (host.isNotBlank()) "API: $host" else "API riêng đã kết nối"
            }
            SyncMode.GOOGLE_SHEETS -> spreadsheetTitle.ifBlank { "Google Sheet đã kết nối" }
        }

    val spreadsheetUrl: String
        get() = if (spreadsheetId.isNotBlank()) {
            "https://docs.google.com/spreadsheets/d/$spreadsheetId/edit"
        } else {
            ""
        }
}
