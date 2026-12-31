package com.homefolio.app.data.persistence

import com.homefolio.database.PriceEntity
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Split
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * Fix round 2 day-change tests: ex-date prev_close divided by the
 * corporate-action multiplier (engine.py:11283-11294), and MF day
 * change suppressed across a split/bonus instead of adjusted-shown.
 */
class DayChangeFixRound2Test {

    private val personId = UUID.randomUUID()
    private val accountId = UUID.randomUUID()
    private val stockId = UUID.randomUUID()
    private val fundId = UUID.randomUUID()
    private var seq = 0L

    private fun meta(instrumentId: UUID, date: String) = EventMeta(
        accountId = accountId,
        instrumentId = instrumentId,
        personId = personId,
        businessDate = LocalDate.parse(date),
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        source = EventSource.BROKER_IMPORT,
    )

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

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    @Test
    fun `ex date split prev close is divided by multiplier`() {
        // 2:1 split ex 10 Jun: close 101 post-split, bhavcopy
        // prev_close 200 published per pre-split share. Day change
        // previous must be 100, not 200 (a fake -49.5% day).
        val quotes = latestQuotesFor(
            listOf(
                price(
                    stockId, "NSE_BHAVCOPY", "2024-06-10", "101",
                    prevClose = "200",
                ),
            ),
            events = listOf(Split(meta(stockId, "2024-06-10"), 2, 1)),
            assetClasses = mapOf(stockId to AssetClass.EQUITY),
            today = LocalDate.of(2024, 6, 10),
        )
        assertBd("101", quotes.getValue(stockId).pricePerUnit)
        assertBd("100", quotes.getValue(stockId).previousPricePerUnit)
    }

    @Test
    fun `ex date bonus prev close is divided by multiplier`() {
        // 1:1 bonus ex 10 Jun: multiplier (1+1)/1 = 2.
        val quotes = latestQuotesFor(
            listOf(
                price(
                    stockId, "BSE_BHAVCOPY", "2024-06-10", "51",
                    prevClose = "100",
                ),
            ),
            events = listOf(Bonus(meta(stockId, "2024-06-10"), 1, 1)),
            assetClasses = mapOf(stockId to AssetClass.EQUITY),
            today = LocalDate.of(2024, 6, 10),
        )
        assertBd("50", quotes.getValue(stockId).previousPricePerUnit)
    }

    @Test
    fun `mf day change suppressed across split, shown without`() {
        val prices = listOf(
            price(fundId, "AMFI_NAV", "2024-06-07", "100"),
            price(fundId, "AMFI_NAV", "2024-06-10", "51"),
        )
        val acrossSplit = latestQuotesFor(
            prices,
            events = listOf(Split(meta(fundId, "2024-06-10"), 2, 1)),
            assetClasses = mapOf(fundId to AssetClass.MUTUAL_FUND),
            today = LocalDate.of(2024, 6, 10),
        )
        // Not adjusted-shown (50) and not raw-shown (100): suppressed.
        assertNull(acrossSplit.getValue(fundId).previousPricePerUnit)
        assertNull(acrossSplit.getValue(fundId).previousAsOfDate)

        val noSplit = latestQuotesFor(
            prices,
            assetClasses = mapOf(fundId to AssetClass.MUTUAL_FUND),
            today = LocalDate.of(2024, 6, 10),
        )
        assertBd("100", noSplit.getValue(fundId).previousPricePerUnit)
    }
}
