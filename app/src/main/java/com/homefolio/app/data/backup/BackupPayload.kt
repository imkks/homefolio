package com.homefolio.app.data.backup

import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.database.AccountEntity
import com.homefolio.database.ImportCancelledLegEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.ImportStatus
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.IsinRegistryEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.MfPortfolioHoldingEntity
import com.homefolio.database.PersonEntity
import com.homefolio.database.PriceEntity
import com.homefolio.database.toDomain
import com.homefolio.feeds.MiniJson
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.EventSource
import com.homefolio.model.QualityReason
import com.homefolio.model.QualityState
import com.homefolio.tax.AssetClass as TaxAssetClass
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The plaintext inside an encrypted backup: one JSON document holding
 * the whole ledger — people, accounts, instruments, events, price
 * observations, import provenance, user tax overrides, and display/lock
 * settings.
 *
 * Deliberately NOT in here, ever:
 * - saved CAS/statement passwords or any other secret (they stay in
 *   Keystore on the device that saved them; a restored phone asks
 *   again at the next import),
 * - the database encryption key or app-lock credential,
 * - feed consent and per-source toggles (a new phone asks for network
 *   consent afresh — restoring must not silently grant it),
 * - the "what left this phone" request log (evidence about the old
 *   device, not ledger data),
 * - statement files (Homefolio never keeps them).
 *
 * PANs appear only as the masked display strings the database itself
 * stores (`ABC****F`); entity constructors reject raw-PAN-shaped
 * values, and [BackupPayloadCodec.decode] revalidates every row
 * through them, so a crafted backup cannot smuggle a raw PAN in.
 *
 * Rows are the Room entities themselves rather than parallel DTOs:
 * backup fidelity is then exact by construction (archived rows,
 * quality flags, dedup keys, occurrence indices all survive), and a
 * schema change that forgets the backup fails to compile here instead
 * of silently dropping a column.
 */
data class BackupPayload(
    val exportedAt: Instant,
    val people: List<PersonEntity>,
    val accounts: List<AccountEntity>,
    val instruments: List<InstrumentEntity>,
    val events: List<LedgerEventEntity>,
    val prices: List<PriceEntity>,
    val imports: List<ImportEntity>,
    val importItems: List<ImportItemEntity>,
    /**
     * Cancelled legs remembered by import batches: restoring
     * without them would let a reversed SIP resurrect on the
     * next statement import. Absent in older backups.
     */
    val cancelledLegs: List<ImportCancelledLegEntity> = emptyList(),
    /**
     * Bulk reference data (DB v7): held schemes' MF disclosures +
     * the ISIN registry. Included (versioned optional arrays;
     * absent in older backups) so a restore never silently loses
     * look-through/recognition data — disclosures copied from
     * Chavanni cannot be re-synced from the archive at all.
     * Public reference data only, no amounts.
     */
    val disclosures: List<MfPortfolioHoldingEntity> = emptyList(),
    val registry: List<IsinRegistryEntity> = emptyList(),
    val settings: BackupSettings,
    val taxOverrides: List<TaxOverride> = emptyList(),
) {
    val counts: BackupCounts
        get() = BackupCounts(
            people = people.size,
            accounts = accounts.size,
            instruments = instruments.size,
            events = events.size,
            prices = prices.size,
            imports = imports.size,
            cancelledLegs = cancelledLegs.size,
            disclosures = disclosures.size,
            registry = registry.size,
        )
}

/** Display/lock settings carried by a backup. No secrets, no consent. */
data class BackupSettings(
    val appLockMethod: String = "BIOMETRIC_OR_DEVICE_CREDENTIAL",
    val autoLockSeconds: Long = 60,
    val hideInRecents: Boolean = true,
    val maskAmountsWhileLocked: Boolean = true,
    val amountsHidden: Boolean = false,
    val hideAmountsOnOpen: Boolean = false,
    /** "family" or a person UUID from [BackupPayload.people]. */
    val scopeId: String = "family",
)

data class BackupCounts(
    val people: Int,
    val accounts: Int,
    val instruments: Int,
    val events: Int,
    val prices: Int,
    val imports: Int,
    /** Remembered cancelled legs; restoring without them
     *  resurrects reversed rows, so they count and verify
     *  like every other row. */
    val cancelledLegs: Int = 0,
    /** Bulk disclosure rows + ISIN registry rows (v7 reference data). */
    val disclosures: Int = 0,
    val registry: Int = 0,
) {
    /** One plain line for preview/status copy. Counts only, no names. */
    fun describe(): String =
        "$people ${if (people == 1) "person" else "people"}, " +
            "$accounts ${if (accounts == 1) "account" else "accounts"}, " +
            "$instruments ${if (instruments == 1) "holding" else "holdings"}, " +
            "$events ${if (events == 1) "ledger entry" else "ledger entries"}, " +
            "$prices ${if (prices == 1) "price" else "prices"}, " +
            "$cancelledLegs cancelled " +
            (if (cancelledLegs == 1) "leg" else "legs") +
            (if (disclosures > 0 || registry > 0) {
                ", $disclosures disclosure " +
                    (if (disclosures == 1) "row" else "rows") +
                    ", $registry registry " +
                    (if (registry == 1) "row" else "rows")
            } else {
                ""
            })
}

/**
 * JSON encode/decode for [BackupPayload]. Hand-rolled writer plus the
 * existing [MiniJson] parser (core:feeds) — no serialization runtime,
 * matching the app's dependency-light stance. Decimals, dates and
 * instants are JSON strings so BigDecimal scale and IST business dates
 * survive exactly; unknown cost/date stays absent, never 0/epoch.
 *
 * Decoding treats the payload as hostile even though it arrived
 * encrypted: size caps, strict field types, entity-constructor
 * revalidation, domain revalidation of every event, and full
 * referential-integrity checks run before anything touches the
 * database. Error messages never echo payload values.
 */
