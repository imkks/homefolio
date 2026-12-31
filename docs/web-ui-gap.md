# Homefolio UI vs Chavanni web — gap audit

Date: 30 Dec 2026. Read-only static audit; nothing was run, no Gradle.

**Scope / method**

- Homefolio: `app/src/main/java/com/homefolio/app/feature/*` + `ui/` only
  (paths below are relative to `com/homefolio/app/`).
- Chavanni: `frontend/src/pages/` static text only (Overview, Holdings, Inbox,
  Tax, OverlapRisk, DataHealth, Reconcile, Settings, Auth). The web pages are
  thin shells delegating to `../components/*`, which were **not** read, so web
  features are enumerated at page-composition level: tabs, props/callbacks,
  imported section components, and labels present in the page file itself.
  Sub-features inside a delegated component may exist on web beyond what is
  listed here.
- "Core logic to wire?" is judged only from what the audited Homefolio UI layer
  references (imports of `com.homefolio.ledger/tax/feeds/ingest/model`,
  `data.*`, and logic objects inside `feature/` such as
  `healthdepth/HealthDepth.kt`, `datahealth/DataHealth.kt`,
  `summary/SummaryAnalytics.kt`, `ui/state/HomefolioState.kt`). **Yes** = logic
  already referenced from UI, a screen/section could be wired to it;
  **Partial** = some inputs/primitives exist but a computation or data source
  is missing; **No** = no reference found in the audited layer;
  **N/A** = server/web-only concept with no offline-phone equivalent.
- Status: **Present** ≈ equivalent screen/section exists; **Partial** = exists
  but narrower, buried, or missing the web page's depth/actions;
  **Missing** = no equivalent UI found.

**Headline:** Homefolio already covers the core ledger loop (summary,
holdings + detail, inbox import + review, tax, data health, settings/privacy,
backup) at comparable or greater depth. The real gaps are concentrated in
four places: (1) OverlapRisk as a dedicated page (only a summary card, and
fund overlap deliberately not shown without disclosures), (2) Reconcile as a
full statement-vs-ledger table (only a one-holding manual check + import-time
reconciliation), (3) Overview's secondary rails (top holdings, movers, recent
activity, margin notes, plugin cards, allocation table), and (4) web/server
surfaces that mostly should **not** be ported (passkeys/sessions/MCP tokens/
extensions/bootstrap auth). Tax foreign-assets and announced dividends are
missing with no logic referenced in the UI layer.

---

