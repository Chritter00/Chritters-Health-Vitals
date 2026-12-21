package com.chritter.healthvitals.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import com.chritter.healthvitals.data.WatchConnectionStatus
import com.chritter.healthvitals.data.WatchVitalsRepository
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chritter.healthvitals.R
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chritter.healthvitals.BuildConfig
import com.chritter.healthvitals.data.HealthConnectSource
import com.chritter.healthvitals.data.HealthLogOutboxStats
import com.chritter.healthvitals.data.HealthLogSyncManager
import com.chritter.healthvitals.data.NightscoutSyncManager
import com.chritter.healthvitals.data.cleanHealthLogUrl
import com.chritter.healthvitals.data.cleanNightscoutUrl
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.AnalyticsWindow
import com.chritter.healthvitals.service.GlucoseAlertManager
import com.chritter.healthvitals.service.WeightReminderNotifier
import com.chritter.healthvitals.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SettingsSubRoute {
    MAIN,
    PERSONAL_PROFILE,
    DASHBOARD_DISPLAY,
    CHARTS_TIMELINES,
    HEALTH_GOALS,
    ALERTS_NOTIFICATIONS,
    ABOUT_DEVELOPER
}

private fun formatTimeMinutes(minutes: Int): String {
    val hrs = (minutes / 60) % 24
    val mins = minutes % 60
    val ampm = if (hrs >= 12) "PM" else "AM"
    val displayHr = when (hrs % 12) {
        0 -> 12
        else -> hrs % 12
    }
    return String.format(Locale.US, "%d:%02d %s", displayHr, mins, ampm)
}

private fun formatTimeAmPm(hour: Int, minute: Int): String {
    val hrs = hour % 24
    val ampm = if (hrs >= 12) "PM" else "AM"
    val displayHr = when (hrs % 12) {
        0 -> 12
        else -> hrs % 12
    }
    return String.format(Locale.US, "%d:%02d %s", displayHr, minute, ampm)
}

private fun formatRelativeSyncTime(lastUpdatedMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (lastUpdatedMs <= 0L) return "Never synced"
    val diffMs = nowMs - lastUpdatedMs
    if (diffMs < 0) return "Last synced just now"
    val diffSec = diffMs / 1000
    return when {
        diffSec < 60 -> "Last synced ${maxOf(0L, diffSec)}s ago"
        diffSec < 3600 -> "Last synced ${diffSec / 60}m ago"
        diffSec < 86400 -> "Last synced ${diffSec / 3600}h ago"
        else -> "Last synced ${diffSec / 86400}d ago"
    }
}

private fun openHealthConnectPermissions(context: Context, activity: ComponentActivity) {
    try {
        val intent = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
        activity.startActivity(intent)
    } catch (e: Exception) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", activity.packageName, null)
        }
        activity.startActivity(intent)
    }
}

