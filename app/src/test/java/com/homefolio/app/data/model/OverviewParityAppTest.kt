package com.homefolio.app.data.model

import com.homefolio.app.data.persistence.latestQuotesFor
import com.homefolio.database.PriceEntity
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.AssetClass
import com.homefolio.model.Person
import com.homefolio.model.Split
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Synthetic snapshot/day-change parity tests: per-instrument
 * aggregation in the snapshot, unpriced invested exclusion,
 * nullable totals, MF 5-day previous-NAV window, equity
 * prev_close-only day change, stale pre-split price adjustment.
 */
class OverviewParityAppTest {

    private val personId = UUID.randomUUID()
    private val accountA = UUID.randomUUID()
    private val accountB = UUID.randomUUID()
    private val fundId = UUID.randomUUID()
    private val stockId = UUID.randomUUID()
    private var seq = 0L

    private fun meta(
        accountId: UUID,
        instrumentId: UUID,
        date: String = "2024-01-01",
        source: EventSource = EventSource.BROKER_IMPORT,
    ) = EventMeta(
        accountId = accountId,
        instrumentId = instrumentId,
        personId = personId,
        businessDate = LocalDate.parse(date),
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        source = source,
    )

    private fun data(
        events: List<com.homefolio.model.LedgerEvent>,
        prices: Map<UUID, PriceQuote>,
    ) = PortfolioData(
        people = listOf(Person(personId, "Person")),
        accounts = listOf(
            Account(accountA, personId, AccountType.DEMAT, "Broker A"),
            Account(accountB, personId, AccountType.MF_FOLIO, "Folio B"),
        ),
        instruments = listOf(
            Instrument(fundId, AssetClass.MUTUAL_FUND, "Fund"),
            Instrument(stockId, AssetClass.EQUITY, "Stock"),
        ),
        events = events,
        prices = prices,
    )

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    @Test fun `known money total is null when every shown value unknown`() {
        // Holdings total strip: all-unpriced shown rows are an
        // unknown total (—), never ₹0; an empty filter result
        // is also —, not a ₹0 portfolio.
        assertNull(knownMoneyTotal(listOf(null, null)))
        assertNull(knownMoneyTotal(emptyList()))
        assertEquals(
            BigDecimal("150.50"),
            knownMoneyTotal(
                listOf(BigDecimal("100.25"), null, BigDecimal("50.25")),
            ),
        )
    }

    @Test fun `snapshot merges folios and excludes unpriced cost from invested`() {
        val snapshot = PortfolioSnapshotBuilder.build(
            data(
                events = listOf(
                    Buy(meta(accountA, fundId), BigDecimal("10"), BigDecimal("100")),
                    Buy(meta(accountB, fundId), BigDecimal("5"), BigDecimal("120")),
                    // Unpriced stock with known cost: must not enter invested.
                    Buy(meta(accountA, stockId), BigDecimal("5"), BigDecimal("200")),
                ),
                prices = mapOf(fundId to PriceQuote(fundId, BigDecimal("150"))),
            ),
            asOf = LocalDate.of(2024, 6, 1),
        )
        val fundRow = snapshot.holdings.single { it.instrumentId == fundId }
        assertBd("15", fundRow.quantity)
        assertBd("1600", fundRow.invested)
        assertEquals(setOf(accountA, accountB), fundRow.accountIds.toSet())
        assertEquals(2, snapshot.accountRows.count { it.instrumentId == fundId })
        assertBd("2250", snapshot.netWorth)
        assertBd("1600", snapshot.invested)
        assertBd("650", snapshot.gain)
        val person = snapshot.people.single()
        assertBd("2250", person.netWorth)
        assertBd("1600", person.invested)
    }

    @Test fun `snapshot totals null when nothing priced`() {
        val snapshot = PortfolioSnapshotBuilder.build(
            data(
                events = listOf(
                    Buy(meta(accountA, fundId), BigDecimal("10"), BigDecimal("100")),
                ),
                prices = emptyMap(),
            ),
            asOf = LocalDate.of(2024, 6, 1),
        )
        assertNull(snapshot.netWorth)
        assertNull(snapshot.invested)
        assertNull(snapshot.gain)
        assertEquals("—", snapshot.netWorth.displayMoneyOrUnknown())
        assertNull(snapshot.people.single().netWorth)
    }

