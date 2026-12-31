package com.homefolio.app.data.persistence

import com.homefolio.database.FeedStateEntity
import com.homefolio.database.HomefolioDatabase
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.ParsedHolding
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * One statement closing balance kept from a committed import
 * (Chavanni reconcile rows: closing units on CAMS/KFintech/
 * MFCentral/CDSL statements against the computed ledger).
 *
 * Only on-device ids, the statement date, the printed quantity
 * and the printed value (null = not printed, never ₹0) are kept.
 * No names, no PANs, no folio numbers: the account/instrument
 * rows already in the encrypted ledger supply the labels.
 */
data class StatementSnapshot(
    val batchId: UUID,
    val accountId: UUID,
    val instrumentId: UUID,
    val personId: UUID?,
    val asOf: LocalDate,
    val quantity: BigDecimal,
    val statementValue: BigDecimal?,
    /** Ingest SourceKind name of the statement that printed it. */
    val sourceKind: String,
)

/**
 * Persisted statement snapshots, one encrypted row per import
 * batch in the existing `feed_state` key/value table.
 *
 * Why not a dedicated table yet: a new table is a DB v7 schema
 * change, and this repo's migration policy requires the Room
 * schema JSON to be generated and a migration test to run
 * before it ships (see core/database Migrations.kt) — neither
 * can be verified without a Gradle build. Why not DataStore
 * preferences: quantities/values are ledger amounts, and
 * AppPreferences is unencrypted by design (its own rule is
 * "no amounts or names"). `feed_state` lives inside the
 * SQLCipher database, is written in the same transaction as
 * the import commit, is wiped by delete-all and by backup
 * restore (snapshots describe the old ledger and are not in
 * the backup file), and feed bookkeeping writes only upsert
 * their own keys, so snapshot rows are never clobbered.
 * The v7 table remains the follow-up; the codec below is the
 * row shape it should adopt.
 *
 * Undo: rows stay with their batch and readers filter to
 * COMMITTED batches (the cancelled-leg memory pattern), so
 * undoing an import removes its balances from Reconcile
 * without deleting audit history.
 */
object StatementSnapshotStore {

    /** Key prefix; one row per batch: `prefix + batchId`. */
    const val KEY_PREFIX = "statement_snapshots_v1:"

    fun keyFor(batchId: UUID): String = KEY_PREFIX + batchId.toString()

    /**
     * Closing balances a preview states, resolved to ledger
     * account/instrument ids. [resolve] returns
     * (accountId, instrumentId, personId) or null when identity
     * is unknown/ambiguous — ambiguous rows are skipped, never
     * filed under a guessed account.
     *
     * Mirrors statementClosingLines: opening lots and
     * snapshot-reconcile opening balances are not closing
     * lines. A holding that prints closingUnits (detailed CAS)
     * contributes that figure even when its own quantity is
     * the opening balance, but then its own as-of date is the
     * opening date, so the closing figure is dated by the
     * statement period end (or valuation date), never by the
     * opening date. Detailed CAS emits both a closing holding
     * and a snapshot-reconcile holding for one folio/scheme;
     * duplicates for the same account/instrument/date collapse
     * to one snapshot, preferring the real closing line (the
     * one carrying the printed value). Undated balances are
     * skipped: a balance with no statement date cannot be
     * reconciled against the ledger on a date, and inventing
     * one (import day) would fake mismatches.
     */
    fun capture(
        batchId: UUID,
        preview: ImportPreview,
        resolve: (ParsedHolding) -> Triple<UUID, UUID, UUID?>?,
    ): List<StatementSnapshot> {
        // Keyed by account/instrument/date; the Boolean is
        // "came from an opening-like holding" so a real closing
        // line wins the duplicate collapse either way round.
        val byKey = LinkedHashMap<
            Triple<UUID, UUID, LocalDate>,
            Pair<StatementSnapshot, Boolean>,
            >()
        for (holding in preview.holdings) {
            val kind = holding.rawFields["holdingKind"]
                ?.trim()?.lowercase()
            val openingLike = kind == "opening" ||
                kind == "snapshot-reconcile" ||
                holding.rawFields["snapshotReconcile"] == "true"
            val closingUnits = holding.rawFields["closingUnits"]
                ?.toBigDecimalOrNull()
            val quantity = when {
                closingUnits != null -> closingUnits
                openingLike -> null
                else -> holding.quantity
            } ?: continue
            if (quantity.signum() < 0) continue
            fun rawDate(key: String): LocalDate? =
                holding.rawFields[key]?.let {
                    runCatching { LocalDate.parse(it) }.getOrNull()
                }
            val asOf = if (openingLike) {
                // closingUnits on an opening-like holding: the
                // holding's own date is the opening date, so
                // only a stated period end / valuation date can
                // date the closing figure.
                rawDate("periodEnd") ?: preview.periodEnd
                    ?: rawDate("valuationDate")
            } else {
                holding.asOfDate ?: rawDate("valuationDate")
                    ?: rawDate("periodEnd") ?: preview.periodEnd
            } ?: continue
            val (accountId, instrumentId, personId) =
                resolve(holding) ?: continue
            val snapshot = StatementSnapshot(
                batchId = batchId,
                accountId = accountId,
                instrumentId = instrumentId,
                personId = personId,
                asOf = asOf,
                quantity = quantity,
                // The printed valuation belongs to the closing
                // quantity; when the quantity came from
                // closingUnits on an opening-balance holding the
                // valuation still prices the closing units.
                statementValue = holding.currentValue
                    ?.takeIf { it.signum() >= 0 },
                sourceKind = preview.source.name,
            )
            val key = Triple(accountId, instrumentId, asOf)
            val existing = byKey[key]
            if (existing == null ||
                (existing.second && !openingLike) ||
                (existing.second == openingLike &&
                    existing.first.statementValue == null &&
                    snapshot.statementValue != null)
            ) {
                byKey[key] = snapshot to openingLike
            }
        }
        return byKey.values.map { it.first }
    }

