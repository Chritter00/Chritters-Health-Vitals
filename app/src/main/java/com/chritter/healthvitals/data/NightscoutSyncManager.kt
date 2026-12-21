package com.chritter.healthvitals.data

import android.content.Context
import android.util.Log
import com.chritter.healthvitals.model.GlucoseData
import com.chritter.healthvitals.model.GlucosePoint
import com.chritter.healthvitals.model.SourceKind
import com.chritter.healthvitals.model.SourceTag
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.widget.WidgetUpdater
import com.chritter.healthvitals.work.HealthLogSyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class SyncResult {
    data class Success(val insertedCount: Int, val totalFetched: Int, val message: String) : SyncResult()
    data class Error(val message: String) : SyncResult()
}

/**
 * Manager to handle automatic & manual Nightscout blood glucose history synchronization.
 */
class NightscoutSyncManager(context: Context) {

    private val appCtx = context.applicationContext
    private val prefs = AppPrefs(appCtx)
    private val gdhDb = GdhGlucoseDatabase.getInstance(appCtx)
    private val client = NightscoutClient()

    companion object {
        private const val TAG = "NightscoutSyncManager"
        private const val NINETY_DAYS_MS = 90L * 24L * 60L * 60L * 1000L
        private const val BACKFILL_CHUNK_MS = 14L * 24L * 60L * 60L * 1000L
        private const val CHUNK_MAX_COUNT = 25000 // Covers 14 days of 1-min CGM readings (~20,160)
        private const val GAP_THRESHOLD_MS = 15 * 60_000L // 15 min gap threshold

        @Volatile
        private var INSTANCE: NightscoutSyncManager? = null

        fun getInstance(context: Context): NightscoutSyncManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: NightscoutSyncManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    /**
     * Checks whether an automatic backfill is required and triggers sync if:
     * 1. A Nightscout URL is configured AND
     * 2. Either the local database is empty OR the latest reading is older than 15 minutes.
     */
    suspend fun checkAndAutoSync(): SyncResult? = withContext(Dispatchers.IO) {
        val url = prefs.nightscoutUrl
        if (url.isBlank()) {
            Log.d(TAG, "Auto-sync skipped: Nightscout URL is not set.")
            return@withContext null
        }

        val allPoints = gdhDb.loadAllAsync()
        val nowMs = System.currentTimeMillis()

        val needsSync = when {
            allPoints.isEmpty() -> {
                Log.d(TAG, "Auto-sync triggered: Local database is empty. Fetching last 90 days.")
                true
            }
            else -> {
                val latestMs = allPoints.maxOf { it.timeMs }
                val gap = nowMs - latestMs
                if (gap > GAP_THRESHOLD_MS) {
                    Log.d(TAG, "Auto-sync triggered: Gap of ${gap / 60_000L} minutes detected since last reading.")
                    true
                } else {
                    Log.d(TAG, "Auto-sync skipped: Data is up to date (latest reading ${gap / 60_000L}m ago).")
                    false
                }
            }
        }

        if (needsSync) {
            syncHistory(forceFullImport = allPoints.isEmpty())
        } else {
            null
        }
    }

    /**
     * Performs a manual or automatic Nightscout history synchronization.
     * Defaults [forceFullImport] to true so manual sync always queries the full past 90 days in 14-day chunks.
     */
    suspend fun syncHistory(forceFullImport: Boolean = true): SyncResult = withContext(Dispatchers.IO) {
        val url = prefs.nightscoutUrl
        if (url.isBlank()) {
            return@withContext SyncResult.Error("Nightscout URL is not configured. Please enter your URL in Settings.")
        }

        val token = prefs.nightscoutToken
        val allPoints = gdhDb.loadAllAsync()

        val isFullImport = forceFullImport || allPoints.isEmpty()
        val allFetched = mutableListOf<GlucosePoint>()
        var totalInsertedCount = 0

        if (isFullImport) {
            val nowMs = System.currentTimeMillis()
            val targetStartMs = nowMs - NINETY_DAYS_MS
            var chunkEndMs = nowMs

            Log.d(TAG, "Starting 90-day chunked Nightscout sync down to targetStartMs = $targetStartMs...")

            var firstError: String? = null
            while (chunkEndMs > targetStartMs) {
                val chunkStartMs = maxOf(targetStartMs, chunkEndMs - BACKFILL_CHUNK_MS)
                Log.d(TAG, "Fetching chunk: $chunkStartMs to $chunkEndMs")

                when (val result = client.fetchEntries(baseUrl = url, token = token, startEpochMs = chunkStartMs, endEpochMs = chunkEndMs, count = CHUNK_MAX_COUNT)) {
                    is NightscoutResult.Error -> {
                        Log.e(TAG, "Nightscout sync chunk ($chunkStartMs to $chunkEndMs) failed: ${result.message}")
                        if (allFetched.isEmpty()) {
                            firstError = result.message
                        }
                        break
                    }
                    is NightscoutResult.Success -> {
                        val fetchedChunk = result.points
                        if (fetchedChunk.isNotEmpty()) {
                            val inserted = gdhDb.insertIgnoreAsync(fetchedChunk)
                            totalInsertedCount += inserted
                            allFetched.addAll(fetchedChunk)
                        }
                    }
                }
                chunkEndMs = chunkStartMs
            }

            if (allFetched.isEmpty() && firstError != null) {
                return@withContext SyncResult.Error(firstError)
            }
        } else {
            val latestMs = allPoints.maxOf { it.timeMs }
            val startMs = (latestMs - 5 * 60_000L).coerceAtLeast(System.currentTimeMillis() - NINETY_DAYS_MS)
            Log.d(TAG, "Starting incremental Nightscout sync from startMs = $startMs...")

            when (val result = client.fetchEntries(baseUrl = url, token = token, startEpochMs = startMs, count = CHUNK_MAX_COUNT)) {
                is NightscoutResult.Error -> {
                    Log.e(TAG, "Nightscout sync failed: ${result.message}")
                    return@withContext SyncResult.Error(result.message)
                }
                is NightscoutResult.Success -> {
                    val fetched = result.points
                    if (fetched.isNotEmpty()) {
                        val inserted = gdhDb.insertIgnoreAsync(fetched)
                        totalInsertedCount += inserted
                        allFetched.addAll(fetched)
                    }
                }
            }
        }

        if (allFetched.isNotEmpty()) {
            prefs.lastNightscoutSyncMs = System.currentTimeMillis()

            // Refresh application snapshot store and notify UI components
            val updatedSeries = gdhDb.loadAllAsync()
            val store = SnapshotStore(appCtx)
            val existingSnap = store.load()

            val defaultTag = SourceTag(SourceKind.GLUCO_DATA_HANDLER, "de.michelinside.glucodatahandler")
            val updatedGlucoseData = GlucoseData(updatedSeries, defaultTag)

            val nowMs = System.currentTimeMillis()
            val updatedSnap = (existingSnap ?: VitalsSnapshot(
                fetchedAtMs = nowMs,
                glucose = updatedGlucoseData,
                heart = null, steps = null, sleep = null, spo2 = null, calories = null, weight = null, notes = emptyList()
            )).copy(
                fetchedAtMs = nowMs,
                glucose = updatedGlucoseData
            )

            store.save(updatedSnap)
            GlucoseUpdateNotifier.notifyUpdate()
            WidgetUpdater.redraw(appCtx)

            // Enqueue fetched Nightscout readings into HealthLog outbox if enabled
            try {
                HealthLogSyncManager.getInstance(appCtx).enqueueGlucosePoints(allFetched)
                HealthLogSyncScheduler.triggerImmediateSync(appCtx)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to enqueue Nightscout glucose readings into HealthLog outbox", e)
            }
        }

        val statusMsg = "Fetched ${allFetched.size} readings from Nightscout, imported $totalInsertedCount new readings"
        Log.d(TAG, statusMsg)
        SyncResult.Success(totalInsertedCount, allFetched.size, statusMsg)
    }
}
