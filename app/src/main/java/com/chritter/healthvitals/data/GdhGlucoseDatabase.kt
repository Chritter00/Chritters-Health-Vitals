package com.chritter.healthvitals.data

import android.content.Context
import android.util.Log
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.chritter.healthvitals.model.GlucosePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Entity(
    tableName = "glucose_readings",
    indices = [Index(value = ["timestamp_ms"], name = "idx_timestamp")]
)
data class GdhGlucoseEntity(
    @PrimaryKey
    @ColumnInfo(name = "minute_bucket")
    val minuteBucket: Long,

    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,

    @ColumnInfo(name = "mgdl")
    val mgdl: Float,

    @ColumnInfo(name = "is_gdh", defaultValue = "1")
    val isGdh: Int = 1
) {
    fun toGlucosePoint(): GlucosePoint = GlucosePoint(timestampMs, mgdl, isGdh == 1)
}

fun GlucosePoint.toEntity(): GdhGlucoseEntity {
    val normalizedMs = timeMs - (timeMs % 60_000L)
    return GdhGlucoseEntity(
        minuteBucket = normalizedMs / 60_000L,
        timestampMs = normalizedMs,
        mgdl = mgdl,
        isGdh = if (isGdh) 1 else 0
    )
}

@Dao
interface GdhGlucoseDao {
    @Query("SELECT * FROM glucose_readings WHERE mgdl >= 20.0 AND mgdl <= 600.0 ORDER BY timestamp_ms ASC")
    fun observeAllEntities(): Flow<List<GdhGlucoseEntity>>

    @Query("SELECT * FROM glucose_readings WHERE timestamp_ms >= :cutoffMs AND mgdl >= 20.0 AND mgdl <= 600.0 ORDER BY timestamp_ms ASC")
    fun observeSinceEntities(cutoffMs: Long): Flow<List<GdhGlucoseEntity>>

    @Query("SELECT * FROM glucose_readings WHERE mgdl >= 20.0 AND mgdl <= 600.0 ORDER BY timestamp_ms ASC")
    suspend fun loadAllEntities(): List<GdhGlucoseEntity>

    @Query("SELECT * FROM glucose_readings WHERE timestamp_ms >= :cutoffMs AND mgdl >= 20.0 AND mgdl <= 600.0 ORDER BY timestamp_ms ASC")
    suspend fun loadSinceEntities(cutoffMs: Long): List<GdhGlucoseEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateEntities(entities: List<GdhGlucoseEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntitiesIgnore(entities: List<GdhGlucoseEntity>): List<Long>

    @Query("DELETE FROM glucose_readings WHERE timestamp_ms < :cutoffMs")
    suspend fun pruneOldReadings(cutoffMs: Long)
}

@Entity(
    tableName = "device_status_intervals",
    indices = [Index(value = ["start_time_ms"], name = "idx_status_start")]
)
data class DeviceStatusIntervalEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    @ColumnInfo(name = "start_time_ms")
    val startTimeMs: Long,

    @ColumnInfo(name = "end_time_ms")
    val endTimeMs: Long? = null,

    @ColumnInfo(name = "reason")
    val reason: String
)

@Dao
interface DeviceStatusIntervalDao {
    @Query("SELECT * FROM device_status_intervals WHERE end_time_ms IS NULL OR end_time_ms >= :cutoffMs ORDER BY start_time_ms ASC")
    fun observeIntervalsSince(cutoffMs: Long): Flow<List<DeviceStatusIntervalEntity>>

    @Query("SELECT * FROM device_status_intervals WHERE end_time_ms IS NULL OR end_time_ms >= :cutoffMs ORDER BY start_time_ms ASC")
    suspend fun loadIntervalsSince(cutoffMs: Long): List<DeviceStatusIntervalEntity>

    @Query("SELECT * FROM device_status_intervals WHERE end_time_ms IS NULL ORDER BY start_time_ms DESC LIMIT 1")
    suspend fun getActiveInterval(): DeviceStatusIntervalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInterval(entity: DeviceStatusIntervalEntity): Long

    @Query("UPDATE device_status_intervals SET end_time_ms = :endTimeMs WHERE id = :id")
    suspend fun closeInterval(id: Long, endTimeMs: Long)

    @Query("UPDATE device_status_intervals SET end_time_ms = :endTimeMs WHERE end_time_ms IS NULL")
    suspend fun closeAllActiveIntervals(endTimeMs: Long)

    @Query("DELETE FROM device_status_intervals WHERE end_time_ms IS NOT NULL AND end_time_ms < :cutoffMs")
    suspend fun pruneOldIntervals(cutoffMs: Long)
}

