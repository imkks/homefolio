package com.homefolio.ledger

import com.homefolio.model.AssetClass
import com.homefolio.model.BusinessDates
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.PanScope
import com.homefolio.model.roundToPaisa
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Dividend/interest income aggregation for one Indian financial year
 * (Chavanni `analytics/income.py`, the non-tax half): totals by kind,
 * a monthly series in FY order (Apr–Mar), per-instrument rows, the
 * event list, and dividends bucketed into the five Form ITR-2
 * Schedule OS item-10 periods. Tax treatment (exempt/taxable splits,
 * EPF contribution split, 115BBDA) stays in core:tax; this report
 * only aggregates what was received, so the two cannot drift on
 * amounts. A reinvested dividend counts as dividend income at its
 * gross reinvested amount (income.py:52 `INCOME_EVENT_TYPES`
 * includes DIVIDEND_REINVEST), even though no cash was paid out.
 * Undated, non-INR and unknown-amount income cannot be placed in
 * an FY and is counted separately, never dropped silently or read
 * as rupees.
 */
data class IncomeEventRow(
    val eventId: UUID,
    val date: LocalDate,
    val isDividend: Boolean,
    val instrumentId: UUID,
    val assetClass: AssetClass?,
    val amount: BigDecimal,
)

data class InstrumentIncomeRow(
    val instrumentId: UUID,
    val assetClass: AssetClass?,
    val eventsCount: Int,
    val totalAmount: BigDecimal,
    val dividendAmount: BigDecimal,
    val interestAmount: BigDecimal,
)

data class MonthlyIncomePoint(
    /** "2026-04" */
    val monthKey: String,
    /** "Apr 26" */
    val label: String,
    val dividend: BigDecimal,
    val interest: BigDecimal,
    val total: BigDecimal,
)

/** One Schedule OS item-10 dividend period (P1..P5) within the FY. */
data class DividendPeriodRow(
    val period: String,
    val label: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val totalDividend: BigDecimal,
)

data class IncomeReport(
    /** e.g. "FY 2026-27" */
    val financialYearLabel: String,
    val fyStart: LocalDate,
    val fyEnd: LocalDate,
    val totalIncome: BigDecimal,
    val totalDividend: BigDecimal,
    val grossInterest: BigDecimal,
    /** Interest split by the paying instrument's asset class. */
    val sgbInterest: BigDecimal,
    val ppfInterest: BigDecimal,
    val epfInterest: BigDecimal,
    val otherInterest: BigDecimal,
    val monthlySeries: List<MonthlyIncomePoint>,
    val byInstrument: List<InstrumentIncomeRow>,
    val events: List<IncomeEventRow>,
    val dividendPeriods: List<DividendPeriodRow>,
    /** Income events with no date: excluded above, counted here. */
    val undatedCount: Int,
    /** Income events in a non-INR currency: excluded above, counted here. */
    val nonInrCount: Int,
    /** Reinvestments whose dividend amount is unknown: excluded, counted. */
    val unknownAmountCount: Int = 0,
)

object IncomeAnalytics {

    /**
     * Report for the FY starting 1 April [fyStartYear], over effective
     * events in [scope]. [instruments] supplies asset classes for the
     * interest split; an unknown instrument's interest is "other".
     */
    fun report(
        events: Collection<LedgerEvent>,
        fyStartYear: Int,
        scope: PanScope = PanScope.Family,
        instruments: Map<UUID, Instrument> = emptyMap(),
    ): IncomeReport {
        val fyStart = LocalDate.of(fyStartYear, 4, 1)
        val fyEnd = LocalDate.of(fyStartYear + 1, 3, 31)
        val rows = mutableListOf<IncomeEventRow>()
        var undated = 0
        var nonInr = 0
        var unknownAmount = 0
        val scoped = events.filter { scope.includes(it.meta.personId) }
        for (event in effectiveEventsOf(scoped, asOf = null)) {
            // FY-scoped report: a dated event outside the FY counts
            // nowhere in it, including the non-INR/unknown tallies
            // (undated events still count, they cannot be placed).
            val eventDate = event.meta.businessDate
            if (eventDate != null &&
                (eventDate.isBefore(fyStart) || eventDate.isAfter(fyEnd))
            ) {
                continue
            }
            val (isDividend, money) = when (event) {
                is Dividend -> true to event.amount
                is DividendReinvest -> {
                    if (event.totalCost.isNonInr() ||
                        event.fees.isNonInr()
                    ) {
                        nonInr++
                        continue
                    }
                    val amount = event.dividendAmount
                    if (amount == null) {
                        unknownAmount++
                        continue
                    }
                    true to amount
                }
                is Interest -> false to event.amount
                else -> continue
            }
            if (money.isNonInr()) {
                nonInr++
                continue
            }
            val date = event.meta.businessDate
            if (date == null) {
                undated++
                continue
            }
            if (date.isBefore(fyStart) || date.isAfter(fyEnd)) continue
            if (money.amount.signum() <= 0) continue
            rows += IncomeEventRow(
                eventId = event.id,
                date = date,
                isDividend = isDividend,
                instrumentId = event.meta.instrumentId,
                assetClass = instruments[event.meta.instrumentId]?.assetClass,
                amount = money.amount.roundToPaisa(),
            )
        }
        rows.sortWith(compareBy({ it.date }, { it.eventId.toString() }))

        fun sumOf(predicate: (IncomeEventRow) -> Boolean): BigDecimal =
            rows.filter(predicate).fold(BigDecimal.ZERO) { acc, r -> acc + r.amount }
                .roundToPaisa()

        val labelFormat = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)
        val monthly = (0 until 12).map { offset ->
            val month = YearMonth.of(fyStartYear, 4).plusMonths(offset.toLong())
            val inMonth = rows.filter { YearMonth.from(it.date) == month }
            val dividend = inMonth.filter { it.isDividend }
                .fold(BigDecimal.ZERO) { acc, r -> acc + r.amount }.roundToPaisa()
            val interest = inMonth.filter { !it.isDividend }
                .fold(BigDecimal.ZERO) { acc, r -> acc + r.amount }.roundToPaisa()
            MonthlyIncomePoint(
                monthKey = month.toString(),
                label = month.format(labelFormat),
                dividend = dividend,
                interest = interest,
                total = (dividend + interest).roundToPaisa(),
            )
        }

