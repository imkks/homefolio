package com.homefolio.app.feature.scope

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.app.ui.state.ledgerCsvExport
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.PanScope
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Post-import PAN scope + fund chooser: all holdings in one place
 * under Family, switching PAN scopes holdings/overview/export to
 * that PAN only, and choosing a fund filters within the scope.
 * Synthetic people/funds only; masked PANs, never raw.
 */
class ScopeSelectionTest {

    private val asOf: LocalDate = LocalDate.parse("2026-12-30")

    private val holderA = Person(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000a1"),
        displayName = "Holder A",
        panMasked = "ABC****F",
    )
    private val holderB = Person(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000b2"),
        displayName = "Holder B",
        panMasked = "FGH****K",
    )

    private val folioA = Account(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000a9"),
        personId = holderA.id,
        type = AccountType.MF_FOLIO,
        label = "Folio A",
        // Folio identifier deliberately unlike the PAN: it must
        // never be presented as the masked PAN.
        identifierMasked = "Folio ••4821",
    )
    private val folioB = Account(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000b9"),
        personId = holderB.id,
        type = AccountType.MF_FOLIO,
        label = "Folio B",
        identifierMasked = "Folio ••9034",
    )

    private val fundAlpha = Instrument(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000f1"),
        assetClass = AssetClass.MUTUAL_FUND,
        name = "Alpha Flexi Cap Fund",
        isin = "INF000A00001",
    )
    private val fundBeta = Instrument(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000f2"),
        assetClass = AssetClass.MUTUAL_FUND,
        name = "Beta Index Fund",
        isin = "INF000A00002",
    )
    private val stock = Instrument(
        id = UUID.fromString("00000000-0000-0000-0000-0000000000f3"),
        assetClass = AssetClass.EQUITY,
        name = "Example Industries",
        isin = "INE000A00003",
        symbol = "EXAMPLE",
    )

    private fun buy(
        account: Account,
        instrument: Instrument,
        quantity: String,
        price: String,
    ) = Buy(
        meta = EventMeta(
            accountId = account.id,
            instrumentId = instrument.id,
            personId = account.personId,
            businessDate = LocalDate.parse("2026-04-10"),
            recordedAt = Instant.parse("2026-04-10T00:00:00Z"),
        ),
        quantity = BigDecimal(quantity),
        pricePerUnit = BigDecimal(price),
    )

    /**
     * A holds Alpha (100 @ 10) + stock (10 @ 100);
     * B holds Alpha (50 @ 10) + Beta (20 @ 50).
     * Prices: Alpha 12, Beta 60, stock 110.
     */
    private fun data(): PortfolioData = PortfolioData(
        people = listOf(holderA, holderB),
        accounts = listOf(folioA, folioB),
        instruments = listOf(fundAlpha, fundBeta, stock),
        events = listOf(
            buy(folioA, fundAlpha, "100", "10"),
            buy(folioA, stock, "10", "100"),
            buy(folioB, fundAlpha, "50", "10"),
            buy(folioB, fundBeta, "20", "50"),
        ),
        prices = mapOf(
            fundAlpha.id to PriceQuote(fundAlpha.id, BigDecimal("12")),
            fundBeta.id to PriceQuote(fundBeta.id, BigDecimal("60")),
            stock.id to PriceQuote(stock.id, BigDecimal("110")),
        ),
    )

    @Test
    fun `scope options are family plus each masked pan, never folio id`() {
        val options = ScopeSelection.options(data().people)
        assertEquals(3, options.size)
        assertEquals("Family (All PANs)", ScopeSelection.label(options[0]))
        assertEquals("Holder A · ABC****F", ScopeSelection.label(options[1]))
        assertEquals("Holder B · FGH****K", ScopeSelection.label(options[2]))
        assertTrue(options.none { it.maskedPan?.contains("4821") == true })
        assertTrue(options.none { it.maskedPan?.contains("9034") == true })
    }

