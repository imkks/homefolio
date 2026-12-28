# Stream D — Feeds + look-through / overlap / sector / market-cap / fee / risk

Date: 28 Dec 2026. Homefolio v0.4.1. Method: static plain-text reading of
Chavanni (`~/workspace/analysis/chavanni`, nothing run) vs Homefolio
`core:feeds` + app. Read first: `docs/feature-gap-vs-chavanni.md`,
`docs/bug-sweep-v038.md`, `docs/feeds-verification.md`.

**Counts: 24 items — 12 Ported, 10 Partial, 2 Missing.**
"Ported" = engine/parser + tests in tree; live-network behaviour is only
claimed where `feeds-verification.md` verified it. This stream did not
build (per instructions); parent integration must run the test suites.

## Matrix

| # | Item | Chavanni evidence | Homefolio evidence | Status |
|---|---|---|---|---|
| 1 | AMFI NAVAll bulk | `core/feeds/amfi.py` (388) | `core/feeds/Parsers.kt` `AmfiNavParser`, live-verified 24-Dec-2026 file; app `PriceRefresh.kt` | **Ported** — plan/option parsed but not persisted (fee audit reads name instead); no ISIN-history resolution |
| 2 | NSE bhavcopy UDiFF | `core/feeds/nse_bhavcopy.py` (643) | `Parsers.kt` `NseBhavcopyParser` (+GB series), gateway + app walk-back | **Ported** — no 14-day gap-fill, no no-data-day registry, no membership table (BSE gating uses this pass's priced set instead) |
| 3 | BSE bhavcopy | `core/feeds/bse_bhavcopy.py` (639) | **new** `BseBhavcopy.kt`, `FeedSource.BSE_BHAVCOPY`, gateway `bseEquityCloses`, app fetch only for equities NSE did not price, Privacy toggle | **Ported** (parser+policy) — scrip→ISIN transition registry and split-price inference not ported; ISIN-first/symbol-fallback matching |
| 4 | MF portfolio disclosures | `core/feeds/mf_portfolios.py` (796): captn3m0 GitHub release `portfolio.db.zst`, zstd, ≤4 GiB decompressed, scheme name matching | **new** `Disclosure.kt` row model + month/weight normalisation; engine consumes rows | **Partial** — download pipeline missing (see Remains) |
| 5 | Equity metadata (sector/mcap) | `core/feeds/equity_metadata.py` (250): NSE index CSVs + ETF classifier | **new** `EquityMetadata.kt` parser/merge/ETF classifier/enrichment, `FeedSource.EQUITY_METADATA`, gateway `equityMetadata` | **Partial** — no app fetch, no sector/cap columns on instruments, niftyindices fallback host not wired |
| 6 | Historical MF NAV | `core/feeds/historical_mf.py` (389): mfapi + captn3m0 bulk archive + 2018 FMV seed | mfapi history/latest parser + gateway; FMV table bundled by tax stream | **Partial** — bulk archive (`.db.zst`) missing, same blocker as #4 |
| 7 | Historical equity | `core/feeds/historical_equity.py` (390): Yahoo chart, split handling, believable-price filter | Yahoo chart parser + opt-in fallback in app | **Partial** — no split-adjusted backfill/gap logic; Yahoo ToS unresolved, stays off by default |
| 8 | NPS NAV | `core/feeds/nps.py` (326): Protean CRA bulk zip, strict parse, off by default (terms) | **new** `NpsNav.kt` strict zip parser, `FeedSource.NPS_NAV` (opt-in only), gateway `npsNavs`, app wiring for NPS instruments with a scheme code, Privacy toggle with terms copy | **Ported** (parser+feed) — NPS scheme model/manual snapshot depth is another stream; matching needs `schemeCode` populated |
| 9 | CA ratio matchers | `core/feeds/ca_ratios.py` (193) | **new** `CaRatios.kt` price/unit matchers + reconcile hint | **Ported** — hint only; nothing auto-records a corporate action |
| 10 | NSE corporate-actions feed | `core/feeds/corporate_actions_nse.py` (837): PR zip `bc*.csv`, purpose classification | — | **Missing** — proposal queue is corporate-actions stream scope; parser not duplicated here |
| 11 | CA sync + coverage | `corporate_actions_sync.py` (213), `corporate_actions_coverage.py` (95) | — | **Missing** — depends on #10 |
| 12 | Per-holding lookups gate | `core/feeds/lookups.py` (23): default **on** | Per-source toggles, mfapi/Yahoo default **off** after consent (`FeedSource.kt`) | **Ported** — stronger than Chavanni (bulk-default) |
| 13 | Immediate missing-price refresh | `core/feeds/immediate.py` (610): background worker after imports/edits | Manual refresh + periodic worker (`PriceRefresh.kt`) | **Partial** — no import-triggered targeted refresh, no attempted-today cache |
| 14 | Benchmark | `core/feeds/benchmark.py` (127): mfapi TRI proxy + Yahoo `^NSEI` fallback, 7-day TRI keep | `Benchmark.kt` + gateway `benchmarkHistory`, same mfapi proxy | **Partial** — no Yahoo index fallback |
| 15 | Look-through engine | `core/analytics/lookthrough.py` (1644) | **new** `LookThrough.kt` `computeLookThrough` | **Ported** — see deviations below |
| 16 | Pairwise fund overlap (SEBI Σmin) | `lookthrough.overlap` + matrix | `fundOverlap` + `overlapMatrix` in report | **Ported** engine — UI blocked on #4 (no fake figures shown) |
| 17 | Sector / market-cap aggregation | lookthrough breakdowns + #5 metadata | `sectorAllocation`/`marketCapAllocation` from exposures | **Partial** — aggregation done; direct-share sector/cap unknown until #5 persists |
| 18 | Asset allocation | `classify_asset_label` buckets in lookthrough/overview | Report buckets from caller labels; app coarse 4-bucket mix pre-existing | **Partial** — no equity/debt/gold-inside-funds split until disclosures + category depth land |
| 19 | Fee / plan audit | `PlanAuditRow` in lookthrough: Regular drag 0.75%/yr capped by TER | `planAudit`/`detectPlanType` in `LookThrough.kt`; Summary card | **Ported** — TER unknown (no feed fills it in either app; Chavanni's is manual/seed only), unknown plan reported, not guessed Direct |
| 20 | Risk notes | `core/analytics/risk_notes.py` (453): 9 rule groups, fingerprint keys, dismiss/snooze | **new** `RiskNotes.kt` all rule groups as pure function; Summary card shows report-derived notes | **Partial** — reconcile/double-count/headroom/LTCG/stale-import inputs exist as DTOs but app does not feed them yet; no dismiss/snooze persistence or UI |
| 21 | Coverage honesty | Uncovered reasons, partial/stale/invalid disclosure, never-100% rule | `UncoveredReason`, same rules in engine + card copy | **Ported** |
| 22 | Disclosure-row classification | `core/ledger/disclosure_rows.py`: ISIN security type, foreign/no-ISIN rules | **new** `Disclosure.kt` `classifyListedRow`/`validIsin`/`isinSecurityKind` | **Ported** |
| 23 | Effective stocks / top-10 | Herfindahl inverse, concentration | `effectiveStocks`, `top10ConcentrationPct` | **Ported** |
| 24 | Look-through UI | Overlap screen, plan-audit table, margin notes | **new** `feature/summary/LookThroughCard.kt` wired into Summary | **Partial** — honest minimal card (coverage, largest exposure/sector/cap, fee audit, top notes, disclosure-not-loaded state); no dedicated overlap screen until #4 |

## Ported this stream

Core (`core/feeds/src/main/kotlin/com/homefolio/feeds/`):
`Disclosure.kt`, `LookThrough.kt`, `RiskNotes.kt`, `BseBhavcopy.kt`,
`NpsNav.kt`, `EquityMetadata.kt`, `CaRatios.kt`; new `FeedSource` entries
`BSE_BHAVCOPY` (bulk, default-on after consent, fetched only when NSE
missed), `NPS_NAV` (**opt-in only** — Protean terms, see `NpsNav.kt`),
`EQUITY_METADATA` (bulk, opt-in until app fetches it); gateway
URL/host/identifier validation + typed fetches for all three; new
`RequestPurpose` values (persisted by name, additive).

App: BSE fallback + NPS blocks in `PriceRefresh.kt` (consent re-read per
source, walk-back over holidays, ISIN-first matching), per-host headers
(BSE browser+Referer, Protean generic UA), Privacy toggles + consent copy,
Summary `LookThroughCard`.

Tests (not run this stream — no-build instruction):
`LookThroughTest` (11), `RiskNotesTest` (4), `NewFeedsTest` (8) in
`core/feeds/src/test/...` covering coverage/partial/stale/invalid/
unpriced/no-ISIN-merge, SEBI overlap, Herfindahl, plan-audit TER cap,
disclosure classification, note rules + dismiss/snooze, BSE/NPS strict
parsing, metadata merge/ETF labels, CA ratios, gateway smuggling guards.

## Deviations from Chavanni (deliberate)

- Fund asset class from AMFI category heading or caller override, not the
  tax classifier: no category ⇒ `UNKNOWN_CLASS` uncovered, never a name
  guess. App passes persisted `amfiCategories`; wiring tax classification
  in as the override is a follow-up.
- Plan type `UNKNOWN` when neither AMFI plan field nor scheme name says
  Direct/Regular (Chavanni defaults Direct); unknown-plan value and its
  unknown drag are reported.
- Engine inputs are explicit DTOs (no ledger dependency in core:feeds);
  same-instrument merging across accounts is the caller's job (Summary
  card does it; one unpriced row ⇒ merged value unknown).
- Risk-note INR compact uses Indian grouping in the fallback.

## Remains + why

1. **MF disclosure download pipeline (#4, blocks #16/#18 UI)** — Chavanni's
   source is a third-party GitHub release: a zstd-compressed SQLite DB,
   up to 4 GiB decompressed, matched to held schemes largely by fuzzy
   name. On-device that needs a zstd decoder dependency, a size/licence/
   ToS decision on redistributing captn3m0's compilation, and scheme
   matching review. Engine + row model + normalisation are ready; the
   Summary card states disclosures are not loaded instead of inventing
   overlap. Alternatives to decide: AMC monthly disclosure files
   (per-AMC formats), AMFI/AMC bulk, or user-imported disclosure CSV.
2. **Equity metadata persistence/fetch (#5/#17)** — needs instrument
   sector/cap columns (DB migration, another stream's surface) plus a
   refresh cadence decision; parser/merge/gateway ready. Until then
   direct-share sector/cap read "Unclassified" in the report.
3. **Corporate-actions feed (#10/#11)** — belongs with the CA proposal
   queue stream; only the pure ratio matchers were ported here.
4. **Risk-note input wiring + dismiss persistence (#20)** — needs
   reconcile/headroom/LTCG/import-age data from their owning streams and
   a dismissed-notes store.
5. **Historical bulk archives (#6), Yahoo backfill depth (#7), benchmark
   fallback (#14), immediate refresh (#13)** — same `.db.zst` blocker as
   #4 for archives; Yahoo stays opt-in until its ToS position is decided.
6. **Live verification** — BSE/NPS/metadata endpoints are ported from
   Chavanni's recipes, not live-checked this stream; NSE header fix also
   still awaits live retest (bug-sweep-v038). Verify BSE CSV shape,
   Protean zip, and index CSVs from a device before release claims.
