package com.chritter.healthvitals.data

import android.content.Context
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
import com.chritter.healthvitals.model.StressBaselinePoint
import kotlinx.coroutines.sync.Mutex

@Entity(
    tableName = "watch_stress_readings",
    indices = [Index(value = ["timestamp_ms"], name = "idx_watch_stress_timestamp")]
)
data class WatchStressReadingEntity(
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
) {
    fun toBaselinePoint(): StressBaselinePoint = StressBaselinePoint(
        timestampMs = timestampMs,
        hr = hr,
        rmssdMs = rmssdMs.toDouble(),
        lnRmssd = lnRmssd,
        isAwakeResting = isAwakeResting && isOnWrist && !isCharging
    )
}

data class MetricAggregate(
    val count: Int,
    val mean: Double?
)

data class HrvAggregate(
    val count: Int,
    val meanLnRmssd: Double?,
    val distinctDays: Int
)

@Dao
interface WatchStressReadingDao {
    @Query("SELECT * FROM watch_stress_readings WHERE timestamp_ms >= :cutoffMs ORDER BY timestamp_ms DESC LIMIT :limit")
    fun loadReadingsSince(cutoffMs: Long, limit: Int = DEFAULT_QUERY_LIMIT): List<WatchStressReadingEntity>

    @Query("SELECT * FROM watch_stress_readings WHERE timestamp_ms >= :cutoffMs AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 ORDER BY timestamp_ms DESC LIMIT :limit")
    fun loadCleanAwakeRestingSince(cutoffMs: Long, limit: Int = DEFAULT_QUERY_LIMIT): List<WatchStressReadingEntity>

    @Query(
        "SELECT COUNT(*) AS count, AVG(hr) AS mean " +
            "FROM watch_stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND hr > 0.0"
    )
    fun getHrBaselineAggregate(cutoffMs: Long): MetricAggregate

    @Query(
        "SELECT AVG((hr - :meanHr) * (hr - :meanHr)) " +
            "FROM watch_stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND hr > 0.0"
    )
    fun getHrSquaredDeviationAvg(cutoffMs: Long, meanHr: Double): Double?

    @Query(
        "SELECT COUNT(*) AS count, " +
            "AVG(ln_rmssd) AS meanLnRmssd, " +
            "COUNT(DISTINCT strftime('%Y-%j', timestamp_ms / 1000, 'unixepoch', 'localtime')) AS distinctDays " +
            "FROM watch_stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND rmssd_ms > 0"
    )
    fun getHrvBaselineAggregate(cutoffMs: Long): HrvAggregate

    @Query(
        "SELECT AVG((ln_rmssd - :meanLnRmssd) * (ln_rmssd - :meanLnRmssd)) " +
            "FROM watch_stress_readings " +
            "WHERE timestamp_ms >= :cutoffMs " +
            "AND is_awake_resting = 1 AND is_on_wrist = 1 AND is_charging = 0 " +
            "AND rmssd_ms > 0"
    )
    fun getHrvSquaredDeviationAvg(cutoffMs: Long, meanLnRmssd: Double): Double?