data class SearchableSettingItem(
    val title: String,
    val description: String,
    val category: String,
    val onSelect: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("StateFlowValueCalledInComposition")
@Composable
fun SettingsScreen(
    activity: ComponentActivity,
    onBackClick: () -> Unit,
    settingsViewModel: SettingsViewModel = viewModel()
) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val settingsState by settingsViewModel.settingsState.collectAsState()

    var subRoute by remember { mutableStateOf(SettingsSubRoute.MAIN) }
    var searchQuery by remember { mutableStateOf("") }
    val statusBannerMessage = settingsState.statusBannerMessage

    LaunchedEffect(statusBannerMessage) {
        if (!statusBannerMessage.isNullOrBlank()) {
            delay(4000L)
            settingsViewModel.clearStatusBannerMessage()
        }
    }

    LaunchedEffect(Unit) {
        settingsViewModel.checkHealthConnectStatus()
    }

    // Dialog Visibility States
    var showQuietHoursDialog by remember { mutableStateOf(false) }
    var showWeightReminderTimeDialog by remember { mutableStateOf(false) }
    var showStepGoalDialog by remember { mutableStateOf(false) }
    var showSleepTargetDialog by remember { mutableStateOf(false) }
    var showWeightGoalDialog by remember { mutableStateOf(false) }
    var showExportDataDialog by remember { mutableStateOf(false) }
    var showNightscoutDialog by remember { mutableStateOf(false) }
    var showWearableDialog by remember { mutableStateOf(false) }
    var showHealthLogDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                settingsViewModel.checkHealthConnectStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val healthConnectPermissionLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract()
    ) { _ ->
        settingsViewModel.checkHealthConnectStatus()
    }

    // Back Handler logic
    if (subRoute != SettingsSubRoute.MAIN) {
        BackHandler { subRoute = SettingsSubRoute.MAIN }
    } else {
        BackHandler { onBackClick() }
    }

    if (subRoute == SettingsSubRoute.PERSONAL_PROFILE) {
        PersonalProfileScreen(onBackClick = { subRoute = SettingsSubRoute.MAIN })
        return
    }

    if (subRoute == SettingsSubRoute.ABOUT_DEVELOPER) {
        AboutDeveloperScreen(onBackClick = { subRoute = SettingsSubRoute.MAIN })
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.BgOuter)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // ---- TOP BAR WITH SEARCH -------------------------------------------------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (subRoute != SettingsSubRoute.MAIN) {
                            subRoute = SettingsSubRoute.MAIN
                        } else {
                            onBackClick()
                        }
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Palette.TextPrimary
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                Text(
                    text = when (subRoute) {
                        SettingsSubRoute.MAIN -> "Settings"
                        SettingsSubRoute.PERSONAL_PROFILE -> "Personal Profile & AI Context"
                        SettingsSubRoute.DASHBOARD_DISPLAY -> "Dashboard & Display"
                        SettingsSubRoute.CHARTS_TIMELINES -> "Charts & Graph Timelines"
                        SettingsSubRoute.HEALTH_GOALS -> "Health Goals & Targets"
                        SettingsSubRoute.ALERTS_NOTIFICATIONS -> "Alerts & Notifications"
                        SettingsSubRoute.ABOUT_DEVELOPER -> "About the Developer"
                    },
                    color = Palette.TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }

            // Search Bar (Only shown on MAIN sub-route)
            if (subRoute == SettingsSubRoute.MAIN) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text("Search settings...", color = Palette.TextSecondary, fontSize = 14.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Palette.TextSecondary) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = Palette.TextSecondary)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Palette.InputBg,
                        unfocusedContainerColor = Palette.InputBg,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = Palette.CardBorder,
                        focusedTextColor = Palette.TextPrimary,
                        unfocusedTextColor = Palette.TextPrimary
                    )
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            // ---- STATUS MESSAGE TOAST BAR --------------------------------------------
            AnimatedVisibility(visible = !statusBannerMessage.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
                statusBannerMessage?.let { msg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .clickable { settingsViewModel.clearStatusBannerMessage() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = msg, color = Palette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { settingsViewModel.clearStatusBannerMessage() }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Dismiss", tint = Palette.TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // ---- MAIN CONTENT AREA ----------------------------------------------------
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (subRoute == SettingsSubRoute.MAIN && searchQuery.isNotBlank()) {
                    // ---- SEARCH RESULTS VIEW -------------------------------------------
                    val searchableItems = listOf(
                        SearchableSettingItem("Personal Profile & AI Context", "Age, medical conditions, shift schedule, substance habits", "Personal Profile") { subRoute = SettingsSubRoute.PERSONAL_PROFILE },
                        SearchableSettingItem("Birth Date & Age", "Set date of birth and calculate age in years", "Personal Profile") { subRoute = SettingsSubRoute.PERSONAL_PROFILE },
                        SearchableSettingItem("Medical Conditions & Notes", "Diabetes, Bipolar, Hypertension, Anxiety/ADHD, medications", "Personal Profile") { subRoute = SettingsSubRoute.PERSONAL_PROFILE },
                        SearchableSettingItem("Work Schedule & Shift Rhythm", "Work days (Mon-Sun) and shift start/end times", "Personal Profile") { subRoute = SettingsSubRoute.PERSONAL_PROFILE },
                        SearchableSettingItem("Substances & Vices", "Nicotine, Cannabis, Alcohol frequency and 24h usage", "Personal Profile") { subRoute = SettingsSubRoute.PERSONAL_PROFILE },
                        SearchableSettingItem("Unit System (Imperial / Metric)", "Switch between mg/dL and mmol/L", "Dashboard & Display") { subRoute = SettingsSubRoute.DASHBOARD_DISPLAY },
                        SearchableSettingItem("Accent Color Theme", "Change primary app accent colors", "Dashboard & Display") { subRoute = SettingsSubRoute.DASHBOARD_DISPLAY },
                        SearchableSettingItem("Show Sync Timestamps", "Toggle card timestamp headers", "Dashboard & Display") { subRoute = SettingsSubRoute.DASHBOARD_DISPLAY },
                        SearchableSettingItem("Compact Card Density", "Tighter card padding and margins", "Dashboard & Display") { subRoute = SettingsSubRoute.DASHBOARD_DISPLAY },
                        SearchableSettingItem("Default Analytics Window", "7d, 14d, 30d, 90d glucose analytics timeframe", "Charts & Timelines") { subRoute = SettingsSubRoute.CHARTS_TIMELINES },
                        SearchableSettingItem("Blood Glucose & Overview Widget Timeline", "3h, 6h, 12h, 24h blood glucose chart timeline", "Charts & Timelines") { subRoute = SettingsSubRoute.CHARTS_TIMELINES },
                        SearchableSettingItem("Live Stress Graph Timeline", "3h, 6h, 12h, 24h live stress chart timeline", "Charts & Timelines") { subRoute = SettingsSubRoute.CHARTS_TIMELINES },
                        SearchableSettingItem("Skin Temp Graph Timeline", "3h, 6h, 12h, 24h skin temp chart timeline", "Charts & Timelines") { subRoute = SettingsSubRoute.CHARTS_TIMELINES },
                        SearchableSettingItem("Graph Max Glucose Ceiling", "250, 300, 350, 400 mg/dL chart upper bound", "Charts & Timelines") { subRoute = SettingsSubRoute.CHARTS_TIMELINES },
                        SearchableSettingItem("Target Glucose Range", "Urgent low, target low, target high, very high bounds", "Health Goals") { subRoute = SettingsSubRoute.HEALTH_GOALS },
                        SearchableSettingItem("Daily Step Goal", "Target daily step count", "Health Goals") { showStepGoalDialog = true },
                        SearchableSettingItem("Sleep Duration Target", "Target nightly sleep duration", "Health Goals") { showSleepTargetDialog = true },
                        SearchableSettingItem("Weight Goal", "Target body weight", "Health Goals") { showWeightGoalDialog = true },
                        SearchableSettingItem("Glucose Alert Thresholds", "Urgent low & high glucose notification alerts", "Alerts & Notifications") { subRoute = SettingsSubRoute.ALERTS_NOTIFICATIONS },
                        SearchableSettingItem("Heart Rate Alert Thresholds", "High & low abnormal heart rate alerts", "Alerts & Notifications") { subRoute = SettingsSubRoute.ALERTS_NOTIFICATIONS },
                        SearchableSettingItem("Daily Streak Reminders", "Check-in & log reminders", "Alerts & Notifications") { subRoute = SettingsSubRoute.ALERTS_NOTIFICATIONS },
                        SearchableSettingItem("Weigh-In Reminders", "Remind after days without a Health Connect weight reading", "Alerts & Notifications") { subRoute = SettingsSubRoute.ALERTS_NOTIFICATIONS },
                        SearchableSettingItem("Quiet Hours", "Mute non-urgent notifications overnight", "Alerts & Notifications") { showQuietHoursDialog = true },
                        SearchableSettingItem("Health Connect Permissions", "System permission state and sync", "Data & Integrations") { if (settingsState.isHealthConnectGranted) openHealthConnectPermissions(ctx, activity) else healthConnectPermissionLauncher.launch(HealthConnectSource.readPermissions) },
                        SearchableSettingItem("Nightscout Backup & Restore", "Nightscout URL & API token backfill", "Data & Integrations") { showNightscoutDialog = true },
                        SearchableSettingItem("HealthLog Server & Sync", "HealthLog URL, API token, outbox queue & background sync", "Data & Integrations") { showHealthLogDialog = true },
                        SearchableSettingItem("Wearable & Sensor Calibration", "Sync interval, wrist auto-sync, skin temp", "Data & Integrations") { showWearableDialog = true },
                        SearchableSettingItem("Export Data (CSV / JSON)", "Export health logs & vitals snapshot", "Data & Integrations") { showExportDataDialog = true },
                        SearchableSettingItem("About the Developer", "Meet Chritter & the story behind V1.0", "Account & App Info") { subRoute = SettingsSubRoute.ABOUT_DEVELOPER }
                    )

                    val filtered = searchableItems.filter {
                        it.title.contains(searchQuery, ignoreCase = true) ||
                        it.description.contains(searchQuery, ignoreCase = true) ||
                        it.category.contains(searchQuery, ignoreCase = true)
                    }

                    if (filtered.isEmpty()) {
                        Text(
                            text = "No matching settings found for \"$searchQuery\"",
                            color = Palette.TextSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        SettingsOneUICard(title = "Search Results (${filtered.size})") {
                            filtered.forEach { item ->
                                ClickableSettingRow(
                                    title = item.title,
                                    valueText = item.category,
                                    onClick = {
                                        searchQuery = ""
                                        item.onSelect()
                                    }
                                )
                            }
                        }
                    }
                } else when (subRoute) {
                    SettingsSubRoute.MAIN -> {
                        var currentTimeMs by remember { mutableStateOf(System.currentTimeMillis()) }
                        LaunchedEffect(Unit) {
                            while (true) {
                                currentTimeMs = System.currentTimeMillis()
                                delay(1000L)
                            }
                        }
                        val relativeTimeText = remember(settingsState.watchLastUpdatedMs, currentTimeMs) {
                            formatRelativeSyncTime(settingsState.watchLastUpdatedMs, currentTimeMs)
                        }
                        val watchStatus = when {
                            !settingsState.isWatchNodeReachable -> WatchConnectionStatus.DISCONNECTED
                            settingsState.watchLastSeenMs > 0L &&
                                (currentTimeMs - settingsState.watchLastSeenMs) <= WatchVitalsRepository.CONNECTION_LIVE_TIMEOUT_MS ->
                                WatchConnectionStatus.CONNECTED_LIVE
                            else -> WatchConnectionStatus.CONNECTED_DELAYED
                        }

                        // ---- 1. TOP PINNED CARD: HARDWARE & SYNC STATUS ----------------
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1D20)),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFF2C3036)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp)
                            ) {
                                Text(
                                    text = "Hardware & Sync Status",
                                    color = Color.White,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Spacer(modifier = Modifier.height(14.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.galaxy_watch_6_classic),
                                        contentDescription = "Watch",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(width = 48.dp, height = 56.dp)
                                    )

                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(start = 12.dp)
                                    ) {
                                        val rawName = if (settingsState.watchName.isNotBlank()) settingsState.watchName else "Galaxy Watch6 Classic"
                                        val watchDisplayName = rawName.substringBefore(" (").trim()
                                        Text(
                                            text = watchDisplayName,
                                            color = Color.White,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp)
                                        ) {
                                            when (watchStatus) {
                                                WatchConnectionStatus.CONNECTED_LIVE -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .background(Color(0xFF22C55E), shape = CircleShape)
                                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                                    ) {
                                                        Text(
                                                            text = "Connected",
                                                            color = Color(0xFF0F172A),
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            softWrap = false
                                                        )
                                                    }
                                                }
                                                WatchConnectionStatus.CONNECTED_DELAYED -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .background(Color(0xFF3B2F12), shape = CircleShape)
                                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                                    ) {
                                                        Text(
                                                            text = "Delayed",
                                                            color = Color(0xFFFBBF24),
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            softWrap = false
                                                        )
                                                    }
                                                }
                                                WatchConnectionStatus.DISCONNECTED -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .background(Color(0xFF3F2022), shape = CircleShape)
                                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                                    ) {
                                                        Text(
                                                            text = "Disconnected",
                                                            color = Color(0xFFF87171),
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            softWrap = false
                                                        )
                                                    }
                                                }
                                            }

                                            Surface(
                                                onClick = {
                                                    settingsViewModel.triggerSyncNow()
                                                },
                                                enabled = !settingsState.isSyncing,
                                                shape = CircleShape,
                                                color = Color(0xFF132A1E),
                                                border = BorderStroke(1.dp, Color(0xFF22C55E))
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                                ) {
                                                    if (settingsState.isSyncing) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(16.dp),
                                                            color = Color(0xFF22C55E),
                                                            strokeWidth = 2.dp
                                                        )
                                                    } else {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Sync,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(16.dp),
                                                            tint = Color(0xFF22C55E)
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = "Sync Now",
                                                        color = Color(0xFF22C55E),
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = when (watchStatus) {
                                                WatchConnectionStatus.CONNECTED_LIVE -> relativeTimeText
                                                WatchConnectionStatus.CONNECTED_DELAYED -> "Waiting for next reading • $relativeTimeText"
                                                WatchConnectionStatus.DISCONNECTED -> "Waiting for watch • $relativeTimeText"
                                            },
                                            color = when (watchStatus) {
                                                WatchConnectionStatus.CONNECTED_LIVE -> Color(0xFF9CA3AF)
                                                WatchConnectionStatus.CONNECTED_DELAYED -> Color(0xFFFBBF24)
                                                WatchConnectionStatus.DISCONNECTED -> Color(0xFFFCA5A5)
                                            },
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        }

                        // ---- 2. MAIN DIRECTORY CARD ------------------------------------
                        SettingsOneUICard(title = "Settings Directory") {
                            DirectoryRow(
                                icon = Icons.Rounded.Person,
                                title = "Personal Profile & AI Context",
                                subtitle = "Age, Medical Conditions, Shift Schedule & Vices",
                                onClick = { subRoute = SettingsSubRoute.PERSONAL_PROFILE }
                            )
                            DirectoryRow(
                                icon = Icons.Rounded.Palette,
                                title = "Dashboard & Display",
                                subtitle = settingsState.displayThemeSummary,
                                onClick = { subRoute = SettingsSubRoute.DASHBOARD_DISPLAY }
                            )
                            DirectoryRow(
                                icon = Icons.Rounded.ShowChart,
                                title = "Charts & Graph Timelines",
                                subtitle = settingsState.chartsSummary,
                                onClick = { subRoute = SettingsSubRoute.CHARTS_TIMELINES }
                            )
                            DirectoryRow(
                                icon = Icons.Rounded.Favorite,
                                title = "Health Goals & Glucose Targets",
                                subtitle = settingsState.goalsSummary,
                                onClick = { subRoute = SettingsSubRoute.HEALTH_GOALS }
                            )
                            DirectoryRow(
                                icon = Icons.Rounded.Notifications,
                                title = "Alerts & Notifications",
                                subtitle = settingsState.alertsSummary,
                                onClick = { subRoute = SettingsSubRoute.ALERTS_NOTIFICATIONS }
                            )
                        }

                        // ---- 3. DATA & INTEGRATIONS CARD -------------------------------
                        SettingsOneUICard(title = "Data & Integrations") {
                            // Health Connect Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (settingsState.isHealthConnectGranted) {
                                            openHealthConnectPermissions(ctx, activity)
                                        } else {
                                            healthConnectPermissionLauncher.launch(HealthConnectSource.readPermissions)
                                        }
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Health Connect Permissions", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Tap to check or grant system health permissions", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                SettingsStatusPillBadge(
                                    text = settingsState.healthConnectStatusText,
                                    isOk = settingsState.isHealthConnectGranted
                                )
                            }

                            // Nightscout Backup Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showNightscoutDialog = true }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Nightscout Backup & Restore", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Cloud CGM backfill and remote sync", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                SettingsStatusPillBadge(
                                    text = settingsState.nightscoutStatusText,
                                    isOk = settingsState.isNightscoutConfigured
                                )
                            }

                            // HealthLog Server & Sync Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showHealthLogDialog = true }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("HealthLog Server & Sync", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Base URL, API token, queue & background sync", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                SettingsStatusPillBadge(
                                    text = if (settingsState.healthLogEnabled && settingsState.healthLogBaseUrl.isNotBlank()) "Configured" else if (settingsState.healthLogEnabled) "Needs URL" else "Disabled",
                                    isOk = settingsState.healthLogEnabled && settingsState.healthLogBaseUrl.isNotBlank()
                                )
                            }

                            // Wearable & Sensor Calibration Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showWearableDialog = true }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Wearable & Sensor Calibration", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("${settingsState.syncIntervalMinutes}m sync interval • Skin temp baseline", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Palette.TextSecondary)
                            }

                            // Export & Diagnostics Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showExportDataDialog = true }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Export & Diagnostics", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Export CSV/JSON logs or view sync status", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Palette.TextSecondary)
                            }
                        }

                        // ---- 4. ACCOUNT & APP INFO (FOOTER CARD) -----------------------
                        SettingsOneUICard(title = "Account & App Info") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("HealthVitals App", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Version ${BuildConfig.VERSION_NAME}", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                SettingsStatusPillBadge(text = "v${BuildConfig.VERSION_NAME}", isOk = true)
                            }

                            HorizontalDivider(color = Palette.CardBorder)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { subRoute = SettingsSubRoute.ABOUT_DEVELOPER }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("About the Developer", color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Meet Chritter & the story behind V1.0", color = Palette.TextSecondary, fontSize = 12.5.sp)
                                }
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Palette.TextSecondary)
                            }

                            HorizontalDivider(color = Palette.CardBorder)

                            SwitchSettingRow(
                                title = "Background Live Sync Service",
                                subtitle = "Run persistent foreground service for real-time watch updates",
                                checked = settingsState.fgServiceEnabled,
                                onCheckedChange = { settingsViewModel.setForegroundServiceEnabled(it) }
                            )
                        }

                        if (BuildConfig.DEBUG) {
                            SettingsOneUICard(title = "Debug: Test Notifications") {
                                Text(
                                    "Fire test notifications through the real notification channels, PendingIntents, and action buttons.",
                                    color = Palette.TextSecondary,
                                    fontSize = 12.5.sp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        GlucoseAlertManager.evaluateReading(
                                            ctx,
                                            55,
                                            System.currentTimeMillis()
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Palette.PillUnselectedBg,
                                        contentColor = Palette.TextPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Test Urgent Low (55 mg/dL)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Button(
                                    onClick = {
                                        GlucoseAlertManager.evaluateReading(
                                            ctx,
                                            260,
                                            System.currentTimeMillis()
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Palette.PillUnselectedBg,
                                        contentColor = Palette.TextPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Test High Glucose (260 mg/dL)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Button(
                                    onClick = {
                                        WeightReminderNotifier.showReminder(ctx, null, null)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Palette.PillUnselectedBg,
                                        contentColor = Palette.TextPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Test Weigh-In Reminder", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    // ---- SUB-SCREEN 0: PERSONAL PROFILE & AI CONTEXT ------------------
                    SettingsSubRoute.PERSONAL_PROFILE -> {
                        // Handled above outside outer scroll container to prevent duplicate scroll / infinity height crash
                    }

                    // ---- SUB-SCREEN 0B: ABOUT THE DEVELOPER ---------------------------
                    SettingsSubRoute.ABOUT_DEVELOPER -> {
                        // Handled above outside outer scroll container
                    }

                    // ---- SUB-SCREEN 1: DASHBOARD & DISPLAY ----------------------------
                    SettingsSubRoute.DASHBOARD_DISPLAY -> {
                        SettingsOneUICard(title = "Unit System") {
                            Text("Preferred Measurement Units", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SegmentedPillButton(
                                    label = "Imperial (lbs, mi)",
                                    isSelected = settingsState.useImperial,
                                    onClick = { settingsViewModel.setUseImperial(true) },
                                    modifier = Modifier.weight(1f)
                                )
                                SegmentedPillButton(
                                    label = "Metric (kg, km)",
                                    isSelected = !settingsState.useImperial,
                                    onClick = { settingsViewModel.setUseImperial(false) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        SettingsOneUICard(title = "Accent Color Theme") {
                            Text("Primary Color Accent", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround
                            ) {
                                val themes = listOf(
                                    Triple(0, "Emerald", Color(0xFF34C759)),
                                    Triple(1, "Purple", Color(0xFF7C4DFF)),
                                    Triple(2, "Amber", Color(0xFFFCC01E)),
                                    Triple(3, "Blue", Color(0xFF2196F3))
                                )
                                themes.forEach { (idx, name, color) ->
                                    val isSel = settingsState.accentColorIndex == idx
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.clickable { settingsViewModel.setAccentColorIndex(idx) }
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .background(color)
                                                .border(
                                                    width = if (isSel) 3.dp else 0.dp,
                                                    color = if (isSel) Palette.TextPrimary else Color.Transparent,
                                                    shape = CircleShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isSel) {
                                                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(name, color = if (isSel) Palette.TextPrimary else Palette.TextSecondary, fontSize = 12.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                                    }
                                }
                            }
                        }

                        SettingsOneUICard(title = "Display Preferences") {
                            SwitchSettingRow(
                                title = "Show Sync Timestamps",
                                subtitle = "Display last sync timestamp on main dashboard cards",
                                checked = settingsState.showSyncTimestamps,
                                onCheckedChange = { settingsViewModel.setShowSyncTimestamps(it) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            SwitchSettingRow(
                                title = "Compact Card Density",
                                subtitle = "Use tighter spacing and padding for dashboard cards",
                                checked = settingsState.compactCardDensity,
                                onCheckedChange = { settingsViewModel.setCompactCardDensity(it) }
                            )
                        }
                    }

                    // ---- SUB-SCREEN 2: CHARTS & GRAPH TIMELINES ----------------------
                    SettingsSubRoute.CHARTS_TIMELINES -> {
                        SettingsOneUICard(title = "Default Analytics Window") {
                            Text("Timeframe used for Time in Range and Glucose Analytics charts", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val options = listOf(168 to "7d", 336 to "14d", 720 to "30d", 2160 to "90d")
                                val effectiveTirHours = AnalyticsWindow.fromHours(settingsState.tirTimeframeHours).hours
                                options.forEach { (hrs, label) ->
                                    SegmentedPillButton(
                                        label = label,
                                        isSelected = effectiveTirHours == hrs,
                                        onClick = { settingsViewModel.setTirTimeframeHours(hrs) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        SettingsOneUICard(title = "Blood Glucose & Overview Widget Timeline") {
                            Text("Timeframe used for Blood Glucose chart and Overview widget timeline", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val options = listOf(3 to "3h", 6 to "6h", 12 to "12h", 24 to "24h")
                                options.forEach { (hrs, label) ->
                                    SegmentedPillButton(
                                        label = label,
                                        isSelected = settingsState.widgetGlucoseTimelineHours == hrs,
                                        onClick = { settingsViewModel.setWidgetGlucoseTimelineHours(hrs) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        SettingsOneUICard(title = "Live Stress Graph Timeline") {
                            Text("Timeframe used for Live Stress (HRV) chart timeline", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val options = listOf(3 to "3h", 6 to "6h", 12 to "12h", 24 to "24h")
                                options.forEach { (hrs, label) ->
                                    SegmentedPillButton(
                                        label = label,
                                        isSelected = settingsState.liveStressTimelineHours == hrs,
                                        onClick = { settingsViewModel.setLiveStressTimelineHours(hrs) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        SettingsOneUICard(title = "Skin Temp Graph Timeline") {
                            Text("Timeframe used for Skin Temp Live chart timeline", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val options = listOf(3 to "3h", 6 to "6h", 12 to "12h", 24 to "24h")
                                options.forEach { (hrs, label) ->
                                    SegmentedPillButton(
                                        label = label,
                                        isSelected = settingsState.skinTempTimelineHours == hrs,
                                        onClick = { settingsViewModel.setSkinTempTimelineHours(hrs) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        SettingsOneUICard(title = "Graph Max Glucose Ceiling") {
                            Text("Upper limit y-axis scale for glucose line charts", color = Palette.TextSecondary, fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val options = listOf(250f to "250 mg", 300f to "300 mg", 350f to "350 mg", 400f to "400 mg")
                                options.forEach { (valFloat, label) ->
                                    SegmentedPillButton(
                                        label = label,
                                        isSelected = settingsState.graphMaxGlucose == valFloat,
                                        onClick = { settingsViewModel.setGraphMaxGlucose(valFloat) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    // ---- SUB-SCREEN 3: HEALTH GOALS & TARGETS -------------------------
                    SettingsSubRoute.HEALTH_GOALS -> {
                        SettingsOneUICard(title = "Target Glucose Range") {
                            var urgentLowVal by remember(settingsState.glucoseUrgentLow) { mutableIntStateOf(settingsState.glucoseUrgentLow.toInt()) }
                            var targetLowVal by remember(settingsState.glucoseLow) { mutableIntStateOf(settingsState.glucoseLow.toInt()) }
                            var targetHighVal by remember(settingsState.glucoseHigh) { mutableIntStateOf(settingsState.glucoseHigh.toInt()) }
                            var veryHighVal by remember(settingsState.glucoseVeryHigh) { mutableIntStateOf(settingsState.glucoseVeryHigh.toInt()) }

                            val isStandard = targetLowVal == 70 && targetHighVal == 180 && urgentLowVal == 60 && veryHighVal == 250
                            val isTight = targetLowVal == 70 && targetHighVal == 140 && urgentLowVal == 60 && veryHighVal == 200
                            val isCustom = !isStandard && !isTight

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SegmentedPillButton(
                                    label = "Standard",
                                    isSelected = isStandard,
                                    onClick = {
                                        urgentLowVal = 60
                                        targetLowVal = 70
                                        targetHighVal = 180
                                        veryHighVal = 250
                                        settingsViewModel.setGlucoseThresholds(60f, 70f, 180f, 250f)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                SegmentedPillButton(
                                    label = "Tight",
                                    isSelected = isTight,
                                    onClick = {
                                        urgentLowVal = 60
                                        targetLowVal = 70
                                        targetHighVal = 140
                                        veryHighVal = 200
                                        settingsViewModel.setGlucoseThresholds(60f, 70f, 140f, 200f)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                SegmentedPillButton(
                                    label = "Custom",
                                    isSelected = isCustom,
                                    onClick = {
                                        settingsViewModel.setGlucoseThresholds(urgentLowVal.toFloat(), targetLowVal.toFloat(), targetHighVal.toFloat(), veryHighVal.toFloat())
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            ThresholdStepperRow("Urgent Low", urgentLowVal, 50..80, 1) { newUrgent ->
                                urgentLowVal = newUrgent
                                settingsViewModel.setGlucoseThresholds(urgentLowVal.toFloat(), targetLowVal.toFloat(), targetHighVal.toFloat(), veryHighVal.toFloat())
                            }
                            ThresholdStepperRow("Target Low (Bottom)", targetLowVal, 60..110, 5) { newLow ->
                                targetLowVal = newLow
                                settingsViewModel.setGlucoseThresholds(urgentLowVal.toFloat(), targetLowVal.toFloat(), targetHighVal.toFloat(), veryHighVal.toFloat())
                            }
                            ThresholdStepperRow("Target High (Top)", targetHighVal, 120..220, 5) { newHigh ->
                                targetHighVal = newHigh
                                settingsViewModel.setGlucoseThresholds(urgentLowVal.toFloat(), targetLowVal.toFloat(), targetHighVal.toFloat(), veryHighVal.toFloat())
                            }
                            ThresholdStepperRow("Very High", veryHighVal, 180..350, 10) { newVeryHigh ->
                                veryHighVal = newVeryHigh
                                settingsViewModel.setGlucoseThresholds(urgentLowVal.toFloat(), targetLowVal.toFloat(), targetHighVal.toFloat(), veryHighVal.toFloat())
                            }
                        }

                        SettingsOneUICard(title = "Biometric Goals") {
                            ClickableSettingRow(
                                title = "Daily Step Goal",
                                valueText = "${Format.int(settingsState.stepGoal)} steps",
                                onClick = { showStepGoalDialog = true }
                            )
                            ClickableSettingRow(
                                title = "Sleep Duration Target",
                                valueText = "${settingsState.sleepTargetMinutes / 60}h ${settingsState.sleepTargetMinutes % 60}m",
                                onClick = { showSleepTargetDialog = true }
                            )
                            val weightDisplay = if (settingsState.useImperial) {
                                "${Format.int(settingsState.weightGoalLbs.toInt())} lbs"
                            } else {
                                String.format(Locale.US, "%.1f kg", settingsState.weightGoalLbs * 0.45359237f)
                            }
                            ClickableSettingRow(
                                title = "Weight Goal",
                                valueText = weightDisplay,
                                onClick = { showWeightGoalDialog = true }
                            )
                        }
                    }

                    // ---- SUB-SCREEN 4: ALERTS & NOTIFICATIONS ------------------------
                    SettingsSubRoute.ALERTS_NOTIFICATIONS -> {
                        SettingsOneUICard(title = "Glucose Alerts") {
                            SwitchSettingRow(
                                title = "Urgent Low Alert",
                                subtitle = "Notify immediately when glucose drops dangerously low",
                                checked = settingsState.urgentLowAlertEnabled,
                                onCheckedChange = { settingsViewModel.setUrgentLowAlertEnabled(it) }
                            )
                            if (settingsState.urgentLowAlertEnabled) {
                                ThresholdStepperRow("Threshold", settingsState.urgentLowThresholdMgDl, 50..80, 1) {
                                    settingsViewModel.setUrgentLowThresholdMgDl(it)
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            SwitchSettingRow(
                                title = "High Glucose Alert",
                                subtitle = "Notify when glucose exceeds high threshold",
                                checked = settingsState.highAlertEnabled,
                                onCheckedChange = { settingsViewModel.setHighAlertEnabled(it) }
                            )
                            if (settingsState.highAlertEnabled) {
                                ThresholdStepperRow("Threshold", settingsState.highThresholdMgDl, 160..350, 5) {
                                    settingsViewModel.setHighThresholdMgDl(it)
                                }
                            }
                        }

                        SettingsOneUICard(title = "Heart Rate Alerts") {
                            SwitchSettingRow(
                                title = "Abnormal HR Alerts",
                                subtitle = "Alert when resting heart rate is unexpectedly high or low",
                                checked = settingsState.abnormalHrAlertEnabled,
                                onCheckedChange = { settingsViewModel.setAbnormalHrAlertEnabled(it) }
                            )
                            if (settingsState.abnormalHrAlertEnabled) {
                                HorizontalDivider(
                                    color = Palette.CardBorder,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                                ThresholdStepperRow(
                                    label = "High HR Threshold",
                                    value = settingsState.hrHighThresholdBpm,
                                    range = 100..180,
                                    step = 5
                                ) {
                                    settingsViewModel.setHrThresholds(it, settingsState.hrLowThresholdBpm)
                                }
                                HorizontalDivider(
                                    color = Palette.CardBorder,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                                ThresholdStepperRow(
                                    label = "Low HR Threshold",
                                    value = settingsState.hrLowThresholdBpm,
                                    range = 40..70,
                                    step = 5
                                ) {
                                    settingsViewModel.setHrThresholds(settingsState.hrHighThresholdBpm, it)
                                }
                            }
                        }

                        SettingsOneUICard(title = "Weigh-In Reminders") {
                            SwitchSettingRow(
                                title = "Weigh-In Reminders",
                                subtitle = "Notify when no weight reading is recorded in Health Connect",
                                checked = settingsState.weightReminderEnabled,
                                onCheckedChange = { settingsViewModel.setWeightReminderEnabled(it) }
                            )
                            if (settingsState.weightReminderEnabled) {
                                ThresholdStepperRow(
                                    label = "Reminder After (Days)",
                                    value = settingsState.weightReminderThresholdDays,
                                    range = 1..14,
                                    step = 1
                                ) {
                                    settingsViewModel.setWeightReminderThresholdDays(it)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                ClickableSettingRow(
                                    title = "Reminder Time",
                                    valueText = formatTimeAmPm(settingsState.weightReminderHour, settingsState.weightReminderMinute),
                                    onClick = { showWeightReminderTimeDialog = true }
                                )
                            }
                        }

                        SettingsOneUICard(title = "Reminders & Quiet Hours") {
                            SwitchSettingRow(
                                title = "Daily Streak Reminders",
                                subtitle = "Receive daily check-in and vital logging reminders",
                                checked = settingsState.dailyStreakReminderEnabled,
                                onCheckedChange = { settingsViewModel.setDailyStreakReminderEnabled(it) }
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            ClickableSettingRow(
                                title = "Quiet Hours",
                                valueText = "${formatTimeMinutes(settingsState.quietHoursStartMinutes)} – ${formatTimeMinutes(settingsState.quietHoursEndMinutes)}",
                                onClick = { showQuietHoursDialog = true }
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- DIALOGS ------------------------------------------------------------------

    // 1. Quiet Hours Dialog
    if (showQuietHoursDialog) {
        var startHr by remember { mutableIntStateOf((settingsState.quietHoursStartMinutes / 60) % 24) }
        var startMin by remember { mutableIntStateOf(settingsState.quietHoursStartMinutes % 60) }
        var endHr by remember { mutableIntStateOf((settingsState.quietHoursEndMinutes / 60) % 24) }
        var endMin by remember { mutableIntStateOf(settingsState.quietHoursEndMinutes % 60) }

        AlertDialog(
            onDismissRequest = { showQuietHoursDialog = false },
            containerColor = Palette.Card,
            title = { Text("Quiet Hours", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Start Time", color = Palette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TimeStepper(value = startHr, range = 0..23, step = 1, label = "Hour") { startHr = it }
                        Text(":", color = Palette.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        TimeStepper(value = startMin, range = 0..59, step = 15, label = "Min") { startMin = it }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text("End Time", color = Palette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TimeStepper(value = endHr, range = 0..23, step = 1, label = "Hour") { endHr = it }
                        Text(":", color = Palette.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        TimeStepper(value = endMin, range = 0..59, step = 15, label = "Min") { endMin = it }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val sMins = startHr * 60 + startMin
                        val eMins = endHr * 60 + endMin
                        settingsViewModel.setQuietHours(sMins, eMins)
                        showQuietHoursDialog = false
                        settingsViewModel.setStatusBannerMessage("Quiet Hours updated")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showQuietHoursDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 1b. Weigh-In Reminder Time Dialog
    if (showWeightReminderTimeDialog) {
        var reminderHr by remember { mutableIntStateOf(settingsState.weightReminderHour.coerceIn(0, 23)) }
        var reminderMin by remember { mutableIntStateOf(settingsState.weightReminderMinute.coerceIn(0, 59)) }

        AlertDialog(
            onDismissRequest = { showWeightReminderTimeDialog = false },
            containerColor = Palette.Card,
            title = { Text("Weigh-In Reminder Time", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Daily check time (${formatTimeAmPm(reminderHr, reminderMin)})",
                        color = Palette.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TimeStepper(value = reminderHr, range = 0..23, step = 1, label = "Hour") { reminderHr = it }
                        Text(":", color = Palette.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        TimeStepper(value = reminderMin, range = 0..55, step = 5, label = "Min") { reminderMin = it }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsViewModel.setWeightReminderTime(reminderHr, reminderMin)
                        showWeightReminderTimeDialog = false
                        settingsViewModel.setStatusBannerMessage(
                            "Weigh-in reminder scheduled for ${formatTimeAmPm(reminderHr, reminderMin)}"
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWeightReminderTimeDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 2. Step Goal Dialog
    if (showStepGoalDialog) {
        var textVal by remember { mutableStateOf(settingsState.stepGoal.toString()) }
        AlertDialog(
            onDismissRequest = { showStepGoalDialog = false },
            containerColor = Palette.Card,
            title = { Text("Daily Step Goal", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Target steps per day", color = Palette.TextSecondary, fontSize = 13.sp)
                    SettingsInputField(
                        value = textVal,
                        onValueChange = { textVal = it.filter { c -> c.isDigit() } },
                        label = "Steps"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = textVal.toIntOrNull() ?: 5000
                        settingsViewModel.setStepGoal(parsed)
                        settingsViewModel.setStatusBannerMessage("Step goal saved: ${Format.int(parsed)}")
                        showStepGoalDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStepGoalDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 3. Sleep Target Dialog
    if (showSleepTargetDialog) {
        var targetHrs by remember { mutableIntStateOf(settingsState.sleepTargetMinutes / 60) }
        var targetMins by remember { mutableIntStateOf(settingsState.sleepTargetMinutes % 60) }

        AlertDialog(
            onDismissRequest = { showSleepTargetDialog = false },
            containerColor = Palette.Card,
            title = { Text("Sleep Duration Target", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TimeStepper(value = targetHrs, range = 4..12, step = 1, label = "Hours") { targetHrs = it }
                    TimeStepper(value = targetMins, range = 0..45, step = 15, label = "Mins") { targetMins = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val total = targetHrs * 60 + targetMins
                        settingsViewModel.setSleepTargetMinutes(total)
                        settingsViewModel.setStatusBannerMessage("Sleep target updated: ${targetHrs}h ${targetMins}m")
                        showSleepTargetDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSleepTargetDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 4. Weight Goal Dialog
    if (showWeightGoalDialog) {
        val currentDisplayVal = if (settingsState.useImperial) settingsState.weightGoalLbs else (settingsState.weightGoalLbs * 0.45359237f)
        var textVal by remember { mutableStateOf(String.format(Locale.US, "%.1f", currentDisplayVal)) }
        val unitLabel = if (settingsState.useImperial) "lbs" else "kg"

        AlertDialog(
            onDismissRequest = { showWeightGoalDialog = false },
            containerColor = Palette.Card,
            title = { Text("Weight Goal", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Target body weight in $unitLabel", color = Palette.TextSecondary, fontSize = 13.sp)
                    SettingsInputField(
                        value = textVal,
                        onValueChange = { textVal = it },
                        label = "Weight ($unitLabel)"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = textVal.toFloatOrNull()
                        if (parsed != null && parsed > 0) {
                            val lbsVal = if (settingsState.useImperial) parsed else (parsed / 0.45359237f)
                            settingsViewModel.setWeightGoalLbs(lbsVal)
                            settingsViewModel.setStatusBannerMessage("Weight goal updated")
                        }
                        showWeightGoalDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWeightGoalDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 5. Nightscout Dialog
    if (showNightscoutDialog) {
        var urlText by remember { mutableStateOf(settingsState.nightscoutUrl) }
        var tokenText by remember { mutableStateOf(settingsState.nightscoutToken) }

        AlertDialog(
            onDismissRequest = { showNightscoutDialog = false },
            containerColor = Palette.Card,
            title = { Text("Nightscout Backup & Restore", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Enter Nightscout site URL and API token for cloud CGM backfill", color = Palette.TextSecondary, fontSize = 13.sp)
                    SettingsInputField(value = urlText, onValueChange = { urlText = it }, label = "Nightscout URL (https://...)")
                    SettingsInputField(value = tokenText, onValueChange = { tokenText = it }, label = "Access Token / Secret (optional)")
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = {
                            settingsViewModel.saveNightscoutConfig(urlText, tokenText)
                            settingsViewModel.triggerNightscoutBackfill()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.PillUnselectedBg, contentColor = Palette.TextPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Sync Past History / Backfill (90d)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsViewModel.saveNightscoutConfig(urlText, tokenText)
                        settingsViewModel.setStatusBannerMessage("Nightscout settings saved")
                        showNightscoutDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNightscoutDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 7. Wearable Settings Dialog
    if (showWearableDialog) {
        var intervalVal by remember { mutableIntStateOf(settingsState.syncIntervalMinutes) }
        var autoSyncVal by remember { mutableStateOf(settingsState.wristOnAutoSyncEnabled) }

        AlertDialog(
            onDismissRequest = { showWearableDialog = false },
            containerColor = Palette.Card,
            title = { Text("Wearable & Sensor Calibration", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SwitchSettingRow(
                        title = "Wrist-On Auto Sync",
                        subtitle = "Sync automatically when watch detects wrist wear",
                        checked = autoSyncVal,
                        onCheckedChange = { autoSyncVal = it }
                    )
                    ThresholdStepperRow("Sync Interval (minutes)", intervalVal, 5..60, 5) { intervalVal = it }
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = {
                            settingsViewModel.recalibrateSkinTempBaseline()
                            settingsViewModel.setStatusBannerMessage("Skin temperature baseline reset")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.PillUnselectedBg, contentColor = Palette.TextPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Reset Skin Temp Baseline", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsViewModel.setSyncIntervalMinutes(intervalVal)
                        settingsViewModel.setWristOnAutoSyncEnabled(autoSyncVal)
                        settingsViewModel.setStatusBannerMessage("Wearable settings saved")
                        showWearableDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWearableDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )
    }

    // 8. HealthLog Server & Sync Dialog
    if (showHealthLogDialog) {
        val outboxStats by settingsViewModel.outboxStats.collectAsState()
        var enabledState by remember { mutableStateOf(settingsState.healthLogEnabled) }
        var dailySyncEnabledState by remember { mutableStateOf(settingsState.healthLogDailySyncEnabled) }
        var dailySyncHourState by remember { mutableIntStateOf(settingsState.healthLogDailySyncHour) }
        var dailySyncMinuteState by remember { mutableIntStateOf(settingsState.healthLogDailySyncMinute) }
        var urlText by remember { mutableStateOf(settingsState.healthLogBaseUrl) }
        var tokenText by remember { mutableStateOf(settingsState.healthLogApiToken) }
        var tokenVisible by remember { mutableStateOf(false) }
        var showTimePicker by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            settingsViewModel.refreshOutboxStats()
        }

        AlertDialog(
            onDismissRequest = { showHealthLogDialog = false },
            containerColor = Palette.Card,
            title = { Text("HealthLog Server & Sync", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 450.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SwitchSettingRow(
                        title = "HealthLog Background Sync",
                        subtitle = "Enable automatic outbox upload to HealthLog server",
                        checked = enabledState,
                        onCheckedChange = { enabledState = it }
                    )

                    SwitchSettingRow(
                        title = "Daily Scheduled Sync",
                        subtitle = "Run automatic outbox upload once per day at a set time",
                        checked = dailySyncEnabledState,
                        onCheckedChange = {
                            dailySyncEnabledState = it
                            settingsViewModel.setHealthLogDailySyncEnabled(it)
                        }
                    )

                    if (dailySyncEnabledState) {
                        ClickableSettingRow(
                            title = "Daily Sync Time",
                            valueText = formatTimeAmPm(dailySyncHourState, dailySyncMinuteState),
                            onClick = { showTimePicker = true }
                        )
                    }

                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it },
                        label = { Text("HealthLog Base URL (https://...)", color = Palette.TextSecondary, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Palette.InputBg,
                            unfocusedContainerColor = Palette.InputBg,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = Palette.CardBorder,
                            focusedTextColor = Palette.TextPrimary,
                            unfocusedTextColor = Palette.TextPrimary
                        )
                    )

                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = { tokenText = it },
                        label = { Text("API / Bearer Token (optional)", color = Palette.TextSecondary, fontSize = 12.sp) },
                        singleLine = true,
                        visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                Icon(
                                    imageVector = if (tokenVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (tokenVisible) "Hide Token" else "Show Token",
                                    tint = Palette.TextSecondary
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Palette.InputBg,
                            unfocusedContainerColor = Palette.InputBg,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = Palette.CardBorder,
                            focusedTextColor = Palette.TextPrimary,
                            unfocusedTextColor = Palette.TextPrimary
                        )
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    val lastSyncStr = if (outboxStats.lastSyncedAtMs != null && outboxStats.lastSyncedAtMs!! > 0L) {
                        SimpleDateFormat("h:mm a, MMM d", Locale.US).format(Date(outboxStats.lastSyncedAtMs!!))
                    } else "Never"

                    Surface(
                        color = Palette.InputBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Palette.CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Outbox Queue Status",
                                color = Palette.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Pending", color = Palette.TextSecondary, fontSize = 11.sp)
                                    Text(
                                        text = String.format(Locale.US, "%,d", outboxStats.pendingCount),
                                        color = Palette.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Column {
                                    Text("Synced", color = Palette.TextSecondary, fontSize = 11.sp)
                                    Text(
                                        text = String.format(Locale.US, "%,d", outboxStats.syncedCount),
                                        color = Color(0xFF34C759),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Column {
                                    Text("Failed", color = Palette.TextSecondary, fontSize = 11.sp)
                                    Text(
                                        text = String.format(Locale.US, "%,d", outboxStats.failedCount),
                                        color = if (outboxStats.failedCount > 0) Color(0xFFFF453A) else Palette.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Last upload: $lastSyncStr",
                                color = Palette.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                settingsViewModel.saveHealthLogConfig(enabledState, urlText, tokenText)
                                settingsViewModel.uploadToHealthLogNow()
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Text("Sync Now", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }

                        if (outboxStats.failedCount > 0) {
                            Button(
                                onClick = {
                                    settingsViewModel.saveHealthLogConfig(enabledState, urlText, tokenText)
                                    settingsViewModel.retryFailedHealthLogItems()
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Palette.PillUnselectedBg, contentColor = Palette.TextPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                            ) {
                                Text("Retry Failed (${String.format(Locale.US, "%,d", outboxStats.failedCount)})", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsViewModel.saveHealthLogConfig(enabledState, urlText, tokenText)
                        settingsViewModel.setStatusBannerMessage("HealthLog settings saved")
                        showHealthLogDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showHealthLogDialog = false }) {
                    Text("Cancel", color = Palette.TextSecondary)
                }
            }
        )

        if (showTimePicker) {
            val timePickerState = rememberTimePickerState(
                initialHour = dailySyncHourState,
                initialMinute = dailySyncMinuteState,
                is24Hour = false
            )
            AlertDialog(
                onDismissRequest = { showTimePicker = false },
                containerColor = Palette.Card,
                title = { Text("Select Daily Sync Time", color = Palette.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                text = {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        TimePicker(state = timePickerState)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            dailySyncHourState = timePickerState.hour
                            dailySyncMinuteState = timePickerState.minute
                            settingsViewModel.setHealthLogDailySyncTime(timePickerState.hour, timePickerState.minute)
                            showTimePicker = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                    ) {
                        Text("Set Time", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showTimePicker = false }) {
                        Text("Cancel", color = Palette.TextSecondary)
                    }
                }
            )
        }
    }

    // 9. Export Data & Diagnostics Dialog
    if (showExportDataDialog) {
        val outboxStats by settingsViewModel.outboxStats.collectAsState()
        var isExporting by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            settingsViewModel.refreshOutboxStats()
        }

        fun doExport(format: String) {
            scope.launch {
                isExporting = true
                try {
                    val exportDir = File(ctx.getExternalFilesDir(null), "exports")
                    if (!exportDir.exists()) exportDir.mkdirs()
                    val fileName = "vitals_export_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.$format"
                    val file = File(exportDir, fileName)
                    withContext(Dispatchers.IO) {
                        file.writeText("HealthVitals Export ($format)\nExported: ${Date()}\nFormat Version: 1.0\n")
                    }
                    settingsViewModel.setStatusBannerMessage("Export saved to ${file.name}")
                } catch (e: Exception) {
                    settingsViewModel.setStatusBannerMessage("Export failed: ${e.message}")
                } finally {
                    isExporting = false
                    showExportDataDialog = false
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!isExporting) showExportDataDialog = false },
            containerColor = Palette.Card,
            title = { Text("Export & Diagnostics", color = Palette.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 450.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // ---- FILE EXPORTS SECTION ----------------
                    Text("File Exports", color = Palette.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { doExport("csv") },
                            enabled = !isExporting,
                            colors = ButtonDefaults.buttonColors(containerColor = Palette.PillUnselectedBg, contentColor = Palette.TextPrimary),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Export CSV", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                        Button(
                            onClick = { doExport("json") },
                            enabled = !isExporting,
                            colors = ButtonDefaults.buttonColors(containerColor = Palette.PillUnselectedBg, contentColor = Palette.TextPrimary),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Export JSON", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                    }

                    // ---- SYNC LOGS VIEWER SECTION ----------------
                    Text("Sync Logs Viewer", color = Palette.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Palette.InputBg, RoundedCornerShape(12.dp))
                            .border(1.dp, Palette.CardBorder, RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        val logText = buildString {
                            append("• Health Connect: ").append(settingsState.healthConnectStatusText).append("\n")
                            val statusLabel = when (settingsState.watchConnectionStatus) {
                                WatchConnectionStatus.CONNECTED_LIVE -> "Connected"
                                WatchConnectionStatus.CONNECTED_DELAYED -> "Connected (Delayed Sync)"
                                WatchConnectionStatus.DISCONNECTED -> "Disconnected"
                            }
                            append("• Watch Status: ").append(statusLabel).append("\n")
                            append("• Nightscout: ").append(if (settingsState.isNightscoutConfigured) "Configured (${settingsState.nightscoutUrl})" else "Not Set").append("\n")
                            append("• HealthLog Base URL: ").append(if (settingsState.healthLogBaseUrl.isNotBlank()) settingsState.healthLogBaseUrl else "Not Set").append("\n")
                            append("• Pending Outbox Entries: ").append(outboxStats.pendingCount).append("\n")
                            append("• Failed Outbox Entries: ").append(outboxStats.failedCount)
                        }
                        Text(
                            text = logText,
                            color = Palette.TextPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showExportDataDialog = false }, enabled = !isExporting) {
                    Text("Close", color = Palette.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun DirectoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.InputBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = Palette.TextPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, color = Palette.TextSecondary, fontSize = 12.5.sp)
        }

        Icon(imageVector = Icons.Rounded.ChevronRight, contentDescription = null, tint = Palette.TextSecondary)
    }
}

@Composable
private fun SegmentedPillButton(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(50))
            .background(if (isSelected) MaterialTheme.colorScheme.primary else Palette.PillUnselectedBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else Palette.TextSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun TimeStepper(
    value: Int,
    range: IntRange,
    step: Int,
    label: String,
    onValueChange: (Int) -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Palette.TextSecondary, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onValueChange((value - step).coerceAtLeast(range.first)) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Decrement", tint = Palette.TextPrimary)
            }
            Text(
                text = String.format(Locale.US, "%02d", value),
                color = Palette.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            IconButton(
                onClick = { onValueChange((value + step).coerceAtMost(range.last)) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Increment", tint = Palette.TextPrimary)
            }
        }
    }
}

@Composable
private fun ClickableSettingRow(
    title: String,
    valueText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, color = Palette.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = valueText, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.width(4.dp))
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Palette.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = Palette.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, color = Palette.TextSecondary, fontSize = 12.5.sp)
        }

        Spacer(modifier = Modifier.width(8.dp))

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = Palette.TextSecondary,
                uncheckedTrackColor = Palette.PillUnselectedBg
            )
        )
    }
}

@Composable
private fun SettingsOneUICard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Palette.Card),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Palette.CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                color = Palette.TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            content()
        }
    }
}

@Composable
fun SettingsStatusPillBadge(
    text: String,
    isOk: Boolean = false
) {
    Box(
        modifier = Modifier
            .background(
                color = if (isOk) Color(0xFF1B382B) else Color(0xFF333338),
                shape = RoundedCornerShape(50)
            )
            .border(
                width = 1.dp,
                color = if (isOk) Color(0xFF2E6B4A) else Color(0xFF48484E),
                shape = RoundedCornerShape(50)
            )
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = if (isOk) Color(0xFF34C759) else Palette.TextSecondary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SettingsInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, color = Palette.TextSecondary, fontSize = 12.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Palette.InputBg,
            unfocusedContainerColor = Palette.InputBg,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = Palette.CardBorder,
            focusedTextColor = Palette.TextPrimary,
            unfocusedTextColor = Palette.TextPrimary
        )
    )
}

@Composable
private fun ThresholdStepperRow(
    label: String,
    value: Int,
    range: IntRange,
    step: Int,
    onValueChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Palette.TextPrimary, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onValueChange((value - step).coerceAtLeast(range.first)) },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = null, tint = Palette.TextPrimary, modifier = Modifier.size(16.dp))
            }
            Text(
                text = "$value",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            IconButton(
                onClick = { onValueChange((value + step).coerceAtMost(range.last)) },
                modifier = Modifier.size(30.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = Palette.TextPrimary, modifier = Modifier.size(16.dp))
            }
        }
    }
}
