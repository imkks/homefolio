package com.homefolio.app.feature.healthdepth

import java.util.Locale

import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Stream E port: Chavanni data-health / reconciliation / corporate-action /
 * instrument-depth / people logic that works fully offline, as pure Kotlin
 * (no Android, no Compose, no I/O). Sources read statically:
 * `core/analytics/data_health.py`, `core/ledger/quality.py`,
 * `core/ledger/engine.py:compute_reconcile`, `core/ledger/settlement.py`,
 * `core/ledger/corporate_actions.py`, `core/extensions/
 * corporate_action_proposer.py`, `core/feeds/corporate_actions_coverage.py`,
 * `core/nps.py`, `core/ledger/fixed_deposits.py`, `core/sgb.py`,
 * `core/account_labels.py`, `core/labels.py`, `core/alert_rules.py`,
 * `core/alerts.py` (offline lifecycle only; webhooks excluded),
 * `core/change_sets.py`, `core/ingest/accounts.py` (joint holders),
 * `web/routes/settings.py` (reassign), `frontend/src/lib/manualAccounts.ts`
 * and the user guide's duplicate / repeat-monthly rules.
 *
 * Locked Homefolio rules kept throughout: unknown is null, never zero;
 * nothing is guessed (an ambiguous announcement is a notice, not a ratio);
 * raw PAN/PRAN/account numbers are never returned — labels mask first.
 */

// ------------------------------------------------------------------ labels

/** Chavanni `account_labels.py` + `labels.py`, masking every identifier. */
object AccountLabels {

    /**
     * "Institution · ••••4821". A raw-looking identifier is masked to its
     * last four characters (PRAN/PAN included); an already-masked value is
     * kept. Never returns a full account number.
     */
    fun label(institution: String?, identifier: String?, type: AccountType? = null): String {
        val inst = institution?.trim()?.ifBlank { null }
        val masked = maskIdentifier(identifier)
        return listOfNotNull(inst, masked).joinToString(" · ")
            .ifBlank { type?.let { accountTypeLabel(it) } ?: "Account" }
    }

    fun maskIdentifier(identifier: String?): String? {
        val raw = identifier?.trim()?.ifBlank { null } ?: return null
        if (raw.any { it == '•' || it == '*' }) return raw
        val compact = raw.filter { !it.isWhitespace() }
        return if (compact.length <= 4) "••••" else "••••" + compact.takeLast(4)
    }

    fun accountTypeLabel(type: AccountType): String = when (type) {
        AccountType.DEMAT -> "Demat"
        AccountType.MF_FOLIO -> "MF folio"
        AccountType.BANK -> "Bank"
        AccountType.EPF -> "EPF"
        AccountType.PPF -> "PPF"
        AccountType.NPS -> "NPS"
        AccountType.FIXED_DEPOSIT -> "Fixed deposit"
        AccountType.OTHER -> "Other account"
    }

    fun assetClassLabel(assetClass: AssetClass): String = when (assetClass) {
        AssetClass.MUTUAL_FUND -> "Mutual fund"
        AssetClass.EQUITY -> "Share"
        AssetClass.SGB -> "Sovereign Gold Bond"
        AssetClass.EPF -> "EPF"
        AssetClass.PPF -> "PPF"
        AssetClass.NPS -> "NPS"
        AssetClass.FIXED_DEPOSIT -> "Fixed deposit"
        AssetClass.CASH -> "Cash / bank"
        AssetClass.OTHER -> "Other asset"
    }

    fun eventLabel(event: LedgerEvent): String = when (event) {
        is Buy -> "Purchase"
        is Sell -> "Sale"
        is OpeningLot -> "Opening lot"
        is DividendReinvest -> "Dividend reinvested"
        is Dividend -> "Dividend"
        is Interest -> "Interest"
        is Fee -> "Fee / charge"
        is Split -> "Split"
        is Bonus -> "Bonus"
        is TransferIn -> "Transfer in"
        is TransferOut -> "Transfer out"
        is Reversal -> "Reversal"
    }
}

// --------------------------------------------------------------- staleness

/**
 * Chavanni statement/feed staleness limits (`settings.py` defaults:
 * CAS/broker 35d, NAV 3d, bhavcopy/corporate-actions 4d, CSV 90d) and the
 * coverage-interval merge from `data_health._merge_coverage`.
 */
object Staleness {

    val SOURCE_LABELS: Map<String, String> = mapOf(
        "cas_cams" to "CAMS MF CAS",
        "cas_kfintech" to "KFintech MF CAS",
        "cas_mfcentral" to "MFCentral MF CAS",
        "cas_nsdl" to "NSDL Demat CAS",
        "cas_cdsl" to "CDSL Demat CAS",
        "zerodha_tradebook" to "Zerodha tradebook",
        "cdsl_dpc9" to "CDSL Easi transaction file",
        "chavanni_csv" to "CSV statement",
    )

    fun sourceLabel(sourceKind: String): String =
        SOURCE_LABELS[sourceKind] ?: sourceKind.replace('_', ' ')
            .replaceFirstChar { it.uppercase() }

    /** Days after which a statement source is due again; null = no due date. */
    fun statementLimitDays(sourceKind: String): Int? =
        statementLimitDays(sourceKind, FreshnessThresholds.DEFAULTS)

    /**
     * Same limits with the user's Settings overrides applied
     * (category defaults are exactly the values above).
     */
    fun statementLimitDays(
        sourceKind: String,
        thresholds: FreshnessThresholds,
    ): Int? = FreshnessThresholds.categoryForSourceKind(sourceKind)
        ?.let { thresholds.daysFor(it) }

    fun feedLimitDays(feed: String): Int =
        feedLimitDays(feed, FreshnessThresholds.DEFAULTS)

    /**
     * Feed limit with overrides; a "no limit" override reads
     * as the largest representable age so the stale check
     * simply never fires for that feed.
     */
    fun feedLimitDays(
        feed: String,
        thresholds: FreshnessThresholds,
    ): Int {
        val category = FreshnessThresholds.categoryForFeed(feed)
        if (category != null) {
            return thresholds.daysFor(category) ?: Int.MAX_VALUE
        }
        return when (feed) {
            "sync-corporate-actions" -> 4
            else -> 5
        }
    }

    data class CoverageGap(val start: LocalDate, val end: LocalDate) {
        val days: Long get() = ChronoUnit.DAYS.between(start, end) + 1
    }

    /** Gaps between covered intervals (adjacent/overlapping merge first). */
    fun coverageGaps(intervals: List<Pair<LocalDate, LocalDate>>): List<CoverageGap> {
        val sorted = intervals
            .map { (a, b) -> if (a <= b) a to b else b to a }
            .sortedBy { it.first }
        if (sorted.size < 2) return emptyList()
        val merged = mutableListOf<Pair<LocalDate, LocalDate>>()
        for ((start, end) in sorted) {
            val prev = merged.lastOrNull()
            if (prev != null && !start.isAfter(prev.second.plusDays(1))) {
                if (end.isAfter(prev.second)) merged[merged.lastIndex] = prev.first to end
            } else {
                merged += start to end
            }
        }
        return merged.zipWithNext().mapNotNull { (prev, next) ->
            if (next.first.isAfter(prev.second.plusDays(1))) {
                CoverageGap(prev.second.plusDays(1), next.first.minusDays(1))
            } else {
                null
            }
        }
    }
}

// ---------------------------------------------------------- corporate acts

/** Chavanni proposer strict purpose parser + coverage + fraction notes. */
object CorporateActions {

    enum class NoticeKind { DEMERGER, MERGER, RIGHTS, CAPITAL_REDUCTION, UNPARSEABLE }

    data class ParsedPurpose(
        val splitRatio: Pair<Int, Int>? = null,
        val bonusRatio: Pair<Int, Int>? = null,
        val notice: NoticeKind? = null,
    ) {
        val unparseable: Boolean get() = notice == NoticeKind.UNPARSEABLE ||
            (splitRatio == null && bonusRatio == null)
    }

