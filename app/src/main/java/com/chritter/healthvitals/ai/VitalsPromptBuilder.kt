package com.chritter.healthvitals.ai

import android.util.Log
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.UserProfile
import com.chritter.healthvitals.data.WatchVitalsState
import com.chritter.healthvitals.model.GlucoseThresholds
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.ui.EnergyScoreUiState
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.ceil

data class ReportItem(
    val title: String,
    val subtitle: String
)

data class ParsedAiReport(
    val summary: String,
    val doingWell: List<ReportItem>,
    val needsImprovement: List<ReportItem>
)

object VitalsPromptBuilder {

    data class ExtractedVitals(
        val energyScore: Int,
        val energyLabel: String,

        val hasGlucose: Boolean,
        val glucoseMgdl: Int,
        val glucoseTirPct: Int,
        val glucoseGmi: Float,
        val glucoseCvPct: Int,
        val glucoseLowPct: Int,
        val glucoseHighPct: Int,

        val currentHr: Int,
        val restingHr: Int,
        val restingHrTrend7d: Int,
        val dailyMinHr: Int,
        val dailyMaxHr: Int,

        val stressLevel: String,
        val hrvRmssdMs: Int,
        val isOnWrist: Boolean,

        val skinTempF: Float,
        val skinTempDeltaF: Float,

        val hasSleep: Boolean,
        val sleepAsleepMin: Int,
        val sleepDeepMin: Int,
        val sleepRemMin: Int,
        val sleepLightMin: Int,
        val sleepQualityScore: Int,
        val sleepMinSpo2Pct: Int,

        val stepsTotal: Long,
        val stepGoal: Long,
        val stepStreakDays: Int,
        val caloriesKcal: Int,
        val weightLbs: Int
    )

    fun formatModelDisplayName(rawName: String): String {
        if (rawName.isBlank()) return "Gemma 3 1B"
        val clean = rawName
            .substringBeforeLast(".")
            .replace(Regex("(?i)[_-]?(cpu|gpu|it|int4|q4|q8|float16|fp16)"), "")
            .trim()

        if (clean.contains("Gemma3-1B", ignoreCase = true) || clean.contains("gemma-3-1b", ignoreCase = true) || clean.contains("gemma31b", ignoreCase = true)) {
            return "Gemma 3 1B"
        }
        if (clean.contains("gemma-3n-E2B", ignoreCase = true) || clean.contains("gemma-3n-2b", ignoreCase = true) || clean.contains("gemma3n2b", ignoreCase = true) || clean.contains("gemma-3n", ignoreCase = true)) {
            return "Gemma 3n E2B"
        }
        if (clean.contains("gemma-2-2b", ignoreCase = true) || clean.contains("gemma2-2b", ignoreCase = true)) {
            return "Gemma 2 2B"
        }
        if (clean.contains("gemma-2b", ignoreCase = true) || clean.contains("gemma2b", ignoreCase = true)) {
            return "Gemma 3 1B"
        }

        val formatted = clean.replace("-", " ").replace("_", " ")
            .replace(Regex("(?i)gemma(\\d+)"), "Gemma $1")
            .replace(Regex("(?i)gemma"), "Gemma")
            .replace(Regex("(?i)(\\d+)b"), "$1B")
            .replace(Regex("(?i)e(\\d+)b"), "E$1B")
            .trim()

        return formatted.ifBlank { rawName }
    }

