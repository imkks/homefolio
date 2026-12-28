package com.homefolio.app.data.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "homefolio_prefs")

/**
 * Non-ledger app settings in DataStore Preferences: onboarding/sample flags,
 * shared Family/PAN scope, hide-amounts. Feed consent, app-lock policy and
 * the request log live in the encrypted Room settings tables instead
 * (see RoomPrivacyRepository), sharing the delete-data plan.
 */
data class AppPrefs(
    val onboarded: Boolean = false,
    val isSample: Boolean = false,
    val scopeId: String = "family",
    val amountsHidden: Boolean = false,
    val hideAmountsOnOpen: Boolean = false,
    /**
     * Dismissed offline alert keys (rule + instrument UUID only — no
     * amounts or names, so DataStore is an acceptable home; cleared by
     * delete-all with everything else here).
     */
    val dismissedAlertKeys: Set<String> = emptySet(),
    /** Alert dedupKey -> snooze-until ISO date. */
    val snoozedAlerts: Map<String, String> = emptyMap(),
    val concentrationLimitPct: Int = 25,
    /** Column-mapping signature -> ColumnMapper.encode() string (headings/rules only, no PANs/amounts). */
    val savedColumnMappings: Map<String, String> = emptyMap(),
)

class AppPreferences(
    context: Context,
    /** DataStore failures surface here (startup error screen). */
    private val onError: (Throwable) -> Unit = {},
) {
    private val store = context.applicationContext.dataStore

    val prefs: Flow<AppPrefs> = prefsFlow(store.data, onError).map { p ->
        AppPrefs(
            onboarded = p[ONBOARDED] ?: false,
            isSample = p[IS_SAMPLE] ?: false,
            scopeId = p[SCOPE_ID] ?: "family",
            amountsHidden = p[AMOUNTS_HIDDEN] ?: false,
            hideAmountsOnOpen = p[HIDE_ON_OPEN] ?: false,
            dismissedAlertKeys = p[DISMISSED_ALERTS] ?: emptySet(),
            snoozedAlerts = (p[SNOOZED_ALERTS] ?: emptySet())
                .mapNotNull { entry ->
                    val idx = entry.lastIndexOf('|')
                    if (idx <= 0) null else entry.substring(0, idx) to
                        entry.substring(idx + 1)
                }.toMap(),
            concentrationLimitPct = p[CONCENTRATION_PCT]?.toIntOrNull() ?: 25,
            savedColumnMappings = (p[SAVED_COLUMN_MAPPINGS] ?: emptySet())
                .mapNotNull { entry ->
                    val idx = entry.indexOf('|')
                    if (idx <= 0) null else entry.substring(0, idx) to
                        entry.substring(idx + 1)
                }.toMap(),
        )
    }

    suspend fun setOnboarded(onboarded: Boolean, isSample: Boolean) {
        store.edit { it[ONBOARDED] = onboarded; it[IS_SAMPLE] = isSample }
    }

    suspend fun setIsSample(isSample: Boolean) {
        store.edit { it[IS_SAMPLE] = isSample }
    }

    suspend fun setScopeId(scopeId: String) {
        store.edit { it[SCOPE_ID] = scopeId }
    }

    suspend fun setAmountsHidden(hidden: Boolean) {
        store.edit { it[AMOUNTS_HIDDEN] = hidden }
    }

    suspend fun setHideAmountsOnOpen(value: Boolean) {
        store.edit { it[HIDE_ON_OPEN] = value }
    }

    suspend fun setDismissedAlertKeys(keys: Set<String>) {
        store.edit { it[DISMISSED_ALERTS] = keys }
    }

    suspend fun setSnoozedAlerts(map: Map<String, String>) {
        store.edit {
            it[SNOOZED_ALERTS] = map.entries.map { (k, v) -> "$k|$v" }.toSet()
        }
    }

    suspend fun setConcentrationLimitPct(pct: Int) {
        store.edit { it[CONCENTRATION_PCT] = pct.toString() }
    }

    suspend fun saveColumnMapping(signature: String, encoded: String) {
        store.edit { prefs ->
            val current = (prefs[SAVED_COLUMN_MAPPINGS] ?: emptySet())
                .filterNot { it.startsWith("$signature|") }
                .toMutableSet()
            current += "$signature|$encoded"
            prefs[SAVED_COLUMN_MAPPINGS] = current
        }
    }

    /**
     * Backup-restore display prefs in ONE edit, so a crash cannot
     * leave onboarded=true with a stale scope/hide-amounts mix.
     */
    suspend fun applyRestored(
        amountsHidden: Boolean,
        hideAmountsOnOpen: Boolean,
        scopeId: String,
    ) {
        store.edit {
            it[ONBOARDED] = true
            it[IS_SAMPLE] = false
            it[AMOUNTS_HIDDEN] = amountsHidden
            it[HIDE_ON_OPEN] = hideAmountsOnOpen
            it[SCOPE_ID] = scopeId
        }
    }

    /** Delete-all: back to first-run defaults. */
    suspend fun clearAll() {
        store.edit { it.clear() }
    }

    private companion object {
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val IS_SAMPLE = booleanPreferencesKey("is_sample")
        val SCOPE_ID = stringPreferencesKey("scope_id")
        val AMOUNTS_HIDDEN = booleanPreferencesKey("amounts_hidden")
        val HIDE_ON_OPEN = booleanPreferencesKey("hide_amounts_on_open")
        val DISMISSED_ALERTS = stringSetPreferencesKey("dismissed_alert_keys")
        val SNOOZED_ALERTS = stringSetPreferencesKey("snoozed_alerts")
        val CONCENTRATION_PCT = stringPreferencesKey("concentration_limit_pct")
        val SAVED_COLUMN_MAPPINGS = stringSetPreferencesKey("saved_column_mappings")
    }
}

/**
 * Fail closed on a DataStore failure: report it, then rethrow so every
 * collector's own error handling (startup error screen, backup export
 * failure) sees it. The previous behaviour emitted empty preferences
 * and completed — empty looks like a fresh install (first-run over
 * existing data, scope/hide-amounts silently reset, backup snapshot
 * silently exporting defaults), and completing killed the collector
 * for the rest of the process so later preference writes were never
 * observed again.
 */
internal fun prefsFlow(
    source: Flow<Preferences>,
    onError: (Throwable) -> Unit,
): Flow<Preferences> = source.catch { error ->
    if (error is kotlinx.coroutines.CancellationException) throw error
    onError(error)
    throw error
}