## 1. Overview (`OverviewPage.tsx`) → `feature/summary/`

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Hero: net worth, privacy masking, sync-all, sample mode | Present | `summary/SummaryScreen.kt` (portfolio value, change since previous prices, Refresh, ScopeChips, hide-amounts) | Yes — `PortfolioSnapshot`, `PriceRefreshRunner` referenced |
| Freshness strip (data age, navigate to fix) | Partial | Latest-price/stale-days in `SummaryScreen.kt` header; per-source freshness in `datahealth/DataHealthScreen.kt` `PriceSourcesSection`. No dedicated Overview strip/deep-link | Yes — `lastRunBySource`, staleness in `healthdepth/HealthDepth.kt` (`Staleness`) |
| Performance chart: TWR series, period selector, benchmark label | Present | `summary/SummaryScreen.kt` Performance section + `ValueChart.kt` + `ChartScrub.kt` + `SummaryAnalytics.kt` (TWR, Nifty 50 proxy, difference) | Yes — `ledger.TwrResult/BenchmarkResult` |
| Allocation chart | Partial | `SummaryScreen.kt` "Asset mix" stacked bar (not a per-class chart with drill-down) | Yes — `data.model.AssetMixGroups` |
| Allocation table | Partial | Asset-mix rows under the bar in `SummaryScreen.kt`; no full class/account table | Yes — same snapshot data |
| Top holdings | Missing | No top-holdings section in `SummaryScreen.kt` (holdings count only); full list is `holdings/HoldingsScreen.kt` | Yes — `HoldingRow` list already in state; sorting by value is UI-only work |
| Movers (gainers/losers) | Missing | Only aggregate "change since previous prices" in `SummaryScreen.kt` | Partial — needs per-holding previous-price delta; previous prices are stored for the aggregate, per-row delta not referenced |
| Recent activity | Missing | No activity feed on Summary; events visible per holding in `detail/HoldingDetailScreen.kt` and import history in `inbox/InboxScreen.kt` | Yes — ledger events in state (`PortfolioData.events` used in `privacy/PrivacyScreen.kt`) |
| Margin notes (dismiss/snooze insights rail) | Missing | Closest: alerts in `datahealth/HealthDepthSection.kt` (dismiss/snooze 30 days) and data-health groups; nothing on Summary | Partial — `healthdepth.Alerts.evaluate/visible` exists; note generation/curation does not |
| Plugin cards | Missing | No plugin concept anywhere in `feature/`+`ui/` | No — and N/A offline unless a plugin system is decided |
| Onboarding (empty state: import / manual / sample / restore backups) | Present | `firstrun/FirstRunScreen.kt` (sample, import CAS, manual, restore `.hfbackup`) + empty state in `SummaryScreen.kt` | Yes |
| Section-empty for bucket/PAN scope with no holdings | Partial | ScopeChips + generic empty state in `SummaryScreen.kt`; no bucket dimension (web `bucket` prop has no equivalent) | Partial — PAN scope yes (`PanScope`); bucket no |
| Update notice | Missing | No update-check UI referenced | No (would need a network/version source; conflicts with offline stance) |
| Income card (not a web Overview section; Homefolio extra) | Present (extra) | `SummaryScreen.kt` `IncomeCard` dividends/interest | Yes — `ledger.IncomeAnalytics` |

## 2. Holdings (`HoldingsPage.tsx`) → `feature/holdings/` + `feature/detail/`

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Positions tab (filterable) | Present | `holdings/HoldingsScreen.kt` (All/Mutual funds/Stocks/NPS/Fixed & gold/Fully sold, search, sort by value/gain%/name, total strip) | Yes |
| Open lots tab (all lots across holdings) | Partial | Lots shown per holding only: `detail/HoldingDetailScreen.kt` "Lots, oldest first"; no cross-holding lots view | Yes — `ledger.Lot` already projected per holding |
| Ledger events tab (all events, edit/delete/bulk-delete, shortfall confirm) | Partial | Per-holding transactions with edit/reverse in `detail/HoldingDetailScreen.kt` (`editManualEvent`, `reverseEvent`); no global events tab, no bulk delete | Partial — single-event edit/reverse logic exists; bulk + shortfall-confirm flow not referenced |
| NPS panel (scoped, in-page) | Partial | NPS is a holdings filter + account type (`holdings/HoldingsScreen.kt`, `manual/ManualForms.kt`, NPS NAV consent in `privacy/PrivacyScreen.kt`); no dedicated NPS panel/summary | Partial — `healthdepth.InstrumentDepth` has NPS validation/PRAN masking helpers, unused by a panel |
| Add transaction / asset (manual panel) | Present | `manual/ManualForms.kt` (`AddHoldingFormDialog`, `TransactionFormDialog`, bonus/split, validation in `ManualValidation.kt`) | Yes |
| Import CAS / Excel entry point | Present | `inbox/InboxScreen.kt` via Inbox; Holdings empty state points there | Yes |
| Full ledger archive download (importable: portfolio, history, corporate actions, tax-class choices, settings) | Partial | Encrypted backup/restore/merge in `backup/BackupSection.kt` + `ScheduledBackupSection.kt` is the phone equivalent, but it is not the web's importable archive format (no cross-restore into Chavanni) | Partial — `data.backup.*` exists; archive-format compatibility does not |
| Export CSV (current ledger events) | Present (buried) | `privacy/PrivacyScreen.kt` "Export ledger (CSV)", masked identifiers; not on Holdings screen | Yes — `data.export.CsvSafety` referenced |
| Privacy masking, PAN scope | Present | ScopeChips + hide-amounts (`ui/components/Components.kt`) | Yes |
| Holding detail (web: select instrument) | Present | `detail/HoldingDetailScreen.kt` (value/invested charts, cost basis, XIRR, lots, transactions) + `detail/HoldingTaxSection.kt` (tax class, 31 Jan 2018 FMV, STT, SGB tranche) — deeper than the web page shell implies | Yes |

