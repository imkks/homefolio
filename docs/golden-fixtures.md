# Homefolio Android — Golden Fixtures and Parity Plan

Status: V1, 25 Dec 2026. Companion to [architecture.md](architecture.md) §5–6.

Native Android is faster to run and slower to make correct. The desktop
implementation is the **reference implementation** for ledger and tax
semantics; Homefolio must match it exactly, and golden fixtures are how that
is proven continuously rather than asserted once.

## 1. Parity principles

- Desktop semantics win. If Android and desktop disagree, Android is wrong
  until the discrepancy is understood and desktop is deliberately changed —
  then fixtures are regenerated and the change is reviewed as a semantics
  change, not a test update.
- Parity covers: FIFO lot matching, dedup, same-day ordering, settlement,
  paisa rounding, XIRR/TWR, realised gains by holding period, harvesting
  headroom/candidates, dividends/interest, Schedule 112A worksheet figures,
  unknown-cost/date handling, and data-quality reasons.
- Money compares exactly (BigDecimal, to the paisa). Rates/ratios (XIRR, TWR)
  compare within a stated tolerance recorded in the fixture; tolerance is
  never loosened to make a failure pass without a written reason.
- A golden mismatch **blocks release**. No "known failure" list for tax/ledger
  fixtures.

## 2. Fixture format

One JSON file per scenario, generated from the desktop (Python) implementation
and checked into the Android repo as test resources. Fixtures are inputs plus
expected outputs — never hand-edited expected values.

```json
{
  "id": "fifo-partial-sale-two-lots",
  "description": "Partial sale consumes oldest lot, splits second lot",
  "semantics_version": "<desktop version/commit the fixture was generated from>",
  "scope": { "pan_ref": "PAN-A" },
  "inputs": {
    "events": [
      { "uuid": "…", "type": "buy", "instrument": "…",
        "business_date": "2023-04-10", "quantity": "100",
        "amount": "15000.00", "cost_known": true }
    ],
    "prices": [
      { "instrument": "…", "as_of": "2026-12-24", "price": "210.50" }
    ],
    "tax_rules_as_of": "2026-12-25"
  },
  "expected": {
    "holdings": [ { "instrument": "…", "quantity": "…", "cost": "…" } ],
    "open_lots": [ { "acquired": "…", "quantity": "…", "cost": "…" } ],
    "realised_gains": [ { "holding_period": "…", "gain": "…" } ],
    "xirr": { "value": "0.1234", "tolerance": "0.0001" },
    "quality": [ { "code": "unknown_cost", "instrument": "…" } ]
  }
}
```

Format rules:

- Decimals are JSON **strings**, never numbers, so no float ever enters the
  corpus. Dates are ISO business dates (IST). PANs are synthetic refs
  (`PAN-A`), never real PANs; instruments use synthetic or public identifiers.
- `semantics_version` records exactly which desktop version generated the
  fixture. Regeneration is a deliberate, reviewed diff: the PR shows which
  expected outputs changed and why.
- Each fixture is small and single-purpose (one behaviour per file) so a
  failure names the broken rule. A few large "kitchen-sink family" fixtures
  cover multi-PAN aggregation and interaction effects.
- Unknown cost/date is explicit in inputs (`cost_known: false`, null date) and
  expected outputs must show exclusion/labelling — a fixture expecting ₹0 cost
  is a bug in the fixture.
- Fixtures live with the pure-Kotlin modules (`core:ledger`, `core:tax`) and
  run as JVM unit tests in CI on every commit — fast enough that nobody is
  tempted to skip them.

## 3. Coverage checklist (minimum V1 corpus)

Ledger/FIFO: single buy/sell; partial sale splitting a lot; sale spanning
multiple lots; same-day buy+sell ordering; identical same-day transactions
(occurrence index); switch in/out; bonus/split holding-period and cost
adjustment; reversal/undo of a batch; import-order permutation of the same
events; unknown-cost and unknown-date opening lots; quantity reaching exactly
zero; rounding at paisa boundaries.

