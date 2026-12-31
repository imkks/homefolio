package com.homefolio.feeds

import java.util.Locale

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/**
 * Look-through / overlap / sector / market-cap / fee-audit engine.
 *
 * Port of Chavanni `core/analytics/lookthrough.py` (static read, Dec 2026),
 * reduced to a pure function over explicit inputs so core:feeds needs no
 * ledger/tax dependency: the app maps its holdings in, and monthly fund
 * disclosures arrive as [MfDisclosureRow] lists keyed by holding id.
 *
 * Coverage honesty (the point of the Chavanni design, kept intact):
 * - the base is shares, ETFs and mutual funds at market value; SGB, EPF,
 *   PPF, bonds and other assets are outside it;
 * - coverage is only what a disclosure actually lists: a fund worth V with
 *   classifiable rows adding to w% covers V×w%; the rest is uncovered
 *   [UncoveredReason.PARTIAL_DISCLOSURE] unless within 0.5pt of rounding;
 * - companies combine by ISIN across direct holdings and funds; a
 *   disclosure row without a readable ISIN stays on its own row and is
 *   never merged by name;
 * - an unpriced holding is uncovered with value null (unknown ≠ ₹0) and
 *   coverage can then never read 100.0%;
 * - a stale (> [DEFAULT_DISCLOSURE_STALE_DAYS] days past month-end),
 *   invalid-month or >100.5%-weights disclosure is not trusted at all.
 *
 * Deviations from Chavanni, deliberate: fund asset class comes from the
 * AMFI category heading (or an explicit caller override) rather than the
 * tax classifier, so a fund with no known category is UNKNOWN, not guessed
 * from its name; plan type is UNKNOWN when neither the AMFI plan field nor
 * the scheme name says Direct/Regular (Chavanni defaults to Direct).
 */

enum class LookThroughKind { EQUITY, ETF, MUTUAL_FUND, OTHER }

enum class FundAssetClass { EQUITY, HYBRID, DEBT, GOLD, FUND_OF_FUNDS, OVERSEAS, OTHER, UNKNOWN }

enum class UncoveredReason(val label: String) {
    PRICE_MISSING("No price"),
    NO_DISCLOSURE("No portfolio disclosure"),
    DISCLOSURE_STALE("Disclosure too old"),
    DISCLOSURE_INVALID("Disclosure not trusted"),
    PARTIAL_DISCLOSURE("Partial disclosure"),
    NOT_EQUITY("Not equity"),
    UNKNOWN_CLASS("Asset class unknown"),
}

enum class PlanType { DIRECT, REGULAR, UNKNOWN }

/** One holding as the engine sees it. [marketValue] null = unpriced. */
data class LookThroughHolding(
    val id: String,
    val name: String,
    val isin: String? = null,
    val symbol: String? = null,
    val kind: LookThroughKind,
    val marketValue: BigDecimal? = null,
    val sector: String? = null,
    val marketCap: String? = null,
    /** AMFI category heading, e.g. "Open Ended Schemes(Equity Scheme - Large Cap Fund)". */
    val amfiCategory: String? = null,
    /** Explicit fund asset class; wins over the category heading when set. */
    val fundAssetClass: FundAssetClass? = null,
    /** AMFI plan field ("Direct Plan"/"Regular Plan") when captured. */
    val plan: String? = null,
    /** Total expense ratio in percent points, when known. No feed fills this today. */
    val terPct: BigDecimal? = null,
    val units: BigDecimal? = null,
    /** Asset-allocation bucket label; defaults from [kind]. */
    val allocationLabel: String? = null,
)

data class UnderlyingExposure(
    val isin: String?,
    val name: String,
    val sector: String,
    val marketCap: String,
    val directValue: BigDecimal,
    val fundValue: BigDecimal,
    val totalValue: BigDecimal,
    /** Percent of look-through company exposure (non-share rows excluded). */
    val directPct: BigDecimal,
    val fundPct: BigDecimal,
    val totalPct: BigDecimal,
    val viaNames: List<String>,
    val noIsin: Boolean = false,
    val note: String? = null,
)

data class UncoveredHolding(
    val holdingId: String,
    val name: String,
    val isin: String?,
    val kind: LookThroughKind,
    val assetClass: String,
    /** Null = value unknown (unpriced), never zero. */
    val value: BigDecimal?,
    val reason: UncoveredReason,
    val reasonDetail: String? = null,
    val disclosureMonth: String? = null,
)

enum class FundCoverageStatus { COVERED, PARTIAL, UNCOVERED }

data class FundLookThrough(
    val holdingId: String,
    val name: String,
    val isin: String?,
    val kind: LookThroughKind,
    val assetClass: FundAssetClass,
    val marketValue: BigDecimal?,
    val status: FundCoverageStatus,
    val reason: UncoveredReason? = null,
    val reasonDetail: String? = null,
    val disclosureMonth: String? = null,
    val disclosureSource: String? = null,
    val listedWeightPct: BigDecimal? = null,
    val coveredValue: BigDecimal? = null,
    val uncoveredValue: BigDecimal? = null,
    val shareWeightPct: BigDecimal? = null,
    val notInSharesWeightPct: BigDecimal? = null,
    val notInSharesValue: BigDecimal? = null,
    val trustUnitsWeightPct: BigDecimal? = null,
    val trustUnitsValue: BigDecimal? = null,
    val stocksCount: Int = 0,
)

