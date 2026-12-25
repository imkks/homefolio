# core/ledger — `com.homefolio.ledger`

Pure Kotlin JVM, depends only on `:core:model`. No Android, no I/O, no network.
Append-only ledger + FIFO projection + returns/analytics. All money/quantities
are `BigDecimal`; the only `Double` in the module is the solved XIRR *rate*.

## Semantics (locked)

- **Append-only.** `AppendOnlyLedger` never edits/removes. A `Reversal`
  negates its target by exclusion; both stay for audit. Reversing restores the
  prior projection exactly. Reversals of reversals and double reversals are
  rejected (append a fresh corrected event instead).
- **Dedup idempotence.** Identity is `(dedupKey, occurrenceIndex)`. Re-import
  returns `AppendResult.Duplicate` and changes nothing; genuinely identical
  same-day transactions survive via distinct occurrence indices. Duplicate
  event IDs are also `Duplicate`.
- **Deterministic ordering** (`LedgerOrdering`): IST business date → same-day
  type priority (OpeningLot < Split < Bonus < TransferIn < Buy < Dividend <
  Interest < Fee < TransferOut < Sell) → `recordedAt` → event id. Same event
  set ⇒ same projection, any input order. Undated opening lots sort first
  (pre-existing); other undated events sort last.
- **FIFO lots.** Lot total cost is the stored truth (unit cost derived), so
  splits/bonus/partial sells preserve cost exactly. Split/bonus change
  quantity only. Standalone `Fee` does not adjust cost basis (buy/sell fees
  are inside resolved cost/proceeds). `TransferOut` consumes FIFO without a
  realised gain and reports the lots removed for pairing with `TransferIn`.
- **Unknown ≠ zero.** Unknown-cost quantity is excluded from `investedKnown`;
  `Holding.totalInvested`/`avgCost` are `null` while any unknown-cost quantity
  remains (`avgCostKnownPortion` covers the known part). A sell touching
  unknown-cost lots (or with unknown proceeds, or oversold) has
  `RealizedGain.gain == null` with `unknownCostQuantity` quantified — tax must
  surface these, never treat them as zero-cost. Missing price ⇒
  `marketValue == null`, never valued at cost.
- **Scope.** `PanScope.PersonScope` excludes other persons' *and*
  unattributed (`personId == null`) events — tax never guesses a PAN.
- **As-of.** `project(events, asOf)` includes undated events, excludes later
  dated events, and applies a reversal only from its business date.

## API surface (for tax / ingest / feeds workers)

| API | Use |
|---|---|
| `AppendOnlyLedger(initial)` · `append/appendAll → AppendResult` | ingest writes here; check `Appended/Duplicate/Rejected(reason)` |
| `ledger.events` / `ledger.effectiveEvents(asOf?)` / `isReversed(id)` | audit vs effective view |
| `HoldingsProjector.project(events, asOf?, scope) → ProjectionResult` | the one projection entry point |
| `ProjectionResult.holdings: List<Holding>` | qty, `investedKnown`, `unknownCostQuantity`, `totalInvested?`, `avgCost?`, open `lots`, `quality` |
| `ProjectionResult.realizedGains: List<RealizedGain>` | per-sell proceeds/cost/gain + `LotConsumption`s (acquiredDate, holdingDays, costBasis?, gain?) — tax input |
| `ProjectionResult.transfersOut / income / incomeByKey / issues` | cost carry-over pairing; dividend/interest/fee totals; `ProjectionIssue(eventId, reason, message)` |
| `Returns.cashFlows(events, terminalValue?, terminalDate?)` | investor flows (buy −, sell/dividend/interest +, fee −); unknown amount/date counted in `skippedUnknownCount` |
| `Xirr.calculate(flows) → Success(rate) / NoSolution(reason)`, `Xirr.rateOrNull` | ACT/365, Newton + bracket/bisection fallback; never fabricates 0 |
| `Twr.calculate(List<TwrPeriod>)`, `Twr.linkReturns` | fraction or null if a period starts at 0; flow-at-end convention (split periods at flows) |
| `Analytics.valueHoldings(holdings, prices, instruments) → PortfolioValuation` | market value, unrealised gain, day change, `assetMix` (share %), missing-price count |
| `dayChange(current, previous)`, `PriceQuote` | feeds supplies quotes; null previous price ⇒ no day change |

Ingest contract: set `meta.dedupKey` + `occurrenceIndex` on every imported
event, mask PAN/account identifiers before constructing model objects (raw PAN
never enters the model or logs), leave unknown cost/date `null`, and set
`OpeningLot.meta.businessDate` to its effective-from date when known.

## Build / test

Kotlin JVM, JUnit 5, JDK 17. Root `settings.gradle.kts` must include
`:core:model` and `:core:ledger`:

```
./gradlew :core:ledger:test
```