Tax: short- vs long-term boundary dates (day before/of/after); section 112A
exemption headroom fully/partially/unused; harvesting candidates at the
headroom edge; grandfathering FMV 31 Jan 2018 cases; dividends/interest by
financial year; losses carried in the worksheet view; rules-change boundary
(same disposal either side of an effective date); multi-PAN family totals vs
per-PAN figures (112A is per-PAN, never pooled).

Returns: XIRR with same-day flows, leap-year spans, only-outflows and
only-inflows (undefined XIRR handled, not faked), unknown-cost exclusion;
TWR chain-linking vs Nifty 50 with missing benchmark dates.

Quality: every quality reason code has at least one fixture producing it and
one producing its absence.

## 4. Property tests

Run alongside fixtures (Kotlin property-based testing on the pure modules):

1. **Import-order independence:** any permutation of the same event set replays
   to identical holdings, lots, and gains.
2. **Dedup idempotence:** importing the same batch twice = importing it once;
   figures and event count unchanged after the second import.
3. **Undo restores prior state:** commit then undo any batch ⇒ derived state
   byte-identical to before the commit.
4. **FIFO cost conservation:** for every instrument, consumed cost + open-lot
   cost = total acquisition cost, to the paisa, after any sequence of sales.
5. **Quantity conservation:** buys − sells ± corporate actions = holding
   quantity; never negative without a quality flag.
6. **Reversal symmetry:** event + its reversal = no-op in derived state.
7. **Scope additivity:** family totals = sum of per-PAN totals for additive
   figures (value, invested, gain); per-PAN-only figures (112A headroom) are
   explicitly excluded and tested as non-additive.
8. **Unknown-cost honesty:** no generated scenario yields a gain/XIRR figure
   that silently treats unknown cost as zero.

Generators produce realistic event streams (valid dates, plausible amounts,
occasional unknowns/duplicates) with shrinking, so failures minimise to a
readable case that then becomes a golden fixture.

## 5. Parser fixtures

- Anonymised real-format fixtures for **every** V1 parser: CAMS, KFintech,
  MFCentral detailed CAS; NSDL, CDSL CAS; Zerodha, Groww, Kuvera, Upstox
  CSV/XLSX tradebooks; Chavanni CSV. Each fixture: input file (anonymised:
  synthetic PAN/names/folios, real structure) → expected candidate events +
  expected warnings, in the same JSON shape as §2.
- Variants per issuer: password-protected and unprotected where applicable,
  multi-PAN/family statement, empty/zero-holding statement, statement with
  only redemptions, long detailed CAS (performance fixture, 100 pages),
  encoding quirks in CSVs, XLSX with shared strings and date cells.
- Negative fixtures: wrong password, truncated/corrupt PDF, renamed file
  (CSV with .xlsx extension and vice versa), oversized file, statement for a
  different PAN than the selected scope. Expected result is a specific
  plain-language error and zero events written.
- **Parser changes require fixture coverage:** a parser fix without a new or
  updated fixture does not merge. Beta/user-reported import failures are
  reproduced as anonymised fixtures first (with the reporter's consent), then
  fixed.
- Anonymisation is reviewed before commit: no real PAN, name, folio, account
  number, email, or address in any fixture, ever. Synthetic values must still
  pass format checks (e.g. PAN shape) so parsers exercise real code paths.
- Fuzzing: mutated fixture bytes fed to parsers must never crash the process,
  hang, or OOM — a clean parse error is the only acceptable failure.

## 6. Workflow

1. Desktop semantics change → regenerate affected fixtures → review the diff
   of expected outputs as the specification of the change.
2. Android change → CI runs golden + property + parser suites; mismatch
   blocks merge/release.
3. New V1 behaviour → fixture first (generated or hand-built input with
   desktop-generated expectation), then implementation.
4. Release gate: full corpus green on the shipped commit; corpus version
   recorded in release notes if semantics changed.