data class OverlapCell(
    val schemeAId: String,
    val schemeAName: String,
    val schemeBId: String,
    val schemeBName: String,
    /** SEBI overlap: Σ min(wA, wB) over common company shares, percent points. */
    val overlapPct: BigDecimal,
    val commonStocks: Int,
)

data class BreakdownSlice(val label: String, val value: BigDecimal, val pct: BigDecimal)

data class PlanAuditRow(
    val holdingId: String,
    val schemeName: String,
    val isin: String?,
    val planType: PlanType,
    val marketValue: BigDecimal,
    val terPct: BigDecimal?,
    /** Estimated extra yearly cost vs Direct; null unless Regular. */
    val estimatedAnnualDrag: BigDecimal?,
    val units: BigDecimal? = null,
)

data class LookThroughReport(
    /** Priced base total; null when nothing in the base is priced. */
    val totalValue: BigDecimal?,
    val coveredValue: BigDecimal,
    val uncoveredValue: BigDecimal,
    val coveragePct: BigDecimal?,
    val notInSharesValue: BigDecimal,
    val baseDescription: String,
    val coverageDescription: String,
    val effectiveStocks: BigDecimal?,
    val top10ConcentrationPct: BigDecimal?,
    val underlyingStocks: List<UnderlyingExposure>,
    val funds: List<FundLookThrough>,
    val uncoveredHoldings: List<UncoveredHolding>,
    val overlapMatrix: List<OverlapCell>,
    val assetAllocation: List<BreakdownSlice>,
    val sectorAllocation: List<BreakdownSlice>,
    val marketCapAllocation: List<BreakdownSlice>,
    val planAudit: List<PlanAuditRow>,
    val regularPlanValue: BigDecimal,
    val unknownPlanValue: BigDecimal,
    val estimatedAnnualCommissionDrag: BigDecimal,
) {
    companion object {
        const val BASE_DESCRIPTION =
            "Base: shares, ETFs and mutual funds at market value. " +
                "Excludes SGB, EPF, PPF, bonds and other assets."
        const val COVERAGE_DESCRIPTION =
            "Covered: direct shares plus disclosed fund and ETF holdings. " +
                "Uncovered: partial or missing disclosure, old or untrusted " +
                "weights, gold or debt, or no price."
    }
}

const val DEFAULT_DISCLOSURE_STALE_DAYS: Int = 40

private val HUNDRED = BigDecimal(100)

// Disclosure weights are rounded (usually 2–4 decimals); allow half a
// percentage point of drift before calling a disclosure untrustworthy.
private val WEIGHT_ROUNDING_TOLERANCE = BigDecimal("0.5")

private fun money(v: BigDecimal): BigDecimal = v.setScale(2, RoundingMode.HALF_UP)
private fun pct1(v: BigDecimal): BigDecimal = v.setScale(1, RoundingMode.HALF_UP)
private fun div(a: BigDecimal, b: BigDecimal): BigDecimal =
    a.divide(b, 12, RoundingMode.HALF_UP)
private fun cleanMeta(v: String?): String? =
    v?.trim()?.takeIf { it.isNotEmpty() && it != "Unclassified" }

/** SEBI Feb-2026 overlap: Σ min(wA_i, wB_i), company shares only, capped at 100. */
fun fundOverlap(a: List<MfDisclosureRow>, b: List<MfDisclosureRow>): Pair<BigDecimal, Int> {
    fun weights(rows: List<MfDisclosureRow>): Map<String, BigDecimal> {
        val out = HashMap<String, BigDecimal>()
        for (r in rows) {
            val isin = validIsin(r.holdingIsin) ?: continue
            if (r.kind() != DisclosureRowKind.SHARE) continue
            if (r.weightPct.signum() <= 0) continue
            out[isin] = (out[isin] ?: BigDecimal.ZERO) + r.weightPct
        }
        return out
    }
    val wa = weights(a)
    val wb = weights(b)
    val common = wa.keys intersect wb.keys
    val total = common.fold(BigDecimal.ZERO) { acc, k -> acc + minOf(wa.getValue(k), wb.getValue(k)) }
    return pct1(minOf(HUNDRED, total).coerceAtLeast(BigDecimal.ZERO)) to common.size
}

/** Herfindahl inverse: 1 / Σ w_i² over normalised weights. Null when empty. */
fun effectiveStocks(weightsFraction: List<BigDecimal>): BigDecimal? {
    val clean = weightsFraction.filter { it.signum() > 0 }
    if (clean.isEmpty()) return null
    val sum = clean.fold(BigDecimal.ZERO, BigDecimal::add)
    if (sum.signum() <= 0) return null
    val denom = clean.fold(BigDecimal.ZERO) { acc, w ->
        val n = div(w, sum)
        acc + n.multiply(n)
    }
    if (denom.signum() <= 0) return null
    return div(BigDecimal.ONE, denom).setScale(1, RoundingMode.HALF_UP)
}

