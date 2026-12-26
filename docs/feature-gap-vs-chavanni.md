# Feature gap: Chavanni (desktop) vs Homefolio Android

Date: 26 Dec 2026. Method: static plain-text reading of both repos
(Chavanni clone `~/workspace/analysis/chavanni`, v0.6.0; Homefolio
`~/workspace/homefolio-android`, v0.2.0). Nothing in Chavanni was run.
Status key: **Done** / **Partial** / **Missing** /
**Excluded** (deliberately, server/account/cloud) / **N/A mobile**.
Priority: P0 = production V1 must-have, P1 = soon after, P2 = later.
Effort: S ≤ days, M ≈ 1–2 weeks, L = multi-week.

Headline: Homefolio's ledger/import/privacy core is at parity in design;
the gaps are (1) app-layer wiring of engines that already exist
(tax classification, TWR), (2) depth features Chavanni has
(look-through, reconciliation, corporate actions, data health),
(3) backup, and (4) real-file verification.

## 1. Portfolio / holdings

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Append-only ledger, reversals, FIFO, unknown≠₹0 | Done `docs/architecture.md` | Done `core/ledger/` | — | — | — | — |
| Summary net worth/invested/day change/top movers | Done `frontend/src/components/overview/` | Done (no movers/recent activity) `feature/summary/` | Add movers + recent activity | Medium | S | P1 |
| Positions / open lots / ledger events views | Done `frontend/src/components/holdings/` | Partial: holdings+detail lots/events, no global lots/events view | Global events view | Medium | S | P1 |
| Closed/realised positions view | Partial (unmatched sales list) | Missing (open qty>0 only) `core/ledger/Projection.kt` | Closed positions + realised per holding | High | M | P1 |
| Duplicate txn / repeat-monthly (EPF/PPF/FD) | Done `docs/user-guide.md` | Missing | Repeat entry helper | Medium | S | P1 |
| Oversell shortfall stored with warning | Done | Partial: manual oversell refused | Allow-with-warning path | Medium | S | P1 |
| Data Health / Quality centre | Done `core/analytics/data_health.py` | Partial: incomplete counts only | Quality screen aggregating missing price/cost, stale, mismatch | High | M | P0 |
| Reconcile statement vs ledger | Done `frontend/src/pages/ReconcilePage.tsx` | Missing (acceptance §3 unmet) | Closing-balance reconciliation | High | M | P0 |
| Broker↔demat/folio account links | Done `core/ledger/account_links.py` | Missing | Account linking + settlement | Medium | M | P1 |
| Ignore instrument permanently | Done | Missing | Ignored-instruments list | Low | S | P2 |
| Custom assets, RSU | Done `frontend/src/lib/manualAccounts.ts` | Missing | Custom asset type | Medium | M | P2 |
| Liabilities, goals, insurance, crypto, foreign | Missing in Chavanni too (custom fallback) | Missing | Not parity; product choice | — | L | P2 |

## 2. Imports / parsers

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| CAMS/KFintech/MFCentral detailed CAS | Done `core/ingest/parsers/cas_pdf.py` | Done, synthetic fixtures only `core/ingest/Cas.kt` | **Real anonymised CAS verification** | Critical | M | P0 |
| NSDL/CDSL CAS | Done | Done, confidence-capped | Real-file verification | Critical | M | P0 |
| Zerodha/Groww/Kuvera/Upstox | Done (recipes) `core/ingest/recipes/bundled/` | Done, assumed layouts | Real-file verification | High | M | P0 |
| CDSL Easi DPC9 / UDiFF | Done `parsers/cdsl_dpc9.py` | Missing | Add parser | Medium | M | P2 |
| Generic CSV + column mapper + saved mappings | Done `parsers/mapped.py` | Partial: fixed aliases, no mapper (not V1) | Column mapper UI | High | M | P1 |
| Broker recipes (TOML) + contribute format | Done `docs/extending/recipes.md` | Missing | Recipe system | Medium | L | P2 |
| statement-v1 JSON (CLI/REST/MCP) | Done `core/ingest/statement_schema.py` | Excluded (no server) / Missing file import | Optional JSON file import | Low | S | P2 |
| Preview groups (new/dup/settles/needs-answer/conflict) | Done `pipeline/preview.py` | Partial: new/dup/conflict counts | Richer preview groups | High | M | P1 |
| Per-row conflict resolution, remembered skips | Done | Partial: one global keep-one/both toggle `HomefolioState.kt:1331` | Per-row resolution UI (core exists) | High | S | P0 |
| NeedsReview resolution UI | Done (needs-answer blocks commit) | Missing: rows skipped silently | Resolution UI | High | M | P0 |
| Depository↔broker settlement (5-day) | Done `core/ledger/settlement.py` | Missing | Settlement matching | Medium | M | P1 |
| Reversal detection (bounced SIP) | Done | Partial (broker reversals parsed) | Preview naming | Medium | S | P1 |
| Saved CAS passwords encrypted | Done `core/secrets.py` | Done Keystore `CasPasswordStore.kt` | — | — | — | — |
| Sandboxed parser child process | Done `ingest/limited_child.py` | N/A mobile (app sandbox, caps) | Keep caps | — | — | — |
| Import history undo preserving manual edits | Done `pipeline/undo.py` | Partial: batch reversal undo | Preserve-manual-edits undo | Medium | M | P1 |
| Retained statement files + re-read after parser fix | Done (opt-out) | Excluded by privacy design (bytes not retained) | Keep excluded; disclose | — | — | — |
| Unknown-file guidance | Done `ingest/file_guidance.py` | Partial: error text | Guidance copy | Low | S | P2 |
| More brokers (Dhan/Angel/ICICI/HDFC), NPS/EPF/PPF statements, AIS/26AS | Missing in Chavanni too | Missing | New parsers by demand | High | M each | P1 |

