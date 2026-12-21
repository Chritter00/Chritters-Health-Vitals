package com.chritter.healthvitals.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.HealthDataRepository
import com.chritter.healthvitals.service.WeightReminderNotifier
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

class WeightReminderWorker(
    ctx: Context,
    params: WorkerParameters
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val prefs = AppPrefs(applicationContext)
        if (!prefs.weightReminderEnabled) {
            return Result.success()
        }

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        if (prefs.weightReminderLastNotifiedDate == today.toString()) {
            return Result.success()
        }

        return try {
            val repo = HealthDataRepository(applicationContext)
            val latestResult = repo.latestHealthConnectWeightTimeMs()
            if (latestResult.isFailure) {
                Log.w(TAG, "Skipping weigh-in reminder check: ${latestResult.exceptionOrNull()?.message}")
                return Result.success()
            }

            val latestTimeMs = latestResult.getOrNull()
            val thresholdDays = prefs.weightReminderThresholdDays.toLong()

            if (latestTimeMs == null) {
                WeightReminderNotifier.showReminder(applicationContext, null, null)
                prefs.weightReminderLastNotifiedDate = today.toString()
            } else {
                val now = Instant.now()
                val lastDate = Instant.ofEpochMilli(latestTimeMs).atZone(zone).toLocalDate()
                val daysSince = ChronoUnit.DAYS.between(lastDate, today)
                val hoursSince = Duration.between(Instant.ofEpochMilli(latestTimeMs), now).toHours()

                if (daysSince >= thresholdDays || hoursSince >= thresholdDays * 24L) {
                    WeightReminderNotifier.showReminder(applicationContext, latestTimeMs, daysSince)
                    prefs.weightReminderLastNotifiedDate = today.toString()
                }
            }
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error in WeightReminderWorker", t)
            Result.success()
        }
    }

    companion object {
        private const val TAG = "WeightReminderWorker"
    }
}

object WeightReminderScheduler {
    private const val TAG = "WeightReminderScheduler"
    private const val UNIQUE_WORK_NAME = "weight_reminder_daily"

    fun scheduleOrCancel(context: Context) {
        val prefs = AppPrefs(context.applicationContext)
        if (prefs.weightReminderEnabled) {
            scheduleDaily(context, prefs.weightReminderHour, prefs.weightReminderMinute)
        } else {
            cancel(context)
        }
    }

    fun scheduleDaily(context: Context, hour: Int, minute: Int) {
        try {
            val now = ZonedDateTime.now()
            var target = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
            if (target.isBefore(now) || target.isEqual(now)) {
                target = target.plusDays(1)
            }
            val initialDelayMs = Duration.between(now, target).toMillis().coerceAtLeast(0L)

            val request = PeriodicWorkRequestBuilder<WeightReminderWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
            Log.d(TAG, "Scheduled daily weigh-in reminder for %02d:%02d (initial delay: %ds)".format(hour, minute, initialDelayMs / 1000))
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to schedule daily weigh-in reminder", e)
        }
    }

    fun cancel(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            Log.d(TAG, "Cancelled daily weigh-in reminder")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to cancel daily weigh-in reminder", e)
        }
    }
}