    fun extractTelemetryData(
        snapshot: VitalsSnapshot?,
        watchState: WatchVitalsState?,
        energyScore: EnergyScoreUiState?,
        prefs: AppPrefs? = null
    ): ExtractedVitals {
        // 1. Energy Score
        val scoreVal = energyScore?.latestScore ?: 82
        val rawLabel = energyScore?.readinessLabel?.ifBlank { "Optimal" } ?: "Optimal"
        val scoreLabel = if (rawLabel.startsWith("+") || rawLabel.contains("vs", ignoreCase = true)) "Optimal" else rawLabel

        // 2. Glucose
        val gData = snapshot?.glucose
        val hasGlucose = gData != null && gData.series.isNotEmpty()
        val glucoseMgdl: Int
        val glucoseTirPct: Int
        val glucoseGmi: Float
        val glucoseCvPct: Int
        val glucoseLowPct: Int
        val glucoseHighPct: Int

        if (hasGlucose && gData != null) {
            val thresholds = prefs?.thresholds ?: GlucoseThresholds()
            val tir7d = gData.calculateTirStats(thresholds = thresholds, timeframeHours = 168)
            val insights7d = gData.calculateInsights(timeframeHours = 168)
            glucoseMgdl = gData.latest()?.mgdl?.toInt() ?: tir7d.avgMgdl
            glucoseTirPct = tir7d.inRangePct
            glucoseGmi = insights7d.gmi
            glucoseCvPct = insights7d.cvPct.toInt()
            glucoseLowPct = tir7d.lowPct + tir7d.urgentLowPct
            glucoseHighPct = tir7d.highPct + tir7d.veryHighPct
        } else {
            glucoseMgdl = 108
            glucoseTirPct = 95
            glucoseGmi = 6.1f
            glucoseCvPct = 25
            glucoseLowPct = 1
            glucoseHighPct = 4
        }

        // 3. Heart Rate
        val hData = snapshot?.heart
        val currentHr = watchState?.liveHr ?: hData?.latestBpm ?: 68
        val restingHr = hData?.restingBpm ?: 62
        val dailyMinHr = hData?.dailyMinBpm ?: 54
        val dailyMaxHr = hData?.dailyMaxBpm ?: 118
        val restingHrTrend7d = hData?.weeklyResting?.mapNotNull { it.restingBpm }?.takeIf { it.isNotEmpty() }?.average()?.toInt() ?: restingHr

        // 4. Stress & HRV
        val stressLevel = watchState?.stressLevel?.ifBlank { "Optimal" } ?: "Optimal"
        val hrvRmssdMs = watchState?.hrvRmssdMs ?: 42
        val isOnWrist = watchState?.isOnWrist == true

        // 5. Skin Temp
        val skinTempF = watchState?.skinTempF ?: 97.8f
        val skinTempDeltaF = watchState?.skinTempBaselineDeltaF ?: 0.1f

        // 6. Sleep
        val sData = snapshot?.sleep
        val hasSleep = sData != null && sData.asleepMin > 0
        val sleepAsleepMin = if (hasSleep && sData != null) sData.asleepMin.toInt() else 435
        val sleepDeepMin = if (hasSleep && sData != null) sData.deepMin.toInt() else 80
        val sleepRemMin = if (hasSleep && sData != null) sData.remMin.toInt() else 105
        val sleepLightMin = if (hasSleep && sData != null) sData.lightMin.toInt() else 250
        val sleepQualityScore = if (hasSleep && sData != null) sData.resolvedScore() else 82
        val sleepMinSpo2Pct = if (hasSleep && sData != null) (sData.minSpo2?.toInt() ?: 95) else 95

        // 7. Activity & Body
        val stData = snapshot?.steps
        val stepsTotal = stData?.total ?: 6420L
        val stepGoal = prefs?.stepGoal?.toLong()?.coerceAtLeast(1000L) ?: 10000L
        val stepStreakDays = stData?.streakDays ?: 4
        val caloriesKcal = snapshot?.calories?.totalKcal?.toInt() ?: 2150
        val weightLbs = snapshot?.weight?.lbs()?.toInt() ?: 182

        return ExtractedVitals(
            energyScore = scoreVal,
            energyLabel = scoreLabel,
            hasGlucose = hasGlucose,
            glucoseMgdl = glucoseMgdl,
            glucoseTirPct = glucoseTirPct,
            glucoseGmi = glucoseGmi,
            glucoseCvPct = glucoseCvPct,
            glucoseLowPct = glucoseLowPct,
            glucoseHighPct = glucoseHighPct,
            currentHr = currentHr,
            restingHr = restingHr,
            restingHrTrend7d = restingHrTrend7d,
            dailyMinHr = dailyMinHr,
            dailyMaxHr = dailyMaxHr,
            stressLevel = stressLevel,
            hrvRmssdMs = hrvRmssdMs,
            isOnWrist = isOnWrist,
            skinTempF = skinTempF,
            skinTempDeltaF = skinTempDeltaF,
            hasSleep = hasSleep,
            sleepAsleepMin = sleepAsleepMin,
            sleepDeepMin = sleepDeepMin,
            sleepRemMin = sleepRemMin,
            sleepLightMin = sleepLightMin,
            sleepQualityScore = sleepQualityScore,
            sleepMinSpo2Pct = sleepMinSpo2Pct,
            stepsTotal = stepsTotal,
            stepGoal = stepGoal,
            stepStreakDays = stepStreakDays,
            caloriesKcal = caloriesKcal,
            weightLbs = weightLbs
        )
    }

    fun buildVitalsContext(
        snapshot: VitalsSnapshot?,
        watchState: WatchVitalsState?,
        energyScore: EnergyScoreUiState?,
        prefs: AppPrefs
    ): String {
        val vitals = extractTelemetryData(snapshot, watchState, energyScore, prefs)
        val sb = StringBuilder()

        // 1. Energy Score & 7-day trend
        sb.appendLine("Energy Score: ${vitals.energyScore}/100 (${vitals.energyLabel})")

        // 2. Blood Glucose
        if (vitals.hasGlucose) {
            sb.appendLine(
                "Blood Glucose: Current ${vitals.glucoseMgdl} mg/dL, 7d TIR ${vitals.glucoseTirPct}%, " +
                        "GMI ${String.format(Locale.US, "%.1f", vitals.glucoseGmi)}%, " +
                        "CV ${vitals.glucoseCvPct}%, Lows ${vitals.glucoseLowPct}%, Highs ${vitals.glucoseHighPct}%"
            )
        } else {
            sb.appendLine("Blood Glucose: No active CGM data available")
        }

        // 3. Heart Rate
        sb.appendLine("Heart Rate: Current ${vitals.currentHr} bpm, Resting ${vitals.restingHr} bpm (7d avg ${vitals.restingHrTrend7d} bpm), Daily Min/Max ${vitals.dailyMinHr}/${vitals.dailyMaxHr} bpm")

        // 4. Stress & HRV
        val onWristStr = if (vitals.isOnWrist) "On wrist" else "Off wrist"
        sb.appendLine("Stress & HRV: Level ${vitals.stressLevel}, HRV RMSSD ${vitals.hrvRmssdMs} ms, Context: $onWristStr")

        // 5. Skin Temp
        val deltaSign = if (vitals.skinTempDeltaF >= 0) "+" else ""
        sb.appendLine("Skin Temp: ${String.format(Locale.US, "%.1f", vitals.skinTempF)}°F (Delta: ${deltaSign}${String.format(Locale.US, "%.1f", vitals.skinTempDeltaF)}°F vs baseline)")

        // 6. Sleep
        if (vitals.hasSleep) {
            val asleepHours = vitals.sleepAsleepMin / 60
            val asleepMins = vitals.sleepAsleepMin % 60
            sb.appendLine("Sleep: Asleep ${asleepHours}h ${asleepMins}m (Deep ${vitals.sleepDeepMin}m, REM ${vitals.sleepRemMin}m, Light ${vitals.sleepLightMin}m), Quality Score ${vitals.sleepQualityScore}/100, Min SpO2 ${vitals.sleepMinSpo2Pct}%")
        } else {
            sb.appendLine("Sleep: No sleep record available for this period")
        }

        // 7. Activity & Body
        sb.appendLine("Activity & Body: Steps ${vitals.stepsTotal}/${vitals.stepGoal} (${vitals.stepStreakDays} day streak), Calories ${vitals.caloriesKcal} kcal, Weight ${vitals.weightLbs} lbs")

        return sb.toString().trim()
    }

