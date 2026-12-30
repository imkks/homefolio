# Parity inventory A — Chavanni Overview + Holdings vs Homefolio

Static-text audit only. Chavanni source: `~/workspace/analysis/chavanni/frontend/src`
(never run; `chavanni-run` not touched). Homefolio source:
`~/workspace/homefolio-android/app/src/main/java/com/homefolio/app` (UI layer;
core logic cited only where the UI surface depends on it). No code edits, no Gradle.

**Status key** — **Present**: same user-visible feature/flow in Homefolio UI.
**Partial**: exists but narrower, relocated, genericised, or missing named
states/fields/actions. **Missing**: no Homefolio UI surface found.
**Server-only**: intrinsically tied to the Chavanni server/desktop install
(plugin runtime, server update, server-computed payload) with no on-device
equivalent expected as-is; still listed so the decision is explicit.

Evidence shorthand: `C:` = Chavanni `frontend/src/…`, `H:` = Homefolio
`app/src/main/java/com/homefolio/app/…`. Line numbers are from the audited tree.

---

## 1. File inventory (every file in scope)

### 1.1 Pages

| Chavanni file | Role | Homefolio counterpart | Status |
|---|---|---|---|
| `C:pages/OverviewPage.tsx` (146L) | Empty vs dashboard composition, section order, margin rail | `H:feature/summary/SummaryScreen.kt` (1216L) | Partial — §3 |
| `C:pages/OverviewPage.test.tsx` (242L) | 7 empty-state cases | `H:app/src/test/…/OverviewParityAppTest.kt`, `OverviewRound2AppTest.kt` (model-level) | Partial |
| `C:pages/HoldingsPage.tsx` (247L) | Tabs, header actions, exports, NPS placement, delete-shortfall flow | `H:feature/holdings/HoldingsScreen.kt` (1435L) | Partial — §4 |
| `C:pages/HoldingsPage.test.tsx` (235L) | Privacy tooltip, NPS bucket gating, owner labels, filter persistence, phone cards | no direct UI test found | Partial |

### 1.2 `C:components/overview/` (13 components + 6 test files)

| File | Homefolio | Status |
|---|---|---|
| `OverviewHero.tsx` (239L) + `.test.tsx` | SummaryScreen hero + KPI strip | Partial |
| `OverviewFreshness.tsx` (87L) | `SummaryRails.FreshnessStrip` (3 fixed chips) | Partial |
| `OverviewPerformanceChart.tsx` (72L) | SummaryScreen Performance + `ValueChart.kt`/`ChartScrub.kt` | Present |
| `OverviewAllocation.tsx` (430L) + `.test.tsx` (374L) | `SummaryRails.AllocationCard` (asset mix only) + `LookThroughCard.kt` | Partial |
| `OverviewAllocationTable.tsx` (136L) | `SummaryRails.AllocationTableCard` | Partial |
| `OverviewTopHoldings.tsx` (188L) | `SummaryRails.TopHoldingsCard` + `CashflowsCard` | Partial |
| `OverviewMovers.tsx` (137L) + `.test.tsx` | `SummaryRails.MoversCards` | Present |
| `OverviewRecentActivity.tsx` (127L) | `SummaryRails.RecentActivityCard` | Partial |
| `OverviewMarginNotes.tsx` (90L) | `SummaryRails.MarginNotesCard` + SummaryScreen `marginNotes()` | Partial |
| `OverviewOnboarding.tsx` (181L) + `.test.tsx` | SummaryScreen onboarding + `feature/firstrun/FirstRunScreen.kt` | Partial |
| `OverviewSectionEmpty.tsx` (130L) | SummaryScreen section-empty branch | Partial |
| `OverviewPluginCards.tsx` (402L) + `.test.tsx` | none (explicitly not ported, SummaryScreen:78-82) | Server-only |
| `UpdateNotice.tsx` (205L) + `.test.tsx` | none | Server-only |

### 1.3 `C:components/holdings/` (18 components + 9 test files)

| File | Homefolio | Status |
|---|---|---|
| `HoldingsPositionsTab.tsx` (709L) + `.test.tsx` | HoldingsScreen positions + `HoldingsLedgerTabs.kt` | Partial |
| `HoldingsLotsTab.tsx` (132L) | `HoldingsLedgerTabs.openLotsItems` | Partial |
| `HoldingsEventsTab.tsx` (287L) | `HoldingsLedgerTabs.ledgerEventsItems` | Partial |
| `HoldingDetailPanel.tsx` (479L) | `H:feature/detail/HoldingDetailScreen.kt` (1183L, full screen not right panel) | Partial |
| `HoldingDetailSummary.tsx` (818L) + `.test.tsx` (438L) | HoldingDetailScreen summary + `HoldingTaxSection.kt` | Partial |
| `HoldingDetailLots.tsx` (128L) + `.test.tsx` | HoldingDetailScreen `LotRow` | Partial |
| `HoldingDetailTransactions.tsx` (349L) + `.test.tsx` | HoldingDetailScreen `EventRow` | Partial |
| `HoldingDetailPriceChart.tsx` (81L) | HoldingDetailScreen value/invested charts | Partial |
| `HoldingDetailDangerZone.tsx` (118L) + `.test.tsx` | HoldingDetailScreen danger zone | Partial |
| `CorporateActions.tsx` (1011L) + `.test.tsx` | `ManualForms.TransactionFormDialog` bonus/split only | Partial |
| `CostEntryForm.tsx` (109L) | HoldingDetailScreen "Enter cost & date" (via edit dialog) | Partial |
| `EventEditFields.tsx` (273L) | `ManualForms.TransactionFormDialog` fields | Partial |
| `HoldingEventEditForm.tsx` (185L) + `.test.tsx` | HoldingDetailScreen edit dialog | Partial |
| `HoldingsEventEditForm.tsx` (172L) + `.test.tsx` | HoldingsScreen edit dialog | Partial |
| `ManualEventPanel.tsx` (738L) + `.test.tsx` (932L) | `ManualForms.AddHoldingFormDialog` + `TransactionFormDialog` | Partial |
| `ManualEventFields.tsx` (776L) | ManualForms fields | Partial |
| `FixedDepositDetails.tsx` (157L) | ManualForms FD terms at creation only | Partial |
| `SgbDetailsPanel.tsx` (157L) | ManualForms SGB fields + HoldingTaxSection maturity | Partial |
| `Fmv2018Panel.tsx` (251L) | HoldingTaxSection FMV field | Partial |
| `TaxClassPanel.tsx` (340L) | HoldingTaxSection tax-class dialog | Partial |

### 1.4 `C:components/nps/` (embedded in HoldingsPage; 8 components + 2 tests + shared)

`NpsPanel.tsx` (234L), `NpsSummary.tsx` (240L), `NpsAccountForm.tsx` (82L),
`NpsContributionForm.tsx` (229L), `NpsSchemeChangeForm.tsx` (370L),
`NpsChargeForm.tsx` (214L), `NpsNavForm.tsx` (88L), `npsShared.ts`,
`NpsPanel.test.tsx`, `NpsChargeForm.test.tsx`.
Homefolio: NPS as an asset class/bucket + manual-add fields only — **Partial**
(detail in §4.4). No NPS panel, summary table, or dedicated forms in Holdings.

