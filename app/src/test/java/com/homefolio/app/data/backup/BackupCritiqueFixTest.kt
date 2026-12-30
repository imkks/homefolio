package com.homefolio.app.data.backup

import com.homefolio.database.AccountEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.PersonEntity
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Critique fixes: benchmark identity, strict decode, merge items. */
class BackupCritiqueFixTest {

    private val now: Instant = Instant.parse("2026-12-26T06:30:00Z")
    private val personId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherPersonId = UUID.fromString("12121212-1212-1212-1212-121212121212")
    private val accountId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val importId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val eventId = UUID.fromString("55555555-5555-5555-5555-555555555555")

    private fun person(id: UUID = personId) =
        PersonEntity(id, "Example Person", createdAt = now, updatedAt = now)

    private fun account() = AccountEntity(
        accountId, personId, AccountType.MF_FOLIO, "Folio",
        createdAt = now, updatedAt = now,
    )

    private fun benchmark(withIdentifiers: Boolean = true) = InstrumentEntity(
        id = NiftyBenchmark.INSTRUMENT_ID,
        assetClass = AssetClass.OTHER,
        name = NiftyBenchmark.DISPLAY_NAME,
        isin = if (withIdentifiers) NiftyBenchmark.ISIN else null,
        schemeCode = if (withIdentifiers) NiftyBenchmark.SCHEME_CODE else null,
        createdAt = now,
        updatedAt = now,
    )

    private fun realProxyFund() = InstrumentEntity(
        id = UUID.fromString("33333333-3333-3333-3333-333333333333"),
        assetClass = AssetClass.MUTUAL_FUND,
        name = "UTI Nifty 50 Index Fund — Direct Growth",
        isin = NiftyBenchmark.ISIN,
        schemeCode = NiftyBenchmark.SCHEME_CODE,
        createdAt = now,
        updatedAt = now,
    )

    private fun payload(
        instruments: List<InstrumentEntity> = emptyList(),
        imports: List<ImportEntity> = emptyList(),
        items: List<ImportItemEntity> = emptyList(),
        events: List<LedgerEventEntity> = emptyList(),
        people: List<PersonEntity> = listOf(person()),
    ) = BackupPayload(
        exportedAt = now,
        people = people,
        accounts = listOf(account()),
        instruments = instruments,
        events = events,
        prices = emptyList(),
        imports = imports,
        importItems = items,
        settings = BackupSettings(),
    )

    @Test
    fun `benchmark never absorbs a real proxy fund holding in merge`() {
        val existing = payload(instruments = listOf(benchmark()))
        val incoming = payload(instruments = listOf(realProxyFund()))
        val plan = BackupMergePlanner.plan(existing, incoming)
        assertEquals(1, plan.instrumentsToInsert.size)
        assertEquals(realProxyFund().id, plan.instrumentsToInsert.single().id)
    }

    @Test
    fun `incoming benchmark never merges into a real holding and is healed`() {
        val existing = payload(instruments = listOf(realProxyFund()))
        val incoming = payload(instruments = listOf(benchmark()))
        val plan = BackupMergePlanner.plan(existing, incoming)
        val inserted = plan.instrumentsToInsert.single()
        assertEquals(NiftyBenchmark.INSTRUMENT_ID, inserted.id)
        assertNull(inserted.isin)
        assertNull(inserted.schemeCode)
        assertNull(inserted.symbol)
    }

    @Test
    fun `decode strips legacy benchmark identifiers`() {
        val encoded = BackupPayloadCodec.encode(
            payload(instruments = listOf(benchmark(), realProxyFund())),
        )
        val decoded = BackupPayloadCodec.decode(encoded)
        val bench = decoded.instruments.single {
            it.id == NiftyBenchmark.INSTRUMENT_ID
        }
        assertNull(bench.isin)
        assertNull(bench.schemeCode)
    }

    @Test
    fun `canonical equality survives lowercase symbol exchange`() {
        val equity = InstrumentEntity(
            id = UUID.fromString("34343434-3434-3434-3434-343434343434"),
            assetClass = AssetClass.EQUITY,
            name = "Example Ltd",
            symbol = "EXAMPLE",
            symbolExchange = "nse",
            createdAt = now,
            updatedAt = now,
        )
        val original = payload(instruments = listOf(equity))
        val reopened = BackupPayloadCodec.decode(
            BackupPayloadCodec.encode(original),
        )
        assertEquals(BackupPayloadCodec.canonical(original), reopened)
    }

