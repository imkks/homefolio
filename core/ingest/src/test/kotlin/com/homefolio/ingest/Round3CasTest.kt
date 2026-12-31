package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Round-3 fixer coverage for Cas.kt P0s not already pinned by
 * AdversarialRound2Test / AdversarialCasTest. All data synthetic.
 */
class Round3CasTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected got $actual",
        )

    private fun List<String>.anyContains(needle: String): Boolean =
        any { it.contains(needle, ignoreCase = true) }

    private fun mfCas(body: String): ParseResult = MutualFundCasParser.parse(
        """
        CAMS Consolidated Account Statement
        PAN: ABCDE1234F
        Period: 01-Apr-2023 to 31-Mar-2024
        """.trimIndent() + "\n" + body.trimIndent(),
    )

    private val scheme1 = "INF204K01UN9 - Alpha Flexi Cap Fund Direct Growth"
    private val scheme2 = "INF109K01AB7 - Beta Flexi Cap Fund Direct Growth"

    @Test
    fun `idcw reinvestment amount only imports with unknown quantity`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 IDCW Reinvestment 714.00
            Closing Unit Balance: 107.140
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND_REINVEST, tx.type)
        bd("714.00", tx.amount)
        assertNull(tx.quantity)
        assertTrue(tx.warnings.anyContains("no units"))
        assertTrue(tx.confidence < 0.8)
    }

    @Test
    fun `dishonoured purchase without balance stages as reversal`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase Dishonoured 5,000.00 50.000 100.0000
            Closing Unit Balance: 0.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
        assertTrue(result.warnings.anyContains("Unmatched"))
    }

    @Test
    fun `dishonoured purchase with balance falling flips to opposite leg`() {
        // Units were credited then reversed: balance falls by the
        // purchase units, proving the opposite leg really happened.
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 150.000
            01-Apr-2023 Purchase Dishonoured (5,000.00) (50.000) 100.0000 100.000
            Closing Unit Balance: 100.000
            """,
        )
        val tx = result.transactions.single()
        // Unmatched reversal stages as non-taxable transfer
        // (cas_pdf.py:1056-1067), not a taxable redemption.
        assertEquals(TxType.TRANSFER_OUT, tx.type)
        bd("50.000", tx.quantity)
    }

    @Test
    fun `rejected redemption without balance stages as reversal`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Redemption Rejected 5,000.00 50.000 100.0000
            Closing Unit Balance: 100.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
    }

    @Test
    fun `space grouped valuation reads whole`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 10,000.00 100.000 100.0000 100.000
            Closing Unit Balance: 100.000
            NAV on 31-Mar-2024: INR 100.0000 Valuation: INR 10 000.00
            """,
        )
        val closing = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        bd("10000.00", closing.currentValue)
    }

    @Test
    fun `summary and opening holdings carry opening lot markers`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            Folio No: 87654321
            Scheme Units NAV Value
            INF109K01AB7 Beta Flexi Cap Fund Direct Growth 25.000 100.0000 2,500.00
            """,
        )
        val opening = result.holdings.single {
            it.rawFields["holdingKind"] == "snapshot-reconcile"
        }
        bd("100.000", opening.quantity)
        // CAMS detailed: snapshot reconcile only, not an opening lot.
        assertEquals("false", opening.rawFields["openingLot"])
        assertEquals("true", opening.rawFields["snapshotReconcile"])
        val summary = result.holdings.single {
            it.rawFields["holdingKind"] == "summary-opening"
        }
        bd("25.000", summary.quantity)
        assertEquals("true", summary.rawFields["openingLot"])
        assertTrue(summary.warnings.anyContains("opening lot"))
        val closing = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        assertEquals("false", closing.rawFields["openingLot"])
    }

    @Test
    fun `folio masked collision never stores raw folio`() {
        val result = mfCas(
            """
            Folio No: 11115678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            Folio No: 22225678
            $scheme2
            Opening Unit Balance: 0.000
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertFalse(result.toString().contains("11115678"))
        assertFalse(result.toString().contains("22225678"))
        assertTrue(
            result.transactions[0].instrument.folioMasked !=
                result.transactions[1].instrument.folioMasked,
        )
    }

    @Test
    fun `merger leg without balance or signed units is unknown direction`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Merger of Alpha Fund with Beta Fund 5,000.00 50.000 100.0000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertNull(tx.type)
        assertTrue(tx.warnings.anyContains("merger"))
    }

    @Test
    fun `amount zero purchase caps confidence`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 0.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertTrue(tx.confidence < 0.8, "confidence=${tx.confidence}")
    }

    @Test
    fun `depository gsec transaction year is not quantity`() {
        val result = DepositoryCasParser.parse(
            """
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            DP ID: IN300000 Client ID: 12345678
            Period: 01-Apr-2023 to 31-Mar-2024
            Transaction Details
            02-Apr-2023 IN0020230018 7.18% GS 2033 Credit 500 101.20
            """.trimIndent(),
        )
        val tx = result.transactions.single()
        bd("500", tx.quantity)
        bd("101.20", tx.price)
        assertTrue(tx.instrument.name!!.contains("2033"))
    }
}
