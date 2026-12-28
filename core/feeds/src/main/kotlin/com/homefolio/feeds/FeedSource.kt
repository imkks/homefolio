package com.homefolio.feeds

import java.time.Instant

/**
 * Public price sources Homefolio may talk to. There is no Homefolio server:
 * every entry here is a public endpoint operated by someone else, which is
 * exactly why consent + per-source toggles gate all of them.
 *
 * [identifiersSent] is the complete list of user-derived identifiers a
 * request to this source may contain. PAN, holdings, quantities and amounts
 * are never sent to any source, ever.
 */
enum class FeedSource(
    val displayName: String,
    val host: String,
    val identifiersSent: String,
    /** Default toggle once the user grants overall consent. Yahoo is a
     *  fallback on an undocumented endpoint, so it stays opt-in separately. */
    val enabledByDefaultAfterConsent: Boolean,
) {
    AMFI_NAV(
        displayName = "AMFI daily NAV file",
        host = "portal.amfiindia.com",
        identifiersSent = "none — one bulk file with every scheme's NAV; nothing about you is in the request",
        enabledByDefaultAfterConsent = true,
    ),
    MFAPI_HISTORY(
        displayName = "mfapi.in NAV history",
        host = "api.mfapi.in",
        identifiersSent = "mutual fund scheme codes only",
        // Per-scheme lookup: explicit opt-in only. Bulk files are the default.
        enabledByDefaultAfterConsent = false,
    ),
    NSE_BHAVCOPY(
        displayName = "NSE end-of-day bhavcopy",
        host = "nsearchives.nseindia.com",
        identifiersSent = "none — one bulk file with every traded security; nothing about you is in the request",
        enabledByDefaultAfterConsent = true,
    ),
    YAHOO_CHART(
        displayName = "Yahoo Finance chart (fallback)",
        host = "query1.finance.yahoo.com",
        identifiersSent = "stock symbols only (e.g. RELIANCE.NS)",
        enabledByDefaultAfterConsent = false,
    ),
    BENCHMARK_NIFTY50(
        displayName = "Nifty 50 benchmark (index fund NAV history)",
        host = "api.mfapi.in",
        identifiersSent = "one fixed public scheme code (120716, UTI Nifty 50 " +
            "Index Fund) — the same for every user, nothing about your holdings",
        // Fixed public code, not a per-holding lookup: reveals nothing
        // about the user, so it follows the bulk-file default. See
        // Benchmark.kt for the source choice.
        enabledByDefaultAfterConsent = true,
    ),
    BSE_BHAVCOPY(
        displayName = "BSE end-of-day bhavcopy",
        host = "www.bseindia.com",
        identifiersSent = "none — one bulk file with every traded security; nothing about you is in the request",
        // Bulk file like NSE's, but only fetched when a held equity was
        // not priced by NSE (BSE-only listings), per Chavanni's policy.
        enabledByDefaultAfterConsent = true,
    ),
    NPS_NAV(
        displayName = "NPS scheme NAV file (Protean CRA)",
        host = "www.npscra.proteantech.in",
        identifiersSent = "none — one bulk file with every NPS scheme's NAV; nothing about you is in the request",
        // Off by default even after consent: Protean's terms do not
        // clearly permit automatic fetching (see NpsNav.kt). Explicit
        // opt-in only, like the per-holding lookups.
        enabledByDefaultAfterConsent = false,
    ),
    EQUITY_METADATA(
        displayName = "NSE index constituents (sector / market cap)",
        host = "nsearchives.nseindia.com",
        identifiersSent = "none — bulk index constituent files, the same for every user",
        // Bulk file, but the app does not fetch it yet (no sector/cap
        // persistence). Off by default so a future fetch never runs
        // under consent granted before this source was disclosed.
        enabledByDefaultAfterConsent = false,
    ),
}

enum class ConsentState { NOT_ASKED, GRANTED, DENIED }

/**
 * Consent + per-source toggle model. Invariant: [canFetch] is false for
 * every source until the user explicitly grants consent — the app must make
 * zero network requests before that (consent sheet first, network after).
 */
data class FeedConsent(
    val state: ConsentState = ConsentState.NOT_ASKED,
    val decidedAt: Instant? = null,
    val toggles: Map<FeedSource, Boolean> = emptyMap(),
) {
    fun isEnabled(source: FeedSource): Boolean =
        toggles[source] ?: source.enabledByDefaultAfterConsent

    fun canFetch(source: FeedSource): Boolean =
        state == ConsentState.GRANTED && isEnabled(source)

    fun grant(now: Instant): FeedConsent =
        copy(state = ConsentState.GRANTED, decidedAt = now)

    /** Toggling a source never implies consent; [canFetch] still gates. */
    fun withToggle(source: FeedSource, enabled: Boolean): FeedConsent =
        copy(toggles = toggles + (source to enabled))

    /** Revoking consent also clears toggles so re-granting starts from defaults. */
    fun revoke(now: Instant): FeedConsent =
        FeedConsent(state = ConsentState.DENIED, decidedAt = now)
}
