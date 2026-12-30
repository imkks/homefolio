package com.homefolio.feeds

import java.util.Locale

import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.LocalDate

/**
 * Proactive risk / freshness notes.
 *
 * Port of Chavanni `core/analytics/risk_notes.py` rules (static read,
 * Dec 2026) as a pure function: look-through-derived notes (coverage,
 * regular-plan drag, high overlap ≥40%, single-stock concentration >10%)
 * are computed from [LookThroughReport]; notes whose inputs live in other
 * engines (reconcile mismatches, double counts, 112A headroom, approaching
 * LTCG lots, stale statement imports) arrive as explicit input rows so the
 * app can wire them as those engines land — nothing is invented here.
 *
 * Note keys are stable fingerprints of the problem's identity (ids,
 * counts, coarse bands), never raw PANs, account numbers or exact values
 * that move with prices, so dismiss/snooze survives NAV moves and a new or
 * larger problem reappears under a new key.
 */

enum class RiskSeverity { WARNING, INFO, ERROR }

data class RiskNote(
    val noteKey: String,
    val severity: RiskSeverity,
    val title: String,
    val body: String,
    /** App route the note opens, e.g. "/overlap". */
    val linkPath: String,
    val linkLabel: String,
)

data class ReconcileMismatchInput(
    val accountId: String,
    val instrumentId: String,
    val instrumentName: String,
    val asOf: LocalDate,
    val reportedUnits: BigDecimal,
    val computedUnits: BigDecimal,
    val diffUnits: BigDecimal,
)

data class DoubleCountInput(
    /** Opaque person id (never a raw PAN). */
    val personId: String,
    val instrumentId: String,
    val instrumentName: String,
    val units: BigDecimal,
    val depositoryNoun: String,
    val depositoryEventIds: List<String>,
)

data class StaleImportInput(
    val sourceKind: String,
    val sourceLabel: String,
    val lastImportDate: LocalDate,
    val thresholdDays: Int,
)

data class ApproachingLtcgInput(
    val name: String,
    val days: Int,
    val ltcgDate: LocalDate,
    val ruleNote: String? = null,
)

data class HeadroomInput(
    /** Opaque person id (never a raw PAN). */
    val personId: String,
    val personLabel: String,
    val maskedPan: String,
    val financialYear: String,
    val sectionLabel: String,
    /** Null = room unknown (a sale is missing cost/date/price). */
    val headroom: BigDecimal?,
    val excludedSalesCount: Int = 0,
    /** Fingerprint parts for the left-out sales, when headroom is unknown. */
    val incompleteParts: List<String> = emptyList(),
    val estimateNote: String? = null,
)

enum class DismissAction { DISMISS, SNOOZE }

data class DismissedNote(val action: DismissAction, val snoozedUntil: LocalDate? = null)

private fun fingerprint(parts: List<String>): String {
    val payload = parts.sorted().joinToString("\n")
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it) }.take(16)
}

private fun band(value: BigDecimal, width: BigDecimal): Long =
    value.divide(width, 0, RoundingMode.FLOOR).toLong()

/** "₹1.23 Cr" / "₹4.56 L" / "₹12,345" (Indian grouping for the fallback). */
fun formatInrCompact(value: BigDecimal): String = when {
    value >= BigDecimal("10000000") ->
        "₹${value.divide(BigDecimal("10000000"), 2, RoundingMode.HALF_UP)} Cr"
    value >= BigDecimal("100000") ->
        "₹${value.divide(BigDecimal("100000"), 2, RoundingMode.HALF_UP)} L"
    else -> "₹${indianGroup(value.setScale(0, RoundingMode.HALF_UP).toPlainString())}"
}

private fun indianGroup(digits: String): String {
    val neg = digits.startsWith("-")
    val d = digits.removePrefix("-")
    if (d.length <= 3) return digits
    val head = d.dropLast(3)
    val tail = d.takeLast(3)
    val groupedHead = head.reversed().chunked(2).joinToString(",").reversed()
    return (if (neg) "-" else "") + groupedHead + "," + tail
}

