package com.homefolio.ledger

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.abs

/**
 * Oracle values from tools/differential/gen_tax.py (Chavanni
 * @82c60bf), fixture core/tax/.../differential/tax/tax.json kinds
 * xirr/period_start. Oracle rate_pct is quantised to 0.1pp, asserted
 * within 0.051pp; annualised/multi-root flags exact.
 */
class TaxParityRoundTest {

    private fun flows(vararg pairs: Pair<String, String>): List<CashFlow> =
        pairs.map { CashFlow(LocalDate.parse(it.first), BigDecimal(it.second)) }

    @Test
    fun `xirr oracle cases`() {
        val simple = Xirr.calculate(flows("2025-01-01" to "-100000", "2025-07-01" to "110000"))
        assertTrue(simple is XirrResult.Success)
        simple as XirrResult.Success
        assertEquals(false, simple.annualised)
        assertEquals(false, simple.multiRootWarning)
        assertTrue(abs(simple.rate * 100 - 10.0) <= 0.051, "rate ${simple.rate}")

        val annual = Xirr.calculate(flows("2023-01-01" to "-100000", "2025-01-01" to "121000"))
        assertTrue(annual is XirrResult.Success)
        annual as XirrResult.Success
        assertEquals(true, annual.annualised)
        assertEquals(false, annual.multiRootWarning)
        assertTrue(abs(annual.rate * 100 - 10.0) <= 0.051, "rate ${annual.rate}")

        // Two roots (~10% and ~20%): oracle warns and reports the
        // root closest to 12% (10.3% quantised).
        val multi = Xirr.calculate(
            flows("2020-01-01" to "-100", "2021-01-01" to "230", "2022-01-01" to "-132"),
        )
        assertTrue(multi is XirrResult.Success)
        multi as XirrResult.Success
        assertEquals(true, multi.annualised)
        assertEquals(true, multi.multiRootWarning)
        assertTrue(abs(multi.rate * 100 - 10.3) <= 0.051, "rate ${multi.rate}")

        val noSign = Xirr.calculate(flows("2023-01-01" to "-100", "2025-01-01" to "-50"))
        assertTrue(noSign is XirrResult.NoSolution)

        // Root beyond +10000% is outside the oracle search range.
        val beyond = Xirr.calculate(flows("2023-01-01" to "-100", "2025-01-01" to "2000000"))
        assertTrue(beyond is XirrResult.NoSolution, "was $beyond")
    }

    @Test
    fun `xirr close roots tangent root and endpoints`() {
        // Roots at 10.2% and 10.8%: both inside one old 1pp grid
        // cell, so only the derivative search separates them.
        val close = Xirr.calculate(
            flows("2022-01-01" to "-100", "2023-01-01" to "221",
                "2024-01-01" to "-122.1016"),
        )
        assertTrue(close is XirrResult.Success, "was $close")
        close as XirrResult.Success
        assertTrue(close.multiRootWarning)
        assertEquals(0.108, close.rate, 1e-6) // closest to 12%

        // Tangent (double) root at 10.5%: no sign change anywhere.
        val tangent = Xirr.calculate(
            flows("2022-01-01" to "-100", "2023-01-01" to "221",
                "2024-01-01" to "-122.1025"),
        )
        assertTrue(tangent is XirrResult.Success, "was $tangent")
        tangent as XirrResult.Success
        assertEquals(false, tangent.multiRootWarning)
        assertEquals(0.105, tangent.rate, 1e-6)

        // A hair past tangent: no root, Decimal confirmation must
        // not invent one from float cancellation.
        val nearTangent = Xirr.calculate(
            flows("2022-01-01" to "-100", "2023-01-01" to "221",
                "2024-01-01" to "-122.102500001"),
        )
        assertTrue(nearTangent is XirrResult.NoSolution, "was $nearTangent")

        // Exact roots at both ends of the search range.
        val high = Xirr.calculate(
            flows("2023-01-01" to "-100", "2024-01-01" to "10100"),
        )
        assertTrue(high is XirrResult.Success, "was $high")
        assertEquals(100.0, (high as XirrResult.Success).rate, 1e-6)
        val low = Xirr.calculate(
            flows("2023-01-01" to "-1000000", "2024-01-01" to "1"),
        )
        assertTrue(low is XirrResult.Success, "was $low")
        assertEquals(-0.999999, (low as XirrResult.Success).rate, 1e-9)
    }

    @Test
    fun `period start oracle cases case sensitive`() {
        val today = LocalDate.of(2026, 12, 30)
        assertEquals(LocalDate.of(2026, 11, 30), Overview.periodStart("1M", today))
        assertEquals(LocalDate.of(2026, 7, 1), Overview.periodStart("6M", today))
        assertEquals(LocalDate.of(2025, 12, 30), Overview.periodStart("1Y", today))
        assertEquals(LocalDate.of(2021, 12, 31), Overview.periodStart("5Y", today))
        assertEquals(LocalDate.of(2026, 4, 1), Overview.periodStart("FY", today))
        assertEquals(LocalDate.of(2026, 1, 1), Overview.periodStart("CY", today))
        assertEquals(LocalDate.of(2000, 1, 1), Overview.periodStart("ALL", today))
        // Oracle is case-sensitive: lowercase is unknown -> ALL.
        assertEquals(LocalDate.of(2000, 1, 1), Overview.periodStart("1m", today))
    }
}
