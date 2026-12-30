package com.homefolio.app.feature.datahealth

import com.homefolio.app.data.feeds.SourceMatchStats
import com.homefolio.app.data.feeds.lastRunBySource
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.RequestOutcome
import com.homefolio.app.feature.healthdepth.AccountLabels
import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.app.feature.healthdepth.InstrumentDepth
import com.homefolio.app.feature.healthdepth.PeopleDepth
import com.homefolio.app.feature.healthdepth.Reconcile
import com.homefolio.app.feature.healthdepth.Staleness
import com.homefolio.ledger.Holding
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Data Health centre: pure logic (no Android, no Compose, no I/O).
 *
 * Aggregates everything that makes a total, gain or tax figure less than
 * exact into grouped, tappable items: unknown purchase cost, unknown
 * purchase date, missing price, stale price, mutual funds with no tax
 * classification, possible duplicate entries and missing identifiers.
 * This is the screen behind the Summary quality row (feature-gap §1:
 * "Quality screen aggregating missing price/cost, stale, mismatch").
 *
 * Locked rules inherited from the rest of the app:
 * - unknown cost/date/price is `null`, never zero — an item here is the
 *   honest alternative to silently counting it as ₹0;
 * - nothing is guessed: a mutual fund with no recorded tax classification
 *   is listed as unclassified, not assumed equity-oriented or specified;
 * - a duplicate is only ever "possible" — two identical SIP instalments
 *   on one day are legitimate, so the item asks, it never deletes.
 *
 * Crash-safety: every lookup tolerates a missing instrument/account/
 * person row (falls back to a plain label), blank identifier strings
 * count as missing, and no division or force-unwrap happens anywhere.
 */

/** One review group. Declaration order is display order. */
enum class DataHealthKind(
    val title: String,
    /** One plain sentence under the group heading. Sentence case. */
    val explanation: String,
) {
    UNKNOWN_COST(
        title = "Purchase cost unknown",
        explanation = "Gain and tax leave these out. They are never counted as ₹0.",
    ),
    UNKNOWN_DATE(
        title = "Purchase date unknown",
        explanation = "Holding period and tax term cannot be worked out without a date.",
    ),
    MISSING_PRICE(
        title = "No current price",
        explanation = "These holdings are left out of net worth until a price is known.",
    ),
    STALE_PRICE(
        title = "Price may be stale",
        explanation = "The value uses the last known price. Refresh prices to update it.",
    ),
    UNCLASSIFIED_MF_TAX(
        title = "Fund tax class not confirmed",
        explanation = "Tax treats these as other mutual funds until the fund " +
            "category is confirmed.",
    ),
    POSSIBLE_DUPLICATE(
        title = "Possible duplicates",
        explanation = "Entries that look the same twice. Check before removing " +
            "anything — identical instalments can be genuine.",
    ),
    MISSING_IDENTIFIER(
        title = "Missing identifiers",
        explanation = "Without an ISIN, scheme code or symbol, prices and " +
            "statements cannot be matched reliably.",
    ),
    OVERSOLD(
        title = "Sold more than held",
        explanation = "A sale is larger than the units bought on or before " +
            "its date, so its gain cannot be worked out.",
    ),
    SALE_PROCEEDS_UNKNOWN(
        title = "Sale proceeds unknown",
        explanation = "A sale has no price, so realised gain and tax " +
            "leave it out. It is never counted as ₹0.",
    ),
    BALANCE_STALE(
        title = "Balance may be out of date",
        explanation = "EPF, PPF, NPS, deposit and SGB balances age: past " +
            "maturity, or no interest or update in over a year, the " +
            "shown balance may be understated.",
    ),
    STATEMENT_STALE(
        title = "Statement due",
        explanation = "A statement source has not been imported within " +
            "its limit, so holdings cannot be reconciled against it.",
    ),
    POSSIBLE_DOUBLE_COUNT(
        title = "Possible double count",
        explanation = "The same shares may be counted in two accounts — " +
            "broker trades plus a depository snapshot of the same units.",
    ),
    ISIN_LINK_SUGGESTION(
        title = "Possible same holding twice",
        explanation = "Two holdings look like the same instrument, one " +
            "with an ISIN and one without. Linking is suggested, never " +
            "done automatically.",
    ),
    OWNER_MISMATCH(
        title = "Account owner mismatch",
        explanation = "Entries sit under a different person than the " +
            "account owner, so per-person totals and tax scope disagree.",
    ),
    PEOPLE_SUGGESTION(
        title = "People and joint accounts",
        explanation = "Possible duplicate people, masked-PAN collisions " +
            "and possible joint accounts. Suggestions only — nothing " +
            "is merged automatically.",
    ),
    OTHER_INCOMPLETE(
        title = "Other incomplete holdings",
        explanation = "Something in the ledger needs a closer look before " +
            "these figures are exact.",
    ),
}

/** Where tapping an item should go. The screen maps these to callbacks. */
sealed interface DataHealthTarget {
    /** Holding detail, using the same "instrumentId|accountId" identity
     *  as [com.homefolio.app.ui.state.HomefolioStateHolder.holdingId]. */
    data class Holding(val holdingId: String) : DataHealthTarget

    /** Settings, where people and accounts (and their masked
     *  identifiers) are edited. */
    data object AccountSettings : DataHealthTarget

    /** Holdings list — the fallback when the entry belongs to a holding
     *  that is no longer open, so detail would have nothing to show. */
    data object HoldingsList : DataHealthTarget
}

