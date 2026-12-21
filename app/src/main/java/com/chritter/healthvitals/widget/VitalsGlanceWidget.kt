@file:Suppress("RestrictedApi")

package com.chritter.healthvitals.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.Text
import androidx.glance.unit.ColorProvider
import com.chritter.healthvitals.MainActivity
import com.chritter.healthvitals.R
import com.chritter.healthvitals.chart.ChartBitmapGenerator
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.SnapshotStore
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.SleepData
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.model.getZoneMeta
import com.chritter.healthvitals.ui.Palette
import com.chritter.healthvitals.util.Format
import java.util.Locale

/** Primary Overview Widget displaying Glucose, Heart Rate, Steps, Sleep Stages, SpO2 & Calories. */
class VitalsGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = SnapshotStore(context).load()
        val prefs = AppPrefs(context)
        provideContent {
            VitalsContent(
                snap, prefs.stepGoal, prefs.thresholds, prefs.useImperial,
                prefs.widgetGlucoseTimelineHours, prefs.graphMaxGlucose
            )
        }
    }
}

@Composable
private fun VitalsContent(
    snap: VitalsSnapshot?,
    goal: Int,
    thresholds: GlucoseThresholds,
    useImperial: Boolean,
    timelineHours: Int,
    graphMaxGlucose: Float
) {
    val size = LocalSize.current
    val density = LocalContext.current.resources.displayMetrics.density

    val padOuter = 10f
    val gap = 4f
    val headerH = 18f
    val innerW = (size.width.value - padOuter * 2).coerceAtLeast(120f)
    val innerH = (size.height.value - padOuter * 2).coerceAtLeast(160f)

    val contentH = (innerH - headerH - gap * 3).coerceAtLeast(130f)
    val topCardsH = (contentH * 0.40f).coerceIn(65f, 150f)
    val botStripH = (contentH * 0.25f).coerceIn(42f, 58f)
    val midCardsH = (contentH - topCardsH - botStripH).coerceAtLeast(65f)

    val cardW = (innerW - gap) / 2f
    val chartW = (cardW - 16f).coerceAtLeast(24f)
    val chartH = (topCardsH - 58f).coerceAtLeast(16f)

    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Palette.BgOuter))
            .cornerRadius(24.dp)
            .padding(padOuter.dp)
    ) {
        // Header (Styled to match Time in Range header cleanliness & inner card alignment)
        Row(
            modifier = GlanceModifier.fillMaxWidth().height(20.dp).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text("Full Overview", style = style(Palette.TextPrimary, 15.sp, bold = true))
            Spacer(GlanceModifier.defaultWeight())
            Text(
                snap?.let { "Updated ${Format.time(it.fetchedAtMs)}" } ?: "Tap to refresh",
                style = style(Palette.TextSecondary, 11.sp)
            )
            Spacer(GlanceModifier.width(6.dp))
            Image(
                provider = ImageProvider(R.drawable.ic_refresh),
                contentDescription = "Refresh",
                modifier = GlanceModifier.size(16.dp)
                    .clickable(actionRunCallback<RefreshActionCallback>()),
                colorFilter = ColorFilter.tint(ColorProvider(Palette.TextSecondary))
            )
        }
        Spacer(GlanceModifier.height(gap.dp))

        // Row 1: Glucose & Heart Rate
        Row(modifier = GlanceModifier.fillMaxWidth().height(topCardsH.dp)) {
            GlucoseCard(
                GlanceModifier.defaultWeight().fillMaxHeight(),
                snap, density, chartW, chartH, 24f, thresholds, useImperial,
                timelineHours, graphMaxGlucose
            )
            Spacer(GlanceModifier.width(gap.dp))
            HeartCard(
                GlanceModifier.defaultWeight().fillMaxHeight(),
                snap, density, chartW, chartH, 24f
            )
        }
        Spacer(GlanceModifier.height(gap.dp))

        // Row 2: Steps & Sleep (with full 4-stage breakdown)
        Row(modifier = GlanceModifier.fillMaxWidth().height(midCardsH.dp)) {
            StepsCard(GlanceModifier.defaultWeight().fillMaxHeight(), snap, goal, density, chartW, useImperial)
            Spacer(GlanceModifier.width(gap.dp))
            SleepCard(GlanceModifier.defaultWeight().fillMaxHeight(), snap?.sleep, density, chartW)
        }
        Spacer(GlanceModifier.height(gap.dp))

        // Row 3: SpO2, Calories & Avg HR / Weight mini-tiles
        BottomMetricsStrip(GlanceModifier.fillMaxWidth().height(botStripH.dp), snap, gap, useImperial)
    }
}

