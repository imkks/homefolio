package com.homefolio.app.data.feeds

import com.homefolio.database.PriceEntity
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.FetchResponse
import com.homefolio.feeds.Fetcher
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.RequestOutcome
import com.homefolio.model.AssetClass
import com.homefolio.model.Instrument
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class PriceRefreshTest {

    private val now: Instant = Instant.parse("2026-12-26T10:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 12, 26)

    private val fund = Instrument(
        assetClass = AssetClass.MUTUAL_FUND,
        name = "Axis Children's Fund",
        schemeCode = "135762",
    )
    private val stock = Instrument(
        assetClass = AssetClass.EQUITY,
        name = "Reliance Industries",
        symbol = "RELIANCE",
    )

    private val amfiBody = """
        Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date

        Open Ended Schemes(Equity Scheme - Large Cap Fund)

        Axis Mutual Fund
        135762;INF846K01WO1;-;Axis Children's Fund;Direct Plan;Growth Option;31.4089;24-Dec-2026
    """.trimIndent()

    private fun bhavZip(): ByteArray {
        val csv = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n" +
            "24-Dec-2026,RELIANCE,EQ,1500,1520,1490,1510.50,1495,100000,INE002A01018\n"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun refresher(
        fetcher: Fetcher,
        written: MutableList<PriceEntity>,
        logged: MutableList<RequestLogEntry>,
    ) = PriceRefresher(
        fetcher = fetcher,
        writePrices = { written += it },
        recordLog = { logged += it },
        clock = { now },
        todayIst = { today },
    )

    @Test
    fun `no consent means zero network and blocked log entries`() = runBlocking {
        var calls = 0
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { calls++; FetchResponse(200, ByteArray(0)) },
            written, logged,
        ).refresh(listOf(fund, stock), FeedConsent())
        assertEquals(0, calls)
        assertTrue(written.isEmpty())
        assertTrue(result.blockedNoConsent)
        assertTrue(logged.isNotEmpty())
        assertTrue(logged.all { it.outcome == RequestOutcome.BLOCKED_NO_CONSENT })
    }

    @Test
    fun `bulk files price fund and stock, mfapi not called by default`() = runBlocking {
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            urls += url
            when {
                url.contains("amfiindia") ->
                    FetchResponse(200, amfiBody.toByteArray())
                url.contains("nsearchives") ->
                    FetchResponse(200, bhavZip())
                else -> FetchResponse(500, ByteArray(0))
            }
        }
        val result = refresher(fetcher, written, logged)
            .refresh(listOf(fund, stock), FeedConsent().grant(now))
        assertEquals(2, result.updatedInstruments)
        assertTrue(urls.none { it.contains("mfapi") }, "mfapi must be opt-in: $urls")
        val fundPrice = written.first { it.instrumentId == fund.id }
        assertEquals(BigDecimal("31.4089"), fundPrice.price)
        assertEquals(LocalDate.of(2026, 12, 24), fundPrice.asOf)
        val stockPrice = written.first { it.instrumentId == stock.id }
        assertEquals(BigDecimal("1510.50"), stockPrice.price)
        assertTrue(logged.all { it.outcome == RequestOutcome.SUCCESS })
        assertTrue(
            logged.none { entry ->
                entry.describe().contains("RELIANCE") ||
                    entry.describe().contains("135762")
            },
            "bulk log must carry no identifiers",
        )
    }

    @Test
    fun `mfapi runs only when explicitly enabled, for unpriced funds`() = runBlocking {
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val mfapiBody = """{"meta":{"scheme_code":135762,"scheme_name":"Axis"},
            "data":[{"date":"24-12-2026","nav":"31.40890"}],"status":"SUCCESS"}"""
        val fetcher = Fetcher { url ->
            urls += url
            when {
                url.contains("amfiindia") -> FetchResponse(200, "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\n".toByteArray())
                url.contains("mfapi") -> FetchResponse(200, mfapiBody.toByteArray())
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.MFAPI_HISTORY, true)
        val result = refresher(fetcher, written, logged)
            .refresh(listOf(fund), consent)
        assertEquals(1, result.updatedInstruments)
        assertTrue(urls.any { it.contains("mfapi") })
        assertEquals(FeedSource.MFAPI_HISTORY.name, written.single().source)
        assertTrue(
            logged.any { it.source == FeedSource.MFAPI_HISTORY &&
                it.describe().contains("scheme code 135762") },
        )
    }

    @Test
    fun `network failure keeps old prices and reports honestly`() = runBlocking {
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { throw java.io.IOException("offline") },
            written, logged,
        ).refresh(listOf(fund), FeedConsent().grant(now))
        assertTrue(written.isEmpty())
        assertTrue(result.sourcesFailed.contains(FeedSource.AMFI_NAV))
        assertTrue(result.message.contains("last known prices"))
        assertTrue(logged.any { it.outcome == RequestOutcome.NETWORK_ERROR })
    }

    @Test
    fun `nse bhavcopy prefers EQ series over BL when matching by ISIN`() = runBlocking {
        val isinOnlyStock = Instrument(
            assetClass = AssetClass.EQUITY,
            name = "Reliance Industries",
            isin = "INE002A01018",
        )
        val csv = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n" +
            "24-Dec-2026,RELIANCE,EQ,1500,1520,1490,1510.50,1495,100000,ine002a01018\n" +
            "24-Dec-2026,RELIANCE,BL,1500,1500,1500,1400.00,1495,100,INE002A01018\n"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { FetchResponse(200, out.toByteArray()) },
            written, logged,
        ).refresh(listOf(isinOnlyStock), FeedConsent().grant(now))
        assertEquals(1, result.updatedInstruments)
        assertEquals(BigDecimal("1510.50"), written.single().price)
    }

    @Test
    fun `mfapi stops immediately on HTTP 429 instead of hammering`() = runBlocking {
        val fund2 = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Second Fund",
            schemeCode = "120503",
        )
        var mfapiCalls = 0
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            when {
                url.contains("amfiindia") -> FetchResponse(200, "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\n".toByteArray())
                url.contains("mfapi") -> {
                    mfapiCalls++
                    FetchResponse(429, ByteArray(0), retryAfterSeconds = 60)
                }
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val consent = FeedConsent().grant(now).withToggle(FeedSource.MFAPI_HISTORY, true)
        val result = refresher(fetcher, written, logged).refresh(listOf(fund, fund2), consent)
        assertEquals(1, mfapiCalls)
        assertTrue(FeedSource.MFAPI_HISTORY in result.sourcesFailed)
    }

    @Test
    fun `yahoo fallback prices unpriced equity when explicitly enabled`() = runBlocking {
        val yahooBody = """{"chart":{"result":[{"meta":{"symbol":"RELIANCE.NS","currency":"INR","exchangeTimezoneName":"Asia/Kolkata"},"timestamp":[1798070400],"indicators":{"quote":[{"close":[1525.75]}]}}],"error":null}}"""
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            when {
                url.contains("nsearchives") -> FetchResponse(404, ByteArray(0))
                url.contains("yahoo.com") -> FetchResponse(200, yahooBody.toByteArray())
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.NSE_BHAVCOPY, false)
            .withToggle(FeedSource.YAHOO_CHART, true)
        val result = refresher(fetcher, written, logged).refresh(listOf(stock), consent)
        assertEquals(1, result.updatedInstruments)
        assertEquals(BigDecimal("1525.75"), written.single().price)
        assertEquals(FeedSource.YAHOO_CHART.name, written.single().source)
        assertTrue(FeedSource.YAHOO_CHART in result.sourcesSucceeded)
    }

    @Test
    fun `unmatched bulk response reports no matching prices instead of benchmark updated`() = runBlocking {
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { FetchResponse(200, "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\n".toByteArray()) },
            written, logged,
        ).refresh(listOf(fund), FeedConsent().grant(now))
        assertEquals(0, result.updatedInstruments)
        assertTrue(result.message.contains("No matching prices"), result.message)
    }
}