### 1.5 Transitive dependencies actually rendered by the two pages

| Chavanni file | Used for | Homefolio | Status |
|---|---|---|---|
| `C:App.tsx`, `C:components/shell/AppShell.tsx` | PAN scope, buckets, privacy, sample strip, nav, lazy pages, stale/error shell | `H:ui/shell/AppShell.kt`, `MainActivity.kt` | Partial — §2 |
| `C:components/shell/RightPanel.tsx` (170L) | Detail/manual panel, typed-text discard guard, focus trap | dialogs/full screens; no discard guard found | Partial |
| `C:hooks/useLedgerData.ts` (1677L) | Overview/holdings fetch, sync, plugins refresh, note dismiss, sample enter/leave | `H:ui/state/HomefolioState.kt` (4051L) | Partial |
| `C:hooks/useAllEvents.ts` (59L) + test | Lazy full-ledger load, error/retry | local DB, all rows present | Present (no load state needed) |
| `C:hooks/useHoldingsEvents.tsx` (413L) + test | Events columns, filters, selection, edit/delete state | HoldingsScreen + HoldingsLedgerTabs state | Partial |
| `C:hooks/useHoldingDetail.ts` (37L) | Detail fetch by instrument+PAN | local projection | Present |
| `C:charts/LedgerChart.tsx` (181L) + test, `dateAxis.ts`, `echartsLoader.ts`, `theme.ts` | Chart card, table toggle, empty/error, aria summary | `H:ui/components/LedgerTable.kt` ChartCard + `ValueChart.kt` | Partial |
| `C:components/common/LedgerTable.tsx` (259L) + test | Search/sort/count/footer/expanded rows/phone cards/rows-at-once | `H:ui/components/LedgerTable.kt` (596L) + Holdings search | Partial |
| `C:components/common/QualityBadge.tsx` (77L) + test, `C:lib/quality.ts` | Per-figure quality state, explanation popover, fix link | generic Incomplete badge (`SummaryRails:1090`) | Partial |
| `C:components/common/InfoTip.tsx` (463L) | TWR/XIRR/grandfathering/class explanations, fix links | inline captions; no popover tips | Partial |
| `C:components/common/EnterRateButton.tsx` (27L) | "Enter rate" deep link on FX-missing rows | Settings exchange-rates section, no row link | Partial |
| `C:components/common/EmptyState.tsx`, `ShortfallNotice.tsx`, `ResultMessage.tsx`, `PageLoadError.tsx` | Empty / 409 shortfall / success-error / page-load failure | EmptyState equivalents; shortfall as dialog text; startup error screen | Partial |
| `C:components/money/Money.tsx` (195L) + test | ₹/$, compact L/Cr, signed/arrow/pct, privacy mask, — for unknown, ReturnBadge | `H:ui/components/Money.kt` + `ui/state/Formatting.kt` | Present |
| `C:lib/overview.ts`, `overviewCharts.ts`, `buckets.ts` | PERIODS, navigate type, compact ₹, chart options, 6 buckets | `H:ui/components/AssetBucket.kt`, SummaryAnalytics | Partial |
| `C:lib/holdingsPanel.ts`, `holdingsTotals.ts`, `unmatched.ts`, `labels.ts`, `pan.ts`, `units.ts`, `privacy.ts`, `istDate.ts`, `indianFormat.ts` | Fix routing, totals, unmatched wording, labels, owner names, masking, IST dates | Formatting/HomefolioState equivalents | Partial |
| `C:lib/manualEntry.ts`, `manualAccounts.ts`, `monthly.ts`, `eventEdit.ts`, `duplicateEvent.ts`, `corporateAction.ts`, `saveKey.ts`, `tax.ts` | Field plans, per-kind event types, monthly repeats, edit diff/hints, duplicate rules, CA bodies, idempotency keys | `H:feature/manual/ManualValidation.kt` + state logic | Partial |
| `C:lib/api.ts`, `C:api/schema.d.ts` | API client, DTOs (OverviewResponse, HoldingDto, LotDto, RecentEventDto, UnmatchedSaleDto…) | Room/local models `H:data/model/PortfolioModels.kt` | Server-only (transport) |
| `C:components/ui/*` (Button, Card, Tabs, SegmentedControl, Select, Field, Input, Checkbox, Switch, Badge, Callout, Dialog/Overlay, Spinner, icons) | Design system primitives | `H:ui/components/Components.kt` (1839L), `Icons.kt`, `Tokens.kt` | Present (native equivalents) |


---

## 2. Shell / scope / global states (both pages)

- [ ] **Present** — Nav: Summary, Holdings (+ Quality, Look-through, Inbox,
  Reconcile, Tax, Settings), attention badges, mobile bottom nav + More,
  wide rail. C:AppShell:88-105,584-678 · H:AppShell Destination:71-98.
- [ ] **Present** — PAN scope selector "Family (All PANs)" + per-person,
  opaque ids, scope label. C:AppShell:427-437 · H:AppShell:255-344.
- [ ] **Present** — Asset buckets All/MFs/Stocks/ETFs/NPS/Fixed-Gold scoping
  both pages. C:lib/buckets.ts:1-8 · H:AssetBucket.kt (same 6).
- [ ] **Partial** — ETF bucket: web uses server kind; Homefolio infers ETF
  from "ETF" in the name (can misfile). H:AssetBucket.kt header comment.
- [ ] **Present** — Privacy masking toggle (eye, `P` shortcut on web),
  amounts masked, percents visible. C:AppShell:492-500 · H:AppShell privacy
  action; SummaryScreen header comment.
- [ ] **Present** — Sample-data strip + Leave; feeds off in sample.
  C:AppShell:519-539 · H:AppShell:187-203.
- [ ] **Partial** — Command palette / quick jump (screens, PAN, actions,
  privacy, theme). C:AppShell:370-387 · H:AppShell:800-914 Quick jump.
  Web also has `g+key` chords and `?` shortcuts (C:App.tsx:801) — **Missing**.
- [ ] **Partial** — Loading: web lazy-page + tab loading, stale-scope
  inert/aria-busy retention of last figures (C:App.tsx:1443-1548);
  Homefolio "Loading your ledger" only (SummaryScreen, HoldingsScreen).
  No stale-figures-with-warning state.
- [ ] **Partial** — Error: web tab error card + retry, "Showing figures from
  the last successful load", PageLoadErrorBoundary (server unreachable /
  stale bundle, Try again / Reload). C:App.tsx:1454-1544,
  C:common/PageLoadError.tsx · H:MainActivity StartupErrorScreen + retry.
  No per-tab error/retry on Summary/Holdings.
- [ ] **Partial** — Success/result messages: web sticky ResultMessage,
  holdings notice + actionMsg/actionErr callouts. C:HoldingsPage:161-176 ·
  H: price-refresh message on Summary; manual-save errors inline; no
  general success toast/callout on Holdings after edit/delete/export.
- [ ] **Partial** — Deep links: web hash carries tab, PAN, bucket, instrument,
  inbox sub-tab, sync job across reload (C:App.tsx:651-720). Homefolio:
  in-app navigation state only — **Missing** as URLs (expected on Android,
  but instrument deep-link from Quality/Tax fix links is the gap, §5.1).
- [ ] **Partial** — Theme picker affecting charts (themeKey re-render).
  H: theme modes exist; chart re-theme via composition. Present in effect.

