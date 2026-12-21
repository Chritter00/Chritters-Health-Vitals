package com.chritter.healthvitals.data

import android.content.Context
import android.content.SharedPreferences
import com.chritter.healthvitals.model.DashboardCardId
import com.chritter.healthvitals.model.GlucosePoint
import com.chritter.healthvitals.model.VitalsSnapshot
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object SettingsUpdateNotifier {
    private val _settingsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val settingsChanged: SharedFlow<Unit> = _settingsChanged.asSharedFlow()

    fun notifySettingsChanged() {
        _settingsChanged.tryEmit(Unit)
    }
}

/** Tiny SharedPreferences wrapper: preferences + last good snapshot (so widgets render instantly). */
class AppPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("vitals_prefs", Context.MODE_PRIVATE)

    private val preferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "glucose_urgent_low", "glucose_low", "glucose_high", "glucose_very_high",
            "tir_timeframe_hours", "widget_glucose_timeline_hours", "graph_max_glucose",
            "live_stress_timeline_hours", "skin_temp_timeline_hours", "accent_color_index",
            "show_sync_timestamps", "compact_card_density", "sync_interval_minutes",
            "abnormal_hr_alert_enabled", "daily_streak_reminder_enabled", "quiet_hours_start_minutes",
            "quiet_hours_end_minutes", "sleep_target_minutes", "weight_goal_lbs",
            "hr_high_threshold_bpm", "hr_low_threshold_bpm", "wrist_on_auto_sync_enabled", "step_goal",
            "healthlog_daily_sync_enabled", "healthlog_daily_sync_hour", "healthlog_daily_sync_minute",
            "weight_reminder_enabled", "weight_reminder_threshold_days",
            "weight_reminder_hour", "weight_reminder_minute" -> {
                SettingsUpdateNotifier.notifySettingsChanged()
            }
        }
    }

    init {
        sp.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
    }

    var accentColorIndex: Int
        get() = sp.getInt("accent_color_index", 0).coerceIn(0, 3)
        set(value) = sp.edit().putInt("accent_color_index", value).apply()

    val accentColorHex: Long
        get() = when (accentColorIndex) {
            1 -> 0xFF7C4DFFL
            2 -> 0xFFFCC01EL
            3 -> 0xFF2196F3L
            else -> 0xFF34C759L
        }

    var showSyncTimestamps: Boolean
        get() = sp.getBoolean("show_sync_timestamps", false)
        set(value) = sp.edit().putBoolean("show_sync_timestamps", value).apply()

    var compactCardDensity: Boolean
        get() = sp.getBoolean("compact_card_density", false)
        set(value) = sp.edit().putBoolean("compact_card_density", value).apply()

    var abnormalHrAlertEnabled: Boolean
        get() = sp.getBoolean("abnormal_hr_alert_enabled", true)
        set(value) = sp.edit().putBoolean("abnormal_hr_alert_enabled", value).apply()

    var dailyStreakReminderEnabled: Boolean
        get() = sp.getBoolean("daily_streak_reminder_enabled", true)
        set(value) = sp.edit().putBoolean("daily_streak_reminder_enabled", value).apply()

    var quietHoursStartMinutes: Int
        get() = sp.getInt("quiet_hours_start_minutes", 1320)
        set(value) = sp.edit().putInt("quiet_hours_start_minutes", value).apply()

    var quietHoursEndMinutes: Int
        get() = sp.getInt("quiet_hours_end_minutes", 420)
        set(value) = sp.edit().putInt("quiet_hours_end_minutes", value).apply()

    var sleepTargetMinutes: Int
        get() = sp.getInt("sleep_target_minutes", 450)
        set(value) = sp.edit().putInt("sleep_target_minutes", value).apply()

    var weightGoalLbs: Float
        get() = sp.getFloat("weight_goal_lbs", 245.0f)
        set(value) = sp.edit().putFloat("weight_goal_lbs", value).apply()

    var hrHighThresholdBpm: Int
        get() = sp.getInt("hr_high_threshold_bpm", 130)
        set(value) = sp.edit().putInt("hr_high_threshold_bpm", value).apply()

    var hrLowThresholdBpm: Int
        get() = sp.getInt("hr_low_threshold_bpm", 50)
        set(value) = sp.edit().putInt("hr_low_threshold_bpm", value).apply()

    var skinTempBaselineRecalibratedAtMs: Long
        get() = sp.getLong("skin_temp_baseline_recalibrated_at_ms", 0L)
        set(value) = sp.edit().putLong("skin_temp_baseline_recalibrated_at_ms", value).apply()

    var syncIntervalMinutes: Int
        get() = sp.getInt("sync_interval_minutes", 15)
        set(value) = sp.edit().putInt("sync_interval_minutes", value).apply()

    var wristOnAutoSyncEnabled: Boolean
        get() = sp.getBoolean("wrist_on_auto_sync_enabled", true)
        set(value) = sp.edit().putBoolean("wrist_on_auto_sync_enabled", value).apply()

    var stepGoal: Int
        get() = sp.getInt("step_goal", 5_000)
        set(value) = sp.edit().putInt("step_goal", value).apply()

    var glucoseUrgentLow: Float
        get() = sp.getFloat("glucose_urgent_low", 60f)
        set(value) = sp.edit().putFloat("glucose_urgent_low", value).apply()

    var glucoseLow: Float
        get() = sp.getFloat("glucose_low", 70f)
        set(value) = sp.edit().putFloat("glucose_low", value).apply()

    var glucoseHigh: Float
        get() = sp.getFloat("glucose_high", 180f)
        set(value) = sp.edit().putFloat("glucose_high", value).apply()

    var glucoseVeryHigh: Float
        get() = sp.getFloat("glucose_very_high", 250f)
        set(value) = sp.edit().putFloat("glucose_very_high", value).apply()

    var thresholds: com.chritter.healthvitals.model.GlucoseThresholds
        get() = com.chritter.healthvitals.model.GlucoseThresholds(
            urgentLow = glucoseUrgentLow,
            targetLow = glucoseLow,
            targetHigh = glucoseHigh,
            veryHigh = glucoseVeryHigh
        )
        set(value) {
            sp.edit()
                .putFloat("glucose_urgent_low", value.urgentLow)
                .putFloat("glucose_low", value.targetLow)
                .putFloat("glucose_high", value.targetHigh)
                .putFloat("glucose_very_high", value.veryHigh)
                .apply()
        }

    var useImperial: Boolean
        get() = sp.getBoolean("use_imperial", true)
        set(value) = sp.edit().putBoolean("use_imperial", value).apply()

    var urgentLowAlertEnabled: Boolean
        get() = sp.getBoolean("urgent_low_alert_enabled", true)
        set(value) = sp.edit().putBoolean("urgent_low_alert_enabled", value).apply()

    var urgentLowThresholdMgDl: Int
        get() = sp.getInt("urgent_low_threshold_mgdl", 65).coerceIn(50, 80)
        set(value) = sp.edit().putInt("urgent_low_threshold_mgdl", value.coerceIn(50, 80)).apply()

    var highAlertEnabled: Boolean
        get() = sp.getBoolean("high_alert_enabled", true)
        set(value) = sp.edit().putBoolean("high_alert_enabled", value).apply()

    var highThresholdMgDl: Int
        get() = sp.getInt("high_threshold_mgdl", 250).coerceIn(160, 350)
        set(value) = sp.edit().putInt("high_threshold_mgdl", value.coerceIn(160, 350)).apply()

    var alertSnoozeDurationMinutes: Int
        get() = sp.getInt("alert_snooze_duration_minutes", 30)
        set(value) = sp.edit().putInt("alert_snooze_duration_minutes", value).apply()

    var urgentLowSnoozedUntilMillis: Long
        get() = sp.getLong("urgent_low_snoozed_until_millis", 0L)
        set(value) = sp.edit().putLong("urgent_low_snoozed_until_millis", value).apply()

    var highSnoozedUntilMillis: Long
        get() = sp.getLong("high_snoozed_until_millis", 0L)
        set(value) = sp.edit().putLong("high_snoozed_until_millis", value).apply()

    var isForegroundServiceEnabled: Boolean
        get() = sp.getBoolean("fg_service_enabled", true)
        set(value) = sp.edit().putBoolean("fg_service_enabled", value).apply()

    var fgServiceEnabled: Boolean
        get() = isForegroundServiceEnabled
        set(value) { isForegroundServiceEnabled = value }

    var tirTimeframeHours: Int
        get() = sp.getInt("tir_timeframe_hours", 24)
        set(value) = sp.edit().putInt("tir_timeframe_hours", value).apply()

    var widgetGlucoseTimelineHours: Int
        get() = sp.getInt("widget_glucose_timeline_hours", 24)
        set(value) = sp.edit().putInt("widget_glucose_timeline_hours", value).apply()

    var liveStressTimelineHours: Int
        get() = sp.getInt("live_stress_timeline_hours", 6)
        set(value) = sp.edit().putInt("live_stress_timeline_hours", value).apply()

    var skinTempTimelineHours: Int
        get() = sp.getInt("skin_temp_timeline_hours", 6)
        set(value) = sp.edit().putInt("skin_temp_timeline_hours", value).apply()

    var aiModelFilename: String
        get() = sp.getString("ai_model_filename", "") ?: ""
        set(value) = sp.edit().putString("ai_model_filename", value.trim()).apply()

    var cachedAiReportSummary: String?
        get() = sp.getString("cached_ai_report_summary", null)
        set(value) = sp.edit().putString("cached_ai_report_summary", value).apply()

    var cachedAiReportGoodJson: String?
        get() = sp.getString("cached_ai_report_good_json", null)
        set(value) = sp.edit().putString("cached_ai_report_good_json", value).apply()

    var cachedAiReportImproveJson: String?
        get() = sp.getString("cached_ai_report_improve_json", null)
        set(value) = sp.edit().putString("cached_ai_report_improve_json", value).apply()

    var cachedAiReportModelName: String?
        get() = sp.getString("cached_ai_report_model_name", null)
        set(value) = sp.edit().putString("cached_ai_report_model_name", value).apply()

    var cachedAiReportUpdatedAtMs: Long
        get() = sp.getLong("cached_ai_report_updated_at_ms", 0L)
        set(value) = sp.edit().putLong("cached_ai_report_updated_at_ms", value).apply()

    fun clearCachedAiReport() {
        sp.edit()
            .remove("cached_ai_report_summary")
            .remove("cached_ai_report_good_json")
            .remove("cached_ai_report_improve_json")
            .remove("cached_ai_report_model_name")
            .remove("cached_ai_report_updated_at_ms")
            .apply()
    }

    var graphMaxGlucose: Float
        get() = sp.getFloat("graph_max_glucose", 250f)
        set(value) = sp.edit().putFloat("graph_max_glucose", value).apply()

    var cgmSensorStartTimeMs: Long
        get() = sp.getLong("cgm_sensor_start_time_ms", 0L)
        set(value) = sp.edit().putLong("cgm_sensor_start_time_ms", value).apply()

    var cgmSensorSerial: String?
        get() = sp.getString("cgm_sensor_serial", null)
        set(value) = sp.edit().putString("cgm_sensor_serial", value).apply()

    var lastHcFetchTimeMs: Long
        get() = sp.getLong("last_hc_fetch_time_ms", 0L)
        set(value) = sp.edit().putLong("last_hc_fetch_time_ms", value).apply()

    var lastEnqueuedStressTimestampMs: Long
        get() = sp.getLong("last_enqueued_stress_timestamp_ms", 0L)
        set(value) = sp.edit().putLong("last_enqueued_stress_timestamp_ms", value).apply()

    var lastEnqueuedSkinTempTimestampMs: Long
        get() = sp.getLong("last_enqueued_skin_temp_timestamp_ms", 0L)
        set(value) = sp.edit().putLong("last_enqueued_skin_temp_timestamp_ms", value).apply()

    var lastEnqueuedHrTimestampMs: Long
        get() = sp.getLong("last_enqueued_hr_timestamp_ms", 0L)
        set(value) = sp.edit().putLong("last_enqueued_hr_timestamp_ms", value).apply()

    var isHcHrBaselineBackfilled: Boolean
        get() = sp.getBoolean("is_hc_hr_baseline_backfilled", false)
        set(value) = sp.edit().putBoolean("is_hc_hr_baseline_backfilled", value).apply()

    var nightscoutUrl: String
        get() = cleanNightscoutUrl(sp.getString("nightscout_url", "") ?: "")
        set(value) = sp.edit().putString("nightscout_url", cleanNightscoutUrl(value)).apply()

    var nightscoutToken: String
        get() = (sp.getString("nightscout_token", "") ?: "").trim()
        set(value) = sp.edit().putString("nightscout_token", value.trim()).apply()

    var lastNightscoutSyncMs: Long
        get() = sp.getLong("last_nightscout_sync_ms", 0L)
        set(value) = sp.edit().putLong("last_nightscout_sync_ms", value).apply()

    var healthLogEnabled: Boolean
        get() = sp.getBoolean("healthlog_enabled", false)
        set(value) = sp.edit().putBoolean("healthlog_enabled", value).apply()

    var healthLogDailySyncEnabled: Boolean
        get() = sp.getBoolean("healthlog_daily_sync_enabled", false)
        set(value) = sp.edit().putBoolean("healthlog_daily_sync_enabled", value).apply()

    var healthLogDailySyncHour: Int
        get() = sp.getInt("healthlog_daily_sync_hour", 2)
        set(value) = sp.edit().putInt("healthlog_daily_sync_hour", value).apply()

    var healthLogDailySyncMinute: Int
        get() = sp.getInt("healthlog_daily_sync_minute", 0)
        set(value) = sp.edit().putInt("healthlog_daily_sync_minute", value).apply()

    var weightReminderEnabled: Boolean
        get() = sp.getBoolean("weight_reminder_enabled", true)
        set(value) = sp.edit().putBoolean("weight_reminder_enabled", value).apply()

    var weightReminderThresholdDays: Int
        get() = sp.getInt("weight_reminder_threshold_days", 3).coerceIn(1, 14)
        set(value) = sp.edit().putInt("weight_reminder_threshold_days", value.coerceIn(1, 14)).apply()

    var weightReminderHour: Int
        get() = sp.getInt("weight_reminder_hour", 8).coerceIn(0, 23)
        set(value) = sp.edit().putInt("weight_reminder_hour", value.coerceIn(0, 23)).apply()

    var weightReminderMinute: Int
        get() = sp.getInt("weight_reminder_minute", 30).coerceIn(0, 59)
        set(value) = sp.edit().putInt("weight_reminder_minute", value.coerceIn(0, 59)).apply()

    var weightReminderLastNotifiedDate: String
        get() = sp.getString("weight_reminder_last_notified_date", "") ?: ""
        set(value) = sp.edit().putString("weight_reminder_last_notified_date", value).apply()

    var healthLogBaseUrl: String
        get() = cleanHealthLogUrl(sp.getString("healthlog_base_url", "") ?: "")
        set(value) = sp.edit().putString("healthlog_base_url", cleanHealthLogUrl(value)).apply()

    var healthLogApiToken: String
        get() = (sp.getString("healthlog_api_token", "") ?: "").trim()
        set(value) = sp.edit().putString("healthlog_api_token", value.trim()).apply()

    var lastHealthLogSyncMs: Long
        get() = sp.getLong("last_healthlog_sync_ms", 0L)
        set(value) = sp.edit().putLong("last_healthlog_sync_ms", value).apply()

    var cardOrderList: List<String>
        get() {
            val raw = sp.getString("card_order_v1", null)
            val defaultList = DashboardCardId.DEFAULT_ORDER
            if (raw.isNullOrBlank()) return defaultList
            val parsed = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val migrated = migrateCardOrderList(parsed)
            val valid = migrated.filter { DashboardCardId.fromId(it) != null }.distinct()
            val missing = defaultList.filterNot { valid.contains(it) }
            val finalOrder = valid + missing
            if (migrated != parsed || finalOrder != valid) {
                sp.edit().putString("card_order_v1", finalOrder.joinToString(",")).apply()
            }
            return finalOrder
        }
        set(value) = sp.edit().putString("card_order_v1", value.joinToString(",")).apply()

    var disabledCardIds: Set<String>
        get() {
            val rawSet = sp.getStringSet("disabled_card_ids_v1", emptySet()) ?: emptySet()
            val migrated = migrateDisabledCardSet(rawSet)
            val valid = migrated.filter { DashboardCardId.fromId(it) != null }.toSet()
            if (migrated != rawSet) {
                sp.edit().putStringSet("disabled_card_ids_v1", valid).apply()
            }
            return valid
        }
        set(value) = sp.edit().putStringSet("disabled_card_ids_v1", value).apply()

    fun resetCardConfig() {
        sp.edit()
            .remove("card_order_v1")
            .remove("disabled_card_ids_v1")
            .apply()
    }

    fun setCardEnabled(cardId: String, enabled: Boolean) {
        val current = disabledCardIds.toMutableSet()
        if (enabled) current.remove(cardId) else current.add(cardId)
        disabledCardIds = current
    }

    fun moveCardUp(cardId: String) {
        val current = cardOrderList.toMutableList()
        val index = current.indexOf(cardId)
        if (index > 0) {
            val temp = current[index - 1]
            current[index - 1] = current[index]
            current[index] = temp
            cardOrderList = current
        }
    }

    fun moveCardDown(cardId: String) {
        val current = cardOrderList.toMutableList()
        val index = current.indexOf(cardId)
        if (index >= 0 && index < current.size - 1) {
            val temp = current[index + 1]
            current[index + 1] = current[index]
            current[index] = temp
            cardOrderList = current
        }
    }
}

