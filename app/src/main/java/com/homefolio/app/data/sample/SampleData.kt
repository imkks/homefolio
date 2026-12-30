package com.homefolio.app.data.sample

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.model.PortfolioSnapshot
import com.homefolio.app.data.model.PortfolioSnapshotBuilder
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import com.homefolio.model.QualityReason
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * Design sample portfolio ("family portfolio" first-run / preview data).
 *
 * The headline figures are not hard-coded into the snapshot: this generator
 * emits people, accounts, instruments, buy events and prices, and
 * [PortfolioSnapshotBuilder] derives the totals through the real FIFO
 * projection + valuation + XIRR path. The inputs are chosen so the derived
 * figures match the approved design exactly:
 *
 *  - Net worth ₹1,84,26,540 · Invested ₹1,32,40,000 · Gain +₹51,86,540
 *  - XIRR ≈ 14.8% (buy dates are staggered around a ~2.4-year centre)
 *  - Asset mix: Mutual funds 58% · Stocks 24% · NPS 9% · Fixed & gold 9%
 *  - People: Keshav ••••••4821 · Meera ••••••7390
 *  - One Incomplete holding with unknown cost and no price: invested,
 *    market value and gain are null (UI shows "—"), it is excluded from
 *    the totals, and the snapshot quality is PARTIAL.
 *
 * All identifiers are fictional and already masked; no raw PAN/account
 * number exists anywhere in sample data. IDs are fixed UUIDs so tests and
 * screenshots are deterministic. [asOf] shifts buy dates with it, keeping
 * XIRR stable whenever the sample is generated.
 */
object SampleData {

    val DEFAULT_AS_OF: LocalDate = LocalDate.of(2026, 12, 25)

    // Design figures, for tests/UI copy. The snapshot must derive these.
    val DESIGN_NET_WORTH: BigDecimal = BigDecimal("18426540")
    const val DESIGN_XIRR_PERCENT: Double = 14.8

    private fun id(suffix: String): UUID =
        UUID.fromString("00000000-0000-4000-8000-" + suffix.padStart(12, '0'))

    val keshavId: UUID = id("1")
    val meeraId: UUID = id("2")

    private data class SampleHolding(
        val suffix: String,
        val name: String,
        val assetClass: AssetClass,
        val personId: UUID,
        val accountSuffix: String,
        val quantity: String,
        val invested: String,
        val marketValue: String,
        /** Days before asOf the buy happened; staggers XIRR to ~14.8%. */
        val boughtDaysAgo: Long,
        val symbol: String? = null,
        val schemeCode: String? = null,
    ) {
        val instrumentId: UUID get() = id("1$suffix")
        val accountId: UUID get() = id("2$accountSuffix")
        val pricePerUnit: BigDecimal
            get() = BigDecimal(marketValue).divide(
                BigDecimal(quantity), 8, java.math.RoundingMode.HALF_UP,
            )
    }

    // Market values sum to the design net worth; invested to the design
    // invested. Per-class market totals give the 58/24/9/9 mix exactly.
    private val holdings = listOf(
        // Mutual funds — 58% = ₹1,06,87,393.20
        SampleHolding(
            "01", "Parag Parikh Flexi Cap Fund", AssetClass.MUTUAL_FUND, keshavId, "1",
            quantity = "10000", invested = "3000000", marketValue = "4200000",
            boughtDaysAgo = 1004, schemeCode = "122639",
        ),
        SampleHolding(
            "02", "HDFC Index Fund — Nifty 50", AssetClass.MUTUAL_FUND, meeraId, "2",
            quantity = "20000", invested = "2500000", marketValue = "3487393.20",
            boughtDaysAgo = 744, schemeCode = "119018",
        ),
        SampleHolding(
            "03", "Mirae Asset Large Cap Fund", AssetClass.MUTUAL_FUND, keshavId, "1",
            quantity = "10000", invested = "2140000", marketValue = "3000000",
            boughtDaysAgo = 884, schemeCode = "118825",
        ),
        // Stocks — 24% = ₹44,22,369.60
        SampleHolding(
            "04", "Reliance Industries", AssetClass.EQUITY, keshavId, "3",
            quantity = "600", invested = "1300000", marketValue = "1800000",
            boughtDaysAgo = 684, symbol = "RELIANCE",
        ),
        SampleHolding(
            "05", "Tata Consultancy Services", AssetClass.EQUITY, meeraId, "4",
            quantity = "400", invested = "1000000", marketValue = "1422369.60",
            boughtDaysAgo = 964, symbol = "TCS",
        ),
        SampleHolding(
            "06", "HDFC Bank", AssetClass.EQUITY, keshavId, "3",
            quantity = "1200", invested = "900000", marketValue = "1200000",
            boughtDaysAgo = 804, symbol = "HDFCBANK",
        ),
        // NPS — 9% = ₹16,58,388.60
        SampleHolding(
            "07", "NPS Tier I — Equity (Scheme E)", AssetClass.NPS, meeraId, "5",
            quantity = "60000", invested = "1200000", marketValue = "1658388.60",
            boughtDaysAgo = 1084,
        ),
        // Fixed & gold — 9% = ₹16,58,388.60
        SampleHolding(
            "08", "Sovereign Gold Bond 2032", AssetClass.SGB, keshavId, "3",
            quantity = "150", invested = "650000", marketValue = "900000",
            boughtDaysAgo = 624, symbol = "SGBFEB32",
        ),
        SampleHolding(
            "09", "HDFC Bank Fixed Deposit", AssetClass.FIXED_DEPOSIT, meeraId, "6",
            quantity = "1", invested = "550000", marketValue = "758388.60",
            boughtDaysAgo = 858,
        ),
    )