## 3. Overview — composition & empty states

- [ ] **Present** — Dashboard order: hero → freshness → performance →
  allocation → (plugins) → top holdings + cashflows → movers → allocation
  table → recent activity, margin-notes rail at xl (264px, sticky).
  C:OverviewPage:96-145 · H:SummaryScreen:71-73 (same order stated).
- [ ] **Partial** — Empty rule: `holdings_count==0 && recent_events==0`
  keeps dashboard if events exist (C:OverviewPage:61, test). Homefolio:
  `holdings.isEmpty() && events.isEmpty()` onboarding, else bucket-empty
  (SummaryScreen) — a scope with events but no holdings shows section-empty,
  not the dashboard.
- [ ] **Partial** — Onboarding card: scope badge, "Start with your
  statements, or explore sample data", ledger-on-this-computer copy.
  H: same headline, phone copy. Present in substance.
- [ ] **Partial** — Recommended CAS card: detailed-vs-summary explanation,
  4 numbered steps with external links (camsonline.com, KFintech CAS page,
  MFCentral), zero-balance folios, 01/01/1990 start, password-in-mail +
  Settings→Security & Secrets, accepted-formats list (NSDL/CDSL, Zerodha,
  Groww, Kotak Neo, Kuvera, Upstox, CDSL Easi, any CSV/Excel).
  C:OverviewOnboarding:38-121 · H: one paragraph, no links/steps/formats.
- [ ] **Present** — Onboarding buttons: Import statements (primary),
  Add a holding manually, Explore with sample data.
- [ ] **Partial** — Sample card bullets: permanent label, try
  imports/edits/exports/backups, Leave deletes sample DB. H: two lines.
- [ ] **Missing** — Second-backup-folder card in `launchMode="start"`
  (iCloud/Dropbox/external, passphrase encryption incl. settings/passwords/
  statements, "Set up backup folder" → Settings). C:OverviewOnboarding:150-181.
  Homefolio has backup elsewhere, not this onboarding prompt.
- [ ] **Partial** — Section-empty per bucket copy + action order:
  MFs/stocks/ETFs import-first with broker list (incl. E*TRADE, Charles
  Schwab for stocks), NPS → "Open NPS in Holdings" + "Import CSV in Inbox",
  Fixed/Gold manual-first, notes per bucket. C:OverviewSectionEmpty:16-130 ·
  H: generic "No {bucket} in this view yet / Scope: …" + NPS button +
  Import + Add manually for every bucket.
- [ ] **Server-only** — Plugin cards also render under empty states
  (C:OverviewPage:89-95). See §3.6.
- [ ] **Partial** — UpdateNotice above hero/section-empty, absent on
  onboarding. C:OverviewPage:68,98 · H: none. Server-only, §3.8.

### 3.1 Hero (OverviewHero)

- [ ] **Present** — "Net worth · {scope} · {n} holding(s)", large net worth,
  1D signed change with arrow + %, Import statements + Sync feeds buttons,
  syncing spinner/label, sample-mode disable + "Feeds are off with sample data".
- [ ] **Partial** — Net-worth QualityBadge (state label + explanation +
  fix link). H: generic Incomplete badge + Fix in Quality.
- [ ] **Partial** — Day-change coverage line "Priced at {dates} · day change
  covers X of Y". H: "Change since previous prices —", As-of + stale days;
  no coverage count/dates.
- [ ] **Partial** — Exception line split three ways: n missing cost
  (— ₹X left out of gain and XIRR), n without a price, n without an
  exchange rate, + Fix in Quality →. H: incomplete count + partial-total
  exclusions; no cost/price/FX split, no ₹ left-out figure.
- [ ] **Missing** — Pending-bonus note under hero (privacy-masked).
  C:OverviewHero:93-97. No pending-bonus surface in Summary/Holdings/Detail.
- [ ] **Present** — KPI strip: Invested Capital, Unrealized P&L (signed,
  arrow, %, Above/Below cost), Portfolio TWR, Your Money (XIRR), InfoTips.
- [ ] **Missing** — Invested sub-line "Leaves out ₹X of FD balances"
  (FD snapshot) vs "Cost basis across active lots". H: generic captions.
- [ ] **Missing** — Bonus-stripping tax-adjustment in P&L sub-line
  ("includes ₹X tax adjustment", tooltip). No bonus-stripping UI in H summary.
- [ ] **Partial** — TWR sub-line: benchmark label + % (+p.a.) + pp
  difference coloured; "Sync feeds for Nifty 50" / "No return in this
  period…". H: Nifty 50 proxy line + same two fallbacks; pp difference in
  chart legend, not hero.
- [ ] **Missing** — Split-date TWR exclusion warning naming each share as a
  button opening its holding. C:OverviewHero:193-216.
- [ ] **Partial** — XIRR sub-line: "Multi-root cashflows flagged" /
  "X of Y left out" / "Money-weighted". H: Money-weighted / under-a-year /
  whole-portfolio captions; left-out is a margin note; no multi-root flag.
- [ ] **Present** — Compact L/Cr KPI figures with exact hover title;
  net worth/1D exact. H: moneyText equivalents (no hover on touch).

### 3.2 Freshness (OverviewFreshness)

- [ ] **Partial** — Expandable "All N feeds fresh" / "X/N feeds fresh"
  toggle (aria-expanded), stale chips inline with ⚠ + "Update →",
  expanded list of every feed with fresh dot / stale warning.
  H: always-expanded card with 3 fixed chips (Prices, Quality, Sync).
- [ ] **Partial** — Per-feed labels: sync feeds show prices-as-of +
  last-checked; statement feeds show age days / "never".
  H: prices as-of + stale days; quality incomplete count; sync state.
- [ ] **Missing** — Chip routing: sync-* → Settings→System focused on that
  job; others → Inbox upload. H: Prices/Quality → DataHealth; Sync chip
  onClick is a no-op (SummaryScreen:639-645).

### 3.3 Performance chart (OverviewPerformanceChart + LedgerChart)

- [ ] **Present** — Period segmented control 1M/6M/1Y/5Y/FY/CY/ALL
  (default 1Y), measure toggle Returns vs Nifty 50 / Wealth Growth (₹),
  titles "Time-Weighted Return vs {benchmark}" / "Portfolio Growth vs Net
  Invested", subtitle "Period: X · Daily mark-to-market replay".
- [ ] **Present** — Chart + Show-as-table toggle; table Date / Portfolio
  Value (₹) / Invested (₹) / TWR % / {benchmark} %, privacy-masked ₹.
  H: ChartCard table + ValueChart scrub (drag, prev/next point, latest).
- [ ] **Partial** — Empty chart: "No data points available for this period
  yet." / custom emptyMessage. H: "Not enough stored price history…",
  "No price history yet — refresh prices", Allow-price-feeds CTA. Present
  in substance, different copy/states.
- [ ] **Missing** — Chart-load error state "This chart could not be loaded.
  [Reload page]" (ECharts chunk failure). Native canvas — not applicable,
  but no equivalent render-failure state.
- [ ] **Partial** — Analytics captions: TWR unavailable reason, undated/
  unpriced exclusions, oldest boundary price, benchmark source/unavailable
  reason. H:SummaryAnalytics captions — largely Present; verify parity of
  each exclusion count against server TWR (logic, not UI).

