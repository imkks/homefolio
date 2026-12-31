package com.homefolio.app.data.backup

import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.database.AccountEntity
import com.homefolio.database.ImportCancelledLegEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.IsinRegistryEntity
import com.homefolio.database.MfPortfolioHoldingEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.PersonEntity
import com.homefolio.database.PriceEntity
import com.homefolio.feeds.NiftyBenchmark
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
 * - The benchmark placeholder matches by UUID only, in both
 *   directions: it is not a holding, and its (legacy) ISIN/scheme
 *   must never absorb a genuine holding of the proxy fund, nor
 *   be absorbed into one.
 * - Import batches match by UUID; a UUID whose owner or file
 *   hash differs is a conflict (flagged, its items/legs not
 *   merged), never silently the same batch. Items insert for
 *   new batches and for existing batches missing them,
 *   content-deduped like cancelled legs. Cancelled legs insert
 *   for new batches and for
 *   existing batches missing them, deduped by content multiset
 *   per batch so a re-merge is still a no-op.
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
    /**
     * Cancelled legs not already here: legs of newly inserted
     * batches, plus legs an existing batch is missing (a
     * batch restored before legs were carried, or merged from
     * a backup that has them), content-deduped so merging the
     * same backup twice never doubles a suppressed count.
     */
    val cancelledLegsToInsert: List<ImportCancelledLegEntity> = emptyList(),
    val pricesToUpsert: List<PriceEntity>,
    /** Incoming events skipped because they are already here. */
    val duplicateEvents: Int,
    val taxOverridesToSave: List<TaxOverride> = emptyList(),
    /**
     * Import batches whose UUID is already here but whose owner
     * or file hash differs: not the same batch, so their items
     * and cancelled legs were not merged. Flagged for preview.
     */
    val importConflicts: List<UUID> = emptyList(),
    /** Disclosure rows not already here (content-deduped). */
    val disclosuresToInsert: List<MfPortfolioHoldingEntity> = emptyList(),
    /** Registry rows for ISINs not already known (never overwrite). */
    val registryToInsert: List<IsinRegistryEntity> = emptyList(),
) {
    val newEvents: Int get() = eventsToInsert.size
    val isNoOp: Boolean
        get() = peopleToInsert.isEmpty() && accountsToInsert.isEmpty() &&
            instrumentsToInsert.isEmpty() && importsToInsert.isEmpty() &&
            eventsToInsert.isEmpty() && importItemsToInsert.isEmpty() &&
            cancelledLegsToInsert.isEmpty() &&
            disclosuresToInsert.isEmpty() && registryToInsert.isEmpty() &&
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
            // Benchmark placeholder: UUID identity only, both
            // ways. A genuine proxy-fund holding must never
            // merge into it by ISIN/scheme/symbol, and it must
            // never merge into a genuine holding.
            val incomingIsBenchmark =
                instrument.id == NiftyBenchmark.INSTRUMENT_ID
            fun matchable(other: InstrumentEntity): Boolean =
                !incomingIsBenchmark &&
                    other.id != NiftyBenchmark.INSTRUMENT_ID
            val match = knownInstruments.firstOrNull { it.id == instrument.id }
                ?: instrument.isin?.trim()?.uppercase()?.ifEmpty { null }?.let { isin ->
                    knownInstruments.firstOrNull {
                        matchable(it) &&
                            it.isin?.trim()?.uppercase() == isin
                    }
                }
                ?: instrument.schemeCode?.trim()?.ifEmpty { null }?.let { code ->
                    knownInstruments.filter {
                        matchable(it) &&
                            it.assetClass == instrument.assetClass &&
                            it.schemeCode?.trim() == code && isinCompatible(it)
                    }.singleOrNull()
                }
                ?: instrument.symbol?.trim()?.ifEmpty { null }?.let { symbol ->
                    knownInstruments.filter {
                        matchable(it) &&
                            it.assetClass == instrument.assetClass &&
                            it.symbol?.trim()?.equals(symbol, ignoreCase = true) == true &&
                            isinCompatible(it)
                    }.singleOrNull()
                }
            if (match != null) {
                instrumentMap[instrument.id] = match.id
            } else {
                instrumentMap[instrument.id] = instrument.id
                val healed = if (incomingIsBenchmark) {
                    instrument.copy(
                        isin = null, schemeCode = null,
                        symbol = null, symbolExchange = null,
                    )
                } else {
                    instrument
                }
                instrumentsToInsert += healed
                knownInstruments += healed
            }
        }

        // --- import batches: UUID identity ---
        val existingImports = existing.imports.map { it.id }.toSet()
        val importsToInsert = incoming.imports.filter { it.id !in existingImports }
        val newImportIds = importsToInsert.map { it.id }.toSet()
        // Same UUID, different owner or file: not the same
        // batch. Flag it and keep its items/legs out, instead
        // of filing them under the wrong owner/batch.
        val existingImportsById = existing.imports.associateBy { it.id }
        val importConflicts = incoming.imports.filter { batch ->
            val here = existingImportsById[batch.id] ?: return@filter false
            (here.personId != null && batch.personId != null &&
                here.personId != batch.personId) ||
                (here.fileHash != null && batch.fileHash != null &&
                    here.fileHash != batch.fileHash)
        }.map { it.id }
        val conflictImportIds = importConflicts.toSet()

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

        // --- import items: new batches, plus existing batches
        // missing theirs (restored before items were carried),
        // content-deduped by multiset within the batch like
        // cancelled legs, so a re-merge is still a no-op and
        // genuine twin rows both count. Conflicted batches
        // (same UUID, different owner/file) never receive items.
        // An item whose event already existed here (dedup/UUID
        // match) is downgraded to DUPLICATE: keeping its
        // NEW/CONFLICT classification would make undo of the
        // merged batch reverse a pre-existing event this merge
        // never inserted.
        val existingItemIds = existing.importItems.map { it.id }.toSet()
        val insertedEventIds = eventsToInsert.map { it.id }.toSet()
        fun itemContentKey(item: ImportItemEntity): String = listOf(
            item.importId.toString(),
            item.eventId?.toString().orEmpty(),
            // NEW/CONFLICT downgrade to DUPLICATE when the event
            // is already here; bucket them so the stored NEW row
            // and the incoming downgraded copy are one content.
            if (item.classification.trim().uppercase() in
                setOf("NEW", "CONFLICT", "DUPLICATE")
            ) {
                "APPLIED"
            } else {
                item.classification.trim().uppercase()
            },
            item.sourceRow?.toString().orEmpty(),
            item.externalId.orEmpty(),
            item.dedupKey.orEmpty(),
            item.occurrenceIndex?.toString().orEmpty(),
        ).joinToString("|")
        val existingItemCounts = existing.importItems
            .groupingBy { itemContentKey(it) }.eachCount()
            .toMutableMap()
        val knownItemImportIds =
            (existingImports + newImportIds) - conflictImportIds
        val importItemsToInsert = incoming.importItems
            .filter { it.importId in knownItemImportIds }
            .map { item ->
                val mappedEventId = item.eventId?.let { eventMap[it] }
                item.copy(
                    eventId = mappedEventId,
                    classification = if (
                        item.classification in setOf("NEW", "CONFLICT") &&
                        (
                            // Event already here (dedup/UUID match).
                            (mappedEventId != null &&
                                mappedEventId !in insertedEventIds) ||
                                // Event skipped by the plan (a reversal
                                // whose target is already reversed):
                                // validation proved it was in the
                                // incoming payload, so an unmapped id
                                // means already-applied, never NEW
                                // with no event behind it.
                                (item.eventId != null && mappedEventId == null)
                            )
                    ) {
                        "DUPLICATE"
                    } else {
                        item.classification
                    },
                )
            }
            .filter { item ->
                if (item.id in existingItemIds) {
                    // Same row already here: consume one content
                    // slot so a twin under a fresh id still counts.
                    val key = itemContentKey(item)
                    val alreadyHere = existingItemCounts[key] ?: 0
                    if (alreadyHere > 0) {
                        existingItemCounts[key] = alreadyHere - 1
                    }
                    false
                } else {
                    val key = itemContentKey(item)
                    val alreadyHere = existingItemCounts[key] ?: 0
                    if (alreadyHere > 0) {
                        existingItemCounts[key] = alreadyHere - 1
                        false
                    } else {
                        true
                    }
                }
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

        // Cancelled legs ride with their batch, but an
        // existing batch may be missing its legs (restored
        // from an older backup that did not carry them, then
        // merged with one that does): those legs must land or
        // the reversed row resurrects on the next import.
        // Dedup is by content multiset within the batch, not
        // id alone — the same leg re-created under a fresh id
        // on another phone must not double the suppressed
        // count, while two identical legs in one statement
        // (genuine twins) both count. Legs naming a batch
        // that is neither here nor incoming never insert.
        fun legContentKey(leg: ImportCancelledLegEntity): String =
            listOf(
                leg.importId.toString(),
                leg.accountKey,
                leg.instrumentKey.trim().uppercase(),
                leg.eventType.trim().uppercase(),
                leg.tradeDate?.toString().orEmpty(),
                leg.quantity.abs().stripTrailingZeros()
                    .toPlainString(),
                leg.amount.abs().stripTrailingZeros()
                    .toPlainString(),
                // Mask glyphs are presentation: bullet and X
                // forms of one folio/PAN are one leg.
                leg.folioMasked.orEmpty().uppercase()
                    .replace(Regex("[•·*]"), "X")
                    .replace(Regex("[^A-Z0-9]"), ""),
                leg.panMasked.orEmpty().uppercase()
                    .replace(Regex("[•·*]"), "X")
                    .replace(Regex("[^A-Z0-9]"), ""),
                leg.mfIdentityHash?.lowercase().orEmpty(),
                leg.holderIdentityHash?.lowercase().orEmpty(),
            ).joinToString("|")
        val existingLegIds = existing.cancelledLegs.map { it.id }.toSet()
        val existingLegCounts = existing.cancelledLegs
            .groupingBy { legContentKey(it) }.eachCount()
            .toMutableMap()
        val knownImportIds = (existingImports + newImportIds) - conflictImportIds
        val cancelledLegsToInsert = incoming.cancelledLegs
            .filter { leg ->
                if (leg.importId !in knownImportIds ||
                    leg.id in existingLegIds
                ) {
                    false
                } else {
                    val key = legContentKey(leg)
                    val alreadyHere = existingLegCounts[key] ?: 0
                    if (alreadyHere > 0) {
                        existingLegCounts[key] = alreadyHere - 1
                        false
                    } else {
                        true
                    }
                }
            }

        // Bulk reference data: disclosures remap to the surviving
        // scheme and dedupe by content multiset (bulk sync mints
        // random row ids, so id alone would double every weight
        // on a re-merge); registry rows only fill unknown ISINs.
        fun disclosureKey(row: MfPortfolioHoldingEntity): String =
            listOf(
                row.schemeId.toString(), row.month, row.source,
                row.holdingIsin.uppercase(), row.holdingName,
                row.weight.stripTrailingZeros().toPlainString(),
                row.assetType, row.sector.orEmpty(),
                row.marketCap.orEmpty(), row.isHedged.toString(),
            ).joinToString("|")
        val existingDisclosureIds = existing.disclosures.map { it.id }.toSet()
        val existingDisclosureCounts = existing.disclosures
            .groupingBy { disclosureKey(it) }.eachCount().toMutableMap()
        val disclosuresToInsert = incoming.disclosures
            .map { row ->
                row.copy(
                    schemeId = instrumentMap[row.schemeId] ?: row.schemeId,
                )
            }
            .filter { row ->
                if (row.id in existingDisclosureIds) {
                    false
                } else {
                    val key = disclosureKey(row)
                    val alreadyHere = existingDisclosureCounts[key] ?: 0
                    if (alreadyHere > 0) {
                        existingDisclosureCounts[key] = alreadyHere - 1
                        false
                    } else {
                        true
                    }
                }
            }
        val existingRegistryIsins = existing.registry
            .map { it.isin.uppercase() }.toSet()
        val registryToInsert = incoming.registry.filter {
            it.isin.uppercase() !in existingRegistryIsins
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
            cancelledLegsToInsert = cancelledLegsToInsert,
            pricesToUpsert = pricesToUpsert,
            duplicateEvents = duplicateEvents,
            taxOverridesToSave = taxOverridesToSave,
            importConflicts = importConflicts,
            disclosuresToInsert = disclosuresToInsert,
            registryToInsert = registryToInsert,
        )
    }
}
