package com.chritter.healthvitals.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.chritter.healthvitals.chart.DeviceStatusInterval
import com.chritter.healthvitals.chart.VitalsGapReason
import com.chritter.healthvitals.model.BaselineStats
import com.chritter.healthvitals.model.StressMapper
import com.chritter.healthvitals.model.TimestampedStressPoint
import com.chritter.healthvitals.model.TimestampedTempPoint
import com.google.android.gms.wearable.Wearable
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class IncomingVitalsPacket(
    val bpm: Int?,
    val isOnWrist: Boolean,
    val isCharging: Boolean = false,
    val timestamp: Long,
    val hrvRmssdMs: Int? = null,
    val stressLevel: String? = null,
    val isStressCalibrating: Boolean? = null,
    val stressHistory: List<Int>? = null,
    val skinTempF: Float? = null,
    val skinTempBaselineF: Float? = null,
    val skinTempBaselineDeltaF: Float? = null,
    val skinTempStatus: String? = null,
    val skinTempHistory: List<Float>? = null
)

enum class WatchConnectionStatus {
    CONNECTED_LIVE,
    CONNECTED_DELAYED,
    DISCONNECTED
}

data class WatchVitalsState(
    val liveHr: Int? = null,
    val isOnWrist: Boolean = false,
    val isCharging: Boolean = false,
    val lastUpdated: Long = 0L,
    val watchName: String = "Galaxy Watch6 Classic",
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
    val isNodeReachable: Boolean = false,
    val lastPacketReceivedMs: Long = 0L
) {
    /**
     * Timestamp used to determine live transport freshness.
     * Strictly tracks when a real watch packet/batch was received on the phone
     * so historical/backfilled timestamps or Health Connect fallbacks (markPacketReceived = false)
     * cannot spoof live watch connectivity.
     */
    val lastSeenMs: Long
        get() = lastPacketReceivedMs

    fun isStreamLive(nowMs: Long = System.currentTimeMillis()): Boolean =
        lastPacketReceivedMs > 0L && (nowMs - lastPacketReceivedMs) <= WatchVitalsRepository.CONNECTION_LIVE_TIMEOUT_MS

    fun isStreamFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
        lastPacketReceivedMs > 0L && (nowMs - lastPacketReceivedMs) <= WatchVitalsRepository.CONNECTION_STALE_TIMEOUT_MS

    fun isEffectivelyConnected(nowMs: Long = System.currentTimeMillis()): Boolean =
        isNodeReachable && isStreamFresh(nowMs)

    fun connectionStatus(nowMs: Long = System.currentTimeMillis()): WatchConnectionStatus = when {
        isNodeReachable && isStreamLive(nowMs) -> WatchConnectionStatus.CONNECTED_LIVE
        isNodeReachable -> WatchConnectionStatus.CONNECTED_DELAYED
        else -> WatchConnectionStatus.DISCONNECTED
    }
}

