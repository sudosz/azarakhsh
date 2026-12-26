package io.github.sudosz.azarakhsh

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Observes the local battery-plugged broadcast only while the activity lifecycle is resumed. Uses
 * EXTRA_PLUGGED rather than charging status, so a charging pause is not treated as unplugging. The
 * first sticky reading is delivered as a baseline only; nothing is stored, logged or sent.
 */
internal fun observePluggedSignal(
    activity: Activity?,
    context: Context,
    onPlugged: (Boolean) -> Unit,
    onReset: () -> Unit,
): (() -> Unit)? {
    val owner = activity as? LifecycleOwner ?: return null
    val appContext = context.applicationContext
    var registered = false

    fun deliver(intent: Intent?) {
        if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
        if (!intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) return
        val plugged =
            pluggedFromExtra(intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)) ?: return
        onPlugged(plugged)
    }

    val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                deliver(intent)
            }
        }

    fun start() {
        if (registered) return
        val result = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        if (result.isSuccess) {
            registered = true
            deliver(result.getOrNull())
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { appContext.unregisterReceiver(receiver) }
    }

    val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME -> start()
            Lifecycle.Event.ON_PAUSE,
            Lifecycle.Event.ON_STOP -> {
                stop()
                onReset()
            }
            Lifecycle.Event.ON_DESTROY -> stop()
            else -> Unit
        }
    }
    owner.lifecycle.addObserver(observer)
    if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
    return {
        stop()
        owner.lifecycle.removeObserver(observer)
    }
}