### 3.4 Allocation (OverviewAllocation + OverviewAllocationTable)

- [ ] **Present** — Asset Mix donut, centre Total, legend label/value/%,
  "Across N asset classes", Show as table / Chart (N) toggle, table
  Category/Value/Share. H:AllocationCard (subtitle differs).
- [ ] **Partial** — Asset-mix empty: web renders empty donut/legend;
  H: "No priced holdings in this scope yet." (better, but different state).
- [ ] **Missing** — Donut load-error alert + Reload page. C:Allocation:283-293.
- [ ] **Partial** — Equity breakdown segmented control Market Cap /
  Top Sectors beside Asset Mix. H: no such card on Summary; largest
  sector/market-cap only in LookThroughCard; full breakdown on
  Look-through screen. SummaryScreen:80-82 states the gap.
- [ ] **Missing** — Equity Market Cap Mix: proportional stacked bar,
  legend value/%, Show as table / Visual (N), table Market Cap/Value/Share.
- [ ] **Missing** — Market-cap empty-state taxonomy (5 messages):
  no equity holdings; FX-rates-only missing → enter in Settings (no sync
  button); unpriced → Sync feeds; missing metadata → sync
  metadata/MF Monthly Holdings; all-Unclassified with ₹ total + compact
  banner above table. Sync button loading/disabled-in-sample states.
  C:OverviewAllocation:20-98,125-151.
- [ ] **Missing** — Top Sector Exposure bar chart (look-through), table
  Sector/Value (₹)/Share, empty "No equity sector data… Run Sync feeds or
  MF Monthly Holdings".
- [ ] **Present** — Asset allocation summary table: Bucket / Invested /
  Current value / Weight / Unrealized gain, swatches, Total footer 100.0%.
- [ ] **Partial** — Per-row + total QualityBadges; mobile layout folding
  weight/gain under bucket/value. H: single table, unknown-invested note;
  no quality badges, no bonus-stripping footer row (Missing), total
  invested/gain blanked if any slice unknown (web shows server totals).

### 3.5 Top holdings, cashflows, movers, recent activity

- [ ] **Present** — Top Holdings by Weight: bars normalised to max weight,
  value + weight% + gain%, row click → holding, All →, Bars/Table toggle,
  table Holding/Weight/Value/P&L %.
- [ ] **Partial** — Pending-bonus note per top holding (bars + table).
  Missing in H. Empty top-holdings: H "No priced holdings yet."; web
  renders empty card. 
- [ ] **Present** — Monthly Cashflows (Last 12M) bar chart, Net 12M flow
  subtitle, table Month/Inflows/Outflows/Net, privacy mask.
  H:CashflowsCard + empty "No cashflows in the last 12 months."
- [ ] **Partial** — Unclear-month handling: "(unclear)" table suffix +
  warning note "Unclear transfers in … could not be matched between family
  members; amounts left out". H: unknown-amount asterisk/note; no
  family-transfer matching concept surfaced.
- [ ] **Present** — Top Gainers / Losers-Laggards cards, mover rows
  (name, value · weight%, gain compact signed+%), row → holding,
  All holdings → / Tax harvesting →, empty gainers text.
- [ ] **Present** — No-losers card: "No holding is below its cost",
  FIFO-cost explanation naming left-out gaps (unknown cost / no price /
  no exchange rate), Tax harvesting → + Overlap & risk →.
  H:MoversCards (left-out count line; gap wording generic — Partial detail).
- [ ] **Partial** — Movers section hidden entirely when both lists empty
  (web) vs H always renders cards with empty text.
- [ ] **Present** — Recent activity: Date/Type badge/Instrument/Account/
  Units/Amount, Open full ledger →, row → holding, statement note under
  units, hides units/amount where not applicable (—).
- [ ] **Partial** — Phone card list vs desktop table (web md breakpoint);
  H: single list + "Filter activity…" search (web has no search here —
  H extra). Event-type tone mapping incl. SWITCH/OPENING_LOT/SGB_ISSUE/
  RSU_VEST: H labels cover Buy/Sell/Dividend/Interest/Opening/Transfer/Fee/
  Split/Bonus/Reversal; RSU/switch/segregation labels Missing.

### 3.6 Plugin cards (OverviewPluginCards)

- [ ] **Server-only** — Whole surface: plugin title/subtitle/badge,
  Unverified badge, "{plugin} · Plugin" → Settings→Extensions, disclaimer
  callout, metric tiles (label/value/subtext/tone), target bars
  (current%/target marker/Δpp badge), data table, callouts, footer,
  generated-at "Updated …", Updating… / Out of date / Stale (last refresh
  failed) badges, privacy masking of every value incl. table col 0,
  unverified cards collapsed to placeholder in privacy.
  H: explicitly not ported; Settings states WASM plugins do not run.

### 3.7 Margin notes (OverviewMarginNotes)

- [ ] **Present** — "Worth knowing" rail, count, severity dot, title/body
  (privacy-masked ₹), link button, Dismiss (×), Snooze 14d,
  empty "Nothing needs attention in this scope."
- [ ] **Partial** — Note source: web server risk_notes with link_path
  routing (/tax?pan_id=, /reconcile, /overlap, /inbox, else holdings) and
  server-persisted dismiss/snooze. H: 5 locally derived notes (incomplete,
  no-prices, stale-prices, concentration, xirr-left-out), dismiss/snooze in
  saved state only (not durable across reinstall; restore-from-Settings
  noted as later). Tax/reconcile/inbox-linked notes Missing.

### 3.8 Update notice (UpdateNotice)

- [ ] **Server-only** — "Chavanni {version} is available" callout,
  How to update / Later (localStorage per-version), dialog with
  backup-before-update copy, per-install steps: mac menu-bar
  Check for updates/Update and restart + download fallback; deb/tar
  download → quit tray → install → open; docker/source command block with
  Copy/Copied/copy-failed, CHAVANNI_IMAGE .env line, What's new / Full
  guide links; silent failure, re-ask after 10s while checking.
  H: no update surface (Android distribution decision needed, not parity).

### 3.9 Homefolio-only on Summary (not Chavanni Overview)

- Look-through & fees card (coverage, largest company/sector/market-cap,
  effective stocks, regular-plan extra cost unknown) — Partial substitute
  for §3.4 breakdown.
- Income card (FY dividends/interest, SGB/PPF/EPF/other split, undated/
  non-rupee/reinvested-unknown notes).
- Price-feed consent dialog (AMFI/NSE/BSE, mfapi/Yahoo per-holding,
  Privacy centre, NPS off by default) gating Sync feeds.


---

## 4. Holdings — header, tabs, exports, page states

- [ ] **Present** — Tabs with counts: Positions (n) / Open lots (n) /
  Ledger events (n). C:HoldingsPage:118-128 · H:HoldingsTabStrip.
  H counts are bucket-scoped; web counts are scope (PAN+bucket) rows,
  events count = max(summary total, loaded).
- [ ] **Present** — Add transaction / asset (primary) → manual panel.
- [ ] **Missing** — Import CAS / Excel button in Holdings header → Inbox
  upload. H: comment states no navigation callback; import only via Inbox.
