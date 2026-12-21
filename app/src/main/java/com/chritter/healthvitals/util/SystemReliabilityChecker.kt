package com.chritter.healthvitals.util

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.chritter.healthvitals.data.AppPrefs

data class ReliabilityStatus(
    val isBatteryOptimizationIgnored: Boolean,
    val canScheduleExactAlarms: Boolean,
    val areNotificationsEnabled: Boolean,
    val isGlucoseAlertEnabled: Boolean
) {
    val hasBatteryIssue: Boolean get() = !isBatteryOptimizationIgnored
    val hasExactAlarmIssue: Boolean get() = !canScheduleExactAlarms
    val hasNotificationIssue: Boolean get() = isGlucoseAlertEnabled && !areNotificationsEnabled
    val hasAnyIssue: Boolean get() = hasBatteryIssue || hasExactAlarmIssue || hasNotificationIssue
}

object SystemReliabilityChecker {

    fun checkReliability(context: Context): ReliabilityStatus {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isBatteryIgnored = powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: true

        val canExactAlarm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            alarmManager?.canScheduleExactAlarms() ?: false
        } else {
            true
        }

        val prefs = AppPrefs(context)
        val alertEnabled = prefs.urgentLowAlertEnabled || prefs.highAlertEnabled
        val notifsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()

        return ReliabilityStatus(
            isBatteryOptimizationIgnored = isBatteryIgnored,
            canScheduleExactAlarms = canExactAlarm,
            areNotificationsEnabled = notifsEnabled,
            isGlucoseAlertEnabled = alertEnabled
        )
    }

    fun launchBatterySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
            try {
                val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
            } catch (_: Throwable) {
                val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(appDetails)
            }
        }
    }

    fun launchExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Throwable) {
                try {
                    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(appDetails)
                } catch (_: Throwable) {}
            }
        }
    }

    fun launchNotificationSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
            val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(appDetails)
        }
    }
}
