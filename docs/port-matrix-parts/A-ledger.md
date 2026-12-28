# Port matrix A — ledger / returns / overview / family gifts / income / benchmark

Date: 28 Dec 2026. Method: static plain-text reading of Chavanni
(`~/workspace/analysis/chavanni`, `core/analytics/{returns,overview,
income,family_gifts}.py`, `core/benchmark.py`, `core/ledger/{engine,
models,moves,sale_order,scope,cash}.py`) as spec; nothing in Chavanni
was run/built/imported. Homefolio `~/workspace/homefolio-android`
v0.4.1, `core:model` + `core:ledger` + app analytics call sites.
Prior docs read first (`feature-gap-vs-chavanni.md`,
`bug-sweep-v038.md`, `parser-robustness-v040.md`); rows already closed
there are marked Ported with that evidence, not re-reported as gaps.

Status is **after this stream's port**. "Ported (core)" = logic +
tests in `core:ledger`, UI wiring still needed (listed at the end).
Out of scope for this stream (other streams own them): tax treatment,
import parsers, feeds/price fetching, look-through, data health,
backup. Rows touching those are noted, not ported here.

## Ledger / FIFO core

| # | Chavanni feature/rule | Homefolio file | Status | Evidence |
|---|---|---|---|---|
| A1 | Append-only events, reversal negates, never edit/delete (`ledger/engine.py`, AGENTS rule) | `core/ledger/Ledger.kt` `AppendOnlyLedger` | Ported | Reversal target/of-reversal/already-reversed rejected; dedup identity idempotent |
| A2 | FIFO lots, partial sells, paisa-exact cost/proceeds allocation with residual on last slice (`engine.py` replay, `moves.py` split helpers) | `core/ledger/Projection.kt` `HoldingsProjector.consume` | Ported | v0.3.8 bug sweep; 33.33+33.33+33.34 residual rule in code + tests |
| A3 | FIFO by acquisition date, undated opening lots pre-existing, other undated lots not guessed oldest (`moves.py` lot keys) | `Projection.kt` `addLot`, `Ordering.kt` | Ported | Acquisition-date queue insertion; ordering priority documented |
| A4 | Unknown cost/date = null, never ₹0; gain null unless fully known (`quality.py`) | `core/model/Quality.kt`, `Projection.kt` | Ported | `totalInvested`/`avgCost`/`gain` null rules; issues raised |
| A5 | Oversell excess = unknown-cost consumption + warning, not refused (`engine.py` unmatched disposals) | `Projection.kt` | Ported | `OVERSOLD` issue; closed-position unknown quantity |
| A6 | Closed/realised positions, unmatched-sale visibility | `Projection.kt` `ClosedPosition` | Ported | Sold-to-zero only; transfer-closed excluded; unknown proceeds/gain null |
| A7 | Split/bonus scale quantity, cost untouched, exact residual across lots (`engine.py` corporate actions) | `Projection.kt` `applyCorporateAction` | Ported | 12-decimal residual on last uneven lot; instrument-level matching |
| A8 | Pending bonus (record-date entitlement, fractional/whole-unit credit, due-bonus notes) | — | Missing | No pending-bonus model/event in `core:model`; needs model + corporate-action stream. Bonus event applies immediately |
| A9 | Demerger/merger/ISIN-change cost carry, share-action effects, statement share-credit suppression | — | Missing | No merger/demerger event types; model + import + tax interaction. Switch in/out map to Sell/Buy at ingest (app mapper) |
| A10 | Same-day intraday matching separate from FIFO delivery lots (`engine.py` `match_same_day_trades`, `sale_order.py`) | `Ordering.kt` (buy covers same-day sell) | Partial | Tax-stream territory; core FIFO treats same-day buy as covering. Speculative matching not ported here |
| A11 | Sale-order doubt marks when undated units could have filled a sale (`sale_order.py`) | — | Missing | Needs lot-order uncertainty model; undated lots currently queue last (A3) with quality flags only |
| A12 | Broker↔demat account links, settlement-aware lot exchange (`account_links.py`, `settlement.py`, engine link passes) | — | Missing | No account-link model in `core:model/Account.kt`; import/data-health streams |
| A13 | Cash-ledger kinds: EPF/PPF/FD/NPS balances, contributions, interest splits, FD maturity/estimate (`engine.py` cash replay, `cash.py`, `fixed_deposits.py`) | App manual balance = 1 unit priced at balance (`HomefolioState.kt`) | Partial | Snapshot only; no contribution/interest ledger, EPF split, or FD terms in core. Income split by asset class now in A40 |
| A14 | Custom assets / RSU vest events, per-account custom pricing | `AssetClass.OTHER` only | Missing | No custom/RSU event type or pricing scope; model + UI |
| A15 | Foreign currency: instrument/event currency, foreign dividend payer (`models.py`, `income.py` `_dividend_payer`) | `core/model/Money.kt`, `Instrument.currency`; guard now in `Returns.kt`/`Projection.kt`/`ValueHistory.kt` | Partial | **Ported now (guard):** non-INR money is left out of XIRR/projection income/TWR flows, never read as rupees. Full FX model (rate, conversion date, foreign price) still missing — needs model/DB/feeds; import already routes non-INR to NeedsReview. Price-per-unit fields carry no currency, so a price-only foreign buy is still assumed INR |
| A16 | Undated events in as-of/history (`trade_date` always known in Chavanni; purchase date separate) | `Ledger.kt` `UndatedEventPolicy`, `Projection.kt`, `ValueHistory.kt` | Ported (core) | **Ported now:** historical projections/value series/TWR exclude undated non-opening events and count them (`undatedHoldingCount`, `undatedExcludedCount`); current holdings still include them. Undated opening lots remain pre-existing |
| A17 | Person/PAN scope, superseded accounts excluded, bucket filters (`scope.py`, `models.py` buckets) | `core/model/Person.kt` `PanScope`, projector scope | Partial | Family/person scope ported; no superseded-account or bucket (mutual_funds/stocks/etfs/nps/fixed_gold) filter in core — app asset-mix groups approximate buckets |
| A18 | Statement opening balance explained-units (balance adds only unexplained units) | Ingest opening lots (parser stream) | Partial | Core has no statement-units fields; parser v0.4.0 handles opening lots at import. Ledger-level explained-units reconciliation not ported |

