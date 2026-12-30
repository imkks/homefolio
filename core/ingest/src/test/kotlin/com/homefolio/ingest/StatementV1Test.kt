package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Mirrors Chavanni standard_statement/chavanni_csv validation. */
class StatementV1Test {

    @Test
    fun `statement v1 imports events and snapshots`() {
        val json = """
            {
              "format": "statement-v1",
              "events": [
                {"account": "12345678", "pan": "ABCDE1234F",
                 "kind": "equity", "isin": "INE002A01018",
                 "ticker": "RELIANCE", "name": "Reliance Industries",
                 "event_type": "BUY", "trade_date": "2024-04-01",
                 "quantity": "10", "price": "2500.50",
                 "amount": "25005", "fees": "20"},
                {"account": "12345678", "kind": "mutual_fund",
                 "isin": "INF204KB14I2", "name": "Example Fund",
                 "event_type": "DIVIDEND_REINVEST",
                 "trade_date": "2024-04-02", "quantity": "5",
                 "price": "100", "amount": "500"},
                {"kind": "epf", "name": "EPF", "event_type": "CONTRIBUTION",
                 "trade_date": "2024-04-01", "amount": "1800"}
              ],
              "snapshots": [
                {"kind": "equity", "isin": "INE002A01018",
                 "name": "Reliance Industries", "as_of": "2024-04-30",
                 "reported_units": "10", "reported_value": "26000"}
              ]
            }
        """.trimIndent()
        val result = StatementV1Parser.parse(json.toByteArray())
        assertEquals(SourceKind.STATEMENT_V1, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(TxType.DIVIDEND_REINVEST, result.transactions[1].type)
        // PAN stored masked only.
        assertEquals("XXXXX1234F", result.panMasked)
        assertEquals(1, result.holdings.size)
        assertEquals(
            0, BigDecimal("10").compareTo(result.holdings.single().quantity),
        )
        // EPF row skipped and counted, never imported as equity.
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.any { "epf" in it })
    }

    @Test
    fun `statement v1 strict validation names the field`() {
        val numericDecimal = """
            {"format": "statement-v1", "events": [
              {"kind": "equity", "name": "X", "event_type": "BUY",
               "trade_date": "2024-04-01", "quantity": 10}
            ]}
        """.trimIndent()
        val error = assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(numericDecimal.toByteArray())
        }
        assertTrue(error.message!!.contains("events[0].quantity"))