    @Test
    fun `duplicate JSON keys are rejected`() {
        val encoded = BackupPayloadCodec.encode(payload())
            .toString(Charsets.UTF_8)
        val duplicated = encoded.replaceFirst(
            "\"people\":",
            "\"people\":[],\"people\":",
        )
        assertThrows(BackupException::class.java) {
            BackupPayloadCodec.decode(duplicated.toByteArray())
        }
    }

    @Test
    fun `qualityReasons wrong type is refused not emptied`() {
        val event = LedgerEventEntity(
            id = eventId,
            type = LedgerEventType.BUY,
            accountId = accountId,
            instrumentId = realProxyFund().id,
            personId = personId,
            businessDate = LocalDate.of(2026, 1, 5),
            recordedAt = now,
            quantity = BigDecimal("10"),
            totalCost = BigDecimal("1000"),
        )
        val encoded = BackupPayloadCodec.encode(
            payload(
                instruments = listOf(realProxyFund()),
                events = listOf(event),
            ),
        ).toString(Charsets.UTF_8)
        val wrongType = encoded.replaceFirst(
            "\"importId\"",
            "\"qualityReasons\":\"UNKNOWN_COST\",\"importId\"",
        )
        // The event has no importId field when null; inject after id.
        val hostile = if (wrongType == encoded) {
            encoded.replaceFirst(
                "\"recordedAt\"",
                "\"qualityReasons\":\"UNKNOWN_COST\",\"recordedAt\"",
            )
        } else {
            wrongType
        }
        assertThrows(BackupException::class.java) {
            BackupPayloadCodec.decode(hostile.toByteArray())
        }
    }

    private fun batch(
        owner: UUID? = personId,
        hash: String? = "hash-a",
    ) = ImportEntity(
        id = importId,
        sourceKind = "CAMS_CAS",
        fileHash = hash,
        personId = owner,
        committedAt = now,
    )

    private fun item(id: String, classification: String = "NEW") =
        ImportItemEntity(
            id = UUID.fromString(id),
            importId = importId,
            eventId = eventId,
            classification = classification,
            sourceRow = 1,
            dedupKey = "k1",
            occurrenceIndex = 0,
        )

    private fun buyEvent() = LedgerEventEntity(
        id = eventId,
        type = LedgerEventType.BUY,
        accountId = accountId,
        instrumentId = realProxyFund().id,
        personId = personId,
        businessDate = LocalDate.of(2026, 1, 5),
        recordedAt = now,
        dedupKey = "k1",
        quantity = BigDecimal("10"),
        totalCost = BigDecimal("1000"),
    )

    @Test
    fun `merge inserts missing items for an existing batch once`() {
        val existing = payload(
            instruments = listOf(realProxyFund()),
            imports = listOf(batch()),
            events = listOf(buyEvent()),
        )
        val incoming = payload(
            instruments = listOf(realProxyFund()),
            imports = listOf(batch()),
            items = listOf(
                item("99999999-9999-9999-9999-999999999999"),
            ),
            events = listOf(buyEvent()),
        )
        val plan = BackupMergePlanner.plan(existing, incoming)
        assertEquals(1, plan.importItemsToInsert.size)
        // Event already here: downgraded, never NEW.
        assertEquals(
            "DUPLICATE",
            plan.importItemsToInsert.single().classification,
        )
        // Re-merge against a ledger that now has the item: no-op.
        val after = existing.copy(
            importItems = plan.importItemsToInsert,
        )
        val again = BackupMergePlanner.plan(after, incoming)
        assertTrue(again.importItemsToInsert.isEmpty())
    }

    @Test
    fun `same batch UUID with different owner or hash is flagged`() {
        val existing = payload(
            instruments = listOf(realProxyFund()),
            imports = listOf(batch()),
            events = listOf(buyEvent()),
        )
        val incoming = payload(
            people = listOf(person(), person(otherPersonId)),
            instruments = listOf(realProxyFund()),
            imports = listOf(batch(owner = otherPersonId, hash = "hash-b")),
            items = listOf(
                item("99999999-9999-9999-9999-999999999999"),
            ),
            events = listOf(buyEvent()),
        )
        val plan = BackupMergePlanner.plan(existing, incoming)
        assertEquals(listOf(importId), plan.importConflicts)
        assertTrue(plan.importItemsToInsert.isEmpty())
    }
}