## Returns (XIRR / TWR / left-out)

| # | Chavanni feature/rule | Homefolio file | Status | Evidence |
|---|---|---|---|---|
| A19 | XIRR solver: same-day combine, sub-year simple return + `annualised=False`, multi-root scan, root nearest 12% (`returns.py` `xirr`) | `core/ledger/Returns.kt` `Xirr` | Ported | v0.3.8; scaled amounts, bracket+bisection+Newton |
| A20 | Left-out rule: instrument with unknown cost/date leaves XIRR whole (flows + terminal value), reason codes (`returns_left_out`) | `Returns.kt` `CashFlowExtraction.leftOutReasons`, app `PortfolioModels.kt` second pass | Ported (core) | **Ported now:** reason codes `UNKNOWN_COST_OR_DATE`/`UNVALUED_TRANSFER_OUT`/`GIFT_MATCH_AMBIGUOUS`/`NON_INR_CURRENCY` per instrument. App already excludes skipped instruments from terminal value; surfacing reasons in UI still needed |
| A21 | Acquisition facts: opening/transfer credit counts as money-in only with original purchase date + real cost (`quality.py` `acquisition_facts`) | `Returns.kt` `cashFlows`, `Overview.monthlyCashflows` | Ported (core) | **Ported now:** snapshot/transfer date is no longer used as purchase date (was: opening lot flow at statement date; transfer-in ignored entirely) |
| A22 | Own-account transfer matching: same person, credit 0–3 days after debit, units equal (`moves.py` `match_own_transfers`) | `core/ledger/FamilyGifts.kt` | Ported (core) | **Ported now**, incl. explicit `from/toAccountId` link evidence (±14d) and split/bonus-adjusted units |
| A23 | Family gift matching: different people, ±14 days, whole-group explanation, equal-units first, partial gift, unclear never guessed (`family_gifts.py`) | `FamilyGifts.kt` | Ported (core) | **Ported now:** component resolution in Chavanni evidence order; `insideUnits`/`unclearEventIds`/`ambiguousInstrumentIds`. Not ported: narration/counterparty-BO evidence (events carry neither), whole-unit rounding tolerance for equity kinds (matcher has no instrument kind; uses 0.0015) |
| A24 | Gift cashflow outside part, paisa-exact (`gift_cashflow_outside`) | `FamilyGifts.outsideAmount` | Ported (core) | Inside rounded half-up, outside is remainder |
| A25 | Unvalued transfer-out leaves instrument out of XIRR (`is_unvalued_transfer_out`) | `Returns.kt` | Ported (core) | **Ported now:** unmatched/partial transfer-out → `UNVALUED_TRANSFER_OUT` skip instead of silently vanishing (known-open "transfer XIRR gift-leg pairing" closed for the pairing + honesty half; valuing the leg needs an amount field on `TransferOut` — model change) |
| A26 | Portfolio/per-instrument XIRR with left-out exclusion (`portfolio_cashflows`, `xirr_for_instrument`) | `Returns.cashFlows` + app summary/detail | Partial | Core extraction ported; detail screen filters events to one account, so a matched own-transfer's other leg is absent there and XIRR suppresses — UI wiring: pass all events of the instrument (see below) |
| A27 | TWR chain-linking at flow dates, dividend/fee/income handling, no-money arrivals at market value (`twr_and_series`, `_inflow_value`) | `core/ledger/ValueHistory.kt` `PortfolioAnalytics.twr` | Ported | v0.3.8 dividend/fee fix; arrival/departure at market value; price-after fallback for arrival valuation added now |
| A28 | TWR annualised headline at ≥365 days, benchmark annualised likewise (`_annualised_twr_pct`) | `ValueHistory.kt` `TwrResult.annualisedRate`, `BenchmarkResult.annualisedRate` | Ported (core) | **Ported now;** UI must label "p.a." only when `annualised` |
| A29 | TWR left-out instruments (disposal reasons, unvaluable arrival) vs whole-TWR-unavailable | `ValueHistory.kt` | Partial | Never-priced/undated instruments excluded + counted; unknown flow amount still makes whole TWR unavailable with reason instead of excluding that instrument |
| A30 | Old-price disclosure for TWR boundaries (`old_price_ids`, 15-day rule) | `ValueHistory.kt` `oldestBoundaryPriceDate`, `ValuePoint.oldestPriceDate` | Partial | **Ported now (date disclosure);** per-instrument old-price ids and 15-day threshold flag not ported |
| A31 | Carried price adjusted across split/bonus ex-dates (`price_on`/`_per_unit_on`) | `ValueHistory.kt` `PriceBook.adjust` | Ported (core) | **Ported now:** post-split quantity × stale pre-split price no longer fabricates value in series/TWR |
| A32 | Value/net-worth history series, monthly+flow-date sampling, downsample cap (`twr_and_series` points) | `ValueHistory.kt` `valueSeries` | Ported | Gaps stay gaps, last price carried, 160-point thinning, trade-price anchors |
| A33 | Benchmark label by source: TRI vs price-index (`core/benchmark.py`) | `core/feeds/Benchmark.kt` `NiftyBenchmark` | Ported | Deliberately different: index-fund NAV proxy labelled as proxy, never "TRI" (feeds stream owns source) |
| A34 | Day-change summary over contributors only, previous-value denominator, contributor price dates (`day_change_summary`) | `core/ledger/Analytics.kt` | Partial | Contributor-only amount/percent ported (v0.3.8); contributor count/dates and 5-day previous-price staleness rule (`previous_distinct_price`) not in core — app/feeds supply previous price |

