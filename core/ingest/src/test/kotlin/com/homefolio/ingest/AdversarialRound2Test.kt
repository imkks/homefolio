package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * ROUND 2 adversarial critique: re-attack on the round-1 parser fixes
 * (header-driven MF columns, narration wrapping, reconciliation,
 * classification, depository tabular + DPC9, confidence caps).
 *
 * Every test states EXPECTED-CORRECT behaviour. "CURRENT: FAIL/PASS" is
 * by code reading only (no build run for this file); failing tests are
 * the evidence, ranked P0 (wrong money/identity silently imported or
 * dropped) / P1 (wrong attribution, false warnings, buried rows) /
 * P2 (noise, contrived shapes). Valid-check-digit ISINs are used
 * except where the check digit itself is the subject, so warning noise
 * does not mask the break under test. All data synthetic.
 *
 * App-layer paths that cannot be exercised from core:ingest (ZIP entry
 * choice, PdfBox password variants, alternate-layout retry in
 * StatementImport.kt) are specified in the ranked report, not here.
 */
class AdversarialRound2Test {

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

    // ============================================================ P0

    // CURRENT: FAIL. columnOrder is never reset on folio/scheme change,
    // so scheme 1's Units/NAV/Amount header poisons scheme 2's default
    // Amount/Units/NAV rows when its own header is absent/unrecognised:
    // tx2 reads quantity 5000, amount 100, price 50.
    @Test
    fun `p0 stale column order from previous scheme does not poison next scheme`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            Date Transaction Units NAV Amount Balance
            01-Apr-2023 Purchase 50.000 100.0000 5,000.00 150.000
            Closing Unit Balance: 150.000
            Folio No: 87654321
            $scheme2
            Opening Unit Balance: 0.000
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(2, result.transactions.size)
        val tx2 = result.transactions[1]
        assertEquals("INF109K01AB7", tx2.instrument.isin)
        bd("5000.00", tx2.amount)
        bd("50.000", tx2.quantity)
        bd("100.0000", tx2.price)
    }

    // CURRENT: FAIL. A printed header is trusted absolutely: when the
    // header order contradicts arithmetic AND balance continuity and a
    // unique permutation fixes both, the row still imports quantity
    // 100 / amount 50 / price 5000 (only mismatch warnings, conf 0.5).
    // Header extraction order is exactly what PDF sort-by-position
    // scrambles, so the header must be challengeable like the default.
    @Test
    fun `p0 header order contradicted by arithmetic and balance is challenged`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            Date Transaction Amount Units NAV Balance
            01-Apr-2023 Purchase 50.000 100.0000 5,000.00 150.000
            Closing Unit Balance: 150.000
            """,
        )
        val tx = result.transactions.single()
        bd("5000.00", tx.amount)
        bd("50.000", tx.quantity)
        bd("100.0000", tx.price)
        assertTrue(
            tx.warnings.anyContains("column") || tx.warnings.anyContains("header"),
            "remap must warn, warnings=${tx.warnings}",
        )
    }

    // CURRENT: FAIL. challengeColumnOrder swaps Units/NAV (product is
    // commutative, decimal shape is perfect for the default) purely
    // because the printed balance moved by the NAV value: a balance
    // inconsistency rewrites quantity 50->100 and price 100->50
    // instead of warning on the balance. Default-shape rows must not
    // be remapped on balance evidence alone.
    @Test
    fun `p0 balance mismatch alone does not swap units and nav`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 200.000
            Closing Unit Balance: 200.000
            """,
        )
        val tx = result.transactions.single()
        bd("50.000", tx.quantity)
        bd("100.0000", tx.price)
        assertTrue(
            tx.warnings.anyContains("balance"),
            "balance inconsistency must warn, warnings=${tx.warnings}",
        )
    }

    // CURRENT: FAIL. Narration continuation swallows the next scheme's
    // name line when the line after it is the ISIN line (nextIsSchemeStart
    // only recognises Opening/Scheme-label next lines): tx1's narration
    // gains the Beta name and scheme 2 imports with name=null.
    @Test
    fun `p0 narration continuation does not swallow next scheme name before isin`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Beta Flexi Cap Fund Direct Growth
            INF109K01AB7
            Opening Unit Balance: 0.000
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(2, result.transactions.size)
        assertEquals("Purchase", result.transactions[0].rawType)
        assertEquals(
            "Beta Flexi Cap Fund Direct Growth",
            result.transactions[1].instrument.name,
        )
    }

    // CURRENT: FAIL. Cancelled-without-balance flip: the cancelled-skip
    // requires a printed balance AND a known running balance. In a
    // 3-column layout the cancelled purchase flips to a REDEMPTION and
    // invents a disposal of 50 units that never happened.
    @Test
    fun `p0 cancelled purchase without balance column is skipped not flipped`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase Cancelled 5,000.00 50.000 100.0000
            Closing Unit Balance: 0.000
            """,
        )
        assertTrue(
            result.transactions.isEmpty(),
            "cancelled row must not import, got ${result.transactions}",
        )
        assertTrue(result.skippedRows >= 1, "skip must be counted")
    }

    // CURRENT: FAIL. Same flip for rejected/dishonoured wording even
    // WITH an unchanged balance: the skip list only knows
    // cancelled/canceled, classifyCas flips on the wider list.
    @Test
    fun `p0 rejected purchase with unchanged balance is skipped not flipped`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase Rejected 5,000.00 50.000 100.0000 100.000
            Closing Unit Balance: 100.000
            """,
        )
        assertTrue(
            result.transactions.isEmpty(),
            "rejected row must not import, got ${result.transactions}",
        )
        assertTrue(result.skippedRows >= 1, "skip must be counted")
    }

    // CURRENT: FAIL. Space-grouped amounts below one lakh have no
    // middle 2-digit group ("50 000.00"), so the regrouping rule never
    // fires: amount reads 0.00, description gains "50", and the row
    // imports at confidence 0.9 (finishRow's amount-zero warning is
    // added after confidence is set and does not cap it).
    @Test
    fun `p0 space grouped amount below one lakh is not read as zero`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 50 000.00 500.000 100.0000 500.000
            Closing Unit Balance: 500.000
            """,
        )
        val tx = result.transactions.single()
        bd("50000.00", tx.amount)
        bd("500.000", tx.quantity)
        assertEquals("Purchase", tx.rawType)
    }

    // CURRENT: FAIL. Folio + ISIN + scheme name on one line: the folio
    // branch consumes the line and discards the ISIN/name (afterFolio
    // is only buffered when it contains no ISIN), so every transaction
    // in the block imports with instrument unknown.
    @Test
    fun `p0 folio isin and scheme name on one line are all kept`() {
        val result = mfCas(
            """
            Folio No: 12345678 INF204K01UN9 Alpha Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals("INF204K01UN9", tx.instrument.isin)
        assertEquals("Alpha Flexi Cap Fund Direct Growth", tx.instrument.name)
        assertEquals("XXXX5678", tx.instrument.folioMasked)
    }

    // CURRENT: FAIL. Folio block identity is compared on the MASKED
    // folio (last 4): folios 11115678 and 22225678 both mask to
    // XXXX5678, so the second folio header is treated as a page-break
    // repeat and both blocks share one account identity downstream.
    // Compare raw internally (never store it) and disambiguate.
    @Test
    fun `p0 folios sharing last four digits do not merge`() {
        val result = mfCas(
            """
            Folio No: 11115678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            Folio No: 22225678
            $scheme2
            Opening Unit Balance: 0.000
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(2, result.transactions.size)
        assertTrue(
            result.transactions[0].instrument.folioMasked !=
                result.transactions[1].instrument.folioMasked,
            "distinct folios must not share a masked identity: " +
                result.transactions.map { it.instrument.folioMasked },
        )
    }

    // CURRENT: FAIL. A summary holding inside a mixed statement (other
    // schemes have transactions) carries NO holdings-only/opening-lot
    // warning: the global warning only fires when the whole statement
    // has no transactions, and the holding itself is warning-free.
    // Downstream it is then dropped as "covered by transactions"
    // because identity is ISIN-only and the detailed folio shares it.
    @Test
    fun `p0 summary holding in mixed statement warns opening lot`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            Folio No: 87654321
            Scheme Units NAV Value
            INF204K01UN9 Alpha Flexi Cap Fund Direct Growth 25.000 100.0000 2,500.00
            """,
        )
        assertEquals(2, result.holdings.size)
        val summary = result.holdings[1]
        bd("25.000", summary.quantity)
        assertTrue(
            summary.warnings.anyContains("opening") ||
                summary.warnings.anyContains("holdings-only") ||
                summary.warnings.anyContains("summary"),
            "summary holding must warn it is an opening lot, warnings=${summary.warnings}",
        )
    }

    // CURRENT: FAIL. A detailed scheme header carrying trailing
    // units/NAV/value is read as a summary row; the following Opening
    // line then flushes it as a summary holding and startScheme(null,
    // null) wipes name/ISIN, so transactions import instrument-unknown
    // and the only holding is the header snapshot (100, not 150).
    @Test
    fun `p0 detailed scheme header with trailing figures is not a summary holding`() {
        val result = mfCas(
            """
            Folio No: 12345678
            INF204K01UN9 Alpha Flexi Cap Fund Direct Growth 100.000 50.0000 5,000.00
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 2,500.00 50.000 50.0000 150.000
            Closing Unit Balance: 150.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals("INF204K01UN9", tx.instrument.isin)
        assertEquals("Alpha Flexi Cap Fund Direct Growth", tx.instrument.name)
        // Closing snapshot plus the distinct opening-lot holding for
        // the 100 opening units (see opening-lot test below; a single
        // 150 holding would lose the opening units downstream).
        assertEquals(2, result.holdings.size)
        bd(
            "150.000",
            result.holdings.single {
                it.rawFields["holdingKind"] == "closing"
            }.quantity,
        )
        bd(
            "100.000",
            result.holdings.single {
                it.rawFields["holdingKind"] == "opening"
            }.quantity,
        )
    }

    // CURRENT: FAIL. IDCW amount+balance (dash units/NAV columns lost
    // in extraction) is dropped as unrecognised: the amount-only cash
    // path requires exactly one numeric token. Income silently lost
    // (counted as skipped, but never reaches review as a row).
    @Test
    fun `p0 idcw amount plus balance row imports as dividend`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 IDCW Payout 714.00 100.000
            Closing Unit Balance: 100.000
            """,
        )
        assertEquals(1, result.transactions.size, "IDCW row dropped: ${result.warnings}")
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND, tx.type)
        bd("714.00", tx.amount)
        assertNull(tx.quantity)
    }

    // CURRENT: FAIL. Depository SOH: a corrected duplicate snapshot
    // (same ISIN/account/date, same quantity, revised value) is merged
    // by SUMMING quantities: 100 + 100 = 200 units at confidence 0.9.
    // Literal port (cdsl_dpc9.py:1188-1210): same-key snapshot rows
    // aggregate by summing; the duplicate is named, never silent.
    @Test
    fun `p0 depository corrected duplicate holding sums named`() {
        val csv = """
            ISIN,Security Description,Total Holding Quantity,Market Price,Market Value,BO ID,PAN
            INE002A01018,RELIANCE INDUSTRIES LTD,100,50.00,5000.00,1200000087654321,ABCDE1234F
            INE002A01018,RELIANCE INDUSTRIES LTD,100,51.00,5100.00,1200000087654321,ABCDE1234F
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        val holding = result.holdings.single()
        bd("200", holding.quantity)
        assertTrue(
            holding.warnings.anyContains("duplicate") ||
                holding.warnings.anyContains("corrected") ||
                result.warnings.anyContains("duplicate"),
            "duplicate snapshot must be named, warnings=${holding.warnings} ${result.warnings}",
        )
    }

    // DPC9 hybrid 04 row (cdsl_dpc9.py:183, >=9 fields, quantity not
    // last): the ddMMyyyy date is also a parseable decimal and must
    // not become the quantity. Shorter rows ending in their quantity
    // are rejected by Chavanni's truncation guard, not guessed.
    @Test
    fun `p0 dpc9 hybrid row date is not the quantity`() {
        val dpc9 = """
            01~1200000087654321~ABCDE1234F~31032024
            04~01042024~INE002A01018~RELIANCE INDUSTRIES LTD~CR~100~0~ON-CR Market purchase~SET1
        """.trimIndent()
        val result = TabularParsers.parseCsv(dpc9.toByteArray())
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
        bd("100", tx.quantity)
        assertNull(tx.price)
    }

    // CURRENT: FAIL. ISIN check-digit failure warns only on the
    // holding; transactions import at confidence 0.9 with no warning
    // and the holding itself stays 0.9 (closing+ISIN rule ignores
    // blockWarnings). A misread ISIN mints a bogus instrument and
    // defeats dedup against the correct ISIN, promoted above the
    // review low-confidence threshold (0.8).
    @Test
    fun `p0 bad isin check digit caps transaction and holding confidence`() {
        val result = mfCas(
            """
            Folio No: 12345678
            INF204K01UN8 - Alpha Flexi Cap Fund Direct Growth
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertTrue(tx.confidence < 0.8, "tx confidence ${tx.confidence}")
        assertTrue(
            tx.warnings.anyContains("check digit"),
            "tx must carry the ISIN warning, warnings=${tx.warnings}",
        )
        assertTrue(
            result.holdings.single().confidence < 0.8,
            "holding confidence ${result.holdings.single().confidence}",
        )
    }

    // CURRENT: FAIL. Attribution guards only know "nominee pan" /
    // line-start "nominee" / "second holder" / "joint holder". These
    // equally ordinary labels steal first-holder attribution for every
    // following folio block.
    @Test
    fun `p0 nominee coholder and second applicant pans do not steal attribution`() {
        for (label in listOf(
            "PAN of Nominee: FGHIJ5678K",
            "Co-holder PAN: FGHIJ5678K",
            "Second Applicant PAN: FGHIJ5678K",
            "Holder 2 PAN: FGHIJ5678K",
        )) {
            val result = mfCas(
                """
                $label
                Folio No: 12345678
                $scheme1
                Opening Unit Balance: 0.000
                01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
                Closing Unit Balance: 50.000
                """,
            )
            assertEquals(
                SYNTHETIC_PAN_MASKED,
                result.transactions.single().panMasked,
                "label '$label' stole attribution",
            )
        }
    }

    // CURRENT: FAIL. Merger leg printed with magnitude units (balance
    // falls 100 -> 50): narration has no out/redemption wording, so it
    // imports TRANSFER_IN and only the balance mismatch hints at it.
    // Balance delta must decide direction (or null for review), as it
    // already does for signed units.
    @Test
    fun `p0 merger leg direction follows balance delta not magnitude sign`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Merger of Alpha Fund with Beta Fund 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertTrue(
            tx.type == TxType.TRANSFER_OUT || tx.type == null,
            "merger-out leg imported as ${tx.type}",
        )
    }

    // CURRENT: FAIL (representation). Opening balance 100 predates the
    // period; ParseResult carries it only in holding rawFields, the
    // holding quantity is the closing 150, and downstream holdings
    // with transactions are dropped as "covered" — so the opening 100
    // units never become a lot and the ledger understates by 100.
    // Either the parser emits an opening-lot holding or the pipeline
    // consumes rawFields.openingUnits; today neither happens.
    @Test
    fun `p0 opening balance is represented as an importable opening lot`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 150.000
            Closing Unit Balance: 150.000
            """,
        )
        assertTrue(
            result.holdings.any { holding ->
                holding.quantity?.let {
                    BigDecimal("100.000").compareTo(it) == 0
                } == true
            },
            "no opening-lot holding for the 100 opening units: ${result.holdings}",
        )
    }

    // ============================================================ P1

    // CURRENT: FAIL. Switch pairing demands same date and amount
    // within Rs 1: a T+2 switch-in net of exit load (the normal shape)
    // warns BOTH legs unmatched. Warning noise trains users to ignore
    // the genuine unmatched-leg warning.
    @Test
    fun `p1 switch legs pair across settlement lag and exit load`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Switch Out 10,000.00 100.000 100.0000 0.000
            Closing Unit Balance: 0.000
            Folio No: 87654321
            $scheme2
            Opening Unit Balance: 0.000
            03-Apr-2023 Switch In 9,950.00 99.500 100.0000 99.500
            Closing Unit Balance: 99.500
            """,
        )
        assertFalse(
            result.warnings.anyContains("Unmatched switch"),
            "paired legs warned unmatched: ${result.warnings}",
        )
    }

    // CURRENT: FAIL. Pairing ignores holder: a switch-out under PAN 1
    // silently pairs with an equal switch-in under PAN 2, hiding two
    // genuinely unmatched legs (and a possible wrong-holder import).
    @Test
    fun `p1 switch legs do not pair across holders`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Switch Out 10,000.00 100.000 100.0000 0.000
            Closing Unit Balance: 0.000
            PAN: FGHIJ5678K
            Folio No: 87654321
            $scheme2
            Opening Unit Balance: 0.000
            01-Apr-2023 Switch In 10,000.00 100.000 100.0000 100.000
            Closing Unit Balance: 100.000
            """,
        )
        assertEquals(2, result.transactions.size)
        assertTrue(
            result.transactions[0].panMasked != result.transactions[1].panMasked,
            "fixture must span two holders",
        )
        assertTrue(
            result.warnings.anyContains("Unmatched switch"),
            "cross-holder legs must not pair silently: ${result.warnings}",
        )
    }

    // CURRENT: FAIL. "Folio No. 12345678" (no colon/dash) is not a
    // folio header: folio identity is lost for the whole block and
    // same-scheme folios merge downstream by ISIN alone.
    @Test
    fun `p1 folio label without colon still captures folio`() {
        val result = mfCas(
            """
            Folio No. 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals("XXXX5678", result.transactions.single().instrument.folioMasked)
    }

    // CURRENT: FAIL. Space-grouped structural figures capture only the
    // first group: opening "1 000.000" reads 1, so every balance check
    // in the block mismatches and the opening lot is wrong by 999.
    @Test
    fun `p1 space grouped opening balance reads whole`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 1 000.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 1,050.000
            Closing Unit Balance: 1,050.000
            """,
        )
        val tx = result.transactions.single()
        assertFalse(
            tx.warnings.anyContains("Balance check failed"),
            "phantom balance mismatch: ${tx.warnings}",
        )
        assertEquals(
            "1000.000",
            result.holdings.single {
                it.rawFields["holdingKind"] == "closing"
            }.rawFields["openingUnits"],
        )
    }

    // CURRENT: FAIL. An ISIN inside the narration (the switch TARGET
    // scheme) overrides the scheme-header ISIN as the row identity,
    // keeping the source scheme's name: a hybrid instrument is minted
    // and the disposal lands on the wrong scheme.
    @Test
    fun `p1 isin in switch narration does not override scheme identity`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Switch Out to INF109K01AB7 Beta Fund 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.SWITCH_OUT, tx.type)
        assertEquals("INF204K01UN9", tx.instrument.isin)
    }

    // CURRENT: FAIL. Header has 4 columns, row has 3 tokens because
    // the NAV dash was lost in extraction: leading-column mapping puts
    // the balance (150) in NAV. Column-count mismatch against a known
    // header must be arbitrated by arithmetic/balance, not position.
    @Test
    fun `p1 missing middle column does not shift balance into nav`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            Date Transaction Amount Units NAV Balance
            01-Apr-2023 Purchase 5,000.00 50.000 150.000
            Closing Unit Balance: 150.000
            """,
        )
        val tx = result.transactions.single()
        bd("5000.00", tx.amount)
        bd("50.000", tx.quantity)
        assertNull(tx.price, "balance must not become NAV, price=${tx.price}")
        assertEquals("150.000", tx.rawFields["balance"])
    }

    // CURRENT: FAIL. IDCW payout narration carrying a year number has
    // two numeric tokens, so the amount-only path refuses it and the
    // income is dropped as unrecognised.
    @Test
    fun `p1 idcw payout with year in narration still imports`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 IDCW Payout 2024 714.00
            Closing Unit Balance: 100.000
            """,
        )
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND, tx.type)
        bd("714.00", tx.amount)
    }

    // CURRENT: FAIL. Depository breakup mismatch warns but confidence
    // stays 0.9 (isin+quantity rule), above the review threshold:
    // material warnings do not cap holding confidence.
    @Test
    fun `p1 depository breakup mismatch caps holding confidence`() {
        val csv = """
            ISIN,Security Description,Free Quantity,Locked Quantity,Pledged Quantity,Earmarked Quantity,Total Holding Quantity,Market Price,Market Value,BO ID,PAN
            INE002A01018,RELIANCE INDUSTRIES LTD,5,0,0,0,7,100.00,700.00,1200000087654321,ABCDE1234F
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        val holding = result.holdings.single()
        bd("7", holding.quantity)
        assertTrue(holding.warnings.anyContains("breakup"))
        assertTrue(
            holding.confidence < 0.8,
            "breakup-mismatch holding promoted at ${holding.confidence}",
        )
    }

    // ISO breakup (B) rows are summed (oracle literal); a repeated
    // B row (page repeat) is indistinguishable from a third
    // sub-balance without an account-type column, so the exact
    // duplicate must at least be named (named-warning superset).
    @Test
    fun `p1 iso duplicate breakup row is named not silently summed`() {
        val csv = """
            Src,BnfclOwnrId,ISIN,RcrdTp,CurBal,StmtDt
            CDSL,1200000087654321,INE002A01018,B,90,2024-04-30
            CDSL,1200000087654321,INE002A01018,B,10,2024-04-30
            CDSL,1200000087654321,INE002A01018,B,10,2024-04-30
        """.trimIndent() + "\n"
        // Trailing newline: an open last row is skipped by the
        // oracle truncation guard (cdsl_dpc9.py:66-69,884-889),
        // which would hide the duplicate instead of naming it.
        val result = TabularParsers.parseCsv(csv.toByteArray())
        val holding = result.holdings.single()
        assertTrue(
            holding.warnings.anyContains("duplicate") ||
                result.warnings.anyContains("duplicate"),
            "exact duplicate breakup row summed silently to ${holding.quantity}",
        )
    }

    // CURRENT: FAIL. Minor folio: guardian PAN printed between scheme
    // blocks re-attributes the second scheme of the SAME folio to the
    // guardian. Holder must be pinned at folio level; the minor/
    // guardian warning exists but attribution still splits.
    @Test
    fun `p1 guardian pan does not split minor folio attribution`() {
        val result = mfCas(
            """
            Folio No: 12345678
            Minor PAN: ABCDE1234F
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            Guardian PAN: FGHIJ5678K
            $scheme2
            Opening Unit Balance: 0.000
            02-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals(2, result.transactions.size)
        assertEquals(
            result.transactions[0].panMasked,
            result.transactions[1].panMasked,
            "same folio split across minor/guardian PANs",
        )
    }

    // CURRENT: FAIL. Parser choice is by header-marker confidence, not
    // row yield: an MFCentral summary CAS mentioning NSDL/DP/holdings
    // scores depository 0.9 > MF 0.8, so the MF summary row imports as
    // a depository holding with folio identity lost. (Core analogue
    // of alternate-layout retry accepting the first non-zero parse.)
    @Test
    fun `p1 hybrid statement chooses parser by rows not marker score`() {
        val text = """
            NSDL Consolidated Account Statement
            DP ID: IN123456 Client ID: 12345678
            Holdings
            MFCentral Consolidated Account Summary
            PAN: ABCDE1234F
            Folio No: 12345678
            INF204K01UN9 Alpha Flexi Cap Fund Direct Growth 50.000 100.0000 5,000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.MFCENTRAL_CAS, result.source)
        val holding = result.holdings.single()
        bd("50.000", holding.quantity)
        assertEquals("XXXX5678", holding.instrument.folioMasked)
    }

    // DPC9 04 row carrying its own ISIN in hybrid transaction shape
    // (cdsl_dpc9.py:183) must not be forced into the short-holding
    // branch; the 6-field form is rejected by Chavanni outright.
    @Test
    fun `p1 dpc9 isin transaction row is not forced into holding shape`() {
        val dpc9 = """
            01~1200000087654321~ABCDE1234F~31032024
            04~INE002A01018~RELIANCE INDUSTRIES LTD~CR~01042024~100~0~ON-CR Market purchase~SET1
        """.trimIndent()
        val result = TabularParsers.parseCsv(dpc9.toByteArray())
        assertEquals(1, result.transactions.size, "DPC9 row dropped: ${result.warnings}")
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
        bd("100", tx.quantity)
    }

    // CURRENT: FAIL. Summary row with leading folio + cost column:
    // trailing-4 cap drops the folio into the scheme name and the
    // header-order branch never extracts a folio token.
    @Test
    fun `p1 summary row leading folio is not glued into scheme name`() {
        val result = mfCas(
            """
            Scheme Units NAV Cost Value
            12345678 Alpha Flexi Cap Fund Direct Growth 50.000 100.0000 4,000.00 5,000.00
            """,
        )
        val holding = result.holdings.single()
        bd("50.000", holding.quantity)
        assertEquals("XXXX5678", holding.instrument.folioMasked)
        assertEquals("Alpha Flexi Cap Fund Direct Growth", holding.instrument.name)
    }

    // ============================================================ P2

    // CURRENT: FAIL. Address line without a PIN code after a
    // transaction is swallowed into the narration (page-header guard
    // needs a PAN/period line within 5 lines).
    @Test
    fun `p2 address line without pin is not narration continuation`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            MG Road Bengaluru
            Closing Unit Balance: 50.000
            """,
        )
        assertEquals("Purchase", result.transactions.single().rawType)
    }

    // CURRENT: FAIL. Space-group regrouping is greedy: narration
    // numbers "12 34" adjacent to a 567.890 amount merge into a
    // 1,234,567.890 amount. Arithmetic must arbitrate the regrouping
    // (567.890 = 5.678 x 100 fits; the merged amount does not).
    @Test
    fun `p2 narration numbers are not space merged into amount`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 12 34 567.890 5.678 100.0000 5.678
            Closing Unit Balance: 5.678
            """,
        )
        val tx = result.transactions.single()
        bd("567.890", tx.amount)
        bd("5.678", tx.quantity)
    }

    // CURRENT: FAIL. Malformed grouping "100,00" (decimal comma) warns
    // but still imports amount 10000 (commas stripped). A grouping
    // that is neither Indian nor western must null the value for
    // review, not keep a 100x magnitude.
    @Test
    fun `p2 malformed grouping nulls value instead of keeping magnitude`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 100,00 1.000 100.0000 1.000
            Closing Unit Balance: 1.000
            """,
        )
        val tx = result.transactions.single()
        assertTrue(
            tx.amount?.let { BigDecimal("100").compareTo(it) == 0 } != false,
            "malformed grouping imported amount ${tx.amount}",
        )
    }

    // CURRENT: FAIL. Depository transaction warnings (negative
    // quantity absolutised) do not cap the 0.85 base confidence, so
    // the row sits above the review low-confidence threshold.
    @Test
    fun `p2 depository negative quantity caps confidence`() {
        val csv = """
            Txn Date,ISIN,Security Description,Debit/Credit,Quantity,Description,BO ID,PAN
            01-04-2024,INE002A01018,RELIANCE INDUSTRIES LTD,CR,-10,Market purchase,1200000087654321,ABCDE1234F
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        val tx = result.transactions.single()
        bd("10", tx.quantity)
        assertTrue(tx.warnings.anyContains("Negative quantity"))
        assertTrue(
            tx.confidence < 0.8,
            "warned depository row promoted at ${tx.confidence}",
        )
    }

    // ============================================================ pins

    // CURRENT: PASS (pin). Same-day equal switch legs pair silently.
    @Test
    fun `pin same day equal switch legs pair without warning`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 Switch Out 10,000.00 100.000 100.0000 0.000
            Closing Unit Balance: 0.000
            Folio No: 87654321
            $scheme2
            Opening Unit Balance: 0.000
            01-Apr-2023 Switch In 10,000.00 100.000 100.0000 100.000
            Closing Unit Balance: 100.000
            """,
        )
        assertFalse(result.warnings.anyContains("Unmatched switch"))
    }

    // CURRENT: PASS (pin). IDCW payout with dash units/NAV columns.
    @Test
    fun `pin idcw payout with dash columns imports as dividend`() {
        val result = mfCas(
            """
            Folio No: 12345678
            $scheme1
            Opening Unit Balance: 100.000
            01-Apr-2023 IDCW Payout 714.00 - - 100.000
            Closing Unit Balance: 100.000
            """,
        )
        assertEquals(1, result.transactions.size, "IDCW row dropped: ${result.warnings}")
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND, tx.type)
        bd("714.00", tx.amount)
        assertNull(tx.quantity)
    }

    // CURRENT: PASS (pin). Slash folio variant keeps its suffix.
    @Test
    fun `pin slash folio variant is captured`() {
        val result = mfCas(
            """
            Folio No: 12345678/90
            $scheme1
            Opening Unit Balance: 0.000
            01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000
            Closing Unit Balance: 50.000
            """,
        )
        val folio = result.transactions.single().instrument.folioMasked
        assertTrue(folio != null && folio.endsWith("/90"), "folio=$folio")
    }

    // CURRENT: PASS (pin). CasImportService re-prompts once on a wrong
    // password and wipes both arrays. (PdfBox variant spellings live
    // in the app layer; see report for the variant-bypass break.)
    @Test
    fun `pin cas import service reprompts once and wipes passwords`() {
        val passwords = ArrayDeque(listOf("wrong".toCharArray(), "right".toCharArray()))
        val handed = mutableListOf<CharArray>()
        val service = CasImportService(
            extractor = object : PdfTextExtractor {
                override fun extract(
                    pdfBytes: ByteArray,
                    password: CharArray?,
                ): ExtractedText {
                    if (password == null || String(password) != "right") {
                        throw WrongPdfPasswordException()
                    }
                    return ExtractedText(
                    listOf(
                        "CAMS Consolidated Account Statement\n" +
                            "PAN: ABCDE1234F\nFolio No: 12345678\n" +
                            "$scheme1\nOpening Unit Balance: 0.000\n" +
                            "01-Apr-2023 Purchase 5,000.00 50.000 100.0000 50.000\n" +
                            "Closing Unit Balance: 50.000",
                        ),
                    )
                }
            },
            passwordProvider = PasswordProvider {
                passwords.removeFirst().also { handed += it }
            },
        )
        val pdf = "%PDF-1.4 /Encrypt".toByteArray()
        val result = service.parsePdf(pdf, "cas.pdf")
        assertEquals(1, result.transactions.size)
        assertTrue(
            handed.all { array -> array.all { it == '\u0000' } },
            "password arrays must be wiped",
        )
    }
}
