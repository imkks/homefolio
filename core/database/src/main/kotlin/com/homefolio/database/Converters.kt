package com.homefolio.database

import androidx.room.TypeConverter
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.EventSource
import com.homefolio.model.QualityReason
import com.homefolio.model.QualityState
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Room type converters. Storage rules (locked, see README):
 *
 * - [BigDecimal] money/quantity/price -> TEXT canonical decimal string
 *   ([BigDecimal.toPlainString]), never REAL/Double. Scale is preserved
 *   ("10.00" round-trips as scale 2). Unknown stays SQL NULL, never "0".
 * - [UUID] -> TEXT (canonical lower-case form). UUID PKs keep a future
 *   backup/sync from colliding across devices.
 * - [LocalDate] -> TEXT ISO-8601 (`yyyy-MM-dd`). These are IST business
 *   dates stored explicitly; lexicographic order == chronological order.
 *   Unknown date is NULL, never epoch.
 * - [Instant] -> INTEGER epoch milliseconds. Instants are only
 *   recording/ordering metadata, so millisecond precision is enough
 *   (event ordering ties then break on event id, as in core:ledger).
 * - Enums -> TEXT [Enum.name], so a future export/backup stays readable
 *   and renaming a constant is a visible migration, not silent corruption.
 *   Adding a new enum value requires no schema change, but an older app
 *   build reading a newer database would fail on the unknown name;
 *   downgrades are not supported (see Migrations.kt).
 */
class Converters {

    // --- BigDecimal <-> TEXT -------------------------------------------------

    @TypeConverter
    fun bigDecimalToString(value: BigDecimal?): String? =
        value?.also { requireSaneDecimal(it) }?.toPlainString()

    @TypeConverter
    fun stringToBigDecimal(value: String?): BigDecimal? =
        value?.let(::BigDecimal)?.also { requireSaneDecimal(it) }

    // --- UUID <-> TEXT -------------------------------------------------------

    @TypeConverter
    fun uuidToString(value: UUID?): String? = value?.toString()

    @TypeConverter
    fun stringToUuid(value: String?): UUID? = value?.let(UUID::fromString)

    // --- LocalDate (IST business date) <-> TEXT ISO --------------------------

    @TypeConverter
    fun localDateToString(value: LocalDate?): String? = value?.toString()

    @TypeConverter
    fun stringToLocalDate(value: String?): LocalDate? = value?.let(LocalDate::parse)

    // --- Instant <-> INTEGER epoch millis ------------------------------------

    @TypeConverter
    fun instantToEpochMilli(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    fun epochMilliToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    // --- core:model enums <-> TEXT name --------------------------------------

    @TypeConverter
    fun accountTypeToString(value: AccountType): String = value.name

    @TypeConverter
    fun stringToAccountType(value: String): AccountType = AccountType.valueOf(value)

    @TypeConverter
    fun assetClassToString(value: AssetClass): String = value.name

    @TypeConverter
    fun stringToAssetClass(value: String): AssetClass = AssetClass.valueOf(value)

    @TypeConverter
    fun eventSourceToString(value: EventSource): String = value.name

    @TypeConverter
    fun stringToEventSource(value: String): EventSource = EventSource.valueOf(value)

    @TypeConverter
    fun qualityStateToString(value: QualityState): String = value.name

    @TypeConverter
    fun stringToQualityState(value: String): QualityState = QualityState.valueOf(value)

    @TypeConverter
    fun ledgerEventTypeToString(value: LedgerEventType): String = value.name

    @TypeConverter
    fun stringToLedgerEventType(value: String): LedgerEventType = LedgerEventType.valueOf(value)

    @TypeConverter
    fun importStatusToString(value: ImportStatus): String = value.name

    @TypeConverter
    fun stringToImportStatus(value: String): ImportStatus = ImportStatus.valueOf(value)

    /**
     * Set<QualityReason> <-> comma-joined names, sorted for a canonical
     * stored form. Empty set is "" (the column is NOT NULL; "no reasons"
     * is a known fact, unlike an unknown cost/date which is NULL).
     */
    @TypeConverter
    fun qualityReasonsToString(value: Set<QualityReason>): String =
        value.map { it.name }.sorted().joinToString(",")

    @TypeConverter
    fun stringToQualityReasons(value: String): Set<QualityReason> =
        // Blank tokens (trailing comma / whitespace from a hand-edited or
        // partially migrated row) are dropped instead of crashing every
        // ledger read; an unknown reason name still fails loudly.
        value.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapTo(mutableSetOf()) { QualityReason.valueOf(it) }
}

/**
 * Reject absurd magnitudes before [BigDecimal.toPlainString] expands
 * them: a crafted backup/import value like `1E+999999999` has tiny
 * precision but a plain-string form gigabytes long (OOM on insert or
 * export). Real ledger values are far inside these bounds (crore-scale
 * amounts, NAV/quantity scale <= ~8).
 */
internal fun requireSaneDecimal(value: BigDecimal) {
    require(value.precision() <= MAX_DECIMAL_PRECISION) {
        "decimal precision ${value.precision()} exceeds $MAX_DECIMAL_PRECISION"
    }
    require(value.scale() in -MAX_DECIMAL_SCALE..MAX_DECIMAL_SCALE) {
        "decimal scale ${value.scale()} outside +/-$MAX_DECIMAL_SCALE"
    }
}

internal const val MAX_DECIMAL_PRECISION = 40
internal const val MAX_DECIMAL_SCALE = 20
