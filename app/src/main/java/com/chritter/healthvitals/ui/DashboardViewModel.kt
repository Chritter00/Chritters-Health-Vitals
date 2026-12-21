package com.chritter.healthvitals.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chritter.healthvitals.chart.DeviceStatusInterval
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.HealthDataRepository
import com.chritter.healthvitals.data.SettingsUpdateNotifier
import com.chritter.healthvitals.data.UserProfileRepository
import com.chritter.healthvitals.data.WatchConnectionStatus
import com.chritter.healthvitals.data.WatchVitalsRepository
import com.chritter.healthvitals.data.getReadinessLabel
import com.chritter.healthvitals.model.DailyEnergyScore
import com.chritter.healthvitals.model.TimestampedStressPoint
import com.chritter.healthvitals.model.TimestampedTempPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val liveStressTimelineHours: Int = 6,
    val skinTempTimelineHours: Int = 6,
    val accentColorIndex: Int = 0,
    val showSyncTimestamps: Boolean = false,
    val compactCardDensity: Boolean = false
)

data class DashboardUiState(
    val isWatchConnected: Boolean = false,
    val isWatchNodeReachable: Boolean = false,
    val watchConnectionStatus: WatchConnectionStatus = WatchConnectionStatus.DISCONNECTED,
    val watchLastPacketReceivedMs: Long = 0L,
    val isWatchOnWrist: Boolean = false,
    val isCharging: Boolean = false,
    val liveHeartRate: Int? = null,
    val watchLastUpdated: Long = 0L,
    val hrvRmssdMs: Int = 0,
    val stressLevel: String = "Low",
    val isStressCalibrating: Boolean = true,
    val stressHistory: List<Int> = emptyList(),
    val timestampedStressHistory: List<TimestampedStressPoint> = emptyList(),
    val skinTempF: Float = 0f,
    val skinTempBaselineF: Float = 0f,
    val skinTempBaselineDeltaF: Float = 0f,
    val skinTempStatus: String = "Initializing sensor...",
    val skinTempHistory: List<Float> = emptyList(),
    val skinTempLastUpdatedMs: Long = 0L,
    val timestampedSkinTempHistory: List<TimestampedTempPoint> = emptyList(),
    val lastWristOnTimeMs: Long = 0L,
    val statusIntervals: List<DeviceStatusInterval> = emptyList(),
    val liveStressTimelineHours: Int = 6,
    val skinTempTimelineHours: Int = 6,
    val accentColorIndex: Int = 0,
    val showSyncTimestamps: Boolean = false,
    val compactCardDensity: Boolean = false,
    val userAgeYears: Int? = null
)

data class EnergyScoreUiState(
    val latestScore: Int? = null,
    val readinessLabel: String = "",
    val history7Days: List<DailyEnergyScore> = emptyList()
)

