package com.chritter.healthvitals.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chritter.healthvitals.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try {
            WidgetUpdater.refreshAll(applicationContext)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            // Per-metric errors are already handled in the repository; never spin a retry loop.
        }
        return Result.success()
    }
}

object RefreshScheduler {
    private const val UNIQUE_NAME = "vitals_periodic_refresh"

    fun schedulePeriodic(context: Context) {
        try {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        } catch (_: Throwable) {
        }
    }
}
