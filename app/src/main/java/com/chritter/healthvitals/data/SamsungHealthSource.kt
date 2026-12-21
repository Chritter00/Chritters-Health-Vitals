package com.chritter.healthvitals.data

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import com.chritter.healthvitals.model.*
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.error.ResolvablePlatformException
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.LocalDateFilter
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import com.samsung.android.sdk.health.data.request.LocalTimeGroup
import com.samsung.android.sdk.health.data.request.LocalTimeGroupUnit
import com.samsung.android.sdk.health.data.request.Ordering
import com.samsung.android.sdk.health.data.request.ReadDataRequest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import com.google.gson.Gson
import kotlin.math.roundToInt

enum class SamsungState {
    OK, NOT_INSTALLED, NEEDS_UPDATE, DISABLED, PERMISSION_REQUIRED,
    DEVELOPER_MODE, NEEDS_RESOLUTION, ERROR
}

data class SamsungStatus(val state: SamsungState, val detail: String)

data class EnergyScoreResult(
    val latestScore: Int?,
    val readinessLabel: String,
    val history7Days: List<DailyEnergyScore>
)

fun getReadinessLabel(score: Int?): String = when {
    score == null -> ""
    score >= 80 -> "Optimal"
    score >= 70 -> "Good"
    score >= 60 -> "Fair"
    else -> "Low"
}

/** Samsung Health Data SDK 1.1.0 backend. */
class SamsungHealthSource(private val context: Context) : HealthSource {

    override val kind = SourceKind.SAMSUNG

    private val store: HealthDataStore by lazy { HealthDataService.getStore(context) }

    // ---- Status / permissions -------------------------------------------------------------

    fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHEALTH_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    suspend fun status(): SamsungStatus {
        if (!isInstalled()) return SamsungStatus(SamsungState.NOT_INSTALLED, "Samsung Health is not installed.")
        return try {
            val granted = store.getGrantedPermissions(requiredPermissions)
            val missing = requiredPermissions.filterNot { it in granted }
            if (missing.isEmpty()) SamsungStatus(SamsungState.OK, "Connected, all read permissions granted.")
            else SamsungStatus(
                SamsungState.PERMISSION_REQUIRED,
                "Missing: " + missing.joinToString { it.dataType.name }
            )
        } catch (t: Throwable) {
            classify(t)
        }
    }

    /** Shows Samsung Health's permission sheet. Must be called with a foreground Activity. */
    suspend fun requestPermissions(activity: Activity): Set<Permission> =
        store.requestPermissions(requiredPermissions, activity)

    // ---- Energy Score ----------------------------------------------------------------------

    suspend fun hasEnergyScorePermission(): Boolean = try {
        val permission = Permission.of(DataTypes.ENERGY_SCORE, AccessType.READ)
        val granted = store.getGrantedPermissions(setOf(permission))
        granted.contains(permission)
    } catch (t: Throwable) {
        false
    }

    suspend fun requestEnergyScorePermission(activity: Activity): Boolean = try {
        val permission = Permission.of(DataTypes.ENERGY_SCORE, AccessType.READ)
        val granted = store.requestPermissions(setOf(permission), activity)
        granted.contains(permission)
    } catch (t: Throwable) {
        false
    }

    suspend fun getEnergyScoreData(): EnergyScoreResult {
        val localZone = ZoneId.systemDefault()
        val today = LocalDate.now(localZone)
        val last7Dates = (6 downTo 0).map { today.minusDays(it.toLong()) }
        val emptyResult = EnergyScoreResult(
            latestScore = null,
            readinessLabel = "",
            history7Days = last7Dates.map { DailyEnergyScore(it, null) }
        )

        if (!hasEnergyScorePermission()) return emptyResult

        return try {
            val filter = LocalDateFilter.of(today.minusDays(6), today.plusDays(1))
            val request = DataTypes.ENERGY_SCORE.readDataRequestBuilder
                .setLocalDateFilter(filter)
                .setOrdering(Ordering.ASC)
                .build()
            val response = store.readData(request)

            val scoresByDate = mutableMapOf<LocalDate, Int>()
            for (point in response.dataList) {
                val date = try {
                    point.startTime.atZone(ZoneOffset.UTC).toLocalDate()
                } catch (e: Exception) {
                    point.startTime.atZone(ZoneOffset.UTC).toLocalDate()
                }
                val valScore = point.getValue(DataType.EnergyScoreType.ENERGY_SCORE)?.toInt()?.coerceIn(0, 100)
                if (valScore != null) {
                    scoresByDate[date] = valScore
                }
            }

            val history7Days = last7Dates.map { d ->
                DailyEnergyScore(d, scoresByDate[d])
            }

            val latestScore = response.dataList
                .sortedByDescending { it.startTime }
                .mapNotNull { p -> p.getValue(DataType.EnergyScoreType.ENERGY_SCORE)?.toInt()?.coerceIn(0, 100) }
                .firstOrNull()
                ?: history7Days.mapNotNull { it.score }.lastOrNull()

            val label = getReadinessLabel(latestScore)

            val res = EnergyScoreResult(
                latestScore = latestScore,
                readinessLabel = label,
                history7Days = history7Days
            )
            runCatching { HealthLogSyncManager.getInstance(context).enqueueEnergyScores(history7Days) }
            res
        } catch (t: Throwable) {
            emptyResult
        }
    }