## 3. Inbox (`InboxPage.tsx`) → `feature/inbox/` + `feature/importreview/`

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Import tab (upload, preview, commit; batch) | Present | `inbox/InboxScreen.kt` (`StatementImportHost`, password dialog, sheet choice, column-mapping dialog) → `importreview/ImportReviewScreen.kt` (2,508 lines: conflicts, needs-review, reconciliation card, apply-all) | Yes — `ingest.*`, `data.importing.*` heavily referenced |
| To-review tab (persistent review queue, mutate, open-in-import) | Partial | Review happens inside a single import preview (`ImportReviewScreen.kt` needs-review/conflict rows); no standing cross-import queue tab with badge count | Partial — `NeedsReviewRow`/preview state exists per import; a persisted queue is not referenced |
| Alerts tab | Partial | Alerts exist but live in Data Health, not Inbox: `datahealth/HealthDepthSection.kt` + `healthdepth.Alerts` (concentration etc., dismiss/snooze/reopen) | Yes — logic exists; only placement/badge differs |
| History tab (imports list, reverse import, edits-lost-by-reverse warning) | Partial | `inbox/InboxScreen.kt` Import history with Undo (`undoImportBatch`), Added/Undone/In review states; no explicit "edits lost by reverse" warning surface | Yes for undo; Partial for edit-loss detection (not referenced) |
| Stale banner (stale sources + run job) | Partial | Statement-due/staleness in `datahealth/DataHealth.kt` + `HealthDepth.kt` `Staleness`; no Inbox banner, no "run job" (phone refresh instead) | Yes for staleness data |
| Unfinished-preview guard (warn before leaving) | Partial | Preview phase state in `ui/state/HomefolioState.kt` (`ImportPhase.PREVIEW`); no leave-warning UI found in Inbox | Partial |
| Saved column mappings (Homefolio extra depth) | Present (extra) | `inbox/InboxScreen.kt` + `settings/SettingsScreen.kt` `SavedColumnMappingsSection` | Yes |

