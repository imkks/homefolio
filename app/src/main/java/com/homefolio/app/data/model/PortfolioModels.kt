package com.homefolio.app.data.model

import com.homefolio.ledger.Analytics
import com.homefolio.ledger.DatedPrice
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.ledger.ProjectionContext
import com.homefolio.ledger.Overview
import com.homefolio.ledger.PortfolioValuation
import com.homefolio.ledger.ValuedHolding
import com.homefolio.ledger.PriceQuote
import com.homefolio.ledger.SeriesPoint
import com.homefolio.ledger.ReturnLeftOutReason
import com.homefolio.ledger.Returns
import com.homefolio.ledger.Xirr
import com.homefolio.ledger.XirrResult
import com.homefolio.model.Account
import com.homefolio.model.AssetClass
import com.homefolio.model.DataQuality
import com.homefolio.model.Instrument
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.PanScope
import com.homefolio.model.Person
import com.homefolio.model.QualityReason
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

/**
 * App-layer portfolio read models.
 *
 * Locked rule, inherited from every core module: unknown cost / date / price
 * is `null`, never zero. UI renders a null money value as [UNKNOWN_DISPLAY]
 * ("—"); it must never render it as ₹0. Headline totals below are sums over
 * the holdings whose value is known; [PortfolioSnapshot.quality] and
 * [PortfolioSnapshot.incompleteCount] say when something was left out, so a
 * total is never silently presented as complete when it is not.
 */
const val UNKNOWN_DISPLAY: String = "—"

/**
 * Sum of the known values, for a shown-rows total strip. Null when
 * every value is unknown — rendering that as ₹0 would state a
 * total the ledger does not know (the snapshot rule: unknown is
 * null, never zero). An empty list (a filter/search matching no
 * rows) is also null: ₹0 there reads as "your portfolio is worth
 * nothing", not "nothing matches". Callers disclose how many
 * unknown rows the sum excludes.
 */
fun knownMoneyTotal(values: List<BigDecimal?>): BigDecimal? {
    val known = values.filterNotNull()
    if (known.isEmpty()) return null
    return known.fold(BigDecimal.ZERO, BigDecimal::add)
}

/** Synthetic id for the family-unattributed bucket; never a real person. */
val UNATTRIBUTED_PERSON_ID: UUID = UUID(0L, 0L)

/** "₹1,84,26,540" for a known amount, "—" for unknown. Never "₹0" for null. */
fun BigDecimal?.displayMoneyOrUnknown(decimals: Int = 0): String =
    this?.let { Money(it).formatIndian(decimals = decimals) } ?: UNKNOWN_DISPLAY

/**
 * Where one ledger event came from, when an import batch created it
 * (or a later import matched it as a duplicate): the ingest
 * SourceKind name and the source row's external id (trade/order id).
 * Ledger events themselves store only the coarse EventSource, so
 * without this the dedup rules that key on the exact source and
 * external id (same-id duplicate/conflict, proven-distinct trade
 * ids, cross-source date-shift) can never fire against stored rows.
 */
data class ImportProvenance(
    val sourceKind: String,
    val externalId: String? = null,
)

/** Everything a repository needs to derive a snapshot. Room replaces the
 *  in-memory source later without changing this shape. */
data class PortfolioData(
    val people: List<Person> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val instruments: List<Instrument> = emptyList(),
    val events: List<LedgerEvent> = emptyList(),
    /** Latest usable price per instrument id, from the Room prices table. */
    val prices: Map<UUID, PriceQuote> = emptyMap(),
    /**
     * All stored price observations (Room prices table), one per
     * instrument/date, for value history and TWR. Empty until prices are
     * stored; gaps stay gaps, never backfilled.
     */
    val priceHistory: List<DatedPrice> = emptyList(),
    /**
     * Cached Nifty 50 benchmark proxy NAV series (see core:feeds
     * NiftyBenchmark), ascending by date. Empty until fetched with consent.
     */
    val benchmarkHistory: List<SeriesPoint> = emptyList(),
    /**
     * AMFI category heading per instrument id, captured on price
     * refresh and persisted on the instrument row. Feeds mutual-fund
     * tax classification; absent = unknown, name heuristic applies.
     */
    val amfiCategories: Map<UUID, String> = emptyMap(),
    /** Import provenance per ledger event id; absent = manual/unknown. */
    val importProvenance: Map<UUID, ImportProvenance> = emptyMap(),
    val isSample: Boolean = false,
) {
    /** Shared projection facts; every projector call site uses this. */
    fun projectionContext(): ProjectionContext =
        ProjectionContext.from(instruments, accounts)

    val instrumentsById: Map<UUID, Instrument> get() = instruments.associateBy { it.id }
    val accountsById: Map<UUID, Account> get() = accounts.associateBy { it.id }
    val peopleById: Map<UUID, Person> get() = people.associateBy { it.id }
}

