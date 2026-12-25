package com.homefolio.tax

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Indian financial year: 1 April – 31 March, in Asia/Kolkata (IST). */
data class FiscalYear(val startYear: Int) {
    val start: LocalDate = LocalDate.of(startYear, 4, 1)
    val end: LocalDate = LocalDate.of(startYear + 1, 3, 31)

    /** e.g. "2026-27" */
    val label: String get() = "%d-%02d".format(startYear, (startYear + 1) % 100)

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(end)

    fun next(): FiscalYear = FiscalYear(startYear + 1)
    fun previous(): FiscalYear = FiscalYear(startYear - 1)

    companion object {
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")

        fun of(date: LocalDate): FiscalYear =
            FiscalYear(if (date.monthValue >= 4) date.year else date.year - 1)

        /** Convert an instant to its IST calendar date first, then to FY. */
        fun ofInstant(instant: Instant): FiscalYear = of(instant.atZone(IST).toLocalDate())

        fun current(now: Instant = Instant.now()): FiscalYear = ofInstant(now)
    }
}

object TaxDisclaimer {
    const val ESTIMATE_ONLY: String =
        "Estimate only — not tax advice and not a tax return. Figures use the rules " +
            "checked on the date shown, ignore your other income, slab, deductions, " +
            "basic-exemption shortfall, rebate, surcharge band and marginal relief " +
            "unless stated, and must be verified (e.g. with a chartered accountant) " +
            "before filing or acting."
}
