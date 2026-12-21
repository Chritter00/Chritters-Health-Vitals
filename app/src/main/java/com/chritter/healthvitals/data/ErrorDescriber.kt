package com.chritter.healthvitals.data

import com.samsung.android.sdk.health.data.error.HealthDataException

object ErrorDescriber {
    fun describe(t: Throwable): String = when (t) {
        is HealthDataException ->
            "${SamsungHealthSource.errorName(t.errorCode)}: ${t.errorMessage ?: t.message ?: ""}".trim()
        is SecurityException ->
            "permission not granted (${t.message ?: "SecurityException"})"
        else -> "${t::class.java.simpleName}: ${t.message ?: ""}".trim()
    }
}
