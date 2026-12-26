package io.github.sudosz.azarakhsh

import android.content.Context
import android.content.SharedPreferences

internal object AndroidPrefs {
    private const val FILE = "azarakhsh_android"

    const val KEY_STATE = "state_sealed"
    const val KEY_ALERTS = "alerts_sealed"
    const val KEY_SNOOZE = "snoozes_sealed"
    const val KEY_READY_ACKS = "ready_acks_sealed"
    const val KEY_CALENDAR_SYNC = "calendar_sync_sealed"
    const val KEY_NOTIFICATION_ASKED = "notification_asked"
    const val KEY_WORK_ARMED = "refresh_armed"
    const val KEY_WATCH_PLAN = "watch_published_plan"

    fun get(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
