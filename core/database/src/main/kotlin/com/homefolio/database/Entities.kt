package com.homefolio.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Money
import com.homefolio.model.PanMasking
import java.time.Instant
import java.util.UUID

/**
 * Reference-data entities: people, accounts, instruments, settings.
 *
 * Conventions for every entity in this module:
 * - Table/column names are explicit snake_case so raw SQL in DAOs and any
 *   future export/backup format are stable and readable.
 * - Primary keys are on-device UUIDs (TEXT), never auto-increment, so rows
 *   cannot collide across devices when backup arrives.
 * - Money/quantity/price columns are [java.math.BigDecimal] in Kotlin and
 *   TEXT in SQLite (see Converters). Unknown is NULL, never 0.
 * - A raw PAN is never stored, logged, or put in a filename. Only masked
 *   display strings (`ABC****F`, `Folio ••4821`) reach this layer; entity
 *   init blocks reject raw-PAN-shaped values as a last line of defence.
 * - Foreign keys use RESTRICT: reference rows that ledger events point at
 *   cannot be deleted out from under the ledger. Archiving (soft) is the
 *   normal "remove from view" path; hard deletion exists only for the
 *   user-confirmed delete-data plan (see README).
 */

@Entity(
    tableName = "people",
    indices = [Index(value = ["pan_masked"])],
)
data class PersonEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "display_name") val displayName: String,
    /**
     * Masked display only, e.g. "ABC****F" (core:model PanMasking).
     * Deliberately NOT unique: masked values can collide across different
     * PANs, and one person must never be merged into another by a mask.
     * Null = unknown.
     */
    @ColumnInfo(name = "pan_masked") val panMasked: String? = null,
    @ColumnInfo(name = "relationship") val relationship: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    /** Soft-archive: hidden from pickers, history untouched. Null = active. */
    @ColumnInfo(name = "archived_at") val archivedAt: Instant? = null,
) {
    init {
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(panMasked == null || PanMasking.isMasked(panMasked)) {
            "pan_masked must be a masked display string; raw PANs are never stored"
        }
    }
}

@Entity(
    tableName = "accounts",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["person_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["person_id"])],
)
data class AccountEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "person_id") val personId: UUID,
    @ColumnInfo(name = "type") val type: AccountType,
    @ColumnInfo(name = "label") val label: String,
    @ColumnInfo(name = "institution") val institution: String? = null,
    /** Masked folio/account display only, e.g. "Folio ••4821". Never raw. */
    @ColumnInfo(name = "identifier_masked") val identifierMasked: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    @ColumnInfo(name = "archived_at") val archivedAt: Instant? = null,
) {
    init {
        require(label.isNotBlank()) { "label must not be blank" }
        require(
            identifierMasked == null ||
                identifierMasked.any { it == '•' || it == '*' } ||
                // maskAccountRef X-mask, incl. short folio refs (X1234).
                Regex("""^X+.{0,4}$""").matches(identifierMasked) ||
                // Unidentified-account placeholder (ZERODHA-PRIMARY):
                // a label, not a number; must round-trip for dedup.
                Regex("""^[A-Z]+-PRIMARY$""").matches(identifierMasked),
        ) { "identifier_masked must be masked (•, * or XXXX prefix); raw account numbers are never stored" }
    }
}

@Entity(
    tableName = "instruments",
    indices = [
        // One row per ISIN: imports must reuse/merge, not duplicate.
        // SQLite unique indexes admit any number of NULLs, so instruments
        // whose ISIN is not yet known are unaffected.
        Index(value = ["isin"], unique = true),
        Index(value = ["asset_class", "scheme_code"]),
        Index(value = ["asset_class", "symbol"]),
    ],
)
data class InstrumentEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "asset_class") val assetClass: AssetClass,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "isin") val isin: String? = null,
    /** AMC/RTA scheme code for mutual funds (AMFI code). */
    @ColumnInfo(name = "scheme_code") val schemeCode: String? = null,
    /** Exchange symbol for equity/SGB, e.g. "RELIANCE", "SGBFEB32". */
    @ColumnInfo(name = "symbol") val symbol: String? = null,
    /**
     * Which exchange file proved [symbol] on backfill: "NSE" or "BSE".
     * A BSE-proved symbol must be asked on Yahoo as .BO first, never
     * assumed .NS (a BSE-only ticker can collide with an unrelated
     * NSE listing). Null = provenance unknown (user/import supplied,
     * or backfilled before v4); Yahoo then tries .NS, then .BO.
     */
    @ColumnInfo(name = "symbol_exchange") val symbolExchange: String? = null,
    /**
     * AMFI category heading from the NAVAll file (e.g. "Open Ended
     * Schemes(Equity Scheme - Large Cap Fund)"), captured on price
     * refresh for mutual-fund tax classification. Public scheme
     * metadata; null = never seen in a refresh, never guessed.
     */
    @ColumnInfo(name = "amfi_category") val amfiCategory: String? = null,
    /**
     * Sector / market-cap from index constituents or disclosure industry
     * votes (Chavanni instruments.sector/market_cap, DB v7). Public
     * metadata, filled only when empty; null = unknown, never
     * "Unclassified" at rest.
     */
    @ColumnInfo(name = "sector") val sector: String? = null,
    @ColumnInfo(name = "market_cap") val marketCap: String? = null,
    @ColumnInfo(name = "currency") val currency: String = Money.INR,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    init {
        require(name.isNotBlank()) { "name must not be blank" }
        // A blank/garbled ISIN would occupy the unique ISIN index and
        // collide with (or shadow) a real instrument on merge/import;
        // unknown ISIN is NULL. Mirrors core:model Instrument.
        require(isin == null || ISIN_SHAPE.matches(isin)) { "invalid ISIN" }
        require(currency.length == 3 && currency.all { it.isUpperCase() }) {
            "currency must be an ISO-4217 alpha code"
        }
    }

    private companion object {
        val ISIN_SHAPE = Regex("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")
    }
}

