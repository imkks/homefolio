# core/model — `com.homefolio.model`

Pure Kotlin JVM. No Android imports, no I/O, no network. The shared vocabulary
for ingest, ledger, tax, feeds and privacy.

## Locked rules

- **Money/quantity are `BigDecimal`, never `Double`.** `Money` has no Double
  factory; parse from `String` or paise. Final money rounds HALF_UP to paisa
  (scale 2) via `roundedToPaisa()`; unit prices/quantities keep more scale.
- **Unknown cost/date is `null`, never 0 / epoch.** Derived values from unknown
  inputs stay `null` and carry `DataQuality` reasons (`UNKNOWN_COST`, …).
- **Business dates are IST** (`BusinessDates.IST`, Asia/Kolkata) `LocalDate`s.
  `Instant` is only recording/ordering metadata.
- **IDs are `UUID`s.**
- **PAN is never stored raw or logged.** `Person.panMasked` holds only a masked
  display string (`ABC****F` via `PanMasking.mask`, applied at the ingest
  boundary; the raw value is then discarded). `Person` rejects a raw PAN.
  Account identifiers are likewise masked display strings only.
- **Append-only:** events are immutable facts; corrections are `Reversal`
  events, never edits/deletes.

## API surface

| Type | Notes |
|---|---|
| `Money(amount, currency="INR")` | `of(String)`, `ofPaise(Long)`, `+ - *`, `roundedToPaisa()`, `toPaise()`, `formatIndian()` |
| `formatIndianAmount` / `formatIndianCompact` | `₹1,23,456.78`, `₹1.25 Cr`, `₹3.4 L` |
| `BusinessDates` | `IST`, `today()`, `toBusinessDate(Instant)`, `financialYearStart/Label` |
| `Person`, `PanMasking`, `PanScope` | `PanScope.Family` vs `PanScope.PersonScope(personId)`; tax is always per-person |
| `Account`, `AccountType` | DEMAT / MF_FOLIO / BANK / EPF / PPF / NPS / FIXED_DEPOSIT / OTHER |
| `Instrument`, `AssetClass` | MUTUAL_FUND / EQUITY / SGB / EPF / PPF / NPS / FIXED_DEPOSIT / CASH / OTHER; ISIN/schemeCode/symbol |
| `DataQuality`, `QualityState`, `QualityReason` | `COMPLETE/PARTIAL/UNKNOWN/STALE/CONFLICT`; `merge` = worst wins |
| `EventMeta` | id, account/instrument/person, `businessDate?`, `recordedAt`, `dedupKey?` + `occurrenceIndex`, source, quality |
| `LedgerEvent` (sealed) | `Buy`, `Sell`, `Dividend`, `Interest`, `Split`, `Bonus`, `OpeningLot`, `Reversal`, `TransferIn`, `TransferOut`, `Fee` |

Event cost resolution: `Buy.resolvedTotalCost` / `Sell.resolvedProceeds` prefer
the source total, else qty×price ± fees, else `null` (unknown).
`OpeningLot`/`TransferIn` carry nullable `acquiredDate` and cost for
snapshot/transferred holdings.

Dedup identity is `(dedupKey, occurrenceIndex)` — `meta.dedupIdentity`.
Ingest must assign occurrence indices so genuinely identical same-day
transactions (e.g. two SIPs) both survive while re-imports are idempotent.

## Build / test

Kotlin JVM, JUnit 5, JDK 17 toolchain. From the repo root (root
`settings.gradle.kts` must include `:core:model`):

```
./gradlew :core:model:test
```
