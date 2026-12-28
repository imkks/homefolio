package com.homefolio.app.data.backup

import java.time.LocalDate
import java.time.YearMonth
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Scheduled-backup naming/retention/marker rules (Chavanni second-folder port). */
class ScheduledBackupTest {

    @Test
    fun `daily and monthly names use IST business date shapes`() {
        val date = LocalDate.of(2026, 12, 28)
        assertEquals("homefolio-2026-12-28.hfbackup", ScheduledBackup.dailyFileName(date))
        assertEquals(
            "homefolio-2026-12.hfbackup",
            ScheduledBackup.monthlyFileName(YearMonth.of(2026, 12)),
        )
        assertEquals(
            listOf("homefolio-2026-12-28.hfbackup", "homefolio-2026-12.hfbackup"),
            ScheduledBackup.fileNamesFor(date),
        )
    }

    @Test
    fun `only own well-formed copy names are recognised`() {
        assertTrue(ScheduledBackup.isDailyCopy("homefolio-2026-12-28.hfbackup"))
        assertTrue(ScheduledBackup.isMonthlyCopy("homefolio-2026-12.hfbackup"))
        // Manual backup name, impossible dates and near-misses are not ours.
        assertFalse(ScheduledBackup.isDailyCopy("homefolio-backup-2026-12-28.hfbackup"))
        assertFalse(ScheduledBackup.isDailyCopy("homefolio-2026-02-30.hfbackup"))
        assertFalse(ScheduledBackup.isDailyCopy("homefolio-2026-12-28 (1).hfbackup"))
        assertFalse(ScheduledBackup.isMonthlyCopy("homefolio-2026-13.hfbackup"))
        assertNull(ScheduledBackup.dailyDate("notes.txt"))
    }

    @Test
    fun `retention keeps newest seven daily and three monthly and nothing else is pruned`() {
        val daily = (1..10).map { day ->
            "homefolio-2026-12-%02d.hfbackup".format(day)
        }
        val monthly = (1..5).map { month ->
            "homefolio-2026-%02d.hfbackup".format(month)
        }
        val foreign = listOf(
            ScheduledBackup.MARKER_FILE_NAME,
            "homefolio-backup-2026-12-28.hfbackup",
            "family-photos.zip",
            "homefolio-2026-02-30.hfbackup",
        )
        val pruned = ScheduledBackup.namesToPrune(daily + monthly + foreign)
        assertEquals(
            listOf(
                "homefolio-2026-12-03.hfbackup",
                "homefolio-2026-12-02.hfbackup",
                "homefolio-2026-12-01.hfbackup",
                "homefolio-2026-02.hfbackup",
                "homefolio-2026-01.hfbackup",
            ),
            pruned,
        )
    }

    @Test
    fun `due only when no copy succeeded today`() {
        val today = LocalDate.of(2026, 12, 28)
        assertTrue(ScheduledBackup.isDue(null, today))
        assertTrue(ScheduledBackup.isDue(today.minusDays(1), today))
        assertFalse(ScheduledBackup.isDue(today, today))
        // Critique: a future last-success (clock moved back) must not
        // suppress backups until that date arrives again.
        assertTrue(ScheduledBackup.isDue(today.plusDays(1), today))
    }

    @Test
    fun `marker round trips and foreign or missing markers fail closed`() {
        val content = ScheduledBackup.markerContent("install-123")
        assertEquals("install-123", ScheduledBackup.markerInstallId(content))
        assertTrue(ScheduledBackup.markerMatches(content, "install-123"))
        assertFalse(ScheduledBackup.markerMatches(content, "other-install"))
        assertFalse(ScheduledBackup.markerMatches(null, "install-123"))
        assertFalse(ScheduledBackup.markerMatches("random file", "install-123"))
        assertNull(ScheduledBackup.markerInstallId(""))
    }

    @Test
    fun `critique duplicate names in listing do not prune a kept copy`() {
        val names = (1..8).map { "homefolio-2026-12-${"%02d".format(it)}.hfbackup" } +
            listOf("homefolio-2026-12-08.hfbackup", "homefolio-2026-12-08.hfbackup")
        val pruned = ScheduledBackup.namesToPrune(names)
        assertEquals(listOf("homefolio-2026-12-01.hfbackup"), pruned)
    }

}
