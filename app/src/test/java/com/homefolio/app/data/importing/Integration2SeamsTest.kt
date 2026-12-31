package com.homefolio.app.data.importing

import com.homefolio.app.data.backup.BackupPayload
import com.homefolio.app.data.backup.BackupPayloadCodec
import com.homefolio.app.data.backup.BackupSettings
import com.homefolio.app.data.model.ImportProvenance
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.repository.ImportCommitOptions
import com.homefolio.app.data.repository.InMemoryImportRepository
import com.homefolio.app.data.repository.InMemoryPortfolioDataSource
import com.homefolio.database.InstrumentEntity
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.ingest.buildPreview
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Integration-2 cross-area seams. Synthetic only, no Gradle here. */
class Integration2SeamsTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected was $actual",
        )

    // 1: InMemory holding consumption mirrors Room.
    @Test
    fun `inmemory snapshot reconcile remainder once closing never commits`() =
        runBlocking {
            val ref = InstrumentRef(
                isin = "INF204K01UN9", folioMasked = "XXXX4821",
            )
            val raw = mapOf(
                "amc" to "Alpha Mutual Fund",
                "mfIdentityHash" to "aaaa1111bbbb2222",
            )
            val buy = ParsedTransaction(
                source = SourceKind.CAMS_CAS,
                instrument = ref,
                type = TxType.PURCHASE,
                tradeDate = LocalDate.of(2024, 4, 1),
                quantity = BigDecimal("10"),
                price = BigDecimal("100"),
                amount = BigDecimal("1000"),
                panMasked = "XXXXX1234F",
                rawFields = raw,
            )
            fun holdings() = listOf(
                ParsedHolding(
                    source = SourceKind.CAMS_CAS,
                    instrument = ref,
                    quantity = BigDecimal("100"),
                    panMasked = "XXXXX1234F",
                    rawFields = raw + mapOf(
                        "holdingKind" to "snapshot-reconcile",
                        "snapshotReconcile" to "true",
                        "committable" to "false",
                        "closingUnits" to "110",
                    ),
                ),
                ParsedHolding(
                    source = SourceKind.CAMS_CAS,
                    instrument = ref,
                    quantity = BigDecimal("110"),
                    currentValue = BigDecimal("11000"),
                    panMasked = "XXXXX1234F",
                    rawFields = raw + mapOf(
                        "holdingKind" to "closing",
                        "openingLot" to "false",
                    ),
                ),
            )
            val source = InMemoryPortfolioDataSource()
            val imports = InMemoryImportRepository(source)
            val preview = ImportPreview(
                source = SourceKind.CAMS_CAS,
                transactions = listOf(
                    ClassifiedTransaction(0, buy, Classification.New),
                ),
                holdings = holdings(),
            )
            val batch = imports.preview(
                preview,
                StatementIdentityResolver(
                    PortfolioData(), SourceKind.CAMS_CAS,
                ),
            )
            val result = imports.commit(batch.id, ImportCommitOptions())
            // Buy 10 + opening remainder 100; closing 110 is
            // reconcile-only and never commits.
            assertEquals(2, result.inserted)
            val opening = source.current.events
                .filterIsInstance<OpeningLot>().single()
            bd("100", opening.quantity)
            bd(
                "110",
                ledgerQuantities(source.current.events).values.single(),
            )

            // Re-import: existing already reaches closing, so
            // no second remainder and no closing double.
            val again = ImportPreview(
                source = SourceKind.CAMS_CAS,
                transactions = listOf(
                    ClassifiedTransaction(
                        0, buy,
                        Classification.Duplicate(
                            source.current.events
                                .filterIsInstance<Buy>().single()
                                .id.toString(),
                            "same",
                        ),
                    ),
                ),
                holdings = holdings(),
            )
            val batch2 = imports.preview(
                again,
                StatementIdentityResolver(
                    source.current, SourceKind.CAMS_CAS,
                ),
            )
            val result2 = imports.commit(batch2.id, ImportCommitOptions())
            assertEquals(0, result2.inserted)
            bd(
                "110",
                ledgerQuantities(source.current.events).values.single(),
            )
        }

    @Test
    fun `inmemory opening remainder is folio scoped`() = runBlocking {
        val person = Person(displayName = "Holder", panMasked = "••••••1234")
        fun folio(suffix: String) = Account(
            personId = person.id,
            type = AccountType.MF_FOLIO,
            label = "Alpha Mutual Fund XXXX4821 ·$suffix",
            institution = "Alpha Mutual Fund",
            identifierMasked = "XXXX4821",
        )
        val folioA = folio("aaaa1111")
        val folioB = folio("cccc3333")
        val instrument = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Alpha Flexi Cap",
            isin = "INF204K01UN9",
        )
        val existing = Buy(
            meta = EventMeta(
                accountId = folioA.id,
                instrumentId = instrument.id,
                personId = person.id,
                businessDate = LocalDate.of(2024, 4, 1),
                source = EventSource.CAS_IMPORT,
            ),
            quantity = BigDecimal("110"),
            totalCost = Money(BigDecimal("11000")),
        )
        val data = PortfolioData(
            people = listOf(person),
            accounts = listOf(folioA, folioB),
            instruments = listOf(instrument),
            events = listOf(existing),
        )
        fun holding(hash: String) = ParsedHolding(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF204K01UN9", folioMasked = "XXXX4821",
            ),
            quantity = BigDecimal("100"),
            panMasked = "XXXXX1234F",
            rawFields = mapOf(
                "amc" to "Alpha Mutual Fund",
                "mfIdentityHash" to hash,
                "holdingKind" to "snapshot-reconcile",
                "snapshotReconcile" to "true",
                "committable" to "false",
                "closingUnits" to "110",
            ),
        )
        val source = InMemoryPortfolioDataSource(data)
        val imports = InMemoryImportRepository(source)
        val batch = imports.preview(
            ImportPreview(
                source = SourceKind.CAMS_CAS,
                holdings = listOf(
                    holding("aaaa1111bbbb2222"),
                    holding("cccc3333dddd4444"),
                ),
            ),
            StatementIdentityResolver(data, SourceKind.CAMS_CAS),
        )
        val result = imports.commit(batch.id, ImportCommitOptions())
        // Folio A already holds 110: suppressed. Folio B is a
        // different scope: its full remainder enters once.
        assertEquals(1, result.inserted)
        val opening = source.current.events
            .filterIsInstance<OpeningLot>().single()
        assertEquals(folioB.id, opening.meta.accountId)
        bd("100", opening.quantity)
    }

    // 2: Zerodha accountHash identity in the app layer.
    @Test
    fun `zerodha masked collision accounts stay distinct and read back`() {
        val hashA = "aaaa1111bbbb2222cccc3333dddd4444"
        val hashB = "eeee5555ffff6666aaaa7777bbbb8888"
        fun tx(hash: String) = ParsedTransaction(
            source = SourceKind.ZERODHA_TRADEBOOK,
            externalId = "T1",
            instrument = InstrumentRef(
                symbol = "RELIANCE", name = "RELIANCE",
                kind = "equity", exchange = "NSE",
                instrumentKey = "NSE:RELIANCE",
            ),
            type = TxType.BUY,
            tradeDate = LocalDate.of(2024, 4, 1),
            quantity = BigDecimal("10"),
            price = BigDecimal("100"),
            amount = BigDecimal("1000"),
            currency = "INR",
            accountMasked = "XXX1234",
            accountHash = hash,
            panMasked = "XXXXX1234F",
        )
        val resolver = StatementIdentityResolver(
            PortfolioData(), SourceKind.ZERODHA_TRADEBOOK,
        )
        val a = resolver.resolve(tx(hashA))!!
        val b = resolver.resolve(tx(hashB))!!
        assertNotEquals(a.accountId, b.accountId)
        assertEquals(a.accountId, resolver.resolve(tx(hashA))?.accountId)
        assertEquals(2, resolver.plannedAccounts.size)
        assertTrue(
            resolver.plannedAccounts.values.all {
                it.identifierMasked == "XXXX1234"
            },
        )
        assertEquals(
            setOf("aaaa1111", "eeee5555"),
            resolver.plannedAccounts.values
                .map { it.label.substringAfterLast("·") }.toSet(),
        )

        // Stored A, then a fresh resolver: A reuses, B is new.
        val stored = PortfolioData(
            people = resolver.plannedPeople.values.toList(),
            accounts = listOf(
                resolver.plannedAccounts.getValue(a.accountId),
            ),
            instruments = resolver.plannedInstruments.values.toList(),
        )
        val resolver2 = StatementIdentityResolver(
            stored, SourceKind.ZERODHA_TRADEBOOK,
        )
        assertEquals(a.accountId, resolver2.resolve(tx(hashA))?.accountId)
        assertNotEquals(
            a.accountId, resolver2.resolve(tx(hashB))?.accountId,
        )

        // Readback: suffix passes as accountHash, not folio hash.
        val event = Buy(
            meta = EventMeta(
                accountId = a.accountId,
                instrumentId = a.instrumentId,
                personId = a.personId,
                businessDate = LocalDate.of(2024, 4, 1),
                source = EventSource.BROKER_IMPORT,
            ),
            quantity = BigDecimal("10"),
            pricePerUnit = BigDecimal("100"),
            totalCost = Money(BigDecimal("1000")),
        )
        val existing = existingTransactions(
            stored.copy(
                events = listOf(event),
                importProvenance = mapOf(
                    event.id to ImportProvenance(
                        "ZERODHA_TRADEBOOK", "T1",
                    ),
                ),
            ),
        ).single()
        assertEquals("aaaa1111", existing.accountHash)
        assertNull(existing.mfIdentityHash)

        // Same account (full hash vs stored suffix) dedups;
        // the masked-collision account is a new trade.
        val same = buildPreview(
            ParseResult(
                source = SourceKind.ZERODHA_TRADEBOOK,
                transactions = listOf(tx(hashA)),
            ),
            existing = listOf(existing),
        )
        assertEquals(1, same.duplicateCount, same.toString())
        val other = buildPreview(
            ParseResult(
                source = SourceKind.ZERODHA_TRADEBOOK,
                transactions = listOf(tx(hashB)),
            ),
            existing = listOf(existing),
        )
        assertEquals(1, other.newCount, other.toString())
        assertEquals(0, other.duplicateCount)
    }

    // 2b: legacy AMFI:SYMBOL alias.
    @Test
    fun `legacy amfi instrument matches new nse identity and restores`() {
        val legacy = Instrument(
            id = StatementIdentityResolver.deterministicId(
                "instrument:AMFI:AXISMF",
            ),
            assetClass = AssetClass.MUTUAL_FUND,
            name = "AXISMF",
            symbol = "AXISMF",
        )
        val equityTwin = Instrument(
            assetClass = AssetClass.EQUITY,
            name = "AXISMF",
            symbol = "AXISMF",
        )
        val person = Person(displayName = "Holder", panMasked = "••••••1234")
        val data = PortfolioData(
            people = listOf(person),
            // Equity twin first: generic symbol match would
            // pick it; the alias match must win for an MF ref.
            instruments = listOf(equityTwin, legacy),
        )
        val resolver = StatementIdentityResolver(
            data, SourceKind.ZERODHA_TRADEBOOK,
        )
        val context = resolver.resolve(
            ParsedTransaction(
                source = SourceKind.ZERODHA_TRADEBOOK,
                instrument = InstrumentRef(
                    symbol = "AXISMF", name = "AXISMF",
                    kind = "mutual_fund", exchange = "AMFI",
                    instrumentKey = "NSE:AXISMF",
                ),
                type = TxType.PURCHASE,
                accountMasked = "XXX1234",
                panMasked = "XXXXX1234F",
                rawFields = mapOf("kind" to "mutual_fund"),
            ),
        )!!
        assertEquals(legacy.id, context.instrumentId)
        assertTrue(resolver.plannedInstruments.isEmpty())

        // Legacy-form ref plans under the new identity.
        val fresh = StatementIdentityResolver(
            PortfolioData(people = listOf(person)),
            SourceKind.ZERODHA_TRADEBOOK,
        )
        val planned = fresh.resolve(
            ParsedTransaction(
                source = SourceKind.ZERODHA_TRADEBOOK,
                instrument = InstrumentRef(
                    symbol = "AXISMF", name = "AXISMF",
                    kind = "mutual_fund", exchange = "AMFI",
                ),
                type = TxType.PURCHASE,
                accountMasked = "XXX1234",
                panMasked = "XXXXX1234F",
                rawFields = mapOf("kind" to "mutual_fund"),
            ),
        )!!
        assertEquals(
            StatementIdentityResolver.deterministicId(
                "instrument:NSE:AXISMF",
            ),
            planned.instrumentId,
        )

        // Reconstruction restores key/exchange/kind.
        val account = Account(
            personId = person.id,
            type = AccountType.DEMAT,
            label = "Zerodha XXX1234 ·aaaa1111",
            institution = "Zerodha",
            identifierMasked = "XXX1234",
        )
        val event = Buy(
            meta = EventMeta(
                accountId = account.id,
                instrumentId = legacy.id,
                personId = person.id,
                businessDate = LocalDate.of(2024, 4, 1),
                source = EventSource.BROKER_IMPORT,
            ),
            quantity = BigDecimal("10"),
            totalCost = Money(BigDecimal("1000")),
        )
        val existing = existingTransactions(
            PortfolioData(
                people = listOf(person),
                accounts = listOf(account),
                instruments = listOf(legacy),
                events = listOf(event),
                importProvenance = mapOf(
                    event.id to ImportProvenance(
                        "ZERODHA_TRADEBOOK", "T9",
                    ),
                ),
            ),
        ).single()
        assertEquals("NSE:AXISMF", existing.instrument.instrumentKey)
        assertEquals("NSE:AXISMF", existing.instrument.identityKey())
        assertEquals("AMFI", existing.instrument.exchange)
        assertEquals("mutual_fund", existing.instrument.kind)
    }

    // 5: backup carries symbol_exchange; old backups decode null.
    @Test
    fun `backup symbol exchange round trips and old backup is null`() {
        val now = Instant.parse("2026-12-30T00:00:00Z")
        val payload = BackupPayload(
            exportedAt = now,
            people = emptyList(),
            accounts = emptyList(),
            instruments = listOf(
                InstrumentEntity(
                    id = UUID.fromString(
                        "33333333-3333-3333-3333-333333333333",
                    ),
                    assetClass = AssetClass.EQUITY,
                    name = "Example Ltd",
                    symbol = "EXAMPLE",
                    symbolExchange = "BSE",
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
            events = emptyList(),
            prices = emptyList(),
            imports = emptyList(),
            importItems = emptyList(),
            settings = BackupSettings(),
        )
        val encoded = BackupPayloadCodec.encode(payload)
        assertTrue(
            encoded.toString(Charsets.UTF_8)
                .contains("\"symbolExchange\":\"BSE\""),
        )
        assertEquals(
            "BSE",
            BackupPayloadCodec.decode(encoded)
                .instruments.single().symbolExchange,
        )
        val old = encoded.toString(Charsets.UTF_8)
            .replace(",\"symbolExchange\":\"BSE\"", "")
            .toByteArray(Charsets.UTF_8)
        assertNull(
            BackupPayloadCodec.decode(old)
                .instruments.single().symbolExchange,
        )
    }
}
