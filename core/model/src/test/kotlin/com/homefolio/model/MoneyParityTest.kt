package com.homefolio.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Oracle values from tools/differential/gen_tax.py (Chavanni
 * @82c60bf) format_inr cases. Pinned divergence: oracle negative
 * uses Unicode minus (U+2212); Homefolio uses ASCII hyphen-minus
 * (existing UI/tests) — grouping/decimals asserted exact.
 */
class MoneyParityTest {

    @Test
    fun `indian grouping oracle cases`() {
        assertEquals("₹1,23,456.78", formatIndianAmount(BigDecimal("123456.78"), 2, "₹"))
        assertEquals("-₹1,234.00", formatIndianAmount(BigDecimal("-1234"), 2, "₹"))
        assertEquals("₹4,93,98,115", formatIndianAmount(BigDecimal("49398115.4"), 0, "₹"))
    }

    @Test
    fun `roundToPaisa strips sub-noise like oracle to_paisa`() {
        // without_noise quantises to 1e-12 HALF_UP first:
        // 100.0049999999999 -> 100.005000000000 -> 100.01 (oracle),
        // not 100.00.
        assertEquals(
            0,
            BigDecimal("100.01").compareTo(BigDecimal("100.0049999999999").roundToPaisa()),
        )
        assertEquals(
            0,
            BigDecimal("100.01").compareTo(BigDecimal("100.005").roundToPaisa()),
        )
        // Genuinely below the half-paisa at scale 12 stays down.
        assertEquals(
            0,
            BigDecimal("100.00").compareTo(BigDecimal("100.004999999999").roundToPaisa()),
        )
    }

    @Test
    fun `formatIndianAmount noise-strips like oracle format_inr`() {
        assertEquals(
            "₹100.01",
            formatIndianAmount(BigDecimal("100.0049999999999"), 2, "₹"),
        )
        assertEquals(
            "₹100.00",
            formatIndianAmount(BigDecimal("100.004999999999"), 2, "₹"),
        )
        // Noise-strip also decides the 0-decimal half.
        assertEquals(
            "₹101",
            formatIndianAmount(BigDecimal("100.4999999999999"), 0, "₹"),
        )
    }
}
