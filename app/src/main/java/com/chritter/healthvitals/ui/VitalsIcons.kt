package com.chritter.healthvitals.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chritter.healthvitals.R

@Composable
fun CircularMetricBadge(
    bgTint: Color,
    size: Dp = 44.dp,
    icon: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .background(bgTint, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
fun GlucometerBadgeIcon(modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val greenColor = Color(0xFF26C852)

        // Draw rounded rectangle frame
        drawRoundRect(
            color = greenColor,
            topLeft = Offset(0f, 0f),
            size = Size(w, h),
            cornerRadius = CornerRadius(w * 0.2f, h * 0.2f),
            style = Stroke(width = w * 0.12f)
        )
        // Draw top screen line
        drawLine(
            color = greenColor,
            start = Offset(w * 0.25f, h * 0.3f),
            end = Offset(w * 0.75f, h * 0.3f),
            strokeWidth = w * 0.12f,
            cap = StrokeCap.Round
        )
        // Draw bottom 4 grid dots/buttons
        drawCircle(greenColor, w * 0.08f, Offset(w * 0.35f, h * 0.6f))
        drawCircle(greenColor, w * 0.08f, Offset(w * 0.65f, h * 0.6f))
        drawCircle(greenColor, w * 0.08f, Offset(w * 0.35f, h * 0.8f))
        drawCircle(greenColor, w * 0.08f, Offset(w * 0.65f, h * 0.8f))
    }
}

/** 1. Glucose: Green Droplet / Sensor */
@Composable
fun GlucoseIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(26.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.blood_glucose),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** 2. Heart Rate: Coral Red Heart with Pulse Line */
@Composable
fun HeartIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(26.dp)) {
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            val heartPath = Path().apply {
                moveTo(12f, 21.5f)
                lineTo(10.5f, 20.15f)
                cubicTo(5.2f, 15.35f, 1.5f, 12f, 1.5f, 8f)
                cubicTo(1.5f, 4.8f, 4.0f, 2.3f, 7.2f, 2.3f)
                cubicTo(9.0f, 2.3f, 10.7f, 3.1f, 12f, 4.5f)
                cubicTo(13.3f, 3.1f, 15.0f, 2.3f, 16.8f, 2.3f)
                cubicTo(20.0f, 2.3f, 22.5f, 4.8f, 22.5f, 8f)
                cubicTo(22.5f, 12f, 18.8f, 15.35f, 13.5f, 20.15f)
                lineTo(12f, 21.5f)
                close()
            }
            drawPath(path = heartPath, color = color)

            val pulsePath = Path().apply {
                moveTo(4.5f, 11.5f)
                lineTo(8.0f, 11.5f)
                lineTo(10.0f, 7.5f)
                lineTo(12.5f, 15.5f)
                lineTo(15.0f, 9.5f)
                lineTo(16.5f, 11.5f)
                lineTo(19.5f, 11.5f)
            }
            drawPath(
                path = pulsePath,
                color = Palette.BgOuter,
                style = Stroke(
                    width = 2.2f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

/** 3. Steps: Shoe */
@Composable
fun StepsIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(26.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.shoe),
        contentDescription = null,
        tint = color,
        modifier = modifier.graphicsLayer(scaleX = 1.28f, scaleY = 1.28f)
    )
}

/** 4. Sleep: Moon & Stars */
@Composable
fun SleepIcon(color: Color = Palette.Sleep, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.moon_stars_24px),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** 5. SpO2: Oxygen Droplet */
@Composable
fun Spo2Icon(color: Color = Palette.SpO2, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.spo2),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** 6. Weight: Monitor Scale */
@Composable
fun WeightIcon(color: Color = Palette.Weight, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.monitor_weight),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** 7. Calories: Flame */
@Composable
fun FlameIcon(color: Color = Palette.Calories, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.flame),
        contentDescription = null,
        tint = color,
        modifier = modifier.graphicsLayer(scaleX = 1.25f, scaleY = 1.25f)
    )
}

