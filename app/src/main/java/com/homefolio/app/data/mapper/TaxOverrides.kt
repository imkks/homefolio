package com.homefolio.app.data.mapper

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.homefolio.model.Instrument
import com.homefolio.tax.AssetClass as TaxAssetClass
import java.math.BigDecimal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The user's own tax facts for one instrument, set on the holding page.
 * Every field is nullable: null means "work it out automatically"
 * (AMFI category / scheme name / bundled FMV table / instrument type).
 * A set field always wins over the automatic answer.
 */
data class TaxOverride(
    /** Stable instrument identity: ISIN, else scheme code, symbol, or id. */
    val key: String,
    val taxAssetClass: TaxAssetClass? = null,
    /** 31-Jan-2018 FMV per unit entered by the user (e.g. an equity fund's NAV that day). */
    val fmv31Jan2018PerUnit: BigDecimal? = null,
    val sttPaidOnAcquisition: Boolean? = null,
    val sttPaidOnTransfer: Boolean? = null,
    val sgbHeldFromOriginalIssue: Boolean? = null,
    val sgbRedeemedAtMaturity: Boolean? = null,
) {
    val isEmpty: Boolean
        get() = taxAssetClass == null && fmv31Jan2018PerUnit == null &&
            sttPaidOnAcquisition == null && sttPaidOnTransfer == null &&
            sgbHeldFromOriginalIssue == null && sgbRedeemedAtMaturity == null

    companion object {
        fun keyFor(instrument: Instrument): String =
            instrument.isin?.takeIf { it.isNotBlank() }?.uppercase()
                ?: instrument.schemeCode?.takeIf { it.isNotBlank() }?.let { "scheme:$it" }
                ?: instrument.symbol?.takeIf { it.isNotBlank() }
                    ?.let { "symbol:${it.uppercase()}" }
                ?: "id:${instrument.id}"
    }
}

/**
 * Line codec for overrides: one `key|class|fmv|sttAcq|sttTransfer|sgbIssue|sgbMaturity`
 * line per instrument, empty field = automatic. Kept pure so it is unit
 * tested without Android; malformed lines are dropped, never guessed.
 */
object TaxOverrideCodec {

    fun encode(overrides: Collection<TaxOverride>): String =
        overrides.filter { !it.isEmpty }.joinToString("\n") { o ->
            listOf(
                o.key,
                o.taxAssetClass?.name ?: "",
                o.fmv31Jan2018PerUnit?.toPlainString() ?: "",
                flag(o.sttPaidOnAcquisition),
                flag(o.sttPaidOnTransfer),
                flag(o.sgbHeldFromOriginalIssue),
                flag(o.sgbRedeemedAtMaturity),
            ).joinToString("|")
        }

    fun decode(text: String?): Map<String, TaxOverride> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, TaxOverride>()
        for (line in text.lineSequence()) {
            val parts = line.split('|')
            if (parts.size != 7 || parts[0].isBlank()) continue
            val taxClass = parts[1].takeIf { it.isNotBlank() }?.let {
                runCatching { TaxAssetClass.valueOf(it) }.getOrNull()
            }
            if (parts[1].isNotBlank() && taxClass == null) continue
            val fmv = parts[2].takeIf { it.isNotBlank() }
                ?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
            if (parts[2].isNotBlank() && fmv == null) continue
            if (parts.subList(3, 7).any { it !in setOf("", "0", "1") }) continue
            val flags = parts.subList(3, 7).map { parseFlag(it) }
            val override = TaxOverride(
                key = parts[0],
                taxAssetClass = taxClass,
                fmv31Jan2018PerUnit = fmv,
                sttPaidOnAcquisition = flags[0],
                sttPaidOnTransfer = flags[1],
                sgbHeldFromOriginalIssue = flags[2],
                sgbRedeemedAtMaturity = flags[3],
            )
            if (!override.isEmpty) out[override.key] = override
        }
        return out
    }

    private fun flag(value: Boolean?): String = when (value) {
        true -> "1"
        false -> "0"
        null -> ""
    }

    private fun parseFlag(text: String): Boolean? = when (text) {
        "1" -> true
        "0" -> false
        else -> null
    }
}

private val Context.taxOverrideStore: DataStore<Preferences> by
    preferencesDataStore(name = "homefolio_tax_overrides")

/**
 * Persists [TaxOverride]s in their own DataStore file. These are tax
 * classifications and a public 2018 price per unit — no amounts held,
 * quantities or identifiers beyond the instrument's public ISIN/scheme
 * code. (Hook for coordinator: clear this file in delete-all, alongside
 * AppPreferences.clearAll.)
 */
class TaxOverrideStore(context: Context) {

    private val store = context.applicationContext.taxOverrideStore

    /**
     * Fail closed, like AppPreferences.prefsFlow: a DataStore failure
     * propagates to the collector's error handling (startup error
     * screen / backup-export failure). Emitting empty preferences
     * instead silently dropped every user tax override — tax figures
     * reverted to automatic classification with no sign anything was
     * wrong, and a backup exported in that state omitted them.
     */
    val overrides: Flow<Map<String, TaxOverride>> = store.data
        .map { prefs -> TaxOverrideCodec.decode(prefs[KEY]) }

    suspend fun save(override: TaxOverride) {
        store.edit { prefs ->
            val current = TaxOverrideCodec.decode(prefs[KEY]).toMutableMap()
            if (override.isEmpty) {
                current.remove(override.key)
            } else {
                current[override.key] = override
            }
            prefs[KEY] = TaxOverrideCodec.encode(current.values)
        }
    }

    suspend fun clearAll() {
        store.edit { it.clear() }
    }

    /**
     * Replace every override in ONE edit (backup replace-restore):
     * clear-then-save-per-entry left a crash window with overrides
     * wiped or half-restored.
     */
    suspend fun replaceAll(overrides: Collection<TaxOverride>) {
        store.edit { prefs ->
            prefs[KEY] = TaxOverrideCodec.encode(overrides)
        }
    }

    /** Add overrides for keys not already set, in one edit (merge). */
    suspend fun addMissing(overrides: Collection<TaxOverride>) {
        if (overrides.isEmpty()) return
        store.edit { prefs ->
            val current = TaxOverrideCodec.decode(prefs[KEY]).toMutableMap()
            overrides.forEach { override ->
                if (!override.isEmpty && override.key !in current) {
                    current[override.key] = override
                }
            }
            prefs[KEY] = TaxOverrideCodec.encode(current.values)
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("tax_overrides_v1")
    }
}
