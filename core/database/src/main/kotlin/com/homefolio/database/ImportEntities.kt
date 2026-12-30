package com.homefolio.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.homefolio.model.PanMasking
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Lifecycle of a committed import batch. Preview/review state is transient and never persisted. */
enum class ImportStatus {
    /** Committed; its events are live (minus any individually reversed). */
    COMMITTED,

    /** Undone: a REVERSAL was appended for every still-live event of the batch. */
    UNDONE,
}

/**
 * A committed import batch (CAS / broker statement / CSV).
 *
 * Flow is preview (parse, no writes) -> review -> commit (one Room
 * transaction: this row + its [ImportItemEntity]s + the ledger events,
 * with settings.ledger_version incremented) -> undo (append reversals
 * for exactly this batch; rows are never deleted). Killing the app
 * mid-import therefore leaves the old state or the fully committed new
 * state, never a half-import.
 *
 * - [sourceKind] is a core:ingest SourceKind name (CAMS_CAS,
 *   ZERODHA_TRADEBOOK, ...); core:database does not depend on core:ingest.
 * - [fileNameSanitised] is a display name already PAN-sanitised by ingest.
 *   Never a raw path, never containing a PAN (statements are often named
 *   with one). The original file bytes are not stored here; keeping a
 *   statement copy is a separate, opt-in, encrypted-file decision.
 * - [fileHash] is the SHA-256 hex of the imported bytes, for "you already
 *   imported this file" detection. It is a hash of content the user
 *   supplied, stored only inside the encrypted DB, never sent anywhere.
 * - Counts mirror core:ingest ImportPreview so the review outcome stays
 *   auditable after commit. [warnings] are ingest warnings joined by
 *   newline, already PAN-sanitised by ingest.
 */
@Entity(
    tableName = "imports",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["person_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["committed_at"]),
        Index(value = ["person_id"]),
        Index(value = ["file_hash"]),
    ],
)
data class ImportEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "source_kind") val sourceKind: String,
    @ColumnInfo(name = "file_name_sanitised") val fileNameSanitised: String? = null,
    @ColumnInfo(name = "file_hash") val fileHash: String? = null,
    /**
     * Ingest parser version that read the file (core:ingest
     * INGEST_PARSER_VERSION). Already-imported detection keys on
     * (file_hash, parser_version) exactly as Chavanni keys on
     * (sha256, parser_version): a parser upgrade may re-read a
     * file the old parser mishandled. NULL on batches committed
     * before DB v5 — unknown, never guessed, so they do not
     * short-circuit a re-import (row dedup still protects).
     */
    @ColumnInfo(name = "parser_version") val parserVersion: String? = null,
    /** Masked PAN from the statement, if any. Never a raw PAN. */
    @ColumnInfo(name = "pan_masked") val panMasked: String? = null,
    /** Person the batch was attributed to, when known. NULL = unattributed. */
    @ColumnInfo(name = "person_id") val personId: UUID? = null,
    @ColumnInfo(name = "period_start") val periodStart: LocalDate? = null,
    @ColumnInfo(name = "period_end") val periodEnd: LocalDate? = null,
    @ColumnInfo(name = "status") val status: ImportStatus = ImportStatus.COMMITTED,
    @ColumnInfo(name = "committed_at") val committedAt: Instant,
    @ColumnInfo(name = "undone_at") val undoneAt: Instant? = null,
    @ColumnInfo(name = "total_rows") val totalRows: Int = 0,
    @ColumnInfo(name = "new_count") val newCount: Int = 0,
    @ColumnInfo(name = "duplicate_count") val duplicateCount: Int = 0,
    @ColumnInfo(name = "conflict_count") val conflictCount: Int = 0,
    @ColumnInfo(name = "skipped_rows") val skippedRows: Int = 0,
    @ColumnInfo(name = "warnings") val warnings: String? = null,
) {
    init {
        require(sourceKind.isNotBlank()) { "sourceKind must not be blank" }
        require(panMasked == null || PanMasking.isMasked(panMasked)) {
            "pan_masked must be a masked display string; raw PANs are never stored"
        }
        require(fileNameSanitised == null || !PAN_SHAPED.containsMatchIn(fileNameSanitised.uppercase())) {
            "file_name_sanitised must not contain a PAN"
        }
        require(
            listOf(totalRows, newCount, duplicateCount, conflictCount, skippedRows)
                .all { it >= 0 },
        ) { "import counts must be >= 0" }
    }

    private companion object {
        val PAN_SHAPED = Regex("""\b[A-Z]{5}[0-9]{4}[A-Z]\b""")
    }
}

