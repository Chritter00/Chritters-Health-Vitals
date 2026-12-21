package com.chritter.healthvitals.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.HcState
import com.chritter.healthvitals.data.HealthConnectBaselineBackfillManager
import com.chritter.healthvitals.data.HealthDataRepository
import com.chritter.healthvitals.data.HealthLogSyncManager
import com.chritter.healthvitals.data.NightscoutSyncManager
import com.chritter.healthvitals.data.SettingsUpdateNotifier
import com.chritter.healthvitals.data.WatchConnectionStatus
import com.chritter.healthvitals.data.WatchVitalsRepository
import com.chritter.healthvitals.data.cleanHealthLogUrl
import com.chritter.healthvitals.data.cleanNightscoutUrl
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.AnalyticsWindow
import com.chritter.healthvitals.service.VitalsForegroundService
import com.chritter.healthvitals.util.Format
import com.chritter.healthvitals.widget.WidgetUpdater
import com.chritter.healthvitals.work.HealthLogSyncWorker
import com.chritter.healthvitals.work.WeightReminderScheduler
import java.util.Locale
import com.chritter.healthvitals.data.HealthLogOutboxStats
import com.chritter.healthvitals.data.HealthLogSyncResult
import com.chritter.healthvitals.data.SyncResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class FullSettingsState(
    // Hardware & Sync
    val isWatchConnected: Boolean = false,
    val isWatchNodeReachable: Boolean = false,
    val watchConnectionStatus: WatchConnectionStatus = WatchConnectionStatus.DISCONNECTED,
    val watchName: String = "Galaxy Watch6 Classic",
    val watchLastUpdatedMs: Long = 0L,
    val watchLastSeenMs: Long = 0L,
    val isSyncing: Boolean = false,

    // Dashboard & Display
    val accentColorIndex: Int = 0,
    val showSyncTimestamps: Boolean = false,
    val compactCardDensity: Boolean = false,
    val useImperial: Boolean = true,

    // Charts & Timelines
    val tirTimeframeHours: Int = 168,
    val widgetGlucoseTimelineHours: Int = 6,
    val liveStressTimelineHours: Int = 6,
    val skinTempTimelineHours: Int = 6,
    val graphMaxGlucose: Float = 250f,

    // Biometric Goals & Targets
    val glucoseUrgentLow: Float = 60f,
    val glucoseLow: Float = 70f,
    val glucoseHigh: Float = 180f,
    val glucoseVeryHigh: Float = 250f,
    val stepGoal: Int = 5000,
    val sleepTargetMinutes: Int = 450,
    val weightGoalLbs: Float = 245f,

    // Alerts & Notifications
    val urgentLowAlertEnabled: Boolean = true,
    val urgentLowThresholdMgDl: Int = 65,
    val highAlertEnabled: Boolean = true,
    val highThresholdMgDl: Int = 250,
    val alertSnoozeDurationMinutes: Int = 30,
    val abnormalHrAlertEnabled: Boolean = true,
    val hrHighThresholdBpm: Int = 130,
    val hrLowThresholdBpm: Int = 50,
    val dailyStreakReminderEnabled: Boolean = true,
    val weightReminderEnabled: Boolean = true,
    val weightReminderThresholdDays: Int = 3,
    val weightReminderHour: Int = 8,
    val weightReminderMinute: Int = 30,
    val quietHoursStartMinutes: Int = 1320,
    val quietHoursEndMinutes: Int = 420,

    // Data & Integrations
    val syncIntervalMinutes: Int = 15,
    val wristOnAutoSyncEnabled: Boolean = true,
    val skinTempBaselineRecalibratedAtMs: Long = 0L,
    val nightscoutUrl: String = "",
    val nightscoutToken: String = "",
    val lastNightscoutSyncMs: Long = 0L,
    val healthLogEnabled: Boolean = false,
    val healthLogDailySyncEnabled: Boolean = false,
    val healthLogDailySyncHour: Int = 2,
    val healthLogDailySyncMinute: Int = 0,
    val healthLogBaseUrl: String = "",
    val healthLogApiToken: String = "",
    val lastHealthLogSyncMs: Long = 0L,
    val fgServiceEnabled: Boolean = true,

    // Status Badges & Info
    val healthConnectStatusText: String = "Checking...",
    val isHealthConnectGranted: Boolean = false,
    val nightscoutStatusText: String = "Not Set",
    val isNightscoutConfigured: Boolean = false,
    val statusBannerMessage: String? = null
) {
    val displayThemeSummary: String
        get() {
            val themeStr = when (accentColorIndex) {
                1 -> "Purple theme"
                2 -> "Amber theme"
                3 -> "Blue theme"
                else -> "Dark Green theme"
            }
            val unitStr = if (useImperial) "Imperial" else "Metric"
            val densityStr = if (compactCardDensity) "Compact" else "Standard density"
            return "$themeStr • $unitStr • $densityStr"
        }

    val chartsSummary: String
        get() {
            val analyticsStr = "${AnalyticsWindow.fromHours(tirTimeframeHours).label} analytics"
            val bgStr = "${widgetGlucoseTimelineHours}h BG"
            val stressStr = "${liveStressTimelineHours}h stress"
            val tempStr = "${skinTempTimelineHours}h temp"
            return "$analyticsStr • $bgStr • $stressStr • $tempStr"
        }

    val goalsSummary: String
        get() {
            val targetStr = "${glucoseLow.toInt()}–${glucoseHigh.toInt()} mg/dL"
            val stepStr = "${Format.int(stepGoal)} steps"
            val sleepStr = "${sleepTargetMinutes / 60}h ${sleepTargetMinutes % 60}m sleep"
            return "$targetStr • $stepStr • $sleepStr"
        }

    val alertsSummary: String
        get() {
            val features = mutableListOf<String>()
            if (abnormalHrAlertEnabled) features.add("Heart rate")
            if (dailyStreakReminderEnabled) features.add("Streaks")
            if (weightReminderEnabled) features.add("Weigh-in")
            val startH = (quietHoursStartMinutes / 60) % 24
            val startM = quietHoursStartMinutes % 60
            val endH = (quietHoursEndMinutes / 60) % 24
            val endM = quietHoursEndMinutes % 60
            val quietStr = String.format(Locale.US, "Quiet %02d:%02d–%02d:%02d", startH, startM, endH, endM)
            features.add(quietStr)
            return features.joinToString(" • ")
        }
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = AppPrefs(application)
    private val watchRepo = WatchVitalsRepository.getInstance(application)
    private val healthRepo = HealthDataRepository(application)
    private val nightscoutSyncManager = NightscoutSyncManager.getInstance(application)
    private val healthLogSyncManager = HealthLogSyncManager.getInstance(application)

    private val _settingsState = MutableStateFlow(loadState())
    val settingsState: StateFlow<FullSettingsState> = _settingsState.asStateFlow()

    init {
        watchRepo.checkConnectedNodes()

        viewModelScope.launch {
            SettingsUpdateNotifier.settingsChanged.collect {
                _settingsState.value = loadState()
            }
        }

        viewModelScope.launch {
            watchRepo.state.collect { watchState ->
                val formattedName = if (watchState.watchName.isNotBlank()) watchState.watchName.substringBefore(" (").trim() else "Galaxy Watch6 Classic"
                _settingsState.value = _settingsState.value.copy(
                    isWatchConnected = watchState.isEffectivelyConnected(),
                    isWatchNodeReachable = watchState.isNodeReachable,
                    watchConnectionStatus = watchState.connectionStatus(),
                    watchName = formattedName,
                    watchLastUpdatedMs = watchState.lastUpdated,
                    watchLastSeenMs = watchState.lastSeenMs
                )
            }
        }

        // Periodically re-check reachable Wearable nodes and staleness timeout even when no packets arrive
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(10_000L)
                watchRepo.checkConnectedNodes()
                val watchState = watchRepo.state.value
                _settingsState.value = _settingsState.value.copy(
                    isWatchConnected = watchState.isEffectivelyConnected(),
                    isWatchNodeReachable = watchState.isNodeReachable,
                    watchConnectionStatus = watchState.connectionStatus(),
                    watchLastSeenMs = watchState.lastSeenMs
                )
            }
        }

        checkHealthConnectStatus()
    }

    private fun loadState(): FullSettingsState {
        val watchState = watchRepo.state.value
        val isNsConfigured = prefs.nightscoutUrl.isNotBlank()
        val formattedName = if (watchState.watchName.isNotBlank()) watchState.watchName.substringBefore(" (").trim() else "Galaxy Watch6 Classic"
        return FullSettingsState(
            isWatchConnected = watchState.isEffectivelyConnected(),
            isWatchNodeReachable = watchState.isNodeReachable,
            watchConnectionStatus = watchState.connectionStatus(),
            watchName = formattedName,
            watchLastUpdatedMs = watchState.lastUpdated,
            watchLastSeenMs = watchState.lastSeenMs,

            accentColorIndex = prefs.accentColorIndex,
            showSyncTimestamps = prefs.showSyncTimestamps,
            compactCardDensity = prefs.compactCardDensity,
            useImperial = prefs.useImperial,

            tirTimeframeHours = AnalyticsWindow.fromHours(prefs.tirTimeframeHours).hours,
            widgetGlucoseTimelineHours = prefs.widgetGlucoseTimelineHours,
            liveStressTimelineHours = prefs.liveStressTimelineHours,
            skinTempTimelineHours = prefs.skinTempTimelineHours,
            graphMaxGlucose = prefs.graphMaxGlucose,

            glucoseUrgentLow = prefs.glucoseUrgentLow,
            glucoseLow = prefs.glucoseLow,
            glucoseHigh = prefs.glucoseHigh,
            glucoseVeryHigh = prefs.glucoseVeryHigh,
            stepGoal = prefs.stepGoal,
            sleepTargetMinutes = prefs.sleepTargetMinutes,
            weightGoalLbs = prefs.weightGoalLbs,

            urgentLowAlertEnabled = prefs.urgentLowAlertEnabled,
            urgentLowThresholdMgDl = prefs.urgentLowThresholdMgDl,
            highAlertEnabled = prefs.highAlertEnabled,
            highThresholdMgDl = prefs.highThresholdMgDl,
            alertSnoozeDurationMinutes = prefs.alertSnoozeDurationMinutes,
            abnormalHrAlertEnabled = prefs.abnormalHrAlertEnabled,
            hrHighThresholdBpm = prefs.hrHighThresholdBpm,
            hrLowThresholdBpm = prefs.hrLowThresholdBpm,
            dailyStreakReminderEnabled = prefs.dailyStreakReminderEnabled,
            weightReminderEnabled = prefs.weightReminderEnabled,
            weightReminderThresholdDays = prefs.weightReminderThresholdDays,
            weightReminderHour = prefs.weightReminderHour,
            weightReminderMinute = prefs.weightReminderMinute,
            quietHoursStartMinutes = prefs.quietHoursStartMinutes,
            quietHoursEndMinutes = prefs.quietHoursEndMinutes,

            syncIntervalMinutes = prefs.syncIntervalMinutes,
            wristOnAutoSyncEnabled = prefs.wristOnAutoSyncEnabled,
            skinTempBaselineRecalibratedAtMs = prefs.skinTempBaselineRecalibratedAtMs,
            nightscoutUrl = prefs.nightscoutUrl,
            nightscoutToken = prefs.nightscoutToken,
            lastNightscoutSyncMs = prefs.lastNightscoutSyncMs,
            healthLogEnabled = prefs.healthLogEnabled,
            healthLogDailySyncEnabled = prefs.healthLogDailySyncEnabled,
            healthLogDailySyncHour = prefs.healthLogDailySyncHour,
            healthLogDailySyncMinute = prefs.healthLogDailySyncMinute,
            healthLogBaseUrl = prefs.healthLogBaseUrl,
            healthLogApiToken = prefs.healthLogApiToken,
            lastHealthLogSyncMs = prefs.lastHealthLogSyncMs,
            fgServiceEnabled = VitalsForegroundService.isEnabled(getApplication()),

            nightscoutStatusText = if (isNsConfigured) "Configured" else "Not Set",
            isNightscoutConfigured = isNsConfigured
        )
    }

    private val _outboxStats = MutableStateFlow(HealthLogOutboxStats(0, 0, 0, null))
    val outboxStats: StateFlow<HealthLogOutboxStats> = _outboxStats.asStateFlow()

    fun refreshOutboxStats() {
        viewModelScope.launch {
            try {
                _outboxStats.value = healthLogSyncManager.getOutboxStats()
            } catch (_: Throwable) {}
        }
    }

    fun setStatusBannerMessage(message: String?) {
        _settingsState.value = _settingsState.value.copy(statusBannerMessage = message)
    }

    fun clearStatusBannerMessage() {
        _settingsState.value = _settingsState.value.copy(statusBannerMessage = null)
    }

    fun checkHealthConnectStatus() {
        viewModelScope.launch {
            var isGranted = false
            var statusText = "Grant Access"
            try {
                isGranted = withTimeoutOrNull(3000L) {
                    val status = healthRepo.healthConnect.status()
                    status.state == HcState.OK
                } ?: false
                statusText = if (isGranted) "Connected" else "Grant Access"
            } catch (t: Throwable) {
                isGranted = false
                statusText = "Grant Access"
            } finally {
                _settingsState.value = _settingsState.value.copy(
                    healthConnectStatusText = statusText,
                    isHealthConnectGranted = isGranted
                )
                if (isGranted) {
                    try {
                        HealthConnectBaselineBackfillManager.perform14DayHcBaselineBackfill(getApplication())
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun uploadToHealthLogNow(onComplete: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val result = healthLogSyncManager.syncPendingOutbox()
                refreshOutboxStats()
                val msg = when (result) {
                    is HealthLogSyncResult.Success -> result.message
                    is HealthLogSyncResult.RateLimited -> "Rate limited: ${result.message}"
                    is HealthLogSyncResult.TransientError -> "Transient error: ${result.message}"
                    is HealthLogSyncResult.FatalError -> "Sync error: ${result.message}"
                }
                setStatusBannerMessage(msg)
                onComplete(msg)
            } catch (e: Exception) {
                val errMsg = "Upload error: ${e.message}"
                setStatusBannerMessage(errMsg)
                onComplete(errMsg)
            }
        }
    }

    fun retryFailedHealthLogItems(onComplete: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val resetCount = healthLogSyncManager.resetFailedItems()
                val result = healthLogSyncManager.syncPendingOutbox()
                refreshOutboxStats()
                val msg = "Reset $resetCount item(s) to pending. ${if (result is HealthLogSyncResult.Success) result.message else ""}"
                setStatusBannerMessage(msg)
                onComplete(msg)
            } catch (e: Exception) {
                val errMsg = "Retry error: ${e.message}"
                setStatusBannerMessage(errMsg)
                onComplete(errMsg)
            }
        }
    }

    fun triggerNightscoutBackfill(onComplete: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val result = nightscoutSyncManager.syncHistory(forceFullImport = true)
                val msg = when (result) {
                    is SyncResult.Success -> result.message
                    is SyncResult.Error -> "Nightscout sync error: ${result.message}"
                }
                setStatusBannerMessage(msg)
                onComplete(msg)
            } catch (e: Exception) {
                val errMsg = "Backfill error: ${e.message}"
                setStatusBannerMessage(errMsg)
                onComplete(errMsg)
            }
        }
    }

    fun triggerSyncNow(onComplete: (String) -> Unit = {}) {
        viewModelScope.launch {
            _settingsState.value = _settingsState.value.copy(isSyncing = true)
            try {
                watchRepo.checkConnectedNodes()
                withContext(Dispatchers.IO) {
                    WidgetUpdater.redraw(getApplication())
                    if (prefs.nightscoutUrl.isNotBlank()) {
                        nightscoutSyncManager.checkAndAutoSync()
                    }
                    if (prefs.healthLogEnabled && prefs.healthLogBaseUrl.isNotBlank()) {
                        healthLogSyncManager.syncPendingOutbox()
                    }
                }
                val msg = "Widgets and background sync refreshed"
                setStatusBannerMessage(msg)
                onComplete(msg)
            } catch (e: Exception) {
                val errMsg = "Sync completed with warnings: ${e.message}"
                setStatusBannerMessage(errMsg)
                onComplete(errMsg)
            } finally {
                _settingsState.value = _settingsState.value.copy(isSyncing = false)
            }
        }
    }

    // --- Persistence Updates ---

    fun setAccentColorIndex(index: Int) {
        prefs.accentColorIndex = index
    }

    fun setShowSyncTimestamps(enabled: Boolean) {
        prefs.showSyncTimestamps = enabled
    }

    fun setCompactCardDensity(enabled: Boolean) {
        prefs.compactCardDensity = enabled
    }

    fun setUseImperial(useImperial: Boolean) {
        prefs.useImperial = useImperial
    }

    fun setTirTimeframeHours(hours: Int) {
        prefs.tirTimeframeHours = AnalyticsWindow.fromHours(hours).hours
    }

    fun setWidgetGlucoseTimelineHours(hours: Int) {
        prefs.widgetGlucoseTimelineHours = hours
    }

    fun setLiveStressTimelineHours(hours: Int) {
        prefs.liveStressTimelineHours = hours
    }

    fun setSkinTempTimelineHours(hours: Int) {
        prefs.skinTempTimelineHours = hours
    }

    fun setGraphMaxGlucose(max: Float) {
        prefs.graphMaxGlucose = max
    }

    fun setGlucoseThresholds(urgentLow: Float, targetLow: Float, targetHigh: Float, veryHigh: Float) {
        prefs.thresholds = GlucoseThresholds(
            urgentLow = urgentLow,
            targetLow = targetLow,
            targetHigh = targetHigh,
            veryHigh = veryHigh
        )
    }

    fun setStepGoal(steps: Int) {
        prefs.stepGoal = steps
        viewModelScope.launch(Dispatchers.IO) {
            WidgetUpdater.redraw(getApplication())
        }
    }

    fun setSleepTargetMinutes(minutes: Int) {
        prefs.sleepTargetMinutes = minutes
    }

    fun setWeightGoalLbs(weightLbs: Float) {
        prefs.weightGoalLbs = weightLbs
    }

    fun setUrgentLowAlertEnabled(enabled: Boolean) {
        prefs.urgentLowAlertEnabled = enabled
    }

    fun setUrgentLowThresholdMgDl(mgDl: Int) {
        prefs.urgentLowThresholdMgDl = mgDl
    }

    fun setHighAlertEnabled(enabled: Boolean) {
        prefs.highAlertEnabled = enabled
    }

    fun setHighThresholdMgDl(mgDl: Int) {
        prefs.highThresholdMgDl = mgDl
    }

    fun setAlertSnoozeDurationMinutes(minutes: Int) {
        prefs.alertSnoozeDurationMinutes = minutes
    }

    fun setAbnormalHrAlertEnabled(enabled: Boolean) {
        prefs.abnormalHrAlertEnabled = enabled
    }

    fun setHrThresholds(highBpm: Int, lowBpm: Int) {
        prefs.hrHighThresholdBpm = highBpm
        prefs.hrLowThresholdBpm = lowBpm
    }

    fun setDailyStreakReminderEnabled(enabled: Boolean) {
        prefs.dailyStreakReminderEnabled = enabled
    }

    fun setWeightReminderEnabled(enabled: Boolean) {
        prefs.weightReminderEnabled = enabled
        WeightReminderScheduler.scheduleOrCancel(getApplication())
    }

    fun setWeightReminderThresholdDays(days: Int) {
        prefs.weightReminderThresholdDays = days
    }

    fun setWeightReminderTime(hour: Int, minute: Int) {
        prefs.weightReminderHour = hour
        prefs.weightReminderMinute = minute
        WeightReminderScheduler.scheduleOrCancel(getApplication())
    }

    fun setQuietHours(startMinutes: Int, endMinutes: Int) {
        prefs.quietHoursStartMinutes = startMinutes
        prefs.quietHoursEndMinutes = endMinutes
    }

    fun setSyncIntervalMinutes(minutes: Int) {
        prefs.syncIntervalMinutes = minutes
    }

    fun setWristOnAutoSyncEnabled(enabled: Boolean) {
        prefs.wristOnAutoSyncEnabled = enabled
    }

    fun recalibrateSkinTempBaseline() {
        prefs.skinTempBaselineRecalibratedAtMs = System.currentTimeMillis()
    }

    fun saveNightscoutConfig(url: String, token: String) {
        prefs.nightscoutUrl = cleanNightscoutUrl(url)
        prefs.nightscoutToken = token.trim()
        _settingsState.value = loadState()
    }

    fun saveHealthLogConfig(enabled: Boolean, baseUrl: String, token: String) {
        prefs.healthLogEnabled = enabled
        prefs.healthLogBaseUrl = cleanHealthLogUrl(baseUrl)
        prefs.healthLogApiToken = token.trim()
        _settingsState.value = loadState()
    }

    fun setHealthLogDailySyncEnabled(enabled: Boolean) {
        prefs.healthLogDailySyncEnabled = enabled
        HealthLogSyncWorker.scheduleDailySync(
            getApplication(),
            enabled,
            prefs.healthLogDailySyncHour,
            prefs.healthLogDailySyncMinute
        )
        _settingsState.value = loadState()
    }

    fun setHealthLogDailySyncTime(hour: Int, minute: Int) {
        prefs.healthLogDailySyncHour = hour
        prefs.healthLogDailySyncMinute = minute
        HealthLogSyncWorker.scheduleDailySync(
            getApplication(),
            prefs.healthLogDailySyncEnabled,
            hour,
            minute
        )
        _settingsState.value = loadState()
    }

    fun setForegroundServiceEnabled(enabled: Boolean) {
        VitalsForegroundService.setEnabled(getApplication(), enabled)
        _settingsState.value = loadState()
    }
}
