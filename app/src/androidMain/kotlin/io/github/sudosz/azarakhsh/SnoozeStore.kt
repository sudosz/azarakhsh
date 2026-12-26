package io.github.sudosz.azarakhsh

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Encrypted snooze record store. All compound read/modify/write work in SnoozeScheduler holds
 * [serialized]'s single lock. Callers never acquire the AlarmScheduler lock from inside this lock,
 * keeping the only cross-object ordering AlarmScheduler -> SnoozeStore.
 */
internal object SnoozeStore {
    private const val TAG = "AzarakhshSnooze"
    private val lock = Any()

    fun <T> serialized(block: () -> T): T = synchronized(lock) { block() }

    fun load(context: Context): List<SnoozeRecord> = serialized {
        val sealed =
            AndroidPrefs.get(context).getString(AndroidPrefs.KEY_SNOOZE, null)
                ?: return@serialized emptyList()
        val raw = SecureStateStore.unseal(sealed) ?: return@serialized emptyList()
        try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val alertId = item.optString("alertId", "")
                    if (
                        alertId.isEmpty() ||
                            !item.has("alertAt") ||
                            !item.has("targetStart") ||
                            !item.has("dueAt")
                    ) {
                        continue
                    }
                    add(
                        SnoozeRecord(
                            alertId = alertId,
                            alertAt = item.optLong("alertAt"),
                            targetStart = item.optLong("targetStart"),
                            dueAt = item.optLong("dueAt"),
                            pending = item.optBoolean("pending", true),
                            placeCount = item.optInt("placeCount", 1),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, records: List<SnoozeRecord>): Boolean = serialized {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject()
                    .put("alertId", record.alertId)
                    .put("alertAt", record.alertAt)
                    .put("targetStart", record.targetStart)
                    .put("dueAt", record.dueAt)
                    .put("pending", record.pending)
                    .put("placeCount", record.placeCount),
            )
        }
        val sealed = SecureStateStore.seal(array.toString())
        if (sealed == null) {
            Log.e(TAG, "Local snooze encryption failed; snooze was not persisted")
            return@serialized false
        }
        AndroidPrefs.get(context).edit { putString(AndroidPrefs.KEY_SNOOZE, sealed) }
        true
    }
}
