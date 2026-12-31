package com.homefolio.app.feature.importreview

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** SPEC-FIXES §6.1 worked examples (FIXTURE.md import base). */
class ImportAddLabelTest {

    @Test
    fun defaultsNameHoldingsAndTrades() {
        val label = importAddLabel(holdings = 14, trades = 164)
        assertEquals("Add 14 holdings · 164 trades", label.line1)
        assertNull(label.clause)
    }

    @Test
    fun keepBothAndFixedRowsRaiseTradeCount() {
        // 164 + 9 duplicates kept both + 3 conflicts kept both
        // + 4 needs-a-look fixed = 180 (caller folds into base).
        val label = importAddLabel(holdings = 14, trades = 180)
        assertEquals("Add 14 holdings · 180 trades", label.line1)
        assertNull(label.clause)
    }

    @Test
    fun replaceAndSkipRemainderAreNamedOnClauseLine() {
        val label = importAddLabel(
            holdings = 14,
            trades = 164,
            replacesTrades = 3,
            skipsRemainders = 2,
        )
        assertEquals("Add 14 holdings · 164 trades", label.line1)
        assertEquals("Replaces 3 trades · skips 2 remainders", label.clause)
    }

    @Test
    fun heldOutFileKeepsTradeCountAndNamesExclusion() {
        val label = importAddLabel(
            holdings = 11,
            trades = 141,
            filesHeldOut = 1,
        )
        assertEquals("Add 11 holdings · 141 trades", label.line1)
        assertEquals("1 file held out — needs a person", label.clause)
    }

    @Test
    fun stillWaitingFilesAreNamed() {
        val label = importAddLabel(
            holdings = 11,
            trades = 141,
            filesStillWaiting = 1,
        )
        assertEquals("1 file still waiting", label.clause)
    }

    @Test
    fun singularCounts() {
        val label = importAddLabel(holdings = 1, trades = 1)
        assertEquals("Add 1 holding · 1 trade", label.line1)
    }

    @Test
    fun queueHeaderSegmentsSumToTotal() {
        assertEquals(
            "5 files · 3 read · 1 reading · 1 needs password",
            importQueueHeader(
                total = 5, read = 3, reading = 1, waiting = 0,
                needsPassword = 1, couldNotRead = 0, skipped = 0,
                added = 0,
            ),
        )
    }
}
