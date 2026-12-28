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
import org.junit.jupiter.api.Assertions.assertFalse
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

    @Test
    fun `stale bulk NAV does not block opt-in mfapi fallback`() = runBlocking {
        // NAVAll keeps defunct schemes: same scheme code, years-old date.
        val staleAmfi = "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\n" +
            "135762;INF846K01WO1;-;Axis Children's Fund;Direct Plan;Growth Option;10.0000;24-Apr-2020\n"
        val mfapiBody = """{"meta":{"scheme_code":135762,"scheme_name":"Axis"},
            "data":[{"date":"24-12-2026","nav":"31.40890"}],"status":"SUCCESS"}"""
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            when {
                url.contains("amfiindia") -> FetchResponse(200, staleAmfi.toByteArray())
                url.contains("mfapi") -> FetchResponse(200, mfapiBody.toByteArray())
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val consent = FeedConsent().grant(now).withToggle(FeedSource.MFAPI_HISTORY, true)
        refresher(fetcher, written, logged).refresh(listOf(fund), consent)
        assertTrue(
            written.any {
                it.source == FeedSource.MFAPI_HISTORY.name &&
                    it.asOf == LocalDate.of(2026, 12, 24)
            },
            "mfapi fallback must run when bulk NAV is stale: $written",
        )
    }

    @Test
    fun `future-dated bhavcopy row is not written and yahoo fallback runs`() = runBlocking {
        val csv = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n" +
            "2027-01-15,RELIANCE,EQ,1500,1520,1490,9999.00,1495,100000,INE002A01018\n"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        val yahooBody = """{"chart":{"result":[{"meta":{"symbol":"RELIANCE.NS","currency":"INR","exchangeTimezoneName":"Asia/Kolkata"},"timestamp":[1798070400],"indicators":{"quote":[{"close":[1525.75]}]}}],"error":null}}"""
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            when {
                url.contains("nsearchives") -> FetchResponse(200, out.toByteArray())
                url.contains("yahoo.com") -> FetchResponse(200, yahooBody.toByteArray())
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val consent = FeedConsent().grant(now).withToggle(FeedSource.YAHOO_CHART, true)
        refresher(fetcher, written, logged).refresh(listOf(stock), consent)
        assertTrue(written.none { it.asOf.isAfter(today) }, "no future prices: $written")
        assertTrue(written.any { it.source == FeedSource.YAHOO_CHART.name })
    }

    @Test
    fun `bhavcopy ISIN identity beats a reused ticker symbol`() = runBlocking {
        val csv = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n" +
            "2026-12-24,RELIANCE,EQ,1,1,1,111.00,1,1,INE999Z01019\n" +
            "2026-12-24,NEWNAME,EQ,1,1,1,222.00,1,1,INE002A01018\n"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        val withIsin = stock.copy(isin = "INE002A01018")
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        refresher(
            Fetcher { FetchResponse(200, out.toByteArray()) }, written, logged,
        ).refresh(listOf(withIsin), FeedConsent().grant(now))
        assertEquals(BigDecimal("222.00"), written.single().price)
    }

    @Test
    fun `nse gets browser headers, other feeds keep identifying UA`() {
        val nse = feedHeadersFor(
            "https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv.zip",
        )
        assertTrue(nse["User-Agent"]!!.contains("Mozilla/5.0"))
        assertEquals("https://www.nseindia.com/", nse["Referer"])
        val amfi = feedHeadersFor("https://portal.amfiindia.com/spages/NAVAll.txt")
        assertTrue(amfi["User-Agent"]!!.startsWith("Homefolio/"))
    }

    @Test
    fun `retry-after http-date form is honoured`() {
        val nowInstant = Instant.parse("2026-12-27T18:00:00Z")
        assertEquals(60L, parseRetryAfterSeconds("60", nowInstant))
        assertEquals(
            120L,
            parseRetryAfterSeconds("Sun, 27 Dec 2026 18:02:00 GMT", nowInstant),
        )
        assertEquals(null, parseRetryAfterSeconds("soon", nowInstant))
    }

    @Test
    fun `amfi category heading is captured for tax classification`() = runBlocking {
        val written = mutableListOf<PriceEntity>()
        val categories = mutableMapOf<java.util.UUID, String>()
        val refresher = PriceRefresher(
            fetcher = Fetcher { url ->
                if (url.contains("amfiindia")) {
                    FetchResponse(200, amfiBody.toByteArray())
                } else {
                    FetchResponse(500, ByteArray(0))
                }
            },
            writePrices = { written += it },
            writeAmfiCategories = { categories += it },
            recordLog = {},
            clock = { now },
            todayIst = { today },
        )
        refresher.refresh(listOf(fund), FeedConsent().grant(now))
        assertEquals(
            "Open Ended Schemes(Equity Scheme - Large Cap Fund)",
            categories[fund.id],
        )
    }

    @Test
    fun `revoke mid refresh stops later sources and discards writes`() = runBlocking {
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        var consentReads = 0
        val granted = FeedConsent(
            state = com.homefolio.feeds.ConsentState.GRANTED,
            decidedAt = now,
        )
        val denied = FeedConsent(
            state = com.homefolio.feeds.ConsentState.DENIED,
            decidedAt = now,
        )
        val refresher = PriceRefresher(
            fetcher = Fetcher { url ->
                urls += url
                FetchResponse(200, amfiBody.toByteArray())
            },
            writePrices = { written += it },
            recordLog = { logged += it },
            clock = { now },
            todayIst = { today },
            // Granted for the first source check, revoked after it.
            consentNow = { if (++consentReads == 1) granted else denied },
        )
        val result = refresher.refresh(listOf(fund, stock), granted)
        // Only AMFI was fetched; NSE never left the phone.
        assertEquals(1, urls.size)
        assertTrue(urls.single().contains("amfi", ignoreCase = true))
        // Prices fetched under the old consent are discarded, but the
        // request that did happen is still logged honestly.
        assertTrue(written.isEmpty())
        assertTrue(result.blockedNoConsent)
        assertTrue(logged.isNotEmpty())
    }

    @Test
    fun `worker retries only transient io failures`() {
        assertTrue(isTransientRefreshFailure(java.io.IOException("down")))
        assertTrue(
            isTransientRefreshFailure(
                RuntimeException("wrap", java.io.IOException("down")),
            ),
        )
        assertFalse(isTransientRefreshFailure(IllegalStateException("key gone")))
        assertFalse(isTransientRefreshFailure(RuntimeException("bug")))
    }

    @Test
    fun `bse prices equity nse missed, and only then`() = runBlocking {
        val bseOnly = Instrument(
            assetClass = AssetClass.EQUITY,
            name = "BSE Only Co",
            symbol = "BSEONLY",
            isin = "INE000A01001",
        )
        val bseCsv = "TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs,ClsPric,PrvsClsgPric\n" +
            "2026-12-24,500001,INE000A01001,BSEONLY,BSE Only Co,A,250.50,245.00\n"
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            urls += url
            when {
                url.contains("nsearchives") -> FetchResponse(200, bhavZip())
                url.contains("bseindia") -> FetchResponse(200, bseCsv.toByteArray())
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val result = refresher(fetcher, written, logged)
            .refresh(listOf(bseOnly), FeedConsent().grant(now))
        assertEquals(1, result.updatedInstruments)
        assertEquals(FeedSource.BSE_BHAVCOPY.name, written.single().source)
        assertEquals(BigDecimal("250.50"), written.single().price)
        assertTrue(urls.any { it.contains("bseindia") })
    }

    @Test
    fun `nps nav fetched only after explicit opt-in`() = runBlocking {
        val nps = Instrument(
            assetClass = AssetClass.NPS,
            name = "SBI Pension Fund Scheme E Tier I",
            schemeCode = "SM001001",
        )
        val body = "12/24/2026,PFM001,SBI Pension Funds,SM001001," +
            "SBI Pension Fund Scheme E Tier I,45.1234\n"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("NAV_File_24122026.out"))
            zip.write(body.toByteArray())
            zip.closeEntry()
        }
        val zipBytes = out.toByteArray()
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val fetcher = Fetcher { url ->
            urls += url
            if (url.contains("NAV_File_24122026")) {
                FetchResponse(200, zipBytes)
            } else {
                FetchResponse(404, ByteArray(0))
            }
        }
        // Granted consent alone: NPS stays off (Protean terms).
        refresher(fetcher, written, logged)
            .refresh(listOf(nps), FeedConsent().grant(now))
        assertTrue(urls.none { it.contains("npscra") }, "NPS must be opt-in: $urls")
        assertTrue(written.isEmpty())

        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.NPS_NAV, true)
        val result = refresher(fetcher, written, logged).refresh(listOf(nps), consent)
        assertEquals(1, result.updatedInstruments)
        assertEquals(FeedSource.NPS_NAV.name, written.single().source)
        assertEquals(BigDecimal("45.1234"), written.single().price)
    }
}
