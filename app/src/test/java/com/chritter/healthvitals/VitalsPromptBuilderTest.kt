package com.chritter.healthvitals

import com.chritter.healthvitals.ai.VitalsPromptBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitalsPromptBuilderTest {

    @Test
    fun parseAiReport_blankText_withAllowFallbackFalse_returnsEmptyReport() {
        val result = VitalsPromptBuilder.parseAiReport(
            rawText = "",
            allowFallback = false
        )

        assertEquals("", result.summary)
        assertTrue(result.doingWell.isEmpty())
        assertTrue(result.needsImprovement.isEmpty())
    }

    @Test
    fun parseAiReport_partialSummaryOnly_withAllowFallbackFalse_doesNotInjectFallbackSections() {
        val result = VitalsPromptBuilder.parseAiReport(
            rawText = "SUMMARY: Your resting heart rate is trending steady.",
            allowFallback = false
        )

        assertEquals("Your resting heart rate is trending steady.", result.summary)
        assertTrue(result.doingWell.isEmpty())
        assertTrue(result.needsImprovement.isEmpty())
    }

    @Test
    fun parseAiReport_headerOnly_withAllowFallbackFalse_returnsEmptyReport() {
        val result = VitalsPromptBuilder.parseAiReport(
            rawText = "SUMMARY:",
            allowFallback = false
        )

        assertEquals("", result.summary)
        assertTrue(result.doingWell.isEmpty())
        assertTrue(result.needsImprovement.isEmpty())
    }

    @Test
    fun parseAiReport_blankText_withAllowFallbackTrue_returnsFallbackReport() {
        val result = VitalsPromptBuilder.parseAiReport(
            rawText = "",
            allowFallback = true
        )

        assertTrue(result.summary.isNotBlank())
        assertTrue(result.doingWell.isNotEmpty())
        assertTrue(result.needsImprovement.isNotEmpty())
    }

    @Test
    fun buildFullPrompt_instructsPlainTextWithoutParenthesesOrBackslashes() {
        val prompt = VitalsPromptBuilder.buildFullPrompt("Energy Score: 85/100")

        assertTrue(prompt.contains("Do NOT wrap item descriptions in parentheses"))
        assertTrue(prompt.contains("Do NOT use trailing backslashes or Markdown formatting", ignoreCase = true))
        assertTrue(!prompt.contains("(brief explanation)"))
        assertTrue(!prompt.contains("<Metric Value and brief context>"))
    }

    @Test
    fun parseAiReport_stripsTrailingBackslashesAndOuterParenthesesFromDescriptions() {
        val raw = """
            SUMMARY: Your glucose and recovery trends are steady.

            DOING_WELL:
            - Blood Glucose: (Currently, the user's glucose levels support their overall health profile.\)
            - Energy Score: ((Optimal readiness at 88/100.\*))

            NEEDS_IMPROVEMENT:
            - Sleep Duration: (Short sleep duration at 5h 40m.\)
        """.trimIndent()

        val result = VitalsPromptBuilder.parseAiReport(rawText = raw, allowFallback = false)

        assertEquals(2, result.doingWell.size)
        assertEquals(
            "Currently, the user's glucose levels support their overall health profile.",
            result.doingWell[0].subtitle
        )
        assertEquals("Optimal readiness at 88/100.", result.doingWell[1].subtitle)

        assertEquals(1, result.needsImprovement.size)
        assertEquals("Short sleep duration at 5h 40m.", result.needsImprovement[0].subtitle)
    }

    @Test
    fun sanitizeItemDescription_preservesInternalParenthesesAndStripsStrayBackslashes() {
        assertEquals(
            "72 bpm (resting) with steady recovery",
            VitalsPromptBuilder.sanitizeItemDescription("(72 bpm (resting) with steady recovery\\)")
        )
        assertEquals(
            "(72 bpm) resting, (good recovery)",
            VitalsPromptBuilder.sanitizeItemDescription("(72 bpm) resting, (good recovery)")
        )
    }
}
