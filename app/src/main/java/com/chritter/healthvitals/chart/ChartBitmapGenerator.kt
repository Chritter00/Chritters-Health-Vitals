package com.chritter.healthvitals.chart

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.chritter.healthvitals.model.GlucosePoint
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.HrBar
import com.chritter.healthvitals.model.SleepData
import com.chritter.healthvitals.model.TirStats
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Offscreen mini-charts drawn straight into ARGB bitmaps for Glance widgets.
 * Features multi-zone background shading, Catmull-Rom smooth spline curves,
 * and high-DPI rendering matching Samsung Health (One UI 9).
 */
object ChartBitmapGenerator {

    private const val MAX_W = 2400
    private const val MAX_H = 1200

    // One UI 9 Zone & Metric Colors
    private const val COLOR_RED = 0xFFFF453A.toInt()     // Very High / Urgent Low
    private const val COLOR_AMBER = 0xFFFF9F0A.toInt()   // Elevated
    private const val COLOR_GREEN = 0xFF22C55E.toInt()   // In Range / Standard Green (#22C55E)
    private const val COLOR_YELLOW = 0xFFFFD60A.toInt()  // Low Warning
    private const val COLOR_STEPS = 0xFF52D11D.toInt()   // Steps Green (#52D11D)
    private const val TRACK = 0xFF2A2D35.toInt()
    private const val CORAL = 0xFFEF4444.toInt()         // Heart Rate Coral Red (#EF4444)

    private fun bitmap(w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(w.coerceIn(8, MAX_W), h.coerceIn(8, MAX_H), Bitmap.Config.ARGB_8888)

    private fun getZoneColor(mgdl: Float, thresholds: GlucoseThresholds = GlucoseThresholds()): Int {
        return when {
            mgdl > thresholds.veryHigh -> COLOR_RED
            mgdl > thresholds.targetHigh -> COLOR_AMBER
            mgdl >= thresholds.targetLow -> COLOR_GREEN
            mgdl >= thresholds.urgentLow -> COLOR_YELLOW
            else -> COLOR_RED
        }
    }

    private data class Pt(val x: Float, val y: Float, val valMgdl: Float, val timeMs: Long = 0L)

    /** Catmull-Rom spline subdivision for smooth physiological curves & crisp zone color transitions */
    private fun buildSmoothSplinePoints(pts: List<Pt>, subdivisions: Int = 6): List<Pt> {
        if (pts.size < 2) return pts
        val result = ArrayList<Pt>()
        for (i in 0 until pts.size - 1) {
            val p0 = pts[max(0, i - 1)]
            val p1 = pts[i]
            val p2 = pts[i + 1]
            val p3 = pts[min(pts.size - 1, i + 2)]

            val minY = min(p1.y, p2.y)
            val maxY = max(p1.y, p2.y)
            val minVal = min(p1.valMgdl, p2.valMgdl)
            val maxVal = max(p1.valMgdl, p2.valMgdl)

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
                val rawV = p1.valMgdl + (p2.valMgdl - p1.valMgdl) * t
                val clampedV = rawV.coerceIn(minVal, maxVal)
                val time = p1.timeMs + ((p2.timeMs - p1.timeMs) * t).toLong()

                result.add(Pt(x, clampedY, clampedV, time))
            }
        }
        result.add(pts.last())
        return result
    }

