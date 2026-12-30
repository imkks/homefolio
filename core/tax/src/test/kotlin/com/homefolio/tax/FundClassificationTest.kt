package com.homefolio.tax

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FundClassificationTest {

    private val before = LocalDate.of(2024, 6, 1) // old specified definition
    private val after = LocalDate.of(2026, 6, 1) // new specified definition

    private fun cls(name: String, category: String? = null, sale: LocalDate = after) =
        MfTaxClassifier.classify(name, category, sale)

    @Test fun `amfi equity and debt categories settle the class`() {
        val equity = cls(
            "Parag Parikh Flexi Cap Fund",
            "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)",
        )
        assertEquals(AssetClass.EQUITY_MF, equity.assetClass)
        assertEquals(MfClassificationSource.AMFI_CATEGORY, equity.source)

        val debt = cls(
            "HDFC Liquid Fund",
            "Open Ended Schemes(Debt Scheme - Liquid Fund)",
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, debt.assetClass)
        assertEquals(MfClassificationSource.AMFI_CATEGORY, debt.source)

        assertEquals(
            AssetClass.EQUITY_MF,
            cls("Axis ELSS Tax Saver Fund", "Equity Scheme - ELSS").assetClass,
        )
        assertEquals(
            AssetClass.EQUITY_MF,
            cls("ICICI Prudential Arbitrage Fund", "Hybrid Scheme - Arbitrage Fund").assetClass,
        )
        assertEquals(
            AssetClass.MF_OTHER,
            cls("SBI Balanced Hybrid Fund", "Hybrid Scheme - Balanced Hybrid Fund").assetClass,
        )
        assertEquals(
            AssetClass.DEBT_MF_SPECIFIED,
            cls("HDFC Conservative Hybrid Fund", "Hybrid Scheme - Conservative Hybrid Fund")
                .assetClass,
        )
    }

    @Test fun `gold and overseas flip at 1 Apr 2025`() {
        val goldCategory = "Exchange Traded Funds (ETFs) - Gold ETF"
        assertEquals(
            AssetClass.DEBT_MF_SPECIFIED,
            cls("Nippon India ETF Gold BeES", goldCategory, before).assetClass,
        )
        assertEquals(
            AssetClass.MF_OTHER,
            cls("Nippon India ETF Gold BeES", goldCategory, after).assetClass,
        )
        // Name only, no category.
        assertEquals(
            AssetClass.DEBT_MF_SPECIFIED,
            cls("Motilal Oswal Nasdaq 100 Fund of Funds", sale = before).assetClass,
        )
        assertEquals(
            AssetClass.MF_OTHER,
            cls("Motilal Oswal Nasdaq 100 Fund of Funds", sale = after).assetClass,
        )
        // Overseas debt stays specified in both periods.
        assertEquals(
            AssetClass.DEBT_MF_SPECIFIED,
            cls("Some Global Bond Fund of Funds", sale = after).assetClass,
        )
    }

    @Test fun `scheme name heuristics without a category`() {
        assertEquals(AssetClass.EQUITY_MF, cls("Parag Parikh Flexi Cap Fund").assetClass)
        assertEquals(AssetClass.EQUITY_MF, cls("UTI Nifty 50 Index Fund").assetClass)
        assertEquals(AssetClass.EQUITY_MF, cls("Quant Small Cap Fund").assetClass)
        assertEquals(AssetClass.EQUITY_MF, cls("Mirae Asset ELSS Tax Saver Fund").assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("HDFC Liquid Fund").assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("Axis Banking & PSU Debt Fund").assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("SBI Magnum Gilt Fund").assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("ICICI Prudential Corporate Bond Fund").assetClass)
        assertEquals(
            MfClassificationSource.NAME_HEURISTIC,
            cls("Parag Parikh Flexi Cap Fund").source,
        )
    }

    @Test fun `banking sector equity is not banking and psu debt`() {
        assertEquals(AssetClass.EQUITY_MF, cls("ICICI Prudential Banking and Financial Services Fund").assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("ICICI Prudential Banking and PSU Debt Fund").assetClass)
    }

    @Test fun `unsettled names get the class with more tax, labelled a guess`() {
        val unknown = cls("Sample Fund")
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, unknown.assetClass)
        assertEquals(MfClassificationSource.CONSERVATIVE_GUESS, unknown.source)
        assertTrue(unknown.isGuess)

        val baf = cls("HDFC Balanced Advantage Fund")
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, baf.assetClass)
        assertEquals(MfClassificationSource.CONSERVATIVE_GUESS, baf.source)

        val multiAsset = cls(
            "ICICI Prudential Multi-Asset Fund",
            "Hybrid Scheme - Multi Asset Allocation",
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, multiAsset.assetClass)
        assertTrue(multiAsset.isGuess)
    }

    @Test fun `domestic equity fund of funds is not equity oriented`() {
        val name = "HDFC Equity Fund of Funds"
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls(name, sale = before).assetClass)
        assertEquals(AssetClass.MF_OTHER, cls(name, sale = after).assetClass)
    }

    @Test fun `ratio index funds split by the named ratio`() {
        assertEquals(
            AssetClass.EQUITY_MF,
            cls("Edelweiss Nifty LargeMidcap250 Index Fund", sale = after).assetClass,
        )
        // 70:30 equity:G-Sec clears 65% equity after the 95% index rule.
        assertEquals(
            AssetClass.EQUITY_MF,
            cls("Some Nifty 100 Plus 8-13 Yr G-Sec 70:30 Index Fund", sale = after).assetClass,
        )
        // 30:70 is mostly debt: specified in both periods.
        assertEquals(
            AssetClass.DEBT_MF_SPECIFIED,
            cls("Some Nifty 100 Plus 8-13 Yr G-Sec 30:70 Index Fund", sale = before).assetClass,
        )
        assertEquals(
            AssetClass.DEBT_MF_SPECIFIED,
            cls("Some Nifty 100 Plus 8-13 Yr G-Sec 30:70 Index Fund", sale = after).assetClass,
        )
        // Ratio class is only for a g-sec hybrid name: a plain
        // "70:30 bond" index name is debt (oracle _etf_or_index
        // checks debt before the equity index), never ratio-classed.
        val plainRatio = cls(
            "Some Nifty 70:30 Bond Index Fund", "Index Funds - Equity Funds", after,
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, plainRatio.assetClass)
        assertEquals(MfClassificationSource.AMFI_CATEGORY, plainRatio.source)
    }

    @Test fun `thematic category with overseas name is not domestic equity`() {
        val c = cls(
            "Edelweiss US Technology Equity Fund of Funds",
            "Equity Scheme - Sectoral/ Thematic",
            after,
        )
        assertEquals(AssetClass.MF_OTHER, c.assetClass)
        assertEquals(
            AssetClass.EQUITY_MF,
            cls("SBI Healthcare Opportunities Fund", "Equity Scheme - Sectoral/ Thematic").assetClass,
        )
    }

    @Test fun `single etf domestic fof and legacy growth heading`() {
        val etfFof = "ICICI Prudential Nifty 50 ETF Fund of Funds"
        val cat = "Open Ended Schemes(Other Scheme - FoF Domestic)"
        val beforeCls = cls(etfFof, cat, before)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, beforeCls.assetClass)
        assertTrue(beforeCls.isGuess)
        val afterCls = cls(etfFof, cat, after)
        assertEquals(AssetClass.EQUITY_MF, afterCls.assetClass)
        assertEquals(MfClassificationSource.AMFI_CATEGORY, afterCls.source)

        // Legacy closed-ended Growth heading settles nothing.
        val growth = cls("Some Flexi Cap Fund", "Close Ended Schemes(Growth)", after)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, growth.assetClass)
        assertTrue(growth.isGuess)

        // Passive FoF of several equity funds stays a guess.
        val passive = cls("Some Passive Equity Fund of Funds", cat, after)
        assertEquals(AssetClass.MF_OTHER, passive.assetClass)
        assertTrue(passive.isGuess)
    }

    @Test fun `oracle patterns joined ticker words and resolver order`() {
        // Joined ticker tokens (single-token names).
        assertEquals(AssetClass.MF_OTHER, cls("KOTAKSILV", sale = after).assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("KOTAKSILV", sale = before).assetClass)
        assertEquals(AssetClass.EQUITY_MF, cls("NIFTYBANK", sale = after).assetClass)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, cls("LIQUIDBEES", sale = after).assetClass)
        // Joined overseas words inside a longer name.
        assertEquals(
            AssetClass.MF_OTHER,
            cls("Some HangSeng Index Fund of Funds", sale = after).assetClass,
        )
        assertEquals(
            AssetClass.MF_OTHER,
            cls("NASDAQ100", sale = after).assetClass,
        )
        // nifty\w* and goldetf joined forms.
        assertEquals(AssetClass.EQUITY_MF, cls("Some Nifty50 Index Fund").assetClass)
        assertEquals(AssetClass.MF_OTHER, cls("Some GoldETF", sale = after).assetClass)

        // Income plus arbitrage is multi-asset, not an arbitrage
        // equity hybrid — name-only and in a domestic FoF heading.
        val ipa = cls("Some Income Plus Arbitrage Fund", sale = after)
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, ipa.assetClass)
        assertTrue(ipa.isGuess)
        val ipaFof = cls(
            "Some Income Plus Arbitrage Fund of Funds",
            "Other Scheme - FoF Domestic", after,
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, ipaFof.assetClass)
        assertTrue(ipaFof.isGuess)

        // Life-cycle/children headings are fixed guesses even with
        // "pure debt" in the name; retirement pure debt settles.
        val lifeCycle = cls(
            "Some Pure Debt Fund",
            "Life Cycle Funds - Life Cycle Fund with Maturity of 10 Years", after,
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, lifeCycle.assetClass)
        assertTrue(lifeCycle.isGuess)
        val children = cls(
            "Some Pure Debt Fund", "Solution Oriented Scheme - Children’s Fund", after,
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, children.assetClass)
        assertTrue(children.isGuess)
        val retirement = cls(
            "Some Retirement Pure Debt Fund",
            "Solution Oriented Scheme - Retirement Fund", after,
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, retirement.assetClass)
        assertEquals(MfClassificationSource.AMFI_CATEGORY, retirement.source)

        // Other-ETF heading: an "equity" word alone is not an
        // equity index, so the name settles nothing (guess).
        val otherEtf = cls(
            "Some Equity ETF", "Exchange Traded Funds (ETFs) - Other ETF", after,
        )
        assertEquals(AssetClass.DEBT_MF_SPECIFIED, otherEtf.assetClass)
        assertTrue(otherEtf.isGuess)
        // A bees ticker counts as an ETF in a domestic FoF.
        val beesFof = cls(
            "Some NiftyBeES Fund of Funds", "Other Scheme - FoF Domestic", after,
        )
        assertEquals(AssetClass.EQUITY_MF, beesFof.assetClass)
        assertEquals(MfClassificationSource.AMFI_CATEGORY, beesFof.source)
    }
}