@Composable
private fun CardLabel(label: String, time: String?) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Text(label, style = style(Palette.TextSecondary, 11.sp), maxLines = 1)
        Spacer(GlanceModifier.defaultWeight())
        if (time != null) Text(time, style = style(Palette.TextSecondary, 10.sp), maxLines = 1)
    }
}

@Composable
private fun NoData() {
    Text("No data", style = style(Palette.TextSecondary, 13.sp, bold = true))
}

@Composable
private fun GlucoseCard(
    modifier: GlanceModifier, snap: VitalsSnapshot?, density: Float,
    chartW: Float, chartH: Float, bigSp: Float,
    thresholds: GlucoseThresholds, useImperial: Boolean,
    timelineHours: Int, graphMaxGlucose: Float
) {
    val g = snap?.glucose
    val latest = g?.latest()
    val meta = latest?.let { getZoneMeta(it.mgdl, thresholds) }
    DashCard(modifier.clickable(actionStartActivity<MainActivity>())) {
        CardLabel("Blood Glucose", latest?.let { Format.time(it.timeMs) })
        if (snap == null || g == null || latest == null) {
            NoData()
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                    Text(Format.glucoseValue(latest.mgdl, useImperial), style = style(Palette.TextPrimary, bigSp.sp, bold = true), maxLines = 1)
                    Spacer(GlanceModifier.width(3.dp))
                    Text(Format.glucoseUnit(useImperial), style = style(Palette.TextSecondary, 10.sp), maxLines = 1)
                    Spacer(GlanceModifier.width(3.dp))
                    Text(g.trendArrow(), style = style(meta?.color ?: Palette.Green, 12.sp, bold = true), maxLines = 1)
                }
                Spacer(GlanceModifier.defaultWeight())
                if (meta != null) {
                    Box(
                        modifier = GlanceModifier
                            .background(ColorProvider(meta.badgeBg))
                            .cornerRadius(10.dp)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                            Box(
                                modifier = GlanceModifier
                                    .size(5.dp)
                                    .background(ColorProvider(meta.color))
                                    .cornerRadius(2.5.dp)
                            ) {}
                            Spacer(GlanceModifier.width(3.dp))
                            Text(
                                meta.label,
                                style = style(meta.color, 9.sp, bold = true),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            Spacer(GlanceModifier.height(4.dp))
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.Center
            ) {
                if (chartH >= 16f && chartW >= 20f) {
                    val fetchedMs = snap?.fetchedAtMs ?: 0L
                    val bmp = remember(g, chartW, chartH, thresholds, timelineHours, graphMaxGlucose, fetchedMs) {
                        ChartBitmapGenerator.glucoseLine(
                            dpToPx(chartW, density), dpToPx(chartH, density),
                            g.series, fetchedMs, windowHours = timelineHours, thresholds = thresholds,
                            showAxis = false, maxGlucose = graphMaxGlucose,
                            density = density, dynamicYScale = true
                        )
                    }
                    Image(
                        provider = ImageProvider(bmp),
                        contentDescription = "Glucose trend",
                        modifier = GlanceModifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds
                    )
                }
            }
        }
    }
}

@Composable
private fun HeartCard(
    modifier: GlanceModifier, snap: VitalsSnapshot?, density: Float,
    chartW: Float, chartH: Float, bigSp: Float
) {
    val hr = snap?.heart
    DashCard(modifier.clickable(actionStartActivity<MainActivity>())) {
        CardLabel("Heart rate", hr?.let { Format.time(it.latestTimeMs) })
        if (hr == null) {
            NoData()
        } else {
            ReadingText(hr.latestBpm.toString(), "bpm", bigSp)
            Spacer(GlanceModifier.height(4.dp))
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.Center
            ) {
                if (chartH >= 16f && chartW >= 20f) {
                    val bmp = remember(hr, chartW, chartH, density) {
                        ChartBitmapGenerator.heartBars(
                            dpToPx(chartW, density), dpToPx(chartH, density), hr.bars, hr.latestBpm,
                            density = density
                        )
                    }
                    Image(
                        provider = ImageProvider(bmp),
                        contentDescription = "Heart rate range today",
                        modifier = GlanceModifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds
                    )
                }
            }
        }
    }
}

