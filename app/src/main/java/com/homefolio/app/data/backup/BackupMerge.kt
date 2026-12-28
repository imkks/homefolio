package com.homefolio.app.data.backup

import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.database.AccountEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.PersonEntity
import com.homefolio.database.PriceEntity
import java.util.UUID

/**
 * Merge planning for restore: pure, deterministic, and computed
 * before anything is written, so the preview the user confirms is
 * exactly what the transaction then inserts.
 *
 * Identity rules (merge never overwrites an existing row):
 * - People and accounts match by UUID only. A masked PAN is never an
 *   identity — masks collide across different PANs, and merging two
 *   family members by mask would corrupt per-PAN tax. The cost: a
 *   backup from another phone whose people/accounts have different
 *   UUIDs merges as additional people/accounts. The UI says so.
 * - Instruments match by UUID, then ISIN, then (asset class +
 *   scheme code), then (asset class + symbol) when that match is
 *   unambiguous. Events and prices are remapped to the surviving
 *   instrument.
 * - Events match by UUID, then by dedup identity
 *   (dedupKey, occurrenceIndex) — the same identity statement
 *   re-import uses. A reversal whose target is already reversed is
 *   skipped, never double-applied. Manual events with no dedup key
 *   and a fresh UUID always insert; merging the same backup twice is
 *   still a no-op because the UUIDs then match.
 * - Import batches match by UUID; their items are inserted only for
 *   newly inserted batches, with event references remapped through
 *   event dedup.
 * - Prices upsert by (instrument, source, as-of) under the existing
 *   no-regress rule: only a strictly later fetch replaces a row.
 * - Tax overrides add entries for keys not already set on this phone.
 * - Settings are not merged; the phone's current settings win.
 */
data class MergePlan(
    val peopleToInsert: List<PersonEntity>,
    val accountsToInsert: List<AccountEntity>,
    val instrumentsToInsert: List<InstrumentEntity>,
    val importsToInsert: List<ImportEntity>,
    val eventsToInsert: List<LedgerEventEntity>,
    val importItemsToInsert: List<ImportItemEntity>,
    val pricesToUpsert: List<PriceEntity>,
    /** Incoming events skipped because they are already here. */
    val duplicateEvents: Int,
    val taxOverridesToSave: List<TaxOverride> = emptyList(),
) {
    val newEvents: Int get() = eventsToInsert.size
    val isNoOp: Boolean
        get() = peopleToInsert.isEmpty() && accountsToInsert.isEmpty() &&
            instrumentsToInsert.isEmpty() && importsToInsert.isEmpty() &&
            eventsToInsert.isEmpty() && importItemsToInsert.isEmpty() &&
            pricesToUpsert.isEmpty() && taxOverridesToSave.isEmpty()
}

object BackupMergePlanner {

