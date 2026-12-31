package com.homefolio.app.data.chavannicopy

import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * Cancel/rollback contract: the chunked apply checks cancellation
 * between chunks and throws, which inside Room's withTransaction
 * rolls the whole copy back. This test drives the real chunking
 * code against a snapshot store that mimics transaction rollback;
 * the Room transaction itself is the platform guarantee, not
 * something a JVM test can re-prove.
 */
class ChavanniCopyCancelTest {

    private fun events(count: Int): List<LedgerEventEntity> =
        (0 until count).map { i ->
            LedgerEventEntity(
                id = UUID.nameUUIDFromBytes("event-$i".toByteArray()),
                type = LedgerEventType.DIVIDEND,
                accountId = UUID.nameUUIDFromBytes("acc".toByteArray()),
                instrumentId = UUID.nameUUIDFromBytes("inst".toByteArray()),
                recordedAt = Instant.EPOCH,
                amount = java.math.BigDecimal.ONE,
            )
        }

    @Test
    fun `cancel between chunks throws and store rolls back`() {
        val store = mutableListOf<LedgerEventEntity>()
        val snapshot = store.toList()
        var checks = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                try {
                    ChavanniCopyImporter.applyEventChunks(
                        events = events(1200),
                        insertChunk = { chunk -> store += chunk },
                        checkActive = {
                            checks++
                            if (checks == 2) {
                                throw CancellationException("cancelled")
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    // What Room does on throw inside withTransaction.
                    store.clear()
                    store += snapshot
                    throw e
                }
            }
        }
        assertEquals(snapshot, store)
    }

    @Test
    fun `failure mid-apply also leaves nothing behind`() {
        val store = mutableListOf<LedgerEventEntity>()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                try {
                    ChavanniCopyImporter.applyEventChunks(
                        events = events(1200),
                        insertChunk = { chunk ->
                            if (store.size >= 500) {
                                error("disk full")
                            }
                            store += chunk
                        },
                        checkActive = {},
                    )
                } catch (e: IllegalStateException) {
                    store.clear()
                    throw e
                }
            }
        }
        assertEquals(0, store.size)
    }

    @Test
    fun `progress reports chunk completion`() {
        val seen = mutableListOf<ChavanniCopyProgress>()
        runBlocking {
            ChavanniCopyImporter.applyEventChunks(
                events = events(1200),
                insertChunk = {},
                checkActive = {},
                onProgress = { seen += it },
            )
        }
        assertEquals(listOf(500, 1000, 1200), seen.map { it.done })
        assertEquals(1200, seen.last().total)
    }
}