fun cleanHealthLogUrl(rawUrl: String): String {
    var url = rawUrl.trim()
    url = url.replace("\r", "").replace("\n", "").trim()
    while (url.endsWith("/")) {
        url = url.dropLast(1).trim()
    }
    return url
}

private fun migrateCardOrderList(rawParsed: List<String>): List<String> {
    val hasTir = rawParsed.contains("time_in_range")
    val hasInsights = rawParsed.contains("glucose_insights")
    if (!hasTir && !hasInsights) return rawParsed

    val tirIdx = rawParsed.indexOf("time_in_range").let { if (it < 0) Int.MAX_VALUE else it }
    val insightsIdx = rawParsed.indexOf("glucose_insights").let { if (it < 0) Int.MAX_VALUE else it }
    val earlierIdx = minOf(tirIdx, insightsIdx)

    val listWithoutLegacy = rawParsed.filterNot { it == "time_in_range" || it == "glucose_insights" || it == DashboardCardId.GLUCOSE_ANALYTICS.id }.toMutableList()
    val insertAt = earlierIdx.coerceAtMost(listWithoutLegacy.size)
    listWithoutLegacy.add(insertAt, DashboardCardId.GLUCOSE_ANALYTICS.id)
    return listWithoutLegacy
}

private fun migrateDisabledCardSet(rawSet: Set<String>): Set<String> {
    val hasTir = rawSet.contains("time_in_range")
    val hasInsights = rawSet.contains("glucose_insights")
    if (!hasTir && !hasInsights) return rawSet

    val bothDisabled = hasTir && hasInsights
    val newSet = rawSet.filterNot { it == "time_in_range" || it == "glucose_insights" }.toMutableSet()
    if (bothDisabled) {
        newSet.add(DashboardCardId.GLUCOSE_ANALYTICS.id)
    } else {
        newSet.remove(DashboardCardId.GLUCOSE_ANALYTICS.id)
    }
    return newSet
}