## 4. Tax (`TaxPage.tsx`) → `feature/tax/` + `detail/HoldingTaxSection.kt`

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| PAN / Family scope picker, FY selector | Present | `tax/TaxScreen.kt` (per-PAN sections, `FySelector`, family realised gains, unattributed bucket) | Yes — `tax.FiscalYear`, `PanScope` |
| Realized gains & 112A tab (rows, expandable sale rule details) | Present | `tax/TaxScreen.kt` `RealisedLedger`/`GainRow`, 112A headroom panel, long/short/other/speculative split | Yes — `tax.TaxEstimator`, `Schedule112A` |
| 112A headroom / tax-free room, exemption-order + loss set-off "Not verified" badges | Partial | Headroom present (`HeadroomPanel`); exemption-order/loss-set-off verification badges and "what this estimate leaves out" list not mirrored as such — estimate caveats are a disclaimer line + rules-checked date | Partial — estimator exists; the unverified-reading disclosure model is not referenced |
| Estimated CG tax card | Present | `tax/TaxScreen.kt` "Estimated tax (special-rate gains)", carry-forward losses | Yes |
| Tax harvesting tab | Present | `tax/TaxScreen.kt` `HarvestingLedger`/`CandidateRow`, current-year note | Yes — `tax.Harvesting` |
| Dividends & Interest tab (expandable income events) | Partial | Income summarised in `tax/TaxScreen.kt` (slab/exempt PPF/conditional EPF-NPS) and Summary `IncomeCard`; no per-event expandable income ledger | Partial — `tax.IncomeSummariser/IncomeEvent` referenced, event-level UI not built |
| Announced dividends (upcoming, in income view) | Missing | No announced-dividend UI or reference in `feature/`+`ui/` | No — no corporate-action announcement feed referenced (only manual proposal parsing in `healthdepth.CorporateActions`) |
| Foreign assets tab + foreign tax panel (conditional on holdings) | Missing | No foreign-assets UI; only a "foreign ISIN is not domestic" comment in `ui/state/HomefolioState.kt` | No — no FX ledger/Schedule FA logic referenced from UI (matches known Chavanni v0.7.0 foreign vertical gap) |
| Download tax pack; Export Income CSV; Export Schedule 112A CSV | Present | `tax/TaxScreen.kt` share tax-pack CSVs, 112A worksheet preview, tax-summary CSV preview | Yes |
| Cost-entry fix from tax rows (enter missing cost inline) | Partial | Fix path is via holding detail / data health (`detail/HoldingTaxSection.kt` tax details, `datahealth/DataHealth.kt` purchase-cost-unknown group), not inline on tax rows | Partial |
| Empty state: no family members → import / add PAN in Settings | Present | `tax/TaxScreen.kt` "No people shown yet" | Yes |

## 5. OverlapRisk (`OverlapRiskPage.tsx`) → `feature/summary/LookThroughCard.kt` only

This is the largest genuine UI gap: web is a full page; Homefolio has one
summary card, and it deliberately withholds fund-overlap figures.

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Look-through coverage card (covered/total value, quality badge) | Present | `summary/LookThroughCard.kt` Coverage row | Yes — `feeds.computeLookThrough`, `LookThroughReport` |
| Covered / Not-in-shares / Uncovered split | Partial | Covered % + uncovered-fund note in `LookThroughCard.kt`; no three-way split | Partial — report fields referenced suggest data exists; verify before wiring |
| Effective stocks (1/Σw²) + Concentrated/Moderate/Diversified badge | Partial | "Effective stocks" row present; health badge/label not shown | Yes — value already computed in card |
| Top-10 concentration | Missing | Largest single company % shown instead (`LookThroughCard.kt`) | Partial — underlying-stocks list exists in report; top-10 aggregation not referenced |
| Regular-plan extra cost/yr (plan commission drag) | Present | `LookThroughCard.kt` Regular plans drag (≈0.75%/yr spread estimate, unknown-plan caveat) | Yes |
| Uncovered holdings table | Partial | Count + reason sentence only; no table | Partial — `report.funds` with coverage status referenced |
| Fund look-through table (per fund) | Missing | No per-fund table | Partial — `report.funds` exists; disclosure data does not (see below) |
| Sector exposure chart | Partial | "Largest sector" row only, no chart/table | Partial — `report.sectorAllocation` referenced |
| Market-cap allocation chart | Partial | "Largest market cap" row only | Partial — `report.marketCapAllocation` referenced |
| Overlap matrix (fund×fund) | Missing | Explicitly withheld: "fund overlap is not shown" (`LookThroughCard.kt:162`), "instead of showing invented overlap figures" (`SummaryScreen.kt:921`) | No — monthly fund-portfolio disclosure pipeline not loaded on device (card header comment); this is a data-source gap, not just UI |
| Underlying stocks table (full) | Partial | Top-1 company only | Partial — `report.underlyingStocks` referenced |
| Plan audit table (per scheme Regular vs Direct) | Partial | Aggregate drag + unknown-plan value; no per-scheme audit rows | Partial |
| Sync MF disclosures action + error state | Missing | No sync action; card states disclosures "not loaded on this phone yet" | No — no disclosure feed/consent referenced |
| Empty state (nothing to look through → import) | Present | `LookThroughCard.kt` no-priced-holdings note | Yes |

