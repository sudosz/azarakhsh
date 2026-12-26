package io.github.sudosz.azarakhsh

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri

class SnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val at = intent.getLongExtra(EXTRA_AT, Long.MIN_VALUE)
        when (intent.action) {
            ACTION_SNOOZE -> SnoozeScheduler.snooze(appContext, id, at)
            ACTION_SNOOZE_DELIVERY -> SnoozeScheduler.deliver(appContext, id, at)
        }
    }

    companion object {
        const val ACTION_SNOOZE = "io.github.sudosz.azarakhsh.action.SNOOZE_REMINDER"
        const val ACTION_SNOOZE_DELIVERY = "io.github.sudosz.azarakhsh.action.SNOOZE_DELIVERY"
        const val EXTRA_ID = "io.github.sudosz.azarakhsh.extra.SNOOZE_ALERT_ID"
        const val EXTRA_AT = "io.github.sudosz.azarakhsh.extra.SNOOZE_ALERT_AT"
    }
}

/**
 * Builds explicit per-alert snooze PendingIntents. Identity comes from the action and opaque data
 * URI (alert id and time) rather than a hash code alone; only internal reminder identifiers are
 * included, never subscriber account details. All returned intents are immutable.
 */
internal object SnoozeIntents {
    private const val SCHEME = "azarakhsh"
    private const val AUTHORITY = "snooze"

    fun pendingIntent(
        context: Context,
        action: String,
        alertId: String,
        alertAt: Long,
        flags: Int,
    ): PendingIntent? {
        val kind =
            when (action) {
                SnoozeReceiver.ACTION_SNOOZE -> "click"
                SnoozeReceiver.ACTION_SNOOZE_DELIVERY -> "delivery"
                else -> return null
            }
        val intent =
            Intent(context, SnoozeReceiver::class.java).apply {
                this.action = action
                data =
                    Uri.Builder()
                        .scheme(SCHEME)
                        .authority(AUTHORITY)
                        .appendPath(kind)
                        .appendPath(alertId)
                        .appendPath(alertAt.toString())
                        .build()
                putExtra(SnoozeReceiver.EXTRA_ID, alertId)
                putExtra(SnoozeReceiver.EXTRA_AT, alertAt)
            }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun cancel(context: Context, action: String, alertId: String, alertAt: Long) {
        pendingIntent(
                context,
                action,
                alertId,
                alertAt,
                PendingIntent.FLAG_NO_CREATE,
            )
            ?.cancel()
    }
}