    suspend fun getLatestEnergyScore(): EnergyScoreResult = getEnergyScoreData()

    /**
     * Reads all available Samsung Health records (Energy Score, HR, Sleep, SpO2, Weight)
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
            hkId: String?,
            idPrefix: String
        ) {
            if (isLocalOnlyMetric(type)) return
            val startIso = formatIso(startTimeMs)
            val endIso = formatIso(endTimeMs)
            val entryId = "sh_${idPrefix}_${startTimeMs}_${endTimeMs}"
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

        // 1. Energy Score data points (Skipped: ENERGY_SCORE is unsupported by HealthLog REST API measurements endpoint)

        // 2. Heart Rate historical samples
        runCatching {
            readAll({ DataTypes.HEART_RATE.readDataRequestBuilder }, from, to).forEach { p ->
                val series = p.getValue(DataType.HeartRateType.SERIES_DATA)
                if (!series.isNullOrEmpty()) {
                    series.forEach {
                        val bpm = it.heartRate.toDouble()
                        if (bpm > 0) {
                            addDto("HEART_RATE", bpm, it.startTime.toEpochMilli(), it.startTime.toEpochMilli(), "count/min", "HKQuantityTypeIdentifierHeartRate", "hr")
                        }
                    }
                } else {
                    p.getValue(DataType.HeartRateType.HEART_RATE)?.toDouble()?.let { bpm ->
                        if (bpm > 0) {
                            addDto("HEART_RATE", bpm, p.startTime.toEpochMilli(), p.startTime.toEpochMilli(), "count/min", "HKQuantityTypeIdentifierHeartRate", "hr")
                        }
                    }
                }
            }
        }

        // 3. Sleep sessions
        runCatching {
            readAll({ DataTypes.SLEEP.readDataRequestBuilder }, from, to).forEach { p ->
                val startMs = p.startTime.toEpochMilli()
                val endMs = (p.endTime ?: p.startTime).toEpochMilli()
                val durationMin = (endMs - startMs) / 60000.0
                if (durationMin > 0) {
                    addDto("SLEEP", durationMin, startMs, endMs, "min", "HKCategoryTypeIdentifierSleepAnalysis", "sleep")
                }
            }
        }

        // 4. Blood oxygen (SpO2)
        runCatching {
            readAll({ DataTypes.BLOOD_OXYGEN.readDataRequestBuilder }, from, to).forEach { p ->
                val series = p.getValue(DataType.BloodOxygenType.SERIES_DATA)
                if (!series.isNullOrEmpty()) {
                    series.forEach {
                        val v = (if (it.oxygenSaturation <= 1.0f) it.oxygenSaturation * 100f else it.oxygenSaturation).toDouble()
                        addDto("SPO2", v, it.startTime.toEpochMilli(), it.startTime.toEpochMilli(), "%", "HKQuantityTypeIdentifierOxygenSaturation", "spo2")
                    }
                } else {
                    p.getValue(DataType.BloodOxygenType.OXYGEN_SATURATION)?.toDouble()?.let { rawV ->
                        val v = if (rawV <= 1.0) rawV * 100.0 else rawV
                        addDto("SPO2", v, p.startTime.toEpochMilli(), p.startTime.toEpochMilli(), "%", "HKQuantityTypeIdentifierOxygenSaturation", "spo2")
                    }
                }
            }
        }

        // 5. Weight (Body composition)
        runCatching {
            readAll({ DataTypes.BODY_COMPOSITION.readDataRequestBuilder }, from.minus(30, ChronoUnit.DAYS), to).forEach { p ->
                p.getValue(DataType.BodyCompositionType.WEIGHT)?.toDouble()?.let { wt ->
                    val timeMs = p.startTime.toEpochMilli()
                    addDto("WEIGHT", wt, timeMs, timeMs, "kg", "HKQuantityTypeIdentifierBodyMass", "weight")
                }
            }
        }

        return entities
    }

    // ---- Reads -----------------------------------------------------------------------------

    override suspend fun heartSamples(from: Instant, to: Instant): HrRaw? {
        val points = readAll({ DataTypes.HEART_RATE.readDataRequestBuilder }, from, to)
        val out = ArrayList<HrSample>()
        var origin: String? = null
        for (p in points) {
            val series = p.getValue(DataType.HeartRateType.SERIES_DATA)
            if (!series.isNullOrEmpty()) {
                series.forEach {
                    val s = hr(it.startTime.toEpochMilli(), it.heartRate, it.min, it.max)
                    if (s.bpm > 0) out += s
                }
            } else {
                p.getValue(DataType.HeartRateType.HEART_RATE)?.let {
                    val s = hr(
                        p.startTime.toEpochMilli(), it,
                        p.getValue(DataType.HeartRateType.MIN_HEART_RATE) ?: it,
                        p.getValue(DataType.HeartRateType.MAX_HEART_RATE) ?: it
                    )
                    if (s.bpm > 0) out += s
                }
            }
            origin = p.dataSource?.appId ?: origin
        }
        if (out.isEmpty()) return null
        return HrRaw(out.sortedBy { it.timeMs }, SourceTag(kind, origin ?: SHEALTH_PACKAGE))
    }

    override suspend fun steps(from: Instant, to: Instant): StepsRaw? {
        val req = DataType.StepsType.TOTAL.requestBuilder
            .setLocalTimeFilterWithGroup(localFilter(from, to), LocalTimeGroup.of(LocalTimeGroupUnit.DAILY, 1))
            .build()
        val resp = store.aggregateData(req)
        if (resp.dataList.isEmpty()) return null
        val total = resp.dataList.sumOf { it.value ?: 0L }
        // Platform-level aggregate (all Samsung Health sources, de-duplicated by Samsung Health).
        return StepsRaw(total, SourceTag(kind, SHEALTH_PACKAGE))
    }

    override suspend fun sleep(to: Instant): SleepData? {
        val points = readAll({ DataTypes.SLEEP.readDataRequestBuilder }, to.minus(36, ChronoUnit.HOURS), to)
        if (points.isEmpty()) return null

        val rawSessions = points.mapNotNull { point ->
            val startMs = point.startTime.toEpochMilli()
            val endMs = (point.endTime ?: point.startTime).toEpochMilli()
            if (endMs <= startMs) return@mapNotNull null

            val rawStages = (point.getValue(DataType.SleepType.SESSIONS) ?: emptyList())
                .flatMap { it.stages.orEmpty() }
                .mapNotNull { s ->
                    val kind = when (s.stage) {
                        DataType.SleepType.StageType.AWAKE -> SleepSessionResolver.StageKind.AWAKE
                        DataType.SleepType.StageType.LIGHT -> SleepSessionResolver.StageKind.LIGHT
                        DataType.SleepType.StageType.DEEP -> SleepSessionResolver.StageKind.DEEP
                        DataType.SleepType.StageType.REM -> SleepSessionResolver.StageKind.REM
                        else -> null
                    } ?: return@mapNotNull null
                    SleepSessionResolver.RawStage(
                        startMs = s.startTime.toEpochMilli(),
                        endMs = s.endTime.toEpochMilli(),
                        kind = kind
                    )
                }

            val reportedMin = point.getValue(DataType.SleepType.DURATION)?.toMinutes()
            SleepSessionResolver.RawSession(
                startMs = startMs,
                endMs = endMs,
                reportedAsleepMin = reportedMin,
                stages = rawStages,
                originPackage = point.dataSource?.appId ?: SHEALTH_PACKAGE
            )
        }

        return SleepSessionResolver.resolveLatestEpisode(
            sessions = rawSessions,
            defaultSource = SourceTag(kind, SHEALTH_PACKAGE)
        )
    }

    override suspend fun oxygen(from: Instant, to: Instant): Spo2Data? {
        val points = readAll({ DataTypes.BLOOD_OXYGEN.readDataRequestBuilder }, from, to)
        var bestT = Long.MIN_VALUE
        var bestV = 0f
        var origin: String? = null
        val values = ArrayList<Float>()
        for (p in points) {
            val series = p.getValue(DataType.BloodOxygenType.SERIES_DATA)
            if (!series.isNullOrEmpty()) {
                series.forEach {
                    val v = if (it.oxygenSaturation <= 1.0f) it.oxygenSaturation * 100f else it.oxygenSaturation
                    values += v
                    if (it.startTime.toEpochMilli() > bestT) { bestT = it.startTime.toEpochMilli(); bestV = v; origin = p.dataSource?.appId }
                }
            } else {
                p.getValue(DataType.BloodOxygenType.OXYGEN_SATURATION)?.let { rawV ->
                    val v = if (rawV <= 1.0f) rawV * 100f else rawV
                    values += v
                    if (p.startTime.toEpochMilli() > bestT) { bestT = p.startTime.toEpochMilli(); bestV = v; origin = p.dataSource?.appId }
                }
            }
        }
        if (bestT == Long.MIN_VALUE) return null
        val avg = if (values.isNotEmpty()) values.average().toFloat() else null
        return Spo2Data(bestV, bestT, avgPercent = avg, source = SourceTag(kind, origin ?: SHEALTH_PACKAGE))
    }

    override suspend fun calories(from: Instant, to: Instant): CaloriesData? {
        val filter = localFilter(from, to)
        val group = LocalTimeGroup.of(LocalTimeGroupUnit.DAILY, 1)
        val total = store.aggregateData(
            DataType.ActivitySummaryType.TOTAL_CALORIES_BURNED.requestBuilder
                .setLocalTimeFilterWithGroup(filter, group).build()
        ).dataList.sumOf { (it.value ?: 0f).toDouble() }.toFloat()
        val active = runCatching {
            store.aggregateData(
                DataType.ActivitySummaryType.TOTAL_ACTIVE_CALORIES_BURNED.requestBuilder
                    .setLocalTimeFilterWithGroup(filter, group).build()
            ).dataList.sumOf { (it.value ?: 0f).toDouble() }.toFloat()
        }.getOrNull()
        if (total <= 0f && (active == null || active <= 0f)) return null
        return CaloriesData(total.takeIf { it > 0f }, active?.takeIf { it > 0f }, SourceTag(kind, SHEALTH_PACKAGE))
    }

    override suspend fun weight(from: Instant, to: Instant): WeightData? {
        val points = readAll({ DataTypes.BODY_COMPOSITION.readDataRequestBuilder }, from.minus(30, ChronoUnit.DAYS), to)
        val latest = points.maxByOrNull { it.startTime } ?: return null
        val wt = latest.getValue(DataType.BodyCompositionType.WEIGHT) ?: return null
        val series = points.mapNotNull { p ->
            val w = p.getValue(DataType.BodyCompositionType.WEIGHT) ?: return@mapNotNull null
            WeightPoint(p.startTime.toEpochMilli(), w)
        }.sortedBy { it.timeMs }
        return WeightData(
            kg = wt,
            timeMs = latest.startTime.toEpochMilli(),
            source = SourceTag(kind, latest.dataSource?.appId ?: SHEALTH_PACKAGE),
            series = series
        )
    }

    // ---- Helpers ---------------------------------------------------------------------------

    private suspend fun readAll(
        builder: () -> ReadDataRequest.DualTimeBuilder<HealthDataPoint>,
        from: Instant,
        to: Instant,
        maxPages: Int = 10
    ): List<HealthDataPoint> {
        val out = ArrayList<HealthDataPoint>()
        var token: String? = null
        var pages = 0
        do {
            var b = builder()
                .setInstantTimeFilter(InstantTimeFilter.of(from, to))
                .setOrdering(Ordering.ASC)
            if (!token.isNullOrEmpty()) b = b.setPageToken(token)
            val resp = store.readData(b.build())
            out += resp.dataList
            token = resp.pageToken
            pages++
        } while (!token.isNullOrEmpty() && pages < maxPages)
        return out
    }

    private fun localFilter(from: Instant, to: Instant): LocalTimeFilter {
        val zone = ZoneId.systemDefault()
        return LocalTimeFilter.of(LocalDateTime.ofInstant(from, zone), LocalDateTime.ofInstant(to, zone))
    }

    private fun hr(timeMs: Long, bpm: Float, min: Float, max: Float): HrSample {
        val b = bpm.roundToInt()
        val lo = if (min > 0f) min.roundToInt() else b
        val hi = if (max > 0f) max.roundToInt() else b
        return HrSample(timeMs, b, minOf(lo, b), maxOf(hi, b))
    }

    companion object {
        const val SHEALTH_PACKAGE = "com.sec.android.app.shealth"

        val requiredPermissions: Set<Permission> by lazy {
            listOf<DataType>(
                DataTypes.HEART_RATE, DataTypes.STEPS,
                DataTypes.SLEEP, DataTypes.BLOOD_OXYGEN, DataTypes.ACTIVITY_SUMMARY,
                DataTypes.BODY_COMPOSITION
            ).map { Permission.of(it, AccessType.READ) }.toSet()
        }

        /**
         * Glucose unit guard: the SDK's GLUCOSE_LEVEL is, to my knowledge, mmol/L (verify on your
         * phone with the debug screen). Real mg/dL readings are never < 40 in normal use, so
         * anything below that is treated as mmol/L and converted.
         */
        fun toMgDl(v: Float): Float = if (v < 40f) v * 18.016f else v

