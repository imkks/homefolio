package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewFeedsTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 28)

    @Test
    fun `bse bhavcopy parses udiff, skips future and bad rows`() {
        val csv = """
            TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs,ClsPric,PrvsClsgPric
            2026-12-24,500325,INE002A01018,RELIANCE,Reliance Industries,A,1228.80,1210.00
            2026-12-29,500325,INE002A01018,RELIANCE,Reliance Industries,A,1300.00,1228.80
            2026-12-24,999999,NOTANISIN,XXX,Bad Co,A,10.00,9.00
            2026-12-24,500001,INE467B01029,TCS,Tata Consultancy,B,0,3000.00
        """.trimIndent()
        val result = BseBhavcopyParser.parseCsv(csv, today)
        assertEquals(1, result.items.size)
        assertEquals(3, result.skippedLines)
        val row = result.items.single()
        assertEquals("500325", row.scripCode)
        assertEquals(BigDecimal("1228.80"), row.closePrice)
        assertEquals(FeedSource.BSE_BHAVCOPY, row.toPricePoint(Instant.now()).source)
    }

    @Test
    fun `bse bhavcopy missing columns fail loudly`() {
        assertThrows<IllegalArgumentException> {
            BseBhavcopyParser.parseCsv("TradDt,ISIN\n2026-12-24,INE002A01018", today)
        }
    }

    private fun npsZip(body: String, name: String = "NAV_File_24122026.out"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(body.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun `nps nav zip parses strict six-column rows`() {
        val body = "12/24/2026,PFM001,SBI Pension Funds,SM001001," +
            "SBI Pension Fund Scheme E Tier I,45.1234\n" +
            "12/24/2026,PFM001,SBI Pension Funds,SM001002," +
            "SBI Pension Fund Scheme C Tier I,30.5000\n"
        val rows = NpsNavParser.parseZip(
            npsZip(body), expectedDate = LocalDate.of(2026, 12, 24), today = today,
        )
        assertEquals(2, rows.size)
        assertEquals("SM001001", rows.first().schemeCode)
        assertEquals(BigDecimal("45.1234"), rows.first().nav)
    }

    @Test
    fun `nps nav refuses whole file on any bad row`() {
        val badNav = "12/24/2026,PFM001,SBI,SM001001,Scheme E,not-a-number\n"
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(npsZip(badNav), today = today)
        }
        val wrongDate = "12/23/2026,PFM001,SBI,SM001001,Scheme E,45.0\n"
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(
                npsZip(wrongDate),
                expectedDate = LocalDate.of(2026, 12, 24), today = today,
            )
        }
        val conflicting = "12/24/2026,PFM001,SBI,SM001001,Scheme E,45.0\n" +
            "12/24/2026,PFM001,SBI,SM001001,Scheme E,46.0\n"
        assertThrows<IllegalArgumentException> {
            NpsNavParser.parseZip(npsZip(conflicting), today = today)
        }
    }

    @Test
    fun `nps source is opt-in only after consent`() {
        val granted = FeedConsent().grant(Instant.now())
        assertFalse(granted.canFetch(FeedSource.NPS_NAV))
        assertTrue(granted.canFetch(FeedSource.BSE_BHAVCOPY))
        assertFalse(granted.canFetch(FeedSource.EQUITY_METADATA))
        assertTrue(
            granted.withToggle(FeedSource.NPS_NAV, true)
            .withToggle(FeedSource.EQUITY_METADATA, true).canFetch(FeedSource.NPS_NAV),
        )
    }

    @Test
    fun `equity metadata parses, merges first-wins and classifies etfs`() {
        val nifty100 = """
            Company Name,Industry,Symbol,Series,ISIN Code
            Reliance Industries Ltd,Energy,RELIANCE,EQ,INE002A01018
            Tata Consultancy Services Ltd,Information Technology,TCS,EQ,INE467B01029
        """.trimIndent()
        val midcap = """
            Company Name,Industry,Symbol,Series,ISIN Code
            Reliance Industries Ltd,Oil Gas,RELIANCE,EQ,INE002A01018
            Some Mid Co,Healthcare,MIDCO,EQ,INE000A01001
        """.trimIndent()
        val (byIsin, bySymbol) = EquityMetadataFeed.merge(
            listOf(
                EquityMetadataFeed.parseIndexCsv(nifty100) to "Large Cap",
                EquityMetadataFeed.parseIndexCsv(midcap) to "Mid Cap",
            ),
        )
        assertEquals("Energy", byIsin.getValue("INE002A01018").sector)
        assertEquals("Large Cap", byIsin.getValue("INE002A01018").marketCap)
        assertEquals("Mid Cap", bySymbol.getValue("MIDCO").marketCap)

        val bank = EquityMetadataFeed.classifyEtf("Nippon India ETF Bank BeES", "BANKBEES")
        assertEquals("Financial Services", bank.sector)
        assertEquals("Large Cap", bank.marketCap)
        val mid = EquityMetadataFeed.classifyEtf("Motilal Oswal Midcap 150 ETF", "MOM150")
        assertEquals("Mid Cap", mid.marketCap)

        val enriched = EquityMetadataFeed.enrichDisclosureRows(
            listOf(
                MfDisclosureRow(
                    month = "2026-11", holdingIsin = "INE002A01018",
                    holdingName = "Reliance", weightPct = BigDecimal("10"),
                ),
            ),
            byIsin,
        )
        assertEquals("Energy", enriched.single().sector)
        assertEquals("Large Cap", enriched.single().marketCap)
    }

    @Test
    fun `ca ratio matchers`() {
        val split = CaRatios.matchPriceRatio(BigDecimal("1000"), BigDecimal("505"))
        assertEquals(2, split?.num)
        assertEquals(1 to 1, split?.bonusRatio)
        // Ordinary 10% move: no inference.
        assertNull(CaRatios.matchPriceRatio(BigDecimal("1000"), BigDecimal("910")))
        // 5:4 needs corroboration.
        assertNull(CaRatios.matchPriceRatio(BigDecimal("1000"), BigDecimal("800")))
        assertEquals(
            5,
            CaRatios.matchPriceRatio(
                BigDecimal("1000"), BigDecimal("800"), corroboratedNewIsin = true,
            )?.num,
        )
        val unit = CaRatios.matchCleanUnitRatio(BigDecimal("200"), BigDecimal("100"))
        assertEquals("2:1", unit?.label)
        val hint = CaRatios.formatReconcileRatioHint(
            BigDecimal("200"), BigDecimal("100"), unit!!,
        )
        assertTrue(hint.contains("2×"), hint)
    }

    @Test
    fun `gateway validates new bulk sources and rejects smuggled urls`() {
        val consent = FeedConsent().grant(Instant.now())
            .withToggle(FeedSource.NPS_NAV, true)
            .withToggle(FeedSource.EQUITY_METADATA, true)
        val log = RequestLog()
        val gateway = FeedGateway(
            fetcher = Fetcher { url ->
                when {
                    url.contains("bseindia") -> FetchResponse(
                        200,
                        (
                            "TradDt,FinInstrmId,ISIN,TckrSymb,FinInstrmNm,SctySrs," +
                                "ClsPric,PrvsClsgPric\n" +
                                "2026-12-24,500325,INE002A01018,RELIANCE,Reliance,A,1228.80,1210.00"
                            ).toByteArray(),
                    )
                    url.contains("indices") -> FetchResponse(
                        200,
                        (
                            "Company Name,Industry,Symbol,Series,ISIN Code\n" +
                                "Reliance,Energy,RELIANCE,EQ,INE002A01018"
                            ).toByteArray(),
                    )
                    else -> FetchResponse(404, ByteArray(0))
                }
            },
            consent = { consent },
            log = log,
            rateLimit = RateLimitPolicy(minIntervalPerSource = java.time.Duration.ZERO),
        )
        assertEquals(1, gateway.bseEquityCloses(LocalDate.of(2026, 12, 24), today).items.size)
        assertEquals(1, gateway.equityMetadata("ind_nifty100list.csv").size)
        // A per-holding identifier under a bulk source is a programmer error.
        assertThrows<IllegalArgumentException> {
            gateway.fetch(
                FeedSource.BSE_BHAVCOPY, RequestPurpose.EQUITY_CLOSE_BULK,
                Endpoints.bseBhavcopyCsv(today),
                listOf(SentIdentifier.Symbol("RELIANCE")),
            )
        }
        assertThrows<IllegalArgumentException> {
            Endpoints.equityMetadataCsv("../../etc/passwd")
        }
        assertTrue(log.all().all { it.identifiersSent == listOf(SentIdentifier.NoneBulk) })
    }
}
