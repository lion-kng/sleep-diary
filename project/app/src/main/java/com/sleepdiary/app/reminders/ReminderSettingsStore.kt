package com.sleepdiary.app.reminders

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.reminderPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(name = "reminders")

/**
 * Only the three local reminder toggles and a compact set of already-consumed occurrence keys are
 * stored here. No health field, time of day detail, or wake time text is put in preferences.
 */
class ReminderSettingsStore(context: Context) : ReminderSettingsPort {
    private val appContext = context.applicationContext
    private val data: DataStore<Preferences> = appContext.reminderPreferencesDataStore

    private val safeData: Flow<Preferences> = data.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    val settingsFlow: Flow<ReminderSettings> = safeData.map(::toSettings)

    private val ledgerFlow: Flow<ReminderLedger> = safeData.map { prefs ->
        ReminderLedger(prefs[CONSUMED_KEYS] ?: emptySet())
    }

    override suspend fun currentSettings(): ReminderSettings = settingsFlow.first()

    override suspend fun currentLedger(): ReminderLedger = ledgerFlow.first()

    override suspend fun consume(occurrenceKey: String) {
        data.edit { prefs ->
            val updated = (prefs[CONSUMED_KEYS] ?: emptySet()).toMutableSet()
            updated += occurrenceKey
            prefs[CONSUMED_KEYS] = updated
        }
    }

    suspend fun setEnabled(kind: ReminderKind, enabled: Boolean) {
        data.edit { prefs ->
            when (kind) {
                ReminderKind.EVENING_A -> prefs[EVENING_A_ENABLED] = enabled
                ReminderKind.WAKE_MORNING -> prefs[WAKE_ENABLED] = enabled
                ReminderKind.AFTERNOON_C -> prefs[AFTERNOON_C_ENABLED] = enabled
            }
        }
    }

    suspend fun setBedtime(minute: Int) {
        require(minute in 0..1439)
        data.edit { it[BEDTIME] = minute }
    }

    private fun toSettings(prefs: Preferences): ReminderSettings = ReminderSettings(
        eveningAEnabled = prefs[EVENING_A_ENABLED] ?: true,
        wakeEnabled = prefs[WAKE_ENABLED] ?: true,
        bedtimeMinute = prefs[BEDTIME]?.takeIf { it in 0..1439 } ?: ReminderPolicy.EVENING_A_MINUTE,
    )

    private companion object {
        val BEDTIME = intPreferencesKey("bedtime_minute")
        val EVENING_A_ENABLED = booleanPreferencesKey("evening_a_enabled")
        val WAKE_ENABLED = booleanPreferencesKey("wake_enabled")
        val AFTERNOON_C_ENABLED = booleanPreferencesKey("afternoon_c_enabled")
        val CONSUMED_KEYS = stringSetPreferencesKey("consumed_occurrence_keys")
    }
}
