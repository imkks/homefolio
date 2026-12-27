package com.homefolio.app.data.persistence

import androidx.datastore.preferences.core.emptyPreferences
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.RequestLogEntity
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.feeds.SentIdentifier
import com.homefolio.ledger.RejectReason
import com.homefolio.model.AssetClass
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Stream F regression tests for the app data/persistence layer.
 */
class PersistenceRegressionTest {

    private val now: Instant = Instant.parse("2026-12-27T00:00:00Z")

    @Test
    fun `prefs flow fails closed instead of emitting empty preferences`() {
        // Regression: a DataStore failure emitted empty prefs (looks
        // like a fresh install) and completed, killing the collector
        // for the process lifetime.
        val boom = IllegalStateException("datastore corrupt")
        var reported: Throwable? = null
        val thrown = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                prefsFlow(flow { throw boom }) { reported = it }.toList()
            }
        }
        assertEquals(boom, thrown)
        assertEquals(boom, reported)
    }

    @Test
    fun `prefs flow never swallows cancellation and passes values through`() {
        var reported: Throwable? = null
        assertThrows(CancellationException::class.java) {
            runBlocking {
                prefsFlow(flow { throw CancellationException("cancelled") }) {
                    reported = it
                }.toList()
            }
        }
        assertNull(reported)
        val values = runBlocking {
            prefsFlow(flow { emit(emptyPreferences()) }) {}.toList()
        }
        assertEquals(1, values.size)
    }

    @Test
    fun `empty identifiers encode as none-bulk, not blank`() {
        // Regression: "" violated RequestLogEntity's non-blank
        // invariant and crashed the recording launch.
        assertEquals(
            RequestLogEntity.IDENTIFIERS_NONE_BULK,
            encodeIdentifiersSent(emptySet()),
        )
        assertEquals(
            "SCHEME:120716",
            encodeIdentifiersSent(setOf(SentIdentifier.SchemeCode("120716"))),
        )
        assertEquals(
            "SYMBOL:RELIANCE",
            encodeIdentifiersSent(setOf(SentIdentifier.Symbol("RELIANCE"))),
        )
    }

    @Test
    fun `reversal rejection mirrors append-only ledger rules`() {
        assertEquals(
            RejectReason.REVERSAL_TARGET_NOT_FOUND,
            reversalRejection(targetExists = false, targetIsReversal = false, alreadyReversed = false),
        )
        assertEquals(
            RejectReason.REVERSAL_OF_REVERSAL,
            reversalRejection(targetExists = true, targetIsReversal = true, alreadyReversed = false),
        )
        assertEquals(
            RejectReason.ALREADY_REVERSED,
            reversalRejection(targetExists = true, targetIsReversal = false, alreadyReversed = true),
        )
        assertNull(
            reversalRejection(targetExists = true, targetIsReversal = false, alreadyReversed = false),
        )
    }

    @Test
    fun `benchmark placeholder carries no real fund identifiers`() {
        // Regression: stamping the proxy fund's real ISIN/scheme code
        // on the synthetic row collided with a user who actually holds
        // that fund (unique ISIN index), breaking their import and
        // rolling back all holding prices on benchmark refresh.
        val placeholder = benchmarkPlaceholder(now)
        assertEquals(NiftyBenchmark.INSTRUMENT_ID, placeholder.id)
        assertNull(placeholder.isin)
        assertNull(placeholder.schemeCode)
        assertNull(placeholder.symbol)
    }

    @Test
    fun `benchmark row squatting on a real isin is healed, others untouched`() {
        val squatter = InstrumentEntity(
            id = NiftyBenchmark.INSTRUMENT_ID,
            assetClass = AssetClass.OTHER,
            name = NiftyBenchmark.DISPLAY_NAME,
            isin = NiftyBenchmark.ISIN,
            schemeCode = NiftyBenchmark.SCHEME_CODE,
            createdAt = now,
            updatedAt = now,
        )
        val healed = healedBenchmarkRow(squatter, NiftyBenchmark.ISIN, now)
        assertEquals(NiftyBenchmark.INSTRUMENT_ID, healed?.id)
        assertNull(healed?.isin)
        assertNull(healed?.schemeCode)

        // A real instrument row is never rewritten.
        val real = squatter.copy(id = UUID.randomUUID())
        assertNull(healedBenchmarkRow(real, NiftyBenchmark.ISIN, now))
        // No collision, no healing.
        assertNull(healedBenchmarkRow(squatter, "INF000000001", now))
        assertNull(healedBenchmarkRow(null, NiftyBenchmark.ISIN, now))
        assertNull(healedBenchmarkRow(squatter, null, now))
    }

    @Test
    fun `duplicate source rows are cleared instead of aborting the commit`() {
        val importId = UUID.randomUUID()
        fun item(row: Int?) = ImportItemEntity(
            id = UUID.randomUUID(),
            importId = importId,
            classification = ImportItemEntity.NEW,
            sourceRow = row,
        )
        val items = listOf(item(1), item(2), item(1), item(null), item(2))
        val unique = withUniqueSourceRows(items)
        assertEquals(
            listOf(1, 2, null, null, null),
            unique.map { it.sourceRow },
        )
        // Same row number in a different batch is fine.
        val other = item(1).copy(importId = UUID.randomUUID())
        assertEquals(
            listOf(1, 1),
            withUniqueSourceRows(listOf(item(1), other)).map { it.sourceRow },
        )
    }

    @Test
    fun `privacy mutations are serialised and import commit holds its mutex`() {
        // Wiring guards for the race fixes (no Room runtime in unit
        // tests): settings read-modify-write and import commit/undo
        // must stay under their mutexes.
        val privacy = readSource(
            "src/main/java/com/homefolio/app/data/persistence/RoomPrivacyRepository.kt",
        )
        assertTrue(privacy.contains("mutationMutex.withLock"), "privacy mutations serialised")
        assertTrue(
            privacy.contains("updateFeedConsent") && privacy.contains("updateAppLock"),
            "targeted settings updates, no stale whole-row overwrite",
        )
        val importRepo = readSource(
            "src/main/java/com/homefolio/app/data/persistence/RoomImportRepository.kt",
        )
        assertTrue(
            importRepo.contains("mutex.withLock { commitLocked(batchId, options) }"),
            "whole import commit serialised",
        )
        assertTrue(
            importRepo.contains("mutex.withLock { undoLocked(batchId) }"),
            "whole import undo serialised",
        )
        assertTrue(
            importRepo.contains("MAX_PENDING_BATCHES"),
            "retained previews bounded",
        )
        val dataSource = readSource(
            "src/main/java/com/homefolio/app/data/persistence/RoomPortfolioDataSource.kt",
        )
        assertTrue(
            dataSource.contains("shareIn(scope, SharingStarted.Eagerly, replay = 1)"),
            "one shared DAO subscription set",
        )
        assertTrue(
            dataSource.contains("flowOn(Dispatchers.Default)"),
            "ledger mapping off the main dispatcher",
        )
    }

    private fun readSource(relative: String): String {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$relative not found from ${File(".").absolutePath}")
    }
}