        val byInstrument = rows.groupBy { it.instrumentId }
            .map { (instrumentId, instrumentRows) ->
                InstrumentIncomeRow(
                    instrumentId = instrumentId,
                    assetClass = instrumentRows.first().assetClass,
                    eventsCount = instrumentRows.size,
                    totalAmount = instrumentRows
                        .fold(BigDecimal.ZERO) { acc, r -> acc + r.amount }.roundToPaisa(),
                    dividendAmount = instrumentRows.filter { it.isDividend }
                        .fold(BigDecimal.ZERO) { acc, r -> acc + r.amount }.roundToPaisa(),
                    interestAmount = instrumentRows.filter { !it.isDividend }
                        .fold(BigDecimal.ZERO) { acc, r -> acc + r.amount }.roundToPaisa(),
                )
            }
            .sortedWith(
                compareByDescending<InstrumentIncomeRow> { it.totalAmount }
                    .thenBy { it.instrumentId.toString() },
            )

        // Schedule OS item-10 periods: up to 15 Jun, 16 Jun–15 Sep,
        // 16 Sep–15 Dec, 16 Dec–15 Mar, 16–31 Mar.
        val periodSpecs = listOf(
            Triple("P1", "Up to 15 June", fyStart to LocalDate.of(fyStartYear, 6, 15)),
            Triple(
                "P2", "16 June to 15 September",
                LocalDate.of(fyStartYear, 6, 16) to LocalDate.of(fyStartYear, 9, 15),
            ),
            Triple(
                "P3", "16 September to 15 December",
                LocalDate.of(fyStartYear, 9, 16) to LocalDate.of(fyStartYear, 12, 15),
            ),
            Triple(
                "P4", "16 December to 15 March",
                LocalDate.of(fyStartYear, 12, 16) to LocalDate.of(fyStartYear + 1, 3, 15),
            ),
            Triple(
                "P5", "16 March to 31 March",
                LocalDate.of(fyStartYear + 1, 3, 16) to fyEnd,
            ),
        )
        val dividendPeriods = periodSpecs.map { (period, label, bounds) ->
            DividendPeriodRow(
                period = period,
                label = label,
                startDate = bounds.first,
                endDate = bounds.second,
                totalDividend = sumOf {
                    it.isDividend && !it.date.isBefore(bounds.first) &&
                        !it.date.isAfter(bounds.second)
                },
            )
        }

        return IncomeReport(
            financialYearLabel = BusinessDates.financialYearLabel(fyStart),
            fyStart = fyStart,
            fyEnd = fyEnd,
            totalIncome = sumOf { true },
            totalDividend = sumOf { it.isDividend },
            grossInterest = sumOf { !it.isDividend },
            sgbInterest = sumOf { !it.isDividend && it.assetClass == AssetClass.SGB },
            ppfInterest = sumOf { !it.isDividend && it.assetClass == AssetClass.PPF },
            epfInterest = sumOf { !it.isDividend && it.assetClass == AssetClass.EPF },
            otherInterest = sumOf {
                !it.isDividend && it.assetClass !in
                    setOf(AssetClass.SGB, AssetClass.PPF, AssetClass.EPF)
            },
            monthlySeries = monthly,
            byInstrument = byInstrument,
            events = rows,
            dividendPeriods = dividendPeriods,
            undatedCount = undated,
            nonInrCount = nonInr,
            unknownAmountCount = unknownAmount,
        )
    }
}
