package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Golden tests mirroring Chavanni's MF CAS tests (static oracle):
 * tests/ingest/test_mfcentral_cas.py stamp/STT allocation (:121),
 * classifier precedence (:965), sign-fix + page-break dedupe +
 * purchase reversal (:1012), and cas_pdf.py staged reversal /
 * opening-lot gating. All PANs/ISINs synthetic.
 */
class MfCasStagedGoldenTest {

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

    // Chavanni test_mfcentral_cas.py:66-148 basic detailed scheme:
    // stamp duty attaches to same-date SIP buys, STT to redemption.
    @Test
    fun `stamp duty and stt allocate to same date legs`() {
        val result = mfCentral(
            """
            PPFAS Mutual Fund
            Folio No: 10293847/01
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            10-Jan-2024 Purchase - SIP 10,000.00 100.000 100.0000 100.000
            10-Jan-2024 Stamp Duty 0.50 -- -- 100.000
            15-Feb-2024 Purchase - SIP 20,000.00 160.000 125.0000 260.000
            15-Feb-2024 Stamp Duty 1.00 -- -- 260.000
            20-Mar-2024 Redemption (15,000.00) (100.000) 150.0000 160.000
            20-Mar-2024 STT Paid 0.15 -- -- 160.000
            Closing Unit Balance: 160.000
            NAV on 31-Mar-2024: INR 160.0000 Valuation on 31-Mar-2024: INR 25,600.00
            """,
        )
        assertEquals(3, result.transactions.size, result.warnings.toString())
        bd("0.50", result.transactions[0].charges)
        bd("0.50", BigDecimal(result.transactions[0].rawFields["stampDuty"]))
        bd("1.00", result.transactions[1].charges)
        assertEquals(TxType.REDEMPTION, result.transactions[2].type)
        // cas_pdf.py fees = stamp duty only; STT is detail/rawFields,
        // never charges (not a deductible transfer expense).
        bd("0", result.transactions[2].charges)
        bd("0.15", BigDecimal(result.transactions[2].rawFields["stt"]))
    }

    // cas_pdf.py:190-209 _allocate_proportional remainder conservation.
    @Test
    fun `allocate proportional conserves remainder`() {
        val shares = MfCasStaged.allocateProportional(
            BigDecimal("1.00"),
            listOf(BigDecimal("10000"), BigDecimal("30000")),
        )
        bd("0.25", shares[0])
        bd("0.75", shares[1])
        val thirds = MfCasStaged.allocateProportional(
            BigDecimal("0.05"),
            listOf(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE),
        )
        assertEquals(
            0,
            BigDecimal("0.05").compareTo(
                thirds.fold(BigDecimal.ZERO) { a, b -> a.add(b) },
            ),
        )
        // Zero weight sum -> equal split (cas_pdf.py:202-205).
        val equal = MfCasStaged.allocateProportional(
            BigDecimal("0.10"),
            listOf(BigDecimal.ZERO, BigDecimal.ZERO),
        )
        bd("0.05", equal[0])
        bd("0.05", equal[1])
        assertTrue(
            MfCasStaged.allocateProportional(
                BigDecimal.ZERO, listOf(BigDecimal.ONE),
            ).all { it.signum() == 0 },
        )
    }