    /**
     * High-DPI Multi-Zone CGM Chart (Libre 3 Style)
     */
    fun glucoseLine(
        wPx: Int, hPx: Int, points: List<GlucosePoint>, endMs: Long,
        windowHours: Int = 24,
        thresholds: GlucoseThresholds = GlucoseThresholds(),
        showAxis: Boolean = true,
        showXAxisLabels: Boolean = true,
        maxGlucose: Float = 350f,
        density: Float = 1f,
        dynamicYScale: Boolean = !showAxis
    ): Bitmap {
        val bmp = bitmap(wPx, hPx)
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()

        val maxPointMs = points.maxOfOrNull { it.timeMs } ?: 0L
        val effectiveEndMs = if (endMs > 0L) {
            maxOf(endMs, maxPointMs)
        } else if (maxPointMs > 0L) {
            maxPointMs
        } else {
            System.currentTimeMillis()
        }

        val startMs = effectiveEndMs - windowHours * 3_600_000L
        val pts = points
            .filter { it.timeMs in startMs..effectiveEndMs }
            .sortedBy { it.timeMs }
            .distinctBy { it.timeMs }

        val hasSpaceForAxis = showAxis && wPx >= 160 && hPx >= 80

        val padLeft = if (hasSpaceForAxis) 24f * density else 6f * density
        val padRight = if (hasSpaceForAxis) 44f * density else (if (dynamicYScale) 32f * density else 6f * density)
        val padTop = if (hasSpaceForAxis) 14f * density else 9f * density
        val padBottom = if (hasSpaceForAxis) 26f * density else 9f * density

        val plotW = (w - padLeft - padRight).coerceAtLeast(10f)
        val plotH = (h - padTop - padBottom).coerceAtLeast(10f)

        // Calculate Y-axis bounds: dynamic scaling for mini-charts or fixed 40–maxGlucose scale
        val (yMin, yMax) = if (dynamicYScale && pts.isNotEmpty()) {
            val minReading = pts.minOf { it.mgdl }
            val maxReading = pts.maxOf { it.mgdl }
            var lower = (minReading - 15f).coerceAtLeast(0f)
            var upper = (maxReading + 15f).coerceAtLeast(lower + 20f)
            if (upper - lower < 30f) {
                val mid = (upper + lower) / 2f
                lower = (mid - 15f).coerceAtLeast(0f)
                upper = lower + 30f
            }
            lower to upper
        } else {
            40f to max(maxGlucose, 200f)
        }

        fun valToY(v: Float): Float {
            val clamped = v.coerceIn(yMin, yMax)
            return padTop + plotH * (1f - (clamped - yMin) / (yMax - yMin))
        }

        fun timeToX(tMs: Long): Float {
            val windowMs = (windowHours * 3_600_000L).coerceAtLeast(1L)
            val elapsedMs = tMs - startMs
            val fraction = (elapsedMs.toFloat() / windowMs).coerceIn(0f, 1f)
            return padLeft + fraction * plotW
        }

        // 1. DRAW SHADED TARGET RANGE BAND (Libre 3 Style Target Band 70–180 mg/dL)
        c.save()
        val clipPath = Path().apply {
            addRoundRect(
                RectF(padLeft, padTop, padLeft + plotW, padTop + plotH),
                6f * density, 6f * density, Path.Direction.CW
            )
        }
        c.clipPath(clipPath)

        val yTop = valToY(yMax)
        val yVeryHigh = valToY(thresholds.veryHigh)
        val yTargetHigh = valToY(thresholds.targetHigh)
        val yTargetLow = valToY(thresholds.targetLow)
        val yUrgentLow = valToY(thresholds.urgentLow)
        val yBottom = valToY(yMin)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // Subtle Target Range Band (In Range Green Target)
        val zTargetTop = min(yTargetHigh, yTargetLow)
        if (yTargetLow > zTargetTop) {
            fillPaint.color = 0x2230D158.toInt()
            c.drawRect(padLeft, zTargetTop, padLeft + plotW, yTargetLow, fillPaint)
        }

        // Subtle Warning Tint Outside Target Range
        if (yVeryHigh > yTop) {
            fillPaint.color = 0x1AFF453A.toInt()
            c.drawRect(padLeft, yTop, padLeft + plotW, yVeryHigh, fillPaint)
        }

        val z2Top = min(yVeryHigh, yTargetHigh)
        if (yTargetHigh > z2Top) {
            fillPaint.color = 0x14FF9F0A.toInt()
            c.drawRect(padLeft, z2Top, padLeft + plotW, yTargetHigh, fillPaint)
        }

        val z4Top = min(yTargetLow, yUrgentLow)
        if (yUrgentLow > z4Top) {
            fillPaint.color = 0x1AFFD60A.toInt()
            c.drawRect(padLeft, z4Top, padLeft + plotW, yUrgentLow, fillPaint)
        }

        if (yBottom > yUrgentLow) {
            fillPaint.color = 0x26FF453A.toInt()
            c.drawRect(padLeft, yUrgentLow, padLeft + plotW, yBottom, fillPaint)
        }

        // 2. DASHED THRESHOLD REFERENCE LINES & GRIDLINES
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 1.2f * density
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
        }

