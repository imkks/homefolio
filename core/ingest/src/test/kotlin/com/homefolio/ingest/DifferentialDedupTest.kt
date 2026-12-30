package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/**
 * Area 5 (dedup) of the Homefolio <-> Chavanni differential accuracy
 * harness. Expected values in
 * `src/test/resources/differential/dedup/dedup_cases.json` are
 * oracle-executed, not hand-computed: tools/differential/gen_dedup.py
 * runs pinned Chavanni @82c60bf preview_import+commit_import on a
 * fresh temp DB per case and reads holdings back via compute_holdings.
 *
 * Layer choice: dedup lives in core/ingest (Pipeline.kt buildPreview /
 * buildCommitPlan / dedupEdge, fingerprint + twin occurrence), so this
 * test runs in core/ingest unit tests, not the app layer. The ledger
 * between steps is simulated exactly as the app presents it to dedup
 * (StatementImport.existingTransactions): committed rows re-enter as
 * [ExistingTransaction] with the stored ingest fingerprint
 * (`ingest:<fingerprint>` stripped), cancelled removals and replaced
 * rows leave, duplicates/conflicts/settled rows never enter.
 *
 * Entry seams (same as the generator): Zerodha/CDSL steps are raw file
 * bytes parsed by [TabularParsers.parseCsv]; CAMS CAS steps enter at
 * the post-extraction seam as an authored [ParseResult] whose rows the
 * generator cross-asserts against the oracle parser's events/cancelled
 * legs. PDF extraction is a different harness area.
 *
 * File-hash layer: each step is a file, so the simulation hashes
 * its identity (raw content for Zerodha/CDSL steps; file name +
 * authored rows/legs for CAMS steps, whose PDF bytes are the
 * extraction area's concern) and carries committed
 * [FileImportKey]s forward exactly as the app carries committed
 * import batches. `oracleAlreadyImported` IS asserted for every
 * step, as are row statuses, committed/duplicate/conflict/
 * settles/parser-skipped counts, cancelled removals and exact
 * final units. Cancelled legs committed by a step are carried
 * forward as [CancelledLegMemory], as the app persists them
 * with the batch.
 *
 * A failure here is a real divergence from the oracle until proven
 * otherwise -- do not weaken the fixture to make it pass; regenerate
 * only from the pinned oracle.
 */
class DifferentialDedupTest {

    @TestFactory
    fun `dedup differential cases`(): List<DynamicTest> {
        val text = checkNotNull(
            javaClass.getResourceAsStream(
                "/differential/dedup/dedup_cases.json",
            ),
        ) { "missing dedup_cases.json; run tools/differential/gen_dedup.py" }
            .readBytes().toString(Charsets.UTF_8)
        val doc = DedupFixtureJson.parse(text).asMap()
        assertEquals("82c60bf", doc["oracleCommit"])
        return doc["cases"].asList().map { caseValue ->
            val case = caseValue.asMap()
            DynamicTest.dynamicTest(case["id"] as String) {
                runCase(case)
            }
        }
    }

