package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class AuditV044TaxTest {
    private fun lot(
        cost: String,
        sale: String,
        splitDate: LocalDate?,
        acquired: LocalDate = LocalDate.of(2020, 1, 1),
        saleDate: LocalDate = LocalDate.of(2024, 6, 1),
    ) = RealisedLot(
        id = "1", assetClass = AssetClass.LISTED_EQUITY, name = "X",
        quantity = BigDecimal("20"), acquisitionDate = acquired,
        costTotal = BigDecimal(cost), saleDate = saleDate,
        saleConsiderationTotal = BigDecimal(sale),
        fmv31Jan2018PerUnit = BigDecimal("500"),
        sttPaidOnAcquisition = true, sttPaidOnTransfer = true,
        splitDate = splitDate,
    )

    @Test fun `split gain term from split date loss from original`() {
        val gain = GainsClassifier.classify(
            lot("1000", "2000", LocalDate.of(2024, 1, 1)),
        )
        assertEquals(Term.SHORT, gain.term)
        val loss = GainsClassifier.classify(
            lot("2000", "1000", LocalDate.of(2024, 1, 1)),
        )
        assertEquals(Term.LONG, loss.term)
    }

    @Test fun `grandfathering needs acquisition and split before feb 2018`() {
        assertTrue(Grandfathering.appliesTo(
            LocalDate.of(2017, 1, 1), LocalDate.of(2017, 6, 1)))
        assertFalse(Grandfathering.appliesTo(
            LocalDate.of(2017, 1, 1), LocalDate.of(2024, 1, 1)))
        val classified = GainsClassifier.classify(lot(
            "1000", "20000", LocalDate.of(2024, 1, 1),
            acquired = LocalDate.of(2017, 1, 1),
            saleDate = LocalDate.of(2026, 6, 1),
        ))
        assertFalse(classified.grandfatheringApplied)
    }

    @Test fun `tax pack csv formula injection quoted and spaced`() {
        val estimate = TaxEstimator.estimate(
            listOf(lot("1000", "2000", null).copy(name = "=2+2,evil")),
            FiscalYear.of(LocalDate.of(2024, 6, 1)),
        )
        val pack = TaxPack.build(
            estimate,
            IncomeSummariser.summarise(
                emptyList(), FiscalYear.of(LocalDate.of(2024, 6, 1)),
            ),
        )
        val csv = pack.getValue("capital_gains.csv")
        assertTrue(csv.contains("\"'=2+2,evil\""), csv)
    }
}