    private fun price(
        instrumentId: UUID,
        source: String,
        asOf: String,
        value: String,
        prevClose: String? = null,
    ) = PriceEntity(
        instrumentId = instrumentId,
        source = source,
        asOf = LocalDate.parse(asOf),
        price = BigDecimal(value),
        prevClose = prevClose?.let { BigDecimal(it) },
        fetchedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        feedInstrumentKey = instrumentId.toString(),
    )

    @Test fun `mf previous nav within five days only`() {
        val today = LocalDate.of(2024, 6, 10)
        val within = latestQuotesFor(
            listOf(
                price(fundId, "AMFI_NAV", "2024-06-05", "100"),
                price(fundId, "AMFI_NAV", "2024-06-10", "101"),
            ),
            assetClasses = mapOf(fundId to AssetClass.MUTUAL_FUND),
            today = today,
        )
        assertBd("100", within.getValue(fundId).previousPricePerUnit)

        // Six calendar days back is not a day change (was 7).
        val outside = latestQuotesFor(
            listOf(
                price(fundId, "AMFI_NAV", "2024-06-04", "100"),
                price(fundId, "AMFI_NAV", "2024-06-10", "101"),
            ),
            assetClasses = mapOf(fundId to AssetClass.MUTUAL_FUND),
            today = today,
        )
        assertNull(outside.getValue(fundId).previousPricePerUnit)
    }

    @Test fun `equity day change comes from prev close only`() {
        val today = LocalDate.of(2024, 6, 10)
        // An earlier stored observation, even from the same feed,
        // is not a previous close: no prev_close, no day change.
        val observationOnly = latestQuotesFor(
            listOf(
                price(stockId, "NSE_BHAVCOPY", "2024-06-09", "100"),
                price(stockId, "NSE_BHAVCOPY", "2024-06-10", "101"),
            ),
            assetClasses = mapOf(stockId to AssetClass.EQUITY),
            today = today,
        )
        assertNull(observationOnly.getValue(stockId).previousPricePerUnit)

        // The latest row's prev_close is the previous price, even
        // when an older observation disagrees with it.
        val withPrevClose = latestQuotesFor(
            listOf(
                price(stockId, "NSE_BHAVCOPY", "2024-06-07", "90"),
                price(
                    stockId, "NSE_BHAVCOPY", "2024-06-10", "101",
                    prevClose = "100",
                ),
            ),
            assetClasses = mapOf(stockId to AssetClass.EQUITY),
            today = today,
        )
        assertBd("100", withPrevClose.getValue(stockId).previousPricePerUnit)
        // prev_close's exact date is not stored; never invented.
        assertNull(withPrevClose.getValue(stockId).previousAsOfDate)

        // A fund row's prev_close never substitutes for the
        // previous distinct NAV rule.
        val fundPrevCloseOnly = latestQuotesFor(
            listOf(
                price(
                    fundId, "AMFI_NAV", "2024-06-10", "101",
                    prevClose = "100",
                ),
            ),
            assetClasses = mapOf(fundId to AssetClass.MUTUAL_FUND),
            today = today,
        )
        assertNull(fundPrevCloseOnly.getValue(fundId).previousPricePerUnit)
    }

    @Test fun `stale pre split price is per unit adjusted`() {
        // Last stored close 200 before a 2:1 split; today it is 100
        // per post-split share. Previous close 190 -> 95.
        val quotes = latestQuotesFor(
            listOf(
                price(
                    stockId, "NSE_BHAVCOPY", "2024-06-04", "200",
                    prevClose = "190",
                ),
            ),
            events = listOf(
                Split(meta(accountA, stockId, "2024-06-05"), 2, 1),
                // Same split recorded in a second account counts once.
                Split(meta(accountB, stockId, "2024-06-05"), 2, 1),
            ),
            assetClasses = mapOf(stockId to AssetClass.EQUITY),
            today = LocalDate.of(2024, 6, 10),
        )
        assertBd("100", quotes.getValue(stockId).pricePerUnit)
        assertBd("95", quotes.getValue(stockId).previousPricePerUnit)
    }
}
