# Differential accuracy harness — Homefolio ↔ Chavanni

Purpose (Keshav, 30 Dec 2026): prove accuracy of the 1:1 port locally before
any tech-stack/disclosure/licensing/publishing decision. Same synthetic
inputs run through Chavanni Python (oracle, @ `82c60bf` v0.7.0) to generate
expected outputs; Kotlin unit tests assert Homefolio matches.

**Standing rule:** no placeholder fixtures/tests, no weakened assertions or
tolerances, no silently reduced coverage. Anything not differentially proven
is flagged below as BLOCKER/HESITATION with options — not presented as ready
to test. Reference-calculated expectations are labelled weaker evidence in
the fixtures themselves, never dressed as oracle proof.

**Privacy:** all fixtures synthetic (fake investor/client/folios, invented
AMCs/symbols, valid-format fake ISINs). Keshav's real files/data are never
used here; they remain the final device test.

## Layout

| Area | Generator | Fixtures + expected | Kotlin test |
|---|---|---|---|
| CAMS/KFintech CAS | `gen_cas.py` | `core/ingest/src/test/resources/differential/cas/` (3 cases: pdf+atoms+expected) | `DifferentialCasTest` |
| Zerodha tradebook | `gen_zerodha.py` | `core/ingest/src/test/resources/differential/zerodha/` (7 cases) | `DifferentialZerodhaTest` |
| Ledger/overview | `gen_ledger.py` | `core/ledger/src/test/resources/differential/ledger/` (22 cases) | `DifferentialLedgerTest` |
| Prices (AMFI/NSE/BSE) | `gen_prices.py` | `core/feeds/src/test/resources/differential/prices/` (14 cases) | `DifferentialPricesTest` |
| Dedup | `gen_dedup.py` | `core/ingest/src/test/resources/differential/dedup/` (12 cases) | `DifferentialDedupTest` |
| Broker recipes (Groww/Kuvera/Upstox/Kotak) | `gen_brokers.py` | `core/ingest/src/test/resources/differential/brokers/` (5 cases) | `DifferentialBrokersTest` |
| Tax/ledger/analytics pure functions | `gen_tax.py` | `core/tax/src/test/resources/differential/tax/tax.json` (81 cases) | `DifferentialTaxTest` + `TaxParityRoundTest` (ledger) + `MoneyParityTest` (model) |

Fixtures live in each core module's test resources (existing convention), not
`app/src/test`, so core unit tests can load them without Android.

## Regenerate goldens

Generators pin oracle commit `82c60bf`; CAS/Zerodha/dedup refuse on
HEAD mismatch (prices warns); outputs deterministic (verified
byte-identical on rerun).

```bash
cd ~/workspace/homefolio-android
for g in cas zerodha ledger prices dedup brokers tax; do
  ~/workspace/analysis/chavanni/.venv/bin/python tools/differential/gen_$g.py
done
```

Regenerate only when oracle or case definitions intentionally change; review
the expected-JSON diff like a code change — a golden change is a behaviour
change claim.

## Tolerances (no loosening without a recorded reason)

- Counts, dates, types, units, identity: **exact**.
- Money: **1 paisa (0.01)**; Zerodha amounts also assert scale (`25005.00`).
- NAV: 0.0001. Prices: **exact decimal strings**, no tolerance.
- Percentages: 0.01pp. XIRR: 1e-4 absolute on rate vs reference solver over
  oracle cashflows (oracle `rate_pct` is quantised to 0.1pp; asserted within
  its 0.051pp quantisation bound — labelled in fixtures).

## Coverage summary

- **CAS**: detailed CAMS multi-AMC/multi-folio (SIP+stamp, IDCW reinvest/
  payout, switch out/in, bonus, segregation, redemption, cancelled pair,
  balance reconciliation), KFintech reversals/charges (unmatched reversal,
  rejection pair, stamp reprint, IDCW+TDS, gift, merger switch-in), summary
  multi-AMC (zero-close, opening lots). Oracle: real `_parse_cas_pdf_local`
  + pinned casparser on synthetic PDF bytes. No reference-calc cases.
- **Zerodha**: equity+charges (half-even paise), MF segment, twins+intraday,
  malformed/F&O (13→2 events, 11 dropped), XLSX numeric/date cells,
  multi-sheet, spaced headers/no client id. Oracle events/warnings;
  input/dropped counts labelled reference.
- **Ledger**: 20 asserted + 2 pinned known-gap (merger/demerger). FIFO,
  intraday netting variants, split, bonus (equity floor/MF fractional),
  IDCW payout/reinvest, switch, multi-folio, CAS opening explained,
  demat pooling, unpriced/unknown-cost exclusion, <1y XIRR, closed position.
  Oracle: in-memory `Ledger` + `replay_lots`/`compute_holdings`/
  `portfolio_totals`/`day_change_summary`/`portfolio_cashflows`.
