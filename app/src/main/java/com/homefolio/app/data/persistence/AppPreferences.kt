package com.homefolio.app.data.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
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
)

class AppPreferences(
    context: Context,
    /** DataStore failures surface here (startup error screen). */
    private val onError: (Throwable) -> Unit = {},
) {
    private val store = context.applicationContext.dataStore

    val prefs: Flow<AppPrefs> = store.data.catch { error ->
        if (error is kotlinx.coroutines.CancellationException) throw error
        // Empty prefs would look like a fresh install (first-run over
        // existing data), so the failure must be surfaced, not masked.
        onError(error)
        emit(androidx.datastore.preferences.core.emptyPreferences())
    }.map { p ->
        AppPrefs(
            onboarded = p[ONBOARDED] ?: false,
            isSample = p[IS_SAMPLE] ?: false,
            scopeId = p[SCOPE_ID] ?: "family",
            amountsHidden = p[AMOUNTS_HIDDEN] ?: false,
            hideAmountsOnOpen = p[HIDE_ON_OPEN] ?: false,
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
    }
}