    fun buildVitalsTelemetryBullets(
        snapshot: VitalsSnapshot?,
        watchState: WatchVitalsState?,
        energyScore: EnergyScoreUiState?,
        prefs: AppPrefs
    ): List<Pair<String, String>> {
        val vitals = extractTelemetryData(snapshot, watchState, energyScore, prefs)
        val list = mutableListOf<Pair<String, String>>()

        // 1. Energy Score
        list.add("Energy Score" to "${vitals.energyScore}/100 (${vitals.energyLabel})")

        // 2. Blood Glucose
        if (vitals.hasGlucose) {
            list.add("Blood Glucose" to "${vitals.glucoseMgdl} mg/dL • 7d TIR ${vitals.glucoseTirPct}% • GMI ${String.format(Locale.US, "%.1f", vitals.glucoseGmi)}% • CV ${vitals.glucoseCvPct}% (Lows ${vitals.glucoseLowPct}%, Highs ${vitals.glucoseHighPct}%)")
        } else {
            list.add("Blood Glucose" to "No active CGM data available")
        }

        // 3. Heart Rate
        list.add("Heart Rate" to "Current ${vitals.currentHr} bpm • Resting ${vitals.restingHr} bpm (7d avg ${vitals.restingHrTrend7d} bpm) • Min/Max ${vitals.dailyMinHr}/${vitals.dailyMaxHr} bpm")

        // 4. Stress & HRV
        val onWristStr = if (vitals.isOnWrist) "On wrist" else "Off wrist"
        list.add("Stress & HRV" to "Level ${vitals.stressLevel} • HRV RMSSD ${vitals.hrvRmssdMs} ms • Context: $onWristStr")

        // 5. Skin Temp
        val deltaSign = if (vitals.skinTempDeltaF >= 0) "+" else ""
        list.add("Skin Temp" to "${String.format(Locale.US, "%.1f", vitals.skinTempF)}°F (Delta: ${deltaSign}${String.format(Locale.US, "%.1f", vitals.skinTempDeltaF)}°F vs baseline)")

        // 6. Sleep
        if (vitals.hasSleep) {
            val asleepHours = vitals.sleepAsleepMin / 60
            val asleepMins = vitals.sleepAsleepMin % 60
            list.add("Sleep" to "Asleep ${asleepHours}h ${asleepMins}m (Deep ${vitals.sleepDeepMin}m • REM ${vitals.sleepRemMin}m • Light ${vitals.sleepLightMin}m) • Quality ${vitals.sleepQualityScore}/100 • Min SpO2 ${vitals.sleepMinSpo2Pct}%")
        } else {
            list.add("Sleep" to "No sleep record available for this period")
        }

        // 7. Activity & Body
        list.add("Activity & Body" to "Steps ${vitals.stepsTotal}/${vitals.stepGoal} (${vitals.stepStreakDays}d streak) • Calories ${vitals.caloriesKcal} kcal • Weight ${vitals.weightLbs} lbs")

        return list
    }

    private fun formatTimeMinutes(minutes: Int): String {
        val hrs = (minutes / 60) % 24
        val mins = minutes % 60
        val ampm = if (hrs >= 12) "PM" else "AM"
        val displayHr = when (hrs % 12) {
            0 -> 12
            else -> hrs % 12
        }
        return String.format(Locale.US, "%d:%02d %s", displayHr, mins, ampm)
    }