object BackupPayloadCodec {

    const val SCHEMA_VERSION = 1

    private const val MAX_PEOPLE = 1_000
    private const val MAX_ACCOUNTS = 10_000
    private const val MAX_INSTRUMENTS = 100_000
    private const val MAX_EVENTS = 500_000
    private const val MAX_PRICES = 500_000
    private const val MAX_IMPORTS = 100_000
    private const val MAX_IMPORT_ITEMS = 500_000
    private const val MAX_DISCLOSURES = 200_000
    private const val MAX_REGISTRY = 200_000
    private const val MAX_STRING = 100_000

    fun encode(payload: BackupPayload): ByteArray {
        val out = StringBuilder(64 * 1024)
        out.append('{')
        out.field("schemaVersion", SCHEMA_VERSION.toString(), raw = true)
        out.field("exportedAt", payload.exportedAt.toString())
        out.arrayField("people", payload.people) { person(it) }
        out.arrayField("accounts", payload.accounts) { account(it) }
        out.arrayField("instruments", payload.instruments) { instrument(it) }
        out.arrayField("events", payload.events) { event(it) }
        out.arrayField("prices", payload.prices) { price(it) }
        out.arrayField("imports", payload.imports) { importBatch(it) }
        out.arrayField("importItems", payload.importItems) { importItem(it) }
        if (payload.cancelledLegs.isNotEmpty()) {
            out.arrayField("cancelledLegs", payload.cancelledLegs) {
                cancelledLeg(it)
            }
        }
        if (payload.disclosures.isNotEmpty()) {
            out.arrayField("disclosures", payload.disclosures) {
                disclosure(it)
            }
        }
        if (payload.registry.isNotEmpty()) {
            out.arrayField("registry", payload.registry) { registryRow(it) }
        }
        if (payload.taxOverrides.isNotEmpty()) {
            out.arrayField("taxOverrides", payload.taxOverrides) { taxOverride(it) }
        }
        out.append(",\"settings\":").append(settings(payload.settings))
        out.append('}')
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * The form [decode] returns for [payload]: decode normalises
     * symbolExchange (trim/uppercase) and strips benchmark
     * identifiers, so export read-back verification must compare
     * against this, not the raw snapshot — a stored lowercase
     * exchange otherwise fails every export.
     */
    fun canonical(payload: BackupPayload): BackupPayload =
        payload.copy(
            instruments = canonicalInstruments(payload.instruments),
            registry = payload.registry.map {
                it.copy(isin = it.isin.trim().uppercase())
            },
        )

    /** Benchmark identifiers stripped; exchange canonicalised. */
    fun canonicalInstruments(
        instruments: List<InstrumentEntity>,
    ): List<InstrumentEntity> = instruments.map { instrument ->
        if (instrument.id == NiftyBenchmark.INSTRUMENT_ID) {
            instrument.copy(
                isin = null,
                schemeCode = null,
                symbol = null,
                symbolExchange = null,
            )
        } else {
            instrument.copy(
                symbolExchange =
                    canonicalExchange(instrument.symbolExchange),
            )
        }
    }

    private fun canonicalExchange(raw: String?): String? =
        raw?.trim()?.uppercase()?.ifEmpty { null }

    /** Plaintext cap: the encrypted file is already capped at 64MB;
     *  anything larger here did not come from BackupFormat. */
    private const val MAX_PLAINTEXT_BYTES = 64 * 1024 * 1024

    /** Total rows across every array: per-array caps alone allowed
     *  ~1.7M rows, whose decoded object graph can OOM a phone. */
    private const val MAX_TOTAL_ROWS = 600_000

    fun decode(bytes: ByteArray): BackupPayload {
        if (bytes.size > MAX_PLAINTEXT_BYTES) {
            invalid("This backup is larger than Homefolio can safely restore.")
        }
        val root = try {
            MiniJson.parse(
                bytes.toString(Charsets.UTF_8),
                rejectDuplicateKeys = true,
            ) as? Map<*, *>
                ?: invalid("This backup's contents are not readable.")
        } catch (e: BackupException) {
            throw e
        } catch (e: OutOfMemoryError) {
            // A hostile/huge payload must fail with a showable message,
            // not kill the process mid-restore.
            invalid("This backup is larger than Homefolio can safely restore.")
        } catch (e: Exception) {
            invalid("This backup's contents are not readable.")
        }
        @Suppress("UNCHECKED_CAST")
        val map = root as Map<String, Any?>
        val schema = map.optInt("schemaVersion")
            ?: invalid("This backup's contents are not readable.")
        if (schema != SCHEMA_VERSION) {
            invalid(
                "This backup was made by a newer version of Homefolio. " +
                    "Update Homefolio and try again.",
            )
        }
        // Bound the decoded object graph before constructing entities:
        // per-array caps alone allowed ~1.7M rows.
        val declaredRows = listOf(
            "people", "accounts", "instruments", "events", "prices",
            "imports", "importItems", "cancelledLegs", "taxOverrides",
            "disclosures", "registry",
        ).sumOf { key -> (map[key] as? List<*>)?.size ?: 0 }
        if (declaredRows > MAX_TOTAL_ROWS) {
            invalid("This backup is larger than Homefolio can safely restore.")
        }
        val payload = try {
            val overridesRaw = map["taxOverrides"]
            val taxOverrides = if (overridesRaw == null) {
                emptyList()
            } else {
                val list = overridesRaw as? List<*>
                    ?: invalid("This backup's contents are not readable.")
                if (list.size > MAX_INSTRUMENTS) {
                    invalid("This backup is larger than Homefolio can safely restore.")
                }
                list.map { decodeTaxOverride(it.obj()) }
            }
            BackupPayload(
                exportedAt = map.reqInstant("exportedAt"),
                people = map.reqArray("people", MAX_PEOPLE).map { decodePerson(it.obj()) },
                accounts = map.reqArray("accounts", MAX_ACCOUNTS).map { decodeAccount(it.obj()) },
                instruments = map.reqArray("instruments", MAX_INSTRUMENTS)
                    .map { decodeInstrument(it.obj()) },
                events = map.reqArray("events", MAX_EVENTS).map { decodeEvent(it.obj()) },
                prices = map.reqArray("prices", MAX_PRICES).map { decodePrice(it.obj()) },
                imports = map.reqArray("imports", MAX_IMPORTS).map { decodeImport(it.obj()) },
                importItems = map.reqArray("importItems", MAX_IMPORT_ITEMS)
                    .map { decodeImportItem(it.obj()) },
                // Present-but-wrong-type must refuse, never decode
                // as empty/defaults: silently dropping cancelled
                // legs resurrects reversed rows on the next import,
                // and silently defaulting settings weakens the lock
                // the backup carried. Absent (older backup) is the
                // only legitimate empty/default case.
                cancelledLegs = when (val raw = map["cancelledLegs"]) {
                    null -> emptyList()
                    is List<*> -> {
                        if (raw.size > MAX_IMPORT_ITEMS) {
                            invalid(
                                "This backup is larger than Homefolio " +
                                    "can safely restore.",
                            )
                        }
                        raw.map { decodeCancelledLeg(it.obj()) }
                    }
                    else -> invalid(
                        "This backup's contents are not readable.",
                    )
                },
                disclosures = decodeOptionalArray(
                    map, "disclosures", MAX_DISCLOSURES,
                ) { decodeDisclosure(it.obj()) },
                registry = decodeOptionalArray(
                    map, "registry", MAX_REGISTRY,
                ) { decodeRegistry(it.obj()) },
                settings = when (val raw = map["settings"]) {
                    null -> BackupSettings()
                    is Map<*, *> -> {
                        @Suppress("UNCHECKED_CAST")
                        decodeSettings(raw as Map<String, Any?>)
                    }
                    else -> invalid(
                        "This backup's contents are not readable.",
                    )
                },
                taxOverrides = taxOverrides,
            )
        } catch (e: BackupException) {
            throw e
        } catch (e: OutOfMemoryError) {
            invalid("This backup is larger than Homefolio can safely restore.")
        } catch (e: Exception) {
            // Entity/domain constructors reject corrupt rows here. The
            // message stays generic: payload values are never echoed.
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
        validate(payload)
        return payload
    }

    /**
     * Referential integrity + uniqueness, checked on the decoded
     * payload alone so both replace and merge can trust it. Also used
     * by tests to prove an export snapshot is self-consistent.
     */
    fun validate(payload: BackupPayload) {
        fun <T> uniqueIds(rows: List<T>, id: (T) -> UUID, what: String) {
            if (rows.map(id).toSet().size != rows.size) {
                invalid("This backup contains duplicate $what, so it cannot be restored safely.")
            }
        }
        uniqueIds(payload.people, { it.id }, "people")
        uniqueIds(payload.accounts, { it.id }, "accounts")
        uniqueIds(payload.instruments, { it.id }, "holdings")
        uniqueIds(payload.events, { it.id }, "ledger entries")
        uniqueIds(payload.imports, { it.id }, "imports")
        uniqueIds(payload.importItems, { it.id }, "import rows")
        uniqueIds(payload.cancelledLegs, { it.id }, "cancelled legs")
        uniqueIds(payload.disclosures, { it.id }, "disclosure rows")
        val registryIsins = payload.registry.map {
            it.isin.trim().uppercase()
        }
        if (registryIsins.toSet().size != registryIsins.size) {
            invalid("This backup contains duplicate registry rows, so it cannot be restored safely.")
        }

        val overrideKeys = payload.taxOverrides.map { it.key }
        if (overrideKeys.any { it.isBlank() } || overrideKeys.toSet().size != overrideKeys.size) {
            invalid("This backup contains invalid tax details, so it cannot be restored safely.")
        }
        if (payload.taxOverrides.any {
                it.fmv31Jan2018PerUnit != null && it.fmv31Jan2018PerUnit.signum() <= 0
            }
        ) {
            invalid("This backup contains invalid tax details, so it cannot be restored safely.")
        }

        val isins = payload.instruments
            .filter { it.id != NiftyBenchmark.INSTRUMENT_ID }
            .mapNotNull { it.isin?.trim()?.uppercase()?.ifEmpty { null } }
        if (isins.toSet().size != isins.size) {
            invalid("This backup contains duplicate holdings, so it cannot be restored safely.")
        }
        val dedupIdentities = payload.events.mapNotNull { event ->
            event.dedupKey?.let { it to event.occurrenceIndex }
        }
        if (dedupIdentities.toSet().size != dedupIdentities.size) {
            invalid("This backup contains duplicate ledger entries, so it cannot be restored safely.")
        }
        val reversedTargets = payload.events.mapNotNull { it.reversalOf }
        if (reversedTargets.toSet().size != reversedTargets.size) {
            invalid("This backup reverses the same entry twice, so it cannot be restored safely.")
        }
        val itemRows = payload.importItems.mapNotNull { item ->
            item.sourceRow?.let { item.importId to it }
        }
        if (itemRows.toSet().size != itemRows.size) {
            invalid("This backup contains duplicate import rows, so it cannot be restored safely.")
        }
        val priceKeys = payload.prices.map { Triple(it.instrumentId, it.source, it.asOf) }
        if (priceKeys.toSet().size != priceKeys.size) {
            invalid("This backup contains duplicate prices, so it cannot be restored safely.")
        }

        val peopleIds = payload.people.map { it.id }.toSet()
        val accountIds = payload.accounts.map { it.id }.toSet()
        val instrumentIds = payload.instruments.map { it.id }.toSet()
        val eventIds = payload.events.map { it.id }.toSet()
        val importIds = payload.imports.map { it.id }.toSet()
        val eventsById = payload.events.associateBy { it.id }

        fun requireRef(condition: Boolean) {
            if (!condition) {
                invalid("This backup is missing rows it refers to, so it cannot be restored safely.")
            }
        }

        fun refOrNull(id: UUID?, ids: Set<UUID>): Boolean =
            id == null || id in ids
        // Domain revalidation for reference rows too (ISIN shape,
        // masked identifiers, non-blank names).
        try {
            payload.people.forEach { it.toDomain() }
            payload.accounts.forEach { it.toDomain() }
            payload.instruments.forEach { it.toDomain() }
        } catch (e: Exception) {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
        payload.accounts.forEach { requireRef(it.personId in peopleIds) }
        payload.imports.forEach { requireRef(refOrNull(it.personId, peopleIds)) }
        payload.prices.forEach { requireRef(it.instrumentId in instrumentIds) }
        payload.events.forEach { event ->
            requireRef(event.accountId in accountIds)
            requireRef(event.instrumentId in instrumentIds)
            requireRef(refOrNull(event.personId, peopleIds))
            requireRef(refOrNull(event.importId, importIds))
            requireRef(refOrNull(event.fromAccountId, accountIds))
            requireRef(refOrNull(event.toAccountId, accountIds))
            event.reversalOf?.let { target ->
                requireRef(target in eventIds)
                requireRef(eventsById[target]?.type != LedgerEventType.REVERSAL)
            }
            // Domain revalidation: per-type shape, positive quantities,
            // ratio rules. A corrupt row fails here, not after restore.
            try {
                event.toDomain()
            } catch (e: Exception) {
                invalid("This backup contains a ledger entry Homefolio cannot safely restore.")
            }
        }
        payload.importItems.forEach { item ->
            requireRef(item.importId in importIds)
            requireRef(refOrNull(item.eventId, eventIds))
        }
        payload.cancelledLegs.forEach { leg ->
            requireRef(leg.importId in importIds)
        }
        payload.disclosures.forEach { row ->
            requireRef(row.schemeId in instrumentIds)
        }
        val scopeId = payload.settings.scopeId
        if (scopeId != "family") {
            val scopePerson = runCatching { UUID.fromString(scopeId) }.getOrNull()
            if (scopePerson == null || scopePerson !in peopleIds) {
                invalid("This backup's settings do not match its people, so it cannot be restored safely.")
            }
        }
    }

    // ------------------------------------------------------------- encode

    private fun StringBuilder.field(name: String, value: String?, raw: Boolean = false) {
        if (value == null) return
        if (length > 1 && last() != '{' && last() != '[') append(',')
        append('"').append(name).append("\":")
        if (raw) append(value) else appendJsonString(value)
    }

    private fun <T> StringBuilder.arrayField(
        name: String,
        rows: List<T>,
        encodeRow: (T) -> String,
    ) {
        append(",\"").append(name).append("\":[")
        rows.forEachIndexed { index, row ->
            if (index > 0) append(',')
            append(encodeRow(row))
        }
        append(']')
    }

    private fun obj(build: StringBuilder.() -> Unit): String =
        StringBuilder().append('{').apply(build).append('}').toString()

    private fun person(p: PersonEntity): String = obj {
        field("id", p.id.toString())
        field("displayName", p.displayName)
        field("panMasked", p.panMasked)
        field("relationship", p.relationship)
        field("createdAt", p.createdAt.toString())
        field("updatedAt", p.updatedAt.toString())
        field("archivedAt", p.archivedAt?.toString())
    }

    private fun account(a: AccountEntity): String = obj {
        field("id", a.id.toString())
        field("personId", a.personId.toString())
        field("type", a.type.name)
        field("label", a.label)
        field("institution", a.institution)
        field("identifierMasked", a.identifierMasked)
        field("createdAt", a.createdAt.toString())
        field("updatedAt", a.updatedAt.toString())
        field("archivedAt", a.archivedAt?.toString())
    }

    private fun instrument(i: InstrumentEntity): String = obj {
        field("id", i.id.toString())
        field("assetClass", i.assetClass.name)
        field("name", i.name)
        field("isin", i.isin)
        field("schemeCode", i.schemeCode)
        field("symbol", i.symbol)
        // symbol_exchange (DB v4): which exchange proved the
        // symbol (NSE/BSE). Omitted when unknown, so backups
        // written before it decode with symbolExchange = null.
        field("symbolExchange", canonicalExchange(i.symbolExchange))
        field("amfiCategory", i.amfiCategory)
        // sector/market_cap (DB v7 bulk metadata): omitted when
        // unknown, so older backups decode them as null.
        field("sector", i.sector)
        field("marketCap", i.marketCap)
        field("currency", i.currency)
        field("createdAt", i.createdAt.toString())
        field("updatedAt", i.updatedAt.toString())
    }

    private fun event(e: LedgerEventEntity): String = obj {
        field("id", e.id.toString())
        field("type", e.type.name)
        field("accountId", e.accountId.toString())
        field("instrumentId", e.instrumentId.toString())
        field("personId", e.personId?.toString())
        field("businessDate", e.businessDate?.toString())
        field("recordedAt", e.recordedAt.toString())
        field("dedupKey", e.dedupKey)
        field("occurrenceIndex", e.occurrenceIndex.toString(), raw = true)
        field("source", e.source.name)
        field("qualityState", e.qualityState.name)
        if (e.qualityReasons.isNotEmpty()) {
            append(",\"qualityReasons\":[")
            e.qualityReasons.sortedBy { it.name }.forEachIndexed { index, reason ->
                if (index > 0) append(',')
                appendJsonString(reason.name)
            }
            append(']')
        }
        field("importId", e.importId?.toString())
        field("reversalOf", e.reversalOf?.toString())
        field("reversalReason", e.reversalReason)
        field("quantity", e.quantity?.toPlainString())
        field("pricePerUnit", e.pricePerUnit?.toPlainString())
        field("totalCost", e.totalCost?.toPlainString())
        field("totalProceeds", e.totalProceeds?.toPlainString())
        field("fees", e.fees?.toPlainString())
        field("amount", e.amount?.toPlainString())
        field("quantityHeld", e.quantityHeld?.toPlainString())
        field("costPerUnit", e.costPerUnit?.toPlainString())
        field("acquiredDate", e.acquiredDate?.toString())
        field("ratioNumerator", e.ratioNumerator?.toString(), raw = true)
        field("ratioDenominator", e.ratioDenominator?.toString(), raw = true)
        field("fromAccountId", e.fromAccountId?.toString())
        field("toAccountId", e.toAccountId?.toString())
        field("description", e.description)
        field("currency", e.currency)
    }

    private fun price(p: PriceEntity): String = obj {
        field("instrumentId", p.instrumentId.toString())
        field("source", p.source)
        field("asOf", p.asOf.toString())
        field("price", p.price.toPlainString())
        // prev_close (DB v3): omitted when unknown, so backups
        // written before it decode with prevClose = null.
        field("prevClose", p.prevClose?.toPlainString())
        field("fetchedAt", p.fetchedAt.toString())
        field("feedInstrumentKey", p.feedInstrumentKey)
        field("currency", p.currency)
    }

    private fun importBatch(i: ImportEntity): String = obj {
        field("id", i.id.toString())
        field("sourceKind", i.sourceKind)
        field("fileNameSanitised", i.fileNameSanitised)
        field("fileHash", i.fileHash)
        field("parserVersion", i.parserVersion)
        field("panMasked", i.panMasked)
        field("personId", i.personId?.toString())
        field("periodStart", i.periodStart?.toString())
        field("periodEnd", i.periodEnd?.toString())
        field("status", i.status.name)
        field("committedAt", i.committedAt.toString())
        field("undoneAt", i.undoneAt?.toString())
        field("totalRows", i.totalRows.toString(), raw = true)
        field("newCount", i.newCount.toString(), raw = true)
        field("duplicateCount", i.duplicateCount.toString(), raw = true)
        field("conflictCount", i.conflictCount.toString(), raw = true)
        field("skippedRows", i.skippedRows.toString(), raw = true)
        field("warnings", i.warnings)
    }

    private fun importItem(i: ImportItemEntity): String = obj {
        field("id", i.id.toString())
        field("importId", i.importId.toString())
        field("eventId", i.eventId?.toString())
        field("classification", i.classification)
        field("sourceRow", i.sourceRow?.toString(), raw = true)
        field("externalId", i.externalId)
        field("dedupKey", i.dedupKey)
        field("occurrenceIndex", i.occurrenceIndex?.toString(), raw = true)
    }

    private fun cancelledLeg(l: ImportCancelledLegEntity): String = obj {
        field("id", l.id.toString())
        field("importId", l.importId.toString())
        field("accountKey", l.accountKey)
        field("instrumentKey", l.instrumentKey)
        field("eventType", l.eventType)
        field("tradeDate", l.tradeDate?.toString())
        field("quantity", l.quantity.toPlainString())
        field("amount", l.amount.toPlainString())
        field("folioMasked", l.folioMasked)
        field("panMasked", l.panMasked)
        field("mfIdentityHash", l.mfIdentityHash)
        field("holderIdentityHash", l.holderIdentityHash)
    }

    private fun disclosure(d: MfPortfolioHoldingEntity): String = obj {
        field("id", d.id.toString())
        field("schemeId", d.schemeId.toString())
        field("month", d.month)
        field("holdingIsin", d.holdingIsin)
        field("holdingName", d.holdingName)
        field("weight", d.weight.toPlainString())
        field("assetType", d.assetType)
        field("sector", d.sector)
        field("marketCap", d.marketCap)
        field("isHedged", d.isHedged.toString(), raw = true)
        field("source", d.source)
        field("fetchedAt", d.fetchedAt.toString())
    }

    private fun registryRow(r: IsinRegistryEntity): String = obj {
        field("isin", r.isin)
        field("kind", r.kind)
        field("name", r.name)
        field("amfiCode", r.amfiCode)
        field("symbol", r.symbol)
        field("exchange", r.exchange)
        field("sector", r.sector)
        field("marketCap", r.marketCap)
        field("scripCode", r.scripCode)
        field("series", r.series)
        field("source", r.source)
        field("firstSeen", r.firstSeen?.toString())
        field("lastSeen", r.lastSeen?.toString())
        field("updatedAt", r.updatedAt.toString())
    }

    private fun taxOverride(o: TaxOverride): String = obj {
        field("key", o.key)
        field("taxAssetClass", o.taxAssetClass?.name)
        field("fmv31Jan2018PerUnit", o.fmv31Jan2018PerUnit?.toPlainString())
        field("sttPaidOnAcquisition", o.sttPaidOnAcquisition?.toString(), raw = true)
        field("sttPaidOnTransfer", o.sttPaidOnTransfer?.toString(), raw = true)
        field("sgbHeldFromOriginalIssue", o.sgbHeldFromOriginalIssue?.toString(), raw = true)
        field("sgbRedeemedAtMaturity", o.sgbRedeemedAtMaturity?.toString(), raw = true)
    }

    private fun settings(s: BackupSettings): String = obj {
        field("appLockMethod", s.appLockMethod)
        field("autoLockSeconds", s.autoLockSeconds.toString(), raw = true)
        field("hideInRecents", s.hideInRecents.toString(), raw = true)
        field("maskAmountsWhileLocked", s.maskAmountsWhileLocked.toString(), raw = true)
        field("amountsHidden", s.amountsHidden.toString(), raw = true)
        field("hideAmountsOnOpen", s.hideAmountsOnOpen.toString(), raw = true)
        field("scopeId", s.scopeId)
    }

    private fun StringBuilder.appendJsonString(value: String) {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c < ' ') {
                    append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    append(c)
                }
            }
        }
        append('"')
    }

