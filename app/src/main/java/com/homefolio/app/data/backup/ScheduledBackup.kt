package com.homefolio.app.data.backup

import java.time.LocalDate
import java.time.YearMonth

/**
 * Scheduled encrypted backups to a user-picked folder — pure naming,
 * retention and marker rules, ported from Chavanni's second-folder
 * backups (`core/backup_folders.py`, `core/backup_encryption.py`,
 * `core/jobs.py`):
 *
 * - Daily copies `homefolio-YYYY-MM-DD.hfbackup`, monthly copies
 *   `homefolio-YYYY-MM.hfbackup` (IST business dates, Chavanni
 *   `core/clock.py`).
 * - Retention keeps the newest [DAILY_KEEP] daily and [MONTHLY_KEEP]
 *   monthly copies — the counts Chavanni uses for its *encrypted*
 *   second-folder copies (7/3), not its plaintext local ones (14/12):
 *   the folder here is usually a cloud drive, like Chavanni's second
 *   folder.
 * - Pruning only ever touches names this app itself creates. A file
 *   the user or another app put in the folder is never deleted, and
 *   a near-miss name (extra suffix, impossible date) is left alone.
 * - The folder carries a marker file naming this installation, as in
 *   Chavanni: setup writes it, a scheduled run only *checks* it. A
 *   missing or foreign marker fails the run instead of quietly
 *   writing ledger copies into whatever folder now sits at that URI
 *   (an unmounted drive, a re-pointed sync folder).
 */
object ScheduledBackup {

    const val DAILY_KEEP = 7
    const val MONTHLY_KEEP = 3

    /** Marker written into the picked folder at setup time only. */
    const val MARKER_FILE_NAME = "homefolio-backup-folder.txt"

    private const val MARKER_HEADER = "homefolio scheduled backups"
    private val DAILY_NAME = Regex("""^homefolio-(\d{4})-(\d{2})-(\d{2})\.hfbackup$""")
    private val MONTHLY_NAME = Regex("""^homefolio-(\d{4})-(\d{2})\.hfbackup$""")

    fun dailyFileName(date: LocalDate): String =
        "homefolio-$date.${BackupFormat.FILE_EXTENSION}"

    fun monthlyFileName(month: YearMonth): String =
        "homefolio-$month.${BackupFormat.FILE_EXTENSION}"

    /** Names a run on [date] should write: today's daily, plus this month's monthly. */
    fun fileNamesFor(date: LocalDate): List<String> =
        listOf(dailyFileName(date), monthlyFileName(YearMonth.from(date)))

    fun isDailyCopy(name: String): Boolean = dailyDate(name) != null

    fun isMonthlyCopy(name: String): Boolean = monthlyMonth(name) != null

    /** Parsed date of a daily copy name, or null for anything else (incl. impossible dates). */
    fun dailyDate(name: String): LocalDate? {
        val match = DAILY_NAME.matchEntire(name) ?: return null
        val (year, month, day) = match.destructured
        return runCatching {
            LocalDate.of(year.toInt(), month.toInt(), day.toInt())
        }.getOrNull()
    }

    fun monthlyMonth(name: String): YearMonth? {
        val match = MONTHLY_NAME.matchEntire(name) ?: return null
        val (year, month) = match.destructured
        return runCatching {
            YearMonth.of(year.toInt(), month.toInt())
        }.getOrNull()
    }

    /**
     * Which of [existingNames] a prune may delete: own daily copies
     * beyond the newest [DAILY_KEEP], own monthly copies beyond the
     * newest [MONTHLY_KEEP]. Everything else — the marker, manual
     * backups (`homefolio-backup-…`), foreign files — is kept.
     */
    fun namesToPrune(existingNames: Collection<String>): List<String> {
        // Distinct first: a provider listing the same name twice must
        // not make a kept copy count as two and then delete both.
        val names = existingNames.distinct()
        val daily = names
            .mapNotNull { name -> dailyDate(name)?.let { name to it } }
            .sortedByDescending { it.second }
            .drop(DAILY_KEEP)
            .map { it.first }
        val monthly = names
            .mapNotNull { name -> monthlyMonth(name)?.let { name to it } }
            .sortedByDescending { it.second }
            .drop(MONTHLY_KEEP)
            .map { it.first }
        return daily + monthly
    }

    /**
     * A run is due when no scheduled backup has succeeded on [today]
     * (IST). WorkManager runs the worker roughly daily; this guard
     * makes extra runs (reboots, constraint flips) no-ops instead of
     * rewriting the same day's copy.
     */
    fun isDue(lastSuccessDate: LocalDate?, today: LocalDate): Boolean =
        // A future last-success (clock moved back) must not suppress
        // backups until that date arrives again.
        lastSuccessDate == null || lastSuccessDate != today

    fun markerContent(installId: String): String =
        "$MARKER_HEADER\ninstallation: $installId\n" +
            "Encrypted Homefolio backups are written here automatically. " +
            "Deleting this file stops them.\n"

    /** Installation id from marker [content], or null when it is not our marker. */
    fun markerInstallId(content: String): String? {
        val lines = content.lines()
        if (lines.firstOrNull()?.trim() != MARKER_HEADER) return null
        return lines.firstNotNullOfOrNull { line ->
            line.trim().removePrefix("installation:")
                .takeIf { it != line.trim() }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
    }

    /** Fail-closed marker check, mirroring Chavanni: only our own marker passes. */
    fun markerMatches(content: String?, installId: String): Boolean =
        content != null && markerInstallId(content) == installId
}
