package com.chritter.healthvitals.data

import java.time.Instant
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId

enum class SubstanceFrequency(val label: String) {
    NONE("None"),
    OCCASIONAL("Occasional"),
    DAILY("Daily")
}

data class UserProfile(
    val birthDateMs: Long? = null,
    val medicalConditions: Set<String> = emptySet(),
    val customConditions: String = "",
    val medicationsNotes: String = "",
    val workDays: Set<Int> = setOf(1, 2, 3, 4, 5), // Mon-Fri default (1=Mon, 7=Sun)
    val shiftStartMinutes: Int = 540,             // 09:00 AM default
    val shiftEndMinutes: Int = 1020,              // 05:00 PM default
    val nicotineFrequency: SubstanceFrequency = SubstanceFrequency.NONE,
    val cannabisFrequency: SubstanceFrequency = SubstanceFrequency.NONE,
    val alcoholFrequency: SubstanceFrequency = SubstanceFrequency.NONE,
    val nicotineUsed24h: Boolean = false,
    val cannabisUsed24h: Boolean = false,
    val alcoholUsed24h: Boolean = false
) {
    companion object {
        val PRESET_CONDITIONS = listOf(
            "Diabetes",
            "Bipolar Disorder",
            "Hypertension",
            "Anxiety/ADHD"
        )

        val DAYS_OF_WEEK = listOf(
            1 to "Mon",
            2 to "Tue",
            3 to "Wed",
            4 to "Thu",
            5 to "Fri",
            6 to "Sat",
            7 to "Sun"
        )
    }

    fun calculateAgeYears(nowEpochMs: Long = System.currentTimeMillis()): Int? {
        val birthMs = birthDateMs ?: return null
        if (birthMs <= 0L) return null
        return try {
            val birthDate = Instant.ofEpochMilli(birthMs).atZone(ZoneId.systemDefault()).toLocalDate()
            val currentDate = Instant.ofEpochMilli(nowEpochMs).atZone(ZoneId.systemDefault()).toLocalDate()
            if (currentDate.isBefore(birthDate)) 0 else Period.between(birthDate, currentDate).years
        } catch (_: Exception) {
            null
        }
    }

    fun isUserOnShift(now: LocalDateTime = LocalDateTime.now()): Boolean {
        if (workDays.isEmpty()) return false
        val todayDayOfWeek = try { now.dayOfWeek.value } catch (_: Exception) { 1 } // 1 (Mon) .. 7 (Sun)
        val currentMinutes = now.hour * 60 + now.minute

        if (workDays.contains(todayDayOfWeek)) {
            if (shiftStartMinutes <= shiftEndMinutes) {
                if (currentMinutes in shiftStartMinutes..shiftEndMinutes) return true
            } else {
                if (currentMinutes >= shiftStartMinutes || currentMinutes <= shiftEndMinutes) return true
            }
        }

        val yesterdayDayOfWeek = try { now.minusDays(1).dayOfWeek.value } catch (_: Exception) { 7 }
        if (workDays.contains(yesterdayDayOfWeek) && shiftStartMinutes > shiftEndMinutes) {
            if (currentMinutes <= shiftEndMinutes) return true
        }

        return false
    }

    fun getAllConditionsList(): List<String> {
        val result = mutableListOf<String>()
        result.addAll(medicalConditions)
        if (!customConditions.isNullOrBlank()) {
            customConditions.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !result.contains(it) }
                .forEach { result.add(it) }
        }
        return result
    }

    fun getFormattedWorkDays(): String {
        if (workDays.isNullOrEmpty()) return "None scheduled"
        val sorted = workDays.sorted()
        val dayMap = DAYS_OF_WEEK.toMap()
        if (sorted.size > 1 && sorted.last() - sorted.first() == sorted.size - 1) {
            val startName = dayMap[sorted.first()] ?: ""
            val endName = dayMap[sorted.last()] ?: ""
            return "$startName–$endName"
        }
        return sorted.mapNotNull { dayMap[it] }.joinToString(", ")
    }
}
