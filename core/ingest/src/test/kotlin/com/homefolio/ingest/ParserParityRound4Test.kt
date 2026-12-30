package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Parser parity Round 4 FINAL critique A (MF CAS + depository).
 * Oracle: Chavanni cas_pdf.py / mfcentral_cas.py / cdsl_dpc9.py and
 * the ledger helpers they call (quality.py is_bonus_credit,
 * disclosure_rows.py isin_security_kind), read as static text.
 * All fixtures synthetic.
 */
class ParserParityRound4Test {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected got $actual",
        )

    private fun mfCentral(body: String): ParseResult =
        CasTextParsers.parseText(
            """
            MFCentral Consolidated Account Statement
            PAN: ABCDE1234F
            (From Date: 01-Apr-2023 To Date: 31-Mar-2024)
            $body
            """.trimIndent(),
        )

    private val scheme =
        "INF123A45679 - Synthetic Flexi Cap Fund Direct Growth"

    // mfcentral_cas.py:702-706 + cas_pdf.py:1027-1055: a rejected
    // purchase with negative units cancels the exact prior leg even
    // with no balance column to prove the opposite movement. The
    // dead-trade gate must not keep the taxable purchase.
    @Test
    fun `rejected purchase cancels exact prior leg without balance column`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            $scheme
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000
            02-Apr-2023 Purchase Rejected (5,000.00) (50.000) 100.0000
            Closing Unit Balance: 0.000
            """,
        )
        assertTrue(
            result.transactions.isEmpty(),
            result.transactions.toString(),
        )
        assertTrue(result.warnings.any { "Matched and cancelled" in it })
    }

    // mfcentral_cas.py:933-963 _reclassify_after_sign_flip: direction
    // comes from the flipped sign only, not the printed "out" word.
    @Test
    fun `sign fix gift direction from flipped sign not wording`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            $scheme
            Opening Unit Balance: 100.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Gift Out (500.00) (5.000) 100.0000 105.000
            Closing Unit Balance: 105.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
        assertEquals("GIFT_IN", tx.rawFields["mfRawType"])
    }

    // mfcentral_cas.py:984-991 page-break dedupe compares parsed
    // values: reformatted repeat print is still the same row.
    @Test
    fun `page break dedupe ignores numeric formatting`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            $scheme
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Page 1 of 2
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase 5000.0 50.0 100.0 50.0
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(
            1, result.transactions.size,
            result.transactions.toString(),
        )
        assertTrue(result.warnings.any { "page-break duplicate" in it })
    }

    // cas_pdf.py:1056-1067 + 1072-1101: an unmatched reversal is a
    // transfer leg, not a buy leg, so same-date stamp duty must not
    // allocate onto it.
    @Test
    fun `stamp duty does not allocate to unmatched reversal leg`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            $scheme
            Opening Unit Balance: 150.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase Dishonoured (5,000.00) (50.000) 100.0000 100.000
            01-Apr-2023 Stamp Duty 0.50 -- -- 100.000
            Closing Unit Balance: 100.000
            """,
        )
        val transfer = result.transactions.first {
            it.type == TxType.TRANSFER_OUT
        }
        // Oracle fees default to 0 (cas_pdf.py:1201), never null;
        // stamp duty still must not allocate onto the transfer.
        assertEquals(
            0, BigDecimal.ZERO.compareTo(transfer.charges),
            "transfer charges expected 0 got ${transfer.charges}",
        )
        assertNull(transfer.rawFields["stampDuty"])
        assertTrue(
            result.transactions.any {
                it.type == TxType.CHARGE &&
                    it.warnings.any { w -> "standalone" in w }
            },
            result.transactions.toString(),
        )
    }

    // cas_pdf.py:1136-1151 emit drops zero-unit non-dividend legs;
    // Homefolio keeps the row for review, untyped.
    @Test
    fun `explicit zero unit bonus row is review not typed trade`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            $scheme
            Opening Unit Balance: 100.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Bonus Units Allotted 0.00 0.000 100.0000 100.000
            Closing Unit Balance: 100.000
            """,
        )
        val tx = result.transactions.single()
        assertNull(tx.type)
        assertTrue(tx.warnings.any { "zero quantity" in it })
    }

    // quality.py:374-398: "Bonus Ltd" is a company name and a bonus
    // next to a transmission is not a nil-cost bonus credit; a
    // "CA Bonus" credit is, even beside a transfer word.
    @Test
    fun `dpc9 bonus credit wording matches quality oracle`() {
        fun costKnown(narration: String): String? {
            val text = "01~1200000087654321~ABCDE1234F~31032024\n" +
                "05~INE002A01018~RELIANCE INDUSTRIES LTD~CR~01042024~10~0~$narration\n"
            return TabularParsers.parseCsv(text.toByteArray())
                .transactions.single().rawFields["cost_known"]
        }
        assertEquals("false", costKnown("Bonus Ltd"))
        assertEquals("false", costKnown("Bonus transmission"))
        assertEquals("true", costKnown("CA Bonus transfer"))
        assertEquals("true", costKnown("Bonus Issue"))
    }

    // cdsl_dpc9.py:107-122 + disclosure_rows.py:90-104: a share ISIN
    // (security type 01) stays equity even if the name says Bond;
    // a non-share ISIN with a bond name is custom.
    @Test
    fun `dpc9 kind share isin beats bond name`() {
        val text = """
            01~1200000087654321~ABCDE1234F~31032024
            07~INE002A01018~ACME BOND LIMITED~10~1000.00
            07~INE123A07011~ACME TAX FREE BOND~5~5000.00
        """.trimIndent() + "\n"
        val holdings = TabularParsers.parseCsv(text.toByteArray()).holdings
        assertEquals(
            "equity",
            holdings.first { it.instrument.isin == "INE002A01018" }
                .rawFields["kind"],
        )
        assertEquals(
            "custom",
            holdings.first { it.instrument.isin == "INE123A07011" }
                .rawFields["kind"],
        )
    }

    // cdsl_dpc9.py:88-97 _dec is Python Decimal: exponent and
    // underscore forms are numbers, not malformed rows.
    @Test
    fun `dpc9 decimal exponent and underscore quantities`() {
        val text = "01~1200000087654321~ABCDE1234F~31032024\n" +
            "04~INE002A01018~RELIANCE INDUSTRIES LTD~1E+2~147456.00\n" +
            "04~INE040A01034~HDFC BANK LTD~1_5~24000.00\n"
        val holdings = TabularParsers.parseCsv(text.toByteArray()).holdings
        bd(
            "100",
            holdings.first { it.instrument.isin == "INE002A01018" }.quantity,
        )
        bd(
            "15",
            holdings.first { it.instrument.isin == "INE040A01034" }.quantity,
        )
    }
}