class Fmv2018Test {

    @Test fun `bundled table loads and looks up by exact isin`() {
        assertTrue(Fmv2018.size > 3000, "expected bundled table, got ${Fmv2018.size}")
        val reliance = Fmv2018.lookup("INE002A01018")
        assertEquals(0, bd("964.50").compareTo(reliance!!.valuePerUnit))
        assertEquals(Fmv2018Source.NSE_BSE_LOW, reliance.source)
        // Case/whitespace tolerant, but never a fuzzy match.
        assertEquals(reliance, Fmv2018.lookup(" ine002a01018 "))
        assertNull(Fmv2018.lookup("INE002A01019"))
        assertNull(Fmv2018.lookup(null))
        assertNull(Fmv2018.lookup(""))
        // A mutual-fund ISIN is not in the exchange table: stays unknown.
        assertNull(Fmv2018.lookup("INF204K01XI5"))
    }

    @Test fun `parse is all or nothing`() {
        assertNull(Fmv2018.parse("isin,fmv,source\nINE002A01018,not-a-number,nse_high\n"))
        assertNull(Fmv2018.parse("wrong,header\nINE002A01018,1,nse_high\n"))
        assertNull(
            Fmv2018.parse(
                "isin,fmv,source\nINE002A01018,1,nse_high\nINE002A01018,2,bse_high\n",
            ),
        )
        val ok = Fmv2018.parse("# comment\nisin,fmv,source\nINE002A01018,964.50,nse_bse_low\n")
        assertEquals(1, ok!!.size)
    }
}