    // ------------------------------------------------------------- decode

    private fun decodePerson(m: Map<String, Any?>) = PersonEntity(
        id = m.reqUuid("id"),
        displayName = m.reqString("displayName"),
        panMasked = m.optString("panMasked"),
        relationship = m.optString("relationship"),
        createdAt = m.reqInstant("createdAt"),
        updatedAt = m.reqInstant("updatedAt"),
        archivedAt = m.optInstant("archivedAt"),
    )

    private fun decodeAccount(m: Map<String, Any?>) = AccountEntity(
        id = m.reqUuid("id"),
        personId = m.reqUuid("personId"),
        type = m.reqEnum<AccountType>("type"),
        label = m.reqString("label"),
        institution = m.optString("institution"),
        identifierMasked = m.optString("identifierMasked"),
        createdAt = m.reqInstant("createdAt"),
        updatedAt = m.reqInstant("updatedAt"),
        archivedAt = m.optInstant("archivedAt"),
    )

    private fun decodeInstrument(m: Map<String, Any?>): InstrumentEntity {
        val id = m.reqUuid("id")
        // The benchmark placeholder is not a holding: older
        // backups carry the real proxy fund's ISIN/scheme on it,
        // which then collides (unique ISIN) with a genuine
        // holding of that fund and merges into it. Heal on
        // decode: identifiers are stripped, never restored.
        val isBenchmark = id == NiftyBenchmark.INSTRUMENT_ID
        return InstrumentEntity(
        id = id,
        assetClass = m.reqEnum<AssetClass>("assetClass"),
        name = m.reqString("name"),
        isin = if (isBenchmark) null else m.optString("isin"),
        schemeCode = if (isBenchmark) null else m.optString("schemeCode"),
        symbol = if (isBenchmark) null else m.optString("symbol"),
        // Absent in old backups -> null (provenance unknown,
        // never guessed). A present value must look like an
        // exchange code; anything else is a corrupt payload.
        symbolExchange = if (isBenchmark) {
            null
        } else {
            m.optString("symbolExchange")?.let { raw ->
            val exchange = raw.trim().uppercase()
            if (!Regex("[A-Z]{2,10}").matches(exchange)) {
                invalid(
                    "This backup contains data Homefolio cannot " +
                        "safely restore.",
                )
            }
                exchange
            }
        },
        amfiCategory = m.optString("amfiCategory"),
        sector = m.optString("sector"),
        marketCap = m.optString("marketCap"),
        currency = m.optString("currency") ?: "INR",
        createdAt = m.reqInstant("createdAt"),
        updatedAt = m.reqInstant("updatedAt"),
        )
    }

