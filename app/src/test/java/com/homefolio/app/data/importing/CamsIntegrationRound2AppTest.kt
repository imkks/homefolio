package com.homefolio.app.data.importing

import com.homefolio.app.data.mapper.IngestLedgerMapper
import com.homefolio.app.data.mapper.MappingContext
import com.homefolio.app.data.mapper.MappingResult
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.ingest.ExtractedText
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParseResult
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Fix round 2, CAMS integration seams (app side). Synthetic only. */
class CamsIntegrationRound2AppTest {

    private fun bd(expected: String, actual: BigDecimal) =
        assertEquals(0, BigDecimal(expected).compareTo(actual))

    // 1: unexplained remainder, first import + re-import + two folios.
    @Test
    fun `opening remainder exactly once`() {
        // First import: opening 100, buy 10 inserted, closing 110.
        bd(
            "100",
            unexplainedOpeningRemainder(
                BigDecimal("100"), BigDecimal("110"),
                BigDecimal.ZERO, BigDecimal("10"),
            ),
        )
        // Re-import: existing 110, duplicates insert nothing.
        bd(
            "0",
            unexplainedOpeningRemainder(
                BigDecimal("100"), BigDecimal("110"),
                BigDecimal("110"), BigDecimal.ZERO,
            ),
        )
        // Partially explained: existing 60 of the opening.
        bd(
            "40",
            unexplainedOpeningRemainder(
                BigDecimal("100"), BigDecimal("110"),
                BigDecimal("60"), BigDecimal("10"),
            ),
        )
        // Excluded buy is not recreated beyond the opening cap.
        bd(
            "100",
            unexplainedOpeningRemainder(
                BigDecimal("100"), BigDecimal("110"),
                BigDecimal.ZERO, BigDecimal.ZERO,
            ),
        )
        // Same ISIN, two folios: scope is per account, so folio
        // B's remainder is computed from B's quantities only.
        val folioA = unexplainedOpeningRemainder(
            BigDecimal("100"), BigDecimal("110"),
            BigDecimal("110"), BigDecimal.ZERO,
        )
        val folioB = unexplainedOpeningRemainder(
            BigDecimal("100"), BigDecimal("110"),
            BigDecimal.ZERO, BigDecimal("10"),
        )
        bd("0", folioA)
        bd("100", folioB)
    }

    @Test
    fun `closing lines exclude snapshot reconcile and mapper refuses it`() {
        val closing = ParsedHolding(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(isin = "INF204K01UN9"),
            quantity = BigDecimal("110"),
            currentValue = BigDecimal("11000"),
            rawFields = mapOf("holdingKind" to "closing"),
        )
        val reconcile = closing.copy(
            quantity = BigDecimal("100"),
            currentValue = null,
            rawFields = mapOf(
                "holdingKind" to "snapshot-reconcile",
                "snapshotReconcile" to "true",
                "committable" to "false",
            ),
        )
        val preview = ImportPreview(
            source = SourceKind.CAMS_CAS,
            holdings = listOf(closing, reconcile),
        )
        val lines = statementClosingLines(preview, null)
        assertEquals(1, lines.size)
        bd("110", lines.single().statementQuantity!!)
        val mapped = IngestLedgerMapper.mapHolding(
            reconcile,
            MappingContext(UUID.randomUUID(), UUID.randomUUID()),
        )
        assertTrue(mapped is MappingResult.NeedsReview)
    }

