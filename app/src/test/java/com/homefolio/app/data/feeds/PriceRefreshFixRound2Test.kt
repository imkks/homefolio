package com.homefolio.app.data.feeds

import com.homefolio.database.PriceEntity
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.FeedStateSnapshot
import com.homefolio.feeds.FetchResponse
import com.homefolio.feeds.Fetcher
import com.homefolio.model.AssetClass
import com.homefolio.model.Instrument
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * Fix round 2 synthetic tests (prices/feeds): gap-fill no-data /
 * empty-retry persistence, source-aware covered checks, walk-back
 * on non-404, backfill hazards, sold-out history, honest counts,
 * all-off message, benchmark future-date failure, lookup rotation.
 * Today is Sat 26 Dec 2026; latest bhavcopy weekday is Fri 25 Dec.
 */
class PriceRefreshFixRound2Test {

    private val now: Instant = Instant.parse("2026-12-26T10:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 12, 26)
    private val header =
        "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric," +
            "PrvsClsgPric,TtlTradgVol,ISIN\n"

    private val stock = Instrument(
        assetClass = AssetClass.EQUITY,
        name = "Reliance Industries",
        symbol = "RELIANCE",
        isin = "INE002A01018",
    )

    private fun bhavZip(csv: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun nseZipFor(date: LocalDate, close: String = "1500.00"): ByteArray =
        bhavZip(
            header +
                "$date,RELIANCE,EQ,1,1,1,$close,1495,100,INE002A01018\n",
        )

    private fun dateInUrl(url: String): LocalDate {
        val ymd = Regex("""(\d{8})""").find(url)!!.groupValues[1]
        return LocalDate.parse(
            ymd, java.time.format.DateTimeFormatter.BASIC_ISO_DATE,
        )
    }

    private fun refresher(
        fetcher: Fetcher,
        written: MutableList<PriceEntity>,
        existingPriceDates: Map<UUID, Set<LocalDate>>? = null,
        context: PriceRefreshContext = PriceRefreshContext(),
        backfills: MutableMap<UUID, InstrumentIdentifierBackfill>? = null,
        fetchBenchmark: Boolean = false,
    ) = PriceRefresher(
        fetcher = fetcher,
        writePrices = { written += it },
        writeIdentifierBackfills = { backfills?.putAll(it) },
        existingPriceDates = existingPriceDates,
        recordLog = {},
        clock = { now },
        todayIst = { today },
        fetchBenchmark = fetchBenchmark,
        context = context,
    )

    @Test
    fun `gap no-data day persists and is not re-asked, first event bounds`() =
        runBlocking {
            val urls = mutableListOf<String>()
            var savedState: FeedStateSnapshot? = null
            val fetcher = Fetcher { url ->
                urls += url
                val date = dateInUrl(url)
                if (date == LocalDate.of(2026, 12, 24)) {
                    FetchResponse(404, ByteArray(0))
                } else {
                    FetchResponse(200, nseZipFor(date))
                }
            }
            val context = PriceRefreshContext(
                existingBySource = mapOf(
                    stock.id to mapOf(
                        FeedSource.NSE_BHAVCOPY to
                            setOf(LocalDate.of(2026, 12, 25)),
                    ),
                ),
                firstEventDates = mapOf(
                    stock.id to LocalDate.of(2026, 12, 22),
                ),
                writeFeedState = { savedState = it },
            )
            val existing = mapOf(
                stock.id to setOf(LocalDate.of(2026, 12, 25)),
            )
            refresher(fetcher, mutableListOf(), existing, context)
                .refresh(listOf(stock), FeedConsent().grant(now))
            // Gap asked 22/23/24 only: first-event bound stops 21st
            // and earlier, no-data recorded for the 404 holiday.
            assertTrue(urls.any { it.contains("20261224") }, urls.toString())
            assertTrue(urls.none { it.contains("20261221") }, urls.toString())
            assertTrue(
                LocalDate.of(2026, 12, 24) in
                    (savedState?.nseNoDataDays ?: emptySet()),
                "no-data day must persist: $savedState",
            )

            // Second pass with the persisted state: 24th never re-asked.
            urls.clear()
            refresher(
                fetcher, mutableListOf(), existing,
                context.copy(feedState = savedState!!),
            ).refresh(listOf(stock), FeedConsent().grant(now))
            assertTrue(urls.none { it.contains("20261224") }, urls.toString())
        }

    @Test
    fun `empty gap file retries cap then records no-data`() = runBlocking {
        val fetcher = Fetcher { url ->
            val date = dateInUrl(url)
            if (date == LocalDate.of(2026, 12, 24)) {
                FetchResponse(200, bhavZip(header))
            } else {
                FetchResponse(200, nseZipFor(date))
            }
        }
        var state = FeedStateSnapshot()
        val existing = mapOf(stock.id to setOf(LocalDate.of(2026, 12, 25)))
        repeat(3) { attempt ->
            var saved: FeedStateSnapshot? = null
            refresher(
                fetcher, mutableListOf(), existing,
                PriceRefreshContext(
                    existingBySource = mapOf(
                        stock.id to mapOf(
                            FeedSource.NSE_BHAVCOPY to
                                setOf(LocalDate.of(2026, 12, 25)),
                        ),
                    ),
                    firstEventDates = mapOf(
                        stock.id to LocalDate.of(2026, 12, 24),
                    ),
                    feedState = state,
                    // Import pass bypasses the gap cooldown so the
                    // retry cap is what is exercised here.
                    importTriggered = true,
                    writeFeedState = { saved = it },
                ),
            ).refresh(listOf(stock), FeedConsent().grant(now))
            state = saved!!
            if (attempt < 2) {
                assertEquals(
                    attempt + 1,
                    state.nseEmptyRetries[LocalDate.of(2026, 12, 24)],
                )
                assertTrue(
                    state.gapCooldownUntil?.isAfter(now) == true,
                    "empty file arms gap cooldown: $state",
                )
            }
        }
        assertTrue(
            LocalDate.of(2026, 12, 24) in state.nseNoDataDays,
            "third empty file records no-data: $state",
        )
    }

    @Test
    fun `yahoo date does not suppress bhavcopy prev close gap fill`() =
        runBlocking {
            val written = mutableListOf<PriceEntity>()
            val fetcher = Fetcher { url ->
                FetchResponse(200, nseZipFor(dateInUrl(url)))
            }
            refresher(
                fetcher, written,
                existingPriceDates = mapOf(
                    stock.id to setOf(
                        LocalDate.of(2026, 12, 24),
                        LocalDate.of(2026, 12, 25),
                    ),
                ),
                context = PriceRefreshContext(
                    existingBySource = mapOf(
                        stock.id to mapOf(
                            FeedSource.YAHOO_CHART to
                                setOf(LocalDate.of(2026, 12, 24)),
                        ),
                    ),
                    firstEventDates = mapOf(
                        stock.id to LocalDate.of(2026, 12, 24),
                    ),
                ),
            ).refresh(listOf(stock), FeedConsent().grant(now))
            val gapRow = written.single {
                it.asOf == LocalDate.of(2026, 12, 24)
            }
            assertEquals(FeedSource.NSE_BHAVCOPY.name, gapRow.source)
            assertEquals(BigDecimal("1495"), gapRow.prevClose)
        }

    @Test
    fun `gap fill skips symbol-only instruments and honours cooldown`() =
        runBlocking {
            val symbolOnly = stock.copy(isin = null)
            val urls = mutableListOf<String>()
            refresher(
                Fetcher { url ->
                    urls += url
                    FetchResponse(200, nseZipFor(dateInUrl(url)))
                },
                mutableListOf(),
                existingPriceDates = mapOf(
                    symbolOnly.id to setOf(LocalDate.of(2026, 12, 25)),
                ),
                context = PriceRefreshContext(
                    existingBySource = mapOf(
                        symbolOnly.id to mapOf(
                            FeedSource.NSE_BHAVCOPY to
                                setOf(LocalDate.of(2026, 12, 25)),
                        ),
                    ),
                ),
            ).refresh(listOf(symbolOnly), FeedConsent().grant(now))
            // Latest file only: no ISIN, could not appear in the
            // ISIN-keyed gap map, so no gap requests at all.
            assertEquals(1, urls.count { it.contains("nsearchives") })

            // Cooling down: gap dates are not asked this pass.
            urls.clear()
            refresher(
                Fetcher { url ->
                    urls += url
                    FetchResponse(200, nseZipFor(dateInUrl(url)))
                },
                mutableListOf(),
                existingPriceDates = mapOf(
                    stock.id to setOf(LocalDate.of(2026, 12, 25)),
                ),
                context = PriceRefreshContext(
                    existingBySource = mapOf(
                        stock.id to mapOf(
                            FeedSource.NSE_BHAVCOPY to
                                setOf(LocalDate.of(2026, 12, 25)),
                        ),
                    ),
                    feedState = FeedStateSnapshot(
                        gapCooldownUntil = now.plusSeconds(3600),
                    ),
                ),
            ).refresh(listOf(stock), FeedConsent().grant(now))
            assertEquals(1, urls.count { it.contains("nsearchives") })
        }

    @Test
    fun `nse non-404 keeps walking back`() = runBlocking {
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val result = refresher(
            Fetcher { url ->
                urls += url
                if (url.contains("20261225")) {
                    FetchResponse(403, ByteArray(0))
                } else {
                    FetchResponse(200, nseZipFor(dateInUrl(url)))
                }
            },
            written,
        ).refresh(listOf(stock), FeedConsent().grant(now))
        assertTrue(FeedSource.NSE_BHAVCOPY in result.sourcesSucceeded)
        assertEquals(1, result.updatedInstruments)
        assertTrue(urls[0].contains("20261225"), urls.toString())
        assertTrue(urls[1].contains("20261224"), urls.toString())
    }

    @Test
    fun `amfi duplicate isin first row wins and stale row never backfills`() =
        runBlocking {
            val fund = Instrument(
                assetClass = AssetClass.MUTUAL_FUND,
                name = "Axis Children's Fund",
                isin = "INF846K01WO1",
            )
            val staleFirst = "Scheme Code;ISIN;ISIN;Scheme Name;Plan;Option;NAV;Date\n" +
                "111111;INF846K01WO1;-;Old Plan;Direct;Growth;10.0000;24-Apr-2020\n" +
                "222222;INF846K01WO1;-;New Plan;Direct;Growth;31.0000;24-Dec-2026\n"
            val written = mutableListOf<PriceEntity>()
            val backfills =
                mutableMapOf<UUID, InstrumentIdentifierBackfill>()
            val result = refresher(
                Fetcher { FetchResponse(200, staleFirst.toByteArray()) },
                written, backfills = backfills,
            ).refresh(listOf(fund), FeedConsent().grant(now))
            // First row wins, and its stale date must not stamp the
            // scheme code onto the holding.
            assertEquals(BigDecimal("10.0000"), written.single().price)
            assertTrue(backfills.isEmpty(), "stale backfill: $backfills")
            assertEquals(0, result.updatedInstruments)
            assertEquals(1, result.unmatchedInstruments)

            val freshFirst = "Scheme Code;ISIN;ISIN;Scheme Name;Plan;Option;NAV;Date\n" +
                "111111;INF846K01WO1;-;Plan A;Direct;Growth;31.0000;24-Dec-2026\n" +
                "222222;INF846K01WO1;-;Plan B;Direct;Growth;32.0000;24-Dec-2026\n"
            val written2 = mutableListOf<PriceEntity>()
            val backfills2 =
                mutableMapOf<UUID, InstrumentIdentifierBackfill>()
            refresher(
                Fetcher { FetchResponse(200, freshFirst.toByteArray()) },
                written2, backfills = backfills2,
            ).refresh(listOf(fund), FeedConsent().grant(now))
            assertEquals(BigDecimal("31.0000"), written2.single().price)
            assertEquals("111111", backfills2[fund.id]?.schemeCode)
        }

    @Test
    fun `bse backfilled symbol carries bse provenance into yahoo bo`() =
        runBlocking {
            val bseOnly = Instrument(
                assetClass = AssetClass.EQUITY,
                name = "BSE Only Co",
                symbol = "",
                isin = "INE000A01001",
            )
            // BSE row is stale (10 Dec), so Yahoo fallback still runs
            // and must ask .BO first for the BSE-proved symbol.
            val bseCsv =
                "TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs,ClsPric,PrvsClsgPric\n" +
                    "2026-12-10,500001,INE000A01001,BSEONLY,BSE Only Co,A,250.50,245.00\n"
            val d24 = LocalDate.of(2026, 12, 24)
                .atStartOfDay(java.time.ZoneId.of("Asia/Kolkata"))
                .toEpochSecond()
            val yahooBody = """{"chart":{"result":[{"meta":
                {"symbol":"BSEONLY.BO","currency":"INR",
                "exchangeTimezoneName":"Asia/Kolkata"},
                "timestamp":[$d24],
                "indicators":{"quote":[{"close":[255.0]}]}}],
                "error":null}}"""
            val urls = mutableListOf<String>()
            val written = mutableListOf<PriceEntity>()
            val backfills =
                mutableMapOf<UUID, InstrumentIdentifierBackfill>()
            refresher(
                Fetcher { url ->
                    urls += url
                    when {
                        url.contains("nsearchives") ->
                            FetchResponse(200, nseZipFor(dateInUrl(url)))
                        url.contains("bseindia") ->
                            FetchResponse(200, bseCsv.toByteArray())
                        else -> FetchResponse(200, yahooBody.toByteArray())
                    }
                },
                written, backfills = backfills,
            ).refresh(listOf(bseOnly), FeedConsent().grant(now))
            assertEquals("BSEONLY", backfills[bseOnly.id]?.symbol)
            assertEquals("BSE", backfills[bseOnly.id]?.symbolExchange)
            val yahooUrls = urls.filter { it.contains("yahoo") }
            assertTrue(
                yahooUrls.first().contains("BSEONLY.BO"),
                yahooUrls.toString(),
            )
            assertTrue(
                written.any { it.source == FeedSource.YAHOO_CHART.name },
            )
        }

    @Test
    fun `import pass prices sold-out history, counts stay honest`() =
        runBlocking {
            val held = Instrument(
                assetClass = AssetClass.MUTUAL_FUND,
                name = "Held Fund",
                isin = "INF846K01WO1",
                schemeCode = "135762",
            )
            val sold = Instrument(
                assetClass = AssetClass.MUTUAL_FUND,
                name = "Sold Fund",
                isin = "INF999K01ZZ9",
                schemeCode = "999999",
            )
            val amfi = "Scheme Code;ISIN;ISIN;Scheme Name;Plan;Option;NAV;Date\n" +
                "135762;INF846K01WO1;-;Held Fund;Direct;Growth;31.0000;24-Dec-2026\n" +
                "999999;INF999K01ZZ9;-;Sold Fund;Direct;Growth;20.0000;24-Dec-2026\n"
            val mfapi = """{"meta":{"scheme_code":999999,
                "scheme_name":"Sold Fund"},
                "data":[{"date":"24-12-2026","nav":"20.00000"},
                {"date":"23-12-2026","nav":"19.50000"},
                {"date":"22-12-2026","nav":"19.00000"}],
                "status":"SUCCESS"}"""
            val written = mutableListOf<PriceEntity>()
            val result = refresher(
                Fetcher { url ->
                    if (url.contains("mfapi")) {
                        FetchResponse(200, mfapi.toByteArray())
                    } else {
                        FetchResponse(200, amfi.toByteArray())
                    }
                },
                written,
                existingPriceDates = emptyMap(),
                context = PriceRefreshContext(
                    heldIds = setOf(held.id),
                    importTriggered = true,
                ),
            ).refresh(listOf(held, sold), FeedConsent().grant(now))
            // Sold-out history fetched despite AMFI latest pricing it.
            assertEquals(
                3,
                written.count {
                    it.instrumentId == sold.id &&
                        it.source == FeedSource.MFAPI_HISTORY.name
                },
            )
            assertEquals(1, result.updatedInstruments)
            assertEquals(1, result.historyUpdatedInstruments)
            assertEquals(0, result.unmatchedInstruments)
            assertTrue(result.message.contains("sold-out"), result.message)
        }

    @Test
    fun `all sources off says feeds off, zero network`() = runBlocking {
        var calls = 0
        val fund = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Fund",
            schemeCode = "135762",
        )
        val consent = FeedConsent(
            state = com.homefolio.feeds.ConsentState.GRANTED,
            decidedAt = now,
            toggles = FeedSource.entries.associateWith { false },
        )
        val result = refresher(
            Fetcher { calls++; FetchResponse(200, ByteArray(0)) },
            mutableListOf(),
        ).refresh(listOf(fund, stock), consent)
        assertEquals(0, calls)
        assertTrue(result.feedsOff)
        assertTrue(result.message.contains("feeds are off"), result.message)
        assertEquals(2, result.unmatchedInstruments)
    }

    @Test
    fun `benchmark future dated nav is a failure, nothing written`() =
        runBlocking {
            val body = """{"meta":{"scheme_code":120716,
                "scheme_name":"UTI Nifty 50 Index Fund"},
                "data":[{"date":"27-12-2026","nav":"100.00000"},
                {"date":"24-12-2026","nav":"99.00000"}],
                "status":"SUCCESS"}"""
            val written = mutableListOf<PriceEntity>()
            val result = refresher(
                Fetcher { FetchResponse(200, body.toByteArray()) },
                written, fetchBenchmark = true,
            ).refresh(emptyList(), FeedConsent().grant(now))
            assertTrue(
                FeedSource.BENCHMARK_NIFTY50 in result.sourcesFailed,
                result.toString(),
            )
            assertTrue(written.isEmpty())
        }

    @Test
    fun `lookup order rotates never attempted then oldest`() = runBlocking {
        fun fund(code: String) = Instrument(
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Fund $code",
            schemeCode = code,
        )
        val recent = fund("111111")
        val old = fund("222222")
        val never = fund("333333")
        val urls = mutableListOf<String>()
        refresher(
            Fetcher { url ->
                urls += url
                if (url.contains("amfiindia")) {
                    FetchResponse(
                        200,
                        "Scheme Code;ISIN;ISIN;Scheme Name;Plan;Option;NAV;Date\n"
                            .toByteArray(),
                    )
                } else {
                    val code = Regex("""/mf/(\d+)""").find(url)!!
                        .groupValues[1]
                    FetchResponse(
                        200,
                        """{"meta":{"scheme_code":$code,
                        "scheme_name":"Fund"},
                        "data":[{"date":"24-12-2026","nav":"10.00000"}],
                        "status":"SUCCESS"}""".toByteArray(),
                    )
                }
            },
            mutableListOf(),
            context = PriceRefreshContext(
                feedState = FeedStateSnapshot(
                    mfapiAttemptedAt = mapOf(
                        recent.id to now,
                        old.id to now.minusSeconds(86_400),
                    ),
                ),
            ),
        ).refresh(
            listOf(recent, old, never), FeedConsent().grant(now),
        )
        val mfapiUrls = urls.filter { it.contains("mfapi") }
        assertTrue(mfapiUrls[0].contains("333333"), mfapiUrls.toString())
        assertTrue(mfapiUrls[1].contains("222222"), mfapiUrls.toString())
        assertTrue(mfapiUrls[2].contains("111111"), mfapiUrls.toString())
    }

    @Test
    fun `fresh stored price is matched even when source fails`() =
        runBlocking {
            val fund = Instrument(
                assetClass = AssetClass.MUTUAL_FUND,
                name = "Fund",
                schemeCode = "135762",
            )
            val consent = FeedConsent().grant(now)
                .withToggle(FeedSource.MFAPI_HISTORY, false)
            val result = refresher(
                Fetcher { FetchResponse(500, ByteArray(0)) },
                mutableListOf(),
                existingPriceDates = mapOf(
                    fund.id to setOf(LocalDate.of(2026, 12, 24)),
                ),
                context = PriceRefreshContext(
                    existingBySource = mapOf(
                        fund.id to mapOf(
                            FeedSource.AMFI_NAV to
                                setOf(LocalDate.of(2026, 12, 24)),
                        ),
                    ),
                ),
            ).refresh(listOf(fund), consent)
            assertEquals(0, result.updatedInstruments)
            assertEquals(0, result.unmatchedInstruments)
            assertEquals(
                1,
                result.perSource[FeedSource.AMFI_NAV]?.matched,
            )
            assertFalse(result.message.contains("no matching price"))
        }

    @Test
    fun `yahoo prev close is stored on the latest row`() = runBlocking {
        fun epoch(date: LocalDate) = date
            .atStartOfDay(java.time.ZoneId.of("Asia/Kolkata"))
            .toEpochSecond()
        val body = """{"chart":{"result":[{"meta":
            {"symbol":"RELIANCE.NS","currency":"INR",
            "exchangeTimezoneName":"Asia/Kolkata"},
            "timestamp":[${epoch(LocalDate.of(2026, 12, 23))},
            ${epoch(LocalDate.of(2026, 12, 24))}],
            "indicators":{"quote":[{"close":[1495.0,1510.5]}]}}],
            "error":null}}"""
        val written = mutableListOf<PriceEntity>()
        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.NSE_BHAVCOPY, false)
            .withToggle(FeedSource.BSE_BHAVCOPY, false)
        refresher(
            Fetcher { FetchResponse(200, body.toByteArray()) },
            written,
        ).refresh(listOf(stock), consent)
        val latest = written.maxByOrNull { it.asOf }!!
        assertEquals(BigDecimal("1510.5"), latest.price)
        assertEquals(BigDecimal("1495.0"), latest.prevClose)
    }

    @Test
    fun `refresh queue holds exactly one rerun and dedups grant race`() {
        val queue = PriceRefreshQueue()
        queue.activeDedupKey = "grant-or-app-open"
        // App-open ask covered by the running grant pass.
        assertFalse(queue.requestWhileRunning(false, "grant-or-app-open"))
        assertFalse(queue.pending)
        // Manual + import asks collapse into one queued rerun,
        // upgraded to import-triggered.
        assertTrue(queue.requestWhileRunning(false, null))
        assertTrue(queue.requestWhileRunning(true, null))
        assertTrue(queue.requestWhileRunning(false, null))
        val queued = queue.takePending()
        assertEquals(true, queued?.first)
        assertEquals(null, queued?.second)
        assertFalse(queue.pending)
        assertEquals(null, queue.takePending())
    }
}