/**
 * Rows of the newest valid disclosure month not after [asOf]. When several
 * sources publish the same month, one is picked deterministically so feeds
 * never double-count.
 */
fun latestMonthRows(rows: List<MfDisclosureRow>, asOf: LocalDate? = null): List<MfDisclosureRow> {
    if (rows.isEmpty()) return emptyList()
    val limit = asOf?.let { String.format(Locale.ROOT, "%04d-%02d", it.year, it.monthValue) }
    val valid = rows.mapNotNull { row ->
        val key = normalizeDisclosureMonth(row.month) ?: return@mapNotNull null
        if (limit != null && key > limit) return@mapNotNull null
        key to row
    }
    if (valid.isEmpty()) return emptyList()
    val latest = valid.maxOf { it.first }
    val inMonth = valid.filter { it.first == latest }.map { it.second }
    val sources = inMonth.map { it.source }.distinct().sorted()
    if (sources.size <= 1) return inMonth
    return inMonth.filter { it.source == sources.first() }
}

private val DEBT_WORDS = listOf(
    "debt", "gilt", "liquid", "overnight", "money market", "bond",
    "credit risk", "banking and psu", "duration", "fixed maturity",
    "target maturity", "income/debt",
)
private val HYBRID_WORDS = listOf(
    "hybrid", "balanced", "arbitrage", "multi asset", "asset allocation",
    "life cycle", "solution oriented", "retirement", "children",
)

/** Fund asset class from its AMFI category heading; UNKNOWN when unsettled. */
fun fundAssetClassFromCategory(category: String?): FundAssetClass {
    val heading = category?.lowercase(Locale.ROOT)?.trim().orEmpty()
    if (heading.isEmpty()) return FundAssetClass.UNKNOWN
    if ("gold" in heading || "silver" in heading) return FundAssetClass.GOLD
    if (DEBT_WORDS.any { it in heading }) return FundAssetClass.DEBT
    if (HYBRID_WORDS.any { it in heading }) return FundAssetClass.HYBRID
    if ("fund of funds" in heading || "fof" in heading) return FundAssetClass.FUND_OF_FUNDS
    if ("overseas" in heading || "international" in heading) return FundAssetClass.OVERSEAS
    if ("equity" in heading || "index" in heading || "etf" in heading) {
        return FundAssetClass.EQUITY
    }
    return FundAssetClass.OTHER
}

/** Open any fund/ETF with a disclosure except pure gold, pure debt, unknown. */
fun fundOpensLookThrough(assetClass: FundAssetClass): Boolean =
    assetClass != FundAssetClass.GOLD &&
        assetClass != FundAssetClass.DEBT &&
        assetClass != FundAssetClass.UNKNOWN

/** Direct/Regular from the AMFI plan field, else the scheme name; else UNKNOWN. */
fun detectPlanType(plan: String?, schemeName: String): PlanType {
    val planText = plan?.lowercase(Locale.ROOT).orEmpty()
    if ("regular" in planText) return PlanType.REGULAR
    if ("direct" in planText) return PlanType.DIRECT
    val name = schemeName.lowercase(Locale.ROOT)
    if (Regex("\\bregular\\b").containsMatchIn(name)) return PlanType.REGULAR
    if (Regex("\\bdirect\\b").containsMatchIn(name)) return PlanType.DIRECT
    return PlanType.UNKNOWN
}

/**
 * Fee/plan audit over mutual-fund holdings. Regular-plan drag is estimated
 * at a 0.75%/yr distribution spread, capped by the scheme's TER when known
 * (Chavanni's rule; no public feed fills TER today, so the cap rarely
 * binds). Direct and unknown plans get no invented drag figure.
 */
fun planAudit(holdings: List<LookThroughHolding>): List<PlanAuditRow> {
    val rows = holdings.mapNotNull { h ->
        if (h.kind != LookThroughKind.MUTUAL_FUND) return@mapNotNull null
        val value = h.marketValue ?: return@mapNotNull null
        if (value.signum() <= 0) return@mapNotNull null
        val planType = detectPlanType(h.plan, h.name)
        val drag = if (planType == PlanType.REGULAR) {
            var spread = BigDecimal("0.0075")
            val ter = h.terPct
            if (ter != null && ter.signum() > 0) {
                spread = minOf(spread, div(ter, HUNDRED))
            }
            money(value.multiply(spread))
        } else {
            null
        }
        PlanAuditRow(
            holdingId = h.id,
            schemeName = h.name,
            isin = h.isin,
            planType = planType,
            marketValue = money(value),
            terPct = h.terPct,
            estimatedAnnualDrag = drag,
            units = h.units,
        )
    }
    return rows.sortedWith(
        compareBy<PlanAuditRow> { if (it.planType == PlanType.REGULAR) 0 else 1 }
            .thenByDescending { it.marketValue },
    )
}