## 3. Analytics

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Portfolio + per-holding XIRR | Done `core/analytics/returns.py` | Done `core/ledger/Returns.kt` | — | — | — | — |
| TWR vs Nifty 50 TRI, periods 1M–ALL | Done | Partial: TWR core-only, no benchmark, not displayed (acceptance §4 unmet) | Wire TWR + benchmark series (public index data) | High | M | P0 |
| Net-worth/NAV history chart | Done `OverviewPerformanceChart.tsx` | Partial: cumulative-invested line only | Price-history retention + value chart | High | M | P0 |
| Per-holding price chart | Done | Missing | Detail chart from stored observations | Medium | S | P1 |
| Family gifts/internal transfer matching | Done `analytics/family_gifts.py` | Partial: Transfer events, no matching | Gift matching for returns | Medium | M | P2 |
| Risk/margin notes (concentration, fee drag, LT-soon) | Done `analytics/risk_notes.py` | Missing | Insight notes on Summary | High | M | P1 |
| Freshness/staleness chips | Done | Partial: prices-as-of + stale label | Per-source freshness | Low | S | P2 |
| Goals/Monte Carlo, asset drift | Plugin only `plugins/` | Missing | Later, maybe native simple goals | Medium | L | P2 |

## 4. Allocation / overlap / look-through

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Asset/market-cap allocation | Done `OverviewAllocation.tsx` | Partial: coarse 4-bucket mix | Equity/debt/gold inside funds, market-cap | High | M | P1 |
| Look-through company exposure, effective stocks, top-10 | Done `analytics/lookthrough.py` | Missing (not V1) | Disclosure data pipeline + engine | High | L | P1 |
| Pairwise fund overlap, sector split | Done `frontend/src/components/overlap/` | Missing | With look-through | High | L | P1 |
| Direct-vs-regular fee audit | Done `PlanAuditTable.tsx` | Missing | Plan detection + TER data | High | M | P1 |
| Coverage honesty (uncovered reasons) | Done | N/A until look-through | Design in from start | — | — | — |
| Target allocation/drift | Plugin | Missing | Simple targets | Medium | M | P2 |

Dependency: look-through needs MF portfolio disclosure data source
(public AMFI/AMC disclosures) + instrument metadata (category/sector)
absent from `core/model/Instrument.kt` today.

## 5. Tax

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| FIFO realised gains per PAN/FY, dated rules | Done `core/tax/gains.py` | Done engine `core/tax/` | — | — | — | — |
| **MF tax classification wired** (equity/specified/other) | Done `core/tax/fund_class.py` + override UI | **Partial: app never populates it; all MF = MF_OTHER** `data/mapper/LedgerTaxMapper.kt` | Wire AMFI category → classification + override | Critical | M | P0 |
| Grandfathering FMV 31-Jan-2018 table + override | Done `data/fmv_2018_01_31.csv` | Partial: formula only, no FMV data/UI | Bundle FMV table | High | S | P0 |
| STT flags, SGB issue/maturity flags | Done | Partial: never populated | Populate from events/tranche table | High | S | P0 |
| Schedule 112A CSV | Done | Done worksheet CSV (not portal-validated) | Validate columns vs ITR utility | High | S | P0 |
| Tax-pack ZIP (summary HTML, CSVs, left-outs) | Done `core/tax/pack.py` | Partial: 2 CSV shares | Tax pack export | Medium | M | P1 |
| Harvesting gain/loss, headroom, restrictions | Done `TaxHarvestTab.tsx` | Done panel (current FY) | Loss harvesting depth | Medium | S | P1 |
| Dividends/interest Schedule OS periods, IDCW, 115BBDA | Done `docs/tax-rules.md` | Partial: combined FY total, core summariser unused | Wire income summariser + OS split | High | M | P1 |
| EPF interest taxable split ₹2.5L | Done `analytics/income.py` | Missing in app | EPF split model | Medium | M | P2 |
| Bonus stripping, intraday matching | Done `tax/bonus_stripping.py` | Missing | Add rules | Medium | M | P2 |
| Loss set-off ordering, brought-forward | Partial (BF not used) | Partial: engine yes, app never passes BF | BF loss entry | Medium | S | P1 |
| Indexation pre-Jul-2024, slab/87A/deductions | Missing/unsupported in both | Missing | Disclose; add if scope grows | Low | L | P2 |
| Advance tax/TDS/AIS matching | Missing in Chavanni | Missing | Later | Medium | L | P2 |

