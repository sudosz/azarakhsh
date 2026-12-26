package io.github.sudosz.azarakhsh

import android.content.Context
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

internal object BackgroundRefresh {
    private const val UNIQUE_WORK = "azarakhsh.background-refresh"
    private const val TAG = "azarakhsh-refresh"
    private const val MANUAL_UNIQUE_WORK = "azarakhsh.manual-refresh"
    private const val MANUAL_TAG = "azarakhsh-manual-refresh"

    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val prefs = AndroidPrefs.get(appContext)
        val armed = prefs.getBoolean(AndroidPrefs.KEY_WORK_ARMED, false)
        val state = runCatching { load(AndroidPlatform(appContext)) }.getOrNull()
        val providerEnabled =
            if (state == null) {
                enabled
            } else {
                !state.demo && state.places.any { it.account != null && !it.useManual }
            }

        if (providerEnabled) {
            val constraints =
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request =
                PeriodicWorkRequest.Builder(RefreshWorker::class.java, 1, TimeUnit.HOURS)
                    .setInitialDelay(1, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .addTag(TAG)
                    .build()
            WorkManager.getInstance(appContext)
                .enqueueUniquePeriodicWork(
                    UNIQUE_WORK,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            prefs.edit { putBoolean(AndroidPrefs.KEY_WORK_ARMED, true) }
        } else if (armed) {
            WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK)
            prefs.edit { putBoolean(AndroidPrefs.KEY_WORK_ARMED, false) }
        }

        val manualEnabled =
            state != null &&
                state.notify &&
                state.places.any {
                    it.useManual && it.manualReminders && it.manualSchedule != null
                }
        if (manualEnabled) {
            val request =
                PeriodicWorkRequest.Builder(ManualRefreshWorker::class.java, 1, TimeUnit.DAYS)
                    .setInitialDelay(1, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().build())
                    .addTag(MANUAL_TAG)
                    .build()
            WorkManager.getInstance(appContext)
                .enqueueUniquePeriodicWork(
                    MANUAL_UNIQUE_WORK,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
        } else {
            WorkManager.getInstance(appContext).cancelUniqueWork(MANUAL_UNIQUE_WORK)
        }
    }
}