class WatchVitalsRepository private constructor(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val db = GdhGlucoseDatabase.getInstance(context)
    private val statusDao = db.deviceStatusIntervalDao()
    private val stressDao = db.stressReadingDao()
    private val heartRateDao = db.heartRateReadingDao()
    private val skinTempDao = db.skinTempReadingDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val stressRecomputeMutex = Mutex()
    private val baselineMutex = Mutex()
    private val historyStateMutex = Mutex()
    @Volatile
    private var cachedBaselineStats: BaselineStats? = null
    @Volatile
    private var lastBaselineRefreshMs: Long = 0L
    @Volatile
    private var lastPruneTimeMs: Long = 0L
    @Volatile
    private var lastStressPrefsPersistMs: Long = 0L
    @Volatile
    private var lastTempPrefsPersistMs: Long = 0L
    private val pendingPersistenceJobs = Collections.newSetFromMap(ConcurrentHashMap<Job, Boolean>())

    private fun trackPersistenceJob(job: Job) {
        pendingPersistenceJobs.add(job)
        job.invokeOnCompletion { pendingPersistenceJobs.remove(job) }
    }

    suspend fun awaitPendingPersistence(timeoutMs: Long = 5000L) {
        val jobs = pendingPersistenceJobs.toList()
        if (jobs.isNotEmpty()) {
            withTimeoutOrNull(timeoutMs) {
                jobs.joinAll()
            }
        }
    }

    private fun loadSavedWatchName(): String =
        prefs.getString(KEY_LAST_WATCH_NAME, "Galaxy Watch6 Classic") ?: "Galaxy Watch6 Classic"

    private fun loadSavedHr(): Int? {
        val saved = prefs.getInt(KEY_LAST_VALID_HR, -1)
        return if (saved > 0) saved else null
    }

    private fun loadSavedTimestamp(): Long = prefs.getLong(KEY_LAST_UPDATED_TIME, 0L)

    private fun loadSavedHrvRmssd(): Int = prefs.getInt(KEY_LAST_HRV_RMSSD, 0)

    private fun loadSavedStressLevel(): String = prefs.getString(KEY_LAST_STRESS_LEVEL, "Low") ?: "Low"

    private fun loadSavedIsStressCalibrating(): Boolean = prefs.getBoolean(KEY_LAST_IS_STRESS_CALIBRATING, true)

    private fun loadSavedStressHistory(): List<Int> {
        val raw = prefs.getString(KEY_LAST_STRESS_HISTORY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.toIntOrNull() }
    }

    private fun loadSavedTimestampedStressHistory(): List<TimestampedStressPoint> {
        val raw = prefs.getString(KEY_LAST_TIMESTAMPED_STRESS_HISTORY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<TimestampedStressPoint>>() {}.type
            val list: List<TimestampedStressPoint> = gson.fromJson(raw, type) ?: emptyList()
            val cutoff = System.currentTimeMillis() - 24 * 3600 * 1000L
            val filtered = list.filter { it.timestampMs >= cutoff }
            val trimmed = downsampleStressPointsForHistory(filtered, MAX_STRESS_HISTORY_POINTS)
            if (trimmed.size < list.size) {
                prefs.edit()
                    .putString(KEY_LAST_TIMESTAMPED_STRESS_HISTORY, gson.toJson(trimmed))
                    .apply()
            }
            trimmed
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun loadSavedSkinTempLastUpdatedMs(): Long = prefs.getLong(KEY_LAST_SKIN_TEMP_UPDATED_TIME, 0L)

    private fun loadSavedSkinTempF(): Float {
        if (loadSavedSkinTempLastUpdatedMs() <= 0L) return 0f
        return prefs.getFloat(KEY_LAST_SKIN_TEMP, 0f)
    }

    private fun loadSavedSkinTempBaselineF(): Float {
        if (loadSavedSkinTempLastUpdatedMs() <= 0L) return 0f
        return prefs.getFloat(KEY_LAST_SKIN_TEMP_BASELINE, 0f)
    }

    private fun loadSavedSkinTempBaselineDeltaF(): Float {
        if (loadSavedSkinTempLastUpdatedMs() <= 0L) return 0f
        return prefs.getFloat(KEY_LAST_SKIN_TEMP_DELTA, 0f)
    }

    private fun loadSavedSkinTempStatus(): String = prefs.getString(KEY_LAST_SKIN_TEMP_STATUS, "Initializing sensor...") ?: "Initializing sensor..."

    private fun loadSavedSkinTempHistory(): List<Float> {
        if (loadSavedSkinTempLastUpdatedMs() <= 0L) return emptyList()
        val raw = prefs.getString(KEY_LAST_SKIN_TEMP_HISTORY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.toFloatOrNull() }
    }

    private fun loadSavedLastWristOnTime(): Long = prefs.getLong(KEY_LAST_WRIST_ON_TIME, 0L)

    private fun loadSavedIsCharging(): Boolean = prefs.getBoolean(KEY_LAST_IS_CHARGING, false)

    private fun loadSavedTimestampedSkinTempHistory(): List<TimestampedTempPoint> {
        val raw = prefs.getString(KEY_LAST_TIMESTAMPED_SKIN_TEMP_HISTORY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<TimestampedTempPoint>>() {}.type
            val list: List<TimestampedTempPoint> = gson.fromJson(raw, type) ?: emptyList()
            val cutoff = System.currentTimeMillis() - 24 * 3600 * 1000L
            val filtered = list.filter { it.timestampMs >= cutoff && it.tempF > 0f }
            val trimmed = downsampleSkinTempPointsForHistory(filtered, MAX_SKIN_TEMP_HISTORY_POINTS)
            if (trimmed.size < list.size) {
                prefs.edit()
                    .putString(KEY_LAST_TIMESTAMPED_SKIN_TEMP_HISTORY, gson.toJson(trimmed))
                    .apply()
            }
            trimmed
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private val _statusIntervals = MutableStateFlow<List<DeviceStatusInterval>>(emptyList())
    val statusIntervals: StateFlow<List<DeviceStatusInterval>> = _statusIntervals.asStateFlow()

    private val _liveHr = MutableStateFlow<Int?>(loadSavedHr())
    val liveHr: StateFlow<Int?> = _liveHr.asStateFlow()

    @Volatile
    private var lastEmittedHrTimeMs: Long = 0L
    @Volatile
    private var lastEmittedHrBpm: Int? = null

    private val _isOnWrist = MutableStateFlow(false)
    val isOnWrist: StateFlow<Boolean> = _isOnWrist.asStateFlow()

    private val _isCharging = MutableStateFlow(loadSavedIsCharging())
    val isCharging: StateFlow<Boolean> = _isCharging.asStateFlow()

    private val _lastUpdated = MutableStateFlow(loadSavedTimestamp())
    val lastUpdated: StateFlow<Long> = _lastUpdated.asStateFlow()

    private val _hrvRmssdMs = MutableStateFlow(loadSavedHrvRmssd())
    val hrvRmssdMs: StateFlow<Int> = _hrvRmssdMs.asStateFlow()

    private val _stressLevel = MutableStateFlow(loadSavedStressLevel())
    val stressLevel: StateFlow<String> = _stressLevel.asStateFlow()

    private val _isStressCalibrating = MutableStateFlow(
        _isOnWrist.value && !_isCharging.value && loadSavedIsStressCalibrating()
    )
    val isStressCalibrating: StateFlow<Boolean> = _isStressCalibrating.asStateFlow()

    private val _stressHistory = MutableStateFlow(loadSavedStressHistory())
    val stressHistory: StateFlow<List<Int>> = _stressHistory.asStateFlow()

    private val _timestampedStressHistory = MutableStateFlow(loadSavedTimestampedStressHistory())
    val timestampedStressHistory: StateFlow<List<TimestampedStressPoint>> = _timestampedStressHistory.asStateFlow()

    private val _skinTempF = MutableStateFlow(loadSavedSkinTempF())
    val skinTempF: StateFlow<Float> = _skinTempF.asStateFlow()

    private val _skinTempBaselineF = MutableStateFlow(loadSavedSkinTempBaselineF())
    val skinTempBaselineF: StateFlow<Float> = _skinTempBaselineF.asStateFlow()

    private val _skinTempBaselineDeltaF = MutableStateFlow(loadSavedSkinTempBaselineDeltaF())
    val skinTempBaselineDeltaF: StateFlow<Float> = _skinTempBaselineDeltaF.asStateFlow()

    private val _skinTempStatus = MutableStateFlow(loadSavedSkinTempStatus())
    val skinTempStatus: StateFlow<String> = _skinTempStatus.asStateFlow()

    private val _skinTempHistory = MutableStateFlow(loadSavedSkinTempHistory())
    val skinTempHistory: StateFlow<List<Float>> = _skinTempHistory.asStateFlow()

    private val _skinTempLastUpdatedMs = MutableStateFlow(loadSavedSkinTempLastUpdatedMs())
    val skinTempLastUpdatedMs: StateFlow<Long> = _skinTempLastUpdatedMs.asStateFlow()

    private val _timestampedSkinTempHistory = MutableStateFlow(loadSavedTimestampedSkinTempHistory())
    val timestampedSkinTempHistory: StateFlow<List<TimestampedTempPoint>> = _timestampedSkinTempHistory.asStateFlow()

    private val _lastWristOnTimeMs = MutableStateFlow(loadSavedLastWristOnTime())
    val lastWristOnTimeMs: StateFlow<Long> = _lastWristOnTimeMs.asStateFlow()

    private val _watchName = MutableStateFlow(loadSavedWatchName())
    val watchName: StateFlow<String> = _watchName.asStateFlow()

    private val _isNodeReachable = MutableStateFlow(false)
    val isNodeReachable: StateFlow<Boolean> = _isNodeReachable.asStateFlow()

    private val _lastPacketReceivedMs = MutableStateFlow(0L)
    val lastPacketReceivedMs: StateFlow<Long> = _lastPacketReceivedMs.asStateFlow()

    private val isCheckingNodes = AtomicBoolean(false)
    private val consecutiveNodeCheckFailures = AtomicInteger(0)

    private val _state = MutableStateFlow(
        WatchVitalsState(
            liveHr = _liveHr.value,
            isOnWrist = _isOnWrist.value,
            isCharging = _isCharging.value,
            lastUpdated = _lastUpdated.value,
            watchName = _watchName.value,
            hrvRmssdMs = _hrvRmssdMs.value,
            stressLevel = _stressLevel.value,
            isStressCalibrating = _isStressCalibrating.value,
            stressHistory = _stressHistory.value,
            timestampedStressHistory = _timestampedStressHistory.value,
            skinTempF = _skinTempF.value,
            skinTempBaselineF = _skinTempBaselineF.value,
            skinTempBaselineDeltaF = _skinTempBaselineDeltaF.value,
            skinTempStatus = _skinTempStatus.value,
            skinTempHistory = _skinTempHistory.value,
            skinTempLastUpdatedMs = _skinTempLastUpdatedMs.value,
            timestampedSkinTempHistory = _timestampedSkinTempHistory.value,
            lastWristOnTimeMs = _lastWristOnTimeMs.value,
            statusIntervals = _statusIntervals.value,
            isNodeReachable = _isNodeReachable.value,
            lastPacketReceivedMs = _lastPacketReceivedMs.value
        )
    )
    val state: StateFlow<WatchVitalsState> = _state.asStateFlow()

    init {
        checkConnectedNodes()
        loadSavedStatusIntervals()
        loadSavedStressReadings()
        migrateAndLoadSkinTempReadings()
    }

    suspend fun loadHeartRateHistorySince(cutoffMs: Long): List<HeartRateReadingEntity> =
        withContext(Dispatchers.IO) { heartRateDao.loadReadingsSince(cutoffMs) }

    suspend fun loadSkinTempHistorySince(cutoffMs: Long): List<SkinTempReadingEntity> =
        withContext(Dispatchers.IO) { skinTempDao.loadReadingsSince(cutoffMs) }

    suspend fun loadStressHistorySince(cutoffMs: Long): List<StressReadingEntity> =
        withContext(Dispatchers.IO) { stressDao.loadReadingsSince(cutoffMs) }

    private suspend fun getOrRefreshBaselineStats(force: Boolean = false): BaselineStats {
        val now = System.currentTimeMillis()
        val cached = cachedBaselineStats
        if (!force && cached != null && (now - lastBaselineRefreshMs) < BASELINE_REFRESH_INTERVAL_MS) {
            return cached
        }
        return baselineMutex.withLock {
            val recheckNow = System.currentTimeMillis()
            val recheckCached = cachedBaselineStats
            if (!force && recheckCached != null && (recheckNow - lastBaselineRefreshMs) < BASELINE_REFRESH_INTERVAL_MS) {
                return@withLock recheckCached
            }
            val cutoff14d = recheckNow - BASELINE_WINDOW_DAYS * 24 * 3600 * 1000L
            val hrAgg = stressDao.getHrBaselineAggregate(cutoff14d)
            val meanHr = if (hrAgg.count > 0 && hrAgg.mean != null) {
                hrAgg.mean
            } else {
                BaselineStats.DEFAULT_MEAN_HR
            }
            val stdHr = if (hrAgg.count > 1 && hrAgg.mean != null) {
                val avgSqDev = stressDao.getHrSquaredDeviationAvg(cutoff14d, meanHr) ?: 0.0
                val sampleVar = maxOf(0.0, avgSqDev * hrAgg.count / (hrAgg.count - 1))
                maxOf(sqrt(sampleVar), BaselineStats.MIN_STD_HR_FLOOR)
            } else {
                BaselineStats.DEFAULT_STD_HR
            }

            val hrvAgg = stressDao.getHrvBaselineAggregate(cutoff14d)
            val (meanLnRmssd, stdLnRmssd) = if (hrvAgg.distinctDays >= 3 && hrvAgg.count > 0 && hrvAgg.meanLnRmssd != null) {
                val mLn = hrvAgg.meanLnRmssd
                val sLn = if (hrvAgg.count > 1) {
                    val avgSqDev = stressDao.getHrvSquaredDeviationAvg(cutoff14d, mLn) ?: 0.0
                    val sampleVar = maxOf(0.0, avgSqDev * hrvAgg.count / (hrvAgg.count - 1))
                    maxOf(sqrt(sampleVar), BaselineStats.MIN_STD_LN_RMSSD_FLOOR)
                } else {
                    BaselineStats.MIN_STD_LN_RMSSD_FLOOR
                }
                mLn to sLn
            } else {
                BaselineStats.DEFAULT_MEAN_LN_RMSSD to BaselineStats.DEFAULT_STD_LN_RMSSD
            }

            val stats = BaselineStats(
                meanLnRmssd = meanLnRmssd,
                stdLnRmssd = stdLnRmssd,
                meanHr = meanHr,
                stdHr = stdHr
            )
            cachedBaselineStats = stats
            lastBaselineRefreshMs = recheckNow
            Log.d(
                TAG,
                "Refreshed 14d phone baseline stats via SQL aggregate (hrN=${hrAgg.count}, hrvN=${hrvAgg.count}, hrvDays=${hrvAgg.distinctDays})"
            )
            stats
        }
    }

    private suspend fun maybePruneOldVitals(nowMs: Long = System.currentTimeMillis(), force: Boolean = false) {
        if (!force && lastPruneTimeMs != 0L && (nowMs - lastPruneTimeMs) < DB_PRUNE_INTERVAL_MS) {
            return
        }
        lastPruneTimeMs = nowMs
        try {
            val cutoff90d = nowMs - VITAL_RETENTION_DAYS * 24 * 3600 * 1000L
            stressDao.pruneOldReadings(cutoff90d)
            val prunedHr = heartRateDao.pruneOldReadings(cutoff90d)
            val prunedTemp = skinTempDao.pruneOldReadings(cutoff90d)
            if (prunedHr > 0 || prunedTemp > 0) {
                Log.d(TAG, "Pruned vitals >${VITAL_RETENTION_DAYS}d: hr=$prunedHr, temp=$prunedTemp")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error pruning old vitals from Room", e)
        }
    }

    private fun migrateAndLoadSkinTempReadings() {
        val job = scope.launch(Dispatchers.IO) {
            try {
                if (!prefs.getBoolean(KEY_SKIN_TEMP_PREFS_MIGRATED, false)) {
                    val legacyPoints = loadSavedTimestampedSkinTempHistory()
                    if (legacyPoints.isNotEmpty()) {
                        val baseline = _skinTempBaselineF.value
                        val entities = legacyPoints.map { pt ->
                            val delta = if (baseline > 0f) ((pt.tempF - baseline) * 10f).roundToInt() / 10f else 0f
                            SkinTempReadingEntity(
                                timestampMs = pt.timestampMs,
                                tempF = pt.tempF,
                                baselineF = baseline,
                                deltaF = delta,
                                status = "",
                                isOnWrist = pt.isOnWrist,
                                isCharging = pt.isCharging
                            )
                        }
                        skinTempDao.insertOrUpdateAll(entities)
                        Log.d(TAG, "Migrated ${entities.size} legacy skin temp points from SharedPreferences to Room")
                    }
                    prefs.edit().putBoolean(KEY_SKIN_TEMP_PREFS_MIGRATED, true).apply()
                }
                val totalRows = skinTempDao.getRowCount()
                val latestEntity = skinTempDao.getLatestReading()
                val cutoff24h = System.currentTimeMillis() - 24 * 3600 * 1000L
                val entities = skinTempDao.loadReadingsSince(cutoff24h)
                val validEntities = entities.filter { it.tempF > 0f }
                val points = if (validEntities.isNotEmpty()) {
                    downsampleSkinTempPointsForHistory(
                        validEntities.map { entity ->
                            TimestampedTempPoint(
                                timestampMs = entity.timestampMs,
                                tempF = entity.tempF,
                                isOnWrist = entity.isOnWrist,
                                isCharging = entity.isCharging
                            )
                        },
                        MAX_SKIN_TEMP_HISTORY_POINTS
                    )
                } else {
                    emptyList()
                }
                Log.d(
                    TAG,
                    "skin_temp_readings Room startup: totalRows=$totalRows, latestTimestampMs=${latestEntity?.timestampMs}, last24hRows=${entities.size}, hydratedPoints=${points.size}"
                )

                val editor = prefs.edit()
                var prefsChanged = false

                if (latestEntity != null && latestEntity.tempF > 0f &&
                    (_skinTempLastUpdatedMs.value <= 0L || _skinTempF.value <= 0f || latestEntity.timestampMs > _skinTempLastUpdatedMs.value)
                ) {
                    val hydratedBaseline = if (latestEntity.baselineF > 0f) latestEntity.baselineF else _skinTempBaselineF.value
                    val hydratedDelta = if (latestEntity.deltaF != 0f || hydratedBaseline <= 0f) {
                        latestEntity.deltaF
                    } else {
                        ((latestEntity.tempF - hydratedBaseline) * 10f).roundToInt() / 10f
                    }
                    val hydratedStatus = latestEntity.status.ifBlank { _skinTempStatus.value }
                    val hydratedSparkline = if (_skinTempHistory.value.isEmpty() && points.isNotEmpty()) {
                        points.takeLast(30).map { it.tempF }
                    } else {
                        _skinTempHistory.value
                    }
                    editor.putLong(KEY_LAST_SKIN_TEMP_UPDATED_TIME, latestEntity.timestampMs)
                        .putFloat(KEY_LAST_SKIN_TEMP, latestEntity.tempF)
                        .putFloat(KEY_LAST_SKIN_TEMP_BASELINE, hydratedBaseline)
                        .putFloat(KEY_LAST_SKIN_TEMP_DELTA, hydratedDelta)
                        .putString(KEY_LAST_SKIN_TEMP_STATUS, hydratedStatus)
                    if (hydratedSparkline.isNotEmpty()) {
                        editor.putString(KEY_LAST_SKIN_TEMP_HISTORY, hydratedSparkline.joinToString(","))
                    }
                    prefsChanged = true

                    _skinTempLastUpdatedMs.value = latestEntity.timestampMs
                    _skinTempF.value = latestEntity.tempF
                    _skinTempBaselineF.value = hydratedBaseline
                    _skinTempBaselineDeltaF.value = hydratedDelta
                    _skinTempStatus.value = hydratedStatus
                    _skinTempHistory.value = hydratedSparkline
                }

                if (points.isNotEmpty()) {
                    editor.putString(KEY_LAST_TIMESTAMPED_SKIN_TEMP_HISTORY, gson.toJson(points))
                    prefsChanged = true
                    historyStateMutex.withLock {
                        _timestampedSkinTempHistory.value = points
                        _state.update { current ->
                            current.copy(
                                skinTempF = _skinTempF.value,
                                skinTempBaselineF = _skinTempBaselineF.value,
                                skinTempBaselineDeltaF = _skinTempBaselineDeltaF.value,
                                skinTempStatus = _skinTempStatus.value,
                                skinTempHistory = _skinTempHistory.value,
                                skinTempLastUpdatedMs = _skinTempLastUpdatedMs.value,
                                timestampedSkinTempHistory = points
                            )
                        }
                    }
                    Log.d(TAG, "Hydrated ${points.size} skin temp readings from Room on init")
                } else if (prefsChanged) {
                    _state.update { current ->
                        current.copy(
                            skinTempF = _skinTempF.value,
                            skinTempBaselineF = _skinTempBaselineF.value,
                            skinTempBaselineDeltaF = _skinTempBaselineDeltaF.value,
                            skinTempStatus = _skinTempStatus.value,
                            skinTempHistory = _skinTempHistory.value,
                            skinTempLastUpdatedMs = _skinTempLastUpdatedMs.value
                        )
                    }
                }
                if (prefsChanged) {
                    editor.apply()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error migrating/loading skin temp readings from Room", e)
            }
        }
        trackPersistenceJob(job)
    }

    private fun loadSavedStressReadings() {
        val job = scope.launch(Dispatchers.IO) {
            try {
                stressRecomputeMutex.withLock {
                    val cutoff24h = System.currentTimeMillis() - 24 * 3600 * 1000L
                    val entities = stressDao.loadReadingsSince(cutoff24h)
                    if (entities.isNotEmpty()) {
                        val points = downsampleStressPointsForHistory(
                            entities.map { entity ->
                                TimestampedStressPoint(
                                    timestampMs = entity.timestampMs,
                                    rmssdMs = entity.rmssdMs,
                                    stressScore = entity.stressScore,
                                    isOnWrist = entity.isOnWrist,
                                    isCharging = entity.isCharging
                                )
                            },
                            MAX_STRESS_HISTORY_POINTS
                        )
                        prefs.edit()
                            .putString(KEY_LAST_TIMESTAMPED_STRESS_HISTORY, gson.toJson(points))
                            .apply()
                        _timestampedStressHistory.value = points
                        _state.update { it.copy(timestampedStressHistory = points) }
                        Log.d(TAG, "Hydrated ${points.size} stress readings from Room on init")
                    }
                    getOrRefreshBaselineStats(force = true)
                    maybePruneOldVitals(force = true)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error loading stress readings from Room", e)
            }
        }
        trackPersistenceJob(job)
    }

    private fun loadSavedStatusIntervals() {
        val job = scope.launch {
            try {
                val cutoff = System.currentTimeMillis() - 48 * 3600 * 1000L
                val entities = statusDao.loadIntervalsSince(cutoff)
                val domainList = entities.map { entity ->
                    DeviceStatusInterval(
                        id = entity.id,
                        startTimeMs = entity.startTimeMs,
                        endTimeMs = entity.endTimeMs,
                        reason = if (entity.reason == "CHARGING") VitalsGapReason.CHARGING else VitalsGapReason.OFF_WRIST
                    )
                }
                _statusIntervals.value = domainList
                _state.update { it.copy(statusIntervals = domainList) }
            } catch (e: Throwable) {
                Log.e(TAG, "Error loading status intervals from Room", e)
            }
        }
        trackPersistenceJob(job)
    }

    private suspend fun insertSingleStressReading(
        timestampMs: Long,
        validHr: Int?,
        validHrv: Int,
        isOnWrist: Boolean,
        isCharging: Boolean
    ): TimestampedStressPoint? = withContext(Dispatchers.IO) {
        if (validHrv <= 0) return@withContext null
        try {
            val baseline = getOrRefreshBaselineStats()
            val hrVal = (validHr ?: 68).toDouble()
            val lnRmssd = ln(validHrv.toDouble())
            val zResult = StressMapper.calculateZScoreStress(hrVal, validHrv.toDouble(), baseline)

            val newEntity = StressReadingEntity(
                timestampMs = timestampMs,
                hr = hrVal,
                rmssdMs = validHrv,
                lnRmssd = lnRmssd,
                zHrv = zResult.zHrv,
                zHr = zResult.zHr,
                zStress = zResult.zStress,
                stressScore = zResult.stressScore,
                isOnWrist = isOnWrist,
                isCharging = isCharging,
                isAwakeResting = isOnWrist && !isCharging
            )
            stressDao.insertOrUpdate(newEntity)
            maybePruneOldVitals()

            TimestampedStressPoint(
                timestampMs = newEntity.timestampMs,
                rmssdMs = newEntity.rmssdMs,
                stressScore = newEntity.stressScore,
                isOnWrist = newEntity.isOnWrist,
                isCharging = newEntity.isCharging
            )
        } catch (e: Throwable) {
            Log.e(TAG, "Error inserting stress reading into Room", e)
            null
        }
    }

    private fun mergeStressPointsInMemory(newPoints: List<TimestampedStressPoint>) {
        if (newPoints.isEmpty()) return
        val cutoff24h = System.currentTimeMillis() - 24 * 3600 * 1000L
        val map = LinkedHashMap<Long, TimestampedStressPoint>(_timestampedStressHistory.value.size + newPoints.size)
        for (pt in _timestampedStressHistory.value) {
            if (pt.timestampMs >= cutoff24h) map[pt.timestampMs] = pt
        }
        for (pt in newPoints) {
            if (pt.timestampMs >= cutoff24h) map[pt.timestampMs] = pt
        }
        val merged = downsampleStressPointsForHistory(
            map.values.sortedBy { it.timestampMs },
            MAX_STRESS_HISTORY_POINTS
        )
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastStressPrefsPersistMs >= STRESS_PREFS_PERSIST_INTERVAL_MS) {
            lastStressPrefsPersistMs = nowMs
            prefs.edit()
                .putString(KEY_LAST_TIMESTAMPED_STRESS_HISTORY, gson.toJson(merged))
                .apply()
        }
        _timestampedStressHistory.value = merged
        _state.update { it.copy(timestampedStressHistory = merged) }
    }

    private fun mergeSkinTempPointsInMemory(newPoints: List<TimestampedTempPoint>) {
        if (newPoints.isEmpty()) return
        val cutoff24h = System.currentTimeMillis() - 24 * 3600 * 1000L
        val mergedList = _timestampedSkinTempHistory.value
            .filter { it.timestampMs >= cutoff24h && it.tempF > 0f }
            .sortedBy { it.timestampMs }
            .toMutableList()
        for (pt in newPoints) {
            if (pt.tempF <= 0f || pt.timestampMs < cutoff24h) continue
            val existingIdx = mergedList.indexOfFirst { abs(it.timestampMs - pt.timestampMs) < 1000L }
            if (existingIdx >= 0) {
                mergedList[existingIdx] = pt
            } else {
                mergedList.add(pt)
            }
        }
        mergedList.sortBy { it.timestampMs }
        val trimmed = downsampleSkinTempPointsForHistory(mergedList, MAX_SKIN_TEMP_HISTORY_POINTS)
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastTempPrefsPersistMs >= STRESS_PREFS_PERSIST_INTERVAL_MS) {
            lastTempPrefsPersistMs = nowMs
            prefs.edit()
                .putString(KEY_LAST_TIMESTAMPED_SKIN_TEMP_HISTORY, gson.toJson(trimmed))
                .apply()
        }
        _timestampedSkinTempHistory.value = trimmed
        _state.update { it.copy(timestampedSkinTempHistory = trimmed) }
    }

    /**
     * Batch-persists incoming vitals packets (e.g. from /vitals/backfill) directly into Room.
     * Returns true only if Room commits succeeded so the caller can safely send /vitals_ack.
     * Does NOT regress live scalar state when receiving older historical timestamps.
     */
    suspend fun ingestVitalsBatch(
        packets: List<IncomingVitalsPacket>,
        source: String = HeartRateReadingEntity.SOURCE_WATCH_BACKFILL
    ): Boolean = withContext(Dispatchers.IO) {
        if (packets.isEmpty()) return@withContext true
        try {
            val sorted = packets.sortedBy { it.timestamp }
            val hrEntities = ArrayList<HeartRateReadingEntity>(sorted.size)
            val tempEntities = ArrayList<SkinTempReadingEntity>(sorted.size)
            val stressEntities = ArrayList<StressReadingEntity>(sorted.size)
            val newStressPoints = ArrayList<TimestampedStressPoint>()
            val newTempPoints = ArrayList<TimestampedTempPoint>()

            val baseline = getOrRefreshBaselineStats()
            var lastKnownHr = _liveHr.value ?: 68

            for (pkt in sorted) {
                val tMs = if (pkt.timestamp > 0L) pkt.timestamp else continue
                val bpm = pkt.bpm
                if (bpm != null && bpm > 0) {
                    lastKnownHr = bpm
                    hrEntities.add(
                        HeartRateReadingEntity(
                            timestampMs = tMs,
                            bpm = bpm,
                            isOnWrist = pkt.isOnWrist,
                            isCharging = pkt.isCharging,
                            source = source
                        )
                    )
                }

                val tempF = pkt.skinTempF
                if (tempF != null && tempF > 0f) {
                    val tempBaseline = if (pkt.skinTempBaselineF != null && pkt.skinTempBaselineF > 0f) {
                        pkt.skinTempBaselineF
                    } else {
                        _skinTempBaselineF.value
                    }
                    val tempDelta = pkt.skinTempBaselineDeltaF ?: if (tempBaseline > 0f) {
                        ((tempF - tempBaseline) * 10f).roundToInt() / 10f
                    } else {
                        0f
                    }
                    tempEntities.add(
                        SkinTempReadingEntity(
                            timestampMs = tMs,
                            tempF = tempF,
                            baselineF = tempBaseline,
                            deltaF = tempDelta,
                            status = pkt.skinTempStatus ?: "",
                            isOnWrist = pkt.isOnWrist,
                            isCharging = pkt.isCharging
                        )
                    )
                    newTempPoints.add(
                        TimestampedTempPoint(
                            timestampMs = tMs,
                            tempF = tempF,
                            isOnWrist = pkt.isOnWrist,
                            isCharging = pkt.isCharging
                        )
                    )
                }

                val hrv = pkt.hrvRmssdMs
                if (hrv != null && hrv > 0) {
                    val hrVal = lastKnownHr.toDouble()
                    val lnRmssd = ln(hrv.toDouble())
                    val zResult = StressMapper.calculateZScoreStress(hrVal, hrv.toDouble(), baseline)
                    stressEntities.add(
                        StressReadingEntity(
                            timestampMs = tMs,
                            hr = hrVal,
                            rmssdMs = hrv,
                            lnRmssd = lnRmssd,
                            zHrv = zResult.zHrv,
                            zHr = zResult.zHr,
                            zStress = zResult.zStress,
                            stressScore = zResult.stressScore,
                            isOnWrist = pkt.isOnWrist,
                            isCharging = pkt.isCharging,
                            isAwakeResting = pkt.isOnWrist && !pkt.isCharging
                        )
                    )
                    newStressPoints.add(
                        TimestampedStressPoint(
                            timestampMs = tMs,
                            rmssdMs = hrv,
                            stressScore = zResult.stressScore,
                            isOnWrist = pkt.isOnWrist,
                            isCharging = pkt.isCharging
                        )
                    )
                }
            }

            if (hrEntities.isNotEmpty()) {
                heartRateDao.insertOrUpdateAll(hrEntities)
            }
            if (tempEntities.isNotEmpty()) {
                skinTempDao.insertOrUpdateAll(tempEntities)
            }
            if (stressEntities.isNotEmpty()) {
                stressRecomputeMutex.withLock {
                    stressDao.insertOrUpdateAll(stressEntities)
                }
            }

            historyStateMutex.withLock {
                if (newStressPoints.isNotEmpty()) {
                    mergeStressPointsInMemory(newStressPoints)
                }
                if (newTempPoints.isNotEmpty()) {
                    mergeSkinTempPointsInMemory(newTempPoints)
                }
            }

            if (stressEntities.size >= 10) {
                getOrRefreshBaselineStats(force = true)
            }
            maybePruneOldVitals()

            val receivedNowMs = System.currentTimeMillis()
            consecutiveNodeCheckFailures.set(0)
            _lastPacketReceivedMs.value = receivedNowMs
            _isNodeReachable.value = true
            _state.update { current ->
                current.copy(
                    isNodeReachable = true,
                    lastPacketReceivedMs = receivedNowMs
                )
            }

            // Only update live scalars if the newest packet in the batch is >= current live timestamp
            val newest = sorted.lastOrNull()
            if (newest != null && newest.timestamp >= _lastUpdated.value) {
                updateVitals(
                    bpm = newest.bpm,
                    isOnWrist = newest.isOnWrist,
                    timestamp = newest.timestamp,
                    isCharging = newest.isCharging,
                    hrvRmssdMs = newest.hrvRmssdMs,
                    stressLevel = newest.stressLevel,
                    isStressCalibrating = newest.isStressCalibrating,
                    stressHistory = newest.stressHistory,
                    skinTempF = newest.skinTempF,
                    skinTempBaselineF = newest.skinTempBaselineF,
                    skinTempBaselineDeltaF = newest.skinTempBaselineDeltaF,
                    skinTempStatus = newest.skinTempStatus,
                    skinTempHistory = newest.skinTempHistory,
                    persistToRoom = false, // Already persisted in batch above
                    markPacketReceived = true
                )
            }

            Log.d(
                TAG,
                "Ingested vitals batch ($source): total=${sorted.size}, hr=${hrEntities.size}, temp=${tempEntities.size}, stress=${stressEntities.size}"
            )
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to persist vitals batch to Room", e)
            false
        }
    }

    @Synchronized
    fun updateVitals(
        bpm: Int?,
        isOnWrist: Boolean,
        timestamp: Long,
        isCharging: Boolean = false,
        hrvRmssdMs: Int? = null,
        stressLevel: String? = null,
        isStressCalibrating: Boolean? = null,
        stressHistory: List<Int>? = null,
        skinTempF: Float? = null,
        skinTempBaselineF: Float? = null,
        skinTempBaselineDeltaF: Float? = null,
        skinTempStatus: String? = null,
        skinTempHistory: List<Float>? = null,
        persistToRoom: Boolean = true,
        markPacketReceived: Boolean = true
    ) {
        val previousHr = _liveHr.value
        val nowWallMs = System.currentTimeMillis()
        val time = if (timestamp > 0L) timestamp else nowWallMs
        val isNewerThanCurrent = time >= _lastUpdated.value
        if (markPacketReceived) {
            consecutiveNodeCheckFailures.set(0)
            _lastPacketReceivedMs.value = nowWallMs
            _isNodeReachable.value = true
        }

        val editor = prefs.edit()

        val timeElapsed = time - lastEmittedHrTimeMs
        val bpmShift = if (bpm != null && lastEmittedHrBpm != null) abs(bpm - lastEmittedHrBpm!!) else 99
        val shouldUpdateHr = (lastEmittedHrBpm == null && bpm != null) ||
                bpmShift >= 3 ||
                timeElapsed >= 2000L ||
                !isOnWrist

        val validHr = if (bpm != null && bpm > 0) {
            if (isNewerThanCurrent && shouldUpdateHr) {
                lastEmittedHrBpm = bpm
                lastEmittedHrTimeMs = time
                editor.putInt(KEY_LAST_VALID_HR, bpm)
                bpm
            } else {
                previousHr
            }
        } else {
            previousHr
        }

        val updatedTime = if (isNewerThanCurrent && time > 0L) {
            editor.putLong(KEY_LAST_UPDATED_TIME, time)
            time
        } else {
            _lastUpdated.value
        }

        val validHrv = if (isNewerThanCurrent && hrvRmssdMs != null && hrvRmssdMs > 0) {
            editor.putInt(KEY_LAST_HRV_RMSSD, hrvRmssdMs)
            hrvRmssdMs
        } else {
            _hrvRmssdMs.value
        }

        val validStressLvl = if (isNewerThanCurrent && !stressLevel.isNullOrBlank()) {
            editor.putString(KEY_LAST_STRESS_LEVEL, stressLevel)
            stressLevel
        } else {
            _stressLevel.value
        }

        val canCalibrate = isOnWrist && !isCharging
        val validCalibrating = if (!isNewerThanCurrent) {
            _isStressCalibrating.value
        } else if (!canCalibrate) {
            false
        } else if (isStressCalibrating != null) {
            editor.putBoolean(KEY_LAST_IS_STRESS_CALIBRATING, isStressCalibrating)
            isStressCalibrating
        } else {
            _isStressCalibrating.value
        }

        val validStressHist = if (isNewerThanCurrent && !stressHistory.isNullOrEmpty()) {
            editor.putString(KEY_LAST_STRESS_HISTORY, stressHistory.joinToString(","))
            stressHistory
        } else {
            _stressHistory.value
        }

        if (persistToRoom && bpm != null && bpm > 0) {
            val hrJob = scope.launch(Dispatchers.IO) {
                try {
                    heartRateDao.insertOrUpdate(
                        HeartRateReadingEntity(
                            timestampMs = time,
                            bpm = bpm,
                            isOnWrist = isOnWrist,
                            isCharging = isCharging,
                            source = HeartRateReadingEntity.SOURCE_WATCH_LIVE
                        )
                    )
                    maybePruneOldVitals()
                } catch (e: Throwable) {
                    Log.e(TAG, "Error persisting heart rate reading to Room", e)
                }
            }
            trackPersistenceJob(hrJob)
        }

        val hasNewHrv = hrvRmssdMs != null && hrvRmssdMs > 0
        if (persistToRoom && hasNewHrv) {
            val stressJob = scope.launch(Dispatchers.IO) {
                try {
                    stressRecomputeMutex.withLock {
                        val point = insertSingleStressReading(
                            timestampMs = time,
                            validHr = if (bpm != null && bpm > 0) bpm else validHr,
                            validHrv = hrvRmssdMs,
                            isOnWrist = isOnWrist,
                            isCharging = isCharging
                        )
                        if (point != null) {
                            historyStateMutex.withLock {
                                mergeStressPointsInMemory(listOf(point))
                            }
                        }
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error persisting stress reading in background", e)
                }
            }
            trackPersistenceJob(stressJob)
        }

        // Update skin temp state: only persist & update when a real valid reading (skinTempF > 0f) arrives
        val hasRealTemp = skinTempF != null && skinTempF > 0f
        if (hasRealTemp) {
            Log.d("SkinTempPhone", "received tempF=$skinTempF at $time")
        }
        val isNewerTemp = hasRealTemp && time >= _skinTempLastUpdatedMs.value

        val validSkinTempLastUpdatedMs = if (isNewerTemp) {
            editor.putLong(KEY_LAST_SKIN_TEMP_UPDATED_TIME, time)
            time
        } else {
            _skinTempLastUpdatedMs.value
        }

        val validSkinTemp = if (isNewerTemp) {
            editor.putFloat(KEY_LAST_SKIN_TEMP, skinTempF)
            skinTempF
        } else if (validSkinTempLastUpdatedMs > 0L) {
            _skinTempF.value
        } else {
            0f
        }

        val validSkinTempBaseline = if (skinTempBaselineF != null && skinTempBaselineF > 0f) {
            editor.putFloat(KEY_LAST_SKIN_TEMP_BASELINE, skinTempBaselineF)
            skinTempBaselineF
        } else if (validSkinTempLastUpdatedMs > 0L && _skinTempBaselineF.value > 0f) {
            _skinTempBaselineF.value
        } else if (validSkinTemp > 0f) {
            editor.putFloat(KEY_LAST_SKIN_TEMP_BASELINE, validSkinTemp)
            validSkinTemp
        } else {
            0f
        }

        val validSkinTempDelta = if (skinTempBaselineDeltaF != null && validSkinTempLastUpdatedMs > 0L) {
            editor.putFloat(KEY_LAST_SKIN_TEMP_DELTA, skinTempBaselineDeltaF)
            skinTempBaselineDeltaF
        } else if (validSkinTemp > 0f && validSkinTempBaseline > 0f) {
            val calculatedDelta = ((validSkinTemp - validSkinTempBaseline) * 10f).roundToInt() / 10f
            editor.putFloat(KEY_LAST_SKIN_TEMP_DELTA, calculatedDelta)
            calculatedDelta
        } else if (validSkinTempLastUpdatedMs > 0L) {
            _skinTempBaselineDeltaF.value
        } else {
            0f
        }

        val rawStat = if (!skinTempStatus.isNullOrBlank()) skinTempStatus else _skinTempStatus.value
        val validSkinTempStat = if (isOnWrist && rawStat.contains("Off Wrist")) {
            if (validSkinTemp > 0f && validSkinTempBaseline > 0f) {
                String.format(Locale.US, "Steady (%+.1f°F)", validSkinTempDelta)
            } else {
                "Initializing sensor..."
            }
        } else {
            rawStat
        }
        if (validSkinTempStat.isNotBlank()) {
            editor.putString(KEY_LAST_SKIN_TEMP_STATUS, validSkinTempStat)
        }

        val validSkinTempHist = if (!skinTempHistory.isNullOrEmpty() && validSkinTempLastUpdatedMs > 0L) {
            skinTempHistory
        } else if (validSkinTempLastUpdatedMs > 0L) {
            _skinTempHistory.value
        } else {
            emptyList()
        }

        val updatedSkinTempHist = if (hasRealTemp && (validSkinTempHist.isEmpty() || validSkinTempHist.last() != validSkinTemp)) {
            val list = validSkinTempHist.toMutableList()
            if (list.size >= 30) list.removeAt(0)
            list.add(validSkinTemp)
            list
        } else {
            validSkinTempHist
        }

        if (updatedSkinTempHist.isNotEmpty()) {
            editor.putString(KEY_LAST_SKIN_TEMP_HISTORY, updatedSkinTempHist.joinToString(","))
        }

        val previousWrist = _isOnWrist.value
        val previousCharging = _isCharging.value

        val validLastWristOnTimeMs = if (!previousWrist && isOnWrist) {
            editor.putLong(KEY_LAST_WRIST_ON_TIME, time)
            time
        } else {
            _lastWristOnTimeMs.value
        }

        if (isCharging != previousCharging || isOnWrist != previousWrist) {
            val statusJob = scope.launch {
                try {
                    val active = statusDao.getActiveInterval()
                    if (isCharging) {
                        if (active == null || active.reason != "CHARGING") {
                            if (active != null) {
                                statusDao.closeInterval(active.id, time)
                            }
                            statusDao.insertInterval(
                                DeviceStatusIntervalEntity(startTimeMs = time, endTimeMs = null, reason = "CHARGING")
                            )
                        }
                    } else if (!isOnWrist) {
                        if (active == null || active.reason != "OFF_WRIST") {
                            if (active != null) {
                                statusDao.closeInterval(active.id, time)
                            }
                            statusDao.insertInterval(
                                DeviceStatusIntervalEntity(startTimeMs = time, endTimeMs = null, reason = "OFF_WRIST")
                            )
                        }
                    } else {
                        if (active != null) {
                            statusDao.closeInterval(active.id, time)
                        }
                    }
                    val cutoff = System.currentTimeMillis() - 48 * 3600 * 1000L
                    statusDao.pruneOldIntervals(cutoff)
                    val entities = statusDao.loadIntervalsSince(cutoff)
                    val domainList = entities.map { entity ->
                        DeviceStatusInterval(
                            id = entity.id,
                            startTimeMs = entity.startTimeMs,
                            endTimeMs = entity.endTimeMs,
                            reason = if (entity.reason == "CHARGING") VitalsGapReason.CHARGING else VitalsGapReason.OFF_WRIST
                        )
                    }
                    _statusIntervals.value = domainList
                    _state.update { it.copy(statusIntervals = domainList) }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error persisting status interval in Room", e)
                }
            }
            trackPersistenceJob(statusJob)
        }

        if (persistToRoom && hasRealTemp && skinTempF != null && skinTempF > 0f) {
            val entityBaseline = if (skinTempBaselineF != null && skinTempBaselineF > 0f) skinTempBaselineF else validSkinTempBaseline
            val entityDelta = skinTempBaselineDeltaF ?: if (entityBaseline > 0f) ((skinTempF - entityBaseline) * 10f).roundToInt() / 10f else 0f
            val entityStatus = skinTempStatus ?: validSkinTempStat
            val tempJob = scope.launch(Dispatchers.IO) {
                try {
                    skinTempDao.insertOrUpdate(
                        SkinTempReadingEntity(
                            timestampMs = time,
                            tempF = skinTempF,
                            baselineF = entityBaseline,
                            deltaF = entityDelta,
                            status = entityStatus,
                            isOnWrist = isOnWrist,
                            isCharging = isCharging
                        )
                    )
                    maybePruneOldVitals()
                } catch (e: Throwable) {
                    Log.e(TAG, "Error persisting skin temp reading to Room", e)
                }
            }
            trackPersistenceJob(tempJob)
        }

        val updatedTempCutoff = System.currentTimeMillis() - 24 * 3600 * 1000L
        val currentTimedTempPoints = _timestampedSkinTempHistory.value
            .filter { it.timestampMs >= updatedTempCutoff }
            .sortedBy { it.timestampMs }
            .toMutableList()

        var tempPointAppended = false
        if (hasRealTemp && skinTempF != null && skinTempF > 0f && time >= updatedTempCutoff) {
            val lastPoint = currentTimedTempPoints.lastOrNull()
            val shouldAppend = lastPoint == null ||
                    abs(skinTempF - lastPoint.tempF) > 0.01f ||
                    abs(time - lastPoint.timestampMs) >= SKIN_TEMP_DEDUP_INTERVAL_MS
            if (shouldAppend) {
                val newTempPoint = TimestampedTempPoint(
                    timestampMs = time,
                    tempF = skinTempF,
                    isOnWrist = isOnWrist,
                    isCharging = isCharging
                )
                val existingIdx = currentTimedTempPoints.indexOfFirst { abs(it.timestampMs - time) < 1000L }
                if (existingIdx >= 0) {
                    currentTimedTempPoints[existingIdx] = newTempPoint
                } else {
                    currentTimedTempPoints.add(newTempPoint)
                }
                tempPointAppended = true
            }
        }
        val finalTimedTempPoints = downsampleSkinTempPointsForHistory(
            currentTimedTempPoints,
            MAX_SKIN_TEMP_HISTORY_POINTS
        )

        if (tempPointAppended) {
            editor.putString(KEY_LAST_TIMESTAMPED_SKIN_TEMP_HISTORY, gson.toJson(finalTimedTempPoints))
        }

        if (isNewerThanCurrent) {
            editor.putBoolean(KEY_LAST_IS_CHARGING, isCharging)
        }
        editor.apply()

        _liveHr.value = validHr
        _isOnWrist.value = isOnWrist
        _isCharging.value = isCharging
        _lastUpdated.value = updatedTime
        _hrvRmssdMs.value = validHrv
        _stressLevel.value = validStressLvl
        _isStressCalibrating.value = validCalibrating
        _stressHistory.value = validStressHist
        _skinTempF.value = validSkinTemp
        _skinTempBaselineF.value = validSkinTempBaseline
        _skinTempBaselineDeltaF.value = validSkinTempDelta
        _skinTempStatus.value = validSkinTempStat
        _skinTempHistory.value = updatedSkinTempHist
        _skinTempLastUpdatedMs.value = validSkinTempLastUpdatedMs
        _timestampedSkinTempHistory.value = finalTimedTempPoints
        _lastWristOnTimeMs.value = validLastWristOnTimeMs

        _state.update { current ->
            current.copy(
                liveHr = validHr,
                isOnWrist = isOnWrist,
                isCharging = isCharging,
                lastUpdated = updatedTime,
                watchName = _watchName.value,
                hrvRmssdMs = validHrv,
                stressLevel = validStressLvl,
                isStressCalibrating = validCalibrating,
                stressHistory = validStressHist,
                timestampedStressHistory = current.timestampedStressHistory,
                skinTempF = validSkinTemp,
                skinTempBaselineF = validSkinTempBaseline,
                skinTempBaselineDeltaF = validSkinTempDelta,
                skinTempStatus = validSkinTempStat,
                skinTempHistory = updatedSkinTempHist,
                skinTempLastUpdatedMs = validSkinTempLastUpdatedMs,
                timestampedSkinTempHistory = finalTimedTempPoints,
                lastWristOnTimeMs = validLastWristOnTimeMs,
                statusIntervals = _statusIntervals.value,
                isNodeReachable = _isNodeReachable.value,
                lastPacketReceivedMs = _lastPacketReceivedMs.value
            )
        }
    }

    fun checkConnectedNodes() {
        if (!isCheckingNodes.compareAndSet(false, true)) return
        scope.launch {
            val packetTimeAtPollStart = _lastPacketReceivedMs.value
            try {
                val nodeClient = Wearable.getNodeClient(context)
                val nodes = nodeClient.connectedNodes.await()
                val connectedNode = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
                if (connectedNode != null) {
                    consecutiveNodeCheckFailures.set(0)
                    val rawName = connectedNode.displayName
                    val updatedName = if (rawName.isNotBlank()) {
                        val name = rawName.substringBefore(" (").trim()
                        prefs.edit().putString(KEY_LAST_WATCH_NAME, name).apply()
                        _watchName.value = name
                        name
                    } else {
                        _watchName.value
                    }
                    _isNodeReachable.value = true
                    _state.update { current ->
                        current.copy(
                            watchName = updatedName,
                            isNodeReachable = true
                        )
                    }
                } else {
                    handleNodeCheckFailure(packetTimeAtPollStart, "No connected Wearable nodes returned")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Transient error checking connected nodes: ${e.message}")
                handleNodeCheckFailure(packetTimeAtPollStart, "Exception: ${e.message}")
            } finally {
                isCheckingNodes.set(false)
            }
        }
    }

    private fun handleNodeCheckFailure(packetTimeAtPollStart: Long, reason: String) {
        val nowMs = System.currentTimeMillis()
        val latestPacketMs = _lastPacketReceivedMs.value
        if (latestPacketMs > packetTimeAtPollStart) {
            consecutiveNodeCheckFailures.set(0)
            Log.d(TAG, "Ignoring node check failure ($reason); packet arrived during poll")
            return
        }
        val failures = consecutiveNodeCheckFailures.incrementAndGet()
        if (shouldClearNodeReachability(failures, latestPacketMs, nowMs)) {
            Log.w(TAG, "Marking watch node unreachable after $failures consecutive failures ($reason)")
            _isNodeReachable.value = false
            _state.update { it.copy(isNodeReachable = false) }
        } else {
            Log.d(TAG, "Holding watch node reachable on failure #$failures ($reason)")
        }
    }

    fun requestSkinTempMeasurement() {
        scope.launch {
            try {
                val nodeClient = Wearable.getNodeClient(context)
                val nodes = nodeClient.connectedNodes.await()
                val messageClient = Wearable.getMessageClient(context)
                for (node in nodes) {
                    messageClient.sendMessage(node.id, "/measure_temp", ByteArray(0)).await()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error sending /measure_temp message to watch", e)
            }
        }
    }

    companion object {
        private const val TAG = "WatchVitalsRepository"
        private const val PREFS_NAME = "watch_vitals_prefs"
        private const val KEY_LAST_WATCH_NAME = "last_watch_name"
        private const val KEY_LAST_VALID_HR = "last_valid_hr"
        private const val KEY_LAST_UPDATED_TIME = "last_updated_time"
        private const val KEY_LAST_HRV_RMSSD = "last_hrv_rmssd"
        private const val KEY_LAST_STRESS_LEVEL = "last_stress_level"
        private const val KEY_LAST_IS_STRESS_CALIBRATING = "last_is_stress_calibrating"
        private const val KEY_LAST_STRESS_HISTORY = "last_stress_history"
        private const val KEY_LAST_TIMESTAMPED_STRESS_HISTORY = "last_timestamped_stress_history"
        private const val KEY_LAST_SKIN_TEMP = "last_skin_temp"
        private const val KEY_LAST_SKIN_TEMP_BASELINE = "last_skin_temp_baseline"
        private const val KEY_LAST_SKIN_TEMP_DELTA = "last_skin_temp_delta"
        private const val KEY_LAST_SKIN_TEMP_STATUS = "last_skin_temp_status"
        private const val KEY_LAST_SKIN_TEMP_HISTORY = "last_skin_temp_history"
        private const val KEY_LAST_SKIN_TEMP_UPDATED_TIME = "last_skin_temp_updated_time"
        private const val KEY_LAST_TIMESTAMPED_SKIN_TEMP_HISTORY = "last_timestamped_skin_temp_history"
        private const val KEY_SKIN_TEMP_PREFS_MIGRATED = "skin_temp_prefs_migrated_to_room_v1"
        private const val KEY_LAST_WRIST_ON_TIME = "last_wrist_on_time"
        private const val KEY_LAST_IS_CHARGING = "last_is_charging"
        private const val SKIN_TEMP_DEDUP_INTERVAL_MS = 300_000L
        private const val MAX_SKIN_TEMP_HISTORY_POINTS = 1500
        private const val MAX_STRESS_HISTORY_POINTS = 1500
        private const val STRESS_PREFS_PERSIST_INTERVAL_MS = 30_000L
        private const val BASELINE_REFRESH_INTERVAL_MS = 60 * 60 * 1000L
        private const val DB_PRUNE_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val VITAL_RETENTION_DAYS = 90L
        private const val BASELINE_WINDOW_DAYS = 14L
        const val CONNECTION_LIVE_TIMEOUT_MS = 90_000L
        const val CONNECTION_STALE_TIMEOUT_MS = 180_000L
        const val NODE_UNREACHABLE_FAILURE_THRESHOLD = 2
        const val NODE_PACKET_RECENT_GRACE_MS = 30_000L

        @Volatile
        private var INSTANCE: WatchVitalsRepository? = null

        fun getInstance(context: Context): WatchVitalsRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: WatchVitalsRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}

internal fun downsampleStressPointsForHistory(
    points: List<TimestampedStressPoint>,
    maxPoints: Int = 1500
): List<TimestampedStressPoint> {
    if (points.size <= maxPoints) return points
    val sorted = points.sortedBy { it.timestampMs }
    val bucketMs = 60_000L
    val result = ArrayList<TimestampedStressPoint>(minOf(sorted.size, maxPoints))
    var currentBucket = Long.MIN_VALUE
    var currentSample: TimestampedStressPoint? = null

    for (pt in sorted) {
        val bucket = pt.timestampMs / bucketMs
        val prev = currentSample
        if (prev == null) {
            currentBucket = bucket
            currentSample = pt
        } else if (bucket != currentBucket || prev.isOnWrist != pt.isOnWrist || prev.isCharging != pt.isCharging) {
            result.add(prev)
            currentBucket = bucket
            currentSample = pt
        } else {
            currentSample = pt
        }
    }
    if (currentSample != null) {
        result.add(currentSample)
    }

    return if (result.size > maxPoints) {
        result.takeLast(maxPoints)
    } else {
        result
    }
}

internal fun downsampleSkinTempPointsForHistory(
    points: List<TimestampedTempPoint>,
    maxPoints: Int = 1500
): List<TimestampedTempPoint> {
    if (points.size <= maxPoints) return points
    val sorted = points.sortedBy { it.timestampMs }
    val bucketMs = 60_000L
    val result = ArrayList<TimestampedTempPoint>(minOf(sorted.size, maxPoints))
    var currentBucket = Long.MIN_VALUE
    var currentSample: TimestampedTempPoint? = null

    for (pt in sorted) {
        val bucket = pt.timestampMs / bucketMs
        val prev = currentSample
        if (prev == null) {
            currentBucket = bucket
            currentSample = pt
        } else if (bucket != currentBucket || prev.isOnWrist != pt.isOnWrist || prev.isCharging != pt.isCharging) {
            result.add(prev)
            currentBucket = bucket
            currentSample = pt
        } else {
            currentSample = pt
        }
    }
    if (currentSample != null) {
        result.add(currentSample)
    }

    return if (result.size > maxPoints) {
        result.takeLast(maxPoints)
    } else {
        result
    }
}

internal fun shouldClearNodeReachability(
    consecutiveFailures: Int,
    lastPacketReceivedMs: Long,
    nowMs: Long,
    failureThreshold: Int = WatchVitalsRepository.NODE_UNREACHABLE_FAILURE_THRESHOLD,
    packetGraceMs: Long = WatchVitalsRepository.NODE_PACKET_RECENT_GRACE_MS
): Boolean {
    if (consecutiveFailures < failureThreshold) return false
    val packetIsRecent = lastPacketReceivedMs > 0L && (nowMs - lastPacketReceivedMs) in -60_000L..packetGraceMs
    return !packetIsRecent
}
