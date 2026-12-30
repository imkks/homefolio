package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorksheetHarvestIncomeTest {

    @Test fun `schedule 112A row and CSV with grandfathering`() {
        val lot = equityLot(
            id = "gf", acquired = "2017-01-01", sold = "2025-09-10",
            cost = "3000", sale = "7000", quantity = "100", fmv31Jan2018PerUnit = "50",
        )
        val ws = Schedule112A.worksheet(listOf(lot), FiscalYear(2025))
        assertEquals(1, ws.rows.size)
        val r = ws.rows.single()
        assertTrue(r.acquiredOnOrBefore31Jan2018)
        assertTrue(r.transferredOnOrAfter23Jul2024)
        assertMoney("5000", r.totalFmv31Jan2018)
        assertMoney("5000", r.lowerOfSaleValueAndFmv)
        assertMoney("5000", r.costToBeTaken)
        assertMoney("2000", r.balanceGain)
        assertMoney("2000", ws.totalBalanceGain)

        val csv = ws.toCsv()
        assertTrue(csv.contains("# Estimate only"))
        assertTrue(csv.contains("acquired_on_or_before_31jan2018"))
        assertTrue(csv.contains("INE000A01001"))
        assertTrue(csv.contains("2000.00"))
        // Without disclaimer comment, first line is the header.
        assertTrue(ws.toCsv(includeDisclaimerComment = false)
            .startsWith("acquired_on_or_before_31jan2018"))
    }

    @Test fun `schedule 112A excludes short term and flags unknown FMV`() {
        val st = equityLot(id = "st", acquired = "2025-01-10", sold = "2025-09-10")
        val noFmv = equityLot(id = "nofmv", acquired = "2017-01-01", sold = "2025-09-10",
            cost = "3000", sale = "7000")
        val ws = Schedule112A.worksheet(listOf(st, noFmv), FiscalYear(2025))
        // ST lot is not a 112A row at all; pre-2018 lot without FMV is
        // eligible by class but its balance is unknown.
        assertEquals(1, ws.rows.size)
        assertEquals(null, ws.rows.single().balanceGain)
        assertEquals(null, ws.totalBalanceGain)
    }

    @Test fun `schedule 112A holding from uses paisa gain and CSV noise-strips`() {
        // Acquired pre-2018, split after Jan 2018. Oracle
        // lot_is_gain paisa-rounds each term first
        // (to_paisa(sale) - to_paisa(sell_costs) - to_paisa(cost)),
        // so sale 100.004 vs cost 100 is break-even to the paisa:
        // holding runs from acquisition, tag stays "on or before".
        // (Fixture corrected to the oracle: cost 100.004 / sale
        // 100.008 is a paisa gain per-term — 100.01 - 100.00 — not
        // the break-even its raw 0.004 difference suggested.)
        val breakEven = equityLot(
            id = "be", acquired = "2017-01-01", sold = "2025-09-10",
            cost = "100", sale = "100.004",
        ).copy(splitDate = d("2019-06-01"))
        val ws = Schedule112A.worksheet(listOf(breakEven), FiscalYear(2025))
        assertTrue(ws.rows.single().acquiredOnOrBefore31Jan2018)

        // A paisa gain counts from the split date: tag flips.
        val gain = breakEven.copy(saleConsiderationTotal = bd("100.01"))
        val wsGain = Schedule112A.worksheet(listOf(gain), FiscalYear(2025))
        assertEquals(false, wsGain.rows.single().acquiredOnOrBefore31Jan2018)

        // num() noise-strips like oracle to_paisa.
        val noisy = equityLot(
            id = "noise", acquired = "2022-01-10", sold = "2025-09-10",
            cost = "50", sale = "100.0049999999999",
        )
        val csv = Schedule112A.worksheet(listOf(noisy), FiscalYear(2025)).toCsv()
        assertTrue(csv.contains("100.01"), csv)
    }

    @Test fun `harvesting uses remaining headroom only`() {
        // Already realised LT gain 75,000 in FY 2026-27 -> headroom 50,000.
        val realised = listOf(
            equityLot(id = "done", acquired = "2023-01-10", sold = "2026-09-10",
                cost = "400000", sale = "475000")
        )
        val open = listOf(
            OpenLot(
                id = "winner", assetClass = AssetClass.LISTED_EQUITY, name = "Winner",
                quantity = bd("100"), acquisitionDate = d("2023-01-10"),
                costTotal = bd("200000"), currentValueTotal = bd("280000"), // gain 80,000
                sttPaidOnAcquisition = true,
            ),
            OpenLot(
                id = "loser", assetClass = AssetClass.LISTED_EQUITY, name = "Loser",
                quantity = bd("50"), acquisitionDate = d("2026-01-10"),
                costTotal = bd("100000"), currentValueTotal = bd("70000"), // ST loss 30,000
                sttPaidOnAcquisition = true,
            ),
            OpenLot(
                id = "mystery", assetClass = AssetClass.LISTED_EQUITY, name = "Mystery",
                acquisitionDate = d("2023-01-10"), costTotal = null,
                currentValueTotal = bd("999999"), sttPaidOnAcquisition = true,
            ),
        )
        val report = Harvesting.analyse(open, realised, asOf = d("2026-12-01"))
        assertMoney("50000", report.exemptionHeadroom)
        val c = report.gainCandidates.single()
        assertEquals("winner", c.lotId)
        assertMoney("80000", c.unrealisedGain)
        assertMoney("50000", c.suggestedHarvestGain)
        assertMoney("0.625", c.fractionOfLot)
        assertMoney("62.5", c.suggestedQuantity)
        assertMoney("0", c.estimatedTaxOnSuggestedHarvest)

        val loss = report.lossCandidates.single()
        assertEquals("loser", loss.lotId)
        assertEquals(Term.SHORT, loss.term)
        assertMoney("6000", loss.maxPotentialSaving) // 30,000 x 20% if offsetting STCG
        assertEquals(listOf("mystery"), report.excludedLotIdsWithReasons.map { it.first })
        assertTrue(report.disclaimer.contains("Estimate only"))
    }

    @Test fun `no headroom means no gain harvesting candidates`() {
        val realised = listOf(
            equityLot(id = "done", acquired = "2023-01-10", sold = "2026-09-10",
                cost = "400000", sale = "600000") // gain 2,00,000 > exemption
        )
        val open = listOf(
            OpenLot(
                id = "winner", assetClass = AssetClass.LISTED_EQUITY, name = "Winner",
                acquisitionDate = d("2023-01-10"), costTotal = bd("200000"),
                currentValueTotal = bd("280000"), sttPaidOnAcquisition = true,
            )
        )
        val report = Harvesting.analyse(open, realised, asOf = d("2026-12-01"))
        assertMoney("0", report.exemptionHeadroom)
        assertTrue(report.gainCandidates.isEmpty())
    }

    @Test fun `becoming long term soon is surfaced`() {
        val open = listOf(
            OpenLot(
                id = "almost", assetClass = AssetClass.LISTED_EQUITY, name = "Almost",
                acquisitionDate = d("2025-12-20"), costTotal = bd("100000"),
                currentValueTotal = bd("150000"), sttPaidOnAcquisition = true,
            )
        )
        val report = Harvesting.analyse(open, emptyList(), asOf = d("2026-12-01"))
        val b = report.becomingLongTermSoon.single()
        assertEquals(d("2026-12-21"), b.longTermFrom)
        assertEquals(20L, b.daysUntilLongTerm)
    }

    @Test fun `dividends and interest FY summary`() {
        val events = listOf(
            IncomeEvent("1", d("2025-08-01"), IncomeKind.DIVIDEND_EQUITY, bd("10000"), bd("1000")),
            IncomeEvent("2", d("2025-09-01"), IncomeKind.FD_INTEREST, bd("40000"), bd("4000")),
            IncomeEvent("3", d("2025-10-01"), IncomeKind.SGB_INTEREST, bd("2500")),
            IncomeEvent("4", d("2026-03-31"), IncomeKind.PPF_INTEREST, bd("71000")),
            IncomeEvent("5", d("2026-03-31"), IncomeKind.EPF_INTEREST, bd("82500")),
            IncomeEvent("6", d("2025-11-01"), IncomeKind.MF_IDCW, null), // unknown amount
            IncomeEvent("7", d("2024-08-01"), IncomeKind.DIVIDEND_EQUITY, bd("99999")), // other FY
        )
        val s = IncomeSummariser.summarise(events, FiscalYear(2025))
        assertMoney("52500", s.slabTaxableTotal) // 10,000 + 40,000 + 2,500
        assertMoney("71000", s.exemptTotal)
        assertMoney("82500", s.conditionalTotal)
        assertEquals(1, s.unknownAmountCount)
        assertMoney("5000", s.tdsTotal)
        assertMoney("10000", s.totalsByKind[IncomeKind.DIVIDEND_EQUITY])
    }

    @Test fun `harvesting handles exact breakeven long term equity lot without dividing by zero`() {
        val open = listOf(
            OpenLot(
                id = "flat", assetClass = AssetClass.LISTED_EQUITY, name = "Flat Stock",
                quantity = bd("10"), acquisitionDate = d("2023-01-10"),
                costTotal = bd("50000"), currentValueTotal = bd("50000"),
                sttPaidOnAcquisition = true,
            ),
        )
        val report = Harvesting.analyse(open, emptyList(), asOf = d("2026-12-01"))
        assertTrue(report.gainCandidates.isEmpty())
        assertTrue(report.lossCandidates.isEmpty())
    }

    @Test fun `schedule 112A includes allocation-derived equity mutual funds`() {
        val lot = RealisedLot(
            id = "derived-eq-mf",
            assetClass = AssetClass.MF_OTHER,
            name = "Dynamic Equity Fund",
            isin = "INF000A01001",
            quantity = bd("100"),
            acquisitionDate = d("2023-01-01"),
            costTotal = bd("10000"),
            saleDate = d("2025-09-10"),
            saleConsiderationTotal = bd("15000"),
            sttPaidOnTransfer = true,
            fundEquityPct = bd("70"),
        )
        val ws = Schedule112A.worksheet(listOf(lot), FiscalYear(2025))
        assertEquals(1, ws.rows.size)
        assertMoney("5000", ws.rows.single().balanceGain)
        assertMoney("5000", ws.totalBalanceGain)
    }

    @Test fun `worksheet csv keeps unit precision and total is null when lots excluded`() {
        val lot = equityLot(id = "units", quantity = "123.456", cost = "10000", sale = "15000")
        val ws = Schedule112A.worksheet(listOf(lot), FiscalYear(2025))
        assertTrue(ws.toCsv().contains("123.456"))
        assertMoney("5000", ws.totalBalanceGain)

        val unknownStt = equityLot(id = "nostt", cost = "10000", sale = "15000")
            .copy(sttPaidOnTransfer = null)
        val withExcluded = Schedule112A.worksheet(listOf(lot, unknownStt), FiscalYear(2025))
        assertEquals(1, withExcluded.rows.size)
        assertEquals(1, withExcluded.excludedLotIdsWithReasons.size)
        // A partial sum must not pose as the worksheet total.
        assertEquals(null, withExcluded.totalBalanceGain)
    }

    @Test fun `pre april 2020 dividends exempt with 115BBDA excess`() {
        val events = listOf(
            IncomeEvent("1", d("2019-08-01"), IncomeKind.DIVIDEND_EQUITY, bd("900000"), payerDomestic = true),
            IncomeEvent("2", d("2019-11-01"), IncomeKind.DIVIDEND_EQUITY, bd("300000"), payerDomestic = true),
            IncomeEvent("3", d("2019-09-01"), IncomeKind.MF_IDCW, bd("50000"), payerDomestic = true),
            IncomeEvent("4", d("2020-03-31"), IncomeKind.FD_INTEREST, bd("40000")),
        )
        val s = IncomeSummariser.summarise(events, FiscalYear(2019))
        assertMoney("40000", s.slabTaxableTotal) // interest only
        assertMoney("1050000", s.exemptTotal) // 10,00,000 dividend + 50,000 IDCW
        assertMoney("200000", s.specialRateTaxableTotal) // above Rs 10 lakh
        assertMoney("20000", s.specialRateTax) // 10% on the excess
        // On/after 1 Apr 2020 the same dividend is slab income.
        val after = IncomeSummariser.summarise(
            listOf(IncomeEvent("5", d("2020-04-01"), IncomeKind.DIVIDEND_EQUITY, bd("10000"))),
            FiscalYear(2020),
        )
        assertMoney("10000", after.slabTaxableTotal)
        assertMoney("0", after.exemptTotal)
    }

    @Test fun `harvesting headroom includes unused realised losses`() {
        // Realised LT loss 2,00,000 this FY: headroom is loss + exemption.
        val realised = listOf(
            equityLot(id = "loss", acquired = "2023-01-10", sold = "2026-09-10",
                cost = "600000", sale = "400000")
        )
        val open = listOf(
            OpenLot(
                id = "winner", assetClass = AssetClass.LISTED_EQUITY, name = "Winner",
                quantity = bd("100"), acquisitionDate = d("2023-01-10"),
                costTotal = bd("200000"), currentValueTotal = bd("500000"),
                sttPaidOnAcquisition = true,
            )
        )
        val report = Harvesting.analyse(open, realised, asOf = d("2026-12-01"))
        assertMoney("325000", report.exemptionHeadroom)
        assertMoney("300000", report.gainCandidates.single().suggestedHarvestGain)
    }
}