- **Prices**: AMFI 8-field + 6-field + mixed/headerless/HTML; NSE UDiFF +
  legacy + zip + HTML; BSE CSV + HTML soft-404 + error cases. Oracle
  parsers invoked directly; raw-vs-normalised fields labelled reference.
- **Dedup**: same file twice, overlapping Zerodha/CAS, twins (no id /
  distinct ids / same id), cross-source CAS↔Zerodha MF both orders,
  tradebook→CDSL settles, cancelled-leg removal + re-imports, identical
  SIPs different dates, same-day SIP twins. Oracle: `preview_import` +
  `commit_import` on fresh temp DB per case, `compute_holdings`.

## Known divergences the harness already encodes (expected-red / pinned)

These are oracle truth, asserted exactly — the suite is **intentionally red**
in these spots until production is fixed or Keshav explicitly re-scopes a
divergence as accepted design. Do not loosen assertions to go green.

1. **Dedup (fixed 30 Dec 2026, awaiting build slot)**: Zerodha-MF→CAS
   cross-source conflict (common.py `_cross_source_conflicts`, PAN-gated
   asymmetry preserved); cancelled-leg re-import suppression
   (`_cancelled_counts` memory persisted per committed batch, DB v5);
   file-hash already-imported status (sha256 + parser_version,
   `oracleAlreadyImported` now asserted every step).
2. **Prices (AMFI/NSE/BSE methods predicted fail, collect-all)**: both-ISIN
   `-` rows kept, grouped/exponent/>8dp NAV kept, damaged fund-house line,
   mixed/headerless 6-field dropped; missing-ISIN rows kept, garbage/comma
   prev_close kept as null, prev_close `0.00` kept, lowercase not uppercased,
   NSE HTML throws vs oracle 0 rows; BSE garbage-prev/comma-close kept.
   Several are app-layer-guarded or deliberate Homefolio design — each needs
   fix-or-explicitly-accept, per divergence.
3. **Ledger**: dividend-reinvest cashflow/XIRR (Homefolio maps to Buy);
   merger/demerger pinned known-gap; 1-paisa allocation-order difference
   inside tolerance, recorded.
4. **CAS (asserted as known_divergences)**: printed ISIN kept vs oracle
   MFISIN-DB-only identity (bad check digit caps confidence 0.6 +
   warning, generic-path parity); summary folio keyed (amc,folio) vs
   oracle folio-only merge; TDS/MISC/UNKNOWN type=null review copies
   (TDS is a tax credit, never a committable CHARGE — flagged for
   Keshav/Shantanu to reverse explicitly; review rows never enter
   the reversal pool or emit as cancelled legs); payout price null
   vs 0 (quantity now 0 in both); opening-lot representation,
   including no-cost summary (oracle amount=value fallback with
   cost_known=false vs Homefolio costValue absent/costKnown=false,
   currentValue=value). Cancelled-leg vocabulary (oracle mapped
   BUY/SELL/…) and fees (charges = allocated stamp duty only, 0
   never null when none, STT in rawFields; generic printed CHARGES
   column routed by leg and never double-counted/re-folded) were
   fixed to the oracle and are asserted directly, generic path
   included. The remaining are arguably Homefolio-better — still
   not 1:1, recorded as such, pending Keshav/Shantanu decision.
5. **Zerodha**: extra Homefolio warnings pinned exact-count (charges-unknown,
   preamble, sheet-used, no-client-id); BUY/SELL→PURCHASE/REDEMPTION mapping;
   "line" vs oracle "row". No production bug found by inspection.

## BLOCKER / HESITATION — not proven, options stated

- **Nothing has compiled or run.** Gradle is queued (RAM ~220 MB available;
  heavy-job rule ≥ ~1 GB). Inspection predicts Zerodha/CAS/ledger mostly
  green, dedup 3 red, prices red — inspection is not proof. Do not hand
  Keshav a build as verified until the build slot runs these.
- **PDF extraction layer not proven**: CAS oracle consumes PDF bytes
  (PDFium glyphs); Homefolio test consumes positioned word-box atoms (core
  tests have no PdfBox). Options: (a) accept + device-verify real files,
  (b) app-module/instrumented test feeding synthetic PDFs through
  PdfBoxTextExtractor, (c) PDFium-JNI spike (parity report).
- **Settlement/opening reconciliation derivation not proven** in ledger area
  (post-load representation used); import-side proof sits in CAS/dedup areas.
  XIRR assembly mirrored from app code, not imported — app-layer differential
  would be stronger.
- **File-hash already-imported parity asserted in core** (hash +
  parser version, commit short-circuit); app wiring (Room batch
  lookup, DB v5 parser_version column) is inspection-only until
  the build slot. No force-reparse UI: undoing the batch is the
  escape, as an UNDONE batch does not short-circuit.
- **App-layer price guards not differentially proven** (future-drop, symbol
  fallback, EQ-preference, gap-fill/no-data state) — parser boundary only.