data class HoldingRow(
    val instrumentId: UUID,
    val accountId: UUID,
    val personId: UUID?,
    val name: String,
    val assetClass: AssetClass,
    val accountLabel: String?,
    val personName: String?,
    /** Masked folio/account display, e.g. "••••••4821". Never a raw number. */
    val maskedIdentifier: String?,
    val quantity: BigDecimal,
    /** Null = cost unknown (display "—"), never 0. */
    val avgCost: BigDecimal?,
    /** Null = invested unknown (display "—"), never 0. */
    val invested: BigDecimal?,
    val currentPrice: BigDecimal?,
    /** Null = no usable price (display "—"); excluded from net worth. */
    val marketValue: BigDecimal?,
    /** Null when market value or full cost basis is unknown. */
    val gain: BigDecimal?,
    /** Percent points (39.17 = +39.17%); null when gain/invested unknown. */
    val gainPercent: BigDecimal?,
    val dayChangeAmount: BigDecimal?,
    /** Fraction (0.01 = 1%), as produced by core:ledger. */
    val dayChangePercent: BigDecimal?,
    val quality: DataQuality,
    /**
     * Every account/folio merged into this per-instrument row
     * (Chavanni compute_holdings groups across accounts); [accountId]
     * is the first, for drill-down compatibility. Per-account rows
     * are in [PortfolioSnapshot.accountRows].
     */
    val accountIds: List<UUID> = listOf(accountId),
) {
    val isIncomplete: Boolean
        get() = invested == null || marketValue == null || !quality.isComplete

    /** Design label for the holdings list badge. */
    val statusLabel: String get() = if (isIncomplete) "Incomplete" else "Complete"
}

data class AssetMixSlice(
    val label: String,
    val marketValue: BigDecimal,
    /** Percent points of known net worth (58 = 58%). */
    val sharePercent: BigDecimal,
)

data class PersonSummary(
    val personId: UUID,
    val displayName: String,
    /** Masked identifier for list display, e.g. "••••••4821". */
    val maskedIdentifier: String?,
    /**
     * Priced per-instrument holdings of this person; null when they
     * hold something but nothing is priced (render "—", never ₹0).
     */
    val netWorth: BigDecimal?,
    /** Priced known-cost holdings only; null when none qualifies. */
    val invested: BigDecimal?,
    /** Over priced known-cost holdings; null when none qualifies. */
    val gain: BigDecimal?,
    val incompleteCount: Int,
    /** True for the family-unattributed bucket (no account owner
     *  and no attributed person): shown, never silently dropped
     *  or guessed into someone's totals. */
    val isUnattributed: Boolean = false,
)

