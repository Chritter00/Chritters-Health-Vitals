package com.chritter.healthvitals.service

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.chritter.healthvitals.receiver.ServiceWatchdogScheduler
import java.util.concurrent.TimeUnit

class ServiceWatchdogWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        Log.d(TAG, "ServiceWatchdogWorker executing fallback watchdog check")
        val context = applicationContext
        ServiceWatchdogScheduler.schedule(context)

        val isAlive = SensorStreamService.isRunning &&
            ServiceWatchdogScheduler.isServiceRunningInForeground(context)

        if (!isAlive) {
            if (SensorStreamService.shouldRestartOnWatchdog(context)) {
                Log.w(TAG, "SensorStreamService is not running while on-wrist. Restarting...")
                try {
                    SensorStreamService.startService(context, ensureTrackers = true)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to restart SensorStreamService from watchdog worker", e)
                    return Result.retry()
                }
            } else {
                Log.d(TAG, "SensorStreamService inactive while off-wrist/charging; skipping restart.")
            }
        } else {
            Log.d(TAG, "SensorStreamService is actively running in foreground.")
            SensorStreamService.onWatchdogPulse()
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "ServiceWatchdogWorker"
        private const val WORK_NAME = "sensor_stream_service_watchdog"

        fun schedule(context: Context) {
            try {
                val workRequest = PeriodicWorkRequestBuilder<ServiceWatchdogWorker>(
                    15, TimeUnit.MINUTES
                ).setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(false)
                        .build()
                ).build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    workRequest
                )
                Log.d(TAG, "ServiceWatchdogWorker scheduled successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Error scheduling ServiceWatchdogWorker", e)
            }
        }
    }
}
