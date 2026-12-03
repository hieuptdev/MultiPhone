package com.example.sync

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Silent, zero-notification background scheduler for fast multi-device missed call polling.
 * Uses AlarmManager.setAndAllowWhileIdle (no Foreground Service, no status bar icon/notification,
 * no special permissions) combined with lightweight tail-row Google Sheets delta reads.
 */
object MultiDeviceSilentSyncScheduler {

    internal const val ACTION_SILENT_POLL = "com.example.sync.ACTION_SILENT_MULTI_DEVICE_POLL"
    internal const val EXTRA_ERROR_COUNT = "extra_error_count"

    private const val ALARM_REQUEST_CODE = 30_960
    private const val LEGACY_FGS_NOTIFICATION_ID = 30_950
    private const val LEGACY_WORKER_NOTIFICATION_ID = 30_955
    private const val LEGACY_LIVE_CHANNEL_ID = "multi_device_live_sync_channel"

    internal const val POLL_SCREEN_ON_MS = 15_000L
    internal const val POLL_SCREEN_OFF_MS = 30_000L
    internal const val MAX_BACKOFF_MS = 90_000L

    private val _isActive = MutableStateFlow(false)
    val isActiveFlow: StateFlow<Boolean> = _isActive.asStateFlow()
    val isActive: Boolean
        get() = _isActive.value

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Immediately removes any legacy foreground-service status notification or channel
     * so nothing remains on the Android status bar.
     */
    fun clearLegacyStatusNotification(context: Context) {
        val appContext = context.applicationContext
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            nm.cancel(LEGACY_FGS_NOTIFICATION_ID)
            nm.cancel(LEGACY_WORKER_NOTIFICATION_ID)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.deleteNotificationChannel(LEGACY_LIVE_CHANNEL_ID)
            }
        }
    }

    /**
     * Evaluates current sync + missed-call notification settings and enables or disables
     * silent background polling (without showing any status bar notification).
     */
    fun syncState(context: Context) {
        val appContext = context.applicationContext
        clearLegacyStatusNotification(appContext)
        scope.launch {
            val settings = GoogleSheetsSyncManager.getInstance(appContext).loadSettings()
            val shouldRun = settings.accountEmail.isNotBlank() &&
                settings.spreadsheetId.isNotBlank() &&
                settings.autoSyncEnabled &&
                MultiDeviceMissedCallNotifier.isEnabled(appContext)
            if (shouldRun) {
                _isActive.value = true
                scheduleNextPoll(
                    context = appContext,
                    delayMs = nextBaseIntervalMs(appContext),
                    consecutiveErrors = 0
                )
            } else {
                stop(appContext)
            }
        }
    }

    fun scheduleNextPoll(
        context: Context,
        delayMs: Long,
        consecutiveErrors: Int = 0
    ) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(appContext, consecutiveErrors)
        val triggerAt = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(10_000L)

        _isActive.value = true
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            } else {
                alarmManager.set(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }
        }
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        clearLegacyStatusNotification(appContext)
        _isActive.value = false
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(appContext, consecutiveErrors = 0)
        runCatching {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    internal fun nextBaseIntervalMs(context: Context): Long {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val interactive = runCatching { pm?.isInteractive == true }.getOrDefault(true)
        return if (interactive) POLL_SCREEN_ON_MS else POLL_SCREEN_OFF_MS
    }

    private fun buildPendingIntent(context: Context, consecutiveErrors: Int): PendingIntent {
        val intent = Intent(context, MultiDevicePollReceiver::class.java).apply {
            action = ACTION_SILENT_POLL
            putExtra(EXTRA_ERROR_COUNT, consecutiveErrors)
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/**
 * Silent background broadcast receiver triggered by AlarmManager.setAndAllowWhileIdle.
 * Performs a lightweight ~250ms tail-row Google Sheets check via goAsync() and posts
 * missed-call alerts from other devices without ever creating a persistent status-bar notification.
 */
class MultiDevicePollReceiver : BroadcastReceiver() {

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != MultiDeviceSilentSyncScheduler.ACTION_SILENT_POLL) return

        val appContext = context.applicationContext
        val previousErrors = intent.getIntExtra(MultiDeviceSilentSyncScheduler.EXTRA_ERROR_COUNT, 0)
        val pendingResult = goAsync()

        receiverScope.launch {
            try {
                val syncManager = GoogleSheetsSyncManager.getInstance(appContext)
                val settings = syncManager.loadSettings()
                val eligible = settings.accountEmail.isNotBlank() &&
                    settings.spreadsheetId.isNotBlank() &&
                    settings.autoSyncEnabled &&
                    MultiDeviceMissedCallNotifier.isEnabled(appContext)

                if (!eligible) {
                    MultiDeviceSilentSyncScheduler.stop(appContext)
                    return@launch
                }

                if (!isNetworkConnected(appContext)) {
                    val nextDelay = MultiDeviceSilentSyncScheduler.MAX_BACKOFF_MS
                    MultiDeviceSilentSyncScheduler.scheduleNextPoll(appContext, nextDelay, previousErrors)
                    return@launch
                }

                val pollResult = syncManager.pollNewRemoteCalls(settings)
                if (pollResult.isSuccess) {
                    val baseDelay = MultiDeviceSilentSyncScheduler.nextBaseIntervalMs(appContext)
                    MultiDeviceSilentSyncScheduler.scheduleNextPoll(appContext, baseDelay, consecutiveErrors = 0)
                } else {
                    val err = pollResult.exceptionOrNull()
                    if (err is NeedsReauthException) {
                        MultiDeviceSilentSyncScheduler.stop(appContext)
                    } else {
                        val nextErrors = (previousErrors + 1).coerceAtMost(4)
                        val isRateLimited = err?.message?.contains("429") == true
                        val base = if (isRateLimited) 35_000L else MultiDeviceSilentSyncScheduler.nextBaseIntervalMs(appContext)
                        val backoffDelay = (base * (1L shl (nextErrors - 1)))
                            .coerceAtMost(MultiDeviceSilentSyncScheduler.MAX_BACKOFF_MS)
                        MultiDeviceSilentSyncScheduler.scheduleNextPoll(appContext, backoffDelay, nextErrors)
                    }
                }
            } catch (_: Exception) {
                val fallbackDelay = MultiDeviceSilentSyncScheduler.nextBaseIntervalMs(appContext)
                MultiDeviceSilentSyncScheduler.scheduleNextPoll(appContext, fallbackDelay, (previousErrors + 1).coerceAtMost(4))
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }

    private fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