    private fun runCase(case: Map<String, Any?>) {
        val caseId = case["id"] as String
        val existing = mutableListOf<ExistingTransaction>()
        val committedFileKeys = mutableSetOf<FileImportKey>()
        val cancelledMemory = mutableListOf<CancelledLegMemory>()
        var nextLedgerId = 1
        case["steps"].asList().forEachIndexed { stepIndex, stepValue ->
            val step = stepValue.asMap()
            val where = "$caseId step $stepIndex (${step["fileName"]})"
            val parseResult = parseStep(step)
            val fileHash = stepFileHash(step)
            val preview = buildPreview(
                parseResult,
                fileName = step["fileName"] as String,
                existing = existing.toList(),
                fileHash = fileHash,
                committedFileKeys = committedFileKeys.toSet(),
                cancelledMemory = cancelledMemory.toList(),
            )
            val plan = buildCommitPlan(preview, existing.toList()) {
                "commit-$caseId-$stepIndex"
            }
            assertTrue(plan.blockers.isEmpty()) {
                "$where: unexpected commit blockers ${plan.blockers}"
            }
            val expected = step["expected"].asMap()
            assertEquals(
                expected["oracleAlreadyImported"] as Boolean,
                preview.alreadyImported,
                "$where alreadyImported",
            )
            val statuses = preview.transactions.map { row ->
                when (row.classification) {
                    Classification.New -> "new"
                    is Classification.Duplicate -> "duplicate"
                    is Classification.Conflict -> "conflict"
                    is Classification.Settled -> "settles"
                }
            }
            assertEquals(
                expected["statuses"].asList().map { it as String },
                statuses,
                "$where statuses",
            )
            assertEquals(
                expected["committed"].asInt(), plan.entries.size,
                "$where committed",
            )
            assertEquals(
                expected["duplicate"].asInt(), preview.duplicateCount,
                "$where duplicate",
            )
            assertEquals(
                expected["conflict"].asInt(), preview.conflictCount,
                "$where conflict",
            )
            assertEquals(
                expected["settles"].asInt(), preview.settlesCount,
                "$where settles",
            )
            assertEquals(
                expected["parserSkipped"].asInt(), parseResult.skippedRows,
                "$where parserSkipped",
            )
            assertEquals(
                expected["cancelledRemovals"].asInt(),
                plan.cancelledRemovals.size,
                "$where cancelledRemovals",
            )

            // Apply the commit to the simulated ledger.
            val removeIds = plan.cancelledRemovals.map { it.id }.toSet() +
                plan.replacedSnapshots.map { it.id }.toSet()
            existing.removeAll { it.id in removeIds }
            for (entry in plan.entries) {
                existing += entry.transaction.toExisting(
                    "ledger-${nextLedgerId++}",
                )
            }
            // The batch commits (blockers asserted empty above):
            // its file key and cancelled legs are remembered,
            // exactly as the app persists them. An
            // already-imported commit writes nothing new.
            if (!preview.alreadyImported) {
                committedFileKeys += FileImportKey(
                    fileHash, INGEST_PARSER_VERSION,
                )
                if (plan.cancelledLegs.isNotEmpty()) {
                    cancelledMemory += CancelledLegMemory(
                        importId = "commit-$caseId-$stepIndex",
                        legs = plan.cancelledLegs,
                    )
                }
            }
            assertUnits(
                expected["unitsAfter"].asMap(), existing, "$where unitsAfter",
            )
        }
        assertUnits(
            case["expectedFinalUnits"].asMap(), existing,
            "$caseId finalUnits",
        )
    }

