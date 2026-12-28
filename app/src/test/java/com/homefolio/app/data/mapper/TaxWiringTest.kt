package com.homefolio.app.data.mapper

import com.homefolio.feeds.AmfiNav
import com.homefolio.ledger.Holding
import com.homefolio.ledger.HoldingKey
import com.homefolio.ledger.Lot
import com.homefolio.ledger.LotConsumption
import com.homefolio.ledger.RealizedGain
import com.homefolio.model.AssetClass as ModelAssetClass
import com.homefolio.model.DataQuality
import com.homefolio.model.Instrument
import com.homefolio.tax.AssetClass as TaxAssetClass
import com.homefolio.tax.Fmv2018Source
import com.homefolio.tax.GainsClassifier
import com.homefolio.tax.Harvesting
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TaxWiringTest {

    private val instrumentId = UUID.randomUUID()

    private fun gain(
        acquired: LocalDate? = LocalDate.of(2024, 1, 10),
        sold: LocalDate = LocalDate.of(2026, 6, 1),
        cost: String? = "5000",
        proceeds: String? = "6000",
    ) = RealizedGain(
        sellEventId = UUID.randomUUID(),
        key = HoldingKey(UUID.randomUUID(), instrumentId, UUID.randomUUID()),
        businessDate = sold,
        quantity = BigDecimal("10"),
        proceeds = BigDecimal("6000"),
        costBasisKnown = BigDecimal("5000"),
        unknownCostQuantity = BigDecimal.ZERO,
        gain = BigDecimal("1000"),
        consumptions = listOf(
            LotConsumption(
                lotSourceEventId = UUID.randomUUID(),
                quantity = BigDecimal("10"),
                acquiredDate = acquired,
                unitCost = cost?.let { BigDecimal(it).divide(BigDecimal(10)) },
                costBasis = cost?.let { BigDecimal(it) },
                proceedsAllocated = proceeds?.let { BigDecimal(it) },
                gain = null,
                holdingDays = null,
            ),
        ),
        quality = DataQuality.COMPLETE,
    )

    private fun mapped(info: TaxInstrumentInfo, gain: RealizedGain = gain()) =
        LedgerTaxMapper.mapRealizedGains(listOf(gain)) { info }.lots.single()

    @Test
    fun `equity mf by name classifies into 112A with stt on transfer`() {
        val lot = mapped(
            TaxInstrumentInfo(
                name = "Parag Parikh Flexi Cap Fund",
                isin = "INF879O01027",
                modelAssetClass = ModelAssetClass.MUTUAL_FUND,
            ),
        )
        assertEquals(TaxAssetClass.EQUITY_MF, lot.assetClass)
        assertEquals(true, lot.sttPaidOnTransfer)
        val classified = GainsClassifier.classify(lot)
        assertTrue(classified.eligible112A)
        assertEquals(0, BigDecimal("1000").compareTo(classified.gain!!))
    }

    @Test
    fun `amfi category wins over an ambiguous name`() {
        val resolved = LedgerTaxMapper.resolve(
            TaxInstrumentInfo(
                name = "HDFC Fund",
                modelAssetClass = ModelAssetClass.MUTUAL_FUND,
                amfiCategory = "Open Ended Schemes(Debt Scheme - Liquid Fund)",
            ),
            saleDate = LocalDate.of(2026, 6, 1),
        )
        assertEquals(TaxAssetClass.DEBT_MF_SPECIFIED, resolved.taxAssetClass)
        assertEquals(TaxClassSource.AMFI_CATEGORY, resolved.classSource)
    }

    @Test
    fun `debt mf acquired after apr 2023 is deemed short term slab`() {
        val lot = mapped(
            TaxInstrumentInfo(
                name = "HDFC Liquid Fund",
                modelAssetClass = ModelAssetClass.MUTUAL_FUND,
            ),
        )
        assertEquals(TaxAssetClass.DEBT_MF_SPECIFIED, lot.assetClass)
        assertNull(lot.sttPaidOnTransfer)
        val classified = GainsClassifier.classify(lot)
        assertEquals(com.homefolio.tax.Term.DEEMED_SHORT, classified.term)
        assertEquals(com.homefolio.tax.RateKind.SLAB, classified.rateKind)
    }

    @Test
    fun `gold fund class depends on sale date`() {
        val info = TaxInstrumentInfo(
            name = "Nippon India Gold Savings Fund",
            modelAssetClass = ModelAssetClass.MUTUAL_FUND,
        )
        assertEquals(
            TaxAssetClass.DEBT_MF_SPECIFIED,
            LedgerTaxMapper.resolve(info, LocalDate.of(2024, 6, 1)).taxAssetClass,
        )
        assertEquals(
            TaxAssetClass.MF_OTHER,
            LedgerTaxMapper.resolve(info, LocalDate.of(2026, 6, 1)).taxAssetClass,
        )
    }

    @Test
    fun `fmv 2018 comes from bundled table by isin and grandfathers`() {
        val lot = mapped(
            TaxInstrumentInfo(
                name = "Reliance Industries",
                isin = "INE002A01018",
                modelAssetClass = ModelAssetClass.EQUITY,
            ),
            gain(
                acquired = LocalDate.of(2017, 1, 10),
                cost = "5000", // 10 shares at 500
                proceeds = "15000",
            ),
        )
        assertEquals(0, BigDecimal("964.50").compareTo(lot.fmv31Jan2018PerUnit!!))
        val classified = GainsClassifier.classify(lot)
        assertTrue(classified.grandfatheringApplied)
        // Effective cost is the FMV total 9,645, not the 5,000 paid.
        assertEquals(0, BigDecimal("9645.00").compareTo(classified.effectiveCost!!))
        assertEquals(0, BigDecimal("5355.00").compareTo(classified.gain!!))
    }

    @Test
    fun `equity fund fmv stays unknown until user enters it`() {
        val info = TaxInstrumentInfo(
            name = "Parag Parikh Flexi Cap Fund",
            isin = "INF879O01027",
            modelAssetClass = ModelAssetClass.MUTUAL_FUND,
        )
        val automatic = LedgerTaxMapper.resolve(info, LocalDate.of(2026, 6, 1))
        assertNull(automatic.fmv31Jan2018PerUnit)
        assertNull(automatic.fmvSource)

        val withUser = LedgerTaxMapper.resolve(
            info.copy(
                override = TaxOverride(
                    key = "INF879O01027",
                    fmv31Jan2018PerUnit = BigDecimal("42.5"),
                ),
            ),
            LocalDate.of(2026, 6, 1),
        )
        assertEquals(0, BigDecimal("42.5").compareTo(withUser.fmv31Jan2018PerUnit!!))
        assertEquals(Fmv2018Source.USER, withUser.fmvSource)
    }

    @Test
    fun `user override wins over automatic class and stt`() {
        val lot = mapped(
            TaxInstrumentInfo(
                name = "Parag Parikh Flexi Cap Fund",
                modelAssetClass = ModelAssetClass.MUTUAL_FUND,
                override = TaxOverride(
                    key = "x",
                    taxAssetClass = TaxAssetClass.MF_OTHER,
                    sttPaidOnTransfer = false,
                ),
            ),
        )
        assertEquals(TaxAssetClass.MF_OTHER, lot.assetClass)
        assertEquals(false, lot.sttPaidOnTransfer)
    }

    @Test
    fun `sgb flags come from tranche table`() {
        // IN0020170133: issued 2017-12-11, matures 2025-12-11.
        val lot = mapped(
            TaxInstrumentInfo(
                name = "Sovereign Gold Bond",
                isin = "IN0020170133",
                symbol = "SGBDEC25",
                modelAssetClass = ModelAssetClass.SGB,
            ),
            gain(
                acquired = LocalDate.of(2017, 12, 11),
                sold = LocalDate.of(2025, 12, 11),
                cost = "29610",
                proceeds = "90000",
            ),
        )
        assertEquals(TaxAssetClass.SOVEREIGN_GOLD_BOND, lot.assetClass)
        assertEquals(true, lot.sgbHeldFromOriginalIssue)
        assertEquals(true, lot.sgbRedeemedAtMaturity)
        val classified = GainsClassifier.classify(lot)
        // Sold before 1 Apr 2026: only the 2015-I series is confirmed
        // exempt under the old text; this 2017 tranche is a taxable
        // long-term transfer even redeemed at maturity (see Classifier).
        assertEquals(com.homefolio.tax.Term.LONG, classified.term)

        // Secondary purchase sold early: neither condition.
        val early = mapped(
            TaxInstrumentInfo(
                name = "Sovereign Gold Bond",
                isin = "IN0020170133",
                modelAssetClass = ModelAssetClass.SGB,
            ),
            gain(
                acquired = LocalDate.of(2020, 1, 1),
                sold = LocalDate.of(2023, 6, 1),
            ),
        )
        assertEquals(false, early.sgbHeldFromOriginalIssue)
        assertEquals(false, early.sgbRedeemedAtMaturity)
    }

    @Test
    fun `open equity mf lots reach harvesting as 112A candidates`() {
        val key = HoldingKey(UUID.randomUUID(), instrumentId, UUID.randomUUID())
        val holding = Holding(
            key = key,
            lots = listOf(
                Lot(
                    sourceEventId = UUID.randomUUID(),
                    key = key,
                    acquiredDate = LocalDate.of(2024, 1, 10),
                    quantityRemaining = BigDecimal("100"),
                    originalQuantity = BigDecimal("100"),
                    totalCostRemaining = BigDecimal("50000"),
                    quality = DataQuality.COMPLETE,
                ),
            ),
            quantity = BigDecimal("100"),
            investedKnown = BigDecimal("50000"),
            knownCostQuantity = BigDecimal("100"),
            unknownCostQuantity = BigDecimal.ZERO,
            totalInvested = BigDecimal("50000"),
            avgCost = BigDecimal("500"),
            avgCostKnownPortion = BigDecimal("500"),
            quality = DataQuality.COMPLETE,
        )
        val (openLots, skipped) = LedgerTaxMapper.mapOpenLots(
            listOf(holding),
            { BigDecimal("600") },
            {
                TaxInstrumentInfo(
                    name = "Parag Parikh Flexi Cap Fund",
                    modelAssetClass = ModelAssetClass.MUTUAL_FUND,
                    amfiCategory = "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)",
                )
            },
            asOf = LocalDate.of(2026, 6, 1),
        )
        assertEquals(0, skipped)
        assertEquals(TaxAssetClass.EQUITY_MF, openLots.single().assetClass)
        assertEquals(true, openLots.single().sttPaidOnTransfer)
        val report = Harvesting.analyse(openLots, emptyList(), LocalDate.of(2026, 6, 1))
        assertEquals(1, report.gainCandidates.size)
        assertEquals(
            0,
            BigDecimal("10000").compareTo(report.gainCandidates.single().unrealisedGain),
        )
    }

    @Test
    fun `override codec round trips and drops malformed lines`() {
        val overrides = listOf(
            TaxOverride(
                key = "INF879O01027",
                taxAssetClass = TaxAssetClass.EQUITY_MF,
                fmv31Jan2018PerUnit = BigDecimal("42.5"),
                sttPaidOnTransfer = false,
            ),
            TaxOverride(key = "scheme:122639", sgbHeldFromOriginalIssue = true),
            TaxOverride(key = "empty"), // not stored
        )
        val decoded = TaxOverrideCodec.decode(TaxOverrideCodec.encode(overrides))
        assertEquals(2, decoded.size)
        assertEquals(TaxAssetClass.EQUITY_MF, decoded["INF879O01027"]!!.taxAssetClass)
        assertEquals(
            0,
            BigDecimal("42.5").compareTo(decoded["INF879O01027"]!!.fmv31Jan2018PerUnit!!),
        )
        assertEquals(false, decoded["INF879O01027"]!!.sttPaidOnTransfer)
        assertEquals(true, decoded["scheme:122639"]!!.sgbHeldFromOriginalIssue)

        val malformed = TaxOverrideCodec.decode(
            "bad|NOPE|||||\nbad2||not-a-number||||\nbad3|||||x|\nok|EQUITY_MF|||||",
        )
        assertEquals(setOf("ok"), malformed.keys)
        assertTrue(TaxOverrideCodec.decode(null).isEmpty())
        assertTrue(TaxOverrideCodec.decode("").isEmpty())
    }

    @Test
    fun `override key prefers isin then scheme then symbol`() {
        assertEquals(
            "INF879O01027",
            TaxOverride.keyFor(
                Instrument(
                    assetClass = ModelAssetClass.MUTUAL_FUND, name = "F",
                    isin = "INF879O01027", schemeCode = "122639",
                ),
            ),
        )
        assertEquals(
            "scheme:122639",
            TaxOverride.keyFor(
                Instrument(
                    assetClass = ModelAssetClass.MUTUAL_FUND, name = "F",
                    schemeCode = "122639",
                ),
            ),
        )
        assertEquals(
            "symbol:SGBFEB32",
            TaxOverride.keyFor(
                Instrument(
                    assetClass = ModelAssetClass.SGB, name = "SGB",
                    symbol = "sgbfeb32",
                ),
            ),
        )
    }

    @Test
    fun `user class override beats allocation percentages`() {
        // Percentages say equity-oriented (70%), the user said specified:
        // the mapped lot must not carry percentages that re-derive equity.
        val lot = mapped(
            TaxInstrumentInfo(
                name = "Some Fund",
                modelAssetClass = ModelAssetClass.MUTUAL_FUND,
                override = TaxOverride(
                    key = "k", taxAssetClass = TaxAssetClass.DEBT_MF_SPECIFIED,
                ),
                fundEquityPct = BigDecimal("70"),
            ),
        )
        assertEquals(TaxAssetClass.DEBT_MF_SPECIFIED, lot.assetClass)
        assertNull(lot.fundEquityPct)
        assertEquals(
            com.homefolio.tax.Term.DEEMED_SHORT,
            GainsClassifier.classify(lot).term,
        )
    }

    @Test
    fun `foreign share is not taxed under indian equity special rates`() {
        val resolved = LedgerTaxMapper.resolve(
            TaxInstrumentInfo(
                name = "Apple Inc",
                isin = "US0378331005",
                modelAssetClass = ModelAssetClass.EQUITY,
                currency = "USD",
            ),
            saleDate = LocalDate.of(2026, 6, 1),
        )
        assertEquals(TaxAssetClass.OTHER_CAPITAL_ASSET, resolved.taxAssetClass)
        assertNull(resolved.sttPaidOnTransfer)
    }

    @Test
    fun `bundled fmv table is not attached to non equity classes`() {
        // Reliance ISIN is in the 2018 table, but as an OTHER holding
        // (not a 112A class) no grandfathering value may attach.
        val resolved = LedgerTaxMapper.resolve(
            TaxInstrumentInfo(
                name = "Reliance Industries",
                isin = "INE002A01018",
                modelAssetClass = ModelAssetClass.OTHER,
            ),
            saleDate = LocalDate.of(2026, 6, 1),
        )
        assertNull(resolved.fmv31Jan2018PerUnit)
    }
}
