package com.chritter.healthvitals.presentation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import com.chritter.healthvitals.BuildConfig
import com.chritter.healthvitals.model.StressMapper
import com.chritter.healthvitals.presentation.theme.HealthVitalsTheme
import com.chritter.healthvitals.service.SensorState
import com.chritter.healthvitals.service.SensorStreamService
import java.util.Locale
import android.util.Log
import androidx.compose.runtime.LaunchedEffect
import com.google.android.gms.wearable.Wearable

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WearVitalsApp()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            Wearable.getCapabilityClient(this).addLocalCapability("active_ui")
            Log.d("MainActivity", "Added active_ui local capability")
        } catch (e: Throwable) {
            Log.w("MainActivity", "Failed to add active_ui capability: ${e.message}")
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            Wearable.getCapabilityClient(this).removeLocalCapability("active_ui")
            Log.d("MainActivity", "Removed active_ui local capability")
        } catch (e: Throwable) {
            Log.w("MainActivity", "Failed to remove active_ui capability: ${e.message}")
        }
    }
}

private fun getRequiredPermissions(): Array<String> {
    val list = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= 36) {
        list.add("android.permission.health.READ_HEART_RATE")
        list.add("android.permission.health.READ_SKIN_TEMPERATURE")
    } else {
        list.add(Manifest.permission.BODY_SENSORS)
    }
    list.add("com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        list.add(Manifest.permission.ACTIVITY_RECOGNITION)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return list.toTypedArray()
}

private fun checkPermissionsGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 36) {
        val hrGranted = ContextCompat.checkSelfPermission(
            context,
            "android.permission.health.READ_HEART_RATE"
        ) == PackageManager.PERMISSION_GRANTED
        val tempGranted = ContextCompat.checkSelfPermission(
            context,
            "android.permission.health.READ_SKIN_TEMPERATURE"
        ) == PackageManager.PERMISSION_GRANTED
        val bodySensorsGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED
        (hrGranted && tempGranted) || bodySensorsGranted
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED
    }
}

private fun getBackgroundSensorPermission(): String? {
    return when {
        Build.VERSION.SDK_INT >= 36 -> "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.BODY_SENSORS_BACKGROUND
        else -> null
    }
}

private fun hasBackgroundSensorPermission(context: Context): Boolean {
    return when {
        Build.VERSION.SDK_INT >= 36 -> {
            ContextCompat.checkSelfPermission(
                context,
                "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BODY_SENSORS_BACKGROUND
                ) == PackageManager.PERMISSION_GRANTED
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BODY_SENSORS_BACKGROUND
            ) == PackageManager.PERMISSION_GRANTED
        }
        else -> true
    }
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    return powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: true
}

