package io.github.sudosz.azarakhsh.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class WearBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED ->
                runCatching {
                    WearReminderStore.reconcileScheduling(
                        context.applicationContext,
                        System.currentTimeMillis(),
                    )
                }
        }
    }
}