@Entity(
    tableName = "stress_readings",
    indices = [Index(value = ["timestamp_ms"], name = "idx_stress_timestamp")]
)
data class StressReadingEntity(
    @PrimaryKey
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,

    @ColumnInfo(name = "hr")
    val hr: Double,

    @ColumnInfo(name = "rmssd_ms")
    val rmssdMs: Int,

    @ColumnInfo(name = "ln_rmssd")
    val lnRmssd: Double,

    @ColumnInfo(name = "z_hrv")
    val zHrv: Double,

    @ColumnInfo(name = "z_hr")
    val zHr: Double,

    @ColumnInfo(name = "z_stress")
    val zStress: Double,

    @ColumnInfo(name = "stress_score")
    val stressScore: Int,

    @ColumnInfo(name = "is_on_wrist", defaultValue = "1")
    val isOnWrist: Boolean = true,

    @ColumnInfo(name = "is_charging", defaultValue = "0")
    val isCharging: Boolean = false,

    @ColumnInfo(name = "is_awake_resting", defaultValue = "1")
    val isAwakeResting: Boolean = true
)

data class StressMetricAggregate(
    val count: Int,
    val mean: Double?
)

data class StressHrvAggregate(
    val count: Int,
    val meanLnRmssd: Double?,
    val distinctDays: Int
)

@Dao
interface StressReadingDao {
    @Query("SELECT * FROM stress_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms ASC")
    fun observeReadingsSince(cutoffMs: Long): Flow<List<StressReadingEntity>>

    @Query("SELECT * FROM stress_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms ASC")
    suspend fun loadReadingsSince(cutoffMs: Long): List<StressReadingEntity>

    @Query("SELECT * FROM stress_readings WHERE timestamp_ms > :cutoffMs ORDER BY timestamp_ms ASC LIMIT :limit")
    suspend fun loadReadingsSinceLimited(cutoffMs: Long, limit: Int = 500): List<StressReadingEntity>

    @Query("SELECT * FROM stress_readings WHERE timestamp_ms >= :cutoffMs AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 ORDER BY timestamp_ms ASC")
    suspend fun loadCleanAwakeRestingSince(cutoffMs: Long): List<StressReadingEntity>

    @Query(
        "SELECT COUNT(*) AS count, AVG(hr) AS mean " +
            "FROM stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND hr > 0.0"
    )
    suspend fun getHrBaselineAggregate(cutoffMs: Long): StressMetricAggregate

    @Query(
        "SELECT AVG((hr - :meanHr) * (hr - :meanHr)) " +
            "FROM stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND hr > 0.0"
    )
    suspend fun getHrSquaredDeviationAvg(cutoffMs: Long, meanHr: Double): Double?

    @Query(
        "SELECT COUNT(*) AS count, " +
            "AVG(ln_rmssd) AS meanLnRmssd, " +
            "COUNT(DISTINCT strftime('%Y-%j', timestamp_ms / 1000, 'unixepoch', 'localtime')) AS distinctDays " +
            "FROM stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND rmssd_ms > 0"
    )
    suspend fun getHrvBaselineAggregate(cutoffMs: Long): StressHrvAggregate

    @Query(
        "SELECT AVG((ln_rmssd - :meanLnRmssd) * (ln_rmssd - :meanLnRmssd)) " +
            "FROM stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND rmssd_ms > 0"
    )
    suspend fun getHrvSquaredDeviationAvg(cutoffMs: Long, meanLnRmssd: Double): Double?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(reading: StressReadingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateAll(readings: List<StressReadingEntity>)

    @Query("DELETE FROM stress_readings WHERE timestamp_ms < :cutoffMs")
    suspend fun pruneOldReadings(cutoffMs: Long)

    @Query("SELECT * FROM stress_readings ORDER BY timestamp_ms ASC")
    suspend fun loadAll(): List<StressReadingEntity>
}

@Entity(
    tableName = "heart_rate_readings",
    indices = [Index(value = ["timestamp_ms"], name = "idx_hr_timestamp")]
)
data class HeartRateReadingEntity(
    @PrimaryKey
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,

    @ColumnInfo(name = "bpm")
    val bpm: Int,

    @ColumnInfo(name = "is_on_wrist", defaultValue = "1")
    val isOnWrist: Boolean = true,

    @ColumnInfo(name = "is_charging", defaultValue = "0")
    val isCharging: Boolean = false,

    @ColumnInfo(name = "source", defaultValue = "'WATCH_LIVE'")
    val source: String = SOURCE_WATCH_LIVE
) {
    companion object {
        const val SOURCE_WATCH_LIVE = "WATCH_LIVE"
        const val SOURCE_WATCH_BACKFILL = "WATCH_BACKFILL"
    }
}

@Dao
interface HeartRateReadingDao {
    @Query("SELECT * FROM heart_rate_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms ASC")
    fun observeReadingsSince(cutoffMs: Long): Flow<List<HeartRateReadingEntity>>

