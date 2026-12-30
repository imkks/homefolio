# Parity inventory C — OverlapRisk + DataHealth + Reconcile + Settings + Auth

Static-text inventory only. No code edited, no Gradle run, no device check.
Chavanni source: `~/workspace/analysis/chavanni/frontend/src/` (v0.7.0 tree as
present on disk). Homefolio source: `~/workspace/homefolio-android/`
(`app/src/main/java/com/homefolio/app/…` unless a `core/…` path is given).

## How to read this

- **MATCH** — same feature, same/equivalent static text and state in Homefolio.
- **PARTIAL** — screen/section exists but data, controls, states or text diverge;
  the divergence is named. Never read PARTIAL as "works".
- **MISSING** — no Homefolio counterpart found in static source.
- **NA-SERVER** — Chavanni server/web-only by construction (passkey RP, MCP
  listener, WASM sandbox, server folders/cron, CLI/Docker). Homefolio often
  shows an honest "does not exist here" note instead of a fake control; that
  note is quoted, and the feature is still MISSING/NA, not parity.
- **HF-ONLY** — Homefolio addition with no Chavanni counterpart in this slice.
- Dynamic/server-supplied text (health item subject/detail, feed labels,
  `base_description`, hints, plugin names, job labels…) is inventoried as a
  *slot*, not quoted as static text, because its wording lives in the
  Chavanni backend / Homefolio logic, outside these files.
- Privacy/sample/scope are cross-cutting props on almost every Chavanni page
  (`privacy`, `sampleMode`/`dataMode`, PAN scope, `themeKey`); Homefolio
  equivalents are amounts-hidden masking, sample ledger, PAN scope + asset
  bucket, Passbook System/Light/Dark. Differences are noted per row only
  where behaviour differs.

## 0. File inventory (every file in scope)

### 0.1 Chavanni — 33 non-test files, 10,161 lines

| # | File | Lines | Role |
|---|---|---:|---|
| 1 | `pages/OverlapRiskPage.tsx` | 436 | Look-through page shell, coverage, stat cards, 2 charts, sync callout |
| 2 | `pages/DataHealthPage.tsx` | 902 | Quality page: summary, fix-first groups, instrument questions, ISIN link, sources/feeds |
| 3 | `pages/ReconcilePage.tsx` | 445 | Reconcile table/cards, filter, double-count + mismatch callouts |
| 4 | `pages/SettingsPage.tsx` | 509 | Settings shell, 6 tabs, shared state, passkey register, MCP config snippets |
| 5 | `pages/AuthScreen.tsx` | 666 | Brand pane + passkey/recovery/bootstrap/start sign-in |
| 6 | `components/overlap/FundLookThroughTable.tsx` | 454 | Fund table/cards + expandable drilldown |
| 7 | `components/overlap/OverlapMatrix.tsx` | 227 | Matrix / Top-pairs pairwise overlap |
| 8 | `components/overlap/PlanAuditTable.tsx` | 123 | Direct vs Regular audit table/cards |
| 9 | `components/overlap/UncoveredHoldingsTable.tsx` | 137 | Uncovered holdings table/cards |
| 10 | `components/overlap/UnderlyingStocksTable.tsx` | 314 | Company exposure table/cards + source breakdown |
| 11 | `components/datahealth/BackupHealthSection.tsx` | 150 | Last-good/second-folder backup health card |
| 12 | `components/settings/BrokerRecipesCard.tsx` | 247 | Broker recipe list/upload/enable/remove |
| 13 | `components/settings/DatabaseBackupCard.tsx` | 303 | DB backups list, run, copy path/command, restore |
| 14 | `components/settings/DiagnosticsCard.tsx` | 184 | Server/scheduler logs + diagnostics download |
| 15 | `components/settings/ExchangeRatesCard.tsx` | 290 | USD→INR lookup, manual overrides |
| 16 | `components/settings/FullBackupCard.tsx` | 315 | Encrypted full backup download + restore upload |
| 17 | `components/settings/RestoreConfirmDialog.tsx` | 119 | Shared restore confirmation (db-only/bundle/encrypted-full) |
| 18 | `components/settings/SavedColumnMappingsCard.tsx` | 117 | Saved CSV/Excel column mappings, delete |
| 19 | `components/settings/SecondBackupCard.tsx` | 197 | Second backup folder path + health |
| 20 | `components/settings/SecondBackupEncryption.tsx` | 267 | Second-folder encryption passphrase, delete plain copies |
| 21 | `components/settings/SettingsExtensionsTab.tsx` | 1088 | WASM plugins + built-in corporate-action proposer |
| 22 | `components/settings/SettingsFamilyTab.tsx` | 425 | Family PANs, accounts/folios, owner + settles-into linking |
| 23 | `components/settings/SettingsGeneralTab.tsx` | 59 | Theme card + margin-notes restore |
| 24 | `components/settings/SettingsMcpConfig.tsx` | 80 | Remote (HTTP) + local (stdio) MCP config snippets |
| 25 | `components/settings/SettingsMcpTab.tsx` | 656 | MCP/REST toggle, token issue/list/pause/resume/revoke |
| 26 | `components/settings/SettingsPasskeysCard.tsx` | 194 | Registered + other-address passkeys |
| 27 | `components/settings/SettingsRecoveryKeyCard.tsx` | 88 | Recovery key status/create/replace |
| 28 | `components/settings/SettingsSecretsCard.tsx` | 129 | Encrypted secrets / CAS passwords CRUD |
| 29 | `components/settings/SettingsSecurityTab.tsx` | 151 | Security tab composition + issued-recovery-key notice |
| 30 | `components/settings/SettingsSessionsCard.tsx` | 142 | Signed-in sessions, sign out one/others |
| 31 | `components/settings/SettingsSystemTab.tsx` | 590 | Scheduled jobs, CA backfill, price lookups, thresholds, ignored instruments + card composition |
| 32 | `components/settings/SettingsThemeCard.tsx` | 21 | Theme heading + ThemePicker |
| 33 | `components/settings/StatementFilesCard.tsx` | 136 | Keep/delete original statement files |

Test files present (not inventoried line-by-line; they assert the text above):
`pages/{OverlapRiskPage,DataHealthPage,ReconcilePage,SettingsPage,AuthScreen}.test.tsx`;
`components/settings/{BrokerRecipesCard,DatabaseBackupCard,DiagnosticsCard,
ExchangeRatesCard,FullBackupCard,SecondBackupCard,SecondBackupEncryption,
SettingsExtensionsTab,SettingsMcpTab,SettingsPasskeysCard,
SettingsRecoveryKeyCard,StatementFilesCard}.test.tsx`.
No tests under `components/overlap/` or `components/datahealth/`.

Shared Chavanni dependencies used by this slice (outside scope, named so
nothing looks self-contained): `components/ui` (Card/Button/Badge/Callout/
Tabs/SegmentedControl/Field/Input/Checkbox/Dialog…), `components/common/
{EmptyState,InfoTip,QualityBadge,LongText,ResultMessage,BrandMark,
ThemePicker,PanText,RecoveryKeyNotice}`, `components/money/Money`,
`charts/LedgerChart`, `lib/{api,istDate,quality,pan,labels,sourceLabels,
units,settingsTabs,cron,inbox,recipeStatus,download,saveKey,webauthn,
dataHealth}`, `api/schema` DTOs, `components/overview/OverviewPluginCards`
(Extensions preview), shell nav (`overlap`/`health`/`reconcile`/`settings`,
PAN-scope tabs = overview/holdings/health/tax/reconcile/overlap; mobile
"More" = reconcile/overlap/settings).

### 0.2 Homefolio counterparts

| Area | Homefolio files | Lines |
|---|---|---:|
| Look-through | `feature/lookthrough/LookThroughScreen.kt`; `feature/summary/LookThroughCard.kt`; engine `core/feeds/…/LookThrough.kt`, `MfPortfolioMatching.kt` | 1351 + 256 |
| Quality/DataHealth | `feature/datahealth/{DataHealthScreen,DataHealth,HealthDepthSection}.kt`; `feature/healthdepth/HealthDepth.kt` | 1341 + 1243 + 566 + 1728 |
| Reconcile | `feature/reconcile/ReconcileScreen.kt`; logic in `HealthDepth.kt` (`Reconcile`) + `HealthDepthSection.kt` quick check | 1073 |
| Settings | `feature/settings/SettingsScreen.kt` (incl. `LicencesScreen`, saved mappings); `feature/backup/{BackupSection,ScheduledBackupSection}.kt`; `feature/diagnostics/DiagnosticsSection.kt`; `feature/privacy/PrivacyScreen.kt` | 1180 + 826 + 291 + 147 + 776 |
| Auth | `security/{AppLockGate,AppLockDecision}.kt`; `feature/firstrun/FirstRunScreen.kt`; app-lock/consent/delete in `PrivacyScreen.kt`; `data/importing/CasPasswordStore.kt` | 271 + 55 + 257 |
| Shell/state | `ui/shell/AppShell.kt` (destinations Summary/Holdings/Quality/Look-through/Inbox/Reconcile/Tax/Settings, scope, bucket, masking, theme, command palette); `ui/state/HomefolioState.kt`; `data/persistence/AppPreferences.kt` | 914 + 4051 + 322 |

### 0.3 Headline verdicts

| Area | Verdict |
|---|---|
| OverlapRisk | PARTIAL — full screen skeleton, coverage/stat/search/expand/matrix-toggle/plan-audit UI present; **fund disclosures, TER/expense ratios, sector/cap for direct shares are not loaded**, so fund look-through, overlap values, sector/cap and extra-cost are honest unknowns, and there is no "Sync MF Holdings" action. |
| DataHealth | PARTIAL (closest) — completeness, fix-first groups, sources, feeds, backup health all present, plus HF-only alerts/quick-reconcile/CA-proposal; **no in-page instrument questions, no ISIN-link confirm, no server feed/backup semantics**, statement periods/gaps often unrecorded, thresholds read-only. |
| Reconcile | PARTIAL/DIVERGENT MODEL — Chavanni rows come from imported statement snapshots persisted server-side; Homefolio has **manual per-visit balance entry only** (imports check at read time, snapshots not kept), no double-count callout on this screen, no transcribed/hint rows. Filter/stats/inspect-fix match in shape. |
| Settings | PARTIAL — same 6 tab labels; General/Family/Sync partly real; **Extensions, MCP/tokens, passkeys/sessions/recovery, recipes, FX, cron schedules, statement-file retention are absent/NA** with explanatory notes; backup model is one encrypted file + scheduled folder, not DB tiers/second-folder/full-backup trio. |
| Auth | NA-SERVER + HF-ONLY — no passkey/recovery/bootstrap/session/RP concept; equivalent is first-run choice + device app lock (biometric/PIN) + backup password. Brand/empty/sample states only loosely correspond. |

---

## 1. OverlapRisk (`OverlapRiskPage` + `components/overlap/*`)

Props: `data: LookThroughResponse, privacy, sampleMode=false, themeKey,
onRunJob?`. Local state: `syncingMf`, `syncError`. Order: header →
coverage card → 4 stat cards → Uncovered → Fund look-through (if funds) →
Sector + Market-cap charts → MF-disclosure callout (if any) → OverlapMatrix
→ UnderlyingStocks → PlanAudit.
Homefolio order (`LookThroughScreen`): header → CoverageCard → StatCards →
"Worth knowing" (conditional) → Uncovered → Fund look-through → Sector →
Market cap → OverlapSection → Underlying stocks → PlanAuditSection →
unknown-values footer. Entry points: shell destination "Look-through"
(short "Look", group Portfolio), Summary `LookThroughCard`
("Look-through & fees"), Settings General nav row.

### 1.1 Page shell, empty state, coverage, stats

