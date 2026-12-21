package com.chritter.healthvitals.data

import android.content.Context
import android.util.Log
import com.chritter.healthvitals.model.DailyEnergyScore
import com.chritter.healthvitals.model.GlucosePoint
import com.chritter.healthvitals.model.VitalsSnapshot
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

sealed class HealthLogSyncResult {
    data class Success(val syncedCount: Int, val message: String) : HealthLogSyncResult()
    data class RateLimited(val retryAfterMs: Long, val message: String) : HealthLogSyncResult()
    data class TransientError(val message: String) : HealthLogSyncResult()
    data class FatalError(val message: String) : HealthLogSyncResult()
}

sealed class HealthLogTestResult {
    data class Success(val message: String) : HealthLogTestResult()
    data class Error(val message: String) : HealthLogTestResult()
}

data class HealthLogOutboxStats(
    val pendingCount: Int,
    val syncedCount: Int,
    val failedCount: Int,
    val lastSyncedAtMs: Long?
)

/**
 * Manager handling queueing, deduplication, and background synchronization to HealthLog API.
 */
class HealthLogSyncManager(context: Context) {

    private val appCtx = context.applicationContext
    private val prefs = AppPrefs(appCtx)
    private val outboxDao = GdhGlucoseDatabase.getInstance(appCtx).outboxDao()
    private val gson = Gson()
    private val syncMutex = Mutex()

    companion object {
        private const val TAG = "HealthLogSyncManager"

        @Volatile
        private var INSTANCE: HealthLogSyncManager? = null

        fun getInstance(context: Context): HealthLogSyncManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: HealthLogSyncManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        fun generateClientEntryId(metricType: String, timeMs: Long, secondaryKey: String = ""): String {
            val raw = "$metricType-$timeMs-$secondaryKey"
            return try {
                val md = MessageDigest.getInstance("SHA-256")
                val digest = md.digest(raw.toByteArray(Charsets.UTF_8))
                digest.joinToString("") { "%02x".format(it) }
            } catch (_: Throwable) {
                raw.replace(":", "_").replace(" ", "_")
            }
        }
    }

    private fun formatIso8601Utc(timeMs: Long): String {
        val ms = if (timeMs > 0L) timeMs else System.currentTimeMillis()
        return Instant.ofEpochMilli(ms).toString()
    }

    suspend fun deleteUnsupportedDeviceTelemetry(): Int = withContext(Dispatchers.IO) {
        val purged = outboxDao.deleteUnsupportedDeviceTelemetry()
        if (purged > 0) {
            Log.d(TAG, "Purged $purged unsupported device telemetry metric(s) (DEVICE_CHARGING, DEVICE_OFF_WRIST) from outbox.")
        }
        purged
    }

    suspend fun resetFailedItems(): Int = withContext(Dispatchers.IO) {
        deleteUnsupportedDeviceTelemetry()
        val purged = outboxDao.deleteLocalOnlyMetrics()
        if (purged > 0) {
            Log.d(TAG, "Purged $purged unsupported local-only metric(s) before resetting failed items.")
        }
        val resetCount = outboxDao.resetFailedToPending()
        Log.d(TAG, "Reset $resetCount failed items back to PENDING.")
        resetCount
    }

