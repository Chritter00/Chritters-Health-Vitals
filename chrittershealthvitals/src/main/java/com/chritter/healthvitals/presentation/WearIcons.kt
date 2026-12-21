package com.chritter.healthvitals.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import com.chritter.healthvitals.R

/** Stress Icon using vector drawable + dynamic tint color */
@Composable
fun StressIcon(color: Color = Color(0xFFFF9F0A), modifier: Modifier = Modifier.size(24.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.ic_stress_head),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}

/** Heart Rate Icon: Coral Red Heart with Pulse Line */
@Composable
fun HeartIcon(color: Color = Color(0xFFFF453A), modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier = modifier) {
        withTransform({
            scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero)
        }) {
            val heartPath = Path().apply {
                moveTo(12f, 21.35f)
                lineTo(10.55f, 20.03f)
                cubicTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
                cubicTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
                cubicTo(9.24f, 3f, 10.91f, 3.81f, 12f, 5.09f)
                cubicTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
                cubicTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
                cubicTo(22f, 12.28f, 18.6f, 15.36f, 13.45f, 20.04f)
                lineTo(12f, 21.35f)
                close()
            }
            drawPath(path = heartPath, color = color)

            val pulsePath = Path().apply {
                moveTo(5.5f, 11.5f)
                lineTo(8.5f, 11.5f)
                lineTo(10f, 8.5f)
                lineTo(12.5f, 14.5f)
                lineTo(14.5f, 10.5f)
                lineTo(16f, 11.5f)
                lineTo(18.5f, 11.5f)
            }
            drawPath(
                path = pulsePath,
                color = Color(0xFF161618),
                style = Stroke(
                    width = 1.6f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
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

/** Refresh / Sync Icon */
@Composable
fun RefreshIcon(color: Color = Color.White, modifier: Modifier = Modifier.size(18.dp)) {
    Icon(
        painter = painterResource(id = R.drawable.ic_refresh),
        contentDescription = null,
        tint = color,
        modifier = modifier
    )
}
