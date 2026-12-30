package com.homefolio.feeds

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Persisted feed bookkeeping (Chavanni `app_settings` feed_state rows):
 * bhavcopy no-data days, empty-file retry counts, the gap-fill
 * cooldown, and per-instrument lookup attempt times for cap rotation.
 * None of this is user data beyond on-device instrument UUIDs and
 * public-file dates; it never leaves the phone.
 *
 * The app layer stores each field as one feed_state key/value row
 * (core:database v4); the encode/decode here is the whole format, so
 * a corrupt value degrades to empty state instead of crashing a
 * refresh (Chavanni _load_no_data_days / _load_empty_retries).
 */
data class FeedStateSnapshot(
    val nseNoDataDays: Set<LocalDate> = emptySet(),
    val nseEmptyRetries: Map<LocalDate, Int> = emptyMap(),
    val bseNoDataDays: Set<LocalDate> = emptySet(),
    val bseEmptyRetries: Map<LocalDate, Int> = emptyMap(),
    /** Gap-fill (not latest-file) fetches pause until this instant. */
    val gapCooldownUntil: Instant? = null,
    /** Last mfapi lookup attempt per instrument, for cap rotation. */
    val mfapiAttemptedAt: Map<UUID, Instant> = emptyMap(),
    /** Last Yahoo lookup attempt per instrument, for cap rotation. */
    val yahooAttemptedAt: Map<UUID, Instant> = emptyMap(),
) {
    /**
     * Record one valid-but-empty bhavcopy file for [date]. Returns the
     * new retry map and whether the day is now recorded no-data
     * (Chavanni EMPTY_BHAVCOPY_MAX_ATTEMPTS = 3: a transient empty
     * file is retried a few runs before the day counts as a holiday).
     */
    fun recordEmptyFile(
        source: FeedSource,
        date: LocalDate,
    ): FeedStateSnapshot {
        val retries = when (source) {
            FeedSource.BSE_BHAVCOPY -> bseEmptyRetries
            else -> nseEmptyRetries
        }
        val attempts = (retries[date] ?: 0) + 1
        return if (attempts >= EMPTY_BHAVCOPY_MAX_ATTEMPTS) {
            recordNoData(source, date)
        } else if (source == FeedSource.BSE_BHAVCOPY) {
            copy(bseEmptyRetries = retries + (date to attempts))
        } else {
            copy(nseEmptyRetries = retries + (date to attempts))
        }
    }

    /** A day proved to have no usable file for us: never fetch it again. */
    fun recordNoData(source: FeedSource, date: LocalDate): FeedStateSnapshot =
        if (source == FeedSource.BSE_BHAVCOPY) {
            copy(
                bseNoDataDays = bseNoDataDays + date,
                bseEmptyRetries = bseEmptyRetries - date,
            )
        } else {
            copy(
                nseNoDataDays = nseNoDataDays + date,
                nseEmptyRetries = nseEmptyRetries - date,
            )
        }

    /** A real file arrived for [date]: its empty-retry count resets. */
    fun clearEmptyRetries(source: FeedSource, date: LocalDate): FeedStateSnapshot =
        if (source == FeedSource.BSE_BHAVCOPY) {
            if (date in bseEmptyRetries) {
                copy(bseEmptyRetries = bseEmptyRetries - date)
            } else {
                this
            }
        } else {
            if (date in nseEmptyRetries) {
                copy(nseEmptyRetries = nseEmptyRetries - date)
            } else {
                this
            }
        }

    fun noDataDays(source: FeedSource): Set<LocalDate> =
        if (source == FeedSource.BSE_BHAVCOPY) bseNoDataDays else nseNoDataDays

    /**
     * Drop state older than the gap window so it cannot grow forever
     * (Chavanni prunes to the window on save; BSE keeps 30 days).
     */
    fun pruned(nseWindowStart: LocalDate, bseWindowStart: LocalDate): FeedStateSnapshot =
        copy(
            nseNoDataDays = nseNoDataDays.filter { !it.isBefore(nseWindowStart) }.toSet(),
            nseEmptyRetries = nseEmptyRetries.filterKeys { !it.isBefore(nseWindowStart) },
            bseNoDataDays = bseNoDataDays.filter { !it.isBefore(bseWindowStart) }.toSet(),
            bseEmptyRetries = bseEmptyRetries.filterKeys { !it.isBefore(bseWindowStart) },
        )

    companion object {
        /** Chavanni EMPTY_BHAVCOPY_MAX_ATTEMPTS. */
        const val EMPTY_BHAVCOPY_MAX_ATTEMPTS = 3

        /** Cap on remembered lookup attempts per source (rotation memory). */
        const val MAX_REMEMBERED_ATTEMPTS = 500
    }
}

/** Feed-state row keys (core:database feed_state table). */
object FeedStateKeys {
    const val NSE_NO_DATA = "feed_state_nse_bhavcopy_no_data_days"
    const val NSE_EMPTY_RETRIES = "feed_state_nse_bhavcopy_empty_retries"
    const val BSE_NO_DATA = "feed_state_bse_bhavcopy_no_data_days"
    const val BSE_EMPTY_RETRIES = "feed_state_bse_bhavcopy_empty_retries"
    const val GAP_COOLDOWN_UNTIL = "feed_state_gap_cooldown_until"
    const val MFAPI_ATTEMPTED = "feed_state_mfapi_attempted_at"
    const val YAHOO_ATTEMPTED = "feed_state_yahoo_attempted_at"

