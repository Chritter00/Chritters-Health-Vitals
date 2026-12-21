@file:Suppress("RestrictedApi")

package com.chritter.healthvitals.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.chritter.healthvitals.ui.Palette

import androidx.glance.layout.ColumnScope

internal fun style(color: Color, size: TextUnit, bold: Boolean = false) = TextStyle(
    color = ColorProvider(color),
    fontSize = size,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
    fontFamily = FontFamily.SansSerif
)

internal fun dpToPx(dp: Float, density: Float): Int = (dp * density).toInt().coerceAtLeast(1)

@Composable
internal fun DashCard(modifier: GlanceModifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .background(ColorProvider(Palette.Card))
            .cornerRadius(18.dp)
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) { content() }
}

/** Big bold reading with a small inline unit. */
@Composable
internal fun ReadingText(value: String, unit: String, bigSp: Float) {
    Row(verticalAlignment = Alignment.Vertical.Bottom) {
        Text(value, style = style(Palette.TextPrimary, bigSp.sp, bold = true), maxLines = 1)
        if (unit.isNotEmpty()) {
            Spacer(GlanceModifier.width(3.dp))
            Text(unit, style = style(Palette.TextSecondary, (bigSp * 0.38f).coerceAtLeast(9f).sp), maxLines = 1)
        }
    }
}
