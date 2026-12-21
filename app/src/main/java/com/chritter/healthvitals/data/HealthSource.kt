package com.chritter.healthvitals.data

import com.chritter.healthvitals.model.*
import java.time.Instant

/**
 * One backend (Samsung Health Data SDK or Health Connect). Implementations THROW on failure;
 * HealthDataRepository catches per metric so one broken metric never blanks the rest.
 * Return null when the call worked but there is simply no data.
 */
interface HealthSource {
    val kind: SourceKind
    suspend fun heartSamples(from: Instant, to: Instant): HrRaw?
    suspend fun steps(from: Instant, to: Instant): StepsRaw?
    suspend fun sleep(to: Instant): SleepData?
    suspend fun oxygen(from: Instant, to: Instant): Spo2Data?
    suspend fun calories(from: Instant, to: Instant): CaloriesData?
    suspend fun weight(from: Instant, to: Instant): WeightData?
}