/**
 * Provenance link from an import batch to one ledger event.
 *
 * - [classification] is the core:ingest outcome for the source row:
 *   NEW (event created by this batch), DUPLICATE (event already existed;
 *   [eventId] points at the pre-existing row), CONFLICT (not imported;
 *   [eventId] NULL until/unless the user resolves it into a new event),
 *   SKIPPED (totals/cancelled rows; [eventId] NULL).
 * - Undo reverses exactly the NEW items whose events are not already
 *   reversed (see ImportDao.undoableEvents). DUPLICATE items are never
 *   reversed by undo — that event belongs to an earlier batch/manual entry.
 * - [sourceRow] is the 1-based row/line in the source file for review UI;
 *   unique per batch when present (NULLs never collide).
 * - [externalId] is a broker/registrar id (trade/order id) when the source
 *   has one. It stays inside the encrypted DB and is never sent anywhere.
 */
@Entity(
    tableName = "import_items",
    foreignKeys = [
        ForeignKey(
            entity = ImportEntity::class,
            parentColumns = ["id"],
            childColumns = ["import_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = LedgerEventEntity::class,
            parentColumns = ["id"],
            childColumns = ["event_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["import_id"]),
        Index(value = ["event_id"]),
        Index(value = ["import_id", "source_row"], unique = true),
    ],
)
data class ImportItemEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "import_id") val importId: UUID,
    @ColumnInfo(name = "event_id") val eventId: UUID? = null,
    @ColumnInfo(name = "classification") val classification: String,
    @ColumnInfo(name = "source_row") val sourceRow: Int? = null,
    @ColumnInfo(name = "external_id") val externalId: String? = null,
    /** Dedup identity assigned at commit, mirroring the event row. */
    @ColumnInfo(name = "dedup_key") val dedupKey: String? = null,
    @ColumnInfo(name = "occurrence_index") val occurrenceIndex: Int? = null,
) {
    init {
        require(classification in CLASSIFICATIONS) {
            "classification must be one of $CLASSIFICATIONS"
        }
        require(sourceRow == null || sourceRow >= 1) { "sourceRow is 1-based" }
        require(occurrenceIndex == null || occurrenceIndex >= 0) { "occurrenceIndex must be >= 0" }
    }

    companion object {
        const val NEW = "NEW"
        const val DUPLICATE = "DUPLICATE"
        const val CONFLICT = "CONFLICT"
        const val SKIPPED = "SKIPPED"
        val CLASSIFICATIONS = setOf(NEW, DUPLICATE, CONFLICT, SKIPPED)
    }
}

/**
 * One statement-cancelled leg remembered with its import batch
 * (Chavanni `import_files.summary.$.cancelled`, commit.py
 * 1715-1723): a folio CAS showing a SIP dishonoured proves the
 * purchase never settled, and remembering the leg stops an
 * earlier statement that still shows the purchase from
 * resurrecting it on re-import (common.py `_cancelled_counts`).
 *
 * Rows belong to the batch that committed them: only COMMITTED
 * batches' legs suppress (undo drops the memory with the batch),
 * and the suppressed count per dedup key is the most in any one
 * batch, never the sum. Masked refs and identity hashes only —
 * never a raw folio or PAN. [quantity]/[amount] are magnitudes
 * as printed; [eventType] is the oracle TXN_MAP vocabulary
 * (BUY/SELL/SWITCH_IN/TRANSFER_OUT/...).
 */
@Entity(
    tableName = "import_cancelled_legs",
    foreignKeys = [
        ForeignKey(
            entity = ImportEntity::class,
            parentColumns = ["id"],
            childColumns = ["import_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["import_id"]),
    ],
)
data class ImportCancelledLegEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "import_id") val importId: UUID,
    /** Chavanni account identity (AMC + folio hash), as parsed. */
    @ColumnInfo(name = "account_key") val accountKey: String,
    @ColumnInfo(name = "instrument_key") val instrumentKey: String,
    @ColumnInfo(name = "event_type") val eventType: String,
    @ColumnInfo(name = "trade_date") val tradeDate: LocalDate? = null,
    @ColumnInfo(name = "quantity") val quantity: java.math.BigDecimal,
    @ColumnInfo(name = "amount") val amount: java.math.BigDecimal,
    @ColumnInfo(name = "folio_masked") val folioMasked: String? = null,
    @ColumnInfo(name = "pan_masked") val panMasked: String? = null,
    @ColumnInfo(name = "mf_identity_hash") val mfIdentityHash: String? = null,
    @ColumnInfo(name = "holder_identity_hash") val holderIdentityHash: String? = null,
) {
    init {
        require(accountKey.isNotBlank()) { "accountKey must not be blank" }
        require(instrumentKey.isNotBlank()) { "instrumentKey must not be blank" }
        require(eventType.isNotBlank()) { "eventType must not be blank" }
        require(panMasked == null || PanMasking.isMasked(panMasked)) {
            "pan_masked must be a masked display string; raw PANs are never stored"
        }
    }
}