| Chavanni element / static text | State/flow | Homefolio | Verdict |
|---|---|---|---|
| H1 `Look-through`; sub `Direct shares plus disclosed fund and ETF holdings, with pairwise overlap using SEBI's Σ min(wA, wB) formula.` | always | Title `Overlap & Risk`/`Look-through`; entry subtitle `Company exposure underneath your funds, overlap and plan audit` | PARTIAL — SEBI formula text only in Overlap section subtitle, not header |
| Empty (`total_value=null` ∧ no funds/uncovered/underlying): `Nothing to look through yet`; body `Once you hold shares, ETFs or mutual funds, this page will show which companies they really hold, how much of your portfolio is covered by fund disclosures, the pairwise overlap between your funds and ETFs, sector and market-cap mix, and Regular vs Direct plan fee drag.` + `Import a statement or add a holding, then sync fund disclosures from Settings → Sync & Backups.`; CTA `Import statements` → `#inbox` | empty | `Nothing to look through yet` / bucket variant `Nothing in {bucket} to look through`; `Import a statement or add a holding with a price, and company exposure underneath your funds will be worked out here.` / `No {bucket} in this scope. Switch the bucket above to All…`; CTA `Import statements`; plus loading `Loading your ledger` and error `Look-through could not be worked out` / `Your ledger is unchanged. Holdings and prices still show on Summary and Holdings.` (HF-only states) | PARTIAL — no sync-disclosures instruction (no such job) |
| Coverage card `aria-label="Look-through coverage"`, eyebrow `Look-through coverage`; `Covers {covered} of {total} ({pct}%)` + QualityBadge(subject=`Look-through coverage`) or `Coverage unavailable` + badge | `coverageKnown = total≠null ∧ coverage_pct≠null` | CoverageCard: `Look-through coverage`, `Covers … of … (…%)`, coverage bar + a11y `Coverage bar: … percent covered`/`coverage unknown`; no QualityBadge component | PARTIAL |
| Right stats: `Covered`, `Not in shares`, `Uncovered` (+ `+ N with no price (value unknown)`, `+ N with no exchange rate (value unknown)`) | counts from unvalued uncovered (`fx_rate_missing` split) | `Covered`/`Direct shares + disclosed fund share rows`, `Not in shares`/`Listed fund rows that are not company shares`, `Uncovered`/`Partial or missing disclosure, gold or debt, or no price`; no no-price/no-FX count suffixes; disclosure-freshness line instead (see below) | PARTIAL — FX split MISSING (no foreign vertical) |
| Server text slots: `base_description`, `coverage_description`, `Company percentages below are shares of {stock_pct_base}.` | dynamic | Replaced by fixed captions above + `Disclosure freshness: no fund portfolio disclosures are loaded on this phone yet, so there is no disclosure month to show. Funds above are uncovered for that reason, not estimated.` or `Disclosure months in use: ….` | DIVERGENT-TEXT |
| Stat 1 `Covered Value`, sub `Direct shares + fund share rows` | compact Money, privacy-masked | `Covered value`, same sub | MATCH (case differs) |
| Stat 2 `Effective Stocks (1 / Σw²)` + InfoTip `EFFECTIVE_STOCKS`; value or `—`; badge `<10 Concentrated`(warning) / `≤20 Moderate`(accent) / `>20 Diversified`(gain); sub `{n} company exposures` | thresholds in page | `Effective stocks`, sub `1 / Σw² of company exposure`, same three labels/thresholds (`diversificationLabel`); no InfoTip, no company-exposure count sub | PARTIAL |
| Stat 3 `Top-10 Concentration`; `{pct}%` or `—`; bar, warning colour ≥75%; sub `Of company exposure` | | `Top-10 concentration`, bar + a11y, same sub; warning threshold not evidenced in static text | PARTIAL |
| Stat 4 `Regular-plan extra cost / yr`: `₹0 · All Direct ✓`/`No plan commission drag` \| Money + `plan_audit_notes[0]` or `Over Direct, at published expense ratios` \| `—` + `No mutual funds` or note | `all_direct`, drag null-ness | `Regular-plan extra cost/yr`: `No mutual funds` \| `Unknown — expense ratios are not loaded on this phone, so no spread over Direct is assumed` \| `No Regular plans detected from scheme names` \| `Plan type could not be read for some funds` + `{unknown} of funds; their extra cost is unknown, not zero.` **Never ₹0/All-Direct-✓, never a computed drag** | PARTIAL — computed drag MISSING (no TER feed) |
| Privacy: Money masked; chart table values `₹ •••••` | `privacy` prop | Amounts-hidden masking; overlap % stays visible (`Overlap percentages stay visible while amounts are hidden.`) | MATCH in intent |

### 1.2 UncoveredHoldingsTable

Heading `Uncovered holdings` (inferred from component; sub
`Left out of covered value; still in the total base`), search placeholder
`Search uncovered holdings, reasons, or disclosure month…`, columns
`Holding` (name + ISIN or `No ISIN`), `Class`, `Value`, `Reason`
(reason_label + detail), `Disclosure` (month). Mobile cards: name, ISIN,
value, `Class:`, disclosure, reason. Empty-after-search `No matching
records.`; none-at-all `All priced holdings in the base are covered.`
Sortable/searchable via LedgerTable (TanStack).
Homefolio: same heading/sub/search placeholder; rows expandable
(`Open holding`, `No ISIN`, `Disclosure {month}`, reason detail,
`Partly covered`); search-empty `No uncovered holdings match this search.`;
none `Everything in the base is covered — no holding is left out.`
Verdict: PARTIAL/MATCH shape — no column headers/sort (card list), reason
codes limited by missing disclosures/FX.

### 1.3 FundLookThroughTable

Heading `Fund look-through`, sub `Disclosure month per fund and the rest not
in shares`; search `Search fund, class, disclosure month or reason…`;
columns `Fund / ETF` (expand chevron, name, ISIN/`No ISIN`), `Class`,
`Market Value`, `Looks through` (`Covered`/`Partial`/`Uncovered` badge +
`— {reason_detail}`), `Disclosure`, `Listed %`, `Shares %`,
`Not in shares (listed)` (value + `not in shares` caption). Expanded
drilldown (`fund-details-{id}`): left `Disclosed shares · % of fund`
`(Top {n} of {stocks_count} · % of fund)` list (name, ISIN/`· No ISIN`,
weight %), right `Sector mix` bars + `incl. trust units` note. Mobile
`<details>` cards mirror this (`{share}% shares`, status, reason, top
holdings). Search-empty `No matching records.`
Homefolio: `Fund look-through`, sub `Disclosure month is the portfolio month
the figures come from. “Not in shares” is the listed part that is cash, debt
or other non-share rows.`, same search placeholder, search-empty `No funds
match this search.`; FundRow shows `Looks through`, `Listed %`, `Shares %`,
`Not in shares (listed)`, `{x}% listed`, `Stocks listed`, expand
`Show/Hide details`; drilldown replaced by `No disclosure month: portfolio
disclosures are not loaded on this phone yet, so this fund's sector mix and
top holdings cannot be shown.` Verdict: PARTIAL — **top-holdings list and
per-fund sector mix MISSING in practice** (no disclosure data), no table
sorting/columns.

### 1.4 Sector & market-cap charts

Two `LedgerChart` horizontal bars (height 235, top-8 sectors reversed, all
cap slices reversed, `{value}%` axis, axis tooltip): titles
`Look-through Sector Exposure` (aria `Horizontal bar chart of look-through
company sector exposure.`) and `Market Cap Allocation` (aria `Horizontal
bar chart of Large, Mid, and Small cap split.`); accessible table fallback
headers `Sector|Market Cap`, `Value (₹)`, `Weight %`.
Homefolio: `Look-through sector exposure` / `Market cap allocation`
ExposureSections with fraction bars + `{label}: {pct} percent, {value}`
a11y; empty texts `No sector exposure yet — direct shares have no sector
recorded on this phone, and fund disclosures are not loaded yet.` and the
market-cap equivalent. Verdict: PARTIAL — bar list not chart+table, no
tooltip, **direct-share sector/cap metadata and fund sector/cap MISSING**,
so sections are empty for most real portfolios. Summary card adds
`Largest sector`/`Largest market cap` (HF-only placement).

### 1.5 MF disclosure sync callout

Shown when ≥1 MF uncovered with `reason_code=no_disclosure`: warning
Callout `Mutual fund portfolio disclosures not yet synced`, body
`{n} mutual fund scheme(s) has/have no monthly underlying stock disclosure
yet—so their values are listed as uncovered and not spread over companies.`,
button `Sync MF Holdings Now` → `Syncing MF Holdings…` (spinner, disabled
while syncing or `sampleMode`, title/caption `Not available with sample
data`), runs job `sync-mf-portfolios`, error slot fallback
`Failed to sync MF portfolio holdings`.
Homefolio: no button/job; equivalent honesty text in coverage/fund/overlap/
summary (`Fund portfolio disclosures are not loaded on this phone yet, so
{n} fund(s) count as uncovered above and fund overlap is not shown. Direct
shares are already looked through.`). Verdict: MISSING action (disclosure
pipeline absent), PARTIAL messaging.

### 1.6 OverlapMatrix

Heading `Fund & ETF Pairwise Overlap (Σ min(wA, wB))` + InfoTip
`SEBI_OVERLAP`; segmented `Overlap view`: `Matrix` | `Top pairs`
(default matrix; forced pairs when ≤1 fund? `view` falls back); legend
`<20%`, `20–39%`, `≥40% high` (sunken/warning/loss swatches; cell tones:
self/0 sunken, ≥40 loss, ≥20 warning). Matrix: row/col scheme names
(truncated), diagonal `100`, cell `{pct}%`, title
`{a} and {b}: {common} common stocks ({pct}% overlap)` / diagonal
`Disclosed equity holdings sum: {pct}%`. Top-pairs table columns
`Scheme A`, `Scheme B`, `Common stocks`, `Overlap`; mobile cards
`{a} / {b}`, `{n} common stock(s)`, pct badge.
Homefolio OverlapSection: `Fund & ETF pairwise overlap (Σ min(wA, wB))`,
sub `For each pair of funds, the share of the smaller weight in every
company both hold, added up.`, `Matrix`/`Top pairs` toggle with a11y
`Overlap view: Matrix/Top pairs`, pair rows `{a} × {b}`, `{n} common
stocks`, `{pct}%`; when no disclosure data: `Overlap is not shown yet. It
needs monthly fund portfolio disclosures, which are not loaded on this
phone — showing a figure without them would be invented. Direct-share
exposure above is real; fund overlap waits for disclosure data.`
Verdict: PARTIAL — toggle/pairs present, **matrix grid, legend thresholds,
cell titles and any real overlap values MISSING in practice**.

### 1.7 UnderlyingStocksTable

Heading `Underlying stocks` (component), legend `Direct` / `Via funds &
ETFs` swatches, search `Search company, ISIN, sector, or fund…`; columns
`Company` (expand, name, ISIN/`No ISIN`, warning slot), `Sector / Cap`
(`{sector} · {market_cap}`), `Direct %`, `Via funds & ETFs %`,
`Total % of companies` (stacked direct/fund bar, title `Direct {d}% · Via
funds & ETFs {f}%`), `Total Value`, `Held via funds / ETFs` (via names or
`Direct only`). Expanded `company-sources-{key}`: source breakdown list
(badge `Direct`/`Via funds & ETFs`/`Direct holding`, source name, value/%).
Mobile cards mirror with `{direct}% direct · {fund}% via funds`. Search-
empty `No matching records.`
Homefolio: `Underlying stocks`, sub `Company exposure combining direct
shares with what funds and ETFs hold underneath.`, same search placeholder,
search-empty `No companies match this search.`, empty `No company exposure
worked out yet. Direct shares appear here as soon as they are priced; fund
holdings need portfolio disclosures, which are not loaded on this phone
yet.`; StockRow: total %, `Direct {d}% · Via funds & ETFs {f}%`, expand
`Show/Hide sources`, `Direct value`, `Via funds & ETFs`, `Held via: …` /
`Direct only.` / `Source fund not named in the disclosure.`; cap list with
`Show all {n} companies`/`Show fewer companies`. Verdict: PARTIAL — direct
exposure real, fund-via/sector/cap empty without disclosures; no sortable
columns. Footer HF-only: `Unknown values stay out of these figures. They
are never counted as ₹0.` + `This is sample data.`

### 1.8 PlanAuditTable

