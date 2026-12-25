package com.homefolio.app.data.importing

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StatementImportTest {

    @Test
    fun `format detection uses magic bytes before names`() {
        assertEquals(
            StatementFormat.PDF,
            StatementFormatDetector.detect("%PDF-1.7".toByteArray(), "x.csv", "text/csv"),
        )
        assertEquals(
            StatementFormat.XLSX,
            StatementFormatDetector.detect(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4), "x.pdf", null),
        )
        assertEquals(
            StatementFormat.CSV,
            StatementFormatDetector.detect("a,b,c".toByteArray(), "trades.csv", "text/csv"),
        )
    }

    @Test
    fun `identity resolver creates holder account instrument deterministically`() {
        val tx = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF204K01UN5",
                name = "Parag Parikh Flexi Cap Fund",
                folioMasked = "XXXXXX4821",
            ),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2026, 12, 1),
            quantity = BigDecimal("125"),
            amount = BigDecimal("50000"),
            panMasked = "XXXXX1234F",
        )
        val first = StatementIdentityResolver(PortfolioData(), SourceKind.CAMS_CAS)
        val second = StatementIdentityResolver(PortfolioData(), SourceKind.CAMS_CAS)
        val a = first.resolve(tx)
        val b = second.resolve(tx)
        assertNotNull(a)
        assertEquals(a, b)
        assertEquals(1, first.plannedPeople.size)
        assertEquals("••••••1234", first.plannedPeople.values.single().panMasked)
        assertEquals(AccountType.MF_FOLIO, first.plannedAccounts.values.single().type)
        assertEquals(AssetClass.MUTUAL_FUND, first.plannedInstruments.values.single().assetClass)
    }

    @Test
    fun `identity resolver matches existing person by masked suffix and instrument by isin`() {
        val person = Person(displayName = "Keshav", panMasked = "••••••1234")
        val account = Account(
            personId = person.id,
            type = AccountType.MF_FOLIO,
            label = "CAMS XXXXXX4821",
            identifierMasked = "XXXXXX4821",
        )
        val instrument = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Parag Parikh Flexi Cap",
            isin = "INF204K01UN5",
        )
        val data = PortfolioData(
            people = listOf(person),
            accounts = listOf(account),
            instruments = listOf(instrument),
        )
        val resolver = StatementIdentityResolver(data, SourceKind.CAMS_CAS)
        val context = resolver.resolve(
            ParsedTransaction(
                source = SourceKind.CAMS_CAS,
                instrument = InstrumentRef(isin = "INF204K01UN5", folioMasked = "XXXXXX4821"),
                panMasked = "XXXXX1234F",
            ),
        )
        assertEquals(person.id, context?.personId)
        assertEquals(account.id, context?.accountId)
        assertEquals(instrument.id, context?.instrumentId)
        assertTrue(resolver.plannedPeople.isEmpty())
        assertTrue(resolver.plannedAccounts.isEmpty())
        assertTrue(resolver.plannedInstruments.isEmpty())
    }

    @Test
    fun `existing transactions carry ingest fingerprint for exact dedup`() {
        val personId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val instrument = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Fund",
            isin = "INF204K01UN5",
        )
        val fingerprint = "a".repeat(64)
        val event = Buy(
            meta = EventMeta(
                accountId = accountId,
                instrumentId = instrument.id,
                personId = personId,
                businessDate = LocalDate.of(2026, 12, 1),
                dedupKey = "ingest:$fingerprint",
                source = EventSource.CAS_IMPORT,
            ),
            quantity = BigDecimal("10"),
            totalCost = Money(BigDecimal("1000")),
        )
        val existing = existingTransactions(
            PortfolioData(instruments = listOf(instrument), events = listOf(event)),
        )
        assertEquals(1, existing.size)
        assertEquals(fingerprint, existing.single().fingerprint)
        assertEquals("INF204K01UN5", existing.single().instrument.isin)
    }
}
