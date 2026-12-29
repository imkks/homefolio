package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class CasparserJsonTest {

    @Test
    fun `looksLikeCasparserJson distinguishes casparser output from statement v1`() {
        val casJson = """{"statement_period":{"from":"2024-04-01","to":"2025-03-31"},"folios":[]}"""
        val v1Json = """{"format":"statement-v1","events":[]}"""
        assertTrue(CasparserJsonParser.looksLikeCasparserJson(casJson.toByteArray()))
        assertFalse(CasparserJsonParser.looksLikeCasparserJson(v1Json.toByteArray()))
    }

    @Test
    fun `parses holdings transactions amfi code masks pan and routes through staged emitter`() {
        val json = """
            {
              "statement_period": {"from": "2024-04-01", "to": "2025-03-31"},
              "investor_info": {"name": "Test Holder", "pan": "$SYNTHETIC_PAN"},
              "cas_type": "DETAILED",
              "file_type": "CAMS",
              "parse_warnings": ["Check running balance for $SYNTHETIC_PAN"],
              "folios": [
                {
                  "folio": "12345678 / 90",
                  "amc": "PPFAS Mutual Fund",
                  "PAN": "$SYNTHETIC_PAN",
                  "schemes": [
                    {
                      "scheme": "Parag Parikh Flexi Cap Fund - Direct Plan - Growth",
                      "rta_code": "PP001",
                      "rta": "CAMS",
                      "isin": "INF879O01027",
                      "amfi": "122639",
                      "open": "0.000",
                      "close": "100.000",
                      "valuation": {
                        "date": "2025-03-31",
                        "nav": "85.5000",
                        "cost": "7000.00",
                        "value": "8550.00"
                      },
                      "transactions": [
                        {
                          "date": "2024-05-01",
                          "description": "Purchase",
                          "amount": "7000.00",
                          "units": "100.000",
                          "nav": "70.0000",
                          "nav_derived": false,
                          "balance": "100.000",
                          "type": "PURCHASE"
                        },
                        {
                          "date": "2024-05-01",
                          "description": "Stamp Duty",
                          "amount": "0.35",
                          "units": null,
                          "nav": null,
                          "balance": null,
                          "type": "STAMP_DUTY_TAX"
                        },
                        {
                          "date": "2024-06-01",
                          "description": "Purchase",
                          "amount": "1000.00",
                          "units": "12.500",
                          "nav": "80.0000",
                          "nav_derived": true,
                          "balance": "112.500",
                          "type": "PURCHASE"
                        },
                        {
                          "date": "2024-06-02",
                          "description": "Payment Rejected Reversal",
                          "amount": "-1000.00",
                          "units": "-12.500",
                          "nav": "80.0000",
                          "balance": "100.000",
                          "type": "REVERSAL"
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val result = CasparserJsonParser.parse(json.toByteArray())
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        assertEquals(LocalDate.of(2024, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2025, 3, 31), result.periodEnd)
        assertFalse(result.toString().contains(SYNTHETIC_PAN), "raw PAN leaked")

        val holding = result.holdings.single()
        assertEquals("INF879O01027", holding.instrument.isin)
        assertEquals("122639", holding.rawFields["amfiCode"])
        assertEquals("7000.00", holding.rawFields["costValue"])
        assertEquals(0, BigDecimal("100.000").compareTo(holding.quantity))
        assertEquals(0, BigDecimal("85.5000").compareTo(holding.price))
        assertEquals(0, BigDecimal("8550.00").compareTo(holding.currentValue))
        assertEquals(LocalDate.of(2025, 3, 31), holding.asOfDate)
        assertEquals("XXXXXXX8/90", holding.instrument.folioMasked)

        // Stamp duty allocated to purchase; reversal pair cancelled.
        val tx = result.transactions.single()
        assertEquals(TxType.PURCHASE, tx.type)
        assertEquals(0, BigDecimal("100.000").compareTo(tx.quantity))
        assertEquals(0, BigDecimal("7000.00").compareTo(tx.amount))
        assertEquals(0, BigDecimal("0.35").compareTo(tx.charges))
        assertTrue(result.skippedRows >= 2)
    }

    @Test
    fun `invalid utf8 and malformed json raise validation exception`() {
        assertThrows(StatementValidationException::class.java) {
            CasparserJsonParser.parse(byteArrayOf(0x7B, 0xFF.toByte(), 0x7D))
        }
        assertThrows(StatementValidationException::class.java) {
            CasparserJsonParser.parse("""{"folios": "not-an-array"}""".toByteArray())
        }
    }
}
