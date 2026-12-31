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
    /** Default toggle once the user grants overall consent. Per-holding
     *  mfapi/Yahoo lookups default ON under that grant (Chavanni
     *  lookups.py: per_holding_lookups_enabled defaults true, user may
     *  turn them off); they only run for a held instrument the bulk
     *  files did not price. NPS/equity-metadata stay off (see below). */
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
        // Per-scheme fallback, on under the overall grant (disclosed in
        // the consent dialog); Privacy centre can switch it off.
        enabledByDefaultAfterConsent = true,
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
        // Per-symbol fallback, on under the overall grant (disclosed in
        // the consent dialog); Privacy centre can switch it off.
        enabledByDefaultAfterConsent = true,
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
        // Explicit opt-in only, unlike the per-holding lookups.
        enabledByDefaultAfterConsent = false,
    ),
    EQUITY_METADATA(
        displayName = "NSE index constituents (sector / market cap)",
        host = "nsearchives.nseindia.com",
        identifiersSent = "none — bulk index constituent files, the same for every user; " +
            "if the NSE archive fails, the same file is asked from " +
            "www.niftyindices.com (Chavanni equity_metadata.py fallback)",
        // Bulk file, off by default: it was disclosed after the first
        // consent grant, so it must never run under that earlier grant.
        // The user switches it on in Privacy centre / bulk downloads.
        enabledByDefaultAfterConsent = false,
    ),
    HISTORICAL_MF_BULK(
        displayName = "Historical MF NAV archive (captn3m0)",
        host = "api.github.com",
        identifiersSent = "none — one bulk archive with every scheme's NAV " +
            "history, the same download for everyone; only your schemes " +
            "are kept on this phone",
        // Hundreds of MB: explicit opt-in with the size shown, never a
        // default. Release check on api.github.com, archive from
        // github.com (redirects only to GitHub's asset hosts).
        enabledByDefaultAfterConsent = false,
    ),
    MF_PORTFOLIO_BULK(
        displayName = "MF portfolio disclosures archive (captn3m0)",
        host = "api.github.com",
        identifiersSent = "none — one bulk archive with every scheme's " +
            "monthly portfolio disclosure, the same download for " +
            "everyone; only your schemes are kept on this phone",
        // Hundreds of MB: explicit opt-in with the size shown, never a
        // default. Same GitHub hosts as HISTORICAL_MF_BULK.
        enabledByDefaultAfterConsent = false,
    ),
    FUND_COSTS(
        displayName = "Mutual fund expense ratios (TigZig)",
        host = "api.tigzig.com",
        identifiersSent = "none — one bulk file with every scheme's ratios; nothing about you is in the request",
        // Off by default: TigZig licence/terms unknown and no app
        // persistence yet (see FundCosts.kt hesitation).
        enabledByDefaultAfterConsent = false,
    ),
    SBI_FX(
        displayName = "SBI USD exchange rates (public archive)",
        host = "raw.githubusercontent.com",
        identifiersSent = "none — one bulk file with every day's USD rate; nothing about you is in the request",
        // Off by default: no foreign vertical/persistence yet, and a
        // new host must not run under earlier consent.
        enabledByDefaultAfterConsent = false,
    ),
    NSE_CORPORATE_ACTIONS(
        displayName = "NSE corporate-action announcements (PR file)",
        host = "nsearchives.nseindia.com",
        identifiersSent = "none — one bulk file with every announcement; nothing about you is in the request",
        // Off by default: feed tables/proposer not wired in the app
        // yet; explicit opt-in only until that lands.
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

    /**
     * Grant via one Privacy switch: the named [overrides] come on AND
     * every source default applies to the rest — a single switch must
     * not write every other source off (the old consent trap, where
     * AMFI-on silently disabled NSE/BSE/mfapi/Yahoo forever). Explicit
     * toggles recorded before the grant are preserved; [overrides] win
     * over both. Sources whose default is off (NPS, equity metadata)
     * stay off unless named in [overrides].
     */
    fun grantEnabling(
        now: Instant,
        overrides: Map<FeedSource, Boolean>,
    ): FeedConsent = copy(
        state = ConsentState.GRANTED,
        decidedAt = now,
        toggles = FeedSource.entries.associateWith {
            it.enabledByDefaultAfterConsent
        } + toggles + overrides,
    )

    /**
     * Legacy consent-trap signature: GRANTED, exactly one source on,
     * and every other default-on source explicitly switched off. The
     * old single-switch grant wrote that pattern (named source on,
     * all others off), silently disabling the rest forever. A user
     * who deliberately switched sources off one by one can produce
     * the same pattern, which is why repair runs only once ever
     * (persisted flag) and is disclosed, never repeated.
     */
    fun hasLegacyConsentTrapSignature(): Boolean {
        if (state != ConsentState.GRANTED) return false
        val defaultOn = FeedSource.entries.filter {
            it.enabledByDefaultAfterConsent
        }
        // Every default-on source must carry an explicit toggle: a
        // missing row means the default applies, so nothing is trapped.
        if (defaultOn.any { it !in toggles }) return false
        return FeedSource.entries.count { toggles[it] == true } == 1
    }

    /**
     * Repair the trap: default-on sources back on, default-off
     * sources (NPS, equity metadata) left exactly as they are.
     * Consent state and decided-at are untouched.
     */
    fun repairedLegacyConsentTrap(): FeedConsent = copy(
        toggles = toggles + FeedSource.entries
            .filter { it.enabledByDefaultAfterConsent }
            .associateWith { true },
    )

    /** Toggling a source never implies consent; [canFetch] still gates. */
    fun withToggle(source: FeedSource, enabled: Boolean): FeedConsent =
        copy(toggles = toggles + (source to enabled))

    /** Revoking consent also clears toggles so re-granting starts from defaults. */
    fun revoke(now: Instant): FeedConsent =
        FeedConsent(state = ConsentState.DENIED, decidedAt = now)
}
