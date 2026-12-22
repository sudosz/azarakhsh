package io.github.sudosz.azarakhsh

import android.content.Context
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

/**
 * Sends only the localized, already-redacted watch summary and its timestamp to the paired watch.
 * No account tokens, bill IDs or other saved household fields leave the phone.
 */
internal object WearPublisher {
    private const val PATH = "/azarakhsh/summary"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_TIMESTAMP = "timestamp"

    fun publish(context: Context, platform: Platform) {
        val summary = runCatching { watchSummary(platform) }.getOrNull() ?: return
        val appContext = context.applicationContext
        val timestamp = System.currentTimeMillis()
        runCatching {
            val request =
                PutDataMapRequest.create(PATH)
                    .apply {
                        dataMap.putString(KEY_SUMMARY, summary)
                        dataMap.putLong(KEY_TIMESTAMP, timestamp)
                    }
                    .asPutDataRequest()
            Wearable.getDataClient(appContext).putDataItem(request).addOnFailureListener { _ ->
                /* No Wear OS / Google Play services: phone keeps working. */
            }
        }
    }
}
