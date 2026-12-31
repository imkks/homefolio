package com.homefolio.feeds

import java.time.Instant

/**
 * The only identifiers allowed to leave the phone, modelled as a sealed type
 * so a PAN / amount / holding quantity cannot even be represented in a log
 * entry (or, by construction, in a request built from one).
 */
sealed interface SentIdentifier {
    /** Bulk download (AMFI NAVAll, NSE bhavcopy): nothing user-derived sent. */
    data object NoneBulk : SentIdentifier

    data class SchemeCode(val code: String) : SentIdentifier {
        init {
            require(code.isNotBlank() && code.all { it.isDigit() }) {
                "Scheme code must be digits only"
            }
        }
    }

    data class Symbol(val symbol: String) : SentIdentifier {
        init {
            require(SYMBOL_REGEX.matches(symbol)) { "Not a plain exchange symbol: $symbol" }
            require(!PAN_REGEX.matches(symbol)) { "PAN must never be sent or logged" }
        }
    }

    companion object {
        // NSE symbols: letters/digits plus & - . (e.g. M&M, BAJAJ-AUTO), optional .NS/.BO suffix.
        val SYMBOL_REGEX = Regex("[A-Z0-9&\\-]{1,20}(\\.(NS|BO))?")
        val PAN_REGEX = Regex("[A-Z]{5}[0-9]{4}[A-Z]")
    }
}

enum class RequestPurpose {
    LATEST_NAV_BULK,
    NAV_HISTORY,
    EQUITY_CLOSE_BULK,
    EQUITY_PRICE_FALLBACK,
    BENCHMARK_HISTORY,
    NPS_NAV_BULK,
    EQUITY_METADATA_BULK,
    FUND_COSTS_BULK,
    FX_RATES_BULK,
    CORPORATE_ACTIONS_BULK,
    /** GitHub release check + archive download for a captn3m0 bulk file. */
    BULK_ARCHIVE,
}

enum class RequestOutcome { SUCCESS, HTTP_ERROR, NETWORK_ERROR, BLOCKED_NO_CONSENT, BLOCKED_SOURCE_DISABLED, RATE_LIMITED }

/**
 * One row of the user-visible "what left this phone" log. Deliberately has
 * no URL field (URLs are where identifiers leak), no headers, no body.
 */
data class RequestLogEntry(
    val timestamp: Instant,
    val source: FeedSource,
    val purpose: RequestPurpose,
    val identifiersSent: List<SentIdentifier>,
    val responseBytes: Long,
    val outcome: RequestOutcome,
    val httpStatus: Int? = null,
    /** Host that actually answered (or was blocked on redirect),
     *  when the transport reports one. Host only, never a URL. */
    val finalHost: String? = null,
) {
    init {
        require(responseBytes >= 0) { "responseBytes must be >= 0" }
        require(identifiersSent.isNotEmpty()) {
            "Log must state what left the phone; use SentIdentifier.NoneBulk for bulk files"
        }
        require(
            identifiersSent.none { it is SentIdentifier.NoneBulk } || identifiersSent.size == 1,
        ) { "NoneBulk cannot be combined with real identifiers" }
    }

    /** Human-readable line for the privacy centre. Contains no PAN/amounts by construction. */
    fun describe(): String {
        val ids = identifiersSent.joinToString(", ") {
            when (it) {
                SentIdentifier.NoneBulk -> "nothing about you (bulk public file)"
                is SentIdentifier.SchemeCode -> "scheme code ${it.code}"
                is SentIdentifier.Symbol -> "symbol ${it.symbol}"
            }
        }
        val host = finalHost?.takeIf { it.isNotBlank() && it != source.host }
            ?.let { " · answered by $it" }.orEmpty()
        return "$timestamp · ${source.displayName} · sent: $ids · received $responseBytes bytes · $outcome$host"
    }
}

/** In-memory model; persistence (Room/DataStore) is the app layer's job. */
class RequestLog(private val maxEntries: Int = 500) {
    private val entries = ArrayDeque<RequestLogEntry>()

    init { require(maxEntries > 0) }

    fun record(entry: RequestLogEntry) {
        entries.addLast(entry)
        while (entries.size > maxEntries) entries.removeFirst()
    }

    fun all(): List<RequestLogEntry> = entries.toList()

    fun totalResponseBytes(): Long = entries.sumOf { it.responseBytes }

    fun clear() = entries.clear()
}
