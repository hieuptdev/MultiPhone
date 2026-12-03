package com.example.sync

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.CallType
import com.example.telecom.IncomingCallNotificationManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Posts refined, Google Phone-inspired native Android notifications for newly synced missed calls
 * from other devices, showing a circular contact/monogram avatar with subtle missed-call badge,
 * compact device label in the notification bar header, and quick Call Back / Message actions.
 */
object MultiDeviceMissedCallNotifier {

    const val CHANNEL_ID = "multi_device_missed_calls"
    const val EXTRA_OPEN_MULTI_DEVICE = "com.example.EXTRA_OPEN_MULTI_DEVICE"
    const val EXTRA_FILTER_DEVICE_NAME = "com.example.EXTRA_FILTER_DEVICE_NAME"

    private const val PREFS_NAME = "multi_device_missed_call_notif_prefs"
    private const val KEY_ENABLED = "notif_enabled"
    private const val KEY_BASELINE_INITIALIZED = "baseline_initialized"
    private const val KEY_SEEN_SYNC_KEYS = "seen_sync_keys"

    private const val GROUP_KEY = "com.example.GROUP_MULTI_DEVICE_MISSED_CALLS"
    private const val SUMMARY_NOTIFICATION_ID = 31_000
    private const val BASE_NOTIFICATION_ID = 31_100
    private const val MAX_STORED_KEYS = 500
    private const val MAX_INDIVIDUAL_NOTIFICATIONS_PER_BATCH = 5
    private const val RECENT_WINDOW_MS = 24L * 60L * 60L * 1000L

    // Refined Google Material 3 crimson accents
    private const val MISSED_ACCENT_COLOR = 0xFFC5221F.toInt()
    private const val MISSED_BADGE_RED = 0xFFD93025.toInt()
    private const val MISSED_SOFT_ROSE_BG = 0xFFFCE8E6.toInt()

    // Soft Material 3 tonal avatar pairs (background -> foreground)
    private val TONAL_AVATAR_PAIRS = arrayOf(
        0xFFE8F0FE.toInt() to 0xFF1967D2.toInt(), // Soft Blue
        0xFFE6F4EA.toInt() to 0xFF137333.toInt(), // Soft Green
        0xFFF3E8FD.toInt() to 0xFF7627BB.toInt(), // Soft Violet
        0xFFFEF7E0.toInt() to 0xFFB06000.toInt(), // Soft Amber
        0xFFE4F7FB.toInt() to 0xFF007B83.toInt(), // Soft Teal
        0xFFFCE8E6.toInt() to 0xFFC5221F.toInt()  // Soft Rose
    )

    @Volatile
    private var enabledStateFlow: MutableStateFlow<Boolean>? = null

    fun observeEnabled(context: Context): StateFlow<Boolean> {
        val existing = enabledStateFlow
        if (existing != null) return existing.asStateFlow()
        return synchronized(this) {
            enabledStateFlow ?: MutableStateFlow(readEnabled(context)).also {
                enabledStateFlow = it
            }
        }.asStateFlow()
    }

    fun isEnabled(context: Context): Boolean = observeEnabled(context).value

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()

