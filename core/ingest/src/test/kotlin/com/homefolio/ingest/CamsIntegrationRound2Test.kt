package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Fix round 2, CAMS integration seams. Synthetic only.
 */
class CamsIntegrationRound2Test {

    private fun mfCas(body: String, header: String = "CAMS Consolidated Account Statement"): ParseResult =
        MutualFundCasParser.parse(
            """
            $header
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Alpha Mutual Fund
            Folio No: 12345678
            INF204K01UN9 - Alpha Flexi Cap Fund Direct Growth
            """.trimIndent() + "\n" + body.trimIndent(),
        )

    // 1 + 7: detailed zero-emitted snapshot only; MFCentral exception.
    @Test
    fun `detailed zero emitted is snapshot only and mfcentral opening lot`() {
        val noTxn = mfCas(
            """
            Opening Unit Balance: 100.000
            No Transactions during this statement period
            Closing Unit Balance: 100.000
            """,
        )
        assertTrue(noTxn.holdings.none { it.rawFields["openingLot"] == "true" })
        assertEquals("closing", noTxn.holdings.single().rawFields["holdingKind"])

        val mfCentral = mfCas(
            """
            Opening Unit Balance: 100.000
            No Transactions during this statement period
            Closing Unit Balance: 100.000
            """,
            header = "MFCentral Consolidated Account Statement",
        )
        val opening = mfCentral.holdings.single {
            it.rawFields["holdingKind"] == "opening"
        }
        assertEquals("true", opening.rawFields["openingLot"])
        assertTrue(mfCentral.holdings.none {
            it.rawFields["holdingKind"] == "snapshot-reconcile"
        })
    }

    @Test
    fun `snapshot reconcile is non committable`() {
        val detailed = mfCas(
            """
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            """,
        )
        val reconcile = detailed.holdings.single {
            it.rawFields["holdingKind"] == "snapshot-reconcile"
        }
        assertEquals("false", reconcile.rawFields["committable"])
        assertEquals("false", reconcile.rawFields["openingLot"])
        assertEquals("150.000", reconcile.rawFields["closingUnits"])
    }

    // 2: canonical AMC identity.
    @Test
    fun `amc spelling variants share folio identity`() {
        val a = mfFolioIdentityHash("Alpha Mutual Fund", "12345678")
        val b = mfFolioIdentityHash("Alpha MF", "12345678")
        val c = mfFolioIdentityHash(
            "Alpha Asset Management Company Ltd", "12345678",
        )
        assertEquals(a, b)
        assertEquals(a, c)
        assertEquals("alpha", canonicalAmcKey("Alpha Mutual Fund"))
        assertNotEquals(
            a, mfFolioIdentityHash("Beta Mutual Fund", "12345678"),
        )
    }

    // 3: source detection header/template only.
    @Test
    fun `kfintech footer does not relabel cams and watermark evidence wins`() {
        val text = """
            Consolidated Account Statement
            Alpha Mutual Fund
            Folio No: 12345678
            Some schemes are serviced by KFintech. See KFintech website.
        """.trimIndent()
        assertEquals(
            SourceKind.CAMS_CAS, MutualFundCasParser.detectSource(text),
        )
        assertEquals(
            SourceKind.KFINTECH_CAS,
            MutualFundCasParser.detectSource(text, "KFINCASWS"),
        )
        assertEquals(
            SourceKind.CAMS_CAS,
            MutualFundCasParser.detectSource(
                "KFintech Consolidated Account Statement\n" +
                    "serviced by CAMS",
                "CAMSCASWS",
            ),
        )
    }

    @Test
    fun `mfcentral header wins over registrar names`() {
        val text = """
            CAMS and KFintech are registrars for schemes below
            MFCentral Consolidated Account Statement
            Folio No: 12345678
        """.trimIndent()
        assertEquals(
            SourceKind.MFCENTRAL_CAS,
            MutualFundCasParser.detectSource(text),
        )
        assertEquals(
            SourceKind.MFCENTRAL_CAS,
            MutualFundCasParser.detectSource(
                "Consolidated Account Statement",
                "MFCentralDetailCAS",
            ),
        )
        // Watermark negative guard beats MFCentral marker.
        assertEquals(
            SourceKind.CAMS_CAS,
            MutualFundCasParser.detectSource(text, "CAMSCASWS"),
        )
    }