    val incompleteInstrumentId: UUID = id("110")

    fun people(): List<Person> = listOf(
        Person(
            id = keshavId, displayName = "Keshav",
            panMasked = "••••••4821", relationship = "Self",
        ),
        Person(
            id = meeraId, displayName = "Meera",
            panMasked = "••••••7390", relationship = "Spouse",
        ),
    )

    fun accounts(): List<Account> = listOf(
        Account(
            id = id("21"), personId = keshavId, type = AccountType.MF_FOLIO,
            label = "Keshav — MF folio", institution = "CAMS / KFintech",
            identifierMasked = "••••••4821",
        ),
        Account(
            id = id("22"), personId = meeraId, type = AccountType.MF_FOLIO,
            label = "Meera — MF folio", institution = "CAMS / KFintech",
            identifierMasked = "••••••7390",
        ),
        Account(
            id = id("23"), personId = keshavId, type = AccountType.DEMAT,
            label = "Keshav — Demat", institution = "Zerodha",
            identifierMasked = "••••••4821",
        ),
        Account(
            id = id("24"), personId = meeraId, type = AccountType.DEMAT,
            label = "Meera — Demat", institution = "Groww",
            identifierMasked = "••••••7390",
        ),
        Account(
            id = id("25"), personId = meeraId, type = AccountType.NPS,
            label = "Meera — NPS PRAN", institution = "Protean CRA",
            identifierMasked = "••••••7390",
        ),
        Account(
            id = id("26"), personId = meeraId, type = AccountType.FIXED_DEPOSIT,
            label = "Meera — Fixed deposit", institution = "HDFC Bank",
            identifierMasked = "••••••7390",
        ),
    )

    fun instruments(): List<Instrument> =
        holdings.map { holding ->
            Instrument(
                id = holding.instrumentId,
                assetClass = holding.assetClass,
                name = holding.name,
                schemeCode = holding.schemeCode,
                symbol = holding.symbol,
            )
        } + Instrument(
            id = incompleteInstrumentId,
            assetClass = AssetClass.EQUITY,
            name = "Old demat holding — to confirm",
        )

    fun events(asOf: LocalDate = DEFAULT_AS_OF): List<LedgerEvent> {
        // IST noon on asOf, following the parameter: UTC
        // midnight is the previous calendar day for much of
        // the world and disagreed with the pinned sample date
        // whenever asOf was shifted.
        val recordedAt = asOf.atTime(12, 0)
            .atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant()
        val buys: List<LedgerEvent> = holdings.mapIndexed { index, holding ->
            Buy(
                meta = EventMeta(
                    id = id("3${index + 1}"),
                    accountId = holding.accountId,
                    instrumentId = holding.instrumentId,
                    personId = holding.personId,
                    businessDate = asOf.minusDays(holding.boughtDaysAgo),
                    recordedAt = recordedAt,
                    dedupKey = "sample:buy:${holding.suffix}",
                    source = EventSource.SYSTEM,
                ),
                quantity = BigDecimal(holding.quantity),
                pricePerUnit = null,
                totalCost = Money(BigDecimal(holding.invested)),
            )
        }
        // Incomplete holding: quantity known from an old statement, cost and
        // acquisition date unknown, and no current price. Unknown stays
        // null — this row must render invested/gain as "—", never ₹0.
        val incomplete = OpeningLot(
            meta = EventMeta(
                id = id("310"),
                accountId = id("23"),
                instrumentId = incompleteInstrumentId,
                personId = keshavId,
                businessDate = null,
                recordedAt = recordedAt,
                dedupKey = "sample:opening:incomplete",
                source = EventSource.OPENING_BALANCE,
                quality = DataQuality.partial(
                    QualityReason.UNKNOWN_COST, QualityReason.UNKNOWN_DATE,
                ),
            ),
            quantity = BigDecimal("125"),
            costPerUnit = null,
            totalCost = null,
            acquiredDate = null,
        )
        return buys + incomplete
    }

    fun prices(asOf: LocalDate = DEFAULT_AS_OF): Map<UUID, PriceQuote> =
        holdings.associate { holding ->
            holding.instrumentId to PriceQuote(
                instrumentId = holding.instrumentId,
                pricePerUnit = holding.pricePerUnit,
                // Scaled so the portfolio day change matches the design
                // (+₹86,420, +0.47%); per-holding paisa rounding may move
                // the total by a few paise.
                previousPricePerUnit = holding.pricePerUnit
                    .multiply(BigDecimal("0.99531003"))
                    .setScale(8, java.math.RoundingMode.HALF_UP),
                asOfDate = asOf,
            )
        }
    // Note: the incomplete holding deliberately has no price entry.

    fun portfolioData(asOf: LocalDate = DEFAULT_AS_OF): PortfolioData = PortfolioData(
        people = people(),
        accounts = accounts(),
        instruments = instruments(),
        events = events(asOf),
        prices = prices(asOf),
        isSample = true,
    )

    fun snapshot(asOf: LocalDate = DEFAULT_AS_OF): PortfolioSnapshot =
        PortfolioSnapshotBuilder.build(portfolioData(asOf), asOf)
}
