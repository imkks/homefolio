# Port matrix fragment B — Tax (Chavanni → Homefolio)

Method: static plain-text reading only. Chavanni `docs/tax-rules.md`,
`src/chavanni/core/tax/{rules,gains,fund_class,bonus_stripping,pack,
class_override}.py`, `core/analytics/income.py`, `tests/tax/*`,
`tests/fixtures/tax_cases/*` read as spec; nothing in Chavanni was
run/built/imported. Homefolio v0.4.1 `core/tax`, `LedgerTaxMapper`,
`HomefolioState.taxState`, `TaxScreen`. Prior docs read first:
`docs/feature-gap-vs-chavanni.md` §5, `docs/bug-sweep-v038.md` (Stream B).
Status is after this stream's port. **Ported** = rule + tests in
Homefolio; **Partial** = core present, wiring/depth missing;
**Missing** = not in Homefolio. "Chavanni uncertain" flags where the
source itself labels a reading Unverified/not verified — Homefolio
ports that reading, it does not settle it. No build was run.

Counts: 48 rows — Ported 34, Partial 11, Missing 3. Of the rows that
were Missing/Partial before this stream, 13 were ported or completed
in `core/tax` (17 new tests, `PortedTaxRulesTest`); the rest remain
for the reasons in the last column (ledger/app-layer, or Chavanni
itself does not implement it).