## Overview

| # | Chavanni feature/rule | Homefolio file | Status | Evidence |
|---|---|---|---|---|
| A35 | Portfolio totals: net worth all priced, invested/gain priced-known-cost only, cost-unknown/unpriced counts (`portfolio_totals`) | `core/ledger/Overview.kt` `portfolioTotals` | Ported (core) | **Ported now.** App snapshot still sums invested over all known-cost holdings and reports net worth 0 when none priced — wiring change needed (below) |
| A36 | Allocation rows per label with cost/gain/day-change/cost-unknown/unpriced, rows sum to headline (`compute_overview`) | `Overview.allocationRows` | Ported (core) | By `AssetClass`; Chavanni's finer labels (scheme class/category) need instrument metadata Homefolio lacks |
| A37 | Top holdings (8), gainers/losers (5) by gain % with weight (`compute_overview`) | `Overview.topHoldings/topGainers/topLosers` | Ported (core) | **Ported now;** no Summary UI for movers yet (feature-gap P1) |
| A38 | Monthly cashflows, last 12 months, internal/gift-aware, unclear months (`compute_overview`) | `Overview.monthlyCashflows` | Ported (core) | **Ported now.** Deviation: unmatched transfer-out marks month unclear (no amount field) where Chavanni counts its recorded amount as outflow |
| A39 | Period starts 1M/6M/1Y/5Y/FY/CY/ALL (`period_start`), recent events top 12 | `Overview.periodStart`, `Overview.recentEvents` | Ported (core) | App ranges currently use calendar months/years (`SummaryAnalyticsBuilder`) — align or keep deliberately |
| A40 | Freshness chips, lead sentence, risk notes, look-through mixes in overview | App summary/data-health (other streams) | Partial | Not ported here: freshness = feeds, risk notes/look-through = their streams. No lead-sentence generator in core |