        fun errorName(code: Int?): String = when (code) {
            ErrorCode.ERR_INVALID_UID -> "ERR_INVALID_UID"
            ErrorCode.ERR_INVALID_INPUT -> "ERR_INVALID_INPUT"
            ErrorCode.ERR_INVALID_CALLER -> "ERR_INVALID_CALLER"
            ErrorCode.ERR_NO_USER_PERMISSION -> "ERR_NO_USER_PERMISSION"
            ErrorCode.ERR_UNSUPPORTED_OPERATION -> "ERR_UNSUPPORTED_OPERATION"
            ErrorCode.ERR_ACCESS_CONTROL -> "ERR_ACCESS_CONTROL"
            ErrorCode.ERR_INVALID_PLATFORM_SIGNATURE -> "ERR_INVALID_PLATFORM_SIGNATURE"
            ErrorCode.ERR_CHILD_ACCOUNT_ACCESS -> "ERR_CHILD_ACCOUNT_ACCESS"
            ErrorCode.ERR_PLATFORM_NOT_INSTALLED -> "ERR_PLATFORM_NOT_INSTALLED"
            ErrorCode.ERR_OLD_VERSION_PLATFORM -> "ERR_OLD_VERSION_PLATFORM"
            ErrorCode.ERR_PLATFORM_DISABLED -> "ERR_PLATFORM_DISABLED"
            ErrorCode.ERR_PLATFORM_NOT_INITIALIZED -> "ERR_PLATFORM_NOT_INITIALIZED"
            ErrorCode.ERR_CONNECTION_FAIL -> "ERR_CONNECTION_FAIL"
            ErrorCode.ERR_CONNECTION_TIMEOUT -> "ERR_CONNECTION_TIMEOUT"
            ErrorCode.ERR_PLATFORM_DISCONNECTED -> "ERR_PLATFORM_DISCONNECTED"
            ErrorCode.ERR_INTERNAL_ERROR -> "ERR_INTERNAL_ERROR"
            else -> "error $code"
        }

