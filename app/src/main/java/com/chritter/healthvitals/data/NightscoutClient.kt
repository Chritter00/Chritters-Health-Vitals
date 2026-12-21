package com.chritter.healthvitals.data

import android.util.Log
import com.chritter.healthvitals.model.GlucosePoint
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

sealed class NightscoutResult {
    data class Success(val points: List<GlucosePoint>) : NightscoutResult()
    data class Error(val message: String) : NightscoutResult()
}

/**
 * Sanitizes and cleans a user-provided Nightscout URL to produce a clean base URL.
 * Strips whitespace, newlines, trailing slashes, and any accidental '/api/v1' or '/api/v1/entries.json' suffix.
 */
fun cleanNightscoutUrl(rawUrl: String): String {
    var url = rawUrl.trim()
    url = url.replace("\r", "").replace("\n", "").trim()
    while (url.endsWith("/")) {
        url = url.dropLast(1).trim()
    }
    if (url.endsWith("/api/v1/entries.json", ignoreCase = true)) {
        url = url.dropLast("/api/v1/entries.json".length).trim()
    } else if (url.endsWith("/api/v1/entries", ignoreCase = true)) {
        url = url.dropLast("/api/v1/entries".length).trim()
    } else if (url.endsWith("/api/v1", ignoreCase = true)) {
        url = url.dropLast("/api/v1".length).trim()
    }
    while (url.endsWith("/")) {
        url = url.dropLast(1).trim()
    }
    return url
}

/**
 * Lightweight REST client for fetching blood glucose entries from a Nightscout server.
 * Uses native [HttpURLConnection] and [com.google.gson] to parse `/api/v1/entries.json`.
 */
class NightscoutClient {

    companion object {
        private const val TAG = "NightscoutClient"
        const val DEFAULT_COUNT = 25000

        fun sha1(input: String): String {
            return try {
                val digest = MessageDigest.getInstance("SHA-1")
                val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
                bytes.joinToString("") { "%02x".format(it) }
            } catch (e: Throwable) {
                input
            }
        }
    }

    /**
     * Fetches entries starting from [startEpochMs] up to [count] items.
     */
    suspend fun fetchEntries(
        baseUrl: String,
        token: String? = null,
        startEpochMs: Long = 0L,
        endEpochMs: Long = 0L,
        count: Int = DEFAULT_COUNT
    ): NightscoutResult = withContext(Dispatchers.IO) {
        val cleanUrl = cleanNightscoutUrl(baseUrl)
        if (cleanUrl.isBlank()) {
            return@withContext NightscoutResult.Error("Nightscout URL is not configured.")
        }
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            return@withContext NightscoutResult.Error("Invalid URL format. Must start with http:// or https://")
        }

        val fetchCount = if (count <= 0) DEFAULT_COUNT else count
        var fullUrlStr = "$cleanUrl/api/v1/entries.json?count=$fetchCount"
        if (startEpochMs > 0L) {
            fullUrlStr += "&find[date][\$gte]=$startEpochMs"
        }
        if (endEpochMs > 0L) {
            fullUrlStr += "&find[date][\$lte]=$endEpochMs"
        }

        val cleanToken = token?.trim().orEmpty()
        if (cleanToken.isNotEmpty()) {
            val encodedToken = URLEncoder.encode(cleanToken, "UTF-8")
            fullUrlStr += "&token=$encodedToken"
        }

        Log.d(TAG, "Fetching Nightscout entries from $fullUrlStr")

        var connection: HttpURLConnection? = null
        try {
            val url = URL(fullUrlStr)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "HealthVitals-Android/1.0")

                if (cleanToken.isNotEmpty()) {
                    val isAlready40Hex = cleanToken.length == 40 && cleanToken.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
                    val hashedSecret = if (isAlready40Hex) cleanToken.lowercase(Locale.ROOT) else sha1(cleanToken)
                    setRequestProperty("api-secret", hashedSecret)
                }
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                val errorStream = connection.errorStream?.bufferedReader()?.use { it.readText() }
                Log.e(TAG, "Nightscout HTTP error $responseCode: $errorStream")
                val errorMsg = when (responseCode) {
                    401, 403 -> "Authentication failed (401/403). Check your API Secret / Token."
                    404 -> "Endpoint not found (404). Verify your Nightscout URL."
                    else -> "Server returned HTTP error $responseCode."
                }
                return@withContext NightscoutResult.Error(errorMsg)
            }

            val jsonText = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val parsedPoints = parseEntriesJson(jsonText)
            Log.d(TAG, "Successfully fetched and parsed ${parsedPoints.size} valid reading(s) from Nightscout.")
            NightscoutResult.Success(parsedPoints)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to fetch entries from Nightscout", e)
            NightscoutResult.Error(ErrorDescriber.describe(e))
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseEntriesJson(jsonText: String): List<GlucosePoint> {
        val points = ArrayList<GlucosePoint>()
        try {
            val element = JsonParser.parseString(jsonText)
            if (!element.isJsonArray) return emptyList()

            for (item in element.asJsonArray) {
                if (!item.isJsonObject) continue
                val obj = item.asJsonObject

                val sgvElem = obj.get("sgv") ?: obj.get("mbg")
                val sgv = sgvElem?.asFloat ?: continue

                val dateElem = obj.get("date") ?: obj.get("mills") ?: obj.get("time")
                val rawTimeMs = dateElem?.asLong ?: continue

                if (sgv !in 20f..600f || rawTimeMs <= 0L) continue

                val normalizedMs = rawTimeMs - (rawTimeMs % 60_000L)
                points.add(GlucosePoint(timeMs = normalizedMs, mgdl = sgv, isGdh = false))
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error parsing Nightscout JSON response", e)
        }
        return points
    }
}