class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    private val watchRepo = WatchVitalsRepository.getInstance(application)
    private val healthRepo = HealthDataRepository(application)
    private val userProfileRepo = UserProfileRepository.getInstance(application)
    private val prefs = AppPrefs(application)

    private fun loadSettingsState() = SettingsUiState(
        liveStressTimelineHours = prefs.liveStressTimelineHours,
        skinTempTimelineHours = prefs.skinTempTimelineHours,
        accentColorIndex = prefs.accentColorIndex,
        showSyncTimestamps = prefs.showSyncTimestamps,
        compactCardDensity = prefs.compactCardDensity
    )

    private val _settingsState = MutableStateFlow(loadSettingsState())
    private val _connectionTickMs = MutableStateFlow(System.currentTimeMillis())

    init {
        checkFallbackHr()
        watchRepo.checkConnectedNodes()
        viewModelScope.launch {
            SettingsUpdateNotifier.settingsChanged.collect {
                _settingsState.value = loadSettingsState()
            }
        }
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(10_000L)
                watchRepo.checkConnectedNodes()
                _connectionTickMs.value = System.currentTimeMillis()
            }
        }
    }

    private fun checkFallbackHr() {
        if (watchRepo.liveHr.value == null) {
            viewModelScope.launch {
                try {
                    val snapshot = healthRepo.fetchSnapshot()
                    val hcHeart = snapshot.heart
                    if (watchRepo.liveHr.value == null && hcHeart != null && hcHeart.latestBpm > 0) {
                        watchRepo.updateVitals(
                            bpm = hcHeart.latestBpm,
                            isOnWrist = false,
                            timestamp = hcHeart.latestTimeMs,
                            markPacketReceived = false
                        )
                    }
                } catch (_: Throwable) {
                    // Ignore fallback fetch error
                }
            }
        }
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        watchRepo.state,
        _settingsState,
        userProfileRepo.userProfileFlow,
        _connectionTickMs
    ) { watchState, settings, userProfile, nowMs ->
        val isConnected = watchState.isEffectivelyConnected(nowMs)
        val connectionStatus = watchState.connectionStatus(nowMs)
        DashboardUiState(
            isWatchConnected = isConnected,
            isWatchNodeReachable = watchState.isNodeReachable,
            watchConnectionStatus = connectionStatus,
            watchLastPacketReceivedMs = watchState.lastPacketReceivedMs,
            isWatchOnWrist = watchState.isOnWrist,
            isCharging = watchState.isCharging,
            liveHeartRate = watchState.liveHr,
            watchLastUpdated = watchState.lastUpdated,
            hrvRmssdMs = watchState.hrvRmssdMs,
            stressLevel = watchState.stressLevel,
            isStressCalibrating = isConnected && watchState.isOnWrist && !watchState.isCharging && watchState.isStressCalibrating,
            stressHistory = watchState.stressHistory,
            timestampedStressHistory = watchState.timestampedStressHistory,
            skinTempF = watchState.skinTempF,
            skinTempBaselineF = watchState.skinTempBaselineF,
            skinTempBaselineDeltaF = watchState.skinTempBaselineDeltaF,
            skinTempStatus = watchState.skinTempStatus,
            skinTempHistory = watchState.skinTempHistory,
            skinTempLastUpdatedMs = watchState.skinTempLastUpdatedMs,
            timestampedSkinTempHistory = watchState.timestampedSkinTempHistory,
            lastWristOnTimeMs = watchState.lastWristOnTimeMs,
            statusIntervals = watchState.statusIntervals,
            liveStressTimelineHours = settings.liveStressTimelineHours,
            skinTempTimelineHours = settings.skinTempTimelineHours,
            accentColorIndex = settings.accentColorIndex,
            showSyncTimestamps = settings.showSyncTimestamps,
            compactCardDensity = settings.compactCardDensity,
            userAgeYears = userProfile.calculateAgeYears()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = watchRepo.state.value.let { watchState ->
            val isConnected = watchState.isEffectivelyConnected()
            val connectionStatus = watchState.connectionStatus()
            DashboardUiState(
                isWatchConnected = isConnected,
                isWatchNodeReachable = watchState.isNodeReachable,
                watchConnectionStatus = connectionStatus,
                watchLastPacketReceivedMs = watchState.lastPacketReceivedMs,
                isWatchOnWrist = watchState.isOnWrist,
                isCharging = watchState.isCharging,
                liveHeartRate = watchState.liveHr,
                watchLastUpdated = watchState.lastUpdated,
                hrvRmssdMs = watchState.hrvRmssdMs,
                stressLevel = watchState.stressLevel,
                isStressCalibrating = isConnected && watchState.isOnWrist && !watchState.isCharging && watchState.isStressCalibrating,
                stressHistory = watchState.stressHistory,
                timestampedStressHistory = watchState.timestampedStressHistory,
                skinTempF = watchState.skinTempF,
                skinTempBaselineF = watchState.skinTempBaselineF,
                skinTempBaselineDeltaF = watchState.skinTempBaselineDeltaF,
                skinTempStatus = watchState.skinTempStatus,
                skinTempHistory = watchState.skinTempHistory,
                skinTempLastUpdatedMs = watchState.skinTempLastUpdatedMs,
                timestampedSkinTempHistory = watchState.timestampedSkinTempHistory,
                lastWristOnTimeMs = watchState.lastWristOnTimeMs,
                statusIntervals = watchState.statusIntervals,
                liveStressTimelineHours = prefs.liveStressTimelineHours,
                skinTempTimelineHours = prefs.skinTempTimelineHours,
                accentColorIndex = prefs.accentColorIndex,
                showSyncTimestamps = prefs.showSyncTimestamps,
                compactCardDensity = prefs.compactCardDensity
            )
        }
    )

    private val _energyScoreState = MutableStateFlow(EnergyScoreUiState())
    val energyScoreState: StateFlow<EnergyScoreUiState> = _energyScoreState.asStateFlow()

    fun requestSkinTempMeasurement() {
        watchRepo.requestSkinTempMeasurement()
    }

    fun fetchEnergyScore() {
        viewModelScope.launch {
            try {
                val result = healthRepo.samsung.getEnergyScoreData()
                val score = result.latestScore
                val label = if (score != null) getReadinessLabel(score) else ""
                _energyScoreState.value = EnergyScoreUiState(
                    latestScore = score,
                    readinessLabel = label,
                    history7Days = result.history7Days
                )
            } catch (t: Throwable) {
                // Ignore energy score fetch errors
            }
        }
    }

    fun requestEnergyScoreAccess(activity: ComponentActivity) {
        viewModelScope.launch {
            try {
                val granted = healthRepo.samsung.requestEnergyScorePermission(activity)
                if (granted) {
                    fetchEnergyScore()
                }
            } catch (t: Throwable) {
                // Ignore permission request errors
            }
        }
    }
}
