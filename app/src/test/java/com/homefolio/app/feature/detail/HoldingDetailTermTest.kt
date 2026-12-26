package com.homefolio.app.feature.detail

import com.homefolio.tax.AssetClass as TaxAssetClass
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HoldingDetailTermTest {

    private val asOf: LocalDate = LocalDate.of(2026, 12, 26)

    @Test
    fun `listed equity exact 12 month anniversary is still short term`() {
        assertEquals(
            "short-term",
            termLabel(LocalDate.of(2025, 12, 26), asOf, TaxAssetClass.LISTED_EQUITY),
        )
        assertEquals(
            "long-term",
            termLabel(LocalDate.of(2025, 12, 25), asOf, TaxAssetClass.LISTED_EQUITY),
        )
    }

    @Test
    fun `other mutual fund uses 24 month threshold after Budget 2024`() {
        assertEquals(
            "short-term",
            termLabel(LocalDate.of(2024, 12, 26), asOf, TaxAssetClass.MF_OTHER),
        )
        assertEquals(
            "long-term",
            termLabel(LocalDate.of(2024, 12, 25), asOf, TaxAssetClass.MF_OTHER),
        )
    }

    @Test
    fun `specified debt fund acquired on or after Apr 2023 is always short term`() {
        assertEquals(
            "short-term",
            termLabel(LocalDate.of(2023, 4, 1), asOf, TaxAssetClass.DEBT_MF_SPECIFIED),
        )
        // Pre-1-Apr-2023 specified debt fund still becomes long-term after 24 months.
        assertEquals(
            "long-term",
            termLabel(LocalDate.of(2023, 3, 31), asOf, TaxAssetClass.DEBT_MF_SPECIFIED),
        )
    }

    @Test
    fun `unknown date and non-capital-gains asset classes are honest`() {
        assertEquals("date unknown", termLabel(null, asOf, TaxAssetClass.LISTED_EQUITY))
        assertEquals("—", termLabel(LocalDate.of(2020, 1, 1), asOf, null))
    }
}
