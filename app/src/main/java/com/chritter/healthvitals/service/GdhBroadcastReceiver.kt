package com.chritter.healthvitals.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.GdhGlucoseDatabase
import com.chritter.healthvitals.data.GlucoseUpdateNotifier
import com.chritter.healthvitals.data.HealthLogSyncManager
import com.chritter.healthvitals.data.SnapshotStore
import com.chritter.healthvitals.model.GlucoseData
import com.chritter.healthvitals.model.GlucosePoint
import com.chritter.healthvitals.model.SourceKind
import com.chritter.healthvitals.model.SourceTag
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.widget.WidgetUpdater
import com.chritter.healthvitals.work.HealthLogSyncScheduler
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** BroadcastReceiver to capture GlucoDataHandler (GDH) broadcasts. */
class GdhBroadcastReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "GdhBroadcastReceiver"

        private val SUPPORTED_ACTIONS = setOf(
            "de.michelinside.glucodatahandler.ACTION_GLUCOSE_DATA",
            "de.michelinside.glucodatahandler.GLUCOSE_DATA",
            "de.michelinside.glucodatahandler.GLUCODATA",
            "de.michelinside.glucodatahandler.GDH",
            "de.michelinside.glucodatahandler.ACTION_GLUCODATA_UPDATE",
            "glucodata.Minute",
            "com.eveningoutpost.dexdrip.BgEstimate",
            "com.eveningoutpost.dexdrip.BG_READING"
        )

        fun requestGdhUpdate(context: Context) {
            try {
                val intent = Intent("de.michelinside.glucodatahandler.ACTION_REQUEST_DATA").apply {
                    setPackage("de.michelinside.glucodatahandler")
                }
                context.sendBroadcast(intent)
                Log.d(TAG, "Sent ACTION_REQUEST_DATA broadcast to GDH")
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to send request broadcast to GDH", e)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        val timestamp = System.currentTimeMillis()

        Log.d("GDH_SYNC", "Received broadcast action: $action at timestamp: $timestamp")

        if (!SUPPORTED_ACTIONS.contains(action) &&
            !action.startsWith("de.michelinside.glucodatahandler.") &&
            !action.startsWith("glucodata.") &&
            !action.startsWith("com.eveningoutpost.dexdrip.")
        ) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val rootExtras = intent.extras ?: Bundle()
                    val allExtras = flattenBundle(rootExtras)

                    // Log all incoming intent extras so exact key names can be verified in Logcat
                    try {
                        val keysStr = if (allExtras.isNotEmpty()) {
                            allExtras.entries.joinToString(", ") { "${it.key}=${it.value}" }
                        } else {
                            "none"
                        }
                        Log.d(TAG, "Received GDH broadcast ($action) with extras: [$keysStr]")
                    } catch (e: Throwable) {
                        Log.e(TAG, "Failed to log GDH intent extras", e)
                    }

                    var startTimeMs: Long = 0L
                    val potentialStartKeys = arrayOf(
                        "gdh.sensor_start_time",
                        "de.michelinside.glucodatahandler.sensor_start_time",
                        "sensor_start_time",
                        "sensor_start",
                        "sensorStart",
                        "sensorStartTime",
                        "sensor_start_time_ms",
                        "ALARM_SENSOR_START_TIME",
                        "SENSOR_START_TIME",
                        "sensorAge"
                    )

                    for (key in potentialStartKeys) {
                        val rawVal = findValue(allExtras, key)
                        if (rawVal != null) {
                            val parsed = extractLong(rawVal) ?: 0L
                            if (parsed > 0L) {
                                startTimeMs = if (key.equals("sensorAge", ignoreCase = true)) {
                                    when {
                                        parsed > 10_000_000_000L -> parsed // Timestamp in ms
                                        parsed > 1_000_000_000L -> parsed * 1000L // Timestamp in sec
                                        parsed > 1_000_000L -> System.currentTimeMillis() - parsed // Elapsed ms
                                        else -> System.currentTimeMillis() - (parsed * 1000L) // Elapsed sec
                                    }
                                } else {
                                    if (parsed < 10_000_000_000L) parsed * 1000L else parsed
                                }
                                Log.d(TAG, "Matched sensor start time key '$key' with value $rawVal -> parsed startTimeMs: $startTimeMs")
                                break
                            }
                        }
                    }

                    var serial: String? = null
                    val serialKeys = arrayOf(
                        "gdh.sensor_id",
                        "glucodata.Minute.SerialNumber",
                        "de.michelinside.glucodatahandler.sensor_serial",
                        "sensor_serial",
                        "serial",
                        "sensorId",
                        "sensorID",
                        "sensor_id"
                    )
                    for (key in serialKeys) {
                        val rawVal = findValue(allExtras, key)
                        val s = rawVal?.toString()
                        if (!s.isNullOrEmpty()) {
                            serial = s
                            break
                        }
                    }

                    val prefs = AppPrefs(context)

                    if (startTimeMs > 0L) {
                        prefs.cgmSensorStartTimeMs = startTimeMs
                        Log.d(TAG, "Saved cgmSensorStartTimeMs: $startTimeMs")
                    }

                    if (!serial.isNullOrEmpty()) {
                        prefs.cgmSensorSerial = serial
                        Log.d(TAG, "Saved cgmSensorSerial: $serial")
                    }

                    // Parse live blood glucose value & timestamp from broadcast extras
                    var parsedGlucose: Float? = null
                    val glucoseKeys = arrayOf(
                        "gluco", "glucose", "bg", "raw", "mgdl", "sgv", "glucoValue",
                        "glucose_level", "gdh.gluco", "de.michelinside.glucodatahandler.gluco",
                        "de.michelinside.glucodatahandler.glucose", "glucodata.Minute.Glucose",
                        "com.eveningoutpost.dexdrip.Extras.BgEstimate", "bgEstimate", "estimate",
                        "BgEstimate", "BG"
                    )
                    for (key in glucoseKeys) {
                        val rawVal = findValue(allExtras, key)
                        if (rawVal != null) {
                            val fVal = extractFloat(rawVal)
                            if (fVal != null && fVal > 0f) {
                                val mgdl = if (fVal < 40f) fVal * 18.016f else fVal
                                if (mgdl in 20f..600f) {
                                    parsedGlucose = mgdl
                                    Log.d(TAG, "Matched glucose key '$key' with value $rawVal -> parsed $mgdl mg/dL")
                                    break
                                }
                            }
                        }
                    }

                    var readingTimeMs: Long = 0L
                    val timeKeys = arrayOf(
                        "time", "timestamp", "date", "timeMs", "glucose_time",
                        "glucodata.Minute.Time", "de.michelinside.glucodatahandler.time",
                        "bgtime", "timestamp_ms"
                    )
                    for (key in timeKeys) {
                        val rawVal = findValue(allExtras, key)
                        if (rawVal != null) {
                            val parsed = extractLong(rawVal) ?: 0L
                            if (parsed > 0L) {
                                readingTimeMs = if (parsed < 10_000_000_000L) parsed * 1000L else parsed
                                Log.d(TAG, "Matched glucose time key '$key' with value $rawVal -> parsed readingTimeMs: $readingTimeMs")
                                break
                            }
                        }
                    }

                    if (readingTimeMs <= 0L) {
                        readingTimeMs = System.currentTimeMillis()
                    }

                    val historicalPoints = parseHistoricalGlucosePoints(allExtras)
                    val allNewPoints = ArrayList<GlucosePoint>()
                    if (parsedGlucose != null) {
                        allNewPoints += GlucosePoint(readingTimeMs, parsedGlucose, isGdh = true)
                    }
                    if (historicalPoints.isNotEmpty()) {
                        allNewPoints += historicalPoints
                        Log.d(TAG, "Extracted ${historicalPoints.size} historical backfill glucose point(s) from broadcast extras.")
                    }

                    if (allNewPoints.isNotEmpty()) {
                        val gdhTag = SourceTag(
                            SourceKind.GLUCO_DATA_HANDLER,
                            "de.michelinside.glucodatahandler"
                        )
                        val gdhDb = GdhGlucoseDatabase.getInstance(context)
                        gdhDb.insertOrUpdateAsync(allNewPoints)

                        val cutoff48h = System.currentTimeMillis() - (48L * 3600 * 1000L)
                        val updatedSeries = gdhDb.loadSinceAsync(cutoff48h)
                        val store = SnapshotStore(context)
                        val existingSnap = store.load()

                        val updatedGlucoseData = GlucoseData(
                            updatedSeries,
                            gdhTag
                        )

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
                        Log.d("GDH_SYNC", "Persisted ${allNewPoints.size} reading(s) into GdhGlucoseDatabase & SnapshotStore (latest glucose: $parsedGlucose mg/dL at $readingTimeMs).")
                        Log.d(TAG, "Persisted ${allNewPoints.size} reading(s) into GdhGlucoseDatabase & SnapshotStore (total series: ${updatedGlucoseData.series.size}).")

                        // Live reactive UI update for open MainActivity
                        GlucoseUpdateNotifier.notifyUpdate()

                        // Background HealthLog Sync Outbox Enqueue & Immediate Worker Trigger
                        try {
                            HealthLogSyncManager.getInstance(context).enqueueGlucosePoints(allNewPoints)
                            HealthLogSyncScheduler.triggerImmediateSync(context)
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to enqueue GDH glucose to HealthLog sync outbox", e)
                        }
                    } else {
                        Log.w(TAG, "Broadcast ($action) received but no valid glucose value or history points found.")
                    }

                    // Evaluate glucose thresholds for urgent low / high alerts off the main thread
                    try {
                        GlucoseAlertManager.evaluateLatestReading(context)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Failed to evaluate glucose alert in GDH receiver", e)
                    }

                    WidgetUpdater.redraw(context)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to process GDH broadcast update", e)
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun flattenBundle(bundle: Bundle): Map<String, Any> {
        val map = LinkedHashMap<String, Any>()
        fun traverse(b: Bundle, prefix: String = "") {
            for (key in b.keySet()) {
                val value = b.get(key) ?: continue
                if (value is Bundle) {
                    traverse(value, "$prefix$key.")
                } else {
                    map[key] = value
                    if (prefix.isNotEmpty()) {
                        map["$prefix$key"] = value
                    }
                }
            }
        }
        traverse(bundle)
        return map
    }

    private fun findValue(map: Map<String, Any>, targetKey: String): Any? {
        if (map.containsKey(targetKey)) return map[targetKey]
        for ((k, v) in map) {
            if (k.equals(targetKey, ignoreCase = true) || k.endsWith(".$targetKey", ignoreCase = true)) {
                return v
            }
        }
        return null
    }

    private fun parseHistoricalGlucosePoints(allExtras: Map<String, Any>): List<GlucosePoint> {
        val points = ArrayList<GlucosePoint>()

        val historyKeys = arrayOf(
            "gdh.history", "history", "glucose_history", "gluco_history",
            "de.michelinside.glucodatahandler.history", "glucodata.Minute.History",
            "history_data", "historySeries", "series", "points"
        )

        for (key in historyKeys) {
            val rawVal = findValue(allExtras, key)
            if (rawVal != null) {
                when (rawVal) {
                    is Bundle -> extractFromBundle(rawVal, points)
                    is ArrayList<*> -> extractFromList(rawVal, points)
                    is Array<*> -> extractFromList(rawVal.toList(), points)
                    is String -> parseJsonOrCsvPoints(rawVal, points)
                }
            }
        }

        // Check for parallel arrays of time and glucose values
        val timeArrayKeys = arrayOf("history_times", "history_timestamps", "history_time", "timestamps", "times")
        val valArrayKeys = arrayOf("history_values", "history_levels", "history_gluco", "values", "glucose_values")

        var timesList: List<Long>? = null
        var valsList: List<Float>? = null

        for (tk in timeArrayKeys) {
            val raw = findValue(allExtras, tk)
            if (raw != null) {
                timesList = extractLongList(raw)
                if (!timesList.isNullOrEmpty()) break
            }
        }

        for (vk in valArrayKeys) {
            val raw = findValue(allExtras, vk)
            if (raw != null) {
                valsList = extractFloatList(raw)
                if (!valsList.isNullOrEmpty()) break
            }
        }

        if (!timesList.isNullOrEmpty() && !valsList.isNullOrEmpty()) {
            val minLen = minOf(timesList.size, valsList.size)
            for (i in 0 until minLen) {
                val t = timesList[i]
                val v = valsList[i]
                val timeMs = if (t < 10_000_000_000L) t * 1000L else t
                val mgdl = if (v < 40f) v * 18.016f else v
                if (mgdl in 20f..600f && timeMs > 0L) {
                    points.add(GlucosePoint(timeMs, mgdl, isGdh = true))
                }
            }
        }

        return points
    }

    private fun extractFromBundle(bundle: Bundle, out: ArrayList<GlucosePoint>) {
        val keys = bundle.keySet() ?: return

        val tKey = keys.find { it.equals("time", true) || it.equals("timestamp", true) || it.contains("time", true) || it.contains("date", true) }
        val vKey = keys.find { it.equals("gluco", true) || it.equals("glucose", true) || it.contains("gluco", true) || it.contains("val", true) || it.contains("bg", true) }

        if (tKey != null && vKey != null) {
            val tObj = bundle.get(tKey)
            val vObj = bundle.get(vKey)

            val tList = extractLongList(tObj)
            val vList = extractFloatList(vObj)

            if (!tList.isNullOrEmpty() && !vList.isNullOrEmpty()) {
                val minLen = minOf(tList.size, vList.size)
                for (i in 0 until minLen) {
                    val t = tList[i]
                    val v = vList[i]
                    val timeMs = if (t < 10_000_000_000L) t * 1000L else t
                    val mgdl = if (v < 40f) v * 18.016f else v
                    if (mgdl in 20f..600f && timeMs > 0L) {
                        out.add(GlucosePoint(timeMs, mgdl, isGdh = true))
                    }
                }
                return
            }

            val singleT = extractLong(tObj)
            val singleV = extractFloat(vObj)
            if (singleT != null && singleV != null) {
                val timeMs = if (singleT < 10_000_000_000L) singleT * 1000L else singleT
                val mgdl = if (singleV < 40f) singleV * 18.016f else singleV
                if (mgdl in 20f..600f && timeMs > 0L) {
                    out.add(GlucosePoint(timeMs, mgdl, isGdh = true))
                }
                return
            }
        }

        for (key in keys) {
            val item = bundle.get(key)
            when (item) {
                is Bundle -> extractFromBundle(item, out)
                is ArrayList<*> -> extractFromList(item, out)
                is Array<*> -> extractFromList(item.toList(), out)
                is String -> parseJsonOrCsvPoints(item, out)
            }
        }
    }

    private fun extractFromList(list: List<*>, out: ArrayList<GlucosePoint>) {
        for (item in list) {
            when (item) {
                is Bundle -> extractFromBundle(item, out)
                is Map<*, *> -> {
                    val tVal = item["time"] ?: item["timestamp"] ?: item["date"]
                    val vVal = item["gluco"] ?: item["glucose"] ?: item["val"] ?: item["value"] ?: item["bg"]
                    val t = extractLong(tVal)
                    val v = extractFloat(vVal)
                    if (t != null && v != null) {
                        val timeMs = if (t < 10_000_000_000L) t * 1000L else t
                        val mgdl = if (v < 40f) v * 18.016f else v
                        if (mgdl in 20f..600f && timeMs > 0L) {
                            out.add(GlucosePoint(timeMs, mgdl, isGdh = true))
                        }
                    }
                }
            }
        }
    }

    private fun parseJsonOrCsvPoints(str: String, out: ArrayList<GlucosePoint>) {
        if (!str.startsWith("[") && !str.startsWith("{")) return
        try {
            val jsonArray = JsonParser.parseString(str)
            if (jsonArray.isJsonArray) {
                for (elem in jsonArray.asJsonArray) {
                    if (elem.isJsonObject) {
                        val obj = elem.asJsonObject
                        val tElem = obj.get("time") ?: obj.get("timestamp") ?: obj.get("date")
                        val vElem = obj.get("gluco") ?: obj.get("glucose") ?: obj.get("val") ?: obj.get("value") ?: obj.get("bg")
                        val t = tElem?.asLong
                        val v = vElem?.asFloat
                        if (t != null && v != null) {
                            val timeMs = if (t < 10_000_000_000L) t * 1000L else t
                            val mgdl = if (v < 40f) v * 18.016f else v
                            if (mgdl in 20f..600f && timeMs > 0L) {
                                out.add(GlucosePoint(timeMs, mgdl, isGdh = true))
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun extractLong(obj: Any?): Long? = when (obj) {
        is Long -> obj
        is Int -> obj.toLong()
        is Double -> obj.toLong()
        is Float -> obj.toLong()
        is String -> obj.toLongOrNull()
        else -> null
    }

    private fun extractFloat(obj: Any?): Float? = when (obj) {
        is Float -> obj
        is Double -> obj.toFloat()
        is Int -> obj.toFloat()
        is Long -> obj.toFloat()
        is String -> obj.toFloatOrNull()
        else -> null
    }

    private fun extractLongList(obj: Any?): List<Long>? = when (obj) {
        is LongArray -> obj.toList()
        is IntArray -> obj.map { it.toLong() }
        is ArrayList<*> -> obj.mapNotNull { extractLong(it) }
        is Array<*> -> obj.mapNotNull { extractLong(it) }
        else -> null
    }

    private fun extractFloatList(obj: Any?): List<Float>? = when (obj) {
        is FloatArray -> obj.toList()
        is DoubleArray -> obj.map { it.toFloat() }
        is IntArray -> obj.map { it.toFloat() }
        is ArrayList<*> -> obj.mapNotNull { extractFloat(it) }
        is Array<*> -> obj.mapNotNull { extractFloat(it) }
        else -> null
    }
}