- [ ] **Missing** — Full ledger archive download (`/api/export/ledger.zip`,
  sample filename variant, tooltip: portfolio, history, corporate actions,
  tax-class choices, settings). H: encrypted backup in Settings is the
  stated substitute; no importable archive export from Holdings.
- [ ] **Partial** — Export CSV (`/api/export/ledger.csv`, PAN-scoped query,
  sample filename). H: Export CSV via share sheet, masked identifiers,
  unknown blank; not PAN-query scoped (scope applied in data), no filename.
- [ ] **Partial** — Notice (success) + action success/error callouts +
  delete-shortfall ShortfallNotice (Delete anyway / Cancel, busy state)
  at page level. H: delete dialog with shortfall warning text; no
  success/error callout after actions.
- [ ] **Partial** — Filter persistence: web posFilter kept across tab visits
  (page state); H: query/filter/sort/tab/show-filters in rememberSaveable
  (survives recreation — stronger). Event selection cleared on bucket
  change in H; web clears on PAN|bucket scope change and tab leave.
- [ ] **Present** — Search/filter rows (web LedgerTable "Filter rows…",
  clear ×, Showing X of Y, `/` focuses filter). H: per-tab search field
  (Search holdings / Search open lots / Filter ledger events…), clear
  button; no `/` shortcut, no Showing-count in search bar (counts in tabs
  and row-count text).

### 4.1 Positions tab (HoldingsPositionsTab)

- [ ] **Present** — Totals card: Invested / Current Value / Unrealized P&L
  (signed, %, arrow) / Positions n · click row; shown only when holdings > 0.
- [ ] **Partial** — QualityBadges on each total (invested/market-value/gain
  quality from summary). H: TotalStrip with partial/unknown disclosures,
  latest-price date, realised-gain strip for closed — no quality badges.
- [ ] **Missing** — FD-snapshot note: "Current Value includes FD snapshot
  balances. Invested and Unrealized P&L exclude them…".
- [ ] **Present** — Show-holdings filter: All / In profit / In loss /
  Regular plans (last only when a regular plan exists on web; H always
  shows it, name-regex detection vs web plan_type field — Partial detail).
- [ ] **Present** — Table columns: Holding (name, kind · sub-category,
  Locked badge for NPS Tier I, Regular badge, unmatched-sale badge with
  tooltip, QualityBadge, pending-bonus note), Weight (bar + %, — if
  total ≤ 0/unknown), Units (—, 3dp; — for balance assets), Avg cost,
  Price/NAV (+ price date, FX date), Invested (+ bonus-stripping
  "+₹X tax adjustment" tooltip), Market value, Unrealized P&L
  (— with "Needs {cost/price/rate}: not guessed" title), XIRR
  (ReturnBadge, Left out + note, InfoTip). Sortable headers.
  H: card rows with name/owner, units · avg, price/NAV, invested, weight,
  value, gain%, Incomplete badge; sort chips (Default, Weight, Units,
  Avg cost, Price/NAV, Invested, Market value, P&L, Name — web phone sort
  also XIRR asc/desc and Holding A–Z/Z–A; H sort set differs, no XIRR sort).
  Missing in H rows: sub-category, Locked badge, Regular badge,
  unmatched badge, pending-bonus note, FX date, bonus-stripping line,
  per-holding XIRR, quality explanation.
- [ ] **Partial** — Footer total row over filtered rows (Total (n), weight%,
  invested, value, gain) + phone total card. H: TotalStrip over shown rows.
- [ ] **Present** — Phone cards: name, badges, value, P&L, units · tap for
  details / Tap for details (balance assets), Details → button, selected
  highlight, sort select + "X of Y holdings". H: native card rows (the
  primary layout); no separate table/card duality.
- [ ] **Present** — Empty: "No holdings yet" + import/add guidance;
  filter-empty "No holdings match this filter." H adds bucket-empty and
  clear-search-and-filters action.
- [ ] **Missing** — Sold-out unmatched-sales section: title by cause,
  explanation (left out of positions/totals/allocation until earlier
  purchase added), table Sold-out instrument (name, ISIN/kind) / Date
  (+event type) / Account (+owner, units) / Why, row → detail.
  H: Fully sold section shows realised gain (different concept);
  unmatched/shortfall sales have no positions-level section.
- [ ] **Partial** — Row click opens detail panel, selected row highlighted,
  keyboard Enter/Space, focus return. H: opens detail screen.

### 4.2 Open lots tab (HoldingsLotsTab)

- [ ] **Present** — Columns: Acq date (or "held by {recorded_on}" unknown),
  Instrument (+QualityBadge), Account (+owner), Open units, Cost basis
  (— unknown), Market value, Term (LTCG/STCG badge · days, Unknown +
  reason, "Needs a price and a known cost" / "Needs the purchase date").
  Sortable, searchable, row → detail.
  H: lot rows oldest-first with acquired date, units, cost, term text
  (held days/years, needs date/cost), market value, tap → detail.
  Partial: no column sort, no quality badge, term rule-note wording differs.
- [ ] **Present** — Empty "No open lots yet" (two-paragraph guidance) and
  filter-empty "No lots match this filter." H equivalents + Clear search.
- [ ] **Partial** — Lots count/showing text: H "n open lots · oldest first"
  / "Showing X of Y"; web LedgerTable count only.

### 4.3 Ledger events tab (HoldingsEventsTab + useHoldingsEvents)

- [ ] **Present** — Show-transactions filter: All / Buys / Sells /
  Div & Int / PF-Other (buy set incl. SWITCH_IN, OPENING_LOT, SGB_ISSUE,
  RSU_VEST; sell set SWITCH_OUT/REDEMPTION; income DIVIDEND_REINVEST).
  H:EventsShowFilter same labels; event-type coverage narrower (no
  RSU/switch/segregation types in UI labels).
- [ ] **Partial** — Columns: Sel checkbox, Date, Event (pill, Already
  counted for zero-unit statement opening, NPS scheme change / Cover sale /
  "{n} withheld" tags), Instrument, Account (+owner), Units (+statement
  note, — when hidden), Price, Amount (+QualityBadge, —/partly-added
  statement opening), Source, Actions (edit pencil with disabled reason,
  delete trash). Sortable/searchable, 500 rows at once + Show-more.
  H: event rows with type · instrument, qty @ price, source label,
  Edit/Duplicate/Delete text actions, select-all; no Already-counted,
  scheme-change, cover-sale, withheld tags; no statement note; no
  price column as such; duplicate action is H-extra here (web duplicates
  only from detail).
- [ ] **Present** — Bulk select: Select all (filtered n), Clear,
  Delete selected (n + linked cover sales), inline confirm with
  NPS-scheme-change and linked-cover-sale warnings, Confirm delete (n) /
  Cancel, Deleting… busy, success messages per case, 409 shortfall →
  Delete anyway flow. H: Select all, n selected, Delete selected, Clear,
  confirm dialog with shortfall warning; no scheme-change/cover-sale
  counting or messages.
- [ ] **Present** — Single delete inline confirm (whole NPS scheme change /
  RSU vest + linked cover sales / plain), Confirm/Cancel, success message
  "Deleted transaction #id." H: Remove-entry dialog, reversal wording.
- [ ] **Missing** — Lazy-load states: "Newest X of Y transactions. Loading
  the rest…" spinner; load-error callout "Only the newest X of Y… /
  This list may be out of date" + Try again. Local DB — no equivalent
  needed, but no partial-data warning concept either.