data class PortfolioSnapshot(
    val asOf: LocalDate,
    /**
     * Every priced per-instrument holding; null when holdings exist
     * but none is priced (render "—", never ₹0). Zero only when
     * there are no holdings at all.
     */
    val netWorth: BigDecimal?,
    /**
     * Priced known-cost holdings only (an unpriced holding's cost is
     * left out too); null when holdings exist but none qualifies.
     */
    val invested: BigDecimal?,
    /** Over priced known-cost holdings; null when none qualifies. */
    val gain: BigDecimal?,
    /** Percent points; null when [gain] is null or invested is zero. */
    val gainPercent: BigDecimal?,
    /**
     * Return fraction (0.148 = 14.8%); null when unsolvable, never 0.
     * Annualised only when [xirrAnnualised] — under a year of history
     * this is the simple return and must not be labelled "p.a.".
     */
    val xirr: Double?,
    /** Events skipped by XIRR because amount/date was unknown. */
    val xirrSkippedCount: Int,
    /** False when [xirr] is a sub-year simple return, not annualised. */
    val xirrAnnualised: Boolean = true,
    /** Plain-words reasons instruments were left out of XIRR. */
    val xirrLeftOut: List<String> = emptyList(),
    val assetMix: List<AssetMixSlice>,
    /** Per-instrument rows, market value descending; unpriced last. */
    val holdings: List<HoldingRow>,
    /** Per-account/folio rows behind [holdings], drill-down only. */
    val accountRows: List<HoldingRow> = emptyList(),
    /** Priced holdings whose cost is unknown, and their value. */
    val costUnknownCount: Int = 0,
    val costUnknownValue: BigDecimal = BigDecimal.ZERO,
    val people: List<PersonSummary>,
    val dayChangeAmount: BigDecimal?,
    val dayChangePercent: BigDecimal?,
    val missingPriceCount: Int,
    val incompleteCount: Int,
    val quality: DataQuality,
    val isSample: Boolean,
) {
    /** 14.8 for an XIRR of 0.148; null when [xirr] is null. */
    val xirrPercent: Double? get() = xirr?.times(100.0)
}

/** One account's slice of a manual sell from a merged row. */
data class MergedSellSlice(
    val accountId: UUID,
    val personId: UUID?,
    val quantity: BigDecimal,
    /** Proceeds slice; null when the total proceeds are unknown. */
    val amount: BigDecimal?,
)

/**
 * Planning manual actions from a merged per-instrument row.
 * A merged row spans several accounts; writing the action to
 * the first account only (the old behaviour) oversold that
 * account while other accounts still held units, and a
 * split/bonus scaled only the first account's lots.
 *
 * - Sell: split across the row's account rows in row order,
 *   each up to its held quantity, proceeds allocated pro-rata
 *   to the paisa with the residual on the last slice. Null
 *   when the account rows together hold less than the sell.
 * - Buy/opening/income: first account row (a buy has to land
 *   somewhere; the row already discloses "N accounts", and the
 *   target is the first of them — see [firstAccountRow]).
 * - Corporate action: every account row holding the
 *   instrument gets its own event (projection CA stays
 *   account-scoped; price adjustment dedups the copies).
 */
object MergedRowActions {

    /** Account rows behind [row], in snapshot row order, held only. */
    fun accountRowsFor(row: HoldingRow, accountRows: List<HoldingRow>): List<HoldingRow> =
        accountRows.filter {
            it.instrumentId == row.instrumentId &&
                it.accountId in row.accountIds &&
                it.quantity.signum() > 0
        }

    fun firstAccountRow(row: HoldingRow, accountRows: List<HoldingRow>): HoldingRow =
        accountRowsFor(row, accountRows).firstOrNull() ?: row

    fun sellSlices(
        row: HoldingRow,
        accountRows: List<HoldingRow>,
        quantity: BigDecimal,
        amount: BigDecimal?,
    ): List<MergedSellSlice>? {
        if (quantity.signum() <= 0) return null
        val parts = accountRowsFor(row, accountRows)
        if (parts.isEmpty()) {
            // Closed/single row with no account parts: the row
            // itself is the only target there is.
            if (quantity > row.quantity) return null
            return listOf(MergedSellSlice(row.accountId, row.personId, quantity, amount))
        }
        val held = parts.fold(BigDecimal.ZERO) { acc, part -> acc + part.quantity }
        if (quantity > held) return null
        val slices = mutableListOf<MergedSellSlice>()
        var remaining = quantity
        var allocated = BigDecimal.ZERO
        for (part in parts) {
            if (remaining.signum() <= 0) break
            val take = minOf(part.quantity, remaining)
            val isLast = take.compareTo(remaining) == 0
            val sliceAmount = amount?.let { total ->
                if (isLast) {
                    (total - allocated).setScale(2, RoundingMode.HALF_UP)
                } else {
                    total.multiply(take)
                        .divide(quantity, 2, RoundingMode.HALF_UP)
                        .also { allocated += it }
                }
            }
            slices += MergedSellSlice(
                accountId = part.accountId,
                personId = part.personId ?: row.personId,
                quantity = take,
                amount = sliceAmount,
            )
            remaining -= take
        }
        return slices
    }

