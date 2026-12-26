package io.github.sudosz.azarakhsh.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class WearReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val at = intent.getLongExtra(WearReminderStore.EXTRA_AT, Long.MIN_VALUE)
        val kind =
            WearReminderKind.fromCode(intent.getIntExtra(WearReminderStore.EXTRA_KIND, -1))
                ?: return
        val now = System.currentTimeMillis()
        val due =
            runCatching { WearReminderStore.due(appContext, at, kind, now) }.getOrNull() ?: return
        WearReminderStore.post(appContext, due, now)
    }
}