    @Test
    fun `stamp duty splits proportionally across same date buys`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            10-Jan-2024 Purchase 10,000.00 100.000 100.0000 100.000
            10-Jan-2024 Purchase 30,000.00 300.000 100.0000 400.000
            10-Jan-2024 Stamp Duty 1.00 -- -- 400.000
            Closing Unit Balance: 400.000
            """,
        )
        assertEquals(2, result.transactions.size)
        bd("0.25", result.transactions[0].charges)
        bd("0.75", result.transactions[1].charges)
    }

    // Unallocated stamp duty stays visible (documented divergence
    // from cas_pdf.py dropping it).
    @Test
    fun `unallocated stamp duty kept as standalone charge`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            Date Transaction Amount Units Price Balance
            10-Jan-2024 Stamp Duty 0.50 -- -- 100.000
            Closing Unit Balance: 100.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.CHARGE, tx.type)
        assertTrue(tx.warnings.any { "no same-date purchase" in it })
    }

    // Chavanni test_mfcentral_cas.py:965-1010 classifier precedence.
    @Test
    fun `classifier precedence tax words and idcw option`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Redemption (Less STT) (1,500.00) (10.000) 150.0000 90.000
            02-Apr-2023 Purchase (Incl. Stamp Duty) 1,000.00 10.000 100.0000 100.000
            03-Apr-2023 IDCW Reinvestment (Net of TDS) 250.00 2.500 100.0000 102.500
            04-Apr-2023 IDCW Payout (Net of TDS) 450.00 -- -- 102.500
            05-Apr-2023 Redemption - IDCW Option (500.00) (5.000) 100.0000 97.500
            06-Apr-2023 Purchase - SIP - IDCW 500.00 5.000 100.0000 102.500
            07-Apr-2023 Merger Switch In - IDCW Payout 1,200.00 12.000 100.0000 114.500
            08-Apr-2023 Account info update 500.00 5.000 100.0000 119.500
            Closing Unit Balance: 119.500
            """,
        )
        assertEquals(
            listOf(
                TxType.REDEMPTION, TxType.PURCHASE,
                TxType.DIVIDEND_REINVEST,
                TxType.DIVIDEND, TxType.REDEMPTION, TxType.PURCHASE,
                TxType.TRANSFER_IN, null,
            ),
            result.transactions.map { it.type },
            result.warnings.toString(),
        )
        assertEquals(
            "SWITCH_IN_MERGER",
            result.transactions[6].rawFields["mfRawType"],
        )
    }

    // Chavanni test_mfcentral_cas.py:1012-1080 sign-fix, page-break
    // dedupe, unsigned purchase reversal cancels the purchase.
    @Test
    fun `sign fix page break dedupe and purchase reversal`() {
        val result = mfCentral(
            """
            PPFAS Mutual Fund
            Folio No: 10293847/01
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            10-Jan-2024 Purchase - SIP 10,000.00 100.000 100.0000 100.000
            15-Feb-2024 Redemption 2,200.00 20.000 110.0000 80.000
            Page 1 of 2
            Date Transaction Amount Units Price Balance
            15-Feb-2024 Redemption 2,200.00 20.000 110.0000 80.000
            10-Mar-2024 Purchase - SIP 1,100.00 10.000 110.0000 90.000
            10-Mar-2024 Purchase - SIP 1,100.00 10.000 110.0000 80.000
            Closing Unit Balance: 80.000
            NAV on 31-Mar-2024: INR 120.0000 Valuation on 31-Mar-2024: INR 9,600.00
            """,
        )
        val buys = result.transactions.filter { it.type == TxType.PURCHASE }
        val sells = result.transactions.filter { it.type == TxType.REDEMPTION }
        assertEquals(1, buys.size, result.transactions.toString())
        bd("100.000", buys[0].quantity)
        assertEquals(1, sells.size)
        bd("20.000", sells[0].quantity)
        assertTrue(result.warnings.any { "Matched and cancelled" in it })
        assertTrue(result.warnings.any { "page-break duplicate" in it })
    }

    // Chavanni test_mfcentral_cas.py:1081-1123 zero-unit stamp duty
    // repeated across a page break must not double-allocate.
    @Test
    fun `zero unit stamp duplicate across page break not double allocated`() {
        val result = mfCentral(
            """
            PPFAS Mutual Fund
            Folio No: 10293847/01
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            10-Jan-2024 Purchase - SIP 10,000.00 100.000 100.0000 100.000
            10-Jan-2024 Stamp Duty 0.50 -- -- 100.000
            Page 1 of 2
            Date Transaction Amount Units Price Balance
            10-Jan-2024 Stamp Duty 0.50 -- -- 100.000
            15-Feb-2024 Purchase - SIP 10,000.00 100.000 100.0000 200.000
            Closing Unit Balance: 200.000
            """,
        )
        assertEquals(2, result.transactions.size, result.warnings.toString())
        bd("0.50", result.transactions[0].charges)
        // Oracle fees default to 0 (cas_pdf.py:1201), never null.
        bd("0", result.transactions[1].charges)
    }

    // cas_pdf.py:1018-1068 unmatched reversal = non-taxable transfer;
    // bonus reversal matches by zero amount; cash-only reversal drops.
    @Test
    fun `unmatched and bonus reversal staging`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 150.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase Dishonoured (5,000.00) (50.000) 100.0000 100.000
            02-Apr-2023 Bonus Units Allotted -- 10.000 100.0000 110.000
            03-Apr-2023 Bonus Reversal -- (10.000) 100.0000 100.000
            04-Apr-2023 Reversal (500.00) -- -- 100.000
            Closing Unit Balance: 100.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_OUT, tx.type)
        assertTrue(tx.warnings.any { "non-taxable" in it })
        assertTrue(result.warnings.any { "Matched and cancelled" in it })
        assertTrue(result.warnings.any { "cash-only reversal" in it })
    }

    // cas_pdf.py:976 AMC + folio account identity.
    @Test
    fun `same folio under two amcs is two accounts`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            Beta Mutual Fund
            Folio No: 12345678
            INF109K01AB7 - Beta Liquid Fund Direct Growth
            Opening Unit Balance: 0.000
            Date Transaction Amount Units Price Balance
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(2, result.transactions.size, result.warnings.toString())
        assertTrue(
            result.transactions[0].instrument.folioMasked !=
                result.transactions[1].instrument.folioMasked,
        )
        assertEquals(
            "Alpha Mutual Fund",
            result.transactions[0].rawFields["amc"],
        )
        assertEquals(
            "Beta Mutual Fund",
            result.transactions[1].rawFields["amc"],
        )
    }

    // cas_pdf.py:1171-1216 MFCentral detailed period opening lot.
    @Test
    fun `mfcentral opening lot gated by source and dated before period`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            """,
        )
        val opening = result.holdings.single {
            it.rawFields["holdingKind"] == "opening"
        }
        bd("100.000", opening.quantity)
        assertEquals(LocalDate.of(2023, 3, 31), opening.asOfDate)
        assertEquals("true", opening.rawFields["periodOpeningBalance"])
        assertEquals("false", opening.rawFields["costKnown"])
        assertEquals("false", opening.rawFields["acquiredKnown"])
        val closing = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        assertEquals("false", closing.rawFields["openingLot"])
    }

    // cas_pdf.py:1218-1245 summary opening lot only when nothing
    // emitted; zero cost is none (cas_pdf.py:74-79).
    @Test
    fun `summary holding opening lot cost quality`() {
        val result = CasTextParsers.parseText(
            """
            CAMS Consolidated Account Summary
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Alpha Mutual Fund
            Folio No: 12345678
            Scheme Units NAV Cost Value
            INF123A45679 Synthetic Flexi Cap Fund Direct Growth 25.000 100.0000 2,000.00 2,500.00
            """.trimIndent(),
        )
        val holding = result.holdings.single {
            it.rawFields["holdingKind"] == "summary-opening"
        }
        assertEquals("true", holding.rawFields["openingLot"])
        assertEquals("true", holding.rawFields["costKnown"])
        assertEquals("false", holding.rawFields["acquiredKnown"])
        bd("80.0000", holding.averageCost)
    }

    // mfcentral_cas.py:708-740 gift-out magnitude and segregation.
    @Test
    fun `gift out magnitude and segregation direction`() {
        val result = mfCentral(
            """
            Alpha Mutual Fund
            Folio No: 12345678
            INF123A45679 - Synthetic Flexi Cap Fund Direct Growth
            Opening Unit Balance: 100.000
            Date Transaction Amount Units Price Balance
            01-Apr-2023 Gift Out 500.00 5.000 100.0000 95.000
            02-Apr-2023 Segregation (200.00) (2.000) 100.0000 93.000
            03-Apr-2023 Segregated Portfolio Allotment -- 2.000 100.0000 95.000
            Closing Unit Balance: 95.000
            """,
        )
        assertEquals(
            listOf(
                TxType.TRANSFER_OUT, TxType.REDEMPTION,
                TxType.CORPORATE_ACTION,
            ),
            result.transactions.map { it.type },
            result.warnings.toString(),
        )
        assertEquals(
            "gift", result.transactions[0].rawFields["transferReason"],
        )
    }

    // cas_pdf.py:1083-1084: TDS/MISC/UNKNOWN never stage, so they
    // are not in the reversal pool — a reversal whose exact opposite
    // is such a row stays unmatched (transfer), the row is neither
    // cancelled nor emitted as a cancelled leg, and a review row
    // flagged as a reversal cannot cancel a real purchase. At emit
    // MISC is auto-excluded counted-skipped (never NeedsReview);
    // TDS/figured UNKNOWN stay type=null review copies.
    @Test
    fun `review rows never enter reversal pool or cancelled legs`() {
        fun staged(
            raw: String,
            type: TxType?,
            units: String,
            amount: String,
            reversal: Boolean = false,
        ) = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF123A45679", name = "Synthetic Fund",
                folioMasked = "XXXX5678",
            ),
            type = type,
            rawType = raw,
            tradeDate = LocalDate.of(2023, 4, 1),
            quantity = BigDecimal(units).abs(),
            amount = BigDecimal(amount).abs(),
            rawFields = buildMap {
                put("mfRawType", raw)
                put("signedUnits", units)
                put("signedAmount", amount)
                if (reversal) put("mfReversal", "true")
            },
        )
        for (reviewRaw in listOf("TDS_TAX", "MISC", "UNKNOWN")) {
            // Legacy-typed review row (old TDS CHARGE shape) as the
            // only exact-opposite candidate for the reversal.
            val emitted = MfCasStaged.emit(
                listOf(
                    staged(reviewRaw, TxType.CHARGE, "10.000", "1000.00"),
                    staged(
                        "REVERSAL", TxType.TRANSFER_OUT,
                        "-10.000", "-1000.00", reversal = true,
                    ),
                ),
            )
            assertTrue(
                emitted.cancelledLegs.isEmpty(),
                "$reviewRaw must not emit cancelled legs: " +
                    emitted.cancelledLegs,
            )
            if (reviewRaw == "MISC") {
                // Auto-excluded: only the unmatched reversal emits.
                assertEquals(1, emitted.transactions.size)
                assertEquals(1, emitted.skippedRows)
                assertEquals(
                    TxType.TRANSFER_OUT, emitted.transactions[0].type,
                )
                bd("0", emitted.transactions[0].charges)
            } else {
                assertEquals(2, emitted.transactions.size)
                val review = emitted.transactions[0]
                assertEquals(reviewRaw, review.rawFields["mfRawType"])
                assertNull(review.type)
                assertNull(review.charges)
                // Reversal unmatched: non-taxable transfer, fees 0.
                assertEquals(
                    TxType.TRANSFER_OUT, emitted.transactions[1].type,
                )
                bd("0", emitted.transactions[1].charges)
            }
        }
        // A review row itself flagged reversal cancels nothing.
        val flagged = MfCasStaged.emit(
            listOf(
                staged("PURCHASE", TxType.PURCHASE, "10.000", "1000.00"),
                staged(
                    "TDS_TAX", null, "-10.000", "-1000.00",
                    reversal = true,
                ),
            ),
        )
        assertTrue(flagged.cancelledLegs.isEmpty())
        assertEquals(
            listOf(TxType.PURCHASE, null),
            flagged.transactions.map { it.type },
        )
        bd("0", flagged.transactions[0].charges)
    }
}
