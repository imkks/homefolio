package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Cases mirroring Chavanni's tax-rules.md / tax_cases fixtures,
 * ported in the Stream B tax audit. Static spec only; no Chavanni
 * code was run.
 */
class PortedTaxRulesTest {

    @Test fun `dividend schedule OS five periods with boundaries`() {
        val events = listOf(
            IncomeEvent("1", d("2025-06-15"), IncomeKind.DIVIDEND_EQUITY, bd("100")),
            IncomeEvent("2", d("2025-06-16"), IncomeKind.DIVIDEND_EQUITY, bd("200")),
            IncomeEvent("3", d("2025-09-16"), IncomeKind.DIVIDEND_EQUITY, bd("300")),
            IncomeEvent("4", d("2025-12-16"), IncomeKind.DIVIDEND_EQUITY, bd("400")),
            IncomeEvent("5", d("2026-03-16"), IncomeKind.DIVIDEND_EQUITY, bd("500")),
            IncomeEvent("6", d("2026-03-31"), IncomeKind.MF_IDCW, bd("999")),
        )
        val s = IncomeSummariser.summarise(events, FiscalYear(2025))
        assertEquals(5, s.dividendPeriods.size)
        assertMoney("100", s.dividendPeriods[0].dividendTotal)
        assertMoney("200", s.dividendPeriods[1].dividendTotal)
        assertMoney("300", s.dividendPeriods[2].dividendTotal)
        assertMoney("400", s.dividendPeriods[3].dividendTotal)
        assertMoney("500", s.dividendPeriods[4].dividendTotal)
        assertTrue(s.dividendPeriods.all { it.formChecked }) // FY2025-26 checked
        val unchecked = IncomeSummariser.dividendPeriods(emptyList(), FiscalYear(2024))
        assertTrue(unchecked.none { it.formChecked })
    }

    @Test fun `pre 2020 foreign or unidentified dividend is taxable not exempt`() {
        val events = listOf(
            IncomeEvent("f", d("2019-08-01"), IncomeKind.DIVIDEND_EQUITY,
                bd("50000"), payerDomestic = false),
            IncomeEvent("u", d("2019-09-01"), IncomeKind.DIVIDEND_EQUITY, bd("70000")),
        )
        val s = IncomeSummariser.summarise(events, FiscalYear(2019))
        assertMoney("120000", s.slabTaxableTotal)
        assertMoney("0", s.exemptTotal)
        assertMoney("0", s.specialRateTaxableTotal)
    }

    @Test fun `pre 2020 MF IDCW exempt only from identified domestic fund, amounts quantised and non-positive skipped`() {
        val events = listOf(
            IncomeEvent("dom", d("2019-08-01"), IncomeKind.MF_IDCW,
                bd("50000"), payerDomestic = true),
            IncomeEvent("for", d("2019-09-01"), IncomeKind.MF_IDCW,
                bd("30000"), payerDomestic = false),
            IncomeEvent("unk", d("2019-10-01"), IncomeKind.MF_IDCW, bd("20000")),
            // Quantise to paisa first: 0.004 -> 0.00 skipped,
            // 100.005 -> 100.01 counted; zero/negative skipped,
            // none of them unknown.
            IncomeEvent("sub", d("2019-11-01"), IncomeKind.MF_IDCW,
                bd("0.004"), payerDomestic = true),
            IncomeEvent("half", d("2019-12-01"), IncomeKind.FD_INTEREST, bd("100.005")),
            IncomeEvent("zero", d("2020-01-01"), IncomeKind.FD_INTEREST, bd("0")),
            IncomeEvent("neg", d("2020-02-01"), IncomeKind.FD_INTEREST, bd("-500")),
        )
        val s = IncomeSummariser.summarise(events, FiscalYear(2019))
        assertMoney("50000", s.exemptTotal)
        assertMoney("50100.01", s.slabTaxableTotal) // 30,000 + 20,000 + 100.01
        assertMoney("100000", s.totalsByKind[IncomeKind.MF_IDCW])
        assertMoney("100.01", s.totalsByKind[IncomeKind.FD_INTEREST])
        assertEquals(0, s.unknownAmountCount)
    }

