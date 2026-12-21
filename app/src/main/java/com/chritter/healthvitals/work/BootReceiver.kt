package com.chritter.healthvitals.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.chritter.healthvitals.service.VitalsForegroundService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            RefreshScheduler.schedulePeriodic(context)
            MinuteRefreshScheduler.scheduleNext(context)
            WeightReminderScheduler.scheduleOrCancel(context)
            if (VitalsForegroundService.isEnabled(context)) {
                try {
                    VitalsForegroundService.startService(context)
                } catch (_: Throwable) {}
            }
        }
    }
}
