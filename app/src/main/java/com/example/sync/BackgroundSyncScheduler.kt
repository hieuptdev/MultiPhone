package com.example.sync

import android.content.Context
import android.os.Build
import android.provider.CallLog
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.data.AppDatabase
import com.example.data.CallRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

object BackgroundSyncScheduler {

    private const val WORK_PERIODIC_SYNC = "google_sheets_periodic_sync"
    private const val WORK_CALLLOG_OBSERVER = "google_sheets_calllog_observer"
    private const val WORK_CALL_END_SYNC = "google_sheets_call_end_sync"

    private val fastPushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val directPushMutex = Mutex()
    @Volatile
    private var lastDirectPushFinishedMs: Long = 0L
    private const val DIRECT_PUSH_COOLDOWN_MS = 4_000L

    fun scheduleBackgroundSync(context: Context) {
        val appContext = context.applicationContext
        val workManager = WorkManager.getInstance(appContext)

        val networkConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        // Periodic fallback sync (every 15 min) that survives reboot and Android 15+ FGS timeout
        val periodicRequest = PeriodicWorkRequestBuilder<CallLogSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            WORK_PERIODIC_SYNC,
            ExistingPeriodicWorkPolicy.KEEP,
            periodicRequest
        )

        // ContentUri trigger watches Android's system CallLog table even when app is closed
        scheduleCallLogObserver(appContext)
    }

    fun scheduleCallLogObserver(context: Context) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        val contentConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .addContentUriTrigger(CallLog.Calls.CONTENT_URI, true)
            .setTriggerContentUpdateDelay(1, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(5, TimeUnit.SECONDS)
            .build()

        val observerRequest = OneTimeWorkRequestBuilder<CallLogSyncWorker>()
            .setConstraints(contentConstraints)
            .setInputData(
                workDataOf(
                    CallLogSyncWorker.KEY_REARM_CONTENT_OBSERVER to true,
                    CallLogSyncWorker.KEY_FAST_RECENT_ONLY to true
                )
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            WORK_CALLLOG_OBSERVER,
            ExistingWorkPolicy.REPLACE,
            observerRequest
        )
    }

    /**
     * Expedited WorkManager upload right after a call ends/misses so it runs immediately
     * without waiting on Doze or periodic 15-minute windows.
     */
    fun enqueueImmediateCallEndSync(context: Context) {
        val appContext = context.applicationContext
        val workManager = WorkManager.getInstance(appContext)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        // On Android 12+ (API 31+), expedited jobs run silently via JobScheduler without any
        // notification. On older Android versions, skip setExpedited so WorkManager never posts
        // a foreground service notification on the status bar.
        val builder = OneTimeWorkRequestBuilder<CallLogSyncWorker>()
            .setConstraints(constraints)
            .setInputData(
                workDataOf(
                    CallLogSyncWorker.KEY_INITIAL_WAIT_MS to 1_800L,
                    CallLogSyncWorker.KEY_FAST_RECENT_ONLY to true
                )
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        workManager.enqueueUniqueWork(
            WORK_CALL_END_SYNC,
            ExistingWorkPolicy.REPLACE,
            builder.build()
        )
    }

    /**
     * Direct in-process fast upload for missed/ended calls (~1.5s latency) used by
     * CallStateSyncReceiver (via goAsync) and DialerInCallService.
     */
    suspend fun pushRecentCallsDirect(context: Context): Boolean = directPushMutex.withLock {
        val now = System.currentTimeMillis()
        if (now - lastDirectPushFinishedMs < DIRECT_PUSH_COOLDOWN_MS) {
            return@withLock false
        }

        val appContext = context.applicationContext
        val syncManager = GoogleSheetsSyncManager.getInstance(appContext)
        val settings = syncManager.loadSettings()
        if (!settings.autoSyncEnabled || settings.spreadsheetId.isBlank() || settings.accountEmail.isBlank()) {
            return@withLock false
        }
        val db = AppDatabase.getInstance(appContext)
        val repo = CallRepository(appContext, db.callHistoryDao())
        val todayStart = GoogleSheetsSyncManager.startOfTodayMillis()

        // Wait briefly for Android Telephony to commit the missed/ended call into CallLog.Calls
        delay(1_400L)
        val firstBatch = repo.loadRecentSystemCalls(limit = 15)
            .filter {
                it.timestamp >= todayStart &&
                    GoogleSheetsSyncManager.isEligibleForGoogleSheetsUpload(it.callType)
            }
        if (firstBatch.isNotEmpty()) {
            val firstResult = syncManager.syncBidirectional(firstBatch, settings).getOrNull()
            if (firstResult != null && firstResult.uploadedCount > 0) {
                lastDirectPushFinishedMs = System.currentTimeMillis()
                return@withLock true
            }
        }

        // One short follow-up attempt for slower OEMs where CallLog commits ~2-3s after IDLE
        delay(2_000L)
        val secondBatch = repo.loadRecentSystemCalls(limit = 15)
            .filter {
                it.timestamp >= todayStart &&
                    GoogleSheetsSyncManager.isEligibleForGoogleSheetsUpload(it.callType)
            }
        if (secondBatch.isNotEmpty()) {
            val secondResult = syncManager.syncBidirectional(secondBatch, settings).getOrNull()
            lastDirectPushFinishedMs = System.currentTimeMillis()
            return@withLock secondResult != null && secondResult.uploadedCount > 0
        }
        lastDirectPushFinishedMs = System.currentTimeMillis()
        false
    }

    fun triggerImmediateUploadAsync(context: Context) {
        val appContext = context.applicationContext
        fastPushScope.launch {
            runCatching { pushRecentCallsDirect(appContext) }
        }
    }

    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        MultiDeviceSilentSyncScheduler.stop(appContext)
        val workManager = WorkManager.getInstance(appContext)
        workManager.cancelUniqueWork(WORK_PERIODIC_SYNC)
        workManager.cancelUniqueWork(WORK_CALLLOG_OBSERVER)
        workManager.cancelUniqueWork(WORK_CALL_END_SYNC)
    }
}
