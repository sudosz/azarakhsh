package io.github.sudosz.azarakhsh

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

internal object AlarmStore {
    private const val TAG = "AzarakhshAlarms"

    @Synchronized
    fun load(context: Context): List<Alert> {
        val sealed =
            AndroidPrefs.get(context).getString(AndroidPrefs.KEY_ALERTS, null) ?: return emptyList()
        val raw = SecureStateStore.unseal(sealed) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id", "")
                    if (id.isEmpty() || !item.has("at")) continue
                    add(
                        Alert(
                            id = id,
                            at = item.optLong("at"),
                            title = item.optString("title", ""),
                            body = item.optString("body", ""),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(context: Context, alerts: List<Alert>) {
        val array = JSONArray()
        alerts.forEach { alert ->
            array.put(
                JSONObject()
                    .put("id", alert.id)
                    .put("at", alert.at)
                    .put("title", alert.title)
                    .put("body", alert.body),
            )
        }
        val sealed = SecureStateStore.seal(array.toString())
        if (sealed == null) {
            Log.e(TAG, "Local reminder encryption failed; reminders were not persisted")
            return
        }
        AndroidPrefs.get(context).edit { putString(AndroidPrefs.KEY_ALERTS, sealed) }
    }
}