/** Settings Gear Icon */
@Composable
fun GearIcon(color: Color = Palette.TextPrimary, modifier: Modifier = Modifier.size(24.dp)) {
    val gearPath = remember {
        PathParser().parsePathString(
            "M19.14 12.94c0.04-0.3 0.06-0.61 0.06-0.94 0-0.33-0.02-0.64-0.07-0.94l2.03-1.58c0.18-0.14 0.23-0.41 0.12-0.61l-1.92-3.32c-0.12-0.22-0.37-0.29-0.59-0.22l-2.39 0.96c-0.5-0.38-1.03-0.7-1.62-0.94l-0.36-2.54c-0.04-0.24-0.24-0.41-0.48-0.41l-3.84 0c-0.24 0-0.43 0.17-0.47 0.41l-0.36 2.54c-0.59 0.24-1.13 0.57-1.62 0.94l-2.39-0.96c-0.22-0.08-0.47 0-0.59 0.22l-1.92 3.32c-0.12 0.21-0.07 0.47 0.12 0.61l2.03 1.58c-0.05 0.3-0.07 0.62-0.07 0.94 0 0.32 0.02 0.64 0.07 0.94l-2.03 1.58c-0.18 0.14-0.23 0.41-0.12 0.61l1.92 3.32c0.12 0.22 0.37 0.29 0.59 0.22l2.39-0.96c0.5 0.38 1.03 0.7 1.62 0.94l0.36 2.54c0.05 0.24 0.24 0.41 0.48 0.41l3.84 0c0.24 0 0.44-0.17 0.47-0.41l0.36-2.54c0.59-0.24 1.13-0.56 1.62-0.94l2.39 0.96c0.22 0.08 0.47 0 0.59-0.22l1.92-3.32c0.12-0.22 0.07-0.47-0.12-0.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6 0-1.98 1.62-3.6 3.6-3.6 1.98 0 3.6 1.62 3.6 3.6 0 1.98-1.62 3.6-3.6 3.6z"
        ).toPath()
    }
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            drawPath(path = gearPath, color = color)
        }
    }
}

/** Back Arrow Icon */
@Composable
fun BackArrowIcon(color: Color = Palette.TextPrimary, modifier: Modifier = Modifier.size(24.dp)) {
    val arrowPath = remember {
        PathParser().parsePathString(
            "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"
        ).toPath()
    }
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            drawPath(path = arrowPath, color = color)
        }
    }
}

/** Drag Handle Icon (3 horizontal bars) */
@Composable
fun DragHandleIcon(color: Color = Palette.TextSecondary, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeW = w * 0.12f
        drawLine(color = color, start = Offset(w * 0.2f, h * 0.3f), end = Offset(w * 0.8f, h * 0.3f), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(color = color, start = Offset(w * 0.2f, h * 0.5f), end = Offset(w * 0.8f, h * 0.5f), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(color = color, start = Offset(w * 0.2f, h * 0.7f), end = Offset(w * 0.8f, h * 0.7f), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

/** Vertical 3 Dots Icon (More Options) */
@Composable
fun MoreVertIcon(color: Color = Palette.TextSecondary, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = w * 0.09f
        drawCircle(color = color, radius = r, center = Offset(w * 0.5f, h * 0.25f))
        drawCircle(color = color, radius = r, center = Offset(w * 0.5f, h * 0.50f))
        drawCircle(color = color, radius = r, center = Offset(w * 0.5f, h * 0.75f))
    }
}

/** Up Arrow Icon */
@Composable
fun UpArrowIcon(color: Color = Palette.TextPrimary, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.2f, h * 0.65f)
            lineTo(w * 0.5f, h * 0.35f)
            lineTo(w * 0.8f, h * 0.65f)
        }
        drawPath(path = path, color = color, style = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Down Arrow Icon */
@Composable
fun DownArrowIcon(color: Color = Palette.TextPrimary, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.2f, h * 0.35f)
            lineTo(w * 0.5f, h * 0.65f)
            lineTo(w * 0.8f, h * 0.35f)
        }
        drawPath(path = path, color = color, style = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Bolt Icon (Lightning Bolt) */
@Composable
fun BoltIcon(color: Color = Palette.EnergyScore, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.bolt),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** Thermometer Icon (Skin Temp) */
@Composable
fun ThermometerIcon(color: Color = Color(0xFFFF9500), modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            val tubePath = Path().apply {
                moveTo(14f, 13.5f)
                lineTo(14f, 5f)
                cubicTo(14f, 3.9f, 13.1f, 3f, 12f, 3f)
                cubicTo(10.9f, 3f, 10f, 3.9f, 10f, 5f)
                lineTo(10f, 13.5f)
                cubicTo(8.8f, 14.4f, 8f, 15.9f, 8f, 17.5f)
                cubicTo(8f, 19.7f, 9.8f, 21.5f, 12f, 21.5f)
                cubicTo(14.2f, 21.5f, 16f, 19.7f, 16f, 17.5f)
                cubicTo(16f, 15.9f, 15.2f, 14.4f, 14f, 13.5f)
                close()
            }
            drawPath(path = tubePath, color = color, style = Stroke(width = 1.8f))
            drawCircle(color = color, radius = 2.5f, center = Offset(12f, 17.5f))
            drawLine(color = color, start = Offset(12f, 17.5f), end = Offset(12f, 9f), strokeWidth = 1.8f, cap = StrokeCap.Round)
        }
    }
}

/** Stress Icon */
@Composable
fun StressIcon(color: Color = Color(0xFFFF9F0A), modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.ic_stress_head),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** Stopwatch / Timer Icon (Quick Measure) */
@Composable
fun StopwatchIcon(color: Color = Palette.TextSecondary, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            drawLine(color = color, start = Offset(9.5f, 2.5f), end = Offset(14.5f, 2.5f), strokeWidth = 2f, cap = StrokeCap.Round)
            drawLine(color = color, start = Offset(12f, 2.5f), end = Offset(12f, 5f), strokeWidth = 2f, cap = StrokeCap.Round)
            drawCircle(
                color = color,
                radius = 7.5f,
                center = Offset(12f, 13.5f),
                style = Stroke(width = 1.8f)
            )
            drawLine(
                color = color,
                start = Offset(12f, 13.5f),
                end = Offset(12f, 9.5f),
                strokeWidth = 1.6f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(12f, 13.5f),
                end = Offset(15f, 13.5f),
                strokeWidth = 1.6f,
                cap = StrokeCap.Round
            )
        }
    }
}