/**
 * Singleton settings row (id is always [SINGLETON_ID]).
 *
 * Feed consent, app-lock policy and figure-affecting preferences live in
 * Room (architecture §4), not DataStore, so they share the SQLCipher
 * encryption and the delete-data plan.
 *
 * core:database depends on core:model only (architecture §2 rule 4), so
 * values owned by core:feeds / core:privacy are stored as their enum
 * *names* in TEXT and mapped by the app layer:
 * - [feedConsentState]: core:feeds ConsentState — NOT_ASKED / GRANTED / DENIED.
 *   Default NOT_ASKED: zero network before explicit consent.
 * - [appLockMethod]: core:privacy LockMethod — NONE / DEVICE_CREDENTIAL /
 *   BIOMETRIC_OR_DEVICE_CREDENTIAL (default, mirroring AppLockPolicy).
 */
@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int = SINGLETON_ID,
    @ColumnInfo(name = "feed_consent_state") val feedConsentState: String = "NOT_ASKED",
    @ColumnInfo(name = "feed_consent_decided_at") val feedConsentDecidedAt: Instant? = null,
    @ColumnInfo(name = "app_lock_method") val appLockMethod: String = "BIOMETRIC_OR_DEVICE_CREDENTIAL",
    /** Auto-lock timeout in seconds; 0 = lock immediately. Default 60 (AppLockPolicy). */
    @ColumnInfo(name = "auto_lock_seconds") val autoLockSeconds: Long = 60,
    @ColumnInfo(name = "hide_in_recents") val hideInRecents: Boolean = true,
    @ColumnInfo(name = "mask_amounts_while_locked") val maskAmountsWhileLocked: Boolean = true,
    /**
     * Monotonic counter incremented in the same transaction as every ledger
     * commit/reversal (architecture §5). Derived-state caches key on this;
     * a stale cache is detectable and rebuildable, never authoritative.
     */
    @ColumnInfo(name = "ledger_version") val ledgerVersion: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    init {
        require(id == SINGLETON_ID) { "settings is a singleton row (id=$SINGLETON_ID)" }
        require(autoLockSeconds >= 0) { "autoLockSeconds must be >= 0" }
        require(ledgerVersion >= 0) { "ledgerVersion must be >= 0" }
    }

    companion object {
        const val SINGLETON_ID = 1
    }
}

/**
 * Per-feed-source toggle. [source] is a core:feeds FeedSource name
 * (AMFI_NAV / MFAPI_HISTORY / NSE_BHAVCOPY / YAHOO_CHART). A missing row
 * means "use the source default" (bulk files and per-holding
 * mfapi/Yahoo lookups on once consent is granted; NPS and equity
 * metadata off); the app layer owns that defaulting, exactly as
 * core:feeds FeedConsent.isEnabled does. Toggling never implies consent.
 */
@Entity(tableName = "feed_source_toggles")
data class FeedSourceToggleEntity(
    @PrimaryKey @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "enabled") val enabled: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    init {
        require(source.isNotBlank()) { "source must not be blank" }
    }
}

/**
 * One persisted feed-bookkeeping row (core:feeds FeedStateKeys):
 * bhavcopy no-data days, empty-file retry counts, gap-fill cooldown,
 * lookup attempt times, the one-time consent-trap repair record.
 * Chavanni keeps the same state in `app_settings`; without it every
 * refresh re-asks holiday bhavcopies and re-tries empty files
 * forever. Values are dates/counts/instants and on-device instrument
 * UUIDs only — nothing here is ever sent anywhere. One app-layer
 * tenant shares the table under its own key prefix: per-import
 * statement closing-balance snapshots (ids/dates/quantities/values,
 * StatementSnapshotStore), kept here because a dedicated table is a
 * schema migration and amounts must never sit in unencrypted prefs.
 */
@Entity(tableName = "feed_state")
data class FeedStateEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "value") val value: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    init {
        require(key.isNotBlank()) { "feed_state key must not be blank" }
    }
}
