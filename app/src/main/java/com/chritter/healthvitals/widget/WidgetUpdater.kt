package com.chritter.healthvitals.widget

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.glance.appwidget.updateAll
import com.chritter.healthvitals.data.HealthDataRepository
import com.chritter.healthvitals.data.SnapshotStore
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.service.GdhBroadcastReceiver
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object WidgetUpdater {
    private const val TAG = "WidgetUpdater"
    private val refreshMutex = Mutex()
    private val widgetUpdateMutex = Mutex()

    /** Fetch fresh data (Samsung SDK + Health Connect), cache it, redraw all widgets. */
    suspend fun refreshAll(context: Context): VitalsSnapshot {
        val app = context.applicationContext

        val powerManager = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isScreenOn = powerManager?.isInteractive ?: true
        val isKeyguardLocked = keyguardManager?.isKeyguardLocked ?: false

        val store = SnapshotStore(app)
        val oldSnap = store.load()

        if (!isScreenOn || isKeyguardLocked) {
            Log.d(TAG, "Screen off or locked. Skipping widget refresh.")
            return oldSnap ?: VitalsSnapshot(
                fetchedAtMs = System.currentTimeMillis(),
                glucose = null, heart = null, steps = null, sleep = null, spo2 = null, calories = null, weight = null, notes = emptyList()
            )
        }

        if (!refreshMutex.tryLock()) {
            Log.d(TAG, "refreshAll skipped because another refresh is already in progress.")
            return oldSnap ?: VitalsSnapshot(
                fetchedAtMs = System.currentTimeMillis(),
                glucose = null, heart = null, steps = null, sleep = null, spo2 = null, calories = null, weight = null, notes = emptyList()
            )
        }

        try {
            GdhBroadcastReceiver.requestGdhUpdate(app)
            val snap = HealthDataRepository(app).fetchSnapshot(previous = oldSnap)

            val dataChanged = oldSnap == null ||
                snap.fetchedAtMs != oldSnap.fetchedAtMs ||
                snap.glucose?.latest()?.timeMs != oldSnap.glucose?.latest()?.timeMs ||
                snap.heart?.latestBpm != oldSnap.heart?.latestBpm ||
                snap.steps?.total != oldSnap.steps?.total

            store.save(snap)
            if (dataChanged) {
                redraw(app)
            } else {
                Log.d(TAG, "No new glucose/vitals data since last tick. Skipping widget redraw.")
            }
            return snap
        } finally {
            refreshMutex.unlock()
        }
    }

    /** Redraw from the cached snapshot only (e.g. after the step goal changed). */
    suspend fun redraw(context: Context) {
        val app = context.applicationContext
        widgetUpdateMutex.withLock {
            VitalsGlanceWidget().updateAll(app)
            CompactGlanceWidget().updateAll(app)
            TimeInRangeGlanceWidget().updateAll(app)
            GlucoseGlanceWidget().updateAll(app)
        }
    }
}