        val unknownKey = """
            {"format": "statement-v1", "events": [
              {"kind": "equity", "name": "X", "event_type": "BUY",
               "trade_date": "2024-04-01", "surprise": "1"}
            ]}
        """.trimIndent()
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(unknownKey.toByteArray())
            }.message!!.contains("surprise"),
        )

        val wrongFormat = """{"format": "statement-v2", "events": []}"""
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(wrongFormat.toByteArray())
        }
        val constant = """
            {"format": "statement-v1", "events": [
              {"kind": "equity", "name": "X", "event_type": "BUY",
               "trade_date": "2024-04-01", "quantity": NaN}
            ]}
        """.trimIndent()
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(constant.toByteArray())
        }
    }

    @Test
    fun `chavanni csv detected by headings and imported`() {
        val csv = """
            account,pan,kind,isin,ticker,name,event_type,trade_date,quantity,price,amount,fees
            12345678,ABCDE1234F,equity,INE002A01018,RELIANCE,Reliance,BUY,2024-04-01,10,2500,25000,20
            FOLIO1,,mutual_fund,INF204KB14I2,,Example Fund,OPENING_LOT,2023-04-01,100,50,5000,0
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.CHAVANNI_CSV, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(TxType.PURCHASE, result.transactions[1].type)
        assertEquals("XXXXX1234F", result.transactions[0].panMasked)
    }

    @Test
    fun `chavanni csv refuses spreadsheet damage`() {
        val decimalComma = """
            account,kind,name,event_type,trade_date,quantity,price,amount
            1,equity,X,BUY,2024-04-01,"10,5",100,1050
        """.trimIndent()
        val error = assertThrows(StatementValidationException::class.java) {
            TabularParsers.parseCsv(decimalComma.toByteArray())
        }
        assertTrue(error.message!!.contains("dot for decimals"))

        val shortened = """
            account,kind,name,event_type,trade_date,quantity,price,amount
            1.20816E+15,equity,X,BUY,2024-04-01,10,100,1000
        """.trimIndent()
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                TabularParsers.parseCsv(shortened.toByteArray())
            }.message!!.contains("shortened"),
        )

        val badDate = """
            account,kind,name,event_type,trade_date,quantity,price,amount
            1,equity,X,BUY,01-04-2024,10,100,1000
        """.trimIndent()
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                TabularParsers.parseCsv(badDate.toByteArray())
            }.message!!.contains("2024-06-15"),
        )
    }

    @Test
    fun `statement v1 decimal date and field bounds`() {
        fun statement(event: String): ByteArray =
            """{"format":"statement-v1","events":[$event]}""".toByteArray()
        val base = """"kind":"equity","name":"X","event_type":"BUY",""" +
            """"trade_date":"2024-04-01""""
        // 21 integer digits and 21 decimal places are out of range.
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("{$base,\"quantity\":\"123456789012345678901\"}"),
                )
            }.message!!.contains("out of range"),
        )
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("{$base,\"quantity\":\"0.123456789012345678901\"}"),
                )
            }.message!!.contains("out of range"),
        )
        // Bad ISIN, out-of-range year, overlong field.
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("{$base,\"isin\":\"NOTANISIN123\"}"),
                )
            }.message!!.contains("events[0].isin"),
        )
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement(
                        """{"kind":"equity","name":"X","event_type":"BUY",""" +
                            """"trade_date":"1899-04-01"}""",
                    ),
                )
            }.message!!.contains("out of range"),
        )
        assertTrue(
            assertThrows(StatementValidationException::class.java) {
                StatementV1Parser.parse(
                    statement("{$base,\"ticker\":\"${"A".repeat(301)}\"}"),
                )
            }.message!!.contains("more than 300 characters"),
        )
        // Bounds apply even to kinds that are skipped, and to
        // boolean/date fields the importer does not model.
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(
                statement(
                    """{"kind":"epf","name":"EPF","event_type":"CONTRIBUTION",""" +
                        """"trade_date":"2024-04-01","amount":"1,000"}""",
                ),
            )
        }
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(
                statement("{$base,\"original_acq_date\":\"01-04-2024\"}"),
            )
        }
        // Title must be a bounded string.
        assertThrows(StatementValidationException::class.java) {
            StatementV1Parser.parse(
                """{"format":"statement-v1","title":42,"events":[]}"""
                    .toByteArray(),
            )
        }
    }

    @Test
    fun `statement v1 strict json numbers and string escapes`() {
        fun raw(json: String) = StatementV1Parser.parse(json.toByteArray())
        for (bad in listOf("01", "1.", "1e", "+1", "--1", "1.2.3")) {
            assertThrows(StatementValidationException::class.java) {
                raw("""{"format":"statement-v1","events":[],"notes":$bad}""")
            }
        }
        // Unpaired surrogate and signed hex are not valid JSON strings.
        assertThrows(StatementValidationException::class.java) {
            raw("""{"format":"statement-v1","events":[],"title":"\uD800x"}""")
        }
        assertThrows(StatementValidationException::class.java) {
            raw("""{"format":"statement-v1","events":[],"title":"\u+123"}""")
        }
        // A proper surrogate pair parses.
        val ok = raw(
            """{"format":"statement-v1","events":[],"title":"\uD83D\uDE00"}""",
        )
        assertEquals(0, ok.transactions.size)
    }
}
