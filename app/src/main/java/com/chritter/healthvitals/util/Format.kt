package com.chritter.healthvitals.util

import androidx.compose.ui.graphics.Color
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

object Format {
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    private val dateTimeFmt = DateTimeFormatter.ofPattern("MMM d HH:mm")
    private val fullDateTimeFmt = DateTimeFormatter.ofPattern("MMM d, yyyy 'at' HH:mm:ss", Locale.US)
    private val dateShortFmt = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    fun time(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        timeFmt.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** HH:mm for today, "MMM d HH:mm" otherwise. */
    fun timeSmart(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val today = Instant.now().atZone(zone).toLocalDate()
        return if (t.toLocalDate() == today) timeFmt.format(t) else dateTimeFmt.format(t)
    }

    /** Exact timestamp: "Nov 26, 2026 at 18:08:12". */
    fun exactDateTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        fullDateTimeFmt.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** Relative time elapsed: "45 secs ago", "2 mins ago", "3 hours ago", "2 days ago". */
    fun relativeTime(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diffMs = (nowMs - ms).coerceAtLeast(0L)
        val sec = diffMs / 1000L
        val min = sec / 60L
        val hr = min / 60L
        val day = hr / 24L

        return when {
            sec < 60 -> "${sec} secs ago"
            min < 60 -> "${min} mins ago"
            hr < 24 -> "${hr} hours ago"
            else -> "${day} days ago"
        }
    }

    /** Relative or short date: "Today", "Yesterday", "3d ago", or "Nov 24". */
    fun relativeOrDate(ms: Long, zone: ZoneId = ZoneId.systemDefault(), nowMs: Long = System.currentTimeMillis()): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val diffDays = ChronoUnit.DAYS.between(t, today)

        return when {
            diffDays == 0L -> "Today"
            diffDays == 1L -> "Yesterday"
            diffDays in 2L..6L -> "${diffDays}d ago"
            else -> dateShortFmt.format(t)
        }
    }

    fun int(n: Long): String = NumberFormat.getIntegerInstance().format(n)
    fun int(n: Int): String = NumberFormat.getIntegerInstance().format(n.toLong())

    fun duration(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun glucose(mgdl: Float, useImperial: Boolean): String =
        if (useImperial) "${mgdl.toInt()} mg/dL"
        else String.format(Locale.US, "%.1f mmol/L", mgdl / 18.016f)

    fun glucoseUnit(useImperial: Boolean): String = if (useImperial) "mg/dL" else "mmol/L"

    fun glucoseValue(mgdl: Float, useImperial: Boolean): String =
        if (useImperial) mgdl.toInt().toString()
        else String.format(Locale.US, "%.1f", mgdl / 18.016f)

    fun distance(totalSteps: Long, useImperial: Boolean): String {
        if (totalSteps <= 0) return ""
        return if (useImperial) {
            val mi = totalSteps * 0.000473f
            String.format(Locale.US, "%.1f mi", mi)
        } else {
            val km = totalSteps * 0.000762f
            String.format(Locale.US, "%.1f km", km)
        }
    }

    fun weight(kg: Float, useImperial: Boolean): String =
        if (useImperial) String.format(Locale.US, "%.1f lbs", kg * 2.20462f)
        else String.format(Locale.US, "%.1f kg", kg)

    /** Formats CGM sensor age (based on 15-day lifespan = 360h). */
    fun cgmSensorAge(
        startTimeMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): CgmSensorAgeInfo {
        if (startTimeMs <= 0L) {
            val normalDotColor = Color(0xFF34C759)
            val normalTextColor = Color(0xFF32D74B)
            val normalBgColor = Color(0xFF34C759).copy(alpha = 0.14f)
            val normalBorderColor = Color(0xFF34C759).copy(alpha = 0.35f)
            return CgmSensorAgeInfo(
                formattedAge = "active",
                fullStatusText = "Sensor Age active",
                days = 0,
                hours = 0,
                totalHours = 0,
                remainingHours = 0,
                sensorDays = 0,
                state = CgmSensorState.UNKNOWN,
                color = normalDotColor,
                textColor = normalTextColor,
                badgeBg = normalBgColor,
                borderColor = normalBorderColor
            )
        }

        val maxDurationHours = 15L * 24L // 360 hours
        val elapsedMs = (nowMs - startTimeMs).coerceAtLeast(0L)
        val elapsedHours = elapsedMs / (3600L * 1000L)
        val remainingHoursTotal = (maxDurationHours - elapsedHours).coerceAtLeast(0L)
        val remainingDays = remainingHoursTotal / 24L

        val days = elapsedMs / (24L * 3600L * 1000L)
        val hours = elapsedHours % 24L
        val sensorDays = elapsedHours / 24L
        val ageStr = "${days}d ${hours}h"

        val state: CgmSensorState
        val dotColor: Color
        val textColor: Color
        val badgeBg: Color
        val borderColor: Color
        val fullText: String

        when {
            remainingHoursTotal == 0L -> {
                state = CgmSensorState.CRITICAL
                dotColor = Color(0xFFFF3B30)
                textColor = Color(0xFFFF453A)
                badgeBg = Color(0xFFFF3B30).copy(alpha = 0.14f)
                borderColor = Color(0xFFFF3B30).copy(alpha = 0.35f)
                fullText = "Expired"
            }
            remainingHoursTotal in 1L..23L -> {
                state = CgmSensorState.CRITICAL
                dotColor = Color(0xFFFF3B30)
                textColor = Color(0xFFFF453A)
                badgeBg = Color(0xFFFF3B30).copy(alpha = 0.14f)
                borderColor = Color(0xFFFF3B30).copy(alpha = 0.35f)
                fullText = "${remainingHoursTotal}h left"
            }
            remainingHoursTotal in 24L..72L -> {
                state = CgmSensorState.EXPIRING_SOON
                dotColor = Color(0xFFFF9500)
                textColor = Color(0xFFFF9F0A)
                badgeBg = Color(0xFFFF9500).copy(alpha = 0.14f)
                borderColor = Color(0xFFFF9500).copy(alpha = 0.35f)
                fullText = "${remainingDays}d left"
            }
            else -> {
                state = CgmSensorState.NORMAL
                dotColor = Color(0xFF34C759)
                textColor = Color(0xFF32D74B)
                badgeBg = Color(0xFF34C759).copy(alpha = 0.14f)
                borderColor = Color(0xFF34C759).copy(alpha = 0.35f)
                fullText = "${remainingDays}d left"
            }
        }

        return CgmSensorAgeInfo(
            formattedAge = ageStr,
            fullStatusText = fullText,
            days = days,
            hours = hours,
            totalHours = elapsedHours,
            remainingHours = remainingHoursTotal,
            sensorDays = sensorDays,
            state = state,
            color = dotColor,
            textColor = textColor,
            badgeBg = badgeBg,
            borderColor = borderColor
        )
    }
}

enum class CgmSensorState {
    NORMAL,
    EXPIRING_SOON,
    CRITICAL,
    UNKNOWN
}

data class CgmSensorAgeInfo(
    val formattedAge: String,
    val fullStatusText: String,
    val days: Long,
    val hours: Long,
    val totalHours: Long,
    val remainingHours: Long = 0L,
    val sensorDays: Long = 0L,
    val state: CgmSensorState,
    val color: Color,
    val textColor: Color = color,
    val badgeBg: Color,
    val borderColor: Color = badgeBg
)