- [ ] **Present** — Empty "No transactions yet" guidance; filter-empty text.
- [ ] **Partial** — Edit form card above table (see §6.2): title
  "Edit transaction #id · {instrument}", QualityBadge +
  "Changing the amount here does not mark it as known.", hint line,
  shortfall Record anyway, Save changes/Cancel, success message describing
  the change. H: edit dialog, reversal explanation; no quality note/hint/
  change-description message.

### 4.4 NPS panel in Holdings (NpsPanel + forms) — mostly Missing

- [ ] **Partial** — Placement: panel only under All/NPS buckets, first if
  user has NPS (sticky placement while adding first contribution), else
  after positions; absent on lots/events tabs when not first.
  H: no panel; NPS holdings appear as ordinary positions.
- [ ] **Missing** — Panel header "NPS (National Pension System)" + scheme
  count badge + Add or manage NPS expand/collapse (aria-expanded).
- [ ] **Missing** — Load error "NPS holdings couldn't be loaded" + Try
  again (loading state), error/success callouts.
- [ ] **Missing** — Summary: tax note + "Tier I is locked.", account chips
  with owner + Locked badge, holdings table Scheme (manager · asset class,
  tax note) / Tier (+Locked) / Units / Cost / NAV (4dp + date) / Value /
  Gain (+%) / XIRR (Left out note), phone stacked variant, recent NPS
  activity (5: date · type · scheme · units · amount · voluntary ·
  scheme change / charge tags).
- [ ] **Partial** — Download NPS NAVs automatically switch + Protean eGov
  daily ZIP explanation, no-personal-data copy, Terms of use link,
  on/off success notices, feed-busy disable. H: NPS NAV feed toggle lives
  in Privacy centre (off by default), not in Holdings.
- [ ] **Missing** — Form tabs: Add account / Contribution / Scheme change /
  Charge / Enter NAV.
  - Add account: Owner PAN select, PRAN (12 chars), Tier I (locked)/II,
    Save NPS account, success "A PRAN has one account per tier."
    H: account dialog with masked PRAN only.
  - Contribution: account, scheme code, pension fund manager, asset class
    E/C/G/A/Unknown, scheme name optional, date, units, NAV, total amount
    optional (Units × NAV), employee/employer/voluntary shares with
    sum-to-total rule, disabled with no accounts, success message.
    H: manual NPS add has tier/class/manager/code + balance/invested +
    employee/employer split; no units×NAV contribution flow, no voluntary.
  - Scheme change: from scheme/account, units leaving, date, to
    code/manager/class/tier (Tier II→I and within-tier only), units
    arriving auto-filled from both NAVs or manual, to-name, shortfall
    Record anyway, "cost and dates carry through, not a taxable sale".
    H: none.
  - Charge: scheme, units cancelled, date, account (forced choice when
    several hold scheme), shortfall flow, "no taxable sale" success.
    H: none (generic Fee transaction only).
  - Enter NAV: scheme, NAV date, NAV ₹, manual-NAV explanation.
    H: none (no manual price entry at all, §5.2).


---

## 5. Holding detail (right panel vs detail screen)

### 5.1 Panel chrome & fix routing (HoldingDetailPanel + RightPanel)

- [ ] **Partial** — Right panel (docked ≥1440px, overlay + backdrop below),
  title = holding name, subtitle "{kind} · {ISIN|ticker|Manual}", Close
  panel, focus trap, Esc, return focus to row. H: full screen with back
  header "Holding", name/owner/scheme in body.
- [ ] **Missing** — Typed-text discard guard: "Close without saving? What
  you typed will be lost. [Keep editing] [Discard]" on close/nav-away.
  H dialogs discard silently.
- [ ] **Missing** — Quality-badge fix routing inside panel: cost/date →
  cost form on the right entry (open lot first), value → enter-value form,
  price → scroll + open manual-price form, classification → scroll/focus
  tax class, disposal-value → edit transfer-out, bonus-stripping → open
  bonus-credit form, EPF employee-amount → edit that event, FMV → scroll +
  open FMV form, FX rate → Settings deep link; unhandleable fix links hidden.
  C:HoldingDetailPanel:198-320. H: Incomplete badge → Quality screen only.
- [ ] **Partial** — Deep-link entry: open panel with edit-event, open-fix,
  or bonus-credit date from other screens. H: detail by holding id only.
- [ ] **Partial** — Loading/empty: web panel absent until detail loads;
  H: "Loading your ledger", "This holding is no longer here" + Back to
  holdings (H-extra, good). Sold-out state: web — figures; H fully-sold
  realised-gain layout (Present, different).

### 5.2 Summary block (HoldingDetailSummary)

- [ ] **Present** — Market value / Unrealized P&L / Cost basis / XIRR
  Return stat grid, — + QualityBadge when unknown, sold-out —.
  H adds Units, Price/NAV, Average cost, Day's change, sale
  proceeds/realised/quantity-sold when closed.
- [ ] **Missing** — Foreign-currency figures: native market value, native
  gain, native cost + avg, share-price vs rupee (FX) gain split,
  latest price in currency + ₹ equivalent, price source label, FX rate
  "1 USD = ₹x" + date, missing-rate explanation, day change in ₹ and
  native with SBI-rate tooltip. H: Currency row only; amounts in ₹.
- [ ] **Missing** — Manual price panel: typed-price display + date,
  Set price / Enter price by hand, Remove typed price, form Price date
  (1900-01-01…today) + Closing price (symbol), Save price/Cancel,
  Saving…, error callout, split-since-typed resets form, quality-fix
  auto-open. H: no manual price entry anywhere in detail.
- [ ] **Partial** — Quality note callout (privacy-masked) and
  reconcile-corporate-action hint. H: Incomplete/Complete explanation text.
- [ ] **Missing** — Bonus-stripping adjustment callout (paid cost vs tax
  cost, note) and pending-bonus callout (per-account due list, value
  counted from ex-date, units on allotment).
- [ ] **Missing** — Unmatched-sales callout in detail (count, units/type/
  account/cause list, QualityBadge).
- [ ] **Present** — Record transaction for this holding button
  (hidden for FD on web; FD gets Record FD transaction per deposit).
  H: Add transaction + Record transaction for this holding.
- [ ] **Missing** — Indian-listing control: Listed in India / Not listed /
  Reset, foreign-ISIN read-only, busy/error. 
- [ ] **Missing** — Company-share control: "Company share, or ETF or fund?"
  Company share / ETF or fund toggle, busy/error.
- [ ] **Partial** — Account/institution/folio/ISIN/ticker/scheme/currency
  facts: H KeyValueRows Present; web carries these in panel subtitle,
  lots/transactions account columns, FD/NPS blocks.

### 5.3 FD, SGB, tax class, FMV panels

- [ ] **Partial** — FixedDepositDetails per deposit: account label +
  masked reference, summary tracking (bank-reported balance, reported
  principal, projected maturity value) vs ledger tracking (principal
  recorded, interest credited, withdrawals, current balance), rate %,
  opening date, maturity, Record FD transaction, Edit FD details form
  (new reference, clear-reference checkbox, annual rate, maturity,
  Save/Cancel, error). H: FD terms only at manual creation; detail shows
  generic figures; no per-deposit block, no edit, no summary/ledger split.