data class DataHealthItem(
    /** Stable, unique within a report; safe as a lazy-list key. */
    val id: String,
    val kind: DataHealthKind,
    /** Holding or account name. Never a raw identifier. */
    val title: String,
    /** "Person · account · ••••••4821" style context, masked only. */
    val context: String?,
    /** Plain-words detail. Carries no amounts, so it is safe to show
     *  while amounts are hidden. */
    val detail: String,
    /** Where the fix happens, in plain words. */
    val fixHint: String,
    val target: DataHealthTarget,
    val instrumentId: UUID? = null,
    val accountId: UUID? = null,
    /** Effective (account-owner-first) person this item belongs
     *  to, so affected-line counting never crosses person lines
     *  sharing an instrument+account. Null = account/family-wide. */
    val personId: UUID? = null,
    /** Extra accounts an item spans (double-count pairs). */
    val accountIds: List<UUID> = emptyList(),
    /** Quantity affected (unknown-cost units, duplicate quantity).
     *  An amount for privacy purposes: mask it when amounts are hidden. */
    val quantityAffected: BigDecimal? = null,
    val quantityTotal: BigDecimal? = null,
    /** Price date for stale items; null when the price has no date. */
    val priceAsOf: LocalDate? = null,
    /** Entry date for duplicate clusters; null when unknown. */
    val eventDate: LocalDate? = null,
    /** Entries in a duplicate cluster. */
    val entryCount: Int? = null,
    /**
     * Market value of the holding line this item affects, when a usable
     * price is known. Null = value unknown (never ₹0); groups with any
     * unknown affected value sort after fully-known groups in the
     * web "what to fix first" ordering.
     */
    val affectedValue: BigDecimal? = null,
    /**
     * ISIN-link suggestion only: the instrument that already
     * carries the ISIN, and that ISIN. The screen renders the
     * confirm flow from these; linking happens only on the
     * user's explicit confirm, never automatically.
     */
    val linkInstrumentId: UUID? = null,
    val linkIsin: String? = null,
    val linkInstrumentName: String? = null,
)

data class DataHealthGroup(
    val kind: DataHealthKind,
    val items: List<DataHealthItem>,
) {
    val count: Int get() = items.size

    /** Sum of known affected values; null when none is known. */
    val affectedValue: BigDecimal?
        get() = items.mapNotNull { it.affectedValue }
            .takeIf { it.isNotEmpty() }
            ?.fold(BigDecimal.ZERO, BigDecimal::add)

    /** True when some item's affected value is unknown. */
    val hasUnknownAffectedValue: Boolean
        get() = items.any { it.affectedValue == null }
}

data class DataHealthReport(
    val asOf: LocalDate,
    /** Non-empty groups only, in [DataHealthKind] order. */
    val groups: List<DataHealthGroup>,
    /** Open holdings checked in this scope. */
    val holdingsChecked: Int,
    /** Distinct open holdings with at least one item. */
    val holdingsAffected: Int,
    /**
     * Holding lines whose invested, value or gain cannot be stated
     * in full: unknown cost, unknown date, missing price, oversold,
     * sale proceeds unknown, or another incomplete quality reason.
     * Oversold/proceeds lines count even when the sale closed the
     * line. Tax-class, identifier, stale-price and duplicate items
     * alone do not make a holding incomplete.
     */
    val incompleteHoldings: Int,
    val isSample: Boolean,
    /**
     * Completeness (web Quality card): priced value whose holding line
     * is complete (known cost and dates, usable price, no incomplete
     * quality reason), over all priced value. Null when nothing is
     * priced — there is no completeness percentage then, never 0%.
     * Unpriced holdings are counted separately; their value is unknown.
     */
    val completeValue: BigDecimal? = null,
    val pricedValue: BigDecimal? = null,
    val pricedHoldings: Int = 0,
    val unpricedHoldings: Int = 0,
    /** Distinct accounts / statement sources checked, for the counts line. */
    val accountsChecked: Int = 0,
    val statementSourcesChecked: Int = 0,
) {
    /** Complete share of priced value, percent points; null if unpriced. */
    val completenessPct: BigDecimal?
        get() {
            val priced = pricedValue ?: return null
            val complete = completeValue ?: return null
            if (priced.signum() <= 0) return null
            return complete.multiply(BigDecimal(100))
                .divide(priced, 1, java.math.RoundingMode.HALF_UP)
        }

    val totalItems: Int get() = groups.sumOf { it.count }
    val isAllClear: Boolean get() = totalItems == 0

    fun countOf(kind: DataHealthKind): Int =
        groups.firstOrNull { it.kind == kind }?.count ?: 0
}

/** Why a price source cannot fetch right now, if it cannot. */
enum class SourceBlock {
    /** Overall consent not granted. */
    NO_CONSENT,

    /** Consent granted, this source switched off. */
    SWITCHED_OFF,
}

/**
 * One price source's health: last recorded attempt and outcome
 * (persisted request log), matched/unmatched from the last
 * refresh pass this session (null when no pass has run here —
 * unknown, never 0), and whether consent currently blocks it.
 */
data class SourceHealthRow(
    val source: FeedSource,
    val lastAttempt: Instant?,
    val lastOutcome: RequestOutcome?,
    val httpStatus: Int?,
    val matched: Int?,
    val unmatched: Int?,
    val block: SourceBlock?,
)

/**
 * Build [SourceHealthRow]s from the request log (via
 * [lastRunBySource]), current consent and the last pass's
 * per-source stats. Sources never attempted, off by default and
 * not switched on (NPS, equity metadata) are omitted until they
 * are enabled or attempted; default sources always show, so a
 * consent-blocked source reads blocked instead of disappearing.
 */
fun sourceHealthRows(
    requestLog: List<RequestLogEntry>,
    consent: FeedConsent,
    lastPassStats: Map<FeedSource, SourceMatchStats> = emptyMap(),
): List<SourceHealthRow> {
    val lastRun = lastRunBySource(requestLog)
    return FeedSource.entries.mapNotNull { source ->
        val entry = lastRun[source]
        val stats = lastPassStats[source]
        if (entry == null && stats == null &&
            !source.enabledByDefaultAfterConsent &&
            !consent.isEnabled(source)
        ) {
            return@mapNotNull null
        }
        SourceHealthRow(
            source = source,
            lastAttempt = entry?.timestamp,
            lastOutcome = entry?.outcome,
            httpStatus = entry?.httpStatus,
            matched = stats?.matched,
            unmatched = stats?.unmatched,
            block = when {
                consent.state != ConsentState.GRANTED ->
                    SourceBlock.NO_CONSENT
                !consent.isEnabled(source) -> SourceBlock.SWITCHED_OFF
                else -> null
            },
        )
    }
}

