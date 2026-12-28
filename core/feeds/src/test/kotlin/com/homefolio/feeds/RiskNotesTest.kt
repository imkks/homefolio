package com.homefolio.feeds

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RiskNotesTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 28)

    private fun report(): LookThroughReport {
        val holdings = listOf(
            LookThroughHolding(
                id = "f1", name = "Alpha Regular Plan Growth",
                kind = LookThroughKind.MUTUAL_FUND,
                marketValue = BigDecimal("100000"),
                amfiCategory = "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)",
                units = BigDecimal("1000"),
            ),
            LookThroughHolding(
                id = "f2", name = "Beta Direct Plan Growth",
                kind = LookThroughKind.MUTUAL_FUND,
                marketValue = BigDecimal("100000"),
                amfiCategory = "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)",
                units = BigDecimal("500"),
            ),
        )
        fun row(isin: String, name: String, w: String) = MfDisclosureRow(
            month = "2026-11", holdingIsin = isin, holdingName = name,
            weightPct = BigDecimal(w), section = "Equity", source = "test",
        )
        val disclosures = mapOf(
            "f1" to listOf(
                row("INE002A01018", "Reliance", "60"),
                row("INE467B01029", "TCS", "40"),
            ),
            "f2" to listOf(
                row("INE002A01018", "Reliance", "55"),
                row("INE467B01029", "TCS", "45"),
            ),
        )
        return computeLookThrough(holdings, disclosures, today)
    }

    @Test
    fun `regular drag, high overlap and concentration notes fire`() {
        val notes = computeRiskNotes(report(), today)
        val keys = notes.map { it.noteKey }
        assertTrue(keys.any { it.startsWith("plan:regular_drag:") }, keys.toString())
        assertTrue(keys.any { it.startsWith("overlap:high:") }, keys.toString())
        assertTrue(keys.any { it.startsWith("concentration:") }, keys.toString())
        val overlap = notes.first { it.noteKey.startsWith("overlap:high:") }
        assertTrue(overlap.title.contains("95.0%"), overlap.title)
    }

    @Test
    fun `dismissed and snoozed notes are filtered, expired snooze returns`() {
        val notes = computeRiskNotes(report(), today)
        val key = notes.first().noteKey
        val dismissed = computeRiskNotes(
            report(), today,
            dismissed = mapOf(key to DismissedNote(DismissAction.DISMISS)),
        )
        assertTrue(dismissed.none { it.noteKey == key })

        val snoozed = computeRiskNotes(
            report(), today,
            dismissed = mapOf(
                key to DismissedNote(DismissAction.SNOOZE, today.plusDays(7)),
            ),
        )
        assertTrue(snoozed.none { it.noteKey == key })

        val expired = computeRiskNotes(
            report(), today,
            dismissed = mapOf(
                key to DismissedNote(DismissAction.SNOOZE, today.minusDays(1)),
            ),
        )
        assertTrue(expired.any { it.noteKey == key })
    }

    @Test
    fun `coverage note and stale import note`() {
        val uncoveredReport = computeLookThrough(
            listOf(
                LookThroughHolding(
                    id = "f1", name = "Alpha Direct Growth",
                    kind = LookThroughKind.MUTUAL_FUND,
                    marketValue = BigDecimal("10000"),
                    amfiCategory = "Open Ended Schemes(Equity Scheme - Large Cap Fund)",
                ),
            ),
            emptyMap(), today,
        )
        val notes = computeRiskNotes(
            uncoveredReport, today,
            staleImports = listOf(
                StaleImportInput(
                    sourceKind = "cas_cams",
                    sourceLabel = "CAMS mutual fund statement",
                    lastImportDate = today.minusDays(90),
                    thresholdDays = 45,
                ),
            ),
        )
        assertTrue(notes.any { it.title.startsWith("Look-through covers 0.0%") })
        assertTrue(notes.any { it.title.startsWith("Stale import:") })
        // No raw source kind leaks into the stale key.
        assertTrue(notes.none { it.noteKey.contains("cas_cams") })
    }

    @Test
    fun `inr compact formatting`() {
        assertEquals("₹1.50 Cr", formatInrCompact(BigDecimal("15000000")))
        assertEquals("₹2.50 L", formatInrCompact(BigDecimal("250000")))
        assertEquals("₹12,345", formatInrCompact(BigDecimal("12345")))
        assertEquals("₹99,999", formatInrCompact(BigDecimal("99999.4")))
    }
}
