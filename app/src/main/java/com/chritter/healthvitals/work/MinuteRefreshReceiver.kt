package com.chritter.healthvitals.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.chritter.healthvitals.service.GlucoseAlertManager
import com.chritter.healthvitals.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MinuteRefreshReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "MinuteRefreshReceiver"
        const val ACTION_MINUTE_REFRESH = "com.chritter.healthvitals.ACTION_MINUTE_REFRESH"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    WidgetUpdater.refreshAll(context)
                    try {
                        GlucoseAlertManager.evaluateLatestReading(context)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Failed to evaluate glucose alert in MinuteRefreshReceiver", e)
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed or timed out during minute widget refresh", e)
            } finally {
                MinuteRefreshScheduler.scheduleNext(context)
                try {
                    pendingResult.finish()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
