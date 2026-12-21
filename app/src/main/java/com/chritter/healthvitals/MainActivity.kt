package com.chritter.healthvitals

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.HealthConnectBaselineBackfillManager
import com.chritter.healthvitals.data.NightscoutSyncManager
import com.chritter.healthvitals.data.SettingsUpdateNotifier
import com.chritter.healthvitals.ui.DashboardScreen
import com.chritter.healthvitals.ui.Palette
import com.chritter.healthvitals.util.SystemReliabilityChecker
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun HealthVitalsTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val prefs = remember(ctx) { AppPrefs(ctx) }
    var accentIndex by remember { mutableIntStateOf(prefs.accentColorIndex) }

    LaunchedEffect(prefs) {
        SettingsUpdateNotifier.settingsChanged.collect {
            accentIndex = prefs.accentColorIndex
        }
    }

    val primaryAccent = when (accentIndex) {
        1 -> Color(0xFF7C4DFF) // Purple
        2 -> Color(0xFFFCC01E) // Amber
        3 -> Color(0xFF2196F3) // Blue
        else -> Color(0xFF34C759) // Green
    }
    val onPrimaryColor = if (accentIndex == 1 || accentIndex == 3) Color.White else Color.Black

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Palette.BgOuter,
            surface = Palette.Card,
            primary = primaryAccent,
            onPrimary = onPrimaryColor,
            onBackground = Palette.TextPrimary,
            onSurface = Palette.TextPrimary
        ),
        content = content
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Trigger automatic Nightscout history backfill & Health Connect 14-day baseline backfill on launch
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                NightscoutSyncManager.getInstance(applicationContext).checkAndAutoSync()
            } catch (e: Throwable) {
                Log.e("MainActivity", "Nightscout automatic backfill check failed", e)
            }
            try {
                HealthConnectBaselineBackfillManager.perform14DayHcBaselineBackfill(applicationContext)
            } catch (e: Throwable) {
                Log.e("MainActivity", "Health Connect 14-day baseline backfill check failed", e)
            }
        }

        setContent {
            HealthVitalsTheme {
                DashboardScreen(activity = this)

                var batteryPromptDismissed by rememberSaveable { mutableStateOf(false) }
                var isIgnoringBatteryOptimizations by remember {
                    mutableStateOf(checkIgnoringBatteryOptimizations())
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations()
                }

                if (!isIgnoringBatteryOptimizations && !batteryPromptDismissed) {
                    AlertDialog(
                        onDismissRequest = { batteryPromptDismissed = true },
                        containerColor = Palette.Card,
                        titleContentColor = Palette.TextPrimary,
                        textContentColor = Palette.TextSecondary,
                        title = { Text("Allow Background Sync") },
                        text = {
                            Text(
                                "Chritters Health Vitals needs unrestricted battery access to keep CGM widgets, Watch sync, and glucose alerts reliable."
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                batteryPromptDismissed = true
                                requestIgnoreBatteryOptimizations()
                            }) {
                                Text("Allow")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { batteryPromptDismissed = true }) {
                                Text("Not Now")
                            }
                        }
                    )
                }
            }
        }
    }

    private fun checkIgnoringBatteryOptimizations(): Boolean {
        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
        return powerManager?.isIgnoringBatteryOptimizations(packageName) ?: true
    }

    private fun requestIgnoreBatteryOptimizations() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            SystemReliabilityChecker.launchBatterySettings(this)
        } catch (_: SecurityException) {
            SystemReliabilityChecker.launchBatterySettings(this)
        }
    }

    override fun onStart() {
        super.onStart()
        try {
            Wearable.getCapabilityClient(this).addLocalCapability("active_ui")
            Log.d("MainActivity", "Added active_ui local capability")
        } catch (e: Throwable) {
            Log.w("MainActivity", "Failed to add active_ui capability: ${e.message}")
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            Wearable.getCapabilityClient(this).removeLocalCapability("active_ui")
            Log.d("MainActivity", "Removed active_ui local capability")
        } catch (e: Throwable) {
            Log.w("MainActivity", "Failed to remove active_ui capability: ${e.message}")
        }
    }
}
