package io.github.sudosz.azarakhsh

import android.content.Context
import android.util.Log
import androidx.core.content.edit

/**
 * Remembers the exact minimized plan last confirmed by the current Wear Data Layer write so mirror
 * suppression can match only notifications that also have a native watch reminder. A successful
 * Task is not a paired-watch receipt. Stores only generic language/sample/time/kind values inside
 * the existing sealed state helper, never home labels or account details.
 */
internal object WatchMirrorPlanStore {
    private const val TAG = "AzarakhshWatchPlan"
    private val lock = Any()

    fun save(context: Context, plan: WatchReminderPlan?): Boolean =
        synchronized(lock) {
            val prefs = AndroidPrefs.get(context)
            if (plan == null || !plan.enabled) {
                if (prefs.contains(AndroidPrefs.KEY_WATCH_PLAN)) {
                    prefs.edit(commit = true) { remove(AndroidPrefs.KEY_WATCH_PLAN) }
                }
                return@synchronized true
            }
            val sealed = SecureStateStore.seal(encodeWatchMirrorPlan(plan))
            if (sealed == null) {
                Log.e(TAG, "Local watch plan encryption failed; suppression was cleared")
                if (prefs.contains(AndroidPrefs.KEY_WATCH_PLAN)) {
                    prefs.edit(commit = true) { remove(AndroidPrefs.KEY_WATCH_PLAN) }
                }
                return@synchronized false
            }
            prefs.edit(commit = true) { putString(AndroidPrefs.KEY_WATCH_PLAN, sealed) }
            true
        }

    fun load(context: Context): WatchReminderPlan? =
        synchronized(lock) {
            val sealed =
                AndroidPrefs.get(context).getString(AndroidPrefs.KEY_WATCH_PLAN, null)
                    ?: return@synchronized null
            val raw = SecureStateStore.unseal(sealed) ?: return@synchronized null
            decodeWatchMirrorPlan(raw)
        }
}
