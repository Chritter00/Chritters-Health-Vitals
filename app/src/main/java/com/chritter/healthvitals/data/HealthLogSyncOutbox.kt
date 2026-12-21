package com.chritter.healthvitals.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

import java.util.Locale

enum class HealthLogSyncStatus {
    PENDING,
    SYNCED,
    FAILED
}

/**
 * Explicit allowlist of supported HealthLog measurement types and aliases.
 */
val VALID_HEALTHLOG_METRIC_TYPES: Set<String> = setOf(
    "BLOOD_GLUCOSE", "GLUCOSE", "BLOODGLUCOSE", "GDH", "NIGHTSCOUT", "BLOOD_GLUCOSE_CONCENTRATION",
    "HEART_RATE", "HEART", "HR", "HEARTRATE", "BPM",
    "RESTING_HEART_RATE",
    "STEPS", "STEP_COUNT", "STEPCOUNT",
    "SLEEP", "SLEEP_ANALYSIS", "SLEEPANALYSIS", "SLEEP_SESSION",
    "SPO2", "OXYGEN_SATURATION", "BLOOD_OXYGEN", "BLOOD_OXYGEN_SATURATION",
    "WEIGHT", "BODY_WEIGHT",
    "TOTAL_CALORIES",
    "ACTIVE_CALORIES",
    "CALORIES", "ACTIVE_ENERGY_BURNED", "KCAL", "ENERGY_BURNED", "BASAL_CALORIES", "BASAL_ENERGY_BURNED",
    "BLOOD_PRESSURE_SYSTOLIC", "SYSTOLIC",
    "BLOOD_PRESSURE_DIASTOLIC", "DIASTOLIC",
    "BODY_TEMPERATURE",
    "BASAL_BODY_TEMPERATURE",
    "SKIN_TEMPERATURE",
    "SKIN_TEMPERATURE_DELTA",
    "HEART_RATE_VARIABILITY", "HRV",
    "RESPIRATORY_RATE",
    "HEIGHT",
    "BODY_FAT",
    "HYDRATION",
    "BASAL_METABOLIC_RATE",
    "DISTANCE",
    "FLOORS_CLIMBED",
    "WORKOUT", "EXERCISE",
    "PLANNED_WORKOUT",
    "VO2_MAX",
    "NUTRITION",
    "WHEELCHAIR_PUSHES",
    "LEAN_BODY_MASS",
    "BONE_MASS",
    "BODY_WATER_MASS",
    "CYCLING_CADENCE", "CYCLING_PEDALING_CADENCE",
    "STEP_CADENCE", "STEPS_CADENCE",
    "POWER",
    "SPEED",
    "ELEVATION", "ELEVATION_GAINED",
    "STRESS_SCORE", "STRESS"
)

/**
 * Checks whether the given metric type is a local-only or non-health telemetry metric
 * (e.g., ENERGY_SCORE, STRESS_Z_SCORE, DEVICE_CHARGING, DEVICE_OFF_WRIST)
 * that must not be enqueued or uploaded to HealthLog REST API.
 */
fun isLocalOnlyMetric(metricType: String?): Boolean {
    if (metricType.isNullOrBlank()) return false
    val upper = metricType.uppercase(Locale.US).trim().replace("-", "_").replace(" ", "_")
    return upper == "ENERGY_SCORE" || upper == "STRESS_Z_SCORE" || upper == "DEVICE_CHARGING" || upper == "DEVICE_OFF_WRIST"
}

/**
 * Checks whether the metric type is valid and allowed for enqueueing/syncing to HealthLog REST API.
 */
fun isValidHealthLogMetricType(metricType: String?): Boolean {
    if (metricType.isNullOrBlank()) return false
    if (isLocalOnlyMetric(metricType)) return false
    val upper = metricType.uppercase(Locale.US).trim().replace("-", "_").replace(" ", "_")
    return VALID_HEALTHLOG_METRIC_TYPES.contains(upper)
}

/**
 * Local Room outbox entity for tracking pending/synced health entries to HealthLog REST API.
 * Uses [clientEntryId] (deterministic hash/ID) for strict idempotency and deduplication.
 */
