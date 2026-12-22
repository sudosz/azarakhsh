package io.github.sudosz.azarakhsh.wear

import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemBuffer
import com.google.android.gms.wearable.DataMapItem

data class WatchState(
    val summary: String? = null,
    val timestamp: Long = 0L,
) {
    val hasMessage: Boolean
        get() = timestamp > 0L

    val hasSummary: Boolean
        get() = hasMessage && !summary.isNullOrBlank()

    fun merge(newer: WatchState): WatchState =
        when {
            !newer.hasMessage -> this
            !hasMessage || newer.timestamp >= timestamp -> newer
            else -> this
        }
}

internal data class EventsResult(
    val newest: WatchState?,
    val deleted: Boolean,
)

internal object WearData {
    const val PATH = "/azarakhsh/summary"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_TIMESTAMP = "timestamp"

    fun fromItem(item: DataItem): WatchState? = runCatching {
        val map = DataMapItem.fromDataItem(item).dataMap
        val timestamp = if (map.containsKey(KEY_TIMESTAMP)) map.getLong(KEY_TIMESTAMP) else 0L
        if (timestamp <= 0L) {
            null
        } else {
            WatchState(summary = map.getString(KEY_SUMMARY) ?: "", timestamp = timestamp)
        }
    }
        .getOrNull()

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