    @Query("SELECT COUNT(*) FROM watch_stress_readings")
    fun countReadings(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrUpdate(reading: WatchStressReadingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrUpdateAll(readings: List<WatchStressReadingEntity>)

    @Query("DELETE FROM watch_stress_readings WHERE timestamp_ms < :cutoffMs")
    fun pruneOldReadings(cutoffMs: Long): Int

    @Query(
        "DELETE FROM watch_stress_readings " +
            "WHERE timestamp_ms NOT IN (" +
            "SELECT MAX(timestamp_ms) FROM watch_stress_readings GROUP BY (timestamp_ms / :bucketMs)" +
            ")"
    )
    fun deduplicateToBuckets(bucketMs: Long = 60_000L): Int

    @Query(
        "DELETE FROM watch_stress_readings " +
            "WHERE timestamp_ms NOT IN (" +
            "SELECT timestamp_ms FROM watch_stress_readings ORDER BY timestamp_ms DESC LIMIT :maxRows" +
            ")"
    )
    fun pruneExcessReadings(maxRows: Int): Int

    companion object {
        const val DEFAULT_QUERY_LIMIT = 2_000
    }
}

@Entity(
    tableName = "watch_vitals_outbox",
    indices = [Index(value = ["timestamp_ms"], name = "idx_watch_outbox_timestamp")]
)
data class WatchVitalsOutboxEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,

    @ColumnInfo(name = "bpm")
    val bpm: Int,

    @ColumnInfo(name = "hrv_rmssd_ms")
    val hrvRmssdMs: Int,

    @ColumnInfo(name = "stress_level")
    val stressLevel: String,

    @ColumnInfo(name = "is_stress_calibrating")
    val isStressCalibrating: Boolean,

    @ColumnInfo(name = "stress_score")
    val stressScore: Int,

    @ColumnInfo(name = "skin_temp_f")
    val skinTempF: Float,

    @ColumnInfo(name = "skin_temp_baseline_f")
    val skinTempBaselineF: Float,

    @ColumnInfo(name = "skin_temp_delta_f")
    val skinTempDeltaF: Float,

    @ColumnInfo(name = "skin_temp_status")
    val skinTempStatus: String,

    @ColumnInfo(name = "is_on_wrist")
    val isOnWrist: Boolean,

    @ColumnInfo(name = "is_charging")
    val isCharging: Boolean
)

@Dao
interface WatchVitalsOutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(entity: WatchVitalsOutboxEntity): Long

    @Query("SELECT * FROM watch_vitals_outbox ORDER BY id ASC LIMIT :limit")
    fun loadOldestBatch(limit: Int = DEFAULT_BATCH_LIMIT): List<WatchVitalsOutboxEntity>

    @Query("DELETE FROM watch_vitals_outbox WHERE id <= :maxId")
    fun deleteUpToId(maxId: Long): Int

    @Query("SELECT COUNT(*) FROM watch_vitals_outbox")
    fun countPending(): Int

    @Query(
        "DELETE FROM watch_vitals_outbox " +
            "WHERE id NOT IN (" +
            "SELECT id FROM watch_vitals_outbox ORDER BY id DESC LIMIT :maxRows" +
            ")"
    )
    fun pruneExcess(maxRows: Int): Int

    companion object {
        const val DEFAULT_BATCH_LIMIT = 50
    }
}

val WATCH_MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `watch_vitals_outbox` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `timestamp_ms` INTEGER NOT NULL,
                `bpm` INTEGER NOT NULL,
                `hrv_rmssd_ms` INTEGER NOT NULL,
                `stress_level` TEXT NOT NULL,
                `is_stress_calibrating` INTEGER NOT NULL,
                `stress_score` INTEGER NOT NULL,
                `skin_temp_f` REAL NOT NULL,
                `skin_temp_baseline_f` REAL NOT NULL,
                `skin_temp_delta_f` REAL NOT NULL,
                `skin_temp_status` TEXT NOT NULL,
                `is_on_wrist` INTEGER NOT NULL,
                `is_charging` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_watch_outbox_timestamp` ON `watch_vitals_outbox` (`timestamp_ms`)")
    }
}

@Database(
    entities = [WatchStressReadingEntity::class, WatchVitalsOutboxEntity::class],
    version = 2,
    exportSchema = true
)
abstract class WatchAppRoomDatabase : RoomDatabase() {
    abstract fun watchStressReadingDao(): WatchStressReadingDao
    abstract fun watchVitalsOutboxDao(): WatchVitalsOutboxDao
}

class WatchStressDatabase private constructor(context: Context) {
    private val db = Room.databaseBuilder(
        context.applicationContext,
        WatchAppRoomDatabase::class.java,
        DB_NAME
    ).addMigrations(WATCH_MIGRATION_1_2).build()

    fun dao(): WatchStressReadingDao = db.watchStressReadingDao()
    fun outboxDao(): WatchVitalsOutboxDao = db.watchVitalsOutboxDao()

    fun vacuum() {
        try {
            db.openHelper.writableDatabase.execSQL("VACUUM")
        } catch (_: Throwable) {
            // Best-effort compaction; ignore if busy or unavailable.
        }
    }

    companion object {
        private const val DB_NAME = "watch_stress.db"
        val dbMutex = Mutex()

        @Volatile
        private var INSTANCE: WatchStressDatabase? = null

        fun getInstance(context: Context): WatchStressDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: WatchStressDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
