package com.chritter.healthvitals.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import com.chritter.healthvitals.data.WatchConnectionStatus
import com.chritter.healthvitals.model.SleepData
import com.chritter.healthvitals.model.StressMapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chritter.healthvitals.R
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.ErrorDescriber
import com.chritter.healthvitals.data.GdhGlucoseDatabase
import com.chritter.healthvitals.data.GlucoseUpdateNotifier
import com.chritter.healthvitals.data.SnapshotStore
import com.chritter.healthvitals.data.getReadinessLabel
import com.chritter.healthvitals.model.DashboardCardId
import com.chritter.healthvitals.model.GlucoseData
import com.chritter.healthvitals.model.GlucosePoint
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.GlucoseZoneMeta
import com.chritter.healthvitals.model.HeartRateData
import com.chritter.healthvitals.model.HeartRateZone
import com.chritter.healthvitals.model.HeartRateZoneCalculator
import com.chritter.healthvitals.model.HeartRateZoneResult
import com.chritter.healthvitals.model.SourceKind
import com.chritter.healthvitals.model.SourceTag
import com.chritter.healthvitals.model.TirStats
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.model.WeightPoint
import com.chritter.healthvitals.model.getZoneMeta
import com.chritter.healthvitals.model.AnalyticsWindow
import com.chritter.healthvitals.util.CgmSensorAgeInfo
import com.chritter.healthvitals.util.Format
import com.chritter.healthvitals.widget.WidgetUpdater
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.RectangleShape
import com.chritter.healthvitals.data.WatchVitalsState
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

enum class AppScreen { MAIN, SETTINGS }

enum class DashboardTab(val title: String) {
    OVERVIEW("Overview"),
    GLUCOSE("Glucose"),
    VITALS("Vitals"),
    ACTIVITY("Activity"),
    AI_INSIGHTS("AI Insights")
}