    /** Every account holding the instrument, for a corporate action. */
    fun corporateActionRows(
        row: HoldingRow,
        accountRows: List<HoldingRow>,
    ): List<HoldingRow> {
        val parts = accountRowsFor(row, accountRows)
        return parts.ifEmpty { listOf(row) }
    }
}

/** Display grouping for the asset-mix chart (design labels). */
object AssetMixGroups {
    val groups: List<Pair<String, Set<AssetClass>>> = listOf(
        "Mutual funds" to setOf(AssetClass.MUTUAL_FUND),
        "Stocks" to setOf(AssetClass.EQUITY),
        "NPS" to setOf(AssetClass.NPS),
        "Fixed & gold" to setOf(
            AssetClass.SGB, AssetClass.FIXED_DEPOSIT, AssetClass.PPF, AssetClass.EPF,
        ),
        "Cash" to setOf(AssetClass.CASH),
        "Other" to setOf(AssetClass.OTHER),
    )

    fun labelFor(assetClass: AssetClass): String =
        groups.firstOrNull { assetClass in it.second }?.first ?: "Other"
}

/**
 * Pure derivation: events + prices -> [PortfolioSnapshot], via core:ledger
 * FIFO projection and valuation. No Android, no I/O; unit-testable on JVM.
 */
object PortfolioSnapshotBuilder {