        val flow = enabledStateFlow
        if (flow != null) {
            flow.value = enabled
        } else {
            synchronized(this) {
                val created = enabledStateFlow ?: MutableStateFlow(enabled).also {
                    enabledStateFlow = it
                }
                created.value = enabled
            }
        }
        if (enabled) {
            ensureNotificationChannel(context)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(appContext).areNotificationsEnabled()
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Cuộc gọi nhỡ đa thiết bị",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo tinh gọn kèm tên thiết bị khi các máy khác trong nhóm có cuộc gọi nhỡ"
            enableVibration(true)
            enableLights(true)
            lightColor = MISSED_BADGE_RED
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    fun resetBaseline(context: Context) {
        synchronized(this) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_BASELINE_INITIALIZED, false)
                .remove(KEY_SEEN_SYNC_KEYS)
                .apply()
        }
    }

    fun processSyncedCloudCalls(
        context: Context,
        cloudCalls: List<CloudCallRecord>,
        currentDeviceId: String,
        currentDeviceName: String
    ) {
        val appContext = context.applicationContext
        val newlyMissedCalls: List<CloudCallRecord> = synchronized(this) {
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val baselineInitialized = prefs.getBoolean(KEY_BASELINE_INITIALIZED, false)
            val storedKeys = prefs.getStringSet(KEY_SEEN_SYNC_KEYS, emptySet())
                ?.toMutableSet()
                ?: mutableSetOf()

            if (!baselineInitialized) {
                // First sync after connecting a sheet: record existing calls as seen without spamming old history
                val initialKeys = cloudCalls
                    .asSequence()
                    .map { it.syncKey }
                    .filter { it.isNotBlank() }
                    .take(MAX_STORED_KEYS)
                    .toSet()
                prefs.edit()
                    .putBoolean(KEY_BASELINE_INITIALIZED, true)
                    .putStringSet(KEY_SEEN_SYNC_KEYS, initialKeys)
                    .apply()
                return
            }

            val now = System.currentTimeMillis()
            val freshMissed = cloudCalls.filter { record ->
                record.callType == CallType.MISSED &&
                    record.syncKey.isNotBlank() &&
                    record.syncKey !in storedKeys &&
                    !isFromCurrentDevice(record, currentDeviceId, currentDeviceName) &&
                    (record.timestamp <= 0L || (now - record.timestamp) in 0L..RECENT_WINDOW_MS)
            }

            // Persist newest sync keys so each missed call notifies at most once
            val updatedKeys = LinkedHashSet<String>(MAX_STORED_KEYS)
            for (record in cloudCalls) {
                if (record.syncKey.isNotBlank()) {
                    updatedKeys.add(record.syncKey)
                    if (updatedKeys.size >= MAX_STORED_KEYS) break
                }
            }
            if (updatedKeys.size < MAX_STORED_KEYS) {
                for (oldKey in storedKeys) {
                    updatedKeys.add(oldKey)
                    if (updatedKeys.size >= MAX_STORED_KEYS) break
                }
            }
            prefs.edit()
                .putStringSet(KEY_SEEN_SYNC_KEYS, updatedKeys)
                .apply()

            freshMissed
        }

        if (newlyMissedCalls.isEmpty()) return
        if (!isEnabled(appContext)) return
        if (!hasNotificationPermission(appContext)) return

        ensureNotificationChannel(appContext)
        postMissedCallNotifications(appContext, newlyMissedCalls)
    }

    private fun isFromCurrentDevice(
        record: CloudCallRecord,
        currentDeviceId: String,
        currentDeviceName: String
    ): Boolean {
        val safeId = currentDeviceId.trim()
        if (safeId.isNotEmpty() && record.syncKey.startsWith("${safeId}_")) {
            return true
        }
        val safeName = currentDeviceName.trim()
        if (safeName.isNotEmpty() && record.deviceName.trim().equals(safeName, ignoreCase = true)) {
            return true
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun postMissedCallNotifications(
        context: Context,
        missedCalls: List<CloudCallRecord>
    ) {
        val manager = NotificationManagerCompat.from(context)
        val sortedBatch = missedCalls
            .sortedByDescending { it.timestamp }
            .take(MAX_INDIVIDUAL_NOTIFICATIONS_PER_BATCH)

        val isGroupedBatch = missedCalls.size >= 2
        val resolvedTitles = HashMap<String, String>(sortedBatch.size)

        for (call in sortedBatch) {
            val deviceLabel = call.deviceName.trim().ifBlank { "Thiết bị khác" }

            // Enrich with local contact name & photo when available on this device
            val resolvedInfo = IncomingCallNotificationManager.lookupCallerInfo(
                context = context,
                phoneNumber = call.phoneNumber,
                fallbackName = call.contactName
            )
            val resolvedName = resolvedInfo.displayName?.trim()?.takeIf { it.isNotEmpty() }
            val formattedNumber = call.formattedNumber.ifBlank { call.phoneNumber }
            val primaryTitle = resolvedName ?: formattedNumber
            resolvedTitles[call.syncKey] = primaryTitle

            val subtitleText = if (resolvedName != null && formattedNumber.isNotBlank()) {
                "Cuộc gọi nhỡ · $formattedNumber"
            } else {
                "Cuộc gọi nhỡ"
            }

            val avatarBitmap = createRefinedMissedCallAvatar(
                displayName = resolvedName,
                seed = resolvedName ?: call.phoneNumber,
                contactPhoto = resolvedInfo.photoBitmap
            )

            val notifId = BASE_NOTIFICATION_ID + (abs(call.syncKey.hashCode()) % 10_000)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_MULTI_DEVICE, true)
                putExtra(EXTRA_FILTER_DEVICE_NAME, deviceLabel)
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val callBackIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_DIAL
                data = Uri.parse("tel:${Uri.encode(call.phoneNumber)}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val callBackPendingIntent = PendingIntent.getActivity(
                context,
                notifId + 20_000,
                callBackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val smsIntent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("smsto:${Uri.encode(call.phoneNumber)}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val smsPendingIntent = PendingIntent.getActivity(
                context,
                notifId + 40_000,
                smsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_missed_call)
                .setLargeIcon(avatarBitmap)
                // Displays the compact device name neatly right in the notification bar header
                .setSubText(deviceLabel)
                .setContentTitle(primaryTitle)
                .setContentText(subtitleText)
                .setWhen(if (call.timestamp > 0L) call.timestamp else System.currentTimeMillis())
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setColor(MISSED_ACCENT_COLOR)
                .setAutoCancel(true)
                .setGroup(GROUP_KEY)
                .setContentIntent(openPendingIntent)
                .addAction(
                    R.drawable.ic_stat_call,
                    "Gọi lại",
                    callBackPendingIntent
                )

            if (call.phoneNumber.isNotBlank()) {
                builder.addAction(
                    R.drawable.ic_stat_sms,
                    "Nhắn tin",
                    smsPendingIntent
                )
            }

            if (isGroupedBatch) {
                // Alert once via the group summary instead of buzzing repeatedly for every item
                builder.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            }

            runCatching {
                manager.notify(notifId, builder.build())
            }
        }

        // Post refined grouped summary when 2 or more missed calls arrive together
        if (isGroupedBatch) {
            val deviceList = missedCalls
                .map { it.deviceName.trim().ifBlank { "Thiết bị khác" } }
                .distinct()
            val summarySubText = deviceList.joinToString(" · ")

            val inboxStyle = NotificationCompat.InboxStyle()
                .setBigContentTitle("${missedCalls.size} cuộc gọi nhỡ")
                .setSummaryText(summarySubText)

            for (call in sortedBatch) {
                val dev = call.deviceName.trim().ifBlank { "Thiết bị khác" }
                val caller = resolvedTitles[call.syncKey]
                    ?: call.contactName?.takeIf { it.isNotBlank() }
                    ?: call.formattedNumber
                val line = SpannableStringBuilder().apply {
                    append(caller)
                    setSpan(
                        StyleSpan(Typeface.BOLD),
                        0,
                        caller.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    append("  ·  ")
                    append(dev)
                }
                inboxStyle.addLine(line)
            }

            val openSummaryIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_MULTI_DEVICE, true)
            }
            val openSummaryPendingIntent = PendingIntent.getActivity(
                context,
                SUMMARY_NOTIFICATION_ID,
                openSummaryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val summaryIcon = createSummaryCountAvatar(missedCalls.size)

            val summaryNotification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_missed_call)
                .setLargeIcon(summaryIcon)
                .setSubText(summarySubText)
                .setContentTitle("${missedCalls.size} cuộc gọi nhỡ")
                .setContentText(deviceList.joinToString(", "))
                .setStyle(inboxStyle)
                .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setColor(MISSED_ACCENT_COLOR)
                .setAutoCancel(true)
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setContentIntent(openSummaryPendingIntent)
                .build()

            runCatching {
                manager.notify(SUMMARY_NOTIFICATION_ID, summaryNotification)
            }
        }
    }

    /**
     * Draws a crisp 128x128 circular Material 3 tonal avatar (or cropped contact photo)
     * accented with a subtle bottom-right red missed-call indicator badge.
     */
    private fun createRefinedMissedCallAvatar(
        displayName: String?,
        seed: String,
        contactPhoto: Bitmap?
    ): Bitmap {
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        if (contactPhoto != null) {
            val circlePhoto = cropToCircle(contactPhoto, size)
            canvas.drawBitmap(circlePhoto, 0f, 0f, null)
        } else {
            val initialChar = displayName
                ?.trim()
                ?.firstOrNull { it.isLetterOrDigit() }
                ?.uppercaseChar()

            val (bgColor, fgColor) = if (initialChar != null) {
                val idx = if (seed.isBlank()) 0 else abs(seed.hashCode()) % TONAL_AVATAR_PAIRS.size
                TONAL_AVATAR_PAIRS[idx]
            } else {
                MISSED_SOFT_ROSE_BG to MISSED_ACCENT_COLOR
            }

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = bgColor
                style = Paint.Style.FILL
            }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)

            if (initialChar != null) {
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = fgColor
                    textSize = 54f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    textAlign = Paint.Align.CENTER
                }
                val textY = (size / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
                canvas.drawText(initialChar.toString(), size / 2f, textY, textPaint)
            } else {
                // Refined minimal Material person silhouette
                val personPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = fgColor
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(size / 2f, size * 0.37f, size * 0.155f, personPaint)
                val clipCircle = Path().apply {
                    addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW)
                }
                canvas.save()
                canvas.clipPath(clipCircle)
                canvas.drawOval(
                    RectF(size * 0.19f, size * 0.60f, size * 0.81f, size * 1.10f),
                    personPaint
                )
                canvas.restore()
            }
        }

        // Subtle crisp crimson missed-call indicator badge at bottom-right with clean white ring
        val badgeRadius = 18f
        val badgeCx = size - badgeRadius - 3f
        val badgeCy = size - badgeRadius - 3f

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius + 3.5f, ringPaint)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MISSED_BADGE_RED
            style = Paint.Style.FILL
        }
        canvas.drawCircle(badgeCx, badgeCy, badgeRadius, badgePaint)

        // Delicate white missed-call V-bounce stroke inside the badge
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val arrowPath = Path().apply {
            // Left arrow head + bounce down-right and up-right
            moveTo(badgeCx - 7.5f, badgeCy - 4.5f)
            lineTo(badgeCx - 0.5f, badgeCy + 3.5f)
            lineTo(badgeCx + 8.0f, badgeCy - 5.0f)
        }
        canvas.drawPath(arrowPath, arrowPaint)

        val headPath = Path().apply {
            moveTo(badgeCx - 7.5f, badgeCy + 1.0f)
            lineTo(badgeCx - 7.5f, badgeCy - 4.5f)
            lineTo(badgeCx - 2.0f, badgeCy - 4.5f)
        }
        canvas.drawPath(headPath, arrowPaint)

        return bitmap
    }

    private fun createSummaryCountAvatar(count: Int): Bitmap {
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MISSED_SOFT_ROSE_BG
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)

        val label = if (count > 99) "99+" else count.toString()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MISSED_ACCENT_COLOR
            textSize = if (label.length >= 3) 40f else 52f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val textY = (size / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(label, size / 2f, textY, textPaint)
        return bitmap
    }

    private fun cropToCircle(source: Bitmap, size: Int): Bitmap {
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val destRect = Rect(0, 0, size, size)

        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)

        val srcSize = minOf(source.width, source.height)
        val left = (source.width - srcSize) / 2
        val top = (source.height - srcSize) / 2
        val srcRect = Rect(left, top, left + srcSize, top + srcSize)
        canvas.drawBitmap(source, srcRect, destRect, paint)
        return output
    }

    private fun readEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)
    }
}