## 6. Corporate actions

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Manual bonus/split/demerger/merger/ISIN-change | Done `core/ledger/corporate_actions.py` | Partial: Split/Bonus model only, **no UI**, imports skipped | Corporate-action entry UI (bonus/split first) | High | M | P0 |
| Pending bonus, fractions, stripping interaction | Done | Missing | With above | Medium | M | P1 |
| Demerger/merger cost split | Done | Missing | Later | Medium | L | P2 |
| Auto-proposals from exchange feeds + approval queue | Done `feeds/corporate_actions_sync.py` | Missing (not V1) | NSE CA feed + Inbox proposals | High | L | P1 |
| Rights/buyback | Missing in Chavanni | Missing | — | Low | M | P2 |

## 7. Manual assets

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| EPF/PPF contributions/interest/withdrawals | Done `manualAccounts.ts` | Partial: balance snapshot only | Contribution/interest history + update-balance | High | M | P1 |
| NPS Tier I/II, schemes, charges, scheme change | Done `docs/nps.md`, `components/nps/` | Partial: balance snapshot | NPS scheme model + NAV feed | High | L | P1 |
| FD detailed + snapshot, maturity, stale flags | Done `FixedDepositDetails.tsx` | Partial: balance snapshot | FD terms/maturity/reminder | Medium | M | P1 |
| SGB tranches, dirty→clean price, redemption | Done `core/sgb.py`, `sgb_tranches.csv` | Partial: grams + GB price | Tranche table + interest/redemption tracking | Medium | M | P1 |
| Cash/bank balance | Custom fallback | Model only, no form `AssetClass.CASH` | Cash entry | Medium | S | P1 |

## 8. Family / multi-PAN

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Multi-PAN scope everywhere, per-PAN tax | Done | Done (masked-PAN only) | — | — | — | — |
| Joint-holder routing, ownership reassignment | Done | Missing; mask-collision risk | Joint accounts + reassign UI | Medium | M | P1 |
| Merge/split person | Partial | Missing | Merge duplicate masked persons | Medium | S | P1 |
| HUF/minor/nominee | Not modelled | Not modelled | Product choice | Low | M | P2 |

## 9. Privacy / security

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| DB encryption at rest | **Missing** (plaintext SQLite, disk-encryption advice) `docs/faq.md` | **Done SQLCipher + Keystore** — Homefolio ahead | — | — | — | — |
| Auth | Passkeys/sessions/recovery (server model) | Biometric/device-credential lock, FLAG_SECURE | N/A server auth | — | — | — |
| Amount/PAN masking, privacy mode | Done | Done incl. TalkBack | — | — | — | — |
| Consent + request log, bulk-first feeds | Partial (per-holding lookup toggle) | Done, stronger | — | — | — | — |
| Sample mode isolation | Done (separate DB, banner) | Done labelled sample | — | — | — | — |
| Delete-all key destruction | N/A | Partial: tables wiped, `deleteDatabaseAndKey` not invoked | Wire key destruction | Medium | S | P0 |

## 10. Backup / sync / export

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Scheduled local backups, retention, integrity | Done `docs/operations.md` | **Missing (by design, top limitation)** | Encrypted export/import backup (SAF file, passphrase) | Critical | M | P0 |
| Encrypted full backup + atomic restore + undo | Done `core/db/full_backup.py` | Missing | With above | Critical | M | P0 |
| Ledger archive ZIP export/import round-trip | Done `core/ledger_export.py` | Partial: ledger CSV share, not re-importable | Round-trip archive format | High | M | P1 |
| Export to file (Downloads/SAF), PDF reports | Done downloads | Partial: share-as-text only | Save-to-file exports | Medium | S | P1 |
| Cloud/multi-device sync | Missing in Chavanni (self-host instead) | Excluded (no server) | Keep excluded | — | — | — |
| Diagnostics export | Done | Partial: crash screen local | Share diagnostics | Low | S | P2 |