private val REIT_INVIT = Regex(
    "\b(?:reits?|real\\s+estate\\s+investment\\s+trust|invits?|" +
        "infrastructure\\s+investment\\s+trust)\\b",
    RegexOption.IGNORE_CASE,
)
private val BOND_LIKE = Regex("\\b(?:bonds?|debentures?|ncds?)\\b", RegexOption.IGNORE_CASE)

private fun isCompanyShare(h: LookThroughHolding): Boolean {
    if (h.kind != LookThroughKind.EQUITY) return false
    return when (isinSecurityKind(h.isin)) {
        IsinSecurityKind.SHARE -> true
        IsinSecurityKind.TRUST, IsinSecurityKind.NOT_SHARE -> false
        IsinSecurityKind.FOREIGN ->
            classifyListedRow(h.isin, h.name, "", null) == DisclosureRowKind.SHARE
        IsinSecurityKind.MISSING -> {
            val text = "${h.name} ${h.symbol.orEmpty()}"
            !REIT_INVIT.containsMatchIn(text) && !BOND_LIKE.containsMatchIn(text) &&
                classifyListedRow(h.isin, h.name, "equity", null) == DisclosureRowKind.SHARE
        }
    }
}

private fun directNonCompanyClass(h: LookThroughHolding): String = when {
    isinSecurityKind(h.isin) == IsinSecurityKind.TRUST -> "trust units"
    isFundIsin(h.isin) -> "fund units"
    isinSecurityKind(h.isin) == IsinSecurityKind.NOT_SHARE -> "not a share"
    isinSecurityKind(h.isin) == IsinSecurityKind.MISSING &&
        REIT_INVIT.containsMatchIn("${h.name} ${h.symbol.orEmpty()}") -> "trust units"
    BOND_LIKE.containsMatchIn("${h.name} ${h.symbol.orEmpty()}") -> "bond"
    classifyListedRow(h.isin, h.name, "equity", null) == DisclosureRowKind.NOT_SHARE ->
        "cash / non-share"
    else -> "other"
}

private fun inBase(h: LookThroughHolding): Boolean {
    if (h.kind == LookThroughKind.OTHER) return false
    return h.kind != LookThroughKind.EQUITY ||
        isFundIsin(h.isin) ||
        isCompanyShare(h) ||
        directNonCompanyClass(h) == "trust units"
}

/** Split a cent amount across weights; the last slice keeps the remainder. */
private fun allocateCents(value: BigDecimal, weights: List<BigDecimal>): List<BigDecimal> {
    if (weights.isEmpty()) return emptyList()
    if (weights.size == 1) return listOf(value)
    val totalWeight = weights.fold(BigDecimal.ZERO, BigDecimal::add)
    if (totalWeight.signum() <= 0) {
        return List(weights.size - 1) { BigDecimal.ZERO } + value
    }
    // Cumulative rounding so many small slices cannot overshoot the
    // value and leave a negative last slice.
    val out = ArrayList<BigDecimal>()
    var allocated = BigDecimal.ZERO
    var cumulativeWeight = BigDecimal.ZERO
    for (w in weights) {
        cumulativeWeight += w
        val entitlement = if (cumulativeWeight >= totalWeight) {
            value
        } else {
            money(div(value.multiply(cumulativeWeight), totalWeight))
        }
        out += entitlement - allocated
        allocated = entitlement
    }
    return out
}

private class ExposureAcc(
    val isin: String?,
    val name: String,
    var sector: String?,
    var marketCap: String?,
    val noIsin: Boolean,
    var note: String?,
) {
    var directValue: BigDecimal = BigDecimal.ZERO
    var fundValue: BigDecimal = BigDecimal.ZERO
    val viaNames = sortedSetOf<String>()
}

/**
 * Compute the full report. [disclosures] maps holding id to its published
 * disclosure rows (any months; the newest not after [asOf] wins). Holdings
 * of the same instrument across accounts should be merged by the caller
 * (sum values/units) or passed separately — exposures still combine by
 * ISIN, funds list per holding.
 */