@Composable
private fun StepsCard(
    modifier: GlanceModifier, snap: VitalsSnapshot?, goal: Int, density: Float,
    barW: Float, useImperial: Boolean
) {
    val steps = snap?.steps
    DashCard(modifier.clickable(actionStartActivity<MainActivity>())) {
        val total = steps?.total ?: 0L
        val distStr = if (total > 0) Format.distance(total, useImperial).ifEmpty { null } else null

        CardLabel("Steps", distStr)
        if (steps == null) {
            NoData()
        } else {
            Row(verticalAlignment = Alignment.Vertical.Bottom) {
                Text(Format.int(total), style = style(Palette.TextPrimary, 18.sp, bold = true), maxLines = 1)
                Spacer(GlanceModifier.width(4.dp))
                Text("steps", style = style(Palette.TextSecondary, 10.sp), maxLines = 1)
            }
            Spacer(GlanceModifier.height(1.dp))
            val pct = ((total.toFloat() / goal.coerceAtLeast(1)) * 100).toInt()
            Text("${Format.int(goal)} goal ($pct%)", style = style(Palette.TextSecondary, 9.5.sp), maxLines = 1)
            Spacer(GlanceModifier.height(4.dp))

            val frac = (total.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f)
            val actualW = barW.coerceAtLeast(20f)
            val bmp = remember(total, goal, actualW) {
                ChartBitmapGenerator.progressBar(dpToPx(actualW, density), dpToPx(6f, density), frac)
            }
            Image(
                provider = ImageProvider(bmp),
                contentDescription = "Step goal progress",
                modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                contentScale = ContentScale.FillBounds
            )
        }
    }
}