| # | Feature / rule (Chavanni) | Homefolio file | Status | Evidence / remains + why |
|---|---|---|---|---|
| 1 | Dated rates 111A 15→20%, 112A 10→12.5%, 112 12.5% from 23 Jul 2024; 2025-Act renumbering 196/197/198/76 | `core/tax/TaxRules.kt` versions | Ported | Pre-existing; labels by transfer date |
| 2 | 112A exemption ₹1L → ₹1.25L, one aggregate per PAN/FY, unused lapses | `TaxRules.exemptionForFinancialYear`, `TaxEstimator` | Ported | Per-person estimate in `taxState` |
| 3 | FY2024-25 single ₹1.25L across both rate periods; allocation to 10% side first | `TaxEstimator.setOff` | Ported | **Chavanni uncertain**: statute silent; non-understating reading + warning. Same in HF |
| 4 | Grandfathering formula higher-of/lower-of, FMV 31-Jan-2018 | `Classifier.Grandfathering`, `Fmv2018.kt` (3,102 ISINs) + user override | Ported | Dual-listing lower-of-NSE/BSE and split-after-2018 readings are Chavanni-Unverified; HF table is Chavanni's build, MF NAV user-entered |
| 5 | STT conditions 111A/112A (shares both legs, units transfer) | `Classifier`, mapper auto-STT + override | Partial | Notified exceptions (IPO/off-market/gift) not modelled in either; HF auto-assumes exchange STT, Chavanni tracks per-trade STT |
| 6 | Holding periods >12/24/36m by asset + 23-Jul-2024 change, exactly-12m = short | `TaxRules.thresholds`, `Classifier.isLongTerm` | Ported | Listed-unit 12m from Jul-2024 is Chavanni-Supported, not Verified |
| 7 | Specified MF deemed-ST slab, acquired ≥1 Apr 2023; definition ≤35% equity → >65% debt/FoF≥65% from FY2025-26 | `Classifier.fundTaxKind`, `FundClassification` | Ported | Which year's annual average decides: **Chavanni uncertain**; unknown → specified (non-understating) both |
| 8 | Equity-oriented ≥65% domestic listed equity; 90%-in-ETF FoF; overseas/gold/hybrid exclusions | `FundClassification`, `Classifier` | Partial | Boundary ≥65 vs >65 and averaging year **uncertain in both**; HF classifier is a simplified adaptation (not Chavanni's 104-heading/419-scheme fixture-verified table) |
| 9 | Fund classifier trust order user→AMFI→guess; guess = most-tax class, labelled | `FundClassification`, `LedgerTaxMapper`, override UI | Ported | AMFI category persisted DB v2 (bug-sweep B) |
| 10 | Guessed-class loss >12m counted LT s.112; guessed lots excluded from harvesting | `Classifier` (`mfClassGuessed`), `Harvesting`, mapper wiring | Ported (this stream) | Was Missing: guess loss was deemed-ST slab (wider set-off). Name-heuristic also treated as guessed |
| 11 | MLD always deemed-ST; unlisted bond deemed-ST from 23 Jul 2024 | `Classifier`, new `AssetClass` entries, override picker | Ported (this stream) | Was Missing (no such classes) |
| 12 | FY2017-18 s.10(38) exempt LT equity; LT loss not set off/carried | `TaxRules` FY17-18 version, `Classifier` | Ported (this stream) | Was Missing (rules threw before Apr-2018). Pre-Apr-2017: unknown/not-verified, no guessed rate |
| 13 | Other-asset LTCG pre-Jul-2024: 20% indexed; listed non-unit cap 10% unindexed upper limit | `Classifier` cap branch | Partial (cap ported this stream) | Indexation itself **not built in either**; rows flagged incomplete/upper-limit. Property 20%-indexed option likewise flagged only |
| 14 | Loss set-off: ST any, LT only LT, never other heads; same term/rate netted; losses before exemption; lowest-taxed first, both orders tried | `TaxEstimator.setOff` | Ported | Cross-bucket order **Chavanni uncertain** (Act silent); identical reading |
| 15 | Carry-forward 8y capital / 4y speculation, vintage expiry | `CarryForward.kt`, `Speculative.setOff` | Partial (core ported this stream) | Estimator accepts BF amounts but app never passes them; no BF entry UI (Chavanni does not use BF at all). Due-date filing condition not modelled |
| 16 | 112A headroom incl. unused losses / loss-diversion guard | `TaxEstimator.exemptionHeadroom` | Ported | Binary search over same set-off as estimate |
| 17 | Harvesting gain candidates in headroom, loss candidates, becoming-LT-soon, restrictions/notes | `Harvesting.kt`, Tax screen panel | Partial | Chavanni trial-replay harvesting (all-asset breakpoints, bonus-stripping-aware, move-aware) not ported; HF is headroom allocation + loss list. Wash-sale: none identified, flagged uncertain both |
| 18 | Bonus stripping s.94(8): 3m/9m windows, units→securities FY2022-23, loss ignored → bonus cost pro-rata | `BonusStripping.kt` | Partial (core ported this stream) | Pure per-sale evaluation + tests; ledger replay integration (finding actions, held-after-day, carrying cost into lots/harvesting/CSV) remains — ledger-layer work. Spread/split interaction Chavanni-Unverified |
| 19 | Dividend stripping s.94(7) | — | Missing | **Chavanni does not implement either** (exempt-dividend only, rarely applies); noted in `BonusStripping` doc |
| 20 | Intraday speculative matching same account/day, remainder FIFO, slab, separate from CG | `Speculative.kt` | Partial (core ported this stream) | Pure matcher + 4y set-off; ledger/FIFO integration and Tax UI section remain. Matching-before-FIFO Chavanni-Unverified |
| 21 | SGB redemption exemption: pre-Apr-2026 only 2015-I; from Apr-2026 original-issue→maturity; exchange sale taxable | `Classifier`, `SgbTranches` (67 tranches) | Ported | Later-series pre-2026 exemption **Chavanni uncertain** → taxable/not-verified both. Inheritance/joint breakage not modelled |
| 22 | SGB certificate-only = not listed (36/24m; post-Jul-2024 deemed-ST slab) | `Classifier` (`sgbHeldInDemat=false`) | Partial (core ported this stream) | Mapper never sets the flag (no demat-proof data); null = listed as before. Chavanni-Unverified reading |
| 23 | Dividends/IDCW slab from Apr-2020; pre-2020 domestic exempt; 115BBDA >₹10L @10% per PAN/FY | `IncomeSummary` | Ported | 115BBDA later amendments unchecked in Chavanni; labelled not verified |
| 24 | Pre-2020 payer domicile: foreign never exempt, unknown payer taxable | `IncomeEvent.payerDomestic`, state ISIN wiring | Ported (this stream) | Was Partial (assumed domestic). INE/IN9/INF = domestic |
| 25 | Schedule OS item 10 five dividend periods, form-checked FY22-23/FY25-26 | `IncomeSummary.dividendPeriods`, Tax screen rows | Ported (this stream) | Was Missing. Other FYs same periods, unchecked flag |
| 26 | EPF taxable interest two-account Rule 9D, ₹2.5L/₹5L, cumulative corpus, unknown split | `EpfTax.kt` | Partial (core ported this stream) | Was Missing (conditional bucket only). App wiring remains: EPF is balance-snapshot, no contribution/interest history to feed it. Apportionment/withdrawal-order Chavanni-Unverified |
| 27 | PPF exempt, SGB/FD/savings/bond interest slab, NPS annuity slab / lump-sum conditional | `IncomeSummary` | Ported | Other-interest rule Chavanni-Unverified (taxable + label); NPS >60% unclarified both |
| 28 | Schedule 112A worksheet CSV, grandfathering columns, exclusions named | `Schedule112A.kt` | Ported | Worksheet, not portal-validated upload (both); guessed-class rows not flagged in HF CSV (Chavanni flags) — Partial detail |
| 29 | Tax pack: gains, totals, 112A, same-day, dividends-by-period, other income, left-outs | `TaxPack.kt` | Partial (core ported this stream) | Was 2 CSV shares. Summary HTML, interest/SGB/EPF split CSVs, accounts/statements, rules CSV and ZIP/share wiring remain (app/ledger data). Schedule CG item F periods in neither |
| 30 | Custom asset / non-SGB bond: no checked rule, sale left out by hand, FY incomplete | `AssetClass.MANUAL_TAX_REVIEW`, `Classifier`, override picker | Partial (core ported this stream) | Mapper still maps OTHER→OTHER_CAPITAL_ASSET and foreign equity→other; ISIN-based auto-routing to manual review remains |
| 31 | Surcharge cap 15% on special-rate tax; cess 4% | `TaxEstimator` | Ported | HF ahead: Chavanni leaves surcharge+cess out entirely. App passes no surcharge rate (depends on total income) |
| 32 | Slab tax amount, basic-exemption shortfall, 87A, VI-A deductions, marginal relief | — (disclosed) | Missing | **Missing in Chavanni too**; slab gain reported, tax not computed. 87A not against 112A tax (HF README) |
| 33 | Indexation computation (CII), slab/87A/NRI/HUF/company/VDA/foreign rates | — (disclosed) | Missing | **Missing/unsupported in both**; resident individual assumed |
| 34 | Bonus nil cost/own date, rights cost, split cost spread | ledger layer (outside core/tax) | Partial | Core receives matched lots; split holding-period gain-from-split/loss-original reading (Chavanni-Unverified) not in HF tax core |
| 35 | Merger/demerger cost carry/apportionment, MF merger, segregated portfolio | ledger layer | Partial | Demerger ratio/segregation NAV split not verified in HF; Chavanni itself does not split segregated main-fund cost |
| 36 | Gift/inheritance previous-owner cost+holding; own-account move carry; clubbing | ledger layer | Partial | Clubbing not computed in either; unmatched transfers unknown cost/date both |
| 37 | FIFO per demat account, trade-date basis, unknown-date sale-order uncertainty | ledger layer | Partial | HF FIFO is per holding/person scope; per-account queues + undated-order flagging are Chavanni depth not in tax core |
| 38 | Unknown cost/date/FMV/STT never zero, excluded with reason, estimate incomplete | `Models`, `Classifier`, `TaxEstimator` | Ported | Locked invariant both |
| 39 | Per-PAN tax, family scope keeps headroom per person | `HomefolioState.taxState` | Ported | Masked-PAN identity only (joint/reassign missing, feature-gap §8) |
| 40 | Class override per period (pre/post Apr-2025) + preview of affected sales | override store/UI | Partial | HF single override, no per-period rows, no preview; Chavanni has both |
| 41 | FMV user entry wins/survives, dual-listing note only when it changes cost | override FMV | Partial | HF user FMV wins; provenance/survival semantics thinner |
| 42 | Rule evidence levels + rule sentences per row (Verified/Supported/Unverified) | warnings/disclaimer only | Partial | HF has disclaimer + warnings, no per-row rule ids/evidence payload |
| 43 | Annual return figures / section totals by rate | `TaxEstimator.taxableByRate`, pack totals | Ported | — |
| 44 | Advance tax / TDS / AIS matching | TDS summed as credit only | Partial | Missing in Chavanni too beyond TDS display |
| 45 | EPF/PPF/NPS/FD/SGB income depth in app (contribution history, coupons) | income events from ledger | Partial | Manual-asset depth is feature-gap §7, not tax core |
| 46 | Harvesting with own-account moves / bonus risk warnings | — | Missing | Needs ledger replay (see #17/#18) |
| 47 | Depository short-code tax treatment (ON-DR etc. market sale, unpriced = unknown) | ingest layer | Partial | Parser scope, other stream; tax core already treats unknown proceeds as excluded |
| 48 | Estimate leaves-out list (surcharge, slab, BF, basic exemption, STT exceptions, indexation, TDS) | `TaxEstimate.warnings`, disclaimer | Ported | HF additionally computes cess + optional capped surcharge |

## Ported this stream (core/tax, with tests)

New: `EpfTax.kt`, `BonusStripping.kt`, `Speculative.kt`,
`CarryForward.kt`, `TaxPack.kt`, `PortedTaxRulesTest.kt` (17 tests
mirroring Chavanni cases: EPF two-year fixture figures, bonus-stripping
fixture, OS period boundaries, intraday remainder, 10(38), guessed
loss, certificate SGB, manual review, vintage expiry, pack contents).
Changed: `Models.kt` (MLD/unlisted-bond/manual classes,
`mfClassGuessed`, `sgbHeldInDemat`), `TaxRules.kt` (FY2017-18
version), `Classifier.kt` (deemed-ST limbs, guessed loss, 10(38),
10% listed cap, pre-2017 unknown), `IncomeSummary.kt` (OS periods,
payer domicile), `Harvesting.kt` (guessed exclusion).
Minimal wiring: mapper guessed flag, dividend payer from ISIN,
OS-period rows on Tax screen, new classes in override picker/labels.
One existing test updated to the proven semantics (pre-2020 dividend
now needs an identified domestic payer to be exempt).
Not built, no version bump, per instructions — compile/test unverified.