    // 2: resolver hash agreement, canonical AMC, holder hash.
    @Test
    fun `resolver requires hash agreement not institution alone`() {
        val person = Person(displayName = "Holder", panMasked = "••••••1234")
        val otherFolio = Account(
            personId = person.id,
            type = AccountType.MF_FOLIO,
            label = "Alpha Mutual Fund XXXX4821 ·cccc3333",
            institution = "Alpha Mutual Fund",
            identifierMasked = "XXXX4821",
        )
        val resolver = StatementIdentityResolver(
            PortfolioData(people = listOf(person), accounts = listOf(otherFolio)),
            SourceKind.CAMS_CAS,
        )
        val tx = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF204K01UN9", folioMasked = "XXXX4821",
            ),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2023, 4, 1),
            quantity = BigDecimal("10"),
            amount = BigDecimal("1000"),
            panMasked = "XXXXX1234F",
            rawFields = mapOf(
                "amc" to "Alpha MF",
                "mfIdentityHash" to "aaaa1111bbbb2222",
                "holderIdentityHash" to "holderhash1",
            ),
        )
        val context = resolver.resolve(tx)!!
        // Same AMC + same mask but different folio hash: new account.
        assertNotEquals(otherFolio.id, context.accountId)
        assertEquals(1, resolver.plannedAccounts.size)
        // Agreeing hash suffix reuses the stored account even
        // under an AMC spelling variant.
        val resolver2 = StatementIdentityResolver(
            PortfolioData(people = listOf(person), accounts = listOf(otherFolio)),
            SourceKind.CAMS_CAS,
        )
        val context2 = resolver2.resolve(
            tx.copy(
                rawFields = tx.rawFields +
                    ("mfIdentityHash" to "cccc3333dddd4444"),
            ),
        )!!
        assertEquals(otherFolio.id, context2.accountId)
    }

    @Test
    fun `holder identity hash separates same pan digits`() {
        val resolver = StatementIdentityResolver(
            PortfolioData(), SourceKind.CAMS_CAS,
        )
        fun tx(holder: String) = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(
                isin = "INF204K01UN9", folioMasked = "XXXX4821",
            ),
            type = TxType.PURCHASE,
            panMasked = "XXXXX1234F",
            rawFields = mapOf("holderIdentityHash" to holder),
        )
        val a = resolver.resolve(tx("hash-one"))!!
        val b = resolver.resolve(tx("hash-two"))!!
        assertNotEquals(a.personId, b.personId)
        assertEquals(2, resolver.plannedPeople.size)
        val aAgain = resolver.resolve(tx("hash-one"))!!
        assertEquals(a.personId, aAgain.personId)
    }

    // 3: port vs heuristic, depository veto, evidence.
    @Test
    fun `port suspect heuristic retry wins only on better yield`() {
        fun result(
            txCount: Int,
            warnings: List<String>,
            path: String,
        ) = ParseResult(
            source = SourceKind.CAMS_CAS,
            transactions = (1..txCount).map {
                ParsedTransaction(
                    source = SourceKind.CAMS_CAS,
                    instrument = InstrumentRef(isin = "INF204K01UN9"),
                    type = TxType.PURCHASE,
                    tradeDate = LocalDate.of(2023, 4, 1),
                    quantity = BigDecimal("10"),
                    amount = BigDecimal("1000"),
                    rawFields = mapOf("parserPath" to path),
                )
            },
            warnings = warnings,
        )
        val suspectPort = result(
            1, listOf("scheme header region discarded; skipped"),
            "casparser-port",
        )
        val betterHeuristic = result(3, emptyList(), "heuristic-fallback")
        assertEquals(
            3,
            chooseCasParseResult(suspectPort, betterHeuristic)
                .transactions.size,
        )
        val cleanPort = result(3, emptyList(), "casparser-port")
        assertEquals(
            cleanPort,
            chooseCasParseResult(cleanPort, betterHeuristic),
        )
        val weakHeuristic = result(1, emptyList(), "heuristic-fallback")
        assertEquals(
            suspectPort,
            chooseCasParseResult(suspectPort, weakHeuristic),
        )
    }

    @Test
    fun `depository mentioning cams vetoes port gate`() {
        val cdsl = """
            CENTRAL DEPOSITORY SERVICES (INDIA) LIMITED
            CDSL Consolidated Account Statement
            Mutual Fund Folios serviced by CAMS
            Holding Statement as on 31-Mar-2024
        """.trimIndent()
        assertTrue(depositoryVetoForPort(cdsl))
        val cams = """
            CAMS Consolidated Account Statement
            Folio No: 12345678
            Opening Unit Balance: 100.000
        """.trimIndent()
        assertTrue(!depositoryVetoForPort(cams))
        assertEquals(
            "CAMSCASWS",
            casSourceEvidence("watermark CAMSCASWS footer KFintech"),
        )
    }

    // 6: refusal terminal across alternate layouts.
    @Test
    fun `refusal is terminal alternate layout must not discard`() {
        val huge = """
            CAMS Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2023 to 31-Mar-2024
            Alpha Mutual Fund
            Folio No: 12345678
            INF204K01UN9 - Alpha Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 1,000,000,000,000,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
        """.trimIndent()
        val clean = huge.replace(
            "1,000,000,000,000,000.00", "5,000.00",
        )
        val extractor = object : AlternatePdfTextExtractor {
            override fun extract(
                pdfBytes: ByteArray,
                password: CharArray?,
            ): ExtractedText = ExtractedText(listOf(huge))

            override fun extractAlternate(
                pdfBytes: ByteArray,
                password: CharArray?,
                attempt: Int,
            ): ExtractedText = ExtractedText(listOf(clean))
        }
        val parser = StatementParser(extractor)
        assertThrows(StatementImportException::class.java) {
            parser.parse(
                "%PDF-1.7 synthetic".toByteArray(),
                "cas.pdf", "application/pdf", null,
            )
        }
    }
}