    @Query("SELECT * FROM heart_rate_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms ASC")
    suspend fun loadReadingsSince(cutoffMs: Long): List<HeartRateReadingEntity>

    @Query("SELECT * FROM heart_rate_readings WHERE timestamp_ms BETWEEN :startMs AND :endMs ORDER BY timestamp_ms ASC")
    suspend fun loadReadingsBetween(startMs: Long, endMs: Long): List<HeartRateReadingEntity>

    @Query("SELECT * FROM heart_rate_readings WHERE timestamp_ms > :cutoffMs ORDER BY timestamp_ms ASC LIMIT :limit")
    suspend fun loadReadingsSinceLimited(cutoffMs: Long, limit: Int = 500): List<HeartRateReadingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(reading: HeartRateReadingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateAll(readings: List<HeartRateReadingEntity>)

    @Query("DELETE FROM heart_rate_readings WHERE timestamp_ms < :cutoffMs")
    suspend fun pruneOldReadings(cutoffMs: Long): Int
}

@Entity(
    tableName = "skin_temp_readings",
    indices = [Index(value = ["timestamp_ms"], name = "idx_skin_temp_timestamp")]
)
data class SkinTempReadingEntity(
    @PrimaryKey
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,

    @ColumnInfo(name = "temp_f")
    val tempF: Float,

    @ColumnInfo(name = "baseline_f", defaultValue = "0.0")
    val baselineF: Float = 0f,

    @ColumnInfo(name = "delta_f", defaultValue = "0.0")
    val deltaF: Float = 0f,

    @ColumnInfo(name = "status", defaultValue = "''")
    val status: String = "",

    @ColumnInfo(name = "is_on_wrist", defaultValue = "1")
    val isOnWrist: Boolean = true,

    @ColumnInfo(name = "is_charging", defaultValue = "0")
    val isCharging: Boolean = false
)

@Dao
interface SkinTempReadingDao {
    @Query("SELECT * FROM skin_temp_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms ASC")
    fun observeReadingsSince(cutoffMs: Long): Flow<List<SkinTempReadingEntity>>

    @Query("SELECT * FROM skin_temp_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms ASC")
    suspend fun loadReadingsSince(cutoffMs: Long): List<SkinTempReadingEntity>

    @Query("SELECT * FROM skin_temp_readings WHERE timestamp_ms BETWEEN :startMs AND :endMs ORDER BY timestamp_ms ASC")
    suspend fun loadReadingsBetween(startMs: Long, endMs: Long): List<SkinTempReadingEntity>

    @Query("SELECT * FROM skin_temp_readings WHERE timestamp_ms > :cutoffMs ORDER BY timestamp_ms ASC LIMIT :limit")
    suspend fun loadReadingsSinceLimited(cutoffMs: Long, limit: Int = 500): List<SkinTempReadingEntity>

    @Query("SELECT COUNT(*) FROM skin_temp_readings")
    suspend fun getRowCount(): Int

