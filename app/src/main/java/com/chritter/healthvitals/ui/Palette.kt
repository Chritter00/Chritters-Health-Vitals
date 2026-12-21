package com.chritter.healthvitals.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** One Samsung One UI-style dark palette shared by the app and the widgets. */
object Palette {
    val BgOuter = Color(0xFF000000)
    val Card = Color(0xFF141416)
    val CardBorder = Color(0xFF1F1F24)
    val SurfaceElevated = Color(0xFF1F1F24)
    val SurfacePill = Color(0xFF1D1D21)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF8E8E93)
    val TextTertiary = Color(0xFF636366)

    val ZoneRed = Color(0xFFFF593A)
    val ZoneAmber = Color(0xFFFF9F0A)
    val ZoneGreen = Color(0xFF22C55E)
    val ZoneYellow = Color(0xFFFFD60A)

    // Unified Metric Color Palette
    val EnergyScore = Color(0xFFFCC01E)
    val Glucose = Color(0xFF22C55E)
    val HeartRate = Color(0xFFEF4444)
    val StepsGreen = Color(0xFF52D11D)
    val Steps = StepsGreen
    val Sleep = Color(0xFF3B82F6)
    val SpO2 = Color(0xFF06B6D4)
    val Weight = Color(0xFF7C4DFF)
    val Calories = Color(0xFFFFF176)
    val calories_gold = Color(0xFFFFF176)
    val caloriesAccent = Calories

    val Green = Glucose
    val GreenBadgeBg = Color(0xFF0E341B)
    val StepsBadgeBg = Color(0x2652D11D)
    val WeightBadgeBg = Color(0x267C4DFF)
    val EnergyScoreBadgeBg = Color(0x26FCC01E)
    val Coral = HeartRate
    val Gold = Calories
    val Pink = Color(0xFFEC4899)
    val RedBadgeBg = Color(0xFF3B1B1E)
    val Blue = Sleep
    val Indigo = Color(0xFF5E5CE6)
    val Purple = Color(0xFF8B5CF6)
    val Cyan = SpO2
    val BlueBadgeBg = Color(0xFF152A3F)
    val Amber = Weight
    val AmberBadgeBg = WeightBadgeBg
    val Track = Color(0xFF3A3A3C)
    val InputBg = Color(0xFF16161A)
    val PillUnselectedBg = Color(0xFF1D1D21)

    // Reusable Color Constants
    val BorderSubtle = Color(0xFF3A3A40)
    val BorderDark = Color(0xFF2C2C32)
    val TileBg = Color(0xFF1E2025)

    // Static Shapes to eliminate inline allocations during recomposition
    val PillShape = RoundedCornerShape(50)
    val CardShape = RoundedCornerShape(22.dp)
    val TileShape = RoundedCornerShape(12.dp)
    val MiniTileShape = RoundedCornerShape(14.dp)
    val BadgeShape = RoundedCornerShape(50)
}