    fun plan(existing: BackupPayload, incoming: BackupPayload): MergePlan {
        // --- people / accounts: UUID identity only ---
        val existingPeople = existing.people.map { it.id }.toSet()
        val peopleToInsert = incoming.people.filter { it.id !in existingPeople }

        val existingAccounts = existing.accounts.map { it.id }.toSet()
        val accountsToInsert = incoming.accounts.filter { it.id !in existingAccounts }

        // --- instruments: UUID, ISIN, scheme code, symbol ---
        val instrumentMap = HashMap<UUID, UUID>()
        val instrumentsToInsert = mutableListOf<InstrumentEntity>()
        val knownInstruments = existing.instruments.toMutableList()
        for (instrument in incoming.instruments) {
            // Blank identifiers never match. ISIN-conflict guard: a
            // scheme/symbol match whose ISINs both exist and differ is
            // a different instrument, never merged into it.
            fun isinCompatible(other: InstrumentEntity): Boolean {
                val a = instrument.isin?.trim()?.uppercase()?.ifEmpty { null }
                val b = other.isin?.trim()?.uppercase()?.ifEmpty { null }
                return a == null || b == null || a == b
            }
            val match = knownInstruments.firstOrNull { it.id == instrument.id }
                ?: instrument.isin?.trim()?.uppercase()?.ifEmpty { null }?.let { isin ->
                    knownInstruments.firstOrNull {
                        it.isin?.trim()?.uppercase() == isin
                    }
                }
                ?: instrument.schemeCode?.trim()?.ifEmpty { null }?.let { code ->
                    knownInstruments.filter {
                        it.assetClass == instrument.assetClass &&
                            it.schemeCode?.trim() == code && isinCompatible(it)
                    }.singleOrNull()
                }
                ?: instrument.symbol?.trim()?.ifEmpty { null }?.let { symbol ->
                    knownInstruments.filter {
                        it.assetClass == instrument.assetClass &&
                            it.symbol?.trim()?.equals(symbol, ignoreCase = true) == true &&
                            isinCompatible(it)
                    }.singleOrNull()
                }
            if (match != null) {
                instrumentMap[instrument.id] = match.id
            } else {
                instrumentMap[instrument.id] = instrument.id
                instrumentsToInsert += instrument
                knownInstruments += instrument
            }
        }

        // --- import batches: UUID identity ---
        val existingImports = existing.imports.map { it.id }.toSet()
        val importsToInsert = incoming.imports.filter { it.id !in existingImports }
        val newImportIds = importsToInsert.map { it.id }.toSet()

        // --- events: UUID, then dedup identity; reversals last ---
        val existingEventIds = existing.events.map { it.id }.toSet()
        val dedupToEventId = HashMap<Pair<String, Int>, UUID>()
        existing.events.forEach { event ->
            event.dedupKey?.let { dedupToEventId[it to event.occurrenceIndex] = event.id }
        }
        val reversedTargets = existing.events.mapNotNull { it.reversalOf }.toMutableSet()
        val eventMap = HashMap<UUID, UUID>()
        val eventsToInsert = mutableListOf<LedgerEventEntity>()
        var duplicateEvents = 0

        val orderedEvents = incoming.events.sortedWith(
            compareBy({ it.type == LedgerEventType.REVERSAL }, { it.recordedAt }, { it.id }),
        )
        for (event in orderedEvents) {
            val dedupIdentity = event.dedupKey?.let { it to event.occurrenceIndex }
            val mappedReversalTarget = event.reversalOf?.let { target ->
                eventMap[target] ?: target.takeIf { it in existingEventIds }
            }
            when {
                event.id in existingEventIds -> {
                    eventMap[event.id] = event.id
                    duplicateEvents++
                }
                dedupIdentity != null && dedupIdentity in dedupToEventId -> {
                    eventMap[event.id] = dedupToEventId.getValue(dedupIdentity)
                    duplicateEvents++
                }
                event.type == LedgerEventType.REVERSAL &&
                    mappedReversalTarget != null &&
                    mappedReversalTarget in reversedTargets -> {
                    // Already reversed here (or by an earlier planned
                    // reversal): applying it again would double-negate.
                    duplicateEvents++
                }
                else -> {
                    val remapped = event.copy(
                        instrumentId = instrumentMap[event.instrumentId]
                            ?: event.instrumentId,
                        reversalOf = event.reversalOf?.let { eventMap[it] ?: it },
                    )
                    eventsToInsert += remapped
                    eventMap[event.id] = event.id
                    dedupIdentity?.let { dedupToEventId[it] = event.id }
                    remapped.reversalOf?.let { reversedTargets += it }
                }
            }
        }

        // --- import items: only for newly inserted batches ---
        // An item whose event already existed here (dedup/UUID match)
        // is downgraded to DUPLICATE: keeping its NEW/CONFLICT
        // classification would make undo of the merged batch reverse
        // a pre-existing event this merge never inserted.
        val existingItemIds = existing.importItems.map { it.id }.toSet()
        val insertedEventIds = eventsToInsert.map { it.id }.toSet()
        val importItemsToInsert = incoming.importItems
            .filter { it.importId in newImportIds && it.id !in existingItemIds }
            .map { item ->
                val mappedEventId = item.eventId?.let { eventMap[it] }
                item.copy(
                    eventId = mappedEventId,
                    classification = if (
                        mappedEventId != null &&
                        mappedEventId !in insertedEventIds &&
                        item.classification in setOf("NEW", "CONFLICT")
                    ) {
                        "DUPLICATE"
                    } else {
                        item.classification
                    },
                )
            }

        // --- prices: remap, keep newest fetch per key, drop rows the
        // no-regress upsert would leave untouched anyway ---
        val existingPriceFetches = existing.prices.associate {
            Triple(it.instrumentId, it.source, it.asOf) to it.fetchedAt
        }
        val pricesToUpsert = incoming.prices
            .map { price ->
                price.copy(
                    instrumentId = instrumentMap[price.instrumentId] ?: price.instrumentId,
                )
            }
            .groupBy { Triple(it.instrumentId, it.source, it.asOf) }
            .values
            .map { rows -> rows.maxBy { it.fetchedAt } }
            .filter { price ->
                val existingFetch = existingPriceFetches[
                    Triple(price.instrumentId, price.source, price.asOf),
                ]
                existingFetch == null || price.fetchedAt > existingFetch
            }

        val existingOverrideKeys = existing.taxOverrides.map { it.key }.toSet()
        val taxOverridesToSave = incoming.taxOverrides
            .filter { !it.isEmpty && it.key !in existingOverrideKeys }

        return MergePlan(
            peopleToInsert = peopleToInsert,
            accountsToInsert = accountsToInsert,
            instrumentsToInsert = instrumentsToInsert,
            importsToInsert = importsToInsert,
            eventsToInsert = eventsToInsert,
            importItemsToInsert = importItemsToInsert,
            pricesToUpsert = pricesToUpsert,
            duplicateEvents = duplicateEvents,
            taxOverridesToSave = taxOverridesToSave,
        )
    }
}
