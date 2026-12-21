package com.chritter.healthvitals.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.HealthDataRepository
import com.chritter.healthvitals.data.SettingsUpdateNotifier
import com.chritter.healthvitals.data.WatchVitalsRepository
import com.chritter.healthvitals.data.WatchVitalsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class VitalsViewModel(application: Application) : AndroidViewModel(application) {

    private val watchRepo = WatchVitalsRepository.getInstance(application)
    private val healthRepo = HealthDataRepository(application)
    private val prefs = AppPrefs(application)

    private val _liveStressTimelineHours = MutableStateFlow(prefs.liveStressTimelineHours)
    val liveStressTimelineHours: StateFlow<Int> = _liveStressTimelineHours.asStateFlow()

    private val _skinTempTimelineHours = MutableStateFlow(prefs.skinTempTimelineHours)
    val skinTempTimelineHours: StateFlow<Int> = _skinTempTimelineHours.asStateFlow()

    init {
        checkFallbackHr()
        viewModelScope.launch {
            SettingsUpdateNotifier.settingsChanged.collect {
                _liveStressTimelineHours.value = prefs.liveStressTimelineHours
                _skinTempTimelineHours.value = prefs.skinTempTimelineHours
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
                            timestamp = hcHeart.latestTimeMs
                        )
                    }
                } catch (t: Throwable) {
                    // Ignore fallback fetch error
                }
            }
        }
    }

    val watchVitalsState: StateFlow<WatchVitalsState> = watchRepo.state
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = watchRepo.state.value
        )

    val liveHr: StateFlow<Int?> = watchRepo.liveHr
    val isOnWrist: StateFlow<Boolean> = watchRepo.isOnWrist
    val lastUpdated: StateFlow<Long> = watchRepo.lastUpdated
}