    @Query("SELECT * FROM skin_temp_readings ORDER BY timestamp_ms DESC LIMIT 1")
    suspend fun getLatestReading(): SkinTempReadingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(reading: SkinTempReadingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateAll(readings: List<SkinTempReadingEntity>)

    @Query("DELETE FROM skin_temp_readings WHERE timestamp_ms < :cutoffMs")
    suspend fun pruneOldReadings(cutoffMs: Long): Int
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `glucose_readings_new` (
                `minute_bucket` INTEGER NOT NULL,
                `timestamp_ms` INTEGER NOT NULL,
                `mgdl` REAL NOT NULL,
                `is_gdh` INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY(`minute_bucket`)
            )
            """.trimIndent()
        )
        val cursor = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='glucose_readings'")
        val tableExists = cursor.use { it.count > 0 }
        if (tableExists) {
            db.execSQL(
                """
                INSERT OR IGNORE INTO `glucose_readings_new` (`minute_bucket`, `timestamp_ms`, `mgdl`, `is_gdh`)
                SELECT `minute_bucket`, `timestamp_ms`, `mgdl`, COALESCE(`is_gdh`, 1)
                FROM `glucose_readings`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE IF EXISTS `glucose_readings`")
        }
        db.execSQL("ALTER TABLE `glucose_readings_new` RENAME TO `glucose_readings`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_timestamp` ON `glucose_readings` (`timestamp_ms`)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `healthlog_sync_outbox` (
                `client_entry_id` TEXT NOT NULL,
                `metric_type` TEXT NOT NULL,
                `timestamp_ms` INTEGER NOT NULL,
                `payload_json` TEXT NOT NULL,
                `sync_status` TEXT NOT NULL,
                `last_synced_at_ms` INTEGER,
                `retry_count` INTEGER NOT NULL DEFAULT 0,
                `error_message` TEXT,
                PRIMARY KEY(`client_entry_id`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_sync_status` ON `healthlog_sync_outbox` (`sync_status`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_outbox_timestamp` ON `healthlog_sync_outbox` (`timestamp_ms`)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `device_status_intervals` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `start_time_ms` INTEGER NOT NULL,
                `end_time_ms` INTEGER,
                `reason` TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_status_start` ON `device_status_intervals` (`start_time_ms`)")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `stress_readings` (
                `timestamp_ms` INTEGER NOT NULL,
                `hr` REAL NOT NULL,
                `rmssd_ms` INTEGER NOT NULL,
                `ln_rmssd` REAL NOT NULL,
                `z_hrv` REAL NOT NULL,
                `z_hr` REAL NOT NULL,
                `z_stress` REAL NOT NULL,
                `stress_score` INTEGER NOT NULL,
                `is_on_wrist` INTEGER NOT NULL DEFAULT 1,
                `is_charging` INTEGER NOT NULL DEFAULT 0,
                `is_awake_resting` INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY(`timestamp_ms`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_stress_timestamp` ON `stress_readings` (`timestamp_ms`)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `heart_rate_readings` (
                `timestamp_ms` INTEGER NOT NULL,
                `bpm` INTEGER NOT NULL,
                `is_on_wrist` INTEGER NOT NULL DEFAULT 1,
                `is_charging` INTEGER NOT NULL DEFAULT 0,
                `source` TEXT NOT NULL DEFAULT 'WATCH_LIVE',
                PRIMARY KEY(`timestamp_ms`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_hr_timestamp` ON `heart_rate_readings` (`timestamp_ms`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `skin_temp_readings` (
                `timestamp_ms` INTEGER NOT NULL,
                `temp_f` REAL NOT NULL,
                `baseline_f` REAL NOT NULL DEFAULT 0.0,
                `delta_f` REAL NOT NULL DEFAULT 0.0,
                `status` TEXT NOT NULL DEFAULT '',
                `is_on_wrist` INTEGER NOT NULL DEFAULT 1,
                `is_charging` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`timestamp_ms`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_skin_temp_timestamp` ON `skin_temp_readings` (`timestamp_ms`)")
    }
}

@Database(
    entities = [
        GdhGlucoseEntity::class,
        HealthLogSyncOutboxEntity::class,
        DeviceStatusIntervalEntity::class,
        StressReadingEntity::class,
        HeartRateReadingEntity::class,
        SkinTempReadingEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class AppRoomDatabase : RoomDatabase() {
    abstract fun gdhGlucoseDao(): GdhGlucoseDao
    abstract fun healthLogSyncOutboxDao(): HealthLogSyncOutboxDao
    abstract fun deviceStatusIntervalDao(): DeviceStatusIntervalDao
    abstract fun stressReadingDao(): StressReadingDao
    abstract fun heartRateReadingDao(): HeartRateReadingDao
    abstract fun skinTempReadingDao(): SkinTempReadingDao
}

/**
 * Clean, single-source-of-truth local Room database for GlucoDataHandler (GDH) blood glucose readings,
 * historical watch vitals (Heart Rate, Skin Temp, Stress/HRV), and device status intervals (charging/off-wrist).
 * Deduplicates glucose strictly by a 1-minute bucket (`timestamp_ms / 60_000L`) so rapid duplicate broadcasts
 * never create jagged spikes or overlapping dots, while preserving full resolution for history & TIR.
 * Exposes reactive Room [Flow]s so UI components (MainActivity, TIR, ChartBitmapGenerator) update immediately.
 */
class GdhGlucoseDatabase private constructor(context: Context) {

    private val db = Room.databaseBuilder(
        context.applicationContext,
        AppRoomDatabase::class.java,
        DB_NAME
    )
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
        .build()

    private val dao = db.gdhGlucoseDao()

    fun outboxDao(): HealthLogSyncOutboxDao = db.healthLogSyncOutboxDao()
    fun deviceStatusIntervalDao(): DeviceStatusIntervalDao = db.deviceStatusIntervalDao()
    fun stressReadingDao(): StressReadingDao = db.stressReadingDao()
    fun heartRateReadingDao(): HeartRateReadingDao = db.heartRateReadingDao()
    fun skinTempReadingDao(): SkinTempReadingDao = db.skinTempReadingDao()

    companion object {
        private const val TAG = "GdhGlucoseDatabase"
        private const val DB_NAME = "gdh_glucose.db"

        @Volatile
        private var INSTANCE: GdhGlucoseDatabase? = null

        fun getInstance(context: Context): GdhGlucoseDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: GdhGlucoseDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    /**
     * Exposes a reactive Room [Flow] emitting all GDH glucose points ordered chronologically ASC.
     * Re-emits immediately every 60 seconds whenever a new minute_bucket row is inserted or updated.
     */
    fun observeAll(): Flow<List<GlucosePoint>> {
        return dao.observeAllEntities().map { list -> list.map { it.toGlucosePoint() } }
    }

    /**
     * Exposes a reactive Room [Flow] emitting GDH glucose points since [cutoffMs] ordered chronologically ASC.
     */
    fun observeSince(cutoffMs: Long): Flow<List<GlucosePoint>> {
        return dao.observeSinceEntities(cutoffMs).map { list -> list.map { it.toGlucosePoint() } }
    }

    /**
     * Inserts or updates glucose readings in a single Room transaction.
     * Deduplicates strictly by 1-minute bucket (`timestamp_ms / 60_000L`).
     */
    suspend fun insertOrUpdate(points: List<GlucosePoint>) = insertOrUpdateAsync(points)

    /**
     * Async suspend variant of [insertOrUpdate].
     */
    suspend fun insertOrUpdateAsync(points: List<GlucosePoint>) = withContext(Dispatchers.IO) {
        val validPoints = points.filter { it.mgdl in 20f..600f && it.timeMs > 0L }
        if (validPoints.isEmpty()) return@withContext

        val entities = validPoints.map { it.toEntity() }
        try {
            dao.insertOrUpdateEntities(entities)
            Log.d(TAG, "Successfully saved/updated ${validPoints.size} GDH point(s) in Room database.")
            val ninetyDaysAgo = System.currentTimeMillis() - (90L * 24 * 3600 * 1000L)
            dao.pruneOldReadings(ninetyDaysAgo)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to insert GDH glucose points into Room database", e)
        }
    }

    /**
     * Inserts glucose readings with [OnConflictStrategy.IGNORE] so existing GDH readings are preserved.
     * Returns the count of newly inserted rows.
     */
    suspend fun insertIgnoreAsync(points: List<GlucosePoint>): Int = withContext(Dispatchers.IO) {
        val validPoints = points.filter { it.mgdl in 20f..600f && it.timeMs > 0L }
        if (validPoints.isEmpty()) return@withContext 0

        val entities = validPoints.map { it.toEntity() }
        return@withContext try {
            val rowIds = dao.insertEntitiesIgnore(entities)
            val insertedCount = rowIds.count { it > -1L }
            Log.d(TAG, "Successfully inserted $insertedCount new point(s) into Room (out of ${validPoints.size} attempted).")
            val ninetyDaysAgo = System.currentTimeMillis() - (90L * 24 * 3600 * 1000L)
            dao.pruneOldReadings(ninetyDaysAgo)
            insertedCount
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to insert points with IGNORE into Room database", e)
            0
        }
    }

    /**
     * Loads all GDH glucose readings ordered chronologically ASC asynchronously.
     */
    suspend fun loadAllAsync(): List<GlucosePoint> = withContext(Dispatchers.IO) {
        dao.loadAllEntities().map { it.toGlucosePoint() }
    }

    /**
     * Loads GDH glucose readings since [cutoffMs] ordered chronologically ASC asynchronously.
     */
    suspend fun loadSinceAsync(cutoffMs: Long): List<GlucosePoint> = withContext(Dispatchers.IO) {
        dao.loadSinceEntities(cutoffMs).map { it.toGlucosePoint() }
    }

    /**
     * Loads all GDH glucose readings ordered chronologically ASC.
     */
    suspend fun loadAll(): List<GlucosePoint> = loadAllAsync()

    /**
     * Loads GDH glucose readings since [cutoffMs] ordered chronologically ASC.
     */
    suspend fun loadSince(cutoffMs: Long): List<GlucosePoint> = loadSinceAsync(cutoffMs)
}
