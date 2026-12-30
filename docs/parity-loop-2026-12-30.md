# Homefolio ↔ Chavanni parity loop — 30 Dec 2026

Direction (Keshav, 30 Dec 2026): Chavanni v0.7.0 (`82c60bf`) works — his
2 CAMS CAS + 2 Zerodha tradebook uploads committed and prices show correctly
there. Homefolio (offline Android; downloads only, nothing leaves the phone)
breaks on all of it: import, holdings, prices. Port Chavanni logic by
line-by-line transliteration, critique-loop until zero *unclassified*
divergences in scope. That is not literal 100% identity, and test counts do
not prove parity — Keshav's same real files on his device are the true test.

Scope: (1) CAMS CAS + Zerodha tradebook import, (2) price download/display
(AMFI, NSE/BSE bhavcopy, Yahoo, post-import trigger, error surfacing),
(3) holdings/overview computation. Other parsers/feeds unaudited this loop
unless listed below.

RAM/queue: host shared/squeezed (146–246 MB available during audit/fix);
Gradle queued until ≥ ~1 GB available, one heavy job at a time.

## Audit verdicts (4 independent agents, read-only diff vs v0.7.0)

### Prices/feeds
URLs + NSE/BSE browser headers already byte-identical to Chavanni — not the
cause. Failure chain: no post-import/app-open refresh trigger; consent
single-switch trap + mfapi/Yahoo default-off; BSE HTTP-200 HTML soft-404
breaks walk-back (kills the fallback that saved Chavanni when NSE 403'd);
imported instruments never backfilled with scheme code/symbol so fallbacks
can never run; empty files recorded as success; no prev_close/gap-fill;
any-series price pick; unaligned scheduler, partial failure = success.

### Overview/ledger
Core `Overview.portfolioTotals` is a faithful port but the app bypasses it
(`PortfolioSnapshotBuilder` re-derives: invested includes unpriced, gain
all-or-nothing, unknowns → ₹0). Per-account vs per-instrument aggregation
(multi-folio CAS diverges), no linked broker↔demat pooling/opening-explained
(CAS+tradebook double-count risk), no same-day intraday netting, pending
bonus/merger/bonus-stripping gaps, stale pre-split price not per-unit
adjusted, day-change window/source rules differ, PAN scope filter-before-FIFO.

### CAMS CAS
Not a transliteration: Chavanni delegates extraction+classification to pinned
casparser; Homefolio reconstructs from PdfBox text with MFCentral
classification. Bugs: layout scoring keeps garbled MF rows, dead-trade gate
skips oracle reversals, no cancelled-leg cross-statement list, bonus/
segregation block rows, detailed-CAMS opening-lot double-count on overlap,
folio/AMC identity lossy, merge key omits AMC/PAN, dedup fingerprint ≠
Chavanni key, running-balance sign from type, out-of-range refusal unported.

### Zerodha tradebook
Standard 13-column single-sheet largely at parity; v0.4.5 zero-unclassified
claim false vs v0.7.0 for: minimal/spaced/Coin header routing, multi-sheet
XLSX sections dropped, identical twin trades batch-deduped, MF-segment kind
lost, malformed rows retained/flipped, symbol-empty/ISIN identity,
duplicate-alias priority reversed, segment/type synonyms, status gate,
dedup key, warnings/coverage.

## Fixes

(filled in as fixer agents report; then independent critique round)

## Tests / build

- Version choice: v0.4.8 / versionCode 23 (v0.4.7/vc22 taken by PR #2 test
  build, not merged here).
- Build state: queued on RAM (see above). Exact command: `./build.sh`
  (check script) once available ≥ ~1 GB; verify signer vs
  `~/workspace/tools/android-debug.keystore` previous APK; not
  device-verified; no push/send from this loop.

## Remaining divergences (classified)

(filled after critique round)

## Device-verification checklist for Keshav

1. Install v0.4.8 over current Homefolio (same signer; data preserved).
2. Import the same 2 CAMS CAS files (password as in mail) — check row
   counts, NeedsReview count, holdings units vs Chavanni.
3. Import the same 2 Zerodha tradebooks — check trades committed, no
   twin/duplicate loss, MF rows classified as MF.
4. After import, prices should refresh automatically (consent prompt if
   not granted): MF NAVs, equity closes, day change present.
5. Compare Summary net worth / invested / gain and per-holding units,
   avg cost, current value against Chavanni for the same files.
6. Re-import one file: should report duplicates, not double holdings.

## Loop execution (30 Dec 2026 afternoon IST)

Audit (4 agents) → fix round 1 (4 agents, disjoint files) → integration →
independent critique (4 new agents, not fixers) → fix round 2 (4 agents) →
integration-2 seams. All tests synthetic; no real data in code/tests/report.

### Fixed round 1+2 (headline)
- Prices: post-import/manual/app-open refresh + queue-one-rerun; consent
  trap fixed + legacy-trap repair, mfapi/Yahoo default-on for bulk misses;
  BSE soft-404 walk-back; ISIN-first + schemeCode/symbol backfill with
  provenance; empty file = failure; prev_close (DB v3) + feed_state (DB v4)
  no-data/empty-retry persistence, gap-fill bounded/cooldown; series hard
  filter; Yahoo split un-adjust + prev_close + .BO fallback; ex-date
  day-change adjustment; held/matter-set refresh; Data Health per-source.
- Overview: snapshot via parity totals (nullable), per-instrument merge,
  merged-row actions split across accounts + CA instrument-wide,
  PersonSummary replay-then-filter + unattributed bucket, intraday netting
  everywhere + speculative slab tax + account-owner attribution, linked
  DEMAT pooling, day-change rules, dust, CA price-adjust dedup.
- Zerodha: literal-signature detection (aliases parse-time only; Coin MF
  not Zerodha per oracle), multi-sheet concatenation gated on signature,
  twin occurrence dedup, MF kind + NSE:SYMBOL identity, exact validation,
  account full-id hash, CSV width guard, SGB tranche table, warnings.
- CAMS: casparser detailed/summary/_classify port over PdfBox word boxes,
  heuristic fallback compared/scored; snapshot-reconcile consumption with
  folio-scoped unexplained-remainder opening lot; resolver hash/AMC/holder
  identity; cancelled legs hash-scoped exact-type removal + undo;
  fingerprint/holding dedup with identity + legacy fallback; holder-only
  fallback PAN; terminal refusal; folio masking in free text.

### Remaining divergences (classified, not silently claimed)
- Missing/large: merger/demerger lot carry, pending-bonus valuation,
  bonus-stripping tax wiring, FX/foreign vertical, cash/FD balance model,
  MFISIN enrichment DB, MFCentral positioned parser (heuristic only),
  csv_guard quote/multiline subset, transfer lot carry (partial via pooling).
- Intentional-platform: overall price consent gate (Chavanni has none),
  PdfBox AES-256 limitation, masked identity display, unknown-status
  review question vs Chavanni blocking refusal, BSE-when-NSE-fails policy.
- Known limits: CA dedup 45-day heuristic, pooling DEMAT+DEMAT same-owner
  only, legacy account first-claim ambiguity, heuristic CAS parse cost.

### Build state
Version v0.4.8 / versionCode 23 set. Gradle queued: available RAM stayed
~250-510 MB after a brief 1.2 GiB window (integration was running then);
heavy-job rule requires >= ~1 GB. Exact command when slot opens:
`cd ~/workspace/homefolio-android && ./build.sh testDebugUnitTest assembleDebug`
then verify APK signer vs previous (persistent keystore), copy to
Homefolio-debug-v23.apk. Room schemas 3.json/4.json generate on that build.
Not device-verified. No push/send from this loop (parent/Keshav word).

## Feasibility re-audit (30 Dec 2026)

Question (Keshav): check again if something is missing — is anything a
technical problem in achieving it in Kotlin? Plus: for parsing/dedup, is
there a better way than porting in Kotlin (write in language of choice,
compile binary, use that)? Read-only audit, 4 agents, no Gradle.

### Verdict

Kotlin is not the blocker for ~95% of the gap. Almost everything missing is
unfinished porting (pure logic), data-source/licence questions, or product
policy — not Android/Kotlin limits. Genuinely impossible/impractical/N-A
offline: exact-time cron (WorkManager is inexact/Doze-deferred), passkey/
WebAuthn (no server/RP; biometric is the local equivalent), R5 and
certificate-encrypted PDFs, full-market price-history mirroring, webhook
alert delivery under nothing-leaves-phone, MCP/web/multi-device server
features. One report claim is WRONG: "PdfBox AES-256 limitation" —
pdfbox-android 2.0.27.0 contains PDFBox AES-256 V5/R6 decryption
(PDFBOX-1594, since 2.0.0; BouncyCastle only needed for public-key, and it
is already a transitive dep, unexcluded). The app manufactures the limit:
PdfBoxTextExtractor.kt:116-132 labels any error mentioning aes-256/
revision-6/algorithm as UNSUPPORTED_ENCRYPTION. Reclassify to known
bug/unverified; fix = narrow needles + instrumented R6 fixture test.

### Missing beyond the remaining-divergences list (new finds)

Parsers/feeds: entire corporate-action feed vertical absent (NSE PR-zip
sync, dividend announcements, coverage, auto-proposer, missed-ISIN-change
detection — Homefolio only parses a user-pasted purpose string); look-
through disclosure pipeline absent (engine ported, card always empty) and
equity_metadata client unwired (sector/cap never populate); fund_costs
TER/exit-load feed absent; historical bulk archives + 31-Jan-2018 MF FMV
seeding absent (mfapi/Yahoo per-holding only); statement-v1/Chavanni-CSV
narrower (EPF/PPF/NPS/FD/custom skipped, valid USD files refused);
recipes frozen in code (no user install/contribute, INDmoney recipe
missing); BSE scrip->ISIN registry, benchmark Yahoo fallback, NSE legacy
bhavcopy fetch, XLSX used-column pre-check (all S-M).
Ledger/tax: ISIN history/link graph absent (identity assumes ISIN never
changes); reported-sales/holdings-in-doubt absent; sale-order rules absent;
announced dividends absent end-to-end; listed-split detection absent;
explicit account links partial; fund-merger/NPS scheme-change matching
partial; residency (ROR) absent; RSU/ESPP absent entirely; tax-pack
incomplete (no HTML/interest/SGB/EPF/rules/missing-items); rule-evidence
surfacing partial; data-health item families missing; NO Chavanni<->
Homefolio migration (backup formats incompatible, ledger-export archive
explicitly refused on import). Event model has only 10 types — no merger,
cash-movement, FD, NPS-change, RSU, announced-dividend or foreign event
can be represented; that explains most partial/absent below it.
Unaudited-present (port claimed, not line-diffed vs v0.7.0 — same risk
CAMS/Zerodha had pre-loop): NSDL/CDSL CAS, DPC9/UDiFF, Groww/Kuvera/
Upstox/Kotak recipes, column mapper, NPS feed, returns/income/family-
gifts/risk-notes, fund class, FMV-2018, SGB, settlement, alert rules,
backup.

### Classification of every remaining + new divergence

(a) Pure logic, portable, just not done: merger/demerger lot carry (L),
pending-bonus valuation (M), bonus-stripping wiring (M, evaluator exists,
zero main callers), MFCentral positioned parser (M), csv_guard subset
(S-M), transfer/fund-merger/NPS move matching (M/L), ISIN history (M),
reported sales (M/L), sale order (M), account links (M), residency (S),
RSU/ESPP (L, needs event model), tax-pack completeness (M), rule
evidence (S/M), data-health families (M), recipes install/contribute
(M+M), statement-v1 widening (M-L), CA proposer/coverage once feed exists
(M/S), missed-ISIN detection (M), BSE registry (M), benchmark fallback
(S), legacy bhavcopy fetch (S), XLSX pre-check + streaming (S/M),
share-from-mail intents + multi-pick (S), local notifications (S),
password-ZIP via zip4j Apache-2.0 ~0.6MB (S), OkHttp cookie warm-up for
NSE (S), Argon2/scrypt KDF (S/M), biometric-bound strict mode (M),
remaining scheduler jobs as WorkManager+catch-up (M), unaudited-area
critique loops (S-M each).
(b) Android/library: exact cron impossible (above); PdfBox word-box
geometry ceiling (per-glyph pitch rules cannot run — see architecture);
XLSX DOM memory (streaming fix); .xls BIFF + encrypted XLSX unsupported
(openpyxl parity, not platform); WASM plugins feasible only via Chicory
interpreter in separate process, weaker isolation (L); 16KB page-size +
ABI cost applies to any native .so.
(c) Data-source: NSE/Akamai IP blocking (phone residential IP may pass;
datacenter does not; BSE/Yahoo fallbacks exist), fund_costs TigZig
licence unknown, MFISIN DB bundle size/licence/staleness (few-MB asset,
feasible), look-through + historical archives (captn3m0 zstd/SQLite,
multi-GB decompressed caps — heavy/impractical on phone as-is, needs
trimmed held-only subset), NPS Protean terms, Yahoo/mfapi ToS/429,
SBI-FX mirror trust, foreign vertical data (SBI TT archive bundleable).
(d) Policy/product: price consent gate, masked identity, unknown-status
review-vs-refuse, BSE-when-NSE-fails, webhook alerts excluded, MCP/WASM/
external review queue excluded, backup-format incompatibility choice.

### Architecture: parsing/dedup alternatives to Kotlin port

Separate the problems. Dedup/ledger is pure logic + DB, already ported
(Pipeline.kt dedupEdge); no native option improves it — moving it
re-opens parity risk for zero gain. Only PDF extraction is weak: casparser
consumes per-glyph chars from PDFium; PdfBox gives word boxes, so pitch
rules cannot run and column assignment interpolates midpoints. Android
constraint: targetSdk 35 W^X — no exec of binaries from app storage;
native code must ship as .so in APK/AAB (ABI splits, 16KB alignment).
- Status quo PdfBox+Kotlin: 0 size, frozen Jan-2023 upstream, geometry
  divergence permanent.
- PDFium JNI + Kotlin port (RECOMMENDED): same engine/glyph stream as
  casparser/Chavanni via bblanchon prebuilt libpdfium (BSD-3, pinned
  SHA, arm64 16KB-aligned), ~300-500 lines C++ JNI behind existing
  PdfTextExtractor seam (Cas.kt:36-73), +~5MB per-ABI download, PdfBox
  droppable later. barteksc PdfiumAndroid is abandonware/not 16KB —
  avoid forks. Effort: days. Risk: own JNI + .so CVE update cadence.
- Chaquopy embedded CPython + real casparser: runtime fine (MIT, 16KB
  since 17.0, W^X compliant), but deps blocked today — no pydantic-core
  (Rust) or rapidfuzz Android wheels in Chaquopy index, pypdfium2 Android
  wheel load under Chaquopy unproven; +15-25MB/ABI, own wheel CI forever.
  Only if exact-upstream becomes hard requirement; gate on 1-day spike.
- Rust UniFFI: mature, but pdfium-render still ships libpdfium; pure-Rust
  PDF lacks glyph fidelity; re-porting ~24k lines ingest = months, parity
  reset. Only if iOS/desktop shared core becomes a goal.
- Go gomobile: experimental, poor positioned-text PDF libs, MuPDF AGPL.
  C++ MuPDF AGPL / Poppler GPL poison closed app; PDFium BSD only.
- WASM: Chicory interpreter feasible, still needs PDFium outside sandbox;
  pointless layer for parsing.
Spike first (2-3 days): vendor libpdfium arm64+x86_64, JNI glyph dump
(unicode/charbox/origin/font name), diff vs pypdfium2 on CAMS/CDSL/
MFCentral PDFs, row yield vs PdfBox path, 16KB + bundle size check.

### Recommended porting order (user impact)

1. Build/device-verify v0.4.8 (queued) — nothing else matters if import/
   holdings/prices still break on Keshav's files.
2. PdfBox AES-256 needle fix + R6 fixture (S); share-from-mail + multi-
   pick (S); password-ZIP zip4j (S). Import friction killers.
3. Corporate-action feed vertical (L, NSE IP risk — BSE/manual fallback)
   + announced dividends + missed-ISIN: silent correctness losses today.
4. PDFium-JNI extractor spike -> glyph-exact CAS/MFCentral (M).
5. ISIN history (M), sale-order (M), account links (M), bonus-stripping
   wiring (M): tax/holdings correctness on messy files.
6. Chavanni<->Homefolio migration path (M/L): ledger-export import.
7. Unaudited-area critique loops (NSDL/CDSL, brokers, mapper, returns).
8. fund_costs/look-through data (licence/archive-size decision first),
   equity_metadata wiring (S-M).
9. Foreign/RSU/ESPP/Schedule FA vertical (L) — product call, biggest
   single block; residency (S) + SBI TT bundle as its foundation.

### Differential fix round (30 Dec 2026 evening IST)
Audit→fix→independent critique→critique-fix, code only, NO Gradle (RAM
92-338 MB). Nothing compile/device-verified.
- Dedup: cross-source conflict (PAN-gated asymmetry), cancelled-leg memory
  (DB v5 import_cancelled_legs, max-not-sum), file-hash already-imported
  (sha256+parser_version, commit-time re-check). Critique H1/H2/M1-M6 fixed:
  TXN_MAP vocabulary folding, PAN-gate fallthrough scoped own-account,
  effective PAN exact, backup legs merge/counts, core undo restores removals.
- Prices: AMFI/NSE/BSE parsers oracle-exact on dropped-row/decimal/damaged-
  house/HTML/future rules (oracle drops most bad rows; HF was keeping).
  Edges: BSE week dates, py splitlines/strip, zip duplicate last-wins,
  csv field limit. Flagged: 32MiB zip cap vs 150MiB, BSE empty-ISIN oracle
  crash not replicated (HF drops row).
- Ledger: paisa allocation remaining-balance order exact (33.33/33.34/33.33).
  Dividend-reinvest marker implemented cross-module (DividendReinvest event,
  DB v6 no-DDL, no external cashflow, dividend income; legacy BUY rows keep
  old treatment until remove+re-import). Flagged: proceeds net-pool vs
  gross/fees/STT, sub-paisa final slice. Merger/demerger pinned known-gap.
- CAS: cancelled TXN_MAP vocab, fees=stamp only (STT rawFields, generic path
  too), payout qty 0, charges=0 exact, ISIN check-digit cap, reversal pool
  excludes review rows, gen_cas oracle pin. TDS now non-committable review
  copy (decision pending Keshav/Shantanu). Flagged Homefolio-better: printed
  ISIN kept, summary (amc,folio) keying, payout price null, opening-lot
  representation incl. no-cost summary classified.
- PipelineTest twins: stale tests, no production bug; assertions preserved
  re-homed to Groww + oracle Zerodha assertions added.
Build slot: ./build.sh testDebugUnitTest assembleDebug (RAM >=1GB), then
device checklist above. DB now v6; Room schemas 3-6 generate on build.

### Feeds/CA/alerts re-critique round (30 Dec 2026, code only, NO Gradle)
Prices AMFI/NSE/BSE/Yahoo verified already looped (differential
prices + fix round) — not redone. New core/feeds transliterations,
all synthetic-tested, none compile/device-verified:
- CorporateActionsFeed: NSE PR-zip bc extraction, routine/classify,
  bc structural + dividend rows, DayShares ISIN matching;
  DividendAnnouncements amount/interim reading; CaRatios
  parseNsePurpose (reduced-fraction strings). Gateway
  nseCorporateActions under new default-off NSE_CORPORATE_ACTIONS.
- FundCosts: TigZig gzip/CSV/terms parser + replacement guards;
  default-off FUND_COSTS. HESITATION: TigZig licence unknown, no
  persistence — do not enable by default without Keshav's call.
- FxRates/FxRateStore: SBI CSV parser, lookup/tax rules, archive
  guards; default-off SBI_FX. No bundled archive/persistence/manual
  entry/foreign wiring.
- HistoricalFeeds: mfapi row parser + cutoff, Yahoo US symbol/chart
  (settled-session, currency, prev-close), benchmark payload +
  TRI-keep rule. Benchmark Yahoo fallback NOT wired in app: no
  price-delete DAO, wiring would mix TRI NAV and index-point scales
  in one series. Indian Yahoo recorded-split max() not passed by
  YahooChartParser — flagged.
- MfPortfolioMatching: scheme-name cleaning/candidate matching.
  Disclosure archive download/storage still absent (zstd multi-GB).
- NPS parser fixed to oracle: older manager rows allowed (newest =
  file date, span <=7d), strict CSV/UTF-8, full-entry filename date,
  one trailing blank line, category-C control chars, event-decimal
  NAV bounds. Equity-metadata CSV fixed to DictReader semantics.
- Alerts (HealthDepth): 02-29 clamp, headroom strictly >, exact
  concentration compare, zero-total unknown, balance-incomplete,
  statement/price dedup keys carry dates, price-feed rule needs
  holdings. Still absent: per-person headroom unknown states,
  per-account statement facts from app caller, AMFI/NPS independent
  feed checks + failed-job note, per-item CA review alerts (caller
  passes no pending count), local notifications (no
  NotificationManager/POST_NOTIFICATIONS anywhere), webhook
  delivery excluded by nothing-leaves-phone.
Absent verticals (remedy/effort): CA feed tables + sync/backfill +
proposer + missed-ISIN (L: Room schema, ISIN history, review queue,
WorkManager catch-up; NSE IP risk, BSE/manual fallback); announced
dividends end-to-end (M, on CA tables); fund-costs persistence +
TER/exit-load UI (M, licence first); equity-metadata persistence +
niftyindices fallback host disclosure (S-M); historical bulk
archives + 2018 FMV (L/data); MF portfolios archive (L/data);
FX/US prices + foreign vertical (L, product call).
Differential: tools/differential/gen_feeds2.py ->
core/feeds differential/feeds2/manifest.json (20 oracle case
groups) + DifferentialFeeds2Test + Feeds2GatewayTest, not run.

## Full file-by-file re-critique loop (30 Dec 2026 evening IST)

File map: docs/file-parity-map-2026-12-30.md — 198/198 Chavanni .py and
215/215 Homefolio .kt accounted. Classification: ported 10, partial 91,
missing 29, server-only-NA 28, intentionally-different 40. Verification:
line-diffed prior loop 18, claimed-unaudited 123, absent 57 at map time;
this loop then line-diffed/fixed parsers (non-CAMS/Zerodha), tax/ledger/
analytics, feeds/CA/alerts, backup/privacy/db/UI-state, with independent
critique (critics not fixers) and critique-fix round. Nothing compile/
device-verified: RAM 75-418 MB available throughout, Gradle queued >=1GB.

Binary/native verdict: weaker/missing flagged, none silently accepted —
PDFium->PdfBox-Android WEAKER (remedy PDFium-JNI M); casparser-isin +
rapidfuzz MISSING (M); scrypt->PBKDF2 WEAKER KDF; zstandard MISSING;
openpyxl->hand-rolled DOM WEAKER; httpx->HttpURLConnection WEAKER
(OkHttp S); pydantic-core->hand-rolled WEAKER; wasmtime MISSING/policy;
password-ZIP neither side (zip4j S). Equivalent/stronger: SQLCipher+Room,
Biometric. Not-needed: uvicorn/FastAPI/MCP/frontend build binaries.

Fixes this loop (headline): Groww derived price, future-date/snapshot
guards, derived-value 15/8 bounds, SGB tranche exactness, statement
currency/bounds; tax lossNotSetOff, same-rate netting, per-section
unrounded tax, fund-class oracle patterns, XIRR u-grid port; CA feed/
fund-costs/FX/historical/MF-matching parser layers (default-off),
fabricated coverage-gap alerts removed, NPS/alert/locale/unicode fixes;
backup benchmark-identity H1, CSV attribution H2, merge/restore/
disclosure/DataHealth fixes. Differential goldens extended: brokers,
tax (81 cases), feeds2 (20 groups).

Remaining classified: foreign/RSU/Schedule FA + INDmoney (product call),
merger/demerger + bonus-stripping wiring, CA tables/proposer/missed-ISIN
(L), ISIN history, cash/FD, Chavanni<->Homefolio migration, MFCentral
positioned parser, CdslCas row body + legacy depository parser unaudited,
Summary/ManualForms/Inbox/HealthDepth internals unaudited, TWR/ordering
partial. Flagged decisions in subsystem reports (TDS, printed-ISIN,
folio keying, zip cap, TigZig licence, consent scope, fund no-category).

Build slot: ./build.sh testDebugUnitTest assembleDebug at RAM >= ~1 GB,
generate Room schemas 3-6, signer check, APK, Keshav device checklist.
