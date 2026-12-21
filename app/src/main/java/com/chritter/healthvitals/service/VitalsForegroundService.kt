package com.chritter.healthvitals.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.chritter.healthvitals.R
import com.chritter.healthvitals.data.AppPrefs

class VitalsForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            createNotificationChannel()
            val notification = createNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Chritters Health Vitals Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps continuous 1-minute widget updates active"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Chritters Health Vitals Active")
            .setContentText("Monitoring blood glucose and vitals")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "vitals_foreground_channel"
        private const val NOTIFICATION_ID = 1001

        fun isEnabled(context: Context): Boolean {
            return AppPrefs(context).fgServiceEnabled
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            AppPrefs(context).fgServiceEnabled = enabled
            if (enabled) {
                startService(context)
            } else {
                stopService(context)
            }
        }

        fun startService(context: Context) {
            val intent = Intent(context, VitalsForegroundService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                // Ignore background foreground service start restrictions on Android 12+
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, VitalsForegroundService::class.java)
            try {
                context.stopService(intent)
            } catch (_: Throwable) {
            }
        }
    }
}
