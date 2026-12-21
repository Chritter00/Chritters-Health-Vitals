package com.chritter.healthvitals.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.chritter.healthvitals.MainActivity
import com.chritter.healthvitals.R
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.GdhGlucoseDatabase
import com.chritter.healthvitals.util.Format

object GlucoseAlertManager {
    private const val TAG = "GlucoseAlertManager"

    const val CHANNEL_URGENT_LOW = "glucose_urgent_low"
    const val CHANNEL_HIGH = "glucose_high"

    const val NOTIF_ID_URGENT_LOW = 2001
    const val NOTIF_ID_HIGH = 2002

    const val ACTION_SNOOZE_ALERT = "com.chritter.healthvitals.ACTION_SNOOZE_ALERT"
    const val EXTRA_ALERT_TYPE = "alert_type"
    const val ALERT_TYPE_URGENT_LOW = "urgent_low"
    const val ALERT_TYPE_HIGH = "high"

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        // Urgent Low Channel: IMPORTANCE_HIGH, bypasses DND if permitted, distinct alarm sound
        val urgentLowChannel = NotificationChannel(
            CHANNEL_URGENT_LOW,
            "Urgent Low Glucose",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High priority notifications for urgent low blood glucose levels"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 500)
            try {
                setBypassDnd(true)
            } catch (_: Throwable) {}

            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            setSound(alarmSound, audioAttr)
        }

        // High Glucose Channel: IMPORTANCE_HIGH with notification sound
        val highChannel = NotificationChannel(
            CHANNEL_HIGH,
            "High Glucose",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications for high blood glucose levels"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 200, 300)
            val notifSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            setSound(notifSound, audioAttr)
        }

