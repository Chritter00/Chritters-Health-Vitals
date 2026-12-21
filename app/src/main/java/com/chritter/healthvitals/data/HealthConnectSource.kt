package com.chritter.healthvitals.data

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.chritter.healthvitals.model.*
import com.google.gson.Gson
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass

import kotlinx.coroutines.withTimeoutOrNull

enum class HcState { OK, UNAVAILABLE, UPDATE_REQUIRED, PERMISSION_REQUIRED }

data class HcStatus(val state: HcState, val detail: String, val backgroundGranted: Boolean)

/** Android Health Connect backend (androidx.health.connect:connect-client). */
class HealthConnectSource(private val context: Context) : HealthSource {

    override val kind = SourceKind.HEALTH_CONNECT

    private val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun status(): HcStatus {
        when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_UNAVAILABLE ->
                return HcStatus(HcState.UNAVAILABLE, "Health Connect is not available on this device.", false)
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                return HcStatus(HcState.UPDATE_REQUIRED, "Health Connect needs an update (Play Store).", false)
        }
        return try {
            val granted = withTimeoutOrNull(3000L) {
                client.permissionController.getGrantedPermissions()
            } ?: emptySet()
            val recordMissing = recordReadPermissions - granted
            val bg = BACKGROUND_PERMISSION in granted
            if (granted.isNotEmpty() && recordMissing.size <= 5) {
                HcStatus(HcState.OK, "All read permissions granted.", bg)
            } else {
                HcStatus(
                    HcState.PERMISSION_REQUIRED,
                    "Missing ${recordMissing.size} of ${recordReadPermissions.size} read permissions.", bg
                )
            }
        } catch (t: Throwable) {
            HcStatus(HcState.UNAVAILABLE, ErrorDescriber.describe(t), false)
        }
    }

    override suspend fun heartSamples(from: Instant, to: Instant): HrRaw? {
        val hrRecs = readAll(HeartRateRecord::class, from, to)
        val restingRecs = runCatching { readAll(RestingHeartRateRecord::class, from, to) }.getOrDefault(emptyList())

        val samples = ArrayList<HrSample>()
        for (r in hrRecs) {
            for (s in r.samples) {
                val bpm = s.beatsPerMinute.toInt()
                if (bpm > 0) samples += HrSample(s.time.toEpochMilli(), bpm, bpm, bpm)
            }
        }
        for (r in restingRecs) {
            val bpm = r.beatsPerMinute.toInt()
            if (bpm > 0) samples += HrSample(r.time.toEpochMilli(), bpm, bpm, bpm)
        }

        val filtered = samples.filter { it.timeMs in from.toEpochMilli()..to.toEpochMilli() }
        if (filtered.isEmpty()) return null

        val latestHr = hrRecs.filter { it.samples.isNotEmpty() }.maxByOrNull { it.endTime }
        val latestResting = restingRecs.maxByOrNull { it.time }
        val origin = when {
            latestHr == null -> latestResting?.metadata?.dataOrigin?.packageName
            latestResting == null -> latestHr.metadata.dataOrigin.packageName
            latestHr.endTime >= latestResting.time -> latestHr.metadata.dataOrigin.packageName
            else -> latestResting.metadata.dataOrigin.packageName
        }

        return HrRaw(filtered.sortedBy { it.timeMs }, SourceTag(kind, origin))
    }

    override suspend fun steps(from: Instant, to: Instant): StepsRaw? {
        // Aggregate across ALL data origins (phone, watch, ...) - no package/device filter.
        val res = client.aggregate(
            AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to))
        )
        val total = res[StepsRecord.COUNT_TOTAL] ?: return null
        val origins = res.dataOrigins.joinToString { it.packageName }.ifEmpty { null }
        return StepsRaw(total, SourceTag(kind, origins))
    }

    suspend fun dailyStepsGroupedByPeriod(
        startOfSevenDaysAgo: LocalDateTime = LocalDate.now().minusDays(6).atStartOfDay(),
        nowLocalDateTime: LocalDateTime = LocalDateTime.now()
    ): Map<LocalDate, Long> {
        return try {
            val request = AggregateGroupByPeriodRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                timeRangeFilter = TimeRangeFilter.between(startOfSevenDaysAgo, nowLocalDateTime),
                timeRangeSlicer = Period.ofDays(1),
                dataOriginFilter = emptySet()
            )
            val response = client.aggregateGroupByPeriod(request)
            val result = mutableMapOf<LocalDate, Long>()
            for (group in response) {
                val date = group.startTime.toLocalDate()
                val count = group.result[StepsRecord.COUNT_TOTAL] ?: 0L
                Log.d("StepTracker", "Bucket date: $date, steps: $count")
                result[date] = count
            }
            result
        } catch (t: Throwable) {
            Log.e("StepTracker", "Error querying Health Connect aggregateGroupByPeriod for steps", t)
            emptyMap()
        }
    }

    override suspend fun sleep(to: Instant): SleepData? {
        val recs = readAll(SleepSessionRecord::class, to.minus(36, ChronoUnit.HOURS), to)
        if (recs.isEmpty()) return null

        val rawSessions = recs.mapNotNull { r ->
            val startMs = r.startTime.toEpochMilli()
            val endMs = r.endTime.toEpochMilli()
            if (endMs <= startMs) return@mapNotNull null

            val rawStages = r.stages.mapNotNull { s ->
                val kind = when (s.stage) {
                    SleepSessionRecord.STAGE_TYPE_AWAKE,
                    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> SleepSessionResolver.StageKind.AWAKE
                    SleepSessionRecord.STAGE_TYPE_LIGHT -> SleepSessionResolver.StageKind.LIGHT
                    SleepSessionRecord.STAGE_TYPE_DEEP -> SleepSessionResolver.StageKind.DEEP
                    SleepSessionRecord.STAGE_TYPE_REM -> SleepSessionResolver.StageKind.REM
                    SleepSessionRecord.STAGE_TYPE_SLEEPING -> SleepSessionResolver.StageKind.SLEEPING
                    else -> null
                } ?: return@mapNotNull null
                SleepSessionResolver.RawStage(
                    startMs = s.startTime.toEpochMilli(),
                    endMs = s.endTime.toEpochMilli(),
                    kind = kind
                )
            }

            SleepSessionResolver.RawSession(
                startMs = startMs,
                endMs = endMs,
                reportedAsleepMin = null,
                stages = rawStages,
                originPackage = r.metadata.dataOrigin.packageName
            )
        }

        val resolved = SleepSessionResolver.resolveLatestEpisode(
            sessions = rawSessions,
            defaultSource = SourceTag(kind, null)
        ) ?: return null

        val epStart = Instant.ofEpochMilli(resolved.startMs)
        val epEnd = Instant.ofEpochMilli(resolved.endMs)

        val sleepingHr = runCatching {
            val hrRecs = readAll(HeartRateRecord::class, epStart, epEnd)
            val samples = hrRecs.flatMap { it.samples }.map { it.beatsPerMinute.toInt() }.filter { it > 0 }
            if (samples.isNotEmpty()) samples.average().toInt() else null
        }.getOrNull()

        val minSpo2 = runCatching {
            val oxRecs = readAll(OxygenSaturationRecord::class, epStart, epEnd)
            if (oxRecs.isNotEmpty()) oxRecs.minOf { it.percentage.value.toFloat() } else null
        }.getOrNull()

        return resolved.copy(
            sleepingHr = sleepingHr,
            minSpo2 = minSpo2
        )
    }

    override suspend fun oxygen(from: Instant, to: Instant): Spo2Data? {
        val recs = readAll(OxygenSaturationRecord::class, from, to)
        if (recs.isEmpty()) return null
        val latest = recs.maxByOrNull { it.time }!!
        val avg = recs.map { it.percentage.value.toFloat() }.average().toFloat()
        return Spo2Data(latest.percentage.value.toFloat(), latest.time.toEpochMilli(), avg, SourceTag(kind, latest.metadata.dataOrigin.packageName))
    }

    override suspend fun calories(from: Instant, to: Instant): CaloriesData? {
        val res = client.aggregate(
            AggregateRequest(
                setOf(TotalCaloriesBurnedRecord.ENERGY_TOTAL, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL),
                TimeRangeFilter.between(from, to)
            )
        )
        val total = res[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories?.toFloat()
        val active = res[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories?.toFloat()
        if (total == null && active == null) return null
        val origins = res.dataOrigins.joinToString { it.packageName }.ifEmpty { null }
        return CaloriesData(total, active, SourceTag(kind, origins))
    }

    override suspend fun weight(from: Instant, to: Instant): WeightData? {
        val recs = readAll(WeightRecord::class, from, to)
        if (recs.isEmpty()) return null
        val latest = recs.maxByOrNull { it.time }!!
        val points = recs.map { WeightPoint(it.time.toEpochMilli(), it.weight.inKilograms.toFloat()) }.sortedBy { it.timeMs }
        return WeightData(
            kg = latest.weight.inKilograms.toFloat(),
            timeMs = latest.time.toEpochMilli(),
            source = SourceTag(kind, latest.metadata.dataOrigin.packageName),
            series = points
        )
    }

    /**
     * Checks whether [WeightRecord] read permission is currently granted in Health Connect.
     */
    suspend fun hasWeightReadPermission(): Boolean {
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
            return false
        }
        val granted = withTimeoutOrNull(3000L) {
            client.permissionController.getGrantedPermissions()
        } ?: return false
        return HealthPermission.getReadPermission(WeightRecord::class) in granted
    }

    /**
     * Returns the epoch-ms timestamp of the most recent Health Connect [WeightRecord],
     * regardless of how old it is (unbounded lookback). Returns null if none exists.
     */
    suspend fun latestWeightTimestampMs(): Long? {
        val resp = client.readRecords(
            ReadRecordsRequest(
                recordType = WeightRecord::class,
                timeRangeFilter = TimeRangeFilter.before(Instant.now()),
                ascendingOrder = false,
                pageSize = 1
            )
        )
        return resp.records.firstOrNull()?.time?.toEpochMilli()
    }

    private suspend fun <T : Record> readAll(
        type: KClass<T>, from: Instant, to: Instant, maxPages: Int = 10
    ): List<T> {
        val out = ArrayList<T>()
        var token: String? = null
        var pages = 0
        do {
            val req = if (token == null) {
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(from, to),
                    ascendingOrder = true,
                    pageSize = 250
                )
            } else {
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(from, to),
                    pageSize = 250,
                    pageToken = token
                )
            }
            val resp = client.readRecords(req)
            out += resp.records
            token = resp.pageToken
            pages++
        } while (token != null && pages < maxPages)
        return out
    }

    /**
     * Queries HeartRateRecord and RestingHeartRateRecord for the given time range,
     * filtering out samples recorded during active workouts (ExerciseSessionRecord)
     * or high-step intervals so only quiet resting heart rates are returned.
     */
    suspend fun fetchHistoricalRestingHeartRates(
        from: Instant,
        to: Instant
    ): List<Pair<Long, Int>> {
        // 1. Query ExerciseSessionRecord for workout intervals
        val workouts = runCatching { readAll(ExerciseSessionRecord::class, from, to) }.getOrDefault(emptyList())
        val workoutRanges = workouts.map { it.startTime.toEpochMilli()..it.endTime.toEpochMilli() }

        // 2. Query StepsRecord for high-step intervals (cadence >= 30 steps/min or count >= 30 steps)
        val stepsRecs = runCatching { readAll(StepsRecord::class, from, to) }.getOrDefault(emptyList())
        val highStepRanges = mutableListOf<LongRange>()
        for (stepRec in stepsRecs) {
            val startMs = stepRec.startTime.toEpochMilli()
            val endMs = stepRec.endTime.toEpochMilli()
            val durationMinutes = (endMs - startMs) / 60000.0
            val count = stepRec.count
            val isHighStep = if (durationMinutes > 0.0) {
                (count / durationMinutes) >= 30.0 || count >= 50
            } else {
                count >= 30
            }
            if (isHighStep) {
                highStepRanges.add(startMs..(endMs + 120_000L))
            }
        }

        fun isQuietRestingTime(timeMs: Long): Boolean {
            for (w in workoutRanges) {
                if (timeMs in w) return false
            }
            for (s in highStepRanges) {
                if (timeMs in s) return false
            }
            return true
        }

        val quietSamples = mutableListOf<Pair<Long, Int>>()

        // 3. HeartRateRecord samples
        val hrRecs = runCatching { readAll(HeartRateRecord::class, from, to) }.getOrDefault(emptyList())
        for (r in hrRecs) {
            for (s in r.samples) {
                val timeMs = s.time.toEpochMilli()
                val bpm = s.beatsPerMinute.toInt()
                if (bpm in 35..180 && isQuietRestingTime(timeMs)) {
                    quietSamples.add(timeMs to bpm)
                }
            }
        }

        // 4. RestingHeartRateRecord samples
        val restingRecs = runCatching { readAll(RestingHeartRateRecord::class, from, to) }.getOrDefault(emptyList())
        for (r in restingRecs) {
            val timeMs = r.time.toEpochMilli()
            val bpm = r.beatsPerMinute.toInt()
            if (bpm in 35..180 && isQuietRestingTime(timeMs)) {
                quietSamples.add(timeMs to bpm)
            }
        }

        return quietSamples.sortedBy { it.first }
    }

    /**
     * Reads all available Health Connect record types that permission is granted for,
     * and converts them into HealthLog outbox entities.
     */
    suspend fun fetchAllReadEntities(from: Instant, to: Instant, gson: Gson): List<HealthLogSyncOutboxEntity> {
        val entities = mutableListOf<HealthLogSyncOutboxEntity>()
        val isoFormatter = DateTimeFormatter.ISO_INSTANT

        fun formatIso(timeMs: Long): String = isoFormatter.format(Instant.ofEpochMilli(timeMs))

        fun addDto(
            type: String,
            value: Double,
            startTimeMs: Long,
            endTimeMs: Long,
            unit: String,
            hkId: String,
            idPrefix: String
        ) {
            if (isLocalOnlyMetric(type)) return
            val startIso = formatIso(startTimeMs)
            val endIso = formatIso(endTimeMs)
            val entryId = "hc_${idPrefix}_${startTimeMs}_${endTimeMs}"
            val dto = HealthLogBatchEntryDto(
                type = type,
                value = value,
                startDate = startIso,
                endDate = endIso,
                measuredAt = startIso,
                unit = unit,
                hkIdentifier = hkId,
                clientEntryId = entryId,
                externalId = entryId,
                uuid = entryId
            )
            entities += HealthLogSyncOutboxEntity(
                clientEntryId = entryId,
                metricType = type,
                timestampMs = endTimeMs,
                payloadJson = gson.toJson(dto)
            )
        }

        runCatching {
            readAll(HeartRateRecord::class, from, to).forEach { rec ->
                rec.samples.forEach { s ->
                    addDto("HEART_RATE", s.beatsPerMinute.toDouble(), s.time.toEpochMilli(), s.time.toEpochMilli(), "count/min", "HKQuantityTypeIdentifierHeartRate", "hr")
                }
            }
        }

        runCatching {
            readAll(RestingHeartRateRecord::class, from, to).forEach { r ->
                addDto("RESTING_HEART_RATE", r.beatsPerMinute.toDouble(), r.time.toEpochMilli(), r.time.toEpochMilli(), "count/min", "HKQuantityTypeIdentifierRestingHeartRate", "rhr")
            }
        }

        runCatching {
            readAll(StepsRecord::class, from, to).forEach { r ->
                addDto("STEPS", r.count.toDouble(), r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "count", "HKQuantityTypeIdentifierStepCount", "steps")
            }
        }

        runCatching {
            readAll(SleepSessionRecord::class, from, to).forEach { r ->
                val durMin = Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                if (durMin > 0) {
                    addDto("SLEEP", durMin, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "min", "HKCategoryTypeIdentifierSleepAnalysis", "sleep")
                }
            }
        }

        runCatching {
            readAll(OxygenSaturationRecord::class, from, to).forEach { r ->
                addDto("SPO2", r.percentage.value.toDouble(), r.time.toEpochMilli(), r.time.toEpochMilli(), "%", "HKQuantityTypeIdentifierOxygenSaturation", "spo2")
            }
        }

        runCatching {
            readAll(TotalCaloriesBurnedRecord::class, from, to).forEach { r ->
                addDto("TOTAL_CALORIES", r.energy.inKilocalories, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "kcal", "HKQuantityTypeIdentifierActiveEnergyBurned", "tot_cal")
            }
        }

        runCatching {
            readAll(ActiveCaloriesBurnedRecord::class, from, to).forEach { r ->
                addDto("ACTIVE_CALORIES", r.energy.inKilocalories, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "kcal", "HKQuantityTypeIdentifierActiveEnergyBurned", "act_cal")
            }
        }

        runCatching {
            readAll(WeightRecord::class, from, to).forEach { r ->
                addDto("WEIGHT", r.weight.inKilograms, r.time.toEpochMilli(), r.time.toEpochMilli(), "kg", "HKQuantityTypeIdentifierBodyMass", "wt")
            }
        }

        runCatching {
            readAll(BloodGlucoseRecord::class, from, to).forEach { r ->
                addDto("BLOOD_GLUCOSE", r.level.inMilligramsPerDeciliter, r.time.toEpochMilli(), r.time.toEpochMilli(), "mg/dL", "HKQuantityTypeIdentifierBloodGlucose", "bg")
            }
        }

        runCatching {
            readAll(BloodPressureRecord::class, from, to).forEach { r ->
                addDto("BLOOD_PRESSURE_SYSTOLIC", r.systolic.inMillimetersOfMercury, r.time.toEpochMilli(), r.time.toEpochMilli(), "mmHg", "HKQuantityTypeIdentifierBloodPressureSystolic", "bp_sys")
                addDto("BLOOD_PRESSURE_DIASTOLIC", r.diastolic.inMillimetersOfMercury, r.time.toEpochMilli(), r.time.toEpochMilli(), "mmHg", "HKQuantityTypeIdentifierBloodPressureDiastolic", "bp_dia")
            }
        }

        runCatching {
            readAll(BodyTemperatureRecord::class, from, to).forEach { r ->
                addDto("BODY_TEMPERATURE", r.temperature.inCelsius, r.time.toEpochMilli(), r.time.toEpochMilli(), "degC", "HKQuantityTypeIdentifierBodyTemperature", "bt")
            }
        }

        runCatching {
            readAll(BasalBodyTemperatureRecord::class, from, to).forEach { r ->
                addDto("BASAL_BODY_TEMPERATURE", r.temperature.inCelsius, r.time.toEpochMilli(), r.time.toEpochMilli(), "degC", "HKQuantityTypeIdentifierBasalBodyTemperature", "bbt")
            }
        }

        runCatching {
            readAll(HeartRateVariabilityRmssdRecord::class, from, to).forEach { r ->
                addDto("HEART_RATE_VARIABILITY", r.heartRateVariabilityMillis, r.time.toEpochMilli(), r.time.toEpochMilli(), "ms", "HKQuantityTypeIdentifierHeartRateVariabilitySDNN", "hrv")
            }
        }

        runCatching {
            readAll(RespiratoryRateRecord::class, from, to).forEach { r ->
                addDto("RESPIRATORY_RATE", r.rate, r.time.toEpochMilli(), r.time.toEpochMilli(), "count/min", "HKQuantityTypeIdentifierRespiratoryRate", "rr")
            }
        }

        runCatching {
            readAll(HeightRecord::class, from, to).forEach { r ->
                addDto("HEIGHT", r.height.inMeters, r.time.toEpochMilli(), r.time.toEpochMilli(), "m", "HKQuantityTypeIdentifierHeight", "height")
            }
        }

        runCatching {
            readAll(BodyFatRecord::class, from, to).forEach { r ->
                addDto("BODY_FAT", r.percentage.value.toDouble(), r.time.toEpochMilli(), r.time.toEpochMilli(), "%", "HKQuantityTypeIdentifierBodyFatPercentage", "body_fat")
            }
        }

        runCatching {
            readAll(HydrationRecord::class, from, to).forEach { r ->
                addDto("HYDRATION", r.volume.inLiters, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "L", "HKQuantityTypeIdentifierDietaryWater", "hydration")
            }
        }

        runCatching {
            readAll(BasalMetabolicRateRecord::class, from, to).forEach { r ->
                addDto("BASAL_METABOLIC_RATE", r.basalMetabolicRate.inKilocaloriesPerDay, r.time.toEpochMilli(), r.time.toEpochMilli(), "kcal/day", "HKQuantityTypeIdentifierBasalEnergyBurned", "bmr")
            }
        }

        runCatching {
            readAll(DistanceRecord::class, from, to).forEach { r ->
                addDto("DISTANCE", r.distance.inMeters, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "m", "HKQuantityTypeIdentifierDistanceWalkingRunning", "dist")
            }
        }

        runCatching {
            readAll(FloorsClimbedRecord::class, from, to).forEach { r ->
                addDto("FLOORS_CLIMBED", r.floors.toDouble(), r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "count", "HKQuantityTypeIdentifierFlightsClimbed", "floors")
            }
        }

        runCatching {
            readAll(ExerciseSessionRecord::class, from, to).forEach { r ->
                val durMin = Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                addDto("WORKOUT", durMin, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "min", "HKCategoryTypeIdentifierWorkout", "exercise")
            }
        }

        runCatching {
            readAll(Vo2MaxRecord::class, from, to).forEach { r ->
                addDto("VO2_MAX", r.vo2MillilitersPerMinuteKilogram, r.time.toEpochMilli(), r.time.toEpochMilli(), "mL/kg/min", "HKQuantityTypeIdentifierVO2Max", "vo2")
            }
        }

        runCatching {
            readAll(NutritionRecord::class, from, to).forEach { r ->
                val kcal = r.energy?.inKilocalories ?: 0.0
                addDto("NUTRITION", kcal, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "kcal", "HKQuantityTypeIdentifierDietaryEnergyConsumed", "nutrition")
            }
        }

        runCatching {
            readAll(WheelchairPushesRecord::class, from, to).forEach { r ->
                addDto("WHEELCHAIR_PUSHES", r.count.toDouble(), r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "count", "HKQuantityTypeIdentifierWheelchairPushes", "pushes")
            }
        }

        runCatching {
            readAll(LeanBodyMassRecord::class, from, to).forEach { r ->
                addDto("LEAN_BODY_MASS", r.mass.inKilograms, r.time.toEpochMilli(), r.time.toEpochMilli(), "kg", "HKQuantityTypeIdentifierLeanBodyMass", "lean_mass")
            }
        }

        runCatching {
            readAll(BoneMassRecord::class, from, to).forEach { r ->
                addDto("BONE_MASS", r.mass.inKilograms, r.time.toEpochMilli(), r.time.toEpochMilli(), "kg", "HKQuantityTypeIdentifierBoneMass", "bone_mass")
            }
        }

        runCatching {
            readAll(BodyWaterMassRecord::class, from, to).forEach { r ->
                addDto("BODY_WATER_MASS", r.mass.inKilograms, r.time.toEpochMilli(), r.time.toEpochMilli(), "kg", "HKQuantityTypeIdentifierBodyWaterMass", "water_mass")
            }
        }

        runCatching {
            readAll(SkinTemperatureRecord::class, from, to).forEach { r ->
                r.baseline?.let { b ->
                    addDto("SKIN_TEMPERATURE", b.inCelsius, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "degC", "HKQuantityTypeIdentifierBodyTemperature", "skin_temp")
                }
                r.deltas.forEach { d ->
                    addDto("SKIN_TEMPERATURE_DELTA", d.delta.inCelsius, d.time.toEpochMilli(), d.time.toEpochMilli(), "degC", "HKQuantityTypeIdentifierAppleSleepingWristTemperature", "skin_temp_delta")
                }
            }
        }

        runCatching {
            readAll(CyclingPedalingCadenceRecord::class, from, to).forEach { r ->
                r.samples.forEach { s ->
                    addDto("CYCLING_CADENCE", s.revolutionsPerMinute, s.time.toEpochMilli(), s.time.toEpochMilli(), "rpm", "HKQuantityTypeIdentifierCyclingCadence", "cycling_cadence")
                }
            }
        }

        runCatching {
            readAll(StepsCadenceRecord::class, from, to).forEach { r ->
                r.samples.forEach { s ->
                    addDto("STEP_CADENCE", s.rate, s.time.toEpochMilli(), s.time.toEpochMilli(), "count/min", "HKQuantityTypeIdentifierStepCount", "step_cadence")
                }
            }
        }

        runCatching {
            readAll(PowerRecord::class, from, to).forEach { r ->
                r.samples.forEach { s ->
                    addDto("POWER", s.power.inWatts, s.time.toEpochMilli(), s.time.toEpochMilli(), "W", "HKQuantityTypeIdentifierCyclingPower", "power")
                }
            }
        }

        runCatching {
            readAll(SpeedRecord::class, from, to).forEach { r ->
                r.samples.forEach { s ->
                    addDto("SPEED", s.speed.inMetersPerSecond, s.time.toEpochMilli(), s.time.toEpochMilli(), "m/s", "HKQuantityTypeIdentifierWalkingSpeed", "speed")
                }
            }
        }

        runCatching {
            readAll(ElevationGainedRecord::class, from, to).forEach { r ->
                addDto("ELEVATION", r.elevation.inMeters, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "m", "HKQuantityTypeIdentifierFlightsClimbed", "elevation")
            }
        }

        runCatching {
            readAll(PlannedExerciseSessionRecord::class, from, to).forEach { r ->
                val durMin = Duration.between(r.startTime, r.endTime).toMinutes().toDouble()
                addDto("PLANNED_WORKOUT", durMin, r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), "min", "HKCategoryTypeIdentifierWorkout", "planned_workout")
            }
        }

        return entities
    }

    companion object {
        const val BACKGROUND_PERMISSION = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

        val readPermissions: Set<String> = setOf(
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(BasalBodyTemperatureRecord::class),
            HealthPermission.getReadPermission(BasalMetabolicRateRecord::class),
            HealthPermission.getReadPermission(BloodGlucoseRecord::class),
            HealthPermission.getReadPermission(BloodPressureRecord::class),
            HealthPermission.getReadPermission(BodyFatRecord::class),
            HealthPermission.getReadPermission(BodyTemperatureRecord::class),
            HealthPermission.getReadPermission(BodyWaterMassRecord::class),
            HealthPermission.getReadPermission(BoneMassRecord::class),
            HealthPermission.getReadPermission(CervicalMucusRecord::class),
            HealthPermission.getReadPermission(CyclingPedalingCadenceRecord::class),
            HealthPermission.getReadPermission(DistanceRecord::class),
            HealthPermission.getReadPermission(ElevationGainedRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
            HealthPermission.getReadPermission(FloorsClimbedRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
            HealthPermission.getReadPermission(HeightRecord::class),
            HealthPermission.getReadPermission(HydrationRecord::class),
            HealthPermission.getReadPermission(IntermenstrualBleedingRecord::class),
            HealthPermission.getReadPermission(LeanBodyMassRecord::class),
            HealthPermission.getReadPermission(MenstruationFlowRecord::class),
            HealthPermission.getReadPermission(MenstruationPeriodRecord::class),
            HealthPermission.getReadPermission(NutritionRecord::class),
            HealthPermission.getReadPermission(OvulationTestRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
            HealthPermission.getReadPermission(PlannedExerciseSessionRecord::class),
            HealthPermission.getReadPermission(PowerRecord::class),
            HealthPermission.getReadPermission(RespiratoryRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(SexualActivityRecord::class),
            HealthPermission.getReadPermission(SkinTemperatureRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(SpeedRecord::class),
            HealthPermission.getReadPermission(StepsCadenceRecord::class),
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(Vo2MaxRecord::class),
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(WheelchairPushesRecord::class),
            BACKGROUND_PERMISSION,
            "android.permission.health.READ_HEALTH_DATA_HISTORY"
        )

        val recordReadPermissions: Set<String> by lazy {
            readPermissions.filter { it != BACKGROUND_PERMISSION && it != "android.permission.health.READ_HEALTH_DATA_HISTORY" }.toSet()
        }
    }
}
