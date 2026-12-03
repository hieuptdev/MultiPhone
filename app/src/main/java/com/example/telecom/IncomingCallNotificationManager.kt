package com.example.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import android.os.PowerManager
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.R
import com.example.data.T9Matcher
import kotlin.math.abs

data class ResolvedCallerInfo(
    val displayName: String?,
    val photoBitmap: Bitmap?
)

object IncomingCallNotificationManager {
    private const val CHANNEL_ID = "google_style_incoming_call_v1"
    private const val CHANNEL_NAME = "Cuộc gọi đến"
    private const val CHANNEL_DESCRIPTION = "Hiển thị thẻ cuộc gọi đến kiểu Google khi đang sử dụng điện thoại"

    // Single fixed notification ID so only 1 call card is ever displayed.
    const val CALL_NOTIFICATION_ID = 32_001

    private const val REQ_CONTENT = 42_001
    private const val REQ_ANSWER = 42_002
    private const val REQ_DECLINE = 42_003
    private const val REQ_HANGUP = 42_004

    // Google Phone Material accent colors
    private const val GOOGLE_ANSWER_GREEN = 0xFF1E8E3E.toInt()
    private const val GOOGLE_DECLINE_RED = 0xFFD93025.toInt()

    private val GOOGLE_AVATAR_PALETTE = intArrayOf(
        0xFF1A73E8.toInt(), // Google Blue
        0xFF1E8E3E.toInt(), // Google Green
        0xFF00796B.toInt(), // Google Teal
        0xFF3949AB.toInt(), // Indigo
        0xFF7B1FA2.toInt(), // Purple
        0xFFE65100.toInt(), // Deep Orange
        0xFFC2185B.toInt(), // Pink
        0xFF0277BD.toInt()  // Light Blue
    )

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = CHANNEL_DESCRIPTION
            // Telecom/system already handles phone ringtone and vibration; keep channel silent to avoid double-ringing.
            setSound(null, null)
            enableVibration(false)
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }
        nm.createNotificationChannel(channel)
    }

    /**
     * Returns true when the screen is turned on and unlocked (user is actively using the phone).
     */
    fun isUserActivelyUsingPhone(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isInteractive = powerManager?.isInteractive ?: true
        val isLocked = keyguardManager?.isKeyguardLocked ?: false
        return isInteractive && !isLocked
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * Shows or updates the single Google Phone-style incoming call card (NotificationCompat.CallStyle.forIncomingCall).
     * Returns true if the notification was posted, false if notification permissions are unavailable.
     */
    @SuppressLint("MissingPermission")
    fun showIncomingCallCard(
        context: Context,
        phoneNumber: String,
        callerName: String?,
        photoBitmap: Bitmap? = null,
        isUpdate: Boolean = false
    ): Boolean {
        if (!canPostNotifications(context)) return false
        ensureChannel(context)

        val formattedNumber = T9Matcher.formatPhoneNumber(phoneNumber).ifBlank { "Số ẩn" }
        val cleanName = callerName?.trim()?.takeIf { it.isNotEmpty() }
        val displayTitle = cleanName ?: formattedNumber
        val subtitleText = if (cleanName != null) formattedNumber else "Cuộc gọi đến"

        val avatarBitmap = photoBitmap?.let { cropToCircleBitmap(it) }
            ?: createGoogleAvatarBitmap(displayName = cleanName, seed = cleanName ?: phoneNumber)

        val callerPerson = Person.Builder()
            .setName(displayTitle)
            .setIcon(IconCompat.createWithBitmap(avatarBitmap))
            .setImportant(true)
            .build()

        // Tapping the card body expands to OngoingCallActivity
        val openCallIntent = Intent(context, OngoingCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            REQ_CONTENT,
            openCallIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Answer launches OngoingCallActivity directly with auto-answer flag (avoids Android 12+ trampoline restriction)
        val answerIntent = Intent(context, OngoingCallActivity::class.java).apply {
            action = OngoingCallActivity.ACTION_ANSWER_FROM_CARD
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val answerPendingIntent = PendingIntent.getActivity(
            context,
            REQ_ANSWER,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Decline executes via BroadcastReceiver without launching any Activity (keeps user in their current app)
        val declineIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_DECLINE_CALL
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            REQ_DECLINE,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val callStyle = NotificationCompat.CallStyle.forIncomingCall(
            callerPerson,
            declinePendingIntent,
            answerPendingIntent
        )
            .setAnswerButtonColorHint(GOOGLE_ANSWER_GREEN)
            .setDeclineButtonColorHint(GOOGLE_DECLINE_RED)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(displayTitle)
            .setContentText(subtitleText)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(GOOGLE_ANSWER_GREEN)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(isUpdate)
            .setContentIntent(contentPendingIntent)
            // On unlocked active screens, Android SystemUI converts fullScreenIntent into a pinned heads-up CallStyle card;
            // on locked/off screens, SystemUI wakes up into OngoingCallActivity.
            .setFullScreenIntent(contentPendingIntent, true)
            .setStyle(callStyle)
            .addPerson(callerPerson)

        if (cleanName != null) {
            builder.setSubText("Cuộc gọi đến")
        }

        return runCatching {
            NotificationManagerCompat.from(context).notify(CALL_NOTIFICATION_ID, builder.build())
            true
        }.getOrDefault(false)
    }

    /**
     * Replaces the same single notification ID with a compact Google-style ongoing call card
     * when a call is active without the full-screen Activity (e.g., answered via Bluetooth/headset).
     */
    @SuppressLint("MissingPermission")
    fun showOngoingCallCard(
        context: Context,
        phoneNumber: String,
        callerName: String?,
        photoBitmap: Bitmap? = null,
        connectedAtMs: Long? = null
    ) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val formattedNumber = T9Matcher.formatPhoneNumber(phoneNumber).ifBlank { "Đang gọi" }
        val cleanName = callerName?.trim()?.takeIf { it.isNotEmpty() }
        val displayTitle = cleanName ?: formattedNumber
        val subtitleText = if (cleanName != null) formattedNumber else "Đang trong cuộc gọi"

        val avatarBitmap = photoBitmap?.let { cropToCircleBitmap(it) }
            ?: createGoogleAvatarBitmap(displayName = cleanName, seed = cleanName ?: phoneNumber)

        val callerPerson = Person.Builder()
            .setName(displayTitle)
            .setIcon(IconCompat.createWithBitmap(avatarBitmap))
            .setImportant(true)
            .build()

        val openCallIntent = Intent(context, OngoingCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            REQ_CONTENT,
            openCallIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hangupIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_HANGUP_CALL
        }
        val hangupPendingIntent = PendingIntent.getBroadcast(
            context,
            REQ_HANGUP,
            hangupIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val callStyle = NotificationCompat.CallStyle.forOngoingCall(
            callerPerson,
            hangupPendingIntent
        ).setDeclineButtonColorHint(GOOGLE_DECLINE_RED)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(displayTitle)
            .setContentText(subtitleText)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(GOOGLE_ANSWER_GREEN)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(connectedAtMs != null)
            .setWhen(connectedAtMs ?: System.currentTimeMillis())
            .setContentIntent(contentPendingIntent)
            .setStyle(callStyle)
            .addPerson(callerPerson)

        runCatching {
            NotificationManagerCompat.from(context).notify(CALL_NOTIFICATION_ID, builder.build())
        }
    }

    fun cancelCallNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID)
        }
    }

    /**
     * Resolves contact display name and optional thumbnail photo from Android Contacts.
     * Safe to call on Dispatchers.IO.
     */
    fun lookupCallerInfo(
        context: Context,
        phoneNumber: String,
        fallbackName: String?
    ): ResolvedCallerInfo {
        val trimmedFallback = fallbackName?.trim()?.takeIf { it.isNotEmpty() }
        if (phoneNumber.isBlank()) {
            return ResolvedCallerInfo(displayName = trimmedFallback, photoBitmap = null)
        }
        val hasContactsPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContactsPermission) {
            return ResolvedCallerInfo(displayName = trimmedFallback, photoBitmap = null)
        }

        return runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            val projection = arrayOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI
            )
            context.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                    val photoUriString = cursor.getString(1)
                    val bitmap = photoUriString?.let { uriStr ->
                        runCatching {
                            context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                                BitmapFactory.decodeStream(stream)
                            }
                        }.getOrNull()
                    }
                    return@runCatching ResolvedCallerInfo(
                        displayName = name ?: trimmedFallback,
                        photoBitmap = bitmap
                    )
                }
            }
            ResolvedCallerInfo(displayName = trimmedFallback, photoBitmap = null)
        }.getOrElse {
            ResolvedCallerInfo(displayName = trimmedFallback, photoBitmap = null)
        }
    }

    private fun cropToCircleBitmap(source: Bitmap): Bitmap {
        val size = 128
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, size, size)

        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)

        val srcSize = minOf(source.width, source.height)
        val left = (source.width - srcSize) / 2
        val top = (source.height - srcSize) / 2
        val srcRect = Rect(left, top, left + srcSize, top + srcSize)
        canvas.drawBitmap(source, srcRect, rect, paint)
        return output
    }

    private fun createGoogleAvatarBitmap(displayName: String?, seed: String): Bitmap {
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val colorIndex = if (seed.isBlank()) 0 else abs(seed.hashCode()) % GOOGLE_AVATAR_PALETTE.size
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = GOOGLE_AVATAR_PALETTE[colorIndex]
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)

        val initialChar = displayName
            ?.trim()
            ?.firstOrNull { it.isLetterOrDigit() }
            ?.uppercaseChar()

        if (initialChar != null) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 56f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            val textY = (size / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
            canvas.drawText(initialChar.toString(), size / 2f, textY, textPaint)
        } else {
            // Crisp Google-style person silhouette for unsaved numbers
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            // Head circle
            canvas.drawCircle(size / 2f, size * 0.37f, size * 0.16f, iconPaint)
            // Shoulders arc clipped to avatar circle
            val clipPath = Path().apply {
                addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clipPath)
            val shoulders = RectF(
                size * 0.17f,
                size * 0.60f,
                size * 0.83f,
                size * 1.12f
            )
            canvas.drawOval(shoulders, iconPaint)
            canvas.restore()
        }

        return bitmap
    }
}
