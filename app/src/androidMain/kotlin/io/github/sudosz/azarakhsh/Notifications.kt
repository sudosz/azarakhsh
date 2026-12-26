package io.github.sudosz.azarakhsh

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

internal object Notifications {
    private const val CHANNEL_REMINDERS = "outage_reminders"
    private const val CHANNEL_REMINDERS_SILENT = "outage_reminders_silent"
    private const val CHANNEL_REMINDERS_VIBRATE = "outage_reminders_vibrate"
    private const val TAG_REMINDER = "azarakhsh.reminder"
    private const val TAG_TEST = "azarakhsh.test"
    private const val TEST_NOTIFICATION_ID = 1
    private val VIBRATION_PATTERN = longArrayOf(0, 500, 250, 500)

    fun enabled(context: Context): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission")
    fun postReminder(context: Context, alert: Alert, style: ReminderStyle) {
        if (!enabled(context)) return
        val channel = ensureChannel(context, style)
        val notification =
            build(
                context = context,
                title = alert.title,
                body = alert.body,
                whenMillis = alert.at,
                requestCode = notificationId(alert.id),
                style = style,
                channel = channel,
            )
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(TAG_REMINDER, notificationId(alert.id), notification)
        }
    }

    @SuppressLint("MissingPermission")
    fun postTest(context: Context, title: String, body: String) {
        if (!enabled(context)) return
        val channel = ensureChannel(context, ReminderStyle.NORMAL)
        val notification =
            build(
                context = context,
                title = title,
                body = body,
                whenMillis = System.currentTimeMillis(),
                requestCode = TEST_NOTIFICATION_ID,
                style = ReminderStyle.NORMAL,
                channel = channel,
            )
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(TAG_TEST, TEST_NOTIFICATION_ID, notification)
        }
    }

    private fun channelId(style: ReminderStyle): String =
        when (style) {
            ReminderStyle.NORMAL -> CHANNEL_REMINDERS
            ReminderStyle.SILENT -> CHANNEL_REMINDERS_SILENT
            ReminderStyle.VIBRATE -> CHANNEL_REMINDERS_VIBRATE
        }

    private fun ensureChannel(context: Context, style: ReminderStyle): String {
        val id = channelId(style)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return id
        val manager = context.getSystemService(NotificationManager::class.java)
        // Never recreate or edit an existing channel; the user may have disabled or tuned it.
        if (manager.getNotificationChannel(id) != null) return id
        val channel =
            when (style) {
                ReminderStyle.NORMAL ->
                    NotificationChannel(
                            id,
                            context.getString(R.string.notification_channel_reminders),
                            NotificationManager.IMPORTANCE_HIGH,
                        )
                        .apply {
                            description =
                                context.getString(
                                    R.string.notification_channel_reminders_description,
                                )
                            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                            setShowBadge(true)
                        }
                ReminderStyle.SILENT ->
                    NotificationChannel(
                            id,
                            context.getString(R.string.notification_channel_reminders_silent),
                            NotificationManager.IMPORTANCE_LOW,
                        )
                        .apply {
                            description =
                                context.getString(
                                    R.string.notification_channel_reminders_silent_description,
                                )
                            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                            setShowBadge(true)
                            setSound(null, null)
                            enableVibration(false)
                        }
                ReminderStyle.VIBRATE ->
                    NotificationChannel(
                            id,
                            context.getString(R.string.notification_channel_reminders_vibrate),
                            NotificationManager.IMPORTANCE_DEFAULT,
                        )
                        .apply {
                            description =
                                context.getString(
                                    R.string.notification_channel_reminders_vibrate_description,
                                )
                            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                            setShowBadge(true)
                            setSound(null, null)
                            enableVibration(true)
                            vibrationPattern = VIBRATION_PATTERN
                        }
            }
        manager.createNotificationChannel(channel)
        return id
    }

    private fun build(
        context: Context,
        title: String,
        body: String,
        whenMillis: Long,
        requestCode: Int,
        style: ReminderStyle,
        channel: String,
    ): Notification {
        val openApp =
            PendingIntent.getActivity(
                context,
                requestCode,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val builder =
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification_accent))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setWhen(whenMillis)
                .setShowWhen(true)
                .setContentIntent(openApp)
        when (style) {
            ReminderStyle.NORMAL -> {
                builder.setPriority(NotificationCompat.PRIORITY_HIGH)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    builder.setDefaults(NotificationCompat.DEFAULT_ALL)
                }
            }
            ReminderStyle.SILENT -> {
                builder.setPriority(NotificationCompat.PRIORITY_LOW)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    builder.setDefaults(0).setSound(null).setVibrate(null)
                }
            }
            ReminderStyle.VIBRATE -> {
                builder.setPriority(NotificationCompat.PRIORITY_DEFAULT)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    builder.setDefaults(0).setSound(null).setVibrate(VIBRATION_PATTERN)
                }
            }
        }
        return builder.build()
    }

    private fun notificationId(id: String): Int {
        val hash = id.hashCode() and 0x7fffffff
        return if (hash == 0) 1 else hash
    }
}