## 6. DataHealth (`DataHealthPage.tsx`) → `feature/datahealth/` + `feature/healthdepth/`

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Quality summary: % of net worth with complete data, complete vs priced value | Partial | `datahealth/DataHealthScreen.kt` hero = items/holdings affected/incomplete count; no completeness-%-of-value headline | Partial — incomplete/priced data exists in report; value-weighted % not referenced |
| "What to fix first" groups ordered by affected value, expandable item rows | Present | `DataHealthScreen.kt` grouped review list + `DataHealth.kt` kinds (missing price/cost/date, stale, duplicates, missing identifiers, sold-more-than-held, double-count, owner mismatch, people/joint suggestions…) | Yes |
| Instrument question groups (bulk yes/no choices) | Partial | Suggestions are listed (`DataHealth.kt` people/joint, possible-same-holding) but no bulk choice-apply UI like web's question groups | Partial — `healthdepth.PeopleDepth.suggestions`, `ChangeSets` exist |
| Link old ISIN to new (confirm-link flow) | Partial | "Possible same holding twice… Linking is suggested, never done automatically" (`DataHealth.kt`); no confirm-link action UI found | Partial — detection exists; link/merge action not referenced |
| Statement sources (last import, covers, gap, due/up-to-date vs limit) | Partial | Statement-due kind + `Staleness.statementLimitDays` (`healthdepth/HealthDepth.kt`); no per-source sources card with coverage/gap | Partial — limits + import history exist; coverage intervals (`Staleness.coverageGaps`) exist but unwired to a sources card |
| Feeds health (data date, last run, error per feed) | Present | `DataHealthScreen.kt` `PriceSourcesSection` (last tried, succeeded/failed/HTTP/rate-limited/blocked, matched/unmatched) | Yes — `data.feeds.SourceMatchStats`, `lastRunBySource` |
| Backup health section | Partial | Backup state lives in `backup/BackupSection.kt`/`ScheduledBackupSection.kt` + diagnostics; not surfaced inside Data Health | Yes — `data.backup.ScheduledBackup*` referenced elsewhere |
| All-clear / nothing-to-check empty states | Present | `DataHealthScreen.kt` "Nothing needs attention", "No holdings yet" | Yes |
| Alerts + corporate-action coverage/proposal (Homefolio extra depth) | Present (extra) | `datahealth/HealthDepthSection.kt` alerts, corporate-action coverage, paste-announcement proposal with approval | Yes — `healthdepth.Alerts/CorporateActions` |