/** Sparkle / AI Icon */
@Composable
fun SparkleIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            val mainSparkle = Path().apply {
                moveTo(12f, 2f)
                cubicTo(12f, 7f, 13f, 8f, 18f, 8f)
                cubicTo(13f, 8f, 12f, 9f, 12f, 14f)
                cubicTo(12f, 9f, 11f, 8f, 6f, 8f)
                cubicTo(11f, 8f, 12f, 7f, 12f, 2f)
                close()
            }
            drawPath(path = mainSparkle, color = color)

            val smallSparkle = Path().apply {
                moveTo(17f, 12f)
                cubicTo(17f, 15f, 17.5f, 15.5f, 20.5f, 15.5f)
                cubicTo(17.5f, 15.5f, 17f, 16f, 17f, 19f)
                cubicTo(17f, 16f, 16.5f, 15.5f, 13.5f, 15.5f)
                cubicTo(16.5f, 15.5f, 17f, 15f, 17f, 12f)
                close()
            }
            drawPath(path = smallSparkle, color = color)
        }
    }
}

/** Checkmark Circle Icon (Doing Well) */
@Composable
fun CheckmarkCircleIcon(color: Color = Color(0xFF4CAF50), modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawCircle(color = color, radius = w * 0.45f, center = Offset(w * 0.5f, h * 0.5f))
        val checkPath = Path().apply {
            moveTo(w * 0.3f, h * 0.5f)
            lineTo(w * 0.45f, h * 0.65f)
            lineTo(w * 0.7f, h * 0.35f)
        }
        drawPath(path = checkPath, color = Color.Black, style = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Warning Triangle Icon (Needs Improvement) */
@Composable
fun WarningTriangleIcon(color: Color = Color(0xFFFF9F0A), modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val triPath = Path().apply {
            moveTo(w * 0.5f, h * 0.12f)
            lineTo(w * 0.9f, h * 0.88f)
            lineTo(w * 0.1f, h * 0.88f)
            close()
        }
        drawPath(path = triPath, color = color)
        drawLine(color = Color.Black, start = Offset(w * 0.5f, h * 0.38f), end = Offset(w * 0.5f, h * 0.62f), strokeWidth = w * 0.1f, cap = StrokeCap.Round)
        drawCircle(color = Color.Black, radius = w * 0.05f, center = Offset(w * 0.5f, h * 0.74f))
    }
}

/** Refresh Icon */
@Composable
fun RefreshIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawArc(
            color = color,
            startAngle = 45f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(w * 0.15f, h * 0.15f),
            size = Size(w * 0.7f, h * 0.7f),
            style = Stroke(width = w * 0.12f, cap = StrokeCap.Round)
        )
        val arrowPath = Path().apply {
            moveTo(w * 0.72f, h * 0.15f)
            lineTo(w * 0.92f, h * 0.28f)
            lineTo(w * 0.72f, h * 0.42f)
        }
        drawPath(path = arrowPath, color = color)
    }
}

/** AI Insights Tab Icon */
@Composable
fun AiInsightsIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.ic_ai_insights),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** Overview Tab Grid Icon */
@Composable
fun OverviewTabIcon(color: Color = LocalContentColor.current, modifier: Modifier = Modifier.size(26.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val corner = CornerRadius(w * 0.15f, h * 0.15f)
        val gap = w * 0.12f
        val boxW = (w - gap) / 2f
        val boxH = (h - gap) / 2f

        drawRoundRect(color = color, topLeft = Offset(0f, 0f), size = Size(boxW, boxH), cornerRadius = corner)
        drawRoundRect(color = color, topLeft = Offset(boxW + gap, 0f), size = Size(boxW, boxH), cornerRadius = corner)
        drawRoundRect(color = color, topLeft = Offset(0f, boxH + gap), size = Size(boxW, boxH), cornerRadius = corner)
        drawRoundRect(color = color, topLeft = Offset(boxW + gap, boxH + gap), size = Size(boxW, boxH), cornerRadius = corner)
    }
}

