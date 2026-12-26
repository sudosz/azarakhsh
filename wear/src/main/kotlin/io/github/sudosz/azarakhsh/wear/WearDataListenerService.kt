package io.github.sudosz.azarakhsh.wear

import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

/**
 * Receives Data Layer summary/reminder updates even when the watch app is closed.
 *
 * Every received item is treated as untrusted input: [WearData] enforces the exact path, positive
 * timestamp, bounded summary/plan and strict ordering before [WearReminderStore] applies it.
 * Delivery is scoped by the Play Services Data Layer to the same app package/signature; this
 * service does not make assumptions about arbitrary sender node identities. Summaries remain in
 * process memory, and reminder plans are persisted only after the watch's own reminder opt-in.
 * Deletion clears the watch state and every scheduled reminder.
 */
class WearDataListenerService : WearableListenerService() {
    override fun onCreate() {
        super.onCreate()
        val client =
            runCatching { Wearable.getDataClient(applicationContext) }.getOrNull() ?: return
        WearData.load(client) { state ->
            runCatching {
                WearReminderStore.applyState(
                    applicationContext,
                    state,
                    System.currentTimeMillis(),
                )
            }
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        val result =
            try {
                WearData.fromEvents(events)
            } catch (_: Exception) {
                EventsResult(newest = null, deleted = false)
            } finally {
                events.release()
            }
        val appContext = applicationContext
        val now = System.currentTimeMillis()
        when {
            result.newest != null ->
                runCatching { WearReminderStore.applyState(appContext, result.newest, now) }

            result.deleted -> runCatching { WearReminderStore.clear(appContext) }
        }
    }
}
