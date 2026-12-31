package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Re-critique round (30 Dec 2026): ingest parsers not previously
 * line-diffed against Chavanni @82c60bf. Each test pins a divergence
 * found in that diff; oracle citations in the production code.
 */
class ParserParityRound5Test {

    @Test
    fun `sgb is tranche table not IN0020 prefix`() {
        // First SGB tranche ISIN (sgb_tranches.csv).
        assertTrue(looksLikeSgb("IN0020150085", "Sovereign Gold Bond", null))
        assertTrue(looksLikeSgb("IN0020150085", null, null))
        // A plain G-Sec shares the IN0020 prefix; oracle
        // is_mislabelled_gold_bond exists because CDSL/CAS once
        // labelled these SGB.
        assertFalse(looksLikeSgb("IN0020240011", "7.10% GS 2034", null))
        assertFalse(looksLikeSgb("IN0020240011", null, null))
    }

    @Test
    fun `groww price derived from amount over quantity 8dp`() {
        val csv = """
            Stock name,Symbol,ISIN,Type,Quantity,Value,Exchange,Exchange Order Id,Execution date and time,Order status
            Acme Ltd,ACME,INE123A01012,BUY,10,1234.56,NSE,ORD1,05/04/2024 10:15:00,Executed
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), fileName = "groww.csv")
        val tx = result.transactions.single()
        assertEquals(TxType.BUY, tx.type)
        // mapped.py _evaluate: (1234.56/10) quantize 8dp HALF_UP.
        assertEquals(0, BigDecimal("123.45600000").compareTo(tx.price))
        assertTrue(tx.warnings.any { "Price derived" in it })
    }

    @Test
    fun `future trade date is unclassified never silently imported`() {
        val csv = """
            Stock name,Symbol,ISIN,Type,Quantity,Value,Exchange,Exchange Order Id,Execution date and time,Order status
            Acme Ltd,ACME,INE123A01012,BUY,10,1234.56,NSE,ORD1,05/04/2099 10:15:00,Executed
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), fileName = "groww.csv")
        val tx = result.transactions.single()
        assertNull(tx.type)
        assertTrue(tx.warnings.any { "after today" in it })
    }

    @Test
    fun `statement v1 currency INR accepted USD refused loudly`() {
        val inr = """
            {"format": "statement-v1", "events": [
              {"kind": "equity", "name": "Acme", "event_type": "BUY",
               "trade_date": "2024-04-01", "quantity": "10",
               "price": "100", "amount": "1000", "currency": "INR"}
            ]}
        """.trimIndent()
        assertEquals(1, StatementV1Parser.parse(inr.toByteArray()).transactions.size)

        val usd = inr.replace("\"INR\"", "\"USD\"")
        val error = assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(usd.toByteArray())
        }
        assertTrue("currency" in error.message.orEmpty())
    }

    @Test
    fun `statement v1 decimal bounds are oracle 15 and 8`() {
        // ledger/mutations.py:522-523 MAX_INTEGER_DIGITS=15,
        // MAX_DECIMAL_PLACES=8 via check_event_decimal_bounds.
        val tooBig = """
            {"format": "statement-v1", "events": [
              {"kind": "equity", "name": "Acme", "event_type": "BUY",
               "trade_date": "2024-04-01", "quantity": "1234567890123456",
               "price": "100", "amount": "1000"}
            ]}
        """.trimIndent()
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(tooBig.toByteArray())
        }
        val tooPrecise = tooBig.replace(
            "\"1234567890123456\"", "\"1.123456789\"",
        )
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(tooPrecise.toByteArray())
        }
    }

    @Test
    fun `column mapper number bounds are oracle 15 and 8`() {
        assertTrue(
            ColumnMapper.parseMappedNumber("1234567890123456").error != null,
        )
        assertTrue(
            ColumnMapper.parseMappedNumber("1.123456789").error != null,
        )
        assertTrue(
            ColumnMapper.parseMappedNumber("123456789012345.12345678")
                .error == null,
        )
    }
}
