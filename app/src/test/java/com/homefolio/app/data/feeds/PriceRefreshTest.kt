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
            "2026-12-24,RELIANCE,EQ,1500,1520,1490,1510.50,1495,100000,INE002A01018\n"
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
    fun `bulk files price fund and stock, fallback not called when priced`() = runBlocking {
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
        assertTrue(urls.none { it.contains("mfapi") }, "priced by bulk, no fallback: $urls")
        val fundPrice = written.first { it.instrumentId == fund.id }
        assertEquals(BigDecimal("31.4089"), fundPrice.price)
        assertEquals(LocalDate.of(2026, 12, 24), fundPrice.asOf)
        val stockPrice = written.first { it.instrumentId == stock.id }
        assertEquals(BigDecimal("1510.50"), stockPrice.price)
        // prev_close from the same bhavcopy row is persisted.
        assertEquals(BigDecimal("1495"), stockPrice.prevClose)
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
    fun `mfapi fallback runs under grant when bulk file is empty`() = runBlocking {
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
        // Plain grant: per-holding fallback is on by default.
        val result = refresher(fetcher, written, logged)
            .refresh(listOf(fund), FeedConsent().grant(now))
        assertEquals(1, result.updatedInstruments)
        // Header-only AMFI file = source failure, not success.
        assertTrue(FeedSource.AMFI_NAV in result.sourcesFailed)
        assertTrue(FeedSource.MFAPI_HISTORY in result.sourcesSucceeded)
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
            "2026-12-24,RELIANCE,EQ,1500,1520,1490,1510.50,1495,100000,ine002a01018\n" +
            "2026-12-24,RELIANCE,BL,1500,1500,1500,1400.00,1495,100,INE002A01018\n"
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
        val result = refresher(fetcher, written, logged)
            .refresh(listOf(fund, fund2), FeedConsent().grant(now))
        assertEquals(1, mfapiCalls)
        assertTrue(FeedSource.MFAPI_HISTORY in result.sourcesFailed)
    }

    @Test
    fun `yahoo fallback prices unpriced equity under grant`() = runBlocking {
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
        val result = refresher(fetcher, written, logged).refresh(listOf(stock), consent)
        assertEquals(1, result.updatedInstruments)
        assertEquals(BigDecimal("1525.75"), written.single().price)
        assertEquals(FeedSource.YAHOO_CHART.name, written.single().source)
        assertTrue(FeedSource.YAHOO_CHART in result.sourcesSucceeded)
    }

    @Test
    fun `unmatched bulk response is success with unmatched count surfaced`() = runBlocking {
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val otherScheme = "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\n" +
            "999999;INF999K01ZZ9;-;Some Other Fund;Direct Plan;Growth Option;10.0000;24-Dec-2026\n"
        val result = refresher(
            Fetcher { url ->
                if (url.contains("amfiindia")) {
                    FetchResponse(200, otherScheme.toByteArray())
                } else {
                    FetchResponse(404, ByteArray(0))
                }
            },
            written, logged,
        ).refresh(listOf(fund), FeedConsent().grant(now))
        assertEquals(0, result.updatedInstruments)
        // Rows present but zero matched: AMFI succeeded, count surfaced.
        assertTrue(FeedSource.AMFI_NAV in result.sourcesSucceeded)
        assertEquals(1, result.unmatchedInstruments)
        assertTrue(result.message.contains("No matching prices"), result.message)
        assertTrue(
            result.message.contains("1 holding had no matching price"),
            result.message,
        )
    }

    @Test
    fun `stale bulk NAV does not block mfapi fallback`() = runBlocking {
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
        refresher(fetcher, written, logged)
            .refresh(listOf(fund), FeedConsent().grant(now))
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
        refresher(fetcher, written, logged)
            .refresh(listOf(stock), FeedConsent().grant(now))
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
        // Yahoo: Chavanni's generic UA + JSON Accept, verbatim.
        val yahoo = feedHeadersFor(
            "https://query1.finance.yahoo.com/v8/finance/chart/RELIANCE.NS",
        )
        assertEquals("Mozilla/5.0", yahoo["User-Agent"])
        assertEquals("application/json,text/plain,*/*", yahoo["Accept"])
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
        assertEquals(BigDecimal("245.00"), written.single().prevClose)
        assertTrue(urls.any { it.contains("bseindia") })
    }

    @Test
    fun `nps nav fetched only after explicit opt-in`() = runBlocking {
        val nps = Instrument(
            assetClass = AssetClass.NPS,
            name = "SBI Pension Fund Scheme E Tier I",
            schemeCode = "SM001001",
        )
        // Newest row first, stale repeat last: caller must take the
        // max navDate per scheme, not the last row in the file.
        val body = "12/24/2026,PFM001,SBI Pension Funds,SM001001," +
            "SBI Pension Fund Scheme E Tier I,45.1234\n" +
            "12/23/2026,PFM001,SBI Pension Funds,SM001001," +
            "SBI Pension Fund Scheme E Tier I,44.0000\n"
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

    private fun bhavZipOf(csv: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun `bse soft-404 html walks back to previous weekday`() = runBlocking {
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
                // Fri 25 Dec: BSE 200 HTML SPA soft-404.
                url.contains("20261225") -> FetchResponse(
                    200,
                    "<!DOCTYPE html><html><body>app</body></html>".toByteArray(),
                    contentType = "text/html",
                )
                url.contains("bseindia") ->
                    FetchResponse(200, bseCsv.toByteArray())
                else -> FetchResponse(404, ByteArray(0))
            }
        }
        val result = refresher(fetcher, written, logged)
            .refresh(listOf(bseOnly), FeedConsent().grant(now))
        assertEquals(1, result.updatedInstruments)
        assertEquals(FeedSource.BSE_BHAVCOPY.name, written.single().source)
        assertEquals(BigDecimal("250.50"), written.single().price)
        val bseUrls = urls.filter { it.contains("bseindia") }
        assertTrue(bseUrls.first().contains("20261225"), bseUrls.toString())
        assertTrue(bseUrls[1].contains("20261224"), bseUrls.toString())
    }

    @Test
    fun `nse series hard filter rejects BL, accepts BE with prev close`() = runBlocking {
        val header = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n"
        val blOnly = header +
            "2026-12-24,RELIANCE,BL,1,1,1,1400.00,1495,100,INE002A01018\n"
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val withIsin = stock.copy(isin = "INE002A01018")
        val result = refresher(
            Fetcher { url ->
                if (url.contains("nsearchives")) {
                    FetchResponse(200, bhavZipOf(blOnly))
                } else {
                    FetchResponse(404, ByteArray(0))
                }
            },
            written, logged,
        ).refresh(listOf(withIsin), FeedConsent().grant(now))
        // File parsed (success) but BL never prices a holding.
        assertTrue(FeedSource.NSE_BHAVCOPY in result.sourcesSucceeded)
        assertTrue(written.isEmpty(), "BL row must not price: $written")
        assertEquals(1, result.unmatchedInstruments)

        val beRow = header +
            "2026-12-24,RELIANCE,BE,1,1,1,1510.50,1495,100,INE002A01018\n"
        val written2 = mutableListOf<PriceEntity>()
        refresher(
            Fetcher { FetchResponse(200, bhavZipOf(beRow)) },
            written2, mutableListOf(),
        ).refresh(listOf(withIsin), FeedConsent().grant(now))
        assertEquals(BigDecimal("1510.50"), written2.single().price)
        assertEquals(BigDecimal("1495"), written2.single().prevClose)
    }

    @Test
    fun `amfi isin match beats stale scheme code and backfills it`() = runBlocking {
        val staleCodeFund = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Axis Children's Fund",
            isin = "INF846K01WO1",
            schemeCode = "999999",
        )
        val body = "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\n" +
            "999999;INF999K01ZZ9;-;Wrong Plan Fund;Direct Plan;Growth Option;1.0000;24-Dec-2026\n" +
            "135762;INF846K01WO1;-;Axis Children's Fund;Direct Plan;Growth Option;31.4089;24-Dec-2026\n"
        val written = mutableListOf<PriceEntity>()
        val backfills = mutableMapOf<java.util.UUID, InstrumentIdentifierBackfill>()
        val refresher = PriceRefresher(
            fetcher = Fetcher { FetchResponse(200, body.toByteArray()) },
            writePrices = { written += it },
            writeIdentifierBackfills = { backfills += it },
            recordLog = {},
            clock = { now },
            todayIst = { today },
        )
        refresher.refresh(listOf(staleCodeFund), FeedConsent().grant(now))
        assertEquals(BigDecimal("31.4089"), written.single().price)
        assertEquals("135762", backfills[staleCodeFund.id]?.schemeCode)
    }

    @Test
    fun `other asset class routes by isin prefix and backfills symbol`() = runBlocking {
        val otherFund = Instrument(
            assetClass = AssetClass.OTHER,
            name = "Mystery Fund",
            isin = "INF846K01WO1",
        )
        val otherEquity = Instrument(
            assetClass = AssetClass.OTHER,
            name = "Mystery Share",
            isin = "INE002A01018",
        )
        val written = mutableListOf<PriceEntity>()
        val backfills = mutableMapOf<java.util.UUID, InstrumentIdentifierBackfill>()
        val refresher = PriceRefresher(
            fetcher = Fetcher { url ->
                when {
                    url.contains("amfiindia") ->
                        FetchResponse(200, amfiBody.toByteArray())
                    url.contains("nsearchives") ->
                        FetchResponse(200, bhavZip())
                    else -> FetchResponse(404, ByteArray(0))
                }
            },
            writePrices = { written += it },
            writeIdentifierBackfills = { backfills += it },
            recordLog = {},
            clock = { now },
            todayIst = { today },
        )
        val result = refresher.refresh(
            listOf(otherFund, otherEquity), FeedConsent().grant(now),
        )
        assertEquals(2, result.updatedInstruments)
        assertEquals("135762", backfills[otherFund.id]?.schemeCode)
        assertEquals("RELIANCE", backfills[otherEquity.id]?.symbol)
    }

    @Test
    fun `bse matching is isin only, symbol alone never prices`() = runBlocking {
        val symbolOnly = Instrument(
            assetClass = AssetClass.EQUITY,
            name = "BSE Only Co",
            symbol = "BSEONLY",
        )
        val bseCsv = "TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs,ClsPric,PrvsClsgPric\n" +
            "2026-12-24,500001,INE000A01001,BSEONLY,BSE Only Co,A,250.50,245.00\n"
        val written = mutableListOf<PriceEntity>()
        val result = refresher(
            Fetcher { url ->
                when {
                    url.contains("nsearchives") -> FetchResponse(200, bhavZip())
                    url.contains("bseindia") ->
                        FetchResponse(200, bseCsv.toByteArray())
                    else -> FetchResponse(404, ByteArray(0))
                }
            },
            written, mutableListOf(),
        ).refresh(listOf(symbolOnly), FeedConsent().grant(now))
        assertTrue(FeedSource.BSE_BHAVCOPY in result.sourcesSucceeded)
        assertTrue(written.isEmpty(), "symbol-only BSE match must not price")
        assertEquals(1, result.unmatchedInstruments)
    }

    @Test
    fun `weekday walk-back and app-open staleness count trading days`() {
        // Sat 26 Dec 2026: 7 calendar days back skipping weekends
        // (oracle max_lookback_days=7), not 7 weekdays — the walk
        // stops at Sat 19 Dec's window edge, never reaching 18/17.
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 24),
                LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 22),
                LocalDate.of(2026, 12, 21),
            ),
            bhavcopyWalkBackDates(today),
        )
        // Friday close on Monday: one trading day old, fresh.
        assertFalse(
            isPriceStaleForAppOpen(
                LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 28),
            ),
        )
        // Friday close on Tuesday: stale.
        assertTrue(
            isPriceStaleForAppOpen(
                LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 29),
            ),
        )
        assertTrue(isPriceStaleForAppOpen(null, today))
        assertFalse(isPriceStaleForAppOpen(today, today))
        // Per held instrument: one unpriced/stale holding makes the
        // app-open check stale even when another price is fresh.
        assertTrue(
            isAnyHeldPriceStaleForAppOpen(
                listOf(today, null), today,
            ),
        )
        assertTrue(
            isAnyHeldPriceStaleForAppOpen(
                listOf(today, LocalDate.of(2026, 12, 21)), today,
            ),
        )
        assertFalse(
            isAnyHeldPriceStaleForAppOpen(listOf(today, today), today),
        )
        assertFalse(isAnyHeldPriceStaleForAppOpen(emptyList(), today))
    }

    @Test
    fun `gap fill fetches missing weekdays in 14 day window only`() = runBlocking {
        val withIsin = stock.copy(isin = "INE002A01018")
        val header = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n"
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val refresher = PriceRefresher(
            fetcher = Fetcher { url ->
                urls += url
                val ymd = Regex("""(\d{8})""").find(url)!!.groupValues[1]
                val date = LocalDate.parse(
                    ymd, java.time.format.DateTimeFormatter.BASIC_ISO_DATE,
                )
                FetchResponse(
                    200,
                    bhavZipOf(
                        header +
                            "$date,RELIANCE,EQ,1,1,1,1500.00,1495,100,INE002A01018\n",
                    ),
                )
            },
            writePrices = { written += it },
            recordLog = {},
            clock = { now },
            todayIst = { today },
            // Only the latest day is already stored.
            existingPriceDates = mapOf(
                withIsin.id to setOf(LocalDate.of(2026, 12, 25)),
            ),
        )
        refresher.refresh(listOf(withIsin), FeedConsent().grant(now))
        val dates = written.map { it.asOf }.toSet()
        // Latest Fri 25 + gap weekdays back to Fri 11 (14-day window).
        assertTrue(LocalDate.of(2026, 12, 25) in dates)
        assertTrue(LocalDate.of(2026, 12, 24) in dates)
        assertTrue(LocalDate.of(2026, 12, 11) in dates)
        assertFalse(LocalDate.of(2026, 12, 10) in dates)
        assertTrue(dates.none { it.dayOfWeek.value > 5 }, "no weekends: $dates")
        assertEquals(11, dates.size)
    }

    @Test
    fun `first mfapi price stores full history`() = runBlocking {
        val mfapiBody = """{"meta":{"scheme_code":135762,"scheme_name":"Axis"},
            "data":[{"date":"24-12-2026","nav":"31.40890"},
                    {"date":"23-12-2026","nav":"31.10000"},
                    {"date":"22-12-2026","nav":"30.90000"}],
            "status":"SUCCESS"}"""
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val refresher = PriceRefresher(
            fetcher = Fetcher { url ->
                urls += url
                when {
                    url.contains("amfiindia") -> FetchResponse(
                        200,
                        "Scheme Code;ISIN;ISIN;Scheme Name;Plan;Option;NAV;Date\n"
                            .toByteArray(),
                    )
                    url.contains("mfapi") ->
                        FetchResponse(200, mfapiBody.toByteArray())
                    else -> FetchResponse(404, ByteArray(0))
                }
            },
            writePrices = { written += it },
            recordLog = {},
            clock = { now },
            todayIst = { today },
            existingPriceDates = emptyMap(),
        )
        refresher.refresh(listOf(fund), FeedConsent().grant(now))
        assertEquals(3, written.size)
        assertTrue(urls.any { it.contains("/mf/135762") && !it.contains("latest") })
    }

    @Test
    fun `last run by source picks newest log entry per source`() {
        fun entry(source: FeedSource, at: String) = RequestLogEntry(
            Instant.parse(at), source,
            com.homefolio.feeds.RequestPurpose.LATEST_NAV_BULK,
            listOf(com.homefolio.feeds.SentIdentifier.NoneBulk),
            100, RequestOutcome.SUCCESS, 200,
        )
        val last = lastRunBySource(
            listOf(
                entry(FeedSource.AMFI_NAV, "2026-12-24T10:00:00Z"),
                entry(FeedSource.AMFI_NAV, "2026-12-26T10:00:00Z"),
                entry(FeedSource.NSE_BHAVCOPY, "2026-12-25T10:00:00Z"),
            ),
        )
        assertEquals(
            Instant.parse("2026-12-26T10:00:00Z"),
            last[FeedSource.AMFI_NAV]?.timestamp,
        )
        assertEquals(
            Instant.parse("2026-12-25T10:00:00Z"),
            last[FeedSource.NSE_BHAVCOPY]?.timestamp,
        )
    }
}
