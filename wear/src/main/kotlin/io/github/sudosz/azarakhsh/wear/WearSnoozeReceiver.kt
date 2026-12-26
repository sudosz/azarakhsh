package io.github.sudosz.azarakhsh.wear

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Non-exported receiver for the notification's one-time snooze action and its five-minute alarm.
 * Both intents are explicit, immutable and built by this app; extras are still validated against
 * persisted state and the current plan generation by [WearReminderStore].
 */
class WearSnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val at = intent.getLongExtra(WearReminderStore.EXTRA_AT, Long.MIN_VALUE)
        val kind =
            WearReminderKind.fromCode(intent.getIntExtra(WearReminderStore.EXTRA_KIND, -1))
                ?: return
        val planTimestamp =
            intent.getLongExtra(WearSnoozeIntents.EXTRA_PLAN_TIMESTAMP, Long.MIN_VALUE)
        val reminder = WearReminder(at, kind)
        val now = System.currentTimeMillis()
        when (intent.action) {
            ACTION_SNOOZE ->
                runCatching {
                    WearReminderStore.snooze(appContext, reminder, planTimestamp, now)
                }

            ACTION_SNOOZE_DELIVERY -> {
                val dueAt = intent.getLongExtra(WearSnoozeIntents.EXTRA_DUE_AT, Long.MIN_VALUE)
                runCatching {
                    WearReminderStore.deliverSnooze(
                        appContext,
                        reminder,
                        planTimestamp,
                        dueAt,
                        now,
                    )
                }
            }
        }
    }

    companion object {
        const val ACTION_SNOOZE = "io.github.sudosz.azarakhsh.wear.action.SNOOZE"
        const val ACTION_SNOOZE_DELIVERY = "io.github.sudosz.azarakhsh.wear.action.SNOOZE_DELIVERY"
    }
}

/**
 * Builds explicit snooze/action and delivery PendingIntents. Identity comes from the opaque data
 * URI (generic kind, reminder time, plan generation and optional due time), never from private home
 * labels or provider IDs. Every returned intent is immutable.
 */
internal object WearSnoozeIntents {
    const val EXTRA_PLAN_TIMESTAMP = "io.github.sudosz.azarakhsh.wear.extra.SNOOZE_PLAN_TIMESTAMP"
    const val EXTRA_DUE_AT = "io.github.sudosz.azarakhsh.wear.extra.SNOOZE_DUE_AT"
    private const val SCHEME = "azarakhsh-wear"
    private const val AUTHORITY = "snooze"

    fun actionPendingIntent(
        context: Context,
        reminder: WearReminder,
        planTimestamp: Long,
        flags: Int,
    ): PendingIntent? {
        if (reminder.at <= 0L || planTimestamp <= 0L) return null
        val intent =
            baseIntent(context, WearSnoozeReceiver.ACTION_SNOOZE, reminder, planTimestamp).apply {
                data =
                    Uri.Builder()
                        .scheme(SCHEME)
                        .authority(AUTHORITY)
                        .appendPath("click")
                        .appendPath(reminder.kind.code.toString())
                        .appendPath(reminder.at.toString())
                        .appendPath(planTimestamp.toString())
                        .build()
            }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun deliveryPendingIntent(
        context: Context,
        reminder: WearReminder,
        planTimestamp: Long,
        dueAt: Long,
        flags: Int,
    ): PendingIntent? {
        if (reminder.at <= 0L || planTimestamp <= 0L || dueAt <= 0L) return null
        val intent =
            baseIntent(
                    context,
                    WearSnoozeReceiver.ACTION_SNOOZE_DELIVERY,
                    reminder,
                    planTimestamp,
                )
                .apply {
                    putExtra(EXTRA_DUE_AT, dueAt)
                    data =
                        Uri.Builder()
                            .scheme(SCHEME)
                            .authority(AUTHORITY)
                            .appendPath("delivery")
                            .appendPath(reminder.kind.code.toString())
                            .appendPath(reminder.at.toString())
                            .appendPath(planTimestamp.toString())
                            .appendPath(dueAt.toString())
                            .build()
                }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun baseIntent(
        context: Context,
        action: String,
        reminder: WearReminder,
        planTimestamp: Long,
    ): Intent =
        Intent(context, WearSnoozeReceiver::class.java).apply {
            this.action = action
            putExtra(WearReminderStore.EXTRA_AT, reminder.at)
            putExtra(WearReminderStore.EXTRA_KIND, reminder.kind.code)
            putExtra(EXTRA_PLAN_TIMESTAMP, planTimestamp)
        }
}