        const val DEVELOPER_MODE_HELP =
            "Samsung Health rejected this app. For a sideloaded (non-partner) build, enable Samsung " +
                "Health's developer mode for the Data SDK: open Samsung Health > Settings > About " +
                "Samsung Health, tap the version number repeatedly until developer options appear, " +
                "then turn on developer mode for data read. (Exact wording varies by version.) " +
                "Then re-grant permissions here."

        fun classify(t: Throwable): SamsungStatus {
            if (t is ResolvablePlatformException) {
                return SamsungStatus(SamsungState.NEEDS_RESOLUTION, ErrorDescriber.describe(t))
            }
            if (t is HealthDataException) {
                return when (t.errorCode) {
                    ErrorCode.ERR_PLATFORM_NOT_INSTALLED ->
                        SamsungStatus(SamsungState.NOT_INSTALLED, "Samsung Health is not installed.")
                    ErrorCode.ERR_OLD_VERSION_PLATFORM ->
                        SamsungStatus(SamsungState.NEEDS_UPDATE, "Samsung Health is too old. Update it from the Galaxy Store / Play Store.")
                    ErrorCode.ERR_PLATFORM_DISABLED ->
                        SamsungStatus(SamsungState.DISABLED, "Samsung Health is disabled. Enable it in Settings > Apps.")
                    ErrorCode.ERR_NO_USER_PERMISSION ->
                        SamsungStatus(SamsungState.PERMISSION_REQUIRED, "Read permissions not granted yet.")
                    ErrorCode.ERR_INVALID_CALLER,
                    ErrorCode.ERR_INVALID_PLATFORM_SIGNATURE,
                    ErrorCode.ERR_ACCESS_CONTROL ->
                        SamsungStatus(SamsungState.DEVELOPER_MODE, DEVELOPER_MODE_HELP)
                    else -> SamsungStatus(SamsungState.ERROR, ErrorDescriber.describe(t))
                }
            }
            return SamsungStatus(SamsungState.ERROR, ErrorDescriber.describe(t))
        }
    }
}