    private fun decodeEvent(m: Map<String, Any?>) = LedgerEventEntity(
        id = m.reqUuid("id"),
        type = m.reqEnum<LedgerEventType>("type"),
        accountId = m.reqUuid("accountId"),
        instrumentId = m.reqUuid("instrumentId"),
        personId = m.optUuid("personId"),
        businessDate = m.optDate("businessDate"),
        recordedAt = m.reqInstant("recordedAt"),
        dedupKey = m.optString("dedupKey"),
        occurrenceIndex = m.optInt("occurrenceIndex") ?: 0,
        source = m.optEnum<EventSource>("source") ?: EventSource.MANUAL,
        qualityState = m.optEnum<QualityState>("qualityState") ?: QualityState.COMPLETE,
        // Present-but-wrong-type refuses, like cancelledLegs /
        // settings: silently decoding as empty would restore an
        // incomplete entry as complete. Absent (older backup)
        // is the only legitimate empty case.
        qualityReasons = when (val rawReasons = m["qualityReasons"]) {
            null -> emptySet()
            is List<*> -> rawReasons.map { raw ->
                val name = raw as? String
                    ?: invalid(
                        "This backup contains data Homefolio cannot " +
                            "safely restore.",
                    )
                runCatching { QualityReason.valueOf(name) }.getOrElse {
                    invalid(
                        "This backup contains data Homefolio cannot " +
                            "safely restore.",
                    )
                }
            }.toSet()
            else -> invalid(
                "This backup contains data Homefolio cannot safely restore.",
            )
        },
        importId = m.optUuid("importId"),
        reversalOf = m.optUuid("reversalOf"),
        reversalReason = m.optString("reversalReason"),
        quantity = m.optDecimal("quantity"),
        pricePerUnit = m.optDecimal("pricePerUnit"),
        totalCost = m.optDecimal("totalCost"),
        totalProceeds = m.optDecimal("totalProceeds"),
        fees = m.optDecimal("fees"),
        amount = m.optDecimal("amount"),
        quantityHeld = m.optDecimal("quantityHeld"),
        costPerUnit = m.optDecimal("costPerUnit"),
        acquiredDate = m.optDate("acquiredDate"),
        ratioNumerator = m.optInt("ratioNumerator"),
        ratioDenominator = m.optInt("ratioDenominator"),
        fromAccountId = m.optUuid("fromAccountId"),
        toAccountId = m.optUuid("toAccountId"),
        description = m.optString("description"),
        currency = m.optString("currency") ?: "INR",
    )