    // 5: fingerprint identity + legacy fallback; holding dedup.
    @Test
    fun `fingerprint includes amc hash holder and legacy dedups`() {
        fun tx(amc: String, hash: String, holder: String) =
            ParsedTransaction(
                source = SourceKind.CAMS_CAS,
                instrument = InstrumentRef(
                    isin = "INF204K01UN9", folioMasked = "XXXX5678",
                ),
                type = TxType.PURCHASE,
                tradeDate = LocalDate.of(2023, 4, 1),
                quantity = BigDecimal("50"),
                amount = BigDecimal("5000"),
                rawFields = mapOf(
                    "amc" to amc,
                    "mfIdentityHash" to hash,
                    "holderIdentityHash" to holder,
                ),
            )
        val base = tx("Alpha Mutual Fund", "aaaa", "h1")
        assertNotEquals(base.fingerprint(), tx("Beta Mutual Fund", "aaaa", "h1").fingerprint())
        assertNotEquals(base.fingerprint(), tx("Alpha Mutual Fund", "bbbb", "h1").fingerprint())
        assertNotEquals(base.fingerprint(), tx("Alpha Mutual Fund", "aaaa", "h2").fingerprint())
        // AMC spelling variant is the same identity.
        assertEquals(
            base.fingerprint(),
            tx("Alpha MF", "aaaa", "h1").fingerprint(),
        )
        // Legacy stored fingerprint still dedups on re-import.
        val existing = ExistingTransaction(
            id = "ledger-1",
            source = SourceKind.CAMS_CAS,
            instrument = base.instrument,
            type = TxType.PURCHASE,
            tradeDate = base.tradeDate,
            quantity = base.quantity,
            amount = base.amount,
            fingerprint = base.legacyFingerprint(),
        )
        val preview = buildPreview(
            ParseResult(SourceKind.CAMS_CAS, transactions = listOf(base)),
            existing = listOf(existing),
        )
        assertEquals(1, preview.duplicateCount)
    }

    @Test
    fun `holding dedup keeps amc holder and kind distinct`() {
        fun holding(amc: String, holder: String, kind: String) =
            ParsedHolding(
                source = SourceKind.CAMS_CAS,
                instrument = InstrumentRef(
                    isin = "INF204K01UN9", folioMasked = "XXXX5678",
                ),
                quantity = BigDecimal("100"),
                asOfDate = LocalDate.of(2024, 3, 31),
                panMasked = "XXXXX1234F",
                rawFields = mapOf(
                    "amc" to amc,
                    "mfIdentityHash" to "hash-$amc",
                    "holderIdentityHash" to holder,
                    "holdingKind" to kind,
                ),
            )
        val preview = buildPreview(
            ParseResult(
                SourceKind.CAMS_CAS,
                holdings = listOf(
                    holding("Alpha Mutual Fund", "h1", "closing"),
                    holding("Beta Mutual Fund", "h1", "closing"),
                    holding("Alpha Mutual Fund", "h2", "closing"),
                    holding("Alpha Mutual Fund", "h1", "snapshot-reconcile"),
                    holding("Alpha Mutual Fund", "h1", "closing"),
                ),
            ),
        )
        assertEquals(4, preview.holdings.size)
    }

    // 6: fallback PAN holder only; folio masking; warnings.
    @Test
    fun `fallback pan skips nominee coholder advisor`() {
        val text = """
            Nominee PAN: FGHIJ5678K
            Co-Holder PAN: PQRST6789K
            Advisor PAN: ABCDE9999F
        """.trimIndent()
        assertNull(firstHolderPanRaw(text))
        assertNull(firstHolderPanMasked(text))
        assertEquals(
            "ABCDE1234F",
            firstHolderPanRaw("Nominee PAN: FGHIJ5678K\nPAN: ABCDE1234F"),
        )
    }

    @Test
    fun `raw folio masked in description and warnings carry no name`() {
        val result = mfCas(
            """
            Opening Unit Balance: 0.000
            01-Apr-2023 Gift In Folio No: 87654321 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertFalse(result.toString().contains("87654321"), result.toString())
        assertTrue(
            result.transactions.single().rawType!!.contains("XXXX4321"),
            result.transactions.single().rawType,
        )
        assertEquals(
            "Gift In Folio XXXX4321",
            maskFoliosInText("Gift In Folio No: 87654321"),
        )
        assertFalse(maskFoliosInText("units 12345678").contains("12345678"))
    }

    @Test
    fun `cancelled leg numbers and depository numbers refuse`() {
        val leg = CancelledLeg(
            accountKey = "a",
            instrumentKey = "INF204K01UN9",
            eventType = "PURCHASE",
            tradeDate = LocalDate.of(2023, 4, 1),
            quantity = BigDecimal("1000000000000000"),
            amount = BigDecimal("1000"),
        )
        assertThrows(CasRefusalException::class.java) {
            refuseOutOfRangeCas(
                ParseResult(SourceKind.CAMS_CAS, cancelled = listOf(leg)),
            )
        }
        assertThrows(CasRefusalException::class.java) {
            CasTextParsers.parseText(
                """
                NATIONAL SECURITIES DEPOSITORY LIMITED
                NSDL Consolidated Account Statement
                Consolidated Account Statement for the period from 01-Apr-2024 to 30-Apr-2024
                PAN: ABCDE1234F
                NSDL Demat Account EXAMPLE BROKER DP Id: IN300000 Client Id: 12345678 1 1,22,880.00
                HOLDING STATEMENT AS ON 30-Apr-2024
                ISIN Security Current Bal Frozen Bal Pledge Bal Pledge Setup Bal Free Bal Market Price Value
                INE002A01018 RELIANCE INDUSTRIES LTD 1000000000000000 0 0 0 1000000000000000 1,228.80 1,228,800,000,000,000,000.00
                """.trimIndent(),
            )
        }
    }
}