- [ ] **Partial** — SgbDetailsPanel: series name + NSE symbol, badge
  From built-in table / Entered by you / Details needed, read-only issue/
  maturity/nominal price/coupon + source link + "never your purchase cost",
  editable form for unknown ISIN (issue, maturity, nominal ₹/g, coupon
  0–20, Save, error). H: SGB issue price/coupon/issue date at creation,
  maturity + tranche/exemption note in tax section; no detail edit panel.
- [ ] **Partial** — TaxClassPanel (MF/ETF): effective class before/from
  1 Apr 2025 with source (set by you / AMFI / guessed-not-verified / kind),
  class help InfoTips, 35%→65% rule explanation, user-override note,
  "Set the class yourself / Change your choice" disclosure with two
  selects, live preview (sales changing, per-FY/PAN estimated tax and
  slab-gain before→after, per-sale term/section/rate before→after,
  unchanged count, other-family-members warning, not-tax-advice),
  Save my choice / Back to automatic / Preview going back, load/preview/
  save/back errors, guessed warning styling. H:HoldingTaxSection: class
  label + source, dialog with fund tax class choices (broader class list),
  Automatic; no split-date pair, no preview, no back-to-automatic flow.
- [ ] **Partial** — Fmv2018Panel: "31 Jan 2018 FMV" + grandfathering
  InfoTip, value or Not known, Family-wide, source/Entered by you,
  Enter value / Edit / Change / Remove, split-aware entry guidance
  (divide-by-split rules, before-split label), placeholder, Save/Cancel,
  focus management, privacy-blanked input, save/remove errors.
  H: FMV value + source label + dialog field with >0 validation;
  no remove, no split guidance, no family-wide note.
- [ ] **Present (H-extra)** — STT paid buy/sell/redeem, SGB held-from-issue /
  redeemed-at-maturity flags in tax dialog. Web handles STT elsewhere.

### 5.4 Price chart, lots, transactions in detail

- [ ] **Partial** — Price/NAV history line+area chart (hidden if ≤1 point),
  "Adjusted for splits and bonuses" subtitle, table toggle with last 20
  Date/Price (₹)/Source, privacy-masked axis/tooltip. H: value-over-range
  + invested-over-range charts with range chips (1M/6M/1Y/All) and scrub;
  no price/NAV series, no source column, no adjusted note.
- [ ] **Partial** — Detail lots table: Acq (held-by fallback), Account
  (+owner), Units, Cost (paid + adj. split for bonus-stripping),
  Enter cost & date link, Enter-rate button when only FX missing, Term
  badge/Unknown+reason, QualityBadge. H:LotRow: date, units, cost, term,
  Enter cost & date; no account column, no rate link, no quality badge.
- [ ] **Partial** — Transactions table: Date / Type (Bank balance for FD
  snapshot, Cover sale tag, withheld tag, account+owner) / Qty
  (+statement note) / Amount (+QualityBadge) / Action (Enter cost link,
  Enter-rate button, Edit, Duplicate, Delete icon buttons with disabled
  reasons as titles). H:EventRow with Edit/Remove, show-all/fewer;
  Duplicate only from ledger tab, no Enter-cost/rate links in rows,
  no tags/notes.
- [ ] **Present** — Delete confirm inline (scheme-change / RSU+cover /
  plain variants on web; H generic remove dialog), 409 shortfall
  Delete anyway, mutating busy + error callout.
- [ ] **Partial** — Duplicate transaction: web prefill rules + disabled
  reasons (duplicateEvent.ts), taken-dates for monthly repeats.
  H: duplicate from ledger events with form seed; no disabled-reason copy.
- [ ] **Partial** — CostEntryForm: "Enter cost & purchase date", purchase
  date (only for acquired-on types), total cost (currency), charges,
  derived price hint, cost/date/both guidance, Save cost & date/Cancel,
  scroll+focus, error. H: Enter cost & date opens generic edit dialog.

### 5.5 Corporate actions (CorporateActions)

- [ ] **Partial** — Section header "Corporate actions (n)", Add corporate
  action (equity/ETF/MF only), empty text, Saved. Updating this holding…
  state. H: "Corporate actions" list of bonus/split events + empty
  guidance to use Add transaction; no dedicated section actions.
- [ ] **Missing** — Statement bonus-credit callout: prefills list
  (units, credit date, accounts), Save bonus with record date per credit,
  mismatch notes, never-added-on-top explanation.
- [ ] **Partial** — Action form kinds: Bonus, Split or consolidation,
  Demerger, Merger (shares only), ISIN change. H: Bonus + Split only
  (announcement-purpose paste parser is H-extra).
- [ ] **Partial** — Ratio fields with share/unit wording, worked examples,
  merger/demerger explanations, cash-merger refusal copy; new-company
  ISIN/name, demerger cost-% with where-to-find-it; ISIN-change join/
  separate explanation; ex-date (required for bonus-credit), record date,
  allotment date with bounds; bonus holding-period/fraction/bonus-stripping
  notes; ≥2-for-1 confirmation checkbox. H: ratio + effective date +
  held→after preview + validation errors.
- [ ] **Missing** — Live preview (debounced, abortable): units held
  before→after, multiple, warnings, old/new company cards (units, avg
  cost), per-account table (units, avg cost, fraction note), date-used
  and record-date notes, preview error, Save disabled until preview ok.
  H: static held→after line only.
- [ ] **Missing** — Edit saved action (kind locked), delete with
  delete-preview ("After deleting"), Keep it, deleting busy/error,
  history toggle "Show/Hide earlier versions and deleted actions" with
  loading/empty ("Nothing was changed or deleted.")/error list
  (retired date, description, ex/record/allotment, source, saved date).
- [ ] **Partial** — Saved action row: description, ex-date, record/allotment
  presence, source label, date notes, per-account got/will-get credited
  units. H: bonus/split event rows with ratio.

### 5.6 Danger zone (HoldingDetailDangerZone)

- [ ] **Present** — Collapsible Danger zone · Remove holding,
  Remove holding & all transactions, confirm with count + name,
  PAN-scope wording, correcting-entry explanation, Cancel,
  Removing… busy, error.
- [ ] **Missing** — Ignore in future CAS/broker imports checkbox (default
  on) with restore instructions (Settings→Ignored Instruments, undo
  imports, re-import) and the unchecked variant copy; NPS scheme-change
  reversal warning. H: explicitly states no ignore list yet; re-import
  can bring it back.

## 6. Manual add / edit flows

### 6.1 Manual panel (ManualEventPanel + ManualEventFields)

- [ ] **Partial** — Right panel "Add manual transaction or asset" /
  "Duplicate transaction", subtitles, focus first field (kind or date for
  duplicate), typed-text guard. H: dialogs AddHoldingFormDialog /
  TransactionFormDialog.
- [ ] **Missing** — Catalog search "Search NSE / AMFI catalog" (equity/ETF/
  MF/SGB, INR only): debounced, dropdown with kind · ISIN/ticker ·
  currency · latest price (privacy-masked), pick fills kind/currency/name/
  ISIN/ticker/price, "Nothing found for … type details below", transient
  errors ignored. H: manual name + optional AMFI code / exchange symbol.
