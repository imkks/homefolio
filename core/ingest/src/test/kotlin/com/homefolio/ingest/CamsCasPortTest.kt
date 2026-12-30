package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Synthetic tests for the casparser CAMS/KFintech port
 * (CamsCasPort.kt) and the parity fixes around it. All PANs,
 * folios, ISINs and amounts are made up.
 */
class CamsCasPortTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected got $actual",
        )

    // ---- atom fixture helpers -------------------------------------
    private fun atom(y: Float, x: Float, text: String, endX: Float? = null) =
        CasPositionedAtom(
            page = 1,
            baselineY = y,
            x0 = x,
            x1 = endX ?: (x + text.length * 5f),
            height = 8f,
            text = text,
            fontName = "Helvetica",
        )

    /** Right-aligned numeric cell ending at [endX]. */
    private fun num(y: Float, endX: Float, text: String) =
        atom(y, endX - text.length * 5f, text, endX)

    private fun detailedAtoms(): List<List<CasPositionedAtom>> {
        val atoms = mutableListOf<CasPositionedAtom>()
        atoms += atom(40f, 40f, "Consolidated Account Statement")
        atoms += atom(55f, 40f, "01-Apr-2023 To 31-Mar-2024")
        atoms += atom(70f, 40f, "CAMSCASWS")
        atoms += atom(90f, 40f, "Alpha Mutual Fund")
        atoms += atom(
            110f, 40f,
            "Folio No: 012345678 / 90 PAN: ABCDE1234F KYC: OK",
        )
        atoms += atom(
            130f, 40f,
            "ABC123-Alpha Flexi Cap Fund - Growth - " +
                "ISIN: INF204K01UN9 Registrar : CAMS",
            endX = 560f,
        )
        atoms += atom(150f, 40f, "Opening Unit Balance: 100.000")
        // Header: Date Transaction Amount Units Price Unit / Balance
        atoms += atom(170f, 40f, "Date")
        atoms += atom(170f, 110f, "Transaction")
        atoms += num(170f, 360f, "Amount")
        atoms += num(170f, 430f, "Units")
        atoms += num(170f, 500f, "Price")
        atoms += atom(170f, 530f, "Unit", endX = 550f)
        atoms += atom(180f, 535f, "Balance", endX = 570f)
        fun row(
            y: Float, date: String, desc: String,
            amount: String?, units: String?, price: String?,
            balance: String?,
        ) {
            atoms += atom(y, 40f, date)
            atoms += atom(y, 110f, desc)
            amount?.let { atoms += num(y, 360f, it) }
            units?.let { atoms += num(y, 430f, it) }
            price?.let { atoms += num(y, 500f, it) }
            balance?.let { atoms += num(y, 570f, it) }
        }
        row(
            200f, "01-Apr-2023", "Purchase - SIP",
            "5,000.00", "50.000", "100.0000", "150.000",
        )
        row(
            215f, "01-Apr-2023", "Stamp Duty",
            "0.25", null, null, "150.000",
        )
        row(
            230f, "02-Apr-2023", "Bonus Units Allotted",
            "0.00", "10.000", "100.0000", "160.000",
        )
        row(
            245f, "03-Apr-2023", "Segregated Portfolio Allotment",
            null, "2.000", "100.0000", "162.000",
        )
        row(
            260f, "04-Apr-2023", "Purchase",
            "1,000.00", "10.000", "100.0000", "172.000",
        )
        row(
            275f, "05-Apr-2023", "Purchase Reversal",
            "(1,000.00)", "(10.000)", "100.0000", "162.000",
        )
        atoms += atom(300f, 40f, "Closing Unit Balance: 162.000")
        atoms += atom(
            315f, 40f, "NAV on 31-Mar-2024: INR 120.0000",
        )
        atoms += atom(
            330f, 40f, "Valuation on 31-Mar-2024: INR 19,440.00",
        )
        atoms += atom(345f, 40f, "Total Cost Value: 15,000.00")
        return listOf(atoms)
    }

    @Test
    fun `casparser detailed port reads columns classify and staged emit`() {
        val result = parseCamsCasAtoms(
            detailedAtoms(), SourceKind.CAMS_CAS, null,
        )!!
        assertEquals(SourceKind.CAMS_CAS, result.source)
        assertEquals(LocalDate.of(2023, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 3, 31), result.periodEnd)
        assertEquals("XXXXX1234F", result.panMasked)
        // Purchase + bonus + segregation; stamp allocated, the
        // purchase/reversal pair cancelled exactly.
        assertEquals(3, result.transactions.size, result.warnings.toString())
        val purchase = result.transactions[0]
        assertEquals(TxType.PURCHASE, purchase.type)
        assertEquals("PURCHASE_SIP", purchase.rawFields["mfRawType"])
        assertEquals("casparser-port", purchase.rawFields["parserPath"])
        assertEquals("Alpha Mutual Fund", purchase.rawFields["amc"])
        bd("0.25", purchase.charges)
        bd("50.000", purchase.quantity)
        // Leading-zero folio preserved in identity, masked display.
        assertEquals(
            mfFolioIdentityHash("Alpha Mutual Fund", "012345678/90"),
            purchase.rawFields["mfIdentityHash"],
        )
        assertNotEquals(
            mfFolioIdentityHash("Alpha Mutual Fund", "12345678/90"),
            purchase.rawFields["mfIdentityHash"],
        )
        val bonus = result.transactions[1]
        assertEquals("BONUS", bonus.rawFields["mfRawType"])
        assertEquals("true", bonus.rawFields["bonusCredit"])
        val segregation = result.transactions[2]
        assertEquals("SEGREGATION", segregation.rawFields["mfRawType"])
        assertEquals("false", segregation.rawFields["acquiredKnown"])
        assertEquals("false", segregation.rawFields["costKnown"])
        assertTrue(
            result.warnings.any { "cancelled leg" in it },
            result.warnings.toString(),
        )
        // Closing snapshot + snapshot-reconcile opening (no lot).
        val closing = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        bd("162.000", closing.quantity)
        assertEquals("false", closing.rawFields["openingLot"])
        val reconcile = result.holdings.single {
            it.rawFields["holdingKind"] == "snapshot-reconcile"
        }
        bd("100.000", reconcile.quantity)
        assertEquals("false", reconcile.rawFields["openingLot"])
        assertTrue(!result.toString().contains("ABCDE1234F"))
        assertTrue(!result.toString().contains("012345678"))
    }

    @Test
    fun `casparser summary port opening lot and amc folio key`() {
        val atoms = mutableListOf<CasPositionedAtom>()
        atoms += atom(40f, 40f, "Consolidated Account Summary")
        atoms += atom(55f, 40f, "As on 31-Mar-2024")
        atoms += atom(70f, 40f, "KFINCASWS")
        atoms += atom(90f, 40f, "Alpha Mutual Fund")
        // Header clusters
        atoms += atom(110f, 40f, "Folio")
        atoms += atom(110f, 68f, "No.")
        atoms += atom(110f, 120f, "ISIN")
        atoms += atom(110f, 220f, "Scheme")
        atoms += atom(110f, 255f, "Name")
        atoms += atom(110f, 380f, "Cost")
        atoms += atom(110f, 405f, "Value", endX = 445f)
        atoms += atom(110f, 455f, "Closing")
        atoms += atom(110f, 495f, "Unit")
        atoms += atom(120f, 495f, "Balance", endX = 545f)
        atoms += atom(110f, 560f, "NAV")
        atoms += atom(110f, 580f, "Date")
        atoms += atom(110f, 640f, "NAV", endX = 660f)
        atoms += atom(110f, 700f, "Market")
        atoms += atom(110f, 735f, "Value", endX = 775f)
        atoms += atom(110f, 790f, "Registrar")
        fun summaryRow(
            y: Float, folio: String, isin: String, scheme: String,
        ) {
            atoms += atom(y, 40f, folio)
            atoms += atom(y, 120f, isin)
            atoms += atom(y, 220f, scheme, endX = 370f)
            atoms += num(y, 440f, "2,000.00")
            atoms += num(y, 540f, "25.000")
            atoms += atom(y, 560f, "31-Mar-2024")
            atoms += num(y, 655f, "100.0000")
            atoms += num(y, 770f, "2,500.00")
            atoms += atom(y, 790f, "KFINTECH")
        }
        summaryRow(
            150f, "12345678", "INF204K01UN9",
            "ABC123-Alpha Flexi Cap Fund Growth",
        )
        // Same folio number under another AMC: a different account.
        atoms += atom(180f, 40f, "Beta Mutual Fund")
        summaryRow(
            200f, "12345678", "INF109K01AB7",
            "XYZ9-Beta Flexi Cap Fund Growth",
        )
        val result = parseCamsCasAtoms(
            listOf(atoms), SourceKind.KFINTECH_CAS, "ABCDE1234F",
        )!!
        assertEquals(SourceKind.KFINTECH_CAS, result.source)
        assertEquals(2, result.holdings.size, result.warnings.toString())
        assertTrue(result.holdings.all {
            it.rawFields["holdingKind"] == "summary-opening" &&
                it.rawFields["openingLot"] == "true" &&
                it.rawFields["costKnown"] == "true"
        })
        assertNotEquals(
            result.holdings[0].rawFields["mfIdentityHash"],
            result.holdings[1].rawFields["mfIdentityHash"],
        )
        bd("25.000", result.holdings[0].quantity)
        bd("80.0000", result.holdings[0].averageCost)
    }

    // ---- _classify.py table ---------------------------------------
    @Test
    fun `classify table from casparser _classify`() {
        fun type(desc: String, units: String?) =
            casparserTransactionType(
                desc, units?.let(::BigDecimal),
            ).first
        assertEquals(
            "DIVIDEND_REINVEST",
            type("Reinvestment of IDCW @ Rs. 1.50 per unit", "5"),
        )
        assertEquals(
            "DIVIDEND_PAYOUT",
            type("IDCW - Payout @ Rs.2.00", null),
        )
        assertEquals("STT_TAX", type("STT Paid", null))
        assertEquals("STAMP_DUTY_TAX", type("Stamp Duty", null))
        assertEquals("TDS_TAX", type("TDS on IDCW", null))
        assertEquals("MISC", type("Nominee Registration", null))
        // _classify.py:92-100 units-null admin rows -> MISC.
        assertEquals("MISC", type("Address Updated from KRA", null))
        assertEquals("MISC", type("Registration of Nominee", null))
        assertEquals("MISC", type("Cancelled", null))
        assertEquals("GIFT_IN", type("Gift In Folio No: 12345678", "5"))
        assertEquals("GIFT_OUT", type("Gift Out Folio No.87654321", "-5"))
        assertEquals("REVERSAL", type("SIP Rejection - mismatch", "-5"))
        assertEquals(
            "REVERSAL",
            type("Payment - Units Extinguished-Reversed", "5"),
        )
        assertEquals(
            "REVERSAL", type("Insufficient Balance", "-5"),
        )
        assertEquals(
            "REVERSAL", type("Payment Not Received", "-5"),
        )
        assertEquals("TRANSMISSION_IN", type("Transmission In", "5"))
        assertEquals("SWITCH_IN", type("S T P In (From Scheme)", "5"))
        assertEquals("SWITCH_OUT", type("S T P Out", "-5"))
        assertEquals(
            "SWITCH_IN_MERGER", type("Switch In - Merger", "5"),
        )
        assertEquals(
            "SWITCH_OUT_MERGER", type("Switch Out Merger", "-5"),
        )
        assertEquals("SEGREGATION", type("Segregated Portfolio", "5"))
        assertEquals("BONUS", type("Bonus Units Allotted", "5"))
        assertEquals("PURCHASE_SIP", type("SIP Instalment 5/18", "5"))
        assertEquals(
            "PURCHASE_SIP", type("Systematic Investment", "5"),
        )
        assertEquals("PURCHASE", type("Purchase", "5"))
        assertEquals("REDEMPTION", type("Redemption", "-5"))
        assertEquals("UNKNOWN", type("Mystery", "0"))
        val (_, rate) = casparserTransactionType(
            "Dividend @ Rs. 1.25 per unit", null,
        )
        bd("1.25", rate)
        assertEquals(
            "12345678",
            casparserGiftFolio("Gift In Folio No: 12345678"),
        )
        assertEquals(
            "Alpha Fund - Growth",
            casparserParsedSchemeName(
                "Alpha Fund - Growth (formerly Beta Fund) (Demat)",
            ),
        )
    }

    // ---- heuristic-path fixes -------------------------------------
    private fun mfCas(body: String): ParseResult =
        MutualFundCasParser.parse(
            """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Alpha Mutual Fund
            Folio No: 12345678
            INF204K01UN9 - Alpha Flexi Cap Fund Direct Growth
            """.trimIndent() + "\n" + body.trimIndent(),
        )

    @Test
    fun `oracle reversal wording and buy-like negative stage`() {
        val result = mfCas(
            """
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase - Mismatch (5,000.00) (50.000) 100.0000 50.000
            02-Apr-2023 SIP Insufficient Balance (1,000.00) (10.000) 100.0000 40.000
            03-Apr-2023 Purchase Cancelled (500.00) (5.000) 100.0000 35.000
            Closing Unit Balance: 35.000
            """,
        )
        assertEquals(3, result.transactions.size, result.warnings.toString())
        assertTrue(result.transactions.all {
            it.type == TxType.TRANSFER_OUT &&
                it.rawFields["mfReversal"] == "true" &&
                it.rawFields["parserPath"] == "heuristic-fallback"
        })
    }

    @Test
    fun `opening lot gating summary no-txn and detailed`() {
        val detailed = mfCas(
            """
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            """,
        )
        assertTrue(detailed.holdings.none {
            it.rawFields["openingLot"] == "true"
        })
        assertTrue(detailed.holdings.any {
            it.rawFields["holdingKind"] == "snapshot-reconcile"
        })
        val noTxn = mfCas(
            """
            Opening Unit Balance: 100.000
            No Transactions during this statement period
            Closing Unit Balance: 100.000
            """,
        )
        // Detailed zero-emitted: closing snapshot only, no lot.
        val holding = noTxn.holdings.single()
        assertEquals("false", holding.rawFields["openingLot"])
        assertEquals("closing", holding.rawFields["holdingKind"])
        bd("100.000", holding.quantity)
    }

    @Test
    fun `running balance from signed units not type`() {
        // Redemption wording with positive printed units and a
        // falling balance: type-derived delta would reconcile,
        // signed-units delta must warn.
        val result = mfCas(
            """
            Opening Unit Balance: 100.000
            01-Apr-2023 Redemption 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertTrue(
            tx.warnings.any { "Balance check failed" in it },
            tx.warnings.toString(),
        )
    }

    @Test
    fun `emit drops negative and zero dividend as review copies`() {
        val result = mfCas(
            """
            Opening Unit Balance: 100.000
            01-Apr-2023 IDCW Payout (500.00) 0.000 100.0000 100.000
            02-Apr-2023 IDCW Payout 0.00 0.000 100.0000 100.000
            Closing Unit Balance: 100.000
            """,
        )
        assertEquals(2, result.transactions.size)
        assertTrue(result.transactions.all {
            it.type == null && it.rawFields["emitDropped"] == "true"
        })
    }

    @Test
    fun `refusal out of range number and long field`() {
        assertThrows(CasRefusalException::class.java) {
            mfCas(
                """
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 1,000,000,000,000,000.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            )
        }
        val longName = "Alpha " + "x".repeat(310) + " Fund"
        assertThrows(CasRefusalException::class.java) {
            MutualFundCasParser.parse(
                """
                CAMS Consolidated Account Statement
                PAN: ABCDE1234F
                Period: 01-Apr-2023 to 31-Mar-2024
                Alpha Mutual Fund
                Folio No: 12345678
                INF204K01UN9 - $longName
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """.trimIndent(),
            )
        }
        assertNull(casNumberRangeProblem(BigDecimal("999999999999999.99")))
        assertTrue(
            casNumberRangeProblem(BigDecimal("1000000000000000")) != null,
        )
    }

    // ---- MfCasStaged ----------------------------------------------
    private fun stagedTx(
        raw: String,
        type: TxType?,
        signedUnits: String?,
        signedAmount: String?,
        balance: String? = "150.000",
        extra: Map<String, String> = emptyMap(),
    ) = ParsedTransaction(
        source = SourceKind.KFINTECH_CAS,
        instrument = InstrumentRef(
            isin = "INF204K01UN9", name = "Alpha Fund",
            folioMasked = "XXXX5678",
        ),
        type = type,
        rawType = raw,
        tradeDate = LocalDate.of(2023, 4, 1),
        quantity = signedUnits?.let { BigDecimal(it).abs() },
        amount = signedAmount?.let { BigDecimal(it).abs() },
        rawFields = buildMap {
            put("mfRawType", raw)
            signedUnits?.let { put("signedUnits", it) }
            signedAmount?.let { put("signedAmount", it) }
            balance?.let { put("balance", it) }
            putAll(extra)
        },
    )

    @Test
    fun `kfintech stamp reprint decimal equality formatting`() {
        val buffer = listOf(
            stagedTx("PURCHASE", TxType.PURCHASE, "50.000", "5000.00"),
            stagedTx("STAMP_DUTY_TAX", TxType.CHARGE, null, "0.10")
                .copy(rawType = "Stamp Duty"),
            stagedTx("STAMP_DUTY_TAX", TxType.CHARGE, null, "0.1")
                .copy(rawType = "Stamp Duty"),
        )
        val emitted = MfCasStaged.emit(buffer, dropReprintedStampDuty = true)
        assertEquals(1, emitted.transactions.size)
        bd("0.10", emitted.transactions[0].charges)
        assertEquals(1, emitted.skippedRows)
    }

    @Test
    fun `cancelled legs recorded both sides`() {
        val buffer = listOf(
            stagedTx("PURCHASE", TxType.PURCHASE, "10.000", "1000.00"),
            stagedTx(
                "REVERSAL", TxType.TRANSFER_OUT, "-10.000", "-1000.00",
                extra = mapOf("mfReversal" to "true"),
            ),
        )
        val emitted = MfCasStaged.emit(buffer)
        assertTrue(emitted.transactions.isEmpty())
        assertEquals(2, emitted.cancelledLegs.size)
        // Oracle mapped vocabulary (cas_pdf.py TXN_MAP): BUY.
        assertEquals("BUY", emitted.cancelledLegs[0].eventType)
        assertEquals("TRANSFER_OUT", emitted.cancelledLegs[1].eventType)
        bd("10.000", emitted.cancelledLegs[0].quantity)
    }

    @Test
    fun `scheme merge key includes amc folio and pan identity`() {
        fun holding(
            amc: String, folioHash: String, panHash: String,
        ) = ParsedHolding(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF204K01UN9", name = "Alpha Fund",
                folioMasked = "XXXX5678",
            ),
            quantity = BigDecimal("25.000"),
            currentValue = BigDecimal("2500.00"),
            panMasked = "XXXXX1234F",
            rawFields = mapOf(
                "holdingKind" to "closing",
                "amc" to amc,
                "mfIdentityHash" to folioHash,
                "holderIdentityHash" to panHash,
            ),
        )
        val (merged, folded) = mergeMfSchemeHoldings(
            listOf(
                holding("Alpha Mutual Fund", "hash-a", "pan-a"),
                holding("Beta Mutual Fund", "hash-b", "pan-a"),
                holding("Alpha Mutual Fund", "hash-a", "pan-b"),
                holding("Alpha Mutual Fund", "hash-a", "pan-a"),
            ),
        )
        assertEquals(3, merged.size)
        assertEquals(1, folded)
        bd(
            "50.000",
            merged.single {
                it.rawFields["mfIdentityHash"] == "hash-a" &&
                    it.rawFields["holderIdentityHash"] == "pan-a"
            }.quantity,
        )
    }

    // Printed ISIN check-digit validation in the port path, like
    // the generic Cas.kt path: identity kept, confidence capped at
    // 0.6, warning on transaction and holding. TDS in the same
    // scheme is a type=null review copy, never a CHARGE.
    @Test
    fun `bad check digit isin caps confidence and tds is review only`() {
        val scheme = CasScheme(
            name = "Synthetic Flexi Cap Fund - Growth",
            advisor = null,
            rta = "CAMS",
            rtaCode = "ABC123",
            // Valid format, wrong Luhn check digit (synthetic).
            isin = "INF000A01001",
            open = BigDecimal.ZERO,
            close = BigDecimal("50.000"),
            closeCalculated = BigDecimal("50.000"),
            valuationDate = LocalDate.of(2024, 3, 31),
            valuationNav = BigDecimal("100.0000"),
            valuationValue = BigDecimal("5000.00"),
            valuationCost = BigDecimal("5000.00"),
            transactions = mutableListOf(
                CasTxn(
                    date = LocalDate.of(2023, 4, 1),
                    description = "Purchase - SIP",
                    amount = BigDecimal("5000.00"),
                    units = BigDecimal("50.000"),
                    nav = BigDecimal("100.0000"),
                    navDerived = false,
                    balance = BigDecimal("50.000"),
                    type = "PURCHASE_SIP",
                    dividendRate = null,
                    giftFolio = null,
                ),
                CasTxn(
                    date = LocalDate.of(2023, 6, 1),
                    description = "TDS on IDCW",
                    amount = BigDecimal("19.00"),
                    units = null,
                    nav = null,
                    navDerived = false,
                    balance = BigDecimal("50.000"),
                    type = "TDS_TAX",
                    dividendRate = null,
                    giftFolio = null,
                ),
            ),
        )
        val result = casDataToParseResult(
            CasDataPort(
                periodFrom = LocalDate.of(2023, 4, 1),
                periodTo = LocalDate.of(2024, 3, 31),
                folios = listOf(
                    CasFolio(
                        folio = "12345678",
                        amc = "Alpha Mutual Fund",
                        panRaw = "ABCDE1234F",
                        schemes = mutableListOf(scheme),
                    ),
                ),
                isSummary = false,
                warnings = emptyList(),
                skippedRows = 0,
            ),
            SourceKind.CAMS_CAS,
            null,
        )!!
        val purchase = result.transactions.single {
            it.rawFields["mfRawType"] == "PURCHASE_SIP"
        }
        assertEquals("INF000A01001", purchase.instrument.isin)
        assertEquals(0.6, purchase.confidence, 0.001)
        assertTrue(
            purchase.warnings.any { "check digit" in it },
            purchase.warnings.toString(),
        )
        bd("0", purchase.charges)
        val holding = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        assertEquals(0.6, holding.confidence, 0.001)
        assertTrue(
            holding.warnings.any { "check digit" in it },
            holding.warnings.toString(),
        )
        val tds = result.transactions.single {
            it.rawFields["mfRawType"] == "TDS_TAX"
        }
        assertNull(tds.type)
        assertNull(tds.charges)
        assertNull(tds.quantity)
        assertTrue(tds.warnings.any { "tax credit" in it })
        assertTrue(result.cancelled.isEmpty())
    }

    // v24 evidence regression (synthetic): CAMS administrative
    // rows (Address Updated from KRA / Registration of Nominee /
    // Cancelled, neither quantity nor amount) classify MISC
    // (_classify.py:92-100) and cas_pdf.py:1083-1084 drops MISC
    // before staging. They must auto-exclude counted-skipped,
    // never emit as type=null NeedsReview rows blocking Add.
    // A figure-less UNKNOWN (explicit zero units) likewise; a
    // figured UNKNOWN and TDS stay review copies. The scheme
    // has no ISIN: cas_pdf.py:1022-1025 keeps it by name at
    // full standing, so holding/purchase confidence is 0.9
    // with no ISIN-not-found warning.
    @Test
    fun `admin misc rows auto excluded and isinless scheme kept by name`() {
        fun txn(
            day: Int, description: String, type: String,
            amount: String? = null, units: String? = null,
        ) = CasTxn(
            date = LocalDate.of(2023, 4, day),
            description = description,
            amount = amount?.let(::BigDecimal),
            units = units?.let(::BigDecimal),
            nav = null,
            navDerived = false,
            balance = BigDecimal("50.000"),
            type = type,
            dividendRate = null,
            giftFolio = null,
        )
        val scheme = CasScheme(
            name = "Synthetic Flexi Cap Fund - Growth",
            advisor = null,
            rta = "CAMS",
            rtaCode = "ABC123",
            isin = null,
            open = BigDecimal.ZERO,
            close = BigDecimal("50.000"),
            closeCalculated = BigDecimal("50.000"),
            valuationDate = LocalDate.of(2024, 3, 31),
            valuationNav = BigDecimal("100.0000"),
            valuationValue = BigDecimal("5000.00"),
            valuationCost = BigDecimal("5000.00"),
            transactions = mutableListOf(
                txn(
                    1, "Purchase - SIP", "PURCHASE_SIP",
                    amount = "5000.00", units = "50.000",
                ),
                txn(2, "Address Updated from KRA", "MISC"),
                txn(3, "Registration of Nominee", "MISC"),
                txn(4, "Cancelled", "MISC"),
                txn(
                    5, "KYC Updated", "UNKNOWN",
                    amount = "0.00", units = "0.000",
                ),
                txn(
                    6, "Mystery Credit", "UNKNOWN",
                    amount = "100.00", units = "0.000",
                ),
                txn(
                    7, "TDS on IDCW", "TDS_TAX", amount = "19.00",
                ),
            ),
        )
        val result = casDataToParseResult(
            CasDataPort(
                periodFrom = LocalDate.of(2023, 4, 1),
                periodTo = LocalDate.of(2024, 3, 31),
                folios = listOf(
                    CasFolio(
                        folio = "12345678",
                        amc = "Alpha Mutual Fund",
                        panRaw = "ABCDE1234F",
                        schemes = mutableListOf(scheme),
                    ),
                ),
                isSummary = false,
                warnings = emptyList(),
                skippedRows = 0,
            ),
            SourceKind.CAMS_CAS,
            null,
        )!!
        // Only purchase + figured UNKNOWN + TDS emit; the four
        // administrative rows are counted skipped, not review.
        assertEquals(
            listOf("PURCHASE_SIP", "UNKNOWN", "TDS_TAX"),
            result.transactions.map { it.rawFields["mfRawType"] },
            result.warnings.toString(),
        )
        assertEquals(4, result.skippedRows)
        assertTrue(
            result.warnings.any {
                "4 administrative row(s) skipped" in it
            },
            result.warnings.toString(),
        )
        assertTrue(result.transactions.none {
            it.rawType?.contains("Nominee") == true ||
                it.rawType?.contains("KRA") == true
        })
        val purchase = result.transactions[0]
        assertEquals(TxType.PURCHASE, purchase.type)
        assertNull(purchase.instrument.isin)
        assertEquals(0.9, purchase.confidence, 0.001)
        val holding = result.holdings.single {
            it.rawFields["holdingKind"] == "closing"
        }
        assertNull(holding.instrument.isin)
        assertEquals(
            "Synthetic Flexi Cap Fund - Growth",
            holding.instrument.name,
        )
        assertEquals(0.9, holding.confidence, 0.001)
        assertTrue(
            holding.warnings.none { "ISIN not found" in it },
            holding.warnings.toString(),
        )
    }

    // Same administrative rows on the generic text path
    // (mfcentral_cas.py:673-693 admin list + zero-unit MISC
    // fallback): skipped counted, purchase alone emits.
    @Test
    fun `generic path admin rows skipped counted not review`() {
        val result = mfCas(
            """
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            02-Apr-2023 Address Updated from KRA 0.00 0.000 100.0000 50.000
            03-Apr-2023 Registration of Nominee 0.00 0.000 100.0000 50.000
            04-Apr-2023 Cancelled 0.00 0.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(
            1, result.transactions.size, result.warnings.toString(),
        )
        assertEquals(TxType.PURCHASE, result.transactions[0].type)
        assertEquals(3, result.skippedRows)
        assertTrue(
            result.warnings.count {
                "administrative row skipped" in it
            } == 3,
            result.warnings.toString(),
        )
    }
}