## Income

| # | Chavanni feature/rule | Homefolio file | Status | Evidence |
|---|---|---|---|---|
| A41 | FY income report: totals, monthly Apr–Mar series, by-instrument, event rows (`compute_income`) | `core/ledger/IncomeAnalytics.kt` | Ported (core) | **Ported now;** undated/non-INR counted separately |
| A42 | Interest split SGB/PPF/EPF/other; dividend vs interest totals | `IncomeAnalytics.report` | Ported (core) | By asset class; EPF taxable/exempt split is tax stream (A44) |
| A43 | Dividend Schedule OS item-10 periods P1–P5 (`dividend_quarters`) | `IncomeAnalytics` `dividendPeriods` | Ported (core) | Pure date bucketing; tax wiring/UI in tax stream |
| A44 | Tax treatment: pre-2020 exemption, 115BBDA per-owner threshold, payer domicile, EPF ₹2.5L split, rule notes/evidence (`income.py` tax half) | `core/tax/IncomeSummary.kt` | Partial | Tax stream owns; core:tax has treatment basics + 115BBDA, not payer domicile/EPF split/rule evidence. Not touched here |
| A45 | Income CSV export for ITR reconciliation (`export_income_csv`) | — | Missing | Export/share wiring (app); report data now available from A41 |

## Counts

- Rows: 45 — Ported 28 (17 core-only, UI wiring below), Partial 11, Missing 6.
- Ported by this stream (core + tests): A15 (guard), A16, A20
  (reasons), A21, A22, A23, A24, A25, A27 (price-after), A28, A30
  (date), A31, A35, A36, A37, A38, A39, A41, A42, A43.
- Still Missing and why: A8/A9/A11/A12/A14 need model/event types
  (pending bonus, merger/demerger, account links, custom/RSU) plus
  import/tax interaction; A45 is app export wiring. None is feasible
  as a core-only change without inventing model fields other streams
  own.
- Known-open items from before: transfer XIRR gift-leg pairing —
  **addressed** (A22/A23/A25; valuing an external leg still needs a
  `TransferOut` amount field); undated-event asOf exclusion —
  **addressed** (A16); foreign/RSU currency model — **guard ported,
  full model remains** (A15/A14, needs FX rate storage + feeds).

## UI / app wiring still needed (not done here, by design)

1. Summary: use `Overview.portfolioTotals` semantics (net worth null
   when nothing priced; invested priced-known-cost only) or record a
   deliberate divergence; show top movers + monthly cashflows +
   recent events from `Overview`.
2. Returns disclosure: surface `leftOutReasons` in plain words;
   label TWR/benchmark "p.a." only when `annualised`; show
   `undatedExcludedCount`/`oldestBoundaryPriceDate` in the performance
   caption; pass `personByAccount` into `Returns.cashFlows` /
   `Overview.monthlyCashflows` for events without person attribution.
3. Holding detail XIRR: pass all events of the instrument (both
   transfer legs), not account-filtered events, or matched
   own-transfers will suppress detail XIRR.
4. Income: wire `IncomeAnalytics.report` into Tax/Summary and the
   CSV export (A45); dividend periods feed Schedule OS in tax stream.
5. Value chart caption: `ValuePoint.undatedHoldingCount` joins the
   existing gap/unpriced disclosure.
