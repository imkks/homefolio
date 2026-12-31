package com.homefolio.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Bulk-download tables (DB v7): MF portfolio disclosures + the local ISIN
 * registry, filled by the captn3m0 archives / bhavcopy files / index
 * constituents (core:feeds BulkArchives + IsinRecognition).
 *
 * Both tables hold public reference data only — no PAN, folio, quantity
 * or amount. Disclosure rows exist only for held schemes (extracted
 * subset; the archive itself is deleted after extraction). The registry
 * holds every scheme/security the bulk files list, so ISIN recognition
 * works offline after a sync; it is replaceable reference data, never
 * ledger truth, and a failed sync leaves it untouched.
 */

/**
 * One row of a held scheme's monthly portfolio disclosure
 * (Chavanni `mf_portfolio_holdings`). [weight] is percent of NAV as
 * TEXT decimal, quantised to 4dp as Chavanni stores it, signed (a
 * payable/short row keeps its negative sign). [holdingIsin] is as
 * published, "" when the disclosure prints no code (Chavanni
 * `_clean_isin`) — never invented. Replace rule: delete+insert per
 * (scheme, month, source) in one transaction, only when the new file
 * gave usable rows for that scheme.
 */
@Entity(
    tableName = "mf_portfolio_holdings",
    foreignKeys = [
        ForeignKey(
            entity = InstrumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["scheme_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["scheme_id", "month", "source"]),
        Index(value = ["holding_isin"]),
    ],
)
data class MfPortfolioHoldingEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    /** Held instrument (scheme) this disclosure belongs to. */
    @ColumnInfo(name = "scheme_id") val schemeId: UUID,
    /** Disclosure month, yyyy-MM. */
    @ColumnInfo(name = "month") val month: String,
    @ColumnInfo(name = "holding_isin") val holdingIsin: String,
    @ColumnInfo(name = "holding_name") val holdingName: String,
    /** Percent of NAV, TEXT decimal (see Converters). */
    @ColumnInfo(name = "weight") val weight: BigDecimal,
    /** Section/asset-type text as published, e.g. "Equity". */
    @ColumnInfo(name = "asset_type") val assetType: String = "",
    @ColumnInfo(name = "sector") val sector: String? = null,
    @ColumnInfo(name = "market_cap") val marketCap: String? = null,
    @ColumnInfo(name = "is_hedged") val isHedged: Boolean = false,
    /** Chavanni source string: "india_mf_info". */
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Instant,
) {
    init {
        require(Regex("""^\d{4}-\d{2}$""").matches(month)) {
            "month must be yyyy-MM"
        }
        require(holdingName.isNotBlank()) { "holdingName must not be blank" }
        require(source.isNotBlank()) { "source must not be blank" }
        requireSaneDecimal(weight)
    }
}

/**
 * One recognised ISIN (core:feeds IsinRegistryEntry, merged across
 * sources in Chavanni order). [kind] is MF_SCHEME / EQUITY; [source] is
 * the highest-priority source that proved the row (INDIA_MF_INFO /
 * AMFI_NAV / NSE_BHAVCOPY / BSE_BHAVCOPY / EQUITY_METADATA). Unknown
 * fields are NULL, never guessed. [firstSeen]/[lastSeen] carry the BSE
 * scrip-registry observation dates when known.
 */
@Entity(
    tableName = "isin_registry",
    indices = [
        Index(value = ["kind"]),
        Index(value = ["symbol"]),
        Index(value = ["amfi_code"]),
    ],
)
data class IsinRegistryEntity(
    @PrimaryKey @ColumnInfo(name = "isin") val isin: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "name") val name: String? = null,
    @ColumnInfo(name = "amfi_code") val amfiCode: String? = null,
    @ColumnInfo(name = "symbol") val symbol: String? = null,
    /** "NSE" / "BSE" when an exchange file proved [symbol]. */
    @ColumnInfo(name = "exchange") val exchange: String? = null,
    @ColumnInfo(name = "sector") val sector: String? = null,
    @ColumnInfo(name = "market_cap") val marketCap: String? = null,
    @ColumnInfo(name = "scrip_code") val scripCode: String? = null,
    @ColumnInfo(name = "series") val series: String? = null,
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "first_seen") val firstSeen: LocalDate? = null,
    @ColumnInfo(name = "last_seen") val lastSeen: LocalDate? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    init {
        require(ISIN_SHAPE.matches(isin)) { "invalid ISIN" }
        require(kind in KINDS) { "kind must be one of $KINDS" }
        require(source.isNotBlank()) { "source must not be blank" }
    }

    companion object {
        val KINDS = setOf("MF_SCHEME", "EQUITY")
        private val ISIN_SHAPE = Regex("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")
    }
}
