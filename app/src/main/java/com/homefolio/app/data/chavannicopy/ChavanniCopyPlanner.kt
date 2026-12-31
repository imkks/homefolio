package com.homefolio.app.data.chavannicopy

import com.homefolio.app.data.persistence.StatementSnapshot
import com.homefolio.app.data.persistence.StatementSnapshotStore
import com.homefolio.database.AccountEntity
import com.homefolio.database.FeedStateEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportStatus
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.IsinRegistryEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.MfPortfolioHoldingEntity
import com.homefolio.database.PersonEntity
import com.homefolio.database.PriceEntity
import com.homefolio.ingest.maskAccountRef
import com.homefolio.ingest.maskPansInText
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.EventSource
import com.homefolio.model.PanMasking
import com.homefolio.model.QualityReason
import com.homefolio.model.QualityState
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** Homefolio state the planner merges against (one snapshot read). */
data class ChavanniExistingState(
    val people: List<PersonEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val instruments: List<InstrumentEntity> = emptyList(),
    val events: List<LedgerEventEntity> = emptyList(),
    val imports: List<ImportEntity> = emptyList(),
    val prices: List<PriceEntity> = emptyList(),
    val feedState: List<FeedStateEntity> = emptyList(),
    /** Existing bulk rows, for disclosure/registry merge (DB v7). */
    val disclosures: List<MfPortfolioHoldingEntity> = emptyList(),
    val registry: List<IsinRegistryEntity> = emptyList(),
)

/**
 * A fully planned copy: rows to insert inside ONE Room transaction,
 * plus the report. Planning is pure — no Android, no Room — so the
 * whole merge/idempotency/exactness behaviour is unit-testable
 * against synthetic Chavanni fixtures.
 */
data class ChavanniCopyPlan(
    val peopleToInsert: List<PersonEntity>,
    val accountsToInsert: List<AccountEntity>,
    val instrumentsToInsert: List<InstrumentEntity>,
    /** Existing instruments gaining a missing code/symbol/category. */
    val instrumentsToUpdate: List<InstrumentEntity>,
    val importsToInsert: List<ImportEntity>,
    /** Non-reversals first, then reversals (foreign-key order). */
    val eventsToInsert: List<LedgerEventEntity>,
    val pricesToUpsert: List<PriceEntity>,
    /**
     * Cash instruments whose previous CHAVANNI_COPY balance price
     * must be deleted (balance now zero/negative): leaving it
     * would keep valuing a closed EPF/PPF/FD at its old balance.
     */
    val cashPriceDeletes: List<UUID> = emptyList(),
    /**
     * Copied MF disclosures for the DB v7 table. Replace rule per
     * (scheme, month, source) — the importer deletes those groups
     * then inserts, exactly like a bulk sync, so a later bulk
     * sync (source india_mf_info) replaces copied rows only when
     * the copied source was also india_mf_info; other copied
     * sources keep their own group and loadDisclosures' newest
     * month wins in the engine.
     */
    val disclosuresToInsert: List<MfPortfolioHoldingEntity> = emptyList(),
    /** Registry rows merged from bse_scrip_registry/nse_bhavcopy_isins. */
    val registryToUpsert: List<IsinRegistryEntity> = emptyList(),
    /** feed_state rows: preserved tables, identity map, snapshots, meta. */
    val tenantRowsToUpsert: List<FeedStateEntity>,
    val report: ChavanniCopyReport,
    /** True when the ledger itself changes (bump ledger_version). */
    val ledgerChanged: Boolean,
)

/**
 * Merge semantics (also in docs/chavanni-copy-mapping.md):
 * - Identity is deterministic: person = hash(PAN), account =
 *   hash(kind, institution, external id, owner), instrument =
 *   ISIN/AMFI/symbol, event = Chavanni's own unique key
 *   (source_kind, account, dedup_key, occurrence_index), import
 *   file = (sha256, parser_version). Deterministic UUIDs +
 *   INSERT OR IGNORE make a re-copy a counted no-op.
 * - Before minting, the planner reuses: the identity map a previous
 *   copy stored, then a unique existing person/account/instrument
 *   match (masked PAN + name; person + type + institution + masked
 *   identifier; ISIN, then scheme code, then symbol). Ambiguous
 *   matches are never guessed — a separate row is created and
 *   flagged, because merging two PANs is the one unforgivable error.
 * - Existing rows are never edited except filling a missing
 *   instrument code/symbol/category, and the cash-balance lot
 *   (EPF/PPF/FD aggregate), which is reversed and re-issued when a
 *   later copy's balance/invested changed. Ledger history is
 *   append-only throughout.
 * - Events already imported from statements (ingest dedup keys)
 *   are NOT recognised as the same rows: copying a Chavanni
 *   database into a Homefolio that already imported the same
 *   statements can double-count. The UI says to copy into a fresh
 *   Homefolio or accept the merge counts; the report flags it.
 */
object ChavanniCopyPlanner {

    const val TENANT_PREFIX = "chavanni_copy_v1:"
    const val IDENTITY_KEY = TENANT_PREFIX + "identity"
    const val META_KEY = TENANT_PREFIX + "meta"
    fun preservedKey(table: String): String = TENANT_PREFIX + "table:" + table

    private val CASH_KINDS = setOf("epf", "ppf", "fixed_deposit")

    /** Tables whose mapped leg counts outcomes; see preserved loop. */
    private val MAPPED_LEG_COUNTED_TABLES = setOf(
        "mf_portfolio_holdings",
        "bse_scrip_registry",
        "nse_bhavcopy_isins",
        "corporate_actions",
    )
    private val SECRET_KEY = Regex(
        "(secret|token|password|passwd|api[_-]?key|private|credential)",
        RegexOption.IGNORE_CASE,
    )
    private val LONG_DIGITS = Regex("""\d{7,}""")