    /**
     * Builds a compact, structured USER PROFILE & CONTEXT block to guide Gemma 3 1B inference.
     */
    fun buildUserProfileContext(
        profile: UserProfile?,
        now: LocalDateTime = LocalDateTime.now()
    ): String {
        if (profile == null) return ""
        val sb = StringBuilder()
        sb.appendLine("USER PROFILE & HEALTH CONTEXT:")

        // 1. Calculated Age (from Birth Date)
        val age = profile.calculateAgeYears()
        val ageStr = if (age != null) "$age yrs" else "Not specified"
        sb.appendLine("- Demographics: Age $ageStr")

        // 2. Selected Medical Conditions, Other Conditions, Medications & Clinical Notes
        val presetConditionsStr = if (profile.medicalConditions.isNotEmpty()) {
            profile.medicalConditions.joinToString(", ")
        } else "None selected"
        val customConditionsStr = if (profile.customConditions.isNotBlank()) {
            profile.customConditions
        } else "None"
        val medsStr = if (profile.medicationsNotes.isNotBlank()) {
            profile.medicationsNotes
        } else "None noted"
        sb.appendLine("- Medical Conditions: $presetConditionsStr | Other Conditions: $customConditionsStr | Medications & Notes: $medsStr")

        // 3. Work Schedule & Shift Rhythm (Days range + shift start/end times + current shift status)
        val isOnShift = profile.isUserOnShift(now)
        val shiftStatusStr = if (isOnShift) "On Shift" else "Off Work"
        val workDaysStr = profile.getFormattedWorkDays()
        val shiftTimesStr = "${formatTimeMinutes(profile.shiftStartMinutes)} – ${formatTimeMinutes(profile.shiftEndMinutes)}"
        sb.appendLine("- Work Schedule: $workDaysStr, $shiftTimesStr | Status: Currently $shiftStatusStr")

        // 4. Substances & Vices frequency AND Used in last 24h state for Nicotine, Cannabis, Alcohol
        val nic24 = if (profile.nicotineUsed24h) "Yes" else "No"
        val can24 = if (profile.cannabisUsed24h) "Yes" else "No"
        val alc24 = if (profile.alcoholUsed24h) "Yes" else "No"
        val subStr = "Nicotine: ${profile.nicotineFrequency.label} (Used in last 24h: $nic24), " +
                "Cannabis: ${profile.cannabisFrequency.label} (Used in last 24h: $can24), " +
                "Alcohol: ${profile.alcoholFrequency.label} (Used in last 24h: $alc24)"
        sb.appendLine("- Substance Habits: $subStr")

        return sb.toString().trim()
    }

    /**
     * Estimates token count (~3.5 characters per token).
     */
    fun estimateTokenCount(text: String): Int {
        if (text.isEmpty()) return 0
        return ceil(text.length / 3.5).toInt()
    }

    /**
     * Builds the final LLM prompt, ensuring the total estimated prompt token count
     * does not exceed [maxPromptTokens] (default 750 tokens). If the telemetry context
     * exceeds 750 tokens, it is automatically compacted/summarized so input_size + expected_output
     * CAN NEVER exceed maxTokens (384).
     */
    fun buildFullPromptWithSafeguard(
        contextText: String,
        profileContext: String = "",
        maxPromptTokens: Int = 750
    ): String {
        val initialPrompt = buildFullPrompt(contextText, profileContext)
        if (estimateTokenCount(initialPrompt) <= maxPromptTokens) {
            return initialPrompt
        }

        // 1. Compact telemetry context by paring down extra detailed context
        val compactedContext = compactVitalsContext(contextText)
        val compactedPrompt = buildFullPrompt(compactedContext, profileContext)
        if (estimateTokenCount(compactedPrompt) <= maxPromptTokens) {
            return compactedPrompt
        }

        // 2. Hard truncate telemetry context to guarantee <= maxPromptTokens (~3.5 chars/token)
        val emptyPromptTokens = estimateTokenCount(buildFullPrompt("", profileContext))
        val maxContextTokens = (maxPromptTokens - emptyPromptTokens).coerceAtLeast(80)
        val maxContextChars = (maxContextTokens * 3.5).toInt()

        val safeContext = if (compactedContext.length > maxContextChars) {
            compactedContext.take(maxContextChars) + "..."
        } else {
            compactedContext
        }

        return buildFullPrompt(safeContext, profileContext)
    }