class SnapshotStore(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("vitals_snapshot", Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        @Volatile
        private var memoryCache: VitalsSnapshot? = null
    }

    fun save(s: VitalsSnapshot) {
        val cappedGlucose = s.glucose?.let { gData ->
            val cutoff = System.currentTimeMillis() - (48L * 3600 * 1000L) // 48h for quick widget & dashboard caching
            val trimmedSeries = gData.series.filter { it.timeMs >= cutoff }
            gData.copy(series = if (trimmedSeries.isNotEmpty()) trimmedSeries.takeLast(2000) else gData.series.takeLast(2000))
        }
        val cappedSnapshot = s.copy(glucose = cappedGlucose ?: s.glucose)
        memoryCache = cappedSnapshot
        try {
            sp.edit().putString("snapshot", gson.toJson(cappedSnapshot)).apply()
        } catch (_: Throwable) {
        }
    }

    fun load(): VitalsSnapshot? {
        memoryCache?.let { return it }
        val loaded = try {
            sp.getString("snapshot", null)?.let { gson.fromJson(it, VitalsSnapshot::class.java) }
        } catch (e: Throwable) {
            null
        }
        if (loaded != null) {
            memoryCache = loaded
        }
        return loaded
    }

    fun clearCache() {
        memoryCache = null
    }
}