    private fun decodePrice(m: Map<String, Any?>) = PriceEntity(
        instrumentId = m.reqUuid("instrumentId"),
        source = m.reqString("source"),
        asOf = m.reqDate("asOf"),
        price = m.reqDecimal("price"),
        prevClose = m.optDecimal("prevClose"),
        fetchedAt = m.reqInstant("fetchedAt"),
        feedInstrumentKey = m.reqString("feedInstrumentKey"),
        currency = m.optString("currency") ?: "INR",
    )

    private fun decodeImport(m: Map<String, Any?>) = ImportEntity(
        id = m.reqUuid("id"),
        sourceKind = m.reqString("sourceKind"),
        fileNameSanitised = m.optString("fileNameSanitised"),
        fileHash = m.optString("fileHash"),
        parserVersion = m.optString("parserVersion"),
        panMasked = m.optString("panMasked"),
        personId = m.optUuid("personId"),
        periodStart = m.optDate("periodStart"),
        periodEnd = m.optDate("periodEnd"),
        status = m.optEnum<ImportStatus>("status") ?: ImportStatus.COMMITTED,
        committedAt = m.reqInstant("committedAt"),
        undoneAt = m.optInstant("undoneAt"),
        totalRows = m.optInt("totalRows") ?: 0,
        newCount = m.optInt("newCount") ?: 0,
        duplicateCount = m.optInt("duplicateCount") ?: 0,
        conflictCount = m.optInt("conflictCount") ?: 0,
        skippedRows = m.optInt("skippedRows") ?: 0,
        warnings = m.optString("warnings"),
    )