    fun plan(
        source: ChavanniSourceSnapshot,
        existing: ChavanniExistingState,
        now: Instant,
    ): ChavanniCopyPlan {
        val flags = FlagCounter()
        val outcomes = OutcomeTracker(source)

        if (!source.fromEncryptedBackup) {
            // A bare chavanni.db copied while Chavanni was running
            // may miss everything still in its -wal file: the
            // copy would silently be stale. The encrypted backup
            // (or copying while Chavanni is closed) is complete.
            flags.add(
                "a plain chavanni.db can be stale if Chavanni was " +
                    "running when it was copied (recent rows may " +
                    "sit in its -wal file) — the encrypted " +
                    "Chavanni backup is the complete copy",
            )
        }
        val unknownTables = source.presentTables -
            ChavanniTableRegistry.byTable.keys -
            setOf("sqlite_sequence", "sqlite_stat1", "sqlite_stat4")
        if (unknownTables.isNotEmpty()) {
            flags.add(
                "tables this copy does not know were not read: " +
                    unknownTables.sorted().joinToString(),
            )
        }

        // ---- identity map + preserved rows from a previous copy ----
        val identity = decodeIdentity(existing.feedState).toMutableMap()
        val existingPreserved = decodePreserved(existing.feedState)
        val existingFeedKeys = existing.feedState.map { it.key }.toSet()

        // ---- people -------------------------------------------------
        val peopleToInsert = mutableListOf<PersonEntity>()
        val personByPan = mutableMapOf<String, UUID>()
        val personDetails = mutableListOf<Map<String, String?>>()
        for (row in source.rowsOf("pans")) {
            val pan = row["pan"]?.trim()?.uppercase().orEmpty()
            if (pan.isEmpty()) {
                outcomes.flag("pans")
                flags.add("people without a PAN were skipped")
                continue
            }
            val label = maskFreeText(row["label"]?.trim().orEmpty())
                .ifEmpty { "Person" }
            val masked = PanMasking.mask(pan)
            val identityKey = "person:" + chavanniSha256("person|$pan")
            val existingId = identity[identityKey]
                ?: uniquePersonMatch(existing.people, masked, label)
            val id = existingId
                ?: chavanniDeterministicUuid(identityKey)
            identity[identityKey] = id
            personByPan[pan] = id
            personDetails += mapOf(
                "person_id" to id.toString(),
                "is_primary" to row["is_primary"],
                "created_at" to row["created_at"],
            )
            if (existing.people.any { it.id == id } ||
                peopleToInsert.any { it.id == id }
            ) {
                outcomes.duplicate("pans")
            } else {
                peopleToInsert += PersonEntity(
                    id = id,
                    displayName = label,
                    panMasked = masked,
                    createdAt = parseInstant(row["created_at"]) ?: now,
                    updatedAt = now,
                )
                outcomes.added("pans")
            }
        }

        // Unattributed owner for accounts Chavanni has not attributed.
        var unattributedId: UUID? = null
        fun unattributedPerson(): UUID {
            unattributedId?.let { return it }
            val identityKey = "person:unattributed"
            val id = identity[identityKey]
                ?: existing.people.firstOrNull {
                    it.displayName == "Unattributed" && it.panMasked == null
                }?.id
                ?: chavanniDeterministicUuid(identityKey)
            identity[identityKey] = id
            unattributedId = id
            if (existing.people.none { it.id == id } &&
                peopleToInsert.none { it.id == id }
            ) {
                peopleToInsert += PersonEntity(
                    id = id,
                    displayName = "Unattributed",
                    panMasked = null,
                    createdAt = now,
                    updatedAt = now,
                )
                flags.add(
                    "accounts with no PAN in Chavanni sit under " +
                        "Unattributed until you assign them",
                )
            }
            return id
        }

        // ---- accounts -----------------------------------------------
        val accountsToInsert = mutableListOf<AccountEntity>()
        val accountByChavanniId = mutableMapOf<Long, UUID>()
        val accountPerson = mutableMapOf<UUID, UUID?>()
        val accountDetails = mutableListOf<Map<String, String?>>()
        val accountRowsById = source.rowsOf("accounts")
            .mapNotNull { row -> row.long("id")?.let { it to row } }
            .toMap()
        for ((chavanniId, row) in accountRowsById) {
            val kind = row["kind"]?.trim()?.lowercase().orEmpty()
            val institution = row["institution"]?.trim().orEmpty()
            val externalId = row["external_id"]?.trim().orEmpty()
            val ownerPan = row["owner_pan"]?.trim()?.uppercase()
                ?.takeIf { it.isNotEmpty() }
            val personId = ownerPan?.let { personByPan[it] }
            if (ownerPan != null && personId == null) {
                flags.add(
                    "accounts whose PAN is missing from pans were " +
                        "left unattributed",
                )
            }
            val ownerId = personId ?: unattributedPerson()
            val type = accountType(kind)
            val maskedId = maskAccountRef(externalId)
            val identityKey = "account:" + chavanniSha256(
                "account|$kind|${institution.lowercase()}|" +
                    "$externalId|${ownerPan.orEmpty()}",
            )
            val existingId = identity[identityKey]
                ?: uniqueAccountMatch(
                    existing.accounts, ownerId, type, institution, maskedId,
                )
            val id = existingId ?: chavanniDeterministicUuid(identityKey)
            identity[identityKey] = id
            accountByChavanniId[chavanniId] = id
            accountPerson[id] = personId
            accountDetails += mapOf(
                "account_id" to id.toString(),
                "chavanni_kind" to kind,
                "holding_pattern" to row["holding_pattern"],
                "status" to row["status"],
                "owner_confirmed_at" to row["owner_confirmed_at"],
                "superseded_by_chavanni_id" to row["superseded_by"],
            )
            if (existing.accounts.any { it.id == id } ||
                accountsToInsert.any { it.id == id }
            ) {
                outcomes.duplicate("accounts")
            } else {
                val status = row["status"]?.trim()?.lowercase()
                accountsToInsert += AccountEntity(
                    id = id,
                    personId = ownerId,
                    type = type,
                    label = accountLabel(kind, institution),
                    institution = institution.ifEmpty { null },
                    identifierMasked = maskedId,
                    createdAt = parseInstant(row["created_at"]) ?: now,
                    updatedAt = now,
                    archivedAt = if (status != null && status != "active") {
                        now
                    } else {
                        null
                    },
                )
                outcomes.added("accounts")
            }
        }

        // ---- instruments --------------------------------------------
        val instrumentsToInsert = mutableListOf<InstrumentEntity>()
        val instrumentsToUpdate = mutableListOf<InstrumentEntity>()
        val instrumentByChavanniId = mutableMapOf<Long, UUID>()
        val instrumentKindByChavanniId = mutableMapOf<Long, String>()
        val instrumentDetails = mutableListOf<Map<String, String?>>()
        val allInstruments = (existing.instruments).toMutableList()
        for (row in source.rowsOf("instruments")) {
            val chavanniId = row.long("id") ?: continue
            val kind = row["kind"]?.trim()?.lowercase().orEmpty()
            instrumentKindByChavanniId[chavanniId] = kind
            val assetClass = assetClass(kind)
            val name = row["name"]?.trim().orEmpty()
                .ifEmpty { row["ticker"]?.trim().orEmpty() }
                .ifEmpty { "Instrument" }
            val isin = row["isin"]?.trim()?.uppercase()
                ?.takeIf { ISIN_SHAPE.matches(it) }
            if (row["isin"]?.isNotBlank() == true && isin == null) {
                flags.add(
                    "instruments with a malformed ISIN were copied " +
                        "without it",
                )
            }
            val schemeCode = row["amfi_code"]?.trim()?.ifEmpty { null }
            val symbol = row["ticker"]?.trim()?.ifEmpty { null }
            val exchange = row["exchange"]?.trim()?.uppercase()
                ?.takeIf { it == "NSE" || it == "BSE" }
            val currency = validCurrency(row["currency"], flags)
            val sector = row["sector"]?.trim()?.ifEmpty { null }
            val marketCap = row["market_cap"]?.trim()?.ifEmpty { null }
            val category = listOfNotNull(
                row["category"]?.trim()?.ifEmpty { null },
                row["sub_category"]?.trim()?.ifEmpty { null },
            ).joinToString(" · ").ifEmpty { null }
            val identityKey = "instrument:" + chavanniSha256(
                "instrument|$kind|${isin.orEmpty()}|" +
                    "${schemeCode.orEmpty()}|${symbol.orEmpty()}|" +
                    "${name.lowercase()}|$currency",
            )
            val match = identity[identityKey]?.let { id ->
                allInstruments.firstOrNull { it.id == id }
            } ?: uniqueInstrumentMatch(
                allInstruments, assetClass, isin, schemeCode, symbol,
            )
            val id = match?.id ?: chavanniDeterministicUuid(identityKey)
            identity[identityKey] = id
            instrumentByChavanniId[chavanniId] = id
            instrumentDetails += mapOf(
                "instrument_id" to id.toString(),
                "chavanni_kind" to kind,
                "amc" to row["amc"],
                "category" to row["category"],
                "sub_category" to row["sub_category"],
                "plan_type" to row["plan_type"],
                "option_type" to row["option_type"],
                "sector" to row["sector"],
                "market_cap" to row["market_cap"],
                "ter" to row["ter"],
                "metadata" to row["metadata"]?.let(::maskPansInText),
            )
            when {
                match == null &&
                    instrumentsToInsert.none { it.id == id } -> {
                    val entity = InstrumentEntity(
                        id = id,
                        assetClass = assetClass,
                        name = name,
                        isin = isin,
                        schemeCode = schemeCode,
                        symbol = symbol,
                        symbolExchange = exchange,
                        amfiCategory = category,
                        sector = sector,
                        marketCap = marketCap,
                        currency = currency,
                        createdAt = now,
                        updatedAt = now,
                    )
                    instrumentsToInsert += entity
                    allInstruments += entity
                    outcomes.added("instruments")
                }
                match != null -> {
                    outcomes.duplicate("instruments")
                    val filled = match.copy(
                        schemeCode = match.schemeCode ?: schemeCode,
                        symbol = match.symbol ?: symbol,
                        symbolExchange = match.symbolExchange ?: exchange,
                        amfiCategory = match.amfiCategory ?: category,
                        // Fill-only, like every other backfill: a
                        // sector/cap already proved on this phone
                        // is never overwritten by the copy.
                        sector = match.sector?.takeIf { it.isNotBlank() }
                            ?: sector,
                        marketCap = match.marketCap
                            ?.takeIf { it.isNotBlank() } ?: marketCap,
                        updatedAt = now,
                    )
                    if (filled != match.copy(updatedAt = now)) {
                        val pendingIndex = instrumentsToInsert
                            .indexOfFirst { it.id == id }
                        if (pendingIndex >= 0) {
                            instrumentsToInsert[pendingIndex] = filled
                        } else if (
                            instrumentsToUpdate.none { it.id == id }
                        ) {
                            instrumentsToUpdate += filled
                        }
                        val index = allInstruments.indexOfFirst {
                            it.id == id
                        }
                        if (index >= 0) allInstruments[index] = filled
                    }
                }
                else -> outcomes.duplicate("instruments")
            }
        }

        // Instrument links: old ISIN resolves to successor, as
        // Chavanni's load_ledger reads it. Chains followed, cycles
        // broken honestly.
        val linkTarget = mutableMapOf<Long, Long>()
        for (row in source.rowsOf("instrument_links")) {
            if (row["undone_at"]?.isNotBlank() == true) continue
            val old = row.long("old_instrument_id") ?: continue
            val new = row.long("new_instrument_id") ?: continue
            linkTarget[old] = new
        }
        fun resolvedInstrument(chavanniId: Long): UUID? {
            var current = chavanniId
            val seen = mutableSetOf<Long>()
            while (true) {
                val next = linkTarget[current] ?: break
                if (!seen.add(current)) {
                    flags.add(
                        "instrument links with a cycle were left " +
                            "unresolved",
                    )
                    break
                }
                current = next
            }
            return instrumentByChavanniId[current]
        }
        fun resolvedKind(chavanniId: Long): String {
            var current = chavanniId
            val seen = mutableSetOf<Long>()
            while (linkTarget[current] != null && seen.add(current)) {
                current = linkTarget.getValue(current)
            }
            return instrumentKindByChavanniId[current].orEmpty()
        }

        // ---- import files -------------------------------------------
        val importsToInsert = mutableListOf<ImportEntity>()
        val importByChavanniId = mutableMapOf<Long, UUID>()
        val eventCountByImport = source.rowsOf("ledger_events")
            .mapNotNull { it.long("import_file_id") }
            .groupingBy { it }.eachCount()
        for (row in source.rowsOf("import_files")) {
            val chavanniId = row.long("id") ?: continue
            val sha = row["sha256"]?.trim().orEmpty()
            val parserVersion = row["parser_version"]?.trim()
                ?.ifEmpty { null }
            val identityKey = "import:" + chavanniSha256(
                "import|$sha|${parserVersion.orEmpty()}",
            )
            val existingImport = identity[identityKey]?.let { id ->
                existing.imports.firstOrNull { it.id == id }
            } ?: existing.imports.firstOrNull {
                it.fileHash == sha && sha.isNotEmpty() &&
                    it.parserVersion == parserVersion
            }
            val id = existingImport?.id
                ?: chavanniDeterministicUuid(identityKey)
            identity[identityKey] = id
            importByChavanniId[chavanniId] = id
            if (existingImport != null ||
                importsToInsert.any { it.id == id }
            ) {
                outcomes.duplicate("import_files")
            } else {
                val status = row["status"]?.trim()?.lowercase().orEmpty()
                importsToInsert += ImportEntity(
                    id = id,
                    sourceKind = homefolioSourceKind(row["source_kind"]),
                    fileNameSanitised = row["filename"]?.let {
                        maskFreeText(it).take(120)
                    },
                    fileHash = sha.ifEmpty { null },
                    parserVersion = parserVersion,
                    committedAt = parseInstant(row["imported_at"]) ?: now,
                    status = if ("undo" in status) {
                        ImportStatus.UNDONE
                    } else {
                        ImportStatus.COMMITTED
                    },
                    totalRows = eventCountByImport[chavanniId] ?: 0,
                    newCount = eventCountByImport[chavanniId] ?: 0,
                    warnings = "Copied from Chavanni import history",
                )
                outcomes.added("import_files")
            }
        }

        // The copy batch itself: deterministic per source file, so a
        // re-copy of the same database adds no second history row.
        val copyBatchId = chavanniDeterministicUuid(
            "copy-batch|${source.fileSha256}",
        )
        val copyBatchExists = existing.imports.any { it.id == copyBatchId }

        // ---- ledger events ------------------------------------------
        val existingEventIds = existing.events.map { it.id }.toSet()
        val existingDedup = existing.events
            .mapNotNull { e -> e.dedupKey?.let { it to e.occurrenceIndex } }
            .toSet()
        val reversedTargetIds = existing.events
            .mapNotNull { it.reversalOf }.toSet()

        val eventRows = source.rowsOf("ledger_events")
            .sortedBy { it.long("id") ?: Long.MAX_VALUE }
        val rowById = eventRows.mapNotNull { row ->
            row.long("id")?.let { it to row }
        }.toMap()
        // Chavanni reversals: target id -> reversal row.
        val reversedChavanniIds = eventRows
            .filter { it["event_type"]?.uppercase() == "REVERSAL" }
            .mapNotNull { it.long("related_event_id") }
            .toSet()

        fun eventIdentity(row: ChavanniRow): Pair<UUID, String> {
            val accountChavanniId = row.long("account_id")
            val accountKey = accountChavanniId
                ?.let { accountByChavanniId[it]?.toString() }
                ?: "missing-account"
            val natural = "event|${row["source_kind"].orEmpty()}|" +
                "$accountKey|${row["dedup_key"].orEmpty()}"
            val dedupKey = "chavanni:" + chavanniSha256(natural)
            val occurrence = row["occurrence_index"]?.toIntOrNull() ?: 0
            return chavanniDeterministicUuid(
                "$natural|$occurrence",
            ) to dedupKey
        }

        val eventsToInsert = mutableListOf<LedgerEventEntity>()
        val reversalEvents = mutableListOf<LedgerEventEntity>()
        val eventDetails = mutableListOf<Map<String, String?>>()
        val unmappedEvents = mutableListOf<Map<String, String?>>()
        var eventsAdded = 0
        var eventsDuplicate = 0

        // Cash-balance groups (EPF/PPF/FD) aggregate after the pass.
        data class CashGroupKey(val accountId: UUID, val instrumentId: UUID)
        val cashGroups = mutableMapOf<CashGroupKey, MutableList<ChavanniRow>>()
        val cashKindByGroup = mutableMapOf<CashGroupKey, String>()

        // Accounts holding each instrument on/before a date, for
        // corporate-action application.
        val holdingAccounts = mutableMapOf<UUID, MutableSet<UUID>>()
        // Bonus units already credited, scoped to the credit date:
        // one credited bonus must not suppress every later bonus
        // action for that account/instrument forever.
        val bonusCredits =
            mutableSetOf<Triple<UUID, UUID, LocalDate?>>()
        val customValuations = mutableListOf<CustomValuation>()
        val queuedEventIds = mutableSetOf<UUID>()
        // Event ids that will exist in Room after this copy
        // (queued now, or already there): a reversal may only
        // point at one of these, or its FK crashes the commit
        // (INSERT OR IGNORE does not ignore FK violations).
        val mappedEventIds = mutableSetOf<UUID>()
        val queuedReversalTargets = mutableSetOf<UUID>()
        val existingByDedup = existing.events.mapNotNull { e ->
            e.dedupKey?.let { (it to e.occurrenceIndex) to e.id }
        }.toMap()
        // Reversals are handled after the main pass, so a reversal
        // listed before its target still resolves.
        val deferredReversals = mutableListOf<() -> Unit>()

        for (row in eventRows) {
            val type = row["event_type"]?.trim()?.uppercase().orEmpty()
            val accountChavanniId = row.long("account_id")
            val instrumentChavanniId = row.long("instrument_id")
            val accountId = accountChavanniId
                ?.let { accountByChavanniId[it] }
            val instrumentId = instrumentChavanniId
                ?.let { resolvedInstrument(it) }
            val kind = instrumentChavanniId
                ?.let { resolvedKind(it) }.orEmpty()
            val detail = ChavanniJson.parseObject(row["detail"])
            val (eventId, dedupKey) = eventIdentity(row)
            val occurrence = row["occurrence_index"]?.toIntOrNull() ?: 0

            eventDetails += mapOf(
                "event_id" to eventId.toString(),
                "chavanni_event_id" to row["id"],
                "event_type" to type,
                "settle_date" to row["settle_date"],
                "origin" to row["origin"],
                "source_kind" to row["source_kind"],
                "detail" to row["detail"]?.let(::maskPansInText),
            )

            if (accountId == null || instrumentId == null) {
                outcomes.flag("ledger_events")
                flags.add(
                    "ledger rows pointing at a missing account or " +
                        "instrument were preserved, not inserted",
                )
                unmappedEvents += preservedEventRow(row, eventId)
                continue
            }
            val personId = accountPerson[accountId]
            val businessDate = parseDate(row["trade_date"])
            if (businessDate == null) {
                flags.add(
                    "ledger rows with an unreadable date were copied " +
                        "with unknown date",
                )
            }
            val currency = validCurrency(row["currency"], flags)
            if (currency != "INR") {
                flags.add(
                    "foreign-currency rows were copied in their own " +
                        "currency; rupee valuation needs FX rates",
                )
            }
            val quantity = chavanniDecimal(row["quantity"])
            val price = chavanniDecimal(row["price"])
            val amount = chavanniDecimal(row["amount"])
            val fees = chavanniDecimal(row["fees"]) ?: BigDecimal.ZERO
            val costKnown = detail["cost_known"] as? Boolean
            val acquiredKnown = detail["acquired_known"] as? Boolean
            val acquiredDate = (detail["original_acq_date"] as? String)
                ?.let { parseDate(it) }
            val recordedAt = parseInstant(row["created_at"])
                ?: businessDate?.atStartOfDay(java.time.ZoneOffset.UTC)
                    ?.toInstant()
                ?: now
            val importId = row.long("import_file_id")
                ?.let { importByChavanniId[it] }
            val description = listOf("description", "narration", "note")
                .firstNotNullOfOrNull { detail[it] as? String }
                ?.let { maskFreeText(it).take(200) }

            fun base(
                entityType: LedgerEventType,
                qualityReasons: Set<QualityReason> = emptySet(),
                reversalOf: UUID? = null,
            ): LedgerEventEntity = LedgerEventEntity(
                id = eventId,
                type = entityType,
                accountId = accountId,
                instrumentId = instrumentId,
                personId = personId,
                businessDate = businessDate,
                recordedAt = recordedAt,
                dedupKey = dedupKey,
                occurrenceIndex = occurrence,
                source = eventSource(row["source_kind"]),
                qualityState = if (qualityReasons.isEmpty()) {
                    QualityState.COMPLETE
                } else {
                    QualityState.PARTIAL
                },
                qualityReasons = qualityReasons,
                importId = importId,
                reversalOf = reversalOf,
                description = description,
                currency = currency,
            )

            fun queue(entity: LedgerEventEntity, reversal: Boolean = false) {
                if (entity.id in existingEventIds ||
                    entity.id in queuedEventIds ||
                    entity.dedupKey?.let {
                        (it to entity.occurrenceIndex) in existingDedup
                    } == true
                ) {
                    eventsDuplicate++
                    outcomes.duplicate("ledger_events")
                    if (entity.id in existingEventIds) {
                        mappedEventIds += entity.id
                    }
                } else {
                    queuedEventIds += entity.id
                    mappedEventIds += entity.id
                    if (reversal) reversalEvents += entity
                    else eventsToInsert += entity
                    eventsAdded++
                    outcomes.added("ledger_events")
                }
                holdingAccounts.getOrPut(instrumentId) { mutableSetOf() }
                    .add(accountId)
            }

            fun unmapped(reason: String) {
                outcomes.flag("ledger_events")
                flags.add(reason)
                unmappedEvents += preservedEventRow(row, eventId)
            }

            val qty = quantity?.abs()
            val amt = amount?.abs()
            val feeAmount = fees.abs()
            val unknownCost = costKnown == false
            val quality = buildSet {
                if (unknownCost) add(QualityReason.UNKNOWN_COST)
                if (acquiredKnown == false) add(QualityReason.UNKNOWN_DATE)
                if (businessDate == null) add(QualityReason.UNKNOWN_DATE)
            }

            // Cash-balance kinds: aggregate, don't emit unit events.
            if (kind in CASH_KINDS && type in CASH_EVENT_TYPES) {
                if (row.long("id") in reversedChavanniIds) {
                    outcomes.duplicate("ledger_events")
                    continue
                }
                val key = CashGroupKey(accountId, instrumentId)
                cashGroups.getOrPut(key) { mutableListOf() } += row
                cashKindByGroup[key] = kind
                if (type == "INTEREST" && amt != null) {
                    // Income history stays a ledger event; it does
                    // not move quantity or value in Homefolio.
                    queue(
                        base(LedgerEventType.INTEREST, quality)
                            .copy(amount = amt),
                    )
                }
                // Non-interest cash rows are counted with their
                // aggregate lot below (added vs duplicate).
                continue
            }

            when (type) {
                "BUY", "SWITCH_IN", "SGB_ISSUE", "RSU_VEST" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "purchase rows without a quantity were " +
                                "preserved, not inserted",
                        )
                    } else {
                        if (detail["bonus_credit"] == true) {
                            bonusCredits +=
                                Triple(accountId, instrumentId, businessDate)
                        }
                        queue(
                            base(LedgerEventType.BUY, quality).copy(
                                quantity = qty,
                                pricePerUnit = if (unknownCost) {
                                    null
                                } else {
                                    price?.takeIf { it.signum() > 0 }
                                },
                                totalCost = if (unknownCost) {
                                    null
                                } else {
                                    amt?.plus(feeAmount)
                                },
                                fees = feeAmount.takeIf {
                                    it.signum() > 0
                                },
                            ),
                        )
                    }
                }
                "DIVIDEND_REINVEST" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "reinvestment rows without a quantity " +
                                "were preserved, not inserted",
                        )
                    } else {
                        queue(
                            base(
                                LedgerEventType.DIVIDEND_REINVEST, quality,
                            ).copy(
                                quantity = qty,
                                pricePerUnit = if (unknownCost) {
                                    null
                                } else {
                                    price?.takeIf { it.signum() > 0 }
                                },
                                totalCost = if (unknownCost) {
                                    null
                                } else {
                                    amt?.plus(feeAmount)
                                },
                                fees = feeAmount.takeIf {
                                    it.signum() > 0
                                },
                            ),
                        )
                    }
                }
                "SELL", "REDEMPTION", "SWITCH_OUT" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "sale rows without a quantity were " +
                                "preserved, not inserted",
                        )
                    } else {
                        val proceeds = amt?.minus(feeAmount)
                        if (proceeds != null && proceeds.signum() < 0) {
                            flags.add(
                                "sales whose charges exceed the " +
                                    "amount were copied with unknown " +
                                    "proceeds",
                            )
                        }
                        queue(
                            base(LedgerEventType.SELL, quality).copy(
                                quantity = qty,
                                pricePerUnit = price
                                    ?.takeIf { it.signum() > 0 },
                                totalProceeds = proceeds
                                    ?.takeIf { it.signum() >= 0 },
                                fees = feeAmount.takeIf {
                                    it.signum() > 0
                                },
                            ),
                        )
                    }
                }
                "SWITCH_IN_MERGER", "SEGREGATION" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "merger/segregation credits without a " +
                                "quantity were preserved, not inserted",
                        )
                    } else {
                        // Cost/acquisition belong to the old scheme;
                        // a TransferIn carries them without faking a
                        // purchase or a taxable sale on the other side.
                        val known = costKnown == true && amt != null
                        queue(
                            base(
                                LedgerEventType.TRANSFER_IN,
                                quality + if (known) {
                                    emptySet()
                                } else {
                                    setOf(QualityReason.UNKNOWN_COST)
                                },
                            ).copy(
                                quantity = qty,
                                costPerUnit = if (known) {
                                    price?.takeIf { it.signum() > 0 }
                                } else {
                                    null
                                },
                                totalCost = if (known) amt else null,
                                acquiredDate = acquiredDate,
                            ),
                        )
                    }
                }
                "SWITCH_OUT_MERGER" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "merger debits without a quantity were " +
                                "preserved, not inserted",
                        )
                    } else {
                        queue(
                            base(LedgerEventType.TRANSFER_OUT, quality)
                                .copy(quantity = qty),
                        )
                    }
                }
                "OPENING_LOT" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "opening lots without a quantity were " +
                                "preserved, not inserted",
                        )
                    } else {
                        queue(
                            base(LedgerEventType.OPENING_LOT, quality)
                                .copy(
                                    quantity = qty,
                                    costPerUnit = if (unknownCost) {
                                        null
                                    } else {
                                        price?.takeIf {
                                            it.signum() > 0
                                        }
                                    },
                                    totalCost = if (unknownCost) {
                                        null
                                    } else {
                                        amt?.plus(feeAmount)
                                    },
                                    acquiredDate = acquiredDate
                                        ?: businessDate
                                            .takeIf { acquiredKnown != false },
                                ),
                        )
                    }
                }
                "TRANSFER_IN" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "transfer-in rows without a quantity " +
                                "were preserved, not inserted",
                        )
                    } else {
                        val known = !unknownCost && amt != null &&
                            amt.signum() > 0
                        queue(
                            base(
                                LedgerEventType.TRANSFER_IN,
                                quality + if (known) {
                                    emptySet()
                                } else {
                                    setOf(QualityReason.UNKNOWN_COST)
                                },
                            ).copy(
                                quantity = qty,
                                costPerUnit = if (known) {
                                    price?.takeIf { it.signum() > 0 }
                                } else {
                                    null
                                },
                                totalCost = if (known) amt else null,
                                acquiredDate = acquiredDate,
                            ),
                        )
                    }
                }
                "TRANSFER_OUT" -> {
                    if (qty == null || qty.signum() <= 0) {
                        unmapped(
                            "transfer-out rows without a quantity " +
                                "were preserved, not inserted",
                        )
                    } else {
                        queue(
                            base(LedgerEventType.TRANSFER_OUT, quality)
                                .copy(quantity = qty),
                        )
                    }
                }
                "DIVIDEND" -> {
                    if (amt == null) {
                        unmapped(
                            "dividend rows without an amount were " +
                                "preserved, not inserted",
                        )
                    } else {
                        queue(
                            base(LedgerEventType.DIVIDEND, quality).copy(
                                amount = amt,
                                quantityHeld = qty
                                    ?.takeIf { it.signum() > 0 },
                            ),
                        )
                    }
                }
                "INTEREST" -> {
                    if (amt == null) {
                        unmapped(
                            "interest rows without an amount were " +
                                "preserved, not inserted",
                        )
                    } else {
                        queue(
                            base(LedgerEventType.INTEREST, quality)
                                .copy(amount = amt),
                        )
                    }
                }
                "VALUATION" -> {
                    // Custom asset stated value: a price observation
                    // (amount is the total value of `quantity` units).
                    // Cash kinds were aggregated above.
                    if (kind == "custom" && amt != null &&
                        qty != null && qty.signum() > 0 &&
                        businessDate != null
                    ) {
                        outcomes.added("ledger_events")
                        // amount / quantity at 12dp is inexact when
                        // the division does not terminate: flag it
                        // instead of presenting a rounded unit
                        // price as the stated value.
                        if (runCatching { amt.divide(qty) }.isFailure) {
                            flags.add(
                                "custom-asset valuations whose unit " +
                                    "price does not divide exactly " +
                                    "were copied rounded to 12 " +
                                    "decimal places",
                            )
                        }
                        customValuations += CustomValuation(
                            instrumentId, businessDate,
                            amt.divide(qty, 12, RoundingMode.HALF_UP),
                            currency,
                        )
                    } else {
                        unmapped(
                            "valuation rows Homefolio cannot hold " +
                                "were preserved, not inserted",
                        )
                    }
                }
                "CONTRIBUTION", "WITHDRAWAL" -> unmapped(
                    "contribution/withdrawal rows outside EPF/PPF/FD " +
                        "were preserved, not inserted",
                )
                "REVERSAL" -> {
                    // Deferred until every other row is planned:
                    // only then is it known whether the target
                    // actually mapped into Room. Queueing a
                    // reversal of an unmapped target (unholdable
                    // type, missing quantity, ...) crashed the
                    // whole commit on the reversal_of FK.
                    deferredReversals += {
                        val targetRow = row.long("related_event_id")
                            ?.let { rowById[it] }
                        val targetIdentity = targetRow?.let {
                            eventIdentity(it)
                        }
                        val targetKind = targetRow
                            ?.long("instrument_id")
                            ?.let { resolvedKind(it) }
                        val targetType = targetRow?.get("event_type")
                            ?.uppercase()
                        // The target may already be here under a
                        // different id with the same dedup identity
                        // (statement import): point at that row.
                        val targetOccurrence = targetRow
                            ?.get("occurrence_index")?.toIntOrNull() ?: 0
                        val targetId = targetIdentity?.first?.let { id ->
                            when {
                                id in mappedEventIds ||
                                    id in existingEventIds -> id
                                else -> existingByDedup[
                                    targetIdentity.second to
                                        targetOccurrence
                                ]
                            }
                        }
                        when {
                            targetRow == null || targetIdentity == null ->
                                unmapped(
                                    "reversals whose original row is " +
                                        "missing were preserved, " +
                                        "not inserted",
                                )
                            targetKind in CASH_KINDS &&
                                targetType in CASH_EVENT_TYPES -> {
                                // Already excluded from the cash
                                // aggregate.
                                outcomes.duplicate("ledger_events")
                            }
                            targetType == "REVERSAL" -> unmapped(
                                "reversals of a reversal were " +
                                    "preserved, not inserted",
                            )
                            targetId == null -> unmapped(
                                "reversals whose original row " +
                                    "could not be copied were " +
                                    "preserved, not inserted",
                            )
                            targetId in reversedTargetIds ||
                                targetId in queuedReversalTargets -> {
                                eventsDuplicate++
                                outcomes.duplicate("ledger_events")
                            }
                            else -> {
                                queuedReversalTargets += targetId
                                queue(
                                    base(
                                        LedgerEventType.REVERSAL,
                                        reversalOf = targetId,
                                    ).copy(
                                        reversalReason =
                                            (detail["reason"] as? String)
                                                ?.let {
                                                    maskFreeText(it)
                                                        .take(200)
                                                } ?: "Copied from Chavanni",
                                    ),
                                    reversal = true,
                                )
                            }
                        }
                    }
                }
                else -> unmapped(
                    "ledger rows of a type Homefolio cannot hold " +
                        "($type) were preserved, not inserted",
                )
            }
        }

        // Reversals last, now that every target's fate is known.
        deferredReversals.forEach { it() }

        // ---- cash-balance aggregates (EPF / PPF / FD) ---------------
        val pricesToUpsert = mutableListOf<PriceEntity>()
        val cashPriceDeletes = mutableListOf<UUID>()
        val existingPricesByKey = existing.prices.associateBy {
            Triple(it.instrumentId, it.source, it.asOf)
        }
        fun queuePrice(price: PriceEntity, table: String?) {
            val key = Triple(price.instrumentId, price.source, price.asOf)
            val existingRow = existingPricesByKey[key]
            // Honest counts vs the price upsert's fetched_at guard
            // (WHERE excluded.fetched_at > prices.fetched_at): a
            // copied row that is not strictly fresher than the
            // stored row will NOT land, so it counts as a
            // duplicate, never as an added price.
            if (existingRow != null &&
                (existingRow.price.compareTo(price.price) == 0 ||
                    !price.fetchedAt.isAfter(existingRow.fetchedAt))
            ) {
                if (table != null) outcomes.duplicate(table)
            } else {
                pricesToUpsert += price
                if (table != null) outcomes.added(table)
            }
        }

        for ((key, rows) in cashGroups) {
            val aggregate = cashAggregate(rows)
            val dedupKey = "chavanni-cash:" + chavanniSha256(
                "cash|${key.accountId}|${key.instrumentId}",
            )
            val existingLots = existing.events
                .filter { it.dedupKey == dedupKey }
                .sortedBy { it.occurrenceIndex }
            val liveLot = existingLots.lastOrNull {
                it.id !in reversedTargetIds
            }
            // Balance is part of sameness: invested/first-date
            // unchanged but balance moved (interest/withdrawal)
            // must re-issue, and a balance that fell to zero must
            // clear the old balance price below.
            val existingCashPrice = existing.prices
                .filter {
                    it.instrumentId == key.instrumentId &&
                        it.source == "CHAVANNI_COPY"
                }
                .maxWithOrNull(
                    compareBy({ it.asOf }, { it.fetchedAt }),
                )
            val balanceSame = if (aggregate.balance.signum() > 0) {
                existingCashPrice != null &&
                    existingCashPrice.price
                        .compareTo(aggregate.balance) == 0 &&
                    existingCashPrice.asOf == aggregate.lastDate
            } else {
                existingCashPrice == null
            }
            val sameAsLive = liveLot != null &&
                decimalEquals(liveLot.totalCost, aggregate.invested) &&
                liveLot.businessDate == aggregate.firstDate &&
                balanceSame
            val cashRowCount = rows.count {
                it["event_type"]?.uppercase() != "INTEREST"
            }
            if (sameAsLive) {
                repeat(cashRowCount) { outcomes.duplicate("ledger_events") }
            } else {
                repeat(cashRowCount) { outcomes.added("ledger_events") }
                if (liveLot != null) {
                    // Balance/invested moved since the last copy:
                    // reverse the old aggregate lot, issue a new one.
                    reversalEvents += LedgerEventEntity(
                        id = chavanniDeterministicUuid(
                            "$dedupKey|reversal|${liveLot.id}",
                        ),
                        type = LedgerEventType.REVERSAL,
                        accountId = key.accountId,
                        instrumentId = key.instrumentId,
                        personId = accountPerson[key.accountId],
                        businessDate = aggregate.lastDate,
                        recordedAt = now,
                        dedupKey = "$dedupKey:reversal",
                        occurrenceIndex = liveLot.occurrenceIndex,
                        source = EventSource.SYSTEM,
                        reversalOf = liveLot.id,
                        reversalReason =
                            "Chavanni balance updated by a later copy",
                        currency = aggregate.currency,
                    )
                    eventsAdded++
                }
                val occurrence = (existingLots.maxOfOrNull {
                    it.occurrenceIndex
                } ?: -1) + 1
                eventsToInsert += LedgerEventEntity(
                    id = chavanniDeterministicUuid(
                        "$dedupKey|lot|$occurrence|" +
                            "${aggregate.invested}|${aggregate.balance}",
                    ),
                    type = LedgerEventType.OPENING_LOT,
                    accountId = key.accountId,
                    instrumentId = key.instrumentId,
                    personId = accountPerson[key.accountId],
                    businessDate = aggregate.firstDate,
                    recordedAt = now,
                    dedupKey = dedupKey,
                    occurrenceIndex = occurrence,
                    source = EventSource.SYSTEM,
                    qualityState = if (aggregate.invested == null) {
                        QualityState.PARTIAL
                    } else {
                        QualityState.COMPLETE
                    },
                    qualityReasons = if (aggregate.invested == null) {
                        setOf(QualityReason.UNKNOWN_COST)
                    } else {
                        emptySet()
                    },
                    quantity = BigDecimal.ONE,
                    totalCost = aggregate.invested,
                    acquiredDate = aggregate.firstDate,
                    description = "Balance copied from Chavanni " +
                        "(${cashKindByGroup[key]}); contribution " +
                        "history preserved in the copy record",
                    currency = aggregate.currency,
                )
                eventsAdded++
                if (aggregate.invested == null) {
                    flags.add(
                        "EPF/PPF/FD balances whose invested amount " +
                            "Chavanni itself marks unknown were " +
                            "copied with unknown cost",
                    )
                }
            }
            if (aggregate.balance.signum() > 0 &&
                aggregate.lastDate != null
            ) {
                queuePrice(
                    PriceEntity(
                        instrumentId = key.instrumentId,
                        source = "CHAVANNI_COPY",
                        asOf = aggregate.lastDate,
                        price = aggregate.balance,
                        // This copy runs after the stored copy by
                        // construction, even when both land in the
                        // same instant (or the clock stepped back):
                        // without the bump the fetched_at upsert
                        // guard would silently drop a changed
                        // balance while the lot re-issues.
                        fetchedAt = if (
                            existingCashPrice != null &&
                            !now.isAfter(existingCashPrice.fetchedAt)
                        ) {
                            existingCashPrice.fetchedAt.plusMillis(1)
                        } else {
                            now
                        },
                        feedInstrumentKey = "cash-balance",
                        currency = aggregate.currency,
                    ),
                    null,
                )
            } else {
                // Zero/negative (or undated) balance: clear any
                // previous CHAVANNI_COPY balance price, or the
                // closed account keeps valuing at its old balance.
                if (existingCashPrice != null) {
                    cashPriceDeletes += key.instrumentId
                }
                flags.add(
                    if (aggregate.balance.signum() > 0) {
                        "EPF/PPF/FD balances with no date were " +
                            "copied without a value"
                    } else if (aggregate.balance.signum() < 0) {
                        "EPF/PPF/FD accounts with a negative " +
                            "balance were copied without a value"
                    } else {
                        "EPF/PPF/FD accounts with a zero balance " +
                            "were copied without a value"
                    },
                )
            }
        }

        // Custom-asset valuations become price observations.
        for (valuation in customValuations) {
            if (valuation.price.signum() <= 0) continue
            queuePrice(
                PriceEntity(
                    instrumentId = valuation.instrumentId,
                    source = "CHAVANNI_COPY",
                    asOf = valuation.asOf,
                    price = valuation.price,
                    fetchedAt = valuation.asOf
                        .atTime(23, 59).toInstant(java.time.ZoneOffset.UTC),
                    feedInstrumentKey = "custom-valuation",
                    currency = valuation.currency,
                ),
                null,
            )
        }
        // ---- corporate actions --------------------------------------
        for (row in source.rowsOf("corporate_actions")) {
            val instrumentChavanniId = row.long("instrument_id")
            val instrumentId = instrumentChavanniId
                ?.let { resolvedInstrument(it) }
            val actionKind = row["action_kind"]?.trim()?.uppercase()
                .orEmpty()
            val exDate = parseDate(row["ex_date"])
            val retired = row["retired_at"]?.isNotBlank() == true
            if (retired || instrumentId == null || exDate == null ||
                actionKind !in setOf("SPLIT", "BONUS")
            ) {
                outcomes.flag("corporate_actions")
                if (!retired && actionKind !in setOf("SPLIT", "BONUS")) {
                    flags.add(
                        "corporate actions other than split/bonus " +
                            "($actionKind) were preserved, not " +
                            "applied — Homefolio has no merger/" +
                            "demerger event yet",
                    )
                }
                continue
            }
            val ratio = integerRatio(
                chavanniDecimal(row["ratio_num"]),
                chavanniDecimal(row["ratio_den"]),
            )
            if (ratio == null ||
                (actionKind == "SPLIT" && ratio.first == ratio.second)
            ) {
                outcomes.flag("corporate_actions")
                flags.add(
                    "split/bonus actions with a non-integer ratio " +
                        "were preserved, not applied",
                )
                continue
            }
            val accounts = holdingAccounts[instrumentId].orEmpty()
            if (accounts.isEmpty()) {
                outcomes.flag("corporate_actions")
                flags.add(
                    "split/bonus actions for instruments with no " +
                        "copied holding were preserved, not applied",
                )
                continue
            }
            // One outcome per source row (the preserved leg does
            // not count this table), however many accounts it
            // applies to.
            var applied = 0
            var alreadyReflected = false
            for (accountId in accounts) {
                // Scoped per action/date: only a bonus credit for
                // THIS action (credited on/after its ex-date and
                // within 45 days, the credit window) suppresses
                // it — never every future bonus for the holding.
                val alreadyCredited = actionKind == "BONUS" &&
                    bonusCredits.any { (acc, inst, creditDate) ->
                        acc == accountId && inst == instrumentId &&
                            creditDate != null &&
                            !creditDate.isBefore(exDate) &&
                            !creditDate.isAfter(exDate.plusDays(45))
                    }
                if (alreadyCredited) {
                    alreadyReflected = true
                    flags.add(
                        "bonus actions already credited as units " +
                            "in the ledger were not applied twice",
                    )
                    continue
                }
                val dedupKey = "chavanni-ca:" + chavanniSha256(
                    "ca|${row["id"]}|$accountId",
                )
                val entity = LedgerEventEntity(
                    id = chavanniDeterministicUuid(dedupKey),
                    type = if (actionKind == "SPLIT") {
                        LedgerEventType.SPLIT
                    } else {
                        LedgerEventType.BONUS
                    },
                    accountId = accountId,
                    instrumentId = instrumentId,
                    personId = accountPerson[accountId],
                    businessDate = exDate,
                    recordedAt = parseInstant(row["created_at"]) ?: now,
                    dedupKey = dedupKey,
                    source = EventSource.SYSTEM,
                    ratioNumerator = ratio.first,
                    ratioDenominator = ratio.second,
                    description = row["detail"]?.let {
                        maskFreeText(it).take(200)
                    },
                )
                if (entity.id in existingEventIds ||
                    (dedupKey to 0) in existingDedup
                ) {
                    alreadyReflected = true
                } else {
                    eventsToInsert += entity
                    eventsAdded++
                    applied++
                }
            }
            when {
                applied > 0 -> outcomes.added("corporate_actions")
                // Already here, or already credited as units:
                // either way the row is reflected, not lost.
                alreadyReflected ->
                    outcomes.duplicate("corporate_actions")
            }
        }

        // ---- prices --------------------------------------------------
        val instrumentById = allInstruments.associateBy { it.id }
        for (row in source.rowsOf("prices")) {
            val instrumentId = row.long("instrument_id")
                ?.let { resolvedInstrument(it) }
            val asOf = parseDate(row["as_of"])
            val price = chavanniDecimal(row["price"])
            if (instrumentId == null || asOf == null ||
                price == null || price.signum() <= 0
            ) {
                outcomes.flag("prices")
                flags.add(
                    "price rows without a usable price were skipped",
                )
                continue
            }
            val instrument = instrumentById[instrumentId]
            queuePrice(
                PriceEntity(
                    instrumentId = instrumentId,
                    source = priceSource(row["source"]),
                    asOf = asOf,
                    price = price,
                    prevClose = chavanniDecimal(row["prev_close"])
                        ?.takeIf { it.signum() > 0 },
                    // End of the price's own day: a fresher feed
                    // fetch for the same day always wins the upsert.
                    fetchedAt = asOf.atTime(23, 59)
                        .toInstant(java.time.ZoneOffset.UTC),
                    feedInstrumentKey = instrument?.schemeCode
                        ?: instrument?.symbol
                        ?: instrument?.isin
                        ?: instrumentId.toString(),
                    currency = validCurrency(row["currency"], flags),
                ),
                "prices",
            )
        }

        // ---- statement snapshots ------------------------------------
        val tenantRows = mutableListOf<FeedStateEntity>()
        val snapshotsByBatch = mutableMapOf<UUID, MutableList<StatementSnapshot>>()
        for (row in source.rowsOf("statement_snapshots")) {
            val accountId = row.long("account_id")
                ?.let { accountByChavanniId[it] }
            val instrumentId = row.long("instrument_id")
                ?.let { resolvedInstrument(it) }
            val asOf = parseDate(row["as_of"])
            val units = chavanniDecimal(row["reported_units"])
            val batchId = row.long("import_file_id")
                ?.let { importByChavanniId[it] } ?: copyBatchId
            if (accountId == null || instrumentId == null ||
                asOf == null || units == null || units.signum() < 0
            ) {
                outcomes.flag("statement_snapshots")
                flags.add(
                    "statement balances that could not be placed " +
                        "were skipped",
                )
                continue
            }
            snapshotsByBatch.getOrPut(batchId) { mutableListOf() } +=
                StatementSnapshot(
                    batchId = batchId,
                    accountId = accountId,
                    instrumentId = instrumentId,
                    personId = accountPerson[accountId],
                    asOf = asOf,
                    quantity = units,
                    statementValue = chavanniDecimal(row["reported_value"])
                        ?.takeIf { it.signum() >= 0 },
                    sourceKind = homefolioSourceKind(row["source_kind"]),
                )
        }
        for ((batchId, snapshots) in snapshotsByBatch) {
            val key = StatementSnapshotStore.keyFor(batchId)
            if (key in existingFeedKeys) {
                repeat(snapshots.size) {
                    outcomes.duplicate("statement_snapshots")
                }
            } else {
                StatementSnapshotStore.entityFor(batchId, snapshots, now)
                    ?.let { tenantRows += it }
                repeat(snapshots.size) {
                    outcomes.added("statement_snapshots")
                }
            }
        }

        // ---- preserved tables ---------------------------------------
        val heldIsins = allInstruments.mapNotNull { it.isin }.toSet()
        val heldSchemeCodes = allInstruments
            .mapNotNull { it.schemeCode }.toSet()
        val heldInstrumentChavanniIds = instrumentByChavanniId.keys
        val preservedSets = mutableMapOf<String, List<Map<String, String?>>>()

        for (spec in ChavanniTableRegistry.specs) {
            if (spec.disposition == ChavanniTableDisposition.MAPPED ||
                spec.disposition == ChavanniTableDisposition.SKIPPED
            ) {
                continue
            }
            var rows = source.rowsOf(spec.table).map { row ->
                transformPreservedRow(
                    spec.table, row, personByPan, flags,
                )
            }.filterNotNull()
            if (spec.heldInstrumentsOnly) {
                val before = rows.size
                rows = rows.filter { row ->
                    row["isin"]?.uppercase() in heldIsins ||
                        row["isin2"]?.uppercase() in heldIsins ||
                        row["scheme_code"] in heldSchemeCodes
                }
                if (before > rows.size) {
                    flags.add(
                        "${spec.table}: only rows for held " +
                            "instruments were preserved " +
                            "(${before - rows.size} public rows " +
                            "left in Chavanni)",
                    )
                }
            }
            if (spec.table == "mf_portfolio_holdings") {
                rows = rows.filter { row ->
                    row.long("scheme_id") in heldInstrumentChavanniIds
                }
            }
            preservedSets[spec.table] = rows
        }
        // Synthetic preserved sets: columns of mapped tables that
        // Homefolio entities cannot hold. Nothing silently dropped.
        preservedSets["person_details"] = personDetails
        preservedSets["account_details"] = accountDetails
        preservedSets["instrument_details"] = instrumentDetails
        preservedSets["ledger_event_details"] = eventDetails
        if (unmappedEvents.isNotEmpty()) {
            preservedSets["ledger_events_unmapped"] = unmappedEvents
        }


        // ---- legs meet: bulk tables Homefolio now has (DB v7) ----
        // Copied disclosures land in mf_portfolio_holdings (the
        // look-through store), scrip/bhavcopy rows merge into
        // isin_registry. The verbatim preserved copies above stay
        // too (MAPPED_AND_PRESERVED), so nothing exact is lost.
        val disclosuresToInsert = mutableListOf<MfPortfolioHoldingEntity>()
        run {
            val incomingGroups = LinkedHashMap<
                Triple<UUID, String, String>,
                MutableList<MfPortfolioHoldingEntity>,
            >()
            val twinCounts = HashMap<String, Int>()
            for (row in source.rowsOf("mf_portfolio_holdings")) {
                val schemeId = row.long("scheme_id")
                    ?.let { resolvedInstrument(it) }
                val month = row["month"]?.trim().orEmpty()
                val holdingName = row["holding_name"]?.trim().orEmpty()
                val weight = chavanniDecimal(row["weight"])
                if (schemeId == null ||
                    !Regex("""^\d{4}-\d{2}$""").matches(month) ||
                    holdingName.isEmpty() || weight == null
                ) {
                    outcomes.flag("mf_portfolio_holdings")
                    flags.add(
                        "fund disclosure rows without a scheme, " +
                            "month, name or weight were preserved, " +
                            "not shown in look-through",
                    )
                    continue
                }
                // india_mf_info keeps its source so a later bulk
                // sync replaces the same (scheme, month) group;
                // any other Chavanni source becomes chavanni_copy,
                // which bulk sync never deletes (newest month
                // wins in the look-through engine).
                val rawSource = row["source"]?.trim()?.lowercase()
                    .orEmpty()
                val storedSource = if (rawSource == "india_mf_info") {
                    "india_mf_info"
                } else {
                    "chavanni_copy"
                }
                val holdingIsin = row["holding_isin"]?.trim()
                    ?.uppercase().orEmpty()
                val assetType = row["asset_type"]?.trim().orEmpty()
                val twinKey = listOf(
                    schemeId.toString(), month, storedSource,
                    holdingIsin, holdingName,
                    weight.stripTrailingZeros().toPlainString(),
                    assetType,
                ).joinToString("|")
                val twin = twinCounts.getOrDefault(twinKey, 0)
                twinCounts[twinKey] = twin + 1
                val entity = MfPortfolioHoldingEntity(
                    id = chavanniDeterministicUuid(
                        "disclosure|$twinKey|$twin",
                    ),
                    schemeId = schemeId,
                    month = month,
                    holdingIsin = holdingIsin,
                    holdingName = holdingName,
                    weight = weight,
                    assetType = assetType,
                    sector = row["sector"]?.trim()?.ifEmpty { null },
                    marketCap = row["market_cap"]?.trim()
                        ?.ifEmpty { null },
                    isHedged = row["is_hedged"]?.trim() in
                        setOf("1", "true", "TRUE"),
                    source = storedSource,
                    fetchedAt = parseInstant(row["fetched_at"]) ?: now,
                )
                incomingGroups.getOrPut(
                    Triple(schemeId, month, storedSource),
                ) { mutableListOf() } += entity
            }
            fun disclosureContent(
                rows: List<MfPortfolioHoldingEntity>,
            ): List<String> = rows.map { row ->
                listOf(
                    row.holdingIsin, row.holdingName,
                    row.weight.stripTrailingZeros().toPlainString(),
                    row.assetType, row.sector.orEmpty(),
                    row.marketCap.orEmpty(), row.isHedged.toString(),
                ).joinToString("|")
            }.sorted()
            val existingGroups = existing.disclosures.groupBy {
                Triple(it.schemeId, it.month, it.source)
            }
            for ((group, rows) in incomingGroups) {
                val here = existingGroups[group].orEmpty()
                if (here.isNotEmpty() &&
                    disclosureContent(here) == disclosureContent(rows)
                ) {
                    repeat(rows.size) {
                        outcomes.duplicate("mf_portfolio_holdings")
                    }
                } else {
                    disclosuresToInsert += rows
                    repeat(rows.size) {
                        outcomes.added("mf_portfolio_holdings")
                    }
                }
            }
        }

        val registryToUpsert = mutableListOf<IsinRegistryEntity>()
        run {
            val existingByIsin = existing.registry.associateBy {
                it.isin.uppercase()
            }
            val mergedByIsin = LinkedHashMap<String, IsinRegistryEntity>()
            fun mergeRegistryRow(
                table: String,
                row: ChavanniRow,
                exchange: String,
                sourceName: String,
            ) {
                val isin = row["isin"]?.trim()?.uppercase().orEmpty()
                if (!ISIN_SHAPE.matches(isin)) {
                    outcomes.flag(table)
                    flags.add(
                        "$table rows without a valid ISIN were " +
                            "preserved, not added to the registry",
                    )
                    return
                }
                if (isin !in heldIsins) {
                    // Counted once here (the preserved leg does
                    // not count registry tables): a public row
                    // left in Chavanni is flagged, not vanished.
                    outcomes.flag(table)
                    return
                }
                val here = mergedByIsin[isin] ?: existingByIsin[isin]
                fun fill(old: String?, vararg candidates: String?): String? =
                    old?.takeIf { it.isNotBlank() }
                        ?: candidates.firstNotNullOfOrNull {
                            it?.trim()?.ifEmpty { null }
                        }
                val firstSeen = listOfNotNull(
                    here?.firstSeen,
                    parseDate(row["first_seen"]),
                    parseDate(row["first_seen_at"]),
                    parseDate(row["seen_on"]),
                ).minOrNull()
                val lastSeen = listOfNotNull(
                    here?.lastSeen,
                    parseDate(row["last_seen"]),
                    parseDate(row["last_seen_at"]),
                    parseDate(row["trade_date"]),
                    parseDate(row["file_date"]),
                ).maxOrNull()
                // Earlier in Chavanni's order wins the label
                // (india_mf_info, amfi, nse, bse, equity
                // metadata — RegistrySource.priority, lower is
                // earlier); fields only ever fill gaps.
                fun priority(source: String): Int = when (source) {
                    "INDIA_MF_INFO" -> 0
                    "AMFI_NAV" -> 1
                    "NSE_BHAVCOPY" -> 2
                    "BSE_BHAVCOPY" -> 3
                    else -> 4
                }
                val merged = IsinRegistryEntity(
                    isin = isin,
                    kind = here?.kind ?: "EQUITY",
                    name = fill(
                        here?.name, row["name"], row["company_name"],
                        row["security_name"],
                    ),
                    amfiCode = fill(here?.amfiCode, row["amfi_code"]),
                    symbol = fill(
                        here?.symbol, row["symbol"], row["ticker"],
                    ),
                    exchange = fill(here?.exchange, exchange),
                    sector = fill(here?.sector, row["sector"]),
                    marketCap = fill(
                        here?.marketCap, row["market_cap"],
                    ),
                    scripCode = fill(
                        here?.scripCode, row["scrip_code"],
                        row["scripcode"], row["code"],
                    ),
                    series = fill(here?.series, row["series"]),
                    source = if (here == null ||
                        priority(sourceName) < priority(here.source)
                    ) {
                        sourceName
                    } else {
                        here.source
                    },
                    firstSeen = firstSeen,
                    lastSeen = lastSeen,
                    updatedAt = now,
                )
                if (here != null &&
                    merged.copy(updatedAt = here.updatedAt) == here
                ) {
                    outcomes.duplicate(table)
                } else {
                    mergedByIsin[isin] = merged
                    outcomes.added(table)
                }
            }
            // Chavanni resolution order (IsinRecognition):
            // NSE bhavcopy membership before BSE scrip registry.
            // Merge is fill-only, so processing in that order is
            // what makes the higher-priority source win each
            // field (symbol/exchange/source label) while BSE
            // still fills gaps (scrip code, name, seen window).
            for (row in source.rowsOf("nse_bhavcopy_isins")) {
                mergeRegistryRow(
                    "nse_bhavcopy_isins", row, "NSE", "NSE_BHAVCOPY",
                )
            }
            for (row in source.rowsOf("bse_scrip_registry")) {
                mergeRegistryRow(
                    "bse_scrip_registry", row, "BSE", "BSE_BHAVCOPY",
                )
            }
            registryToUpsert += mergedByIsin.values
        }

        for ((table, rows) in preservedSets) {
            val spec = ChavanniTableRegistry.byTable[table]
            val keyColumns = spec?.preservedKeyColumns.orEmpty()
                .ifEmpty {
                    when (table) {
                        "person_details" -> listOf("person_id")
                        "account_details" -> listOf("account_id")
                        "instrument_details" -> listOf("instrument_id")
                        "ledger_event_details",
                        "ledger_events_unmapped" -> listOf("event_id")
                        else -> emptyList()
                    }
                }
            val merged = mergePreserved(
                existingPreserved[table].orEmpty(), rows, keyColumns,
            )
            if (merged.added > 0 || merged.changed > 0 ||
                merged.rows.isNotEmpty() &&
                preservedKey(table) !in existingFeedKeys
            ) {
                tenantRows += FeedStateEntity(
                    key = preservedKey(table),
                    value = merged.rows.joinToString("\n") { row ->
                        ChavanniJson.write(row)
                    },
                    updatedAt = now,
                )
            }
            // One outcome per source row: for these
            // MAPPED_AND_PRESERVED tables the mapped leg above
            // already counts every row (disclosure store,
            // registry merge, applied corporate action), so
            // counting the verbatim preserved copy too reported
            // 2 added for 1 source row. instrument_links keeps
            // preserved counting — its mapped leg stores nothing.
            if (spec != null && table !in MAPPED_LEG_COUNTED_TABLES) {
                repeat(merged.added) { outcomes.added(table) }
                repeat(merged.duplicates) { outcomes.duplicate(table) }
            }
        }

        // Identity map + meta.
        tenantRows += FeedStateEntity(
            key = IDENTITY_KEY,
            value = identity.entries.sortedBy { it.key }
                .joinToString("\n") { (key, id) ->
                    ChavanniJson.write(
                        mapOf("k" to key, "v" to id.toString()),
                    )
                },
            updatedAt = now,
        )

        val allEvents = eventsToInsert + reversalEvents
        if (!copyBatchExists) {
            importsToInsert += ImportEntity(
                id = copyBatchId,
                sourceKind = "CHAVANNI_COPY",
                fileHash = source.fileSha256,
                parserVersion = "chavanni-copy-1",
                committedAt = now,
                totalRows = source.rowsOf("ledger_events").size,
                newCount = eventsAdded,
                duplicateCount = eventsDuplicate,
                warnings = if (source.fromEncryptedBackup) {
                    "Copied from an encrypted Chavanni backup " +
                        "(schema ${source.schemaVersion})"
                } else {
                    "Copied from a Chavanni database " +
                        "(schema ${source.schemaVersion})"
                },
            )
        }

        if (existing.events.isNotEmpty() && eventsAdded > 0) {
            // Critical: always first in the report/preview, never
            // buried under minor notes or a take(6) cut.
            flags.addCritical(
                "Homefolio already had entries: rows previously " +
                    "imported from statements are not recognised " +
                    "as the same rows, so check for double-counting",
            )
        }

        val report = ChavanniCopyReport(
            schemaVersion = source.schemaVersion,
            fromEncryptedBackup = source.fromEncryptedBackup,
            tables = outcomes.build(),
            flags = flags.build(),
            peopleAdded = peopleToInsert.size,
            accountsAdded = accountsToInsert.size,
            instrumentsAdded = instrumentsToInsert.size,
            eventsAdded = eventsAdded,
            eventsDuplicate = eventsDuplicate,
            pricesAdded = pricesToUpsert.size,
        )
        tenantRows += FeedStateEntity(
            key = META_KEY,
            value = ChavanniJson.write(
                mapOf(
                    "schema_version" to source.schemaVersion.toString(),
                    "from_encrypted_backup" to
                        source.fromEncryptedBackup.toString(),
                    "copied_at" to now.toString(),
                    "events_added" to eventsAdded.toString(),
                    "events_duplicate" to eventsDuplicate.toString(),
                    "flags" to report.flags,
                ),
            ),
            updatedAt = now,
        )

        return ChavanniCopyPlan(
            peopleToInsert = peopleToInsert,
            accountsToInsert = accountsToInsert,
            instrumentsToInsert = instrumentsToInsert,
            instrumentsToUpdate = instrumentsToUpdate,
            importsToInsert = importsToInsert,
            eventsToInsert = allEvents,
            pricesToUpsert = pricesToUpsert,
            cashPriceDeletes = cashPriceDeletes,
            disclosuresToInsert = disclosuresToInsert,
            registryToUpsert = registryToUpsert,
            tenantRowsToUpsert = tenantRows,
            report = report,
            ledgerChanged = allEvents.isNotEmpty(),
        )
    }

    // -----------------------------------------------------------------
    // Cash aggregate replay (engine.py cash replay, simplified to the
    // figures Homefolio holds: balance + invested-known).
    // -----------------------------------------------------------------
    private data class CashAggregate(
        val balance: BigDecimal,
        val invested: BigDecimal?,
        val firstDate: LocalDate?,
        val lastDate: LocalDate?,
        val currency: String,
    )

    private fun cashAggregate(rows: List<ChavanniRow>): CashAggregate {
        val ordered = rows.sortedWith(
            compareBy(
                { parseDate(it["trade_date"]) ?: LocalDate.MAX },
                { cashPhase(it["event_type"].orEmpty()) },
                { it.long("id") ?: Long.MAX_VALUE },
            ),
        )
        // Same-day valuations: only the last entered counts.
        val valuationWinner = ordered
            .filter { it["event_type"]?.uppercase() == "VALUATION" }
            .groupBy { it["trade_date"] }
            .mapValues { (_, dayRows) ->
                dayRows.maxByOrNull { it.long("id") ?: Long.MIN_VALUE }
            }
            .values.filterNotNull().map { it.long("id") }.toSet()

        var rowBalance = BigDecimal.ZERO
        var offset = BigDecimal.ZERO
        var invested = BigDecimal.ZERO
        var investedKnown = true
        var hasBase = false
        var currency = "INR"
        for (row in ordered) {
            val type = row["event_type"]?.trim()?.uppercase().orEmpty()
            val amount = chavanniDecimal(row["amount"])?.abs()
                ?: BigDecimal.ZERO
            currency = row["currency"]?.trim()?.uppercase()
                ?.takeIf { it.length == 3 } ?: currency
            when (type) {
                "OPENING_LOT", "CONTRIBUTION" -> {
                    rowBalance += amount
                    invested += amount
                    hasBase = true
                }
                "INTEREST" -> {
                    rowBalance += amount
                    if (!hasBase) investedKnown = false
                }
                "WITHDRAWAL" -> {
                    rowBalance -= amount
                    invested -= amount
                }
                "VALUATION" -> {
                    if (row.long("id") !in valuationWinner) continue
                    val newOffset = amount - rowBalance
                    if (newOffset.signum() != 0) {
                        // Money of unknown origin: Chavanni marks
                        // invested unknown from here.
                        investedKnown = false
                    }
                    offset = newOffset
                }
            }
        }
        val dates = ordered.mapNotNull { parseDate(it["trade_date"]) }
        return CashAggregate(
            balance = rowBalance + offset,
            invested = invested.takeIf {
                investedKnown && hasBase && it.signum() >= 0
            },
            firstDate = dates.minOrNull(),
            lastDate = dates.maxOrNull(),
            currency = currency,
        )
    }

    private fun cashPhase(type: String): Int = when (type.uppercase()) {
        "OPENING_LOT" -> 0
        "CONTRIBUTION", "BUY" -> 1
        "INTEREST" -> 2
        "WITHDRAWAL", "SELL", "REDEMPTION" -> 3
        "VALUATION" -> 4
        else -> 5
    }

    private val CASH_EVENT_TYPES = setOf(
        "OPENING_LOT", "CONTRIBUTION", "INTEREST", "WITHDRAWAL",
        "VALUATION",
    )

    private data class CustomValuation(
        val instrumentId: UUID,
        val asOf: LocalDate,
        val price: BigDecimal,
        val currency: String,
    )

    // -----------------------------------------------------------------
    // Preserved-row transforms + merge
    // -----------------------------------------------------------------
    private fun transformPreservedRow(
        table: String,
        row: ChavanniRow,
        personByPan: Map<String, UUID>,
        flags: FlagCounter,
    ): Map<String, String?>? {
        if (table == "app_settings") {
            val key = row["key"].orEmpty()
            if (SECRET_KEY.containsMatchIn(key)) {
                flags.add(
                    "app_settings keys that look like secrets were " +
                        "not copied",
                )
                return null
            }
        }
        val out = LinkedHashMap<String, String?>()
        for ((column, value) in row) {
            when {
                column == "pan" || column == "owner_pan" -> {
                    val pan = value?.trim()?.uppercase()
                    out["person_id"] = pan?.let { personByPan[it] }
                        ?.toString()
                    out["pan_masked"] = pan?.let { PanMasking.mask(it) }
                }
                column == "external_id" ||
                    column == "account_external_id" -> {
                    out[column + "_masked"] = maskAccountRef(value)
                }
                value == null -> out[column] = null
                // Only identifier / free-text fields get the
                // long-digit mask. Numeric, hash, timestamp,
                // ISIN and other structured values are preserved
                // verbatim exact (FX 83.1234567, FMV, weights,
                // content hashes were being mangled to XXXX…);
                // a PAN-shaped substring is masked everywhere.
                isIdentifierColumn(column) ||
                    isFreeTextColumn(column) ->
                    out[column] = maskFreeText(value)
                else -> out[column] = maskPansInText(value)
            }
        }
        return out
    }

    private data class PreservedMerge(
        val rows: List<Map<String, String?>>,
        val added: Int,
        val duplicates: Int,
        /** Existing keys whose row content changed (incoming wins). */
        val changed: Int,
    )

    private fun mergePreserved(
        existingRows: List<Map<String, String?>>,
        incoming: List<Map<String, String?>>,
        keyColumns: List<String>,
    ): PreservedMerge {
        fun keyOf(row: Map<String, String?>): String =
            if (keyColumns.isEmpty()) {
                ChavanniJson.write(row.toSortedMap())
            } else {
                keyColumns.joinToString("|") { row[it].orEmpty() }
            }
        val byKey = LinkedHashMap<String, Map<String, String?>>()
        for (row in existingRows) byKey[keyOf(row)] = row
        var added = 0
        var duplicates = 0
        var changed = 0
        for (row in incoming) {
            val key = keyOf(row)
            val previous = byKey[key]
            when {
                previous == null -> added++
                previous == row -> duplicates++
                else -> {
                    // Incoming wins — and the tenant row MUST be
                    // rewritten, or the change is silently lost
                    // (the old added>0-only write dropped it).
                    changed++
                    duplicates++
                }
            }
            byKey[key] = row
        }
        return PreservedMerge(
            rows = byKey.entries.sortedBy { it.key }.map { it.value },
            added = added,
            duplicates = duplicates,
            changed = changed,
        )
    }

    private fun decodeIdentity(
        feedState: List<FeedStateEntity>,
    ): Map<String, UUID> {
        val row = feedState.firstOrNull { it.key == IDENTITY_KEY }
            ?: return emptyMap()
        return row.value.lineSequence().mapNotNull { line ->
            val obj = ChavanniJson.parseObject(line)
            val key = obj["k"] as? String ?: return@mapNotNull null
            val id = (obj["v"] as? String)?.let {
                runCatching { UUID.fromString(it) }.getOrNull()
            } ?: return@mapNotNull null
            key to id
        }.toMap()
    }

    private fun decodePreserved(
        feedState: List<FeedStateEntity>,
    ): Map<String, List<Map<String, String?>>> {
        val prefix = TENANT_PREFIX + "table:"
        return feedState.filter { it.key.startsWith(prefix) }
            .associate { entity ->
                val table = entity.key.removePrefix(prefix)
                val rows = entity.value.lineSequence()
                    .filter { it.isNotBlank() }
                    .map { line ->
                        ChavanniJson.parseObject(line)
                            .mapValues { (_, v) -> v?.toString() }
                    }
                    .toList()
                table to rows
            }
    }

    private fun preservedEventRow(
        row: ChavanniRow,
        eventId: UUID,
    ): Map<String, String?> = mapOf(
        "event_id" to eventId.toString(),
        "chavanni_event_id" to row["id"],
        "event_type" to row["event_type"],
        "trade_date" to row["trade_date"],
        "quantity" to row["quantity"],
        "price" to row["price"],
        "amount" to row["amount"],
        "fees" to row["fees"],
        "currency" to row["currency"],
        "detail" to row["detail"]?.let(::maskPansInText),
    )

    // -----------------------------------------------------------------
    // Matching + vocabulary
    // -----------------------------------------------------------------
    private fun uniquePersonMatch(
        people: List<PersonEntity>,
        masked: String?,
        label: String,
    ): UUID? {
        if (masked == null) return null
        val matches = people.filter {
            it.panMasked == masked && it.displayName == label
        }
        return matches.singleOrNull()?.id
    }

    private fun uniqueAccountMatch(
        accounts: List<AccountEntity>,
        personId: UUID,
        type: AccountType,
        institution: String,
        maskedId: String?,
    ): UUID? {
        if (maskedId == null) return null
        val matches = accounts.filter {
            it.personId == personId && it.type == type &&
                it.identifierMasked == maskedId &&
                it.institution.equals(institution, ignoreCase = true)
        }
        return matches.singleOrNull()?.id
    }

    private fun uniqueInstrumentMatch(
        instruments: List<InstrumentEntity>,
        assetClass: AssetClass,
        isin: String?,
        schemeCode: String?,
        symbol: String?,
    ): InstrumentEntity? {
        if (isin != null) {
            instruments.firstOrNull { it.isin == isin }?.let { return it }
        }
        if (schemeCode != null) {
            instruments.filter {
                it.assetClass == assetClass && it.schemeCode == schemeCode
            }.singleOrNull()?.let { return it }
        }
        if (symbol != null) {
            instruments.filter {
                it.assetClass == assetClass &&
                    it.symbol.equals(symbol, ignoreCase = true)
            }.singleOrNull()?.let { return it }
        }
        return null
    }

    private fun accountType(kind: String): AccountType = when (kind) {
        "demat", "broker" -> AccountType.DEMAT
        "mf_folio" -> AccountType.MF_FOLIO
        "bank" -> AccountType.BANK
        "epf" -> AccountType.EPF
        "ppf" -> AccountType.PPF
        "nps" -> AccountType.NPS
        "fixed_deposit" -> AccountType.FIXED_DEPOSIT
        else -> AccountType.OTHER
    }

    private fun accountLabel(kind: String, institution: String): String {
        val kindLabel = when (kind) {
            "demat" -> "Demat"
            "broker" -> "Broker"
            "mf_folio" -> "MF folio"
            "bank" -> "Bank"
            "epf" -> "EPF"
            "ppf" -> "PPF"
            "nps" -> "NPS"
            "fixed_deposit" -> "Fixed deposit"
            else -> "Account"
        }
        return if (institution.isEmpty()) {
            kindLabel
        } else {
            "$institution $kindLabel"
        }
    }

    private fun assetClass(kind: String): AssetClass = when (kind) {
        "mutual_fund" -> AssetClass.MUTUAL_FUND
        "equity", "etf" -> AssetClass.EQUITY
        "sgb" -> AssetClass.SGB
        "epf" -> AssetClass.EPF
        "ppf" -> AssetClass.PPF
        "nps" -> AssetClass.NPS
        "fixed_deposit" -> AssetClass.FIXED_DEPOSIT
        else -> AssetClass.OTHER
    }

    private fun homefolioSourceKind(chavanni: String?): String =
        when (chavanni?.trim()?.lowercase()) {
            "cas_cams" -> "CAMS_CAS"
            "cas_kfintech" -> "KFINTECH_CAS"
            "cas_mfcentral" -> "MFCENTRAL_CAS"
            "cas_nsdl" -> "NSDL_CAS"
            "cas_cdsl", "cdsl_dpc9", "cdsl_csv" -> "CDSL_CAS"
            "zerodha_tradebook" -> "ZERODHA_TRADEBOOK"
            "chavanni_csv" -> "CHAVANNI_CSV"
            "statement_v1" -> "STATEMENT_V1"
            else -> "CHAVANNI_" + (chavanni?.trim()?.uppercase()
                ?.replace(Regex("[^A-Z0-9_]"), "_")
                ?.ifEmpty { "UNKNOWN" } ?: "UNKNOWN")
        }

    private fun eventSource(chavanni: String?): EventSource =
        when (chavanni?.trim()?.lowercase()) {
            "cas_cams", "cas_kfintech", "cas_mfcentral",
            "cas_nsdl", "cas_cdsl" -> EventSource.CAS_IMPORT
            "manual", "reversal", "opening_balance" -> EventSource.SYSTEM
            else -> EventSource.BROKER_IMPORT
        }

    private fun priceSource(chavanni: String?): String {
        val source = chavanni?.trim()?.uppercase().orEmpty()
        return when {
            source.isEmpty() -> "CHAVANNI_COPY"
            source.contains("AMFI") -> "AMFI_NAV"
            source.contains("BHAVCOPY") || source.contains("NSE") ->
                "NSE_BHAVCOPY"
            source.contains("YAHOO") -> "YAHOO_CHART"
            source.contains("MFAPI") -> "MFAPI_HISTORY"
            else -> "CHAVANNI_" +
                source.replace(Regex("[^A-Z0-9_]"), "_")
        }
    }

    private fun validCurrency(
        raw: String?,
        flags: FlagCounter,
    ): String {
        val currency = raw?.trim()?.uppercase().orEmpty()
        if (currency.length == 3 && currency.all { it.isLetter() }) {
            return currency
        }
        if (currency.isNotEmpty()) {
            flags.add(
                "rows with an unreadable currency were copied as INR",
            )
        }
        return "INR"
    }

    private fun integerRatio(
        numerator: BigDecimal?,
        denominator: BigDecimal?,
    ): Pair<Int, Int>? {
        if (numerator == null || denominator == null) return null
        if (numerator.signum() <= 0 || denominator.signum() <= 0) {
            return null
        }
        // Scale both to integers exactly (1.5:1 -> 3:2).
        val scale = maxOf(numerator.scale(), denominator.scale(), 0)
        if (scale > 6) return null
        val num = numerator.movePointRight(scale)
        val den = denominator.movePointRight(scale)
        val numInt = runCatching { num.intValueExact() }.getOrNull()
            ?: return null
        val denInt = runCatching { den.intValueExact() }.getOrNull()
            ?: return null
        val gcd = gcd(numInt, denInt)
        return (numInt / gcd) to (denInt / gcd)
    }

    private fun gcd(a: Int, b: Int): Int =
        if (b == 0) a else gcd(b, a % b)

    private fun decimalEquals(a: BigDecimal?, b: BigDecimal?): Boolean =
        if (a == null || b == null) a == b else a.compareTo(b) == 0

    /** Columns that can carry a folio/account/client identifier. */
    private fun isIdentifierColumn(column: String): Boolean {
        val c = column.lowercase()
        return c in setOf(
            "folio", "folio_number", "folio_no", "account_number",
            "account_no", "client_id", "client_code", "demat_id",
            "dp_id", "uan", "mobile", "phone", "email",
            "holder_id", "customer_id",
        ) || "folio" in c || c.endsWith("_account_number")
    }

    /** Prose columns where a long digit run is an identifier. */
    private fun isFreeTextColumn(column: String): Boolean =
        column.lowercase() in setOf(
            "title", "body", "description", "narration", "note",
            "notes", "label", "filename", "file_name", "message",
            "reason", "exit_load", "warnings", "summary",
        )

    private fun maskFreeText(text: String): String =
        LONG_DIGITS.replace(maskPansInText(text)) { match ->
            "X".repeat(match.value.length - 4) + match.value.takeLast(4)
        }

    private val ISIN_SHAPE = Regex("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")

    internal fun parseDate(raw: String?): LocalDate? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { LocalDate.parse(text.take(10)) }.getOrNull()
    }

    internal fun parseInstant(raw: String?): Instant? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching {
                OffsetDateTime.parse(text).toInstant()
            }.getOrNull()
            ?: runCatching {
                LocalDate.parse(text.take(10))
                    .atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
            }.getOrNull()
    }

    private fun ChavanniRow.long(column: String): Long? =
        this[column]?.trim()?.toLongOrNull()

    /** Aggregates identical flags with counts; no source values. */
    private class FlagCounter {
        private val counts = LinkedHashMap<String, Int>()
        private val critical = LinkedHashMap<String, Int>()

        fun add(flag: String) {
            counts[flag] = (counts[flag] ?: 0) + 1
        }

        /** Critical flags build first, whatever order they arose. */
        fun addCritical(flag: String) {
            critical[flag] = (critical[flag] ?: 0) + 1
        }

        fun build(): List<String> =
            (critical.entries + counts.entries).map { (flag, count) ->
                if (count > 1) "$flag ($count)" else flag
            }
    }

    private class OutcomeTracker(
        private val source: ChavanniSourceSnapshot,
    ) {
        private data class Mutable(
            var added: Int = 0,
            var duplicates: Int = 0,
            var flagged: Int = 0,
        )

        private val byTable = mutableMapOf<String, Mutable>()
        private fun of(table: String): Mutable =
            byTable.getOrPut(table) { Mutable() }

        fun added(table: String) {
            of(table).added++
        }

        fun duplicate(table: String) {
            of(table).duplicates++
        }

        fun flag(table: String) {
            of(table).flagged++
        }

        fun build(): List<ChavanniTableOutcome> =
            ChavanniTableRegistry.specs.map { spec ->
                val counts = byTable[spec.table]
                ChavanniTableOutcome(
                    table = spec.table,
                    disposition = spec.disposition,
                    reason = spec.reason,
                    sourceRows = if (
                        spec.disposition ==
                        ChavanniTableDisposition.SKIPPED
                    ) {
                        0
                    } else {
                        source.rowsOf(spec.table).size
                    },
                    added = counts?.added ?: 0,
                    duplicates = counts?.duplicates ?: 0,
                    flagged = counts?.flagged ?: 0,
                )
            }
    }
}
