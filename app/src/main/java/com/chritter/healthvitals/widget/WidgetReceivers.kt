package com.chritter.healthvitals.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.chritter.healthvitals.service.VitalsForegroundService
import com.chritter.healthvitals.work.MinuteRefreshScheduler
import com.chritter.healthvitals.work.RefreshScheduler

class VitalsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = VitalsGlanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.schedulePeriodic(context)
        MinuteRefreshScheduler.scheduleNext(context)
        if (VitalsForegroundService.isEnabled(context)) {
            try {
                VitalsForegroundService.startService(context)
            } catch (_: Throwable) {
            }
        }
    }
}

class CompactWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CompactGlanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.schedulePeriodic(context)
        MinuteRefreshScheduler.scheduleNext(context)
        if (VitalsForegroundService.isEnabled(context)) {
            try {
                VitalsForegroundService.startService(context)
            } catch (_: Throwable) {
            }
        }
    }
}

class TimeInRangeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TimeInRangeGlanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.schedulePeriodic(context)
        MinuteRefreshScheduler.scheduleNext(context)
        if (VitalsForegroundService.isEnabled(context)) {
            try {
                VitalsForegroundService.startService(context)
            } catch (_: Throwable) {
            }
        }
    }
}

class GlucoseWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GlucoseGlanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RefreshScheduler.schedulePeriodic(context)
        MinuteRefreshScheduler.scheduleNext(context)
        if (VitalsForegroundService.isEnabled(context)) {
            try {
                VitalsForegroundService.startService(context)
            } catch (_: Throwable) {
            }
        }
    }
}