- [ ] **Partial** — What are you adding?: Asset kind Stock/ETF/Mutual Fund/
  SGB/EPF/PPF/Fixed Deposit/Custom Asset; Event type per kind (equity
  +RSU_VEST, custom +VALUATION, SGB_ISSUE first, balance kinds
  CONTRIBUTION/INTEREST/VALUATION/OPENING_LOT/WITHDRAWAL, FD
  CONTRIBUTION/INTEREST/WITHDRAWAL); Currency INR/USD (locked for
  INR-only kinds and prefilled/duplicate/FD). H: Type chips MF/Equity/SGB/
  EPF/PPF/NPS/FD/Cash/Other (no ETF/Custom distinction, Cash extra);
  transaction types Buy/Sell/Opening lot/Dividend/Interest/Fee/Bonus/Split
  (no Transfer in/out, Withdrawal, Valuation, RSU vest, SGB issue as types).
- [ ] **Partial** — Instrument: name with per-kind placeholder, ISIN/ticker
  optional (hidden for balance assets), FD reference/rate/maturity.
  H: name, AMFI/symbol, FD terms; ISIN not entered manually.
- [ ] **Partial** — Owner & account: Owner PAN select + "Enter another
  PAN…" custom mode, account select filtered by owner+kind compatibility,
  account-name fallback (MANUAL-<last4>), locked FD account.
  H: Person chips (name, masked PAN stored), account chips + new-account
  label, account-type inference. Full PAN never stored in H (by design).
- [ ] **Partial** — Transaction details by field plan: quantity/price/
  total amount (auto qty×price, computed total, custom amount required),
  amount-only labels (contribution/interest/withdrawal/valuation/opening,
  FD principal/interest-credited), custom valuation units+stated value,
  dividend/SGB-interest amount-only, fees. H: balance/invested or
  quantity/cost/price fields with unknown-stays-unknown copy; no fees
  field in add-holding, Fee as separate transaction type.
- [ ] **Missing** — Foreign/employee fields: ESPP employer rupee value on
  foreign BUY; RSU vest (shares vested, market value/share, employer
  rupee value, tax-at-vest none/withheld/sell-to-cover with withheld
  shares or cover date/shares/price/fees); foreign dividend tax withheld/
  date/country. H: none.
- [ ] **Partial** — EPF fields: employee/employer amounts on contribution,
  taxable-corpus on opening lot + pre-1-Apr-2021 note. H: employee/employer
  share of invested at creation; no taxable corpus.
- [ ] **Partial** — Repeat monthly: balance-kind contribution/interest,
  repeat-until date, generated date chips press-to-leave-out, taken dates
  excluded, restore-all, >10-years warning + save disabled,
  "Save N transactions". H: repeat count 2–120 months on transactions
  (not sell), existing dates skipped; no per-date exclusion chips.
- [ ] **Missing** — Conflict flows on save: shortfall Record anyway;
  shared-folio "Save in the joint folio"; ticker-matches-Indian-share
  "Use {name}" (≤3) / "Save as a different share"; each with Cancel,
  busy Saving…, form error callout. H: inline validation/submit error only.
- [ ] **Partial** — Save semantics: idempotency save-key retained across
  retries/lost answers, new key after success; success "Saved in
  {account}" notice; form partially reset, panel closes. H: local append,
  dialog closes; no saved-in message.
- [ ] **Partial** — Prefills: quick-add from holding (identity pinned,
  currency locked), FD deposit, duplicate copy, enter-value for stated
  balance, return-to holding/tax. H: add-transaction from detail;
  duplicate from ledger; no enter-value/return-to.

### 6.2 Event edit (EventEditFields + both edit forms)

- [ ] **Partial** — Fields: event type (per-kind + imported extras:
  SWITCH_IN/MERGER, SEGREGATION, REDEMPTION, DIVIDEND_REINVEST; statement
  opening locked to OPENING_LOT; legacy type retained), trade/payment
  date, units, price, amount, fees (units mode only), foreign dividend
  tax trio, ESPP employer value, RSU employer value + vested/withheld,
  linked RSU vest select (None-use-FIFO), EPF employee/employer +
  sum rule, EPF taxable corpus + date rule. Hidden fields stripped on
  save; edit hint line; change-only payload; save-key retry safety.
  H: transaction dialog fields (type/qty/amount/date/repeat/bonus-split);
  edit = reversal + corrected entry copy. No type-change matrix, no
  foreign/RSU/EPF-tax fields, no hint.
- [ ] **Present** — Save changes / Cancel, Saving… busy, error,
  shortfall Record anyway. H equivalents in dialog form.

## 7. Cross-cutting states checklist

| State | Chavanni Overview/Holdings | Homefolio | Status |
|---|---|---|---|
| Loading | tab loading, stale-scope retention, events lazy-load, NPS load, CA history/preview, chart chunk, syncing, updating plugins/holding | ledger loading, syncing, analytics rebuild clears figures | Partial |
| Empty | onboarding, section-empty ×5 buckets, positions/lots/events, movers, allocation/market-cap/sector, cashflow table, margin notes, CA list/history, NPS forms disabled | onboarding, bucket-empty, positions/closed/lots/events, asset mix, top holdings, cashflows, movers, recent, margin notes | Partial |
| Error | tab error+retry, page-load boundary, chart error+reload, form/API errors per panel, 409 shortfall/shared-folio/ticker, delete/edit/save errors, NPS load, update silent | startup error, form validation, price-refresh message, import errors | Partial |
| Success | notice/actionMsg, saved-in-account, NPS form messages, deleted/edited messages, copied, sync result | price-refresh message; most mutations silent | Partial |
| Privacy | every ₹ masked incl. notes/tooltips/plugin values/chart tables; % visible; PAN masked | amounts hidden, % visible, masked identifiers | Present |
| Unknown ≠ ₹0 | — with quality badge/reason everywhere | — with incomplete disclosures | Present |
| Accessibility | aria-expanded/pressed/labels, roles alert/status/dialog, focus trap/return, keyboard rows, `/` filter, chart aria summary + table | contentDescriptions, headings, chart scrub actions | Partial |

## 8. Biggest gaps (ranked)

1. **NPS management in Holdings** — panel, summary, 5 forms, scheme
   change/charge: Missing (§4.4).
2. **Corporate actions beyond bonus/split** — demerger, merger, ISIN
   change, preview, edit/delete/history, statement bonus credits: Missing/
   Partial (§5.5).
3. **Foreign/RSU/ESPP** — USD holdings figures, FX gain split, manual
   price, enter-rate links, RSU vest/cover/withheld, foreign dividend
   tax, listing/company-share controls: Missing (§5.2, §6.1).
4. **Market-cap/sector breakdown on Overview** incl. empty-state taxonomy:
   Missing on Summary (§3.4).
5. **Quality system** — per-figure badges, explanations, in-panel fix
   routing: Partial (§5.1).
6. **Manual catalog search + conflict flows** (shared folio, ticker match,
   shortfall): Missing (§6.1).
7. **Exports** — full ledger archive zip, Holdings import button: Missing (§4).
8. **Unmatched sales / pending bonus / bonus-stripping** surfaces: Missing.
9. **FD/SGB/tax-class/FMV detail panels** with edit/preview/remove: Partial.
10. **Server-only by decision**: plugin cards, update notice (§3.6, §3.8).
