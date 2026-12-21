package com.chritter.healthvitals.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chritter.healthvitals.data.getReadinessLabel
import com.chritter.healthvitals.model.DailyEnergyScore
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

fun energyScoreTierColor(score: Int?): Color = when {
    score == null -> Palette.TextSecondary
    else -> Palette.EnergyScore
}

@Composable
fun EnergyScoreChartCard(
    energyScoreState: EnergyScoreUiState,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
    position: CardPiecePosition = CardPiecePosition.FULL,
    compactCardDensity: Boolean = false,
    showSyncTimestamps: Boolean = false,
    lastSyncedAtMs: Long? = null
) {
    val today = remember { LocalDate.now(ZoneId.systemDefault()) }
    val last7Dates = remember(today) { (6 downTo 0).map { today.minusDays(it.toLong()) } }
    val history = remember(energyScoreState.history7Days, last7Dates) {
        val scoreMap = energyScoreState.history7Days.associateBy { it.date }
        last7Dates.map { date -> scoreMap[date] ?: DailyEnergyScore(date, null) }
    }
    val (validScores, avgBadgeText) = remember(history) {
        val scores = history.mapNotNull { it.score }
        val avg = if (scores.isNotEmpty()) scores.average().roundToInt() else null
        val badge = if (avg != null) "7d Avg: $avg" else "7d Avg: --"
        Pair(scores, badge)
    }

    val textPaint = remember {
        Paint().apply {
            color = android.graphics.Color.parseColor("#636366")
            typeface = Typeface.DEFAULT
        }
    }
    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.parseColor("#8E8E93")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT
        }
    }
    val valPaint = remember {
        Paint().apply {
            color = android.graphics.Color.parseColor("#FCC01E")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }

    val showHeader = position == CardPiecePosition.FULL || position == CardPiecePosition.TOP
    val showBody = position == CardPiecePosition.FULL || position == CardPiecePosition.BOTTOM

    OneUICardPiece(
        position = position,
        title = if (showHeader) "Energy Score" else null,
        titleIcon = if (showHeader) {
            {
                BoltIcon(
                    color = Palette.EnergyScore,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else null,
        compactCardDensity = compactCardDensity,
        showSyncTimestamps = if (showBody) showSyncTimestamps else false,
        lastSyncedAtMs = lastSyncedAtMs,
        modifier = modifier,
        headerBadge = if (showHeader) {
            {
                Box(
                    modifier = Modifier
                        .background(Palette.SurfacePill, Palette.PillShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = avgBadgeText,
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else null
    ) {
        if (energyScoreState.latestScore == null && validScores.isEmpty()) {
            if (showBody) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRequestPermission() }
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "No Samsung Health energy score data available.",
                            color = Palette.TextSecondary,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Tap here to grant permission or sync",
                            color = Palette.EnergyScore,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showHeader) {
                    // Readout row above chart
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val latest = energyScoreState.latestScore
                            ?: history.mapNotNull { it.score }.lastOrNull()
                        val tierColor = energyScoreTierColor(latest)
                        val labelText = if (energyScoreState.readinessLabel.isNotEmpty()) {
                            energyScoreState.readinessLabel
                        } else if (latest != null) {
                            getReadinessLabel(latest)
                        } else {
                            "--"
                        }

                        Text(
                            text = if (labelText.isNotEmpty()) labelText else "--",
                            color = Palette.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = if (latest != null) "$latest / 100" else "--",
                            color = tierColor,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (showBody) {
                    // 7-Day Chart Canvas
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    ) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {}
                        ) {
                            val width = size.width
                            val height = size.height

                            val labelAreaHeight = 24.dp.toPx()
                            val topMargin = 20.dp.toPx()
                            val plotHeight = height - labelAreaHeight - topMargin
                            val plotBottom = height - labelAreaHeight

                            // Grid lines at 100 and 50
                            val y100 = topMargin
                            val y50 = topMargin + plotHeight * 0.5f

                            val stroke1Px = 1.dp.toPx()
                            val pad4Px = 4.dp.toPx()
                            val corner6Px = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                            val corner2Px = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                            // Draw dashed guide lines
                            drawLine(
                                color = Palette.CardBorder,
                                start = Offset(0f, y100),
                                end = Offset(width, y100),
                                strokeWidth = stroke1Px,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                            )
                            drawLine(
                                color = Palette.CardBorder,
                                start = Offset(0f, y50),
                                end = Offset(width, y50),
                                strokeWidth = stroke1Px,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                            )

                            // Guide line text labels
                            textPaint.textSize = 10.dp.toPx()
                            drawContext.canvas.nativeCanvas.drawText("100", 0f, y100 - pad4Px, textPaint)
                            drawContext.canvas.nativeCanvas.drawText("50", 0f, y50 - pad4Px, textPaint)

                            val itemCount = 7
                            val colWidth = width / itemCount
                            val barWidth = 24.dp.toPx().coerceAtMost(colWidth * 0.55f)

                            val dayFormatter = DateTimeFormatter.ofPattern("EEE", Locale.US)
                            val text11Px = 11.dp.toPx()
                            labelPaint.textSize = text11Px
                            valPaint.textSize = text11Px

                            val yTextPos = height - pad4Px

                            for (i in 0 until itemCount) {
                                val item = history.getOrNull(i)
                                val dayCenterX = i * colWidth + colWidth / 2f
                                val dayLabel = item?.date?.format(dayFormatter) ?: ""

                                // X-axis Day Label
                                drawContext.canvas.nativeCanvas.drawText(
                                    dayLabel,
                                    dayCenterX,
                                    yTextPos,
                                    labelPaint
                                )

                                // Bar & Value Label
                                val score = item?.score
                                val barLeft = dayCenterX - barWidth / 2f

                                if (score != null && score > 0) {
                                    val scoreFraction = (score.coerceIn(0, 100) / 100f)
                                    val barHeight = plotHeight * scoreFraction
                                    val barTop = plotBottom - barHeight
                                    val barColor = energyScoreTierColor(score)

                                    // Draw bar
                                    drawRoundRect(
                                        color = barColor,
                                        topLeft = Offset(barLeft, barTop),
                                        size = Size(barWidth, barHeight),
                                        cornerRadius = corner6Px
                                    )

                                    // Numeric value above bar
                                    drawContext.canvas.nativeCanvas.drawText(
                                        score.toString(),
                                        dayCenterX,
                                        (barTop - pad4Px).coerceAtLeast(topMargin),
                                        valPaint
                                    )
                                } else {
                                    // Subtle placeholder bar for missing day
                                    drawRoundRect(
                                        color = Palette.CardBorder,
                                        topLeft = Offset(barLeft, plotBottom - pad4Px),
                                        size = Size(barWidth, pad4Px),
                                        cornerRadius = corner2Px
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