class SgbTranchesTest {

    @Test fun `lookup by isin and symbol`() {
        val byIsin = SgbTranches.lookup("IN0020230184", null)
        assertEquals("SGBFEB32IV", byIsin!!.symbol)
        assertEquals(LocalDate.of(2032, 2, 21), byIsin.maturityDate)
        assertEquals(byIsin, SgbTranches.lookup(null, "sgbfeb32iv"))
        assertNull(SgbTranches.lookup("IN0020230185", "SGBFEB99"))
        assertEquals(67, SgbTranches.all.size)
    }

    @Test fun `original issue and maturity flags`() {
        val tranche = SgbTranches.lookup("IN0020170133", null)!! // issued 2017-12-11, matures 2025-12-11
        assertEquals(true, SgbTranches.heldFromOriginalIssue(tranche, LocalDate.of(2017, 12, 11)))
        assertEquals(true, SgbTranches.heldFromOriginalIssue(tranche, LocalDate.of(2017, 11, 25)))
        assertEquals(false, SgbTranches.heldFromOriginalIssue(tranche, LocalDate.of(2020, 1, 1)))
        assertNull(SgbTranches.heldFromOriginalIssue(tranche, null))
        assertNull(SgbTranches.heldFromOriginalIssue(tranche, LocalDate.of(2016, 1, 1)))

        assertEquals(true, SgbTranches.redeemedAtMaturity(tranche, LocalDate.of(2025, 12, 11)))
        assertEquals(true, SgbTranches.redeemedAtMaturity(tranche, LocalDate.of(2026, 1, 15)))
        // Premature redemption before maturity is not the exempt redemption.
        assertEquals(false, SgbTranches.redeemedAtMaturity(tranche, LocalDate.of(2023, 6, 1)))
        assertNull(SgbTranches.redeemedAtMaturity(tranche, null))
        assertNull(SgbTranches.redeemedAtMaturity(tranche, LocalDate.of(2027, 1, 1)))
    }

}