object DataHealth {

    /**
     * A price older than this many calendar days is stale. Matches the
     * feeds staleness policy (fresh within 2 days; weekends and holidays
     * make a 1–2 day old price normal).
     */
    const val DEFAULT_STALE_AFTER_DAYS: Long = 2

    /**
     * Compute the report for [data] in [scope].
     *
     * @param asOf projection date — pass the same date the snapshot uses
     *   (`state.asOf`) so health, holdings and detail agree.
     * @param today date staleness is measured against; defaults to
     *   [asOf]. The screen passes the real IST date for live data (and
     *   [asOf] for sample data, whose prices are pinned to it).
     * @param taxClassifiedInstrumentIds instruments whose mutual-fund
     *   tax class (equity-oriented / specified / other) has been
     *   confirmed. There is no classification store yet (feature-gap
     *   §5: every MF currently maps to MF_OTHER), so the default empty
     *   set honestly lists every open mutual fund; the tax stream can
     *   pass the confirmed set here when it lands, with no UI change.
     * @param staleAfterDays price age beyond which a price is stale.
     */
    fun compute(
        data: PortfolioData,
        asOf: LocalDate,
        scope: PanScope = PanScope.Family,
        today: LocalDate = asOf,
        taxClassifiedInstrumentIds: Set<UUID> = emptySet(),
        staleAfterDays: Long = DEFAULT_STALE_AFTER_DAYS,
        /**
         * Latest import per statement source, for statement-due items.
         * Empty (the default) means the caller has no import history to
         * judge from, so no statement item is invented.
         */
        statementFacts: List<Alerts.StatementFact> = emptyList(),
        /** Settings freshness overrides for statement-due limits. */
        thresholds: com.homefolio.app.feature.healthdepth.FreshnessThresholds =
            com.homefolio.app.feature.healthdepth.FreshnessThresholds.DEFAULTS,
    ): DataHealthReport {
        val instruments = data.instrumentsById
        val accounts = data.accountsById
        val people = data.peopleById

        val projection = HoldingsProjector.project(
            data.events, asOf = asOf, scope = scope,
            context = data.projectionContext(),
        )
        val holdings = projection.holdings

        fun instrumentOf(holding: Holding): Instrument? =
            instruments[holding.key.instrumentId]

        fun titleOf(holding: Holding): String =
            instrumentOf(holding)?.name?.takeIf { it.isNotBlank() } ?: "Unknown holding"

        fun contextOf(holding: Holding): String? {
            val account = accounts[holding.key.accountId]
            // Owner-first, like every total (ProjectionContext).
            val personId = account?.personId ?: holding.key.personId
            return listOfNotNull(
                personId?.let { people[it]?.displayName?.takeIf { name -> name.isNotBlank() } },
                account?.label?.takeIf { it.isNotBlank() },
                account?.identifierMasked?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").takeIf { it.isNotEmpty() }
        }

        fun holdingIdOf(holding: Holding): String =
            "${holding.key.instrumentId}|${holding.key.accountId}"

        fun item(
            kind: DataHealthKind,
            holding: Holding,
            detail: String,
            fixHint: String,
            quantityAffected: BigDecimal? = null,
            quantityTotal: BigDecimal? = null,
            priceAsOf: LocalDate? = null,
        ): DataHealthItem = DataHealthItem(
            id = "${kind.name}:${holdingIdOf(holding)}:${holding.key.personId}",
            kind = kind,
            title = titleOf(holding),
            context = contextOf(holding),
            detail = detail,
            fixHint = fixHint,
            target = DataHealthTarget.Holding(holdingIdOf(holding)),
            instrumentId = holding.key.instrumentId,
            accountId = holding.key.accountId,
            personId = accounts[holding.key.accountId]?.personId
                ?: holding.key.personId,
            quantityAffected = quantityAffected,
            quantityTotal = quantityTotal,
            priceAsOf = priceAsOf,
            affectedValue = data.prices[holding.key.instrumentId]
                ?.takeIf { it.pricePerUnit.signum() > 0 }
                ?.let { it.pricePerUnit.multiply(holding.quantity) },
        )

        val items = mutableListOf<DataHealthItem>()
        val affectedKeys = mutableSetOf<String>()
        val incompleteKeys = mutableSetOf<String>()

        fun add(healthItem: DataHealthItem, holding: Holding, incomplete: Boolean) {
            items += healthItem
            val key = holdingIdOf(holding) + "|" + holding.key.personId
            affectedKeys += key
            if (incomplete) incompleteKeys += key
        }

        for (holding in holdings) {
            val instrument = instrumentOf(holding)
            val assetClass = instrument?.assetClass ?: AssetClass.OTHER

            // Unknown purchase cost: some open quantity has no cost.
            if (holding.unknownCostQuantity.signum() > 0) {
                add(
                    item(
                        kind = DataHealthKind.UNKNOWN_COST,
                        holding = holding,
                        detail = if (holding.knownCostQuantity.signum() > 0) {
                            "Part of this holding has no purchase cost, so its " +
                                "invested amount and gain are shown as —."
                        } else {
                            "This holding has no purchase cost, so its invested " +
                                "amount and gain are shown as —."
                        },
                        fixHint = "Open the holding and edit the entry to add its cost.",
                        quantityAffected = holding.unknownCostQuantity,
                        quantityTotal = holding.quantity,
                    ),
                    holding,
                    incomplete = true,
                )
            }

            // Unknown purchase date: an open lot has no acquisition date.
            val undatedLots = holding.lots.count { it.acquiredDate == null }
            if (undatedLots > 0) {
                add(
                    item(
                        kind = DataHealthKind.UNKNOWN_DATE,
                        holding = holding,
                        detail = if (undatedLots == 1) {
                            "One lot has no purchase date."
                        } else {
                            "$undatedLots lots have no purchase date."
                        },
                        fixHint = "Open the holding and edit the entry to add its date.",
                    ),
                    holding,
                    incomplete = true,
                )
            }

            // Price: missing, unusable, undated, future-dated or stale.
            val quote = data.prices[holding.key.instrumentId]
            when {
                quote == null || quote.pricePerUnit.signum() <= 0 -> add(
                    item(
                        kind = DataHealthKind.MISSING_PRICE,
                        holding = holding,
                        detail = "No usable price is known, so this holding is " +
                            "left out of net worth.",
                        fixHint = "Refresh prices from Summary, or check the " +
                            "identifier below so the price can be matched.",
                    ),
                    holding,
                    incomplete = true,
                )

                quote.asOfDate == null -> add(
                    item(
                        kind = DataHealthKind.STALE_PRICE,
                        holding = holding,
                        detail = "The price has no date, so its age is unknown.",
                        fixHint = "Refresh prices from Summary.",
                    ),
                    holding,
                    incomplete = false,
                )

                else -> {
                    val ageDays = ChronoUnit.DAYS.between(quote.asOfDate, today)
                    if (ageDays < 0 || ageDays > staleAfterDays) {
                        add(
                            item(
                                kind = DataHealthKind.STALE_PRICE,
                                holding = holding,
                                detail = when {
                                    ageDays < 0 ->
                                        "The price is dated in the future, so it " +
                                            "may be wrong."
                                    ageDays > 7 ->
                                        "The price is $ageDays days old, too old " +
                                            "to treat as current."
                                    else ->
                                        "The price is $ageDays days old."
                                },
                                fixHint = "Refresh prices from Summary.",
                                priceAsOf = quote.asOfDate,
                            ),
                            holding,
                            incomplete = false,
                        )
                    }
                }
            }

            // Mutual fund with no confirmed tax classification.
            if (assetClass == AssetClass.MUTUAL_FUND &&
                holding.key.instrumentId !in taxClassifiedInstrumentIds
            ) {
                add(
                    item(
                        kind = DataHealthKind.UNCLASSIFIED_MF_TAX,
                        holding = holding,
                        detail = "Whether this fund is equity-oriented, " +
                            "specified or other is not confirmed, so tax " +
                            "uses the other-fund treatment.",
                        fixHint = "Open the holding and confirm its fund tax " +
                            "class under Tax.",
                    ),
                    holding,
                    incomplete = false,
                )
            }

            // Missing market identifier, where one is expected. NPS, EPF,
            // PPF, deposits and cash are identified by account, not by a
            // market code, so they are not listed here.
            val identifierMissing = when (assetClass) {
                AssetClass.MUTUAL_FUND ->
                    instrument?.isin.isNullOrBlank() && instrument?.schemeCode.isNullOrBlank()
                AssetClass.EQUITY, AssetClass.SGB ->
                    instrument?.isin.isNullOrBlank() && instrument?.symbol.isNullOrBlank()
                else -> false
            }
            if (identifierMissing) {
                add(
                    item(
                        kind = DataHealthKind.MISSING_IDENTIFIER,
                        holding = holding,
                        detail = when (assetClass) {
                            AssetClass.MUTUAL_FUND ->
                                "No ISIN or scheme code is recorded for this fund."
                            else ->
                                "No ISIN or exchange symbol is recorded for " +
                                    "this holding."
                        },
                        fixHint = "Re-import a statement that carries the " +
                            "identifier, or check the holding name matches it.",
                    ),
                    holding,
                    incomplete = false,
                )
            }

            // Anything else the projection flagged as incomplete and the
            // groups above do not already explain.
            val otherReasons = holding.quality.reasons - setOf(
                QualityReason.UNKNOWN_COST,
                QualityReason.UNKNOWN_DATE,
                QualityReason.MISSING_PRICE,
                QualityReason.STALE_PRICE,
                QualityReason.DUPLICATE_SUSPECTED,
                QualityReason.MANUAL_ENTRY,
            )
            if (otherReasons.isNotEmpty()) {
                add(
                    item(
                        kind = DataHealthKind.OTHER_INCOMPLETE,
                        holding = holding,
                        detail = otherReasons
                            .sortedBy { it.name }
                            .joinToString(", ") { reason ->
                                when (reason) {
                                    QualityReason.OVERSOLD ->
                                        "more was sold than the ledger holds"
                                    QualityReason.UNRECONCILED ->
                                        "not reconciled with a statement"
                                    QualityReason.CORPORATE_ACTION_UNAPPLIED ->
                                        "a split or bonus has not been applied"
                                    else -> "details need checking"
                                }
                            }
                            .replaceFirstChar { it.uppercase() } + ".",
                        fixHint = "Open the holding and check its lots and events.",
                    ),
                    holding,
                    incomplete = true,
                )
            }
        }

        // Accounts holding open positions but carrying no masked
        // identifier: statements cannot be matched to them reliably.
        val openAccountIds = holdings.map { it.key.accountId }.toSet()
        for (accountId in openAccountIds) {
            val account = accounts[accountId] ?: continue
            if (!account.identifierMasked.isNullOrBlank()) continue
            val owner = people[account.personId]?.displayName
                ?.takeIf { it.isNotBlank() }
            items += DataHealthItem(
                id = "${DataHealthKind.MISSING_IDENTIFIER.name}:account:$accountId",
                kind = DataHealthKind.MISSING_IDENTIFIER,
                title = account.label.takeIf { it.isNotBlank() } ?: "Unknown account",
                context = owner,
                detail = "No masked folio or account identifier is recorded " +
                    "for this account.",
                fixHint = "Add the masked identifier in Settings, under Accounts.",
                target = DataHealthTarget.AccountSettings,
                accountId = accountId,
            )
        }

        // Possible duplicates among effective (non-reversed, in-scope,
        // reached) entries BEFORE the projector's dedup: appliedEvents
        // has already collapsed a repeated dedup identity to one entry,
        // so signal 1 could never fire on it. The projector still
        // prevents double-counting; this list only surfaces the clash.
        val reversedIds = data.events.filterIsInstance<Reversal>()
            .filter { it.meta.businessDate == null || !it.meta.businessDate!!.isAfter(asOf) }
            .map { it.reversesEventId }.toSet()
        val context = data.projectionContext()
        val effectiveEvents = data.events.filter { event ->
            event !is Reversal &&
                event.id !in reversedIds &&
                scope.includes(context.effectivePersonId(event)) &&
                (event.meta.businessDate == null ||
                    !event.meta.businessDate!!.isAfter(asOf))
        }
        items += duplicateItems(
            events = effectiveEvents,
            holdings = holdings,
            titleOf = { instrumentId ->
                instruments[instrumentId]?.name?.takeIf { it.isNotBlank() }
                    ?: "Unknown holding"
            },
            contextOf = { event ->
                val account = accounts[event.meta.accountId]
                val personId = account?.personId ?: event.meta.personId
                listOfNotNull(
                    personId?.let {
                        people[it]?.displayName?.takeIf { name -> name.isNotBlank() }
                    },
                    account?.label?.takeIf { it.isNotBlank() },
                    account?.identifierMasked?.takeIf { it.isNotBlank() },
                ).joinToString(" · ").takeIf { it.isNotEmpty() }
            },
            markAffected = { holding ->
                affectedKeys += holdingIdOf(holding) + "|" + holding.key.personId
            },
            effectivePersonId = { event ->
                context.effectivePersonId(event)
            },
        )

        // ---- Stream E depth signals (Chavanni data_health parity) ----
        fun holdingTargetFor(instrumentId: UUID, accountId: UUID): DataHealthTarget =
            if (holdings.any {
                    it.key.instrumentId == instrumentId && it.key.accountId == accountId
                }
            ) {
                DataHealthTarget.Holding("$instrumentId|$accountId")
            } else {
                DataHealthTarget.HoldingsList
            }

        // Oversold / unmatched disposals from the projection itself.
        for (issue in projection.issues) {
            if (issue.reason != QualityReason.OVERSOLD) continue
            val event = effectiveEvents.firstOrNull { it.id == issue.eventId }
                ?: continue
            items += DataHealthItem(
                id = "${DataHealthKind.OVERSOLD.name}:${event.id}",
                kind = DataHealthKind.OVERSOLD,
                title = instruments[event.meta.instrumentId]?.name
                    ?.takeIf { it.isNotBlank() } ?: "Unknown holding",
                context = accounts[event.meta.accountId]?.let { account ->
                    AccountLabels.label(
                        account.institution ?: account.label,
                        account.identifierMasked,
                        account.type,
                    )
                },
                detail = "A sale is larger than the units held on or " +
                    "before its date, so part of it has no lots to match.",
                fixHint = "Open the holding and check for a missing " +
                    "purchase, bonus or transfer in before the sale.",
                target = holdingTargetFor(
                    event.meta.instrumentId, event.meta.accountId,
                ),
                instrumentId = event.meta.instrumentId,
                accountId = event.meta.accountId,
                personId = context.effectivePersonId(event),
                eventDate = event.meta.businessDate,
            )
            // Oversold counts incomplete for its line, like
            // unknown cost: gain/tax cannot be stated. Counted
            // even when the oversell closed the line (no open
            // holding remains to attach it to).
            incompleteKeys += "${event.meta.instrumentId}|" +
                "${event.meta.accountId}|" +
                context.effectivePersonId(event)
        }

        // Sales with unknown proceeds (disposal reasons are about the
        // sale itself; a held lot never adds to them).
        val proceedsUnknown = projection.realizedGains
            .filter { it.proceeds == null }
            .groupBy {
                Triple(it.key.instrumentId, it.key.accountId, it.key.personId)
            }
        for ((key, gains) in proceedsUnknown) {
            val (instrumentId, accountId, gainPersonId) = key
            items += DataHealthItem(
                id = "${DataHealthKind.SALE_PROCEEDS_UNKNOWN.name}:" +
                    "$instrumentId|$accountId|$gainPersonId",
                kind = DataHealthKind.SALE_PROCEEDS_UNKNOWN,
                title = instruments[instrumentId]?.name
                    ?.takeIf { it.isNotBlank() } ?: "Unknown holding",
                context = accounts[accountId]?.label,
                detail = if (gains.size == 1) {
                    "One sale has no proceeds recorded."
                } else {
                    "${gains.size} sales have no proceeds recorded."
                },
                fixHint = "Open the holding and edit the sale to add " +
                    "its proceeds, or import the tradebook that has them.",
                target = holdingTargetFor(instrumentId, accountId),
                instrumentId = instrumentId,
                accountId = accountId,
                personId = gainPersonId,
                entryCount = gains.size,
            )
            // Unknown proceeds: realised gain/tax incomplete for
            // this line, open or since closed.
            incompleteKeys += "$instrumentId|$accountId|$gainPersonId"
        }

        // Balance-age for snapshot classes + SGB past maturity. The
        // price/balance date is the snapshot date; FD terms encoded in
        // the instrument name ("· matures yyyy-MM-dd") are honoured.
        val maturityInName = Regex("""matures (\d{4}-\d{2}-\d{2})""")
        for (holding in holdings) {
            val instrument = instrumentOf(holding) ?: continue
            val quote = data.prices[holding.key.instrumentId]
            val snapshotDate = quote?.asOfDate
            val reason: String? = when (instrument.assetClass) {
                AssetClass.FIXED_DEPOSIT -> InstrumentDepth.fdStaleReason(
                    asOf = today,
                    maturityDate = maturityInName.find(instrument.name)
                        ?.groupValues?.get(1)
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                    lastInterestOrSnapshot = effectiveEvents
                        .filter {
                            it.meta.instrumentId == instrument.id &&
                                it.meta.accountId == holding.key.accountId &&
                                it is Interest
                        }
                        .mapNotNull { it.meta.businessDate }
                        .maxOrNull() ?: snapshotDate,
                    firstContribution = holding.lots
                        .mapNotNull { it.acquiredDate }.minOrNull(),
                )
                AssetClass.EPF, AssetClass.PPF, AssetClass.NPS,
                AssetClass.CASH,
                -> snapshotDate?.takeIf {
                    ChronoUnit.DAYS.between(it, today) >= InstrumentDepth.FD_STALE_DAYS
                }?.let {
                    "This balance is from $it, over a year ago. Update " +
                        "it so net worth and gains stay honest."
                }
                AssetClass.SGB -> com.homefolio.tax.SgbTranches
                    .lookup(instrument.isin, instrument.symbol)
                    ?.takeIf { it.maturityDate.isBefore(today) }
                    ?.let {
                        "This Sovereign Gold Bond matured on " +
                            "${it.maturityDate} but still shows an open " +
                            "balance. Record the redemption when it is paid."
                    }
                else -> null
            }
            if (reason != null) {
                add(
                    item(
                        kind = DataHealthKind.BALANCE_STALE,
                        holding = holding,
                        detail = reason,
                        fixHint = "Open the holding and record interest, " +
                            "a contribution, or an updated balance.",
                        priceAsOf = snapshotDate,
                    ),
                    holding,
                    incomplete = false,
                )
            }
        }

        // Statement due / coverage gaps, when import history is known.
        for (fact in statementFacts) {
            val limit = Staleness.statementLimitDays(
                fact.sourceKind, thresholds,
            ) ?: continue
            val label = Staleness.sourceLabel(fact.sourceKind)
            val latest = fact.latestImportDate
            val age = latest?.let { ChronoUnit.DAYS.between(it, today) }
            if (latest == null || (age != null && age > limit)) {
                items += DataHealthItem(
                    id = "${DataHealthKind.STATEMENT_STALE.name}:${fact.sourceKind}",
                    kind = DataHealthKind.STATEMENT_STALE,
                    title = label,
                    context = null,
                    detail = if (latest == null) {
                        "No import from this source is recorded."
                    } else {
                        "The latest import is $age days old (limit $limit days)."
                    },
                    fixHint = "Import a fresh statement from Inbox.",
                    target = DataHealthTarget.HoldingsList,
                    eventDate = latest,
                )
            }
            for (gap in Staleness.coverageGaps(fact.coverage)) {
                items += DataHealthItem(
                    id = "${DataHealthKind.STATEMENT_STALE.name}:gap:" +
                        "${fact.sourceKind}:${gap.start}",
                    kind = DataHealthKind.STATEMENT_STALE,
                    title = label,
                    context = null,
                    detail = "No coverage from ${gap.start} to ${gap.end} " +
                        "(${gap.days} days); transactions then may be missing.",
                    fixHint = "Import a statement covering that window.",
                    target = DataHealthTarget.HoldingsList,
                    eventDate = gap.start,
                )
            }
        }

        // Possible broker-vs-depository double counts (report only).
        for (found in Reconcile.possibleDoubleCounts(
            holdings = holdings.map {
                Triple(it.key.accountId, it.key.instrumentId, it.quantity)
            },
            accountsById = accounts,
            instrumentNames = instruments.mapValues { it.value.name },
            events = effectiveEvents,
        )) {
            items += DataHealthItem(
                id = "${DataHealthKind.POSSIBLE_DOUBLE_COUNT.name}:" +
                    "${found.instrumentId}:${found.units}:" +
                    found.accountIds.joinToString(","),
                kind = DataHealthKind.POSSIBLE_DOUBLE_COUNT,
                title = found.instrumentName,
                context = found.accountLabels.joinToString(" · ")
                    .ifBlank { null },
                detail = "The same quantity sits in two accounts, one a " +
                    "statement snapshot and the other explained by " +
                    "purchases. They may be the same shares counted twice.",
                fixHint = "Check both accounts; reverse the snapshot " +
                    "entry if the trades already explain these units.",
                target = DataHealthTarget.HoldingsList,
                instrumentId = found.instrumentId,
                accountId = found.accountIds.firstOrNull(),
                personId = found.personId,
                accountIds = found.accountIds,
                quantityAffected = found.units,
            )
        }

        // ISIN-link suggestions: similar names, one side has an ISIN.
        val openInstrumentIds = holdings.map { it.key.instrumentId }.toSet()
        val openInstruments = data.instruments.filter { it.id in openInstrumentIds }
        for (i in openInstruments.indices) {
            for (j in i + 1 until openInstruments.size) {
                val a = openInstruments[i]
                val b = openInstruments[j]
                if (a.assetClass != b.assetClass) continue
                val oneHasIsin = a.isin.isNullOrBlank() xor b.isin.isNullOrBlank()
                if (!oneHasIsin) continue
                if (!PeopleDepth.similarNames(a.name, b.name)) continue
                val withoutIsin = if (a.isin.isNullOrBlank()) a else b
                val withIsin = if (withoutIsin === a) b else a
                val holding = holdings.firstOrNull {
                    it.key.instrumentId == withoutIsin.id
                } ?: continue
                items += DataHealthItem(
                    id = "${DataHealthKind.ISIN_LINK_SUGGESTION.name}:" +
                        "${withoutIsin.id}:${withIsin.id}",
                    kind = DataHealthKind.ISIN_LINK_SUGGESTION,
                    title = withoutIsin.name,
                    context = "Possibly the same as ${withIsin.name}",
                    detail = "One holding carries ISIN ${withIsin.isin} " +
                        "and the other has none, with a similar name.",
                    fixHint = "Link old ISIN to new only if they are " +
                        "the same instrument; nothing is linked " +
                        "automatically.",
                    target = DataHealthTarget.Holding(holdingIdOf(holding)),
                    instrumentId = withoutIsin.id,
                    accountId = holding.key.accountId,
                    linkInstrumentId = withIsin.id,
                    linkIsin = withIsin.isin,
                    linkInstrumentName = withIsin.name,
                )
            }
        }

        // Entries filed under a different person than the account owner.
        val mismatchedAccounts = effectiveEvents
            .filter { event ->
                val owner = accounts[event.meta.accountId]?.personId
                owner != null && event.meta.personId != null &&
                    event.meta.personId != owner
            }
            .groupBy { it.meta.accountId }
        for ((accountId, events) in mismatchedAccounts) {
            val account = accounts[accountId] ?: continue
            val ownerName = people[account.personId]?.displayName
            items += DataHealthItem(
                id = "${DataHealthKind.OWNER_MISMATCH.name}:$accountId",
                kind = DataHealthKind.OWNER_MISMATCH,
                title = account.label,
                context = ownerName?.let { "Owner: $it" },
                detail = "${events.size} entr" +
                    (if (events.size == 1) "y sits" else "ies sit") +
                    " under a different person than the account owner.",
                fixHint = "Reassign the account to the right person in " +
                    "Settings, under Accounts — its entries move with it.",
                target = DataHealthTarget.AccountSettings,
                accountId = accountId,
                personId = account.personId,
                entryCount = events.size,
            )
        }

        // People suggestions (family scope only; a person scope should
        // not surface other people's possible duplicates).
        if (scope is PanScope.Family) {
            for (suggestion in PeopleDepth.suggestions(data.people, data.accounts)) {
                items += DataHealthItem(
                    id = "${DataHealthKind.PEOPLE_SUGGESTION.name}:" +
                        "${suggestion.kind}:" +
                        suggestion.personIds.joinToString(","),
                    kind = DataHealthKind.PEOPLE_SUGGESTION,
                    title = suggestion.title,
                    context = null,
                    detail = suggestion.detail,
                    fixHint = "Review people and accounts in Settings.",
                    target = DataHealthTarget.AccountSettings,
                )
            }
        }

        // Item ids are lazy-list keys: guarantee uniqueness
        // even when a signal repeats (same statement source
        // twice, identical double-count pairs).
        val seenIds = mutableMapOf<String, Int>()
        val uniqueItems = items.map { healthItem ->
            val seen = seenIds[healthItem.id] ?: 0
            seenIds[healthItem.id] = seen + 1
            if (seen == 0) {
                healthItem
            } else {
                healthItem.copy(id = "${healthItem.id}#$seen")
            }
        }
        val groups = DataHealthKind.entries.mapNotNull { kind ->
            val groupItems = uniqueItems
                .filter { it.kind == kind }
                .sortedWith(
                    compareBy<DataHealthItem> { it.title.lowercase() }
                        .thenBy { it.context.orEmpty().lowercase() }
                        .thenBy { it.id },
                )
            if (groupItems.isEmpty()) null else DataHealthGroup(kind, groupItems)
        }

        // Depth items (oversold, proceeds unknown, double count,
        // ISIN suggestion, account identifier) are appended
        // directly, not via add(), so affectedKeys alone
        // undercounts: "Across 0 of N holdings" above a non-empty
        // list. Count every open holding an item names, by
        // instrument+account, or by account alone (identifier
        // items name the account, and every holding in it is
        // affected).
        val itemAffectedKeys = uniqueItems.flatMap { healthItem ->
            val itemAccounts = (
                listOfNotNull(healthItem.accountId) + healthItem.accountIds
                ).toSet()
            holdings.filter { holding ->
                // Person-exact: an item for one person's line
                // never counts another person's line sharing the
                // instrument+account (across-line inflation).
                val personMatches = healthItem.personId == null ||
                    healthItem.personId == holding.key.personId
                personMatches && when {
                    healthItem.instrumentId != null ->
                        healthItem.instrumentId == holding.key.instrumentId &&
                            (itemAccounts.isEmpty() ||
                                holding.key.accountId in itemAccounts)
                    itemAccounts.isNotEmpty() ->
                        holding.key.accountId in itemAccounts
                    else -> false
                }
            }.map { holding ->
                holdingIdOf(holding) + "|" + holding.key.personId
            }
        }.toSet()

        // Completeness over priced value only; unpriced lines have
        // unknown value and are counted, never valued at ₹0.
        var pricedValue = BigDecimal.ZERO
        var completeValue = BigDecimal.ZERO
        var pricedHoldings = 0
        var unpricedHoldings = 0
        for (holding in holdings) {
            val quote = data.prices[holding.key.instrumentId]
            if (quote == null || quote.pricePerUnit.signum() <= 0) {
                unpricedHoldings++
                continue
            }
            pricedHoldings++
            val value = quote.pricePerUnit.multiply(holding.quantity)
            pricedValue += value
            val lineComplete = holding.quality.isComplete &&
                holding.unknownCostQuantity.signum() == 0 &&
                holding.lots.none { it.acquiredDate == null }
            if (lineComplete) completeValue += value
        }

        return DataHealthReport(
            asOf = asOf,
            groups = groups,
            holdingsChecked = holdings.size,
            holdingsAffected = (affectedKeys + itemAffectedKeys).size,
            incompleteHoldings = incompleteKeys.size,
            isSample = data.isSample,
            completeValue = if (pricedHoldings == 0) null else completeValue,
            pricedValue = if (pricedHoldings == 0) null else pricedValue,
            pricedHoldings = pricedHoldings,
            unpricedHoldings = unpricedHoldings,
            accountsChecked = holdings.map { it.key.accountId }.distinct().size,
            statementSourcesChecked = statementFacts.size,
        )
    }

    /**
     * Two duplicate signals, one item per cluster:
     * 1. the same dedup identity (`dedupKey#occurrenceIndex`) twice —
     *    an import that slipped past dedup;
     * 2. entries identical in account, instrument, person, type, date,
     *    quantity and amount under different identities — a manual
     *    double entry, or genuinely identical instalments.
     * Undated entries only match on signal 1: without a date, identical
     * amounts are too weak a signal to list.
     */
    private fun duplicateItems(
        events: List<LedgerEvent>,
        holdings: List<Holding>,
        titleOf: (UUID) -> String,
        contextOf: (LedgerEvent) -> String?,
        markAffected: (Holding) -> Unit,
        effectivePersonId: (LedgerEvent) -> UUID? = { it.meta.personId },
    ): List<DataHealthItem> {
        val openByKey = holdings.associateBy {
            Triple(it.key.accountId, it.key.instrumentId, it.key.personId)
        }
        // Match on the effective (owner-first) person: an entry
        // filed under a different person than the account owner
        // still belongs to the owner's line.
        fun openHoldingFor(event: LedgerEvent): Holding? =
            openByKey[
                Triple(
                    event.meta.accountId,
                    event.meta.instrumentId,
                    effectivePersonId(event),
                ),
            ] ?: holdings.firstOrNull {
                it.key.accountId == event.meta.accountId &&
                    it.key.instrumentId == event.meta.instrumentId &&
                    it.key.personId == null
            }

        val clusters = mutableListOf<List<LedgerEvent>>()
        val clusteredIds = mutableSetOf<UUID>()

        // Signal 1: identical dedup identity.
        events
            .filter { it.meta.dedupIdentity != null }
            .groupBy { it.meta.dedupIdentity }
            .values
            .filter { it.size > 1 }
            .forEach { cluster ->
                clusters += cluster
                cluster.forEach { clusteredIds += it.id }
            }

        // Signal 2: identical dated entries not already clustered.
        // Entries sharing one dedup key with distinct occurrence indexes
        // are exempt: the source already vouched they are genuinely
        // identical instalments, not the same entry twice.
        events
            .filter { it.id !in clusteredIds && it.meta.businessDate != null }
            .groupBy { duplicateSignature(it, effectivePersonId(it)) }
            .values
            .filter { cluster ->
                cluster.size > 1 && !(
                    cluster.all { it.meta.dedupKey != null } &&
                        cluster.map { it.meta.dedupKey }.distinct().size == 1
                    )
            }
            .forEach { cluster -> clusters += cluster }

        return clusters.map { cluster ->
            val first = cluster.first()
            val holding = openHoldingFor(first)
            if (holding != null) markAffected(holding)
            val quantity = quantityOf(first)
            DataHealthItem(
                id = "${DataHealthKind.POSSIBLE_DUPLICATE.name}:" +
                    cluster.map { it.id.toString() }.sorted().joinToString(","),
                kind = DataHealthKind.POSSIBLE_DUPLICATE,
                title = titleOf(first.meta.instrumentId),
                context = contextOf(first),
                detail = "${cluster.size} identical ${entryLabel(first)} entries" +
                    (first.meta.businessDate?.let { " on the same date" } ?: "") +
                    " are in the ledger.",
                fixHint = "Open the holding and remove one entry if it is " +
                    "the same transaction twice.",
                target = if (holding != null) {
                    DataHealthTarget.Holding(
                        "${holding.key.instrumentId}|${holding.key.accountId}",
                    )
                } else {
                    DataHealthTarget.HoldingsList
                },
                instrumentId = first.meta.instrumentId,
                accountId = first.meta.accountId,
                personId = effectivePersonId(first),
                quantityAffected = quantity,
                eventDate = first.meta.businessDate,
                entryCount = cluster.size,
            )
        }
    }

    /** Identity of an entry for fuzzy duplicate matching. Amounts are
     *  compared by value, so 100.0 and 100.00 match. */
    private fun duplicateSignature(
        event: LedgerEvent,
        effectivePersonId: UUID?,
    ): String {
        fun norm(value: BigDecimal?): String =
            value?.stripTrailingZeros()?.toPlainString() ?: "unknown"
        val amount = when (event) {
            is Buy -> event.resolvedTotalCost?.amount
            is DividendReinvest -> event.resolvedTotalCost?.amount
            is Sell -> event.resolvedProceeds?.amount
            is OpeningLot -> event.resolvedTotalCost?.amount
            is TransferIn -> event.resolvedTotalCost?.amount
            is Dividend -> event.amount.amount
            is Interest -> event.amount.amount
            is Fee -> event.amount.amount
            else -> null
        }
        val ratio = when (event) {
            is Split -> "${event.ratioNumerator}/${event.ratioDenominator}"
            is Bonus -> "${event.ratioNumerator}/${event.ratioDenominator}"
            else -> ""
        }
        return listOf(
            event::class.simpleName.orEmpty(),
            event.meta.accountId.toString(),
            event.meta.instrumentId.toString(),
            // Effective person, not the filed person: the same
            // entry once with person=owner and once with no
            // person is still one duplicate cluster.
            effectivePersonId?.toString().orEmpty(),
            event.meta.businessDate?.toString().orEmpty(),
            norm(quantityOf(event)),
            norm(amount),
            ratio,
        ).joinToString("|")
    }

    private fun quantityOf(event: LedgerEvent): BigDecimal? = when (event) {
        is Buy -> event.quantity
        is DividendReinvest -> event.quantity
        is Sell -> event.quantity
        is OpeningLot -> event.quantity
        is TransferIn -> event.quantity
        is TransferOut -> event.quantity
        else -> null
    }

    private fun entryLabel(event: LedgerEvent): String = when (event) {
        is Buy -> "purchase"
        is Sell -> "sale"
        is OpeningLot -> "opening lot"
        is TransferIn -> "transfer in"
        is TransferOut -> "transfer out"
        is DividendReinvest -> "dividend reinvestment"
        is Dividend -> "dividend"
        is Interest -> "interest"
        is Fee -> "fee"
        is Split -> "split"
        is Bonus -> "bonus"
        else -> "ledger"
    }
}
