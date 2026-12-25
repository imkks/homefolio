package com.homefolio.model

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * All business dates (trade date, NAV date, tax year cut-offs) are IST calendar
 * dates. Instants are only for recording/ordering metadata.
 */
object BusinessDates {
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    fun today(clock: Clock = Clock.system(IST)): LocalDate = LocalDate.now(clock.withZone(IST))

    fun toBusinessDate(instant: Instant): LocalDate = instant.atZone(IST).toLocalDate()

    fun startOfDayIst(date: LocalDate): ZonedDateTime = date.atStartOfDay(IST)

    /** Indian financial year start (1 April) containing [date]. */
    fun financialYearStart(date: LocalDate): LocalDate =
        if (date.monthValue >= 4) LocalDate.of(date.year, 4, 1) else LocalDate.of(date.year - 1, 4, 1)

    /** e.g. "FY 2026-27" for a date in Apr 2026..Mar 2027. */
    fun financialYearLabel(date: LocalDate): String {
        val start = financialYearStart(date)
        return "FY ${start.year}-${(start.year + 1) % 100}"
    }
}