    @Test
    fun `family sees all holdings in one place, person scope only own`() {
        val data = data()
        val family = PortfolioSnapshotBuilder.build(data, asOf, PanScope.Family)
        // Alpha merged across folios/PANs, Beta, stock.
        assertEquals(3, family.holdings.size)
        val familyAlpha = family.holdings.first { it.instrumentId == fundAlpha.id }
        assertEquals(0, BigDecimal("150").compareTo(familyAlpha.quantity))
        // 150*12 + 20*60 + 10*110 = 1800 + 1200 + 1100.
        assertEquals(0, BigDecimal("4100").compareTo(family.netWorth))

        val scopeA = PortfolioSnapshotBuilder.build(
            data, asOf, PanScope.PersonScope(holderA.id),
        )
        assertEquals(
            setOf(fundAlpha.id, stock.id),
            scopeA.holdings.map { it.instrumentId }.toSet(),
        )
        // 100*12 + 10*110 = 2300; B's Beta/Alpha never mix in.
        assertEquals(0, BigDecimal("2300").compareTo(scopeA.netWorth))
        val alphaA = scopeA.holdings.first { it.instrumentId == fundAlpha.id }
        assertEquals(0, BigDecimal("100").compareTo(alphaA.quantity))

        val scopeB = PortfolioSnapshotBuilder.build(
            data, asOf, PanScope.PersonScope(holderB.id),
        )
        assertEquals(
            setOf(fundAlpha.id, fundBeta.id),
            scopeB.holdings.map { it.instrumentId }.toSet(),
        )
        // 50*12 + 20*60 = 1800.
        assertEquals(0, BigDecimal("1800").compareTo(scopeB.netWorth))

        // Per-PAN summaries reconcile to the family total and
        // carry masked PANs, not folio identifiers.
        assertEquals(2, family.people.size)
        val peopleTotal = family.people.mapNotNull { it.netWorth }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        assertEquals(0, family.netWorth!!.compareTo(peopleTotal))
        assertEquals(
            setOf("ABC****F", "FGH****K"),
            family.people.map { it.maskedIdentifier }.toSet(),
        )
    }

    @Test
    fun `stale pan scope resolves to family, label never lies`() {
        val gone = PanScope.PersonScope(UUID.randomUUID())
        assertEquals(
            PanScope.Family,
            ScopeSelection.resolved(gone, data().people),
        )
        assertEquals(
            PanScope.PersonScope(holderA.id),
            ScopeSelection.resolved(
                PanScope.PersonScope(holderA.id), data().people,
            ),
        )
        assertEquals(
            "Selected PAN",
            ScopeSelection.labelFor(data().people, gone),
        )
        assertEquals(
            "Family (All PANs)",
            ScopeSelection.labelFor(data().people, PanScope.Family),
        )
    }

    @Test
    fun `scoped events and csv export never mix pans`() {
        val data = data()
        val eventsA = ScopeSelection.scopedEvents(
            data, PanScope.PersonScope(holderA.id),
        )
        assertEquals(2, eventsA.size)
        assertTrue(eventsA.all { it.meta.accountId == folioA.id })

        val csvA = ledgerCsvExport(data, PanScope.PersonScope(holderA.id))
        assertTrue(csvA.contains("Holder A"), csvA)
        assertFalse(csvA.contains("Holder B"), csvA)
        assertFalse(csvA.contains("Beta Index Fund"), csvA)

        val csvFamily = ledgerCsvExport(data, PanScope.Family)
        assertTrue(csvFamily.contains("Holder A"), csvFamily)
        assertTrue(csvFamily.contains("Holder B"), csvFamily)
    }

    @Test
    fun `fund chooser lists scoped funds and filters within scope`() {
        val data = data()
        val family = PortfolioSnapshotBuilder.build(data, asOf, PanScope.Family)
        val familyFunds = FundSelection.options(family.holdings)
        // Mutual funds only, one option per fund, name order.
        assertEquals(
            listOf("Alpha Flexi Cap Fund", "Beta Index Fund"),
            familyFunds.map { it.name },
        )

        val scopeA = PortfolioSnapshotBuilder.build(
            data, asOf, PanScope.PersonScope(holderA.id),
        )
        val fundsA = FundSelection.options(scopeA.holdings)
        assertEquals(listOf("Alpha Flexi Cap Fund"), fundsA.map { it.name })

        // Choosing Alpha in A shows only A's Alpha row.
        val chosen = FundSelection.filter(scopeA.holdings, fundAlpha.id)
        assertEquals(1, chosen.size)
        assertEquals(0, BigDecimal("100").compareTo(chosen.single().quantity))

        // Beta chosen under B, then switching to A: the choice
        // resolves to All funds instead of filtering A to empty.
        assertNull(FundSelection.resolved(fundBeta.id, fundsA))
        assertEquals(
            fundAlpha.id,
            FundSelection.resolved(fundAlpha.id, fundsA),
        )
        assertNull(FundSelection.resolved(null, fundsA))
    }
}
