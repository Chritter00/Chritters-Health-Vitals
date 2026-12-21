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
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.model.getZoneMeta
import com.chritter.healthvitals.ui.Palette
import com.chritter.healthvitals.util.Format

/** Dedicated 4x2 Blood Glucose Glance Widget (mirroring MainActivity BLOOD GLUCOSE card). */
class GlucoseGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = SnapshotStore(context).load()
        val prefs = AppPrefs(context)
        provideContent {
            GlucoseWidgetContent(
                snap = snap,
                thresholds = prefs.thresholds,
                useImperial = prefs.useImperial,
                timelineHours = prefs.widgetGlucoseTimelineHours,
                graphMaxGlucose = prefs.graphMaxGlucose,
                sensorStartTimeMs = prefs.cgmSensorStartTimeMs
            )
        }
    }
}

@Composable
private fun GlucoseWidgetContent(
    snap: VitalsSnapshot?,
    thresholds: GlucoseThresholds,
    useImperial: Boolean,
    timelineHours: Int,
    graphMaxGlucose: Float,
    sensorStartTimeMs: Long = 0L
) {
    val size = LocalSize.current
    val density = LocalContext.current.resources.displayMetrics.density

    val g = snap?.glucose
    val latest = g?.latest()
    val meta = latest?.let { getZoneMeta(it.mgdl, thresholds) } ?: getZoneMeta(118f, thresholds)
    val latestVal = latest?.mgdl?.toInt() ?: 118
    val timeStr = latest?.let { Format.time(it.timeMs) } ?: snap?.fetchedAtMs?.let { Format.time(it) } ?: "--:--"
    val arrowStr = g?.trendArrow() ?: "→"

    val sensorAgeInfo = remember(sensorStartTimeMs) { Format.cgmSensorAge(sensorStartTimeMs) }

    val isTall = size.height.value >= 160f
    val chartH = if (isTall) (size.height.value - 108f).coerceIn(50f, 180f) else (size.height.value - 88f).coerceIn(40f, 120f)
    val chartW = (size.width.value - 24f).coerceAtLeast(100f)

    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Palette.BgOuter))
            .cornerRadius(24.dp)
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        // Header Row (Matches OneUICard BLOOD GLUCOSE style)
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Box(
                modifier = GlanceModifier
                    .size(8.dp)
                    .background(ColorProvider(sensorAgeInfo.color))
                    .cornerRadius(4.dp)
            ) {}
            Spacer(GlanceModifier.width(6.dp))
            Column(modifier = GlanceModifier.defaultWeight().padding(end = 4.dp)) {
                Text("Blood Glucose", style = style(Palette.TextPrimary, 13.sp, bold = true), maxLines = 1)
                Text(
                    "${sensorAgeInfo.fullStatusText} · $timeStr",
                    style = style(Palette.TextSecondary, 10.sp),
                    modifier = GlanceModifier.padding(top = 1.dp),
                    maxLines = 1
                )
            }
            Image(
                provider = ImageProvider(R.drawable.ic_refresh),
                contentDescription = "Refresh",
                modifier = GlanceModifier.size(15.dp)
                    .clickable(actionRunCallback<RefreshActionCallback>()),
                colorFilter = ColorFilter.tint(ColorProvider(Palette.TextSecondary))
            )
        }
        Spacer(GlanceModifier.height(4.dp))

        // Hero Readout + Status Badge
        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                val gValStr = latest?.let { Format.glucoseValue(it.mgdl, useImperial) } ?: "$latestVal"
                Text(gValStr, style = style(Palette.TextPrimary, 30.sp, bold = true), maxLines = 1)
                Spacer(GlanceModifier.width(4.dp))
                Text(Format.glucoseUnit(useImperial), style = style(Palette.TextSecondary, 12.sp), maxLines = 1)
                Spacer(GlanceModifier.width(4.dp))
                Text(arrowStr, style = style(meta.color, 15.sp, bold = true), maxLines = 1)
            }
            Spacer(GlanceModifier.defaultWeight())

            // Dynamic Status Badge Pill
            Box(
                modifier = GlanceModifier
                    .background(ColorProvider(meta.badgeBg))
                    .cornerRadius(12.dp)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                    Box(
                        modifier = GlanceModifier
                            .size(6.dp)
                            .background(ColorProvider(meta.color))
                            .cornerRadius(3.dp)
                    ) {}
                    Spacer(GlanceModifier.width(4.dp))
                    Text(
                        meta.label,
                        style = style(meta.color, 11.sp, bold = true),
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(GlanceModifier.height(4.dp))

        // Multi-zone Libre 3 Line Chart with Target Shading, Threshold Lines & X-Axis Time Labels
        if (g != null && g.series.isNotEmpty()) {
            val fetchedMs = snap?.fetchedAtMs ?: 0L
            val bmp = remember(g, chartW, chartH, thresholds, timelineHours, graphMaxGlucose, fetchedMs) {
                ChartBitmapGenerator.glucoseLine(
                    wPx = dpToPx(chartW, density),
                    hPx = dpToPx(chartH, density),
                    points = g.series,
                    endMs = fetchedMs,
                    windowHours = timelineHours,
                    thresholds = thresholds,
                    showAxis = true,
                    maxGlucose = graphMaxGlucose,
                    density = density,
                    dynamicYScale = false
                )
            }
            Image(
                provider = ImageProvider(bmp),
                contentDescription = "Blood glucose trend graph",
                modifier = GlanceModifier.fillMaxWidth().height(chartH.dp),
                contentScale = ContentScale.FillBounds
            )
        } else {
            Text("No glucose readings available", style = style(Palette.TextSecondary, 11.sp))
        }

        // Zone Legend Footer (if tall layout)
        if (isTall) {
            Spacer(GlanceModifier.defaultWeight())
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                LegendKey(Palette.ZoneRed, ">${thresholds.veryHigh.toInt()} / <${thresholds.urgentLow.toInt()}")
                Spacer(GlanceModifier.defaultWeight())
                LegendKey(Palette.ZoneAmber, "${thresholds.targetHigh.toInt()}–${thresholds.veryHigh.toInt()}")
                Spacer(GlanceModifier.defaultWeight())
                LegendKey(Palette.ZoneGreen, "${thresholds.targetLow.toInt()}–${thresholds.targetHigh.toInt()} Target")
                Spacer(GlanceModifier.defaultWeight())
                LegendKey(Palette.ZoneYellow, "${thresholds.urgentLow.toInt()}–${thresholds.targetLow.toInt()} Low")
            }
        }
    }
}

@Composable
private fun LegendKey(color: Color, label: String) {
    Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
        Box(
            modifier = GlanceModifier
                .size(5.dp)
                .background(ColorProvider(color))
                .cornerRadius(2.5.dp)
        ) {}
        Spacer(GlanceModifier.width(3.dp))
        Text(label, style = style(Palette.TextSecondary, 8.sp), maxLines = 1)
    }
}
