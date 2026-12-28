package com.homefolio.ingest

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Depository settlement matching, ported from Chavanni
 * `core/ledger/settlement.py` + `core/ingest/depository.py`
 * (select_settled_rows capacity rule).
 *
 * A CDSL/NSDL credit says shares bought through a broker arrived in
 * the demat account; the broker tradebook already lists those trades,
 * so importing both doubles the units. The rule (deterministic,
 * one-to-one):
 *  1. Broker trades net per trade date (buys minus sells); the
 *     depository only reports the net, so fills of 4 + 6 settle as
 *     one credit of 10.
 *  2. A depository row settles a trade day of the same direction on
 *     or up to [SETTLEMENT_WINDOW_DAYS] calendar days before the
 *     row's date (T+1/T+2 over weekends/holidays). Never a trade
 *     after the row.
 *  3. Rows in date order (credits before debits same day, then
 *     stable order), each taking from the earliest matching trade
 *     day first. A trade day's quantity is used once.
 *  4. Off-market/gift/IPO/bonus/corporate-action narrations never
 *     match; unclear narrations never settle silently either.
 *  5. The unsettled remainder is the user's question, never dropped
 *     or invented.
 */

const val SETTLEMENT_WINDOW_DAYS: Int = 5

enum class DepositoryNarrationKind { MARKET, OFF_MARKET, UNCLEAR, UNKNOWN }

private val OFF_MARKET_RE = Regex(
    """off\s*market|inter\s*depository|\bgift|\bipo\b|\ballot|\bbonus\b""" +
        """|corporate\s+action|\brights?\b|transmission|\bpledge|\bremat""" +
        """|\bsplit\b|\bmerger|\bdemerger|\bamalgamation|\bbuy\s*back""" +
        """|\bdelivery\s*out""",
    RegexOption.IGNORE_CASE,
)
private val MARKET_RE = Regex(
    """\bmarket\s+(purchase|sale|buy|sell|trade)\b|\bpay[\s\-]*(in|out)\b""" +
        """|\bclearing\b|\bexchange\s+(trade|settlement)\b""",
    RegexOption.IGNORE_CASE,
)
private val SALE_RE = Regex("""\b(sale|sell|pay[\s\-]*(?:in|out))\b""", RegexOption.IGNORE_CASE)
private val SEPARATOR_RE = Regex("""[\s_-]+""")

