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
    private const val TAG_REMINDER = "azarakhsh.reminder"
    private const val TAG_TEST = "azarakhsh.test"
    private const val TEST_NOTIFICATION_ID = 1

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
    fun postReminder(context: Context, alert: Alert) {
        if (!enabled(context)) return
        ensureChannel(context)
        val notification =
            build(
                context = context,
                title = alert.title,
                body = alert.body,
                whenMillis = alert.at,
                requestCode = notificationId(alert.id),
            )
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(TAG_REMINDER, notificationId(alert.id), notification)
        }
    }

    @SuppressLint("MissingPermission")
    fun postTest(context: Context, title: String, body: String) {
        if (!enabled(context)) return
        ensureChannel(context)
        val notification =
            build(
                context = context,
                title = title,
                body = body,
                whenMillis = System.currentTimeMillis(),
                requestCode = TEST_NOTIFICATION_ID,
            )
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(TAG_TEST, TEST_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_REMINDERS) != null) return
        val channel =
            NotificationChannel(
                    CHANNEL_REMINDERS,
                    context.getString(R.string.notification_channel_reminders),
                    NotificationManager.IMPORTANCE_HIGH,
                )
                .apply {
                    description =
                        context.getString(R.string.notification_channel_reminders_description)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setShowBadge(true)
                }
        manager.createNotificationChannel(channel)
    }

    private fun build(
        context: Context,
        title: String,
        body: String,
        whenMillis: Long,
        requestCode: Int,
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
            NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification_accent))
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setWhen(whenMillis)
                .setShowWhen(true)
                .setContentIntent(openApp)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            builder.setDefaults(NotificationCompat.DEFAULT_ALL)
        }
        return builder.build()
    }

    private fun notificationId(id: String): Int {
        val hash = id.hashCode() and 0x7fffffff
        return if (hash == 0) 1 else hash
    }
}
