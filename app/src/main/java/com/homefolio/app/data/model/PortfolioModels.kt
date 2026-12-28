package com.homefolio.app.data.model

import com.homefolio.ledger.Analytics
import com.homefolio.ledger.DatedPrice
import com.homefolio.ledger.HoldingsProjector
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
    /** Sum over this person's priced holdings. */
    val netWorth: BigDecimal,
    /** Sum over this person's known-cost holdings. */
    val invested: BigDecimal,
    /** Null when any priced holding of this person has unknown cost. */
    val gain: BigDecimal?,
    val incompleteCount: Int,
)

data class PortfolioSnapshot(
    val asOf: LocalDate,
    /** Known net worth: sum of priced holdings. See [quality]/[incompleteCount]. */
    val netWorth: BigDecimal,
    /** Known invested: sum over known-cost holdings. */
    val invested: BigDecimal,
    /** Null when a priced holding has unknown cost (never understated). */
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
    /** Market value descending; unpriced (incomplete) holdings last. */
    val holdings: List<HoldingRow>,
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

        val projection = HoldingsProjector.project(
            data.events, asOf = asOf, scope = scope,
            wholeUnitInstrumentIds = data.instruments
                .filter { it.assetClass == AssetClass.EQUITY || it.assetClass == AssetClass.SGB }
                .map { it.id }.toSet(),
        )
        val valuation = Analytics.valueHoldings(projection.holdings, data.prices, instruments)

        val rows = valuation.valuedHoldings.map { valued ->
            val holding = valued.holding
            val instrument = instruments[holding.key.instrumentId]
            val account = accounts[holding.key.accountId]
            val personId = holding.key.personId ?: account?.personId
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
            HoldingRow(
                instrumentId = holding.key.instrumentId,
                accountId = holding.key.accountId,
                personId = personId,
                name = instrument?.name ?: UNKNOWN_DISPLAY,
                assetClass = instrument?.assetClass ?: AssetClass.OTHER,
                accountLabel = account?.label,
                personName = personId?.let { people[it]?.displayName },
                maskedIdentifier = account?.identifierMasked,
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
            )
        }.sortedWith(
            compareBy<HoldingRow> { it.marketValue == null }
                .thenByDescending { it.marketValue ?: BigDecimal.ZERO }
                .thenBy { it.name },
        )

        val netWorth = valuation.totalMarketValueKnown
        val invested = rows.mapNotNull { it.invested }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        // Gain is only stated when every priced holding has a known cost;
        // an unpriced incomplete holding is excluded from both sides and
        // flagged via quality/incompleteCount instead of distorting gain.
        val pricedRows = rows.filter { it.marketValue != null }
        val gain = if (pricedRows.all { it.gain != null }) {
            pricedRows.mapNotNull { it.gain }.fold(BigDecimal.ZERO, BigDecimal::add)
        } else {
            null
        }
        val pricedInvested = pricedRows.mapNotNull { it.invested }
            .fold(BigDecimal.ZERO, BigDecimal::add)
        val gainPercent = if (gain != null && pricedInvested.signum() != 0) {
            gain.multiply(BigDecimal(100)).divide(pricedInvested, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        val scopedEvents = data.events.filter { scope.includes(it.meta.personId) }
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
                terminalValue = netWorth.takeIf { it.signum() > 0 },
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
            if (value.signum() == 0 || netWorth.signum() == 0) {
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

        val personSummaries = data.people
            .filter { scope.includes(it.id) }
            .map { person ->
                val own = rows.filter { it.personId == person.id }
                val ownPriced = own.filter { it.marketValue != null }
                PersonSummary(
                    personId = person.id,
                    displayName = person.displayName,
                    maskedIdentifier = data.accounts
                        .firstOrNull { it.personId == person.id && it.identifierMasked != null }
                        ?.identifierMasked,
                    netWorth = ownPriced.mapNotNull { it.marketValue }
                        .fold(BigDecimal.ZERO, BigDecimal::add),
                    invested = own.mapNotNull { it.invested }
                        .fold(BigDecimal.ZERO, BigDecimal::add),
                    gain = if (ownPriced.all { it.gain != null }) {
                        ownPriced.mapNotNull { it.gain }
                            .fold(BigDecimal.ZERO, BigDecimal::add)
                    } else {
                        null
                    },
                    incompleteCount = own.count { it.isIncomplete },
                )
            }

        // Day change over exactly the holdings with a previous price
        // (core valuation, Chavanni day-change summary): holdings
        // without one neither hide nor dilute the known change; they
        // are flagged via quality/incompleteCount instead.
        val dayChangeAmount = valuation.dayChange?.amount
        val dayChangePercent = valuation.dayChange?.percent

        var quality = valuation.quality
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
            people = personSummaries,
            dayChangeAmount = dayChangeAmount,
            dayChangePercent = dayChangePercent,
            missingPriceCount = valuation.missingPriceCount,
            incompleteCount = rows.count { it.isIncomplete },
            quality = quality,
            isSample = data.isSample,
        )
    }
}
