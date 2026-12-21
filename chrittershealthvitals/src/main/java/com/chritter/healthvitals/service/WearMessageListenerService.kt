package com.chritter.healthvitals.service

import android.util.Log
import com.chritter.healthvitals.data.WatchStressDatabase
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class WearMessageListenerService : WearableListenerService() {

    private val listenerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        Log.d(TAG, "WearMessageListenerService onMessageReceived path: ${messageEvent.path}")
        when (messageEvent.path) {
            "/measure_temp" -> {
                Log.d(TAG, "Received /measure_temp request from phone. Triggering 45s skin temp measurement.")
                SensorStreamService.startService(applicationContext)
                SensorStreamService.triggerOnDemandSkinTemp(applicationContext)
            }
            "/vitals_ack" -> {
                handleVitalsAck(messageEvent)
            }
        }
    }

    private fun handleVitalsAck(messageEvent: MessageEvent) {
        val payload = String(messageEvent.data, Charsets.UTF_8)
        listenerScope.launch {
            try {
                val json = JSONObject(payload)
                val batchId = json.optString("batchId", "")
                val maxOutboxId = json.optLong("maxOutboxId", -1L)
                if (maxOutboxId < 0L) {
                    Log.w(TAG, "Ignoring /vitals_ack with invalid maxOutboxId=$maxOutboxId")
                    return@launch
                }
                WatchStressDatabase.dbMutex.withLock {
                    val db = WatchStressDatabase.getInstance(applicationContext)
                    val deleted = db.outboxDao().deleteUpToId(maxOutboxId)
                    if (deleted > 500) {
                        db.vacuum()
                    }
                    Log.d(TAG, "Processed /vitals_ack batchId=$batchId maxOutboxId=$maxOutboxId deleted=$deleted rows")
                }
                SensorStreamService.onVitalsAckProcessed(batchId, maxOutboxId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Error handling /vitals_ack", e)
            }
        }
    }

    override fun onDestroy() {
        listenerScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WearMessageListener"
    }
}
