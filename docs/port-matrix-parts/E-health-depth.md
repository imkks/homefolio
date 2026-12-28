# Stream E — data health / reconciliation / corporate actions / instrument depth / people

Date: 28 Dec 2026. Method: static plain-text reading only.
Chavanni: `~/workspace/analysis/chavanni` (nothing run).
Homefolio: `~/workspace/homefolio-android` v0.4.1 (versionCode 16), before this stream.
Read first: `docs/feature-gap-vs-chavanni.md`, `docs/bug-sweep-v038.md`.
Status: **Ported** (already present, or ported by this stream — marked †),
**Partial**, **Missing**, **Excluded** (server/cloud/webhook/plugin by design).
This stream did not build, did not bump the version, and did not touch
tax/import/feeds/ledger-core beyond minimal hooks (state holder, manual
forms, holding-detail wiring, preferences).

New code: `app/.../feature/healthdepth/HealthDepth.kt` (pure logic),
`app/.../feature/datahealth/HealthDepthSection.kt` (alerts / reconcile /
proposal / coverage UI), extensions to `DataHealth.kt`,
`DataHealthScreen.kt`, `ManualForms.kt`, `HomefolioState.kt`,
`HoldingDetailScreen.kt`, `AppPreferences.kt`.
Tests: `HealthDepthTest` (16 tests), `DataHealthDepthTest` (4 tests).
Not compiled or run in this stream (no-build instruction) — integration
must compile and run the suite.

## 1. Data health (`core/analytics/data_health.py`, `core/ledger/quality.py`)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 1 | Unknown cost / purchase date groups | Ported | `DataHealth.kt` UNKNOWN_COST / UNKNOWN_DATE |
| 2 | Missing / stale / future / undated price | Ported | MISSING_PRICE / STALE_PRICE (2-day limit) |
| 3 | Unclassified MF tax class | Ported | UNCLASSIFIED_MF_TAX, override-aware in screen |
| 4 | Possible duplicates (dedup identity + identical entries) | Ported | POSSIBLE_DUPLICATE; bug-sweep v0.3.8 pre-dedup fix kept |
| 5 | Missing instrument / account identifiers | Ported | MISSING_IDENTIFIER |
| 6 | Oversold / unmatched disposal | Ported † | OVERSOLD from `ProjectionResult.issues` |
| 7 | Sale proceeds unknown (disposal reasons) | Ported † | SALE_PROCEEDS_UNKNOWN from `realizedGains` |
| 8 | FD snapshot/stale balance (395d, past maturity) | Ported † | BALANCE_STALE + `InstrumentDepth.fdStaleReason`; maturity read from composed name suffix |
| 9 | EPF/PPF/NPS/cash balance age | Ported † | BALANCE_STALE at ≥395d snapshot age |
| 10 | SGB past maturity still open | Ported † | BALANCE_STALE via `SgbTranches.lookup` |
| 11 | Statement source due (CAS/broker 35d, CSV 90d) | Ported † | STATEMENT_STALE; facts from committed import batches |
| 12 | Statement coverage gaps | Ported † | `Staleness.coverageGaps`; batch dates are single-day coverage (no coverage interval stored — see Remains) |
| 13 | Feed stale / feed error items | Partial † | Price-feed stale alert (NAV date from stored prices); per-feed run/error facts need feed job state (feeds stream) |
| 14 | Backup missing/old/damaged/second-copy items | Missing | Backup state lives in Privacy/backup area; no last-backup fact exposed to DataHealth. Needs a backup-facts hook from that stream |
| 15 | ISIN-link suggestions (similar names) | Ported † | ISIN_LINK_SUGGESTION, suggestion only |
| 16 | Folio-choice / demat-link unverified | Missing | No broker↔folio/demat account-link model in Homefolio (gap §1 P1); needs account-links schema |
| 17 | Possible double count (broker vs depository) | Ported † | POSSIBLE_DOUBLE_COUNT, conservative snapshot-vs-trades shape, report-only |
| 18 | Look-through coverage reasons | Missing | No look-through engine/disclosure data (Wave 1, other stream) |
| 19 | Tax-row / income quality reasons (EPF split etc.) | Partial | Tax screen owns its left-outs; EPF split validation ported in manual form, not surfaced as health items |
| 20 | Token expiry / plugin paused items | Excluded | Server tokens/plugins; offline app has neither |
| 21 | Complete-value summary, ranked items, scope | Partial | Counts/affected/incomplete + scope chips exist; no priced-complete-value share or value-ranked ordering |