    fun build(
        data: PortfolioData,
        asOf: LocalDate,
        scope: PanScope = PanScope.Family,
    ): PortfolioSnapshot {
        val instruments = data.instrumentsById
        val accounts = data.accountsById
        val people = data.peopleById

        val context = data.projectionContext()
        val projection = HoldingsProjector.project(
            data.events, asOf = asOf, scope = scope, context = context,
        )
        val valuation = Analytics.valueHoldings(projection.holdings, data.prices, instruments)
        // Chavanni compute_holdings: one row per instrument across
        // accounts/folios; cost known only if every part is known.
        // Totals/allocation/top-N consume the merged form; the
        // per-account valuation survives as drill-down only.
        val merged = Overview.mergedByInstrument(valuation, instruments)
        val partsByInstrument = valuation.valuedHoldings
            .groupBy { it.holding.key.instrumentId }

        fun rowOf(valued: ValuedHolding, isMergedRow: Boolean): HoldingRow {
            val holding = valued.holding
            val instrument = instruments[holding.key.instrumentId]
            val parts = partsByInstrument[holding.key.instrumentId].orEmpty()
            val accountIds = if (isMergedRow) {
                parts.map { it.holding.key.accountId }.distinct()
            } else {
                listOf(holding.key.accountId)
            }
            val account = accounts[holding.key.accountId]
            val personIds = if (isMergedRow) {
                parts.map { part ->
                    part.holding.key.personId ?: accounts[part.holding.key.accountId]?.personId
                }.distinct()
            } else {
                listOf(holding.key.personId ?: account?.personId)
            }
            val personId = personIds.singleOrNull()
            val unrealisedGain = valued.unrealisedGain
            val totalInvested = holding.totalInvested
            val gainPercent = if (unrealisedGain != null &&
                totalInvested != null && totalInvested.signum() != 0
            ) {
                unrealisedGain.multiply(BigDecimal(100))
                    .divide(totalInvested, 2, RoundingMode.HALF_UP)
            } else {
                null
            }
            return HoldingRow(
                instrumentId = holding.key.instrumentId,
                accountId = holding.key.accountId,
                personId = personId,
                name = instrument?.name ?: UNKNOWN_DISPLAY,
                assetClass = instrument?.assetClass ?: AssetClass.OTHER,
                accountLabel = if (accountIds.size > 1) {
                    "${accountIds.size} accounts"
                } else {
                    account?.label
                },
                personName = personId?.let { people[it]?.displayName },
                maskedIdentifier = if (accountIds.size > 1) null else account?.identifierMasked,
                quantity = holding.quantity,
                avgCost = holding.avgCost,
                invested = holding.totalInvested,
                currentPrice = valued.pricePerUnit,
                marketValue = valued.marketValue,
                gain = valued.unrealisedGain,
                gainPercent = gainPercent,
                dayChangeAmount = valued.dayChange?.amount,
                dayChangePercent = valued.dayChange?.percent,
                quality = valued.quality,
                accountIds = accountIds,
            )
        }

        val rowOrder = compareBy<HoldingRow> { it.marketValue == null }
            .thenByDescending { it.marketValue ?: BigDecimal.ZERO }
            .thenBy { it.name }
        val rows = merged.valuedHoldings.map { rowOf(it, isMergedRow = true) }.sortedWith(rowOrder)
        val mergedInstrumentIds = merged.valuedHoldings
            .map { it.holding.key.instrumentId }.toSet()
        val accountRows = valuation.valuedHoldings
            .filter { it.holding.key.instrumentId in mergedInstrumentIds }
            .map { rowOf(it, isMergedRow = false) }
            .sortedWith(rowOrder)

        // Headline totals from the parity core (Chavanni
        // portfolio_totals): net worth values every priced holding
        // (null when holdings exist but none is priced); invested
        // and gain cover exactly the priced known-cost holdings —
        // an unpriced holding's cost never enters invested, and a
        // priced unknown-cost holding does not null the gain, it is
        // reported via costUnknownCount/Value.
        val totals = Overview.portfolioTotals(valuation)
        val netWorth = totals.netWorth
        val invested = totals.invested
        val gain = totals.gain
        val gainPercent = totals.gainPercent
        val pricedRows = rows.filter { it.marketValue != null }

        val scopedEvents = data.events.filter { scope.includes(context.effectivePersonId(it)) }
        // Chavanni left-out rule: an instrument with a skipped flow
        // (unknown cost/date) leaves XIRR entirely — its terminal
        // value must not stay in while its cost never entered, or the
        // return is inflated. First pass finds those instruments;
        // second pass excludes their events and their market value.
        val personByAccount = accounts.values.associate { it.id to it.personId }
        val firstPass = Returns.cashFlows(
            events = scopedEvents,
            terminalValue = null,
            terminalDate = asOf,
            personByAccount = personByAccount,
        )
        val xirrLeftOut = firstPass.leftOutReasons.entries
            .sortedBy { instruments[it.key]?.name ?: "" }
            .map { (instrumentId, reasons) ->
                val name = instruments[instrumentId]?.name ?: "A holding"
                val why = reasons.sorted().joinToString("; ") { reason ->
                    when (reason) {
                        ReturnLeftOutReason.UNKNOWN_COST_OR_DATE ->
                            "cost or purchase date unknown"
                        ReturnLeftOutReason.UNVALUED_TRANSFER_OUT ->
                            "units left without a recorded value"
                        ReturnLeftOutReason.GIFT_MATCH_AMBIGUOUS ->
                            "transfer could not be matched clearly"
                        ReturnLeftOutReason.NON_INR_CURRENCY ->
                            "amounts are not in rupees"
                    }
                }
                "$name left out of XIRR: $why"
            }
        // Unpriced open holdings also leave XIRR entirely (same rule
        // as detail): their flows must not enter with a zero/missing
        // terminal value.
        val unpricedOpenIds = rows
            .filter { it.marketValue == null && it.quantity.signum() > 0 }
            .map { it.instrumentId }.toSet()
        val leftOutIds = firstPass.skippedInstrumentIds + unpricedOpenIds
        val xirrLeftOutAll = xirrLeftOut + unpricedOpenIds
            .filter { it !in firstPass.skippedInstrumentIds }
            .map { "${instruments[it]?.name ?: "A holding"} left out of XIRR: no current price" }
        val extraction = if (leftOutIds.isEmpty()) {
            Returns.cashFlows(
                events = scopedEvents,
                terminalValue = netWorth?.takeIf { it.signum() > 0 },
                terminalDate = asOf,
                personByAccount = personByAccount,
            )
        } else {
            val countedValue = pricedRows
                .filter { it.instrumentId !in leftOutIds }
                .mapNotNull { it.marketValue }
                .fold(BigDecimal.ZERO, BigDecimal::add)
            Returns.cashFlows(
                events = scopedEvents.filter {
                    it.meta.instrumentId !in leftOutIds
                },
                terminalValue = countedValue.takeIf { it.signum() > 0 },
                terminalDate = asOf,
                personByAccount = personByAccount,
            )
        }
        val xirrResult = Xirr.calculate(extraction.flows) as? XirrResult.Success
        val xirr = xirrResult?.rate

        val mixByLabel = pricedRows.groupBy { AssetMixGroups.labelFor(it.assetClass) }
        val assetMix = AssetMixGroups.groups.mapNotNull { (label, _) ->
            val value = mixByLabel[label]
                ?.mapNotNull { it.marketValue }
                ?.fold(BigDecimal.ZERO, BigDecimal::add)
                ?: return@mapNotNull null
            if (value.signum() == 0 || netWorth == null || netWorth.signum() == 0) {
                null
            } else {
                AssetMixSlice(
                    label = label,
                    marketValue = value,
                    sharePercent = value.multiply(BigDecimal(100))
                        .divide(netWorth, 4, RoundingMode.HALF_UP),
                )
            }
        }.sortedByDescending { it.marketValue }

        // Per-person totals derive from the projector's person
        // scope (replay whole ledger, keep that person's lots),
        // never by partitioning the family merged rows: a merged
        // row's single personId is null when lots are mixed, and
        // partitioning credited those lots to the account owner
        // even when the person-scope projection excluded them.
        // With account-owner attribution the person scopes
        // partition the family replay, so people + unattributed
        // reconcile to the family totals.
        fun summaryFor(
            personId: UUID,
            displayName: String,
            maskedIdentifier: String?,
            personScope: PanScope?,
        ): PersonSummary? {
            val ownProjection = if (personScope != null) {
                HoldingsProjector.project(
                    data.events, asOf = asOf, scope = personScope,
                    context = context,
                )
            } else {
                // Unattributed: family lots with no effective person.
                null
            }
            val ownValued = if (ownProjection != null) {
                Analytics.valueHoldings(
                    ownProjection.holdings, data.prices, instruments,
                ).valuedHoldings
            } else {
                valuation.valuedHoldings.mapNotNull { valued ->
                    val ownLots = valued.holding.lots.filter { it.personId == null }
                    if (ownLots.isEmpty()) return@mapNotNull null
                    val quantity = ownLots.fold(BigDecimal.ZERO) {
                        acc, lot -> acc + lot.quantityRemaining
                    }
                    val knownLots = ownLots.filter { it.totalCostRemaining != null }
                    val knownQty = knownLots.fold(BigDecimal.ZERO) {
                        acc, lot -> acc + lot.quantityRemaining
                    }
                    val investedKnown = knownLots.fold(BigDecimal.ZERO) {
                        acc, lot -> acc + lot.totalCostRemaining!!
                    }.setScale(2, RoundingMode.HALF_UP)
                    val unknownQty = quantity - knownQty
                    val holding = valued.holding.copy(
                        quantity = quantity,
                        investedKnown = investedKnown,
                        knownCostQuantity = knownQty,
                        unknownCostQuantity = unknownQty,
                        totalInvested = if (unknownQty.signum() == 0) {
                            investedKnown
                        } else {
                            null
                        },
                        avgCost = if (unknownQty.signum() == 0 &&
                            quantity.signum() > 0
                        ) {
                            investedKnown.divide(quantity, 8, RoundingMode.HALF_UP)
                        } else {
                            null
                        },
                        lots = ownLots,
                    )
                    valued.copy(
                        holding = holding,
                        marketValue = valued.pricePerUnit?.let {
                            (quantity * it).setScale(2, RoundingMode.HALF_UP)
                        },
                        unrealisedGain = run {
                            val price = valued.pricePerUnit
                            val invested = holding.totalInvested
                            if (price != null && invested != null) {
                                (quantity * price - invested)
                                    .setScale(2, RoundingMode.HALF_UP)
                            } else {
                                null
                            }
                        },
                        dayChange = null,
                    )
                }
            }
            if (personScope == null && ownValued.isEmpty()) return null
            val ownValuation = PortfolioValuation(
                valuedHoldings = ownValued,
                totalMarketValueKnown = ownValued.mapNotNull { it.marketValue }
                    .fold(BigDecimal.ZERO, BigDecimal::add),
                missingPriceCount = ownValued.count { it.marketValue == null },
                totalUnrealisedGain = null,
                dayChange = null,
                assetMix = emptyList(),
                quality = DataQuality.COMPLETE,
            )
            val ownTotals = Overview.portfolioTotals(ownValuation)
            val ownMerged = Overview.mergedByInstrument(ownValuation, instruments)
            return PersonSummary(
                personId = personId,
                displayName = displayName,
                maskedIdentifier = maskedIdentifier,
                netWorth = ownTotals.netWorth,
                invested = ownTotals.invested,
                gain = ownTotals.gain,
                incompleteCount = ownMerged.valuedHoldings.count {
                    it.holding.totalInvested == null || it.marketValue == null ||
                        !it.quality.isComplete
                },
                isUnattributed = personScope == null,
            )
        }
        val personSummaries = data.people
            .filter { scope.includes(it.id) }
            .mapNotNull { person ->
                summaryFor(
                    personId = person.id,
                    displayName = person.displayName,
                    // Masked PAN only — an account/folio
                    // identifier is not a PAN.
                    maskedIdentifier = person.panMasked,
                    personScope = PanScope.PersonScope(person.id),
                )
            } + listOfNotNull(
            // Family scope only: unattributed holdings are a
            // visible bucket, so people + unattributed = family.
            if (scope == PanScope.Family) {
                summaryFor(
                    personId = UNATTRIBUTED_PERSON_ID,
                    displayName = "Unattributed",
                    maskedIdentifier = null,
                    personScope = null,
                )
            } else {
                null
            },
        )

        // Day change over exactly the holdings with a previous price
        // (core valuation, Chavanni day-change summary): holdings
        // without one neither hide nor dilute the known change; they
        // are flagged via quality/incompleteCount instead.
        val dayChangeAmount = merged.dayChange?.amount
        val dayChangePercent = merged.dayChange?.percent

        var quality = merged.quality
        if (rows.any { it.invested == null }) {
            quality = quality.with(QualityReason.UNKNOWN_COST)
        }
        if (firstPass.skippedUnknownCount > 0) {
            quality = quality.with(QualityReason.UNKNOWN_DATE)
        }

        return PortfolioSnapshot(
            asOf = asOf,
            netWorth = netWorth,
            invested = invested,
            gain = gain,
            gainPercent = gainPercent,
            xirr = xirr,
            // Report the first pass: the second pass has already
            // excluded the skipped instruments, so it reports none.
            xirrSkippedCount = firstPass.skippedUnknownCount,
            xirrAnnualised = xirrResult?.annualised ?: true,
            xirrLeftOut = xirrLeftOutAll,
            assetMix = assetMix,
            holdings = rows,
            accountRows = accountRows,
            costUnknownCount = totals.costUnknownCount,
            costUnknownValue = totals.costUnknownValue,
            people = personSummaries,
            dayChangeAmount = dayChangeAmount,
            dayChangePercent = dayChangePercent,
            missingPriceCount = merged.missingPriceCount,
            incompleteCount = rows.count { it.isIncomplete },
            quality = quality,
            isSample = data.isSample,
        )
    }
}