    /**
     * Enqueues blood glucose readings directly from existing local GdhGlucoseDatabase.
     * Guaranteed NOT to route through Health Connect.
     */
    suspend fun enqueueGlucosePoints(points: List<GlucosePoint>) = withContext(Dispatchers.IO) {
        if (!prefs.healthLogEnabled) return@withContext
        val valid = points.filter { it.mgdl in 20f..600f && it.timeMs > 0L }
        if (valid.isEmpty()) return@withContext

        val entities = valid.map { p ->
            val roundedMgdl = p.mgdl.roundToInt()
            val entryId = generateClientEntryId("BLOOD_GLUCOSE", p.timeMs, "$roundedMgdl")
            val timeIso = formatIso8601Utc(p.timeMs)
            val dto = HealthLogBatchEntryDto(
                type = "BLOOD_GLUCOSE",
                value = p.mgdl.toDouble(),
                startDate = timeIso,
                endDate = timeIso,
                unit = "mg/dL",
                hkIdentifier = "HKQuantityTypeIdentifierBloodGlucose",
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = "BLOOD_GLUCOSE",
                timestampMs = p.timeMs,
                payloadJson = gson.toJson(dto),
                syncStatus = HealthLogSyncStatus.PENDING.name
            )
        }

        val filtered = entities.filter { isValidHealthLogMetricType(it.metricType) }
        if (filtered.isEmpty()) return@withContext

        try {
            val ids = outboxDao.enqueueIgnore(filtered)
            val added = ids.count { it > -1L }
            if (added > 0) {
                Log.d(TAG, "Enqueued $added new blood glucose item(s) to HealthLog outbox.")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to enqueue blood glucose points to HealthLog outbox", e)
        }
    }

    /**
     * Enqueues non-glucose vitals metrics from snapshot (heart rate, steps, sleep, spo2, weight, calories).
     */
    suspend fun enqueueSnapshotMetrics(snapshot: VitalsSnapshot) = withContext(Dispatchers.IO) {
        if (!prefs.healthLogEnabled) return@withContext
        val entities = mutableListOf<HealthLogSyncOutboxEntity>()

        // Heart Rate
        snapshot.heart?.let { hr ->
            val entryId = "heart_${hr.latestTimeMs}"
            val timeIso = formatIso8601Utc(hr.latestTimeMs)
            val dto = HealthLogBatchEntryDto(
                type = "HEART_RATE",
                value = hr.latestBpm.toDouble(),
                startDate = timeIso,
                endDate = timeIso,
                unit = "count/min",
                hkIdentifier = "HKQuantityTypeIdentifierHeartRate",
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            entities += HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = "HEART_RATE",
                timestampMs = hr.latestTimeMs,
                payloadJson = gson.toJson(dto)
            )
        }

        // Steps
        snapshot.steps?.let { st ->
            val dayBucket = snapshot.fetchedAtMs / (24 * 3600 * 1000L)
            val entryId = "steps_${dayBucket}_${st.total}"
            val timeIso = formatIso8601Utc(snapshot.fetchedAtMs)
            val dto = HealthLogBatchEntryDto(
                type = "STEPS",
                value = st.total.toDouble(),
                startDate = timeIso,
                endDate = timeIso,
                unit = "count",
                hkIdentifier = "HKQuantityTypeIdentifierStepCount",
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            entities += HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = "STEPS",
                timestampMs = snapshot.fetchedAtMs,
                payloadJson = gson.toJson(dto)
            )
        }

        // Sleep
        snapshot.sleep?.let { sl ->
            val entryId = "sleep_${sl.startMs}_${sl.endMs}"
            val dto = HealthLogBatchEntryDto(
                type = "SLEEP",
                value = sl.asleepMin.toDouble(),
                startDate = formatIso8601Utc(sl.startMs),
                endDate = formatIso8601Utc(sl.endMs),
                unit = "min",
                hkIdentifier = "HKCategoryTypeIdentifierSleepAnalysis",
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            entities += HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = "SLEEP",
                timestampMs = sl.endMs,
                payloadJson = gson.toJson(dto)
            )
        }

        // SpO2
        snapshot.spo2?.let { ox ->
            val entryId = "spo2_${ox.timeMs}"
            val timeIso = formatIso8601Utc(ox.timeMs)
            val dto = HealthLogBatchEntryDto(
                type = "SPO2",
                value = ox.percent.toDouble(),
                startDate = timeIso,
                endDate = timeIso,
                unit = "%",
                hkIdentifier = "HKQuantityTypeIdentifierOxygenSaturation",
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            entities += HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = "SPO2",
                timestampMs = ox.timeMs,
                payloadJson = gson.toJson(dto)
            )
        }

        // Weight
        snapshot.weight?.let { wt ->
            val entryId = "weight_${wt.timeMs}"
            val timeIso = formatIso8601Utc(wt.timeMs)
            val dto = HealthLogBatchEntryDto(
                type = "WEIGHT",
                value = wt.kg.toDouble(),
                startDate = timeIso,
                endDate = timeIso,
                unit = "kg",
                hkIdentifier = "HKQuantityTypeIdentifierBodyMass",
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            entities += HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = "WEIGHT",
                timestampMs = wt.timeMs,
                payloadJson = gson.toJson(dto)
            )
        }

        // Calories
        snapshot.calories?.let { ca ->
            val totalKcal = ca.totalKcal ?: ca.activeKcal
            if (totalKcal != null && totalKcal > 0f) {
                val dayBucket = snapshot.fetchedAtMs / (24 * 3600 * 1000L)
                val roundedKcal = totalKcal.roundToInt()
                val entryId = "calories_${dayBucket}_${roundedKcal}"
                val timeIso = formatIso8601Utc(snapshot.fetchedAtMs)
                val dto = HealthLogBatchEntryDto(
                    type = "CALORIES",
                    value = totalKcal.toDouble(),
                    startDate = timeIso,
                    endDate = timeIso,
                    unit = "kcal",
                    hkIdentifier = "HKQuantityTypeIdentifierActiveEnergyBurned",
                    clientEntryId = entryId,
                    externalId = entryId,
                    uuid = entryId
                )
                entities += HealthLogSyncOutboxEntity(
                    clientEntryId = entryId,
                    metricType = "CALORIES",
                    timestampMs = snapshot.fetchedAtMs,
                    payloadJson = gson.toJson(dto)
                )
            }
        }

        val filtered = entities.filter { isValidHealthLogMetricType(it.metricType) }
        if (filtered.isNotEmpty()) {
            try {
                val ids = outboxDao.enqueueIgnore(filtered)
                val added = ids.count { it > -1L }
                if (added > 0) {
                    Log.d(TAG, "Enqueued $added non-glucose snapshot metric(s) to HealthLog outbox.")
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to enqueue non-glucose metrics to outbox", e)
            }
        }

        enqueueAllHealthConnectRecords()
        enqueueSamsungHealthRecords()
        enqueueWatchVitalsAndRoomData()
    }

    /**
     * Enqueues all Health Connect records within the specified time range directly into outbox.
     * Defaults to incremental fetch since [AppPrefs.lastHcFetchTimeMs] (or last 2 hours on initial run)
     * rather than querying 30 days of full history on every per-minute refresh tick.
     */
    suspend fun enqueueAllHealthConnectRecords(
        from: Instant? = null,
        to: Instant = Instant.now()
    ) = withContext(Dispatchers.IO) {
        if (!prefs.healthLogEnabled) return@withContext
        val effectiveFrom = from ?: run {
            val lastFetch = prefs.lastHcFetchTimeMs
            if (lastFetch > 0L) {
                Instant.ofEpochMilli(lastFetch - 5 * 60_000L).coerceAtLeast(to.minus(24, ChronoUnit.HOURS))
            } else {
                to.minus(2, ChronoUnit.HOURS)
            }
        }
        try {
            val hcSource = HealthConnectSource(appCtx)
            val hcEntities = hcSource.fetchAllReadEntities(effectiveFrom, to, gson)
            val filtered = hcEntities.filter { isValidHealthLogMetricType(it.metricType) }
            if (filtered.isNotEmpty()) {
                val ids = outboxDao.enqueueIgnore(filtered)
                val added = ids.count { it > -1L }
                if (added > 0) {
                    Log.d(TAG, "Enqueued $added Health Connect record(s) to HealthLog outbox.")
                }
            }
            prefs.lastHcFetchTimeMs = to.toEpochMilli()
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to enqueue Health Connect records to HealthLog outbox", e)
        }
    }

    /**
     * Enqueues daily Energy Scores (readiness score) into HealthLogSyncOutboxEntity with unique clientEntryId hashes.
     * Note: ENERGY_SCORE is skipped before outbox insertion as it is an unsupported enum type for HealthLog API.
     */
    suspend fun enqueueEnergyScores(scores: List<DailyEnergyScore>) = withContext(Dispatchers.IO) {
        // ENERGY_SCORE is an unsupported metric type for the HealthLog measurements endpoint.
        // Skipped before outbox insertion to prevent Zod validation failures.
        return@withContext
    }

    /**
     * Enqueues historical records and Energy Score readiness data from Samsung Health SDK.
     */
    suspend fun enqueueSamsungHealthRecords(
        from: Instant? = null,
        to: Instant = Instant.now()
    ) = withContext(Dispatchers.IO) {
        if (!prefs.healthLogEnabled) return@withContext
        val effectiveFrom = from ?: to.minus(24, ChronoUnit.HOURS)
        try {
            val samsung = SamsungHealthSource(appCtx)
            if (samsung.isInstalled()) {
                val entities = samsung.fetchAllReadEntities(effectiveFrom, to, gson)
                val filtered = entities.filter { isValidHealthLogMetricType(it.metricType) }
                if (filtered.isNotEmpty()) {
                    val ids = outboxDao.enqueueIgnore(filtered)
                    val added = ids.count { it > -1L }
                    if (added > 0) {
                        Log.d(TAG, "Enqueued $added Samsung Health record(s) to HealthLog outbox.")
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to enqueue Samsung Health records to outbox", e)
        }
    }

    /**
     * Enqueues unsynced data from Room (stress_readings, heart_rate_readings, skin_temp_readings)
     * into HealthLogSyncOutboxEntity using deterministic clientEntryId hashes.
     */
    suspend fun enqueueWatchVitalsAndRoomData(
        cutoffMs: Long = System.currentTimeMillis() - 24 * 3600 * 1000L
    ) = withContext(Dispatchers.IO) {
        if (!prefs.healthLogEnabled) return@withContext
        val db = GdhGlucoseDatabase.getInstance(appCtx)
        val stressDao = db.stressReadingDao()
        val hrDao = db.heartRateReadingDao()
        val skinTempDao = db.skinTempReadingDao()
        val entities = mutableListOf<HealthLogSyncOutboxEntity>()

        var maxStressTimestampMs = prefs.lastEnqueuedStressTimestampMs
        var maxTempTimestampMs = prefs.lastEnqueuedSkinTempTimestampMs
        var maxHrTimestampMs = prefs.lastEnqueuedHrTimestampMs

        // 1. Stress Readings & HRV from Room (incremental cursor + bounded LIMIT)
        try {
            val effectiveStressCutoffMs = maxOf(cutoffMs, prefs.lastEnqueuedStressTimestampMs)
            val stressReadings = stressDao.loadReadingsSinceLimited(effectiveStressCutoffMs, 500)
            for (r in stressReadings) {
                val tMs = r.timestampMs
                if (tMs > maxStressTimestampMs) {
                    maxStressTimestampMs = tMs
                }
                val timeIso = formatIso8601Utc(tMs)

                // HRV RMSSD
                if (r.rmssdMs > 0) {
                    val entryId = generateClientEntryId("HEART_RATE_VARIABILITY", tMs, "watch_stress_${r.rmssdMs}")
                    val dto = HealthLogBatchEntryDto(
                        type = "HEART_RATE_VARIABILITY",
                        value = r.rmssdMs.toDouble(),
                        startDate = timeIso,
                        endDate = timeIso,
                        measuredAt = timeIso,
                        unit = "ms",
                        hkIdentifier = "HKQuantityTypeIdentifierHeartRateVariabilitySDNN",
                        clientEntryId = entryId,
                        externalId = entryId,
                        uuid = entryId
                    )
                    entities += HealthLogSyncOutboxEntity(
                        clientEntryId = entryId,
                        metricType = "HEART_RATE_VARIABILITY",
                        timestampMs = tMs,
                        payloadJson = gson.toJson(dto)
                    )
                }

                // Stress Score
                val entryIdScore = generateClientEntryId("STRESS_SCORE", tMs, "watch_stress_${r.stressScore}")
                val dtoScore = HealthLogBatchEntryDto(
                    type = "STRESS_SCORE",
                    value = r.stressScore.toDouble(),
                    startDate = timeIso,
                    endDate = timeIso,
                    measuredAt = timeIso,
                    unit = "score",
                    hkIdentifier = "HKQuantityTypeIdentifierStressLevel",
                    clientEntryId = entryIdScore,
                    externalId = entryIdScore,
                    uuid = entryIdScore
                )
                entities += HealthLogSyncOutboxEntity(
                    clientEntryId = entryIdScore,
                    metricType = "STRESS_SCORE",
                    timestampMs = tMs,
                    payloadJson = gson.toJson(dtoScore)
                )

                // Note: STRESS_Z_SCORE is skipped as it is unsupported by HealthLog API endpoint
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error loading stress readings for outbox enqueue", e)
        }

        // 2. Skin Temperature from Room skin_temp_readings table (incremental cursor + bounded LIMIT)
        try {
            val effectiveTempCutoffMs = maxOf(cutoffMs, prefs.lastEnqueuedSkinTempTimestampMs)
            val tempReadings = skinTempDao.loadReadingsSinceLimited(effectiveTempCutoffMs, 500)
            for (tempPt in tempReadings) {
                val tMs = tempPt.timestampMs
                if (tMs > maxTempTimestampMs) {
                    maxTempTimestampMs = tMs
                }
                if (tempPt.tempF <= 0f) continue
                val timeIso = formatIso8601Utc(tMs)
                val entryId = generateClientEntryId("SKIN_TEMPERATURE", tMs, "watch_temp_${tempPt.tempF}")
                val tempC = (tempPt.tempF - 32f) * (5f / 9f)
                val dto = HealthLogBatchEntryDto(
                    type = "SKIN_TEMPERATURE",
                    value = tempC.toDouble(),
                    startDate = timeIso,
                    endDate = timeIso,
                    unit = "degC",
                    hkIdentifier = "HKQuantityTypeIdentifierBodyTemperature",
                    clientEntryId = entryId,
                    externalId = entryId,
                    uuid = entryId
                )
                entities += HealthLogSyncOutboxEntity(
                    clientEntryId = entryId,
                    metricType = "SKIN_TEMPERATURE",
                    timestampMs = tMs,
                    payloadJson = gson.toJson(dto)
                )
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error loading skin temp readings from Room for outbox enqueue", e)
        }

        // 3. Heart Rate from Room heart_rate_readings table (incremental cursor + bounded LIMIT)
        try {
            val effectiveHrCutoffMs = maxOf(cutoffMs, prefs.lastEnqueuedHrTimestampMs)
            val hrReadings = hrDao.loadReadingsSinceLimited(effectiveHrCutoffMs, 500)
            for (hrPt in hrReadings) {
                val tMs = hrPt.timestampMs
                if (tMs > maxHrTimestampMs) {
                    maxHrTimestampMs = tMs
                }
                if (hrPt.bpm <= 0) continue
                val timeIso = formatIso8601Utc(tMs)
                val entryId = generateClientEntryId("HEART_RATE", tMs, "watch_hr_${hrPt.bpm}")
                val dto = HealthLogBatchEntryDto(
                    type = "HEART_RATE",
                    value = hrPt.bpm.toDouble(),
                    startDate = timeIso,
                    endDate = timeIso,
                    measuredAt = timeIso,
                    unit = "count/min",
                    hkIdentifier = "HKQuantityTypeIdentifierHeartRate",
                    clientEntryId = entryId,
                    externalId = entryId,
                    uuid = entryId
                )
                entities += HealthLogSyncOutboxEntity(
                    clientEntryId = entryId,
                    metricType = "HEART_RATE",
                    timestampMs = tMs,
                    payloadJson = gson.toJson(dto)
                )
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error loading heart rate readings from Room for outbox enqueue", e)
        }

        val filtered = entities.filter { isValidHealthLogMetricType(it.metricType) }
        if (filtered.isNotEmpty()) {
            try {
                val ids = outboxDao.enqueueIgnore(filtered)
                val added = ids.count { it > -1L }
                if (added > 0) {
                    Log.d(TAG, "Enqueued $added Watch Vitals & Room metric(s) to HealthLog outbox.")
                }
                if (maxStressTimestampMs > prefs.lastEnqueuedStressTimestampMs) {
                    prefs.lastEnqueuedStressTimestampMs = maxStressTimestampMs
                }
                if (maxTempTimestampMs > prefs.lastEnqueuedSkinTempTimestampMs) {
                    prefs.lastEnqueuedSkinTempTimestampMs = maxTempTimestampMs
                }
                if (maxHrTimestampMs > prefs.lastEnqueuedHrTimestampMs) {
                    prefs.lastEnqueuedHrTimestampMs = maxHrTimestampMs
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to enqueue Watch Vitals & Room metrics to outbox", e)
            }
        }
    }

    private fun parseIsoString(jsonObj: JsonObject?, vararg keys: String): String? {
        if (jsonObj == null) return null
        for (k in keys) {
            val elem = jsonObj.get(k)
            if (elem != null && !elem.isJsonNull && elem.isJsonPrimitive) {
                val s = elem.asString.trim()
                if (s.isNotBlank() && (s.contains("T") || s.contains("-"))) {
                    return s
                }
            }
        }
        return null
    }

    private fun parseLongField(jsonObj: JsonObject?, vararg keys: String): Long? {
        if (jsonObj == null) return null
        for (k in keys) {
            val elem = jsonObj.get(k)
            if (elem != null && !elem.isJsonNull && elem.isJsonPrimitive) {
                try {
                    val v = elem.asLong
                    if (v > 0L) return v
                } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun mapToHealthLogEntryDto(entity: HealthLogSyncOutboxEntity): HealthLogBatchEntryDto? {
        val jsonObj = try {
            gson.fromJson(entity.payloadJson, JsonObject::class.java)
        } catch (_: Throwable) {
            null
        }

        val rawTypeStr = jsonObj?.get("type")?.takeIf { !it.isJsonNull }?.asString
            ?: entity.metricType

        val rawTypeUpper = rawTypeStr.uppercase().trim().replace("-", "_").replace(" ", "_")

        val mappingResult = when (rawTypeUpper) {
            "GLUCOSE", "BLOOD_GLUCOSE", "BLOODGLUCOSE", "GDH", "NIGHTSCOUT", "BLOOD_GLUCOSE_CONCENTRATION" ->
                Triple("BLOOD_GLUCOSE", "HKQuantityTypeIdentifierBloodGlucose", "mg/dL")
            "HEART_RATE", "HEART", "HR", "HEARTRATE", "BPM" ->
                Triple("HEART_RATE", "HKQuantityTypeIdentifierHeartRate", "count/min")
            "RESTING_HEART_RATE" ->
                Triple("RESTING_HEART_RATE", "HKQuantityTypeIdentifierRestingHeartRate", "count/min")
            "STEPS", "STEP_COUNT", "STEPCOUNT" ->
                Triple("STEPS", "HKQuantityTypeIdentifierStepCount", "count")
            "SLEEP", "SLEEP_ANALYSIS", "SLEEPANALYSIS", "SLEEP_SESSION" ->
                Triple("SLEEP", "HKCategoryTypeIdentifierSleepAnalysis", "min")
            "SPO2", "OXYGEN_SATURATION", "BLOOD_OXYGEN", "BLOOD_OXYGEN_SATURATION" ->
                Triple("SPO2", "HKQuantityTypeIdentifierOxygenSaturation", "%")
            "WEIGHT", "BODY_WEIGHT" ->
                Triple("WEIGHT", "HKQuantityTypeIdentifierBodyMass", "kg")
            "TOTAL_CALORIES" ->
                Triple("TOTAL_CALORIES", "HKQuantityTypeIdentifierActiveEnergyBurned", "kcal")
            "ACTIVE_CALORIES" ->
                Triple("ACTIVE_CALORIES", "HKQuantityTypeIdentifierActiveEnergyBurned", "kcal")
            "CALORIES", "ACTIVE_ENERGY_BURNED", "KCAL", "ENERGY_BURNED", "BASAL_CALORIES", "BASAL_ENERGY_BURNED" ->
                Triple("CALORIES", "HKQuantityTypeIdentifierActiveEnergyBurned", "kcal")
            "BLOOD_PRESSURE_SYSTOLIC", "SYSTOLIC" ->
                Triple("BLOOD_PRESSURE_SYSTOLIC", "HKQuantityTypeIdentifierBloodPressureSystolic", "mmHg")
            "BLOOD_PRESSURE_DIASTOLIC", "DIASTOLIC" ->
                Triple("BLOOD_PRESSURE_DIASTOLIC", "HKQuantityTypeIdentifierBloodPressureDiastolic", "mmHg")
            "BODY_TEMPERATURE" ->
                Triple("BODY_TEMPERATURE", "HKQuantityTypeIdentifierBodyTemperature", "degC")
            "BASAL_BODY_TEMPERATURE" ->
                Triple("BASAL_BODY_TEMPERATURE", "HKQuantityTypeIdentifierBasalBodyTemperature", "degC")
            "SKIN_TEMPERATURE" ->
                Triple("SKIN_TEMPERATURE", "HKQuantityTypeIdentifierBodyTemperature", "degC")
            "SKIN_TEMPERATURE_DELTA" ->
                Triple("SKIN_TEMPERATURE_DELTA", "HKQuantityTypeIdentifierAppleSleepingWristTemperature", "degC")
            "HEART_RATE_VARIABILITY", "HRV" ->
                Triple("HEART_RATE_VARIABILITY", "HKQuantityTypeIdentifierHeartRateVariabilitySDNN", "ms")
            "RESPIRATORY_RATE" ->
                Triple("RESPIRATORY_RATE", "HKQuantityTypeIdentifierRespiratoryRate", "count/min")
            "HEIGHT" ->
                Triple("HEIGHT", "HKQuantityTypeIdentifierHeight", "m")
            "BODY_FAT" ->
                Triple("BODY_FAT", "HKQuantityTypeIdentifierBodyFatPercentage", "%")
            "HYDRATION" ->
                Triple("HYDRATION", "HKQuantityTypeIdentifierDietaryWater", "L")
            "BASAL_METABOLIC_RATE" ->
                Triple("BASAL_METABOLIC_RATE", "HKQuantityTypeIdentifierBasalEnergyBurned", "kcal/day")
            "DISTANCE" ->
                Triple("DISTANCE", "HKQuantityTypeIdentifierDistanceWalkingRunning", "m")
            "FLOORS_CLIMBED" ->
                Triple("FLOORS_CLIMBED", "HKQuantityTypeIdentifierFlightsClimbed", "count")
            "WORKOUT", "EXERCISE" ->
                Triple("WORKOUT", "HKCategoryTypeIdentifierWorkout", "min")
            "PLANNED_WORKOUT" ->
                Triple("PLANNED_WORKOUT", "HKCategoryTypeIdentifierWorkout", "min")
            "VO2_MAX" ->
                Triple("VO2_MAX", "HKQuantityTypeIdentifierVO2Max", "mL/kg/min")
            "NUTRITION" ->
                Triple("NUTRITION", "HKQuantityTypeIdentifierDietaryEnergyConsumed", "kcal")
            "WHEELCHAIR_PUSHES" ->
                Triple("WHEELCHAIR_PUSHES", "HKQuantityTypeIdentifierWheelchairPushes", "count")
            "LEAN_BODY_MASS" ->
                Triple("LEAN_BODY_MASS", "HKQuantityTypeIdentifierLeanBodyMass", "kg")
            "BONE_MASS" ->
                Triple("BONE_MASS", "HKQuantityTypeIdentifierBoneMass", "kg")
            "BODY_WATER_MASS" ->
                Triple("BODY_WATER_MASS", "HKQuantityTypeIdentifierBodyWaterMass", "kg")
            "CYCLING_CADENCE", "CYCLING_PEDALING_CADENCE" ->
                Triple("CYCLING_CADENCE", "HKQuantityTypeIdentifierCyclingCadence", "rpm")
            "STEP_CADENCE", "STEPS_CADENCE" ->
                Triple("STEP_CADENCE", "HKQuantityTypeIdentifierStepCount", "count/min")
            "POWER" ->
                Triple("POWER", "HKQuantityTypeIdentifierCyclingPower", "W")
            "SPEED" ->
                Triple("SPEED", "HKQuantityTypeIdentifierWalkingSpeed", "m/s")
            "ELEVATION", "ELEVATION_GAINED" ->
                Triple("ELEVATION", "HKQuantityTypeIdentifierFlightsClimbed", "m")
            "STRESS_SCORE", "STRESS" ->
                Triple("STRESS_SCORE", "HKQuantityTypeIdentifierStressLevel", "score")
            else -> null
        }

        if (mappingResult == null) {
            Log.w(TAG, "Skipping outbox payload for unsupported or unmapped metric type '$rawTypeStr' (clientEntryId=${entity.clientEntryId})")
            return null
        }
        val (typeMapped, hkIdentifierMapped, defaultUnit) = mappingResult

        var value: Double? = null
        if (jsonObj != null) {
            val possibleValueKeys = listOf(
                "value", "val", "mgdl", "bpm", "total", "steps", "percent", "kg", "lbs",
                "asleepMin", "asleep_min", "totalKcal", "total_kcal", "activeKcal", "active_kcal",
                "amount", "reading", "score", "rmssd", "zScore", "z_score", "tempF", "temp_f",
                "tempC", "temp_c", "durMin", "dur_min"
            )
            for (key in possibleValueKeys) {
                val elem = jsonObj.get(key)
                if (elem != null && !elem.isJsonNull && elem.isJsonPrimitive) {
                    try {
                        val v = elem.asDouble
                        if (!v.isNaN() && !v.isInfinite()) {
                            value = v
                            break
                        }
                    } catch (_: Throwable) {}
                }
            }
        }

        if (value == null) {
            Log.w(TAG, "Could not extract numeric value for clientEntryId=${entity.clientEntryId}, payloadJson=${entity.payloadJson}")
            return null
        }

        val isPointInTime = when (typeMapped) {
            "BLOOD_GLUCOSE", "HEART_RATE", "RESTING_HEART_RATE", "SPO2", "WEIGHT", "BLOOD_PRESSURE_SYSTOLIC",
            "BLOOD_PRESSURE_DIASTOLIC", "BODY_TEMPERATURE", "BASAL_BODY_TEMPERATURE", "SKIN_TEMPERATURE",
            "SKIN_TEMPERATURE_DELTA", "HEART_RATE_VARIABILITY", "RESPIRATORY_RATE", "HEIGHT", "BODY_FAT",
            "VO2_MAX", "CYCLING_CADENCE", "STEP_CADENCE", "POWER", "SPEED", "STRESS_SCORE" -> true
            else -> false
        }

        val startIsoStr = parseIsoString(jsonObj, "startDate", "start_date")
        val endIsoStr = parseIsoString(jsonObj, "endDate", "end_date")
        val legacyMeasuredAt = parseIsoString(jsonObj, "measuredAt", "measured_at")

        val startMsFromPayload = parseLongField(jsonObj, "startMs", "start_ms")
        val endMsFromPayload = parseLongField(jsonObj, "endMs", "end_ms")
        val singleMsFromPayload = parseLongField(jsonObj, "timestampMs", "timestamp_ms", "timeMs", "time_ms", "date", "timestamp")
        val durationMsFromPayload = parseLongField(jsonObj, "durationMs", "duration_ms")
            ?: parseLongField(jsonObj, "durationMin", "duration_min")?.let { it * 60_000L }

        val finalStartDate: String
        val finalEndDate: String

        if (isPointInTime) {
            val pointIso = endIsoStr
                ?: startIsoStr
                ?: legacyMeasuredAt
                ?: singleMsFromPayload?.let { formatIso8601Utc(it) }
                ?: formatIso8601Utc(entity.timestampMs)
            finalStartDate = pointIso
            finalEndDate = pointIso
        } else {
            val endIso = endIsoStr
                ?: endMsFromPayload?.let { formatIso8601Utc(it) }
                ?: legacyMeasuredAt
                ?: singleMsFromPayload?.let { formatIso8601Utc(it) }
                ?: formatIso8601Utc(entity.timestampMs)

            val endMs = endMsFromPayload
                ?: singleMsFromPayload
                ?: entity.timestampMs

            val startIso = startIsoStr
                ?: startMsFromPayload?.let { formatIso8601Utc(it) }
                ?: durationMsFromPayload?.let { dur -> formatIso8601Utc(endMs - dur) }
                ?: endIso

            finalStartDate = startIso
            finalEndDate = endIso
        }

        val rawUnit = jsonObj?.get("unit")?.takeIf { !it.isJsonNull }?.asString?.trim()
        val unitStr = defaultUnit ?: rawUnit

        val rawHkId = jsonObj?.get("hkIdentifier")?.takeIf { !it.isJsonNull }?.asString
        val finalHkId = rawHkId ?: hkIdentifierMapped

        val rawId = jsonObj?.get("clientEntryId")?.takeIf { !it.isJsonNull }?.asString
            ?: jsonObj?.get("externalId")?.takeIf { !it.isJsonNull }?.asString
            ?: jsonObj?.get("uuid")?.takeIf { !it.isJsonNull }?.asString
            ?: entity.clientEntryId

        return HealthLogBatchEntryDto(
            type = typeMapped,
            value = value,
            startDate = finalStartDate,
            endDate = finalEndDate,
            measuredAt = finalStartDate,
            unit = unitStr,
            hkIdentifier = finalHkId,
            clientEntryId = rawId,
            externalId = rawId,
            uuid = rawId
        )
    }

    private fun formatZodPath(pathElem: JsonElement?): String {
        if (pathElem == null || pathElem.isJsonNull) return ""
        if (pathElem.isJsonArray) {
            val arr = pathElem.asJsonArray
            val sb = StringBuilder()
            for (i in 0 until arr.size()) {
                val item = arr.get(i)
                if (item.isJsonPrimitive && item.asJsonPrimitive.isNumber) {
                    sb.append("[").append(item.asString).append("]")
                } else {
                    if (sb.isNotEmpty()) sb.append(".")
                    sb.append(item.asString)
                }
            }
            return sb.toString()
        }
        return pathElem.asString
    }

    private fun parseRetryAfterHeaderMs(headerValue: String?): Long {
        if (headerValue.isNullOrBlank()) return 60_000L
        val seconds = headerValue.trim().toLongOrNull()
        return if (seconds != null && seconds > 0L) {
            seconds * 1000L
        } else {
            60_000L
        }
    }

    private fun extractServerErrorMessage(errBody: String, httpCode: Int): String {
        if (errBody.isBlank()) return "HTTP status $httpCode"
        return try {
            val jsonObj = gson.fromJson(errBody, JsonObject::class.java) ?: return errBody.take(200)

            val issuesArr = jsonObj.getAsJsonArray("issues")
                ?: jsonObj.getAsJsonObject("error")?.getAsJsonArray("issues")
                ?: jsonObj.getAsJsonArray("errors")

            if (issuesArr != null && issuesArr.size() > 0) {
                val formatted = mutableListOf<String>()
                for (i in 0 until minOf(issuesArr.size(), 5)) {
                    val elem = issuesArr.get(i)
                    if (elem.isJsonObject) {
                        val obj = elem.asJsonObject
                        val pathStr = formatZodPath(obj.get("path"))
                        val msgStr = obj.get("message")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val codeStr = obj.get("code")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val detailStr = buildString {
                            if (pathStr.isNotBlank()) append("$pathStr: ")
                            if (msgStr.isNotBlank()) append(msgStr)
                            if (codeStr.isNotBlank()) append(" ($codeStr)")
                        }
                        if (detailStr.isNotBlank()) {
                            formatted.add(detailStr)
                        }
                    }
                }
                if (formatted.isNotEmpty()) {
                    return formatted.joinToString("; ")
                }
            }

            jsonObj.get("message")?.takeIf { !it.isJsonNull }?.asString
                ?: jsonObj.get("error")?.takeIf { !it.isJsonNull }?.asString
                ?: jsonObj.get("detail")?.takeIf { !it.isJsonNull }?.asString
                ?: errBody.take(200)
        } catch (_: Throwable) {
            errBody.take(200)
        }
    }

    private suspend fun markFailedAndAuditLog(entity: HealthLogSyncOutboxEntity, errorMsg: String) {
        outboxDao.markFailed(entity.clientEntryId, errorMsg)
        Log.e(
            "HEALTHLOG_AUDIT",
            "Outbox entity marked FAILED [clientEntryId=${entity.clientEntryId}, metricType=${entity.metricType}]: Zod/Error='$errorMsg', RawPayload='${entity.payloadJson}'"
        )
    }

    /**
     * Executes pending outbox sync to the configured HealthLog server in manageable chunks.
     */
    suspend fun syncPendingOutbox(
        chunkSize: Int = 250,
        autoRetryFailed: Boolean = false,
        onProgress: ((syncedTotal: Int, pendingTotal: Int) -> Unit)? = null
    ): HealthLogSyncResult = withContext(Dispatchers.IO) {
        val baseUrl = prefs.healthLogBaseUrl
        val token = prefs.healthLogApiToken.trim()

        if (!prefs.healthLogEnabled) {
            return@withContext HealthLogSyncResult.FatalError("HealthLog sync is disabled in settings.")
        }
        if (baseUrl.isBlank()) {
            return@withContext HealthLogSyncResult.FatalError("HealthLog Base URL is not configured.")
        }

        if (!syncMutex.tryLock()) {
            Log.w(TAG, "syncPendingOutbox skipped: Sync operation already in progress.")
            return@withContext HealthLogSyncResult.Success(0, "Sync operation already in progress.")
        }

        try {
            val purgedTelemetry = outboxDao.deleteUnsupportedDeviceTelemetry()
            if (purgedTelemetry > 0) {
                Log.d(TAG, "Purged $purgedTelemetry unsupported device telemetry metric(s) (DEVICE_CHARGING, DEVICE_OFF_WRIST) from outbox before sync cycle.")
            }
            val purged = outboxDao.deleteLocalOnlyMetrics()
            if (purged > 0) {
                Log.d(TAG, "Purged $purged unsupported local-only metric(s) from outbox before sync cycle.")
            }

            if (autoRetryFailed) {
                val resetCount = outboxDao.resetFailedToPending()
                if (resetCount > 0) {
                    Log.d(TAG, "Auto-reset $resetCount failed items back to PENDING before syncing.")
                }
            }

            enqueueAllHealthConnectRecords()
            enqueueSamsungHealthRecords()
            enqueueWatchVitalsAndRoomData()

            HealthLogClientFactory.setConfiguration(baseUrl, token)
            val service = HealthLogClientFactory.createService()

            val initialPendingCount = outboxDao.getPendingCount()
            if (initialPendingCount == 0) {
                return@withContext HealthLogSyncResult.Success(0, "Outbox queue is empty. All entries are synced.")
            }

            Log.d(TAG, "Starting HealthLog chunked sync. Initial pending: $initialPendingCount, chunkSize: $chunkSize")
            onProgress?.invoke(0, initialPendingCount)

            var totalSyncedThisRun = 0
            var totalFailedThisRun = 0

            while (true) {
                val pendingList = outboxDao.getPendingEntries(chunkSize)
                if (pendingList.isEmpty()) break

                val validPairs = mutableListOf<Pair<HealthLogSyncOutboxEntity, HealthLogEntryDto>>()
                val failedEntities = mutableListOf<HealthLogSyncOutboxEntity>()

                for (entity in pendingList) {
                    val dto = mapToHealthLogEntryDto(entity)
                    if (dto != null) {
                        validPairs.add(Pair(entity, dto))
                    } else {
                        failedEntities.add(entity)
                    }
                }

                if (failedEntities.isNotEmpty()) {
                    failedEntities.forEach { item ->
                        markFailedAndAuditLog(item, "Invalid payload or unsupported metric type '${item.metricType}'")
                    }
                    totalFailedThisRun += failedEntities.size
                }

                if (validPairs.isEmpty()) {
                    if (outboxDao.getPendingCount() == 0) break
                    continue
                }

                val validEntities = validPairs.map { it.first }
                val dtos = validPairs.map { it.second }
                val nowMs = System.currentTimeMillis()

                try {
                    val response = service.postBatch(HealthLogBatchRequest(entries = dtos))

                    if (response.isSuccessful) {
                        outboxDao.markSynced(validEntities.map { it.clientEntryId }, nowMs)
                        prefs.lastHealthLogSyncMs = nowMs
                        totalSyncedThisRun += dtos.size

                        val remaining = outboxDao.getPendingCount()
                        onProgress?.invoke(totalSyncedThisRun, remaining + totalSyncedThisRun)

                        delay(1500L)
                        continue
                    }

                    val code = response.code()
                    val errBody = response.errorBody()?.string() ?: ""
                    Log.e(TAG, "HealthLog API Batch HTTP Error $code: $errBody")
                    val serverErrorMessage = extractServerErrorMessage(errBody, code)

                    // Fallback attempt to single POST /api/measurements if batch endpoint returns 404, 400, or 422
                    if (code == 404 || code == 400 || code == 422) {
                        Log.d(TAG, "Batch endpoint returned HTTP $code, attempting single POST /api/measurements fallback for ${dtos.size} item(s)")
                        var singleSuccessCount = 0
                        val syncedClientIds = mutableListOf<String>()

                        for (i in validPairs.indices) {
                            val entity = validPairs[i].first
                            val dto = validPairs[i].second
                            try {
                                val singleResp = service.postMeasurement(dto)
                                val sCode = singleResp.code()
                                if (sCode == 409) {
                                    Log.w(
                                        "HEALTHLOG_AUDIT",
                                        "HTTP 409 Conflict received for clientEntryId=${entity.clientEntryId}, metricType=${entity.metricType}. Marking SYNCED."
                                    )
                                }
                                if (singleResp.isSuccessful || sCode == 409) {
                                    singleSuccessCount++
                                    syncedClientIds.add(entity.clientEntryId)
                                } else if (sCode == 429) {
                                    val retryAfterHeader = singleResp.headers()["Retry-After"] ?: singleResp.headers()["retry-after"]
                                    val retryAfterMs = parseRetryAfterHeaderMs(retryAfterHeader)
                                    if (syncedClientIds.isNotEmpty()) {
                                        outboxDao.markSynced(syncedClientIds, nowMs)
                                        prefs.lastHealthLogSyncMs = nowMs
                                        totalSyncedThisRun += syncedClientIds.size
                                    }
                                    Log.w(TAG, "Single measurement rate limited (HTTP 429). Retry-After: '$retryAfterHeader', delay: ${retryAfterMs}ms")
                                    return@withContext HealthLogSyncResult.RateLimited(
                                        retryAfterMs = retryAfterMs,
                                        message = "Rate limited on measurement submission (HTTP 429)"
                                    )
                                } else {
                                    val sErr = singleResp.errorBody()?.string() ?: ""
                                    val detailMsg = extractServerErrorMessage(sErr, sCode)
                                    if (sCode == 401 || sCode == 403) {
                                        return@withContext HealthLogSyncResult.FatalError("Invalid or Unauthorized Token (HTTP $sCode)")
                                    }
                                    markFailedAndAuditLog(entity, detailMsg)
                                }
                            } catch (e: Throwable) {
                                Log.e(TAG, "Error posting single measurement for ${entity.clientEntryId}", e)
                                markFailedAndAuditLog(entity, ErrorDescriber.describe(e))
                            }
                        }

                        if (syncedClientIds.isNotEmpty()) {
                            outboxDao.markSynced(syncedClientIds, nowMs)
                            prefs.lastHealthLogSyncMs = nowMs
                            totalSyncedThisRun += syncedClientIds.size
                            val remaining = outboxDao.getPendingCount()
                            onProgress?.invoke(totalSyncedThisRun, remaining + totalSyncedThisRun)
                            if (remaining == 0) break
                            delay(1500L)
                            continue
                        } else {
                            validEntities.forEach { item ->
                                markFailedAndAuditLog(item, serverErrorMessage)
                            }
                            totalFailedThisRun += validEntities.size
                            val msg = if (code == 404) "Endpoint Not Found: $serverErrorMessage" else "Server rejected batch (HTTP $code): $serverErrorMessage"
                            Log.e(TAG, msg)
                            return@withContext HealthLogSyncResult.FatalError(msg)
                        }
                    }

                    when (code) {
                        401, 403 -> {
                            return@withContext HealthLogSyncResult.FatalError("Invalid or Unauthorized Token (HTTP $code): $serverErrorMessage")
                        }
                        409 -> {
                            validEntities.forEach { entity ->
                                Log.w(
                                    "HEALTHLOG_AUDIT",
                                    "HTTP 409 Conflict received for clientEntryId=${entity.clientEntryId}, metricType=${entity.metricType}. Marking SYNCED."
                                )
                            }
                            outboxDao.markSynced(validEntities.map { it.clientEntryId }, nowMs)
                            totalSyncedThisRun += dtos.size
                            delay(1500L)
                            continue
                        }
                        429 -> {
                            val retryAfterHeader = response.headers()["Retry-After"] ?: response.headers()["retry-after"]
                            val retryAfterMs = parseRetryAfterHeaderMs(retryAfterHeader)
                            Log.w(TAG, "HealthLog API rate limited (HTTP 429). Retry-After header: '$retryAfterHeader', delay: ${retryAfterMs}ms")
                            return@withContext HealthLogSyncResult.RateLimited(
                                retryAfterMs = retryAfterMs,
                                message = "Rate limited by HealthLog API (HTTP 429): $serverErrorMessage"
                            )
                        }
                        in 500..599 -> {
                            validEntities.forEach { item ->
                                markFailedAndAuditLog(item, serverErrorMessage)
                            }
                            return@withContext HealthLogSyncResult.TransientError("Server error (HTTP $code): $serverErrorMessage")
                        }
                        else -> {
                            validEntities.forEach { item ->
                                markFailedAndAuditLog(item, serverErrorMessage)
                            }
                            return@withContext HealthLogSyncResult.FatalError("HTTP error $code: $serverErrorMessage")
                        }
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Network exception during HealthLog sync", e)
                    validEntities.forEach { item ->
                        markFailedAndAuditLog(item, ErrorDescriber.describe(e))
                    }
                    return@withContext HealthLogSyncResult.TransientError("Network error: ${ErrorDescriber.describe(e)}")
                }
            }

            val nowMs = System.currentTimeMillis()
            val cutoff = nowMs - (30L * 24 * 3600 * 1000L)
            outboxDao.pruneOldSynced(cutoff)

            val msg = if (totalSyncedThisRun > 0) {
                "Successfully synced $totalSyncedThisRun entry(ies) to HealthLog."
            } else if (totalFailedThisRun > 0) {
                "Processed items. $totalFailedThisRun item(s) failed validation."
            } else {
                "Outbox sync complete. All entries synced."
            }

            Log.d(TAG, msg)
            HealthLogSyncResult.Success(totalSyncedThisRun, msg)
        } finally {
            syncMutex.unlock()
        }
    }

    /**
     * Tests reachability and authentication with the HealthLog API server.
     */
    suspend fun testConnection(baseUrl: String, token: String): HealthLogTestResult = withContext(Dispatchers.IO) {
        val cleanUrl = HealthLogClientFactory.cleanBaseUrl(baseUrl)
        if (cleanUrl.isEmpty()) {
            return@withContext HealthLogTestResult.Error("Please enter a valid Base URL.")
        }

        val trimmedToken = token.trim()
        HealthLogClientFactory.setConfiguration(cleanUrl, trimmedToken)
        val service = HealthLogClientFactory.createService()

        try {
            val response = service.probe(emptyMap())
            val code = response.code()
            when (code) {
                200, 201, 202, 204, 400, 422 -> {
                    HealthLogTestResult.Success("Connected & Authenticated")
                }
                401, 403 -> {
                    HealthLogTestResult.Error("Invalid or Unauthorized Token")
                }
                404 -> {
                    HealthLogTestResult.Error("Endpoint Not Found (Check Base URL)")
                }
                else -> {
                    HealthLogTestResult.Error("Server returned HTTP status $code.")
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Test connection failed", e)
            HealthLogTestResult.Error("Could not connect to server: ${ErrorDescriber.describe(e)}")
        }
    }

    suspend fun getOutboxStats(): HealthLogOutboxStats = withContext(Dispatchers.IO) {
        HealthLogOutboxStats(
            pendingCount = outboxDao.getPendingCount(),
            syncedCount = outboxDao.getSyncedCount(),
            failedCount = outboxDao.getFailedCount(),
            lastSyncedAtMs = outboxDao.getLastSyncedAtMs()
        )
    }
}
