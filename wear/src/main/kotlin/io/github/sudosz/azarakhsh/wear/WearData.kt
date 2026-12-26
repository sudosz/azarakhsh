package io.github.sudosz.azarakhsh.wear

import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem

internal object WearData {
    const val PATH = "/azarakhsh/summary"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_TIMESTAMP = "timestamp"
    private const val KEY_REMINDER_VERSION = "reminderVersion"
    private const val KEY_REMINDER_ENABLED = "reminderEnabled"
    private const val KEY_REMINDER_LANGUAGE = "reminderLanguage"
    private const val KEY_REMINDER_SAMPLE = "reminderSample"
    private const val KEY_REMINDER_TIMES = "reminderTimes"
    private const val KEY_REMINDER_KINDS = "reminderKinds"

    fun fromItem(item: DataItem): WatchState? = runCatching {
        val map = DataMapItem.fromDataItem(item).dataMap
        val timestamp = if (map.containsKey(KEY_TIMESTAMP)) map.getLong(KEY_TIMESTAMP) else 0L
        if (timestamp <= 0L) {
            null
        } else {
            WatchState(
                summary = map.getString(KEY_SUMMARY) ?: "",
                timestamp = timestamp,
                plan = parsePlan(map),
            )
        }
    }
        .getOrNull()

    private fun parsePlan(map: DataMap): WearReminderPlan {
        if (!map.containsKey(KEY_REMINDER_VERSION)) return WearReminderPlan.DISABLED
        return runCatching {
                val version = map.getInt(KEY_REMINDER_VERSION)
                val enabled =
                    map.containsKey(KEY_REMINDER_ENABLED) && map.getBoolean(KEY_REMINDER_ENABLED)
                val language =
                    if (map.containsKey(KEY_REMINDER_LANGUAGE)) {
                        map.getString(KEY_REMINDER_LANGUAGE)
                    } else {
                        null
                    }
                val sample =
                    map.containsKey(KEY_REMINDER_SAMPLE) && map.getBoolean(KEY_REMINDER_SAMPLE)
                val times =
                    if (map.containsKey(KEY_REMINDER_TIMES)) {
                        map.getLongArray(KEY_REMINDER_TIMES)
                    } else {
                        null
                    }
                val kinds =
                    if (map.containsKey(KEY_REMINDER_KINDS)) {
                        map.getIntegerArrayList(KEY_REMINDER_KINDS)?.toList()
                    } else {
                        null
                    }
                WearReminderPlan.fromPayload(
                    version = version,
                    enabled = enabled,
                    language = language,
                    sample = sample,
                    times = times,
                    kinds = kinds,
                ) ?: WearReminderPlan.DISABLED
            }
            .getOrDefault(WearReminderPlan.DISABLED)
    }

    fun newest(items: DataItemBuffer): WatchState? {
        var newest: WatchState? = null
        for (item in items) {
            if (item.uri.path != PATH) continue
            val state = fromItem(item) ?: continue
            if (newest == null || state.timestamp > newest.timestamp) newest = state
        }
        return newest
    }

    fun fromEvents(events: DataEventBuffer): EventsResult {
        var newest: WatchState? = null
        var deleted = false
        for (event in events) {
            val item = event.dataItem ?: continue
            if (item.uri.path != PATH) continue
            when (event.type) {
                DataEvent.TYPE_CHANGED -> {
                    val state = fromItem(item) ?: continue
                    if (newest == null || state.timestamp > newest.timestamp) newest = state
                }

                DataEvent.TYPE_DELETED -> deleted = true
            }
        }
        return EventsResult(newest, deleted)
    }

    fun load(client: DataClient, onResult: (WatchState) -> Unit) {
        runCatching {
            client
                .getDataItems()
                .addOnSuccessListener { items ->
                    val state =
                        try {
                            newest(items)
                        } finally {
                            items.release()
                        }
                    if (state != null) onResult(state)
                }
                .addOnFailureListener { _ -> /* No Google Play services: keep the empty state. */ }
        }
    }
}
