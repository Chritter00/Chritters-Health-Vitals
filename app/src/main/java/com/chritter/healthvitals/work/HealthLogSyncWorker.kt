package com.chritter.healthvitals.work

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.GdhGlucoseDatabase
import com.chritter.healthvitals.data.HealthLogSyncManager
import com.chritter.healthvitals.data.HealthLogSyncResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

class HealthLogSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val TAG = "HealthLogSyncWorker"
        private val syncMutex = Mutex()

        fun scheduleDailySync(context: Context, enabled: Boolean, hour: Int, minute: Int) {
            val workManager = WorkManager.getInstance(context.applicationContext)
            val workName = "healthlog_daily_scheduled_sync"

            if (!enabled) {
                try {
                    workManager.cancelUniqueWork(workName)
                    Log.d(TAG, "Cancelled daily scheduled HealthLog sync work.")
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to cancel daily scheduled HealthLog sync work", e)
                }
                return
            }

            try {
                val now = ZonedDateTime.now()
                var target = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                if (target.isBefore(now) || target.isEqual(now)) {
                    target = target.plusDays(1)
                }
                val initialDelayMs = Duration.between(now, target).toMillis().coerceAtLeast(0L)

                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val request = PeriodicWorkRequestBuilder<HealthLogSyncWorker>(24, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                    .build()

                workManager.enqueueUniquePeriodicWork(
                    workName,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
                Log.d(TAG, "Scheduled daily HealthLog sync for $hour:$minute (initial delay: ${initialDelayMs / 1000}s).")
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to schedule daily HealthLog sync work", e)
            }
        }
    }

    override suspend fun doWork(): Result {
        val prefs = AppPrefs(applicationContext)
        if (!prefs.healthLogEnabled) {
            Log.d(TAG, "HealthLog sync worker skipped: Sync disabled in settings.")
            return Result.success()
        }

        if (!syncMutex.tryLock()) {
            Log.d(TAG, "HealthLog sync worker skipped: Concurrent worker execution already in progress.")
            return Result.success()
        }

        return try {
            val db = GdhGlucoseDatabase.getInstance(applicationContext)
            val purgedCount = db.outboxDao().deleteUnsupportedDeviceTelemetry()
            if (purgedCount > 0) {
                Log.d(TAG, "Deleted $purgedCount unsupported device telemetry outbox rows (DEVICE_CHARGING, DEVICE_OFF_WRIST) before processing sync batch.")
            }

            val syncManager = HealthLogSyncManager.getInstance(applicationContext)
            when (val result = syncManager.syncPendingOutbox(chunkSize = 250, autoRetryFailed = false)) {
                is HealthLogSyncResult.Success -> {
                    Log.d(TAG, "HealthLog background sync succeeded: ${result.message}")
                    Result.success()
                }
                is HealthLogSyncResult.RateLimited -> {
                    Log.w(TAG, "HealthLog rate limited (HTTP 429): ${result.message}. Scheduling retry in ${result.retryAfterMs}ms.")
                    HealthLogSyncScheduler.scheduleRetry(applicationContext, result.retryAfterMs)
                    Result.success()
                }
                is HealthLogSyncResult.TransientError -> {
                    Log.w(TAG, "HealthLog transient sync error, retrying: ${result.message}")
                    Result.retry()
                }
                is HealthLogSyncResult.FatalError -> {
                    Log.e(TAG, "HealthLog fatal sync error: ${result.message}")
                    Result.failure()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            Log.e(TAG, "Unexpected error in HealthLogSyncWorker", e)
            Result.failure()
        } finally {
            syncMutex.unlock()
        }
    }
}

object HealthLogSyncScheduler {

    private const val PERIODIC_WORK_NAME = "healthlog_periodic_sync"
    private const val IMMEDIATE_WORK_NAME = "healthlog_immediate_sync"

    fun scheduleOrCancel(context: Context) {
        val prefs = AppPrefs(context.applicationContext)
        if (prefs.healthLogEnabled) {
            schedulePeriodic(context)
        } else {
            cancelPeriodic(context)
        }
    }

    fun schedulePeriodic(context: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<HealthLogSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
            Log.d("HealthLogSyncScheduler", "Scheduled periodic HealthLog WorkManager job.")
        } catch (e: Throwable) {
            Log.e("HealthLogSyncScheduler", "Failed to schedule periodic HealthLog WorkManager job", e)
        }
    }

    fun triggerImmediateSync(context: Context) {
        val prefs = AppPrefs(context.applicationContext)
        if (!prefs.healthLogEnabled) return

        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<HealthLogSyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
            Log.d("HealthLogSyncScheduler", "Triggered immediate HealthLog WorkManager job.")
        } catch (e: Throwable) {
            Log.e("HealthLogSyncScheduler", "Failed to trigger immediate HealthLog WorkManager job", e)
        }
    }

    fun scheduleRetry(context: Context, delayMs: Long) {
        val prefs = AppPrefs(context.applicationContext)
        if (!prefs.healthLogEnabled) return

        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<HealthLogSyncWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
            Log.d("HealthLogSyncScheduler", "Scheduled rate-limit retry HealthLog WorkManager job in ${delayMs}ms.")
        } catch (e: Throwable) {
            Log.e("HealthLogSyncScheduler", "Failed to schedule rate-limit retry HealthLog WorkManager job", e)
        }
    }

    fun cancelPeriodic(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_WORK_NAME)
            Log.d("HealthLogSyncScheduler", "Cancelled periodic HealthLog WorkManager job.")
        } catch (e: Throwable) {
            Log.e("HealthLogSyncScheduler", "Failed to cancel periodic HealthLog WorkManager job", e)
        }
    }
}
