package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Gateway + guard behaviour for feeds round 2 (synthetic only). */
class Feeds2GatewayTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 30)

    private fun gateway(
        enabled: Set<FeedSource>,
        body: ByteArray,
        log: RequestLog = RequestLog(),
    ): FeedGateway = FeedGateway(
        fetcher = { FetchResponse(200, body) },
        consent = {
            FeedConsent(
                ConsentState.GRANTED, Instant.now(),
                FeedSource.entries.associateWith { it in enabled },
            )
        },
        log = log,
    )

    @Test
    fun `new sources are off by default after consent`() {
        val consent = FeedConsent(ConsentState.GRANTED, Instant.now())
        assertFalse(consent.canFetch(FeedSource.FUND_COSTS))
        assertFalse(consent.canFetch(FeedSource.SBI_FX))
        assertFalse(consent.canFetch(FeedSource.NSE_CORPORATE_ACTIONS))
    }

    @Test
    fun `fund costs gateway parses gzip and guards refuse short files`() {
        val csv = "scheme_code,isin,isin2,ter_date,ter_regular,ter_direct,source\n" +
            "100001,INF000A01001,,2026-12-01,1.50,0.50,MF\n"
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(csv.toByteArray()) }
        }.toByteArray()
        val rows = gateway(setOf(FeedSource.FUND_COSTS), gz).fundCosts(today)
        assertEquals(1, rows.size)
        assertEquals("1.50", rows.single().terRegular)
        // Oracle MIN_SCHEMES guard: one scheme is a damaged file.
        assertThrows<IllegalArgumentException> {
            FundCosts.validateReplacement(rows, saved = 0, savedWithRatios = 0)
        }
        assertThrows<SourceDisabledException> {
            gateway(emptySet(), gz).fundCosts(today)
        }
    }

    @Test
    fun `sbi fx gateway and archive guards`() {
        val csv = "DATE,TT BUY\n2026-12-26,89.40\n"
        val parsed = gateway(setOf(FeedSource.SBI_FX), csv.toByteArray())
            .sbiFxRates(today)
        assertEquals(BigDecimal("89.40"), parsed.values.single().first)
        assertThrows<IllegalArgumentException> {
            FxRates.validateArchiveReplacement(
                parsed,
                savedDates = setOf(
                    LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26),
                ),
                bundledDates = emptySet(),
            )
        }
    }

    @Test
    fun `nse corporate actions gateway extracts bc facts`() {
        val bc = "SYMBOL,SERIES,EX_DT,RECORD_DT,PURPOSE\n" +
            "ACME,EQ,10/01/2026,10/01/2026,BONUS 1:1\n" +
            "GAMMA,EQ,2026-01-15,2026-01-15,INTDIV - RS 3 PER SH\n"
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("bc050126.csv"))
                zip.write(bc.toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val day = gateway(setOf(FeedSource.NSE_CORPORATE_ACTIONS), zipBytes)
            .nseCorporateActions(LocalDate.of(2026, 1, 5))
        assertEquals("bc050126.csv", day.sourceFile)
        assertEquals(1, day.structural.size)
        assertEquals("bonus", day.structural.single().eventCategory)
        assertEquals(1, day.dividends.size)
        assertTrue(
            Endpoints.nsePrZip(LocalDate.of(2026, 1, 5))
                .endsWith("/PR050126.zip"),
        )
    }

    @Test
    fun `benchmark tri keep rule and mf matching candidates`() {
        assertTrue(
            BenchmarkFeed.keepTriInsteadOfYahoo(
                LocalDate.of(2026, 12, 24), today,
            ),
        )
        assertFalse(
            BenchmarkFeed.keepTriInsteadOfYahoo(
                LocalDate.of(2026, 12, 20), today,
            ),
        )
        val matched = MfPortfolioMatching.candidateSchemeIds(
            held = listOf(
                MfPortfolioMatching.HeldScheme(
                    "h1", null, null,
                    "Acme Bluechip Fund - Direct Plan - Growth", "Acme",
                ),
            ),
            external = listOf(
                MfPortfolioMatching.ExternalScheme(
                    "e1", "Acme Bluechip Fund", "Acme",
                ),
                MfPortfolioMatching.ExternalScheme(
                    "e2", "Beta Debt Fund", "Beta",
                ),
            ),
            isinMap = emptyMap(),
            amfiMap = emptyMap(),
        )
        assertEquals(listOf("e1"), matched["h1"])
    }
}
