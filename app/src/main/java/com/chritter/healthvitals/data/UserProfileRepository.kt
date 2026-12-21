package com.chritter.healthvitals.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.userProfileDataStore: DataStore<Preferences> by preferencesDataStore(name = "user_profile_prefs")

class UserProfileRepository private constructor(context: Context) {

    private val dataStore = context.applicationContext.userProfileDataStore

    val userProfileFlow: Flow<UserProfile> = dataStore.data
        .catch { exception ->
            Log.e("UserProfileRepository", "Error reading user profile preferences, emitting empty preferences", exception)
            emit(emptyPreferences())
        }
        .map { prefs ->
            val birthDateMs = if (prefs.contains(KEY_BIRTH_DATE_MS)) {
                val raw = prefs[KEY_BIRTH_DATE_MS]
                if (raw != null && raw > 0L) raw else null
            } else null

            val medicalConditions = try {
                prefs[KEY_MEDICAL_CONDITIONS] ?: emptySet()
            } catch (_: Exception) {
                emptySet()
            }
            val customConditions = prefs[KEY_CUSTOM_CONDITIONS] ?: ""
            val medicationsNotes = prefs[KEY_MEDICATIONS_NOTES] ?: ""

            val workDaysStrings = prefs[KEY_WORK_DAYS] ?: setOf("1", "2", "3", "4", "5")
            val workDaysParsed = workDaysStrings.mapNotNull { it.toIntOrNull() }.filter { it in 1..7 }.toSet()
            val safeWorkDays = if (workDaysParsed.isEmpty()) setOf(1, 2, 3, 4, 5) else workDaysParsed

            val shiftStartMinutes = (prefs[KEY_SHIFT_START_MINUTES] ?: 540).coerceIn(0, 1439)
            val shiftEndMinutes = (prefs[KEY_SHIFT_END_MINUTES] ?: 1020).coerceIn(0, 1439)

            val nicotineFreqStr = prefs[KEY_NICOTINE_FREQUENCY] ?: SubstanceFrequency.NONE.name
            val cannabisFreqStr = prefs[KEY_CANNABIS_FREQUENCY] ?: SubstanceFrequency.NONE.name
            val alcoholFreqStr = prefs[KEY_ALCOHOL_FREQUENCY] ?: SubstanceFrequency.NONE.name

            val nicotineFreq = try { SubstanceFrequency.valueOf(nicotineFreqStr) } catch (_: Exception) { SubstanceFrequency.NONE }
            val cannabisFreq = try { SubstanceFrequency.valueOf(cannabisFreqStr) } catch (_: Exception) { SubstanceFrequency.NONE }
            val alcoholFreq = try { SubstanceFrequency.valueOf(alcoholFreqStr) } catch (_: Exception) { SubstanceFrequency.NONE }

            val nicotineUsed24h = prefs[KEY_NICOTINE_USED_24H] ?: false
            val cannabisUsed24h = prefs[KEY_CANNABIS_USED_24H] ?: false
            val alcoholUsed24h = prefs[KEY_ALCOHOL_USED_24H] ?: false

            UserProfile(
                birthDateMs = birthDateMs,
                medicalConditions = medicalConditions,
                customConditions = customConditions,
                medicationsNotes = medicationsNotes,
                workDays = safeWorkDays,
                shiftStartMinutes = shiftStartMinutes,
                shiftEndMinutes = shiftEndMinutes,
                nicotineFrequency = nicotineFreq,
                cannabisFrequency = cannabisFreq,
                alcoholFrequency = alcoholFreq,
                nicotineUsed24h = nicotineUsed24h,
                cannabisUsed24h = cannabisUsed24h,
                alcoholUsed24h = alcoholUsed24h
            )
        }

    suspend fun getUserProfile(): UserProfile {
        return try {
            userProfileFlow.first()
        } catch (e: Exception) {
            Log.e("UserProfileRepository", "Failed to get user profile, returning default", e)
            UserProfile()
        }
    }

    suspend fun updateProfile(profile: UserProfile) {
        try {
            dataStore.edit { prefs ->
                if (profile.birthDateMs != null && profile.birthDateMs > 0L) {
                    prefs[KEY_BIRTH_DATE_MS] = profile.birthDateMs
                } else {
                    prefs.remove(KEY_BIRTH_DATE_MS)
                }
                prefs[KEY_MEDICAL_CONDITIONS] = profile.medicalConditions
                prefs[KEY_CUSTOM_CONDITIONS] = profile.customConditions
                prefs[KEY_MEDICATIONS_NOTES] = profile.medicationsNotes
                prefs[KEY_WORK_DAYS] = profile.workDays.map { it.toString() }.toSet()
                prefs[KEY_SHIFT_START_MINUTES] = profile.shiftStartMinutes
                prefs[KEY_SHIFT_END_MINUTES] = profile.shiftEndMinutes
                prefs[KEY_NICOTINE_FREQUENCY] = profile.nicotineFrequency.name
                prefs[KEY_CANNABIS_FREQUENCY] = profile.cannabisFrequency.name
                prefs[KEY_ALCOHOL_FREQUENCY] = profile.alcoholFrequency.name
                prefs[KEY_NICOTINE_USED_24H] = profile.nicotineUsed24h
                prefs[KEY_CANNABIS_USED_24H] = profile.cannabisUsed24h
                prefs[KEY_ALCOHOL_USED_24H] = profile.alcoholUsed24h
            }
        } catch (e: Exception) {
            Log.e("UserProfileRepository", "Failed to update user profile", e)
        }
    }

    companion object {
        private val KEY_BIRTH_DATE_MS = longPreferencesKey("birth_date_ms")
        private val KEY_MEDICAL_CONDITIONS = stringSetPreferencesKey("medical_conditions")
        private val KEY_CUSTOM_CONDITIONS = stringPreferencesKey("custom_conditions")
        private val KEY_MEDICATIONS_NOTES = stringPreferencesKey("medications_notes")
        private val KEY_WORK_DAYS = stringSetPreferencesKey("work_days")
        private val KEY_SHIFT_START_MINUTES = intPreferencesKey("shift_start_minutes")
        private val KEY_SHIFT_END_MINUTES = intPreferencesKey("shift_end_minutes")
        private val KEY_NICOTINE_FREQUENCY = stringPreferencesKey("nicotine_frequency")
        private val KEY_CANNABIS_FREQUENCY = stringPreferencesKey("cannabis_frequency")
        private val KEY_ALCOHOL_FREQUENCY = stringPreferencesKey("alcohol_frequency")
        private val KEY_NICOTINE_USED_24H = booleanPreferencesKey("nicotine_used_24h")
        private val KEY_CANNABIS_USED_24H = booleanPreferencesKey("cannabis_used_24h")
        private val KEY_ALCOHOL_USED_24H = booleanPreferencesKey("alcohol_used_24h")

        @Volatile
        private var INSTANCE: UserProfileRepository? = null

        fun getInstance(context: Context): UserProfileRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: UserProfileRepository(context).also { INSTANCE = it }
            }
        }
    }
}