@Composable
fun DashboardScreen(activity: ComponentActivity) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val prefs = remember { AppPrefs(ctx) }

    val dashboardViewModel: DashboardViewModel = viewModel()
    val uiState by dashboardViewModel.uiState.collectAsState()
    val energyScoreState by dashboardViewModel.energyScoreState.collectAsState()

    LaunchedEffect(Unit) {
        dashboardViewModel.fetchEnergyScore()
    }

    var currentScreen by remember { mutableStateOf(AppScreen.MAIN) }
    var snapshot by remember { mutableStateOf(SnapshotStore(ctx).load()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val gdhDatabase = remember { GdhGlucoseDatabase.getInstance(ctx) }
    val reactiveSeries by gdhDatabase.observeAll().collectAsState(initial = emptyList())

    val displaySnapshot = remember(
        snapshot,
        reactiveSeries,
        uiState.isWatchOnWrist,
        uiState.liveHeartRate,
        uiState.watchLastUpdated
    ) {
        val hasLiveHr = uiState.liveHeartRate != null && uiState.liveHeartRate!! > 0
        val hasDbGlucose = reactiveSeries.isNotEmpty()
        if (!hasLiveHr && !hasDbGlucose) {
            snapshot
        } else {
            val baseSnap = snapshot ?: VitalsSnapshot(
                fetchedAtMs = System.currentTimeMillis(),
                glucose = null, heart = null, steps = null, sleep = null, spo2 = null, calories = null, weight = null, notes = emptyList()
            )
            val updatedHeart = if (hasLiveHr) {
                val currentHeart = baseSnap.heart
                if (currentHeart != null) {
                    currentHeart.copy(
                        latestBpm = uiState.liveHeartRate!!,
                        latestTimeMs = if (uiState.watchLastUpdated > 0L) uiState.watchLastUpdated.coerceAtLeast(currentHeart.latestTimeMs) else currentHeart.latestTimeMs
                    )
                } else {
                    HeartRateData(
                        latestBpm = uiState.liveHeartRate!!,
                        latestTimeMs = if (uiState.watchLastUpdated > 0L) uiState.watchLastUpdated else System.currentTimeMillis(),
                        avgBpm = uiState.liveHeartRate!!,
                        sampleCount = 1,
                        bars = emptyList(),
                        source = SourceTag(SourceKind.SAMSUNG, "Wear OS Live")
                    )
                }
            } else {
                baseSnap.heart
            }
            val updatedGlucose = if (hasDbGlucose) {
                GlucoseData(
                    series = reactiveSeries,
                    source = SourceTag(SourceKind.GLUCO_DATA_HANDLER, "de.michelinside.glucodatahandler")
                )
            } else {
                baseSnap.glucose
            }
            baseSnap.copy(heart = updatedHeart, glucose = updatedGlucose)
        }
    }

    // Persistent live heart rate zone state with 3 BPM anti-flicker hysteresis across tab switches.
    // Resets when userAgeYears changes (e.g., Birth Date updated in Personal Profile & AI Context).
    var previousHrZone by remember(uiState.userAgeYears) { mutableStateOf<HeartRateZone?>(null) }
    val hrZoneResult = remember(
        displaySnapshot?.heart?.latestBpm,
        displaySnapshot?.heart?.restingBpm,
        displaySnapshot?.heart?.weeklyResting,
        uiState.userAgeYears,
        previousHrZone
    ) {
        val hrData = displaySnapshot?.heart
        if (hrData != null && hrData.latestBpm > 0) {
            HeartRateZoneCalculator.evaluate(
                currentBpm = hrData.latestBpm.toDouble(),
                ageYears = uiState.userAgeYears,
                heart = hrData,
                previousZone = previousHrZone
            )
        } else {
            null
        }
    }
    LaunchedEffect(hrZoneResult?.zone) {
        if (hrZoneResult != null && hrZoneResult.zone != previousHrZone) {
            previousHrZone = hrZoneResult.zone
        }
    }

    var tirTimeframeHours by remember {
        mutableIntStateOf(AnalyticsWindow.fromHours(prefs.tirTimeframeHours).hours)
    }

    fun refresh() {
        scope.launch {
            busy = true
            try {
                dashboardViewModel.fetchEnergyScore()
                snapshot = WidgetUpdater.refreshAll(ctx)
            } catch (t: Throwable) {
                message = "Refresh failed: ${ErrorDescriber.describe(t)}"
            }
            busy = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refresh()
        dashboardViewModel.fetchEnergyScore()
    }

    LaunchedEffect(Unit) {
        GlucoseUpdateNotifier.updates.collect {
            snapshot = SnapshotStore(ctx).load()
        }
    }

    if (currentScreen == AppScreen.SETTINGS) {
        BackHandler {
            currentScreen = AppScreen.MAIN
            refresh()
        }
        SettingsScreen(
            activity = activity,
            onBackClick = {
                currentScreen = AppScreen.MAIN
                refresh()
            }
        )
        return
    }

    // Pager and scroll states for the 4 tabs
    val pagerState = rememberPagerState(initialPage = 0) { DashboardTab.entries.size }

    val overviewListState = rememberLazyListState()
    val glucoseListState = rememberLazyListState()
    val vitalsListState = rememberLazyListState()
    val activityListState = rememberLazyListState()

    val overviewActiveCards = listOf(DashboardCardId.LIVE_DATA)
    val glucoseActiveCards = listOf(DashboardCardId.BLOOD_GLUCOSE, DashboardCardId.GLUCOSE_ANALYTICS)
    val vitalsActiveCards = listOf(
        DashboardCardId.SLEEP_RECOVERY,
        DashboardCardId.HEART_RATE,
        DashboardCardId.LIVE_STRESS,
        DashboardCardId.SKIN_TEMP
    )
    val activityActiveCards = listOf(
        DashboardCardId.ACTIVITY_MOVEMENT,
        DashboardCardId.WEIGHT_TREND,
        DashboardCardId.ENERGY_SCORE
    )

    fun navigateToTabAndCard(targetTab: DashboardTab, targetCardId: DashboardCardId) {
        scope.launch {
            pagerState.animateScrollToPage(targetTab.ordinal)
            val targetState = when (targetTab) {
                DashboardTab.OVERVIEW -> overviewListState
                DashboardTab.GLUCOSE -> glucoseListState
                DashboardTab.VITALS -> vitalsListState
                DashboardTab.ACTIVITY -> activityListState
                DashboardTab.AI_INSIGHTS -> overviewListState
            }
            val targetIndex = when (targetTab) {
                DashboardTab.GLUCOSE -> if (targetCardId == DashboardCardId.GLUCOSE_ANALYTICS) 2 else 0
                DashboardTab.VITALS -> when (targetCardId) {
                    DashboardCardId.SLEEP_RECOVERY -> 0
                    DashboardCardId.HEART_RATE -> 1
                    DashboardCardId.LIVE_STRESS -> 2
                    DashboardCardId.SKIN_TEMP -> 3
                    else -> 0
                }
                DashboardTab.ACTIVITY -> when (targetCardId) {
                    DashboardCardId.ACTIVITY_MOVEMENT -> 0
                    DashboardCardId.WEIGHT_TREND -> 1
                    DashboardCardId.ENERGY_SCORE -> 2
                    else -> 0
                }
                else -> 0
            }
            targetState.animateScrollToItem(targetIndex)
        }
    }

    // Back button behavior on main screen: switch to Overview tab if currently on another tab
    BackHandler(enabled = pagerState.currentPage != 0) {
        scope.launch {
            pagerState.animateScrollToPage(0)
        }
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
            // Persistent Header Across All Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Chritters Health Vitals",
                    color = Palette.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )

                IconButton(
                    onClick = { currentScreen = AppScreen.SETTINGS },
                    modifier = Modifier.size(44.dp)
                ) {
                    GearIcon(color = Palette.TextPrimary, modifier = Modifier.size(26.dp))
                }
            }

            // 5-Tab Pager View
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { pageIndex ->
                val tab = DashboardTab.entries[pageIndex]

                if (tab == DashboardTab.AI_INSIGHTS) {
                    AiInsightsScreen(
                        displaySnapshot = displaySnapshot,
                        dashboardViewModel = dashboardViewModel,
                        prefs = prefs,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (tab == DashboardTab.OVERVIEW) {
                    val showSyncTimestamps = uiState.showSyncTimestamps
                    val updateTimeStr = displaySnapshot?.let { Format.timeSmart(it.fetchedAtMs) } ?: ""
                    val titleText = if (showSyncTimestamps && updateTimeStr.isNotEmpty()) {
                        "Live Data (updated $updateTimeStr)"
                    } else {
                        "Live Data"
                    }
                    val onNavigate = { targetCard: DashboardCardId ->
                        val targetTab = when (targetCard) {
                            DashboardCardId.BLOOD_GLUCOSE,
                            DashboardCardId.GLUCOSE_ANALYTICS -> DashboardTab.GLUCOSE

                            DashboardCardId.HEART_RATE,
                            DashboardCardId.LIVE_STRESS,
                            DashboardCardId.SKIN_TEMP,
                            DashboardCardId.SLEEP_RECOVERY -> DashboardTab.VITALS

                            DashboardCardId.ENERGY_SCORE,
                            DashboardCardId.ACTIVITY_MOVEMENT,
                            DashboardCardId.WEIGHT_TREND -> DashboardTab.ACTIVITY

                            else -> DashboardTab.OVERVIEW
                        }
                        navigateToTabAndCard(targetTab, targetCard)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
                    ) {
                        OneUICard(
                            title = titleText,
                            compactCardDensity = uiState.compactCardDensity,
                            showSyncTimestamps = showSyncTimestamps,
                            lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                        ) {
                            LiveDataSection(
                                snapshot = displaySnapshot,
                                energyScoreState = energyScoreState,
                                goalText = prefs.stepGoal.toString(),
                                useImperial = prefs.useImperial,
                                isWatchOnWrist = uiState.isWatchOnWrist,
                                uiState = uiState,
                                onNavigateToCard = onNavigate,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                } else {
                    val listState = when (tab) {
                        DashboardTab.GLUCOSE -> glucoseListState
                        DashboardTab.VITALS -> vitalsListState
                        DashboardTab.ACTIVITY -> activityListState
                        else -> overviewListState
                    }
                    val cardSpacing = if (uiState.compactCardDensity) 8.dp else 14.dp
                    var inAppGlucoseTimeframeHours by remember { mutableIntStateOf(24) }

                    val onNavigate = { targetCard: DashboardCardId ->
                        val targetTab = when (targetCard) {
                            DashboardCardId.BLOOD_GLUCOSE,
                            DashboardCardId.GLUCOSE_ANALYTICS -> DashboardTab.GLUCOSE

                            DashboardCardId.HEART_RATE,
                            DashboardCardId.LIVE_STRESS,
                            DashboardCardId.SKIN_TEMP,
                            DashboardCardId.SLEEP_RECOVERY -> DashboardTab.VITALS

                            DashboardCardId.ENERGY_SCORE,
                            DashboardCardId.ACTIVITY_MOVEMENT,
                            DashboardCardId.WEIGHT_TREND -> DashboardTab.ACTIVITY

                            else -> DashboardTab.OVERVIEW
                        }
                        navigateToTabAndCard(targetTab, targetCard)
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        when (tab) {
                            DashboardTab.GLUCOSE -> {
                                item(key = "blood_glucose_top") {
                                    BloodGlucoseCardPiece(
                                        position = CardPiecePosition.TOP,
                                        snapshot = snapshot,
                                        prefs = prefs,
                                        uiState = uiState,
                                        inAppGlucoseTimeframeHours = inAppGlucoseTimeframeHours,
                                        onSelectTimeframeHours = { inAppGlucoseTimeframeHours = it }
                                    )
                                }
                                item(key = "blood_glucose_bottom") {
                                    BloodGlucoseCardPiece(
                                        position = CardPiecePosition.BOTTOM,
                                        snapshot = snapshot,
                                        prefs = prefs,
                                        uiState = uiState,
                                        inAppGlucoseTimeframeHours = inAppGlucoseTimeframeHours,
                                        onSelectTimeframeHours = { inAppGlucoseTimeframeHours = it }
                                    )
                                }
                                item(key = "glucose_analytics_top") {
                                    Spacer(modifier = Modifier.height(cardSpacing))
                                    GlucoseAnalyticsCardPiece(
                                        position = CardPiecePosition.TOP,
                                        snapshot = displaySnapshot,
                                        timeframeHours = tirTimeframeHours,
                                        onSelectTimeframeHours = { tirTimeframeHours = it },
                                        thresholds = prefs.thresholds,
                                        useImperial = prefs.useImperial,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "glucose_analytics_middle") {
                                    GlucoseAnalyticsCardPiece(
                                        position = CardPiecePosition.MIDDLE,
                                        snapshot = displaySnapshot,
                                        timeframeHours = tirTimeframeHours,
                                        onSelectTimeframeHours = { tirTimeframeHours = it },
                                        thresholds = prefs.thresholds,
                                        useImperial = prefs.useImperial,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "glucose_analytics_bottom") {
                                    GlucoseAnalyticsCardPiece(
                                        position = CardPiecePosition.BOTTOM,
                                        snapshot = displaySnapshot,
                                        timeframeHours = tirTimeframeHours,
                                        onSelectTimeframeHours = { tirTimeframeHours = it },
                                        thresholds = prefs.thresholds,
                                        useImperial = prefs.useImperial,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                            }

                            DashboardTab.VITALS -> {
                                item(key = "sleep_recovery") {
                                    SleepRecoveryCard(
                                        snapshot = displaySnapshot,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.sleep?.endMs ?: displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "heart_rate") {
                                    Spacer(modifier = Modifier.height(cardSpacing))
                                    HeartRateCard(
                                        snapshot = displaySnapshot,
                                        isWatchOnWrist = uiState.isWatchOnWrist,
                                        userAgeYears = uiState.userAgeYears,
                                        zoneResult = hrZoneResult,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.heart?.latestTimeMs ?: displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "live_stress") {
                                    Spacer(modifier = Modifier.height(cardSpacing))
                                    LiveStressCard(uiState = uiState)
                                }
                                item(key = "skin_temp") {
                                    Spacer(modifier = Modifier.height(cardSpacing))
                                    SkinTempCard(
                                        uiState = uiState,
                                        onMeasureTemp = { dashboardViewModel.requestSkinTempMeasurement() }
                                    )
                                }
                            }

                            DashboardTab.ACTIVITY -> {
                                item(key = "activity_movement") {
                                    ActivityMovementCard(
                                        snapshot = displaySnapshot,
                                        stepGoal = prefs.stepGoal,
                                        useImperial = prefs.useImperial,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "weight_trend") {
                                    Spacer(modifier = Modifier.height(cardSpacing))
                                    WeightTrendCard(
                                        snapshot = displaySnapshot,
                                        useImperial = prefs.useImperial,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "energy_score_top") {
                                    Spacer(modifier = Modifier.height(cardSpacing))
                                    EnergyScoreChartCard(
                                        energyScoreState = energyScoreState,
                                        onRequestPermission = { dashboardViewModel.requestEnergyScoreAccess(activity) },
                                        position = CardPiecePosition.TOP,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                                item(key = "energy_score_bottom") {
                                    EnergyScoreChartCard(
                                        energyScoreState = energyScoreState,
                                        onRequestPermission = { dashboardViewModel.requestEnergyScoreAccess(activity) },
                                        position = CardPiecePosition.BOTTOM,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = uiState.showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    )
                                }
                            }

                            DashboardTab.OVERVIEW -> {
                                item(key = "live_data") {
                                    val showSyncTimestamps = uiState.showSyncTimestamps
                                    val updateTimeStr = displaySnapshot?.let { Format.timeSmart(it.fetchedAtMs) } ?: ""
                                    val titleText = if (showSyncTimestamps && updateTimeStr.isNotEmpty()) {
                                        "Live Data (updated $updateTimeStr)"
                                    } else {
                                        "Live Data"
                                    }
                                    OneUICard(
                                        title = titleText,
                                        compactCardDensity = uiState.compactCardDensity,
                                        showSyncTimestamps = showSyncTimestamps,
                                        lastSyncedAtMs = displaySnapshot?.fetchedAtMs
                                    ) {
                                        LiveDataSection(
                                            snapshot = displaySnapshot,
                                            energyScoreState = energyScoreState,
                                            goalText = prefs.stepGoal.toString(),
                                            useImperial = prefs.useImperial,
                                            isWatchOnWrist = uiState.isWatchOnWrist,
                                            uiState = uiState,
                                            onNavigateToCard = onNavigate,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }

                            else -> {}
                        }
                    }
                }
            }

            // Sticky Bottom Navigation Bar Matching Dark AMOLED Theme
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Palette.BgOuter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider(thickness = 1.dp, color = Color(0xFF1C1C1E))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DashboardTab.entries.forEach { tab ->
                            val selected = pagerState.currentPage == tab.ordinal
                            val activeColor = when (tab) {
                                DashboardTab.OVERVIEW -> Color.White
                                DashboardTab.GLUCOSE -> Palette.Green
                                DashboardTab.VITALS -> Palette.Coral
                                DashboardTab.ACTIVITY -> Palette.Steps
                                DashboardTab.AI_INSIGHTS -> Color.White
                            }
                            val iconColor = if (selected) activeColor else Palette.TextSecondary
                            val textColor = if (selected) Color.White else Palette.TextSecondary

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        scope.launch {
                                            pagerState.animateScrollToPage(tab.ordinal)
                                        }
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                when (tab) {
                                    DashboardTab.OVERVIEW -> OverviewTabIcon(color = iconColor, modifier = Modifier.size(26.dp))
                                    DashboardTab.GLUCOSE -> GlucoseIcon(color = iconColor, modifier = Modifier.size(26.dp))
                                    DashboardTab.VITALS -> HeartIcon(color = iconColor, modifier = Modifier.size(26.dp))
                                    DashboardTab.ACTIVITY -> StepsIcon(color = iconColor, modifier = Modifier.size(26.dp))
                                    DashboardTab.AI_INSIGHTS -> AiInsightsIcon(color = iconColor, modifier = Modifier.size(26.dp))
                                }
                                Text(
                                    text = tab.title,
                                    color = textColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BloodGlucoseCardPiece(
    position: CardPiecePosition,
    snapshot: VitalsSnapshot?,
    prefs: AppPrefs,
    uiState: DashboardUiState,
    inAppGlucoseTimeframeHours: Int,
    onSelectTimeframeHours: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val thresholds = prefs.thresholds
    val glucoseData = snapshot?.glucose
    val latestGlucose = glucoseData?.latest()
    val meta = latestGlucose?.let { getZoneMeta(it.mgdl, thresholds) }
    val latestValStr = latestGlucose?.let { Format.glucoseValue(it.mgdl, prefs.useImperial) } ?: "--"
    val unitStr = Format.glucoseUnit(prefs.useImperial)
    val sensorAgeInfo = remember(prefs.cgmSensorStartTimeMs) { Format.cgmSensorAge(prefs.cgmSensorStartTimeMs) }

    val showHeader = position == CardPiecePosition.FULL || position == CardPiecePosition.TOP
    val showBody = position == CardPiecePosition.FULL || position == CardPiecePosition.BOTTOM

    OneUICardPiece(
        position = position,
        title = if (showHeader) "Blood Glucose" else null,
        titleIcon = if (showHeader) {
            { GlucoseIcon(color = Palette.Glucose, modifier = Modifier.size(20.dp)) }
        } else null,
        compactCardDensity = uiState.compactCardDensity,
        showSyncTimestamps = if (showBody) uiState.showSyncTimestamps else false,
        lastSyncedAtMs = latestGlucose?.timeMs ?: snapshot?.fetchedAtMs,
        modifier = modifier,
        headerBadge = if (showHeader) {
            { SensorAgePillBadge(sensorAgeInfo = sensorAgeInfo) }
        } else null
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showHeader) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = latestValStr,
                            color = Palette.TextPrimary,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = unitStr,
                            color = Palette.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = glucoseData?.trendArrow() ?: "→",
                            color = meta?.color ?: Palette.Green,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }

                    if (meta != null) {
                        Box(
                            modifier = Modifier
                                .background(meta.badgeBg, RoundedCornerShape(50))
                                .border(1.dp, meta.badgeBorder, RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(meta.color, CircleShape)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = meta.label,
                                    color = meta.color,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Timeframe selector row: 3h, 6h, 12h, 24h
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(3 to "3h", 6 to "6h", 12 to "12h", 24 to "24h").forEach { (hrs, label) ->
                        val selected = inAppGlucoseTimeframeHours == hrs
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) MaterialTheme.colorScheme.primary else Palette.PillUnselectedBg)
                                .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else Color(0xFF3A3A40), RoundedCornerShape(50))
                                .clickable { onSelectTimeframeHours(hrs) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else Palette.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (showBody) {
                // Full Libre 3 Style Chart
                val series = glucoseData?.series ?: emptyList()
                if (series.isNotEmpty()) {
                    var scrubbedPoint by remember(series, inAppGlucoseTimeframeHours) { mutableStateOf<GlucosePoint?>(null) }
                    val maxPointMs = series.maxOfOrNull { it.timeMs } ?: 0L
                    val fetchedMs = snapshot?.fetchedAtMs ?: 0L
                    val endMs = maxOf(fetchedMs, maxPointMs).let { if (it > 0L) it else System.currentTimeMillis() }
                    val isScrubbing = scrubbedPoint != null

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    ) {
                        val density = LocalContext.current.resources.displayMetrics.density

                        GlucoseLineChartCanvas(
                            series = series,
                            inAppGlucoseTimeframeHours = inAppGlucoseTimeframeHours,
                            thresholds = thresholds,
                            maxGlucose = prefs.graphMaxGlucose,
                            endMs = endMs,
                            isScrubbing = isScrubbing,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Interactive Touch Scrubbing Overlay
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(series, inAppGlucoseTimeframeHours, endMs) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()

                                        fun updateScrub(posX: Float) {
                                            val startMs = endMs - inAppGlucoseTimeframeHours * 3_600_000L
                                            val validPts = series.filter { it.timeMs in startMs..endMs }.sortedBy { it.timeMs }
                                            if (validPts.isNotEmpty()) {
                                                val padLeft = 24f * density
                                                val padRight = 44f * density
                                                val plotW = (size.width - padLeft - padRight).coerceAtLeast(10f)
                                                val fraction = ((posX - padLeft) / plotW).coerceIn(0f, 1f)
                                                val targetMs = startMs + (fraction * (endMs - startMs)).toLong()
                                                scrubbedPoint = validPts.minByOrNull { abs(it.timeMs - targetMs) }
                                            }
                                        }

                                        updateScrub(down.position.x)

                                        do {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull() ?: break
                                            if (change.pressed) {
                                                change.consume()
                                                updateScrub(change.position.x)
                                            }
                                        } while (event.changes.any { it.pressed })

                                        scrubbedPoint = null
                                    }
                                }
                        ) {
                            val pt = scrubbedPoint ?: return@Canvas

                            val wPx = size.width
                            val hPx = size.height
                            val startMs = endMs - inAppGlucoseTimeframeHours * 3_600_000L
                            val padLeft = 24f * density
                            val padRight = 44f * density
                            val padTop = 14f * density
                            val padBottom = 26f * density
                            val plotW = (wPx - padLeft - padRight).coerceAtLeast(10f)
                            val plotH = (hPx - padTop - padBottom).coerceAtLeast(10f)

                            val duration = (endMs - startMs).coerceAtLeast(1L)
                            val timeFraction = ((pt.timeMs - startMs).toFloat() / duration).coerceIn(0f, 1f)
                            val ptX = padLeft + timeFraction * plotW

                            val yMin = 40f
                            val yMax = max(prefs.graphMaxGlucose, 200f)
                            val valFraction = (pt.mgdl.coerceIn(yMin, yMax) - yMin) / (yMax - yMin)
                            val ptY = padTop + plotH * (1f - valFraction)

                            // 1. Vertical white scrub line
                            drawLine(
                                color = Color.White.copy(alpha = 0.85f),
                                start = Offset(ptX, padTop),
                                end = Offset(ptX, padTop + plotH),
                                strokeWidth = 1.5.dp.toPx()
                            )

                            // 2. Highlighted dot on glucose curve
                            val zoneMeta = getZoneMeta(pt.mgdl, thresholds)
                            drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(ptX, ptY))
                            drawCircle(color = zoneMeta.color, radius = 4.dp.toPx(), center = Offset(ptX, ptY))

                            // 3. Floating reading badge above line
                            val readingText = Format.glucose(pt.mgdl, prefs.useImperial)
                            val badgePaint = Paint().apply {
                                isAntiAlias = true
                                textSize = 12.sp.toPx()
                                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                                color = android.graphics.Color.WHITE
                                textAlign = Paint.Align.CENTER
                            }

                            val textWidth = badgePaint.measureText(readingText)
                            val badgePadH = 8.dp.toPx()
                            val badgeW = textWidth + badgePadH * 2
                            val badgeH = 22.dp.toPx()

                            val clampedBadgeX = ptX.coerceIn(padLeft + badgeW / 2f, size.width - padRight - badgeW / 2f)
                            val badgeTop = (padTop - 2.dp.toPx()).coerceAtLeast(2.dp.toPx())

                            drawRoundRect(
                                color = Color(0xFF1E2025),
                                topLeft = Offset(clampedBadgeX - badgeW / 2f, badgeTop),
                                size = Size(badgeW, badgeH),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                            )
                            drawRoundRect(
                                color = zoneMeta.color,
                                topLeft = Offset(clampedBadgeX - badgeW / 2f, badgeTop),
                                size = Size(badgeW, badgeH),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                style = Stroke(width = 1.dp.toPx())
                            )

                            val fontMetrics = badgePaint.fontMetrics
                            val textY = badgeTop + badgeH / 2f - (fontMetrics.ascent + fontMetrics.descent) / 2f
                            drawContext.canvas.nativeCanvas.drawText(readingText, clampedBadgeX, textY, badgePaint)

                            // 4. Timestamp at bottom
                            val timeStr = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
                                .format(Instant.ofEpochMilli(pt.timeMs).atZone(ZoneId.systemDefault()))
                                .lowercase(Locale.US)

                            val timePaint = Paint().apply {
                                isAntiAlias = true
                                textSize = 11.sp.toPx()
                                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                                color = android.graphics.Color.WHITE
                                textAlign = Paint.Align.CENTER
                            }
                            val timeWidth = timePaint.measureText(timeStr)
                            val clampedTimeX = ptX.coerceIn(timeWidth / 2f + 4.dp.toPx(), size.width - timeWidth / 2f - 4.dp.toPx())
                            val timeY = padTop + plotH + 18.dp.toPx()
                            drawContext.canvas.nativeCanvas.drawText(timeStr, clampedTimeX, timeY, timePaint)
                        }
                    }
                } else {
                    Text(
                        text = "No glucose readings available",
                        color = Palette.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }
}

// ---- CARD: GLUCOSE ANALYTICS (TIME IN RANGE & GLUCOSE INSIGHTS) ----------------------------
@Composable
private fun GlucoseAnalyticsCardPiece(
    position: CardPiecePosition,
    snapshot: VitalsSnapshot?,
    timeframeHours: Int,
    onSelectTimeframeHours: (Int) -> Unit,
    thresholds: GlucoseThresholds,
    useImperial: Boolean,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null,
    modifier: Modifier = Modifier
) {
    val effectiveHours = AnalyticsWindow.fromHours(timeframeHours).hours
    val tirStats = remember(snapshot?.glucose, thresholds, effectiveHours) {
        snapshot?.glucose?.calculateTirStats(thresholds, effectiveHours) ?: TirStats.EMPTY
    }
    val insights = remember(snapshot?.glucose, effectiveHours) {
        snapshot?.glucose?.calculateInsights(effectiveHours)
    }
    val unitStr = Format.glucoseUnit(useImperial)

    val showHeader = position == CardPiecePosition.FULL || position == CardPiecePosition.TOP
    val showMiddle = position == CardPiecePosition.FULL || position == CardPiecePosition.MIDDLE
    val showBottom = position == CardPiecePosition.FULL || position == CardPiecePosition.BOTTOM

    OneUICardPiece(
        position = position,
        title = if (showHeader) "Time in Range & Glucose Insights" else null,
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = if (showBottom) showSyncTimestamps else false,
        lastSyncedAtMs = lastSyncedAtMs,
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showHeader) {
                // Target Range & In Target Percentage
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Target ${thresholds.targetLow.toInt()}–${thresholds.targetHigh.toInt()} $unitStr",
                            color = Palette.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = if (tirStats.isEmpty) "--%" else "${tirStats.inRangePct}%",
                            color = Palette.ZoneGreen,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "In target",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }

                // Timeframe Selector Buttons (7d, 14d, 30d, 90d)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(168 to "7d", 336 to "14d", 720 to "30d", 2160 to "90d").forEach { (hrs, label) ->
                        val selected = effectiveHours == hrs
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) MaterialTheme.colorScheme.primary else Palette.PillUnselectedBg)
                                .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else Color(0xFF3A3A40), RoundedCornerShape(50))
                                .clickable { onSelectTimeframeHours(hrs) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else Palette.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Stacked 5-Segment Progress Bar
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(50))
                ) {
                    val w = size.width
                    val h = size.height
                    val gap = 2.dp.toPx()

                    drawRect(color = Color(0xFF222226))

                    val segments = listOf(
                        tirStats.veryHighPct.toFloat() to Palette.ZoneRed,
                        tirStats.highPct.toFloat() to Palette.ZoneAmber,
                        tirStats.inRangePct.toFloat() to Palette.ZoneGreen,
                        tirStats.lowPct.toFloat() to Palette.ZoneYellow,
                        tirStats.urgentLowPct.toFloat() to Palette.ZoneRed
                    )

                    var curX = 0f
                    for ((pct, color) in segments) {
                        if (pct > 0f) {
                            val segW = (w * (pct / 100f)).coerceAtLeast(1f)
                            val drawW = (segW - gap).coerceAtLeast(1f)
                            drawRect(
                                color = color,
                                topLeft = Offset(curX, 0f),
                                size = Size(drawW, h)
                            )
                            curX += segW
                        }
                    }
                }
            }

            if (showMiddle) {
                // 5 Zone Rows
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InAppZoneRow(Palette.ZoneRed, "Very High", "> ${thresholds.veryHigh.toInt()} $unitStr", "${tirStats.veryHighPct}%")
                    InAppZoneRow(Palette.ZoneAmber, "Elevated", "${thresholds.targetHigh.toInt()}–${thresholds.veryHigh.toInt()} $unitStr", "${tirStats.highPct}%")
                    InAppZoneRow(Palette.ZoneGreen, "In Range", "${thresholds.targetLow.toInt()}–${thresholds.targetHigh.toInt()} $unitStr", "${tirStats.inRangePct}%")
                    InAppZoneRow(Palette.ZoneYellow, "Low Warning", "${thresholds.urgentLow.toInt()}–${thresholds.targetLow.toInt()} $unitStr", "${tirStats.lowPct}%")
                    InAppZoneRow(Palette.ZoneRed, "Urgent Low", "< ${thresholds.urgentLow.toInt()} $unitStr", "${tirStats.urgentLowPct}%")
                }
            }

            if (showBottom) {
                // 6 Summary Metrics: Two 3-column rows of rounded dark sub-cards
                val hasData = insights != null && !insights.isEmpty

                val avgValStr = if (hasData) Format.glucoseValue(insights.avgMgdl, useImperial) else "--"
                val gmiValStr = if (hasData) String.format(Locale.US, "%.1f", insights.gmi) else "--"
                val cvValStr = if (hasData) String.format(Locale.US, "%.1f%%", insights.cvPct) else "--"
                val lowestValStr = if (hasData) Format.glucoseValue(insights.lowestMgdl, useImperial) else "--"
                val highestValStr = if (hasData) Format.glucoseValue(insights.highestMgdl, useImperial) else "--"
                val stdDevValStr = if (hasData) Format.glucoseValue(insights.stdDevMgdl, useImperial) else "--"

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InAppMiniTile(
                            modifier = Modifier.weight(1f),
                            label = "Average",
                            valStr = avgValStr,
                            unitStr = if (hasData) unitStr else ""
                        )
                        InAppMiniTile(
                            modifier = Modifier.weight(1f),
                            label = "GMI (est. A1c)",
                            valStr = gmiValStr,
                            unitStr = if (hasData) "%" else ""
                        )
                        InAppMiniTile(
                            modifier = Modifier.weight(1f),
                            label = "Variability",
                            valStr = cvValStr,
                            unitStr = "",
                            statusStr = if (hasData) (if (insights.isStable) "Stable" else "High") else null,
                            statusColor = if (hasData) (if (insights.isStable) Palette.ZoneGreen else Palette.ZoneAmber) else null
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InAppMiniTile(
                            modifier = Modifier.weight(1f),
                            label = "Lowest",
                            valStr = lowestValStr,
                            unitStr = if (hasData) unitStr else ""
                        )
                        InAppMiniTile(
                            modifier = Modifier.weight(1f),
                            label = "Highest",
                            valStr = highestValStr,
                            unitStr = if (hasData) unitStr else ""
                        )
                        InAppMiniTile(
                            modifier = Modifier.weight(1f),
                            label = "Std Dev",
                            valStr = stdDevValStr,
                            unitStr = if (hasData) unitStr else ""
                        )
                    }
                }
            }
        }
    }
}




// ---- CARD: GLUCOSE ANALYTICS (TIME IN RANGE & GLUCOSE INSIGHTS) ----------------------------


// ---- NEW CARD 2: SLEEP & RECOVERY ------------------------------------------------------------
@Composable
private fun SleepRecoveryCard(
    snapshot: VitalsSnapshot?,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null
) {
    val sleep = snapshot?.sleep

    // Durations and Stage fallback matching LiveDataSection logic
    val defaultLightMin = 163L // 2h 43m
    val defaultDeepMin = 103L  // 1h 43m
    val defaultRemMin = 127L   // 2h 7m
    val defaultAwakeMin = 27L  // 27m

    val hasStages = sleep != null && sleep.hasStages && (sleep.lightMin + sleep.deepMin + sleep.remMin) > 0
    val lightMin = if (hasStages) sleep.lightMin else defaultLightMin
    val deepMin = if (hasStages) sleep.deepMin else defaultDeepMin
    val remMin = if (hasStages) sleep.remMin else defaultRemMin

    val rawTotalBedMin = sleep?.totalBedMin ?: (lightMin + deepMin + remMin + defaultAwakeMin)
    val rawAsleepMin = sleep?.asleepMin ?: (lightMin + deepMin + remMin)

    val awakeMin = if (sleep != null && sleep.awakeMin > 0) {
        sleep.awakeMin
    } else {
        (rawTotalBedMin - (lightMin + deepMin + remMin)).coerceAtLeast(0L)
    }

    val totalMin = (deepMin + lightMin + remMin + awakeMin).toFloat().coerceAtLeast(1f)
    val deepRatio = deepMin / totalMin
    val lightRatio = lightMin / totalMin
    val remRatio = remMin / totalMin
    val awakeRatio = awakeMin / totalMin

    val qualityLabel = sleep?.qualityLabel() ?: run {
        val score = when {
            rawAsleepMin in 420..540 -> 85
            rawAsleepMin in 360..419 -> 75
            else -> 70
        }
        "$score ${SleepData.tierLabel(score)}"
    }

    OneUICard(
        title = "Sleep & Recovery",
        titleIcon = { SleepIcon(color = Palette.Sleep, modifier = Modifier.size(20.dp)) },
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = showSyncTimestamps,
        lastSyncedAtMs = lastSyncedAtMs,
        headerBadge = {
            Box(
                modifier = Modifier
                    .background(Palette.BlueBadgeBg, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "● $qualityLabel",
                    color = Palette.Blue,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Primary Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text("Total Sleep", color = Palette.TextSecondary, fontSize = 12.sp)
                    Text(Format.duration(rawAsleepMin), color = Palette.Blue, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
                val windowStr = if (sleep != null && sleep.startMs > 0 && sleep.endMs > 0) {
                    "${Format.time(sleep.startMs)} – ${Format.time(sleep.endMs)}"
                } else {
                    "11:15 PM – 6:45 AM"
                }
                Text(windowStr, color = Palette.TextSecondary, fontSize = 12.5.sp)
            }

            // Segmented Stage Bar: Deep (#5E5CE6), Light (#38BDF8), REM (#2DD4BF), Awake (#F59E0B)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.PillUnselectedBg)
            ) {
                if (deepRatio > 0f) Box(modifier = Modifier.weight(deepRatio.coerceAtLeast(0.001f)).fillMaxHeight().background(Color(0xFF5E5CE6)))
                if (lightRatio > 0f) Box(modifier = Modifier.weight(lightRatio.coerceAtLeast(0.001f)).fillMaxHeight().background(Color(0xFF38BDF8)))
                if (remRatio > 0f) Box(modifier = Modifier.weight(remRatio.coerceAtLeast(0.001f)).fillMaxHeight().background(Color(0xFF2DD4BF)))
                if (awakeRatio > 0f) Box(modifier = Modifier.weight(awakeRatio.coerceAtLeast(0.001f)).fillMaxHeight().background(Color(0xFFF59E0B)))
            }

            // 2x2 Breakdown Grid matching exact colors
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    SleepStageDotItem(Modifier.weight(1f), Color(0xFF5E5CE6), "Deep", Format.duration(deepMin), (deepRatio * 100).toInt())
                    SleepStageDotItem(Modifier.weight(1f), Color(0xFF38BDF8), "Light", Format.duration(lightMin), (lightRatio * 100).toInt())
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    SleepStageDotItem(Modifier.weight(1f), Color(0xFF2DD4BF), "REM", Format.duration(remMin), (remRatio * 100).toInt())
                    SleepStageDotItem(Modifier.weight(1f), Color(0xFFF59E0B), "Awake", Format.duration(awakeMin), (awakeRatio * 100).toInt())
                }
            }

            // Footer Divider Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val hrStr = sleep?.sleepingHr?.let { "$it bpm" } ?: "58 bpm"
                val spo2Str = sleep?.minSpo2?.let { "${it.toInt()}%" } ?: "95%"
                Text("Sleeping HR: $hrStr", color = Palette.TextSecondary, fontSize = 12.sp)
                Text("Min SpO2: $spo2Str", color = Palette.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SleepStageDotItem(
    modifier: Modifier,
    color: Color,
    label: String,
    durStr: String,
    pct: Int
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Spacer(modifier = Modifier.width(6.dp))
        Text("$label: $durStr ($pct%)", color = Palette.TextPrimary, fontSize = 12.sp, maxLines = 1)
    }
}

// ---- NEW CARD 3: HEART RATE -------------------------------------------------------------------
@Composable
private fun EcgWaveformSparkline(
    isLive: Boolean,
    bpm: Int,
    modifier: Modifier = Modifier
) {
    val targetBpm = bpm.coerceIn(40, 200).toFloat()

    // Smoothly interpolate BPM changes so the wave speeds up/slows down naturally
    val animatedBpm by animateFloatAsState(
        targetValue = targetBpm,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "smooth_bpm"
    )

    // Continuous phase accumulator (0f..1f) that never resets when BPM changes
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isLive) {
        if (!isLive) {
            phase = 0f
            return@LaunchedEffect
        }
        var lastFrameNanos = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { frameTimeNanos ->
                val dtSeconds = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                lastFrameNanos = frameTimeNanos

                val beatsPerSecond = animatedBpm / 60f
                phase = (phase + dtSeconds * beatsPerSecond) % 1f
            }
        }
    }

    // Flash glow sharply when the R-spike passes (around phase 0.39)
    val distFromSpike = abs(((phase - 0.39f + 1.5f) % 1f) - 0.5f)
    val spikeFlash = if (isLive) {
        (1f - (distFromSpike / 0.15f).coerceIn(0f, 1f)).pow(2)
    } else {
        0f
    }

    val waveColor = if (isLive) Palette.Coral else Palette.Coral.copy(alpha = 0.35f)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val centerY = h / 2f

        if (!isLive) {
            // Flatline across the monitor when the watch is off-wrist
            drawLine(
                color = waveColor.copy(alpha = 0.4f),
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            return@Canvas
        }

        val amplitude = h * 0.38f

        // Real monitor physics: constant horizontal sweep speed (e.g., 75dp/sec)
        // Faster BPM = shorter distance between spikes; Slower BPM = wider flatline
        val sweepSpeedPxPerSec = 75.dp.toPx()
        val beatsPerSec = animatedBpm / 60f
        val cycleWidth = (sweepSpeedPxPerSec / beatsPerSec).coerceAtLeast(36.dp.toPx())

        // Keep the PQRST complex a fixed physical width (~45dp) so spikes don't stretch
        val complexWidthPx = 45.dp.toPx().coerceAtMost(cycleWidth * 0.85f)
        val complexRatio = complexWidthPx / cycleWidth

        fun ecgY(relX: Float): Float {
            val x = (relX % 1f + 1f) % 1f
            if (x > complexRatio) return 0f // Flat TP baseline segment

            // Normalize x into 0..1 within the PQRST complex itself
            val cx = x / complexRatio
            return when {
                cx < 0.10f -> 0f
                cx < 0.25f -> { // P wave
                    val pProgress = (cx - 0.10f) / 0.15f
                    -sin(pProgress * Math.PI).toFloat() * 0.20f
                }
                cx < 0.35f -> 0f
                cx < 0.42f -> { // Q wave
                    val qProgress = (cx - 0.35f) / 0.07f
                    sin(qProgress * Math.PI).toFloat() * 0.15f
                }
                cx < 0.52f -> { // R spike
                    val rProgress = (cx - 0.42f) / 0.10f
                    -sin(rProgress * Math.PI).toFloat() * 1.0f
                }
                cx < 0.60f -> { // S wave
                    val sProgress = (cx - 0.52f) / 0.08f
                    sin(sProgress * Math.PI).toFloat() * 0.45f
                }
                cx < 0.70f -> 0f
                else -> { // T wave
                    val tProgress = (cx - 0.70f) / 0.30f
                    -sin(tProgress * Math.PI).toFloat() * 0.30f
                }
            }
        }

        val stepPx = 1.5.dp.toPx()
        val path = Path()
        var first = true

        val shiftX = phase * cycleWidth

        var xPx = 0f
        while (xPx <= w) {
            val relX = (xPx + shiftX) / cycleWidth
            val yNorm = ecgY(relX)
            val yPx = centerY + yNorm * amplitude

            if (first) {
                path.moveTo(xPx, yPx)
                first = false
            } else {
                path.lineTo(xPx, yPx)
            }
            xPx += stepPx
        }

        // Outer glow intensifies on each R-wave beat
        drawPath(
            path = path,
            color = waveColor.copy(alpha = 0.18f + 0.32f * spikeFlash),
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        drawPath(
            path = path,
            color = waveColor.copy(alpha = 0.75f + 0.25f * spikeFlash),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun HeartRateCard(
    snapshot: VitalsSnapshot?,
    isWatchOnWrist: Boolean = true,
    userAgeYears: Int? = null,
    zoneResult: HeartRateZoneResult? = null,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null
) {
    val hr = snapshot?.heart

    OneUICard(
        title = "Heart Rate",
        titleIcon = {
            Icon(
                painter = painterResource(id = R.drawable.ic_heart_pulse),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(22.dp)
            )
        },
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = showSyncTimestamps,
        lastSyncedAtMs = lastSyncedAtMs,
        headerBadge = {
            if (isWatchOnWrist && hr != null && hr.latestBpm > 0) {
                val infiniteTransition = rememberInfiniteTransition(label = "live_badge_pulse")
                val pulseAlpha by infiniteTransition.animateFloat(
                    initialValue = 0.4f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(800, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "pulse_alpha"
                )
                Box(
                    modifier = Modifier
                        .background(Palette.GreenBadgeBg, RoundedCornerShape(50))
                        .border(1.dp, Palette.ZoneGreen.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .graphicsLayer { alpha = pulseAlpha }
                                .background(Palette.ZoneGreen, CircleShape)
                        )
                        Text(
                            text = "Live",
                            color = Palette.ZoneGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            } else {
                val elapsedTimeStr = hr?.latestTimeMs?.takeIf { it > 0L }?.let { Format.relativeTime(it) }
                    ?: lastSyncedAtMs?.takeIf { it > 0L }?.let { Format.relativeTime(it) }
                val badgeText = if (!elapsedTimeStr.isNullOrEmpty()) "Off-Wrist • $elapsedTimeStr" else "Off-Wrist"
                Box(
                    modifier = Modifier
                        .background(Palette.RedBadgeBg, RoundedCornerShape(50))
                        .border(1.dp, Palette.Coral.copy(alpha = 0.3f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = badgeText,
                        color = Palette.Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (hr == null || hr.latestBpm <= 0) {
                Text("No heart rate reading available", color = Palette.TextSecondary, fontSize = 13.sp)
            } else {
                val isLive = isWatchOnWrist

                // 2. Hero Readout & Waveform Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left BPM Readout
                    Column(
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Text(
                            text = if (isLive) "Current" else "Last Reading",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "${hr.latestBpm} bpm",
                            color = Palette.Coral,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Center Animated ECG Waveform Sparkline
                    EcgWaveformSparkline(
                        isLive = isLive,
                        bpm = hr.latestBpm,
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .padding(horizontal = 6.dp)
                    )

                    // Right Range Readout
                    val min = hr.dailyMinBpm ?: hr.latestBpm
                    val max = hr.dailyMaxBpm ?: hr.latestBpm
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.padding(start = 6.dp)
                    ) {
                        Text("Range", color = Palette.TextSecondary, fontSize = 12.sp)
                        Text(
                            text = "$min – $max bpm",
                            color = Palette.TextSecondary,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // 3. Segmented Heart Rate Zone Bar (Tanaka HRmax + Karvonen HRR with 3 BPM Hysteresis)
                val resolvedZoneResult = zoneResult ?: HeartRateZoneCalculator.evaluate(
                    currentBpm = hr.latestBpm.toDouble(),
                    ageYears = userAgeYears,
                    heart = hr,
                    previousZone = null
                )
                val activeZone = resolvedZoneResult.zone
                val boundaries = resolvedZoneResult.boundaries
                val fraction = boundaries.progressFraction(
                    bpm = hr.latestBpm.toDouble(),
                    activeZone = activeZone
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // 4-Segment Horizontal Zone Pill Bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HeartRateZone.entries.forEach { zone ->
                            val isActive = zone == activeZone
                            val activeColor = Palette.Coral
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (isActive) activeColor.copy(alpha = 0.2f) else Palette.PillUnselectedBg
                                    )
                                    .border(
                                        width = if (isActive) 1.5.dp else 1.dp,
                                        color = if (isActive) activeColor else Palette.CardBorder,
                                        shape = RoundedCornerShape(50)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = zone.label,
                                    color = if (isActive) activeColor else Palette.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Track aligned 1:1 across the 4 dynamic zone segments with Sliding Indicator Dot
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Palette.PillUnselectedBg)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val segW = w / 4f

                            // Highlight active zone segment subtly so dot and pill align visually
                            drawRect(
                                color = Palette.Coral.copy(alpha = 0.18f),
                                topLeft = Offset(activeZone.index * segW, 0f),
                                size = Size(segW, h)
                            )

                            // Segment dividers aligned with the 4 pills above
                            for (i in 1..3) {
                                val divX = i * segW
                                drawLine(
                                    color = Palette.CardBorder,
                                    start = Offset(divX, 0f),
                                    end = Offset(divX, h),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }

                            val markerX = (w * fraction).coerceIn(6.dp.toPx(), w - 6.dp.toPx())
                            drawCircle(color = Palette.Coral, radius = h / 2f, center = Offset(markerX, h / 2f))
                            drawCircle(color = Color.White, radius = h / 3.5f, center = Offset(markerX, h / 2f))
                        }
                    }

                    // Labels below track: Rest <restingBpm>, Now <currentBpm>, Max <hrMax>
                    Box(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val restLabel = boundaries.restingBpm?.let { "Rest ${it.roundToInt()}" } ?: "Rest --"
                        Text(
                            text = restLabel,
                            color = Palette.TextSecondary,
                            fontSize = 10.5.sp,
                            modifier = Modifier.align(Alignment.CenterStart)
                        )

                        val bias = (fraction * 2f - 1f).coerceIn(-0.55f, 0.55f)
                        Text(
                            text = "Now ${hr.latestBpm}",
                            color = Palette.Coral,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(BiasAlignment(bias, 0f))
                        )

                        Text(
                            text = "Max ${boundaries.hrMaxBpm.roundToInt()}",
                            color = Palette.TextSecondary,
                            fontSize = 10.5.sp,
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }

                // 4. Bottom 7-Day Resting Trend
                if (!hr.weeklyResting.isNullOrEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("7-Day Resting Trend", color = Palette.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            val restingStr = hr.restingBpm?.let { "$it bpm" } ?: "-- bpm"
                            Text("Resting $restingStr", color = Palette.TextSecondary, fontSize = 11.5.sp)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            hr.weeklyResting.orEmpty().forEachIndexed { index, trend ->
                                val isToday = index == hr.weeklyResting.lastIndex
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .background(
                                                color = if (isToday) Palette.RedBadgeBg else Color.Transparent,
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = trend.dayLabel,
                                            color = if (isToday) Palette.Coral else Palette.TextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = trend.restingBpm?.toString() ?: "--",
                                        color = if (isToday) Palette.Coral else if (trend.restingBpm != null) Palette.TextPrimary else Palette.TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- NEW CARD 4: ACTIVITY & MOVEMENT ---------------------------------------------------------
@Composable
private fun ActivityMovementCard(
    snapshot: VitalsSnapshot?,
    stepGoal: Int,
    useImperial: Boolean,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null
) {
    val stepsData = snapshot?.steps
    val steps = stepsData?.total ?: 0L
    val distStr = Format.distance(steps, useImperial).ifEmpty { "0.0 mi" }
    val goal = stepGoal.toLong().coerceAtLeast(1000L)
    val progress = (steps.toFloat() / goal.toFloat()).coerceIn(0f, 1f)

    OneUICard(
        title = "Steps",
        titleIcon = { StepsIcon(color = Palette.Steps, modifier = Modifier.size(20.dp)) },
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = showSyncTimestamps,
        lastSyncedAtMs = lastSyncedAtMs,
        headerBadge = {
            val streak = stepsData?.streakDays ?: 0
            Box(
                modifier = Modifier
                    .background(Palette.StepsBadgeBg, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "🔥 $streak-Day Streak",
                    color = Palette.Steps,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Steps Progress
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text("Steps Today", color = Palette.TextSecondary, fontSize = 12.sp)
                    Text("${Format.int(steps)} / ${Format.int(goal)}", color = Palette.Steps, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                Text("$distStr (${(progress * 100).toInt()}%)", color = Palette.TextSecondary, fontSize = 12.5.sp)
            }

            // Steps Progress Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.Track)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress)
                        .clip(RoundedCornerShape(50))
                        .background(Palette.Steps)
                )
            }

            // 7-Day Goal Tracker with progress ring arcs (M T W T F S S)
            if (stepsData != null && !stepsData.weeklySteps.isNullOrEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("This Week's Step Goal Tracker", color = Palette.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        stepsData.weeklySteps.orEmpty().forEach { day ->
                            val dayPct = if (day.metGoal) 1f else (day.steps.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.size(28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val strokeW = 2.5.dp.toPx()
                                        val diameter = size.minDimension - strokeW
                                        val topLeft = Offset(strokeW / 2f, strokeW / 2f)
                                        val arcSize = Size(diameter, diameter)

                                        // 1. Subtle background ring track
                                        drawArc(
                                            color = Color(0xFF3A3A40),
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokeW)
                                        )

                                        // 2. Inner circle background
                                        drawCircle(
                                            color = if (day.metGoal) Palette.Steps else Palette.PillUnselectedBg,
                                            radius = (diameter / 2f - strokeW / 2f).coerceAtLeast(1f),
                                            center = center
                                        )

                                        // 3. Subtle progress ring arc around day's circle
                                        if (dayPct > 0f && !day.metGoal) {
                                            drawArc(
                                                color = Palette.Steps,
                                                startAngle = -90f,
                                                sweepAngle = 360f * dayPct,
                                                useCenter = false,
                                                topLeft = topLeft,
                                                size = arcSize,
                                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                                            )
                                        }
                                    }
                                    if (day.metGoal) {
                                        Text("✓", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(day.dayLabel, color = Palette.TextSecondary, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            // Footer Row: Calorie burn
            val actBurn = snapshot?.calories?.activeKcal?.toInt()?.let { Format.int(it) } ?: "--"
            val totBurn = snapshot?.calories?.totalKcal?.toInt()?.let { Format.int(it) } ?: "--"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Active Burn: $actBurn kcal", color = Palette.TextSecondary, fontSize = 12.sp)
                Text("Total Burn: $totBurn kcal", color = Palette.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

// ---- NEW CARD 5: WEIGHT TREND ----------------------------------------------------------------
@Composable
private fun WeightTrendCard(
    snapshot: VitalsSnapshot?,
    useImperial: Boolean,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null
) {
    val weightData = snapshot?.weight
    val deltaLbs = weightData?.delta30dLbs()

    val rawSeries = weightData?.series.orEmpty()
    val series = remember(rawSeries, weightData) {
        when {
            rawSeries.isNotEmpty() -> rawSeries.sortedBy { it.timeMs }
            weightData != null -> listOf(WeightPoint(weightData.timeMs, weightData.kg))
            else -> emptyList()
        }
    }

    OneUICard(
        title = "Weight",
        titleIcon = { WeightIcon(color = Palette.Weight, modifier = Modifier.size(20.dp)) },
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = showSyncTimestamps,
        lastSyncedAtMs = lastSyncedAtMs,
        headerBadge = {
            val deltaStr = when {
                weightData == null -> "● No Data"
                deltaLbs == null -> "● 30d Active"
                deltaLbs < 0f -> String.format(Locale.US, "● -%.1f lbs (30d)", abs(deltaLbs))
                else -> String.format(Locale.US, "● +%.1f lbs (30d)", deltaLbs)
            }
            Box(
                modifier = Modifier
                    .background(Palette.AmberBadgeBg, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = deltaStr,
                    color = Palette.Amber,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val displayLatestText = if (weightData != null) {
                val displayKg = if (series.isNotEmpty()) series.last().kg else weightData.kg
                Format.weight(displayKg, useImperial)
            } else {
                "--"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text("Current Weight", color = Palette.TextSecondary, fontSize = 12.sp)
                    Text(displayLatestText, color = Palette.Amber, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 30-Day Trend Chart with gridlines, axis labels, markers, and crisp badge
            if (series.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(Palette.PillUnselectedBg, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No weight readings in the last 30 days",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            } else {
                val pts = series.map { if (useImperial) it.lbs() else it.kg }
                val minVal = pts.minOrNull() ?: 0f
                val maxRaw = pts.maxOrNull() ?: 1f
                val maxVal = if (maxRaw <= minVal) minVal + 1f else maxRaw
                val midVal = (minVal + maxVal) / 2f

                val minMs = series.first().timeMs
                val maxMsRaw = series.last().timeMs
                val maxMs = if (maxMsRaw <= minMs) minMs + 1L else maxMsRaw
                val midMs = (minMs + maxMs) / 2L

                val zone = remember { ZoneId.systemDefault() }
                val today = LocalDate.now(zone)
                val lastDate = Instant.ofEpochMilli(series.last().timeMs).atZone(zone).toLocalDate()
                val dateFormat = remember { DateTimeFormatter.ofPattern("MMM d", Locale.US) }
                val startLabel = dateFormat.format(Instant.ofEpochMilli(minMs).atZone(zone))
                val midLabel = dateFormat.format(Instant.ofEpochMilli(midMs).atZone(zone))
                val endLabel = if (lastDate == today) "Today" else dateFormat.format(lastDate)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(Palette.PillUnselectedBg, RoundedCornerShape(12.dp))
                        .padding(6.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height

                        val padLeft = 12.dp.toPx()
                        val padRight = 48.dp.toPx()
                        val padTop = 22.dp.toPx()
                        val padBottom = 24.dp.toPx()

                        val plotW = (w - padLeft - padRight).coerceAtLeast(10f)
                        val plotH = (h - padTop - padBottom).coerceAtLeast(10f)

                        // 1. Subtle horizontal dashed gridlines (High, Midpoint, Low)
                        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        val yHigh = padTop
                        val yMid = padTop + plotH / 2f
                        val yLow = padTop + plotH

                        listOf(yHigh, yMid, yLow).forEach { y ->
                            drawLine(
                                color = Color.White.copy(alpha = 0.15f),
                                start = Offset(padLeft, y),
                                end = Offset(padLeft + plotW, y),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = dashEffect
                            )
                        }

                        // 2. Right-aligned Y-axis labels (30d High, Midpoint, 30d Low)
                        val yLabelPaint = Paint().apply {
                            isAntiAlias = true
                            textSize = 10.sp.toPx()
                            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                            color = android.graphics.Color.argb(180, 255, 255, 255)
                            textAlign = Paint.Align.RIGHT
                        }

                        val fontMetrics = yLabelPaint.fontMetrics
                        val textHalfHeight = (fontMetrics.ascent + fontMetrics.descent) / 2f
                        val labelX = padLeft + plotW + 42.dp.toPx()

                        drawContext.canvas.nativeCanvas.drawText(String.format(Locale.US, "%.1f", maxVal), labelX, yHigh - textHalfHeight, yLabelPaint)
                        drawContext.canvas.nativeCanvas.drawText(String.format(Locale.US, "%.1f", midVal), labelX, yMid - textHalfHeight, yLabelPaint)
                        drawContext.canvas.nativeCanvas.drawText(String.format(Locale.US, "%.1f", minVal), labelX, yLow - textHalfHeight, yLabelPaint)

                        // 3. Bottom X-axis date labels (actual reading range; "Today" only when latest is today)
                        val xLabelPaint = Paint().apply {
                            isAntiAlias = true
                            textSize = 9.5.sp.toPx()
                            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                            color = android.graphics.Color.argb(180, 255, 255, 255)
                        }

                        val yTextX = h - 4.dp.toPx()
                        if (series.size == 1) {
                            xLabelPaint.textAlign = Paint.Align.CENTER
                            drawContext.canvas.nativeCanvas.drawText(endLabel, padLeft + plotW / 2f, yTextX, xLabelPaint)
                        } else {
                            xLabelPaint.textAlign = Paint.Align.LEFT
                            drawContext.canvas.nativeCanvas.drawText(startLabel, padLeft, yTextX, xLabelPaint)

                            xLabelPaint.textAlign = Paint.Align.CENTER
                            drawContext.canvas.nativeCanvas.drawText(midLabel, padLeft + plotW / 2f, yTextX, xLabelPaint)

                            xLabelPaint.textAlign = Paint.Align.RIGHT
                            drawContext.canvas.nativeCanvas.drawText(endLabel, padLeft + plotW, yTextX, xLabelPaint)
                        }

                        // 4. Trend Line & Circular Markers
                        val path = Path()
                        val points = mutableListOf<Offset>()

                        series.forEachIndexed { i, pt ->
                            val ptVal = if (useImperial) pt.lbs() else pt.kg
                            val fracX = if (series.size == 1) {
                                0.5f
                            } else {
                                ((pt.timeMs - minMs).toFloat() / (maxMs - minMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
                            }
                            val fracY = if (series.size == 1) {
                                0.5f
                            } else {
                                ((ptVal - minVal) / (maxVal - minVal).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                            }

                            val x = padLeft + fracX * plotW
                            val y = padTop + plotH * (1f - fracY)

                            points.add(Offset(x, y))
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }

                        drawPath(
                            path = path,
                            color = Palette.Amber,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )

                        points.forEachIndexed { i, offset ->
                            if (i < points.size - 1) {
                                drawCircle(color = Palette.Amber, radius = 3.dp.toPx(), center = offset)
                                drawCircle(color = Color.White, radius = 1.5.dp.toPx(), center = offset)
                            }
                        }

                        // 5. Highlight final data point & crisp value label
                        val lastPt = points.last()
                        val lastVal = pts.last()
                        drawCircle(color = Color.White, radius = 5.dp.toPx(), center = lastPt)
                        drawCircle(color = Palette.Amber, radius = 3.5.dp.toPx(), center = lastPt)

                        val valStr = String.format(Locale.US, "%.1f", lastVal)
                        val badgePaint = Paint().apply {
                            isAntiAlias = true
                            textSize = 10.5.sp.toPx()
                            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                            color = android.graphics.Color.WHITE
                            textAlign = Paint.Align.CENTER
                        }

                        val badgeTextWidth = badgePaint.measureText(valStr)
                        val badgePadH = 6.dp.toPx()
                        val badgeW = badgeTextWidth + badgePadH * 2f
                        val badgeH = 18.dp.toPx()

                        val clampedBadgeX = lastPt.x.coerceIn(padLeft + badgeW / 2f, padLeft + plotW - badgeW / 2f)
                        val badgeTop = (lastPt.y - badgeH - 6.dp.toPx()).coerceAtLeast(padTop - 4.dp.toPx())

                        drawRoundRect(
                            color = Color(0xFF1E2025),
                            topLeft = Offset(clampedBadgeX - badgeW / 2f, badgeTop),
                            size = Size(badgeW, badgeH),
                            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                        )
                        drawRoundRect(
                            color = Palette.Amber,
                            topLeft = Offset(clampedBadgeX - badgeW / 2f, badgeTop),
                            size = Size(badgeW, badgeH),
                            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                            style = Stroke(width = 1.dp.toPx())
                        )

                        val badgeFontMetrics = badgePaint.fontMetrics
                        val textY = badgeTop + badgeH / 2f - (badgeFontMetrics.ascent + badgeFontMetrics.descent) / 2f
                        drawContext.canvas.nativeCanvas.drawText(valStr, clampedBadgeX, textY, badgePaint)
                    }
                }
            }

            // Footer Row: 30d High / Low
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val maxVal = if (weightData != null) {
                    Format.weight(weightData.max30dLbs() / 2.20462f, useImperial)
                } else {
                    "--"
                }
                val minVal = if (weightData != null) {
                    Format.weight(weightData.min30dLbs() / 2.20462f, useImperial)
                } else {
                    "--"
                }
                Text("30d High: $maxVal", color = Palette.TextSecondary, fontSize = 12.sp)
                Text("30d Low: $minVal", color = Palette.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun InAppZoneRow(color: Color, label: String, range: String, pct: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, color = Palette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.width(6.dp))
        Text(range, color = Palette.TextSecondary, fontSize = 12.sp)
        Spacer(modifier = Modifier.weight(1f))
        Text(pct, color = Palette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun InAppMiniTile(
    modifier: Modifier,
    label: String,
    valStr: String,
    unitStr: String,
    statusStr: String? = null,
    statusColor: Color? = null
) {
    Column(
        modifier = modifier
            .background(Color(0xFF1E2025), RoundedCornerShape(12.dp))
            .padding(vertical = 6.dp, horizontal = 8.dp)
    ) {
        Text(
            text = label,
            color = Palette.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = valStr,
                color = Palette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            if (!statusStr.isNullOrEmpty()) {
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = statusStr,
                    color = statusColor ?: Palette.TextSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 1.dp)
                )
            } else if (unitStr.isNotEmpty()) {
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = unitStr,
                    color = Palette.TextSecondary,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
        }
    }
}

enum class CardPiecePosition {
    FULL,
    TOP,
    MIDDLE,
    BOTTOM
}

@Composable
fun OneUICardPiece(
    position: CardPiecePosition = CardPiecePosition.FULL,
    title: String? = null,
    modifier: Modifier = Modifier,
    titleIcon: (@Composable () -> Unit)? = null,
    headerBadge: (@Composable () -> Unit)? = null,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val cornerRadius = 22.dp
    val shape = when (position) {
        CardPiecePosition.FULL -> RoundedCornerShape(cornerRadius)
        CardPiecePosition.TOP -> RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius, bottomStart = 0.dp, bottomEnd = 0.dp)
        CardPiecePosition.MIDDLE -> RoundedCornerShape(0.dp)
        CardPiecePosition.BOTTOM -> RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = cornerRadius, bottomEnd = cornerRadius)
    }

    val cardPadding = if (compactCardDensity) 12.dp else 18.dp
    val contentSpacing = if (compactCardDensity) 8.dp else 12.dp

    val topPadding = when (position) {
        CardPiecePosition.MIDDLE, CardPiecePosition.BOTTOM -> if (compactCardDensity) 6.dp else 10.dp
        else -> cardPadding
    }
    val bottomPadding = when (position) {
        CardPiecePosition.TOP, CardPiecePosition.MIDDLE -> if (compactCardDensity) 6.dp else 10.dp
        else -> cardPadding
    }

    val borderColor = Palette.CardBorder

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.Card)
            .drawBehind {
                val strokeW = 1.dp.toPx()
                val r = cornerRadius.toPx()
                val w = size.width
                val h = size.height

                when (position) {
                    CardPiecePosition.FULL -> {
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(strokeW / 2f, strokeW / 2f),
                            size = Size(w - strokeW, h - strokeW),
                            cornerRadius = CornerRadius(r, r),
                            style = Stroke(width = strokeW)
                        )
                    }
                    CardPiecePosition.TOP -> {
                        val path = Path().apply {
                            moveTo(0f, h)
                            lineTo(0f, r)
                            arcTo(
                                rect = Rect(0f, 0f, 2f * r, 2f * r),
                                startAngleDegrees = 180f,
                                sweepAngleDegrees = 90f,
                                forceMoveTo = false
                            )
                            lineTo(w - r, 0f)
                            arcTo(
                                rect = Rect(w - 2f * r, 0f, w, 2f * r),
                                startAngleDegrees = 270f,
                                sweepAngleDegrees = 90f,
                                forceMoveTo = false
                            )
                            lineTo(w, h)
                        }
                        drawPath(path = path, color = borderColor, style = Stroke(width = strokeW))
                    }
                    CardPiecePosition.MIDDLE -> {
                        drawLine(color = borderColor, start = Offset(strokeW / 2f, 0f), end = Offset(strokeW / 2f, h), strokeWidth = strokeW)
                        drawLine(color = borderColor, start = Offset(w - strokeW / 2f, 0f), end = Offset(w - strokeW / 2f, h), strokeWidth = strokeW)
                    }
                    CardPiecePosition.BOTTOM -> {
                        val path = Path().apply {
                            moveTo(0f, 0f)
                            lineTo(0f, h - r)
                            arcTo(
                                rect = Rect(0f, h - 2f * r, 2f * r, h),
                                startAngleDegrees = 180f,
                                sweepAngleDegrees = -90f,
                                forceMoveTo = false
                            )
                            lineTo(w - r, h)
                            arcTo(
                                rect = Rect(w - 2f * r, h - 2f * r, w, h),
                                startAngleDegrees = 90f,
                                sweepAngleDegrees = -90f,
                                forceMoveTo = false
                            )
                            lineTo(w, 0f)
                        }
                        drawPath(path = path, color = borderColor, style = Stroke(width = strokeW))
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = cardPadding, end = cardPadding, top = topPadding, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(contentSpacing)
        ) {
            if (title != null || titleIcon != null || headerBadge != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        titleIcon?.invoke()
                        if (titleIcon != null && title != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        if (title != null) {
                            Text(
                                text = title,
                                color = Palette.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    headerBadge?.invoke()
                }
            }
            content()
            if (showSyncTimestamps && lastSyncedAtMs != null && lastSyncedAtMs > 0L) {
                val syncTimeStr = Format.relativeTime(lastSyncedAtMs)
                Text(
                    text = "Last sync $syncTimeStr",
                    color = Palette.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun OneUICard(
    title: String,
    modifier: Modifier = Modifier,
    titleIcon: (@Composable () -> Unit)? = null,
    headerBadge: (@Composable () -> Unit)? = null,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    OneUICardPiece(
        position = CardPiecePosition.FULL,
        title = title,
        modifier = modifier,
        titleIcon = titleIcon,
        headerBadge = headerBadge,
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = showSyncTimestamps,
        lastSyncedAtMs = lastSyncedAtMs,
        content = content
    )
}

@Composable
fun SensorAgePillBadge(
    sensorAgeInfo: CgmSensorAgeInfo,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(sensorAgeInfo.badgeBg, RoundedCornerShape(50))
            .border(BorderStroke(1.dp, sensorAgeInfo.borderColor), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(sensorAgeInfo.color, CircleShape)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = sensorAgeInfo.fullStatusText,
                color = sensorAgeInfo.textColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private fun formatTimeAgo(lastUpdatedMs: Long): String {
    if (lastUpdatedMs <= 0L) return "0m"
    val diffMs = System.currentTimeMillis() - lastUpdatedMs
    val diffMin = (diffMs / (1000 * 60)).coerceAtLeast(0)
    return if (diffMin < 60) "${diffMin}m" else "${diffMin / 60}h"
}

@Composable
fun LiveStressCard(
    uiState: DashboardUiState,
    modifier: Modifier = Modifier
) {
    val derivedScore = StressMapper.rmssdToStressScore(uiState.hrvRmssdMs)
    val activeTier = StressMapper.getStressTier(derivedScore)
    val compactCardDensity = uiState.compactCardDensity
    val showSyncTimestamps = uiState.showSyncTimestamps

    val isExtendedStale = !uiState.isWatchOnWrist && (uiState.watchLastUpdated > 0L && (System.currentTimeMillis() - uiState.watchLastUpdated > 2 * 3600 * 1000L))
    val hasValidReading = uiState.hrvRmssdMs > 0 && !isExtendedStale

    val cardPadding = if (compactCardDensity) 12.dp else 18.dp
    val contentSpacing = if (compactCardDensity) 8.dp else 12.dp

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Palette.CardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(cardPadding),
            verticalArrangement = Arrangement.spacedBy(contentSpacing)
        ) {
            // Header: White stress head icon + "Live Stress" title
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StressIcon(color = Color.White, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Live Stress",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                val badgeText = if (hasValidReading) activeTier.label else "Calibrating"
                val badgeColor = if (hasValidReading) activeTier.color else Color(0xFFFF9F0A)
                Box(
                    modifier = Modifier
                        .background(badgeColor.copy(alpha = 0.2f), RoundedCornerShape(50))
                        .border(1.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Sub-label & Values: HRV (RMSSD) readout + derived 0-100 Stress Score
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(
                        text = "HRV (RMSSD)",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val valStr = if (hasValidReading) "${uiState.hrvRmssdMs} ms" else "-- ms"
                    val valColor = if (hasValidReading) activeTier.color else Palette.TextSecondary
                    Text(
                        text = valStr,
                        color = valColor,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Stress Score",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val scoreStr = if (hasValidReading) "$derivedScore / 100" else "-- / 100"
                    Text(
                        text = scoreStr,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Middle: Live Stress Canvas Chart (~150.dp height)
            LiveStress24hChart(
                points = uiState.timestampedStressHistory,
                timestampedSkinTempPoints = uiState.timestampedSkinTempHistory,
                isWatchOnWrist = uiState.isWatchOnWrist,
                isCharging = uiState.isCharging,
                isCalibrating = uiState.isStressCalibrating,
                timelineHours = uiState.liveStressTimelineHours,
                statusIntervals = uiState.statusIntervals,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
            )

            // Footer: Strict priority status label + optional sync timestamp
            val timeAgoStr = formatTimeAgo(uiState.watchLastUpdated)
            val connectionStatus = uiState.watchConnectionStatus
            val statusLabel = when (connectionStatus) {
                WatchConnectionStatus.DISCONNECTED -> "Disconnected • Waiting for watch"
                WatchConnectionStatus.CONNECTED_DELAYED -> "Connected • Delayed sync"
                WatchConnectionStatus.CONNECTED_LIVE -> when {
                    uiState.isCharging -> "Watch Charging"
                    !uiState.isWatchOnWrist -> "Off Wrist"
                    uiState.isStressCalibrating -> "Calibrating"
                    else -> "On Wrist"
                }
            }
            val showTimestamp = (connectionStatus != WatchConnectionStatus.CONNECTED_LIVE || showSyncTimestamps) &&
                uiState.watchLastUpdated > 0L
            val footerText = if (showTimestamp) {
                "$statusLabel • Last synced $timeAgoStr ago"
            } else {
                statusLabel
            }
            val footerColor = when (connectionStatus) {
                WatchConnectionStatus.CONNECTED_LIVE -> Palette.TextSecondary
                WatchConnectionStatus.CONNECTED_DELAYED -> Color(0xFFFBBF24)
                WatchConnectionStatus.DISCONNECTED -> Color(0xFFFCA5A5)
            }

            Text(
                text = footerText,
                color = footerColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

internal data class SkinTempSubtitle(
    val text: String,
    val color: Color
)

internal fun resolveSkinTempSubtitle(
    isWatchOnWrist: Boolean,
    isCharging: Boolean,
    skinTempF: Float,
    skinTempBaselineF: Float,
    readingAgeStr: String = ""
): SkinTempSubtitle {
    return when {
        isCharging -> SkinTempSubtitle(
            text = "Watch Charging — paused$readingAgeStr",
            color = Color(0xFFFF9500)
        )
        !isWatchOnWrist -> SkinTempSubtitle(
            text = "Off Wrist — paused$readingAgeStr",
            color = Color(0xFFFF9500)
        )
        skinTempF > 0f && skinTempBaselineF > 0f -> {
            val rawDelta = skinTempF - skinTempBaselineF
            val roundedDelta = kotlin.math.round(rawDelta * 10f) / 10f
            val normalizedDelta = if (roundedDelta == 0f) 0f else roundedDelta
            val deltaStr = String.format(Locale.US, "%+.1f", normalizedDelta)
            val color = when {
                roundedDelta > 0.2f -> Color(0xFFFF9500)
                roundedDelta < -0.2f -> Color(0xFF38BDF8)
                else -> Palette.TextSecondary
            }
            SkinTempSubtitle(
                text = "${deltaStr}°F vs baseline$readingAgeStr",
                color = color
            )
        }
        else -> SkinTempSubtitle(
            text = "On Wrist • Establishing baseline$readingAgeStr",
            color = Palette.TextSecondary
        )
    }
}

@Composable
fun SkinTempCard(
    uiState: DashboardUiState,
    onMeasureTemp: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val compactCardDensity = uiState.compactCardDensity
    val showSyncTimestamps = uiState.showSyncTimestamps

    val cardPadding = if (compactCardDensity) 12.dp else 18.dp
    val contentSpacing = if (compactCardDensity) 8.dp else 12.dp

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Palette.CardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(cardPadding),
            verticalArrangement = Arrangement.spacedBy(contentSpacing)
        ) {
            // Header: Orange/amber thermometer icon + "Skin Temp Live" title + Quick Measure Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThermometerIcon(color = Color(0xFFFF9500), modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Skin Temp Live",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (onMeasureTemp != null) {
                    var isMeasuring by remember { mutableStateOf(false) }
                    var countdownSeconds by remember { mutableIntStateOf(45) }

                    LaunchedEffect(isMeasuring) {
                        if (isMeasuring) {
                            while (countdownSeconds > 0) {
                                delay(1000L)
                                countdownSeconds--
                            }
                            isMeasuring = false
                            countdownSeconds = 45
                        }
                    }

                    val pillText = if (isMeasuring) "Measuring (${countdownSeconds}s)" else "Quick Measure"
                    val pillTextColor = if (isMeasuring) Color(0xFFFF9500) else Color(0xFFD1D1D6)

                    Box(
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(50))
                            .clickable {
                                if (!isMeasuring) {
                                    isMeasuring = true
                                    countdownSeconds = 45
                                    onMeasureTemp()
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            StopwatchIcon(color = pillTextColor, modifier = Modifier.size(13.dp))
                            Text(
                                text = pillText,
                                color = pillTextColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Value: Large white bold "{tempF}" with muted gray "°F" unit
            Row(verticalAlignment = Alignment.Bottom) {
                val tempValStr = if (uiState.skinTempF > 0f) String.format(Locale.US, "%.1f", uiState.skinTempF) else "--"
                Text(
                    text = tempValStr,
                    color = Color.White,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "°F",
                    color = Palette.TextSecondary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            // Subtitle: live delta vs baseline when on-wrist, or paused state when off-wrist/charging
            val skinTempAgeStr = if (uiState.skinTempLastUpdatedMs > 0L) formatTimeAgo(uiState.skinTempLastUpdatedMs) else ""
            val readingAgeStr = if (showSyncTimestamps && skinTempAgeStr.isNotEmpty()) " • Last reading: $skinTempAgeStr ago" else ""
            val subtitle = resolveSkinTempSubtitle(
                isWatchOnWrist = uiState.isWatchOnWrist,
                isCharging = uiState.isCharging,
                skinTempF = uiState.skinTempF,
                skinTempBaselineF = uiState.skinTempBaselineF,
                readingAgeStr = readingAgeStr
            )
            Text(
                text = subtitle.text,
                color = subtitle.color,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )

            // Middle: Structured Skin Temp Canvas Trend Chart (~150.dp height)
            SkinTemp24hChart(
                timestampedPoints = uiState.timestampedSkinTempHistory,
                timestampedStressPoints = uiState.timestampedStressHistory,
                isWatchOnWrist = uiState.isWatchOnWrist,
                isCharging = uiState.isCharging,
                history = uiState.skinTempHistory,
                currentTemp = uiState.skinTempF,
                baselineTemp = uiState.skinTempBaselineF,
                timelineHours = uiState.skinTempTimelineHours,
                lastWristOnTimeMs = uiState.lastWristOnTimeMs,
                statusIntervals = uiState.statusIntervals,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
            )

            // Footer: Separate Wrist/Charging State from Sync Staleness
            val connectionStatus = uiState.watchConnectionStatus
            val wristStr = when (connectionStatus) {
                WatchConnectionStatus.DISCONNECTED -> "Disconnected • Waiting for watch"
                WatchConnectionStatus.CONNECTED_DELAYED -> "Connected • Delayed sync"
                WatchConnectionStatus.CONNECTED_LIVE -> when {
                    !uiState.isWatchOnWrist && uiState.isCharging -> "Watch Charging"
                    !uiState.isWatchOnWrist -> "Watch Off-Wrist"
                    uiState.isCharging -> "On Wrist (Charging)"
                    else -> "On Wrist"
                }
            }
            val syncAgeStr = formatTimeAgo(uiState.watchLastUpdated)
            val showTimestamp = (connectionStatus != WatchConnectionStatus.CONNECTED_LIVE || showSyncTimestamps) &&
                uiState.watchLastUpdated > 0L
            val syncStr = if (showTimestamp) {
                " • Last synced $syncAgeStr ago"
            } else {
                ""
            }
            val footerText = "$wristStr$syncStr"
            val footerColor = when (connectionStatus) {
                WatchConnectionStatus.CONNECTED_LIVE -> Palette.TextSecondary
                WatchConnectionStatus.CONNECTED_DELAYED -> Color(0xFFFBBF24)
                WatchConnectionStatus.DISCONNECTED -> Color(0xFFFCA5A5)
            }

            Text(
                text = footerText,
                color = footerColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun LiveDataSection(
    snapshot: VitalsSnapshot?,
    energyScoreState: EnergyScoreUiState,
    goalText: String,
    useImperial: Boolean,
    isWatchOnWrist: Boolean = true,
    uiState: DashboardUiState? = null,
    onNavigateToCard: (DashboardCardId) -> Unit,
    modifier: Modifier = Modifier
) {
    val goalValue = goalText.replace(",", "").toLongOrNull() ?: 5000L

    val energyScore = energyScoreState.latestScore
    val energyScoreValue = if (energyScore != null) "$energyScore / 100" else "84 / 100"

    val glucoseValue = snapshot?.glucose?.latest()?.let { Format.glucose(it.mgdl, useImperial) } ?: "-- mg/dL"

    val hrValue = snapshot?.heart?.latestBpm?.let { "$it bpm" } ?: "85 bpm"

    val derivedStressScore = uiState?.let { StressMapper.rmssdToStressScore(it.hrvRmssdMs) } ?: 0
    val stressTier = StressMapper.getStressTier(derivedStressScore)
    val isExtendedStale = uiState != null && !uiState.isWatchOnWrist && (uiState.watchLastUpdated > 0L && (System.currentTimeMillis() - uiState.watchLastUpdated > 2 * 3600 * 1000L))
    val isStressValid = uiState != null && uiState.hrvRmssdMs > 0 && !isExtendedStale

    val (stressText, stressColor) = if (isStressValid) {
        stressTier.label to stressTier.color
    } else {
        "--" to Palette.TextSecondary
    }

    val isSkinTempValid = uiState != null && uiState.skinTempF > 0f

    val skinTempText = if (isSkinTempValid) {
        String.format(Locale.US, "%.1f °F", uiState.skinTempF)
    } else {
        "-- °F"
    }

    val skinTempColor = if (isSkinTempValid) Color(0xFFFF9500) else Palette.TextSecondary

    val offWristBadge: (@Composable () -> Unit)? = if (!isWatchOnWrist) {
        {
            Box(
                modifier = Modifier
                    .background(Color(0xFF4A1818), RoundedCornerShape(50))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Off-Wrist",
                    color = Color(0xFFFF5252),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    } else null

    val stepsNum = snapshot?.steps?.total ?: 73L
    val stepProgress = (stepsNum.toFloat() / goalValue.coerceAtLeast(1L)).coerceIn(0f, 1f)

    val sleepValue = snapshot?.sleep?.asleepMin?.let { Format.duration(it) } ?: "6h 30m"

    val spo2Val = snapshot?.spo2?.percent?.toInt() ?: 97
    val spo2Value = "$spo2Val%"

    val weightValue = snapshot?.weight?.kg?.let { Format.weight(it, useImperial) } ?: "265.2 lbs"

    val totCal = snapshot?.calories?.totalKcal?.toInt() ?: snapshot?.calories?.activeKcal?.toInt() ?: 59
    val caloriesValue = "${Format.int(totCal)} kcal"

    Column(
        modifier = modifier.fillMaxSize()
    ) {
        // 1. Energy Score
        MetricRow(
            title = "Energy Score",
            subtitleContent = null,
            valueContent = {
                Text(
                    text = energyScoreValue,
                    color = Color(0xFFFCC01E),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { BoltIcon(color = Color(0xFFFCC01E), modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.ENERGY_SCORE) },
            modifier = Modifier.weight(1f)
        )

        // 2. Blood Glucose
        MetricRow(
            title = "Blood Glucose",
            subtitleContent = null,
            valueContent = {
                Text(
                    text = glucoseValue,
                    color = Palette.Green,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { GlucoseIcon(color = Color.Unspecified, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.BLOOD_GLUCOSE) },
            modifier = Modifier.weight(1f)
        )

        // 3. Heart Rate
        MetricRow(
            title = "Heart Rate",
            subtitleContent = null,
            titleBadge = offWristBadge,
            valueContent = {
                Text(
                    text = hrValue,
                    color = Palette.Coral,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { HeartIcon(color = Palette.Coral, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.HEART_RATE) },
            modifier = Modifier.weight(1f)
        )

        // 4. Stress
        MetricRow(
            title = "Stress",
            subtitleContent = null,
            titleBadge = offWristBadge,
            valueContent = {
                Text(
                    text = stressText,
                    color = stressColor,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { StressIcon(color = stressColor, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.LIVE_STRESS) },
            modifier = Modifier.weight(1f)
        )

        // 5. Skin Temp
        MetricRow(
            title = "Skin Temp",
            subtitleContent = null,
            titleBadge = offWristBadge,
            valueContent = {
                Text(
                    text = skinTempText,
                    color = skinTempColor,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { ThermometerIcon(color = Color(0xFFFF9500), modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.SKIN_TEMP) },
            modifier = Modifier.weight(1f)
        )

        // 6. Steps
        MetricRow(
            title = "Steps",
            subtitleContent = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Palette.Track)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(stepProgress)
                            .clip(RoundedCornerShape(50))
                            .background(Palette.Steps)
                    )
                }
            },
            valueContent = {
                Text(
                    text = "${Format.int(stepsNum)} / ${Format.int(goalValue)}",
                    color = Palette.Steps,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            icon = { StepsIcon(color = Palette.Steps, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.ACTIVITY_MOVEMENT) },
            modifier = Modifier.weight(1f)
        )

        // 7. Sleep
        MetricRow(
            title = "Sleep",
            subtitleContent = null,
            valueContent = {
                Text(
                    text = sleepValue,
                    color = Palette.Blue,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { SleepIcon(color = Palette.Blue, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.SLEEP_RECOVERY) },
            modifier = Modifier.weight(1f)
        )

        // 8. SpO2
        MetricRow(
            title = "SpO2",
            subtitleContent = null,
            valueContent = {
                Text(
                    text = spo2Value,
                    color = Palette.Cyan,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            },
            icon = { Spo2Icon(color = Palette.Cyan, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.SLEEP_RECOVERY) },
            modifier = Modifier.weight(1f)
        )

        // 9. Weight
        MetricRow(
            title = "Weight",
            subtitleContent = null,
            valueContent = {
                Text(
                    text = weightValue,
                    color = Palette.Amber,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            },
            icon = { WeightIcon(color = Palette.Amber, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.WEIGHT_TREND) },
            modifier = Modifier.weight(1f)
        )

        // 10. Calories
        MetricRow(
            title = "Calories",
            subtitleContent = null,
            valueContent = {
                Text(
                    text = caloriesValue,
                    color = Palette.Calories,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            icon = { FlameIcon(color = Palette.Calories, modifier = Modifier.size(24.dp)) },
            onClick = { onNavigateToCard(DashboardCardId.ACTIVITY_MOVEMENT) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MetricRow(
    title: String,
    titleBadge: (@Composable () -> Unit)? = null,
    subtitleContent: (@Composable () -> Unit)? = null,
    valueContent: @Composable () -> Unit,
    icon: @Composable () -> Unit,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(28.dp),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        color = Palette.TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    titleBadge?.invoke()
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    valueContent()
                }
            }

            if (subtitleContent != null) {
                Spacer(modifier = Modifier.height(2.dp))
                subtitleContent()
            }
        }
    }
}

// ---- GPU-ACCELERATED GLUCOSE LINE CHART CANVAS ----------------------------------------------
private data class GlucoseSplinePt(val x: Float, val y: Float, val mgdl: Float, val timeMs: Long = 0L)

private fun buildGlucoseSplinePoints(pts: List<GlucoseSplinePt>, subdivisions: Int = 6): List<GlucoseSplinePt> {
    if (pts.size < 2) return pts
    val result = ArrayList<GlucoseSplinePt>()
    for (i in 0 until pts.size - 1) {
        val p0 = pts[max(0, i - 1)]
        val p1 = pts[i]
        val p2 = pts[i + 1]
        val p3 = pts[min(pts.size - 1, i + 2)]

        val minY = min(p1.y, p2.y)
        val maxY = max(p1.y, p2.y)
        val minVal = min(p1.mgdl, p2.mgdl)
        val maxVal = max(p1.mgdl, p2.mgdl)

        for (step in 0 until subdivisions) {
            val t = step.toFloat() / subdivisions
            val t2 = t * t
            val t3 = t2 * t

            val x = p1.x + (p2.x - p1.x) * t
            val rawY = 0.5f * (
                    (2f * p1.y) +
                            (-p0.y + p2.y) * t +
                            (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * t2 +
                            (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * t3
                    )
            val deltaY = abs(p2.y - p1.y)
            val marginY = (deltaY * 0.25f).coerceAtMost(8f)
            val clampedY = rawY.coerceIn(minY - marginY, maxY + marginY)
            val rawV = p1.mgdl + (p2.mgdl - p1.mgdl) * t
            val clampedV = rawV.coerceIn(minVal, maxVal)
            val time = p1.timeMs + ((p2.timeMs - p1.timeMs) * t).toLong()

            result.add(GlucoseSplinePt(x, clampedY, clampedV, time))
        }
    }
    result.add(pts.last())
    return result
}

private fun formatGlucoseTimeTick(timeMs: Long, windowHours: Int): String {
    val cal = Calendar.getInstance().apply { timeInMillis = timeMs }
    val hour12 = cal.get(Calendar.HOUR)
    val h12 = if (hour12 == 0) 12 else hour12
    val min = cal.get(Calendar.MINUTE)
    val ampm = if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM"

    return if (windowHours <= 6 && min != 0) {
        String.format(Locale.US, "%d:%02d %s", h12, min, ampm)
    } else {
        String.format(Locale.US, "%d %s", h12, ampm)
    }
}

private data class CachedGlucoseLineChartData(
    val padLeft: Float,
    val padRight: Float,
    val padTop: Float,
    val padBottom: Float,
    val plotW: Float,
    val plotH: Float,
    val targetBandTop: Float,
    val targetBandHeight: Float,
    val zoneRects: List<CachedZoneRect>,
    val thresholdLines: List<CachedThresholdLine>,
    val splineSegments: List<CachedSplineSegment>,
    val yTicks: List<CachedYTick>,
    val xTicks: List<CachedXTick>,
    val activeEndpoint: CachedActiveEndpoint?
)

private data class CachedZoneRect(
    val topLeft: Offset,
    val size: Size,
    val color: Color
)

private data class CachedThresholdLine(
    val y: Float,
    val color: Color
)

private data class CachedSplineSegment(
    val areaPath: Path?,
    val areaColor: Color,
    val lineSegments: List<CachedLineSegment>,
    val singlePoint: Offset?,
    val singlePointColor: Color?
)

private data class CachedLineSegment(
    val start: Offset,
    val end: Offset,
    val color: Color
)

private data class CachedYTick(
    val text: String,
    val colorInt: Int,
    val yBase: Float
)

private data class CachedXTick(
    val text: String,
    val x: Float
)

private data class CachedActiveEndpoint(
    val center: Offset,
    val color: Color,
    val haloColor: Color
)

@Composable
private fun GlucoseLineChartCanvas(
    series: List<GlucosePoint>,
    inAppGlucoseTimeframeHours: Int,
    thresholds: GlucoseThresholds,
    maxGlucose: Float,
    endMs: Long,
    isScrubbing: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        val density = LocalContext.current.resources.displayMetrics.density

        val yTickPaint = remember(density) {
            Paint().apply {
                isAntiAlias = true
                textSize = 11.5f * density
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
        }
        val xTickPaint = remember(density) {
            Paint().apply {
                isAntiAlias = true
                color = 0xFFD1D1D6.toInt()
                textSize = 11f * density
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {}
        ) {
            val wPx = size.width
            val hPx = size.height

            val chartData = run {
                val w = wPx
                val h = hPx
                val padLeft = 24f * density
                val padRight = 44f * density
                val padTop = 14f * density
                val padBottom = 26f * density

                val plotW = (w - padLeft - padRight).coerceAtLeast(10f)
                val plotH = (h - padTop - padBottom).coerceAtLeast(10f)

                val maxPointMs = series.maxOfOrNull { it.timeMs } ?: 0L
                val effectiveEndMs = if (endMs > 0L) maxOf(endMs, maxPointMs) else if (maxPointMs > 0L) maxPointMs else System.currentTimeMillis()
                val startMs = effectiveEndMs - inAppGlucoseTimeframeHours * 3_600_000L

                val pts = series
                    .filter { it.timeMs in startMs..effectiveEndMs }
                    .sortedBy { it.timeMs }
                    .distinctBy { it.timeMs }

                val yMin = 40f
                val yMax = max(maxGlucose, 200f)

                fun valToY(v: Float): Float {
                    val clamped = v.coerceIn(yMin, yMax)
                    return padTop + plotH * (1f - (clamped - yMin) / (yMax - yMin))
                }

                fun timeToX(tMs: Long): Float {
                    val windowMs = (inAppGlucoseTimeframeHours * 3_600_000L).coerceAtLeast(1L)
                    val elapsedMs = tMs - startMs
                    val fraction = (elapsedMs.toFloat() / windowMs).coerceIn(0f, 1f)
                    return padLeft + fraction * plotW
                }

                val yTop = valToY(yMax)
                val yVeryHigh = valToY(thresholds.veryHigh)
                val yTargetHigh = valToY(thresholds.targetHigh)
                val yTargetLow = valToY(thresholds.targetLow)
                val yUrgentLow = valToY(thresholds.urgentLow)
                val yBottom = valToY(yMin)

                // Target Range Band (In Range Green Target)
                val zTargetTop = min(yTargetHigh, yTargetLow)
                val targetBandTop = zTargetTop
                val targetBandHeight = if (yTargetLow > zTargetTop) yTargetLow - zTargetTop else 0f

                // Other Warning Zone Rectangles
                val zoneRects = mutableListOf<CachedZoneRect>()
                if (yVeryHigh > yTop) {
                    zoneRects.add(CachedZoneRect(Offset(padLeft, yTop), Size(plotW, yVeryHigh - yTop), Color(0x1AFF453A)))
                }
                val z2Top = min(yVeryHigh, yTargetHigh)
                if (yTargetHigh > z2Top) {
                    zoneRects.add(CachedZoneRect(Offset(padLeft, z2Top), Size(plotW, yTargetHigh - z2Top), Color(0x14FF9F0A)))
                }
                val z4Top = min(yTargetLow, yUrgentLow)
                if (yUrgentLow > z4Top) {
                    zoneRects.add(CachedZoneRect(Offset(padLeft, z4Top), Size(plotW, yUrgentLow - z4Top), Color(0x1AFFD60A)))
                }
                if (yBottom > yUrgentLow) {
                    zoneRects.add(CachedZoneRect(Offset(padLeft, yUrgentLow), Size(plotW, yBottom - yUrgentLow), Color(0x26FF453A)))
                }

                // Threshold lines
                val thresholdLines = listOf(
                    CachedThresholdLine(yVeryHigh, Color(0x55FF453A)),
                    CachedThresholdLine(yTargetHigh, Color(0x66FF9F0A)),
                    CachedThresholdLine(yTargetLow, Color(0x6630D158)),
                    CachedThresholdLine(yUrgentLow, Color(0x55FFD60A))
                ).filter { it.y in padTop..padTop + plotH }

                // Multi-zone Catmull-Rom Spline Curve and area paths
                val coords = pts.map { pt -> GlucoseSplinePt(timeToX(pt.timeMs), valToY(pt.mgdl), pt.mgdl, pt.timeMs) }
                val splineSegments = mutableListOf<CachedSplineSegment>()

                if (coords.isNotEmpty()) {
                    val solidGapMs = 15 * 60_000L
                    val rawSegments = ArrayList<List<GlucoseSplinePt>>()
                    var currentSegment = ArrayList<GlucoseSplinePt>()
                    currentSegment.add(coords[0])

                    for (i in 0 until coords.size - 1) {
                        val p1 = coords[i]
                        val p2 = coords[i + 1]
                        if (abs(p2.timeMs - p1.timeMs) <= solidGapMs) {
                            currentSegment.add(p2)
                        } else {
                            rawSegments.add(currentSegment)
                            currentSegment = ArrayList()
                            currentSegment.add(p2)
                        }
                    }
                    if (currentSegment.isNotEmpty()) {
                        rawSegments.add(currentSegment)
                    }

                    val yBaseline = valToY(yMin)

                    for (segment in rawSegments) {
                        if (segment.size >= 2) {
                            val finePoints = buildGlucoseSplinePoints(segment, 6)

                            // Shaded Area Path under segment
                            val areaPath = Path().apply {
                                moveTo(finePoints[0].x, yBaseline)
                                lineTo(finePoints[0].x, finePoints[0].y)
                                for (i in 1 until finePoints.size) {
                                    lineTo(finePoints[i].x, finePoints[i].y)
                                }
                                lineTo(finePoints.last().x, yBaseline)
                                close()
                            }

                            val avgVal = segment.map { it.mgdl }.average().toFloat()
                            val meta = getZoneMeta(avgVal, thresholds)
                            val areaColor = meta.color.copy(alpha = 0.10f)

                            val lineSegments = ArrayList<CachedLineSegment>()
                            for (i in 0 until finePoints.size - 1) {
                                val p0 = finePoints[i]
                                val p1 = finePoints[i + 1]
                                val midVal = (p0.mgdl + p1.mgdl) * 0.5f
                                val segColor = getZoneMeta(midVal, thresholds).color
                                lineSegments.add(CachedLineSegment(Offset(p0.x, p0.y), Offset(p1.x, p1.y), segColor))
                            }

                            splineSegments.add(CachedSplineSegment(areaPath, areaColor, lineSegments, null, null))
                        } else if (segment.size == 1) {
                            val pt = segment[0]
                            val dotMeta = getZoneMeta(pt.mgdl, thresholds)
                            splineSegments.add(CachedSplineSegment(null, Color.Unspecified, emptyList(), Offset(pt.x, pt.y), dotMeta.color))
                        }
                    }
                }

                // Y Ticks
                val rawCandidates = listOf(
                    thresholds.veryHigh to getZoneMeta(thresholds.veryHigh + 1f, thresholds),
                    thresholds.targetHigh to getZoneMeta(thresholds.targetHigh + 1f, thresholds),
                    thresholds.targetLow to getZoneMeta(thresholds.targetLow, thresholds),
                    thresholds.urgentLow to getZoneMeta(thresholds.urgentLow, thresholds)
                )

                data class TempTick(val valMgdl: Float, val meta: GlucoseZoneMeta, val y: Float, var yBase: Float, var omit: Boolean = false)
                val tempTicks = rawCandidates
                    .filter { (v, _) -> v in yMin..yMax }
                    .map { (v, meta) ->
                        val y = valToY(v)
                        TempTick(v, meta, y, y + 11.5f * density * 0.35f)
                    }
                    .filter { it.y in padTop..padTop + plotH }
                    .sortedByDescending { it.valMgdl }

                val textHeightEstimate = 11.5f * density * 1.2f
                for (i in 0 until tempTicks.size - 1) {
                    val upper = tempTicks[i]
                    val lower = tempTicks[i + 1]
                    val dist = lower.y - upper.y
                    if (dist < textHeightEstimate) {
                        if (dist < textHeightEstimate * 0.65f) {
                            lower.omit = true
                        } else {
                            upper.yBase = upper.y - 4f * density
                            lower.yBase = lower.y + 8f * density
                        }
                    }
                }

                val yTicks = tempTicks.filter { !it.omit }.map {
                    CachedYTick(it.valMgdl.toInt().toString(), it.meta.colorInt, it.yBase)
                }

                // X Ticks
                val windowMs = inAppGlucoseTimeframeHours * 3_600_000L
                val stepCount = 4
                val xTicks = ArrayList<CachedXTick>()
                for (i in 0..stepCount) {
                    val fraction = i.toFloat() / stepCount
                    val tickMs = startMs + (fraction * windowMs).toLong()
                    val label = formatGlucoseTimeTick(tickMs, inAppGlucoseTimeframeHours)
                    val rawLx = padLeft + fraction * plotW
                    xTicks.add(CachedXTick(label, rawLx))
                }

                // Active endpoint marker
                val activeEndpoint = if (coords.isNotEmpty()) {
                    val lastPt = coords.last()
                    val meta = getZoneMeta(lastPt.mgdl, thresholds)
                    CachedActiveEndpoint(
                        center = Offset(lastPt.x, lastPt.y),
                        color = meta.color,
                        haloColor = meta.color.copy(alpha = 0.28f)
                    )
                } else null

                CachedGlucoseLineChartData(
                    padLeft = padLeft,
                    padRight = padRight,
                    padTop = padTop,
                    padBottom = padBottom,
                    plotW = plotW,
                    plotH = plotH,
                    targetBandTop = targetBandTop,
                    targetBandHeight = targetBandHeight,
                    zoneRects = zoneRects,
                    thresholdLines = thresholdLines,
                    splineSegments = splineSegments,
                    yTicks = yTicks,
                    xTicks = xTicks,
                    activeEndpoint = activeEndpoint
                )
            }

            // 1. Target Range Band
            if (chartData.targetBandHeight > 0f) {
                drawRect(
                    color = Color(0x2230D158),
                    topLeft = Offset(chartData.padLeft, chartData.targetBandTop),
                    size = Size(chartData.plotW, chartData.targetBandHeight)
                )
            }

            // 2. Zone Rectangles
            for (zr in chartData.zoneRects) {
                drawRect(color = zr.color, topLeft = zr.topLeft, size = zr.size)
            }

            // 3. Dashed Threshold Reference Lines
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()), 0f)
            for (tl in chartData.thresholdLines) {
                drawLine(
                    color = tl.color,
                    start = Offset(chartData.padLeft, tl.y),
                    end = Offset(chartData.padLeft + chartData.plotW, tl.y),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = dashEffect
                )
            }

            // 4. Vertical Time Grid Lines
            val gridColor = Color(0x22FFFFFF)
            val stepCount = 4
            for (i in 0..stepCount) {
                val gx = chartData.padLeft + (i.toFloat() / stepCount) * chartData.plotW
                drawLine(
                    color = gridColor,
                    start = Offset(gx, chartData.padTop),
                    end = Offset(gx, chartData.padTop + chartData.plotH),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // 5. Spline Segments and Shaded Areas
            for (seg in chartData.splineSegments) {
                if (seg.areaPath != null) {
                    drawPath(path = seg.areaPath, color = seg.areaColor)
                }
                for (ls in seg.lineSegments) {
                    drawLine(
                        color = ls.color,
                        start = ls.start,
                        end = ls.end,
                        strokeWidth = 3.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                if (seg.singlePoint != null && seg.singlePointColor != null) {
                    drawCircle(color = seg.singlePointColor, radius = 4.dp.toPx(), center = seg.singlePoint)
                }
            }

            // 6. Y-Axis Threshold Labels
            val yTextX = chartData.padLeft + chartData.plotW + 6.dp.toPx()
            for (yt in chartData.yTicks) {
                yTickPaint.color = yt.colorInt
                drawContext.canvas.nativeCanvas.drawText(yt.text, yTextX, yt.yBase, yTickPaint)
            }

            // 7. X-Axis Time Labels (if not scrubbing)
            if (!isScrubbing) {
                for (xt in chartData.xTicks) {
                    val textWidth = xTickPaint.measureText(xt.text)
                    val lx = xt.x.coerceIn(textWidth / 2f + 4.dp.toPx(), size.width - textWidth / 2f - 4.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText(xt.text, lx, chartData.padTop + chartData.plotH + 18.dp.toPx(), xTickPaint)
                }
            }

            // 8. Active Endpoint Marker
            chartData.activeEndpoint?.let { ep ->
                drawCircle(color = ep.haloColor, radius = 7.dp.toPx(), center = ep.center)
                drawCircle(color = Color(0xFF17171A), radius = 4.5.dp.toPx(), center = ep.center)
                drawCircle(color = ep.color, radius = 3.dp.toPx(), center = ep.center)
            }
        }
    }
}