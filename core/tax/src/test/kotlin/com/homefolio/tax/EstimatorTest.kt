package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class EstimatorTest {

    @Test fun `112A exemption split worked example`() {
        // FY 2025-26: LT gains 1,00,000 + 2,00,000 = 3,00,000.
        // Exemption 1,25,000 once for the year; taxable 1,75,000 at 12.5% = 21,875.
        // Cess 4% = 875. Known tax = 22,750.
        val lots = listOf(
            equityLot(id = "a", cost = "400000", sale = "500000"),
            equityLot(id = "b", cost = "300000", sale = "500000"),
        )
        val e = TaxEstimator.estimate(lots, FiscalYear(2025))
        assertMoney("300000", e.net112AGainAfterSetOff)
        assertMoney("125000", e.exemptionUsed)
        assertMoney("0", e.exemptionHeadroom)
        assertMoney("175000", e.taxableByRate[bd("0.125")])
        assertMoney("21875", e.baseTaxKnown)
        assertMoney("875", e.cess)
        assertMoney("22750", e.knownTax)
        // Surcharge not supplied, so the total is partial.
        assertFalse(e.isComplete)
        assertEquals(TaxRulesCatalog.RULES_CHECKED_DATE, e.rulesCheckedDate)
        assertTrue(e.disclaimer.contains("Estimate only"))
    }

    @Test fun `gain within exemption is tax free and leaves headroom`() {
        val e = TaxEstimator.estimate(
            listOf(equityLot(cost = "400000", sale = "475000")), FiscalYear(2025),
        )
        assertMoney("0", e.knownTax)
        assertMoney("50000", e.exemptionHeadroom)
    }

    @Test fun `STCG at 20 percent with no exemption`() {
        val e = TaxEstimator.estimate(
            listOf(equityLot(acquired = "2025-01-10", sold = "2025-09-10",
                cost = "400000", sale = "450000")),
            FiscalYear(2025),
        )
        assertMoney("50000", e.taxableByRate[bd("0.20")])
        assertMoney("10000", e.baseTaxKnown)
        assertMoney("125000", e.exemptionHeadroom) // STCG cannot use the LT exemption
    }

    @Test fun `FY2024-25 one exemption across both rate periods`() {
        // LT gain 1,00,000 before 23 Jul 2024 (10%) + 1,00,000 after (12.5%).
        // One 1,25,000 exemption for the whole FY, applied to the
        // lower-rate (10%) bucket first so the estimate never understates
        // tax (Chavanni reading; statute is silent): the 10% gain is fully
        // sheltered and 25,000 of the 12.5% gain, leaving 75,000 at 12.5%.
        val lots = listOf(
            equityLot(id = "pre", acquired = "2022-01-10", sold = "2024-06-10",
                cost = "400000", sale = "500000"),
            equityLot(id = "post", acquired = "2022-01-10", sold = "2024-09-10",
                cost = "400000", sale = "500000"),
        )
        val e = TaxEstimator.estimate(lots, FiscalYear(2024))
        assertMoney("125000", e.exemptionLimit)
        assertMoney("75000", e.taxableByRate[bd("0.125")])
        assertMoney("9375", e.baseTaxKnown)
        assertTrue(e.warnings.any { it.contains("allocation order") })
    }

    @Test fun `short term loss offsets long term gain, long term loss does not offset short term`() {
        val lots = listOf(
            equityLot(id = "lt", cost = "400000", sale = "600000"), // LT +2,00,000
            equityLot(id = "stloss", acquired = "2025-01-10", sold = "2025-09-10",
                cost = "200000", sale = "150000"), // ST -50,000
        )
        val e = TaxEstimator.estimate(lots, FiscalYear(2025))
        assertMoney("150000", e.net112AGainAfterSetOff) // 2,00,000 - 50,000
        assertMoney("25000", e.taxableByRate[bd("0.125")])

        val ltLossOnly = TaxEstimator.estimate(
            listOf(
                equityLot(id = "st", acquired = "2025-01-10", sold = "2025-09-10",
                    cost = "400000", sale = "450000"), // ST +50,000
                equityLot(id = "ltloss", cost = "400000", sale = "370000"), // LT -30,000
            ),
            FiscalYear(2025),
        )
        assertMoney("50000", ltLossOnly.taxableByRate[bd("0.20")])
        assertMoney("30000", ltLossOnly.carryForwardLongTermLoss)
    }

    @Test fun `unused losses carry forward and brought forward losses set off`() {
        val e = TaxEstimator.estimate(
            listOf(equityLot(cost = "400000", sale = "600000")), // LT +2,00,000
            FiscalYear(2025),
            broughtForwardLongTermLoss = bd("80000"),
        )
        assertMoney("120000", e.net112AGainAfterSetOff)
        assertMoney("0", e.knownTax) // within exemption after set-off
        assertMoney("5000", e.exemptionHeadroom)
    }

    @Test fun `debt MF deemed ST gain is slab and makes estimate incomplete`() {
        val e = TaxEstimator.estimate(
            listOf(
                RealisedLot(
                    id = "debt", assetClass = AssetClass.DEBT_MF_SPECIFIED, name = "Debt",
                    acquisitionDate = d("2023-06-01"), costTotal = bd("100000"),
                    saleDate = d("2025-09-01"), saleConsiderationTotal = bd("130000"),
                )
            ),
            FiscalYear(2025),
        )
        assertMoney("30000", e.slabTaxableGain)
        assertMoney("0", e.knownTax)
        assertFalse(e.isComplete)
    }

    @Test fun `unknown cost lot excluded and flagged, not zeroed`() {
        val e = TaxEstimator.estimate(
            listOf(equityLot(id = "known", cost = "400000", sale = "500000"),
                equityLot(id = "mystery", cost = null, sale = "500000")),
            FiscalYear(2025),
        )
        assertEquals(listOf("mystery"), e.unknownLotIds)
        assertMoney("100000", e.net112AGainAfterSetOff)
        assertFalse(e.isComplete)
    }

    @Test fun `surcharge capped at 15 percent on special rate tax`() {
        val e = TaxEstimator.estimate(
            listOf(equityLot(cost = "0", sale = "1125000")), // taxable 10,00,000
            FiscalYear(2025),
            surchargeRateOnSpecialTax = bd("0.37"),
        )
        assertMoney("125000", e.baseTaxKnown)
        assertMoney("18750", e.surcharge) // 15% cap, not 37%
        assertMoney("5750", e.cess) // 4% of 1,43,750
    }

    @Test fun `fiscal year is April to March in IST`() {
        assertEquals(FiscalYear(2025), FiscalYear.of(d("2026-03-31")))
        assertEquals(FiscalYear(2026), FiscalYear.of(d("2026-04-01")))
        assertEquals("2026-27", FiscalYear(2026).label)
        // 2026-03-31T19:00Z is 2026-04-01 00:30 IST -> FY 2026-27.
        assertEquals(FiscalYear(2026), FiscalYear.ofInstant(Instant.parse("2026-03-31T19:00:00Z")))
        assertEquals(FiscalYear(2025), FiscalYear.ofInstant(Instant.parse("2026-03-31T18:29:00Z")))
    }

    @Test fun `exemption by financial year`() {
        assertMoney("100000", TaxRulesCatalog.exemptionForFinancialYear(FiscalYear(2023)))
        assertMoney("125000", TaxRulesCatalog.exemptionForFinancialYear(FiscalYear(2024)))
        assertMoney("125000", TaxRulesCatalog.exemptionForFinancialYear(FiscalYear(2026)))
    }

    @Test fun `short term loss offsets exempt 112A gain before slab gain`() {
        // Lowest-taxed first: the ST loss shelters the 112A gain (which the
        // exemption would have covered anyway), leaving the slab gain
        // taxable. Offsetting slab first would understate tax.
        val lots = listOf(
            equityLot(id = "lt", cost = "400000", sale = "500000"), // LT 112A +1,00,000
            RealisedLot(
                id = "debt", assetClass = AssetClass.DEBT_MF_SPECIFIED, name = "Debt",
                acquisitionDate = d("2023-06-01"), costTotal = bd("100000"),
                saleDate = d("2025-09-01"), saleConsiderationTotal = bd("200000"),
            ), // deemed-ST slab +1,00,000
            equityLot(id = "stloss", acquired = "2025-01-10", sold = "2025-09-10",
                cost = "200000", sale = "100000"), // ST -1,00,000
        )
        val e = TaxEstimator.estimate(lots, FiscalYear(2025))
        assertMoney("0", e.net112AGainAfterSetOff)
        assertMoney("100000", e.slabTaxableGain)
        assertMoney("0", e.knownTax)
    }

    @Test fun `effective headroom counts unused losses but not diverted ones`() {
        // Unused LT loss 2,00,000 alone: 2,00,000 of loss + 1,25,000
        // exemption can shelter new 112A gains.
        val lossOnly = listOf(equityLot(id = "ltloss", cost = "600000", sale = "400000"))
        assertMoney("325000", TaxEstimator.exemptionHeadroom(lossOnly, FiscalYear(2025)))

        // LT loss 6,00,000 already shelters a 5,00,000 other-asset LT gain.
        // A new 112A gain pulls the loss away from that gain, so only the
        // 1,00,000 excess loss is true headroom — not excess + exemption.
        val diverted = listOf(
            equityLot(id = "ltloss", cost = "1000000", sale = "400000"), // -6,00,000
            RealisedLot(
                id = "gold", assetClass = AssetClass.MF_OTHER, name = "Gold fund",
                acquisitionDate = d("2022-01-10"), costTotal = bd("100000"),
                saleDate = d("2025-09-10"), saleConsiderationTotal = bd("600000"),
            ), // LT other +5,00,000 at 12.5%
        )
        val e = TaxEstimator.estimate(diverted, FiscalYear(2025))
        assertMoney("0", e.knownTax)
        assertMoney("100000", e.carryForwardLongTermLoss)
        assertMoney("100000", TaxEstimator.exemptionHeadroom(diverted, FiscalYear(2025)))
    }

    @Test fun `negative surcharge rate is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            TaxEstimator.estimate(
                listOf(equityLot()), FiscalYear(2025),
                surchargeRateOnSpecialTax = bd("-0.10"),
            )
        }
    }
}
