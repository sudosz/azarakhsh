package io.github.sudosz.azarakhsh

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context

/**
 * Serializes all snooze store reads/writes and the alarms derived from them through
 * [SnoozeStore.serialized]. No block running inside that lock acquires AlarmScheduler's monitor, so
 * AlarmScheduler.schedule may safely reconcile snoozes while holding its own lock.
 */
internal object SnoozeScheduler {
    fun snooze(context: Context, id: String, at: Long) {
        val appContext = context.applicationContext
        SnoozeStore.serialized {
            if (!Notifications.enabled(appContext)) return@serialized
            val now = System.currentTimeMillis()
            val state = loadFresh(appContext) ?: return@serialized
            val records = SnoozeStore.load(appContext)
            val kept = state.reconcileSnoozes(records, now)
            if (kept != records && !replace(appContext, records, kept)) return@serialized
            val record = state.planSnooze(Alert(id, at, "", ""), now, kept) ?: return@serialized
            if (!replace(appContext, kept, kept + record)) return@serialized
            scheduleDelivery(appContext, record)
            Notifications.cancelReminder(appContext, id)
        }
    }

    fun deliver(context: Context, id: String, at: Long) {
        val appContext = context.applicationContext
        SnoozeStore.serialized {
            val now = System.currentTimeMillis()
            val records = SnoozeStore.load(appContext)
            val pending =
                records.firstOrNull { it.alertId == id && it.alertAt == at && it.pending }
                    ?: return@serialized
            if (now < pending.dueAt) return@serialized
            val consumed = records.consume(id, at, now)
            if (!replace(appContext, records, consumed)) return@serialized
            if (!Notifications.enabled(appContext)) return@serialized
            val state = loadFresh(appContext) ?: return@serialized
            val alert = state.deliverSnooze(pending, now)
            if (alert == null) {
                val kept = state.reconcileSnoozes(consumed, now)
                if (kept != consumed) replace(appContext, consumed, kept)
                return@serialized
            }
            Notifications.postReminder(
                appContext,
                alert,
                state.reminderStyleForAlert(alert.id),
                state.countdownTarget(alert, now),
                snoozeLabel = null,
                batteryHint = {
                    state.batteryPreparationHint(alert, now) {
                        BatteryStatus.read(appContext)
                    }
                },
                source = TaskerPostSource.SNOOZE,
            )
        }
    }

    /** Clears invalid records and cancels their alarms after a household save or reschedule. */
    fun reconcile(context: Context, state: Household, now: Long) {
        val appContext = context.applicationContext
        SnoozeStore.serialized {
            val records = SnoozeStore.load(appContext)
            val kept = state.reconcileSnoozes(records, now)
            if (kept != records) replace(appContext, records, kept)
        }
    }

    /** Reconciles persisted snoozes on boot and schedules only still-eligible pending records. */
    fun restore(context: Context) {
        val appContext = context.applicationContext
        SnoozeStore.serialized {
            val now = System.currentTimeMillis()
            val state = loadFresh(appContext) ?: return@serialized
            val records = SnoozeStore.load(appContext)
            val kept = state.reconcileSnoozes(records, now)
            if (kept != records) replace(appContext, records, kept)
            val restorable = state.restorableSnoozes(kept, now).toSet()
            kept.forEach { record ->
                if (record in restorable) {
                    scheduleDelivery(appContext, record)
                } else if (record.pending) {
                    cancelDeliveryAlarm(appContext, record)
                }
            }
        }
    }

    private fun loadFresh(context: Context): Household? = runCatching {
        load(AndroidPlatform(context))
    }
        .getOrNull()

    private fun replace(
        context: Context,
        before: List<SnoozeRecord>,
        after: List<SnoozeRecord>,
    ): Boolean {
        if (before == after) return true
        val saved = SnoozeStore.save(context, after)
        cancelRemoved(context, before, after)
        return saved
    }

    private fun cancelRemoved(
        context: Context,
        before: List<SnoozeRecord>,
        after: List<SnoozeRecord>,
    ) {
        before
            .filterNot { it in after }
            .forEach { record ->
                cancelDeliveryAlarm(context, record)
                SnoozeIntents.cancel(
                    context,
                    SnoozeReceiver.ACTION_SNOOZE,
                    record.alertId,
                    record.alertAt,
                )
            }
    }

    private fun scheduleDelivery(context: Context, record: SnoozeRecord) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent =
            SnoozeIntents.pendingIntent(
                context,
                SnoozeReceiver.ACTION_SNOOZE_DELIVERY,
                record.alertId,
                record.alertAt,
                PendingIntent.FLAG_UPDATE_CURRENT,
            ) ?: return
        alarmManager.cancel(pendingIntent)
        AlarmScheduler.setAlarm(alarmManager, record.dueAt, pendingIntent)
    }

    private fun cancelDeliveryAlarm(context: Context, record: SnoozeRecord) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent =
            SnoozeIntents.pendingIntent(
                context,
                SnoozeReceiver.ACTION_SNOOZE_DELIVERY,
                record.alertId,
                record.alertAt,
                PendingIntent.FLAG_NO_CREATE,
            ) ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }
}
