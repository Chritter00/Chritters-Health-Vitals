package com.chritter.healthvitals.widget

import android.content.Context
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import com.chritter.healthvitals.data.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Tap on the refresh icon / widget header -> immediate refresh. */
class RefreshActionCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            withTimeout(8_000) { WidgetUpdater.refreshAll(context) }
        } catch (_: Throwable) {
            try { WidgetUpdater.redraw(context) } catch (_: Throwable) {}
        }
    }
}

val TirTimeframeKey = ActionParameters.Key<Int>("tir_timeframe_hours")
val TirTimeframePrefKey = intPreferencesKey("tir_timeframe_hours")

class SetTirTimeframeActionCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val hours = parameters[TirTimeframeKey] ?: 24
        withContext(Dispatchers.IO) {
            AppPrefs(context).tirTimeframeHours = hours
            try {
                updateAppWidgetState(context, glanceId) { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[TirTimeframePrefKey] = hours
                    }
                }
                TimeInRangeGlanceWidget().update(context, glanceId)
            } catch (_: Throwable) {}
        }
    }
}
