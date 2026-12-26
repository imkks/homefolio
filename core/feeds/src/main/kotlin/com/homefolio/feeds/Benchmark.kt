package com.homefolio.feeds

import java.util.UUID

/**
 * The Nifty 50 benchmark proxy and why this source was chosen.
 *
 * Chavanni compares TWR against Nifty 50 TRI. The official TRI history
 * (niftyindices.com) is served by an undocumented POST backpage endpoint,
 * and NSE's daily `ind_close_all_<DDMMYYYY>.csv` archive is one bulk file
 * per trading day carrying the *price* index only — building a series
 * would mean hundreds of requests and would understate the benchmark by
 * excluding dividends. Yahoo (^NSEI) is undocumented with unresolved ToS,
 * already fallback-only here.
 *
 * Instead: the NAV history of one fixed, public Nifty 50 index fund —
 * UTI Nifty 50 Index Fund, Direct Plan, Growth (AMFI scheme code 120716,
 * ISIN INF789F01XA0) — from mfapi.in, the same documented public endpoint
 * and parser already verified live for NAV history
 * (docs/feeds-verification.md). One request returns the full daily
 * history. A growth-plan index fund NAV tracks the TRI minus its expense
 * ratio and tracking difference, so it is labelled a proxy everywhere it
 * is shown, never "the Nifty 50 TRI" itself.
 *
 * Privacy: the scheme code is a constant, identical for every user; the
 * request contains nothing derived from the user's holdings (unlike a
 * per-holding mfapi lookup). It is still consent-gated, toggleable via
 * [FeedSource.BENCHMARK_NIFTY50], and every attempt is request-logged
 * with the fixed scheme code stated plainly.
 */
object NiftyBenchmark {
    /** AMFI scheme code: UTI Nifty 50 Index Fund — Direct Plan — Growth. */
    const val SCHEME_CODE: String = "120716"
    const val ISIN: String = "INF789F01XA0"
    const val DISPLAY_NAME: String = "Nifty 50 (index fund proxy)"
    const val SOURCE_LABEL: String =
        "UTI Nifty 50 Index Fund, Direct Growth NAV via mfapi.in — " +
            "tracks Nifty 50 TRI minus fund costs"

    /**
     * Fixed on-device instrument id under which benchmark NAV observations
     * are cached in the Room prices table (which requires an instrument
     * row). It is not a holding: no ledger event ever references it, and
     * the app layer excludes it from holdings/instrument lists.
     */
    val INSTRUMENT_ID: UUID = UUID.fromString("00000000-0000-4000-8000-0000000be50f")

    /** How much history one fetch asks for when the cache is empty. */
    const val HISTORY_YEARS: Long = 10
}
