package io.github.sudosz.azarakhsh.wear

import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

/**
 * Receives Data Layer summary/reminder updates even when the watch app is closed, validates and
 * persists them by timestamp, and reconciles local alarms. Deletion clears the watch state and
 * every scheduled reminder.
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