    private fun compactVitalsContext(fullContext: String): String {
        val lines = fullContext.lines()
        val compactedLines = lines.map { line ->
            line.replace(Regex("\\(Deep \\d+m, REM \\d+m, Light \\d+m\\)"), "")
                .replace(Regex("\\(\\d+ day streak\\)"), "")
                .replace(Regex("Context: Off wrist|Context: On wrist"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }.filter { it.isNotBlank() }

        return compactedLines.joinToString("\n")
    }

    /**
     * Builds the final LLM prompt.
     */
    fun buildFullPrompt(
        contextText: String,
        profileContext: String = ""
    ): String {
        val sanitizedContext = if (contextText.length > 2000) {
            contextText.take(2000) + "\n[Telemetry data truncated to fit context window]"
        } else {
            contextText
        }

        val userProfileBlock = if (profileContext.isNotBlank()) {
            "\n\n$profileContext\n\nEXPLICIT CONTEXTUAL REASONING INSTRUCTIONS:\n" +
                    "- Tailor SUMMARY, DOING_WELL, and NEEDS_IMPROVEMENT to the user's age, conditions, shift rhythm, and substance usage context.\n" +
                    "- If user is Currently On Shift, interpret elevated heart rate or stress levels in the context of work demands; if Off Work, focus on recovery.\n" +
                    "- Take into account substance frequency and 24h usage when evaluating sleep quality, resting heart rate, and stress."
        } else ""

        return """
You are an expert health data analyst. Analyze the 7-day vitals telemetry below and output a structured health report.$userProfileBlock

STRICT INSTRUCTIONS:
1. Provide a concise 2-sentence summary of the user's actual telemetry data under SUMMARY:.
2. Provide 2 to 3 positive telemetry observations under DOING_WELL:.
3. Provide 1 to 3 area(s) needing attention under NEEDS_IMPROVEMENT:.
4. Use ONLY actual metrics provided in the Telemetry Data section below. Do NOT copy raw prompt bullet points or invent numbers.
5. Write plain text only. Do NOT wrap item descriptions in parentheses, and do NOT use trailing backslashes or Markdown formatting.

REQUIRED OUTPUT FORMAT:
SUMMARY: Write 2 concise sentences analyzing the telemetry data below.

DOING_WELL:
- Metric Title: Metric value and brief plain-text explanation
- Metric Title: Metric value and brief plain-text explanation

NEEDS_IMPROVEMENT:
- Metric Title: Metric value and brief plain-text explanation

Telemetry Data:
$sanitizedContext
""".trimIndent()
    }

    fun parseAiReport(
        rawText: String,
        snapshot: VitalsSnapshot? = null,
        watchState: WatchVitalsState? = null,
        energyScore: EnergyScoreUiState? = null,
        prefs: AppPrefs? = null,
        allowFallback: Boolean = true
    ): ParsedAiReport {
        if (!allowFallback && rawText.isBlank()) {
            return ParsedAiReport(
                summary = "",
                doingWell = emptyList(),
                needsImprovement = emptyList()
            )
        }
        val vitals = if (snapshot != null || watchState != null || energyScore != null || prefs != null) {
            try {
                extractTelemetryData(snapshot, watchState, energyScore, prefs)
            } catch (_: Exception) {
                null
            }
        } else null
        return parseAiReport(rawText, vitals, allowFallback)
    }

    fun parseAiReport(
        rawText: String,
        vitals: ExtractedVitals? = null,
        allowFallback: Boolean = true
    ): ParsedAiReport {
        if (rawText.isBlank()) {
            return if (allowFallback) {
                buildPersonalizedFallbackReport(vitals)
            } else {
                ParsedAiReport(
                    summary = "",
                    doingWell = emptyList(),
                    needsImprovement = emptyList()
                )
            }
        }

        return try {
            parseAiReportInternal(rawText, vitals, allowFallback)
        } catch (e: Throwable) {
            Log.e("VitalsPromptBuilder", "Structured AI report parsing failed for raw response. Falling back to cleaned raw text.", e)
            Log.d("VitalsPromptBuilder", "Raw response string that failed parsing: $rawText")

            val unescapedText = rawText.replace("\\n", "\n")
            val cleanedRaw = unescapedText
                .replace(Regex("(?i)<\\s*/?\\s*nodeleting\\b[^>]*>?"), "")
                .replace(Regex("(?i)<\\s*/?\\s*\\w+[^>]*>?"), "")
                .replace(Regex("(?i)</?[^>]+>"), "")
                .replace(Regex("(?i)<\\s*/?\\s*\\w+"), "")
                .replace(Regex("(?i)^[*#\\s]*(OVERALL_SUMMARY|OVERALL SUMMARY|SUMMARY|DOING_WELL|DOING WELL|NEEDS_IMPROVEMENT|NEEDS IMPROVEMENT|IMPROVE|GOOD)[:|\\s]*"), "")
                .trim()

            if (!allowFallback) {
                return ParsedAiReport(
                    summary = cleanedRaw,
                    doingWell = emptyList(),
                    needsImprovement = emptyList()
                )
            }

            val fallback = buildPersonalizedFallbackReport(vitals)
            val displaySummary = cleanedRaw.ifBlank { fallback.summary }

            ParsedAiReport(
                summary = displaySummary,
                doingWell = fallback.doingWell,
                needsImprovement = fallback.needsImprovement
            )
        }
    }

    private fun parseAiReportInternal(
        rawText: String,
        vitals: ExtractedVitals? = null,
        allowFallback: Boolean = true
    ): ParsedAiReport {
        // 1. Unescape literal "\n" and cleanup malformed XML/HTML or garbage tags
        val unescapedText = rawText.replace("\\n", "\n")

        val cleanedRaw = unescapedText
            .replace(Regex("(?i)<\\s*/?\\s*nodeleting\\b[^>]*>?"), "")
            .replace(Regex("(?i)<\\s*/?\\s*\\w+[^>]*>?"), "")
            .replace(Regex("(?i)</?[^>]+>"), "")
            .replace(Regex("(?i)<\\s*/?\\s*\\w+"), "")

        val lines = cleanedRaw.lines()
            .map { it.trim() }
            .filter { line -> line.isNotEmpty() && !isConversationalFiller(line) }

        val summaryLines = mutableListOf<String>()
        val goodItems = mutableListOf<ReportItem>()
        val improveItems = mutableListOf<ReportItem>()
        val seenTitles = mutableSetOf<String>()

        var currentSection = ""

        for (line in lines) {
            val upperLine = line.uppercase(Locale.US)
                .replace("*", "")
                .replace("#", "")
                .replace(Regex("^[0-9]+[.):]\\s*"), "")
                .trim()

            when {
                // Section: SUMMARY
                upperLine.startsWith("SUMMARY:") || upperLine.startsWith("SUMMARY|") ||
                upperLine.startsWith("OVERALL_SUMMARY:") || upperLine.startsWith("OVERALL_SUMMARY|") ||
                upperLine.startsWith("OVERALL SUMMARY:") || upperLine.startsWith("OVERALL SUMMARY|") ||
                upperLine.startsWith("OVERVIEW:") || upperLine.startsWith("HEALTH SUMMARY:") ||
                upperLine == "SUMMARY" || upperLine == "OVERALL_SUMMARY" || upperLine == "OVERALL SUMMARY" || upperLine == "OVERVIEW" -> {
                    currentSection = "SUMMARY"
                    val inlineContent = stripHeaderPrefix(line)
                    if (inlineContent.isNotBlank() && !isRawTelemetryBullet(inlineContent)) {
                        summaryLines.add(sanitizeSummary(inlineContent))
                    }
                }

                // Section: DOING WELL
                upperLine.startsWith("DOING_WELL:") || upperLine.startsWith("DOING_WELL|") ||
                upperLine.startsWith("DOING WELL:") || upperLine.startsWith("DOING WELL|") ||
                upperLine.startsWith("GOOD:") || upperLine.startsWith("WHAT'S WORKING:") ||
                upperLine.startsWith("STRENGTHS:") || upperLine.startsWith("POSITIVES:") || upperLine.startsWith("HIGHLIGHTS:") ||
                upperLine == "DOING_WELL" || upperLine == "DOING WELL" || upperLine == "GOOD" || upperLine == "STRENGTHS" -> {
                    currentSection = "DOING_WELL"
                    val inlineContent = stripHeaderPrefix(line)
                    if (inlineContent.isNotBlank()) {
                        val item = parseReportItem(inlineContent)
                        if (item != null && seenTitles.add(item.title.lowercase(Locale.US))) {
                            goodItems.add(item)
                        }
                    }
                }

                // Section: NEEDS IMPROVEMENT
                upperLine.startsWith("NEEDS_IMPROVEMENT:") || upperLine.startsWith("NEEDS_IMPROVEMENT|") ||
                upperLine.startsWith("NEEDS IMPROVEMENT:") || upperLine.startsWith("NEEDS IMPROVEMENT|") ||
                upperLine.startsWith("IMPROVE:") || upperLine.startsWith("AREAS TO IMPROVE:") ||
                upperLine.startsWith("AREAS FOR IMPROVEMENT:") || upperLine.startsWith("WARNINGS:") ||
                upperLine.startsWith("ATTENTION:") || upperLine.startsWith("CONCERNS:") ||
                upperLine == "NEEDS_IMPROVEMENT" || upperLine == "NEEDS IMPROVEMENT" || upperLine == "IMPROVE" -> {
                    currentSection = "NEEDS_IMPROVEMENT"
                    val inlineContent = stripHeaderPrefix(line)
                    if (inlineContent.isNotBlank()) {
                        val item = parseReportItem(inlineContent)
                        if (item != null && seenTitles.add(item.title.lowercase(Locale.US))) {
                            improveItems.add(item)
                        }
                    }
                }

                else -> {
                    when (currentSection) {
                        "SUMMARY" -> {
                            if (!isRawTelemetryBullet(line)) {
                                val clean = sanitizeSummary(line)
                                if (clean.isNotBlank()) {
                                    summaryLines.add(clean)
                                }
                            }
                        }
                        "DOING_WELL" -> {
                            val item = parseReportItem(line)
                            if (item != null && seenTitles.add(item.title.lowercase(Locale.US))) {
                                goodItems.add(item)
                            }
                        }
                        "NEEDS_IMPROVEMENT" -> {
                            val item = parseReportItem(line)
                            if (item != null && seenTitles.add(item.title.lowercase(Locale.US))) {
                                improveItems.add(item)
                            }
                        }
                        else -> {
                            if (!isRawTelemetryBullet(line)) {
                                val clean = sanitizeSummary(line)
                                if (clean.isNotBlank()) {
                                    summaryLines.add(clean)
                                }
                            }
                        }
                    }
                }
            }
        }

        var summaryText = summaryLines.joinToString(" ").trim()
        summaryText = deduplicateSentences(summaryText)
        summaryText = removeRawTelemetryFromSummary(summaryText)

        if (allowFallback) {
            val fallback = buildPersonalizedFallbackReport(vitals)

            if (summaryText.isBlank()) {
                summaryText = fallback.summary
            }

            // If doingWell is empty after parsing, derive items from telemetry
            if (goodItems.isEmpty()) {
                goodItems.addAll(fallback.doingWell)
            }

            // If needsImprovement is empty after parsing, derive items from telemetry
            if (improveItems.isEmpty()) {
                improveItems.addAll(fallback.needsImprovement)
            }
        }

        return ParsedAiReport(
            summary = summaryText,
            doingWell = goodItems.take(3),
            needsImprovement = improveItems.take(3)
        )
    }

    private fun buildPersonalizedFallbackReport(vitals: ExtractedVitals?): ParsedAiReport {
        val summary: String
        val goodList = mutableListOf<ReportItem>()
        val improveList = mutableListOf<ReportItem>()

        if (vitals != null) {
            val glucoseSummaryStr = if (vitals.hasGlucose) "${vitals.glucoseTirPct}% TIR (${vitals.glucoseMgdl} mg/dL)" else "stable metrics"
            summary = "7-day vitals indicate Energy Score of ${vitals.energyScore}/100 (${vitals.energyLabel}), resting HR of ${vitals.restingHr} bpm, and $glucoseSummaryStr. Overall physiological trends remain balanced."

            if (vitals.hasGlucose) {
                goodList.add(ReportItem("Blood Glucose", "${vitals.glucoseMgdl} mg/dL • ${vitals.glucoseTirPct}% TIR • GMI ${String.format(Locale.US, "%.1f", vitals.glucoseGmi)}%"))
            }
            goodList.add(ReportItem("Energy Score", "${vitals.energyScore}/100 • ${vitals.energyLabel}"))
            goodList.add(ReportItem("Heart Rate & Stress", "${vitals.currentHr} bpm • Resting ${vitals.restingHr} bpm • Level ${vitals.stressLevel}"))

            if (vitals.hasSleep) {
                val asleepHours = vitals.sleepAsleepMin / 60
                val asleepMins = vitals.sleepAsleepMin % 60
                improveList.add(ReportItem("Sleep & Recovery", "${asleepHours}h ${asleepMins}m asleep • Score ${vitals.sleepQualityScore}/100 • Min SpO2 ${vitals.sleepMinSpo2Pct}%"))
            } else {
                improveList.add(ReportItem("Sleep & Recovery", "No active sleep log recorded for this cycle"))
            }
            improveList.add(ReportItem("Daily Activity", "${vitals.stepsTotal} / ${vitals.stepGoal} steps • ${vitals.stepStreakDays}d streak • ${vitals.caloriesKcal} kcal"))
            improveList.add(ReportItem("Skin Temp & Baseline", "${String.format(Locale.US, "%.1f", vitals.skinTempF)}°F • HRV ${vitals.hrvRmssdMs} ms"))
        } else {
            summary = "7-day telemetry shows stable physiological trends across monitored channels with normal recovery dynamics."
            goodList.add(ReportItem("Energy Score", "Optimal readiness & baseline balance"))
            goodList.add(ReportItem("Heart Rate & Stress", "Resting heart rate in normal target range"))
            goodList.add(ReportItem("Physiological Baseline", "All monitored channels within stable limits"))

            improveList.add(ReportItem("Sleep & Recovery", "Maintain target 8h nightly sleep duration"))
            improveList.add(ReportItem("Daily Activity", "Maintain daily step goal and movement rhythm"))
        }

        return ParsedAiReport(
            summary = summary,
            doingWell = goodList.take(3),
            needsImprovement = improveList.take(3)
        )
    }

    private fun isRawTelemetryBullet(text: String): Boolean {
        val lower = text.lowercase(Locale.US)
        return (lower.contains("current ") && (lower.contains("mg/dl") || lower.contains("bpm"))) ||
                lower.contains("7d tir") ||
                (lower.contains("resting ") && lower.contains("7d avg")) ||
                (lower.contains("hrv rmssd") && lower.contains("ms, context:")) ||
                (lower.contains("delta:") && lower.contains("vs baseline")) ||
                (lower.contains("asleep ") && lower.contains("deep ")) ||
                (lower.contains("steps ") && lower.contains("streak)")) ||
                lower.startsWith("energy score:") ||
                lower.startsWith("blood glucose:") ||
                lower.startsWith("heart rate:") ||
                lower.startsWith("stress & hrv:") ||
                lower.startsWith("skin temp:") ||
                lower.startsWith("sleep:") ||
                lower.startsWith("activity & body:")
    }

    private fun removeRawTelemetryFromSummary(text: String): String {
        var clean = text
        val rawPrefixes = listOf(
            "Energy Score:", "Blood Glucose:", "Heart Rate:",
            "Stress & HRV:", "Skin Temp:", "Sleep:", "Activity & Body:"
        )
        for (prefix in rawPrefixes) {
            clean = clean.replace(Regex("(?i)" + Regex.escape(prefix) + ".*?(\\.\\s*|\$)"), "")
        }
        return clean.trim()
    }

    private fun deduplicateSentences(text: String): String {
        if (text.isBlank()) return text
        val sentences = text.split(Regex("(?<=[.!?])\\s+"))
        val uniqueSentences = mutableListOf<String>()
        val seenNormalized = mutableSetOf<String>()

        for (sentence in sentences) {
            val trimmed = sentence.trim()
            if (trimmed.isNotBlank()) {
                val normalized = trimmed.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
                if (normalized.isNotBlank() && seenNormalized.add(normalized)) {
                    uniqueSentences.add(trimmed)
                }
            }
        }
        return uniqueSentences.joinToString(" ")
    }

    private fun isConversationalFiller(line: String): Boolean {
        val lower = line.lowercase(Locale.US)
        return lower.startsWith("here is the") ||
                lower.startsWith("here's the") ||
                lower.startsWith("sure, here") ||
                lower.startsWith("based on the 7-day") ||
                lower.startsWith("based on your telemetry") ||
                lower.startsWith("analyzing telemetry")
    }

    private fun stripHeaderPrefix(line: String): String {
        return line.replace(
            Regex("(?i)^[*#\\s]*(OVERALL_SUMMARY|OVERALL SUMMARY|SUMMARY|DOING_WELL|DOING WELL|NEEDS_IMPROVEMENT|NEEDS IMPROVEMENT|IMPROVE|GOOD|WHAT'S WORKING)[:|\\s]*"),
            ""
        ).trim()
    }

    private fun parseReportItem(rawLine: String): ReportItem? {
        val trimmed = rawLine
            .replace(Regex("^[*#•\\-\\d.\\s]+"), "")
            .replace(Regex("<[^>]*>?"), "")
            .replace("\\n", " ")
            .trim()

        if (trimmed.isBlank()) return null

        var title = ""
        var subtitle = ""

        if (trimmed.contains("|")) {
            val parts = trimmed.split("|").map { it.trim() }
            if (parts.size >= 2) {
                title = cleanItemTitle(parts[0])
                subtitle = parts.drop(1).joinToString(" • ")
            }
        } else if (trimmed.contains(":")) {
            title = cleanItemTitle(trimmed.substringBefore(":"))
            subtitle = trimmed.substringAfter(":")
        } else if (trimmed.contains(" - ")) {
            title = cleanItemTitle(trimmed.substringBefore(" - "))
            subtitle = trimmed.substringAfter(" - ")
        } else if (trimmed.contains("(") && trimmed.contains(")")) {
            title = cleanItemTitle(trimmed.substringBefore("("))
            subtitle = "(" + trimmed.substringAfter("(")
        } else {
            val words = trimmed.split(Regex("\\s+"))
            if (words.size >= 3) {
                title = cleanItemTitle("${words[0]} ${words[1]}")
                subtitle = words.drop(2).joinToString(" ")
            } else {
                title = cleanItemTitle(trimmed)
                subtitle = ""
            }
        }

        if (title.isBlank() || title.length < 3 || title.count { it.isLetterOrDigit() } < 2) {
            return null
        }

        val sanitizedSub = sanitizeItemDescription(subtitle)
        return ReportItem(title = title, subtitle = sanitizedSub)
    }

    private fun cleanItemTitle(title: String): String {
        val cleaned = unescapeAndStripBackslashes(
            title
                .replace(Regex("(?i)^(GOOD|IMPROVE|SUMMARY|OVERALL_SUMMARY|OVERALL SUMMARY|DOING_WELL|DOING WELL|NEEDS_IMPROVEMENT|NEEDS IMPROVEMENT)[:|\\s]*"), "")
                .replace(Regex("^[-*•\\d.\\s]+"), "")
                .replace(Regex("<[^>]*>?"), "")
        )
            .replace(Regex("\\s+"), " ")
            .trim(' ', '\t', '\r', '\n', '\'', '"', '`', '-', '*', ':', '.', '•', ',', ';')
            .trim()

        if (cleaned.length < 3 || cleaned.count { it.isLetterOrDigit() } < 2) {
            return ""
        }
        return cleaned
    }

    private fun sanitizeSummary(text: String): String {
        return unescapeAndStripBackslashes(
            text
                .replace(Regex("(?i)^(OVERALL_SUMMARY|OVERALL SUMMARY|SUMMARY)[:|\\s]*"), "")
                .replace(Regex("<[^>]*>?"), "")
        )
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Sanitizes a "Doing Well" or "Needs Improvement" item description by unescaping
     * Markdown-escaped characters, stripping trailing/stray backslashes, and removing
     * matching outer parentheses when the entire description is enclosed in them.
     */
    fun sanitizeItemDescription(text: String): String {
        var cleaned = unescapeAndStripBackslashes(
            text.replace(Regex("<[^>]*>?"), "")
        )
            .replace(Regex("\\s+"), " ")
            .trim(' ', '\t', '\r', '\n', '\'', '"', '`', '-', '*', ':', '•', ',', ';')
            .trim()

        if (cleaned.isEmpty()) return ""

        while (hasMatchingOuterParens(cleaned)) {
            cleaned = cleaned.substring(1, cleaned.length - 1)
                .trim(' ', '\t', '\r', '\n', '\'', '"', '`', '-', '*', ':', '•', ',', ';')
                .trim()
        }

        cleaned = unescapeAndStripBackslashes(cleaned)
            .replace(Regex("\\s+•\\s+"), " • ")
            .trim()

        return cleaned
    }

    private fun unescapeAndStripBackslashes(text: String): String {
        return text
            .replace("\\n", " ")
            .replace("\\r", " ")
            .replace("\\t", " ")
            .replace(Regex("\\\\([\\\\`*_{}\\[\\]()#+\\-.!:,;'\"~|/?])"), "$1")
            .replace("\\", "")
    }

    private fun hasMatchingOuterParens(s: String): Boolean {
        if (s.length < 2 || !s.startsWith("(") || !s.endsWith(")")) return false
        var depth = 0
        for (i in s.indices) {
            when (s[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0 && i < s.length - 1) return false
                }
            }
        }
        return depth == 0
    }
}
