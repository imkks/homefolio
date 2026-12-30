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
 * One end-of-day price observation (NAV / close) for a held instrument.
 *
 * - Keyed by the on-device instrument UUID, with [feedInstrumentKey]
 *   keeping the identifier the price was fetched under (AMFI scheme code
 *   or exchange symbol, as in core:feeds PricePoint.instrumentId) so a
 *   price can be re-matched if instruments are merged. It is never a PAN
 *   or account id.
 * - History is kept (one row per instrument/source/as-of date), not just
 *   the latest: XIRR/TWR and "prices as of <date>" need past observations.
 * - A missing price is an absent row, never a zero price; [price] must be
 *   positive (mirrors core:feeds PricePoint). Valuation of an unpriced
 *   holding is NULL, never valued at cost.
 * - [asOf] is the IST valuation/trade date the price belongs to, not the
 *   download date; [fetchedAt] records when it arrived. The no-regress
 *   rule (an older as-of never overwrites a newer one, e.g. a stale
 *   NAVAll row or a holiday bhavcopy) is enforced by the DAO upsert plus
 *   latest-price queries ordering by as-of first.
 * - Only instruments the user holds (or watches) are persisted. Bulk
 *   files (AMFI NAVAll, NSE bhavcopy) are filtered at write time; storing
 *   every scheme/security would bloat the encrypted DB for no benefit.
 * - [source] is a core:feeds FeedSource name (AMFI_NAV / MFAPI_HISTORY /
 *   NSE_BHAVCOPY / YAHOO_CHART); core:database does not depend on
 *   core:feeds, so the app layer maps it.
 */
@Entity(
    tableName = "prices",
    primaryKeys = ["instrument_id", "source", "as_of"],
    foreignKeys = [
        ForeignKey(
            entity = InstrumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["instrument_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["instrument_id", "as_of"]),
        Index(value = ["as_of"]),
    ],
)
data class PriceEntity(
    @ColumnInfo(name = "instrument_id") val instrumentId: UUID,
    @ColumnInfo(name = "source") val source: String,
    /** IST date this price belongs to. */
    @ColumnInfo(name = "as_of") val asOf: LocalDate,
    @ColumnInfo(name = "price") val price: BigDecimal,
    /**
     * Previous close as printed in the same bhavcopy row (Chavanni
     * prices.prev_close). Null for NAV sources and rows that carry no
     * usable previous close — unknown is NULL, never 0.
     */
    @ColumnInfo(name = "prev_close") val prevClose: BigDecimal? = null,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Instant,
    /** Scheme code / symbol the price was fetched under. Never a PAN. */
    @ColumnInfo(name = "feed_instrument_key") val feedInstrumentKey: String,
    @ColumnInfo(name = "currency") val currency: String = "INR",
) {
    init {
        require(source.isNotBlank()) { "source must not be blank" }
        require(feedInstrumentKey.isNotBlank()) { "feedInstrumentKey must not be blank" }
        require(price.signum() > 0) { "price must be positive; missing prices are absent, not zero" }
        requireSaneDecimal(price)
        require(prevClose == null || prevClose.signum() > 0) {
            "prevClose must be positive when present; unknown is null, not zero"
        }
        prevClose?.let { requireSaneDecimal(it) }
        require(currency.length == 3 && currency.all { it.isUpperCase() }) {
            "currency must be an ISO-4217 alpha code"
        }
    }
}

/**
 * One row of the user-visible "what left this phone" log
 * (core:feeds RequestLogEntry). Every feed attempt is recorded, including
 * consent-blocked ones.
 *
 * Deliberately has no URL, headers, or body column — URLs are where
 * identifiers leak. [identifiersSent] encodes core:feeds SentIdentifier
 * values in a closed vocabulary the app layer produces:
 * `NONE_BULK`, or a comma-joined list of `SCHEME:<digits>` /
 * `SYMBOL:<exchange symbol>`. A PAN, holding, quantity, or amount cannot
 * be represented; the init check additionally rejects PAN-shaped tokens
 * as defence in depth.
 *
 * [source] / [purpose] / [outcome] are core:feeds enum names
 * (FeedSource / RequestPurpose / RequestOutcome), mapped by the app layer.
 */
@Entity(
    tableName = "request_log",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["source", "timestamp"]),
    ],
)
data class RequestLogEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: UUID,
    @ColumnInfo(name = "timestamp") val timestamp: Instant,
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "purpose") val purpose: String,
    @ColumnInfo(name = "identifiers_sent") val identifiersSent: String,
    @ColumnInfo(name = "response_bytes") val responseBytes: Long,
    @ColumnInfo(name = "outcome") val outcome: String,
    @ColumnInfo(name = "http_status") val httpStatus: Int? = null,
) {
    init {
        require(responseBytes >= 0) { "responseBytes must be >= 0" }
        require(identifiersSent.isNotBlank()) {
            "identifiers_sent must state what left the phone; use NONE_BULK for bulk files"
        }
        require(!PAN_SHAPED.containsMatchIn(identifiersSent.uppercase())) {
            "identifiers_sent must never contain a PAN"
        }
    }

    companion object {
        /** Encoding for a bulk download where nothing user-derived was sent. */
        const val IDENTIFIERS_NONE_BULK = "NONE_BULK"

        private val PAN_SHAPED = Regex("""\b[A-Z]{5}[0-9]{4}[A-Z]\b""")
    }
}
