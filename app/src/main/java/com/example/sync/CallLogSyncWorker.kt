package com.example.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.AppDatabase
import com.example.data.CallRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.io.IOException

/**
 * Background worker that automatically syncs today's new call records to Google Sheets
 * even when the app is closed or running in the background.
 */
class CallLogSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_REARM_CONTENT_OBSERVER = "rearm_content_observer"
        const val KEY_INITIAL_WAIT_MS = "initial_wait_ms"
        const val KEY_FAST_RECENT_ONLY = "fast_recent_only"
    }

    override suspend fun doWork(): Result {
        val rearmObserver = inputData.getBoolean(KEY_REARM_CONTENT_OBSERVER, false)
        val initialWaitMs = inputData.getLong(KEY_INITIAL_WAIT_MS, 0L)
        val fastRecentOnly = inputData.getBoolean(KEY_FAST_RECENT_ONLY, false)

        val syncManager = GoogleSheetsSyncManager.getInstance(applicationContext)
        val settings = syncManager.loadSettings()

        if (!settings.autoSyncEnabled || settings.spreadsheetId.isBlank() || settings.accountEmail.isBlank()) {
            BackgroundSyncScheduler.cancelAll(applicationContext)
            return Result.success()
        }

        if (initialWaitMs > 0L) {
            delay(initialWaitMs.coerceAtMost(5_000L))
        }

        return try {
            val db = AppDatabase.getInstance(applicationContext)
            val repository = CallRepository(applicationContext, db.callHistoryDao())
            val hasCallLogPerm = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.READ_CALL_LOG
            ) == PackageManager.PERMISSION_GRANTED

            val todayStartMs = GoogleSheetsSyncManager.startOfTodayMillis()
            val todayCallsToSync = if (hasCallLogPerm) {
                // Only sync authoritative incoming/missed system CallLog entries (outgoing calls excluded)
                val systemCalls = if (fastRecentOnly) {
                    repository.loadRecentSystemCalls(limit = 20)
                } else {
                    repository.loadSystemCallLog()
                }
                systemCalls.filter {
                    it.timestamp >= todayStartMs &&
                        GoogleSheetsSyncManager.isEligibleForGoogleSheetsUpload(it.callType)
                }
            } else {
                repository.localCalls.first().filter {
                    it.timestamp >= todayStartMs &&
                        GoogleSheetsSyncManager.isEligibleForGoogleSheetsUpload(it.callType)
                }
            }

            val result = syncManager.syncBidirectional(
                localCalls = todayCallsToSync,
                settings = settings
            )

            if (result.isSuccess) {
                Result.success()
            } else {
                val err = result.exceptionOrNull()
                if (err is IOException && runAttemptCount < 3) {
                    Result.retry()
                } else {
                    Result.success()
                }
            }
        } catch (e: IOException) {
            if (runAttemptCount < 3) Result.retry() else Result.success()
        } catch (_: Exception) {
            Result.success()
        } finally {
            val latest = syncManager.loadSettings()
            val canSync = latest.autoSyncEnabled &&
                latest.spreadsheetId.isNotBlank() &&
                latest.accountEmail.isNotBlank()
            if (rearmObserver && canSync) {
                BackgroundSyncScheduler.scheduleCallLogObserver(applicationContext)
            }
            if (canSync && MultiDeviceMissedCallNotifier.isEnabled(applicationContext)) {
                MultiDeviceSilentSyncScheduler.syncState(applicationContext)
            }
        }
    }
}