    /**
     * Line codec: `accountId|instrumentId|personId|asOf|qty|value|sourceKind`
     * per line, empty field = null. Every field is an id, date,
     * decimal or enum name, so no escaping is needed. Malformed
     * lines are dropped, never guessed.
     */
    fun encode(snapshots: List<StatementSnapshot>): String =
        snapshots.joinToString("\n") { s ->
            listOf(
                s.accountId.toString(),
                s.instrumentId.toString(),
                s.personId?.toString().orEmpty(),
                s.asOf.toString(),
                s.quantity.toPlainString(),
                s.statementValue?.toPlainString().orEmpty(),
                s.sourceKind,
            ).joinToString("|")
        }

    fun decode(batchId: UUID, value: String): List<StatementSnapshot> =
        value.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split('|')
            if (parts.size != 7) return@mapNotNull null
            runCatching {
                StatementSnapshot(
                    batchId = batchId,
                    accountId = UUID.fromString(parts[0]),
                    instrumentId = UUID.fromString(parts[1]),
                    personId = parts[2].takeIf { it.isNotEmpty() }
                        ?.let { UUID.fromString(it) },
                    asOf = LocalDate.parse(parts[3]),
                    quantity = BigDecimal(parts[4]),
                    statementValue = parts[5].takeIf { it.isNotEmpty() }
                        ?.let { BigDecimal(it) },
                    sourceKind = parts[6].ifBlank { "UNKNOWN" },
                )
            }.getOrNull()
        }.toList()

    /** Entity for the commit transaction; null when nothing to keep. */
    fun entityFor(
        batchId: UUID,
        snapshots: List<StatementSnapshot>,
        at: Instant,
    ): FeedStateEntity? = snapshots.takeIf { it.isNotEmpty() }?.let {
        FeedStateEntity(keyFor(batchId), encode(it), at)
    }

    /**
     * All snapshots whose batch is in [committedBatchIds],
     * ordered by batch commit time (oldest first) so a newer
     * statement for the same account/instrument/date wins the
     * reconcile dedupe, exactly like re-entering a balance.
     */
    fun observeCommitted(
        db: HomefolioDatabase,
        committedBatchIds: Flow<Map<UUID, Instant>>,
    ): Flow<List<StatementSnapshot>> =
        kotlinx.coroutines.flow.combine(
            db.feedStateDao().observeAll(),
            committedBatchIds,
        ) { rows, committed ->
            rows
                .filter { it.key.startsWith(KEY_PREFIX) }
                .mapNotNull { row ->
                    val batchId = runCatching {
                        UUID.fromString(row.key.removePrefix(KEY_PREFIX))
                    }.getOrNull() ?: return@mapNotNull null
                    val committedAt = committed[batchId]
                        ?: return@mapNotNull null
                    committedAt to decode(batchId, row.value)
                }
                .sortedBy { it.first }
                .flatMap { it.second }
        }
}