        notificationManager.createNotificationChannel(urgentLowChannel)
        notificationManager.createNotificationChannel(highChannel)
    }

    suspend fun evaluateLatestReading(context: Context) {
        try {
            val gdhDb = GdhGlucoseDatabase.getInstance(context)
            val points = gdhDb.loadAllAsync()
            val latest = points.maxByOrNull { it.timeMs }
            if (latest != null) {
                evaluateReading(context, latest.mgdl.toInt(), latest.timeMs)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to evaluate latest glucose reading", e)
        }
    }

    fun evaluateReading(context: Context, glucoseMgDl: Int, timestampMillis: Long) {
        val now = System.currentTimeMillis()

        // Ignore stale readings older than 10 minutes (prevents backfilled history from firing alarms)
        if (now - timestampMillis > 10 * 60_000L) {
            Log.d(TAG, "Ignoring stale glucose reading (${(now - timestampMillis) / 60_000L}m old)")
            return
        }

        val prefs = AppPrefs(context)
        val notifManager = NotificationManagerCompat.from(context)

        // Ensure notification channels exist on Android 8.0+
        createNotificationChannels(context)

        // Evaluate Urgent Low Glucose
        val urgentThreshold = prefs.urgentLowThresholdMgDl
        if (glucoseMgDl > urgentThreshold + 5) {
            // Hysteresis reset: clear snooze when reading returns above threshold + 5 mg/dL
            if (prefs.urgentLowSnoozedUntilMillis > 0L) {
                prefs.urgentLowSnoozedUntilMillis = 0L
                Log.d(TAG, "Urgent low hysteresis reset: glucose ($glucoseMgDl mg/dL) > threshold+5 (${urgentThreshold + 5} mg/dL)")
            }
            try {
                notifManager.cancel(NOTIF_ID_URGENT_LOW)
            } catch (_: Throwable) {}
        } else if (prefs.urgentLowAlertEnabled && glucoseMgDl <= urgentThreshold) {
            if (now >= prefs.urgentLowSnoozedUntilMillis) {
                fireUrgentLowNotification(context, glucoseMgDl, prefs)
            } else {
                Log.d(TAG, "Urgent low alert suppressed: snoozed until ${prefs.urgentLowSnoozedUntilMillis}")
            }
        }

        // Evaluate High Glucose
        val highThreshold = prefs.highThresholdMgDl
        if (glucoseMgDl < highThreshold - 5) {
            // Hysteresis reset: clear snooze when reading returns below threshold - 5 mg/dL
            if (prefs.highSnoozedUntilMillis > 0L) {
                prefs.highSnoozedUntilMillis = 0L
                Log.d(TAG, "High glucose hysteresis reset: glucose ($glucoseMgDl mg/dL) < threshold-5 (${highThreshold - 5} mg/dL)")
            }
            try {
                notifManager.cancel(NOTIF_ID_HIGH)
            } catch (_: Throwable) {}
        } else if (prefs.highAlertEnabled && glucoseMgDl >= highThreshold) {
            if (now >= prefs.highSnoozedUntilMillis) {
                fireHighNotification(context, glucoseMgDl, prefs)
            } else {
                Log.d(TAG, "High glucose alert suppressed: snoozed until ${prefs.highSnoozedUntilMillis}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun fireUrgentLowNotification(context: Context, glucoseMgDl: Int, prefs: AppPrefs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Cannot post Urgent Low notification: POST_NOTIFICATIONS permission not granted")
                return
            }
        }

        val now = System.currentTimeMillis()
        val snoozeMinutes = prefs.alertSnoozeDurationMinutes
        // Auto-snooze repeat notifications for alertSnoozeDurationMinutes
        prefs.urgentLowSnoozedUntilMillis = now + (snoozeMinutes * 60_000L)

        val glucoseStr = Format.glucose(glucoseMgDl.toFloat(), prefs.useImperial)
        val thresholdStr = Format.glucose(prefs.urgentLowThresholdMgDl.toFloat(), prefs.useImperial)

        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            0,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, GlucoseAlertActionReceiver::class.java).apply {
            action = ACTION_SNOOZE_ALERT
            putExtra(EXTRA_ALERT_TYPE, ALERT_TYPE_URGENT_LOW)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            1,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_URGENT_LOW)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Urgent Low Glucose: $glucoseStr")
            .setContentText("Glucose is $glucoseStr (≤ $thresholdStr). Take action immediately.")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Snooze (${snoozeMinutes}m)", snoozePendingIntent)

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_URGENT_LOW, builder.build())
            Log.d(TAG, "Fired Urgent Low notification for $glucoseStr, auto-snoozed for ${snoozeMinutes}m")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to post Urgent Low notification", e)
        }
    }

    @SuppressLint("MissingPermission")
    private fun fireHighNotification(context: Context, glucoseMgDl: Int, prefs: AppPrefs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "Cannot post High Glucose notification: POST_NOTIFICATIONS permission not granted")
                return
            }
        }

        val now = System.currentTimeMillis()
        val snoozeMinutes = prefs.alertSnoozeDurationMinutes
        // Auto-snooze repeat notifications for alertSnoozeDurationMinutes
        prefs.highSnoozedUntilMillis = now + (snoozeMinutes * 60_000L)

        val glucoseStr = Format.glucose(glucoseMgDl.toFloat(), prefs.useImperial)
        val thresholdStr = Format.glucose(prefs.highThresholdMgDl.toFloat(), prefs.useImperial)

        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            0,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, GlucoseAlertActionReceiver::class.java).apply {
            action = ACTION_SNOOZE_ALERT
            putExtra(EXTRA_ALERT_TYPE, ALERT_TYPE_HIGH)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            2,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_HIGH)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("High Glucose Alert: $glucoseStr")
            .setContentText("Glucose is $glucoseStr (≥ $thresholdStr). Check insulin / treatment.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Snooze (${snoozeMinutes}m)", snoozePendingIntent)

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_HIGH, builder.build())
            Log.d(TAG, "Fired High Glucose notification for $glucoseStr, auto-snoozed for ${snoozeMinutes}m")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to post High Glucose notification", e)
        }
    }
}