    private fun decodeImportItem(m: Map<String, Any?>) = ImportItemEntity(
        id = m.reqUuid("id"),
        importId = m.reqUuid("importId"),
        eventId = m.optUuid("eventId"),
        classification = m.reqString("classification"),
        sourceRow = m.optInt("sourceRow"),
        externalId = m.optString("externalId"),
        dedupKey = m.optString("dedupKey"),
        occurrenceIndex = m.optInt("occurrenceIndex"),
    )

    private fun decodeCancelledLeg(m: Map<String, Any?>) =
        ImportCancelledLegEntity(
            id = m.reqUuid("id"),
            importId = m.reqUuid("importId"),
            accountKey = m.reqString("accountKey"),
            instrumentKey = m.reqString("instrumentKey"),
            eventType = m.reqString("eventType"),
            tradeDate = m.optDate("tradeDate"),
            quantity = m.reqDecimal("quantity"),
            amount = m.reqDecimal("amount"),
            folioMasked = m.optString("folioMasked"),
            panMasked = m.optString("panMasked"),
            mfIdentityHash = m.optString("mfIdentityHash"),
            holderIdentityHash = m.optString("holderIdentityHash"),
        )

    private fun decodeDisclosure(m: Map<String, Any?>) =
        MfPortfolioHoldingEntity(
            id = m.reqUuid("id"),
            schemeId = m.reqUuid("schemeId"),
            month = m.reqString("month"),
            holdingIsin = m.optString("holdingIsin") ?: "",
            holdingName = m.reqString("holdingName"),
            weight = m.reqDecimal("weight"),
            assetType = m.optString("assetType") ?: "",
            sector = m.optString("sector"),
            marketCap = m.optString("marketCap"),
            isHedged = m.optBoolean("isHedged") ?: false,
            source = m.reqString("source"),
            fetchedAt = m.reqInstant("fetchedAt"),
        )