        fun drawThresholdLine(valMgdl: Float, colorInt: Int) {
            if (valMgdl in yMin..yMax) {
                val y = valToY(valMgdl)
                dashPaint.color = colorInt
                c.drawLine(padLeft, y, padLeft + plotW, y, dashPaint)
            }
        }

        drawThresholdLine(thresholds.veryHigh, 0x55FF453A.toInt())
        drawThresholdLine(thresholds.targetHigh, 0x66FF9F0A.toInt())
        drawThresholdLine(thresholds.targetLow, 0x6630D158.toInt())
        drawThresholdLine(thresholds.urgentLow, 0x55FFD60A.toInt())
        dashPaint.pathEffect = null

        // Vertical time grid lines if axis enabled
        if (hasSpaceForAxis) {
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x22FFFFFF
                strokeWidth = 1f * density
            }
            val stepCount = 4
            for (i in 0..stepCount) {
                val gx = padLeft + (i.toFloat() / stepCount) * plotW
                c.drawLine(gx, padTop, gx, padTop + plotH, gridPaint)
            }
        }

        // 3. DRAW MULTI-COLORED SMOOTH SPLINE CURVE (STRICT GAP BREAKS)
        val coords = pts.map { pt -> Pt(timeToX(pt.timeMs), valToY(pt.mgdl), pt.mgdl, pt.timeMs) }

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = if (hasSpaceForAxis) 3.2f * density else 2.5f * density
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        if (coords.isNotEmpty()) {
            val solidGapMs = 15 * 60_000L // 15 min gap threshold for continuous spline segments
            val segments = ArrayList<List<Pt>>()
            var currentSegment = ArrayList<Pt>()
            currentSegment.add(coords[0])

            for (i in 0 until coords.size - 1) {
                val p1 = coords[i]
                val p2 = coords[i + 1]
                if (abs(p2.timeMs - p1.timeMs) <= solidGapMs) {
                    currentSegment.add(p2)
                } else {
                    segments.add(currentSegment)
                    currentSegment = ArrayList()
                    currentSegment.add(p2)
                }
            }
            if (currentSegment.isNotEmpty()) {
                segments.add(currentSegment)
            }

            val yBaseline = valToY(yMin)

            // Draw solid multi-zone spline segments and isolated dots (gaps > 15m remain completely open)
            for (segment in segments) {
                if (segment.size >= 2) {
                    val finePoints = buildSmoothSplinePoints(segment, 6)

                    // Draw subtle shaded area underneath the segment curve
                    val areaPath = Path().apply {
                        moveTo(finePoints[0].x, yBaseline)
                        lineTo(finePoints[0].x, finePoints[0].y)
                        for (i in 1 until finePoints.size) {
                            lineTo(finePoints[i].x, finePoints[i].y)
                        }
                        lineTo(finePoints.last().x, yBaseline)
                        close()
                    }
                    val avgVal = segment.map { it.valMgdl }.average().toFloat()
                    val areaColor = (getZoneColor(avgVal, thresholds) and 0x00FFFFFF) or 0x1A000000
                    val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = areaColor
                        style = Paint.Style.FILL
                    }
                    c.drawPath(areaPath, areaPaint)

                    // Draw smooth spline curve
                    for (i in 0 until finePoints.size - 1) {
                        val p0 = finePoints[i]
                        val p1 = finePoints[i + 1]
                        val midVal = (p0.valMgdl + p1.valMgdl) * 0.5f
                        strokePaint.color = getZoneColor(midVal, thresholds)
                        c.drawLine(p0.x, p0.y, p1.x, p1.y, strokePaint)
                    }
                } else if (segment.size == 1) {
                    val pt = segment[0]
                    if (pts.size > 1 || pt != pts.last()) {
                        val dotColor = getZoneColor(pt.valMgdl, thresholds)
                        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = dotColor
                            style = Paint.Style.FILL
                        }
                        val radius = if (hasSpaceForAxis) 4f * density else 3f * density
                        c.drawCircle(pt.x, pt.y, radius, dotPaint)
                    }
                }
            }
        }

        c.restore() // End clip

        // 4. DRAW TICKS & LABELS
        if (hasSpaceForAxis) {
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 11.5f * density
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                textAlign = Paint.Align.LEFT
                isSubpixelText = true
            }
            val fm = tp.fontMetrics
            val textHeight = fm.descent - fm.ascent

            val rawCandidates = listOf(
                thresholds.veryHigh to COLOR_RED,
                thresholds.targetHigh to COLOR_AMBER,
                thresholds.targetLow to COLOR_GREEN,
                thresholds.urgentLow to COLOR_YELLOW
            )

            data class TickItem(
                val valMgdl: Float,
                val color: Int,
                val y: Float,
                var yBase: Float,
                var omit: Boolean = false
            )

            val validTicks = rawCandidates
                .filter { (v, _) -> v in yMin..yMax }
                .map { (v, color) ->
                    val y = valToY(v)
                    TickItem(v, color, y, y + tp.textSize * 0.35f)
                }
                .filter { it.y in padTop..padTop + plotH }
                .sortedByDescending { it.valMgdl }

            // Prevent vertical overlap between adjacent threshold labels (e.g. 70 and 60)
            for (i in 0 until validTicks.size - 1) {
                val upper = validTicks[i]
                val lower = validTicks[i + 1]
                val dist = lower.y - upper.y

                if (dist < 1.2f * textHeight) {
                    if (dist < 0.8f * textHeight) {
                        // Space is too tight for both labels; omit lower label (e.g. 60) to prevent overlap
                        lower.omit = true
                    } else {
                        // Offset upper label slightly above its line and lower label slightly below
                        upper.yBase = upper.y - fm.descent
                        lower.yBase = lower.y - fm.ascent
                    }
                }
            }

            for (tick in validTicks) {
                if (!tick.omit) {
                    tp.color = tick.color
                    c.drawText(tick.valMgdl.toInt().toString(), padLeft + plotW + 6f * density, tick.yBase, tp)
                }
            }

            // X-AXIS TIME LABELS (Dynamically calculated based on exact windowHours duration ending at effectiveEndMs)
            if (showXAxisLabels) {
                val timeTp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFD1D1D6.toInt()
                    textSize = 11f * density
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                    isSubpixelText = true
                }

                val windowMs = windowHours * 3_600_000L
                val stepCount = 4
                for (i in 0..stepCount) {
                    val fraction = i.toFloat() / stepCount
                    val tickMs = startMs + (fraction * windowMs).toLong()
                    val label = formatTimeTick(tickMs, windowHours)
                    val rawLx = padLeft + fraction * plotW
                    val textWidth = timeTp.measureText(label)
                    val lx = rawLx.coerceIn(textWidth / 2f + 4f * density, w - textWidth / 2f - 4f * density)
                    c.drawText(label, lx, padTop + plotH + 18f * density, timeTp)
                }
            }
        } else if (dynamicYScale) {
            // Draw Dynamic Y-Axis Reference Labels (ceiling yMax and floor yMin)
            val refTp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF8E8E93.toInt()
                textSize = 9.5f * density
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                textAlign = Paint.Align.RIGHT
                isSubpixelText = true
            }

            val topLabel = yMax.roundToInt().toString()
            val bottomLabel = yMin.roundToInt().coerceAtLeast(0).toString()

            val fm = refTp.fontMetrics
            val topY = padTop - fm.ascent
            val bottomY = padTop + plotH - fm.descent
            val textRight = w - 3f * density

            c.drawText(topLabel, textRight, topY, refTp)
            c.drawText(bottomLabel, textRight, bottomY, refTp)
        }

        // 5. DRAW ACTIVE ENDPOINT MARKER
        if (coords.isNotEmpty()) {
            val lastPt = coords.last()
            val lastX = lastPt.x
            val lastY = lastPt.y
            val activeColor = getZoneColor(lastPt.valMgdl, thresholds)

            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = (activeColor and 0x00FFFFFF) or 0x47000000
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF17171A.toInt() }
            val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = activeColor }

            c.drawCircle(lastX, lastY, 7f * density, haloPaint)
            c.drawCircle(lastX, lastY, 4.5f * density, ringPaint)
            c.drawCircle(lastX, lastY, 3f * density, corePaint)
        }

        return bmp
    }

    private fun formatTimeTick(timeMs: Long, windowHours: Int): String {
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

    /**
     * Stacked 5-Segment Horizontal Progress Bar for Time In Range
     */
    fun tirStackedBar(wPx: Int, hPx: Int, stats: TirStats): Bitmap {
        val bmp = bitmap(wPx, hPx)
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val rad = h / 2f
        val gap = 2f

        c.save()
        val outerPath = Path().apply { addRoundRect(RectF(0f, 0f, w, h), rad, rad, Path.Direction.CW) }
        c.clipPath(outerPath)

        // Draw track background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF222226.toInt() }
        c.drawRect(0f, 0f, w, h, bgPaint)

        val segments = listOf(
            stats.veryHighPct.toFloat() to COLOR_RED,
            stats.highPct.toFloat() to COLOR_AMBER,
            stats.inRangePct.toFloat() to COLOR_GREEN,
            stats.lowPct.toFloat() to COLOR_YELLOW,
            stats.urgentLowPct.toFloat() to COLOR_RED
        )

        var curX = 0f
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        for ((pct, color) in segments) {
            if (pct > 0f) {
                val segW = (w * (pct / 100f)).coerceAtLeast(1f)
                fillPaint.color = color
                c.drawRect(curX, 0f, (curX + segW - gap).coerceAtLeast(curX + 1f), h, fillPaint)
                curX += segW
            }
        }
        c.restore()
        return bmp
    }

    /**
     * Vertical min-max range bars across the day with a rounded coral pill snapped directly above the latest bar.
     */
    fun heartBars(
        wPx: Int, hPx: Int, bars: List<HrBar>, latestBpm: Int?,
        slots: Int = 16, density: Float = 1f
    ): Bitmap {
        val bmp = bitmap(wPx, hPx)
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        if (bars.isEmpty()) return bmp

        val pillH = if (latestBpm != null) (16f * density).coerceIn(13f, h * 0.38f) else 0f
        val top = if (pillH > 0f) pillH + 6f * density else 2f * density
        val bottom = h - 3f * density

        val lo = (bars.minOf { it.min } - 5).toFloat()
        val hi = max((bars.maxOf { it.max } + 5).toFloat(), lo + 40f)
        fun y(v: Float) = bottom - (v - lo) / (hi - lo).coerceAtLeast(1f) * (bottom - top)

        val totalSlots = max(slots, (bars.maxOfOrNull { it.slot } ?: 0) + 1)
        val slotW = w / totalSlots
        val barW = (slotW * 0.48f).coerceIn(3f, 12f)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CORAL }

        fun cx(slot: Int) = slotW * (slot + 0.5f)
        for (b in bars) {
            val yTop = y(b.max.toFloat())
            val yBot = max(y(b.min.toFloat()), yTop + barW)
            val rx = barW / 2f
            c.drawRoundRect(
                RectF(cx(b.slot) - rx, yTop, cx(b.slot) + rx, yBot.coerceAtMost(bottom)),
                rx, rx, barPaint
            )
        }

        if (latestBpm != null && bars.isNotEmpty()) {
            val latest = bars.maxByOrNull { it.slot } ?: bars.last()
            val latestBarTop = y(latest.max.toFloat())
            val text = latestBpm.toString()
            val textSp = (pillH * 0.64f).coerceAtLeast(10f * density)

            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                textSize = textSp
                textAlign = Paint.Align.CENTER
                isSubpixelText = true
            }

            val horizPad = 6f * density
            val pillW = (tp.measureText(text) + horizPad * 2f).coerceAtLeast(pillH * 1.15f)
            val centerX = cx(latest.slot).coerceIn(pillW / 2f + 2f * density, w - pillW / 2f - 2f * density)
            val desiredPillTop = latestBarTop - pillH - 2f * density
            val pillTop = desiredPillTop.coerceIn(2f * density, (bottom - pillH).coerceAtLeast(2f * density))
            val pill = RectF(centerX - pillW / 2f, pillTop, centerX + pillW / 2f, pillTop + pillH)

            // High-contrast badge background
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF4D161C.toInt()
                style = Paint.Style.FILL
            }
            c.drawRoundRect(pill, pillH / 2f, pillH / 2f, bgPaint)

            // Bright coral outline border
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFF4D79.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 1.2f * density
            }
            c.drawRoundRect(pill, pillH / 2f, pillH / 2f, borderPaint)

            val fm = tp.fontMetrics
            c.drawText(text, pill.centerX(), pill.centerY() - (fm.ascent + fm.descent) / 2f, tp)
        }
        return bmp
    }

    /** Rounded horizontal progress bar. */
    fun progressBar(wPx: Int, hPx: Int, fraction: Float, fillColor: Int = COLOR_STEPS): Bitmap {
        val bmp = bitmap(wPx, hPx)
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val rad = h / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = TRACK
        c.drawRoundRect(RectF(0f, 0f, w, h), rad, rad, p)
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) {
            p.color = fillColor
            val fillW = max(h, w * f)
            c.drawRoundRect(RectF(0f, 0f, fillW, h), rad, rad, p)
        }
        return bmp
    }

    /** Horizontal multi-segment bar for sleep stages (Deep, Light, REM, Awake). */
    fun sleepBar(wPx: Int, hPx: Int, sleep: SleepData): Bitmap {
        val bmp = bitmap(wPx, hPx)
        val c = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val rad = h / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.color = TRACK
        c.drawRoundRect(RectF(0f, 0f, w, h), rad, rad, p)

        val total = (sleep.deepMin + sleep.remMin + sleep.lightMin + sleep.awakeMin).coerceAtLeast(1).toFloat()
        if (total <= 0f) return bmp

        val segments = listOf(
            (w * (sleep.deepMin / total)) to 0xFF7C4DFF.toInt(),
            (w * (sleep.lightMin / total)) to 0xFF4DA6FF.toInt(),
            (w * (sleep.remMin / total)) to 0xFF00E5FF.toInt(),
            (w * (sleep.awakeMin / total)) to 0xFFFF4D79.toInt()
        )

        c.save()
        val path = Path().apply { addRoundRect(RectF(0f, 0f, w, h), rad, rad, Path.Direction.CW) }
        c.clipPath(path)

        var curX = 0f
        for ((segW, color) in segments) {
            if (segW > 0f) {
                p.color = color
                c.drawRect(curX, 0f, curX + segW, h, p)
                curX += segW
            }
        }
        c.restore()
        return bmp
    }
}