    /**
     * Hash of the step's file identity. Zerodha/CDSL steps carry
     * raw content, hashed as the app hashes picked bytes. CAMS
     * steps enter post-extraction, so their file identity is the
     * name plus the authored rows/legs: the same statement under
     * a new name is a different file (oracleAlreadyImported
     * false in the fixture), the identical file is not.
     */
    private fun stepFileHash(step: Map<String, Any?>): String {
        val identity = when (step["kind"] as String) {
            "zerodha_csv", "cdsl_csv" -> step["content"] as String
            else -> (step["fileName"] as String) + "|" +
                step["homefolio"].toString()
        }
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun parseStep(step: Map<String, Any?>): ParseResult =
        when (step["kind"] as String) {
            "zerodha_csv", "cdsl_csv" -> TabularParsers.parseCsv(
                (step["content"] as String).toByteArray(Charsets.UTF_8),
                fileName = step["fileName"] as String,
            )
            "cams_cas" -> {
                val hf = step["homefolio"].asMap()
                ParseResult(
                    source = SourceKind.CAMS_CAS,
                    transactions = hf["transactions"].asList().map {
                        val tx = it.asMap()
                        ParsedTransaction(
                            source = SourceKind.CAMS_CAS,
                            instrument = InstrumentRef(
                                isin = tx["isin"] as String,
                                name = tx["name"] as String,
                                folioMasked = tx["folioMasked"] as String,
                            ),
                            type = TxType.valueOf(tx["type"] as String),
                            tradeDate = LocalDate.parse(
                                tx["tradeDate"] as String,
                            ),
                            quantity = BigDecimal(tx["quantity"] as String),
                            price = BigDecimal(tx["price"] as String),
                            amount = BigDecimal(tx["amount"] as String),
                            currency = tx["currency"] as String,
                            accountMasked = tx["accountMasked"] as String,
                            panMasked = tx["panMasked"] as String,
                            rawFields = mapOf(
                                "amc" to tx["amc"] as String,
                            ) + (tx["balance"] as String?)
                                ?.let { mapOf("balance" to it) }
                                .orEmpty(),
                        )
                    },
                    cancelled = hf["cancelled"].asList().map {
                        val leg = it.asMap()
                        CancelledLeg(
                            accountKey = leg["accountKey"] as String,
                            instrumentKey = leg["instrumentKey"] as String,
                            eventType = leg["eventType"] as String,
                            tradeDate = LocalDate.parse(
                                leg["tradeDate"] as String,
                            ),
                            quantity = BigDecimal(leg["quantity"] as String),
                            amount = BigDecimal(leg["amount"] as String),
                            folioMasked = leg["folioMasked"] as String?,
                            panMasked = leg["panMasked"] as String?,
                        )
                    },
                )
            }
            else -> error("unknown step kind ${step["kind"]}")
        }

    /** Committed row as the app's dedup input presents it next import. */
    private fun ParsedTransaction.toExisting(id: String) = ExistingTransaction(
        id = id,
        source = source,
        externalId = externalId,
        instrument = instrument,
        type = type,
        tradeDate = tradeDate,
        quantity = quantity,
        price = price,
        amount = amount,
        currency = currency,
        accountMasked = accountMasked,
        accountHash = accountHash,
        // Stored rows carry the account owner's masked PAN
        // (the oracle confirms an owner PAN for every account
        // at commit; the app derives it from the account), so
        // a Zerodha row that named no PAN still has an owner.
        panMasked = panMasked ?: "••••••1234",
        balance = printedBalance(),
        // Stored ingest fingerprint, `ingest:` prefix stripped
        // (StatementImport.existingTransactions).
        fingerprint = fingerprint(),
        charges = charges,
        mfIdentityHash = rawFields["mfIdentityHash"],
        holderIdentityHash = rawFields["holderIdentityHash"],
        openingOnly = rawFields["opening_balance_only"] == "true" ||
            rawFields["demat_opening_balance"] == "true",
    )

    private fun assertUnits(
        expected: Map<String, Any?>,
        existing: List<ExistingTransaction>,
        where: String,
    ) {
        for ((isin, unitsValue) in expected) {
            val actual = existing
                .filter { it.instrument.isin == isin }
                .fold(BigDecimal.ZERO) { acc, row ->
                    val qty = row.quantity ?: BigDecimal.ZERO
                    acc + when (row.type) {
                        TxType.BUY, TxType.PURCHASE, TxType.SWITCH_IN,
                        TxType.TRANSFER_IN -> qty
                        TxType.SELL, TxType.REDEMPTION, TxType.SWITCH_OUT,
                        TxType.TRANSFER_OUT -> qty.negate()
                        else -> BigDecimal.ZERO
                    }
                }
            assertEquals(
                0, BigDecimal(unitsValue as String).compareTo(actual),
                "$where $isin: expected $unitsValue units, got $actual " +
                    "from $existing",
            )
        }
    }
}

@Suppress("UNCHECKED_CAST")
private fun Any?.asMap(): Map<String, Any?> = this as Map<String, Any?>

@Suppress("UNCHECKED_CAST")
private fun Any?.asList(): List<Any?> = this as List<Any?>

private fun Any?.asInt(): Int = (this as Number).toInt()

/**
 * Minimal JSON reader for the fixture (core/ingest has no JSON
 * dependency and this harness adds none). Objects, arrays, strings
 * with escapes, numbers, booleans, null -- the full fixture grammar.
 */
private object DedupFixtureJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.ws()
        check(parser.atEnd()) { "trailing JSON at ${parser.pos}" }
        return value
    }

    private class Parser(private val text: String) {
        var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun ws() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun value(): Any? {
            ws()
            return when (val c = text[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> {
                    check(c == '-' || c.isDigit()) { "bad JSON at $pos" }
                    number()
                }
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            check(text.startsWith(word, pos)) { "bad literal at $pos" }
            pos += word.length
            return value
        }

        private fun obj(): Map<String, Any?> {
            pos++ // {
            val out = linkedMapOf<String, Any?>()
            ws()
            if (text[pos] == '}') {
                pos++
                return out
            }
            while (true) {
                ws()
                val key = string()
                ws()
                check(text[pos] == ':') { "expected : at $pos" }
                pos++
                out[key] = value()
                ws()
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> error("expected , or } at $pos")
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++ // [
            val out = mutableListOf<Any?>()
            ws()
            if (text[pos] == ']') {
                pos++
                return out
            }
            while (true) {
                out += value()
                ws()
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> error("expected , or ] at $pos")
                }
            }
        }

        private fun string(): String {
            check(text[pos] == '"') { "expected string at $pos" }
            pos++
            val sb = StringBuilder()
            while (true) {
                when (val c = text[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(
                                text.substring(pos, pos + 4)
                                    .toInt(16).toChar(),
                            )
                            pos += 4
                        }
                        else -> error("bad escape \\$e at $pos")
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun number(): Number {
            val start = pos
            while (pos < text.length &&
                text[pos] in "-+0123456789.eE"
            ) {
                pos++
            }
            val token = text.substring(start, pos)
            return token.toLongOrNull() ?: token.toDouble()
        }
    }
}
