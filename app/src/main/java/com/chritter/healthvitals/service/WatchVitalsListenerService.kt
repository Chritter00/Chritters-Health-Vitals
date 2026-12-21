package com.chritter.healthvitals.service

import android.util.Log
import com.chritter.healthvitals.data.IncomingVitalsPacket
import com.chritter.healthvitals.data.WatchVitalsRepository
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

class WatchVitalsListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        Log.d(TAG, "onMessageReceived path: ${messageEvent.path}")
        if (messageEvent.path == "/vitals/backfill") {
            handleBackfillMessage(messageEvent)
            return
        }
        if (messageEvent.path.startsWith("/vitals")) {
            try {
                val jsonString = String(messageEvent.data, Charsets.UTF_8)
                val packets = parsePayloadToPackets(jsonString)
                Log.d(TAG, "Unpacked ${packets.size} packets from message payload")
                for (packetJson in packets) {
                    processVitalsJsonObject(packetJson)
                }
                runBlocking {
                    WatchVitalsRepository.getInstance(this@WatchVitalsListenerService)
                        .awaitPendingPersistence(5000L)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error parsing message payload", e)
            }
        }
    }

    private fun handleBackfillMessage(messageEvent: MessageEvent) {
        try {
            val jsonString = String(messageEvent.data, Charsets.UTF_8)
            val root = JSONObject(jsonString)
            val batchId = root.optString("batchId", "")
            val maxOutboxId = root.optLong("maxOutboxId", -1L)
            val array = root.optJSONArray("batch") ?: JSONArray()
            val packets = ArrayList<IncomingVitalsPacket>(array.length())
            for (i in 0 until array.length()) {
                packets.add(jsonObjectToPacket(array.getJSONObject(i)))
            }
            Log.d(TAG, "Received /vitals/backfill batchId=$batchId maxOutboxId=$maxOutboxId count=${packets.size}")

            val repo = WatchVitalsRepository.getInstance(this@WatchVitalsListenerService)
            val committed = runBlocking {
                val ok = repo.ingestVitalsBatch(packets)
                if (ok) {
                    repo.awaitPendingPersistence(5000L)
                }
                ok
            }

            if (committed && maxOutboxId >= 0L) {
                val ackJson = JSONObject().apply {
                    put("batchId", batchId)
                    put("maxOutboxId", maxOutboxId)
                }.toString().toByteArray(Charsets.UTF_8)
                runBlocking {
                    withTimeoutOrNull(3000L) {
                        Wearable.getMessageClient(this@WatchVitalsListenerService)
                            .sendMessage(messageEvent.sourceNodeId, "/vitals_ack", ackJson)
                            .await()
                    }
                }
                Log.d(TAG, "Sent /vitals_ack for batchId=$batchId maxOutboxId=$maxOutboxId")
            } else if (!committed) {
                Log.w(TAG, "Skipping /vitals_ack for batchId=$batchId because Room commit failed")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error handling /vitals/backfill message", e)
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == "/vitals/state") {
                try {
                    val dataMap = DataMapItem.fromDataItem(event.dataItem).dataMap
                    val batchJsonStr = if (dataMap.containsKey("batchJson")) dataMap.getString("batchJson") else null

                    if (!batchJsonStr.isNullOrBlank()) {
                        val packets = parsePayloadToPackets(batchJsonStr)
                        Log.d(TAG, "Unpacked ${packets.size} packets from dataMap batchJson")
                        for (packetJson in packets) {
                            processVitalsJsonObject(packetJson)
                        }
                    } else {
                        processDataMapSingleItem(dataMap)
                    }
                    runBlocking {
                        WatchVitalsRepository.getInstance(this@WatchVitalsListenerService)
                            .awaitPendingPersistence(5000L)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error processing data event", e)
                }
            }
        }
    }

    private fun parsePayloadToPackets(jsonString: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        val trimmed = jsonString.trim()
        if (trimmed.startsWith("[")) {
            val array = JSONArray(trimmed)
            for (i in 0 until array.length()) {
                result.add(array.getJSONObject(i))
            }
        } else if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            if (obj.has("batch")) {
                val array = obj.getJSONArray("batch")
                for (i in 0 until array.length()) {
                    result.add(array.getJSONObject(i))
                }
            } else {
                result.add(obj)
            }
        }
        return result
    }

    private fun jsonObjectToPacket(json: JSONObject): IncomingVitalsPacket {
        val bpm = json.optInt("bpm", 0)
        val isOnWrist = json.optBoolean("isOnWrist", false)
        val isCharging = json.optBoolean("isCharging", false)
        val timestamp = json.optLong("lastSyncTimestamp", json.optLong("timestamp", System.currentTimeMillis()))

        val hrvRmssdMs = json.optInt("hrvRmssdMs", 0)
        val stressLevel = if (json.has("stressLevel") && !json.isNull("stressLevel")) json.getString("stressLevel") else null
        val isStressCalibrating = if (json.has("isStressCalibrating")) json.optBoolean("isStressCalibrating") else null

        val stressHistJson = json.optJSONArray("stressHistory")
        val stressHistory = if (stressHistJson != null) {
            val list = mutableListOf<Int>()
            for (i in 0 until stressHistJson.length()) {
                list.add(stressHistJson.getInt(i))
            }
            list
        } else null

        val skinTempF = if (json.has("skinTempF")) json.optDouble("skinTempF", 0.0).toFloat() else null
        val skinTempBaselineF = if (json.has("skinTempBaselineF")) json.optDouble("skinTempBaselineF", 0.0).toFloat() else null
        val skinTempDeltaF = if (json.has("skinTempBaselineDeltaF")) json.optDouble("skinTempBaselineDeltaF", 0.0).toFloat() else null
        val skinTempStatus = if (json.has("skinTempStatus") && !json.isNull("skinTempStatus")) json.getString("skinTempStatus") else null

        val skinTempHistJson = json.optJSONArray("skinTempHistory")
        val skinTempHistory = if (skinTempHistJson != null) {
            val list = mutableListOf<Float>()
            for (i in 0 until skinTempHistJson.length()) {
                list.add(skinTempHistJson.getDouble(i).toFloat())
            }
            list
        } else null

        return IncomingVitalsPacket(
            bpm = if (bpm > 0) bpm else null,
            isOnWrist = isOnWrist,
            isCharging = isCharging,
            timestamp = timestamp,
            hrvRmssdMs = if (hrvRmssdMs > 0) hrvRmssdMs else null,
            stressLevel = stressLevel,
            isStressCalibrating = isStressCalibrating,
            stressHistory = stressHistory,
            skinTempF = skinTempF,
            skinTempBaselineF = skinTempBaselineF,
            skinTempBaselineDeltaF = skinTempDeltaF,
            skinTempStatus = skinTempStatus,
            skinTempHistory = skinTempHistory
        )
    }

    private fun processVitalsJsonObject(json: JSONObject) {
        val pkt = jsonObjectToPacket(json)
        if (pkt.skinTempF != null && pkt.skinTempF > 0f) {
            Log.d("SkinTempPhone", "received tempF=${pkt.skinTempF} at ${pkt.timestamp}")
        }

        WatchVitalsRepository.getInstance(this).updateVitals(
            bpm = pkt.bpm,
            isOnWrist = pkt.isOnWrist,
            isCharging = pkt.isCharging,
            timestamp = pkt.timestamp,
            hrvRmssdMs = pkt.hrvRmssdMs,
            stressLevel = pkt.stressLevel,
            isStressCalibrating = pkt.isStressCalibrating,
            stressHistory = pkt.stressHistory,
            skinTempF = pkt.skinTempF,
            skinTempBaselineF = pkt.skinTempBaselineF,
            skinTempBaselineDeltaF = pkt.skinTempBaselineDeltaF,
            skinTempStatus = pkt.skinTempStatus,
            skinTempHistory = pkt.skinTempHistory
        )
    }

    private fun processDataMapSingleItem(dataMap: DataMap) {
        val bpm = dataMap.getInt("bpm")
        val isOnWrist = dataMap.getBoolean("isOnWrist")
        val isCharging = if (dataMap.containsKey("isCharging")) dataMap.getBoolean("isCharging") else false
        val timestamp = if (dataMap.containsKey("lastSyncTimestamp")) {
            dataMap.getLong("lastSyncTimestamp")
        } else {
            dataMap.getLong("timestamp")
        }

        val hrvRmssdMs = if (dataMap.containsKey("hrvRmssdMs")) dataMap.getInt("hrvRmssdMs") else null
        val stressLevel = dataMap.getString("stressLevel")
        val isStressCalibrating = if (dataMap.containsKey("isStressCalibrating")) dataMap.getBoolean("isStressCalibrating") else null
        val stressHistory = dataMap.getIntegerArrayList("stressHistory")

        val skinTempF = if (dataMap.containsKey("skinTempF")) dataMap.getFloat("skinTempF") else null
        val skinTempBaselineF = if (dataMap.containsKey("skinTempBaselineF")) dataMap.getFloat("skinTempBaselineF") else null
        val skinTempDeltaF = if (dataMap.containsKey("skinTempBaselineDeltaF")) dataMap.getFloat("skinTempBaselineDeltaF") else null
        val skinTempStatus = dataMap.getString("skinTempStatus")
        val skinTempHistArr = dataMap.getFloatArray("skinTempHistory")
        val skinTempHistory = skinTempHistArr?.toList()

        if (skinTempF != null && skinTempF > 0f) {
            Log.d("SkinTempPhone", "received tempF=$skinTempF at $timestamp")
        }

        WatchVitalsRepository.getInstance(this).updateVitals(
            bpm = if (bpm > 0) bpm else null,
            isOnWrist = isOnWrist,
            isCharging = isCharging,
            timestamp = timestamp,
            hrvRmssdMs = if (hrvRmssdMs != null && hrvRmssdMs > 0) hrvRmssdMs else null,
            stressLevel = stressLevel,
            isStressCalibrating = isStressCalibrating,
            stressHistory = stressHistory,
            skinTempF = skinTempF,
            skinTempBaselineF = skinTempBaselineF,
            skinTempBaselineDeltaF = skinTempDeltaF,
            skinTempStatus = skinTempStatus,
            skinTempHistory = skinTempHistory
        )
    }

    companion object {
        private const val TAG = "WatchVitalsListener"
    }
}