Heading `Direct vs Regular Plan Audit`; mobile cards + desktop table
columns `Plan` (badge `Regular` warning / `Direct` gain / `Unknown`),
`Mutual Fund Scheme`, `Market Value`, `Regular %`, `Direct %`,
`Extra cost / yr` (Money or `—`, `{ratio}%` caption), `Dated`; source line
slots (expense-ratio source name/link `_blank`, `{oldest} to {newest}`
dates, notes). Card captions `Regular:`, `Direct:`, `Dated:`.
Homefolio PlanAuditSection: `Direct vs Regular plan audit`, totals line
`Regular {v} · Direct {v} · Unknown {v}. Extra cost is unknown — expense
ratios are not loaded, so no spread is assumed.` (masked variant
`Regular and Direct totals are hidden with amounts. …`), empty `No mutual
funds in this scope to audit.`, per-row plan badge `Regular/Direct/Unknown`
(`{plan} plan` a11y), `TER {x}%` or `TER not loaded`, `extra cost unknown,
expense ratio not loaded`. Verdict: PARTIAL — **Regular%/Direct% columns,
dated/source provenance and computed extra cost MISSING**; plan detection
is scheme-name based.

---

## 2. DataHealth (`DataHealthPage` + `BackupHealthSection`)

Props: `data: DataHealthResponse, privacy, accounts?` (owner PAN lookup),
`onNavigate(path), onChanged?`. Local state: `expanded[groupKey]`;
per-question `choices/busy/err`; per-item ISIN `confirming/linking/
linkError/linkSaveKey`. Order (non-empty): header + scope badge →
summary card → `What to fix first` groups → HealthFacts grid
(Statement sources 2/3 | Feeds + Backup 1/3).
Homefolio (`DataHealthScreen`, title `Quality`): header → CompletenessCard
→ `What to fix first` → StatementSourcesSection → PriceSourcesSection
(`Feeds`) → BackupHealthSection → HealthDepthSection (Alerts, corporate-
action coverage, quick reconcile, CA proposal). Entry: shell `Quality`,
Settings General nav, Summary quality row (`DataHealthEntryRow`:
`Missing cost, stale prices, duplicates and more`, `{n} to review`,
`{n} incomplete`).

### 2.1 Header, empty, summary

| Chavanni | Homefolio | Verdict |
|---|---|---|
| H1 `Quality`, sub `What can be trusted, and what to fix first.`; badge `{scope} · as of {date}` | `Quality`; scope in `Things to review · {scope}` / `Completeness · {scope}`; extra `Quality checks the whole selected person scope; the {bucket} bucket does not narrow these checks.`; stale banner `Updating — the figures below are from before the last change and may be stale.`; loading `Loading your ledger`/`Checking your data`; error `Data health could not be checked`/`Your ledger is unchanged. Try again; totals still leave unknown values out.` + `Try again` | PARTIAL (HF-only states) |
| Empty (`data.empty`): scope badge, `Nothing to check yet`, `No holdings or sales in this scope yet. Import a statement or add a holding, then this page shows what can be trusted and what to fix first.`, CTA `Import statements` → `/inbox?tab=upload`; **groups (if any) and HealthFacts still shown below** | `Nothing to check yet`, `Once holdings are added or a statement is imported, anything missing or stale will be listed here.`, CTA `Import statements`; sources/feeds/backup/depth still rendered | PARTIAL |
| Summary: `{pct}` + `of your net worth has complete data`, or `No holding has a value yet — there is no completeness percentage.`; unpriced/rate-missing label slot; `Complete value {complete} of {priced} across {n} priced holding(s). {complete-holdings label}`; badge warning `{attention label}` or gain `Everything checked is in order` | CompletenessCard: `{pct} percent of priced value has complete data` (a11y) / same no-value sentence; `Complete value … of priced value …. Complete means known cost and purchase date with a usable price.`; `Value not known for {n} holding(s) without a price; … never counted as ₹0.`; `{n} thing(s) need(s) attention — see What to fix first.` / `Everything checked is in order. Everything checked is fine.`; checked line `{h} holdings · {a} accounts · {f} feeds · {s} statement sources checked` | PARTIAL — "net worth"→"priced value"; rate-missing (FX) absent |
| All-clear Callout `Everything checked is fine.` + `Checked {h} holding(s) against prices, costs, purchase dates, tax readings and returns, {r} statement balance(s), {s} statement source(s), {f} feed(s) and the last backup — no problems found.` + ShieldCheck `Nothing needs attention. Keep importing statements and syncing feeds as they fall due.` | `Nothing needs attention` / `Every holding shown has a purchase date, cost and a current price, and no duplicates or missing identifiers were found.` | PARTIAL — checked-against list differs (no tax/returns/reconcile claim) |

### 2.2 What to fix first (groups/items)

Chavanni: heading `What to fix first`, caption `Ordered by affected value;
unknown values last`; group card header `{label}` + `{n} item(s)` badge +
explanation (LongText, privacy-masked); preview 3 items (`PREVIEW_ITEMS`)
then link-button `Show {hidden} more {label-lowercase}` / `Show fewer`
(chevrons, `aria-expanded`); instrument-question groups always fully shown.
Item row: subject, `{count} items` badge if >1, account label with masked
owner PAN, detail (masked), fix link (`link_label` or `Open the fix` + `→`,
in-app nav preserving scope/privacy), right value Money(2dp) or
`Value not known`.
Group labels/explanations/item text are **server-generated** (categories in
DTO: holding|tax|income|reconcile|source|feed|backup) — not static in this
file except the two question groups and ISIN flow below.

Homefolio: heading `What to fix first`, caption `Ordered by the value
affected; groups whose value is not known come last. Tap a row to open the
fix.`; header `{title}: {count}` a11y, affected-value line (`At least …
affected; some value not known` / `… affected` / `Affected value not known`
/ `Affected value hidden`); preview + `Show {n} more`/`Show fewer`/
`Show all {count}`; summary strip `{total} things to review`, `Across {a}
of {c} holdings`, `· {i} incomplete`, `· Sample data`. Row: title, context
(`Person · account · ••••••4821` style), detail, fix hint, quantity/price/
entry-date captions (`Latest price: …`, `Entry date …`, `{a} of {t} units`),
tap → holding detail / Settings accounts / holdings list. Footer
`Unknown values stay out of totals. They are never counted as ₹0.` +
sample note.
Homefolio's 16 static groups (`DataHealthKind`, display order = declaration):
`Purchase cost unknown`, `Purchase date unknown`, `No current price`,
`Price may be stale`, `Fund tax class not confirmed`, `Possible duplicates`,
`Missing identifiers`, `Sold more than held`, `Sale proceeds unknown`,
`Balance may be out of date`, `Statement due`, `Possible double count`,
`Possible same holding twice`, `Account owner mismatch`,
`People and joint accounts`, `Other incomplete holdings` — each with the
one-sentence explanation quoted in `DataHealth.kt` (e.g. cost: `Gain and
tax leave these out. They are never counted as ₹0.`).
Verdict: PARTIAL — same UX pattern; group taxonomy is HF-local (no
tax/income/reconcile/feed/backup item families as server groups; those
surface as sections/alerts instead), no per-item fix-link labels/deep links
to Settings tabs, value shown as group affected-value not per-item Money.

### 2.3 Instrument questions (in-page batch answers)

Two server codes get a bespoke group UI instead of item rows:
- `listing_not_known`: ask `Is {subject} listed in India?`, buttons
  `Listed in India` / `Not listed`, bulk `All listed in India` /
  `All not listed in India`, `PUT /api/instruments/listing/batch`
  (`indian_listed`).
- `foreign_kind_not_known`: ask `Is {subject} a company share, or an ETF or
  fund?`, `Company share` / `ETF or fund`, bulk `All company shares` /
  `All ETFs or funds`, `PUT /api/instruments/company-share/batch`
  (`company_share`).
Flow: dedupe by instrument, per-row toggle buttons (`aria-pressed`,
primary=selected, `role=group` aria-label=question), bulk set-all,
primary `Save answers` / `Save {n} answer(s)` / `Saving…` (disabled busy
or 0 answered), batches of 200, error Callout fallback
`Could not save the answers.`, then `onChanged` reload.
Homefolio: **MISSING** — no listing/foreign-kind questions anywhere in
Quality (foreign vertical absent); nearest is `Fund tax class not
confirmed` → fix in holding Tax section. Verdict: MISSING.

### 2.4 ISIN-change link suggestion

Item whose `link_path` carries `isin_link_old/new/old_id/new_id/on/new_name`
renders instead of a link: button `Link old ISIN to new` → inline confirm
box (`role=group`, `aria-label="Confirm ISIN link"`): heading
`Confirm link`, body `Link {old} to {new} ({new_name})? The old and new
ISIN will read as one holding; existing rows and prices stay where they
are. The date that will be saved is {changed_on}. Nothing is linked unless
you confirm.`, buttons `Confirm link`/`Linking…` + `Cancel`; POST
`/api/corporate-actions` `{action_kind:ISIN_CHANGE, ratio 1/1, save_key}`
(idempotency key regenerated after success), error `role=alert` fallback
`Could not link the ISINs.`, reload on success.
Homefolio: `Possible same holding twice` suggestion only — `Possibly the
same as {name}`, `One holding carries ISIN {isin} and the other has none,
with a similar name.`, fix `If they are the same instrument, re-import a
statement carrying the ISIN so they merge; nothing is linked
automatically.` No confirm/link action, no ISIN-change corporate action.
Verdict: MISSING action, PARTIAL detection.

### 2.5 Statement sources

Card `Statement sources`, sub `Last import, the dates each statement
covers, gaps between covered periods and whether a new one is due under
the limits in Settings.` Empty: `No statements imported yet.` Per source
(`source_kind:account_id`): source label, account label + owner PAN, badge
`Due now` (warning) / `Up to date` (gain, has limit) / `No renewal limit`;
`Last import: {date|Never} · {n} day(s) ago · {limit}-day limit`;
`Covers: {periods}` (`{start} – {end}` / `Up to {end}` / `From {start}` /
`Dates not stated`); gap warning `Gap before the next statement: {period}
({n} day(s)), …`.
Homefolio StatementSourcesSection: `Statement sources`, `No statements
imported yet.`, badges `Due now`/`Up to date`/`No renewal limit`,
`Last import: {date}`/`Last import: never`, `Next due: {date}`,
`Renewal limit: {n} days`, but coverage is `Covers: statement period not
recorded on this phone` and gap `Gap before the next statement: cannot be
worked out without statement periods` when periods unrecorded (gap items
also exist as `Statement due` group entries when facts carry them:
`No coverage from {start} to {end} ({n} days); transactions then may be
missing.`). Verdict: PARTIAL — period/gap data largely MISSING on phone.

### 2.6 Feeds

Card `Feeds`, sub `The date of the data itself, the latest run and any
error.` Per feed: label, badge `Old`/`No data` (stale, warning) or `Fresh`
(gain); `Data date: {date|No data yet} · {age} day(s) old · {limit}-day
limit` (special-case `Downloaded:` for `sync-fund-costs`); `Last run:
Never run|Succeeded|Failed|Running|{status} · {IST time}` (failed=red);
error box (masked).
Homefolio PriceSourcesSection: `Feeds`, same sub; per-source rows with
consent states `Blocked — price feeds not allowed` / `Off in Privacy
centre`, `Last tried {time} · succeeded|failed (HTTP {n})|could not be
reached|rate limited|blocked, feeds not allowed|blocked, source off`,
`Not tried yet`, `{matched} matched · {unmatched} unmatched`. No
Fresh/Old/No-data badge, no data-date/age/limit line, no fund-costs feed.
Verdict: PARTIAL/DIVERGENT — attempt/outcome log vs data-freshness model.

### 2.7 Backup health (`BackupHealthSection`)

