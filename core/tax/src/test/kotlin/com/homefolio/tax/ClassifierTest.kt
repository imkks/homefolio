package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClassifierTest {

    @Test fun `exactly 12 months is short, one day more is long`() {
        val short = GainsClassifier.classify(equityLot(acquired = "2024-03-01", sold = "2025-03-01"))
        assertEquals(Term.SHORT, short.term)
        assertMoney("0.20", short.specialRate)
        val long = GainsClassifier.classify(equityLot(acquired = "2024-03-01", sold = "2025-03-02"))
        assertEquals(Term.LONG, long.term)
        assertTrue(long.eligible112A)
        assertMoney("0.125", long.specialRate)
    }

    @Test fun `pre Budget 2024 rates are 15 and 10 percent`() {
        val st = GainsClassifier.classify(equityLot(acquired = "2024-01-10", sold = "2024-07-22"))
        assertMoney("0.15", st.specialRate)
        val lt = GainsClassifier.classify(equityLot(acquired = "2022-01-10", sold = "2024-07-22"))
        assertMoney("0.10", lt.specialRate)
        val ltAfter = GainsClassifier.classify(equityLot(acquired = "2022-01-10", sold = "2024-07-23"))
        assertMoney("0.125", ltAfter.specialRate)
    }

    @Test fun `grandfathering higher-of formula three scenarios`() {
        // Bought 30, FMV 31-Jan-2018 = 50.
        assertMoney("50", Grandfathering.effectiveCostPerUnit(bd("30"), bd("50"), bd("70"))) // gain 20
        assertMoney("40", Grandfathering.effectiveCostPerUnit(bd("30"), bd("50"), bd("40"))) // no gain/loss
        assertMoney("30", Grandfathering.effectiveCostPerUnit(bd("30"), bd("50"), bd("20"))) // real loss 10
        // Actual cost above FMV: actual cost stands.
        assertMoney("120", Grandfathering.effectiveCostPerUnit(bd("120"), bd("100"), bd("150")))
    }

    @Test fun `grandfathered lot gain uses FMV cost`() {
        // 100 shares bought 2017 at 30 (3,000), FMV 50, sold 2025 at 70 (7,000): gain 2,000.
        val c = GainsClassifier.classify(
            equityLot(acquired = "2017-01-01", sold = "2025-09-10",
                cost = "3000", sale = "7000", fmv31Jan2018PerUnit = "50")
        )
        assertMoney("5000", c.effectiveCost)
        assertMoney("2000", c.gain)
        assertTrue(c.grandfatheringApplied)
    }

    @Test fun `pre-2018 lot without FMV has unknown gain, never zero`() {
        val c = GainsClassifier.classify(
            equityLot(acquired = "2017-01-01", sold = "2025-09-10", cost = "3000", sale = "7000")
        )
        assertNull(c.gain)
        assertNull(c.effectiveCost)
    }

    @Test fun `unknown cost or date is unknown, never zero`() {
        assertNull(GainsClassifier.classify(equityLot(cost = null)).gain)
        val noDate = GainsClassifier.classify(equityLot().copy(acquisitionDate = null))
        assertEquals(Term.UNKNOWN, noDate.term)
        assertNull(noDate.gain)
    }

    @Test fun `debt MF bought after 1 Apr 2023 is deemed short term at slab`() {
        val c = GainsClassifier.classify(
            RealisedLot(
                id = "debt1", assetClass = AssetClass.DEBT_MF_SPECIFIED, name = "Debt Fund",
                acquisitionDate = d("2023-06-01"), costTotal = bd("100000"),
                saleDate = d("2026-06-01"), saleConsiderationTotal = bd("130000"),
            )
        )
        assertEquals(Term.DEEMED_SHORT, c.term)
        assertEquals(RateKind.SLAB, c.rateKind)
        assertMoney("30000", c.gain)
    }

    @Test fun `debt MF bought before 1 Apr 2023 can be long term after 24 months`() {
        val c = GainsClassifier.classify(
            RealisedLot(
                id = "debt0", assetClass = AssetClass.DEBT_MF_SPECIFIED, name = "Debt Fund",
                acquisitionDate = d("2022-06-01"), costTotal = bd("100000"),
                saleDate = d("2025-09-01"), saleConsiderationTotal = bd("130000"),
            )
        )
        assertEquals(Term.LONG, c.term)
        assertMoney("0.125", c.specialRate)
    }

    @Test fun `specified MF definition change rescues residual funds from FY2025-26`() {
        // Gold/international-type fund: 10% Indian equity, 10% debt.
        fun lot(sold: String) = RealisedLot(
            id = "goldfof", assetClass = AssetClass.MF_OTHER, name = "Gold FoF",
            acquisitionDate = d("2023-06-01"), costTotal = bd("100000"),
            saleDate = d(sold), saleConsiderationTotal = bd("140000"),
            fundEquityPct = bd("10"), fundDebtMoneyMarketPct = bd("10"),
        )
        // Sold FY 2024-25: old <=35% equity test -> specified -> deemed ST.
        assertEquals(Term.DEEMED_SHORT, GainsClassifier.classify(lot("2024-09-01")).term)
        // Sold FY 2025-26 after >24 months: residual -> long term at 12.5%.
        val after = GainsClassifier.classify(lot("2025-09-01"))
        assertEquals(Term.LONG, after.term)
        assertMoney("0.125", after.specialRate)
    }

    @Test fun `fund kind thresholds`() {
        val old = TaxRulesCatalog.forTransferDate(d("2024-09-01"))
        val new = TaxRulesCatalog.forTransferDate(d("2025-09-01"))
        assertEquals(FundTaxKind.EQUITY_ORIENTED,
            GainsClassifier.fundTaxKind(new, bd("65"), bd("20")))
        assertEquals(FundTaxKind.SPECIFIED,
            GainsClassifier.fundTaxKind(old, bd("35"), null))
        assertEquals(FundTaxKind.RESIDUAL,
            GainsClassifier.fundTaxKind(old, bd("50"), null))
        assertEquals(FundTaxKind.SPECIFIED,
            GainsClassifier.fundTaxKind(new, bd("10"), bd("66")))
        assertEquals(FundTaxKind.RESIDUAL,
            GainsClassifier.fundTaxKind(new, bd("10"), bd("65")))
        assertEquals(FundTaxKind.UNKNOWN,
            GainsClassifier.fundTaxKind(new, null, null))
    }

    @Test fun `unlisted shares and property are 24 months, listed bonds 12`() {
        fun lot(cls: AssetClass) = RealisedLot(
            id = "x", assetClass = cls, name = "X",
            acquisitionDate = d("2024-01-01"), costTotal = bd("100"),
            saleDate = d("2025-06-01"), saleConsiderationTotal = bd("150"),
        )
        assertEquals(Term.SHORT, GainsClassifier.classify(lot(AssetClass.UNLISTED_SHARE)).term)
        assertEquals(Term.SHORT, GainsClassifier.classify(lot(AssetClass.IMMOVABLE_PROPERTY)).term)
        assertEquals(Term.LONG, GainsClassifier.classify(lot(AssetClass.LISTED_BOND_DEBENTURE)).term)
        assertEquals(Term.LONG, GainsClassifier.classify(lot(AssetClass.BUSINESS_TRUST_LISTED)).term)
    }

    @Test fun `STT not paid removes equity special rates`() {
        val c = GainsClassifier.classify(equityLot().copy(sttPaidOnTransfer = false))
        assertEquals(RateKind.SPECIAL, c.rateKind) // long-term other-asset rate
        assertEquals(SectionKind.OTHER_LTCG, c.sectionKind)
        assertTrue(!c.eligible112A)
        val unknown = GainsClassifier.classify(equityLot().copy(sttPaidOnTransfer = null))
        assertEquals(RateKind.UNKNOWN, unknown.rateKind)
    }

    @Test fun `SGB maturity redemption from original issue is exempt, secondary sale is not`() {
        fun sgb(held: Boolean?, redeemed: Boolean?) = RealisedLot(
            id = "sgb", assetClass = AssetClass.SOVEREIGN_GOLD_BOND, name = "SGB",
            acquisitionDate = d("2018-01-01"), costTotal = bd("300000"),
            saleDate = d("2026-01-01"), saleConsiderationTotal = bd("600000"),
            sgbHeldFromOriginalIssue = held, sgbRedeemedAtMaturity = redeemed,
        )
        assertEquals(Term.EXEMPT_REDEMPTION, GainsClassifier.classify(sgb(true, true)).term)
        val secondary = GainsClassifier.classify(sgb(false, false))
        assertEquals(Term.LONG, secondary.term)
        assertMoney("0.125", secondary.specialRate)
    }
}