## 2. Reconciliation (`compute_reconcile`, `settlement.py`, ReconcilePage)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 22 | Per-import closing-total reconciliation | Ported | `ImportReviewDecisions.reconcileStatement` + card (pre-existing) |
| 23 | Latest statement balance vs ledger units, match/mismatch/can't compare | Ported † | `Reconcile.compute`; manual statement check in Data health UI |
| 24 | Demat grouped by person (double count can't look like match) | Ported † | `Reconcile.compute` demat grouping + per-account breakdown |
| 25 | Different statement dates never summed silently | Ported † | CANT_COMPARE with dates named |
| 26 | Corporate-action hint explaining a difference | Ported † | `Reconcile.corporateActionHint` (recorded + common ratios) |
| 27 | Persisted statement snapshots + complete-CAS zero balances | Missing | Import does not retain closing snapshots; needs import/schema work (import stream) |
| 28 | Settlement matching (broker↔demat 5-day), unsettled-sale note | Missing | Needs account links + settlement model (ledger-core/import) |
| 29 | Outside-broker hint | Missing | Needs account-link "outside demat" flag |

## 3. Corporate actions (`ledger/corporate_actions.py`, proposer, sync, coverage)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 30 | Manual bonus/split entry + preview | Ported | Transaction form + `addCorporateAction` (pre-existing) |
| 31 | Strict NSE purpose parser (bonus/FV split/consolidation) | Ported † | `CorporateActions.parsePurpose`; paste field in form + proposal UI |
| 32 | Notice kinds (demerger/merger/rights/capital reduction/unparseable) | Ported † | Notice, never a guessed ratio |
| 33 | Pending-bonus fraction note | Ported † | `fractionPreview` in form + proposal |
| 34 | Unusual bonus (>2:1) + ex/allotment date notes | Ported † | `unusualWarning`, `dateNote` (dateNote tested; UI shows unusual + fraction) |
| 35 | Coverage summary (held vs matchable, checked-through) | Ported † | `coverageSummary`; honest "not checked automatically yet" |
| 36 | Proposer queue with approval (change-set backed) | Ported † | Proposal section in Data health; approve appends via existing path; already-recorded ±45d guard |
| 37 | Demerger/merger/ISIN-change actions, cost split, cycle checks | Missing | Ledger model has only Bonus/Split events; needs ledger-core event types |
| 38 | Edit/delete a recorded corporate action | Partial | Generic event reversal exists in detail; no ratio edit |
| 39 | NSE/BSE corporate-action feed sync + backfill | Missing | Feeds stream; consent-gated feed + storage needed |
| 40 | Price-ratio cross-check of proposals | Missing | Needs price history around ex-date (feeds) |

## 4. Instrument depth (NPS/EPF/PPF/FD/SGB, manual accounts)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 41 | Balance snapshot entry (EPF/PPF/NPS/FD/cash) | Ported | `addManualBalance` (pre-existing) |
| 42 | NPS tier I/II, asset class E/C/G/A, manager, scheme code validation | Ported † | `InstrumentDepth.validateNps` + form fields; terms composed into visible name (no metadata column) |
| 43 | NPS PRAN masking, Tier-I locked note | Ported † | `maskPran`, locked suffix; PRAN entry field not added (no account-identifier hook in balance flow) |
| 44 | NPS contribution split (employee/employer/voluntary = total) | Ported † | `contributionSplitError`, wired for EPF form; NPS units/NAV model still snapshot |
| 45 | NPS scheme change / charges / NAV feed | Missing | Needs NPS unit model + feed (feeds stream) |
| 46 | EPF employee/employer split validation | Ported † | Form fields + split error |
| 47 | Provident derivation; unexplained balance ⇒ invested unknown | Ported † | `providentSummary` (logic + tests; form preview not wired) |
| 48 | FD terms: reference mask, rate 0–100, maturity ≥ opening | Ported † | `validateFdTerms` + form; suffix in name |
| 49 | FD detailed ledger (contribution/interest/withdrawal cycles) | Partial † | Interest/dividend/fee manual entries + repeat-monthly added; balance remains snapshot-priced, no cash-ledger quantity model |
| 50 | SGB tranche table, issue/maturity flags | Ported | `core/tax/SgbTranches` (pre-existing) |
| 51 | SGB accrued coupon + dirty→clean price | Ported † | `sgbAccruedInterest`/`sgbCleanPrice`; form fields clean the entered price; feed prices not cleaned (feeds stream) |
| 52 | SGB interest/redemption tracking | Partial | Interest entry exists; past-maturity health item; no coupon schedule |
| 53 | Dividend/interest/fee manual entry | Ported † | New transaction choices + edit mapping |
| 54 | Repeat-monthly (SIP/EPF/PPF/FD), skip existing dates | Ported † | `monthlyDates` + `addRepeatMonthly` + form field |
| 55 | Duplicate entry one month later | Partial † | `duplicateDate` logic + tests; no Duplicate button in detail yet |
| 56 | Custom assets / RSU / foreign currency | Missing | Product choice (gap §1 P2); foreign model known-issue in bug sweep |

## 5. People (`ingest/accounts.py`, settings reassign, account_labels)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 57 | Multi-person scope, masked PAN only | Ported | PanScope + PanMasking (pre-existing) |
| 58 | Account label masking (incl. PRAN) | Ported † | `AccountLabels.label`, used in health context |
| 59 | Reassign account to another person, entries move | Ported † | `saveAccount` owner change → reversal+recreate under new person; NPS same-PRAN accounts together |
| 60 | Joint-holder routing rules | Ported † | `PeopleDepth.jointRouting` logic + tests; no joint-holder storage/UI to route with |
| 61 | Possible joint account detection | Ported † | Same masked identifier under two people → PEOPLE_SUGGESTION |
| 62 | Merge/split person | Partial † | Merge suggestion + mask-collision warning; no merge action (needs event/person rewrite decision) |
| 63 | Owner mismatch surfacing | Ported † | OWNER_MISMATCH health group |
| 64 | HUF/minor/nominee | Missing | Not modelled in either app |

## 6. Alerts (`alert_rules.py`, `alerts.py` offline parts)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 65 | 5 typed rules, config validation bounds | Ported † | `Alerts.validateConfig` mirrors Chavanni bounds |
| 66 | Holding concentration (+ valuation-unknown variant) | Ported † | Family scope in UI; per-person scope in logic |
| 67 | Statement stale + coverage gap alerts | Ported † | From import batches |
| 68 | Price feed stale alert | Partial † | NAV date only; other feeds need feed facts |
| 69 | Corporate-action review alert | Ported † | Logic; UI passes 0 pending (proposals are immediate, no queue storage) |
| 70 | 112A headroom alert (window + threshold) | Ported † | Logic; UI does not pass headroom (tax stream hook) |
| 71 | Dismiss / snooze / reopen / auto-resolve lifecycle | Ported † | Dismissals persisted in preferences (keys only); snooze in-memory; auto-resolve by re-evaluation |
| 72 | Webhook/Telegram/ntfy/Discord/Slack delivery, privacy guard | Excluded | Nothing leaves the phone by design |
| 73 | Alert rule settings UI (enable/severity/thresholds) | Partial † | Concentration threshold chips only; rest use defaults |

## 7. Change sets (`change_sets.py`)

| # | Capability | Status | Evidence / notes |
|---|---|---|---|
| 74 | Op validation + caps (20 ops, label/reason bounds) | Ported † | `ChangeSets.validate` |
| 75 | Describe ops in plain words | Ported † | `ChangeSets.describe`, proposal UI |
| 76 | Canonical fingerprint / dedup key | Ported † | SHA-256 over canonical op text |
| 77 | Expected-state mismatch check before apply | Ported † | `expectedMismatches` logic + tests |
| 78 | Already-recorded corporate action (±45d) | Ported † | Proposal approval guard |
| 79 | Preview impact (holdings/gains), apply/undo change set | Partial | Proposal preview shows quantity/fraction; generic reversal is undo; no multi-op apply/undo or gains impact |
| 80 | External proposer submission (MCP/plugin queue) | Excluded | No server/plugins by design |

## Counts

80 rows: **Ported 54** (of which † this stream: 44), **Partial 11**,
**Missing 12**, **Excluded 3**.
(Pre-existing Ported: rows 1–5, 22, 30, 41, 50, 57.)

## Remains, and why

- **Schema-bound**: instrument/account metadata column (NPS/FD terms are
  composed into the visible name until then), account links
  (folio/demat choice, settlement, outside-broker), joint-holder storage,
  persisted statement snapshots, corporate-action feed storage,
  demerger/merger/ISIN-change event types. Each needs a DB migration +
  backup-format change coordinated across streams — deliberately not
  done unilaterally here.
- **Other-stream hooks**: backup-facts for health items, per-feed
  run/error facts, 112A headroom value, SGB feed-price cleaning, NPS NAV.
- **UI leftovers**: duplicate-entry button, alert settings beyond
  concentration, provident form preview, PRAN entry on NPS balance flow,
  merge-person action.
- **Verification**: not compiled/run (no-build instruction); sample-data
  health counts may rise from the new groups — check `SampleDataTest` /
  `DataHealthTest` expectations at integration.