Card `Last good backup`; info Callout `Daily, monthly and unencrypted
second-folder copies are database copies only: they leave out the master
key (saved CAS passwords), config.toml and the raw statements. Encrypted
second-folder copies and an encrypted full backup include them.`
Last-good box: date, `Old` badge if stale, `{age} days old; the limit is
{limit} days.`, `{kind} · {file}`; or warning `No backup yet.` + link
`Open backup settings` → `/settings?tab=system[&pan_id=…]`.
Damaged: `Damaged backup files skipped: {names}`.
Second folder (if configured): `Second folder: {path}`, `Last good copy
there: {date} · {kind} · {file} · {age} day(s) old (old)` or
`No good copy in the second folder yet.`, `Same disk as the data folder.
One disk failure loses both copies.`, error slot, `Fix in Settings` link
when failed/unavailable. Last run: `Last backup run: {status} · {time}` +
error box. Footer: `Backups are checked with the same restore check before
they are shown.`
Homefolio BackupHealthSection: `Last good backup`; explainer `Encrypted
backups include the whole ledger; saved statement passwords and price-feed
consent are never in them, and PANs stay masked. A manual backup file
cannot be seen after you save it, so only scheduled backups have a
checkable date here.` States: `Sample data: backup export is off` /
`No scheduled backup is set up` / `Scheduled backup is on; no copy has
succeeded yet` / `Last good scheduled backup …`; detail lines
`Last good copy: {date}`, `Without a backup, losing this phone loses the
ledger. Set up a daily encrypted backup to a folder you pick.`,
`Old: {n} days since the last good copy; scheduled backups run daily, so
check the folder is still reachable.`, `Daily encrypted copies go to the
folder you picked; Homefolio uploads nothing itself.`,
`Last backup run: {status}`, link `Open backup settings`.
Verdict: PARTIAL — no damaged-files, second-folder, same-disk, kind/file,
restore-check footer; scheduled-only visibility is an honest HF constraint.

### 2.8 HF-only depth section (no Chavanni Quality counterpart)

`HealthDepthSection`: `Alerts` (`Checked on this phone only — no
notification leaves it. Dismissed alerts stay dismissed; an alert whose
condition clears resolves itself.`), `Concentration limit` choices
`25%`/`40%`/`60%`, `No alerts at these limits.`, per-alert `Dismiss` /
`Snooze 30 days`, `Reopen {n} dismissed alert(s)`; alert families in
`HealthDepth.Alerts`: `112A headroom left`, `Statement older than limit`,
`Price feed stale`, `Holding concentration`, `Corporate action waiting for
review` (+ validation texts). `Corporate-action coverage` summary
(`Corporate actions are not checked automatically yet. {covered} of
{total} held share(s) could be matched by ISIN when a feed is added…`).
`Check against a statement` quick reconcile (holding picker, `Statement
closing quantity`, `Statement date` `yyyy-MM-dd`, errors `Use a real date
as yyyy-MM-dd`/`Statement date cannot be in the future`, `Compare`,
results `Matches the statement`/`Does not match yet`/`Can't compare`).
`Corporate-action proposal` paste-announcement flow (`BONUS 1:1`
placeholder, `Announcement purpose`, `Ex-date`, `Approve and apply`,
`Applied. The quantity change is in your ledger.`, already-recorded/
fractional warnings). Chavanni equivalents live in Extensions/Inbox/
Reconcile, not Quality. Verdict: HF-ONLY placement.

---

## 3. Reconcile (`ReconcilePage`)

Props: `rows, doubleCounts=[], privacy, onFixOpeningLot(row)`. State:
`filter: all|mismatch|ok|compare` (default all). No fetching in page;
rows are server-computed from persisted statement closing balances.
Homefolio: `ReconcileScreen` — manual balance entry per visit (see 3.4),
filter enum, picker search, entered-balance list; logic `HealthDepth.
Reconcile`; entry row `Reconcile`/`Check statement closing balances
against the ledger`.

### 3.1 Header, empty, stats, filter

| Chavanni | Homefolio | Verdict |
|---|---|---|
| H1 `Reconcile statements vs computed ledger`; sub `Closing units on CAMS/KFintech/MFCentral and CDSL statements, against the units your transactions add up to on that date.`; status badge `Nothing checked yet` (neutral) / `{n} mismatch(es) found` (warning) / `{n} can't compare` (neutral) / `All statements match` (gain) | Same H1; sub `Enter closing balances from a statement and each one is compared with the ledger quantity on that date — the same holding can be checked on several dates, and re-entering the same account and date replaces that balance. Imports already check closing balances as they are read; those balances are not kept as snapshots on this phone yet, so balances entered here stay for this visit only and change nothing in the ledger.`; scope-change notice `Scope changed, so the balances entered for the previous scope were cleared…`; no header status badge (callouts below instead) | PARTIAL — model divergence stated in HF text |
| Empty: `Nothing checked yet`; `Statement closing balances will be compared here with the units your transactions add up to, one row per instrument and statement date, with any difference and the value the statement reported.` + `Import a CAMS/KFintech/MFCentral mutual fund statement or a CDSL depository statement in Inbox & Sync to start checking. Nothing has been checked yet, so no result is good or bad.`; CTA `Import statements` → `#inbox` | `Nothing checked yet`; `Add a statement closing balance above and it will be checked against the ledger here — match, mismatch, or can't compare.`; CTA `Import statements` also present; loading `Loading your ledger`, checking `Checking balances against the ledger`, stale `Checking again — the rows below are from before the last change and may be stale.`, error `Balances could not be checked` + `Try again` + `Clear entered balances` (HF-only) | PARTIAL |
| Stat cards `Checked`, `Matched ✓`, `Mismatches`, `Can't compare` (gain/warning colouring when >0) | `Checked balances` heading + same four labels `Checked`/`Matched ✓`/`Mismatches`/`Can't compare`; callouts `{n} balance(s) do(es) not match the ledger. Open … to inspect the holding and fix the missing entry.`, `All statements match.`, `{n} balance(s) can't be compared — … statements are not all from the same date, so no total(s) …` | MATCH labels, PARTIAL callouts |
| Segmented `Show rows`: `All ({n})`, `Mismatches ({n})`, `Matched ({n})`, `Can't compare ({n})`; filter-empty `No rows match this filter.` (cards + table) | Same four filters/counts (`Matches ({n})` — wording differs), a11y `Show rows: …`, same filter-empty text | MATCH (Matched→Matches) |

### 3.2 Callouts

- Double-count (role=alert, warning): `{n} holding(s) may be counted
  twice. The same shares appear as your broker's trades and again as a
  depository row. To fix it, undo the depository import (Inbox → History),
  then import the file again: it will settle the broker trades instead of
  adding units. Chavanni does not change your ledger by itself.` + list
  `{instrument}: {units} units · depository import(s) #{ids} · {depository
  accounts} vs {broker accounts}`.
  Homefolio: **not on Reconcile screen**; equivalent detection is Quality
  group `Possible double count` with fix `Check both accounts; reverse the
  snapshot entry if the trades already explain these units.` Verdict:
  MISSING here / PARTIAL elsewhere, different remedy text.
- Mismatch hint (warning, when mismatches>0): `Mismatches usually indicate
  a missing opening lot prior to your earliest uploaded statement, or an
  unrecorded stock split/bonus. Click Inspect / fix → on any mismatched
  row to review its lots and transactions.`
  Homefolio: per-row reason slots from logic (`The ledger holds more units
  than the statement. A sale or transfer out may be missing, or the same
  shares may be counted in two accounts.` / `The statement holds more
  units than the ledger. A purchase, bonus or transfer in may be missing.`
  / exact-ratio corporate-action hints `The statement quantity is exactly a
  1:1 bonus away from the ledger. Check for an unrecorded corporate
  action.` etc.); no page-level mismatch callout. Verdict: PARTIAL.

### 3.3 Table and cards