- Pre-existing stale `PipelineTest` twin cases predicted red independent of
  this harness; don't misattribute.

- **Broker recipes** (re-critique round, 30 Dec 2026): Groww order
  history (no price column — oracle derives price=amount/qty 8dp
  HALF_UP; Pending left out), Kuvera MF, Upstox EQ, Kotak Neo
  (fees=Total Charges, STT detail separate), plus pinned known-gap
  Upstox F&O segment (recipe ignores Segment and imports as equity;
  Homefolio skips non-delivery with warning — flagged design).
  INDmoney recipe (USD/XLSX) has no Homefolio parser — foreign
  vertical blocker, not fixture-proven.

## Build-slot commands (one heavy job, RAM ≥ ~1 GB first)

```bash
cd ~/workspace/homefolio-android
./build.sh :core:ingest:test --tests "com.homefolio.ingest.DifferentialCasTest" \
  --tests "com.homefolio.ingest.DifferentialZerodhaTest" \
  --tests "com.homefolio.ingest.DifferentialDedupTest" \
  --tests "com.homefolio.ingest.DifferentialBrokersTest" \
  --tests "com.homefolio.ingest.ParserParityRound5Test"
./build.sh :core:ledger:test --tests "com.homefolio.ledger.DifferentialLedgerTest"
./build.sh :core:feeds:test --tests "com.homefolio.feeds.DifferentialPricesTest"
# full slot: ./build.sh testDebugUnitTest assembleDebug
```

## Still unproven until Keshav's real files on device

Real CAMS PDF geometry/password/AES-256, MFCentral, multi-page continuation,
joint holders, live NSE/BSE/AMFI downloads on phone IP, post-import refresh
end-to-end, and holdings/prices vs Chavanni for his exact 2 CAMS CAS +
2 Zerodha tradebooks. Synthetic differential green is necessary, not
sufficient.

## Fix round status (30 Dec 2026 evening IST)
Expected-red items above were fixed in production (dedup 3/3, prices parser
rules, ledger paisa order + dividend-reinvest marker, CAS cancelled/fees/
payout-qty) and critique defects H1/H2/M1-M6 + CAS/prices edges fixed.
Remaining pinned/flagged only: merger/demerger known-gap; CAS printed-ISIN,
summary folio keying, TDS non-committable review copy, payout price null,
opening-lot/no-cost representation (Keshav/Shantanu decisions); ledger
net-pool proceeds + sub-paisa slice; prices 32MiB zip cap + BSE empty-ISIN
oracle-crash not replicated. PipelineTest twins were stale tests, fixed.
Nothing compiled/run yet — Gradle queued on RAM.

## Feeds round 2 (30 Dec 2026)
`gen_feeds2.py` -> `core/feeds/src/test/resources/differential/feeds2/manifest.json`
(20 oracle case groups: bc structural/dividends, classify/routine/
parse-purpose, dividend amounts, fund costs, FX parse/lookup, mfapi
rows, benchmark mfapi/Yahoo, US symbol/chart, MF scheme matching,
NPS mixed dates, equity metadata/ETF classify) asserted by
`DifferentialFeeds2Test`; gateway/guards in `Feeds2GatewayTest`.
Nothing compiled/run — Gradle queued on RAM.

## Tax area (added 30 Dec 2026 re-critique)

- **Coverage**: classify_disposal (equity 111A/112A pre/post Budget 2024,
  12-month boundary, s.50AA specified-MF both sides of 1 Apr 2023, residual
  MF 24/36-month, FY 2017-18 s.10(38) + guessed-class loss bar, split
  gain/loss term, SGB later-series redemption loss), paisa lot_is_gain,
  grandfathering applicability, set-off (same-rate 112/112A, ST loss
  lowest-taxed first, LT loss cannot touch ST, two-rate 112A exemption,
  loss_not_set_off ignored), exemption headroom, fund class (exact AMFI
  headings + resolvers: REIT index, ratio G-Sec hybrid with/without ratio,
  Bharat 22 / conservative-hybrid domestic FoF, solution pure debt, old
  Income cash, overseas AI), bonus-stripping applicability + buy/sale
  windows, income constants (dividend periods, 115BBDA), EPF contribution
  parts, SGB accrued/clean price, XIRR (simple/annualised/multi-root/
  no-sign/root beyond +10000%), period_start, Indian format.
- **Pinned divergences** (asserted as Homefolio behaviour, labelled in
  tests): fund no-category/unknown-heading name heuristic vs oracle
  specified guess; slab-gain-left larger-of-two-orders vs oracle
  chosen-order; negative INR ASCII minus vs oracle Unicode minus.
- **Not proven here**: bonus-stripping wiring into ledger/tax realised
  lots (pure evaluator only), residency/foreign vertical (absent),
  look-through/fund costs/data health (absent in core), settlement
  matching and ISIN history (absent in core), merger/demerger (pinned
  known-gap in ledger area).
