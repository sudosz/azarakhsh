package io.github.sudosz.azarakhsh

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

internal data class DeliveredReminder(
    val alert: Alert,
    val style: ReminderStyle,
    val countdownTarget: Long?,
    val snoozeLabel: String?,
    val batteryHint: () -> String?,
)

internal object AlarmScheduler {
    const val EXTRA_ID = "io.github.sudosz.azarakhsh.extra.ALERT_ID"
    const val EXTRA_AT = "io.github.sudosz.azarakhsh.extra.ALERT_AT"
    const val ACTION_REMINDER = "io.github.sudosz.azarakhsh.action.REMINDER"
    const val ACTION_STOP_ALARM = "io.github.sudosz.azarakhsh.action.STOP_FINAL_ALARM"

    @Synchronized
    fun schedule(context: Context, alerts: List<Alert>) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val previous = AlarmStore.load(appContext)
        val now = System.currentTimeMillis()
        val state = runCatching { load(AndroidPlatform(appContext)) }.getOrNull()
        Notifications.reconcileCountdowns(appContext, state, now)
        Notifications.reconcileFinalAlarms(appContext, state, now)
        if (state != null) {
            SnoozeScheduler.reconcile(appContext, state, now)
            runCatching { ReadyAckStore.reconcile(appContext, state, now) }
        }
        val upcoming = alerts.filter { it.at >= now }.distinctBy { it.id }
        if (previous.isEmpty() && upcoming.isEmpty()) return
        val recovered = if (previous.any { it.at < now }) state else null
        val due = recovered?.dueAlerts(previous, now).orEmpty()

        previous.forEach { cancelAlarm(appContext, alarmManager, it) }
        upcoming.forEach { alert ->
            val pendingIntent =
                reminderPendingIntent(
                    appContext,
                    alert,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ) ?: return@forEach
            alarmManager.cancel(pendingIntent)
            setAlarm(alarmManager, alert.at, pendingIntent)
        }
        AlarmStore.save(appContext, upcoming)
        // Consume under the same lock as deliver() so a queued broadcast cannot post twice.
        due.forEach { alert ->
            val snooze =
                if (recovered != null && recovered.canOfferSnooze(alert, now)) {
                    Words(recovered.language).snoozeAction
                } else {
                    null
                }
            Notifications.postReminder(
                appContext,
                alert,
                recovered?.reminderStyleForAlert(alert.id) ?: ReminderStyle.NORMAL,
                recovered?.countdownTarget(alert, now),
                snooze,
                batteryHint = {
                    recovered?.batteryPreparationHint(alert, now) {
                        BatteryStatus.read(appContext)
                    }
                },
                source = TaskerPostSource.SCHEDULED_REMINDER,
            )
        }
    }

    @Synchronized
    fun deliver(context: Context, id: String, at: Long): DeliveredReminder? {
        val appContext = context.applicationContext
        val alerts = AlarmStore.load(appContext)
        if (alerts.none { it.id == id && it.at == at }) return null
        AlarmStore.save(appContext, alerts.filterNot { it.id == id })
        // A cancellation, disconnect or style change may have raced a queued broadcast.
        return runCatching {
            val state = load(AndroidPlatform(appContext))
            val now = System.currentTimeMillis()
            state
                .alerts(at)
                .firstOrNull { it.id == id && it.at == at }
                ?.let { alert ->
                    val snooze =
                        if (state.canOfferSnooze(alert, now)) {
                            Words(state.language).snoozeAction
                        } else {
                            null
                        }
                    DeliveredReminder(
                        alert,
                        state.reminderStyleForAlert(alert.id),
                        state.countdownTarget(alert, now),
                        snooze,
                        batteryHint = {
                            state.batteryPreparationHint(alert, now) {
                                BatteryStatus.read(appContext)
                            }
                        },
                    )
                }
        }
            .getOrNull()
    }

    @SuppressLint("ScheduleExactAlarm")
    internal fun setAlarm(
        alarmManager: AlarmManager,
        triggerAt: Long,
        pendingIntent: PendingIntent,
    ) {
        val canUseExact =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (canUseExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent,
                )
                return
            } catch (_: SecurityException) {
                // Permission was revoked between the check and the call; use the inexact fallback.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
    }

    private fun cancelAlarm(context: Context, alarmManager: AlarmManager, alert: Alert) {
        val pendingIntent =
            reminderPendingIntent(
                context,
                alert,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            ) ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    fun stopAlarmPendingIntent(
        context: Context,
        alertId: String,
        alertAt: Long,
        flags: Int,
    ): PendingIntent? {
        val intent =
            Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_STOP_ALARM
                data =
                    Uri.Builder()
                        .scheme("azarakhsh")
                        .authority("stop-alarm")
                        .appendPath(alertId)
                        .appendPath(alertAt.toString())
                        .build()
                putExtra(EXTRA_ID, alertId)
                putExtra(EXTRA_AT, alertAt)
            }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun cancelStopAlarm(context: Context, alertId: String, alertAt: Long) {
        stopAlarmPendingIntent(context, alertId, alertAt, PendingIntent.FLAG_NO_CREATE)?.cancel()
    }

    private fun reminderPendingIntent(
        context: Context,
        alert: Alert,
        flags: Int,
    ): PendingIntent? {
        val intent =
            Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_REMINDER
                data =
                    Uri.Builder()
                        .scheme("azarakhsh")
                        .authority("alert")
                        .appendPath(alert.id)
                        .build()
                putExtra(EXTRA_ID, alert.id)
                putExtra(EXTRA_AT, alert.at)
            }
        return PendingIntent.getBroadcast(context, alert.id.hashCode(), intent, flags)
    }
}
