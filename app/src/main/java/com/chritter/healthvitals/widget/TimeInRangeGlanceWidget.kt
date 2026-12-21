@file:Suppress("RestrictedApi")

package com.chritter.healthvitals.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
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
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.Text
import androidx.glance.unit.ColorProvider
import com.chritter.healthvitals.MainActivity
import com.chritter.healthvitals.R
import com.chritter.healthvitals.chart.ChartBitmapGenerator
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.GdhGlucoseDatabase
import com.chritter.healthvitals.data.SnapshotStore
import com.chritter.healthvitals.model.GlucoseData
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.SourceKind
import com.chritter.healthvitals.model.SourceTag
import com.chritter.healthvitals.model.TirStats
import com.chritter.healthvitals.ui.Palette
import com.chritter.healthvitals.util.Format
import com.chritter.healthvitals.model.AnalyticsWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Locale

/** Dedicated Time In Range (TIR) Glance Widget. 5x3 permanent size supported. */
class TimeInRangeGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<Preferences> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = AppPrefs(context)
        val thresholds = prefs.thresholds

        val statsByWindow = withContext(Dispatchers.IO) {
            val dbSeries = runCatching {
                GdhGlucoseDatabase.getInstance(context).observeAll().first()
            }.getOrDefault(emptyList())

            val glucoseData = if (dbSeries.isNotEmpty()) {
                GlucoseData(
                    series = dbSeries,
                    source = SourceTag(SourceKind.GLUCO_DATA_HANDLER, "de.michelinside.glucodatahandler")
                )
            } else {
                SnapshotStore(context).load()?.glucose
            }

            val nowMs = System.currentTimeMillis()
            AnalyticsWindow.entries.associate { window ->
                window.hours to (glucoseData?.calculateTirStats(thresholds, window.hours, nowMs) ?: TirStats.EMPTY)
            }
        }

        provideContent {
            val glanceState = currentState<Preferences>()
            val rawHours = glanceState[TirTimeframePrefKey] ?: prefs.tirTimeframeHours
            val timeframeHours = AnalyticsWindow.fromHours(rawHours).hours
            val stats = statsByWindow[timeframeHours] ?: TirStats.EMPTY
            TirContent(stats, thresholds, prefs.useImperial, timeframeHours)
        }
    }
}

@Composable
private fun TirContent(
    stats: TirStats,
    thresholds: GlucoseThresholds,
    useImperial: Boolean,
    timeframeHours: Int
) {
    val size = LocalSize.current
    val density = LocalContext.current.resources.displayMetrics.density
    val effectiveHours = AnalyticsWindow.fromHours(timeframeHours).hours

    val h = size.height.value
    val w = size.width.value

    val isTall = h >= 160f

    val outerPadding = if (isTall) 10.dp else 6.dp
    val headerTitleSp = if (isTall) 16.sp else 13.sp
    val headerSubSp = if (isTall) 11.sp else 9.sp
    val headerPctSp = if (isTall) 22.sp else 18.sp
    val headerInTargetSp = if (isTall) 10.sp else 8.sp
    val refreshIconSize = if (isTall) 16.dp else 13.dp

    val barH = if (isTall) 14f else 9f
    val barW = (w - (outerPadding.value * 2)).coerceAtLeast(100f)

    val tfLabel = AnalyticsWindow.fromHours(effectiveHours).label

    val unitStr = Format.glucoseUnit(useImperial)
    val targetRangeStr = "Target ${thresholds.targetLow.toInt()}–${thresholds.targetHigh.toInt()} $unitStr ($tfLabel)"

    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Palette.BgOuter))
            .cornerRadius(24.dp)
            .padding(outerPadding)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        // Header
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Column {
                Text("Time in Range", style = style(Palette.TextPrimary, headerTitleSp, bold = true))
                Text(targetRangeStr, style = style(Palette.TextSecondary, headerSubSp))
            }
            Spacer(GlanceModifier.defaultWeight())
            Row(verticalAlignment = Alignment.Vertical.Bottom) {
                Text("${stats.inRangePct}%", style = style(Palette.ZoneGreen, headerPctSp, bold = true))
                Spacer(GlanceModifier.width(3.dp))
                Text("In target", style = style(Palette.TextSecondary, headerInTargetSp))
            }
            Spacer(GlanceModifier.width(6.dp))
            Image(
                provider = ImageProvider(R.drawable.ic_refresh),
                contentDescription = "Refresh",
                modifier = GlanceModifier.size(refreshIconSize)
                    .clickable(actionRunCallback<RefreshActionCallback>()),
                colorFilter = ColorFilter.tint(ColorProvider(Palette.TextSecondary))
            )
        }
        Spacer(GlanceModifier.height(if (isTall) 4.dp else 2.dp))

        // Timeframe Selector Chips Row
        val chipOptions = listOf(168 to "7d", 336 to "14d", 720 to "30d", 2160 to "90d")
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Horizontal.Start
        ) {
            chipOptions.forEachIndexed { index, (hrs, label) ->
                val isSelected = effectiveHours == hrs
                Box(
                    modifier = GlanceModifier
                        .cornerRadius(12.dp)
                        .background(ColorProvider(if (isSelected) Palette.Green else Palette.PillUnselectedBg))
                        .padding(horizontal = if (isTall) 10.dp else 8.dp, vertical = if (isTall) 5.dp else 4.dp)
                        .clickable(actionRunCallback<SetTirTimeframeActionCallback>(actionParametersOf(TirTimeframeKey to hrs))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = style(
                            color = if (isSelected) Color.Black else Palette.TextPrimary,
                            size = if (isTall) 11.sp else 10.sp,
                            bold = true
                        ),
                        maxLines = 1
                    )
                }
                if (index < chipOptions.lastIndex) {
                    Spacer(GlanceModifier.width(5.dp))
                }
            }
        }
        Spacer(GlanceModifier.height(if (isTall) 6.dp else 4.dp))

        // Stacked horizontal 5-segment progress bar
        val bmp = remember(stats, barW, barH) {
            ChartBitmapGenerator.tirStackedBar(
                dpToPx(barW, density), dpToPx(barH, density), stats
            )
        }
        Image(
            provider = ImageProvider(bmp),
            contentDescription = "Time in range breakdown bar",
            modifier = GlanceModifier.fillMaxWidth().height(barH.dp),
            contentScale = ContentScale.FillBounds
        )
        Spacer(GlanceModifier.height(if (isTall) 6.dp else 4.dp))

        val vhLabel = "> ${thresholds.veryHigh.toInt()} $unitStr"
        val hLabel = "${thresholds.targetHigh.toInt()}–${thresholds.veryHigh.toInt()} $unitStr"
        val tLabel = "${thresholds.targetLow.toInt()}–${thresholds.targetHigh.toInt()} $unitStr"
        val lLabel = "${thresholds.urgentLow.toInt()}–${thresholds.targetLow.toInt()} $unitStr"
        val ulLabel = "< ${thresholds.urgentLow.toInt()} $unitStr"

        // Breakdown items
        Column(modifier = GlanceModifier.fillMaxWidth()) {
            ZoneRow(Palette.ZoneRed, "Very High", vhLabel, "${stats.veryHighPct}%", isTall)
            ZoneRow(Palette.ZoneAmber, "Elevated", hLabel, "${stats.highPct}%", isTall)
            ZoneRow(Palette.ZoneGreen, "In Range", tLabel, "${stats.inRangePct}%", isTall)
            ZoneRow(Palette.ZoneYellow, "Low Warning", lLabel, "${stats.lowPct}%", isTall)
            ZoneRow(Palette.ZoneRed, "Urgent Low", ulLabel, "${stats.urgentLowPct}%", isTall)
        }

        Spacer(GlanceModifier.defaultWeight())

        val avgValStr = if (stats.isEmpty) "--" else if (useImperial) stats.avgMgdl.toString() else String.format(
            Locale.US, "%.1f", stats.avgMgdl / 18.016f)
        val gmiValStr = if (stats.isEmpty) "--" else String.format(Locale.US, "%.1f", stats.gmi)
        val cvValStr = if (stats.isEmpty) "--" else "${stats.cvPct}%"

        Row(modifier = GlanceModifier.fillMaxWidth()) {
            MiniTile(GlanceModifier.defaultWeight(), "Average", avgValStr, if (stats.isEmpty) "" else unitStr, isTall)
            Spacer(GlanceModifier.width(6.dp))
            MiniTile(GlanceModifier.defaultWeight(), "GMI (est. A1c)", gmiValStr, if (stats.isEmpty) "" else "%", isTall)
            Spacer(GlanceModifier.width(6.dp))
            MiniTile(GlanceModifier.defaultWeight(), "Variability", cvValStr, if (stats.isEmpty) "" else "%", isTall)
        }
    }
}

