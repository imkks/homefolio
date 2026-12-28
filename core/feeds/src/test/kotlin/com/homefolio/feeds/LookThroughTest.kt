package com.homefolio.feeds

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookThroughTest {
    private val asOf: LocalDate = LocalDate.of(2026, 12, 28)

    private fun bd(s: String) = BigDecimal(s)

    private fun equity(id: String, isin: String?, value: String?) = LookThroughHolding(
        id = id, name = "Stock $id", isin = isin, kind = LookThroughKind.EQUITY,
        marketValue = value?.let { bd(it) }, sector = "Energy", marketCap = "Large Cap",
    )

    private fun fund(
        id: String,
        value: String?,
        category: String? = "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)",
        name: String = "Fund $id Direct Plan Growth",
    ) = LookThroughHolding(
        id = id, name = name, isin = "INF000K01AA1", kind = LookThroughKind.MUTUAL_FUND,
        marketValue = value?.let { bd(it) }, amfiCategory = category,
    )

    private fun row(
        isin: String?,
        name: String,
        weight: String,
        month: String = "2026-11",
        section: String = "Equity",
        sector: String? = "Financial Services",
        cap: String? = "Large Cap",
    ) = MfDisclosureRow(
        month = month, holdingIsin = isin, holdingName = name,
        weightPct = bd(weight), section = section, sector = sector,
        marketCap = cap, source = "test",
    )

    @Test
    fun `direct share and fund combine by ISIN, sector and cap aggregate`() {
        val report = computeLookThrough(
            holdings = listOf(
                equity("e1", "INE002A01018", "10000"),
                fund("f1", "20000"),
            ),
            disclosures = mapOf(
                "f1" to listOf(
                    row("INE002A01018", "Reliance Industries", "50"),
                    row("INE467B01029", "TCS", "30", sector = "IT", cap = "Large Cap"),
                    row(null, "Cash and receivables", "20", section = "Cash", sector = null, cap = null),
                ),
            ),
            asOf = asOf,
        )
        assertEquals(bd("30000.00"), report.totalValue)
        assertEquals(bd("100.0"), report.coveragePct)
        val reliance = report.underlyingStocks.first { it.isin == "INE002A01018" }
        assertEquals(bd("10000.00"), reliance.directValue)
        assertEquals(bd("10000.00"), reliance.fundValue)
        assertEquals(bd("20000.00"), reliance.totalValue)
        assertEquals(listOf("Fund f1 Direct Plan Growth"), reliance.viaNames)
        // Company exposure excludes the 20% cash slice (4000).
        assertEquals(bd("4000.00"), report.notInSharesValue)
        assertEquals(bd("76.9"), reliance.totalPct) // 20000 / 26000
        assertEquals("Energy", report.sectorAllocation.first().label)
        assertEquals("Large Cap", report.marketCapAllocation.first().label)
        assertEquals(bd("100.0"), report.top10ConcentrationPct)
        assertTrue(report.effectiveStocks != null)
        val fundRow = report.funds.single()
        assertEquals(FundCoverageStatus.COVERED, fundRow.status)
        assertEquals(2, fundRow.stocksCount)
    }

    @Test
    fun `partial disclosure covers only listed weight, unidentified is uncovered`() {
        val report = computeLookThrough(
            holdings = listOf(fund("f1", "10000")),
            disclosures = mapOf(
                "f1" to listOf(
                    row("INE002A01018", "Reliance", "40"),
                    row(null, "Mystery row", "10", section = ""),
                ),
            ),
            asOf = asOf,
        )
        val fundRow = report.funds.single()
        assertEquals(FundCoverageStatus.PARTIAL, fundRow.status)
        assertEquals(bd("4000.00"), fundRow.coveredValue)
        assertEquals(bd("6000.00"), fundRow.uncoveredValue)
        assertEquals(bd("40.0"), report.coveragePct)
        assertEquals(UncoveredReason.PARTIAL_DISCLOSURE, report.uncoveredHoldings.single().reason)
    }

    @Test
    fun `no disclosure, stale, invalid and unknown class are uncovered with reasons`() {
        val stale = computeLookThrough(
            listOf(fund("f1", "1000")),
            mapOf("f1" to listOf(row("INE002A01018", "R", "100", month = "2026-08"))),
            asOf,
        )
        assertEquals(UncoveredReason.DISCLOSURE_STALE, stale.funds.single().reason)

        val invalid = computeLookThrough(
            listOf(fund("f1", "1000")),
            mapOf(
                "f1" to listOf(
                    row("INE002A01018", "R", "80"),
                    row("INE467B01029", "T", "40"),
                ),
            ),
            asOf,
        )
        assertEquals(UncoveredReason.DISCLOSURE_INVALID, invalid.funds.single().reason)

        val none = computeLookThrough(listOf(fund("f1", "1000")), emptyMap(), asOf)
        assertEquals(UncoveredReason.NO_DISCLOSURE, none.funds.single().reason)
        assertEquals(bd("0.0"), none.coveragePct)

        val unknown = computeLookThrough(
            listOf(fund("f1", "1000", category = null)), emptyMap(), asOf,
        )
        assertEquals(UncoveredReason.UNKNOWN_CLASS, unknown.funds.single().reason)

        val debt = computeLookThrough(
            listOf(
                fund(
                    "f1", "1000",
                    category = "Open Ended Schemes(Debt Scheme - Liquid Fund)",
                ),
            ),
            emptyMap(), asOf,
        )
        assertEquals(UncoveredReason.NOT_EQUITY, debt.funds.single().reason)
    }

    @Test
    fun `unpriced holding is unknown value and coverage never reads 100`() {
        val report = computeLookThrough(
            listOf(equity("e1", "INE002A01018", "1000"), fund("f1", null)),
            emptyMap(), asOf,
        )
        assertEquals(bd("99.9"), report.coveragePct)
        val unpriced = report.uncoveredHoldings.single()
        assertNull(unpriced.value)
        assertEquals(UncoveredReason.PRICE_MISSING, unpriced.reason)
    }

    @Test
    fun `no-ISIN disclosure rows never merge by name`() {
        val report = computeLookThrough(
            listOf(fund("f1", "10000"), fund("f2", "10000")),
            mapOf(
                "f1" to listOf(row(null, "Acme Ltd", "100")),
                "f2" to listOf(row(null, "Acme Ltd", "100")),
            ),
            asOf,
        )
        assertEquals(2, report.underlyingStocks.size)
        assertTrue(report.underlyingStocks.all { it.noIsin })
    }

    @Test
    fun `overlap is SEBI sum of mins over shares only`() {
        val a = listOf(
            row("INE002A01018", "R", "10"),
            row("INE467B01029", "T", "5"),
            row(null, "Cash", "85", section = "Cash"),
        )
        val b = listOf(
            row("INE002A01018", "R", "7"),
            row("INE467B01029", "T", "9"),
            row("INE040A01034", "H", "84"),
        )
        val (pct, common) = fundOverlap(a, b)
        assertEquals(bd("12.0"), pct)
        assertEquals(2, common)
    }

    @Test
    fun `effective stocks is herfindahl inverse`() {
        assertEquals(
            bd("2.0"),
            effectiveStocks(listOf(bd("0.5"), bd("0.5"))),
        )
        assertNull(effectiveStocks(emptyList()))
    }

    @Test
    fun `latest month wins, future months ignored, one source only`() {
        val rows = listOf(
            row("INE002A01018", "Old", "10", month = "2026-10"),
            row("INE002A01018", "New", "10", month = "2026-11"),
            row("INE002A01018", "Future", "10", month = "2027-01"),
        )
        val latest = latestMonthRows(rows, asOf)
        assertEquals(listOf("New"), latest.map { it.holdingName })
    }

    @Test
    fun `plan audit regular drag capped by TER, unknown plan not guessed`() {
        val holdings = listOf(
            fund("r1", "100000", name = "Alpha Flexi Cap Regular Plan Growth"),
            fund("d1", "50000", name = "Alpha Flexi Cap Direct Plan Growth"),
            fund("u1", "25000", name = "Alpha Flexi Cap Growth"),
            fund("r2", "100000", name = "Beta Regular Growth")
                .copy(terPct = bd("0.40")),
        )
        val audit = planAudit(holdings)
        val byId = audit.associateBy { it.holdingId }
        assertEquals(bd("750.00"), byId.getValue("r1").estimatedAnnualDrag) // 0.75%
        assertNull(byId.getValue("d1").estimatedAnnualDrag)
        assertEquals(PlanType.UNKNOWN, byId.getValue("u1").planType)
        assertNull(byId.getValue("u1").estimatedAnnualDrag)
        assertEquals(bd("400.00"), byId.getValue("r2").estimatedAnnualDrag) // TER cap
        // Regular first.
        assertEquals(PlanType.REGULAR, audit.first().planType)
    }

    @Test
    fun `disclosure classification follows ISIN security type`() {
        assertEquals(
            DisclosureRowKind.SHARE,
            classifyListedRow("INE002A01018", "Reliance", "Equity", bd("5")),
        )
        assertEquals(
            DisclosureRowKind.NOT_SHARE,
            classifyListedRow("INF846K01WO1", "Some Fund", "Equity", bd("5")),
        )
        assertEquals(
            DisclosureRowKind.TRUST,
            classifyListedRow("INE790Z23011", "Trust", "Equity", bd("5")),
        )
        assertEquals(
            DisclosureRowKind.NOT_SHARE,
            classifyListedRow(null, "TREPS", "Equity", bd("5")),
        )
        assertEquals(
            DisclosureRowKind.UNIDENTIFIED,
            classifyListedRow(null, "Mystery", "", bd("5")),
        )
        assertEquals(
            DisclosureRowKind.NOT_SHARE,
            classifyListedRow("INE002A01018", "Short", "Equity", bd("-1")),
        )
        // House code failing the check digit is not a foreign share.
        assertNull(validIsin("IDIA00190068"))
    }

    @Test
    fun `fraction weights scale to percent`() {
        val scaled = scaleDisclosureWeights(
            listOf(
                row("INE002A01018", "R", "0.4"),
                row("INE467B01029", "T", "0.6"),
            ),
        )
        assertEquals(0, bd("40").compareTo(scaled[0].weightPct))
        val untouched = scaleDisclosureWeights(listOf(row("INE002A01018", "R", "40")))
        assertEquals(0, bd("40").compareTo(untouched[0].weightPct))
    }

    @Test
    fun `critique negative disclosure weight is invalid, negative value uncovered`() {
        val report = computeLookThrough(
            holdings = listOf(fund("f1", "10000"), equity("e1", "INE002A01018", "-500")),
            disclosures = mapOf(
                "f1" to listOf(
                    row("INE002A01018", "Reliance", "110"),
                    row("INE467B01029", "TCS", "-10", sector = "IT"),
                ),
            ),
            asOf = asOf,
        )
        assertEquals(FundCoverageStatus.UNCOVERED, report.funds.single().status)
        assertEquals(UncoveredReason.DISCLOSURE_INVALID, report.funds.single().reason)
        assertTrue(report.uncoveredHoldings.any {
            it.holdingId == "e1" && it.reason == UncoveredReason.PRICE_MISSING
        })
        assertEquals(bd("10000.00"), report.totalValue)
    }

}