@Entity(
    tableName = "healthlog_sync_outbox",
    indices = [
        Index(value = ["sync_status"], name = "idx_sync_status"),
        Index(value = ["timestamp_ms"], name = "idx_outbox_timestamp")
    ]
)
data class HealthLogSyncOutboxEntity(
    @PrimaryKey
    @ColumnInfo(name = "client_entry_id")
    val clientEntryId: String,

    @ColumnInfo(name = "metric_type")
    val metricType: String,

    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,

    @ColumnInfo(name = "payload_json")
    val payloadJson: String,

    @ColumnInfo(name = "sync_status")
    val syncStatus: String = HealthLogSyncStatus.PENDING.name,

    @ColumnInfo(name = "last_synced_at_ms")
    val lastSyncedAtMs: Long? = null,

    @ColumnInfo(name = "retry_count")
    val retryCount: Int = 0,

    @ColumnInfo(name = "error_message")
    val errorMessage: String? = null
)

@Dao
interface HealthLogSyncOutboxDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueIgnoreRaw(entities: List<HealthLogSyncOutboxEntity>): List<Long>

    suspend fun enqueueIgnore(entities: List<HealthLogSyncOutboxEntity>): List<Long> {
        val filtered = entities.filter { isValidHealthLogMetricType(it.metricType) }
        if (filtered.isEmpty()) return emptyList()
        return enqueueIgnoreRaw(filtered)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateRaw(entities: List<HealthLogSyncOutboxEntity>)

    suspend fun insertOrUpdate(entities: List<HealthLogSyncOutboxEntity>) {
        val filtered = entities.filter { isValidHealthLogMetricType(it.metricType) }
        if (filtered.isNotEmpty()) {
            insertOrUpdateRaw(filtered)
        }
    }

    @Query("SELECT * FROM healthlog_sync_outbox WHERE sync_status = 'PENDING' ORDER BY timestamp_ms ASC LIMIT :limit")
    suspend fun getPendingEntries(limit: Int = 100): List<HealthLogSyncOutboxEntity>

    @Query("SELECT COUNT(*) FROM healthlog_sync_outbox WHERE sync_status = 'PENDING'")
    suspend fun getPendingCount(): Int

    @Query("SELECT COUNT(*) FROM healthlog_sync_outbox WHERE sync_status = 'FAILED'")
    suspend fun getFailedCount(): Int

    @Query("SELECT COUNT(*) FROM healthlog_sync_outbox WHERE sync_status = 'SYNCED'")
    suspend fun getSyncedCount(): Int

    @Query("SELECT MAX(last_synced_at_ms) FROM healthlog_sync_outbox WHERE sync_status = 'SYNCED'")
    suspend fun getLastSyncedAtMs(): Long?

    @Query("UPDATE healthlog_sync_outbox SET sync_status = :status, last_synced_at_ms = :syncedAtMs, error_message = null WHERE client_entry_id IN (:ids)")
    suspend fun markSynced(ids: List<String>, syncedAtMs: Long, status: String = HealthLogSyncStatus.SYNCED.name)

    @Query("UPDATE healthlog_sync_outbox SET sync_status = 'FAILED', retry_count = retry_count + 1, error_message = :errorMsg WHERE client_entry_id = :id")
    suspend fun markFailed(id: String, errorMsg: String)

    @Query("UPDATE healthlog_sync_outbox SET sync_status = 'PENDING', error_message = null, retry_count = 0 WHERE sync_status = 'FAILED'")
    suspend fun resetFailedToPending(): Int

    @Query("DELETE FROM healthlog_sync_outbox WHERE UPPER(metric_type) IN ('ENERGY_SCORE', 'STRESS_Z_SCORE', 'DEVICE_CHARGING', 'DEVICE_OFF_WRIST')")
    suspend fun deleteLocalOnlyMetrics(): Int

    @Query("DELETE FROM healthlog_sync_outbox WHERE UPPER(metric_type) IN ('DEVICE_CHARGING', 'DEVICE_OFF_WRIST')")
    suspend fun deleteUnsupportedDeviceTelemetry(): Int

    @Query("DELETE FROM healthlog_sync_outbox WHERE sync_status = 'SYNCED' AND timestamp_ms < :cutoffMs")
    suspend fun pruneOldSynced(cutoffMs: Long)

    @Query("SELECT * FROM healthlog_sync_outbox ORDER BY timestamp_ms DESC LIMIT 50")
    fun observeRecentOutbox(): Flow<List<HealthLogSyncOutboxEntity>>
}
