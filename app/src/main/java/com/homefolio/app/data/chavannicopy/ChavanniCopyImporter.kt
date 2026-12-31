package com.homefolio.app.data.chavannicopy

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.SettingsEntity
import com.homefolio.database.upsert
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Orchestrates one Chavanni copy: pick file -> (decrypt) -> read
 * read-only -> plan against current Homefolio state -> show the
 * counts -> commit in ONE Room transaction.
 *
 * Cancel/rollback contract: cancelling during read/plan changes
 * nothing (nothing was written); cancelling during commit throws
 * inside [withTransaction], so Room rolls the whole copy back —
 * there is no half-copied state. The cache copy of the picked
 * file is deleted on every path, success or failure.
 */
class ChavanniCopyImporter(
    private val database: HomefolioDatabase,
    private val context: Context,
) {

    /** A planned copy awaiting the user's go-ahead. */
    class PreparedCopy internal constructor(
        val plan: ChavanniCopyPlan,
    ) {
        val report: ChavanniCopyReport get() = plan.report
    }

    /**
     * Read + plan. Throws [ChavanniPassphraseRequired] when the
     * picked file is an encrypted backup and [passphrase] is null;
     * the UI collects it and calls again. [passphrase] is wiped
     * before returning on every path.
     */
    suspend fun prepare(
        uri: Uri,
        passphrase: CharArray? = null,
        onProgress: (ChavanniCopyProgress) -> Unit = {},
    ): PreparedCopy = withContext(Dispatchers.IO) {
        try {
            onProgress(
                ChavanniCopyProgress(ChavanniCopyStage.READING_FILE),
            )
            val snapshot = readPickedFile(uri, passphrase, onProgress)
            currentCoroutineContext().ensureActive()
            onProgress(
                ChavanniCopyProgress(ChavanniCopyStage.PLANNING),
            )
            val existing = existingState()
            val plan = ChavanniCopyPlanner.plan(
                snapshot, existing, Instant.now(),
            )
            PreparedCopy(plan)
        } finally {
            passphrase?.fill('\u0000')
        }
    }

    /** Commit a prepared copy atomically. */
    suspend fun commit(
        prepared: PreparedCopy,
        onProgress: (ChavanniCopyProgress) -> Unit = {},
    ): ChavanniCopyReport = withContext(Dispatchers.IO) {
        val plan = prepared.plan
        onProgress(
            ChavanniCopyProgress(
                ChavanniCopyStage.COMMITTING,
                total = plan.eventsToInsert.size,
            ),
        )
        val now = Instant.now()
        database.withTransaction {
            // Foreign-key order: people, accounts, instruments,
            // imports, events (reversals last in the plan), prices,
            // tenant rows. INSERT OR IGNORE everywhere the planner
            // already deduped, so a racing write cannot crash the
            // copy into a partial state — it just wins.
            database.personDao().insertAllIgnore(plan.peopleToInsert)
            currentCoroutineContext().ensureActive()
            database.accountDao().insertAllIgnore(plan.accountsToInsert)
            database.instrumentDao()
                .insertAllIgnore(plan.instrumentsToInsert)
            for (instrument in plan.instrumentsToUpdate) {
                database.instrumentDao().update(instrument)
            }
            database.importDao().let { dao ->
                for (batch in plan.importsToInsert) {
                    // Deterministic ids: a racing copy's row is
                    // the same record, so presence is success.
                    if (dao.getById(batch.id) == null) {
                        dao.insertImport(batch)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            applyEventChunks(
                plan.eventsToInsert,
                insertChunk = { chunk ->
                    database.ledgerEventDao().insertAll(chunk)
                },
                checkActive = {
                    currentCoroutineContext().ensureActive()
                },
                onProgress = onProgress,
            )
            // Bulk legs: disclosures replace their
            // (scheme, month, source) group like a bulk sync;
            // registry rows upsert-merged by the planner.
            for (group in plan.disclosuresToInsert
                .map { Triple(it.schemeId, it.month, it.source) }
                .distinct()
            ) {
                database.bulkDao().deleteDisclosures(
                    group.first, group.second, group.third,
                )
            }
            if (plan.disclosuresToInsert.isNotEmpty()) {
                plan.disclosuresToInsert.chunked(500).forEach {
                    database.bulkDao().insertDisclosures(it)
                }
            }
            if (plan.registryToUpsert.isNotEmpty()) {
                plan.registryToUpsert.chunked(500).forEach {
                    database.bulkDao().upsertRegistry(it)
                }
            }
            for (instrumentId in plan.cashPriceDeletes) {
                database.priceDao().deletePricesForSource(
                    instrumentId, "CHAVANNI_COPY",
                )
            }
            for (price in plan.pricesToUpsert) {
                database.priceDao().upsert(price)
            }
            database.feedStateDao().upsertAll(plan.tenantRowsToUpsert)
            if (plan.ledgerChanged) {
                database.settingsDao().insertIfAbsent(
                    SettingsEntity(createdAt = now, updatedAt = now),
                )
                database.settingsDao().incrementLedgerVersion(now)
            }
        }
        onProgress(ChavanniCopyProgress(ChavanniCopyStage.DONE))
        plan.report
    }

    /** Prepare + commit in one call (onboarding door). */
    suspend fun copy(
        uri: Uri,
        passphrase: CharArray? = null,
        onProgress: (ChavanniCopyProgress) -> Unit = {},
    ): ChavanniCopyReport {
        val prepared = prepare(uri, passphrase, onProgress)
        return commit(prepared, onProgress)
    }

    private suspend fun existingState(): ChavanniExistingState =
        ChavanniExistingState(
            people = database.personDao().getAllSnapshot(),
            accounts = database.accountDao().getAllSnapshot(),
            instruments = database.instrumentDao().observeAllSnapshot(),
            events = database.ledgerEventDao().getAll(),
            imports = database.importDao().getAllSnapshot(),
            prices = database.priceDao().getAllSnapshot(),
            feedState = database.feedStateDao().getAllSnapshot(),
            disclosures = database.bulkDao().getAllDisclosures(),
            registry = database.bulkDao().getAllRegistry(),
        )

    private suspend fun readPickedFile(
        uri: Uri,
        passphrase: CharArray?,
        onProgress: (ChavanniCopyProgress) -> Unit,
    ): ChavanniSourceSnapshot {
        val cacheFile = File(
            context.cacheDir,
            "chavanni-copy-${System.nanoTime()}.db",
        )
        try {
            val head = ByteArray(16)
            var headLength = 0
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val input = context.contentResolver.openInputStream(uri)
                ?: throw ChavanniCopyException(
                    "That file could not be opened. Nothing was changed.",
                )
            input.use { stream ->
                // Sniff the first bytes before deciding the path.
                while (headLength < head.size) {
                    val read = stream.read(
                        head, headLength, head.size - headLength,
                    )
                    if (read < 0) break
                    headLength += read
                }
                val sniffed = head.copyOf(headLength)
                when {
                    ChavanniBackupDecrypt
                        .looksLikeEncryptedBackup(sniffed) -> {
                        if (passphrase == null || passphrase.isEmpty()) {
                            throw ChavanniPassphraseRequired()
                        }
                        onProgress(
                            ChavanniCopyProgress(
                                ChavanniCopyStage.DECRYPTING_BACKUP,
                            ),
                        )
                        val combined = java.io.SequenceInputStream(
                            sniffed.inputStream(), stream,
                        )
                        val dbBytes = ChavanniBackupDecrypt
                            .extractDatabase(combined, passphrase)
                        cacheFile.writeBytes(dbBytes)
                        return ChavanniSourceReader.read(
                            cacheFile,
                            chavanniSha256(dbBytes),
                            fromEncryptedBackup = true,
                            onProgress = onProgress,
                        )
                    }
                    ChavanniSourceReader.looksLikeSqlite(sniffed) -> {
                        FileOutputStream(cacheFile).use { out ->
                            out.write(sniffed)
                            digest.update(sniffed)
                            total += sniffed.size
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = stream.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_DB_BYTES) {
                                    throw ChavanniCopyException(
                                        "That database is larger " +
                                            "than the 256 MB limit " +
                                            "for copying on a phone. " +
                                            "Nothing was changed.",
                                    )
                                }
                                digest.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                            }
                        }
                        val sha = digest.digest()
                            .joinToString("") { "%02x".format(it) }
                        return ChavanniSourceReader.read(
                            cacheFile, sha,
                            fromEncryptedBackup = false,
                            onProgress = onProgress,
                        )
                    }
                    else -> throw ChavanniCopyException(
                        "That is not a Chavanni database or backup. " +
                            "Pick chavanni.db, or the " +
                            ".chavanni-backup file Chavanni saved. " +
                            "Nothing was changed.",
                    )
                }
            }
        } finally {
            cacheFile.delete()
            File(cacheFile.path + "-wal").delete()
            File(cacheFile.path + "-shm").delete()
            File(cacheFile.path + "-journal").delete()
        }
    }

    companion object {
        // Same phone-sane cap as the encrypted-backup path.
        private const val MAX_DB_BYTES = 256L * 1024 * 1024

        /**
         * Insert events in chunks, checking cancellation between
         * chunks. Throwing here — inside the Room transaction —
         * rolls the whole copy back; extracted so that contract
         * is unit-testable without a database.
         */
        internal suspend fun applyEventChunks(
            events: List<com.homefolio.database.LedgerEventEntity>,
            insertChunk: suspend (
                List<com.homefolio.database.LedgerEventEntity>,
            ) -> Unit,
            checkActive: suspend () -> Unit,
            onProgress: (ChavanniCopyProgress) -> Unit = {},
        ) {
            events.chunked(500).forEachIndexed { index, chunk ->
                insertChunk(chunk)
                onProgress(
                    ChavanniCopyProgress(
                        ChavanniCopyStage.COMMITTING,
                        done = minOf((index + 1) * 500, events.size),
                        total = events.size,
                    ),
                )
                checkActive()
            }
        }
    }
}
