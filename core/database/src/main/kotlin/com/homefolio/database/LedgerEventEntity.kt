package com.homefolio.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.homefolio.model.EventSource
import com.homefolio.model.Money
import com.homefolio.model.QualityReason
import com.homefolio.model.QualityState
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Discriminator for the single-table ledger; mirrors core:model LedgerEvent subtypes 1:1. */
enum class LedgerEventType {
    BUY, SELL, DIVIDEND, DIVIDEND_REINVEST, INTEREST, SPLIT, BONUS,
    OPENING_LOT, REVERSAL, TRANSFER_IN, TRANSFER_OUT, FEE,
}

/**
 * Append-only ledger event row — the single source of truth for holdings.
 *
 * One polymorphic table rather than a table per event type: replay reads
 * the whole log in one query, ordering/dedup/reversal rules are uniform,
 * and a future backup/export is one event stream. Type-specific columns
 * are nullable and only meaningful for their type (see Mappers.kt, which
 * enforces the per-type shape in both directions and revalidates through
 * the core:model constructors on read, so a corrupt row fails loudly
 * instead of projecting silently wrong figures).
 *
 * Invariants enforced here / by the schema:
 * - Rows are INSERT-only in normal operation. There is no update DAO
 *   method; corrections and import undo append a REVERSAL row whose
 *   [reversalOf] points at the original. The only delete is the
 *   user-confirmed delete-data wipe (see LedgerEventDao).
 * - Dedup identity is the pair ([dedupKey], [occurrenceIndex]), UNIQUE.
 *   SQLite treats NULLs as distinct in a unique index, so manual events
 *   (dedupKey = NULL) never collide, while re-importing the same statement
 *   is an idempotent no-op (INSERT OR IGNORE) and genuinely identical
 *   same-day transactions survive via distinct occurrence indices.
 *   The dedupKey itself must be globally scoped by ingest (source +
 *   masked folio/account + content hash); it must never contain a raw PAN.
 * - [reversalOf] is UNIQUE: an event can be reversed at most once at the
 *   database level (core:ledger also rejects double reversals and
 *   reversals of reversals; the type check stays in the ledger/app layer
 *   because it needs the target row).
 * - Unknown cost/date is NULL, never 0 / epoch. [qualityState] and
 *   [qualityReasons] carry core:model DataQuality so partial data is
 *   labelled, never silently presented as complete.
 * - [businessDate] is the IST calendar date stored explicitly; device
 *   timezone/clock changes cannot rewrite history. [recordedAt] is only
 *   an ordering tie-break.
 * - [personId] is denormalised from the account owner at write time so
 *   PanScope queries (tax is always per-person) are a simple indexed
 *   filter. It may be NULL for unattributed events; per-person scope must
 *   exclude those, never guess a PAN. The repository must keep it
 *   consistent with accounts.person_id.
 * - All money columns share [currency] (INR in V1). The mapper rejects a
 *   domain event whose Money currencies disagree.
 */
