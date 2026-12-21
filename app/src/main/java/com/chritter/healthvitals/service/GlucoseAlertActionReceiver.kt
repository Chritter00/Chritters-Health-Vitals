package com.chritter.healthvitals.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.chritter.healthvitals.data.AppPrefs

class GlucoseAlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val alertType = intent.getStringExtra(GlucoseAlertManager.EXTRA_ALERT_TYPE) ?: return
        val prefs = AppPrefs(context)
        val snoozeDurationMs = prefs.alertSnoozeDurationMinutes * 60_000L
        val snoozeUntil = System.currentTimeMillis() + snoozeDurationMs
        val notifManager = NotificationManagerCompat.from(context)

        when (alertType) {
            GlucoseAlertManager.ALERT_TYPE_URGENT_LOW -> {
                prefs.urgentLowSnoozedUntilMillis = snoozeUntil
                try {
                    notifManager.cancel(GlucoseAlertManager.NOTIF_ID_URGENT_LOW)
                } catch (_: Throwable) {}
                Log.d(TAG, "Snoozed Urgent Low alert until $snoozeUntil")
            }
            GlucoseAlertManager.ALERT_TYPE_HIGH -> {
                prefs.highSnoozedUntilMillis = snoozeUntil
                try {
                    notifManager.cancel(GlucoseAlertManager.NOTIF_ID_HIGH)
                } catch (_: Throwable) {}
                Log.d(TAG, "Snoozed High alert until $snoozeUntil")
            }
        }
    }

    companion object {
        private const val TAG = "GlucoseAlertActionReceiver"
    }
}