    /** Set once when the legacy consent trap is repaired (disclosure record). */
    const val CONSENT_TRAP_REPAIRED_AT = "feed_state_consent_trap_repaired_at"
}

/** Pure encode/decode for [FeedStateSnapshot] rows. Corrupt = empty. */
object FeedStateCodec {
    fun encodeDates(dates: Set<LocalDate>): String =
        dates.sorted().joinToString(",") { it.toString() }

    fun decodeDates(value: String?): Set<LocalDate> =
        value?.split(',')?.mapNotNull {
            runCatching { LocalDate.parse(it.trim()) }.getOrNull()
                ?.takeIf { d -> d.year in 1..9999 }
        }?.toSet() ?: emptySet()

    fun encodeRetries(retries: Map<LocalDate, Int>): String =
        retries.entries.sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value}" }

    fun decodeRetries(value: String?): Map<LocalDate, Int> =
        value?.split(',')?.mapNotNull { part ->
            val pieces = part.trim().split('=', limit = 2)
            if (pieces.size != 2) return@mapNotNull null
            val date = runCatching { LocalDate.parse(pieces[0]) }.getOrNull()
                ?.takeIf { it.year in 1..9999 }
                ?: return@mapNotNull null
            val count = pieces[1].toIntOrNull()?.takeIf { it > 0 }
                ?: return@mapNotNull null
            date to count
        }?.toMap() ?: emptyMap()

    fun encodeAttempts(attempts: Map<UUID, Instant>): String =
        attempts.entries
            .sortedByDescending { it.value }
            .take(FeedStateSnapshot.MAX_REMEMBERED_ATTEMPTS)
            .joinToString(",") { "${it.key}=${it.value.toEpochMilli()}" }

    fun decodeAttempts(value: String?): Map<UUID, Instant> =
        value?.split(',')?.mapNotNull { part ->
            val pieces = part.trim().split('=', limit = 2)
            if (pieces.size != 2) return@mapNotNull null
            val id = runCatching { UUID.fromString(pieces[0]) }.getOrNull()
                ?: return@mapNotNull null
            val millis = pieces[1].toLongOrNull() ?: return@mapNotNull null
            id to Instant.ofEpochMilli(millis)
        }?.toMap() ?: emptyMap()

    fun encodeInstant(instant: Instant?): String = instant?.toString() ?: ""

    fun decodeInstant(value: String?): Instant? =
        value?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun decode(rows: Map<String, String>): FeedStateSnapshot = FeedStateSnapshot(
        nseNoDataDays = decodeDates(rows[FeedStateKeys.NSE_NO_DATA]),
        nseEmptyRetries = decodeRetries(rows[FeedStateKeys.NSE_EMPTY_RETRIES]),
        bseNoDataDays = decodeDates(rows[FeedStateKeys.BSE_NO_DATA]),
        bseEmptyRetries = decodeRetries(rows[FeedStateKeys.BSE_EMPTY_RETRIES]),
        gapCooldownUntil = decodeInstant(rows[FeedStateKeys.GAP_COOLDOWN_UNTIL]),
        mfapiAttemptedAt = decodeAttempts(rows[FeedStateKeys.MFAPI_ATTEMPTED]),
        yahooAttemptedAt = decodeAttempts(rows[FeedStateKeys.YAHOO_ATTEMPTED]),
    )

    fun encode(snapshot: FeedStateSnapshot): Map<String, String> = mapOf(
        FeedStateKeys.NSE_NO_DATA to encodeDates(snapshot.nseNoDataDays),
        FeedStateKeys.NSE_EMPTY_RETRIES to encodeRetries(snapshot.nseEmptyRetries),
        FeedStateKeys.BSE_NO_DATA to encodeDates(snapshot.bseNoDataDays),
        FeedStateKeys.BSE_EMPTY_RETRIES to encodeRetries(snapshot.bseEmptyRetries),
        FeedStateKeys.GAP_COOLDOWN_UNTIL to encodeInstant(snapshot.gapCooldownUntil),
        FeedStateKeys.MFAPI_ATTEMPTED to encodeAttempts(snapshot.mfapiAttemptedAt),
        FeedStateKeys.YAHOO_ATTEMPTED to encodeAttempts(snapshot.yahooAttemptedAt),
    )
}

/**
 * Lookup-cap fairness: never-attempted instruments first, then the
 * oldest attempt, so a cap of N per pass rotates through a larger
 * unpriced set instead of starving everyone past the first N in
 * list order forever. Stable tie-break on id for determinism.
 */
fun <T> rotateByAttempt(
    items: List<T>,
    attemptedAt: Map<UUID, Instant>,
    idOf: (T) -> UUID,
): List<T> = items.sortedWith(
    compareBy<T> { attemptedAt[idOf(it)] ?: Instant.EPOCH }
        .thenBy { idOf(it).toString() },
)
