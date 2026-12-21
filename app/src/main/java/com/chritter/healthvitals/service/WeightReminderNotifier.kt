package com.chritter.healthvitals.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.chritter.healthvitals.MainActivity
import com.chritter.healthvitals.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object WeightReminderNotifier {
    private const val TAG = "WeightReminderNotifier"

    const val CHANNEL_WEIGHT_REMINDER = "weight_reminder"
    const val NOTIF_ID_WEIGHT_REMINDER = 2003
    const val EXTRA_FROM_WEIGHT_REMINDER = "extra_from_weight_reminder"

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_WEIGHT_REMINDER,
            "Weigh-In Reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Daily reminders when no recent weight reading is recorded in Health Connect"
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")
    fun showReminder(context: Context, lastWeightTimeMs: Long?, daysSince: Long?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "Cannot post weigh-in reminder: POST_NOTIFICATIONS permission not granted")
                return
            }
        }

        createNotificationChannel(context)

        val bodyText = if (lastWeightTimeMs != null && daysSince != null) {
            val lastDate = Instant.ofEpochMilli(lastWeightTimeMs)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
            val formattedDate = DateTimeFormatter.ofPattern("MMM d", Locale.US).format(lastDate)
            "No weight reading recorded in $daysSince days (last: $formattedDate)."
        } else {
            "No weight readings found in Health Connect yet. Step on the scale or log your weight."
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_FROM_WEIGHT_REMINDER, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val actionPendingIntent = PendingIntent.getActivity(
            context,
            11,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_WEIGHT_REMINDER)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Time to weigh in")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Open & Refresh", actionPendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_WEIGHT_REMINDER, notification)
            Log.d(TAG, "Posted weigh-in reminder notification: $bodyText")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to post weigh-in reminder notification", e)
        }
    }
}
