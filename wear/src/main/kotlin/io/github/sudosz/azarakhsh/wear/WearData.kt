package io.github.sudosz.azarakhsh.wear

import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem

/**
 * Parses Wear Data Layer items as untrusted input. Only the exact shared path, a positive
 * timestamp, bounded summary text and a strictly validated reminder plan are accepted. Play
 * Services scope Data Layer items to the same app package/signature; no sender node identity is
 * assumed or guessed here.
 */
internal object WearData {
    const val PATH = WEAR_DATA_PATH
    private const val KEY_SUMMARY = "summary"
    private const val KEY_TIMESTAMP = "timestamp"
    private const val KEY_REMINDER_VERSION = "reminderVersion"
    private const val KEY_REMINDER_ENABLED = "reminderEnabled"
    private const val KEY_REMINDER_LANGUAGE = "reminderLanguage"
    private const val KEY_REMINDER_SAMPLE = "reminderSample"
    private const val KEY_REMINDER_TIMES = "reminderTimes"
    private const val KEY_REMINDER_KINDS = "reminderKinds"
    private const val KEY_DISPLAY_VERSION = "displayVersion"
    private const val KEY_DISPLAY_LANGUAGE = "displayLanguage"
    private const val KEY_DISPLAY_SAMPLE = "displaySample"
    private const val KEY_DISPLAY_HOME_NUMBER = "displayHomeNumber"
    private const val KEY_DISPLAY_SOURCE = "displaySource"
    private const val KEY_DISPLAY_STATUS = "displayStatus"
    private const val KEY_DISPLAY_CHECKED_AT = "displayCheckedAt"
    private const val KEY_DISPLAY_VALID_UNTIL = "displayValidUntil"
    private const val KEY_DISPLAY_WINDOW_START = "displayWindowStart"
    private const val KEY_DISPLAY_WINDOW_END = "displayWindowEnd"

    fun fromItem(item: DataItem): WatchState? = runCatching {
        if (!isExactWearPath(item.uri.path)) return@runCatching null
        val map = DataMapItem.fromDataItem(item).dataMap
        val timestamp = if (map.containsKey(KEY_TIMESTAMP)) map.getLong(KEY_TIMESTAMP) else 0L
        val summary = if (map.containsKey(KEY_SUMMARY)) map.getString(KEY_SUMMARY) else ""
        val state = validateWearState(timestamp, summary, parsePlan(map)) ?: return@runCatching null
        state.copy(displayPayload = parseDisplay(map))
    }
        .getOrNull()

    private fun parseDisplay(map: DataMap): WearDisplayPayload? {
        if (!map.containsKey(KEY_DISPLAY_VERSION)) return null
        val required =
            listOf(
                KEY_DISPLAY_LANGUAGE,
                KEY_DISPLAY_SAMPLE,
                KEY_DISPLAY_HOME_NUMBER,
                KEY_DISPLAY_SOURCE,
                KEY_DISPLAY_STATUS,
                KEY_DISPLAY_CHECKED_AT,
                KEY_DISPLAY_VALID_UNTIL,
                KEY_DISPLAY_WINDOW_START,
                KEY_DISPLAY_WINDOW_END,
            )
        if (required.any { !map.containsKey(it) }) return null
        return runCatching {
            WearDisplayPayload.fromPayload(
                version = map.getInt(KEY_DISPLAY_VERSION),
                language = map.getString(KEY_DISPLAY_LANGUAGE),
                sample = map.getBoolean(KEY_DISPLAY_SAMPLE),
                homeNumber = map.getInt(KEY_DISPLAY_HOME_NUMBER),
                source = map.getInt(KEY_DISPLAY_SOURCE),
                status = map.getInt(KEY_DISPLAY_STATUS),
                checkedAt = map.getLong(KEY_DISPLAY_CHECKED_AT),
                validUntil = map.getLong(KEY_DISPLAY_VALID_UNTIL),
                windowStart = map.getLong(KEY_DISPLAY_WINDOW_START),
                windowEnd = map.getLong(KEY_DISPLAY_WINDOW_END),
            )
        }
            .getOrNull()
    }

    private fun parsePlan(map: DataMap): WearReminderPlan {
        if (!map.containsKey(KEY_REMINDER_VERSION)) return WearReminderPlan.DISABLED
        val version = map.getInt(KEY_REMINDER_VERSION)
        val enabled = map.containsKey(KEY_REMINDER_ENABLED) && map.getBoolean(KEY_REMINDER_ENABLED)
        val language =
            if (map.containsKey(KEY_REMINDER_LANGUAGE)) {
                map.getString(KEY_REMINDER_LANGUAGE)
            } else {
                null
            }
        val sample = map.containsKey(KEY_REMINDER_SAMPLE) && map.getBoolean(KEY_REMINDER_SAMPLE)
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
        return WearReminderPlan.fromPayload(
            version = version,
            enabled = enabled,
            language = language,
            sample = sample,
            times = times,
            kinds = kinds,
        ) ?: throw IllegalArgumentException("Invalid watch reminder plan")
    }

    fun newest(items: DataItemBuffer): WatchState? {
        var newest: WatchState? = null
        for (item in items) {
            if (!isExactWearPath(item.uri.path)) continue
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
            if (!isExactWearPath(item.uri.path)) continue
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
        loadResult(client) { state, _ -> if (state != null) onResult(state) }
    }

    /**
     * Loads the latest item and always invokes [onResult]. [authoritative] is true when Play
     * Services answered (even with null for an empty/deleted Data Layer), and false on failure.
     */
    fun loadResult(client: DataClient, onResult: (WatchState?, Boolean) -> Unit) {
        val started = runCatching {
            client
                .getDataItems()
                .addOnSuccessListener { items ->
                    val state =
                        try {
                            newest(items)
                        } finally {
                            items.release()
                        }
                    onResult(state, true)
                }
                .addOnFailureListener { _ -> onResult(null, false) }
        }
        if (started.isFailure) onResult(null, false)
    }
}