@Entity(
    tableName = "ledger_events",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = InstrumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["instrument_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["person_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = ImportEntity::class,
            parentColumns = ["id"],
            childColumns = ["import_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = LedgerEventEntity::class,
            parentColumns = ["id"],
            childColumns = ["reversal_of"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["from_account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["to_account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["dedup_key", "occurrence_index"], unique = true),
        Index(value = ["reversal_of"], unique = true),
        Index(value = ["account_id"]),
        Index(value = ["instrument_id", "business_date"]),
        Index(value = ["person_id", "business_date"]),
        Index(value = ["business_date"]),
        Index(value = ["import_id"]),
        Index(value = ["recorded_at"]),
    ],
)
data class LedgerEventEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "type") val type: LedgerEventType,
    @ColumnInfo(name = "account_id") val accountId: UUID,
    @ColumnInfo(name = "instrument_id") val instrumentId: UUID,
    @ColumnInfo(name = "person_id") val personId: UUID? = null,
    /** IST business (trade/effective) date; NULL = unknown date. */
    @ColumnInfo(name = "business_date") val businessDate: LocalDate? = null,
    @ColumnInfo(name = "recorded_at") val recordedAt: Instant,
    @ColumnInfo(name = "dedup_key") val dedupKey: String? = null,
    @ColumnInfo(name = "occurrence_index") val occurrenceIndex: Int = 0,
    @ColumnInfo(name = "source") val source: EventSource = EventSource.MANUAL,
    @ColumnInfo(name = "quality_state") val qualityState: QualityState = QualityState.COMPLETE,
    @ColumnInfo(name = "quality_reasons") val qualityReasons: Set<QualityReason> = emptySet(),
    /** Import batch that created this event, if any (undo provenance). */
    @ColumnInfo(name = "import_id") val importId: UUID? = null,
    /** REVERSAL only: the event this row negates. Original stays for audit. */
    @ColumnInfo(name = "reversal_of") val reversalOf: UUID? = null,
    @ColumnInfo(name = "reversal_reason") val reversalReason: String? = null,

    // --- Type-specific payload (NULL when not applicable / unknown) ---
    /** BUY/SELL/DIVIDEND_REINVEST/OPENING_LOT/TRANSFER_IN/TRANSFER_OUT quantity (> 0). */
    @ColumnInfo(name = "quantity") val quantity: BigDecimal? = null,
    /** BUY/SELL/DIVIDEND_REINVEST per-unit price; NULL = unknown. */
    @ColumnInfo(name = "price_per_unit") val pricePerUnit: BigDecimal? = null,
    /** BUY/DIVIDEND_REINVEST/OPENING_LOT/TRANSFER_IN total cost incl. charges when known. */
    @ColumnInfo(name = "total_cost") val totalCost: BigDecimal? = null,
    /** SELL net proceeds when known. */
    @ColumnInfo(name = "total_proceeds") val totalProceeds: BigDecimal? = null,
    /** BUY/SELL/DIVIDEND_REINVEST charges when separated by the source. */
    @ColumnInfo(name = "fees") val fees: BigDecimal? = null,
    /** DIVIDEND/INTEREST/FEE amount. */
    @ColumnInfo(name = "amount") val amount: BigDecimal? = null,
    /** DIVIDEND units held at record date, when known. */
    @ColumnInfo(name = "quantity_held") val quantityHeld: BigDecimal? = null,
    /** OPENING_LOT/TRANSFER_IN per-unit cost; NULL = unknown cost. */
    @ColumnInfo(name = "cost_per_unit") val costPerUnit: BigDecimal? = null,
    /** OPENING_LOT/TRANSFER_IN original acquisition date; NULL = unknown. */
    @ColumnInfo(name = "acquired_date") val acquiredDate: LocalDate? = null,
    /** SPLIT/BONUS ratio, e.g. 2:1 split = numerator 2, denominator 1. */
    @ColumnInfo(name = "ratio_numerator") val ratioNumerator: Int? = null,
    @ColumnInfo(name = "ratio_denominator") val ratioDenominator: Int? = null,
    /** TRANSFER_IN origin account, when known/on-device. */
    @ColumnInfo(name = "from_account_id") val fromAccountId: UUID? = null,
    /** TRANSFER_OUT destination account, when known/on-device. */
    @ColumnInfo(name = "to_account_id") val toAccountId: UUID? = null,
    /** FEE description, e.g. "AMC", "DP charge". Never contains a PAN. */
    @ColumnInfo(name = "description") val description: String? = null,
    /** ISO-4217 code applying to every money column on this row. */
    @ColumnInfo(name = "currency") val currency: String = Money.INR,
) {
    init {
        require(occurrenceIndex >= 0) { "occurrenceIndex must be >= 0" }
        require(dedupKey == null || dedupKey.isNotBlank()) { "dedupKey must not be blank" }
        require(reversalOf == null || reversalOf != id) { "an event cannot reverse itself" }
        require((type == LedgerEventType.REVERSAL) == (reversalOf != null)) {
            "reversal_of must be set exactly for REVERSAL events"
        }
        require(currency.length == 3 && currency.all { it.isUpperCase() }) {
            "currency must be an ISO-4217 alpha code"
        }
        // Bound every decimal column so a crafted import/backup value
        // (e.g. 1E+999999999) cannot OOM the plain-string converter or
        // poison projections; see requireSaneDecimal.
        listOf(
            quantity, pricePerUnit, totalCost, totalProceeds, fees,
            amount, quantityHeld, costPerUnit,
        ).forEach { it?.let(::requireSaneDecimal) }
    }
}
