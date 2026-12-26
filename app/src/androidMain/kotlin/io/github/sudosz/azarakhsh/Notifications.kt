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
import android.os.Bundle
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
    private const val EXTRA_COUNTDOWN = "io.github.sudosz.azarakhsh.extra.COUNTDOWN"
    private const val EXTRA_COUNTDOWN_ALERT_ID =
        "io.github.sudosz.azarakhsh.extra.COUNTDOWN_ALERT_ID"
    private const val EXTRA_COUNTDOWN_ALERT_AT =
        "io.github.sudosz.azarakhsh.extra.COUNTDOWN_ALERT_AT"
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
    fun postReminder(
        context: Context,
        alert: Alert,
        style: ReminderStyle,
        countdownTarget: Long? = null,
        snoozeLabel: String? = null,
        batteryHint: (() -> String?)? = null,
        source: TaskerPostSource = TaskerPostSource.SCHEDULED_REMINDER,
    ): Boolean {
        if (!enabled(context)) return false
        val channel = ensureChannel(context, style)
        val now = System.currentTimeMillis()
        val hint = runCatching { batteryHint?.invoke() }.getOrNull()?.takeIf { it.isNotBlank() }
        val body = listOfNotNull(alert.body.takeIf { it.isNotBlank() }, hint).joinToString("\n")
        val notification =
            build(
                context = context,
                title = alert.title,
                body = body,
                whenMillis = alert.at,
                requestCode = notificationId(alert.id),
                style = style,
                channel = channel,
                alert = alert,
                countdownTarget = countdownTarget,
                now = now,
                snoozeLabel = snoozeLabel,
            )
        val posted = runCatching {
            NotificationManagerCompat.from(context)
                .notify(TAG_REMINDER, notificationId(alert.id), notification)
        }
            .isSuccess
        if (posted) notifyTaskerAfterPost(context, alert, source, channel)
        return posted
    }

    /** Best-effort local automation only after the reminder notification actually posted. */
    private fun notifyTaskerAfterPost(
        context: Context,
        alert: Alert,
        source: TaskerPostSource,
        channelId: String,
    ) {
        runCatching {
            val channelStatus = selectedChannelStatus(context, channelId)
            val platform = AndroidPlatform(context)
            val state = load(platform)
            platform.routeTaskerEvent(
                state = state,
                alert = alert,
                now = System.currentTimeMillis(),
                source = source,
                posted = true,
                channelStatus = channelStatus,
            )
        }
    }

    /** On API 26+, only a known, non-blocked selected channel may emit the Tasker event. */
    private fun selectedChannelStatus(context: Context, channelId: String): TaskerChannelStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return TaskerChannelStatus.ALLOWED
        val channel = runCatching {
            context
                .getSystemService(NotificationManager::class.java)
                ?.getNotificationChannel(channelId)
        }
            .getOrNull()
        return taskerChannelStatus(channel?.importance)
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

    fun cancelReminder(context: Context, alertId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(TAG_REMINDER, notificationId(alertId))
        }
    }

    fun reconcileCountdowns(context: Context, state: Household?, now: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val active = runCatching { manager.activeNotifications }.getOrNull() ?: return
        val compat = NotificationManagerCompat.from(context)
        for (status in active) {
            if (status.tag != TAG_REMINDER) continue
            val extras = status.notification?.extras ?: continue
            if (!extras.getBoolean(EXTRA_COUNTDOWN, false)) continue
            val alertId = extras.getString(EXTRA_COUNTDOWN_ALERT_ID)
            val alertAt = extras.getLong(EXTRA_COUNTDOWN_ALERT_AT, Long.MIN_VALUE)
            val valid =
                alertId != null &&
                    status.id == notificationId(alertId) &&
                    state?.countdownTarget(Alert(alertId, alertAt, "", ""), now) != null
            if (!valid) {
                runCatching { compat.cancel(TAG_REMINDER, status.id) }
            }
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
        alert: Alert? = null,
        countdownTarget: Long? = null,
        now: Long = whenMillis,
        snoozeLabel: String? = null,
    ): Notification {
        val timer =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && alert != null) {
                countdownTiming(countdownTarget, now)
            } else {
                null
            }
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
                .setWhen(timer?.target ?: whenMillis)
                .setShowWhen(true)
                .setContentIntent(openApp)
        if (timer != null && alert != null) {
            builder.setUsesChronometer(true).setChronometerCountDown(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder
                    .setTimeoutAfter(timer.remainingMs)
                    .addExtras(
                        Bundle().apply {
                            putBoolean(EXTRA_COUNTDOWN, true)
                            putString(EXTRA_COUNTDOWN_ALERT_ID, alert.id)
                            putLong(EXTRA_COUNTDOWN_ALERT_AT, alert.at)
                        },
                    )
            }
        }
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
        if (snoozeLabel != null && alert != null) {
            val snooze =
                SnoozeIntents.pendingIntent(
                    context,
                    SnoozeReceiver.ACTION_SNOOZE,
                    alert.id,
                    alert.at,
                    PendingIntent.FLAG_UPDATE_CURRENT,
                )
            if (snooze != null) {
                builder.addAction(R.drawable.ic_notification, snoozeLabel, snooze)
            }
        }
        return builder.build()
    }

    private fun notificationId(id: String): Int {
        val hash = id.hashCode() and 0x7fffffff
        return if (hash == 0) 1 else hash
    }
}
