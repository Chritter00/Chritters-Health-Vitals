package com.chritter.healthvitals

import android.app.Application
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.service.GlucoseAlertManager
import com.chritter.healthvitals.service.VitalsForegroundService
import com.chritter.healthvitals.service.WeightReminderNotifier
import com.chritter.healthvitals.work.HealthLogSyncScheduler
import com.chritter.healthvitals.work.HealthLogSyncWorker
import com.chritter.healthvitals.work.MinuteRefreshScheduler
import com.chritter.healthvitals.work.RefreshScheduler
import com.chritter.healthvitals.work.WeightReminderScheduler

class VitalsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            GlucoseAlertManager.createNotificationChannels(this)
            WeightReminderNotifier.createNotificationChannel(this)
            RefreshScheduler.schedulePeriodic(this)
            MinuteRefreshScheduler.scheduleNext(this)
            HealthLogSyncScheduler.scheduleOrCancel(this)
            WeightReminderScheduler.scheduleOrCancel(this)

            val prefs = AppPrefs(this)
            HealthLogSyncWorker.scheduleDailySync(
                context = this,
                enabled = prefs.healthLogDailySyncEnabled,
                hour = prefs.healthLogDailySyncHour,
                minute = prefs.healthLogDailySyncMinute
            )

            if (VitalsForegroundService.isEnabled(this)) {
                VitalsForegroundService.startService(this)
            }
        } catch (_: Throwable) {
            // Guard Application.onCreate from background or startup service restrictions
        }
    }
}
