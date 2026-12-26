package io.github.sudosz.azarakhsh.wear

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/**
 * Persists the validated watch plan and schedules inexact local alarms only after both the phone
 * opted in (plan enabled) and the watch granted its own consent and notification permission.
 */
internal object WearReminderStore {
    private const val PREFS = "wear_reminders"
    private const val KEY_TIMESTAMP = "timestamp"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_PLAN = "plan"
    private const val KEY_CONSENT = "consent"
    private const val ACTION_REMINDER = "io.github.sudosz.azarakhsh.wear.action.REMINDER"
    const val EXTRA_AT = "io.github.sudosz.azarakhsh.wear.extra.AT"
    const val EXTRA_KIND = "io.github.sudosz.azarakhsh.wear.extra.KIND"
    private const val CHANNEL_ID = "wear_outage_reminders"
    private const val NOTIFICATION_TAG = "azarakhsh.wear.reminder"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun read(context: Context): WearWatchStoreState {
        val prefs = prefs(context)
        val timestamp = prefs.getLong(KEY_TIMESTAMP, 0L)
        if (timestamp <= 0L) return WearWatchStoreState()
        val summary = prefs.getString(KEY_SUMMARY, "") ?: ""
        val plan =
            prefs.getString(KEY_PLAN, null)?.let(::decodeWearPlan) ?: WearReminderPlan.DISABLED
        return WearWatchStoreState(timestamp = timestamp, summary = summary, plan = plan)
    }

    private fun write(context: Context, state: WearWatchStoreState) {
        prefs(context).edit {
            if (state.timestamp > 0L) {
                putLong(KEY_TIMESTAMP, state.timestamp)
                putString(KEY_SUMMARY, state.summary ?: "")
                putString(KEY_PLAN, encodeWearPlan(state.plan))
            } else {
                remove(KEY_TIMESTAMP)
                remove(KEY_SUMMARY)
                remove(KEY_PLAN)
            }
        }
    }

    @Synchronized
    fun watchState(context: Context): WatchState {
        val state = read(context)
        return WatchState(state.summary, state.timestamp, state.plan)
    }

    @Synchronized
    fun consent(context: Context): Boolean = prefs(context).getBoolean(KEY_CONSENT, false)

    @Synchronized
    fun setConsent(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_CONSENT, enabled) }
        if (!enabled) cancelActiveNotifications(context)
        reconcileScheduling(context, System.currentTimeMillis())
    }

    fun notificationsEnabled(context: Context): Boolean {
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

    @Synchronized
    fun applyState(context: Context, incoming: WatchState, now: Long): Boolean {
        val current = read(context)
        val updated = current.apply(incoming) ?: return false
        cancelAlarms(context, current.plan)
        write(context, updated)
        if (!updated.plan.enabled) cancelActiveNotifications(context)
        scheduleAlarms(context, updated, now)
        return true
    }

    @Synchronized
    fun clear(context: Context) {
        val current = read(context)
        cancelAlarms(context, current.plan)
        write(context, current.cleared())
        cancelActiveNotifications(context)
    }

    @Synchronized
    fun reconcileScheduling(context: Context, now: Long) {
        val current = read(context)
        val pruned = current.prune(now)
        cancelAlarms(context, current.plan)
        if (pruned != current) write(context, pruned)
        if (current.plan.enabled && !pruned.plan.enabled) cancelActiveNotifications(context)
        scheduleAlarms(context, pruned, now)
    }

    /**
     * Called when the watch UI resumes: keeps already-pending alarms (so an inexact alarm that is
     * running late is not dropped), schedules future reminders only if consent and notification
     * permission still allow delivery, and cancels them otherwise.
     */
    @Synchronized
    fun ensureScheduled(context: Context, now: Long) {
        val current = read(context)
        if (
            WearReminderPolicy.shouldSchedule(
                watchConsent = consent(context),
                notificationsEnabled = notificationsEnabled(context),
                planEnabled = current.plan.enabled,
            )
        ) {
            scheduleAlarms(context, current, now)
        } else {
            cancelAlarms(context, current.plan)
        }
    }

    @Synchronized
    fun due(context: Context, at: Long, kind: WearReminderKind, now: Long): WearDueReminder? {
        if (!consent(context)) return null
        val current = read(context)
        return when (val decision = current.deliver(at, kind, now)) {
            WearDeliveryDecision.Ignored,
            WearDeliveryDecision.Early -> null

            is WearDeliveryDecision.LateDropped -> {
                write(context, decision.nextState)
                null
            }

            is WearDeliveryDecision.Deliver -> {
                write(context, decision.due.nextState)
                decision.due
            }
        }
    }

    private fun scheduleAlarms(context: Context, state: WearWatchStoreState, now: Long) {
        if (
            !WearReminderPolicy.shouldSchedule(
                watchConsent = consent(context),
                notificationsEnabled = notificationsEnabled(context),
                planEnabled = state.plan.enabled,
            )
        ) {
            return
        }
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (reminder in state.active(now)) {
            val pending =
                reminderPendingIntent(
                    context,
                    reminder,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ) ?: continue
            runCatching {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, pending)
            }
        }
    }

    private fun cancelAlarms(context: Context, plan: WearReminderPlan) {
        if (!plan.enabled) return
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (reminder in plan.reminders) {
            val pending =
                reminderPendingIntent(
                    context,
                    reminder,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                ) ?: continue
            runCatching { manager.cancel(pending) }
            pending.cancel()
        }
    }

    private fun reminderPendingIntent(
        context: Context,
        reminder: WearReminder,
        flags: Int,
    ): PendingIntent? {
        val intent =
            Intent(context, WearReminderReceiver::class.java).apply {
                action = ACTION_REMINDER
                data =
                    Uri.Builder()
                        .scheme("azarakhsh-wear")
                        .authority("reminder")
                        .appendPath(reminder.kind.code.toString())
                        .appendPath(reminder.at.toString())
                        .build()
                putExtra(EXTRA_AT, reminder.at)
                putExtra(EXTRA_KIND, reminder.kind.code)
            }
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    @SuppressLint("MissingPermission")
    internal fun post(context: Context, due: WearDueReminder) {
        if (!notificationsEnabled(context)) return
        ensureChannel(context)
        val title = WearReminderText.title(due.language, due.reminder.kind, due.sample)
        val body = WearReminderText.body(due.language, due.reminder.kind)
        val openApp =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setWhen(due.reminder.at)
                .setShowWhen(true)
                .setContentIntent(openApp)
                .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_TAG, notificationId(due.reminder), notification)
        }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Never recreate or edit an existing channel; the user may have tuned or disabled it.
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.wear_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                )
                .apply {
                    description = context.getString(R.string.wear_channel_description)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setShowBadge(true)
                }
        manager.createNotificationChannel(channel)
    }

    private fun notificationId(reminder: WearReminder): Int {
        val mixed = reminder.at xor (reminder.at ushr 32) xor reminder.kind.code.toLong()
        val hash = mixed.hashCode() and 0x7fffffff
        return if (hash == 0) 1 else hash
    }

    private fun cancelActiveNotifications(context: Context) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            for (status in manager.activeNotifications) {
                if (status.tag == NOTIFICATION_TAG) manager.cancel(status.tag, status.id)
            }
        }
    }
}