    private fun decodeRegistry(m: Map<String, Any?>) =
        IsinRegistryEntity(
            isin = m.reqString("isin").trim().uppercase(),
            kind = m.reqString("kind"),
            name = m.optString("name"),
            amfiCode = m.optString("amfiCode"),
            symbol = m.optString("symbol"),
            exchange = m.optString("exchange"),
            sector = m.optString("sector"),
            marketCap = m.optString("marketCap"),
            scripCode = m.optString("scripCode"),
            series = m.optString("series"),
            source = m.reqString("source"),
            firstSeen = m.optDate("firstSeen"),
            lastSeen = m.optDate("lastSeen"),
            updatedAt = m.reqInstant("updatedAt"),
        )

    /** Absent (older backup) = empty; present-but-wrong-type refuses. */
    private fun <T> decodeOptionalArray(
        map: Map<String, Any?>,
        field: String,
        max: Int,
        decodeRow: (Any?) -> T,
    ): List<T> = when (val raw = map[field]) {
        null -> emptyList()
        is List<*> -> {
            if (raw.size > max) {
                invalid(
                    "This backup is larger than Homefolio " +
                        "can safely restore.",
                )
            }
            raw.map(decodeRow)
        }
        else -> invalid("This backup's contents are not readable.")
    }

    private fun decodeTaxOverride(m: Map<String, Any?>): TaxOverride = TaxOverride(
        key = m.reqString("key"),
        taxAssetClass = m.optEnum<TaxAssetClass>("taxAssetClass"),
        fmv31Jan2018PerUnit = m.optDecimal("fmv31Jan2018PerUnit"),
        sttPaidOnAcquisition = m.optBoolean("sttPaidOnAcquisition"),
        sttPaidOnTransfer = m.optBoolean("sttPaidOnTransfer"),
        sgbHeldFromOriginalIssue = m.optBoolean("sgbHeldFromOriginalIssue"),
        sgbRedeemedAtMaturity = m.optBoolean("sgbRedeemedAtMaturity"),
    )

