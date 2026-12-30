package com.homefolio.app.data.model

import com.homefolio.app.data.persistence.latestQuotesFor
import com.homefolio.app.ui.state.PersonTaxState
import com.homefolio.app.ui.state.TaxUiState
import com.homefolio.database.PriceEntity
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.Person
import com.homefolio.model.Split
import com.homefolio.tax.FiscalYear
import com.homefolio.tax.IncomeSummariser
import com.homefolio.tax.TaxEstimator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Synthetic fix-round-2 app tests: merged-row sell splitting,
 * person summaries from person scope reconciling to family
 * (incl. the unattributed bucket), duplicate corporate-action
 * price adjustment, speculative profit in slab totals.
 */
class OverviewRound2AppTest {

    private val owner = UUID.randomUUID()
    private val spouse = UUID.randomUUID()
    private val broker = UUID.randomUUID()
    private val demat = UUID.randomUUID()
    private val spouseDemat = UUID.randomUUID()
    private val unknownAccount = UUID.randomUUID()
    private val stock = UUID.randomUUID()
    private var seq = 0L

    private fun meta(
        accountId: UUID,
        personId: UUID?,
        date: String = "2024-01-01",
    ) = EventMeta(
        accountId = accountId,
        instrumentId = stock,
        personId = personId,
        businessDate = LocalDate.parse(date),
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        source = EventSource.BROKER_IMPORT,
    )

    private fun buy(
        qty: String, price: String, accountId: UUID, personId: UUID?,
    ) = Buy(meta(accountId, personId), BigDecimal(qty), BigDecimal(price))

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    private fun data(
        events: List<com.homefolio.model.LedgerEvent>,
        price: String = "120",
    ) = PortfolioData(
        people = listOf(Person(owner, "Owner"), Person(spouse, "Spouse")),
        accounts = listOf(
            Account(broker, owner, AccountType.DEMAT, "Broker"),
            Account(demat, owner, AccountType.DEMAT, "Demat"),
            Account(spouseDemat, spouse, AccountType.DEMAT, "Spouse demat"),
        ),
        instruments = listOf(Instrument(stock, AssetClass.EQUITY, "Stock")),
        events = events,
        prices = mapOf(
            stock to PriceQuote(stock, BigDecimal(price), null, LocalDate.of(2024, 6, 1)),
        ),
    )

    @Test fun `merged sell splits across accounts in row order`() {
        val snapshot = PortfolioSnapshotBuilder.build(
            data(
                listOf(
                    buy("30", "100", broker, owner),
                    buy("70", "100", demat, owner),
                ),
            ),
            asOf = LocalDate.of(2024, 6, 1),
        )
        val row = snapshot.holdings.single()
        assertBd("100", row.quantity)
        assertEquals(2, row.accountIds.size)
        // Account rows are market-value ordered: demat (70) first.
        val slices = MergedRowActions.sellSlices(
            row, snapshot.accountRows, BigDecimal("80"), BigDecimal("9600"),
        )!!
        assertEquals(2, slices.size)
        assertEquals(demat, slices[0].accountId)
        assertBd("70", slices[0].quantity)
        assertBd("8400", slices[0].amount)
        assertEquals(broker, slices[1].accountId)
        assertBd("10", slices[1].quantity)
        assertBd("1200", slices[1].amount)
        // More than held across all accounts is refused.
        assertNull(
            MergedRowActions.sellSlices(
                row, snapshot.accountRows, BigDecimal("101"), null,
            ),
        )
        // Corporate action targets every holding account.
        assertEquals(
            setOf(broker, demat),
            MergedRowActions.corporateActionRows(row, snapshot.accountRows)
                .map { it.accountId }.toSet(),
        )
    }

    @Test fun `person summaries reconcile to family with unattributed bucket`() {
        val snapshot = PortfolioSnapshotBuilder.build(
            data(
                listOf(
                    // Attributed to spouse on the event, but the
                    // account is the owner's: owner's holding.
                    buy("10", "100", broker, spouse),
                    buy("5", "100", spouseDemat, null),
                    // No known account, no person: unattributed.
                    buy("7", "100", unknownAccount, null),
                ),
            ),
            asOf = LocalDate.of(2024, 6, 1),
        )
        assertBd("2640", snapshot.netWorth)
        val byName = snapshot.people.associateBy { it.displayName }
        assertBd("1200", byName.getValue("Owner").netWorth)
        assertBd("600", byName.getValue("Spouse").netWorth)
        val unattributed = snapshot.people.single { it.isUnattributed }
        assertBd("840", unattributed.netWorth)
        val peopleTotal = snapshot.people
            .mapNotNull { it.netWorth }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        assertBd("2640", peopleTotal)
        val investedTotal = snapshot.people
            .mapNotNull { it.invested }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        assertBd("2200", investedTotal)
        assertBd("2200", snapshot.invested)
    }

    @Test fun `duplicate split on different dates adjusts latest price once`() {
        val quotes = latestQuotesFor(
            listOf(
                PriceEntity(
                    instrumentId = stock,
                    source = "NSE_BHAVCOPY",
                    asOf = LocalDate.of(2024, 6, 4),
                    price = BigDecimal("200"),
                    prevClose = BigDecimal("190"),
                    fetchedAt = Instant.ofEpochSecond(1_700_000_000),
                    feedInstrumentKey = stock.toString(),
                ),
            ),
            events = listOf(
                Split(meta(broker, owner, "2024-06-05"), 2, 1),
                // Same split, credit date in the other account.
                Split(meta(demat, owner, "2024-06-24"), 2, 1),
            ),
            assetClasses = mapOf(stock to AssetClass.EQUITY),
            today = LocalDate.of(2024, 6, 28),
        )
        assertBd("100", quotes.getValue(stock).pricePerUnit)
    }

    @Test fun `speculative profit enters slab total loss does not offset`() {
        val fy = FiscalYear.of(LocalDate.of(2024, 6, 1))
        fun personTax(speculative: String, unattributed: Boolean = false) =
            PersonTaxState(
                personId = if (unattributed) UNATTRIBUTED_PERSON_ID else owner,
                personName = if (unattributed) "Unattributed" else "Owner",
                maskedIdentifier = null,
                estimate = TaxEstimator.estimate(
                    emptyList(), fy,
                    speculativeNetGain = BigDecimal(speculative),
                ),
                harvesting = null,
                dividendsAndInterest = BigDecimal.ZERO,
                speculativeNetGain = BigDecimal(speculative),
                speculativeMatchCount = 1,
                incomeSummary = IncomeSummariser.summarise(emptyList(), fy),
                excludedCount = 0,
                worksheetCsv = "",
                isUnattributed = unattributed,
            )
        assertBd("5000", personTax("5000").slabTaxableTotal)
        assertBd("0", personTax("-5000").slabTaxableTotal)
        // Unattributed bucket counts in family tax totals.
        val state = TaxUiState(
            financialYear = fy,
            isFamilyScope = true,
            people = listOf(personTax("5000")),
            disclaimer = "estimate",
            rulesCheckedDate = LocalDate.of(2024, 6, 1),
            unattributed = personTax("3000", unattributed = true),
        )
        assertBd("8000", state.slabTaxableIncome)
        assertBd("8000", state.speculativeNetGain)
        assertEquals(2, state.speculativeMatchCount)
    }
}