@Composable
private fun ZoneRow(
    color: Color,
    label: String,
    range: String,
    pct: String,
    isTall: Boolean
) {
    val vPad = if (isTall) 2.5.dp else 1.dp
    val dotSize = if (isTall) 7.dp else 5.5.dp
    val labelSp = if (isTall) 12.sp else 9.5.sp
    val rangeSp = if (isTall) 10.sp else 7.5.sp
    val pctSp = if (isTall) 12.sp else 9.5.sp

    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = vPad),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Box(
            modifier = GlanceModifier
                .size(dotSize)
                .background(ColorProvider(color))
                .cornerRadius(dotSize / 2)
        ) {}
        Spacer(GlanceModifier.width(6.dp))
        Text(label, style = style(Palette.TextPrimary, labelSp, bold = true), maxLines = 1)
        Spacer(GlanceModifier.width(6.dp))
        Text(range, style = style(Palette.TextSecondary, rangeSp), maxLines = 1)
        Spacer(GlanceModifier.defaultWeight())
        Text(pct, style = style(Palette.TextPrimary, pctSp, bold = true), maxLines = 1)
    }
}

@Composable
private fun MiniTile(
    modifier: GlanceModifier,
    label: String,
    valStr: String,
    unitStr: String,
    isTall: Boolean
) {
    val vPad = if (isTall) 8.dp else 4.dp
    val hPad = if (isTall) 8.dp else 4.dp
    val labelSp = if (isTall) 11.sp else 8.sp
    val valSp = if (isTall) 19.sp else 13.sp
    val unitSp = if (isTall) 10.sp else 8.sp
    val gap = if (isTall) 3.dp else 1.dp

    Column(
        modifier = modifier
            .background(ColorProvider(Color(0xFF1E2025)))
            .cornerRadius(14.dp)
            .padding(vertical = vPad, horizontal = hPad)
    ) {
        Text(label, style = style(Palette.TextSecondary, labelSp), maxLines = 1)
        Spacer(GlanceModifier.height(gap))
        Row(verticalAlignment = Alignment.Vertical.Bottom) {
            Text(valStr, style = style(Palette.TextPrimary, valSp, bold = true), maxLines = 1)
            Spacer(GlanceModifier.width(2.dp))
            Text(unitStr, style = style(Palette.TextSecondary, unitSp), maxLines = 1)
        }
    }
}
