package io.github.sudosz.azarakhsh

import android.content.Context
import android.os.BatteryManager

/** Reads battery state once for hint eligibility; nothing is stored, logged or monitored. */
internal object BatteryStatus {
    fun read(context: Context): BatteryReading? {
        val manager =
            runCatching { context.getSystemService(BatteryManager::class.java) }.getOrNull()
                ?: return null
        val percent =
            runCatching { manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
                .getOrNull() ?: return null
        if (percent !in 0..100) return null
        val charging = runCatching { manager.isCharging }.getOrNull() ?: return null
        return BatteryReading(percent, charging)
    }
}
