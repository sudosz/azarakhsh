package io.github.sudosz.azarakhsh

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return
        val at = intent.getLongExtra(AlarmScheduler.EXTRA_AT, Long.MIN_VALUE)
        when (intent.action) {
            AlarmScheduler.ACTION_STOP_ALARM -> {
                if (at != Long.MIN_VALUE) Notifications.cancelFinalAlarm(appContext, id, at)
                return
            }
            AlarmScheduler.ACTION_REMINDER -> Unit
            else -> return
        }
        val delivered = AlarmScheduler.deliver(appContext, id, at) ?: return
        Notifications.postReminder(
            appContext,
            delivered.alert,
            delivered.style,
            delivered.countdownTarget,
            delivered.snoozeLabel,
            delivered.batteryHint,
            source = TaskerPostSource.SCHEDULED_REMINDER,
        )
    }
}