@Composable
private fun SleepCard(
    modifier: GlanceModifier, sleep: SleepData?, density: Float,
    barW: Float
) {
    DashCard(modifier.clickable(actionStartActivity<MainActivity>())) {
        val timeRange = sleep?.let { "${Format.time(it.startMs)}–${Format.time(it.endMs)}" }
        CardLabel("Sleep", timeRange)
        if (sleep == null) {
            NoData()
        } else {
            Row(verticalAlignment = Alignment.Vertical.Bottom) {
                Text(Format.duration(sleep.asleepMin), style = style(Palette.TextPrimary, 18.sp, bold = true), maxLines = 1)
                Spacer(GlanceModifier.width(4.dp))
                Text("asleep", style = style(Palette.TextSecondary, 10.sp), maxLines = 1)
            }
            Spacer(GlanceModifier.height(2.dp))

            val actualW = barW.coerceAtLeast(20f)
            val bmp = remember(sleep, actualW) {
                ChartBitmapGenerator.sleepBar(dpToPx(actualW, density), dpToPx(5f, density), sleep)
            }
            Image(
                provider = ImageProvider(bmp),
                contentDescription = "Sleep stages",
                modifier = GlanceModifier.fillMaxWidth().height(5.dp),
                contentScale = ContentScale.FillBounds
            )
            Spacer(GlanceModifier.height(3.dp))

            if (sleep.hasStages) {
                Row(modifier = GlanceModifier.fillMaxWidth()) {
                    StageItem(GlanceModifier.defaultWeight(), Color(0xFF7C4DFF), "Deep", sleep.deepMin)
                    Spacer(GlanceModifier.width(2.dp))
                    StageItem(GlanceModifier.defaultWeight(), Color(0xFF4DA6FF), "Light", sleep.lightMin)
                }
                Spacer(GlanceModifier.height(1.dp))
                Row(modifier = GlanceModifier.fillMaxWidth()) {
                    StageItem(GlanceModifier.defaultWeight(), Color(0xFF00E5FF), "REM", sleep.remMin)
                    Spacer(GlanceModifier.width(2.dp))
                    StageItem(GlanceModifier.defaultWeight(), Color(0xFFFF4D79), "Awake", sleep.awakeMin)
                }
            } else {
                Text("Total ${Format.duration(sleep.asleepMin)}", style = style(Palette.TextSecondary, 9.5.sp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun StageItem(modifier: GlanceModifier, color: Color, name: String, minutes: Long) {
    Row(modifier = modifier, verticalAlignment = Alignment.Vertical.CenterVertically) {
        Box(modifier = GlanceModifier.size(5.dp).background(ColorProvider(color)).cornerRadius(2.5.dp)) {}
        Spacer(GlanceModifier.width(3.dp))
        Text(
            "$name ${Format.duration(minutes)}",
            style = style(Palette.TextSecondary, 9.5.sp),
            maxLines = 1
        )
    }
}

@Composable
private fun BottomMetricsStrip(modifier: GlanceModifier, snap: VitalsSnapshot?, gap: Float, useImperial: Boolean) {
    val spo2 = snap?.spo2
    val hr = snap?.heart
    val weight = snap?.weight

    val spo2Main = spo2?.let { "${it.percent.toInt()}%" } ?: "—"
    val spo2Sub = spo2?.avgPercent?.let { "SpO2 (Avg ${it.toInt()}%)" } ?: "SpO2"

    val weightMain = weight?.let { Format.weight(it.kg, useImperial) } ?: "—"
    val weightSub = weight?.let { Format.relativeOrDate(it.timeMs) } ?: "Weight"

    val hrMain: String
    val hrSub: String
    if (hr != null && hr.bars.isNotEmpty()) {
        val avgBpm = hr.bars.map { (it.min + it.max) / 2 }.average().toInt()
        hrMain = "$avgBpm bpm"
        hrSub = "Avg HR"
    } else {
        hrMain = hr?.latestBpm?.let { "$it bpm" } ?: "—"
        hrSub = "Avg HR"
    }

    Row(modifier = modifier.clickable(actionStartActivity<MainActivity>())) {
        MiniStatTile(GlanceModifier.defaultWeight().fillMaxHeight(), spo2Main, spo2Sub, Palette.SpO2)
        Spacer(GlanceModifier.width(gap.dp))
        MiniStatTile(GlanceModifier.defaultWeight().fillMaxHeight(), weightMain, weightSub, Palette.Weight)
        Spacer(GlanceModifier.width(gap.dp))
        MiniStatTile(GlanceModifier.defaultWeight().fillMaxHeight(), hrMain, hrSub, Palette.HeartRate)
    }
}

@Composable
private fun MiniStatTile(modifier: GlanceModifier, value: String, label: String, accent: Color) {
    Column(
        modifier = modifier
            .background(ColorProvider(Color(0xFF1C1D22)))
            .cornerRadius(14.dp)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
            Box(modifier = GlanceModifier.size(5.dp).background(ColorProvider(accent)).cornerRadius(2.5.dp)) {}
            Spacer(GlanceModifier.width(3.dp))
            Text(value, style = style(Palette.TextPrimary, 12.5.sp, bold = true), maxLines = 1)
        }
        Text(label, style = style(Palette.TextSecondary, 8.5.sp), maxLines = 1)
    }
}
