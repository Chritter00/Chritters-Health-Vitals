package com.chritter.healthvitals.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import com.chritter.healthvitals.R
import com.chritter.healthvitals.data.WatchStressDatabase
import com.chritter.healthvitals.data.WatchStressReadingEntity
import com.chritter.healthvitals.data.WatchVitalsOutboxEntity
import com.chritter.healthvitals.model.BaselineStats
import com.chritter.healthvitals.model.StressMapper
import com.chritter.healthvitals.presentation.MainActivity
import com.chritter.healthvitals.receiver.ServiceWatchdogScheduler
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SensorState(
    val bpm: Int = 0,
    val isOnWrist: Boolean = true,
    val isCharging: Boolean = false,
    val hrStatus: Int? = null,
    val statusText: String = "Initializing...",
    val isStreaming: Boolean = false,
    val error: String? = null,
    val hrvRmssdMs: Int = 0,
    val stressLevel: String = "Low",
    val isStressCalibrating: Boolean = true,
    val stressHistory: List<Int> = emptyList(),
    val skinTempF: Float = 0f,
    val skinTempBaselineF: Float = 0f,
    val skinTempBaselineDeltaF: Float = 0f,
    val skinTempStatus: String = "Initializing sensor...",
    val skinTempHistory: List<Float> = emptyList(),
    // Developer Diagnostics & Live Telemetry
    val sdkConnState: String = "Disconnected",
    val supportedSkinTempTrackers: String = "Checking...",
    val trackerErrorText: String? = null,
    val activeTrackerType: String = "None",
    val isTrackerActive: Boolean = false,
    val trackerRemainingSec: Int = 0,
    val nextCycleSec: Int = 0,
    val lastRawTempC: Float? = null,
    val lastRawStatus: Int? = null,
    val lastRawTimestampMs: Long = 0L,
    val rawAndroidOnWrist: Boolean = true,
    val rawOffBodySensorValue: Float = 1f,
    val lastSyncTimestampMs: Long = 0L,
    val lastSyncResult: String = "None"
)

data class VitalsPacket(
    val bpm: Int,
    val isOnWrist: Boolean,
    val isCharging: Boolean = false,
    val timestamp: Long,
    val hrvRmssdMs: Int,
    val stressLevel: String,
    val isStressCalibrating: Boolean,
    val stressHistory: List<Int>,
    val skinTempF: Float,
    val skinTempBaselineF: Float,
    val skinTempBaselineDeltaF: Float,
    val skinTempStatus: String,
    val skinTempHistory: List<Float>
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("bpm", bpm)
        put("isOnWrist", isOnWrist)
        put("isCharging", isCharging)
        put("lastSyncTimestamp", timestamp)
        put("timestamp", timestamp)
        put("hrvRmssdMs", hrvRmssdMs)
        put("stressLevel", stressLevel)
        put("isStressCalibrating", isStressCalibrating)
        put("stressHistory", JSONArray(stressHistory))
        put("skinTempF", skinTempF.toDouble())
        put("skinTempBaselineF", skinTempBaselineF.toDouble())
        put("skinTempBaselineDeltaF", skinTempBaselineDeltaF.toDouble())
        put("skinTempStatus", skinTempStatus)
        put("skinTempHistory", JSONArray(skinTempHistory))
    }
}

class SensorStreamService : Service(), SensorEventListener {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var healthTrackingService: HealthTrackingService? = null
    @Volatile
    private var isHealthServiceConnected = false
    @Volatile
    private var isConnectingService = false

    private var hrHealthTracker: HealthTracker? = null
    private var skinTempHealthTracker: HealthTracker? = null

    private var skinTempDutyCycleJob: Job? = null
    private var onDemandSkinTempJob: Job? = null
    private var flushJob: Job? = null
    private var offWristDebounceJob: Job? = null
    private var hrTrackerRestartJob: Job? = null
    private var healthReconnectJob: Job? = null
    private var baselineRefreshJob: Job? = null
    private var dbMaintenanceJob: Job? = null
    private var backfillDrainJob: Job? = null
    private var healthReconnectAttempt: Int = 0
    @Volatile
    private var offWristDebounceIsHardware: Boolean = false
    @Volatile
    private var lastOpticalProbeElapsedMs: Long = 0L
    @Volatile
    private var lastHrCallbackElapsedMs: Long = 0L
    @Volatile
    private var lastDbPruneElapsedMs: Long = 0L
    @Volatile
    private var lastStressDbSaveElapsedMs: Long = 0L
    private val outboxThrottleLock = Any()
    @Volatile
    private var lastOutboxSaveElapsedMs: Long = 0L
    @Volatile
    private var lastOutboxWristState: Boolean? = null
    @Volatile
    private var lastOutboxChargingState: Boolean? = null
    @Volatile
    private var lastOutboxChargingChangeElapsedMs: Long = 0L
    private var outboxInsertsSincePrune: Int = 0
    private var lastOutboxPruneElapsedMs: Long = 0L
    @Volatile
    private var pendingAckBatchId: String? = null
    @Volatile
    private var pendingAckMaxId: Long = -1L
    @Volatile
    private var pendingAckSentElapsedMs: Long = 0L
    @Volatile
    private var cachedIsCharging: Boolean = false
    @Volatile
    private var chargingReceiverRegistered: Boolean = false
    @Volatile
    private var sensorListenersRegistered: Boolean = false
    @Volatile
    private var capabilityListenerRegistered: Boolean = false
    @Volatile
    private var lastPersistedOnWrist: Boolean? = null

    private val isBaselineRefreshInFlight = AtomicBoolean(false)
    private val isFlushScheduled = AtomicBoolean(false)
    private val isBackfillDrainInFlight = AtomicBoolean(false)

    private var flushWakeLock: PowerManager.WakeLock? = null
    private var dbWakeLock: PowerManager.WakeLock? = null
    private val flushMutex = Mutex()
    private val dbMutex: Mutex = WatchStressDatabase.dbMutex
    private val skinTempMutex = Mutex()

    private var sensorManager: SensorManager? = null
    private var offBodySensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var stepDetectorSensor: Sensor? = null
    private val accelBufferLock = Any()
    private val accelTimestampsNs = LongArray(MAX_ACCEL_SAMPLES)
    private val accelMagnitudes = DoubleArray(MAX_ACCEL_SAMPLES)
    private var accelHead: Int = 0
    private var accelCount: Int = 0
    private val stepTimestampsNs = ArrayDeque<Long>(MAX_STEP_SAMPLES) // SystemClock.elapsedRealtimeNanos()
    @Volatile
    private var lastAccelArrivalNs: Long = 0L

    @Volatile
    private var cachedWatchBaseline: BaselineStats? = null
    @Volatile
    private var lastBaselineRefreshTimeMs: Long = 0L
    @Volatile
    private var nextBaselineRetryAtMs: Long = 0L

    private val wristStateLock = Any()
    private val trackerLock = Any()
    private val healthServiceLock = Any()

    // Raw sensor off-wrist inputs
    @Volatile
    private var rawAndroidOnWrist: Boolean = true
    @Volatile
    private var rawSamsungOnWrist: Boolean = true

    // Confirmed on-wrist state (gated by false-positive debounce)
    @Volatile
    private var isConfirmedOnWrist: Boolean = true

    // Adaptive batching buffer (strictly bounded) and UI capability state
    private val vitalsBufferLock = Any()
    private val vitalsBuffer = ArrayDeque<VitalsPacket>(MAX_BUFFER_CAPACITY)
    @Volatile
    private var isForegroundUIActive: Boolean = false

    // Heart Rate Jitter & Spike Filtering state
    private var lastAcceptedBpm: Int = 0
    private var pendingSpikeCount: Int = 0
    private var pendingSpikeBpm: Int = 0
    private val medianWindow = ArrayDeque<Int>() // 5-sample rolling median
    private var emaBpm: Double = 0.0

    @Volatile
    private var lastValidBpm: Int = 0
    @Volatile
    private var lastEmittedBpm: Int = 0
    @Volatile
    private var lastEmitTimeMs: Long = 0L

    // Live Stress (HRV RMSSD) tracking state
    private val ibiBuffer = ArrayDeque<Int>() // Capped at 120 samples
    private val stressHistoryList = ArrayDeque<Int>()
    @Volatile
    private var lastValidHrvRmssdMs: Int = 0
    @Volatile
    private var lastValidStressLevel: String = "Low"
    @Volatile
    private var lastValidStressScore: Int = -1
    @Volatile
    private var lastValidIsStressCalibrating: Boolean = true
    @Volatile
    private var lastStressNullDebugLogMs: Long = 0L

    // Duty-Cycled Skin Temperature tracking state
    private val skinTempHistoryList = ArrayDeque<Float>()
    @Volatile
    private var lastValidSkinTempF: Float = 0f
    @Volatile
    private var lastValidSkinTempBaselineF: Float = 0f
    @Volatile
    private var lastValidSkinTempDeltaF: Float = 0f
    @Volatile
    private var lastValidSkinTempStatus: String = "Initializing sensor..."

    private val capabilityListener = CapabilityClient.OnCapabilityChangedListener { capabilityInfo ->
        val hasActiveUi = capabilityInfo.nodes.isNotEmpty()
        Log.d(TAG, "active_ui capability changed: nodes=${capabilityInfo.nodes.size}, hasActiveUi=$hasActiveUi")
        updateForegroundUIState(hasActiveUi)
    }

    private val chargingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_POWER_CONNECTED -> cachedIsCharging = true
                Intent.ACTION_POWER_DISCONNECTED -> {
                    cachedIsCharging = false
                    Log.d(TAG, "Power disconnected: re-evaluating on-wrist state and notifying phone immediately.")
                    evaluateOnWristState()
                    if (rawAndroidOnWrist) {
                        if (!isHealthServiceConnected) {
                            connectSamsungHealthService()
                        } else {
                            startHeartRateTracker()
                            if (skinTempDutyCycleJob?.isActive != true) {
                                startSkinTempDutyCycle()
                            }
                        }
                    }
                    val packetBpm = if (isConfirmedOnWrist) lastValidBpm else 0
                    enqueuePacket(bpm = packetBpm, isOnWrist = isConfirmedOnWrist, forceOutbox = true)
                    flushBufferInternal(isUrgentOverride = true)
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    cachedIsCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL ||
                        plugged > 0
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "SensorStreamService onCreate")
        activeInstance = this
        isRunning = true
        createNotificationChannel()
        if (!startForegroundServiceWithNotification()) {
            isRunning = false
            stopSelf()
            return
        }
        ServiceWatchdogScheduler.schedule(applicationContext)
        ServiceWatchdogWorker.schedule(applicationContext)

        registerChargingReceiver()
        setupCapabilityListener()
        setupAndroidOffBodySensor()
        persistOnWristState(!cachedIsCharging)
        connectSamsungHealthService()
        maintainWatchDatabaseAsync()
        if (flushJob?.isActive != true) {
            startFlushJob()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "SensorStreamService onStartCommand (intentNull=${intent == null}, startId=$startId)")
        isRunning = true
        createNotificationChannel()
        if (!startForegroundServiceWithNotification()) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceWatchdogScheduler.schedule(applicationContext)
        ServiceWatchdogWorker.schedule(applicationContext)

        // Ensure single-instance registrations remain idempotent across repeated watchdog starts.
        registerChargingReceiver()
        setupCapabilityListener()
        setupAndroidOffBodySensor()
        if (flushJob?.isActive != true) {
            startFlushJob()
        }