## 7. Reconcile (`ReconcilePage.tsx`) → fragments only

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Full statement-vs-ledger table (status, instrument, account, as-of, statement units, computed units, difference, statement value, action) | Missing | No reconcile screen; closest are import-time reconciliation (`importreview/ImportReviewScreen.kt` `ReconciliationCard`) and one-holding manual check (`datahealth/HealthDepthSection.kt` `ReconcileCheck`: enter closing quantity + date → match/mismatch/can't compare) | Partial — `healthdepth.Reconcile.compute` + `possibleDoubleCounts` exist in `HealthDepth.kt`; a statement-snapshot dataset for all rows is not referenced |
| Summary counts (checked / matched / mismatches / can't compare) + status filter | Missing | Only single-check result text in `HealthDepthSection.kt` | Partial — depends on row dataset above |
| Row hints + "Inspect / fix →" (fix opening lot) | Partial | Double-count/duplicate guidance in `datahealth/DataHealth.kt`; manual opening-lot entry in `manual/ManualForms.kt`; no row-level fix deep-link | Partial |
| Transcribed-by-agent provenance badge | Missing | No agent-transcription concept in UI | N/A unless agent import is added |
| Empty state (nothing checked → import) | Partial | Import review explains when closing total "could not be checked" | Yes |

## 8. Settings (`SettingsPage.tsx`) → `feature/settings/` + `feature/privacy/` + `feature/backup/`

Web has six tabs; Homefolio splits the equivalent across Settings, Privacy
centre, Backup sections and Diagnostics. Several web tabs are server concepts.

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| General (appearance/theme, reset margin notes) | Partial | `settings/SettingsScreen.kt` Display (hide amounts on open/now) + About/licences/tax-rules date; no theme picker (single Midnight Champagne theme), no notes reset (no margin notes) | Partial — amount-visibility prefs yes; theme no |
| Family & PANs (add PAN, reassign account owner, account link demat/folio/separate, focus from Quality) | Partial | People + Accounts CRUD/archive in `settings/SettingsScreen.kt` + `manual/ManualForms.kt` (masked PAN only); owner-mismatch detection in `DataHealth.kt`. No account-link (demat↔folio) model, no Quality deep-link focus | Partial — people/accounts yes; account-linking no reference |
| Sync & Backups (preferences, job schedules/cron, run job, restore, restore ignored instrument, FX-rate entry) | Partial | Backup/scheduled backup/restore/undo in `backup/*Section.kt`; price-feed consent + auto-refresh in `privacy/PrivacyScreen.kt`. No cron/job UI, no ignored-instrument restore, no manual FX-rate entry | Partial — backup + feed refresh yes; jobs/FX/ignored no (mostly N/A on phone) |
| Extensions (plugins) | Missing | No extensions UI or concept | No / N/A offline |
| Security & Secrets (passkeys, sessions, recovery key, encrypted CAS-password secrets) | Partial (phone-native equivalent) | App lock + hide-in-recents in `privacy/PrivacyScreen.kt` (Protection), remembered statement password delete, request log "what left this phone", delete-all. No passkeys/sessions/recovery key/secret manager | Partial — `privacy.LockMethod`, `CasPasswordStore` referenced; web auth artefacts N/A |
| Connected apps & AI / MCP (tokens, expiry, PAN scope, pause/resume/revoke, auto-apply CAS, http/stdio config snippets) | Missing | No MCP/token UI anywhere in `feature/`+`ui/` | No / N/A — server feature; would be a new product decision, not a port |
| Sample-data settings warning | Present | Sample-data labelling across screens + backup export disabled in sample mode (`backup/BackupSection.kt`) | Yes |
| Diagnostics (Homefolio extra) | Present (extra) | `diagnostics/DiagnosticsSection.kt` preview-before-share report, counts only | Yes |

## 9. Auth (`AuthScreen.tsx`) → `feature/firstrun/` + app lock

Most of Auth is web-server sign-in and should not be ported as-is; the phone
equivalent is first-run choice + app lock.

| Web feature | Status | Homefolio evidence | Core logic to wire? |
|---|---|---|---|
| Brand/positioning panel (private ledger, multi-PAN tax, local-first) | Present | `firstrun/FirstRunScreen.kt` "Private family ledger… No account. No server." + what-leaves-phone note | Yes |
| Passkey sign-in (hardware key/Touch ID/browser passkey) | Missing (by design) | App lock in `privacy/PrivacyScreen.kt` is the unlock equivalent; no passkey UI | N/A — no server session to authenticate to |
| Recovery-key flow (128-bit key, register replacement passkey, save-key confirmation) | Missing | Backup password is the recovery artefact (`backup/BackupSection.kt`); no recovery-key issuance | N/A as web flow; Partial as concept |
| Bootstrap token registration (CLI/Docker `chavanni start`, copy commands, paste token) | Missing | Nothing equivalent; first run is sample/import/manual/restore | N/A — server deployment flow |
| Session-ended / signed-out notice, sample-mode notice | Partial | Sample-data labelling present; no session concept | N/A |
| Theme menu on auth screen | Missing | Single theme, no picker | No |

---

## Design-token conflict: Midnight Champagne vs web khadi/indigo/vermilion/marigold

- Homefolio is locked to **Midnight Champagne** (`ui/components/Tokens.kt`):
  ink-navy background `#0B1020`, raised `#141A2E`, ivory text `#F4EFE6`,
  champagne accent `#C9A86A`, loss rose `#C47A7A`, **no green anywhere**
  (gains = champagne + ▲/+), flat colour, double-arch hero/dialog corners,
  Source Serif 4 / Inter / IBM Plex Mono with tabular figures.
- Chavanni web pages use a light **khadi** (warm off-white paper) ground with
  **indigo** brand/ink, **vermilion** and **marigold** accents, and semantic
  gain/loss/warning tones (page classes seen: `text-ink`, `text-ink-muted`,
  `bg-surface*`, `text-gain`, `text-loss`, `text-warning`, `bg-brand`,
  `text-accent`; exact hex values live in web CSS outside the audited
  `pages/` scope, so they are not quoted here).
- Conflicts if web screens are ported literally:
  1. **Ground/ink inversion** — khadi-light + indigo ink vs navy-dark + ivory
     text; every ported table/card must be re-tokenised, not copied.
  2. **Gain colour** — web `text-gain` (conventionally green) directly
     violates Homefolio's no-green rule; gains must become champagne + ▲/+,
     losses rose + ▼/−, including chart segment colours
     (`Tokens.kt` segment ramp: ivory/slate/mauve/rose/sand/plum).
  3. **Accent roles** — vermilion/marigold (warning/brand emphasis on web)
     have no token; champagne is the single rare accent and loss-rose is
     reserved for losses, so web warning/quality badges
     (`Badge tone="warning"`, `QualityBadge`) need a deliberate mapping
     (e.g. champagne-tint wash) rather than a new hue, or an explicit token
     addition decided up front.
  4. **Density** — web pages are wide multi-column tables (Reconcile's nine
     columns, OverlapRisk tables, Tax cards row) with a 264px margin-notes
     rail on Overview; Homefolio is a 640dp-max single column, 20dp margins,
     48dp touch targets. Porting = re-composing into stacked cards/rows
     (as `HealthDepthSection`'s one-holding reconcile check already does),
     not shrinking tables.
  5. **Type** — web serif display (`font-serif-display`) + mono figures map
     cleanly onto Homefolio's serif/mono pairing; this is the one axis with
     no real conflict.
- Recommendation implied by the audit (not a decision): treat Chavanni web as
  the feature/logic reference and Midnight Champagne as the visual system;
  any screen ported from §5/§7/§1 above should be designed in `HfColors`
  tokens from the start, with the warning-badge mapping settled before
  building DataHealth/Reconcile-style status UI.

## Priority order suggested by the gaps (impact ÷ effort, logic already present)

1. **Overview rails** — top holdings + recent activity (logic Yes, UI only);
   movers if per-holding previous-price delta is confirmed.
2. **OverlapRisk page** from `LookThroughReport` (coverage split, effective
   stocks + badge, sector/market-cap/underlying/plan-audit tables) — but the
   overlap matrix and per-fund table stay blocked on the disclosure pipeline;
   do not fake them.
3. **Reconcile screen** on `healthdepth.Reconcile.compute` — blocked on
   defining the statement-snapshot row source; the one-holding check is the
   interim.
4. **Inbox standing review queue + alerts placement** — logic largely exists
   (`NeedsReviewRow`, `Alerts`); mostly persistence/placement.
5. **Holdings global lots/events views** — projection exists per holding.
6. **DataHealth completeness-% + statement-sources card + ISIN link action** —
   detection exists, actions/cards do not.
7. **Not ports:** MCP/extensions/passkeys/sessions/bootstrap (server-only);
   foreign assets + announced dividends need core logic first, not UI.
