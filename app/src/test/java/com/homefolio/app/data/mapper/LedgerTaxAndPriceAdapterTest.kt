package com.homefolio.app.data.mapper

import com.homefolio.feeds.AmfiNav
import com.homefolio.feeds.BhavcopyRow
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.PricePoint
import com.homefolio.feeds.Staleness
import com.homefolio.feeds.YahooChart
import com.homefolio.feeds.NavOnDate
import com.homefolio.ledger.HoldingKey
import com.homefolio.ledger.LotConsumption
import com.homefolio.ledger.RealizedGain
import com.homefolio.model.AssetClass as ModelAssetClass
import com.homefolio.model.DataQuality
import com.homefolio.model.Instrument
import com.homefolio.tax.AssetClass as TaxAssetClass
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LedgerTaxMapperTest {

    private val instrumentId = UUID.randomUUID()
    private val sellId = UUID.randomUUID()

    private fun gain(
        businessDate: LocalDate? = LocalDate.of(2026, 6, 1),
        consumptions: List<LotConsumption>,
    ) = RealizedGain(
        sellEventId = sellId,
        key = HoldingKey(UUID.randomUUID(), instrumentId, UUID.randomUUID()),
        businessDate = businessDate,
        quantity = BigDecimal("10"),
        proceeds = BigDecimal("6000"),
        costBasisKnown = BigDecimal("5000"),
        unknownCostQuantity = BigDecimal.ZERO,
        gain = BigDecimal("1000"),
        consumptions = consumptions,
        quality = DataQuality.COMPLETE,
    )

    private fun consumption(
        costBasis: String? = "5000",
        proceeds: String? = "6000",
        acquired: LocalDate? = LocalDate.of(2024, 1, 10),
    ) = LotConsumption(
        lotSourceEventId = UUID.randomUUID(),
        quantity = BigDecimal("10"),
        acquiredDate = acquired,
        unitCost = costBasis?.let { BigDecimal(it).divide(BigDecimal(10)) },
        costBasis = costBasis?.let { BigDecimal(it) },
        proceedsAllocated = proceeds?.let { BigDecimal(it) },
        gain = null,
        holdingDays = null,
    )

    private fun info(model: ModelAssetClass) = TaxInstrumentInfo(
        name = "Sample",
        isin = "INF204K01XI5",
        modelAssetClass = model,
    )

    @Test
    fun `each fifo consumption becomes one tax lot`() {
        val result = LedgerTaxMapper.mapRealizedGains(
            listOf(gain(consumptions = listOf(consumption(), consumption()))),
        ) { info(ModelAssetClass.EQUITY) }
        assertEquals(2, result.lots.size)
        assertTrue(result.excluded.isEmpty())
        val lot = result.lots.first()
        assertEquals(TaxAssetClass.LISTED_EQUITY, lot.assetClass)
        assertEquals(0, BigDecimal("5000").compareTo(lot.costTotal!!))
        assertEquals(LocalDate.of(2024, 1, 10), lot.acquisitionDate)
        assertEquals(LocalDate.of(2026, 6, 1), lot.saleDate)
        assertEquals(0, BigDecimal.ZERO.compareTo(lot.transferExpenses))
        // Listed equity through demat/exchange attracts STT by law;
        // the per-holding override covers off-market/gift cases.
        assertEquals(true, lot.sttPaidOnAcquisition)
        assertEquals(true, lot.sttPaidOnTransfer)
    }

    @Test
    fun `unknown cost and acquisition date are preserved as null`() {
        val result = LedgerTaxMapper.mapRealizedGains(
            listOf(
                gain(
                    consumptions = listOf(
                        consumption(costBasis = null, acquired = null),
                    ),
                ),
            ),
        ) { info(ModelAssetClass.MUTUAL_FUND) }
        val lot = result.lots.single()
        assertNull(lot.costTotal)
        assertNull(lot.acquisitionDate)
        // "Sample" settles nothing: the class with more tax is used and
        // labelled a guess, never silently equity-oriented.
        assertEquals(TaxAssetClass.DEBT_MF_SPECIFIED, lot.assetClass)
    }

    @Test
    fun `unknown sale date proceeds and nps are excluded with reasons`() {
        val noDate = LedgerTaxMapper.mapRealizedGains(
            listOf(gain(businessDate = null, consumptions = listOf(consumption()))),
        ) { info(ModelAssetClass.EQUITY) }
        assertTrue(noDate.lots.isEmpty())
        assertEquals(1, noDate.excluded.size)
        assertTrue(noDate.excluded.single().reason.contains("Sale date"))

        val noProceeds = LedgerTaxMapper.mapRealizedGains(
            listOf(gain(consumptions = listOf(consumption(proceeds = null)))),
        ) { info(ModelAssetClass.EQUITY) }
        assertTrue(noProceeds.lots.isEmpty())
        assertTrue(noProceeds.excluded.single().reason.contains("proceeds"))

        val nps = LedgerTaxMapper.mapRealizedGains(
            listOf(gain(consumptions = listOf(consumption()))),
        ) { info(ModelAssetClass.NPS) }
        assertTrue(nps.lots.isEmpty())
        assertEquals(1, nps.excluded.size)
    }

    @Test
    fun `explicit tax override and fund allocation pass through`() {
        val result = LedgerTaxMapper.mapRealizedGains(
            listOf(gain(consumptions = listOf(consumption()))),
        ) {
            TaxInstrumentInfo(
                name = "Equity Fund",
                modelAssetClass = ModelAssetClass.MUTUAL_FUND,
                taxAssetClassOverride = TaxAssetClass.EQUITY_MF,
                fundEquityPct = BigDecimal("72"),
                sttPaidOnTransfer = true,
            )
        }
        val lot = result.lots.single()
        assertEquals(TaxAssetClass.EQUITY_MF, lot.assetClass)
        assertEquals(BigDecimal("72"), lot.fundEquityPct)
        assertEquals(true, lot.sttPaidOnTransfer)
    }
}