    private val BONUS_RE = Regex("""\bBONUS\s*(\d+)\s*:\s*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val FV_SPLIT_RE = Regex(
        """\b(?:FV\s*SPLT|(?:FACE\s+VALUE\s+SPLIT(?:\s*\(SUB-?DIVISION\))?|SUB[-\s]?DIVISION|CONSOLIDATION)\b)""" +
            """.*?(?:FRM|FROM)\s*(?:RS\.?|RE\.?|INR)?\s*(\d+(?:\.\d+)?)\s*/?-?""" +
            """(?:\s*(?:PER\s+SHARE|EACH))?\s*TO\s*(?:RS\.?|RE\.?|INR)?\s*(\d+(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CONSOLIDATION_RE = Regex(
        """\bCNSLDATN\s*(?:FRM|FROM)?\s*(?:RS|RE)\.?\s*(\d+(?:\.\d+)?)\s*/?-?""" +
            """\s*TO\s*(?:RS|RE)\.?\s*(\d+(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun reduce(num: BigDecimal, den: BigDecimal): Pair<Int, Int>? {
        if (num.signum() <= 0 || den.signum() <= 0 || num.compareTo(den) == 0) return null
        // Face values are small decimals; scale to integers then reduce.
        val scale = maxOf(num.scale(), den.scale(), 0)
        var n = num.movePointRight(scale).toBigInteger()
        var d = den.movePointRight(scale).toBigInteger()
        val gcd = n.gcd(d)
        n /= gcd; d /= gcd
        if (n > 1000.toBigInteger() || d > 1000.toBigInteger()) return null
        return n.toInt() to d.toInt()
    }

    /**
     * Strictly parse an exchange announcement purpose. Anything ambiguous
     * comes back as a notice kind, never a guessed ratio — the proposer
     * rule. [categoryHint] mirrors NSE's event category when known
     * ("split", "bonus", "split_and_bonus", "demerger", …).
     */
    fun parsePurpose(purpose: String, categoryHint: String? = null): ParsedPurpose {
        val text = purpose.trim().replace(Regex("[\\s\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"), " ")
        if (text.isEmpty()) return ParsedPurpose(notice = NoticeKind.UNPARSEABLE)
        var bonus: Pair<Int, Int>? = null
        BONUS_RE.find(text)?.let { m ->
            val n = m.groupValues[1].toBigDecimalOrNull()
            val d = m.groupValues[2].toBigDecimalOrNull()
            if (n != null && d != null && n.signum() > 0 && d.signum() > 0) {
                bonus = if (n.compareTo(d) == 0) 1 to 1 else reduce(n, d)
            }
        }
        var split: Pair<Int, Int>? = null
        val sm = FV_SPLIT_RE.find(text) ?: CONSOLIDATION_RE.find(text)
        if (sm != null) {
            val oldFv = sm.groupValues[1].toBigDecimalOrNull()
            val newFv = sm.groupValues[2].toBigDecimalOrNull()
            if (oldFv != null && newFv != null) {
                split = reduce(oldFv, newFv)
                val consolidation = Regex("CNSLDATN|CONSOLIDATION", RegexOption.IGNORE_CASE)
                    .containsMatchIn(text)
                // A consolidation can't lower the face value; don't guess.
                if (consolidation && newFv <= oldFv) split = null
            }
        }
        val hint = categoryHint?.trim()?.lowercase(Locale.ROOT)
        return when (hint) {
            "split_and_bonus" ->
                if (split == null || bonus == null) {
                    ParsedPurpose(split, bonus, NoticeKind.UNPARSEABLE)
                } else {
                    ParsedPurpose(split, bonus)
                }
            "split" ->
                if (split == null) ParsedPurpose(notice = NoticeKind.UNPARSEABLE)
                else ParsedPurpose(splitRatio = split)
            "bonus" ->
                if (bonus == null) ParsedPurpose(notice = NoticeKind.UNPARSEABLE)
                else ParsedPurpose(bonusRatio = bonus)
            "demerger" -> ParsedPurpose(notice = NoticeKind.DEMERGER)
            "merger" -> ParsedPurpose(notice = NoticeKind.MERGER)
            "rights" -> ParsedPurpose(notice = NoticeKind.RIGHTS)
            "capital_reduction" -> ParsedPurpose(notice = NoticeKind.CAPITAL_REDUCTION)
            else -> when {
                split != null || bonus != null -> ParsedPurpose(split, bonus)
                else -> ParsedPurpose(notice = noticeKindOf(text))
            }
        }
    }

    fun noticeKindOf(text: String): NoticeKind = when {
        Regex("demerger", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
            NoticeKind.DEMERGER
        Regex("merger|amalgamation", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
            NoticeKind.MERGER
        Regex("rights", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
            NoticeKind.RIGHTS
        Regex("capital reduction", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
            NoticeKind.CAPITAL_REDUCTION
        else -> NoticeKind.UNPARSEABLE
    }

    data class FractionPreview(
        val wholeUnitsAfter: BigDecimal,
        val fractionDropped: BigDecimal,
        val note: String?,
    )

    /**
     * Pending-bonus / fraction note: whole-unit kinds credit whole shares;
     * a leftover fraction is usually paid out in cash, so it is named,
     * never silently dropped (Chavanni `pending_bonus_note`).
     */
    fun fractionPreview(
        heldQuantity: BigDecimal,
        numerator: Int,
        denominator: Int,
        isBonus: Boolean,
    ): FractionPreview {
        if (denominator <= 0 || numerator <= 0 || heldQuantity.signum() <= 0) {
            return FractionPreview(heldQuantity, BigDecimal.ZERO, null)
        }
        val factor = if (isBonus) {
            BigDecimal.ONE + BigDecimal(numerator)
                .divide(BigDecimal(denominator), 12, RoundingMode.HALF_UP)
        } else {
            BigDecimal(numerator)
                .divide(BigDecimal(denominator), 12, RoundingMode.HALF_UP)
        }
        val exact = heldQuantity.multiply(factor)
        val whole = exact.setScale(0, RoundingMode.FLOOR)
        val fraction = exact.subtract(whole)
        val note = if (fraction.signum() > 0) {
            val fracText = fraction.stripTrailingZeros().toPlainString()
            "That leaves a fraction of $fracText of a share. Fractions are " +
                "usually paid out in cash by the company — record that cash " +
                "when it arrives; it is not added here."
        } else {
            null
        }
        return FractionPreview(whole, fraction, note)
    }

    /** Chavanni `UNUSUAL_BONUS_RATIO`: bonus above 2:1 deserves a re-check. */
    fun unusualWarning(numerator: Int, denominator: Int, isBonus: Boolean): String? {
        if (!isBonus || denominator <= 0) return null
        val ratio = BigDecimal(numerator)
            .divide(BigDecimal(denominator), 4, RoundingMode.HALF_UP)
        return if (ratio > BigDecimal(2)) {
            "A bonus above 2:1 is unusual. Check the announcement ratio " +
                "before saving — free shares come first, as in 1:1."
        } else {
            null
        }
    }

    /** Ex-date vs allotment/record-date guidance (Chavanni date notes). */
    fun dateNote(exDate: LocalDate, allotmentOrRecord: LocalDate?): String? {
        if (allotmentOrRecord == null) return null
        val lead = ChronoUnit.DAYS.between(exDate, allotmentOrRecord)
        return when {
            lead < 0 ->
                "The allotment/record date is before the ex-date. The " +
                    "effective date should be the ex-date."
            lead > 30 ->
                "Allotment is more than 30 days after the ex-date, which " +
                    "is unusual. Check both dates."
            lead > 0 ->
                "Bonus shares are usually credited a few days after the " +
                    "ex-date; the quantity change is dated at the ex-date."
            else -> null
        }
    }

    data class Coverage(
        val heldEquityCount: Int,
        val isinCoveredCount: Int,
        val symbolOnlyCount: Int,
        val uncoveredCount: Int,
        val checkedThrough: LocalDate?,
        val summaryText: String,
    )

    /**
     * Offline coverage summary (Chavanni `corporate_action_coverage`):
     * how many held shares an exchange corporate-action check could even
     * match. Homefolio has no corporate-action feed yet, so
     * [checkedThrough] is null and the text says so plainly instead of
     * implying a check happened.
     */
    fun coverageSummary(
        heldEquityIsins: List<String?>,
        heldEquitySymbols: List<String?>,
        checkedThrough: LocalDate? = null,
    ): Coverage {
        val total = maxOf(heldEquityIsins.size, heldEquitySymbols.size)
        var isinCovered = 0
        var symbolOnly = 0
        var uncovered = 0
        for (i in 0 until total) {
            val isin = heldEquityIsins.getOrNull(i)?.trim()?.ifBlank { null }
            val symbol = heldEquitySymbols.getOrNull(i)?.trim()?.ifBlank { null }
            when {
                isin != null -> isinCovered++
                symbol != null -> symbolOnly++
                else -> uncovered++
            }
        }
        val summary = buildString {
            if (total == 0) {
                append("No shares held, so no corporate-action check is needed.")
            } else if (checkedThrough == null) {
                append(
                    "Corporate actions are not checked automatically yet. " +
                        "$isinCovered of $total held share" +
                        (if (total == 1) "" else "s") +
                        " could be matched by ISIN when a feed is added",
                )
                if (symbolOnly > 0) append("; $symbolOnly by symbol only")
                if (uncovered > 0) {
                    append("; $uncovered ha" + (if (uncovered == 1) "s" else "ve") +
                        " no identifier to match")
                }
                append(". Add a bonus or split from the holding when one is announced.")
            } else {
                append("Checked $total share${if (total == 1) "" else "s"} " +
                    "to $checkedThrough.")
                if (uncovered > 0) append(" $uncovered could not be matched.")
            }
        }
        return Coverage(total, isinCovered, symbolOnly, uncovered, checkedThrough, summary)
    }
}

// ------------------------------------------------------------- change sets

/**
 * Chavanni `change_sets.py` offline core: a proposal is a small, capped,
 * validated list of operations with expected-state checks, a stable
 * fingerprint for dedup, and a plain-words description. Approval applies
 * through the existing ledger paths; nothing here writes.
 */
object ChangeSets {

    const val MAX_OPS = 20
    const val MAX_LABEL_CHARS = 200
    const val MAX_REASON_CHARS = 500
    const val SAME_ACTION_DAYS = 45L

    sealed interface Op {
        data class CorporateAction(
            val instrumentId: UUID,
            val instrumentName: String,
            val isBonus: Boolean,
            val numerator: Int,
            val denominator: Int,
            val exDate: LocalDate,
            val evidence: String? = null,
        ) : Op

        data class Notice(
            val instrumentName: String,
            val kind: CorporateActions.NoticeKind,
            val detail: String,
        ) : Op

        data class TransactionEdit(
            val eventId: UUID,
            val expectedQuantity: BigDecimal?,
            val expectedDate: LocalDate?,
            val newQuantity: BigDecimal?,
            val newAmount: BigDecimal?,
            val newDate: LocalDate?,
            val reason: String? = null,
        ) : Op

        data class TransactionDelete(
            val eventId: UUID,
            val expectedQuantity: BigDecimal?,
            val expectedDate: LocalDate?,
            val reason: String? = null,
        ) : Op
    }

    fun validate(ops: List<Op>): List<String> {
        val errors = mutableListOf<String>()
        if (ops.isEmpty()) errors += "A proposal needs at least one change."
        if (ops.size > MAX_OPS) errors += "A proposal can hold at most $MAX_OPS changes."
        for (op in ops) {
            when (op) {
                is Op.CorporateAction -> {
                    if (op.numerator !in 1..1000 || op.denominator !in 1..1000) {
                        errors += "Ratio parts must be whole numbers from 1 to 1000."
                    }
                    if (!op.isBonus && op.numerator == op.denominator) {
                        errors += "A split ratio cannot be 1:1."
                    }
                    if (op.instrumentName.length > MAX_LABEL_CHARS) {
                        errors += "Instrument name is too long."
                    }
                    if ((op.evidence?.length ?: 0) > 1000) {
                        errors += "Evidence text is too long."
                    }
                }
                is Op.Notice -> {
                    if (op.detail.isBlank()) errors += "A notice needs a detail."
                    if (op.detail.length > MAX_REASON_CHARS) {
                        errors += "Notice detail is too long."
                    }
                }
                is Op.TransactionEdit -> {
                    if (op.newQuantity == null && op.newAmount == null && op.newDate == null) {
                        errors += "An edit must change quantity, amount or date."
                    }
                    if (op.newQuantity != null && op.newQuantity.signum() <= 0) {
                        errors += "New quantity must be above zero."
                    }
                    if ((op.reason?.length ?: 0) > MAX_REASON_CHARS) {
                        errors += "Reason is too long."
                    }
                }
                is Op.TransactionDelete -> {
                    if ((op.reason?.length ?: 0) > MAX_REASON_CHARS) {
                        errors += "Reason is too long."
                    }
                }
            }
        }
        return errors
    }

    fun describe(op: Op): String = when (op) {
        is Op.CorporateAction ->
            (if (op.isBonus) "Bonus " else "Split ") +
                "${op.numerator}:${op.denominator} for ${op.instrumentName} " +
                "from ${op.exDate}"
        is Op.Notice -> when (op.kind) {
            CorporateActions.NoticeKind.DEMERGER -> "Demerger notice: ${op.detail}"
            CorporateActions.NoticeKind.MERGER -> "Merger notice: ${op.detail}"
            CorporateActions.NoticeKind.RIGHTS -> "Rights notice: ${op.detail}"
            CorporateActions.NoticeKind.CAPITAL_REDUCTION ->
                "Capital reduction notice: ${op.detail}"
            CorporateActions.NoticeKind.UNPARSEABLE ->
                "Announcement that could not be read as a ratio: ${op.detail}"
        }
        is Op.TransactionEdit -> "Edit entry ${op.eventId}" +
            (op.reason?.let { " — $it" } ?: "")
        is Op.TransactionDelete -> "Remove entry ${op.eventId}" +
            (op.reason?.let { " — $it" } ?: "")
    }

    /** Stable dedup fingerprint over the canonical op text. */
    fun fingerprint(ops: List<Op>): String {
        val canonical = ops.map { op ->
            when (op) {
                is Op.CorporateAction ->
                    "ca|${op.instrumentId}|${if (op.isBonus) "BONUS" else "SPLIT"}|" +
                        "${op.numerator}:${op.denominator}|${op.exDate}"
                is Op.Notice -> "notice|${op.kind}|${op.instrumentName.lowercase(Locale.ROOT)}|" +
                    op.detail.trim().lowercase(Locale.ROOT)
                is Op.TransactionEdit -> "edit|${op.eventId}|${op.newQuantity}|" +
                    "${op.newAmount}|${op.newDate}"
                is Op.TransactionDelete -> "delete|${op.eventId}"
            }
        }.sorted().joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
    }

    /**
     * Expected-state check before applying an edit/delete: the entry must
     * still look like the proposal assumed, or approval stops with the
     * mismatches named (Chavanni `_check_expected_match`).
     */
    fun expectedMismatches(
        op: Op,
        currentQuantity: BigDecimal?,
        currentDate: LocalDate?,
    ): List<String> {
        val (expectedQty, expectedDate) = when (op) {
            is Op.TransactionEdit -> op.expectedQuantity to op.expectedDate
            is Op.TransactionDelete -> op.expectedQuantity to op.expectedDate
            else -> return emptyList()
        }
        val out = mutableListOf<String>()
        if (expectedQty != null &&
            (currentQuantity == null || expectedQty.compareTo(currentQuantity) != 0)
        ) {
            out += "Quantity changed since this was proposed " +
                "(expected ${expectedQty.stripTrailingZeros().toPlainString()})."
        }
        if (expectedDate != null && expectedDate != currentDate) {
            out += "Date changed since this was proposed (expected $expectedDate)."
        }
        return out
    }

    /**
     * Already-recorded check: the same bonus/split within ±45 days of the
     * ex-date is the same action, not a second one (Chavanni
     * `all_ops_already_recorded`, `_SAME_ACTION_DAYS`).
     */
    fun alreadyRecorded(op: Op.CorporateAction, events: List<LedgerEvent>): Boolean =
        events.any { event ->
            val date = event.meta.businessDate ?: return@any false
            if (event.meta.instrumentId != op.instrumentId) return@any false
            if (kotlin.math.abs(ChronoUnit.DAYS.between(date, op.exDate)) > SAME_ACTION_DAYS) {
                return@any false
            }
            when (event) {
                is Bonus -> op.isBonus &&
                    event.ratioNumerator * op.denominator ==
                    op.numerator * event.ratioDenominator
                is Split -> !op.isBonus &&
                    event.ratioNumerator * op.denominator ==
                    op.numerator * event.ratioDenominator
                else -> false
            }
        }
}

// ------------------------------------------------------------------ alerts

/**
 * Chavanni `alert_rules.py` (5 typed rules, no expression parsing) +
 * `alerts.py` offline lifecycle (dismiss / snooze / reopen / resolve when
 * the condition clears). Webhook delivery is deliberately excluded —
 * nothing leaves the phone.
 */
object Alerts {

    enum class RuleId(val title: String, val description: String) {
        LTCG_112A_HEADROOM(
            "112A headroom left",
            "Alert when unused Section 112A headroom is above your threshold.",
        ),
        STATEMENT_STALE(
            "Statement older than limit",
            "Alert when a statement source has not been imported within its limit.",
        ),
        PRICE_FEED_STALE(
            "Price feed stale",
            "Alert when price data is older than its limit.",
        ),
        HOLDING_CONCENTRATION(
            "Holding concentration",
            "Alert when one holding exceeds your percentage limit.",
        ),
        CORPORATE_ACTION_REVIEW(
            "Corporate action waiting for review",
            "Alert when a corporate-action proposal or notice waits for review.",
        ),
    }

    enum class Severity { INFO, WARNING, CRITICAL }

    data class Config(
        val enabled: Set<RuleId> = RuleId.entries.toSet(),
        val severity: Severity = Severity.WARNING,
        val concentrationMaxPct: BigDecimal = BigDecimal(25),
        val concentrationPerPerson: Boolean = false,
        val statementMaxAgeDays: Int? = null,
        val priceMaxAgeDays: Int? = null,
        /** Settings freshness overrides; per-category, under the two caps above. */
        val thresholds: FreshnessThresholds = FreshnessThresholds.DEFAULTS,
        val headroomMinInr: BigDecimal = BigDecimal(50_000),
        val headroomWindowStartMmDd: String? = "03-01",
        val headroomWindowEndMmDd: String? = "03-31",
    )

    /** Typed config validation, mirroring Chavanni bounds exactly. */
    fun validateConfig(config: Config): List<String> {
        val errors = mutableListOf<String>()
        if (config.concentrationMaxPct < BigDecimal.ONE ||
            config.concentrationMaxPct > BigDecimal("99.9")
        ) {
            errors += "Max weight must be between 1% and 99.9%."
        }
        config.statementMaxAgeDays?.let {
            if (it !in 1..3650) {
                errors += "Max import age must be between 1 and 3650 days."
            }
        }
        config.priceMaxAgeDays?.let {
            if (it !in 1..365) errors += "Max data age must be between 1 and 365 days."
        }
        if (config.headroomMinInr < BigDecimal.ONE ||
            config.headroomMinInr > BigDecimal(10_000_000)
        ) {
            errors += "Min headroom must be between ₹1 and ₹1,00,00,000."
        }
        val start = config.headroomWindowStartMmDd
        val end = config.headroomWindowEndMmDd
        if (end != null && start == null) {
            errors += "Window end needs a window start too."
        }
        for ((label, value) in listOf("Window start" to start, "Window end" to end)) {
            if (value != null && mmDdToFyDate(value, LocalDate.of(2023, 4, 1)) == null) {
                errors += "$label must be a real MM-DD date."
            }
        }
        if (start != null && end != null) {
            val fyStart = LocalDate.of(2025, 4, 1)
            val s = mmDdToFyDate(start, fyStart)
            val e = mmDdToFyDate(end, fyStart)
            if (s != null && e != null && s.isAfter(e)) {
                errors += "Date window start must be on or before end within " +
                    "the Indian financial year (Apr–Mar)."
            }
        }
        return errors
    }

    /**
     * MM-DD inside the FY starting [fyStart] (Apr–Mar), or null if
     * invalid. Oracle `_mmdd_to_fy_date`: 02-29 is valid config and
     * clamps to 02-28 in a non-leap FY; other impossible days refuse.
     */
    fun mmDdToFyDate(mmDd: String, fyStart: LocalDate): LocalDate? {
        val match = Regex("""^(\d{2})-(\d{2})$""").matchEntire(mmDd.trim()) ?: return null
        val month = match.groupValues[1].toInt()
        var day = match.groupValues[2].toInt()
        if (month !in 1..12) return null
        val year = if (month >= 4) fyStart.year else fyStart.year + 1
        val maxDay = LocalDate.of(year, month, 1).lengthOfMonth()
        if (month == 2 && day == 29 && maxDay == 28) {
            day = 28
        } else if (day !in 1..maxDay) {
            return null
        }
        return LocalDate.of(year, month, day)
    }

    data class Alert(
        val dedupKey: String,
        val ruleId: RuleId,
        val severity: Severity,
        val title: String,
        val body: String,
        /** True when a figure behind the alert is unknown, not zero. */
        val figureUnknown: Boolean = false,
    )

    data class HoldingWeight(
        val instrumentId: UUID,
        val name: String,
        val marketValue: BigDecimal?,
        val personId: UUID? = null,
        val personName: String? = null,
        /** Oracle quality_note "balance may be incomplete". */
        val balanceIncomplete: Boolean = false,
    )

    data class StatementFact(
        val sourceKind: String,
        val latestImportDate: LocalDate?,
        val coverage: List<Pair<LocalDate, LocalDate>> = emptyList(),
    )

    data class Inputs(
        val today: LocalDate,
        val holdings: List<HoldingWeight> = emptyList(),
        val statements: List<StatementFact> = emptyList(),
        /** Feed name -> latest data date (null = never). */
        val feedDataDates: Map<String, LocalDate?> = emptyMap(),
        val pendingCorporateActionReviews: Int = 0,
        /** Unused 112A headroom when the tax engine has computed it. */
        val headroomInr: BigDecimal? = null,
    )

    fun evaluate(config: Config, inputs: Inputs): List<Alert> {
        if (validateConfig(config).isNotEmpty()) return emptyList()
        val out = mutableListOf<Alert>()
        if (RuleId.HOLDING_CONCENTRATION in config.enabled) {
            out += concentrationAlerts(config, inputs)
        }
        if (RuleId.STATEMENT_STALE in config.enabled) {
            for (fact in inputs.statements) {
                val limit = config.statementMaxAgeDays
                    ?: Staleness.statementLimitDays(
                        fact.sourceKind, config.thresholds,
                    ) ?: continue
                val label = Staleness.sourceLabel(fact.sourceKind)
                val latest = fact.latestImportDate
                val age = latest?.let { ChronoUnit.DAYS.between(it, inputs.today) }
                if (latest == null || (age != null && age > limit)) {
                    out += Alert(
                        dedupKey = "statement_stale:${fact.sourceKind}" +
                            (latest?.let { ":$it" } ?: ""),
                        ruleId = RuleId.STATEMENT_STALE,
                        severity = config.severity,
                        title = if (latest == null) {
                            "Statement import age unknown: $label"
                        } else {
                            "Statement older than $limit days: $label"
                        },
                        body = if (latest == null) {
                            "No $label import is recorded. Import a fresh " +
                                "statement so holdings can be reconciled."
                        } else {
                            "The latest $label import is $age days old " +
                                "(limit $limit days). Import a fresh statement."
                        },
                        figureUnknown = latest == null,
                    )
                }
                // One alert per gap; the dedup key carries both ends
                // so dismissing one gap never hides a different one.
                for (gap in Staleness.coverageGaps(fact.coverage)) {
                    out += Alert(
                        dedupKey = "statement_gap:${fact.sourceKind}:" +
                            "${gap.start}:${gap.end}",
                        ruleId = RuleId.STATEMENT_STALE,
                        severity = config.severity,
                        title = "Statement coverage gap: $label",
                        body = "No $label coverage from ${gap.start} to " +
                            "${gap.end} (${gap.days} days). Transactions in " +
                            "that window may be missing.",
                    )
                }
            }
        }
        if (RuleId.PRICE_FEED_STALE in config.enabled &&
            inputs.holdings.isNotEmpty()
        ) {
            for ((feed, dataDate) in inputs.feedDataDates) {
                val limit = config.priceMaxAgeDays
                    ?: Staleness.feedLimitDays(feed, config.thresholds)
                val age = dataDate?.let { ChronoUnit.DAYS.between(it, inputs.today) }
                if (dataDate == null || (age != null && age > limit)) {
                    out += Alert(
                        dedupKey = "price_feed_stale:$feed:${dataDate ?: "none"}",
                        ruleId = RuleId.PRICE_FEED_STALE,
                        severity = config.severity,
                        title = if (dataDate == null) {
                            "Price feed data date unknown: $feed"
                        } else {
                            "Price feed stale: $feed"
                        },
                        body = if (dataDate == null) {
                            "No price data date is recorded for $feed."
                        } else {
                            "Price data for $feed is from $dataDate " +
                                "($age days old; limit $limit days)."
                        },
                        figureUnknown = dataDate == null,
                    )
                }
            }
        }
        if (RuleId.CORPORATE_ACTION_REVIEW in config.enabled &&
            inputs.pendingCorporateActionReviews > 0
        ) {
            out += Alert(
                dedupKey = "corporate_action_review:pending:" +
                    inputs.pendingCorporateActionReviews,
                ruleId = RuleId.CORPORATE_ACTION_REVIEW,
                severity = config.severity,
                title = "Corporate action waiting for review",
                body = "${inputs.pendingCorporateActionReviews} corporate-" +
                    "action item(s) wait for your review before quantities change.",
            )
        }
        if (RuleId.LTCG_112A_HEADROOM in config.enabled) {
            val headroom = inputs.headroomInr
            val fyStart = if (inputs.today.monthValue >= 4) {
                LocalDate.of(inputs.today.year, 4, 1)
            } else {
                LocalDate.of(inputs.today.year - 1, 4, 1)
            }
            val windowStart = config.headroomWindowStartMmDd
                ?.let { mmDdToFyDate(it, fyStart) }
            val windowEnd = (config.headroomWindowEndMmDd ?: "03-31")
                .let { mmDdToFyDate(it, fyStart) }
            val inWindow = windowStart == null ||
                (!inputs.today.isBefore(windowStart) &&
                    (windowEnd == null || !inputs.today.isAfter(windowEnd)))
            if (headroom != null && inWindow && headroom > config.headroomMinInr) {
                out += Alert(
                    dedupKey = "ltcg_112a_headroom:${fyStart.year}:gt" +
                        config.headroomMinInr.stripTrailingZeros().toPlainString(),
                    ruleId = RuleId.LTCG_112A_HEADROOM,
                    severity = config.severity,
                    title = "112A headroom left",
                    body = "Unused Section 112A headroom is above " +
                        "your threshold. Review harvesting before 31 March.",
                )
            }
        }
        return out.distinctBy { it.dedupKey }
    }

    private fun concentrationAlerts(config: Config, inputs: Inputs): List<Alert> {
        val scopes: List<Pair<String, List<HoldingWeight>>> =
            if (config.concentrationPerPerson) {
                inputs.holdings.groupBy { it.personId?.toString() ?: "family" }
                    .map { (key, list) -> key to list }
            } else {
                listOf("family" to inputs.holdings)
            }
        val out = mutableListOf<Alert>()
        val limitKey = config.concentrationMaxPct.stripTrailingZeros().toPlainString()
        for ((scopeKey, holdings) in scopes) {
            if (holdings.isEmpty()) continue
            val scopeLabel = if (scopeKey == "family") {
                "your portfolio"
            } else {
                holdings.firstNotNullOfOrNull { it.personName } ?: "this person"
            }
            val incomplete = holdings.filter {
                it.marketValue == null || it.balanceIncomplete
            }
            if (incomplete.isNotEmpty()) {
                val names = incomplete.take(3).joinToString(", ") { it.name } +
                    if (incomplete.size > 3) {
                        " and ${incomplete.size - 3} more"
                    } else {
                        ""
                    }
                val unpriced = incomplete.count { it.marketValue == null }
                val balanceOnly = incomplete.count {
                    it.marketValue != null && it.balanceIncomplete
                }
                val why = when {
                    balanceOnly == 0 ->
                        "have no current price. Refresh prices or " +
                            "check Data health."
                    unpriced == 0 ->
                        "may have an incomplete balance, so their " +
                            "weights cannot be trusted. Check Data health."
                    else ->
                        "have no current price or may have an " +
                            "incomplete balance. Refresh prices or " +
                            "check Data health."
                }
                out += Alert(
                    // Fingerprint the incomplete set: dismissing this
                    // alert must not hide a newly incomplete holding.
                    dedupKey = "holding_concentration:$scopeKey:" +
                        "valuation_incomplete:" +
                        incomplete.map { it.instrumentId.toString() }
                            .sorted().joinToString(","),
                    ruleId = RuleId.HOLDING_CONCENTRATION,
                    severity = config.severity,
                    title = "Holding concentration unknown ($scopeLabel)",
                    body = "Portfolio weights cannot be calculated because " +
                        "${incomplete.size} holding(s) ($names) $why",
                    figureUnknown = true,
                )
                continue
            }
            val total = holdings.mapNotNull { it.marketValue }
                .fold(BigDecimal.ZERO, BigDecimal::add)
            if (total.signum() <= 0) {
                // Oracle: zero/negative total is unknown, not silence.
                out += Alert(
                    dedupKey = "holding_concentration:$scopeKey:valuation_incomplete",
                    ruleId = RuleId.HOLDING_CONCENTRATION,
                    severity = config.severity,
                    title = "Holding concentration unknown ($scopeLabel)",
                    body = "Portfolio weights for $scopeLabel cannot be " +
                        "calculated because total portfolio value is zero " +
                        "or negative.",
                    figureUnknown = true,
                )
                continue
            }
            for (holding in holdings) {
                val value = holding.marketValue ?: continue
                if (value.signum() <= 0) continue
                // Exact compare (oracle Decimal division): rounding
                // pct to 4dp first could flip a borderline holding.
                val pct = value.multiply(BigDecimal(100))
                    .divide(total, 10, RoundingMode.HALF_EVEN)
                if (value.multiply(BigDecimal(100)) >
                    config.concentrationMaxPct.multiply(total)
                ) {
                    out += Alert(
                        dedupKey = "holding_concentration:$scopeKey:" +
                            "inst:${holding.instrumentId}:gt$limitKey",
                        ruleId = RuleId.HOLDING_CONCENTRATION,
                        severity = config.severity,
                        title = "Holding above $limitKey% limit: ${holding.name}",
                        body = "${holding.name} is " +
                            "${pct.setScale(1, RoundingMode.HALF_EVEN).toPlainString()}% of " +
                            "$scopeLabel, above your $limitKey% threshold.",
                    )
                }
            }
        }
        return out
    }

    // Offline lifecycle: dismissed/snoozed keys persist on-device only;
    // an alert whose condition clears resolves itself (it simply stops
    // being produced), and reopening is removing the dismissal.
    fun visible(
        alerts: List<Alert>,
        dismissedKeys: Set<String>,
        snoozedUntil: Map<String, LocalDate>,
        today: LocalDate,
    ): List<Alert> = alerts.filter { alert ->
        alert.dedupKey !in dismissedKeys &&
            (snoozedUntil[alert.dedupKey]?.isAfter(today) != true)
    }
}

// ----------------------------------------------------------- reconciliation

/**
 * Chavanni `compute_reconcile` core, offline: statement closing
 * balances vs ledger units, per account, with demat/broker rows grouped by
 * person so the same shares cannot look right twice. Status is match /
 * mismatch / can't compare — different statement dates are never summed
 * silently. Several dates for one holding are each checked on their
 * own date (see [Reconcile.compute]); only an exact repeat of
 * account + instrument + date replaces the earlier balance.
 */
object Reconcile {

    enum class Status { MATCH, MISMATCH, CANT_COMPARE }

    data class AccountPart(
        val accountId: UUID,
        val accountLabel: String,
        val computedUnits: BigDecimal,
        val reportedUnits: BigDecimal?,
        val asOf: LocalDate?,
    )

    data class Row(
        val instrumentId: UUID,
        val instrumentName: String,
        val personId: UUID?,
        val asOf: LocalDate,
        val reportedUnits: BigDecimal,
        val computedUnits: BigDecimal,
        val status: Status,
        val scope: String,
        val breakdown: List<AccountPart>,
        val note: String,
        val corporateActionHint: String?,
    ) {
        val diffUnits: BigDecimal get() = computedUnits.subtract(reportedUnits)
    }

    data class StatementBalance(
        val accountId: UUID,
        val instrumentId: UUID,
        val asOf: LocalDate,
        val reportedUnits: BigDecimal,
        val sourceKind: String = "manual",
    )

    private val TOLERANCE = BigDecimal("0.001")

    /**
     * @param computedUnitsAt ledger units for (account, instrument) at a
     *   date — the caller projects the ledger, this stays pure.
     */
    fun compute(
        balances: List<StatementBalance>,
        accountsById: Map<UUID, Account>,
        instrumentNames: Map<UUID, String>,
        computedUnitsAt: (accountId: UUID, instrumentId: UUID, asOf: LocalDate) -> BigDecimal,
        corporateActions: List<LedgerEvent> = emptyList(),
    ): List<Row> {
        // Multi-date support: every statement date is its own check,
        // computed against the ledger on that date. Only an exact
        // repeat (same account, instrument and date) dedupes, last
        // one winning — older dates are never silently dropped.
        val deduped = balances
            .groupBy { Triple(it.accountId, it.instrumentId, it.asOf) }
            .values.map { it.last() }
        // Demat accounts group by (person, instrument); folios stand alone.
        val baseGroups = deduped.groupBy { balance ->
            val account = accountsById[balance.accountId]
            if (account?.type == AccountType.DEMAT) {
                "pan:${account.personId}:${balance.instrumentId}"
            } else {
                "account:${balance.accountId}:${balance.instrumentId}"
            }
        }
        // Split each base group into checkable rows: one row per date.
        // A demat (person) total is only summed on a date every
        // account in the group has a statement for; balances on
        // dates the other accounts do not share cannot be totalled
        // for the person, so they form one can't-compare row
        // instead of a partial total that looks complete.
        val checkGroups = mutableListOf<Pair<List<StatementBalance>, Boolean>>()
        for (base in baseGroups.values) {
            val accountIds = base.map { it.accountId }.distinct()
            if (accountIds.size == 1) {
                base.groupBy { it.asOf }.values.forEach { sameDate ->
                    checkGroups += sameDate to false
                }
            } else {
                val byDate = base.groupBy { it.asOf }
                val commonDates = byDate.filterValues { sameDate ->
                    sameDate.map { it.accountId }.distinct().size ==
                        accountIds.size
                }.keys
                byDate.forEach { (date, sameDate) ->
                    if (date in commonDates) {
                        checkGroups += sameDate to false
                    }
                }
                val leftover = base.filter { it.asOf !in commonDates }
                if (leftover.isNotEmpty()) {
                    checkGroups += leftover to true
                }
            }
        }
        return checkGroups.map { (group, cantCompare) ->
            val first = group.first()
            val account = accountsById[first.accountId]
            val isDematGroup = account?.type == AccountType.DEMAT
            val dates = group.map { it.asOf }.distinct()
            val asOf = group.maxOf { it.asOf }
            val breakdown = group.map { balance ->
                AccountPart(
                    accountId = balance.accountId,
                    accountLabel = accountsById[balance.accountId]?.label
                        ?: "Unknown account",
                    computedUnits = computedUnitsAt(
                        balance.accountId, balance.instrumentId, balance.asOf,
                    ),
                    reportedUnits = balance.reportedUnits,
                    asOf = balance.asOf,
                )
            }
            val reported = group.fold(BigDecimal.ZERO) { acc, b -> acc + b.reportedUnits }
            val computed = breakdown.fold(BigDecimal.ZERO) { acc, p -> acc + p.computedUnits }
            val diff = computed.subtract(reported)
            val (status, note) = when {
                cantCompare || dates.size > 1 -> Status.CANT_COMPARE to
                    "Statements for this holding are not all from " +
                    "the same date " +
                    "(${dates.sorted().joinToString(", ")}), so their " +
                    "balances are not added up across accounts or " +
                    "dates. Add a statement for every account on " +
                    "the same date to compare the total."
                diff.abs() <= TOLERANCE -> Status.MATCH to
                    "Ledger units match the statement closing balance."
                diff.signum() > 0 -> Status.MISMATCH to
                    "The ledger holds more units than the statement. A " +
                    "sale or transfer out may be missing, or the same " +
                    "shares may be counted in two accounts."
                else -> Status.MISMATCH to
                    "The statement holds more units than the ledger. A " +
                    "purchase, bonus or transfer in may be missing."
            }
            Row(
                instrumentId = first.instrumentId,
                instrumentName = instrumentNames[first.instrumentId] ?: "Unknown holding",
                personId = account?.personId,
                asOf = asOf,
                reportedUnits = reported,
                computedUnits = computed,
                status = status,
                scope = if (isDematGroup) "person" else "account",
                breakdown = breakdown,
                note = note,
                corporateActionHint = if (status == Status.MISMATCH) {
                    corporateActionHint(reported, computed, first.instrumentId, corporateActions)
                } else {
                    null
                },
            )
        }.sortedWith(
            compareBy<Row> { it.status == Status.MATCH }
                .thenBy { it.instrumentName.lowercase(Locale.ROOT) }
                // Same holding checked on several dates: latest first.
                .thenByDescending { it.asOf },
        )
    }

    /** A ratio that exactly explains the difference is named as a hint. */
    fun corporateActionHint(
        reported: BigDecimal,
        computed: BigDecimal,
        instrumentId: UUID,
        corporateActions: List<LedgerEvent>,
    ): String? {
        if (reported.signum() <= 0 || computed.signum() <= 0) return null
        for (event in corporateActions) {
            if (event.meta.instrumentId != instrumentId) continue
            val (label, factor) = when (event) {
                is Bonus -> "bonus ${event.ratioNumerator}:${event.ratioDenominator}" to
                    event.factor
                is Split -> "split ${event.ratioNumerator}:${event.ratioDenominator}" to
                    event.factor
                else -> continue
            }
            val scaled = reported.multiply(factor)
            if (scaled.subtract(computed).abs() <= TOLERANCE) {
                return "The difference is exactly the recorded $label — the " +
                    "statement may predate it, or it may be recorded twice."
            }
            val unscaled = computed.multiply(factor)
            if (unscaled.subtract(reported).abs() <= TOLERANCE) {
                return "The statement looks like it already includes a " +
                    "$label that the ledger has not recorded yet."
            }
        }
        // Common ratios even when nothing is recorded yet.
        for ((label, factor) in listOf(
            "1:1 bonus" to BigDecimal(2),
            "1:2 bonus" to BigDecimal("1.5"),
            "2:1 split" to BigDecimal(2),
            "3:2 split" to BigDecimal("1.5"),
            "5:1 split" to BigDecimal(5),
            "10:1 split" to BigDecimal(10),
        )) {
            if (computed.multiply(factor).subtract(reported).abs() <= TOLERANCE) {
                return "The statement quantity is exactly a $label away " +
                    "from the ledger. Check for an unrecorded corporate action."
            }
        }
        return null
    }

    data class DoubleCount(
        val instrumentId: UUID,
        val instrumentName: String,
        val units: BigDecimal,
        val accountLabels: List<String>,
        /** The two accounts involved, so callers can name the
         *  exact holding lines instead of every line with this
         *  instrument. */
        val accountIds: List<UUID> = emptyList(),
        val personId: UUID? = null,
    )

    /**
     * Possible double count, report-only: the same instrument and person
     * held in two accounts with identical quantity, where one side is a
     * single opening lot (a statement snapshot) and the other is explained
     * by purchases — the broker-trades-plus-depository-credit shape.
     * Conservative on purpose: identical SIP folios do not match because
     * neither side is a lone snapshot.
     */
    fun possibleDoubleCounts(
        holdings: List<Triple<UUID, UUID, BigDecimal>>, // account, instrument, qty
        accountsById: Map<UUID, Account>,
        instrumentNames: Map<UUID, String>,
        events: List<LedgerEvent>,
    ): List<DoubleCount> {
        val reversed = events.filterIsInstance<Reversal>().map { it.reversesEventId }.toSet()
        val effective = events.filter { it !is Reversal && it.id !in reversed }
        fun isLoneSnapshot(accountId: UUID, instrumentId: UUID): Boolean {
            val own = effective.filter {
                it.meta.accountId == accountId && it.meta.instrumentId == instrumentId
            }
            return own.size == 1 && own.single() is OpeningLot
        }
        fun hasPurchases(accountId: UUID, instrumentId: UUID): Boolean =
            effective.any {
                it.meta.accountId == accountId &&
                    it.meta.instrumentId == instrumentId &&
                        (it is Buy || it is DividendReinvest)
            }
        val out = mutableListOf<DoubleCount>()
        val byInstrumentPerson = holdings.groupBy { (accountId, instrumentId, _) ->
            instrumentId to accountsById[accountId]?.personId
        }
        for ((key, rows) in byInstrumentPerson) {
            val (instrumentId, personId) = key
            for (i in rows.indices) {
                for (j in i + 1 until rows.size) {
                    val (accountA, _, qtyA) = rows[i]
                    val (accountB, _, qtyB) = rows[j]
                    if (accountA == accountB) continue
                    if (qtyA.signum() <= 0 || qtyA.compareTo(qtyB) != 0) continue
                    val snapshotVsTrades =
                        (isLoneSnapshot(accountA, instrumentId) &&
                            hasPurchases(accountB, instrumentId)) ||
                            (isLoneSnapshot(accountB, instrumentId) &&
                                hasPurchases(accountA, instrumentId))
                    if (!snapshotVsTrades) continue
                    out += DoubleCount(
                        instrumentId = instrumentId,
                        instrumentName = instrumentNames[instrumentId] ?: "Unknown holding",
                        units = qtyA,
                        accountLabels = listOfNotNull(
                            accountsById[accountA]?.label,
                            accountsById[accountB]?.label,
                        ),
                        accountIds = listOf(accountA, accountB),
                        personId = personId,
                    )
                }
            }
        }
        return out.distinctBy { Triple(it.instrumentId, it.units, it.accountIds.toSet()) }
    }
}

// -------------------------------------------------------- instrument depth

/** NPS / FD / SGB / EPF-PPF validation and derivations (Chavanni depth). */
object InstrumentDepth {

    // ---- NPS (core/nps.py) ----
    val NPS_ASSET_CLASSES = listOf("E", "C", "G", "A")
    const val NPS_TAX_NOTE = "NPS tax isn't supported yet"

    data class NpsDetails(
        val schemeCode: String,
        val manager: String,
        val assetClass: String?,
        val tier: String,
    ) {
        val locked: Boolean get() = tier == "I"
        fun defaultName(): String {
            val asset = assetClass?.let { "Scheme $it" } ?: "Scheme"
            return "$manager NPS $asset - Tier $tier"
        }
    }

    fun normalizeNpsTier(raw: String?): String? =
        when (raw?.trim()?.uppercase(Locale.ROOT)?.replace('-', ' ')?.replace('_', ' ')
            ?.replace(Regex("[\\s\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"), " ")) {
            "I", "1", "TIER I", "TIER 1", "TIER1", "T1" -> "I"
            "II", "2", "TIER II", "TIER 2", "TIER2", "T2" -> "II"
            else -> null
        }

    fun normalizeNpsAssetClass(raw: String?): String? {
        var text = raw?.trim()?.uppercase(Locale.ROOT)?.ifBlank { null } ?: return null
        if (text.startsWith("SCHEME ")) text = text.removePrefix("SCHEME ").trim()
        return text.takeIf { it in NPS_ASSET_CLASSES }
    }

    private val SCHEME_CODE_RE = Regex("^[A-Z0-9][A-Z0-9._-]{1,31}$")
    private val PRAN_RE = Regex("^[A-Z0-9]{12}$")

    /** Returns details, or null with [error] set via the pair's second part. */
    fun validateNps(
        schemeCode: String?,
        manager: String?,
        assetClass: String?,
        tier: String?,
    ): Pair<NpsDetails?, String?> {
        val code = schemeCode?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (!SCHEME_CODE_RE.matches(code)) {
            return null to "NPS scheme code must be 2–32 letters, digits, " +
                "dots, dashes or underscores."
        }
        val mgr = manager?.trim()?.replace(Regex("[\\s\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"), " ").orEmpty()
        if (mgr.isEmpty()) return null to "The NPS pension fund manager is required."
        if (mgr.length > 120) return null to "The manager name is too long (max 120)."
        if (mgr.any { it.isISOControl() }) {
            return null to "The manager name can't contain control characters."
        }
        val normalizedTier = normalizeNpsTier(tier)
            ?: return null to "NPS tier must be I or II."
        val normalizedClass = if (assetClass.isNullOrBlank()) {
            null
        } else {
            normalizeNpsAssetClass(assetClass)
                ?: return null to "NPS asset class must be E, C, G or A, or blank."
        }
        return NpsDetails(code, mgr, normalizedClass, normalizedTier) to null
    }

    /** PRAN is masked like a PAN; the raw value is never kept. */
    fun maskPran(raw: String?): String? {
        val text = raw?.trim()?.uppercase(Locale.ROOT)?.replace(" ", "")?.ifBlank { null }
            ?: return null
        if (!PRAN_RE.matches(text) || text.none { it.isDigit() }) return null
        return "••••••••" + text.takeLast(4)
    }

    /**
     * Employee/employer/voluntary split must add up to the contribution
     * total when any part is given (NPS and EPF share this rule).
     */
    fun contributionSplitError(
        total: BigDecimal,
        employee: BigDecimal?,
        employer: BigDecimal?,
        voluntary: BigDecimal?,
    ): String? {
        if (employee == null && employer == null && voluntary == null) return null
        val parts = listOfNotNull(employee, employer, voluntary)
        if (parts.any { it.signum() < 0 }) return "Contribution parts cannot be negative."
        val sum = parts.fold(BigDecimal.ZERO, BigDecimal::add)
        return if (sum.compareTo(total) != 0) {
            "The employee, employer and voluntary amounts " +
                "(${sum.stripTrailingZeros().toPlainString()}) must add up " +
                "to the total (${total.stripTrailingZeros().toPlainString()})."
        } else {
            null
        }
    }

    // ---- Fixed deposits (core/ledger/fixed_deposits.py) ----
    const val FD_STALE_DAYS = 395L

    data class FdTerms(
        val referenceMasked: String?,
        val ratePct: BigDecimal?,
        val maturityDate: LocalDate?,
    )

    fun validateFdTerms(
        reference: String?,
        ratePctText: String?,
        maturityText: String?,
        openingDate: LocalDate?,
    ): Pair<FdTerms?, String?> {
        val ref = reference?.filter { !it.isWhitespace() }?.uppercase(Locale.ROOT).orEmpty()
        if (ref.isNotEmpty() &&
            !Regex("^(?=.{1,64}$)(?=.*[A-Z0-9])[A-Z0-9/.-]+$").matches(ref)
        ) {
            return null to "Enter an FD reference using up to 64 letters, " +
                "digits, dots, slashes or hyphens."
        }
        var rate: BigDecimal? = null
        val rateText = ratePctText?.trim().orEmpty()
        if (rateText.isNotEmpty()) {
            if (!Regex("^[0-9]{1,3}(?:\\.[0-9]{1,6})?$").matches(rateText)) {
                return null to "Enter the annual interest rate as a " +
                    "percentage from 0 to 100."
            }
            rate = rateText.toBigDecimalOrNull()
            if (rate == null || rate > BigDecimal(100)) {
                return null to "Enter the annual interest rate as a " +
                    "percentage from 0 to 100."
            }
        }
        var maturity: LocalDate? = null
        val maturityRaw = maturityText?.trim().orEmpty()
        if (maturityRaw.isNotEmpty()) {
            maturity = runCatching { LocalDate.parse(maturityRaw) }.getOrNull()
                ?.takeIf { it.year >= 1 && it.toString() == maturityRaw }
                ?: return null to "Enter the maturity date in YYYY-MM-DD format."
            if (openingDate != null && maturity.isBefore(openingDate)) {
                return null to "Maturity date ($maturity) cannot be earlier " +
                    "than the deposit date ($openingDate)."
            }
        }
        val masked = when {
            ref.isEmpty() -> null
            ref.length <= 4 -> "••••"
            else -> "••••" + ref.takeLast(minOf(4, ref.length - 3))
        }
        return FdTerms(masked, rate, maturity) to null
    }

    /**
     * Why an open FD balance looks estimated: past maturity, or no
     * interest/snapshot in [FD_STALE_DAYS] days. Null = looks current.
     */
    fun fdStaleReason(
        asOf: LocalDate,
        maturityDate: LocalDate?,
        lastInterestOrSnapshot: LocalDate?,
        firstContribution: LocalDate?,
        ratePct: BigDecimal? = null,
    ): String? {
        if (maturityDate != null && maturityDate.isBefore(asOf)) {
            return "Maturity date ($maturityDate) has passed, but this " +
                "deposit still shows an open balance. Record final " +
                "interest and withdrawal, or update the maturity date."
        }
        if (ratePct != null && ratePct.signum() == 0) return null
        if (lastInterestOrSnapshot != null) {
            if (ChronoUnit.DAYS.between(lastInterestOrSnapshot, asOf) >= FD_STALE_DAYS) {
                return "No interest has been recorded since " +
                    "$lastInterestOrSnapshot, so the balance may be " +
                    "understated. Record credited interest."
            }
            return null
        }
        if (firstContribution != null &&
            ChronoUnit.DAYS.between(firstContribution, asOf) >= FD_STALE_DAYS
        ) {
            return "No interest has been recorded for this fixed deposit " +
                "in over a year, so the balance may be understated. " +
                "Record credited interest."
        }
        return null
    }

    // ---- SGB (core/sgb.py): dirty exchange price -> clean price ----
    /**
     * Accrued half-yearly coupon in a dirty price, actual/365 from the
     * last coupon date. Null when the basis is unknown (never guessed).
     */
    fun sgbAccruedInterest(
        issueDate: LocalDate?,
        faceValuePerGram: BigDecimal?,
        couponPct: BigDecimal?,
        maturityDate: LocalDate?,
        onDate: LocalDate,
    ): BigDecimal? {
        if (issueDate == null || faceValuePerGram == null || couponPct == null) {
            return null
        }
        if (faceValuePerGram.signum() <= 0 || couponPct.signum() < 0) return null
        if (!onDate.isAfter(issueDate)) return BigDecimal.ZERO.setScale(2)
        if (maturityDate != null && onDate.isAfter(maturityDate)) {
            return BigDecimal.ZERO.setScale(2)
        }
        var halfYears = maxOf(
            0,
            ((onDate.year - issueDate.year) * 12 +
                (onDate.monthValue - issueDate.monthValue)) / 6,
        )
        var lastCoupon = issueDate.plusMonths(halfYears * 6L)
        while (lastCoupon.isAfter(onDate) && halfYears > 0) {
            halfYears--
            lastCoupon = issueDate.plusMonths(halfYears * 6L)
        }
        while (!issueDate.plusMonths((halfYears + 1) * 6L).isAfter(onDate)) {
            halfYears++
            lastCoupon = issueDate.plusMonths(halfYears * 6L)
        }
        val days = ChronoUnit.DAYS.between(lastCoupon, onDate)
        if (days <= 0) return BigDecimal.ZERO.setScale(2)
        return faceValuePerGram.multiply(couponPct)
            .divide(BigDecimal(100), 10, RoundingMode.HALF_UP)
            .multiply(BigDecimal(days))
            .divide(BigDecimal(365), 2, RoundingMode.HALF_UP)
    }

    /** Clean price + whether the basis was known. Unknown basis keeps the
     *  published price and says so, instead of inventing a coupon. */
    fun sgbCleanPrice(
        dirtyPrice: BigDecimal,
        issueDate: LocalDate?,
        faceValuePerGram: BigDecimal?,
        couponPct: BigDecimal?,
        maturityDate: LocalDate?,
        onDate: LocalDate,
    ): Pair<BigDecimal, Boolean> {
        val accrued = sgbAccruedInterest(
            issueDate, faceValuePerGram, couponPct, maturityDate, onDate,
        ) ?: return dirtyPrice to false
        return if (accrued.signum() > 0 && dirtyPrice > accrued) {
            dirtyPrice.subtract(accrued) to true
        } else {
            dirtyPrice to true
        }
    }

    // ---- EPF / PPF provident derivation ----
    data class ProvidentSummary(
        val contributions: BigDecimal,
        val interest: BigDecimal,
        val withdrawals: BigDecimal,
        /** contributions + interest − withdrawals. */
        val derivedBalance: BigDecimal,
        /** Null when a withdrawal/balance is unexplained by the rows. */
        val invested: BigDecimal?,
        val note: String?,
    )

    /**
     * Chavanni provident rule: when rows don't explain a withdrawal or a
     * stated balance, invested is unknown — not a cost the user can enter.
     */
    fun providentSummary(
        contributions: BigDecimal,
        interest: BigDecimal,
        withdrawals: BigDecimal,
        statedBalance: BigDecimal?,
    ): ProvidentSummary {
        val derived = contributions + interest - withdrawals
        val unexplained = derived.signum() < 0 ||
            (statedBalance != null &&
                statedBalance.subtract(derived).abs() > BigDecimal("1.00") &&
                contributions.signum() == 0)
        return ProvidentSummary(
            contributions = contributions,
            interest = interest,
            withdrawals = withdrawals,
            derivedBalance = derived,
            invested = if (unexplained) null else contributions - withdrawals,
            note = if (unexplained) {
                "These rows don't explain the stated balance, so invested " +
                    "is unknown until the missing interest or opening " +
                    "balance is recorded."
            } else {
                null
            },
        )
    }

    // ---- Repeat monthly / duplicate (user guide) ----
    /**
     * Monthly dates from [start], [count] of them, month-end clamped
     * (31 Jan -> 28 Feb -> 31 Mar), skipping dates already present.
     */
    fun monthlyDates(
        start: LocalDate,
        count: Int,
        existingDates: Set<LocalDate> = emptySet(),
    ): List<LocalDate> {
        if (count <= 0) return emptyList()
        val capped = minOf(count, 120)
        return (0 until capped).map { start.plusMonths(it.toLong()) }
            .filter { it !in existingDates }
    }

    /** Duplicate-entry draft date: one month later, same day clamped. */
    fun duplicateDate(original: LocalDate): LocalDate = original.plusMonths(1)
}

// ------------------------------------------------------------------ people

/** Joint holders, reassign and merge suggestions (people depth). */
object PeopleDepth {

    enum class JointDecision { ALLOWED, ALLOWED_WITH_WARNING, REFUSED }

    /**
     * Joint-account routing: a joint account can only be entered by its
     * holders; a file naming a non-holder is filed under the owner with a
     * warning, a manual entry by a non-holder is refused.
     */
    fun jointRouting(
        holderPersonIds: Set<UUID>,
        enteringPersonId: UUID,
        manual: Boolean,
    ): Pair<JointDecision, String?> {
        if (holderPersonIds.size < 2 || enteringPersonId in holderPersonIds) {
            return JointDecision.ALLOWED to null
        }
        return if (manual) {
            JointDecision.REFUSED to
                "This is a joint account. It can only be entered by one " +
                "of its holders."
        } else {
            JointDecision.ALLOWED_WITH_WARNING to
                "This statement names someone who is not a holder of " +
                "this joint account; its rows stay filed under the " +
                "account owner."
        }
    }

    /**
     * Reassign plan: moving an NPS account moves every active NPS account
     * with the same masked PRAN together (Chavanni reassign-pan).
     */
    fun reassignAccountIds(account: Account, allAccounts: List<Account>): List<UUID> {
        if (account.type != AccountType.NPS || account.identifierMasked.isNullOrBlank()) {
            return listOf(account.id)
        }
        val moved = allAccounts.filter {
            it.type == AccountType.NPS &&
                it.identifierMasked == account.identifierMasked
        }.map { it.id }
        return (moved + account.id).distinct()
    }

    data class PeopleSuggestion(
        val kind: String,
        val title: String,
        val detail: String,
        val personIds: List<UUID>,
    )

    private fun nameTokens(name: String): Set<String> =
        name.lowercase(Locale.ROOT).split(Regex("[^\\p{L}]+")).filter { it.length > 2 }.toSet()

    /**
     * Suggestions only, never an automatic merge: same masked PAN with a
     * similar name (possible duplicate person), same masked PAN with
     * different names (mask collision — masks are not identity), and the
     * same masked account identifier under two people (possible joint
     * account or a reassign candidate).
     */
    fun suggestions(people: List<Person>, accounts: List<Account>): List<PeopleSuggestion> {
        val out = mutableListOf<PeopleSuggestion>()
        val byMask = people.filter { !it.panMasked.isNullOrBlank() }
            .groupBy { it.panMasked!!.uppercase(Locale.ROOT) }
        for ((mask, group) in byMask) {
            if (group.size < 2) continue
            for (i in group.indices) {
                for (j in i + 1 until group.size) {
                    val a = group[i]
                    val b = group[j]
                    val similar = nameTokens(a.displayName)
                        .intersect(nameTokens(b.displayName)).isNotEmpty()
                    out += if (similar) {
                        PeopleSuggestion(
                            kind = "merge_person",
                            title = "${a.displayName} / ${b.displayName}",
                            detail = "Two people share the masked PAN $mask " +
                                "and a similar name. They may be the same " +
                                "person entered twice — check before " +
                                "merging; nothing is merged automatically.",
                            personIds = listOf(a.id, b.id),
                        )
                    } else {
                        PeopleSuggestion(
                            kind = "mask_collision",
                            title = "${a.displayName} / ${b.displayName}",
                            detail = "Two different names share the masked " +
                                "PAN $mask. A mask can collide across " +
                                "different PANs, so they are kept separate.",
                            personIds = listOf(a.id, b.id),
                        )
                    }
                }
            }
        }
        val byIdentifier = accounts
            .filter { !it.identifierMasked.isNullOrBlank() }
            .groupBy { it.identifierMasked!!.uppercase(Locale.ROOT) }
        for ((identifier, group) in byIdentifier) {
            val owners = group.map { it.personId }.distinct()
            if (owners.size < 2) continue
            val names = owners.mapNotNull { id ->
                people.firstOrNull { it.id == id }?.displayName
            }
            out += PeopleSuggestion(
                kind = "possible_joint",
                title = group.first().label,
                detail = "Accounts with identifier $identifier sit under " +
                    "${names.joinToString(" and ")}. This may be a joint " +
                    "account, or one account filed under the wrong " +
                    "person — reassign it from Settings if so.",
                personIds = owners,
            )
        }
        return out
    }

    /** Similar-name check for ISIN-link suggestions (data_health). */
    fun similarNames(a: String?, b: String?): Boolean {
        val stop = setOf(
            "fund", "growth", "direct", "regular", "plan", "option",
            "limited", "ltd", "india", "the", "and",
        )
        val tokensA = nameTokens(a.orEmpty()) - stop
        val tokensB = nameTokens(b.orEmpty()) - stop
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        val shared = tokensA.intersect(tokensB).size
        return shared >= 1 && shared * 2 >= minOf(tokensA.size, tokensB.size)
    }
}