// CDSL short codes, anchored at the narration start as a whole code.
// ON-DR/SETTLEMENT-DR/EP-DR/MDR are market sales; ON-CR/SETTLEMENT-CR/
// MCR market purchases; OF-DR/OF-CR off-market. A space-separated form
// and MDR/MCR only accept a reference-like tail, so "on credit" or
// "MDR Pharma" are never codes.
private val CODE_RE = Regex(
    """^(ON|EP|OF|SETTLEMENT)([-:_]|\s+)(DR|CR)(?![A-Za-z0-9])""",
    RegexOption.IGNORE_CASE,
)
private val SINGLE_CODE_RE = Regex("""^(MDR|MCR)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
private val REF_PUNCTUATION = setOf('(', '[', '{', ',', ':', ';', '=', '/', '#', '-', '*')

private fun codeTailOk(rest: String, strict: Boolean): Boolean {
    if (rest.isEmpty()) return true
    if (rest[0].isLetterOrDigit() || rest[0] == '_') return false
    if (!strict) return true
    val tail = rest.trim()
    if (tail.isEmpty()) return true
    if (tail[0] in REF_PUNCTUATION) return true
    val first = tail.split(Regex("""\s+""")).first()
    return first.any { it.isDigit() || it in ":=/=" }
}

/** (kind, isSale) for a CDSL short-code narration, or null. */
private fun codeNarration(text: String): Pair<DepositoryNarrationKind, Boolean>? {
    val raw = text.trim()
    CODE_RE.find(raw)?.let { match ->
        if (match.range.first != 0) return@let
        val prefix = match.groupValues[1].uppercase()
        val sep = match.groupValues[2]
        val side = match.groupValues[3].uppercase()
        if (prefix == "EP" && side != "DR") return null
        if (!codeTailOk(raw.substring(match.range.last + 1), strict = sep.isBlank())) {
            return null
        }
        return if (prefix == "OF") {
            DepositoryNarrationKind.OFF_MARKET to false
        } else {
            DepositoryNarrationKind.MARKET to (side == "DR")
        }
    }
    SINGLE_CODE_RE.find(raw)?.let { match ->
        if (match.range.first != 0) return@let
        if (!codeTailOk(raw.substring(match.range.last + 1), strict = true)) return null
        return DepositoryNarrationKind.MARKET to
            (match.groupValues[1].uppercase() == "MDR")
    }
    return null
}

// The parser's own placeholder when a row has no narration.
private val PLACEHOLDER_RE = Regex(
    """^CDSL\s+(?:DPC9\s+)?(CR|DR|C|D|IN|OUT|CREDIT|DEBIT)\b""",
    RegexOption.IGNORE_CASE,
)

/** The statement's own words for the row, or "" when it had none. */
fun depositoryNarrationOf(rawType: String?, notes: String?): String {
    val text = listOfNotNull(notes, rawType)
        .firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    return if (PLACEHOLDER_RE.containsMatchIn(text)) "" else text
}

fun classifyDepositoryNarration(
    narration: String,
    unclear: Boolean = false,
): DepositoryNarrationKind {
    if (unclear) return DepositoryNarrationKind.UNCLEAR
    if (narration.isBlank()) return DepositoryNarrationKind.UNKNOWN
    codeNarration(narration)?.let { return it.first }
    val norm = SEPARATOR_RE.replace(narration, " ").trim()
    if (OFF_MARKET_RE.containsMatchIn(norm)) return DepositoryNarrationKind.OFF_MARKET
    if (MARKET_RE.containsMatchIn(norm)) return DepositoryNarrationKind.MARKET
    return DepositoryNarrationKind.UNKNOWN
}

/** A depository debit whose narration says it was an exchange sale. */
fun depositoryNarrationSaysMarketSale(narration: String): Boolean {
    if (narration.isBlank()) return false
    codeNarration(narration)?.let {
        return it.first == DepositoryNarrationKind.MARKET && it.second
    }
    if (classifyDepositoryNarration(narration) != DepositoryNarrationKind.MARKET) {
        return false
    }
    return SALE_RE.containsMatchIn(SEPARATOR_RE.replace(narration, " ").trim())
}

enum class SettlementSide { IN, OUT }
enum class BrokerSide { BUY, SELL }

data class DepositoryRow(
    val key: Int,
    val tradeDate: LocalDate,
    /** Positive. */
    val quantity: BigDecimal,
    val side: SettlementSide,
    val kind: DepositoryNarrationKind = DepositoryNarrationKind.UNKNOWN,
    val order: Int = 0,
)

data class BrokerTrade(
    /** Identifies the trade to the caller (ledger id / batch index). */
    val ref: String,
    val tradeDate: LocalDate,
    /** Positive. */
    val quantity: BigDecimal,
    val side: BrokerSide,
)

/** Part of a depository row settled by the net of one trade day. */
data class SettlementAllocation(
    val tradeDate: LocalDate,
    val side: BrokerSide,
    val quantity: BigDecimal,
    val refs: List<String>,
)

data class SettlementMatch(
    val row: DepositoryRow,
    val allocations: List<SettlementAllocation>,
) {
    val settled: BigDecimal
        get() = allocations.fold(BigDecimal.ZERO) { acc, a -> acc + a.quantity }
    val remainder: BigDecimal get() = row.quantity - settled
}

/**
 * Settle depository rows against broker trades (one holder, one
 * instrument — callers group). See the module doc for the rule.
 */
fun matchSettlements(
    rows: List<DepositoryRow>,
    trades: List<BrokerTrade>,
    windowDays: Int = SETTLEMENT_WINDOW_DAYS,
): List<SettlementMatch> {
    val byDay = trades.filter { it.quantity.signum() > 0 }
        .groupBy { it.tradeDate }
    // capacity[(side, epochDay)] = net quantity still unsettled.
    val capacity = mutableMapOf<Pair<BrokerSide, Long>, BigDecimal>()
    val tradeDays = mutableMapOf<Long, Pair<LocalDate, List<String>>>()
    for ((day, dayTrades) in byDay) {
        val net = dayTrades.fold(BigDecimal.ZERO) { acc, t ->
            if (t.side == BrokerSide.BUY) acc + t.quantity else acc - t.quantity
        }
        if (net.signum() == 0) continue
        val side = if (net.signum() > 0) BrokerSide.BUY else BrokerSide.SELL
        capacity[side to day.toEpochDay()] = net.abs()
        tradeDays[day.toEpochDay()] = day to dayTrades.map { it.ref }
    }

    val ordered = rows.sortedWith(
        compareBy(
            { it.tradeDate },
            { if (it.side == SettlementSide.IN) 0 else 1 },
            { it.order },
        ),
    )
    return ordered.map { row ->
        val allocations = mutableListOf<SettlementAllocation>()
        // Chavanni settlement.py transliteration: only off-market /
        // unclear narrations do not settle; blank/unknown DOES settle
        // (depository credits are deliveries by default). This
        // overrides the v0.4.4 audit suggestion per Keshav directive.
        if (row.kind != DepositoryNarrationKind.OFF_MARKET &&
            row.kind != DepositoryNarrationKind.UNCLEAR &&
            row.quantity.signum() > 0
        ) {
            val side = if (row.side == SettlementSide.IN) BrokerSide.BUY else BrokerSide.SELL
            var need = row.quantity
            val rowDay = row.tradeDate.toEpochDay()
            for (ordinal in (rowDay - windowDays)..rowDay) {
                if (need.signum() <= 0) break
                val free = capacity[side to ordinal] ?: continue
                if (free.signum() <= 0) continue
                val take = minOf(free, need)
                capacity[side to ordinal] = free - take
                need -= take
                val (day, refs) = tradeDays.getValue(ordinal)
                allocations += SettlementAllocation(day, side, take, refs)
            }
        }
        SettlementMatch(row, allocations)
    }
}
