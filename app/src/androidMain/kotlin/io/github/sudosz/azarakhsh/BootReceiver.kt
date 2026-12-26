package io.github.sudosz.azarakhsh

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> refreshCachedAlarms(appContext)

            ACTION_EXACT_ALARM_PERMISSION_CHANGED -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val alarmManager =
                        appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                    if (alarmManager.canScheduleExactAlarms()) {
                        refreshCachedAlarms(appContext)
                    }
                }
            }

            else -> Unit
        }
    }

    private fun refreshCachedAlarms(context: Context) {
        runCatching { refresh(AndroidPlatform(context)) }
        runCatching { SnoozeScheduler.restore(context) }
    }

    private companion object {
        const val ACTION_EXACT_ALARM_PERMISSION_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}
