# Bug sweep v0.3.8 (versionCode 13)

Six parallel audit/fix streams (A–F) plus an integration pass. Every fix
landed with regression tests where feasible. Full suite: **449 tests, 0
failures** (model 19, ledger 70, tax 54, ingest 78, feeds 39, privacy 7,
database 8, app 174). APK installs over v0.3.7/v12 (same persistent debug
signature, verified by cert fingerprint); **database migrates v1 → v2**
(`MIGRATION_1_2`, adds persisted AMFI category) with data preserved — no
destructive fallback.

## Headline bugs

- **XIRR annualising sub-year history** into absurd percentages; now a
  simple return with an `annualised` flag, and the UI drops the "p.a."
  label when it is false (Summary + holding detail). Detail XIRR is also
  suppressed when a flow was skipped (unknown amount/date), matching the
  summary left-out rule.
- **Tax**: AMFI category was never persisted in production, so MF tax ran
  on name heuristics only (Batch H). Now stored (DB v2), captured on
  refresh, and round-tripped through backup.
- **Consent**: toggling one feed switch while consent was NOT_ASKED
  granted *all* default-on sources; grant and toggle were separate
  unordered writes; revoking did not stop an in-flight refresh. All three
  fixed (single ordered grant-with-toggles, revoke cancels the manual
  job, refresher re-reads consent per source and before writing).
- **Delete-all** wiped rows but kept the database file and key, so
  deleted data was recoverable from freed SQLCipher pages. Now
  `secure_delete=ON` on every open, and delete-all marks a pending wipe,
  restarts the process, and the next database create destroys file + key
  before opening anything.
- **Backup merge undo** could reverse pre-existing events (merged import
  items kept NEW classification pointing at old events). Downgraded to
  DUPLICATE in the merge plan.
- **App lock**: changing lock settings in Privacy centre relocked the app
  (observer re-registration replayed ON_START as cold start);
  `DEVICE_CREDENTIAL` policy still accepted biometrics; the
  mask-amounts-while-locked knob was never consumed (removed — the lock
  screen never composes amounts, masking is unconditional; DB column and
  backup field kept for compatibility, always true).

## Findings by stream

Severity is the stream's own rating of the worst item in each group.

| Stream | Area | Fix summary | Tests |
|---|---|---|---|
| A Ledger | Returns | TWR dividend/fee handling; XIRR sub-year simple return + `annualised` flag; multi-root XIRR picks root nearest 12%; OpeningLot flows; day-change contributors | ledger 70 |
| A Ledger | FIFO/projection | Acquisition-date FIFO order; corporate-action matching/scale; paisa residual; projector dedup mirrors ledger identity; negative-money validation | (above) |
| B Tax | Classification | Batch H: AMFI category persisted (DB v2 `MIGRATION_1_2`), backup round-trip; explicit override suppresses allocation re-derivation | tax 54 |
| B Tax | Computation | Set-off order, 112A headroom/precision, SGB tranche rules (pre-1 Apr 2026 only 2015-I exempt), dividend pre-2020/115BBDA, boundary dates | (above) |
| C Import | Parsers | Real Groww/Kuvera/Upstox headers, narration ordering, reversals, silent skips → warnings, PAN spacing, CSV/XLSX hardening (XXE/zip-bomb) | ingest 78 |
| C Import | Dedup | Cross-source/folio/occurrence dedup identity | app importing incl. in 174 |
| D Feeds | Transport | NSE per-host browser headers for Akamai 403; 429 Retry-After (seconds + HTTP-date), spacing, backoff | feeds 39 |
| D Feeds | Validation | Future-dated prices rejected, stale-NAV fallback, gateway validation, wrong-instrument checks, ISIN-first bhavcopy, zip/JSON DoS caps (MiniJson depth) | (above) |
| E Dead code | Cleanup | ~480 prod lines removed; InMemory repos moved to tests; `networkDisclosure` removed; colors.xml 13→3; duplicates hoisted; `FeedPriceCacheAdapter` deleted in integration (test-only in prod; category capture lives in the refresher) | — |
| F App/data | Security | F1 lock bypass, F3 key-mint race, F5 DataStore fail-closed, F6 privacy mutation races | app 174 |
| F App/data | Data | F2 benchmark ISIN collision, F4 retry/multi-instance, F7 reversal validation, F8 import mutex, F9 shared flow, F10 decimal/ISIN guards, F11 state-holder safeLaunch | (above) |
| Integration | Leftovers | A p.a. label + detail suppression; D consent semantics/ordering/revoke; E adapter deletion; F B1 merge-undo, B2 tax-override fail-closed, B3 worker cancellation/permanent-retry, B4 lock observer/authenticators/mask knob, B5 atomic restore tail + first-run merge onboarded, B6 backup decode size/row/OOM guards, B7 delete-all file+key destruction | +7 new tests |

## Expectation changes (proven new semantics, not weakened tests)

- `LedgerTaxMapperTest`: explicit tax-class override now withholds fund
  allocation percentages (`fundEquityPct` null) so core:tax cannot
  re-derive a different class.
- `TaxWiringTest` SGB: 2017 tranche redeemed at maturity in Dec 2025 is
  taxable LONG, not EXEMPT — before 1 Apr 2026 only the 2015-I series is
  confirmed exempt under the old text.
- `SampleDataTest`: `xirrSkippedCount` is 1 — the sample's deliberately
  incomplete opening lot is skipped by XIRR and its instrument excluded
  from terminal value (left-out rule).
- DataHealth duplicate signal was a real integration bug, fixed in
  production code: it read `projection.appliedEvents`, which the
  projector now dedups, so a repeated dedup identity could never be
  flagged. It now inspects effective events before dedup.

## Live verification (stream D)

AMFI / mfapi / Yahoo returned 200 with expected shapes. NSE returned 403
with the identifying Homefolio UA; the per-host browser-header fix is
**not yet live-retested**.

## Remaining known issues

- **Real CAS/broker verification** with actual statements still pending
  (top P0; parsers verified against synthetic fixtures only).
- **NSE header fix** needs a live retest from a device/network that
  Akamai accepts.
- **Foreign/RSU holdings**: no foreign-currency model (gap vs Chavanni).
- **Transfer XIRR pairing**: own-account transfers net out, but an
  external gift leg has no amount to value; not modelled.
- **Undated asOf**: holdings with unknown dates are excluded from XIRR
  rather than dated; honest but incomplete.
- **2,094 tracked `core/*/build/` artifacts** in the GitHub repo still
  need untracking from a clone (`**/build/` gitignore prevents new ones).
- **Name/trademark** (Homefolio HIGH risk, Manorfolio fallback) and
  **release engineering** (R8/AAB/release signing) still open.
- Pre-API-30 `DEVICE_CREDENTIAL`-only lock also accepts an enrolled
  biometric (BiometricPrompt limitation on API 26–29); API 30+ restricts
  correctly.
- Core `PriceCache`/`toPricePoint` remain as tested feeds API with no
  production caller after the adapter deletion; delete or wire in a
  future cleanup.
- Not yet device-verified: v0.3.8 install-over-v12, DB v1→v2 migration
  on a real ledger, delete-all restart, consent single-switch flow.
