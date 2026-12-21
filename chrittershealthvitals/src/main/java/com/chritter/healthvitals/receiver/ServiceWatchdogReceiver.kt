package com.chritter.healthvitals.receiver

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.chritter.healthvitals.service.SensorStreamService

class ServiceWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_WATCHDOG_CHECK) return

        val appContext = context.applicationContext
        ServiceWatchdogScheduler.schedule(appContext)

        val isAlive = SensorStreamService.isRunning &&
            ServiceWatchdogScheduler.isServiceRunningInForeground(appContext)

        if (isAlive) {
            Log.d(TAG, "Watchdog check: SensorStreamService is alive in foreground.")
            SensorStreamService.onWatchdogPulse()
            return
        }

        if (SensorStreamService.shouldRestartOnWatchdog(appContext)) {
            Log.w(TAG, "Watchdog check: SensorStreamService died while on-wrist. Restarting...")
            SensorStreamService.startService(appContext, ensureTrackers = true)
        } else {
            Log.d(TAG, "Watchdog check: SensorStreamService inactive while off-wrist/charging; skipping restart.")
        }
    }

    companion object {
        private const val TAG = "ServiceWatchdogReceiver"
        const val ACTION_WATCHDOG_CHECK = "com.chritter.healthvitals.ACTION_SERVICE_WATCHDOG"
    }
}

object ServiceWatchdogScheduler {
    private const val TAG = "ServiceWatchdogScheduler"
    private const val REQUEST_CODE = 2002
    const val WATCHDOG_INTERVAL_MS = 15 * 60 * 1000L

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(appContext, ServiceWatchdogReceiver::class.java).apply {
            action = ServiceWatchdogReceiver.ACTION_WATCHDOG_CHECK
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAtElapsed = SystemClock.elapsedRealtime() + WATCHDOG_INTERVAL_MS

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAtElapsed,
                        pendingIntent
                    )
                    Log.d(TAG, "Scheduled exact allow-while-idle watchdog alarm in 15 min")
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        triggerAtElapsed,
                        pendingIntent
                    )
                    Log.d(TAG, "Scheduled inexact allow-while-idle watchdog alarm (exact alarm not granted)")
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsed,
                    pendingIntent
                )
                Log.d(TAG, "Scheduled exact allow-while-idle watchdog alarm in 15 min")
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "Exact alarm permission rejected; falling back to setAndAllowWhileIdle: ${se.message}")
            try {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsed,
                    pendingIntent
                )
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to schedule fallback watchdog alarm", e)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to schedule watchdog alarm", e)
        }
    }

    fun isServiceRunningInForeground(
        context: Context,
        serviceClass: Class<*> = SensorStreamService::class.java
    ): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        @Suppress("DEPRECATION")
        for (service in manager?.getRunningServices(Int.MAX_VALUE) ?: emptyList()) {
            if (serviceClass.name == service.service.className && service.foreground) {
                return true
            }
        }
        return false
    }
}