        val ensureTrackers = intent?.getBooleanExtra(EXTRA_ENSURE_TRACKERS, false) == true || intent == null
        if (!isHealthServiceConnected) {
            connectSamsungHealthService()
        } else if (isConfirmedOnWrist) {
            if (hasHeartRatePermissions()) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val hrIsMissing = hrHealthTracker == null
                val hrIsStale = lastHrCallbackElapsedMs > 0L && (nowElapsed - lastHrCallbackElapsedMs) > HR_STALE_RESTART_MS
                if (hrIsMissing || (ensureTrackers && hrIsStale)) {
                    Log.d(TAG, "onStartCommand: Starting Heart Rate tracker (missing=$hrIsMissing, stale=$hrIsStale)")
                    startHeartRateTracker()
                }
            }
            if (hasSkinTempPermissions() && skinTempDutyCycleJob?.isActive != true) {
                Log.d(TAG, "onStartCommand: Starting Skin Temp duty cycle (was inactive)")
                startSkinTempDutyCycle()
            }
        }
        if (intent?.getBooleanExtra(EXTRA_TRIGGER_ON_DEMAND_TEMP, false) == true) {
            triggerOnDemandSkinTempInternal()
        }
        return START_STICKY
    }

    private fun setupCapabilityListener() {
        if (capabilityListenerRegistered) return
        try {
            val capabilityClient = Wearable.getCapabilityClient(this)
            capabilityClient.addListener(capabilityListener, CAPABILITY_ACTIVE_UI)
            capabilityListenerRegistered = true
            capabilityClient.getCapability(CAPABILITY_ACTIVE_UI, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { capabilityInfo ->
                    if (!isRunning) return@addOnSuccessListener
                    val hasActiveUi = capabilityInfo.nodes.isNotEmpty()
                    Log.d(TAG, "Initial active_ui capability check: hasActiveUi=$hasActiveUi")
                    updateForegroundUIState(hasActiveUi)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Error checking active_ui capability: ${e.message}")
                }
        } catch (e: Throwable) {
            Log.w(TAG, "Error setting up CapabilityClient listener: ${e.message}")
        }
    }

    private fun unregisterCapabilityListener() {
        if (!capabilityListenerRegistered) return
        try {
            Wearable.getCapabilityClient(this).removeListener(capabilityListener)
        } catch (e: Throwable) {
            Log.w(TAG, "Error removing capability listener: ${e.message}")
        } finally {
            capabilityListenerRegistered = false
        }
    }

    private fun updateForegroundUIState(active: Boolean) {
        if (isForegroundUIActive != active) {
            isForegroundUIActive = active
            Log.d(TAG, "isForegroundUIActive updated to $active. Restarting flush job.")
            startFlushJob()
            if (active) {
                // Flush immediately when UI becomes active and drain any durable offline backfill
                flushBufferInternal(isUrgentOverride = true)
                drainBackfillOutboxIfConnected()
            }
        }
    }

    private fun registerChargingReceiver() {
        cachedIsCharging = isDeviceCharging(this)
        if (chargingReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            ContextCompat.registerReceiver(
                this,
                chargingReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            chargingReceiverRegistered = true
        } catch (e: Throwable) {
            Log.w(TAG, "Error registering charging receiver: ${e.message}")
        }
    }

    private fun unregisterChargingReceiver() {
        if (!chargingReceiverRegistered) return
        try {
            unregisterReceiver(chargingReceiver)
        } catch (e: Throwable) {
            Log.w(TAG, "Error unregistering charging receiver: ${e.message}")
        } finally {
            chargingReceiverRegistered = false
        }
    }

    private fun createWakeLock(tag: String): PowerManager.WakeLock? {
        return try {
            val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
            powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)?.apply {
                setReferenceCounted(false)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Error creating WakeLock ($tag): ${e.message}")
            null
        }
    }

    private fun getOrCreateFlushWakeLock(): PowerManager.WakeLock? {
        if (flushWakeLock == null) {
            flushWakeLock = createWakeLock("HealthVitals::SensorStreamFlushLock")
        }
        return flushWakeLock
    }

    private fun getOrCreateDbWakeLock(): PowerManager.WakeLock? {
        if (dbWakeLock == null) {
            dbWakeLock = createWakeLock("HealthVitals::SensorStreamDbLock")
        }
        return dbWakeLock
    }

    private suspend fun <T> withScopedWakeLock(
        lock: PowerManager.WakeLock?,
        timeoutMs: Long,
        block: suspend () -> T
    ): T {
        var acquired = false
        try {
            if (lock != null) {
                lock.acquire(timeoutMs)
                acquired = true
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Error acquiring WakeLock: ${e.message}")
        }
        return try {
            block()
        } finally {
            if (acquired) {
                try {
                    if (lock?.isHeld == true) {
                        lock.release()
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Error releasing WakeLock: ${e.message}")
                }
            }
        }
    }

    private suspend fun <T> awaitTask(task: Task<T>, timeoutMs: Long): T? {
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                task.addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }.addOnFailureListener { err ->
                    if (cont.isActive) cont.resumeWithException(err)
                }.addOnCanceledListener {
                    if (cont.isActive) cont.cancel()
                }
            }
        }
    }

    private fun hasHeartRatePermissions(): Boolean {
        val bodySensorsPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED

        val hrPerm = if (Build.VERSION.SDK_INT >= 36) {
            ContextCompat.checkSelfPermission(
                this,
                "android.permission.health.READ_HEART_RATE"
            ) == PackageManager.PERMISSION_GRANTED
        } else true

        return if (Build.VERSION.SDK_INT >= 36) {
            hrPerm || bodySensorsPerm
        } else {
            bodySensorsPerm
        }
    }

    private fun hasSkinTempPermissions(): Boolean {
        val samsungPerm = ContextCompat.checkSelfPermission(
            this,
            "com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA"
        ) == PackageManager.PERMISSION_GRANTED

        val bodySensorsPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED

        val skinTempPerm = if (Build.VERSION.SDK_INT >= 36) {
            ContextCompat.checkSelfPermission(this, "android.permission.health.READ_SKIN_TEMPERATURE") == PackageManager.PERMISSION_GRANTED
        } else true

        return if (Build.VERSION.SDK_INT >= 36) {
            skinTempPerm || (samsungPerm && bodySensorsPerm)
        } else {
            samsungPerm && bodySensorsPerm
        }
    }

    private fun updateSupportedTrackerTypes() {
        try {
            val capability = healthTrackingService?.trackingCapability
            val supportedTypes = capability?.supportHealthTrackerTypes ?: emptyList()
            Log.d(TAG, "Supported HealthTracker types: $supportedTypes")
            val skinTempTypes = supportedTypes.filter {
                it.name.contains("SKIN_TEMP", ignoreCase = true) || it == HealthTrackerType.SKIN_TEMPERATURE
            }.map {
                it.name.replace("SKIN_TEMPERATURE_", "").replace("SKIN_TEMPERATURE", "DEFAULT")
            }

            val summaryStr = if (skinTempTypes.isNotEmpty()) {
                skinTempTypes.joinToString(", ", prefix = "[", postfix = "]")
            } else {
                "[NONE]"
            }

            _sensorState.update { it.copy(supportedSkinTempTrackers = summaryStr) }
        } catch (e: Throwable) {
            Log.e(TAG, "Error querying tracking capabilities", e)
            _sensorState.update { it.copy(supportedSkinTempTrackers = "Err: ${e.message}") }
        }
    }

    override fun onDestroy() {
        Log.d(TAG, "SensorStreamService onDestroy")
        isRunning = false
        if (activeInstance === this) {
            activeInstance = null
        }
        unregisterCapabilityListener()
        unregisterChargingReceiver()
        offWristDebounceJob?.cancel()
        offWristDebounceJob = null
        hrTrackerRestartJob?.cancel()
        hrTrackerRestartJob = null
        healthReconnectJob?.cancel()
        healthReconnectJob = null
        skinTempDutyCycleJob?.cancel()
        skinTempDutyCycleJob = null
        onDemandSkinTempJob?.cancel()
        onDemandSkinTempJob = null
        flushJob?.cancel()
        flushJob = null
        baselineRefreshJob?.cancel()
        baselineRefreshJob = null
        dbMaintenanceJob?.cancel()
        dbMaintenanceJob = null
        backfillDrainJob?.cancel()
        backfillDrainJob = null
        stopTrackers()
        disconnectSamsungHealthService()
        unregisterOffBodySensor()
        clearAllBuffers()
        try {
            if (flushWakeLock?.isHeld == true) {
                flushWakeLock?.release()
            }
            if (dbWakeLock?.isHeld == true) {
                dbWakeLock?.release()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Error releasing WakeLock in onDestroy: ${e.message}")
        } finally {
            flushWakeLock = null
            dbWakeLock = null
        }
        serviceScope.cancel()
        _sensorState.update { SensorState(isOnWrist = false, statusText = "Stopped", isStreaming = false) }
        super.onDestroy()
    }

    private fun clearAccelBuffer() {
        synchronized(accelBufferLock) {
            accelHead = 0
            accelCount = 0
            lastAccelArrivalNs = 0L
        }
    }

    private fun clearAllBuffers() {
        synchronized(vitalsBufferLock) { vitalsBuffer.clear() }
        synchronized(ibiBuffer) { ibiBuffer.clear() }
        synchronized(medianWindow) { medianWindow.clear() }
        synchronized(stressHistoryList) { stressHistoryList.clear() }
        synchronized(skinTempHistoryList) { skinTempHistoryList.clear() }
        synchronized(stepTimestampsNs) { stepTimestampsNs.clear() }
        clearAccelBuffer()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d(TAG, "onTaskRemoved called - ensuring SensorStreamService remains active")
        ServiceWatchdogScheduler.schedule(applicationContext)
        ServiceWatchdogWorker.schedule(applicationContext)
        if (isConfirmedOnWrist && hasAnyHealthPermission(applicationContext)) {
            startService(applicationContext, ensureTrackers = true)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Heart Rate & Vitals Streamer",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Streams continuous live Heart Rate, Stress, and Skin Temp to companion phone app"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun startForegroundServiceWithNotification(): Boolean {
        return try {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("HealthVitals Streaming")
                .setContentText("Continuous Heart Rate, Stress & Temp streaming active")
                .setSmallIcon(R.drawable.ic_stress_head)
                .setContentIntent(pendingIntent)
                .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)

            try {
                val ongoingActivity = OngoingActivity.Builder(
                    applicationContext,
                    NOTIFICATION_ID,
                    notificationBuilder
                )
                    .setStaticIcon(R.drawable.ic_stress_head)
                    .setTouchIntent(pendingIntent)
                    .build()
                ongoingActivity.apply(applicationContext)
            } catch (e: Throwable) {
                Log.w(TAG, "OngoingActivity setup skipped: ${e.message}")
            }

            val notification: Notification = notificationBuilder.build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Error in startForeground", e)
            _sensorState.update {
                it.copy(sdkConnState = "Exception: ${e.javaClass.simpleName}: ${e.message}")
            }
            false
        }
    }

    private fun setupAndroidOffBodySensor() {
        if (sensorListenersRegistered) return
        try {
            sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager
            offBodySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)
                ?: sensorManager?.getDefaultSensor(34) // 34 = TYPE_LOW_LATENCY_OFFBODY_DETECT

            accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            stepDetectorSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)

            rawAndroidOnWrist = true
            isConfirmedOnWrist = true
            _sensorState.update { it.copy(isOnWrist = true) }

            var registeredAny = false
            offBodySensor?.let { sensor ->
                if (sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL) == true) {
                    registeredAny = true
                }
            }
            accelSensor?.let { sensor ->
                if (sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL, 5_000_000) == true) {
                    registeredAny = true
                }
            }
            stepDetectorSensor?.let { sensor ->
                if (sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL, 5_000_000) == true) {
                    registeredAny = true
                }
            }
            sensorListenersRegistered = registeredAny
        } catch (e: Throwable) {
            Log.w(TAG, "Off-body/motion sensor setup warning: ${e.message}")
        }
    }

    private fun unregisterOffBodySensor() {
        try {
            sensorManager?.unregisterListener(this)
        } catch (e: Throwable) {
            Log.w(TAG, "Off-body sensor unregister error: ${e.message}")
        } finally {
            sensorListenersRegistered = false
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        val type = event.sensor.type
        if (type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT || type == 34) {
            val value = event.values.getOrNull(0) ?: 1f
            rawAndroidOnWrist = (value == 1f)
            Log.d(TAG, "Android OffBody Sensor value: $value (rawAndroidOnWrist=$rawAndroidOnWrist)")
            _sensorState.update {
                it.copy(
                    rawAndroidOnWrist = rawAndroidOnWrist,
                    rawOffBodySensorValue = value
                )
            }
            evaluateOnWristState()
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            val values = event.values
            val x = if (values.size > 0) values[0] else 0f
            val y = if (values.size > 1) values[1] else 0f
            val z = if (values.size > 2) values[2] else 0f
            val mag = sqrt((x * x + y * y + z * z).toDouble())
            val timestampNs = event.timestamp
            lastAccelArrivalNs = SystemClock.elapsedRealtimeNanos()
            synchronized(accelBufferLock) {
                if (accelCount > 0) {
                    val lastIdx = (accelHead + accelCount - 1) % MAX_ACCEL_SAMPLES
                    if (timestampNs < accelTimestampsNs[lastIdx]) {
                        accelHead = 0
                        accelCount = 0
                    }
                }
                if (accelCount == MAX_ACCEL_SAMPLES) {
                    accelHead = (accelHead + 1) % MAX_ACCEL_SAMPLES
                    accelCount--
                }
                val writeIdx = (accelHead + accelCount) % MAX_ACCEL_SAMPLES
                accelTimestampsNs[writeIdx] = timestampNs
                accelMagnitudes[writeIdx] = mag
                accelCount++
                while (accelCount > 0 && timestampNs - accelTimestampsNs[accelHead] > MOTION_ACCEL_WINDOW_NS) {
                    accelHead = (accelHead + 1) % MAX_ACCEL_SAMPLES
                    accelCount--
                }
            }
        } else if (type == Sensor.TYPE_STEP_DETECTOR || type == Sensor.TYPE_STEP_COUNTER) {
            val nowNs = SystemClock.elapsedRealtimeNanos()
            synchronized(stepTimestampsNs) {
                if (stepTimestampsNs.isNotEmpty() && nowNs < stepTimestampsNs.last()) {
                    stepTimestampsNs.clear()
                }
                while (stepTimestampsNs.size >= MAX_STEP_SAMPLES) {
                    stepTimestampsNs.removeFirst()
                }
                stepTimestampsNs.addLast(nowNs)
                while (stepTimestampsNs.isNotEmpty() && nowNs - stepTimestampsNs.first() > MOTION_STEP_WINDOW_NS) {
                    stepTimestampsNs.removeFirst()
                }
            }
            val nowElapsedMs = SystemClock.elapsedRealtime()
            if (!isConfirmedOnWrist && rawAndroidOnWrist && !checkIsCharging() &&
                (nowElapsedMs - lastOpticalProbeElapsedMs) >= OPTICAL_RECOVERY_PROBE_COOLDOWN_MS
            ) {
                lastOpticalProbeElapsedMs = nowElapsedMs
                Log.d(TAG, "Step detected while hardware on-wrist; probing optical recovery.")
                transitionToOnWrist()
            }
        }
    }

    private fun isMotionActiveInWindow(): Boolean {
        val nowNs = SystemClock.elapsedRealtimeNanos()

        val recentStepCount = synchronized(stepTimestampsNs) {
            while (stepTimestampsNs.isNotEmpty() && nowNs - stepTimestampsNs.first() > MOTION_STEP_WINDOW_NS) {
                stepTimestampsNs.removeFirst()
            }
            stepTimestampsNs.size
        }
        if (recentStepCount >= MOTION_MIN_STEP_COUNT) {
            return true
        }

        val lastArrival = lastAccelArrivalNs
        if (lastArrival <= 0L || (nowNs - lastArrival) > MOTION_ACCEL_WINDOW_NS) {
            clearAccelBuffer()
            return false
        }

        val stdDev: Double
        synchronized(accelBufferLock) {
            if (accelCount == 0) return false
            val latestIdx = (accelHead + accelCount - 1) % MAX_ACCEL_SAMPLES
            val latestEventNs = accelTimestampsNs[latestIdx]
            while (accelCount > 0 && latestEventNs - accelTimestampsNs[accelHead] > MOTION_ACCEL_WINDOW_NS) {
                accelHead = (accelHead + 1) % MAX_ACCEL_SAMPLES
                accelCount--
            }
            if (accelCount < 10) return false
            var sum = 0.0
            for (i in 0 until accelCount) {
                sum += accelMagnitudes[(accelHead + i) % MAX_ACCEL_SAMPLES]
            }
            val mean = sum / accelCount
            var sumSq = 0.0
            for (i in 0 until accelCount) {
                val diff = accelMagnitudes[(accelHead + i) % MAX_ACCEL_SAMPLES] - mean
                sumSq += diff * diff
            }
            stdDev = sqrt(sumSq / accelCount)
        }
        return stdDev > MOTION_ACCEL_STDDEV_THRESHOLD
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun persistOnWristState(onWrist: Boolean) {
        if (lastPersistedOnWrist == onWrist) return
        try {
            getSharedPreferences(PREFS_SERVICE_STATE, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_LAST_KNOWN_ON_WRIST, onWrist)
                .apply()
            lastPersistedOnWrist = onWrist
        } catch (e: Throwable) {
            Log.w(TAG, "Error persisting on-wrist state: ${e.message}")
        }
    }

    private fun evaluateOnWristState() {
        val shouldCancelDebounce: Boolean
        val shouldTransitionOn: Boolean
        val shouldStartDebounce: Boolean
        val hardwareOffWrist: Boolean
        synchronized(wristStateLock) {
            val hasHardwareOffBodySensor = offBodySensor != null
            // Optical hrStatus == -3 alone must never trigger off-wrist when hardware off-body reports on-wrist.
            // Fall back to rawSamsungOnWrist only when the hardware off-body sensor is unavailable.
            val rawIsOnWrist = if (hasHardwareOffBodySensor) {
                rawAndroidOnWrist
            } else {
                rawAndroidOnWrist && rawSamsungOnWrist
            }
            hardwareOffWrist = hasHardwareOffBodySensor && !rawAndroidOnWrist
            if (rawIsOnWrist) {
                shouldCancelDebounce = true
                shouldTransitionOn = !isConfirmedOnWrist
                shouldStartDebounce = false
            } else {
                shouldCancelDebounce = offWristDebounceJob?.isActive == true && !offWristDebounceIsHardware && hardwareOffWrist
                shouldTransitionOn = false
                shouldStartDebounce = isConfirmedOnWrist && (offWristDebounceJob?.isActive != true || shouldCancelDebounce)
            }
        }

        if (shouldCancelDebounce) {
            // Cancel any pending off-wrist debounce timer immediately (or upgrade optical fallback debounce to 7s hardware debounce)
            offWristDebounceJob?.cancel()
            offWristDebounceJob = null
        }

        if (shouldTransitionOn) {
            Log.d(TAG, "Raw on-wrist confirmed. Transitioning to ON-WRIST state immediately.")
            transitionToOnWrist()
        } else if (shouldStartDebounce) {
            val debounceMs = if (hardwareOffWrist) OFF_WRIST_DEBOUNCE_MS else OPTICAL_OFF_WRIST_DEBOUNCE_MS
            offWristDebounceIsHardware = hardwareOffWrist
            Log.d(TAG, "Raw off-wrist detected (hardware=$hardwareOffWrist). Starting ${debounceMs}ms false-positive debounce timer.")
            offWristDebounceJob = serviceScope.launch {
                delay(debounceMs)
                val shouldTransitionOff = synchronized(wristStateLock) {
                    val stillOffWrist = if (offBodySensor != null) {
                        !rawAndroidOnWrist
                    } else {
                        !(rawAndroidOnWrist && rawSamsungOnWrist)
                    }
                    stillOffWrist && isConfirmedOnWrist
                }
                if (shouldTransitionOff) {
                    Log.d(TAG, "Off-wrist state maintained for ${debounceMs}ms. Declaring confirmed OFF-WRIST.")
                    transitionToOffWrist()
                } else {
                    Log.d(TAG, "Debounce timer expired but wrist detected; suppressing false off-wrist event.")
                }
            }
        }
    }

    private fun transitionToOffWrist() {
        synchronized(wristStateLock) {
            val backOnWrist = if (offBodySensor != null) {
                rawAndroidOnWrist
            } else {
                rawAndroidOnWrist && rawSamsungOnWrist
            }
            if (backOnWrist) {
                Log.d(TAG, "transitionToOffWrist aborted: watch already back on wrist.")
                return
            }
            isConfirmedOnWrist = false
            rawSamsungOnWrist = true
        }
        persistOnWristState(false)
        Log.d(TAG, "Watch is OFF-WRIST. Unsetting optical & temp trackers completely to save power.")

        // Unregister PPG LEDs and temperature trackers completely
        hrTrackerRestartJob?.cancel()
        hrTrackerRestartJob = null
        healthReconnectJob?.cancel()
        healthReconnectJob = null
        stopTrackers()
        skinTempDutyCycleJob?.cancel()

        // Clear stale IBIs and motion history so post-gap calibration starts clean
        synchronized(ibiBuffer) { ibiBuffer.clear() }
        clearAccelBuffer()
        synchronized(stepTimestampsNs) { stepTimestampsNs.clear() }

        lastValidSkinTempStatus = "Off Wrist — paused"
        _sensorState.update { currentState ->
            currentState.copy(
                bpm = 0,
                isOnWrist = false,
                isCharging = checkIsCharging(),
                isStressCalibrating = false,
                isStreaming = false,
                statusText = "Watch Off-Wrist",
                skinTempStatus = lastValidSkinTempStatus
            )
        }

        enqueuePacket(bpm = 0, isOnWrist = false, forceOutbox = true)
        flushBufferInternal(isUrgentOverride = true)
    }

    private fun transitionToOnWrist() {
        synchronized(wristStateLock) {
            if (isConfirmedOnWrist && hrHealthTracker != null) {
                return
            }
            isConfirmedOnWrist = true
            rawSamsungOnWrist = true
        }
        persistOnWristState(true)
        lastHrCallbackElapsedMs = SystemClock.elapsedRealtime()
        Log.d(TAG, "Watch is ON-WRIST again. Re-registering trackers immediately.")

        // Reset transient motion spike caused by picking up and buckling the watch
        clearAccelBuffer()
        synchronized(stepTimestampsNs) { stepTimestampsNs.clear() }
        lastStressNullDebugLogMs = 0L

        if (lastValidSkinTempStatus.contains("Off Wrist")) {
            lastValidSkinTempStatus = if (lastValidSkinTempF > 0f) {
                if (lastValidSkinTempBaselineF > 0f) {
                    String.format(Locale.US, "Steady (%+.1f°F)", lastValidSkinTempDeltaF)
                } else {
                    "Initializing sensor..."
                }
            } else {
                "Initializing sensor..."
            }
        }

        _sensorState.update { currentState ->
            currentState.copy(
                isOnWrist = true,
                statusText = "Streaming live HR & Stress...",
                skinTempStatus = lastValidSkinTempStatus
            )
        }

        if (!isHealthServiceConnected) {
            connectSamsungHealthService()
        } else {
            startHeartRateTracker()
            if (skinTempDutyCycleJob?.isActive != true) {
                startSkinTempDutyCycle()
            }
        }

        enqueuePacket(bpm = lastValidBpm, isOnWrist = true, forceOutbox = true)
        flushBufferInternal(isUrgentOverride = true)
    }

    private fun scheduleHealthServiceReconnect() {
        if (!isRunning || !isConfirmedOnWrist) return
        if (healthReconnectJob?.isActive == true) return
        val backoffMs = when (healthReconnectAttempt) {
            0 -> 5_000L
            1 -> 15_000L
            2 -> 30_000L
            3 -> 60_000L
            else -> 300_000L
        }
        healthReconnectAttempt = minOf(healthReconnectAttempt + 1, 5)
        healthReconnectJob = serviceScope.launch {
            Log.d(TAG, "Scheduling Samsung Health Service reconnect in ${backoffMs}ms (attempt=$healthReconnectAttempt)")
            delay(backoffMs)
            if (isRunning && isConfirmedOnWrist && !isHealthServiceConnected) {
                connectSamsungHealthService()
            }
        }
    }

    private fun connectSamsungHealthService() {
        synchronized(healthServiceLock) {
            if (!isRunning) return
            if (isHealthServiceConnected) {
                Log.d(TAG, "connectSamsungHealthService: Already connected")
                return
            }
            if (isConnectingService) {
                Log.d(TAG, "connectSamsungHealthService: Connection already in progress")
                return
            }

            // Disconnect any stale HealthTrackingService before creating a replacement.
            try {
                healthTrackingService?.disconnectService()
            } catch (e: Throwable) {
                Log.w(TAG, "Error disconnecting stale HealthTrackingService: ${e.message}")
            } finally {
                healthTrackingService = null
            }

            isConnectingService = true
            _sensorState.update {
                it.copy(
                    sdkConnState = "Connecting...",
                    statusText = "Connecting to Samsung Health Service...",
                    isStreaming = false
                )
            }

            val connectionListener = object : ConnectionListener {
                override fun onConnectionSuccess() {
                    if (!isRunning) {
                        disconnectSamsungHealthService()
                        return
                    }
                    Log.d(TAG, "Samsung Health Service connected successfully")
                    isConnectingService = false
                    isHealthServiceConnected = true
                    healthReconnectAttempt = 0
                    healthReconnectJob?.cancel()
                    healthReconnectJob = null
                    _sensorState.update {
                        it.copy(
                            sdkConnState = "Connected",
                            statusText = "Connected to Samsung Health",
                            error = null
                        )
                    }
                    updateSupportedTrackerTypes()
                    if (isConfirmedOnWrist) {
                        if (hrHealthTracker == null) {
                            startHeartRateTracker()
                        }
                        if (skinTempDutyCycleJob?.isActive != true) {
                            startSkinTempDutyCycle()
                        }
                    }
                }

                override fun onConnectionEnded() {
                    Log.d(TAG, "Samsung Health Service connection ended")
                    isConnectingService = false
                    isHealthServiceConnected = false
                    stopTrackers()
                    _sensorState.update {
                        it.copy(
                            sdkConnState = "Ended",
                            statusText = "Disconnected",
                            isStreaming = false
                        )
                    }
                    if (isRunning) {
                        scheduleHealthServiceReconnect()
                    }
                }

                override fun onConnectionFailed(e: HealthTrackerException) {
                    Log.e("SkinTempWatch", "HealthTrackingService failed: ${e.errorCode}", e)
                    isConnectingService = false
                    isHealthServiceConnected = false
                    stopTrackers()
                    val connState = "FAILED: ${e.errorCode} (hasResolution=${e.hasResolution()})"
                    val errStatusText = "Health Service Error (${e.errorCode})"
                    _sensorState.update {
                        it.copy(
                            sdkConnState = connState,
                            statusText = "Connection error: ${e.errorCode}",
                            supportedSkinTempTrackers = "FAILED: ${e.errorCode}",
                            skinTempStatus = errStatusText,
                            trackerErrorText = "SDK Fail: ${e.errorCode}",
                            isStreaming = false,
                            error = "ErrorCode ${e.errorCode}"
                        )
                    }
                    if (isRunning) {
                        scheduleHealthServiceReconnect()
                    }
                }
            }

            try {
                healthTrackingService = HealthTrackingService(connectionListener, applicationContext)
                healthTrackingService?.connectService()
            } catch (e: Exception) {
                Log.e(TAG, "Error initializing HealthTrackingService", e)
                isConnectingService = false
                isHealthServiceConnected = false
                healthTrackingService = null
                val connState = "Exception: ${e.javaClass.simpleName}: ${e.message}"
                val errStatusText = "Service Init Failed"
                _sensorState.update {
                    it.copy(
                        sdkConnState = connState,
                        statusText = errStatusText,
                        supportedSkinTempTrackers = "Init Failed",
                        skinTempStatus = errStatusText,
                        trackerErrorText = e.message ?: "Init Exception",
                        error = e.message,
                        isStreaming = false
                    )
                }
                scheduleHealthServiceReconnect()
            }
        }
    }

    private fun startHeartRateTracker() {
        synchronized(trackerLock) {
            if (!isHealthServiceConnected || healthTrackingService == null || !isConfirmedOnWrist) {
                Log.w(TAG, "Cannot start Heart Rate Tracker: service not connected or device off-wrist")
                return
            }
            if (!hasHeartRatePermissions()) {
                Log.w(TAG, "Cannot start Heart Rate Tracker: missing heart rate / body sensors permission")
                _sensorState.update {
                    it.copy(statusText = "Permissions missing", error = "Missing HR permission", isStreaming = false)
                }
                return
            }
            try {
                hrHealthTracker?.unsetEventListener()
                val supportedTypes = healthTrackingService?.trackingCapability?.supportHealthTrackerTypes ?: emptyList()
                val trackerType = when {
                    supportedTypes.isEmpty() || supportedTypes.contains(HealthTrackerType.HEART_RATE_CONTINUOUS) ->
                        HealthTrackerType.HEART_RATE_CONTINUOUS
                    supportedTypes.contains(HealthTrackerType.HEART_RATE) ->
                        HealthTrackerType.HEART_RATE
                    else -> HealthTrackerType.HEART_RATE_CONTINUOUS
                }
                hrHealthTracker = healthTrackingService?.getHealthTracker(trackerType)
                if (hrHealthTracker == null) {
                    _sensorState.update {
                        it.copy(statusText = "HR Tracker Unavailable", error = "Tracker null", isStreaming = false)
                    }
                    return
                }

                hrHealthTracker?.setEventListener(hrTrackerEventListener)
                lastHrCallbackElapsedMs = SystemClock.elapsedRealtime()
                try {
                    hrHealthTracker?.flush()
                } catch (flushEx: Throwable) {
                    Log.w(TAG, "Flush HR tracker on start warning: ${flushEx.message}")
                }
                _sensorState.update {
                    it.copy(statusText = "Streaming live HR & Stress...", isStreaming = true, error = null)
                }
                Log.d(TAG, "Heart rate tracker ($trackerType) started successfully")
            } catch (e: Throwable) {
                Log.e(TAG, "Error starting Heart Rate Tracker", e)
                hrHealthTracker = null
                _sensorState.update {
                    it.copy(statusText = "Tracker error: ${e.message}", error = e.message, isStreaming = false)
                }
            }
        }
    }

    private fun getSavedBaselineF(): Float {
        val prefs = getSharedPreferences(PREFS_SKIN_TEMP, MODE_PRIVATE)
        return prefs.getFloat(KEY_BASELINE_EMA, 0f)
    }

    private fun updateEmaBaseline(tempF: Float): Float {
        val prefs = getSharedPreferences(PREFS_SKIN_TEMP, MODE_PRIVATE)
        val saved = prefs.getFloat(KEY_BASELINE_EMA, 0f)
        val newBaseline = if (saved <= 0f) {
            tempF
        } else {
            0.1f * tempF + 0.9f * saved
        }
        prefs.edit().putFloat(KEY_BASELINE_EMA, newBaseline).apply()
        return newBaseline
    }

    private fun startSkinTempDutyCycle() {
        skinTempDutyCycleJob?.cancel()
        skinTempDutyCycleJob = serviceScope.launch {
            var nextCycleTimestamp: Long
            while (isActive) {
                if (!isConfirmedOnWrist) {
                    delay(30_000L)
                    continue
                }
                if (!isHealthServiceConnected) {
                    Log.d(TAG, "Duty cycle: Health service not connected, attempting reconnection...")
                    connectSamsungHealthService()
                    delay(5_000L)
                    continue
                }
                if (hrHealthTracker == null && hasHeartRatePermissions()) {
                    Log.d(TAG, "Duty cycle: Heart rate tracker was null while on-wrist; restarting")
                    startHeartRateTracker()
                }
                if (!hasSkinTempPermissions()) {
                    nextCycleTimestamp = System.currentTimeMillis() + SKIN_TEMP_DUTY_CYCLE_INTERVAL_MS
                } else {
                    performSkinTempMeasurementWindow(durationMs = SKIN_TEMP_MEASURE_DURATION_MS)
                    nextCycleTimestamp = System.currentTimeMillis() + SKIN_TEMP_DUTY_CYCLE_INTERVAL_MS
                }
                var remainingWaitMs = nextCycleTimestamp - System.currentTimeMillis()
                while (isActive && remainingWaitMs > 0) {
                    if (isForegroundUIActive) {
                        val secLeft = (remainingWaitMs / 1000L).toInt()
                        _sensorState.update { it.copy(nextCycleSec = secLeft) }
                        delay(1000L)
                    } else {
                        val sleepMs = minOf(remainingWaitMs, 15_000L)
                        delay(sleepMs)
                    }
                    remainingWaitMs = nextCycleTimestamp - System.currentTimeMillis()
                }
            }
        }
    }

    private suspend fun performSkinTempMeasurementWindow(
        durationMs: Long = SKIN_TEMP_MEASURE_DURATION_MS,
        isQuickMeasure: Boolean = false
    ) = skinTempMutex.withLock {
        if (!isHealthServiceConnected || healthTrackingService == null) {
            Log.w("SkinTempWatch", "Cannot perform skin temp measurement: service disconnected")
            lastValidSkinTempStatus = "Service disconnected"
            _sensorState.update { it.copy(skinTempStatus = lastValidSkinTempStatus, isTrackerActive = false) }
            return@withLock
        }

        if (!isConfirmedOnWrist) {
            Log.w("SkinTempWatch", "Cannot perform skin temp measurement: watch off-wrist")
            lastValidSkinTempStatus = "Off Wrist — paused"
            _sensorState.update { it.copy(skinTempStatus = lastValidSkinTempStatus, isTrackerActive = false) }
            return@withLock
        }

        if (!hasSkinTempPermissions()) {
            Log.w("SkinTempWatch", "Cannot perform skin temp measurement: missing permissions")
            lastValidSkinTempStatus = "Permissions missing"
            _sensorState.update {
                it.copy(
                    skinTempStatus = lastValidSkinTempStatus,
                    trackerErrorText = "Missing permissions",
                    isTrackerActive = false
                )
            }
            return@withLock
        }

        var countdownJob: Job? = null
        try {
            lastValidSkinTempBaselineF = getSavedBaselineF()
            updateSupportedTrackerTypes()

            val capability = healthTrackingService?.trackingCapability
            val supportedTypes = capability?.supportHealthTrackerTypes ?: emptyList()
            Log.d("SkinTempWatch", "HealthTrackingService capability supported types: $supportedTypes")

            // PREFER SKIN_TEMPERATURE_ON_DEMAND over SKIN_TEMPERATURE_CONTINUOUS for active measurements!
            val trackerType = when {
                supportedTypes.contains(HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND) -> HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND
                supportedTypes.contains(HealthTrackerType.SKIN_TEMPERATURE) -> HealthTrackerType.SKIN_TEMPERATURE
                supportedTypes.contains(HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS) -> HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS
                else -> null
            }

            if (trackerType != null) {
                val trackerTypeName = trackerType.name.replace("SKIN_TEMPERATURE_", "").replace("SKIN_TEMPERATURE", "DEFAULT")
                Log.d("SkinTempWatch", "Starting max ${durationMs}ms skin temp measurement window (type=$trackerTypeName, isQuickMeasure=$isQuickMeasure)")

                try {
                    synchronized(trackerLock) {
                        skinTempHealthTracker?.unsetEventListener()
                        skinTempHealthTracker = healthTrackingService?.getHealthTracker(trackerType)
                    }
                } catch (e: Throwable) {
                    Log.e("SkinTempWatch", "Exception calling getHealthTracker for type $trackerType", e)
                    val errStr = "getHealthTracker Err: ${e.message}"
                    lastValidSkinTempStatus = errStr
                    _sensorState.update {
                        it.copy(
                            skinTempStatus = lastValidSkinTempStatus,
                            trackerErrorText = e.message ?: "getHealthTracker error",
                            activeTrackerType = trackerTypeName,
                            isTrackerActive = false
                        )
                    }
                    return@withLock
                }

                if (skinTempHealthTracker == null) {
                    Log.e("SkinTempWatch", "getHealthTracker returned null for type $trackerType")
                    val errStr = "Tracker null ($trackerTypeName)"
                    lastValidSkinTempStatus = errStr
                    _sensorState.update {
                        it.copy(
                            skinTempStatus = lastValidSkinTempStatus,
                            trackerErrorText = errStr,
                            activeTrackerType = trackerTypeName,
                            isTrackerActive = false
                        )
                    }
                    return@withLock
                }

                val windowCompletion = CompletableDeferred<Unit>()
                var consecutiveValidCount = 0
                var lastReceivedStatus: Int? = null

                var remainingSec = (durationMs / 1000L).toInt()
                _sensorState.update {
                    it.copy(
                        isTrackerActive = true,
                        activeTrackerType = trackerTypeName,
                        trackerErrorText = null,
                        trackerRemainingSec = remainingSec,
                        skinTempStatus = if (lastValidSkinTempF > 0f && !it.skinTempStatus.contains("Timed out")) it.skinTempStatus else "Measuring skin temp ($trackerTypeName)..."
                    )
                }

                countdownJob = serviceScope.launch {
                    while (isActive && remainingSec > 0) {
                        delay(1000L)
                        remainingSec--
                        if (isForegroundUIActive) {
                            _sensorState.update { it.copy(trackerRemainingSec = remainingSec) }
                        }

                        // Flush periodically if no valid reading received yet
                        if (remainingSec % 5 == 0 && consecutiveValidCount == 0) {
                            try {
                                skinTempHealthTracker?.flush()
                                Log.d("SkinTempWatch", "Periodic flush requested for $trackerTypeName at remainingSec=$remainingSec")
                            } catch (flushEx: Throwable) {
                                Log.w("SkinTempWatch", "Periodic flush failed: ${flushEx.message}")
                            }
                        }
                    }
                }

                val windowEventListener = object : HealthTracker.TrackerEventListener {
                    override fun onDataReceived(dataPoints: List<DataPoint>) {
                        if (!isConfirmedOnWrist) return

                        for (dp in dataPoints) {
                            val status = dp.getValue(ValueKey.SkinTemperatureSet.STATUS) ?: -1
                            val tempC = dp.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE) ?: 0f
                            val now = System.currentTimeMillis()

                            lastReceivedStatus = status

                            // LOG EVERY CALLBACK UNCONDITIONALLY
                            Log.d("SkinTempWatch", "rawTempC=$tempC status=$status isOnWrist=$isConfirmedOnWrist tracker=$trackerTypeName")

                            _sensorState.update {
                                it.copy(
                                    lastRawTempC = tempC,
                                    lastRawStatus = status,
                                    lastRawTimestampMs = now
                                )
                            }

                            val isValid = (status == 0 && tempC in 20.0f..45.0f && !tempC.isNaN())

                            if (!isValid) {
                                consecutiveValidCount = 0
                                val statusMsg = "Calibrating (status=$status)..."
                                lastValidSkinTempStatus = statusMsg
                                _sensorState.update { it.copy(skinTempStatus = statusMsg) }
                            } else {
                                val tempF = (tempC * 9f / 5f) + 32f
                                val roundedF = (tempF * 10f).roundToInt() / 10f

                                val baselineF = updateEmaBaseline(roundedF)
                                val roundedBaselineF = (baselineF * 10f).roundToInt() / 10f
                                val deltaF = ((roundedF - roundedBaselineF) * 10f).roundToInt() / 10f

                                val trendStatus = when {
                                    deltaF >= 0.3f -> String.format(Locale.US, "Warming up (+%.1f°F)", deltaF)
                                    deltaF <= -0.3f -> String.format(Locale.US, "Cooling down (%.1f°F)", deltaF)
                                    else -> String.format(Locale.US, "Steady (%+.1f°F)", deltaF)
                                }

                                synchronized(skinTempHistoryList) {
                                    if (skinTempHistoryList.size >= 30) skinTempHistoryList.removeFirst()
                                    skinTempHistoryList.addLast(roundedF)
                                }

                                lastValidSkinTempF = roundedF
                                lastValidSkinTempBaselineF = roundedBaselineF
                                lastValidSkinTempDeltaF = deltaF
                                lastValidSkinTempStatus = trendStatus

                                val currentSkinTempHist = synchronized(skinTempHistoryList) { skinTempHistoryList.toList() }

                                _sensorState.update {
                                    it.copy(
                                        skinTempF = lastValidSkinTempF,
                                        skinTempBaselineF = lastValidSkinTempBaselineF,
                                        skinTempBaselineDeltaF = lastValidSkinTempDeltaF,
                                        skinTempStatus = lastValidSkinTempStatus,
                                        skinTempHistory = currentSkinTempHist,
                                        trackerErrorText = null
                                    )
                                }

                                enqueuePacket(
                                    bpm = lastValidBpm,
                                    isOnWrist = true,
                                    forceOutbox = (consecutiveValidCount == 0)
                                )

                                consecutiveValidCount++
                                Log.d("SkinTempWatch", "Valid reading #$consecutiveValidCount: tempF=$roundedF status=$status")

                                if (consecutiveValidCount >= 2 || isQuickMeasure) {
                                    Log.d("SkinTempWatch", "Captured valid skin temp reading ($roundedF°F). Forcing immediate Data Layer flush.")
                                    flushBufferInternal(isUrgentOverride = true)

                                    if (consecutiveValidCount >= 2 && !windowCompletion.isCompleted) {
                                        windowCompletion.complete(Unit)
                                    }
                                }
                            }
                        }
                    }

                    override fun onFlushCompleted() {
                        Log.d("SkinTempWatch", "onFlushCompleted called for $trackerTypeName")
                    }

                    override fun onError(error: HealthTracker.TrackerError) {
                        Log.e("SkinTempWatch", "SkinTempTracker onError: $error")
                        val errStr = "Tracker Err: ${error.name}"
                        lastValidSkinTempStatus = errStr
                        _sensorState.update {
                            it.copy(
                                skinTempStatus = lastValidSkinTempStatus,
                                trackerErrorText = error.name,
                                isTrackerActive = false,
                                trackerRemainingSec = 0
                            )
                        }
                        if (!windowCompletion.isCompleted) {
                            windowCompletion.complete(Unit)
                        }
                    }
                }

                try {
                    skinTempHealthTracker?.setEventListener(windowEventListener)
                    Log.d("SkinTempWatch", "Registered event listener for $trackerTypeName")
                    try {
                        skinTempHealthTracker?.flush()
                        Log.d("SkinTempWatch", "Initial flush requested for $trackerTypeName")
                    } catch (flushEx: Throwable) {
                        Log.w("SkinTempWatch", "Initial flush failed: ${flushEx.message}")
                    }
                } catch (e: Throwable) {
                    Log.e("SkinTempWatch", "Error setting listener on skin temp tracker", e)
                    val errStr = "SetListener Err: ${e.message}"
                    lastValidSkinTempStatus = errStr
                    _sensorState.update {
                        it.copy(
                            skinTempStatus = lastValidSkinTempStatus,
                            trackerErrorText = e.message ?: "SetListener Error",
                            isTrackerActive = false,
                            trackerRemainingSec = 0
                        )
                    }
                    return@withLock
                }

                val completedInTime = withTimeoutOrNull(durationMs) {
                    windowCompletion.await()
                }

                if (completedInTime == null && consecutiveValidCount < 2) {
                    val timeoutStatus = if (lastReceivedStatus != null) {
                        "Timed out (last status=$lastReceivedStatus)"
                    } else {
                        "Timed out (no data)"
                    }
                    Log.w("SkinTempWatch", "Skin temp window timed out after ${durationMs}ms. $timeoutStatus")
                    lastValidSkinTempStatus = timeoutStatus
                    _sensorState.update {
                        it.copy(
                            skinTempStatus = lastValidSkinTempStatus,
                            isTrackerActive = false,
                            trackerRemainingSec = 0
                        )
                    }
                    enqueuePacket(bpm = lastValidBpm, isOnWrist = isConfirmedOnWrist)
                    flushBufferInternal(isUrgentOverride = true)
                } else {
                    _sensorState.update {
                        it.copy(
                            isTrackerActive = false,
                            trackerRemainingSec = 0
                        )
                    }
                }
                Log.d("SkinTempWatch", "Skin temp measurement window finished. Tracker unregistered.")
            } else {
                Log.w("SkinTempWatch", "Skin temp tracking not supported on this device")
                lastValidSkinTempStatus = "Unsupported on device"
                _sensorState.update {
                    it.copy(
                        skinTempStatus = lastValidSkinTempStatus,
                        trackerErrorText = "No supported skin temp tracker",
                        isTrackerActive = false
                    )
                }
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e("SkinTempWatch", "Error during skin temp measurement window", e)
            lastValidSkinTempStatus = "Error: ${e.message ?: "Unknown"}"
            _sensorState.update {
                it.copy(
                    skinTempStatus = lastValidSkinTempStatus,
                    trackerErrorText = e.message ?: "Measurement Exception",
                    isTrackerActive = false
                )
            }
        } finally {
            countdownJob?.cancel()
            synchronized(trackerLock) {
                try {
                    skinTempHealthTracker?.unsetEventListener()
                } catch (_: Throwable) {
                }
                skinTempHealthTracker = null
            }
            _sensorState.update {
                it.copy(isTrackerActive = false, trackerRemainingSec = 0)
            }
        }
    }

    private fun triggerOnDemandSkinTempInternal() {
        onDemandSkinTempJob?.cancel()
        onDemandSkinTempJob = serviceScope.launch {
            Log.d("SkinTempWatch", "Quick Measure requested. Waiting for Health Service connection if needed...")
            if (!isHealthServiceConnected) {
                connectSamsungHealthService()
            }
            _sensorState.update { it.copy(skinTempStatus = "Connecting sensor...") }
            var attempts = 0
            while (!isHealthServiceConnected && attempts < 50) {
                delay(100)
                attempts++
            }
            if (!isHealthServiceConnected || healthTrackingService == null) {
                Log.w("SkinTempWatch", "Cannot trigger on-demand skin temp: service disconnected")
                lastValidSkinTempStatus = "Service disconnected"
                _sensorState.update { it.copy(skinTempStatus = lastValidSkinTempStatus) }
                return@launch
            }
            if (!isConfirmedOnWrist) {
                Log.w("SkinTempWatch", "Cannot trigger on-demand skin temp: watch off-wrist")
                lastValidSkinTempStatus = "Watch Off-Wrist"
                _sensorState.update { it.copy(skinTempStatus = lastValidSkinTempStatus) }
                return@launch
            }
            Log.d("SkinTempWatch", "Starting 45s Quick Measure skin temp capture window")
            performSkinTempMeasurementWindow(durationMs = SKIN_TEMP_MEASURE_DURATION_MS, isQuickMeasure = true)
        }
    }

    private fun startFlushJob() {
        flushJob?.cancel()
        flushJob = serviceScope.launch {
            while (isActive) {
                val intervalMs = if (isForegroundUIActive) FOREGROUND_FLUSH_INTERVAL_MS else BACKGROUND_FLUSH_INTERVAL_MS
                delay(intervalMs)
                flushBufferInternal(isUrgentOverride = false)
            }
        }
    }

    private val hrTrackerEventListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(dataPoints: List<DataPoint>) {
            lastHrCallbackElapsedMs = SystemClock.elapsedRealtime()
            for (dp in dataPoints) {
                val rawBpm = dp.getValue(ValueKey.HeartRateSet.HEART_RATE) ?: 0
                val hrStatus = dp.getValue(ValueKey.HeartRateSet.HEART_RATE_STATUS) ?: -3

                rawSamsungOnWrist = (hrStatus != -3)
                evaluateOnWristState()

                if (!isConfirmedOnWrist) return

                val nowWallMs = System.currentTimeMillis()
                val dpTs = try { dp.timestamp } catch (_: Throwable) { 0L }
                val sampleTimeMs = if (dpTs in 1_600_000_000_000L..(nowWallMs + 60_000L)) dpTs else nowWallMs

                // 1. Process BPM
                if (hrStatus == 1 && rawBpm in 31..219) {
                    val isAccepted = synchronized(this) {
                        if (lastAcceptedBpm == 0) {
                            lastAcceptedBpm = rawBpm
                            pendingSpikeCount = 0
                            true
                        } else {
                            val diffFromAccepted = abs(rawBpm - lastAcceptedBpm)
                            if (diffFromAccepted <= 25) {
                                lastAcceptedBpm = rawBpm
                                pendingSpikeCount = 0
                                true
                            } else {
                                if (pendingSpikeCount > 0 && abs(rawBpm - pendingSpikeBpm) <= 15) {
                                    pendingSpikeCount++
                                    if (pendingSpikeCount >= 3) {
                                        lastAcceptedBpm = rawBpm
                                        pendingSpikeCount = 0
                                        true
                                    } else {
                                        false
                                    }
                                } else {
                                    pendingSpikeCount = 1
                                    pendingSpikeBpm = rawBpm
                                    false
                                }
                            }
                        }
                    }

                    if (isAccepted) {
                        val smoothedBpm = synchronized(medianWindow) {
                            if (medianWindow.size >= 5) {
                                medianWindow.removeAt(0)
                            }
                            medianWindow.addLast(rawBpm)

                            val sorted = medianWindow.sorted()
                            val medianBpm = sorted[sorted.size / 2]

                            if (emaBpm == 0.0) {
                                emaBpm = medianBpm.toDouble()
                            } else {
                                val alpha = 0.35
                                emaBpm = alpha * medianBpm + (1.0 - alpha) * emaBpm
                            }
                            emaBpm.roundToInt()
                        }

                        lastValidBpm = smoothedBpm
                    }
                }

                // 2. Process IBI for Live Stress (4-Step Z-Score Pipeline)
                // Mutual exclusivity: calibration and IBI processing only run when on wrist and NOT charging.
                val isCharging = checkIsCharging()
                if (isConfirmedOnWrist && !isCharging) {
                    val ibiList = dp.getValue(ValueKey.HeartRateSet.IBI_LIST)
                    val ibiStatusList = dp.getValue(ValueKey.HeartRateSet.IBI_STATUS_LIST)
                    if (ibiList != null && ibiStatusList != null) {
                        val count = minOf(ibiList.size, ibiStatusList.size)
                        for (i in 0 until count) {
                            val ibiStat = ibiStatusList[i]
                            val ibiVal = ibiList[i]
                            if (ibiStat == 0 && ibiVal in 300..2000) {
                                synchronized(ibiBuffer) {
                                    if (ibiBuffer.size >= 120) {
                                        ibiBuffer.removeFirst()
                                    }
                                    ibiBuffer.addLast(ibiVal)
                                }
                            }
                        }
                    }

                    val rawIbis: List<Int>
                    synchronized(ibiBuffer) {
                        rawIbis = ibiBuffer.toList()
                    }

                    // Step 1: Clean raw IBIs with Motion Gate & Artifact Beat Filter
                    val isMotion = isMotionActiveInWindow()
                    val cleanIbis = StressMapper.cleanIbiStream(rawIbis, isMotionActive = isMotion)

                    // Step 2: Core Window Metrics
                    val coreMetrics = StressMapper.computeCoreMetrics(cleanIbis)
                    val isCalibrating = coreMetrics == null
                    lastValidIsStressCalibrating = isCalibrating

                    if (coreMetrics != null) {
                        lastStressNullDebugLogMs = 0L
                        val (calculatedHr, rmssdVal, lnRmssd) = coreMetrics
                        val rmssdInt = rmssdVal.roundToInt()
                        if (rmssdInt > 0) {
                            lastValidHrvRmssdMs = rmssdInt
                        }

                        // Step 3: Rolling 14-Day Baseline & Z-Scores
                        val baseline = loadWatchBaselineStats()
                        val zResult = StressMapper.calculateZScoreStress(calculatedHr, rmssdVal, baseline)

                        // Step 4: Map to 0-100 Stress Gauge & UI Bands
                        val tier = StressMapper.getStressTier(zResult.stressScore)
                        lastValidStressLevel = tier.label
                        lastValidStressScore = zResult.stressScore

                        synchronized(stressHistoryList) {
                            if (zResult.stressScore >= 0) {
                                if (stressHistoryList.size >= 20) stressHistoryList.removeAt(0)
                                stressHistoryList.addLast(zResult.stressScore)
                            }
                        }

                        saveWatchStressReading(
                            timestampMs = sampleTimeMs,
                            hr = calculatedHr,
                            rmssdMs = rmssdInt,
                            lnRmssd = lnRmssd,
                            zHrv = zResult.zHrv,
                            zHr = zResult.zHr,
                            zStress = zResult.zStress,
                            stressScore = zResult.stressScore,
                            isOnWrist = isConfirmedOnWrist,
                            isCharging = isCharging
                        )
                    } else {
                        val nowLogMs = System.currentTimeMillis()
                        if (nowLogMs - lastStressNullDebugLogMs >= STRESS_NULL_DEBUG_LOG_INTERVAL_MS) {
                            lastStressNullDebugLogMs = nowLogMs
                            Log.d(
                                TAG,
                                "Stress coreMetrics==null on-wrist: rawIbis.size=${rawIbis.size}, cleanIbis.size=${cleanIbis.size}, isMotion=$isMotion, hrStatus=$hrStatus, lastValidHrvRmssdMs=$lastValidHrvRmssdMs"
                            )
                        }
                    }
                }

                val effectiveCalibrating = isConfirmedOnWrist && !isCharging && lastValidIsStressCalibrating

                // 3. Throttle state updates & buffer enqueuing
                val timeElapsed = sampleTimeMs - lastEmitTimeMs
                val bpmShift = abs(lastValidBpm - lastEmittedBpm)
                val shouldEmit = (lastEmittedBpm == 0 && lastValidBpm > 0) ||
                        (sampleTimeMs >= lastEmitTimeMs && (bpmShift >= 3 || timeElapsed >= 2000L))

                if (shouldEmit) {
                    lastEmittedBpm = lastValidBpm
                    lastEmitTimeMs = maxOf(lastEmitTimeMs, sampleTimeMs)

                    val bpmToSend = lastValidBpm
                    val displayStatus = if (bpmToSend > 0) "Live HR: $bpmToSend bpm" else "Calibrating optical sensor..."

                    val currentStressHist = synchronized(stressHistoryList) { stressHistoryList.toList() }
                    val currentSkinTempHist = synchronized(skinTempHistoryList) { skinTempHistoryList.toList() }

                    _sensorState.update {
                        it.copy(
                            bpm = bpmToSend,
                            isOnWrist = true,
                            isCharging = isCharging,
                            hrStatus = hrStatus,
                            statusText = displayStatus,
                            isStreaming = true,
                            error = null,
                            hrvRmssdMs = lastValidHrvRmssdMs,
                            stressLevel = lastValidStressLevel,
                            isStressCalibrating = effectiveCalibrating,
                            stressHistory = currentStressHist,
                            skinTempF = lastValidSkinTempF,
                            skinTempBaselineF = lastValidSkinTempBaselineF,
                            skinTempBaselineDeltaF = lastValidSkinTempDeltaF,
                            skinTempStatus = lastValidSkinTempStatus,
                            skinTempHistory = currentSkinTempHist
                        )
                    }

                    enqueuePacket(bpm = bpmToSend, isOnWrist = true, timestampMs = sampleTimeMs)
                }
            }
        }

        override fun onFlushCompleted() {}

        override fun onError(error: HealthTracker.TrackerError) {
            Log.e(TAG, "HealthTracker onError: $error")
            synchronized(trackerLock) {
                hrHealthTracker = null
            }
            _sensorState.update {
                it.copy(statusText = "Tracker error: $error", error = error.name, isStreaming = false)
            }
            if (isConfirmedOnWrist && hrTrackerRestartJob?.isActive != true) {
                hrTrackerRestartJob = serviceScope.launch {
                    var delayMs = 5_000L
                    while (isActive && isConfirmedOnWrist && hrHealthTracker == null) {
                        delay(delayMs)
                        if (!isHealthServiceConnected) {
                            connectSamsungHealthService()
                        } else if (isConfirmedOnWrist && hrHealthTracker == null) {
                            Log.d(TAG, "Recovering Heart Rate tracker after error: $error")
                            startHeartRateTracker()
                        }
                        delayMs = minOf(delayMs * 2L, 60_000L)
                    }
                }
            }
        }
    }

    private fun maintainWatchDatabaseAsync() {
        if (dbMaintenanceJob?.isActive == true) return
        dbMaintenanceJob = serviceScope.launch(Dispatchers.IO) {
            dbMutex.withLock {
                withScopedWakeLock(getOrCreateDbWakeLock(), 10_000L) {
                    try {
                        val db = WatchStressDatabase.getInstance(applicationContext)
                        val dao = db.dao()
                        val cutoffRetention = System.currentTimeMillis() - WATCH_DB_RETENTION_DAYS * 24 * 3600 * 1000L
                        val prunedOld = dao.pruneOldReadings(cutoffRetention)
                        val countBefore = dao.countReadings()
                        var deduped = 0
                        var prunedExcess = 0
                        if (countBefore > MAX_WATCH_STRESS_ROWS) {
                            deduped = dao.deduplicateToBuckets(WATCH_STRESS_SAVE_INTERVAL_MS)
                            val countAfterDedup = dao.countReadings()
                            if (countAfterDedup > MAX_WATCH_STRESS_ROWS) {
                                prunedExcess = dao.pruneExcessReadings(MAX_WATCH_STRESS_ROWS)
                            }
                        }
                        val prunedExcessOutbox = db.outboxDao().pruneExcess(MAX_WATCH_OUTBOX_ROWS)
                        if (prunedOld + deduped + prunedExcess + prunedExcessOutbox > 500) {
                            db.vacuum()
                        }
                        lastDbPruneElapsedMs = SystemClock.elapsedRealtime()
                        Log.d(
                            TAG,
                            "Watch DB maintenance done: rowsBefore=$countBefore, prunedOld=$prunedOld, deduped=$deduped, prunedExcess=$prunedExcess, prunedOutbox=$prunedExcessOutbox"
                        )
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error during watch DB maintenance", e)
                    }
                }
            }
            if (isRunning) {
                refreshWatchBaselineStats()
            }
        }
    }

    private fun refreshWatchBaselineStats() {
        if (!isRunning) return
        if (!isBaselineRefreshInFlight.compareAndSet(false, true)) return
        baselineRefreshJob = serviceScope.launch(Dispatchers.IO) {
            try {
                dbMutex.withLock {
                    val dao = WatchStressDatabase.getInstance(applicationContext).dao()
                    val cutoff14Days = System.currentTimeMillis() - WATCH_DB_RETENTION_DAYS * 24 * 3600 * 1000L

                    val hrAgg = dao.getHrBaselineAggregate(cutoff14Days)
                    val meanHr = if (hrAgg.count > 0 && hrAgg.mean != null) {
                        hrAgg.mean
                    } else {
                        BaselineStats.DEFAULT_MEAN_HR
                    }
                    val stdHr = if (hrAgg.count > 1 && hrAgg.mean != null) {
                        val avgSqDev = dao.getHrSquaredDeviationAvg(cutoff14Days, meanHr) ?: 0.0
                        val sampleVar = maxOf(0.0, avgSqDev * hrAgg.count / (hrAgg.count - 1))
                        maxOf(sqrt(sampleVar), BaselineStats.MIN_STD_HR_FLOOR)
                    } else {
                        BaselineStats.DEFAULT_STD_HR
                    }

                    val hrvAgg = dao.getHrvBaselineAggregate(cutoff14Days)
                    val (meanLnRmssd, stdLnRmssd) = if (hrvAgg.distinctDays >= 3 && hrvAgg.count > 0 && hrvAgg.meanLnRmssd != null) {
                        val mLn = hrvAgg.meanLnRmssd
                        val sLn = if (hrvAgg.count > 1) {
                            val avgSqDev = dao.getHrvSquaredDeviationAvg(cutoff14Days, mLn) ?: 0.0
                            val sampleVar = maxOf(0.0, avgSqDev * hrvAgg.count / (hrvAgg.count - 1))
                            maxOf(sqrt(sampleVar), BaselineStats.MIN_STD_LN_RMSSD_FLOOR)
                        } else {
                            BaselineStats.MIN_STD_LN_RMSSD_FLOOR
                        }
                        mLn to sLn
                    } else {
                        BaselineStats.DEFAULT_MEAN_LN_RMSSD to BaselineStats.DEFAULT_STD_LN_RMSSD
                    }

                    val computed = BaselineStats(
                        meanLnRmssd = meanLnRmssd,
                        stdLnRmssd = stdLnRmssd,
                        meanHr = meanHr,
                        stdHr = stdHr
                    )
                    cachedWatchBaseline = computed
                    val now = System.currentTimeMillis()
                    lastBaselineRefreshTimeMs = now
                    nextBaselineRetryAtMs = 0L
                    Log.d(
                        TAG,
                        "Refreshed 14-day watch baseline stats via SQL aggregate (hrN=${hrAgg.count}, hrvN=${hrvAgg.count}, hrvDays=${hrvAgg.distinctDays}): $computed"
                    )
                }
            } catch (e: Throwable) {
                nextBaselineRetryAtMs = System.currentTimeMillis() + BASELINE_RETRY_BACKOFF_MS
                Log.e(TAG, "Error refreshing watch baseline from Room", e)
            } finally {
                isBaselineRefreshInFlight.set(false)
            }
        }
    }

    private fun loadWatchBaselineStats(): BaselineStats {
        val now = System.currentTimeMillis()
        val needsRefresh = cachedWatchBaseline == null || (now - lastBaselineRefreshTimeMs) >= BASELINE_REFRESH_INTERVAL_MS
        if (needsRefresh && now >= nextBaselineRetryAtMs && !isBaselineRefreshInFlight.get()) {
            refreshWatchBaselineStats()
        }
        return cachedWatchBaseline ?: BaselineStats()
    }

    private fun saveWatchStressReading(
        timestampMs: Long,
        hr: Double,
        rmssdMs: Int,
        lnRmssd: Double,
        zHrv: Double,
        zHr: Double,
        zStress: Double,
        stressScore: Int,
        isOnWrist: Boolean,
        isCharging: Boolean
    ) {
        // Throttle Room inserts to once per 60 seconds (never flood SQLite at 1 Hz).
        val nowElapsed = SystemClock.elapsedRealtime()
        if (lastStressDbSaveElapsedMs != 0L && (nowElapsed - lastStressDbSaveElapsedMs) < WATCH_STRESS_SAVE_INTERVAL_MS) {
            return
        }
        lastStressDbSaveElapsedMs = nowElapsed

        serviceScope.launch(Dispatchers.IO) {
            dbMutex.withLock {
                withScopedWakeLock(getOrCreateDbWakeLock(), 2_000L) {
                    try {
                        val db = WatchStressDatabase.getInstance(applicationContext)
                        val dao = db.dao()
                        val entity = WatchStressReadingEntity(
                            timestampMs = timestampMs,
                            hr = hr,
                            rmssdMs = rmssdMs,
                            lnRmssd = lnRmssd,
                            zHrv = zHrv,
                            zHr = zHr,
                            zStress = zStress,
                            stressScore = stressScore,
                            isOnWrist = isOnWrist,
                            isCharging = isCharging,
                            isAwakeResting = isOnWrist && !isCharging
                        )
                        dao.insertOrUpdate(entity)
                        val checkElapsed = SystemClock.elapsedRealtime()
                        if (lastDbPruneElapsedMs == 0L || (checkElapsed - lastDbPruneElapsedMs) >= DB_PRUNE_INTERVAL_MS) {
                            lastDbPruneElapsedMs = checkElapsed
                            val cutoffRetention = System.currentTimeMillis() - WATCH_DB_RETENTION_DAYS * 24 * 3600 * 1000L
                            val prunedOld = dao.pruneOldReadings(cutoffRetention)
                            val totalRows = dao.countReadings()
                            var prunedExcess = 0
                            if (totalRows > MAX_WATCH_STRESS_ROWS) {
                                prunedExcess = dao.pruneExcessReadings(MAX_WATCH_STRESS_ROWS)
                            }
                            if (prunedOld + prunedExcess > 500) {
                                db.vacuum()
                            }
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error saving watch stress reading to Room", e)
                    }
                }
            }
        }
    }

    private fun checkIsCharging(): Boolean {
        if (chargingReceiverRegistered) return cachedIsCharging
        return isDeviceCharging(this).also { cachedIsCharging = it }
    }

    private fun saveToWatchOutbox(
        timestampMs: Long,
        bpm: Int,
        isOnWrist: Boolean,
        isCharging: Boolean,
        hrvRmssdMs: Int,
        stressLevel: String,
        isStressCalibrating: Boolean,
        stressScore: Int,
        skinTempF: Float,
        skinTempBaselineF: Float,
        skinTempDeltaF: Float,
        skinTempStatus: String,
        forceSave: Boolean
    ) {
        val nowElapsed = SystemClock.elapsedRealtime()
        synchronized(outboxThrottleLock) {
            val previousChargingState = lastOutboxChargingState
            val wristChanged = lastOutboxWristState != isOnWrist
            val chargingChanged = previousChargingState != isCharging
            val chargingCooldownElapsed = lastOutboxChargingChangeElapsedMs == 0L ||
                (nowElapsed - lastOutboxChargingChangeElapsedMs) >= OUTBOX_STATE_CHANGE_COOLDOWN_MS
            val stateChanged = wristChanged || (chargingChanged && chargingCooldownElapsed)
            val intervalElapsed = lastOutboxSaveElapsedMs == 0L ||
                (nowElapsed - lastOutboxSaveElapsedMs) >= OUTBOX_SAVE_INTERVAL_MS
            if (!forceSave && !stateChanged && !intervalElapsed) {
                return
            }
            lastOutboxSaveElapsedMs = nowElapsed
            lastOutboxWristState = isOnWrist
            lastOutboxChargingState = isCharging
            if (chargingChanged && previousChargingState != null) {
                lastOutboxChargingChangeElapsedMs = nowElapsed
            }
        }

        val entity = WatchVitalsOutboxEntity(
            timestampMs = timestampMs,
            bpm = bpm,
            hrvRmssdMs = hrvRmssdMs,
            stressLevel = stressLevel,
            isStressCalibrating = isStressCalibrating,
            stressScore = stressScore,
            skinTempF = skinTempF,
            skinTempBaselineF = skinTempBaselineF,
            skinTempDeltaF = skinTempDeltaF,
            skinTempStatus = skinTempStatus,
            isOnWrist = isOnWrist,
            isCharging = isCharging
        )

        serviceScope.launch(Dispatchers.IO) {
            dbMutex.withLock {
                try {
                    val outboxDao = WatchStressDatabase.getInstance(applicationContext).outboxDao()
                    outboxDao.insert(entity)
                    outboxInsertsSincePrune++
                    val pruneElapsed = SystemClock.elapsedRealtime()
                    if (outboxInsertsSincePrune >= OUTBOX_PRUNE_INSERT_INTERVAL ||
                        lastOutboxPruneElapsedMs == 0L ||
                        (pruneElapsed - lastOutboxPruneElapsedMs) >= DB_PRUNE_INTERVAL_MS
                    ) {
                        outboxInsertsSincePrune = 0
                        lastOutboxPruneElapsedMs = pruneElapsed
                        if (outboxDao.countPending() > MAX_WATCH_OUTBOX_ROWS) {
                            outboxDao.pruneExcess(MAX_WATCH_OUTBOX_ROWS)
                        }
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error writing packet to watch_vitals_outbox", e)
                }
            }
        }
    }

    private fun handleVitalsAckInternal(batchId: String, maxOutboxId: Long) {
        if (pendingAckBatchId.isNullOrEmpty() || pendingAckBatchId == batchId || maxOutboxId >= pendingAckMaxId) {
            pendingAckBatchId = null
            pendingAckMaxId = -1L
            pendingAckSentElapsedMs = 0L
        }
        drainBackfillOutboxIfConnected()
    }

    private fun drainBackfillOutboxIfConnected() {
        if (!isRunning) return
        val nowElapsed = SystemClock.elapsedRealtime()
        if (pendingAckMaxId >= 0L && (nowElapsed - pendingAckSentElapsedMs) < BACKFILL_ACK_TIMEOUT_MS) {
            return
        }
        if (!isBackfillDrainInFlight.compareAndSet(false, true)) return

        backfillDrainJob = serviceScope.launch(Dispatchers.IO) {
            try {
                // Reset expired in-flight state if phone never ACKed
                val checkElapsed = SystemClock.elapsedRealtime()
                if (pendingAckMaxId >= 0L && (checkElapsed - pendingAckSentElapsedMs) >= BACKFILL_ACK_TIMEOUT_MS) {
                    Log.w(TAG, "Backfill ACK timed out for batchId=$pendingAckBatchId maxOutboxId=$pendingAckMaxId; will retry")
                    pendingAckBatchId = null
                    pendingAckMaxId = -1L
                    pendingAckSentElapsedMs = 0L
                }

                val nodes = awaitTask(
                    Wearable.getNodeClient(this@SensorStreamService).connectedNodes,
                    2_000L
                ).orEmpty()
                if (nodes.isEmpty()) return@launch

                val batch = dbMutex.withLock {
                    WatchStressDatabase.getInstance(applicationContext)
                        .outboxDao()
                        .loadOldestBatch(BACKFILL_BATCH_SIZE)
                }
                if (batch.isEmpty()) return@launch

                withScopedWakeLock(getOrCreateFlushWakeLock(), 6_000L) {
                    val maxId = batch.last().id
                    val batchId = java.util.UUID.randomUUID().toString()
                    val jsonArray = JSONArray()
                    for (row in batch) {
                        jsonArray.put(
                            JSONObject().apply {
                                put("timestamp", row.timestampMs)
                                put("lastSyncTimestamp", row.timestampMs)
                                put("bpm", row.bpm)
                                put("isOnWrist", row.isOnWrist)
                                put("isCharging", row.isCharging)
                                put("hrvRmssdMs", row.hrvRmssdMs)
                                put("stressLevel", row.stressLevel)
                                put("isStressCalibrating", row.isStressCalibrating)
                                put("skinTempF", row.skinTempF.toDouble())
                                put("skinTempBaselineF", row.skinTempBaselineF.toDouble())
                                put("skinTempBaselineDeltaF", row.skinTempDeltaF.toDouble())
                                put("skinTempStatus", row.skinTempStatus)
                            }
                        )
                    }

                    val payloadBytes = JSONObject().apply {
                        put("batchId", batchId)
                        put("maxOutboxId", maxId)
                        put("batch", jsonArray)
                    }.toString().toByteArray(Charsets.UTF_8)

                    pendingAckBatchId = batchId
                    pendingAckMaxId = maxId
                    pendingAckSentElapsedMs = SystemClock.elapsedRealtime()

                    val messageClient = Wearable.getMessageClient(this@SensorStreamService)
                    var sentAny = false
                    for (node in nodes) {
                        try {
                            awaitTask(messageClient.sendMessage(node.id, "/vitals/backfill", payloadBytes), 3_000L)
                            sentAny = true
                        } catch (msgEx: Throwable) {
                            Log.w(TAG, "Failed to send /vitals/backfill to ${node.displayName}: ${msgEx.message}")
                        }
                    }
                    if (!sentAny) {
                        pendingAckBatchId = null
                        pendingAckMaxId = -1L
                        pendingAckSentElapsedMs = 0L
                    } else {
                        Log.d(TAG, "Sent /vitals/backfill batchId=$batchId maxOutboxId=$maxId count=${batch.size} bytes=${payloadBytes.size}")
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Error draining watch_vitals_outbox", e)
                pendingAckBatchId = null
                pendingAckMaxId = -1L
                pendingAckSentElapsedMs = 0L
            } finally {
                isBackfillDrainInFlight.set(false)
            }
        }
    }

    private fun enqueuePacket(
        bpm: Int,
        isOnWrist: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
        forceOutbox: Boolean = false
    ) {
        val isCharging = checkIsCharging()
        val hrvRmssd = lastValidHrvRmssdMs
        val stressLvl = lastValidStressLevel
        val stressScore = lastValidStressScore
        val isCalibrating = isOnWrist && !isCharging && lastValidIsStressCalibrating
        val stressHist = synchronized(stressHistoryList) { stressHistoryList.toList() }

        val skinTemp = lastValidSkinTempF
        val skinTempBaseline = lastValidSkinTempBaselineF
        val skinTempDelta = lastValidSkinTempDeltaF
        val skinTempStat = if (isOnWrist && lastValidSkinTempStatus.contains("Off Wrist")) {
            if (lastValidSkinTempF > 0f && lastValidSkinTempBaselineF > 0f) {
                String.format(Locale.US, "Steady (%+.1f°F)", lastValidSkinTempDeltaF)
            } else {
                "Initializing sensor..."
            }
        } else {
            lastValidSkinTempStatus
        }
        val skinTempHist = synchronized(skinTempHistoryList) { skinTempHistoryList.toList() }

        // Persist durable sample into watch_vitals_outbox so disconnects >30 packets never drop history
        saveToWatchOutbox(
            timestampMs = timestampMs,
            bpm = bpm,
            isOnWrist = isOnWrist,
            isCharging = isCharging,
            hrvRmssdMs = hrvRmssd,
            stressLevel = stressLvl,
            isStressCalibrating = isCalibrating,
            stressScore = stressScore,
            skinTempF = skinTemp,
            skinTempBaselineF = skinTempBaseline,
            skinTempDeltaF = skinTempDelta,
            skinTempStatus = skinTempStat,
            forceSave = forceOutbox
        )

        val packet = VitalsPacket(
            bpm = bpm,
            isOnWrist = isOnWrist,
            isCharging = isCharging,
            timestamp = timestampMs,
            hrvRmssdMs = hrvRmssd,
            stressLevel = stressLvl,
            isStressCalibrating = isCalibrating,
            stressHistory = stressHist,
            skinTempF = skinTemp,
            skinTempBaselineF = skinTempBaseline,
            skinTempBaselineDeltaF = skinTempDelta,
            skinTempStatus = skinTempStat,
            skinTempHistory = skinTempHist
        )

        val currentSize = synchronized(vitalsBufferLock) {
            while (vitalsBuffer.size >= MAX_BUFFER_CAPACITY) {
                vitalsBuffer.removeFirst()
            }
            vitalsBuffer.addLast(packet)
            vitalsBuffer.size
        }
        Log.d(TAG, "Enqueued vitals packet (buffer size=$currentSize, isCharging=$isCharging)")

        // Flush immediately if buffer reaches capacity limit (30 packets) or UI active
        if (currentSize >= MAX_BUFFER_CAPACITY) {
            Log.d(TAG, "Buffer reached max capacity ($MAX_BUFFER_CAPACITY packets). Triggering immediate flush.")
            flushBufferInternal(isUrgentOverride = false)
        } else if (isForegroundUIActive && currentSize >= 1) {
            flushBufferInternal(isUrgentOverride = true)
        }
    }

    private fun requeueFailedPackets(failedPackets: List<VitalsPacket>) {
        if (failedPackets.isEmpty()) return
        val sizeAfter = synchronized(vitalsBufferLock) {
            val totalNeeded = failedPackets.size + vitalsBuffer.size
            if (totalNeeded <= MAX_BUFFER_CAPACITY) {
                for (i in failedPackets.indices.reversed()) {
                    vitalsBuffer.addFirst(failedPackets[i])
                }
            } else {
                val newerCount = minOf(vitalsBuffer.size, MAX_BUFFER_CAPACITY)
                val keepFromFailed = MAX_BUFFER_CAPACITY - newerCount
                if (keepFromFailed > 0) {
                    val startIdx = failedPackets.size - keepFromFailed
                    for (i in (failedPackets.size - 1) downTo startIdx) {
                        vitalsBuffer.addFirst(failedPackets[i])
                    }
                }
                while (vitalsBuffer.size > MAX_BUFFER_CAPACITY) {
                    vitalsBuffer.removeFirst()
                }
            }
            vitalsBuffer.size
        }
        Log.w(TAG, "Re-queued up to $sizeAfter unsent packets after Data Layer flush failure")
    }

    private fun flushBufferInternal(isUrgentOverride: Boolean = false) {
        val hasData = synchronized(vitalsBufferLock) { vitalsBuffer.isNotEmpty() }
        if (!hasData) return
        if (!isFlushScheduled.compareAndSet(false, true)) return

        serviceScope.launch(Dispatchers.IO) {
            try {
                flushMutex.withLock {
                    val packets = synchronized(vitalsBufferLock) {
                        if (vitalsBuffer.isEmpty()) {
                            emptyList()
                        } else {
                            val count = minOf(vitalsBuffer.size, MAX_BUFFER_CAPACITY)
                            val batch = ArrayList<VitalsPacket>(count)
                            repeat(count) {
                                batch.add(vitalsBuffer.removeFirst())
                            }
                            batch
                        }
                    }
                    if (packets.isEmpty()) return@withLock

                    withScopedWakeLock(getOrCreateFlushWakeLock(), 8_000L) {
                        try {
                            val latestPkt = packets.last()

                            val jsonArray = JSONArray()
                            for (p in packets) {
                                jsonArray.put(p.toJsonObject())
                            }

                            // 1. DataClient update on "/vitals/state"
                            val dataMapReq = PutDataMapRequest.create("/vitals/state").apply {
                                dataMap.putInt("bpm", latestPkt.bpm)
                                dataMap.putBoolean("isOnWrist", latestPkt.isOnWrist)
                                dataMap.putBoolean("isCharging", latestPkt.isCharging)
                                dataMap.putLong("lastSyncTimestamp", latestPkt.timestamp)
                                dataMap.putLong("timestamp", latestPkt.timestamp)
                                dataMap.putInt("hrvRmssdMs", latestPkt.hrvRmssdMs)
                                dataMap.putString("stressLevel", latestPkt.stressLevel)
                                dataMap.putBoolean("isStressCalibrating", latestPkt.isStressCalibrating)
                                dataMap.putIntegerArrayList("stressHistory", ArrayList(latestPkt.stressHistory))
                                dataMap.putFloat("skinTempF", latestPkt.skinTempF)
                                dataMap.putFloat("skinTempBaselineF", latestPkt.skinTempBaselineF)
                                dataMap.putFloat("skinTempBaselineDeltaF", latestPkt.skinTempBaselineDeltaF)
                                dataMap.putString("skinTempStatus", latestPkt.skinTempStatus)
                                dataMap.putFloatArray("skinTempHistory", latestPkt.skinTempHistory.toFloatArray())
                                dataMap.putString("batchJson", jsonArray.toString())
                            }
                            val putDataReq = dataMapReq.asPutDataRequest()
                            if (isForegroundUIActive) {
                                putDataReq.setUrgent()
                            }
                            val putResult = awaitTask(
                                Wearable.getDataClient(this@SensorStreamService).putDataItem(putDataReq),
                                5_000L
                            )
                            if (putResult == null) {
                                throw IllegalStateException("putDataItem timed out")
                            }

                            // 2. MessageClient update on "/vitals/live" (only when active UI is true)
                            if (isForegroundUIActive) {
                                val messageBytes = if (packets.size == 1) {
                                    packets.first().toJsonObject().toString().toByteArray(Charsets.UTF_8)
                                } else {
                                    JSONObject().apply {
                                        put("batch", jsonArray)
                                    }.toString().toByteArray(Charsets.UTF_8)
                                }

                                val nodes = awaitTask(
                                    Wearable.getNodeClient(this@SensorStreamService).connectedNodes,
                                    2_000L
                                ).orEmpty()
                                val messageClient = Wearable.getMessageClient(this@SensorStreamService)
                                for (node in nodes) {
                                    try {
                                        awaitTask(messageClient.sendMessage(node.id, "/vitals/live", messageBytes), 2_000L)
                                    } catch (msgEx: Throwable) {
                                        Log.w(TAG, "MessageClient send to ${node.displayName} failed: ${msgEx.message}")
                                    }
                                }
                            }
                            Log.d(TAG, "Flushed ${packets.size} packets to Data Layer (isForegroundUIActive=$isForegroundUIActive, urgent=$isUrgentOverride)")
                            val now = System.currentTimeMillis()
                            val resStr = "OK (${packets.size} pkts)"
                            _sensorState.update {
                                it.copy(
                                    lastSyncTimestampMs = now,
                                    lastSyncResult = resStr
                                )
                            }
                        } catch (e: Throwable) {
                            Log.e(TAG, "Error flushing vitals buffer to phone", e)
                            requeueFailedPackets(packets)
                            val errStr = "Error: ${e.message ?: "Failed"}"
                            _sensorState.update {
                                it.copy(lastSyncResult = errStr)
                            }
                        }
                    }
                }
            } finally {
                isFlushScheduled.set(false)
                drainBackfillOutboxIfConnected()
            }
        }
    }

    private fun handleWatchdogPulseInternal() {
        if (!isRunning) return
        if (!isConfirmedOnWrist && rawAndroidOnWrist && !checkIsCharging()) {
            val nowElapsed = SystemClock.elapsedRealtime()
            if (nowElapsed - lastOpticalProbeElapsedMs >= OPTICAL_RECOVERY_PROBE_COOLDOWN_MS) {
                lastOpticalProbeElapsedMs = nowElapsed
                Log.d(TAG, "Watchdog pulse while hardware on-wrist; probing optical recovery.")
                transitionToOnWrist()
                return
            }
        }

        if (isConfirmedOnWrist) {
            if (!isHealthServiceConnected) {
                Log.d(TAG, "Watchdog pulse: reconnecting Samsung Health Service")
                connectSamsungHealthService()
            } else {
                if (hasHeartRatePermissions()) {
                    if (hrHealthTracker == null) {
                        Log.d(TAG, "Watchdog pulse: HR tracker null while on-wrist; starting")
                        startHeartRateTracker()
                    } else {
                        val staleMs = SystemClock.elapsedRealtime() - lastHrCallbackElapsedMs
                        if (lastHrCallbackElapsedMs > 0L && staleMs > 10 * 60_000L) {
                            Log.w(TAG, "Watchdog pulse: HR tracker silent for ${staleMs / 1000L}s; re-registering")
                            startHeartRateTracker()
                        } else if (lastHrCallbackElapsedMs > 0L && staleMs > 3 * 60_000L) {
                            try {
                                hrHealthTracker?.flush()
                            } catch (e: Throwable) {
                                Log.w(TAG, "Watchdog pulse: HR flush failed: ${e.message}")
                            }
                        }
                    }
                }
                if (hasSkinTempPermissions() && skinTempDutyCycleJob?.isActive != true) {
                    Log.d(TAG, "Watchdog pulse: restarting Skin Temp duty cycle")
                    startSkinTempDutyCycle()
                }
            }
            val pendingCount = synchronized(vitalsBufferLock) { vitalsBuffer.size }
            if (pendingCount > 0) {
                Log.d(TAG, "Watchdog pulse: flushing $pendingCount buffered packets")
                flushBufferInternal(isUrgentOverride = false)
            }
            drainBackfillOutboxIfConnected()
        }
    }

    private fun stopTrackers() {
        synchronized(trackerLock) {
            try {
                hrHealthTracker?.unsetEventListener()
                hrHealthTracker = null
                skinTempHealthTracker?.unsetEventListener()
                skinTempHealthTracker = null
            } catch (e: Throwable) {
                Log.w(TAG, "Error unsetting tracker listeners: ${e.message}")
            }
        }
    }

    private fun disconnectSamsungHealthService() {
        synchronized(healthServiceLock) {
            try {
                isConnectingService = false
                isHealthServiceConnected = false
                healthTrackingService?.disconnectService()
                healthTrackingService = null
            } catch (e: Throwable) {
                Log.w(TAG, "Error disconnecting HealthTrackingService: ${e.message}")
            }
        }
    }

    companion object {
        private const val TAG = "SensorStreamService"
        private const val CHANNEL_ID = "sensor_stream_channel"
        private const val NOTIFICATION_ID = 2001
        private const val PREFS_SKIN_TEMP = "skin_temp_prefs"
        private const val KEY_BASELINE_EMA = "skin_temp_baseline_ema"
        private const val PREFS_SERVICE_STATE = "sensor_service_state"
        private const val KEY_LAST_KNOWN_ON_WRIST = "last_known_on_wrist"
        private const val EXTRA_TRIGGER_ON_DEMAND_TEMP = "extra_trigger_on_demand_temp"
        private const val EXTRA_ENSURE_TRACKERS = "extra_ensure_trackers"
        private const val CAPABILITY_ACTIVE_UI = "active_ui"

        private const val OFF_WRIST_DEBOUNCE_MS = 7000L
        private const val OPTICAL_OFF_WRIST_DEBOUNCE_MS = 30_000L
        private const val OPTICAL_RECOVERY_PROBE_COOLDOWN_MS = 60_000L
        private const val DB_PRUNE_INTERVAL_MS = 6 * 3600 * 1000L
        private const val WATCH_STRESS_SAVE_INTERVAL_MS = 60_000L
        private const val WATCH_DB_RETENTION_DAYS = 14L
        private const val MAX_WATCH_STRESS_ROWS = 20_160 // 14 days * 1440 min/day
        private const val OUTBOX_SAVE_INTERVAL_MS = 60_000L
        private const val OUTBOX_STATE_CHANGE_COOLDOWN_MS = 5_000L
        private const val OUTBOX_PRUNE_INSERT_INTERVAL = 60
        private const val MAX_WATCH_OUTBOX_ROWS = 10_080 // 7 days * 1440 min/day
        private const val BACKFILL_BATCH_SIZE = 50
        private const val BACKFILL_ACK_TIMEOUT_MS = 15_000L
        private const val BASELINE_REFRESH_INTERVAL_MS = 6 * 3600 * 1000L
        private const val BASELINE_RETRY_BACKOFF_MS = 5 * 60 * 1000L
        private const val HR_STALE_RESTART_MS = 5 * 60 * 1000L
        private const val MAX_ACCEL_SAMPLES = 256
        private const val MAX_STEP_SAMPLES = 64
        private const val MOTION_ACCEL_WINDOW_NS = 15_000_000_000L
        private const val MOTION_STEP_WINDOW_NS = 15_000_000_000L
        private const val MOTION_MIN_STEP_COUNT = 2
        private const val MOTION_ACCEL_STDDEV_THRESHOLD = 2.0
        private const val STRESS_NULL_DEBUG_LOG_INTERVAL_MS = 30_000L
        private const val MAX_BUFFER_CAPACITY = 30
        private const val FOREGROUND_FLUSH_INTERVAL_MS = 15_000L
        private const val BACKGROUND_FLUSH_INTERVAL_MS = 15 * 60 * 1000L // 15 minutes
        private const val SKIN_TEMP_MEASURE_DURATION_MS = 45_000L
        private const val SKIN_TEMP_DUTY_CYCLE_INTERVAL_MS = 15 * 60 * 1000L // 15 minutes

        private val _sensorState = MutableStateFlow(SensorState())
        val sensorState: StateFlow<SensorState> = _sensorState.asStateFlow()

        @Volatile
        private var activeInstance: SensorStreamService? = null

        @Volatile
        var isRunning: Boolean = false
            private set

        fun onWatchdogPulse() {
            activeInstance?.handleWatchdogPulseInternal()
        }

        fun onVitalsAckProcessed(batchId: String, maxOutboxId: Long) {
            activeInstance?.handleVitalsAckInternal(batchId, maxOutboxId)
        }

        fun isDeviceCharging(context: Context): Boolean {
            return try {
                val intent = context.applicationContext.registerReceiver(
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL ||
                    plugged > 0
            } catch (_: Throwable) {
                false
            }
        }

        fun hasAnyHealthPermission(context: Context): Boolean {
            val bodySensorsGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BODY_SENSORS
            ) == PackageManager.PERMISSION_GRANTED
            val hrGranted = if (Build.VERSION.SDK_INT >= 36) {
                ContextCompat.checkSelfPermission(
                    context,
                    "android.permission.health.READ_HEART_RATE"
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                false
            }
            return bodySensorsGranted || hrGranted
        }

        fun wasLastKnownOnWrist(context: Context): Boolean {
            return try {
                context.applicationContext
                    .getSharedPreferences(PREFS_SERVICE_STATE, MODE_PRIVATE)
                    .getBoolean(KEY_LAST_KNOWN_ON_WRIST, false)
            } catch (_: Throwable) {
                false
            }
        }

        fun shouldRestartOnWatchdog(context: Context): Boolean {
            return wasLastKnownOnWrist(context) &&
                !isDeviceCharging(context) &&
                hasAnyHealthPermission(context)
        }

        fun startService(context: Context, ensureTrackers: Boolean = false) {
            val intent = Intent(context, SensorStreamService::class.java).apply {
                if (ensureTrackers) {
                    putExtra(EXTRA_ENSURE_TRACKERS, true)
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception starting SensorStreamService", e)
                _sensorState.update {
                    it.copy(sdkConnState = "Exception: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, SensorStreamService::class.java)
            try {
                context.stopService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Exception stopping SensorStreamService", e)
            }
        }

        fun triggerOnDemandSkinTemp(context: Context) {
            val intent = Intent(context, SensorStreamService::class.java).apply {
                putExtra(EXTRA_TRIGGER_ON_DEMAND_TEMP, true)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception triggering on-demand skin temp", e)
                _sensorState.update {
                    it.copy(sdkConnState = "Exception: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
    }
}
