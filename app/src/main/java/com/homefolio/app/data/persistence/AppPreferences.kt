package com.homefolio.app.data.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.homefolio.app.data.importing.MapperLifecycle
import com.homefolio.ingest.maskPansInText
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
    /**
     * Encoded alert-rule settings (enabled rules, per-rule severity,
     * headroom/age/window/scope config; see AlertRuleSettings in
     * HomefolioState). Rule names and thresholds only — no amounts
     * from the ledger, no names.
     */
    val alertRuleSettings: String = "",
    /** Column-mapping signature -> ColumnMapper.encode() string (headings/rules only, no PANs/amounts). */
    val savedColumnMappings: Map<String, String> = emptyMap(),
    /** Signature -> saved-at epoch millis (cap eviction order). */
    val savedColumnMappingSavedAt: Map<String, Long> = emptyMap(),
    /**
     * Malformed saved mappings moved aside on use: kept only so the
     * user can see and forget them; never applied to an import.
     */
    val quarantinedColumnMappings: Map<String, String> = emptyMap(),
    /**
     * Signature -> import batch id that saved the mapping, so
     * undoing that batch deletes the mapping even after a restart
     * (and for more than the most recent commit).
     */
    val columnMappingSavedByBatch: Map<String, String> = emptyMap(),
    /**
     * Encoded freshness-threshold overrides (category=days,
     * see FreshnessThresholds). Category names and day counts
     * only — no ledger data.
     */
    val freshnessThresholds: String = "",
    /**
     * Last "Sync MF Holdings" pipeline check: ISO instant +
     * outcome code (sample/consent/no_source). Timestamps and
     * a code only — the check itself reads consent state and
     * the (currently empty) disclosure-source registry.
     */
    val mfDisclosureCheckedAt: String? = null,
    val mfDisclosureCheckOutcome: String? = null,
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
            alertRuleSettings = p[ALERT_RULE_SETTINGS] ?: "",
            savedColumnMappings = decodeMappingEntries(
                p[SAVED_COLUMN_MAPPINGS] ?: emptySet(),
            ).mapValues { it.value.first },
            savedColumnMappingSavedAt = decodeMappingEntries(
                p[SAVED_COLUMN_MAPPINGS] ?: emptySet(),
            ).mapValues { it.value.second },
            quarantinedColumnMappings = decodeMappingEntries(
                p[QUARANTINED_COLUMN_MAPPINGS] ?: emptySet(),
            ).mapValues { it.value.first },
            columnMappingSavedByBatch =
                (p[MAPPING_SAVED_BY_BATCH] ?: emptySet())
                    .mapNotNull { entry ->
                        val idx = entry.indexOf('|')
                        if (idx <= 0) null else entry.substring(0, idx) to
                            entry.substring(idx + 1)
                    }.toMap(),
            freshnessThresholds = p[FRESHNESS_THRESHOLDS] ?: "",
            mfDisclosureCheckedAt = p[MF_DISCLOSURE_CHECKED_AT],
            mfDisclosureCheckOutcome = p[MF_DISCLOSURE_CHECK_OUTCOME],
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

    suspend fun setAlertRuleSettings(encoded: String) {
        store.edit { it[ALERT_RULE_SETTINGS] = encoded }
    }

    suspend fun setFreshnessThresholds(encoded: String) {
        store.edit { it[FRESHNESS_THRESHOLDS] = encoded }
    }

    suspend fun setMfDisclosureCheck(atIso: String, outcome: String) {
        store.edit {
            it[MF_DISCLOSURE_CHECKED_AT] = atIso
            it[MF_DISCLOSURE_CHECK_OUTCOME] = outcome
        }
    }

    /**
     * Persist a remembered mapping. Callers must only call this
     * after the import it belongs to has committed (see
     * MapperLifecycle). PANs are stripped here as a last line of
     * defence, the entry is timestamped, and the store is capped
     * at [MapperLifecycle.MAX_SAVED_MAPPINGS] with the oldest
     * evicted first (the just-saved entry is never evicted).
     * Saving also clears any quarantined entry for the signature:
     * the user has just re-mapped that format successfully.
     */
    suspend fun saveColumnMapping(
        signature: String,
        encoded: String,
        savedByBatchId: String? = null,
    ) {
        val clean = maskPansInText(encoded)
        store.edit { prefs ->
            val saved = decodeMappingEntries(
                prefs[SAVED_COLUMN_MAPPINGS] ?: emptySet(),
            ).toMutableMap()
            saved[signature] = clean to System.currentTimeMillis()
            val evict = MapperLifecycle.evictionsForCap(
                saved.mapValues { it.value.second },
                keep = signature,
            )
            evict.forEach { saved.remove(it) }
            prefs[SAVED_COLUMN_MAPPINGS] = encodeMappingEntries(saved)
            // Batch link for undo-deletes-mapping; a rename (no
            // batch id) keeps the existing link, eviction drops it.
            val links = (prefs[MAPPING_SAVED_BY_BATCH] ?: emptySet())
                .mapNotNull { entry ->
                    val idx = entry.indexOf('|')
                    if (idx <= 0) null else entry.substring(0, idx) to
                        entry.substring(idx + 1)
                }.toMap().toMutableMap()
            evict.forEach { links.remove(it) }
            if (savedByBatchId != null) links[signature] = savedByBatchId
            prefs[MAPPING_SAVED_BY_BATCH] =
                links.entries.map { (k, v) -> "$k|$v" }.toSet()
            val quarantined = decodeMappingEntries(
                prefs[QUARANTINED_COLUMN_MAPPINGS] ?: emptySet(),
            ).toMutableMap()
            if (quarantined.remove(signature) != null) {
                prefs[QUARANTINED_COLUMN_MAPPINGS] =
                    encodeMappingEntries(quarantined)
            }
        }
    }

    /** Forget a saved (or quarantined) mapping entirely. */
    suspend fun deleteColumnMapping(signature: String) {
        store.edit { prefs ->
            val saved = decodeMappingEntries(
                prefs[SAVED_COLUMN_MAPPINGS] ?: emptySet(),
            ).toMutableMap()
            if (saved.remove(signature) != null) {
                prefs[SAVED_COLUMN_MAPPINGS] = encodeMappingEntries(saved)
            }
            val quarantined = decodeMappingEntries(
                prefs[QUARANTINED_COLUMN_MAPPINGS] ?: emptySet(),
            ).toMutableMap()
            if (quarantined.remove(signature) != null) {
                prefs[QUARANTINED_COLUMN_MAPPINGS] =
                    encodeMappingEntries(quarantined)
            }
            prefs[MAPPING_SAVED_BY_BATCH] =
                (prefs[MAPPING_SAVED_BY_BATCH] ?: emptySet())
                    .filterNot { it.startsWith("$signature|") }.toSet()
        }
    }

    /**
     * Move a malformed saved mapping to quarantine: it stays
     * visible (Settings/Inbox) so the user can forget it, but is
     * never applied again. No-op when nothing is saved under
     * [signature].
     */
    suspend fun quarantineColumnMapping(signature: String) {
        store.edit { prefs ->
            val saved = decodeMappingEntries(
                prefs[SAVED_COLUMN_MAPPINGS] ?: emptySet(),
            ).toMutableMap()
            val entry = saved.remove(signature) ?: return@edit
            prefs[SAVED_COLUMN_MAPPINGS] = encodeMappingEntries(saved)
            val quarantined = decodeMappingEntries(
                prefs[QUARANTINED_COLUMN_MAPPINGS] ?: emptySet(),
            ).toMutableMap()
            quarantined[signature] = entry
            val evict = MapperLifecycle.evictionsForCap(
                quarantined.mapValues { it.value.second },
                keep = signature,
            )
            evict.forEach { quarantined.remove(it) }
            prefs[QUARANTINED_COLUMN_MAPPINGS] =
                encodeMappingEntries(quarantined)
            prefs[MAPPING_SAVED_BY_BATCH] =
                (prefs[MAPPING_SAVED_BY_BATCH] ?: emptySet())
                    .filterNot { it.startsWith("$signature|") }.toSet()
        }
    }

    /**
     * Backup-restore display prefs in ONE edit, so a crash cannot
     * leave onboarded=true with a stale scope/hide-amounts mix.
     * Saved column mappings belong to the replaced ledger's
     * imports (and their batch links now dangle), so they clear
     * in the same edit; the restored phone learns mappings
     * afresh from its own imports.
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
            it.remove(SAVED_COLUMN_MAPPINGS)
            it.remove(QUARANTINED_COLUMN_MAPPINGS)
            it.remove(MAPPING_SAVED_BY_BATCH)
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
        val ALERT_RULE_SETTINGS = stringPreferencesKey("alert_rule_settings")
        val FRESHNESS_THRESHOLDS = stringPreferencesKey("freshness_thresholds")
        val MF_DISCLOSURE_CHECKED_AT =
            stringPreferencesKey("mf_disclosure_checked_at")
        val MF_DISCLOSURE_CHECK_OUTCOME =
            stringPreferencesKey("mf_disclosure_check_outcome")
        val SAVED_COLUMN_MAPPINGS = stringSetPreferencesKey("saved_column_mappings")
        val QUARANTINED_COLUMN_MAPPINGS =
            stringSetPreferencesKey("quarantined_column_mappings")
        val MAPPING_SAVED_BY_BATCH =
            stringSetPreferencesKey("column_mapping_saved_by_batch")
    }
}

/**
 * Stored mapping entries are `signature|encoded|savedAtMillis`.
 * The encoded form percent-escapes `|`, so the split is exact.
 * Legacy two-part entries (no timestamp) read as saved-at 0 and
 * are therefore the first evicted by the cap.
 */
internal fun decodeMappingEntries(
    entries: Set<String>,
): Map<String, Pair<String, Long>> = entries.mapNotNull { entry ->
    val parts = entry.split('|')
    when {
        parts.size >= 3 && parts[0].isNotEmpty() ->
            parts[0] to (parts[1] to (parts[2].toLongOrNull() ?: 0L))
        parts.size == 2 && parts[0].isNotEmpty() ->
            parts[0] to (parts[1] to 0L)
        else -> null
    }
}.toMap()

internal fun encodeMappingEntries(
    entries: Map<String, Pair<String, Long>>,
): Set<String> = entries.map { (signature, value) ->
    "$signature|${value.first}|${value.second}"
}.toSet()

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