Desktop table (`aria-label="Reconcile statement balances"`, focusable,
9 cols): `Status` (badge `Mismatch` warning / `Can't compare` neutral /
`Matches` gain, icons), `Instrument` (name, ISIN or source-kind label,
row hints), `Account` (label + `<details>Details` with breakdown/note),
`As of` (raw date), `Statement units`, `Computed units`, `Difference`
(`▲ +{diff}`/`▼ −{diff}` 4dp, `0.0000` match, `—` can't-compare),
`Statement value` (Money, privacy), `Action` (`Inspect / fix →` link,
mismatch only → `onFixOpeningLot`). Mismatch row highlighted.
Row hints (both layouts): badge `Transcribed by an agent`;
`corporate_action_hint` note box; `outside_broker_hint` note box.
Breakdown text: `{account} ({as_of}): {reported} statement, {computed}
ledger · …`. Table-empty (unreachable when rows empty, kept): `No
statements checked yet. Import a CAMS/KFintech/MFCentral mutual fund
statement or a CDSL depository statement in Inbox.`
Mobile cards (`reconcile-cards`): `<details>` summary = instrument,
right figure (diff `▲/▼`, `Can't compare`, or reported units), account ·
date, status icon (`Matches`/`Mismatch` sr-only), `Statement {x} ·
Computed {y}` when not matching; expanded: match units line,
`Statement value {Money}`, ISIN/source, breakdown, note; hints below;
`Inspect / fix →` button (mismatch).

Homefolio ReconcileRowCard: expandable card, status `Match`/`Mismatch`/
can't-compare, diff `+{diff}`/`−{diff}` (no ▲▼), `as of {date}`,
`quantities hidden` masking, a11y `statement … units, ledger … units,
difference …`, `Show/Hide details`, detail grid `Statement units` /
`Computed units` / `Difference` (`Ledger minus statement`) /
`Statement value` with can't-compare explanations (`Not all from the same
date — not added up; see the per-account breakdown below`, `Cannot be
worked out across accounts or dates`, `Not totalled across accounts or
dates`, `Not entered for every account — unknown, never ₹0`, `As entered
from the statement`), `Breakdown by account` (`{account}: ledger … vs
statement …`, `quantities hidden`), provenance `Provenance: balance
entered by you on this screen; ledger quantity computed from entries on or
before the statement date.`, actions `Inspect / fix →` and HF-only
`Remove this date's check`.
Verdict: PARTIAL — no 9-col table (cards only, fine for phone), no
transcribed/agent or hint slots, no source-kind/ISIN column, can't-compare
reason is only the multi-date one (Chavanni's is server-defined), statement
value only if manually entered.

### 3.4 HF-only manual-entry flow (the big divergence)

`Add a statement balance`: search `Search holdings` /
`Search holding, account, person or ISIN…`, `No holdings match this
search.`, `Showing {shown} of {matching} — refine the search. Sold-out
holdings are …` (sold-out included, labelled `sold out / closed`),
`Holding` picker, `Statement closing quantity`, `Statement date`
(`Format yyyy-MM-dd`, validation as §2.8), `Statement value (optional)`
(`As printed on the statement; left blank it stays unknown, never ₹0`),
button `Check against ledger`, confirmations `Added {name} as of {date}.
Add another balance — another date is its own check — or read the result
below.` / `Replaced the earlier {name} balance as of {date} for this
account. Other dates stay as their own checks.`, empty-picker `Add or
import a holding first — there is nothing in this scope and bucket to
reconcile against, including sold-out holdings.`
Chavanni has no entry form: balances arrive from CAMS/KFintech/MFCentral/
CDSL imports and persist. Verdict: MISSING persisted import snapshots;
HF-ONLY manual substitute, explicitly labelled as per-visit.

---

## 4. Settings (`SettingsPage` + `components/settings/*`)

Chavanni shell: H1 `Settings`, sub `Manage appearance, family PANs,
automated sync schedules, passkeys, encrypted CAS passwords, and AI MCP
access.` Tabs (`Settings sections`): `General`, `Family & PANs`,
`Sync & Backups`, `Extensions`, `Security & Secrets`,
`Connected apps & AI` (icons Sliders/Users/Database/Puzzle/Lock/Network;
deep-linkable `initialSubTab`, plus `initialAccountId` focus,
`initialFxDate`, `initialInstrumentId` folio focus from Quality links).
Sample callout: `You are viewing sample data settings. Family members,
preferences, secrets and backups on this page belong only to the disposable
sample database. Sign-in, passkeys, sessions, recovery keys and MCP always
use your real installation and are unchanged. Theme is saved in this
browser and applies to both.` Status/error `ResultMessage` (dismissible;
error clears success; tab switch clears messages/confirms/copied state;
summary loss clears pref/cron drafts). Shared state lives in the page:
token label/expiry/PANs, recovery keys, confirm ids (revoke/passkey/
secret/sign-out-others), PAN form + account-PAN drafts, passkey label
(default `Workstation Passkey`), secret name (default
`cas_password_primary`)/value, pref/cron drafts, busy flags, clipboard
helper (`Copied` 1.5s / copy-failed hint).
Homefolio shell: same six tab labels (`SettingsTab`), sub `Manage
appearance, family PANs, backups, app lock, saved CAS passwords and
connected apps — on this phone only.`, sample note `Sample data is on this
phone. People, accounts and backups here belong to the sample ledger until
it is replaced; display choices apply either way.`, a11y `Settings tab:
{label}`. No deep-link focus params, no shared status/error banner system
(per-section messages/dialogs instead). Verdict: PARTIAL shell.

### 4.1 General (`SettingsGeneralTab` + `SettingsThemeCard`)

Chavanni: Theme card `Theme` / `Changes how the app looks on this device
only. Your data and layout stay the same.` + ThemePicker (multiple web
themes). Margin notes card `Margin notes` / `Notes you dismissed or
snoozed on Summary stay hidden until you restore them.`; count slot or
`No dismissed or snoozed notes.`; button `Restore notes` (disabled when
none) → `Dismissed/snoozed margin notes restored.` / `Failed to restore
notes`.
Homefolio General: `Display` — `Hide amounts on open` (`Start with amounts
masked every time the app opens`), `Hide amounts now` (`Mask amounts
across Summary, Holdings, Detail, Tax, Quality, Look-through and
Reconcile`), theme row `Theme: Passbook — System (follows this phone) /
Light / Dark`, `System / Light / Dark. The other web themes (Graphite,
Quartz, Glaze, Lime, Sodium, High contrast) are not ported yet.`,
`Change System / Light / Dark from the theme button in the top bar.`
`Notes and alerts` — `No dismissed alerts. Alerts you dismiss in Quality
can be restored from here.` / `{n} dismissed alert(s) … hidden in
Quality.`, `Restore notes` → `Dismissed alerts restored.` (alerts, not
margin notes; snooze is Quality-side). `Check your data` nav rows
`Quality`/`Look-through`/`Reconcile` with subtitles. `About` —
`Homefolio — a private family portfolio ledger`, `Offline-first: no
account, no server, no analytics. Your ledger lives on this phone; the
encrypted backup in Sync & Backups is the copy that survives losing it.
Keep your original statements too.`, `Version {name} ({code})`,
`Licences and attribution` (`Fonts and open-source libraries used by
Homefolio` → LicencesScreen: Source Serif 4/Inter/IBM Plex Mono,
PdfBox-Android, SQLCipher, AndroidX…, Kotlin, OFL/Apache/BSD texts note),
`Tax estimates` / `Tax rules checked on …` slot.
Verdict: PARTIAL — theme set reduced (stated), margin-notes→alerts,
HF-only display/about/licences.

### 4.2 Family & PANs (`SettingsFamilyTab`)

Chavanni card 1 `Add or rename family PAN`: fields `PAN (10 chars)`
placeholder `ABCDE1234F`, `Member label` placeholder `e.g. Aarav
(Primary)`, `Primary` checkbox, submit `Save PAN` → `Family PAN saved.` /
`Failed to save PAN`. Empty: `No family members yet. Import a statement or
add a PAN above; each person will be listed here with their PAN and label.`
Table `PAN` (masked in privacy, PanText) / `Label` / `Role`
(`Primary`/`Member` badge + note slot).
Card 2 `Accounts & Folios: who owns what`: note `Reassigning an NPS
account moves all active accounts of that PRAN together (Tier I and Tier
II).` Empty: `No accounts or folios yet. Import a statement or add a
holding to create one; you can change which person owns each account here.`
Table `Kind` / `Institution` / `Account / Folio` / `Owner PAN` /
`Settles into` / `Reassign`. Per account: owner select (`Select PAN…`,
`Unassigned`) + `Apply` → `Updated PAN for {institution} · {id}.` (+ NPS
together variant) / `Failed to reassign PAN`. Settles-into (demat link):
choices incl. `A demat that isn't in Chavanni` (outside), source captions
`your choice`/`from your files`/`only demat`, states `Settles into: not
known`, `Not linked`, contradiction warning `the records contradict this
choice.`, messages `Cleared/Set the demat choice…`, `Failed to save the
link`; fund-folio rows per instrument with `These are separate units`
(`__separate__`) option and messages `Marked the fund units … as
separate.` / `Cleared/Set the fund folio…`. Focus scroll/highlight from
Quality (`data-account-id`, `data-folio-instrument-id`).
Homefolio Family: `People` (`No people yet` / `Add the first family
member. PAN is optional and stored masked only.`, rows `PAN {masked}` /
`PAN not added`, `Add person`, Edit/Archive with dialogs `Archive {name}?`,
refusal `{name} has accounts in the ledger, so they cannot be archived…`,
`{name} archived.…`), `Accounts & folios` (`No accounts yet` / `Add a
demat, MF folio, EPF, PPF, NPS or bank account. Only masked identifiers are
stored.`, `Owner: {name}`, `Add account`, Edit/Archive likewise), note
`Reassign an account's owner with Edit. Linking a folio to the demat it
settles into is not modelled on this phone yet; accounts stay separate
units, and Quality flags owner mismatches.`
Verdict: PARTIAL — people/accounts CRUD+archive present (HF-only archive),
**full PAN entry/rename/primary role, settles-into demat linking,
fund-folio linking, NPS-PRAN-together reassignment, Quality focus
deep-links MISSING**; PAN stored masked-only by design.

### 4.3 Sync & Backups (`SettingsSystemTab` composition)

Chavanni order: Scheduled jobs card → (ExchangeRatesCard,
BrokerRecipesCard, SavedColumnMappingsCard, DatabaseBackupCard,
SecondBackupCard+Encryption, FullBackupCard, StatementFilesCard,
DiagnosticsCard — exact interleave in SystemTab) with sample-mode notes.
Homefolio order: `Price feeds` (→Privacy) → `Freshness thresholds`
(read-only) → BackupSection → ScheduledBackupSection → Saved column
mappings → `Exchange rates (USD → INR)` (absent note) → DiagnosticsSection.
No recipes, no statement-files card, no DB-tier/second/full trio.

#### 4.3.1 Scheduled Sync & Backup Jobs (IST)
Chavanni table `Job`/`Enabled`/`Schedule (IST cron)`/`Next run (IST)`/
`Last run`/`Action`; sample note `Feeds and scheduled jobs do not run with
sample data; only the backup job is available.` Per job (server list):
label+description, toggle `On`/`Paused` (`Toggle {label}`) →
`{label} enabled/paused.` / `Failed to update schedule`; preset select
(`Preset schedule for {label}`, `Custom cron`) + cron text input
(`Cron expression for {label}`) + `Save` → `Saved schedule for {label}.` /
`Invalid cron expression`; next-run IST, last-run status
(ok/failed/neutral, `Never`, fund-costs `Downloaded`/`Data as of` detail,
truncated error), `Run now`/`Working…` (disabled while any job busy or
sample non-backup; title `Not available with sample data`) →
`Completed {label}.` / `{label} failed`.
Corporate-action block: `Corporate-action data (NSE & BSE)` text
(`…is enabled by default so splits, bonuses, and ISIN changes are detected
automatically. It downloads daily NSE PR archives; BSE bhavcopy is fetched
only when you hold a BSE-only share. You can pause or turn it off above at
any time.`), backfill `Backfill from`/`Backfill to` date inputs +
`Backfill history`/`Backfilling…` (disabled sample/CA-off/busy/no dates)
→ `Backfilled corporate-action history ({days} trading days fetched,
{rows} rows stored).` / partial-read warning / `Corporate-action backfill
failed`.
Per-holding lookups card: `Per-holding price lookups` toggle `On`/`Off`
with mfapi.in/Yahoo explanation → `Per-holding lookups turned on.` /
`Per-holding lookups turned off. No request will name a holding.` /
`Failed to save setting`.
Homefolio: `There are no scheduled sync jobs on this phone: prices refresh
when you ask, and the daily encrypted backup below is the only scheduled
job.`; feed consent/per-source/per-holding switches live in Privacy centre
(`Allow price feeds`, `AMFI mutual fund NAV`, `NSE equity prices`, `BSE
equity prices (only when NSE has no price)`, `NPS scheme NAV (Protean
CRA)` off-by-default note, `Nifty 50 benchmark history`, `Per-holding
lookups (mfapi.in, Yahoo Finance)` + `Off keeps requests generic…`,
`Refresh prices now`, auto-refresh ~twice/day note, `Revoke feed consent`).
Verdict: NA-SERVER cron/jobs/backfill MISSING; PARTIAL feed toggles
(relocated, consent-gated, HF-only request log).

#### 4.3.2 Freshness & Staleness Thresholds (Days)
Chavanni: 7 numeric fields — `CAS statements (CAMS, KFintech &
MFCentral, days)`, `Broker & depository statements (Zerodha & CDSL,
days)`, `AMFI NAV feed (days)`, `NSE Bhavcopy (days)`, `Corporate action
announcements (days)`, `Chavanni CSV (days)`, `MF portfolio disclosures
(days)` — `Save thresholds` → `No threshold changes to save.` /
`Staleness thresholds updated.` / `Failed to save thresholds`.
Homefolio: 4 read-only rows (cas_cams/cas_cdsl/zerodha_tradebook/
chavanni_csv) `{label}: due after {n} days|no renewal limit`, note `These
limits drive Quality's statement sources. Editing them is not supported on
this phone yet.` Verdict: PARTIAL — editing + NAV/bhavcopy/CA/MF-disclosure
thresholds MISSING.

#### 4.3.3 ExchangeRatesCard
`Exchange Rates (USD → INR)`; source text (SBI TT via `sbi-fx-ratekeeper`,
`Missing days use the last published rate up to 7 days back; typed rates
override the archive until removed.`); status lines `Synced SBI archive:
{n} days (latest {date})` / `Using bundled copy until next SBI sync` /
`No foreign-currency trades; automatic download stays idle`, bundled range.
`Check rate for a date` (date input, `Checking rate…`, result rate +
`Rate date used:` + `(exact date)`/`(carried back {n} day(s))`, source
badge manual/SBI sheet + link, not-found state). `Enter a rate by hand`
(`Wins over the SBI archive for that date until removed. Future dates are
not allowed.`, date + `USD → INR (₹)` placeholder `e.g. 84.25`, `Save
rate`/`Saving…` disabled empty → `Saved manual USD → INR rate for {date}.`
/ `Could not save exchange rate.`). `Manual rate overrides` table
`Date`/`Pair`/`Rate (₹)`/`Source`/`Action`, `Remove`/`Removing…` →
`Removed manual {base} → INR rate for {date}.` Load error `Could not load
exchange rates.` Deep-link `initialFxDate` pre-fills lookup.
Homefolio: absent note only (`Foreign assets, FX rates and Schedule FA are
not in Homefolio yet…`). Verdict: MISSING (foreign vertical).

#### 4.3.4 BrokerRecipesCard
`Broker Recipes`; explainer (`.toml` recipe files, `Unverified` marking),
link `How to build a recipe` → GitHub `docs/extending/recipes.md`;
`Load .toml recipe`/`Loading…` upload → `Loaded recipe {name} (marked
Unverified).` / `Could not load .toml recipe`. Table `Recipe` (name,
description, id) / `Status` (`Bundled`/`User-loaded`) / `Format`
(`Mutual funds`/`Shares / ETFs`) / `Enabled` (toggle `Enable {name}` →
`{name} enabled/disabled.` / `Could not update broker recipe`) / `Action`
(`Remove` user recipes only). States `Loading broker recipes…`, `No broker
recipes available.`, error `Could not load broker recipes`. Remove dialog
`Remove {name}?` / `Chavanni no longer reads this broker's files by itself.
What you imported stays. To use the recipe again, load its file.` →
`Removed recipe {name}.` / `Could not remove broker recipe`.
Homefolio: no recipes UI (parsers built-in). Verdict: MISSING/NA.

#### 4.3.5 SavedColumnMappingsCard
`Saved Column Mappings`; `Mappings saved when a CSV or Excel file is
imported with “Match the columns yourself”. A later file with the same
columns in the same order offers the saved mapping. Delete one to ask for
its columns and answers again.` Table `Columns`/`File` (`Excel`/`CSV`)/
`Holdings` (`Mutual funds`/`Shares or ETFs`)/`Saved`/`Action` (`Delete`/
`Deleting…`, aria `Delete saved mapping for {columns}` → `Saved column
mapping deleted.` / `Could not delete the saved mapping`). States
`Loading saved mappings…`, `No saved column mappings yet.`, `Could not
load saved mappings`.
Homefolio: `Saved column mappings`, `Remembered headings only — no
balances. Quarantined mappings are never applied.`, rows with Edit
(`Edit saved mapping`, `Save label`, `Account label for this format.
Column answers are edited from the import preview banner.`, placeholder
`e.g. Zerodha demat`) + forget/delete; import-side texts (`Used your saved
column mapping for this format.`, quarantine warning, `Column mapping
remembered for this format. Forget it any time in Settings.`).
Verdict: PARTIAL/MATCH intent — HF adds label-edit/quarantine, no
columns/file/holdings/saved-date table.

#### 4.3.6 DatabaseBackupCard
`Database & Backups`; DB path + size (`{n} KB`) slots; `Run backup now`
(spinner) → `Backup completed and passed its consistency check.` /
`Backup failed`. Table `Backup file` (name, `unverified` flag, kind/date
caption) / `Tier` (`Daily`/`Monthly`/`Before migration`/`Before upgrade`/
`Before restore` + explanations `Automatic backup written before upgrading
the database schema. Click Restore on the entry above to roll back to
it.` etc.) / `Size` / `Action` (`Restore`, `Copy path`, `Copy restore
command`/`Copied`, copy-failure `Could not copy to clipboard. Copy
manually: {value}`). Empty `No backups created yet. Click “Run backup now”
above.` Sample: `In-app restore is disabled in sample mode. Leave sample
mode to restore a real backup.` + CLI guidance (`uv run chavanni restore
<file>` / `docker compose run --rm web chavanni restore <file>`,
`backups/pre-restore/` safety, refuses while process/job running) vs
in-app restore text (`…so you can undo the restore if needed.`).
`What each copy leaves out:` (master key/`config.toml`/`imports/` raw
statements; encrypted copies include them), retention `Local backups keep
14 daily and 12 monthly copies. Pre-migration and pre-restore copies are
never pruned automatically, and pre-restore folders are listed as one
entry that restores the database, master key, config and statements
together.`, `An import made from a ledger export does not need its
original statement file; undo history is kept inside the export archive.`
Restore → RestoreConfirmDialog (`Restore database backup?` /
`Restore pre-restore bundle?`).
Homefolio: BackupSection (below) + ScheduledBackupSection (daily/monthly
keep counts in text, folder picker). No DB path/size, tier list, copy
path/command, pre-migration entries. Verdict: PARTIAL/NA-SERVER.

#### 4.3.7 SecondBackupCard + SecondBackupEncryption
`Second backup folder`; explainer; path input placeholder
`/media/you/backup-drive/chavanni` (aria `Second backup folder path`),
`Save folder` (disabled unchanged/busy), confirm variant `Use this folder
for this installation`, `Clear` → `Second backup folder saved/cleared.` /
`Failed to save the second backup folder` + warning slot. Health box:
`Healthy`/`Unavailable`/`Backup failed`/`Last copy is old`/`No copy yet`,
`{path} · {kind} · {file} · encrypted, {n} MB · {age} day(s) old`,
last-attempt status, `No good copy in the second folder yet.`,
`Same disk as the data folder. One disk failure loses both copies. A
separate mounted drive is safer.` Sample: `A second backup folder is not
available with sample data.` (SystemTab).
Encryption sub-card (`Encryption for the second backup folder`):
`Encrypt copies here`, states `Encryption is on` / `Encryption is on for
the next folder you choose`, `Each copy is a complete backup, including
saved statements. To restore one on any computer, use the restore form
below with its passphrase.`, `Folder passphrase` + `Folder passphrase
again`, `Save this passphrase somewhere other than this computer.`,
`Copies already in the folder keep the passphrase they were made with.`,
buttons `Turn on encryption`/`Save passphrase`/`Change passphrase`/`Set a
passphrase`/`Cancel`, validation `The passphrase must be at least {MIN}
characters long.` / `The passphrases did not match.`, success `Passphrase
saved. New copies will be encrypted with it.` + `The next backup makes an
encrypted copy, or use Run backup now above.` Turn-off dialog `Turn off
encryption?` (`Anyone who can open this folder will be able to read new
copies, including PANs and holdings. Encrypted copies already there stay,
and you still need their passphrase to open them.`, `Turn off`/`Cancel`)
→ `Encryption is off. New copies in this folder will not be encrypted.` +
`You can delete them after the next backup.` Delete-plain dialog `Delete
unencrypted copies?` (`This deletes the unencrypted copies Chavanni made
in this folder, including older months that have no encrypted copy. It
can't be undone. Encrypted copies and backups on this computer stay. A
cloud drive may keep deleted files in its own trash or history.`,
`Delete copies`) → `Deleted {n} unencrypted copy/copies.` + kept-files
warning. Generic error `Something went wrong. Nothing was changed.`
Homefolio ScheduledBackupSection: `Scheduled backups`, `Write an encrypted
backup to a folder you pick — a cloud drive or USB folder — once a day,
keeping the newest {DAILY_KEEP} daily and {MONTHLY_KEEP} monthly copies.
Nothing is uploaded by Homefolio; the folder's own app does any syncing.`,
`The backup password is saved encrypted on this phone so backups can run
while it is locked.…`, toggle `Daily encrypted backup` (`On. Copies go to
the folder you picked.` / `Off. Pick a folder and set a password to turn
it on.`), `No folder picked. Scheduled backups stay off.`, password dialog
`Scheduled backup password`/`Turn on scheduled backups` (≥8 chars,
match check), off message `Scheduled backups are off. Copies already in
the folder were left as they are.`, folder error, HF-only `Undo last
restore` block. Always-encrypted, SAF folder, no path typing, no
same-disk/health box, no turn-off-encryption/delete-plain flows.
Verdict: PARTIAL — scheduled encrypted folder ≈ second folder, minus
health/encryption-choice/plain-copy management.

#### 4.3.8 FullBackupCard + RestoreConfirmDialog
`Complete encrypted backup`; `One passphrase-protected file with a
consistent copy of the database made while the app keeps running, the
master key, config.toml … imports/ …` (+ CLI `uv run chavanni
backup-encrypted <file>`); `Passphrase`/`Confirm passphrase` (new-password),
submit `Download encrypted full backup`/`Encrypting…`, validation as above,
success `Encrypted full backup downloaded. Keep its passphrase somewhere
safe.`, failure `Backup failed ({status})`/`Backup failed`, default file
`chavanni-full.chavanni-backup`.
`Restore from encrypted full backup`: `Upload a .chavanni-backup file and
enter its passphrase to restore the database, master key, configuration,
and raw statements in one step.`, `Encrypted backup file` picker,
`Backup passphrase` (current-password), button `Restore from encrypted
backup`; errors `Leave sample mode before restoring an encrypted full
backup.` / `Choose an encrypted .chavanni-backup file first.` / `Enter the
passphrase for this encrypted backup.` / `Restore failed…`; sample note
`Not available in sample mode. Leave sample mode to restore real data.`
`Restoring on a new machine` guidance: CLI restore commands (`uv run
chavanni restore <file>`, `docker compose run --rm -it web chavanni
restore /data/<file>`, `--yes`, pre-restore entry), then `uv run chavanni
auth create-session` / docker variant, `open the link it prints and
register a new passkey; old passkeys for the old address stay unusable.`
RestoreConfirmDialog (shared, kinds db-only/bundle/encrypted-full):
title slot, file name, body variants `This will replace your current
database, master key, configuration, and raw statement files…` vs
`…database … config.toml, and raw statement files will remain unchanged.`,
`Safety net: … backups/pre-restore/ … so you can undo this restore later.
Other active sessions will be signed out.`, scheduler-stop commands
(`docker compose stop scheduler`, `systemctl --user stop
chavanni-scheduler`) where relevant, confirm checkbox gate
(`disabled={!confirmed}`), `Restore backup`/`Restoring…`, `Cancel`, error
slot.
Homefolio BackupSection: `Encrypted backup`, `Save your whole ledger —
people, accounts, holdings, entries and prices — as one password-encrypted
file you keep wherever you like. Homefolio has no server, so this file is
the only copy that survives losing this phone.`, `Saved statement
passwords and price-feed consent are never in the backup. A restored phone
asks for both again. PANs stay masked, as everywhere in Homefolio.`,
sample-export-off text, buttons `Save encrypted backup` / `Restore from
backup` (+ share flow `Share backup`, `Backup ready to share. Anyone with
the file and its password can read your ledger, so send the password
separately.`), export dialog (`Backup password`, ≥8 chars `Use at least 8
characters. A short phrase you will remember beats a clever password you
will not.`, `Same password again`, `Save backup`/`Saving backup`,
unrecoverable-password warning), restore password dialog (`Open backup`,
`Enter the password this backup was saved with. It is used on this phone
only.`, wrong-password/not-a-backup errors, `.hfbackup`), preview dialog
`Restore this backup` (`Saved on {date}. It holds {counts}. This phone
now holds …`, modes `Merge into this phone` vs `Replace everything` with
full consequence texts, import-conflict warning, `Replace with backup` /
`Merge backup` / `Restoring backup`), results (`Backup restored… Price
feeds are off until you allow them again in Privacy.`, `Backup merged: {n}
new ledger entries added, {d} already here and skipped. Your settings were
kept.`, undo-snapshot note, `Restore failed, so nothing was changed…`).
Formats incompatible (`.hfbackup` ≠ `.chavanni-backup`). Verdict: PARTIAL
— merge mode + share + preview are HF-only strengths; no config/master-key/
raw-statement bundle semantics, no CLI/new-machine/passkey guidance.

#### 4.3.9 StatementFilesCard
`Original statements`; path/count slots (`imports/`, `{n} file(s)`);
toggle `Keep original statement files after import` → `Files you import
from now on will be kept.` / `Files you import from now on will not be
kept. Files saved earlier are still here.`; `Delete saved statements`
(danger, disabled busy/no summary) → dialog `Delete all saved statements?`
bullets: `This can't be undone.`, `If you may need these files, check that
you have your own copies first.`, `Your holdings, transactions and the
option to undo an import stay as they are.`, `To re-read one of these
imports later, you will have to upload its file again.`, `Rejected or
undone Inbox items can't be reopened. Items still waiting are not
affected.`, `Backups you already made may still contain these files.`;
confirm `Delete statements` → `Saved statement(s) deleted.` / generic
error.
Homefolio Privacy: `Statement files` / `Homefolio keeps no statement
files. Imports read the file you pick and store only the ledger rows, so
there is nothing here to delete.` Verdict: NA/by-design absent retention;
delete flow MISSING because nothing retained.

#### 4.3.10 DiagnosticsCard
`Diagnostics & Logs`; `Inspect recent server and scheduler logs or
download a plain-text diagnostics report for troubleshooting. PANs, PRANs,
tokens, cookies, passphrases, recovery keys, and home directory paths are
automatically redacted.` Buttons `View recent logs`/`Hide recent logs`,
`Download diagnostics (.txt)`/`Preparing…` (file
`chavanni-diagnostics.txt`), errors `Could not load diagnostics` /
`Download failed ({status})` / `Could not download diagnostics`. Expanded:
env line `Chavanni {version} (DB v{schema}) …` / `Loading environment
details…` / `Logs not loaded.`, `Refresh`/`Retry`, `Recent diagnostic
logs` pane (`Loading recent logs…`, `No recent log lines captured yet.`,
`{n} lines (download diagnostics for up to 1,000 lines)`), `Recent
scheduler logs` pane likewise.
Homefolio DiagnosticsSection: `Diagnostics` / `Diagnostics report`,
`Counts and states only, for a bug report. No names, PANs, holdings or
amounts; you preview the exact text before sharing.`, share sheet
`Share diagnostics report`, preview dialog `This is the exact text that
will be shared.` + `Close`; content = version/Android/device, feed outcome
counts, scheduled-backup state. No log panes, no download file, no
scheduler. Verdict: PARTIAL.

#### 4.3.11 Ignored Instruments (SystemTab)
`Ignored Instruments (Skipped on Future Imports)`; `Holdings removed with
“Ignore in future CAS / broker imports” are automatically skipped when
uploading new statements. Restore one here to import it again.` Table
`Instrument`/`ISIN / Ticker`/`Kind`/`Ignored at`/action `Restore` →
`Restored '{name}' — future statements will import it again.` / `Failed to
restore instrument`. Empty `No ignored instruments. Removing a holding
from Holdings lets you ignore it on future imports.`
Homefolio: no ignored-instruments section found in Settings. Verdict:
MISSING.

### 4.4 Extensions (`SettingsExtensionsTab`)

Chavanni: `Sandboxed WASM plugins` card — explainer + `How to build a
plugin` → GitHub `docs/extending/wasm-plugins.md`; global toggle
`Plugins on`/`All plugins off` (aria `Enable sandboxed WASM plugins`) →
`Sandboxed WASM plugins turned on.` / `All WASM plugins turned off.
Overview plugin cards are hidden and scheduled runs are paused.` /
`Failed to update plugin switch`; off banner `All plugins are turned off.
Plugin cards are hidden from Overview and scheduled runs are paused
without erasing your plugin settings.`
`Available plugins` / `Installed WASM plugins` (aria), `Install local
plugin (.zip)`/`Installing…` upload → `Installed "{name}" (Unverified).
Preview it on sample data before turning it on.` / replace flow dialog
`Replace this plugin?` (`Replace`) → `Replaced with {name} {version}. Turn
it on when you're ready.` / `Failed to install plugin ZIP`. Loading
`Loading plugins…`, error `Failed to load plugins`.
Per plugin row: name, version, badges `Bundled`/`Unverified`, status
`Active`/`Paused`/`Off`, description/permissions list, toggle `On`
(`Toggle {name} plugin`) with enable-consent modal (below), unverified
warning, restored-from-backup pause warning `Paused automatically after a
backup restore. Review and click Resume & run to re-enable.`, buttons
`Preview on sample data`, `Run now`/`Resume & run`/`Running…`, `Settings`,
`Last run & logs`, `Remove` (unverified/user only). Messages:
`{name} enabled.` / `turned off and its cards removed.` / `enabled
(paused while global plugins switch is off).` / `enabled, but the initial
run failed: {err}` / `enabled and ran successfully.` / `run failed:
{err}` / `returned {cards/alerts/proposals counts}.` / failures.
Settings form per plugin (schema-driven boolean/select/text/number
fields, `Save settings`/`Saving…` → saved/refresh variants). Logs pane:
last run, error, log text or `No logs recorded yet.`, `Hidden in privacy
mode.`
Remove dialog `Remove {name}?` / `Its settings and cards are deleted, and
its alerts are closed. To update a plugin, install the new .zip instead.`
→ `Removed "{name}".` / `Failed to remove {name}`.
Preview/enable modal: titles `Sample preview · {name}` / `Enable {name}?`,
body `Runs on sample data. Your real portfolio is not read.` / `Once
enabled, it runs on your real holdings, now and every day. The preview
here uses sample data.`, `Unverified: Chavanni has not checked this
plugin. Enable it only if you trust who made it.`, `Permissions` list,
`Running plugin in isolated sandbox…`, output counts (`1 card, 2 alerts
and 1 proposal` grammar, `nothing to show`), `It returned no card, alert
or proposal for the sample data.`, sections `Sample alerts` / `Sample
proposals` / `Logs`, OverviewPluginCards preview, buttons `Preview on
sample data`/`Re-run sample preview`, `Enable & run now`/`Enabling…`,
`Close`, error `Preview failed`.
Built-in proposer card: `Corporate-action proposer` / `Built-in` badge,
text (proposals to `Inbox → To review`, `Every proposal waits for your
approval and never edits your ledger on its own.`, sync dependency
`Settings → Sync & Backups`, `Replace with an AI agent in Connected apps &
AI →`), toggle → turned on/off messages (`Waiting items, applied actions,
and core exchange data sync are unaffected.`), coverage summary slot,
`Run proposer now` (disabled sample/off; titles `Not available with sample
data`/`Turn the built-in proposer on first`) → scanned/proposals/notices/
already-in-Inbox result grammar, sync-off/error variants, `Proposer run
failed`. Also `BrokerRecipesCard` is rendered in this tab too.
Homefolio Extensions tab: absent note + `Open Quality` (paste-announcement
proposer in Quality, §2.8). No WASM runtime, install, preview, permissions,
logs, scheduled runs, Overview cards. Verdict: MISSING/NA-SERVER except
manual CA proposer PARTIAL.

### 4.5 Security & Secrets (`SettingsSecurityTab` + 4 cards)

Composition: issued-recovery-key notice (`Passkey registered. Save your
recovery key.` + RecoveryKeyNotice) when present; grid: Passkeys,
Secrets, Sessions (wide), Recovery key (wide).
Homefolio Security tab: `App lock` status + NA note + Privacy nav +
`Encrypted secrets & CAS passwords` single-password card (below). No
passkeys/sessions/recovery cards.

#### 4.5.1 SettingsPasskeysCard
`Registered Passkeys`; launch-mode text: start — `Passkeys are optional
here, as Chavanni runs only on this computer. Your computer's account
login and disk encryption are the local security boundary. Adding a
passkey also creates a recovery key.`; web — register-to-sign-in variant.
Label input (placeholder `Passkey label`, default `Workstation Passkey`)
+ `Register new passkey` (page handler: `/api/auth/register/options` →
WebAuthn create → `/api/auth/register/verify`; errors `Failed to start
passkey registration`, `Passkey creation cancelled.`, `Passkey
registration failed`, `Passkey error`; success `New passkey registered.`
or issued recovery key notice). Table `Label`/`Created`/`Last used`/
`Action`; empty `No passkeys registered for this address. Passkeys are
optional and can be added above.` / `No passkeys registered yet. Register
one above to sign in on this device.` Remove: inline confirm
(`Remove passkey {label}, created {time}` aria, `Confirming…`, `Remove`,
`Cancel`) → `Passkey removed.` (+ `{n} other session(s) was/were signed
out.`) / `Failed to remove passkey`. Other-address section
`Passkeys for other addresses` (rpId/host, `legacy (chavanni web)`,
`localhost`/`chavanni web` guidance, `this address`).
Homefolio: none; app lock instead. Verdict: NA-SERVER/MISSING.

#### 4.5.2 SettingsSecretsCard
`Encrypted Secrets & CAS PDF Passwords`; `Secrets prefixed with
cas_password are tried automatically when uploading password-protected
CAMS/KFintech/MFCentral/NSDL/CDSL CAS PDFs.` Form: name placeholder
`cas_password_aarav` (default `cas_password_primary`), value placeholder
`Secret / CAS password` (password), submit `Save encrypted secret` →
`Encrypted secret '{name}' saved.` / `Failed to save secret`. Table
`Secret name`/`Action`; empty `No encrypted secrets stored.` Delete
inline confirm `Delete`/`Cancel` → `Deleted secret '{name}'.` / `Failed
to delete secret`. Values never shown.
Homefolio: one saved CAS password only — status text (§4.5), `Delete saved
CAS password` → dialog `Delete saved CAS password?` / `Delete password` /
`The encrypted password saved on this phone will be removed. You will need
to type it again the next time you import a CAS statement.` → `Saved CAS
password deleted.`; save happens during CAS import, not in Settings;
Privacy duplicate `Delete remembered statement password`. No named/
multiple secrets, no save form. Verdict: PARTIAL.

#### 4.5.3 SettingsSessionsCard
`Signed-in sessions`; `Every browser that is signed in to this workbench.
Sessions last 7 days. If you do not recognise one, sign it out, then create
a new recovery key below.` Header action `Sign out all other sessions`
(disabled none) → inline confirm `Sign out every other device?` /
`Sign out others` / `Cancel` → `Signed out {n} other session(s).` /
`There were no other sessions.` / `Failed to sign out`. Table
`Device` (UA, `This device` badge, `recovery sign-in`/`full` caption) /
`Signed in` / `Last seen` / `Expires` / `Action` (`Sign out`, aria
`Sign out session: {ua}, signed in {time}` → `Signed out {ua}.`). Empty
`No active sessions.`
Homefolio: no sessions. Verdict: NA-SERVER/MISSING.

#### 4.5.4 SettingsRecoveryKeyCard
`Recovery key`; status text variants (created/used dates; start-mode
`A recovery key is created automatically if you add a passkey, and you can
always sign in on this computer by opening Chavanni again.`; none: `You
have no recovery key. Create one so you are not locked out if you lose
your passkeys.`). Button `Create a recovery key` / `Create a new recovery
key` → inline confirm `Create a recovery key?` / `Replace the current
recovery key?` with `Create key`/`Replace key` + `Cancel` → issued-key
notice `Save this recovery key now (shown once). The old key no longer
works.` (RecoveryKeyNotice: copy + confirm-save), error `Failed to create
recovery key`.
Homefolio: none (backup password is the recovery secret, never issued/
shown). Verdict: NA-SERVER/MISSING.

### 4.6 Connected apps & AI (`SettingsMcpTab` + `SettingsMcpConfig`)

Chavanni header card: `Connected apps & AI`, badge `Inbox approval
required for changes`, text (REST `/api/ext/*` + remote MCP `/mcp`,
`chavanni mcp --http --port 8766`, `which listens on this machine only and
serves plain HTTP; put a TLS proxy in front before using it from another
machine.`), links `Connected apps & API docs` / `CLI & MCP docs` (GitHub),
network toggle `Enabled`/`Disabled` (aria `Toggle Network Streamable HTTP
MCP`) → `Connected apps & MCP HTTP access enabled/disabled.` / `Failed to
update preference`. Privacy note: `Privacy note: any app or AI token with
read / submit / propose … Inbox → To review … Auto-apply CAS … for that
token (for email apps, DKIM is verified by the email app while Chavanni
enforces the other 5 checks server-side).`
Issue card `Issue API & MCP token`: `The same Bearer token works for
Connected Apps REST (/api/ext/*) and remote MCP (/mcp). Local stdio MCP
does not need a token.` Sample: `API & MCP tokens belong to your real
installation and cannot be created or changed in Sample Data mode.`
Fields: label placeholder `Client name (e.g. Laptop Claude Code)` (default
`Remote Claude / Cursor`), `Expires` select (`never`/`in 30 days`/`in 90
days`/`in 1 year`, default 365), `Create token` (disabled sample) →
`Failed to create token`. `Permission preset` radio cards: `Read only`
(`read`, `Can answer portfolio questions via read-only tools. Cannot
submit or propose changes.`), `Submit only` (`submit`, `Can send
statements to the Inbox for your approval. Cannot read your portfolio.`),
`AI agent` (`read, submit, propose`, `Can read your portfolio, submit
statements, and propose corporate actions or bulk transaction edits and
deletions. Every write waits in Inbox.`). `Auto-apply verified CAS PDFs
(off by default)` checkbox + explanation. PAN scope: `All PANs` checkboxes
(masked label·PAN), `Leave all unticked to allow every PAN. A limited
token cannot see, or ask for, any other PAN. A statement it sends for
another PAN is marked in the Inbox.`
Created-token box (`Your new token, shown once` aria): `Copy your new API
& MCP Bearer token now (shown once):`, token (select-all), `Copy`/`Copied`,
copy-fail `Couldn't copy automatically — select the token and copy it by
hand.`, `Expires {date}.`/`Never expires.`, `Limited to {labels}.`/`For
all PANs.`
Tokens table `Label`/`Prefix`/`Permissions` (+ auto-apply CAS toggle
`On`/`Off`, aria `Auto-apply CAS for {label}` → `Auto-apply CAS
enabled/disabled for '{label}'.` / failure) / `App activity` (`Last seen
just now|{m}m ago|{h}h ago|{d} day(s) ago`, never) / `PANs` (`All PANs`/
masked list) / `Status` (`Active`/`Paused`/`Expired`/`Revoked`/
`Expiring soon`, `No expiry`) / `Action` (`Pause`/`Resume`/`Revoke` with
inline confirm + `Cancel`; messages `Paused/Resumed/Revoked API & MCP
token '{label}'.` + failures; disabled sample/busy). Empty `No API & MCP
tokens issued yet. Create one above for connected apps or remote MCP
clients.`
Config snippets (`SettingsMcpConfig`): `Remote Client Config (Streamable
HTTP)` JSON (url default `https://chavanni.home.example.com/mcp`, Bearer
created-token or `<PASTE_CHV_TOKEN>`) + `Copy`/`Copied` + copy-fail
`Couldn't copy automatically — select the text and copy it by hand.`;
`Local Client Config (stdio)` (`No token required`, command `uv` + args
slot, `Replace /path/to/chavanni with the folder on your computer that
holds docker-compose.yml.`).
Homefolio Connected tab: absent note only (§0.3). Verdict: NA-SERVER/
MISSING entirely (no listener/tokens/presets/PAN-scoped access/config).

---

## 5. Auth (`AuthScreen`)

Props: `hasPasskeys, hasLegacyPasskeys?, rpId?, launchMode=start|web,
dataMode=real|sample, scope?, webauthnError?, sessionEnded?, signInError?,
isDesktopApp?, onAuthenticated`. State: `mode=passkey|recovery|bootstrap`
(initial bootstrap if recovery-only scope or no passkeys),
`recoveryVerified`, `bootstrapToken`, `cliTab=local|docker`,
`copiedCli/copiedStartCmd/copiedRecovery`, `recoveryKey`,
`issuedRecoveryKey`, `recoveryConfirmed`, `busy`, `error`.
Layout: brand pane (hidden on small screens when sessionEnded) + auth card
with ThemeMenu. No Homefolio equivalent screen; nearest are FirstRun +
LockScreen + Privacy protection. Every flow below is NA-SERVER unless noted.

### 5.1 Brand pane (static text)

Guilloche coin SVG (aria-hidden); BrandMark; `Chavanni` /
`Indian Family Wealth Ledger`; H1 `Your family's money, accounted on your
own ledger.`; `Mutual funds, stocks, ETFs, SGBs, EPF and PPF across every
family PAN. Stored on your computer, with tax worksheets you can check.`;
bullets: `Private ledger: every transaction is kept in a dated history you
can review, edit or reverse, with exact statement reconciliation.`,
`Multi-PAN tax: Schedule 112A, grandfathering, harvesting and dividends
across years.`, `Local-first: bulk AMFI/NSE feeds, no paid APIs, read-only
MCP for AI tools.`; footer `Self-hosted · No telemetry · Local-first &
private` (start+no passkeys) or `… · Passkey protected`.
Homefolio FirstRun: `Homefolio` / `Private family ledger`, `Your family's
wealth, kept at home — on this phone`, `No account. No server. Your PAN,
statements and amounts stay on this device.`, options `Explore sample
data` (`A made-up family portfolio, nothing of yours`), `Import a
statement` (`CAMS, KFintech, MFCentral, NSDL or CDSL CAS, read on this
phone`), `Start manually` (`Add holdings yourself, one at a time`),
`Restore from backup` (`Open an encrypted .hfbackup file from another
phone`), `What leaves this phone` / `Prices only, when you allow it`,
`Works fully offline. Save an encrypted backup anytime from Privacy
centre.` LockScreen: `Homefolio`, `Your family's wealth, kept at home`.
Verdict: PARTIAL brand promise, DIVERGENT claims (no MCP/tax-worksheet/
reconciliation marketing; HF adds onboarding choices Chavanni auth lacks).

### 5.2 Banners / global states

- `sessionEnded`: info `You were signed out. Sign in to carry on where you
  were. What you typed is still there.` (role=status; suppresses sample
  banner + mobile brand pane).
- Sample: info `Sample data is active. Sign in to explore the made-up
  sample portfolio or leave sample data from the banner inside the app.`
- `webauthnError`: error Callout (slot text); disables passkey/recovery/
  bootstrap actions.
- `error` (local): error Callout under card content; cleared on mode switch.
- ThemeMenu (`secondary`, top-right) — theme choice before sign-in.
Homefolio: sample banner in shell (`Sample data` / `Made-up numbers. Your
ledger is unchanged; feeds do not run.` / `Leave`); no signed-out state;
theme button in top bar after entry; lock errors on LockScreen (below).
Verdict: PARTIAL sample, MISSING session-ended/webauthn states.

### 5.3 Issued recovery key (post-register)

`Passkey registered. Save your recovery key.`; `This recovery key is shown
once and stored only as a one-way hash. Keep it in your password manager
to regain access if you lose your device.`; key box (mono, select-all);
`Copy recovery key`/`Copied recovery key` (1.8s); checkbox `I have saved
this recovery key in a safe place.`; primary `Continue to Ledger
Workbench` disabled until checked → `onAuthenticated`.
Homefolio: no issued key; backup password is user-chosen, never displayed.
Verdict: NA-SERVER/MISSING.

### 5.4 Start mode (`launchMode=start`, not recovery setup)

With passkeys, no webauthn error: `Unlock your ledger`, `Sign in with your
hardware key, Touch ID, or browser passkey.`, primary `Sign in with
Passkey`/`Waiting for passkey…` (disabled busy), link `Use 128-bit
recovery key`, `RP: {rpId}` caption, divider `Or open the Chavanni app
again to sign in automatically` (desktop) / `Or reopen Chavanni to sign in
automatically`, start-command box `chavanni start` + `Copy`/`Copied`
(aria `Copy chavanni start command`), source note `(or uv run chavanni
start for source installs)`.
Without passkeys (or webauthn error): `Sign in to Chavanni`, desktop
`Open the Chavanni app again to sign in automatically. No token or passkey
is needed.` / web `Run chavanni start in your terminal (or uv run
chavanni start for source installs) to sign in automatically — no token or
passkey is needed.`, start-command box.
Login flow: `POST /api/auth/login/options` → WebAuthn get →
`POST /api/auth/login/verify {challenge_id, credential}`; errors
`Failed to get passkey options`, `Passkey prompt cancelled.`,
`Passkey verification failed`, `Authentication failed` (server detail
preferred, `({status})` suffix helper).
Homefolio LockScreen: `Unlock with fingerprint, face or your device PIN`,
`Unlock`/`Checking`, prompt `Unlock Homefolio` / `Use fingerprint, face or
your device PIN`; errors `Unlock is already in progress. Wait for the
prompt, then try again.`, `App lock could not check this phone's
fingerprint, face or PIN. Wait a moment and try Unlock again.`, `No
fingerprint, face or device PIN is set up on this phone, so app lock
cannot verify you. Set a device PIN in Android Settings, or turn app lock
off in Privacy centre.`, `Biometrics are temporarily unavailable on this
phone. … Try Unlock again.`, `Unlock cancelled. Tap Unlock to try again.`,
`App lock could not start on this phone. Bring Homefolio to the front and
try Unlock again.` Auto-lock options `Now`/`1 min`/`5 min`/`15 min`,
`Hide in recents`, lock method choice in Privacy (`App lock`, `Fingerprint,
face or device PIN`, `Off — anyone with this phone can open Homefolio`).
Verdict: PARTIAL unlock concept (device credential vs passkey RP), MISSING
RP/start-command/auto-sign-in, HF-only auto-lock/recents.

### 5.5 Web passkey mode

`Unlock your ledger` + same sub; primary `Sign in with passkey`/`Waiting
for passkey…` (disabled busy/webauthnError); if legacy passkeys: link
`Moved to a new address? Register with a bootstrap token`; footer link
`Use 128-bit recovery key` + `RP: {rpId}`. Same login endpoints/errors.
Homefolio: as §5.4. Verdict: NA-SERVER.

### 5.6 Recovery mode

Form: `Recover access`, `Enter your one-time 128-bit recovery key to
register a replacement passkey.`, field `Recovery key` placeholder
`XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XX` (required, mono), submit `Verify
recovery key`/`Verifying…` (disabled busy), `Back to passkey sign in`
(if hasPasskeys). Flow: `POST /api/auth/recovery/login {recovery_key}` →
recovery-verified scope → bootstrap form (§5.7 recovery variant); errors
`Invalid recovery key`, `Recovery failed`.
Homefolio: no recovery key; forgotten backup password = unreadable backup
(stated in backup dialogs); device PIN/biometric is the only unlock.
Verdict: NA-SERVER/MISSING.

### 5.7 Bootstrap / register mode

Badge `Recovery Setup` | `New Address Setup` (has passkeys) |
`First-Time Setup`; heading `Register replacement passkey` |
`Register passkey for this address` | `Create your owner passkey`; sub
`Your recovery key was verified. Register a new passkey to restore full
access.` | `Generate a 15-minute bootstrap token in your terminal to bind
this device.`
Non-recovery steps: `Step 1 · Generate token` + segmented `Where Chavanni
runs`: `Local CLI` (`uv run chavanni auth bootstrap`) | `Docker`
(`docker compose exec web chavanni auth bootstrap`), command box + `Copy`/
`Copied` (aria `Copy CLI command`); field `Step 2 · Paste bootstrap token`
placeholder `Paste token from terminal…` (required, mono). Submit
`Register passkey`/`Creating passkey…` (disabled busy/webauthnError).
Footer: `Back to passkey sign in` (has passkeys) or `Sign-in address:
{rpId}`.
Flow: `POST /api/auth/register/options {bootstrap_token|null, label:
"Primary Passkey"}` → WebAuthn create (transports) → `POST
/api/auth/register/verify {challenge_id, bootstrap_token, label,
credential}` → issued recovery key (§5.3) or authenticated; errors
`Bootstrap token rejected`, `Passkey registration cancelled.`,
`Registration verification failed`, `Passkey registration failed`.
Homefolio: first-run has no credential creation; optional app lock enabled
later in Privacy. Verdict: NA-SERVER/MISSING.

---

## 6. Cross-cutting gaps ranked (this slice only)

1. **Fund disclosure pipeline** — blocks OverlapRisk fund rows, overlap
   matrix values, sector/cap, sync button, MF-disclosure threshold/feed.
2. **Expense-ratio (TER) feed** — blocks Regular-plan extra cost, plan
   audit %/dated/source, fund-costs feed semantics.
3. **Persisted statement closing-balance snapshots** — Reconcile is
   manual/per-visit; double-count/hint/transcribed rows absent there.
4. **Foreign vertical** — FX card, no-exchange-rate coverage split,
   listing/company-share health questions, Schedule FA.
5. **Account linking model** — settles-into demat + fund-folio links,
   primary-PAN role, full-PAN rename; Quality deep-link focus params.
6. **Server-only surfaces (product decision, not bugs)** — passkeys/
   recovery/sessions/bootstrap, MCP/REST tokens+config, WASM plugins,
   broker recipes, cron jobs + CA backfill, DB-tier/second-folder/full
   backup trio, statement-file retention, server/scheduler logs.
7. **Editable thresholds + ignored instruments** — read-only 4 limits;
   no ignore/restore list.
8. **Health semantics** — feed data-date/freshness vs attempt log;
   statement coverage periods/gaps; damaged/second-folder backup health;
   ISIN-link confirm action; server tax/income/reconcile health groups.
9. **Text-only divergences** — `Matched`→`Matches`, `Covered Value`→
   `Covered value`, net-worth→priced-value completeness, margin-notes→
   alerts, Settings subheading, Auth brand claims.

## 7. Method / limits

Static reading of the 33 Chavanni files + named Homefolio counterparts;
string/JSX extraction cross-checked against full reads of the five pages.
Backend-generated text, DTO field semantics, chart rendering, LedgerTable
sorting behaviour, ThemePicker/InfoTip/QualityBadge internals and shell
navigation beyond labels are out of scope. No Gradle, no tests run, no
device/emulator check — MATCH means static equivalence, not verified
behaviour.
