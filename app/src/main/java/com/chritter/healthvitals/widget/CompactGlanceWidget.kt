@file:Suppress("RestrictedApi")

package com.chritter.healthvitals.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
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
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.SnapshotStore
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.model.getZoneMeta
import com.chritter.healthvitals.ui.Palette
import com.chritter.healthvitals.util.Format

/** Widget 2: compact 3x2 card (Daily Snapshot). */
class CompactGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = SnapshotStore(context).load()
        val prefs = AppPrefs(context)
        provideContent { CompactContent(snap, prefs, prefs.stepGoal, prefs.useImperial) }
    }
}

@Composable
private fun CompactContent(snap: VitalsSnapshot?, prefs: AppPrefs, goal: Int, useImperial: Boolean) {
    val size = LocalSize.current
    val h = size.height.value
    val isTall = h >= 160f

    val padHoriz = 12.dp
    val padVert = if (isTall) 10.dp else 6.dp
    val titleSp = if (isTall) 14.sp else 12.5.sp
    val labelSp = if (isTall) 12.5.sp else 11.5.sp
    val valueSp = if (isTall) 12.5.sp else 11.5.sp
    val iconSize = if (isTall) 16.dp else 14.dp
    val refreshSize = if (isTall) 16.dp else 14.dp
    val rowVPad = if (isTall) 3.dp else 1.5.dp

    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Palette.BgOuter))
            .cornerRadius(24.dp)
            .padding(horizontal = padHoriz, vertical = padVert)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
            Text(
                "Daily Snapshot",
                style = style(Palette.TextPrimary, titleSp, bold = true)
            )
            Spacer(GlanceModifier.defaultWeight())
            Image(
                provider = ImageProvider(R.drawable.ic_refresh),
                contentDescription = "Refresh",
                modifier = GlanceModifier.size(refreshSize)
                    .clickable(actionRunCallback<RefreshActionCallback>()),
                colorFilter = ColorFilter.tint(ColorProvider(Palette.TextSecondary))
            )
        }

        Spacer(GlanceModifier.height(if (isTall) 4.dp else 2.dp))

        val g = snap?.glucose?.latest()
        val gMeta = g?.let { getZoneMeta(it.mgdl, prefs.thresholds) }
        val gColor = gMeta?.color ?: Palette.Green
        val hr = snap?.heart?.latestBpm
        val steps = snap?.steps?.total ?: 0L
        val distStr = Format.distance(steps, useImperial)
        val sleep = snap?.sleep
        val ox = snap?.spo2
        val wt = snap?.weight

        Column(modifier = GlanceModifier.fillMaxWidth()) {
            CompactRow(
                R.drawable.blood_glucose, gColor, "Blood Glucose", g?.let { Format.glucose(it.mgdl, useImperial) },
                labelSp = labelSp, valueSp = valueSp, iconSize = iconSize, vPad = rowVPad
            )
            CompactRow(
                R.drawable.ic_heart_pulse, Palette.HeartRate, "Heart Rate", hr?.let { "$it bpm" }, isBadge = true,
                labelSp = labelSp, valueSp = valueSp, iconSize = iconSize, vPad = rowVPad
            )
            CompactRow(
                R.drawable.shoe, Palette.Steps, "Steps",
                if (steps > 0) "${Format.int(steps)}${if (distStr.isNotEmpty()) " ($distStr)" else ""}" else null,
                iconTint = Palette.Steps,
                labelSp = labelSp, valueSp = valueSp, iconSize = if (isTall) 18.dp else 16.dp, vPad = rowVPad
            )
            CompactRow(
                R.drawable.moon_stars_24px, Palette.Sleep, "Sleep",
                sleep?.let { Format.duration(it.asleepMin) },
                iconTint = Palette.Sleep,
                labelSp = labelSp, valueSp = valueSp, iconSize = iconSize, vPad = rowVPad
            )
            CompactRow(
                R.drawable.spo2, Palette.SpO2, "SpO2 (Avg)",
                ox?.let { "${(it.avgPercent ?: it.percent).toInt()}%" },
                iconTint = Palette.SpO2,
                labelSp = labelSp, valueSp = valueSp, iconSize = iconSize, vPad = rowVPad
            )
            CompactRow(
                R.drawable.monitor_weight, Palette.Weight, "Weight",
                wt?.let { Format.weight(it.kg, useImperial) },
                iconTint = Palette.Weight,
                labelSp = labelSp, valueSp = valueSp, iconSize = iconSize, vPad = rowVPad
            )
        }
    }
}

@Composable
private fun CompactRow(
    iconRes: Int,
    valueColor: Color,
    label: String,
    valueStr: String?,
    iconTint: Color? = null,
    isBadge: Boolean = false,
    labelSp: TextUnit = 11.5.sp,
    valueSp: TextUnit = 11.5.sp,
    iconSize: Dp = 14.dp,
    vPad: Dp = 1.5.dp
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = vPad),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = label,
            modifier = GlanceModifier.size(iconSize),
            colorFilter = iconTint?.let { ColorFilter.tint(ColorProvider(it)) }
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(label, style = style(Palette.TextPrimary, labelSp), maxLines = 1)
        Spacer(GlanceModifier.defaultWeight())
        if (valueStr == null) {
            Text("No data", style = style(Palette.TextSecondary, (valueSp.value - 1f).sp), maxLines = 1)
        } else if (isBadge) {
            Box(
                modifier = GlanceModifier
                    .background(ColorProvider(valueColor))
                    .cornerRadius(8.dp)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(valueStr, style = style(Color.White, (valueSp.value - 1f).sp, bold = true), maxLines = 1)
            }
        } else {
            Text(valueStr, style = style(valueColor, valueSp, bold = true), maxLines = 1)
        }
    }
}