class FeedPriceCacheAdapterTest {

    private val today = LocalDate.of(2026, 12, 25)
    private val fetchedAt = Instant.parse("2026-12-25T12:00:00Z")

    private val fund = Instrument(
        assetClass = ModelAssetClass.MUTUAL_FUND,
        name = "Sample Fund",
        schemeCode = "122639",
    )
    private val stock = Instrument(
        assetClass = ModelAssetClass.EQUITY,
        name = "Reliance Industries",
        symbol = "RELIANCE",
    )

    @Test
    fun `amfi nav becomes a usable quote keyed by scheme code`() {
        val adapter = FeedPriceCacheAdapter()
        adapter.putAmfi(
            listOf(
                AmfiNav(
                    schemeCode = "122639", isinGrowthOrPayout = null,
                    isinReinvestment = null, schemeName = "Sample Fund",
                    plan = null, option = null, nav = BigDecimal("420.5"),
                    date = today.minusDays(1), fundHouse = null, category = null,
                ),
            ),
            fetchedAt,
        )
        val quote = adapter.quoteFor(fund, today)!!
        assertEquals(fund.id, quote.instrumentId)
        assertEquals(0, BigDecimal("420.5").compareTo(quote.pricePerUnit))
        assertEquals(today.minusDays(1), quote.asOfDate)
        assertNull(quote.previousPricePerUnit)
    }

    @Test
    fun `expired price is not a quote but observation keeps staleness`() {
        val adapter = FeedPriceCacheAdapter()
        adapter.put(
            PricePoint(
                instrumentId = "RELIANCE", price = BigDecimal("3000"),
                asOf = today.minusDays(30), fetchedAt = fetchedAt,
                source = FeedSource.NSE_BHAVCOPY,
            ),
        )
        assertNull(adapter.quoteFor(stock, today))
        val observation = adapter.observationFor(stock, today)
        assertEquals(Staleness.EXPIRED, observation.staleness)
        assertEquals(false, observation.usable)
        assertEquals(listOf(stock), adapter.needingRefresh(listOf(stock), today))
    }

    @Test
    fun `missing price is null never zero`() {
        val adapter = FeedPriceCacheAdapter()
        assertNull(adapter.quoteFor(stock, today))
        assertTrue(adapter.quotesFor(listOf(stock, fund), today).isEmpty())
    }

    @Test
    fun `bhavcopy prev close feeds day change and non-eq rows are dropped`() {
        val adapter = FeedPriceCacheAdapter()
        adapter.putBhavcopy(
            listOf(
                BhavcopyRow(
                    symbol = "RELIANCE", series = "EQ", date = today.minusDays(1),
                    open = null, high = null, low = null,
                    close = BigDecimal("3000"), prevClose = BigDecimal("2950"),
                    volume = null, isin = null,
                ),
                BhavcopyRow(
                    symbol = "RELIANCE", series = "BE", date = today.minusDays(1),
                    open = null, high = null, low = null,
                    close = BigDecimal("1"), prevClose = null,
                    volume = null, isin = null,
                ),
            ),
            fetchedAt,
        )
        val quote = adapter.quoteFor(stock, today)!!
        assertEquals(0, BigDecimal("3000").compareTo(quote.pricePerUnit))
        assertEquals(0, BigDecimal("2950").compareTo(quote.previousPricePerUnit!!))
    }

    @Test
    fun `yahoo symbol is normalised to bare exchange symbol`() {
        val adapter = FeedPriceCacheAdapter()
        adapter.putYahoo(
            YahooChart(
                symbol = "RELIANCE.NS", currency = "INR",
                exchangeTimezone = "Asia/Kolkata",
                closes = listOf(NavOnDate(today.minusDays(1), BigDecimal("3010"))),
                adjustedCloses = emptyList(),
            ),
            fetchedAt,
        )
        val quote = adapter.quoteFor(stock, today)!!
        assertEquals(0, BigDecimal("3010").compareTo(quote.pricePerUnit))
        assertEquals("RELIANCE", FeedPriceCacheAdapter.normaliseSymbol("RELIANCE.NS"))
        assertEquals("122639", FeedPriceCacheAdapter.normaliseSymbol("122639"))
    }
}
