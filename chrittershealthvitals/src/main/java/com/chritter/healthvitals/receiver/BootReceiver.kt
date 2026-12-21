package com.chritter.healthvitals.receiver

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.chritter.healthvitals.service.SensorStreamService
import com.chritter.healthvitals.service.ServiceWatchdogWorker

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        val appContext = context.applicationContext
        Log.d(TAG, "BootReceiver received action: $action")

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                ServiceWatchdogScheduler.schedule(appContext)
                ServiceWatchdogWorker.schedule(appContext)

                if (SensorStreamService.hasAnyHealthPermission(appContext) &&
                    !SensorStreamService.isDeviceCharging(appContext)
                ) {
                    Log.d(TAG, "Starting SensorStreamService after $action...")
                    SensorStreamService.startService(appContext, ensureTrackers = true)
                } else {
                    Log.d(TAG, "Skipping auto-start on $action (charging or missing health permissions).")
                }
            }

            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                Log.d(TAG, "Exact alarm permission state changed; rescheduling watchdog alarm.")
                ServiceWatchdogScheduler.schedule(appContext)
            }
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
