package io.github.sudosz.azarakhsh

import android.content.Context
import android.content.Intent

/**
 * Sends only the fixed namespaced action to the fixed Tasker package. There is no data, no extras,
 * no subscriber information and no implicit fallback to other receivers; failures are contained.
 */
internal fun sendTaskerBroadcast(context: Context): Boolean = runCatching {
    val intent = Intent(TASKER_EVENT_ACTION).setPackage(TASKER_EVENT_PACKAGE)
    context.applicationContext.sendBroadcast(intent)
    true
}
    .getOrDefault(false)