private fun units4(v: BigDecimal): String = v.setScale(4, RoundingMode.HALF_UP).toPlainString()
private fun units3(v: BigDecimal): String = v.setScale(3, RoundingMode.HALF_UP).toPlainString()

fun computeRiskNotes(
    report: LookThroughReport,
    today: LocalDate,
    scopeKey: String = "family",
    reconcileMismatches: List<ReconcileMismatchInput> = emptyList(),
    doubleCounts: List<DoubleCountInput> = emptyList(),
    headroom: List<HeadroomInput> = emptyList(),
    approachingLtcg: List<ApproachingLtcgInput> = emptyList(),
    staleImports: List<StaleImportInput> = emptyList(),
    dismissed: Map<String, DismissedNote> = emptyMap(),
): List<RiskNote> {
    val notes = ArrayList<RiskNote>()

    // 1. Reconcile mismatches.
    if (reconcileMismatches.isNotEmpty()) {
        val parts = reconcileMismatches.map {
            "${it.accountId}:${it.instrumentId}:${it.asOf}:" +
                "${units4(it.reportedUnits)}:${units4(it.computedUnits)}:${units4(it.diffUnits)}"
        }
        val first = reconcileMismatches.first()
        val diff = (if (first.diffUnits.signum() >= 0) "+" else "") + units3(first.diffUnits)
        notes += RiskNote(
            noteKey = "reconcile:mismatches:${reconcileMismatches.size}:${fingerprint(parts)}",
            severity = RiskSeverity.WARNING,
            title = "${reconcileMismatches.size} statement balance " +
                if (reconcileMismatches.size > 1) "mismatches" else "mismatch",
            body = "${first.instrumentName} differs by $diff units vs statement.",
            linkPath = "/reconcile",
            linkLabel = "Review Reconcile",
        )
    }

    // 1b. Shares counted twice (broker trades + depository row).
    if (doubleCounts.isNotEmpty()) {
        val parts = doubleCounts
            .sortedWith(compareBy<DoubleCountInput> { it.personId }.thenBy { it.instrumentId })
            .map {
                "${it.personId}:${it.instrumentId}:${units4(it.units)}:" +
                    "${it.depositoryNoun}:${it.depositoryEventIds.joinToString(",")}"
            }
        val first = doubleCounts.first()
        notes += RiskNote(
            noteKey = "reconcile:double_counts:${doubleCounts.size}:${fingerprint(parts)}",
            severity = RiskSeverity.WARNING,
            title = "${doubleCounts.size} holding" +
                (if (doubleCounts.size > 1) "s" else "") + " may be counted twice",
            body = "${first.instrumentName}: ${units3(first.units)} units appear as " +
                "broker trades and as a ${first.depositoryNoun}. " +
                "Undo the depository import and import again.",
            linkPath = "/reconcile",
            linkLabel = "Review Reconcile",
        )
    }

    // 1c. Look-through coverage: say exactly what is covered and left out.
    val uncoveredRows = report.uncoveredHoldings
    if (uncoveredRows.isNotEmpty()) {
        val counts = uncoveredRows.groupBy { it.reason }
            .map { (reason, rows) -> reason.label to rows.size }
            .sortedBy { it.first }
        val reasonParts = counts.map { (label, count) -> "$label: $count" }
        val covPct = report.coveragePct
        val displayPct = covPct?.let { minOf(it, BigDecimal("99.9")) }
        val total = report.totalValue
        val body = if (total != null && displayPct != null) {
            var text = "${formatInrCompact(report.uncoveredValue)} outside shares in " +
                "${uncoveredRows.size} uncovered holding" +
                (if (uncoveredRows.size != 1) "s" else "") +
                " (${reasonParts.joinToString(", ")}). " +
                "${formatInrCompact(report.coveredValue)} of " +
                "${formatInrCompact(total)} covered ($displayPct%)."
            if (uncoveredRows.any { it.value == null }) text += " Some unpriced."
            text
        } else {
            "No priced shares, ETFs or funds. ${uncoveredRows.size} held holding" +
                (if (uncoveredRows.size != 1) "s" else "") +
                " have no price (${reasonParts.joinToString(", ")})."
        }
        val covParts = uncoveredRows
            .sortedWith(compareBy<UncoveredHolding> { it.holdingId }.thenBy { it.reason.name })
            .map { "${it.holdingId}:${it.reason.name}" }
        val covBand = covPct?.let { band(it, BigDecimal(5)) } ?: -1L
        notes += RiskNote(
            noteKey = "coverage:$scopeKey:${covParts.size}:$covBand:${fingerprint(covParts)}",
            severity = RiskSeverity.WARNING,
            title = if (displayPct != null) {
                "Look-through covers $displayPct%"
            } else {
                "Look-through coverage incomplete"
            },
            body = body,
            linkPath = "/overlap",
            linkLabel = "Inspect look-through",
        )
    }

    // 2. Regular-plan drag. Key uses units, not value, so a NAV move keeps
    // a dismissed alert hidden; buying more reappears.
    if (report.regularPlanValue.signum() > 0) {
        val regularRows = report.planAudit
            .filter { it.planType == PlanType.REGULAR }
            .sortedBy { it.holdingId }
        val parts = regularRows.map {
            "${it.holdingId}:${units4(it.units ?: BigDecimal.ZERO)}"
        }
        notes += RiskNote(
            noteKey = "plan:regular_drag:${parts.size}:${fingerprint(parts)}",
            severity = RiskSeverity.WARNING,
            title = "Regular plans",
            body = "${formatInrCompact(report.regularPlanValue)} in Regular plans; " +
                "about ${formatInrCompact(report.estimatedAnnualCommissionDrag)}/yr extra cost.",
            linkPath = "/overlap",
            linkLabel = "See plan audit",
        )
    }

    // 3. Per-person LTCG headroom / unknown room.
    for (h in headroom) {
        val room = h.headroom
        if (room == null) {
            val n = h.excludedSalesCount
            notes += RiskNote(
                noteKey = "tax:headroom_unknown:${h.personId}:${h.financialYear}:$n:" +
                    fingerprint(h.incompleteParts),
                severity = RiskSeverity.WARNING,
                title = "LTCG room unknown (${h.personLabel})",
                body = "$n sale${if (n == 1) "" else "s"} in FY ${h.financialYear} for " +
                    "PAN ${h.maskedPan} need${if (n == 1) "s" else ""} a cost, " +
                    "purchase date or sale price. ${h.sectionLabel} room stays unknown.",
                linkPath = "/tax?pan_id=${h.personId}",
                linkLabel = "Review sales",
            )
        } else if (room > BigDecimal(5000)) {
            notes += RiskNote(
                noteKey = "tax:headroom:${h.personId}:${h.financialYear}:" +
                    room.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                severity = RiskSeverity.INFO,
                title = "LTCG headroom (${h.personLabel})",
                body = "About ${formatInrCompact(room)} more equity LTCG in " +
                    "${h.sectionLabel} can be realized in FY ${h.financialYear} for " +
                    "PAN ${h.maskedPan} without adding tax." +
                    (h.estimateNote?.let { " $it" } ?: ""),
                linkPath = "/tax?pan_id=${h.personId}",
                linkLabel = "Tax harvesting",
            )
        }
    }

    // 4. Approaching LTCG boundary (within the caller's window).
    if (approachingLtcg.isNotEmpty()) {
        val first = approachingLtcg.first()
        val parts = approachingLtcg.map { "${it.name}:${it.ltcgDate}" }
        val dateText = first.ltcgDate.format(
            java.time.format.DateTimeFormatter.ofPattern("dd MMM uuuu", Locale.ROOT),
        )
        notes += RiskNote(
            noteKey = "tax:approaching_ltcg:${fingerprint(parts)}",
            severity = RiskSeverity.INFO,
            title = "Lot crossing 1-year LTCG mark",
            body = "${first.name} turns long-term in ${first.days} days ($dateText)." +
                (first.ruleNote?.let { " $it" } ?: ""),
            linkPath = "/holdings",
            linkLabel = "Check lots",
        )
    }

    // 5. High pairwise MF overlap (≥40%). Key bands overlap in 10pt steps.
    val seenPairs = HashSet<Set<String>>()
    val highOverlap = report.overlapMatrix.filter { cell ->
        cell.schemeAId != cell.schemeBId &&
            cell.overlapPct >= BigDecimal(40) &&
            seenPairs.add(setOf(cell.schemeAId, cell.schemeBId))
    }
    if (highOverlap.isNotEmpty()) {
        val top = highOverlap.maxByOrNull { it.overlapPct }!!
        val parts = highOverlap
            .sortedWith(compareBy<OverlapCell> { it.schemeAId }.thenBy { it.schemeBId })
            .map { "${it.schemeAId}:${it.schemeBId}:${band(it.overlapPct, BigDecimal(10))}" }
        notes += RiskNote(
            noteKey = "overlap:high:${parts.size}:${fingerprint(parts)}",
            severity = RiskSeverity.WARNING,
            title = "High fund overlap (${top.overlapPct}%)",
            body = "${top.schemeAName} and ${top.schemeBName} share " +
                "${top.commonStocks} stocks.",
            linkPath = "/overlap",
            linkLabel = "Open Overlap Matrix",
        )
    }

    // 6. Single-stock concentration (>10% of company exposure).
    val over10 = report.underlyingStocks.filter { it.totalPct > BigDecimal(10) }
    if (over10.isNotEmpty()) {
        val top = over10.first()
        val parts = over10
            .sortedWith(compareBy<UnderlyingExposure> { it.isin ?: it.name }.thenBy { it.name })
            .map {
                "${it.isin ?: fingerprint(listOf(it.name))}:${band(it.totalPct, BigDecimal(5))}"
            }
        val baseNote = report.totalValue?.let {
            " Base: ${formatInrCompact(report.coveredValue)} of ${formatInrCompact(it)}."
        } ?: ""
        notes += RiskNote(
            noteKey = "concentration:${parts.size}:${fingerprint(parts)}",
            severity = RiskSeverity.WARNING,
            title = "Single-stock weight ${top.totalPct}%",
            body = "${top.name} is ${top.totalPct}% of look-through company " +
                "exposure.$baseNote",
            linkPath = "/overlap",
            linkLabel = "Inspect look-through",
        )
    }

    // 7. Stale statement imports. Key excludes passing days so snooze works.
    for (s in staleImports.sortedBy { it.sourceKind }) {
        val age = java.time.temporal.ChronoUnit.DAYS.between(s.lastImportDate, today)
        if (age > s.thresholdDays) {
            notes += RiskNote(
                noteKey = "stale:" + fingerprint(
                    listOf("${s.sourceKind}:${s.lastImportDate}:${s.thresholdDays}"),
                ),
                severity = RiskSeverity.WARNING,
                title = "Stale import: ${s.sourceLabel}",
                body = "Last import $age days ago · limit ${s.thresholdDays} days.",
                linkPath = "/inbox",
                linkLabel = "Update import",
            )
        }
    }

    return notes.filter { note ->
        val d = dismissed[note.noteKey] ?: return@filter true
        when (d.action) {
            DismissAction.DISMISS -> false
            DismissAction.SNOOZE -> {
                val until = d.snoozedUntil
                until == null || until < today
            }
        }
    }
}
