package io.github.sudosz.azarakhsh

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

class RefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val platform = AndroidPlatform(applicationContext)
        return try {
            sync(platform, background = true)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/** Keeps rolling manual alarm horizons replenished locally without any provider request. */
class ManualRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val platform = AndroidPlatform(applicationContext)
        return try {
            val state = runCatching { load(platform) }.getOrNull() ?: return Result.success()
            if (
                !state.notify ||
                    state.places.none {
                        it.useManual && it.manualReminders && it.manualSchedule != null
                    }
            ) {
                return Result.success()
            }
            refresh(platform)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
