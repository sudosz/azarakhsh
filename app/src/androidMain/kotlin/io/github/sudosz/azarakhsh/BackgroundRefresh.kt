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

    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val prefs = AndroidPrefs.get(appContext)
        val armed = prefs.getBoolean(AndroidPrefs.KEY_WORK_ARMED, false)

        if (enabled) {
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
    }
}