@Composable
fun WearVitalsApp() {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val sensorState = SensorStreamService.sensorState.collectAsState()

    var hasPermissions by remember { mutableStateOf(checkPermissionsGranted(context)) }
    var hasBackgroundSensorPerm by remember { mutableStateOf(hasBackgroundSensorPermission(context)) }
    var backgroundPermRequested by remember { mutableStateOf(false) }
    var isBatteryOptimized by remember { mutableStateOf(!isIgnoringBatteryOptimizations(context)) }

    val backgroundPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        hasBackgroundSensorPerm = hasBackgroundSensorPermission(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val granted = checkPermissionsGranted(context)
        hasPermissions = granted
        SensorStreamService.startService(context, ensureTrackers = granted)
        if (granted) {
            SensorStreamService.triggerOnDemandSkinTemp(context)
            if (!hasBackgroundSensorPermission(context) && !backgroundPermRequested) {
                getBackgroundSensorPermission()?.let { bgPerm ->
                    backgroundPermRequested = true
                    backgroundPermissionLauncher.launch(bgPerm)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val granted = checkPermissionsGranted(context)
        hasPermissions = granted
        hasBackgroundSensorPerm = hasBackgroundSensorPermission(context)
        if (!granted) {
            permissionLauncher.launch(getRequiredPermissions())
        } else {
            SensorStreamService.startService(context, ensureTrackers = true)
            SensorStreamService.triggerOnDemandSkinTemp(context)
            if (!hasBackgroundSensorPerm && !backgroundPermRequested) {
                getBackgroundSensorPermission()?.let { bgPerm ->
                    backgroundPermRequested = true
                    backgroundPermissionLauncher.launch(bgPerm)
                }
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = checkPermissionsGranted(context)
        hasPermissions = granted
        hasBackgroundSensorPerm = hasBackgroundSensorPermission(context)
        isBatteryOptimized = !isIgnoringBatteryOptimizations(context)
        if (granted) {
            SensorStreamService.startService(context, ensureTrackers = true)
            SensorStreamService.triggerOnDemandSkinTemp(context)
        }
    }

    val listState = rememberScalingLazyListState()
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    HealthVitalsTheme {
        AppScaffold {
            ScreenScaffold(
                scrollState = listState,
                timeText = { TimeText() }
            ) { contentPadding ->
                ScalingLazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .rotaryScrollable(
                            behavior = RotaryScrollableDefaults.behavior(listState),
                            focusRequester = focusRequester
                        )
                        .focusRequester(focusRequester)
                        .focusable(),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        top = contentPadding.calculateTopPadding() + 8.dp,
                        bottom = contentPadding.calculateBottomPadding() + 20.dp
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 1. Subtle top status dot (#52D11D green when on-wrist, gray when off-wrist)
                    item(key = "status_dot") {
                        StatusDotItem(sensorState = sensorState)
                    }

                    // 2. Heart Rate Card (#1C1C1E)
                    item(key = "heart_rate") {
                        HeartRateCard(sensorState = sensorState)
                    }

                    // 3. Stress & HRV Card (#1C1C1E)
                    item(key = "stress_hrv") {
                        StressHrvCard(sensorState = sensorState)
                    }

                    // 4. Skin Temp Card (#1C1C1E)
                    item(key = "skin_temp") {
                        SkinTempCard(sensorState = sensorState)
                    }

                    // 5. Sync Now Wear Chip
                    item(key = "sync_button") {
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (!hasPermissions) {
                                    permissionLauncher.launch(getRequiredPermissions())
                                }
                                SensorStreamService.startService(context)
                                SensorStreamService.triggerOnDemandSkinTemp(context)
                            },
                            icon = {
                                RefreshIcon(color = Color.White, modifier = Modifier.size(18.dp))
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF1C1C1E),
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            label = {
                                Text(
                                    text = if (!hasPermissions) "Grant Permissions" else "Sync Now",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        )
                    }

                    // 5b. Battery Optimization Exemption Chip (only shown when still optimized)
                    if (isBatteryOptimized) {
                        item(key = "battery_optimization") {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    try {
                                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        context.startActivity(intent)
                                    } catch (e: ActivityNotFoundException) {
                                        Log.w("MainActivity", "Battery optimization intent not supported: ${e.message}")
                                    } catch (e: SecurityException) {
                                        Log.w("MainActivity", "Battery optimization intent blocked: ${e.message}")
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF1C1C1E),
                                    contentColor = Color(0xFFFCC01E)
                                ),
                                modifier = Modifier.fillMaxWidth(),
                                label = {
                                    Text(
                                        text = "Unrestricted Battery",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                            )
                        }
                    }

                    // 6. Developer Diagnostics Card (#141416) - Debug builds only
                    if (BuildConfig.DEBUG) {
                        item(key = "dev_diagnostics") {
                            DevDiagnosticsCard(sensorState = sensorState)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusDotItem(sensorState: State<SensorState>) {
    val isOnWrist = sensorState.value.isOnWrist
    val statusDotColor = if (isOnWrist) Color(0xFF52D11D) else Color(0xFF8E8E93)
    Box(
        modifier = Modifier
            .padding(vertical = 4.dp)
            .size(8.dp)
            .background(statusDotColor, CircleShape)
    )
}

@Composable
private fun HeartRateCard(sensorState: State<SensorState>) {
    val bpm = sensorState.value.bpm
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1C1E), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeartIcon(color = Color(0xFFFF453A), modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Heart Rate",
                    color = Color(0xFF8E8E93),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                val hrValue = if (bpm > 0) "$bpm" else "--"
                Text(
                    text = hrValue,
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "BPM",
                    color = Color(0xFF8E8E93),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun StressHrvCard(sensorState: State<SensorState>) {
    val state = sensorState.value
    val derivedScore = StressMapper.rmssdToStressScore(state.hrvRmssdMs, state.bpm)
    val activeTier = StressMapper.getStressTier(derivedScore)
    val isStressValid = state.hrvRmssdMs > 0

    val (stressLabelText, stressColor) = if (isStressValid) {
        activeTier.label to activeTier.color
    } else {
        "Calibrating" to Color(0xFFFF9F0A)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1C1E), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StressIcon(color = stressColor, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Stress & HRV",
                    color = Color(0xFF8E8E93),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stressLabelText,
                    color = stressColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                val hrvText = if (isStressValid) "${state.hrvRmssdMs} ms" else "-- ms"
                Text(
                    text = hrvText,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun SkinTempCard(sensorState: State<SensorState>) {
    val state = sensorState.value
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1C1E), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThermometerIcon(color = Color(0xFFFF9500), modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Skin Temp",
                    color = Color(0xFF8E8E93),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val hasTemp = state.skinTempF > 0f
            val tempVal = if (hasTemp) {
                String.format(Locale.US, "%.1f°F", state.skinTempF)
            } else {
                "-- °F"
            }
            val deltaVal = if (hasTemp) {
                val delta = state.skinTempBaselineDeltaF
                val sign = if (delta >= 0f) "+" else ""
                String.format(Locale.US, "%s%.1f°F vs base", sign, delta)
            } else {
                if (state.isOnWrist && state.skinTempStatus.contains("Off Wrist")) {
                    "Initializing sensor..."
                } else {
                    state.skinTempStatus
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = tempVal,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = deltaVal,
                    color = Color(0xFF8E8E93),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun DevDiagnosticsCard(sensorState: State<SensorState>) {
    val state = sensorState.value
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF141416), RoundedCornerShape(16.dp))
            .border(1.dp, Color(0xFF2C2C2E), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "DEV DIAGNOSTICS",
                color = Color(0xFF8E8E93),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )

            val sdkColor = when {
                state.sdkConnState == "Connected" -> Color(0xFF30D158)
                state.sdkConnState.startsWith("FAILED") -> Color(0xFFFF453A)
                else -> Color(0xFFFF9F0A)
            }
            Text(
                text = "SDK: ${state.sdkConnState}",
                color = sdkColor,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium
            )

            val supportedText = "Supported: ${state.supportedSkinTempTrackers} | Active: ${state.activeTrackerType}"
            Text(
                text = supportedText,
                color = Color(0xFFFFD60A),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium
            )

            if (!state.trackerErrorText.isNullOrBlank()) {
                Text(
                    text = "Tracker Err: ${state.trackerErrorText}",
                    color = Color(0xFFFF453A),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            val trackerText = if (state.isTrackerActive) {
                "Tracker: ACTIVE (${state.trackerRemainingSec}s)"
            } else {
                val min = state.nextCycleSec / 60
                val sec = state.nextCycleSec % 60
                "Tracker: IDLE (${min}m ${sec}s)"
            }
            Text(
                text = trackerText,
                color = if (state.isTrackerActive) Color(0xFF30D158) else Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )

            val hrText = "HR: ${if (state.isStreaming) "STREAMING" else "IDLE"}${state.hrStatus?.let { " (st:$it)" } ?: ""}"
            Text(
                text = hrText,
                color = if (state.isStreaming) Color(0xFF30D158) else Color(0xFFFF9F0A),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )

            val lastRawText = if (state.lastRawTimestampMs > 0L) {
                val ageSec = maxOf(0L, (System.currentTimeMillis() - state.lastRawTimestampMs) / 1000L)
                val tempCStr = String.format(Locale.US, "%.1f°C", state.lastRawTempC ?: 0f)
                "Last Raw: $tempCStr | st:${state.lastRawStatus ?: -1} | ${ageSec}s ago"
            } else {
                "Last Raw: none yet"
            }
            Text(
                text = lastRawText,
                color = Color(0xFFEBEBF5),
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal
            )

            val wristText = "Wrist: ${if (state.isOnWrist) "ON" else "OFF"} (raw: ${state.rawOffBodySensorValue})"
            Text(
                text = wristText,
                color = if (state.isOnWrist) Color(0xFF64D2FF) else Color(0xFFFF453A),
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal
            )

            val lastSyncText = if (state.lastSyncTimestampMs > 0L) {
                val syncAgeSec = maxOf(0L, (System.currentTimeMillis() - state.lastSyncTimestampMs) / 1000L)
                "Last Sync: ${syncAgeSec}s ago (${state.lastSyncResult})"
            } else {
                "Last Sync: none"
            }
            Text(
                text = lastSyncText,
                color = Color(0xFFEBEBF5),
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal
            )
        }
    }
}
