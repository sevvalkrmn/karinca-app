package com.karinca.app.notification

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

// What each nudge notification last did — the caps in NudgeRules (once a day / week /
// budget period) are checked against these. Device-local on purpose: two phones each
// remind on their own, and nothing here is worth syncing.
@Singleton
class NudgeStateStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    enum class Key(val prefKey: String) {
        EVENING_REMINDER_SENT("nudge_evening_last_sent"),
        PACE_WARNING_SENT("nudge_pace_last_sent"),
        PERIOD_SUMMARY_PERIOD("nudge_summary_last_period_from"),
        THREE_DAYS_LEFT_PERIOD("nudge_three_days_last_period_from"),
    }

    private val permissionAskedKey = booleanPreferencesKey("nudge_permission_asked")

    suspend fun date(key: Key): LocalDate? =
        dataStore.data.first()[stringPreferencesKey(key.prefKey)]?.let(LocalDate::parse)

    suspend fun setDate(key: Key, date: LocalDate) {
        dataStore.edit { it[stringPreferencesKey(key.prefKey)] = date.toString() }
    }

    suspend fun permissionAsked(): Boolean = dataStore.data.first()[permissionAskedKey] ?: false

    suspend fun markPermissionAsked() {
        dataStore.edit { it[permissionAskedKey] = true }
    }
}