fun computeLookThrough(
    holdings: List<LookThroughHolding>,
    disclosures: Map<String, List<MfDisclosureRow>> = emptyMap(),
    asOf: LocalDate,
    disclosureStaleDays: Int = DEFAULT_DISCLOSURE_STALE_DAYS,
): LookThroughReport {
    val funds = ArrayList<FundLookThrough>()
    val uncovered = ArrayList<UncoveredHolding>()
    val exposures = LinkedHashMap<String, ExposureAcc>()
    var pricedTotal = BigDecimal.ZERO
    var hasPriced = false
    var coveredValue = BigDecimal.ZERO
    var uncoveredValue = BigDecimal.ZERO
    var notInSharesTotal = BigDecimal.ZERO

    fun exposure(
        key: String,
        isin: String?,
        name: String,
        sector: String?,
        marketCap: String?,
        noIsin: Boolean = false,
        note: String? = null,
        via: String? = null,
    ): ExposureAcc {
        val acc = exposures.getOrPut(key) {
            ExposureAcc(isin, name, cleanMeta(sector), cleanMeta(marketCap), noIsin, note)
        }
        if (acc.sector == null) acc.sector = cleanMeta(sector)
        if (acc.marketCap == null) acc.marketCap = cleanMeta(marketCap)
        if (note != null && acc.note == null) acc.note = note
        if (via != null) acc.viaNames += via
        return acc
    }

    fun uncoveredFullFund(
        h: LookThroughHolding,
        value: BigDecimal,
        assetClass: FundAssetClass,
        reason: UncoveredReason,
        detail: String?,
        month: String? = null,
        source: String? = null,
    ) {
        funds += FundLookThrough(
            holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
            assetClass = assetClass, marketValue = value,
            status = FundCoverageStatus.UNCOVERED, reason = reason,
            reasonDetail = detail, disclosureMonth = month,
            disclosureSource = source,
            coveredValue = BigDecimal.ZERO, uncoveredValue = value,
        )
        uncoveredValue += value
        uncovered += UncoveredHolding(
            holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
            assetClass = assetClass.name.lowercase(Locale.ROOT), value = value,
            reason = reason, reasonDetail = detail, disclosureMonth = month,
        )
    }

    for (h in holdings) {
        if (!inBase(h)) continue
        val rawValue = h.marketValue
        if (rawValue == null || rawValue.signum() < 0) {
            val assetClassLabel: String
            if (h.kind == LookThroughKind.ETF || h.kind == LookThroughKind.MUTUAL_FUND) {
                val assetClass = h.fundAssetClass ?: fundAssetClassFromCategory(h.amfiCategory)
                assetClassLabel = assetClass.name.lowercase(Locale.ROOT)
                funds += FundLookThrough(
                    holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
                    assetClass = assetClass, marketValue = null,
                    status = FundCoverageStatus.UNCOVERED,
                    reason = UncoveredReason.PRICE_MISSING,
                )
            } else {
                assetClassLabel =
                    if (isCompanyShare(h)) "company" else directNonCompanyClass(h)
            }
            uncovered += UncoveredHolding(
                holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
                assetClass = assetClassLabel, value = null,
                reason = UncoveredReason.PRICE_MISSING,
                reasonDetail = "No price is stored for this holding, so its " +
                    "market value is unknown and it is not counted in the base total.",
            )
            continue
        }

        val value = money(rawValue)
        pricedTotal += value
        hasPriced = true

        if (h.kind == LookThroughKind.EQUITY) {
            if (isCompanyShare(h)) {
                coveredValue += value
                val valid = validIsin(h.isin)
                val acc = if (valid != null) {
                    exposure("isin:$valid", valid, h.name, h.sector, h.marketCap)
                } else {
                    exposure(
                        "noisin:direct:${h.id}",
                        h.isin?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() },
                        h.name, h.sector, h.marketCap, noIsin = true,
                        note = "No readable ISIN; shown on its own row and not merged by name.",
                    )
                }
                acc.directValue += value
            } else {
                uncoveredValue += value
                uncovered += UncoveredHolding(
                    holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
                    assetClass = directNonCompanyClass(h), value = value,
                    reason = UncoveredReason.NOT_EQUITY,
                    reasonDetail = "A REIT/InvIT or fund unit is not a company " +
                        "share for look-through companies.",
                )
            }
            continue
        }

        // ETF or mutual fund.
        val assetClass = h.fundAssetClass ?: fundAssetClassFromCategory(h.amfiCategory)
        if (!fundOpensLookThrough(assetClass)) {
            uncoveredFullFund(
                h, value, assetClass,
                reason = if (assetClass == FundAssetClass.UNKNOWN) {
                    UncoveredReason.UNKNOWN_CLASS
                } else {
                    UncoveredReason.NOT_EQUITY
                },
                detail = when (assetClass) {
                    FundAssetClass.UNKNOWN ->
                        "The fund's asset class could not be settled from its " +
                            "AMFI category, so it is not opened."
                    else ->
                        "${assetClass.name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }} " +
                            "by its AMFI category; not counted as equity."
                },
            )
            continue
        }

        val rows = latestMonthRows(disclosures[h.id].orEmpty(), asOf)
        if (rows.isEmpty()) {
            uncoveredFullFund(
                h, value, assetClass, UncoveredReason.NO_DISCLOSURE,
                detail = "No monthly portfolio disclosure is loaded for this " +
                    "fund or ETF for this date, so its holdings cannot be looked through.",
            )
            continue
        }
        val month = normalizeDisclosureMonth(rows.first().month) ?: rows.first().month
        val source = rows.first().source
        val monthEnd = runCatching { YearMonth.parse(month).atEndOfMonth() }.getOrNull()
        if (monthEnd == null) {
            uncoveredFullFund(
                h, value, assetClass, UncoveredReason.DISCLOSURE_INVALID,
                detail = "The disclosure month '$month' is not valid, so it cannot be trusted.",
                month = month, source = source,
            )
            continue
        }
        val ageDays = maxOf(0L, java.time.temporal.ChronoUnit.DAYS.between(monthEnd, asOf))
        if (ageDays > disclosureStaleDays) {
            uncoveredFullFund(
                h, value, assetClass, UncoveredReason.DISCLOSURE_STALE,
                detail = "The latest disclosure is for $month, older than the " +
                    "$disclosureStaleDays-day limit ($ageDays days old).",
                month = month, source = source,
            )
            continue
        }
        val listedWeight = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.weightPct }
        if (listedWeight.signum() <= 0 ||
            listedWeight > HUNDRED + WEIGHT_ROUNDING_TOLERANCE ||
            rows.any { it.weightPct.signum() < 0 }
        ) {
            uncoveredFullFund(
                h, value, assetClass, UncoveredReason.DISCLOSURE_INVALID,
                detail = if (listedWeight.signum() <= 0) {
                    "The disclosure weights add up to zero, so it cannot be trusted."
                } else {
                    "The disclosure weights are not trustworthy (they add " +
                        "up to ${listedWeight.setScale(2, RoundingMode.HALF_UP)}% " +
                        "or contain a negative weight)."
                },
                month = month, source = source,
            )
            continue
        }

        // Group share rows by ISIN; no-ISIN rows stay separate.
        data class ShareSlot(
            var weight: BigDecimal,
            val row: MfDisclosureRow,
            val isin: String?,
            val noIsin: Boolean,
            val note: String?,
        )
        val shareGroups = LinkedHashMap<String, ShareSlot>()
        var trustWeight = BigDecimal.ZERO
        var otherNotShareWeight = BigDecimal.ZERO
        var unidentifiedWeight = BigDecimal.ZERO
        val ordered = rows.sortedWith(
            compareBy<MfDisclosureRow> { it.holdingIsin?.trim()?.uppercase(Locale.ROOT).orEmpty() }
                .thenBy { it.holdingName }
                .thenBy { it.weightPct },
        )
        for ((idx, row) in ordered.withIndex()) {
            if (row.weightPct.signum() == 0) continue
            when (row.kind()) {
                DisclosureRowKind.SHARE -> {
                    val valid = validIsin(row.holdingIsin)
                    val key: String
                    val slotIsin: String?
                    val noIsin: Boolean
                    val note: String?
                    if (valid != null) {
                        key = "isin:$valid"; slotIsin = valid; noIsin = false; note = null
                    } else {
                        key = "noisin:fund:${h.id}:$idx:${row.holdingName}"
                        slotIsin = row.holdingIsin?.trim()?.uppercase(Locale.ROOT)
                            ?.takeIf { it.isNotEmpty() }
                        noIsin = true
                        note = "No ISIN on the fund/ETF disclosure; shown on " +
                            "its own row and not merged by name."
                    }
                    val slot = shareGroups[key]
                    if (slot == null) {
                        shareGroups[key] = ShareSlot(row.weightPct, row, slotIsin, noIsin, note)
                    } else {
                        slot.weight += row.weightPct
                    }
                }
                DisclosureRowKind.TRUST -> trustWeight += row.weightPct
                DisclosureRowKind.NOT_SHARE -> otherNotShareWeight += row.weightPct
                DisclosureRowKind.UNIDENTIFIED -> unidentifiedWeight += row.weightPct
            }
        }

        val identifiedWeight = listedWeight - unidentifiedWeight
        val fullyListed = identifiedWeight.signum() > 0 &&
            (HUNDRED - identifiedWeight) <= WEIGHT_ROUNDING_TOLERANCE
        val coveredFundValue: BigDecimal
        val uncoveredFundValue: BigDecimal
        val displayedListedWeight: BigDecimal
        val weightScale: BigDecimal
        when {
            identifiedWeight.signum() <= 0 -> {
                coveredFundValue = BigDecimal.ZERO
                uncoveredFundValue = value
                displayedListedWeight = BigDecimal.ZERO
                weightScale = BigDecimal.ONE
            }
            fullyListed -> {
                coveredFundValue = value
                uncoveredFundValue = BigDecimal.ZERO
                displayedListedWeight = HUNDRED
                weightScale = div(HUNDRED, identifiedWeight)
            }
            else -> {
                uncoveredFundValue = money(
                    div(value.multiply(HUNDRED - identifiedWeight), HUNDRED),
                ).coerceIn(BigDecimal.ZERO, value)
                coveredFundValue = value - uncoveredFundValue
                displayedListedWeight = identifiedWeight
                weightScale = BigDecimal.ONE
            }
        }

        val sliceWeights = ArrayList<BigDecimal>()
        val sliceKeys = ArrayList<String?>() // share key, "trust", "not_share"
        for ((key, slot) in shareGroups) {
            sliceWeights += slot.weight
            sliceKeys += key
        }
        if (trustWeight.signum() != 0) {
            sliceWeights += trustWeight
            sliceKeys += "trust"
        }
        if (otherNotShareWeight.signum() != 0) {
            sliceWeights += otherNotShareWeight
            sliceKeys += "not_share"
        }
        val allocated = allocateCents(coveredFundValue, sliceWeights)
        var trustValue = BigDecimal.ZERO
        var otherNotShareValue = BigDecimal.ZERO
        for ((key, contrib) in sliceKeys.zip(allocated)) {
            when (key) {
                "trust" -> trustValue += contrib
                "not_share" -> otherNotShareValue += contrib
                else -> {
                    val slot = shareGroups.getValue(key!!)
                    val acc = exposure(
                        key, slot.isin,
                        slot.row.holdingName.ifBlank { slot.isin ?: "Unnamed holding" },
                        slot.row.sector, slot.row.marketCap,
                        noIsin = slot.noIsin, note = slot.note, via = h.name,
                    )
                    acc.fundValue += contrib
                }
            }
        }
        val notInSharesValue = trustValue + otherNotShareValue
        notInSharesTotal += notInSharesValue
        coveredValue += coveredFundValue

        val shareWeight = shareGroups.values.fold(BigDecimal.ZERO) { a, s -> a + s.weight }
        val status: FundCoverageStatus
        val reason: UncoveredReason?
        val detail: String?
        if (fullyListed) {
            status = FundCoverageStatus.COVERED; reason = null; detail = null
        } else {
            status = FundCoverageStatus.PARTIAL
            reason = UncoveredReason.PARTIAL_DISCLOSURE
            detail = if (unidentifiedWeight.signum() > 0) {
                "The disclosure has rows it cannot identify; " +
                    "${pct1(maxOf(identifiedWeight, BigDecimal.ZERO))}% of this fund " +
                    "is listed in rows it can classify."
            } else {
                "The disclosure lists only ${pct1(identifiedWeight)}% of this fund."
            }
            uncoveredValue += uncoveredFundValue
            uncovered += UncoveredHolding(
                holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
                assetClass = assetClass.name.lowercase(Locale.ROOT), value = uncoveredFundValue,
                reason = UncoveredReason.PARTIAL_DISCLOSURE,
                reasonDetail = detail, disclosureMonth = month,
            )
        }
        funds += FundLookThrough(
            holdingId = h.id, name = h.name, isin = h.isin, kind = h.kind,
            assetClass = assetClass, marketValue = value, status = status,
            reason = reason, reasonDetail = detail,
            disclosureMonth = month, disclosureSource = source,
            listedWeightPct = pct1(displayedListedWeight),
            coveredValue = coveredFundValue, uncoveredValue = uncoveredFundValue,
            shareWeightPct = pct1(shareWeight.multiply(weightScale)),
            notInSharesWeightPct = pct1(
                (trustWeight + otherNotShareWeight).multiply(weightScale),
            ),
            notInSharesValue = notInSharesValue,
            trustUnitsWeightPct = pct1(trustWeight.multiply(weightScale)),
            trustUnitsValue = trustValue,
            stocksCount = shareGroups.size,
        )
    }

    val totalValue = if (hasPriced) pricedTotal else null
    var coveragePct = when {
        totalValue != null && totalValue.signum() > 0 ->
            pct1(div(coveredValue.multiply(HUNDRED), totalValue))
        totalValue != null && totalValue.signum() == 0 -> BigDecimal("0.0")
        else -> null
    }
    if (uncovered.isNotEmpty() && coveragePct != null && coveragePct >= HUNDRED) {
        // Something is left out (e.g. unpriced): never show 100.0%.
        coveragePct = BigDecimal("99.9")
    }

    // Asset allocation across every priced holding passed in.
    val totalPortfolio = holdings
        .mapNotNull { it.marketValue }
        .filter { it.signum() > 0 }
        .fold(BigDecimal.ZERO, BigDecimal::add)
    val bucketTotals = HashMap<String, BigDecimal>()
    for (h in holdings) {
        val v = h.marketValue ?: continue
        if (v.signum() <= 0) continue
        val label = h.allocationLabel ?: when (h.kind) {
            LookThroughKind.EQUITY -> "Stocks"
            LookThroughKind.ETF -> "ETFs"
            LookThroughKind.MUTUAL_FUND -> "Mutual funds"
            LookThroughKind.OTHER -> "Other"
        }
        bucketTotals[label] = (bucketTotals[label] ?: BigDecimal.ZERO) + v
    }
    fun slices(totals: Map<String, BigDecimal>, base: BigDecimal): List<BreakdownSlice> =
        totals.entries.sortedWith(compareByDescending<Map.Entry<String, BigDecimal>> { it.value }.thenBy { it.key }).map { (label, v) ->
            BreakdownSlice(
                label = label,
                value = money(v),
                pct = if (base.signum() > 0) {
                    pct1(div(v.multiply(HUNDRED), base))
                } else {
                    BigDecimal("0.0")
                },
            )
        }
    val assetAllocation = slices(bucketTotals, totalPortfolio)

    // Company exposures; percentages are of look-through company exposure.
    val exposureValues = exposures.values
        .map { it to (it.directValue + it.fundValue) }
        .filter { it.second.signum() > 0 }
    val companyTotal = exposureValues.fold(BigDecimal.ZERO) { a, p -> a + p.second }
    fun sharePct(v: BigDecimal): BigDecimal =
        if (companyTotal.signum() > 0) {
            pct1(div(v.multiply(HUNDRED), companyTotal))
        } else {
            BigDecimal("0.0")
        }
    val underlying = exposureValues.map { (acc, total) ->
        UnderlyingExposure(
            isin = acc.isin, name = acc.name,
            sector = acc.sector ?: "Unclassified",
            marketCap = acc.marketCap ?: "Unclassified",
            directValue = acc.directValue, fundValue = acc.fundValue,
            totalValue = total,
            directPct = sharePct(acc.directValue),
            fundPct = sharePct(acc.fundValue),
            totalPct = sharePct(total),
            viaNames = acc.viaNames.toList(),
            noIsin = acc.noIsin, note = acc.note,
        )
    }.sortedWith(
        compareByDescending<UnderlyingExposure> { it.totalValue }
            .thenBy { it.isin.orEmpty() }
            .thenBy { it.name },
    )
    val effStocks = if (companyTotal.signum() > 0) {
        effectiveStocks(underlying.map { div(it.totalValue, companyTotal) })
    } else {
        null
    }
    val top10 = if (companyTotal.signum() > 0) {
        pct1(
            div(
                underlying.take(10).fold(BigDecimal.ZERO) { a, u -> a + u.totalValue }
                    .multiply(HUNDRED),
                companyTotal,
            ),
        )
    } else {
        null
    }
    val sectorTotals = HashMap<String, BigDecimal>()
    val capTotals = HashMap<String, BigDecimal>()
    for (u in underlying) {
        sectorTotals[u.sector] = (sectorTotals[u.sector] ?: BigDecimal.ZERO) + u.totalValue
        capTotals[u.marketCap] = (capTotals[u.marketCap] ?: BigDecimal.ZERO) + u.totalValue
    }

    val audit = planAudit(holdings)
    val regularValue = audit.filter { it.planType == PlanType.REGULAR }
        .fold(BigDecimal.ZERO) { a, r -> a + r.marketValue }
    val unknownPlanValue = audit.filter { it.planType == PlanType.UNKNOWN }
        .fold(BigDecimal.ZERO) { a, r -> a + r.marketValue }
    val totalDrag = audit.mapNotNull { it.estimatedAnnualDrag }
        .fold(BigDecimal.ZERO, BigDecimal::add)

    // Pairwise overlap over opened mutual funds with listed shares.
    val coveredMf = funds.filter {
        it.kind == LookThroughKind.MUTUAL_FUND &&
            it.status != FundCoverageStatus.UNCOVERED &&
            it.disclosureMonth != null &&
            (it.shareWeightPct ?: BigDecimal.ZERO).signum() > 0
    }
    val rowsByFund = coveredMf.associate {
        it.holdingId to latestMonthRows(disclosures[it.holdingId].orEmpty(), asOf)
    }
    val overlapMatrix = ArrayList<OverlapCell>()
    for (a in coveredMf) {
        for (b in coveredMf) {
            val (overlapPct, common) = fundOverlap(
                rowsByFund.getValue(a.holdingId),
                rowsByFund.getValue(b.holdingId),
            )
            overlapMatrix += OverlapCell(
                schemeAId = a.holdingId, schemeAName = a.name,
                schemeBId = b.holdingId, schemeBName = b.name,
                overlapPct = overlapPct, commonStocks = common,
            )
        }
    }

    return LookThroughReport(
        totalValue = totalValue,
        coveredValue = coveredValue,
        uncoveredValue = uncoveredValue,
        coveragePct = coveragePct,
        notInSharesValue = notInSharesTotal,
        baseDescription = LookThroughReport.BASE_DESCRIPTION,
        coverageDescription = LookThroughReport.COVERAGE_DESCRIPTION,
        effectiveStocks = effStocks,
        top10ConcentrationPct = top10,
        underlyingStocks = underlying,
        funds = funds.sortedWith(
            compareByDescending<FundLookThrough> { it.marketValue ?: BigDecimal.ZERO }
                .thenBy { it.name },
        ),
        uncoveredHoldings = uncovered.sortedWith(
            compareBy<UncoveredHolding> { it.reason.name }
                .thenByDescending { it.value ?: BigDecimal.ZERO }
                .thenBy { it.name },
        ),
        overlapMatrix = overlapMatrix,
        assetAllocation = assetAllocation,
        sectorAllocation = slices(sectorTotals, companyTotal),
        marketCapAllocation = slices(capTotals, companyTotal),
        planAudit = audit,
        regularPlanValue = regularValue,
        unknownPlanValue = unknownPlanValue,
        estimatedAnnualCommissionDrag = totalDrag,
    )
}