## 11. Integrations

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| CLI / MCP / REST connected apps + approval queue | Done `docs/cli-and-mcp.md` | Excluded (no server) | Keep excluded; maybe share-target import | — | — | — |
| IMAP CAS email fetching + DKIM | Done `apps/imap-cas/` | Excluded/Missing | Keep excluded V1 | — | — | — |
| WASM plugins, alerts, webhooks (Telegram/ntfy…) | Done `docs/extending/` | Missing | Native alerts only, later | Medium | L | P2 |
| Feeds: AMFI/NSE/mfapi | Done | Done bulk-first | — | — | — | — |
| Feeds: BSE, Yahoo history, NPS NAV, benchmark | Done | Partial: Yahoo client unwired `data/feeds/PriceRefresh.kt` | Wire history/benchmark/BSE fallback | High | M | P0 |
| Share-target / VIEW intent import | N/A web | Missing (picker only) | ACTION_SEND/VIEW import | High | S | P1 |
| Widgets/notifications | N/A | Missing (not V1) | Privacy-safe widget | Medium | M | P2 |

## 12. UX / platform

| Feature | Chavanni | Homefolio | Gap action | Value | Effort | Pri |
|---|---|---|---|---|---|---|
| Screens: Summary/Holdings/Inbox/Tax/Settings | Done | Done | — | — | — | — |
| Quality, Look-through, Reconcile screens | Done | Missing (see §1/§4) | Add screens | High | L | P1 |
| Themes light/dark, 7 themes | Done `frontend/src/styles/themes/` | Partial: dark-only (acceptance §10 unmet) | Light Midnight Champagne | Medium | M | P1 |
| Keyboard/command palette | Done | N/A mobile | — | — | — | — |
| i18n (Hindi-ready) | Partial | Missing: hard-coded strings | strings.xml extraction | Medium | M | P2 |
| Tablet/foldable, Baseline Profile, perf budgets | Responsive web | Missing/unverified | Release QA | Medium | M | P1 |
| Release: R8/AAB/signing/Play assets/name | Desktop/Docker releases | Missing; name HIGH risk `docs/name-check.md` | Release wave + name decision | Critical | M | P0 |
| Tests | ~3,366 py + ~483 FE | 214 unit, 0 instrumented, 0 database tests | Instrumented + DB tests, golden fixtures | High | M | P0 |

## Recommended roadmap waves

**Wave 0 — trust blockers (P0, before production V1):**
real-statement parser verification; MF tax classification + FMV table +
STT/SGB flags wiring; 112A column validation; per-row conflict +
NeedsReview resolution; reconciliation + Data Health screen;
corporate-action (bonus/split) entry; encrypted backup export/import;
TWR + benchmark + value-history chart; Yahoo/BSE/history feed wiring;
delete-all key destruction; instrumented/DB tests; release build +
name decision.

**Wave 1 — depth parity (P1):** look-through/overlap/sector/market-cap
+ fee audit; allocation depth; risk notes; closed positions; global
events; column mapper; settlement matching; income OS split + tax
pack; EPF/PPF/NPS/FD/SGB depth; joint/reassign/merge person;
share-target import; light theme; save-to-file exports; ledger archive
round-trip.

**Wave 2 — later (P2):** recipes, auto corporate-action proposals
(pull to Wave 1 if feed proves easy), goals/drift, alerts/widgets,
custom assets, bonus stripping/intraday tax, Hindi, diagnostics.

**Deliberately never (positioning):** server, account, cloud sync,
email fetching, MCP/REST/plugins, retained statement files — these are
Chavanni's self-host strengths that Homefolio's offline promise excludes.

## Wave 0 implementation update — v0.3.0 (26 Dec 2026)

Implemented: MF tax classification + override UI, FMV-2018 bundled table
(3,102 ISINs, packaged in APK), STT/SGB flags; per-row conflict
resolution, editable NeedsReview rows, per-import reconciliation;
manual bonus/split entry, imported corporate actions applied, closed
positions view; TWR + Nifty 50 proxy benchmark (mfapi index-fund NAV,
consent-gated) + value-over-time chart; encrypted backup export/restore
(AES-256-GCM, PBKDF2 600k, merge/replace); Data Health centre.
329/329 tests pass. Still open: real CAS/broker file verification
(needs Keshav's files), AMFI category persistence, look-through/overlap
(Wave 1), release signing/AAB, name decision, scheduled backups,
first-run restore entry.
