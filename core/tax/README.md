# Homefolio core/tax

Pure Kotlin JVM (package `com.homefolio.tax`, `BigDecimal` money, no Android
dependencies). **Estimate only — not tax advice and not a tax return.**
Every result carries `TaxDisclaimer.ESTIMATE_ONLY` and
`rulesCheckedDate = 2026-12-25`.

Locked invariants:

- Unknown cost/date/FMV/STT/amount is `null`, **never 0**. Such lots are
  excluded from totals with an explicit reason and mark the estimate
  incomplete.
- Financial year is 1 Apr–31 Mar in `Asia/Kolkata` (`FiscalYear.ofInstant`
  converts to IST first).
- Rates live in dated `TaxRules` versions (`TaxRulesCatalog.versions`);
  a new Finance Act adds a version, it does not rewrite history.

## API

| Type | Purpose |
|---|---|
| `TaxRulesCatalog.forTransferDate(date)` / `exemptionForFinancialYear(fy)` | dated rules, rates, thresholds |
| `GainsClassifier.classify(RealisedLot)` | LT/ST/deemed-ST/exempt/unknown, section, rate kind, gain |
| `Grandfathering.effectiveCost(...)` | higher-of formula (below) |
| `TaxEstimator.estimate(lots, fy, bfStLoss, bfLtLoss, surchargeRate?)` | FY estimate, loss set-off, exemption used/headroom, carry-forward |
| `TaxEstimator.exemptionHeadroom(lots, fy)` | new 112A gain bookable without more tax (exemption + unused losses, after set-off) |
| `Schedule112A.worksheet(lots, fy)` + `worksheet.toCsv()` | Schedule 112A rows + CSV string |
| `Harvesting.analyse(openLots, realisedThisFy, asOf)` | LT gain candidates within headroom, loss candidates, becoming-LT-soon |
| `IncomeSummariser.summarise(events, fy)` | dividends/interest FY summary by tax treatment |
| `MfTaxClassifier.classify(name, amfiCategory, saleDate)` | MF tax class (equity/specified/other) from AMFI category or scheme name, sale-date aware for the 1 Apr 2025 specified-fund definition change; unsettled names get the class with more tax, labelled a guess |
| `Fmv2018.lookup(isin)` | bundled 31-Jan-2018 FMV table (3,102 listed ISINs, SHA-256 verified, from Chavanni's NSE/BSE bhavcopy build); MF NAVs are not in it and stay unknown until user-entered |
| `EpfTax.compute(years, opening...)` | EPF two-account taxable-interest split (Rule 9D) |
| `BonusStripping.evaluate(...)` | s.94(8) ignored loss -> bonus-lot cost |
| `Speculative.match(trades)` / `setOff(...)` | intraday same-day matching; 4-year speculation loss set-off |
| `CarryForward.liveTotal/expired` | 8y capital / 4y speculation loss vintage expiry |
| `TaxPack.build(estimate, income, speculative?)` | tax-pack CSV bundle (filename -> content) |
| `SgbTranches.lookup(isin, symbol)` + flag helpers | 67 SGB tranches (issue/maturity) for the original-issue + maturity-redemption exemption conditions |

Integration point: this module conceptually depends on `:core:model` and
`:core:ledger`, but their APIs were not assumed. It defines its own DTOs
(`RealisedLot`, `OpenLot`, `IncomeEvent` in `Models.kt`/`IncomeSummary.kt`);
map model/ledger types onto them in the app/feature layer (this module
intentionally has no project dependencies in `build.gradle.kts`). FIFO lot matching, bonus/
rights/merger cost adjustments and holding-period tacking are the ledger
layer's job — lots arriving here must already be matched.

## Rules implemented (resident individual assumed)

### Listed equity / equity MF / business trust (STT paid)

- Long-term if held **more than 12 months** (exactly 12 = short-term).
- STCG: 15% before 23 Jul 2024; **20% on/after 23 Jul 2024**
  (old s.111A; s.196 of the Income-tax Act 2025 from tax year 2026-27).
- LTCG: 10% above ₹1,00,000/yr before 23 Jul 2024; **12.5% above
  ₹1,25,000/yr on/after 23 Jul 2024** (old s.112A; 2025 Act s.198). The
  exemption is one aggregate limit per FY across all such gains, not per
  sale/scrip/account, and unused exemption does not carry forward.
  **FY 2024-25 special case:** the ₹1,25,000 limit applies to the whole
  year (both rate periods), while the rate follows the transfer date.
- Equity-oriented fund: ≥ ~65% in listed domestic equity (boundary flagged
  below). STT generally required on both legs for shares, on transfer for
  fund/business-trust units (notified exceptions not modelled). STT is not
  a deductible transfer expense.
- Grandfathering (acquired before 1 Feb 2018): cost =
  **higher of** actual cost and **lower of** (FMV on 31 Jan 2018, sale
  consideration). FMV = highest quoted price on 31 Jan 2018 for listed
  shares, NAV that day for unlisted fund units. Worked example: bought
  ₹30, FMV ₹50, sold ₹70 → cost ₹50, gain ₹20; sold ₹40 → cost ₹40, no
  gain/loss; sold ₹20 → cost ₹30, loss ₹10.
- Schedule 112A rows carry: acquired on/before 31 Jan 2018 flag,
  transferred on/after 23 Jul 2024 flag, ISIN, name, units, sale price/unit,
  full consideration, actual cost without indexation, FMV/unit and total
  FMV on 31 Jan 2018, lower of sale value/FMV, cost to be taken,
  transfer expenses, total deductions, balance gain.

### Other assets

- Holding periods from 23 Jul 2024: **listed securities 12 months,
  everything else 24 months** (unlisted shares, property, physical gold,
  residual MF units). Before that: 12/24/36 months as encoded in
  `TaxRules.longTermThresholdMonths`.
- Other-asset LTCG: **12.5% without indexation** from 23 Jul 2024
  (old s.112; 2025 Act s.197); generally 20% with indexation before —
  indexation is **not computed** here and such lots flag the estimate
  incomplete. STCG on other assets: slab rate (tax amount not computed).
- Budget 2025 made no change to these rates/thresholds; the Income-tax
  Act 2025 (from 1 Apr 2026) renumbers ss.111A/112/112A/50AA to
  196/197/198/76 with rates unchanged in sources checked.

### Debt / specified mutual funds

- Units of a **specified mutual fund acquired on/after 1 Apr 2023**:
  gain deemed short-term, taxed at slab, no indexation, whatever the
  holding period (old s.50AA; 2025 Act s.76).
- Original definition (Finance Act 2023): not more than **35%** of
  proceeds in domestic equity shares. Substituted definition applicable
  from **FY 2025-26** (Finance (No. 2) Act 2024): more than **65%** in
  debt/money-market instruments, or a fund-of-funds with ≥65% in such a
  fund. Consequence: gold/international/residual funds caught by the old
  test are residual funds (24-month LT, 12.5%) for FY 2025-26+ transfers.
- Specified/debt MF units acquired **before** 1 Apr 2023 follow normal
  rules (24-month LT at 12.5% without indexation for transfers on/after
  23 Jul 2024).

### Loss set-off

Short-term capital loss offsets ST or LT gains; long-term loss offsets LT
gains only; capital losses never offset other heads. The Act does not
prescribe an order across rate buckets, so losses go against the
lowest-taxed eligible gains first (112A first, slab last; both loss
orders tried, higher tax kept) and the exemption shelters the
lowest-rate 112A gain first — the estimate never understates either
reading. Unused losses carry
forward up to 8 years (return must be filed by the due date — not
modelled). Brought-forward losses can be passed into `TaxEstimator`.

### Cess / surcharge

Health & education cess 4% on tax + surcharge is included. Surcharge
depends on total income and is **not** included unless the caller passes
a rate; it is then capped at 15% on special-rate capital-gains tax.

### SGB / FD / EPF / PPF / NPS / dividends (basics only)

- SGB: interest at slab. Redemption exemption: before 1 Apr 2026 only
  the 2015-I series is confirmed exempt (no holding condition);
  later/unknown series are taxable, not verified. From 1 Apr 2026 both
  "redeemed at maturity" and "held from original issue" must be
  explicitly true. Secondary/exchange sale: listed-security holding
  period, LT 12.5%, ST slab.
- FD/savings/bond interest: slab. Dividends/IDCW received on/after
  1 Apr 2020: slab; before that domestic dividends/MF income exempt,
  with domestic dividends above ₹10 lakh/yr taxed at 10% on the excess
  (s.115BBDA). Payer domicile is not modelled (foreign dividends were
  never exempt).
- PPF: EEE — interest and maturity exempt (still report exempt income).
- EPF: exempt **conditionally** (5 years' continuous service; interest
  attributable to employee contribution above ₹2.5 lakh/yr — ₹5 lakh if
  employer does not contribute — is taxable). Counted as
  `EXEMPT_CONDITIONAL`, never silently exempt.
- NPS: annuity taxed as pension/slab; lump sum up to 60% of corpus
  exempt at exit, counted conditional — split withdrawals before entry.
- Deductions (80C/80TTA etc.), TDS thresholds, accrual-vs-receipt choice
  are not modelled; TDS is summed as a known credit only.

## Uncertainties — explicitly flagged, not invented

1. **FY 2024-25 exemption allocation:** one ₹1,25,000 exemption across
   10% and 12.5% buckets; the statute does not specify which bucket it
   shelters first. This module applies it to the lower-rate bucket
   first (and losses to the lowest-taxed gains first), so tax is never
   understated, and warns. Verify before filing that year.
2. **Equity-oriented boundary:** sources state both "65% or more" and
   "more than 65%"; measurement is an annual average of monthly/daily
   figures, not a snapshot. `>= 65` is used; the ledger/AMC classification
   should be preferred over a raw percentage at the boundary. Same
   averaging caveat for the specified-MF tests.
3. **Specified-MF definition switch date** is applied by transfer FY
   (FY 2025-26 onwards = debt->65% test), per AMFI/secondary sources
   describing the substitution as effective 1 Apr 2026 / AY 2026-27.
   A CA should confirm for a straddling case.
4. **Schedule 112A column numbering/format** differs between utility
   versions and secondary sources (cost columns 7/8 are swapped in some
   guides), and scrip-wise vs aggregate reporting for post-31-Jan-2018
   acquisitions has changed over years. The CSV is a worksheet with
   named fields, **not** a validated ITR portal upload file.
5. **SGB exemption conditions:** before 1 Apr 2026 the old text names
   only the 2015 Scheme, so only 2015-I redemptions are exempt here;
   later series are taxable and flagged not verified. From 1 Apr 2026
   "held from original issue till maturity" applies and both flags
   must be explicitly true. Certificate-only (non-demat) listing
   status is not modelled.
6. **Indexation options not computed:** pre-23-Jul-2024 other-asset LTCG
   (20% with indexation) and immovable property acquired on/before
   22 Jul 2024 (resident individual/HUF option). Estimates containing
   these are flagged incomplete.
7. **Not modelled:** slab tax amount, basic-exemption shortfall
   adjustment for 111A/112A, s.87A rebate (not available against 112A
   tax), Chapter VI-A deductions, marginal relief, advance-tax interest,
   STT notified exceptions (IPO/off-market/gift etc.), buyback taxation
   changes, VDA/crypto, foreign assets, NRI/HUF/company rates.
8. **NPS exit:** sources checked describe up to 60% exempt lump sum and
   newer exit rules allowing larger lump sums with tax above 60%
   unclarified. Treated as conditional only.
9. **Harvesting:** no specific Indian wash-sale rule was identified in
   sources checked — **uncertain**, verify before sell-and-repurchase.
   Repurchase resets cost/holding period; charges/STT/market risk apply.
   Candidates are identification only, not a recommendation to trade.
10. **Date counting edges:** holding test is
    `saleDate > acquisitionDate.plusMonths(threshold)`; month-end and
    bonus/rights/ESOP/merger tacking cases are the ledger's
    responsibility and may differ in law.
11. Several sources below are secondary (broker/AMFI/professional
    guides) because official pages do not consolidate every rule;
    rates were cross-checked across at least two sources where possible.
    Re-check against the Finance Act / CBDT before each filing season
    and update `RULES_CHECKED_DATE`.

## Sources (checked 2026-12-25)

- Income Tax Department, sale of shares (111A/112A rates, 23 Jul 2024
  change, ₹1.25L): https://www.incometaxindia.gov.in/sale-of-shares
- AMFI, tax regime for mutual funds (50AA, 35% → 65% debt definition,
  surcharge cap, cess): https://www.amfiindia.com/investor/knowledge-center-info?zoneName=TaxRegimeForMutualFunds
- Zerodha, Schedule 112A & grandfathering worked example:
  https://zerodha.com/z-connect/varsity/fy23-24-how-to-report-long-term-capital-gains-in-the-income-tax-return
- Schedule 112A columns / grandfathering (secondary):
  https://www.patronaccounting.com/glossary/schedule-112a ,
  https://www.taxcare.in/guides/grandfathering-fmv-schedule-112a
- FY 2024-25 single-exemption / allocation-order discussion (secondary):
  https://www.aktai.app/tools/capital-gains-calculator ,
  https://taxnotice.vittsphere.com/caselaw/case/statutory-position-112a-rate-and-exempt-slice-either-side-of-23-july-2024/
- Holding periods 12/24 months, Budget 2024 simplification (secondary):
  https://myfinancialadvisory.com/blog/capital-gains-tax-india-guide ,
  https://sahiladvisory.in/guides/capital-gains/capital-gains-tax-guide
- Debt MF / s.50AA definition history (secondary):
  https://adventfa.com/blog/debt-mutual-fund-tax-india ,
  https://bharattax.co/income-tax/guides/debt-mutual-funds-section-50aa
- Equity-oriented fund 65% test (secondary):
  https://nismprofessor.com/glossary/equity-oriented-fund ,
  https://www.trustneracademy.com/mission-control/learn/mf-taxation/equity-vs-debt-tax
- SGB redemption not a transfer (official):
  https://wm.incometaxindia.gov.in/w/resident-benefits-allowable ,
  https://wm.incometaxindia.gov.in/w/section-47-59
- PPF/EPF/NPS/dividend/FD treatment (secondary):
  https://www.taxmann.com/post/blog/exempt-income-under-income-tax-act ,
  https://www.4canc.in/navigating-investment-taxation-in-india-the-income-tax-act-2025-perspective/
- Loss set-off / carry-forward 8 years (secondary):
  https://www.finfod.com/guides/set-off-and-carry-forward-of-losses
- Surcharge 15% cap + 4% cess (secondary):
  https://thestatutorybrief.com/insights/surcharge-on-income-tax-marginal-relief-rates/

## Tests

JUnit 5 (`src/test/...`): 30 tests covering the 112A exemption split,
FY 2024-25 split rates, grandfathering three scenarios, debt-MF deemed
STCG and the definition change, loss set-off/carry-forward, harvesting
headroom, Schedule 112A CSV, income summary, IST FY boundary and
unknown-cost handling. Run with `./gradlew :core:tax:test` once the
module is included in the root build (Kotlin 2.1.0, JUnit 5.11.3,
JDK 17 toolchain).