    private fun decodeSettings(m: Map<String, Any?>): BackupSettings {
        val defaults = BackupSettings()
        val autoLock = m.optLong("autoLockSeconds") ?: defaults.autoLockSeconds
        if (autoLock < 0 || autoLock > 86_400) {
            invalid("This backup's settings look wrong, so it cannot be restored safely.")
        }
        val lockMethod = m.optString("appLockMethod") ?: defaults.appLockMethod
        if (lockMethod !in setOf("NONE", "DEVICE_CREDENTIAL", "BIOMETRIC_OR_DEVICE_CREDENTIAL")) {
            invalid("This backup's settings look wrong, so it cannot be restored safely.")
        }
        return BackupSettings(
            appLockMethod = lockMethod,
            autoLockSeconds = autoLock,
            hideInRecents = m.optBoolean("hideInRecents") ?: defaults.hideInRecents,
            maskAmountsWhileLocked = m.optBoolean("maskAmountsWhileLocked")
                ?: defaults.maskAmountsWhileLocked,
            amountsHidden = m.optBoolean("amountsHidden") ?: defaults.amountsHidden,
            hideAmountsOnOpen = m.optBoolean("hideAmountsOnOpen")
                ?: defaults.hideAmountsOnOpen,
            scopeId = m.optString("scopeId") ?: defaults.scopeId,
        )
    }

    // -------------------------------------------------------- field access

    private fun invalid(message: String): Nothing =
        throw BackupException.InvalidFile(message)

    @Suppress("UNCHECKED_CAST")
    private fun Any?.obj(): Map<String, Any?> =
        this as? Map<String, Any?>
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private fun Map<String, Any?>.reqArray(field: String, max: Int): List<Any?> {
        val value = this[field] as? List<*>
            ?: invalid("This backup's contents are not readable.")
        if (value.size > max) {
            invalid("This backup is larger than Homefolio can safely restore.")
        }
        return value
    }

    private fun Map<String, Any?>.reqString(field: String): String =
        optString(field)
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private fun Map<String, Any?>.optString(field: String): String? {
        val value = this[field] ?: return null
        val text = value as? String
            ?: invalid("This backup contains data Homefolio cannot safely restore.")
        if (text.length > MAX_STRING) {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
        return text
    }

    private fun Map<String, Any?>.reqUuid(field: String): UUID =
        optUuid(field)
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private fun Map<String, Any?>.optUuid(field: String): UUID? {
        val text = optString(field) ?: return null
        return runCatching { UUID.fromString(text) }.getOrElse {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
    }

    private fun Map<String, Any?>.reqInstant(field: String): Instant =
        optInstant(field)
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private fun Map<String, Any?>.optInstant(field: String): Instant? {
        val text = optString(field) ?: return null
        return runCatching { Instant.parse(text) }.getOrElse {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
    }

    private fun Map<String, Any?>.reqDate(field: String): LocalDate =
        optDate(field)
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private fun Map<String, Any?>.optDate(field: String): LocalDate? {
        val text = optString(field) ?: return null
        return runCatching { LocalDate.parse(text) }.getOrElse {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
    }

    private fun Map<String, Any?>.reqDecimal(field: String): BigDecimal =
        optDecimal(field)
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private fun Map<String, Any?>.optDecimal(field: String): BigDecimal? {
        val text = optString(field) ?: return null
        return runCatching { BigDecimal(text) }.getOrElse {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
    }

    private fun Map<String, Any?>.optInt(field: String): Int? =
        optLong(field)?.let { value ->
            if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) {
                invalid("This backup contains data Homefolio cannot safely restore.")
            }
            value.toInt()
        }

    private fun Map<String, Any?>.optLong(field: String): Long? {
        val value = this[field] ?: return null
        val decimal = value as? BigDecimal
            ?: invalid("This backup contains data Homefolio cannot safely restore.")
        return runCatching { decimal.longValueExact() }.getOrElse {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
    }

    private fun Map<String, Any?>.optBoolean(field: String): Boolean? {
        val value = this[field] ?: return null
        return value as? Boolean
            ?: invalid("This backup contains data Homefolio cannot safely restore.")
    }

    private inline fun <reified T : Enum<T>> Map<String, Any?>.reqEnum(field: String): T =
        optEnum<T>(field)
            ?: invalid("This backup contains data Homefolio cannot safely restore.")

    private inline fun <reified T : Enum<T>> Map<String, Any?>.optEnum(field: String): T? {
        val text = optString(field) ?: return null
        return runCatching { enumValueOf<T>(text) }.getOrElse {
            invalid("This backup contains data Homefolio cannot safely restore.")
        }
    }
}