    @Test fun `epf two account split over two years mirrors chavanni case`() {
        val results = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2021), bd("300000"), bd("100000"),
                interestCredited = bd("32000")),
            EpfYearInput(FiscalYear(2022), bd("400000"), bd("100000"),
                interestCredited = bd("74560")),
        ))
        assertMoney("50000", results[0].excessOwnContribution)
        assertMoney("4000", results[0].taxableInterest)
        assertMoney("28000", results[0].exemptInterest)
        assertMoney("150000", results[1].excessOwnContribution)
        assertMoney("16320", results[1].taxableInterest)
        assertMoney("58240", results[1].exemptInterest)
        assertMoney("220320", results[1].closingTaxableAccount)
    }

    @Test fun `epf five lakh threshold only when employer recorded zero`() {
        val noEmployer = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), bd("600000"), BigDecimal.ZERO,
                interestCredited = bd("60000")),
        )).single()
        assertMoney("500000", noEmployer.threshold)
        assertMoney("100000", noEmployer.excessOwnContribution)
        val unrecorded = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), bd("600000"), null,
                totalContribution = bd("600000"), interestCredited = bd("60000")),
        )).single()
        assertMoney("250000", unrecorded.threshold)
    }

    @Test fun `epf total is required when a part is missing`() {
        // Own missing, employer recorded, no total: the own part
        // must not silently read as zero.
        assertThrows(IllegalArgumentException::class.java) {
            EpfTax.compute(listOf(
                EpfYearInput(FiscalYear(2023), null, bd("100000"),
                    interestCredited = bd("60000")),
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EpfTax.compute(listOf(
                EpfYearInput(FiscalYear(2023), bd("600000"), null,
                    interestCredited = bd("60000")),
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EpfTax.compute(listOf(
                EpfYearInput(FiscalYear(2023), null, null,
                    interestCredited = bd("60000")),
            ))
        }
        // Both parts recorded: no total needed.
        val both = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), bd("600000"), bd("100000"),
                interestCredited = bd("60000")),
        )).single()
        assertMoney("350000", both.excessOwnContribution)
        // With the total, the missing own part is the remainder.
        val derived = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), null, bd("100000"),
                totalContribution = bd("700000"), interestCredited = bd("60000")),
        )).single()
        assertMoney("350000", derived.excessOwnContribution)
        assertTrue(derived.estimated)
    }

    @Test fun `epf unknown opening split stays unknown never zero`() {
        val r = EpfTax.compute(
            listOf(EpfYearInput(FiscalYear(2023), bd("100000"), bd("50000"),
                interestCredited = bd("20000"))),
            openingNonTaxable = bd("100000"), openingTaxable = null,
            openingUnknownComposition = bd("500000"),
        ).single()
        assertNull(r.taxableInterest)
        assertNull(r.exemptInterest)
    }

    @Test fun `bonus stripping ignores loss and adds it to bonus cost`() {
        // Chavanni bonus-stripping case: buy 100 @1000 Feb-2024, 1:1
        // bonus record 15-May-2024, sell originals Feb-2025 for 80000.
        val r = BonusStripping.evaluate(
            acquisitionDate = d("2024-02-15"), saleDate = d("2025-02-15"),
            costTotal = bd("100000"), saleConsiderationTotal = bd("80000"),
            isUnit = false, recordDate = d("2024-05-15"),
            bonusLotsHeld = listOf(BonusLotHeld("bonus", bd("100"))),
        )
        assertTrue(r.applies)
        assertMoney("20000", r.ignoredLoss)
        assertMoney("0", r.adjustedGain)
        assertMoney("20000", r.costAddedByBonusLot["bonus"])
        // Selling half the bonus later carries half the added cost.
        assertMoney("10000", r.costAddedByBonusLot["bonus"]!!.divide(bd("2")))
    }

    @Test fun `bonus stripping windows and share extension date`() {
        fun eval(acq: String, sale: String, isUnit: Boolean) = BonusStripping.evaluate(
            acquisitionDate = d(acq), saleDate = d(sale),
            costTotal = bd("100000"), saleConsiderationTotal = bd("80000"),
            isUnit = isUnit, recordDate = d("2024-05-15"),
            bonusLotsHeld = listOf(BonusLotHeld("b", bd("100"))),
        )
        assertTrue(eval("2024-02-15", "2025-02-15", false).applies) // exactly 9m
        assertFalse(eval("2024-02-15", "2025-02-16", false).applies)
        assertTrue(eval("2024-02-15", "2024-12-01", false).applies) // exactly 3m buy
        assertFalse(eval("2024-02-14", "2024-12-01", false).applies)
        // Shares before FY2022-23 not stripped; units were.
        val shareOld = BonusStripping.evaluate(
            d("2021-11-01"), d("2022-03-01"), bd("100000"), bd("80000"),
            isUnit = false, recordDate = d("2022-01-15"),
            bonusLotsHeld = listOf(BonusLotHeld("b", bd("100"))),
        )
        assertFalse(shareOld.applies)
        val unitOld = BonusStripping.evaluate(
            d("2021-11-01"), d("2022-03-01"), bd("100000"), bd("80000"),
            isUnit = true, recordDate = d("2022-01-15"),
            bonusLotsHeld = listOf(BonusLotHeld("b", bd("100"))),
        )
        assertTrue(unitOld.applies)
        // No bonus held: rule off. Unknown cost: bonus cost unknown.
        assertFalse(BonusStripping.evaluate(
            d("2024-02-15"), d("2024-12-01"), bd("100000"), bd("80000"),
            isUnit = false, recordDate = d("2024-05-15"), bonusLotsHeld = emptyList(),
        ).applies)
        assertTrue(BonusStripping.evaluate(
            d("2024-02-15"), d("2024-12-01"), null, bd("80000"),
            isUnit = false, recordDate = d("2024-05-15"),
            bonusLotsHeld = listOf(BonusLotHeld("b", bd("100"))),
        ).bonusCostUnknown)
    }

    @Test fun `intraday same day matched speculative remainder to fifo`() {
        val trades = listOf(
            IntradayTrade("b1", "acct1", "INE1", d("2025-08-01"),
                TradeSide.BUY, bd("100"), bd("100000"), bd("100"), bd("100")),
            IntradayTrade("s1", "acct1", "INE1", d("2025-08-01"),
                TradeSide.SELL, bd("60"), bd("66000"), bd("60"), bd("66")),
            // Same stock, other account: never netted.
            IntradayTrade("s2", "acct2", "INE1", d("2025-08-01"),
                TradeSide.SELL, bd("40"), bd("44000")),
            // MF unit same-day: plain FIFO, not speculative.
            IntradayTrade("b2", "acct1", "INF1", d("2025-08-01"),
                TradeSide.BUY, bd("10"), bd("10000"), isShareOrEtf = false),
            IntradayTrade("s3", "acct1", "INF1", d("2025-08-01"),
                TradeSide.SELL, bd("10"), bd("11000"), isShareOrEtf = false),
        )
        val r = Speculative.match(trades)
        assertEquals(1, r.matches.size)
        assertMoney("60", r.matches[0].quantity)
        // 66000-60 - (60000+60); STT shown, not deducted.
        assertMoney("5880", r.matches[0].gain)
        assertMoney("66", r.matches[0].saleStt)
        assertMoney("40", r.unmatchedQuantityByTradeId["b1"])
        assertMoney("40", r.unmatchedQuantityByTradeId["s2"])
    }

    @Test fun `speculation loss set off only against speculation profit 4 years`() {
        val (taxable, carry) = Speculative.setOff(
            FiscalYear(2025), bd("30000"),
            mapOf(FiscalYear(2020) to bd("50000"), FiscalYear(2024) to bd("20000")),
        )
        assertMoney("10000", taxable) // 2020 vintage expired (>4y)
        assertTrue(carry.isEmpty())
        val (none, carry2) = Speculative.setOff(FiscalYear(2025), bd("-15000"))
        assertMoney("0", none)
        assertMoney("15000", carry2[FiscalYear(2025)])
    }

    @Test fun `mld and unlisted bond deemed short term limbs`() {
        fun lot(cls: AssetClass, sold: String) = RealisedLot(
            id = "x", assetClass = cls, name = "Bond",
            acquisitionDate = d("2020-01-10"), costTotal = bd("100000"),
            saleDate = d(sold), saleConsiderationTotal = bd("150000"),
        )
        val mld = GainsClassifier.classify(lot(AssetClass.MARKET_LINKED_DEBENTURE, "2025-09-10"))
        assertEquals(Term.DEEMED_SHORT, mld.term)
        assertEquals(RateKind.SLAB, mld.rateKind)
        val unlistedAfter = GainsClassifier.classify(
            lot(AssetClass.UNLISTED_BOND_DEBENTURE, "2024-07-23"))
        assertEquals(Term.DEEMED_SHORT, unlistedAfter.term)
        val unlistedBefore = GainsClassifier.classify(
            lot(AssetClass.UNLISTED_BOND_DEBENTURE, "2024-07-22"))
        assertEquals(Term.LONG, unlistedBefore.term)
    }

    @Test fun `fy2017-18 equity ltcg exempt and loss not set off`() {
        val gain = equityLot(acquired = "2016-01-10", sold = "2018-02-10",
            cost = "100000", sale = "300000")
        val c = GainsClassifier.classify(gain)
        assertEquals(RateKind.EXEMPT, c.rateKind)
        assertMoney("200000", c.gain)
        val loss = equityLot(id = "l", acquired = "2016-01-10", sold = "2018-02-10",
            cost = "300000", sale = "100000")
        val estimate = TaxEstimator.estimate(listOf(gain, loss), FiscalYear(2017))
        assertMoney("0", estimate.knownTax)
        assertMoney("0", estimate.carryForwardLongTermLoss)
        // Before the checked table: unknown, not a guessed rate.
        val old = GainsClassifier.classify(
            equityLot(acquired = "2014-01-10", sold = "2016-02-10"))
        assertEquals(RateKind.UNKNOWN, old.rateKind)
    }

    @Test fun `pre budget 2024 listed bond ltcg at 10 percent cap`() {
        val c = GainsClassifier.classify(RealisedLot(
            id = "b", assetClass = AssetClass.LISTED_BOND_DEBENTURE, name = "Bond",
            acquisitionDate = d("2022-01-10"), costTotal = bd("100000"),
            saleDate = d("2024-07-22"), saleConsiderationTotal = bd("150000"),
        ))
        assertEquals(Term.LONG, c.term)
        assertMoney("0.10", c.specialRate)
        assertTrue(c.warnings.any { it.contains("indexation") })
    }

    @Test fun `guessed fund class loss over 12 months counted long term`() {
        val lot = RealisedLot(
            id = "g", assetClass = AssetClass.DEBT_MF_SPECIFIED, name = "Mystery Fund",
            acquisitionDate = d("2023-06-10"), costTotal = bd("500000"),
            saleDate = d("2025-09-10"), saleConsiderationTotal = bd("400000"),
            mfClassGuessed = true,
        )
        val c = GainsClassifier.classify(lot)
        assertEquals(Term.LONG, c.term)
        assertEquals(SectionKind.OTHER_LTCG, c.sectionKind)
        // A gain keeps the guessed (specified, slab) class.
        val gainLot = lot.copy(saleConsiderationTotal = bd("600000"))
        assertEquals(Term.DEEMED_SHORT, GainsClassifier.classify(gainLot).term)
        // Harvesting never suggests guessed-class lots.
        val report = Harvesting.analyse(
            listOf(OpenLot(
                id = "g", assetClass = AssetClass.DEBT_MF_SPECIFIED, name = "Mystery",
                acquisitionDate = d("2023-06-10"), costTotal = bd("500000"),
                currentValueTotal = bd("400000"), mfClassGuessed = true,
            )),
            emptyList(), d("2025-09-10"),
        )
        assertTrue(report.lossCandidates.isEmpty())
        assertEquals(1, report.excludedLotIdsWithReasons.size)
    }

    @Test fun `certificate sgb deemed short after budget 2024, 36 months before`() {
        fun sgb(sold: String) = RealisedLot(
            id = "s", assetClass = AssetClass.SOVEREIGN_GOLD_BOND, name = "SGB",
            isin = "IN0020170089", acquisitionDate = d("2021-01-10"),
            costTotal = bd("100000"), saleDate = d(sold),
            saleConsiderationTotal = bd("150000"),
            sgbRedeemedAtMaturity = false, sgbHeldInDemat = false,
        )
        assertEquals(Term.DEEMED_SHORT, GainsClassifier.classify(sgb("2025-09-10")).term)
        // 30 months held, sold before 23 Jul 2024: short under 36m.
        assertEquals(Term.SHORT, GainsClassifier.classify(sgb("2023-07-10")).term)
    }

    @Test fun `manual tax review lot reported but left out of totals`() {
        val lot = RealisedLot(
            id = "m", assetClass = AssetClass.MANUAL_TAX_REVIEW, name = "Gold coins",
            acquisitionDate = d("2020-01-10"), costTotal = bd("100000"),
            saleDate = d("2025-09-10"), saleConsiderationTotal = bd("180000"),
        )
        val c = GainsClassifier.classify(lot)
        assertEquals(RateKind.UNKNOWN, c.rateKind)
        assertMoney("80000", c.gain)
        val estimate = TaxEstimator.estimate(listOf(lot), FiscalYear(2025))
        assertFalse(estimate.isComplete)
        assertEquals(listOf("m"), estimate.unknownLotIds)
    }

    @Test fun `carry forward vintages expire after 8 and 4 years`() {
        val vintages = listOf(
            LossVintage(FiscalYear(2017), CarryForwardKind.CAPITAL_LONG_TERM, bd("100000")),
            LossVintage(FiscalYear(2018), CarryForwardKind.CAPITAL_LONG_TERM, bd("50000")),
            LossVintage(FiscalYear(2021), CarryForwardKind.SPECULATION, bd("20000")),
        )
        // In FY2025-26: 2017-18 capital vintage is 8 years old (live),
        // speculation 2021-22 is 4 years old (live); both die next year.
        assertMoney("150000", CarryForward.liveTotal(
            vintages, CarryForwardKind.CAPITAL_LONG_TERM, FiscalYear(2025)))
        assertMoney("50000", CarryForward.liveTotal(
            vintages, CarryForwardKind.CAPITAL_LONG_TERM, FiscalYear(2026)))
        assertMoney("0", CarryForward.liveTotal(
            vintages, CarryForwardKind.SPECULATION, FiscalYear(2026)))
        assertEquals(2, CarryForward.expired(vintages, FiscalYear(2026)).size)
    }

    @Test fun `tax pack bundle has chavanni files and left outs`() {
        val lots = listOf(
            equityLot(),
            RealisedLot(
                id = "m", assetClass = AssetClass.MANUAL_TAX_REVIEW, name = "Coins",
                acquisitionDate = d("2020-01-10"), costTotal = bd("100000"),
                saleDate = d("2025-09-10"), saleConsiderationTotal = bd("180000"),
            ),
        )
        val estimate = TaxEstimator.estimate(lots, FiscalYear(2025))
        val income = IncomeSummariser.summarise(listOf(
            IncomeEvent("1", d("2025-08-01"), IncomeKind.DIVIDEND_EQUITY, bd("10000")),
        ), FiscalYear(2025))
        val pack = TaxPack.build(estimate, income)
        assertEquals(
            setOf("capital_gains.csv", "capital_gains_totals.csv",
                "schedule_112a.csv", "same_day_trades.csv",
                "dividends_by_period.csv", "other_income.csv",
                "sales_left_out.csv"),
            pack.keys,
        )
        assertTrue(pack.getValue("sales_left_out.csv").contains("Coins"))
        assertTrue(pack.getValue("dividends_by_period.csv")
            .contains("16 June to 15 September"))
        assertTrue(pack.values.all { it.contains("Estimate only") })
    }

    @Test fun `critique epf estimated own part does not earn five lakh threshold`() {
        // Own split unrecorded, employer recorded zero: Chavanni
        // requires BOTH recorded for the Rs 5,00,000 threshold.
        val r = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), null, BigDecimal.ZERO,
                totalContribution = bd("600000"), interestCredited = bd("60000")),
        )).single()
        assertMoney("250000", r.threshold)
        assertMoney("350000", r.excessOwnContribution)
        // Duplicate FY rows merge: threshold granted once.
        val merged = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), bd("200000"), bd("50000"),
                interestCredited = bd("10000")),
            EpfYearInput(FiscalYear(2023), bd("200000"), bd("50000"),
                interestCredited = bd("10000")),
        ))
        assertEquals(1, merged.size)
        assertMoney("150000", merged.single().excessOwnContribution)
        // Interest with no recorded balance: split unknown, never exempt.
        val orphan = EpfTax.compute(listOf(
            EpfYearInput(FiscalYear(2023), bd("0"), bd("0"),
                interestCredited = bd("5000")),
        )).single()
        assertNull(orphan.taxableInterest)
    }

    @Test fun `critique bonus buy on record date and unknown date`() {
        fun eval(acq: String?) = BonusStripping.evaluate(
            acquisitionDate = acq?.let { d(it) }, saleDate = d("2024-12-01"),
            costTotal = bd("100000"), saleConsiderationTotal = bd("80000"),
            isUnit = false, recordDate = d("2024-05-15"),
            bonusLotsHeld = listOf(BonusLotHeld("b", bd("100"))),
        )
        assertFalse(eval("2024-05-15").applies) // record date itself: no bonus
        assertTrue(eval("2024-05-14").applies)
        val unknown = eval(null)
        assertFalse(unknown.applies)
        assertTrue(unknown.bonusCostUnknown)
        // Many small lots: allocations sum exactly, none negative.
        val many = BonusStripping.evaluate(
            acquisitionDate = d("2024-03-01"), saleDate = d("2024-12-01"),
            costTotal = bd("100"), saleConsiderationTotal = bd("99.95"),
            isUnit = true, recordDate = d("2024-05-15"),
            bonusLotsHeld = (1..10).map { BonusLotHeld("lot$it", bd("1")) },
        )
        assertTrue(many.applies)
        val total = many.costAddedByBonusLot.values
            .fold(BigDecimal.ZERO, BigDecimal::add)
        assertMoney("0.05", total)
        assertTrue(many.costAddedByBonusLot.values.all { it.signum() >= 0 })
    }

    @Test fun `bonus stripping gain is decided to the paisa and lots sort as oracle`() {
        fun eval(cost: String, sale: String, lots: List<BonusLotHeld>) =
            BonusStripping.evaluate(
                acquisitionDate = d("2024-03-01"), saleDate = d("2024-12-01"),
                costTotal = bd(cost), saleConsiderationTotal = bd(sale),
                isUnit = true, recordDate = d("2024-05-15"),
                bonusLotsHeld = lots,
            )
        // Raw loss 0.008, but both sides paisa-round to 100.00:
        // break-even, never stripped.
        val breakEven = eval("100.004", "99.996", listOf(BonusLotHeld("b", bd("10"))))
        assertFalse(breakEven.applies)
        assertMoney("0", breakEven.adjustedGain)
        // Raw loss 0.001, paisa loss 0.01 (100.01 vs 100.00): stripped.
        val paisaLoss = eval("100.005", "100.004", listOf(BonusLotHeld("b", bd("10"))))
        assertTrue(paisaLoss.applies)
        assertMoney("0.01", paisaLoss.ignoredLoss)
        assertMoney("0.01", paisaLoss.costAddedByBonusLot["b"])

        // Residual paisa goes to the last lot in oracle order
        // (quantity, existing cost, lot id), not input order:
        // sorted z(cost 0), m(cost 5), a(cost 10), so a takes the
        // 0.03 remainder of the 0.05 ignored loss.
        val sorted = eval(
            "100", "99.95",
            listOf(
                BonusLotHeld("z", bd("1"), bd("0")),
                BonusLotHeld("a", bd("1"), bd("10")),
                BonusLotHeld("m", bd("1"), bd("5")),
            ),
        )
        assertTrue(sorted.applies)
        assertMoney("0.01", sorted.costAddedByBonusLot["z"])
        assertMoney("0.01", sorted.costAddedByBonusLot["m"])
        assertMoney("0.03", sorted.costAddedByBonusLot["a"])
    }

    @Test fun `critique intraday many small fills never overshoot amount`() {
        val trades = mutableListOf(
            IntradayTrade("b", "a", "INE1", d("2025-08-01"),
                TradeSide.BUY, bd("10"), bd("0.05")),
        )
        for (i in 1..10) {
            trades += IntradayTrade("s$i", "a", "INE1", d("2025-08-01"),
                TradeSide.SELL, bd("1"), bd("1"))
        }
        val r = Speculative.match(trades)
        val buyAllocated = r.matches.fold(BigDecimal.ZERO) { a, m -> a + m.buyAmount }
        assertMoney("0.05", buyAllocated)
        assertTrue(r.matches.all { it.buyAmount.signum() >= 0 })
    }

}
