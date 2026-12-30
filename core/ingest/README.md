# Homefolio ingest (`core/ingest`)

Pure Kotlin/JVM module, package `com.homefolio.ingest`. No Android, no
network, no third-party runtime dependencies (JDK + Kotlin stdlib only).
It turns broker/registrar files into a reviewable import preview; it never
writes to a ledger itself.

## Locked conventions

- Money, quantity and price are `BigDecimal`. Never `Double`.
- **Unknown is `null`** — never `0`, never `""`, never a sentinel date.
  E.g. a Zerodha tradebook has no charges column, so `charges = null`.
- **PAN is masked at parse time** (`ABCDE1234F` → `XXXXX1234F`) and a raw
  PAN is never stored in any model, warning, raw-field map or file name.
  Use `sanitizeFileName(...)` for picked-file names; CAS file names often
  embed the PAN. This module does no logging.
- Account/folio/DP-client references are masked to their last 4 characters.
- Flow: **preview → review → commit → undo**
  (`buildPreview` → user resolves → `buildCommitPlan` → app executes in one
  DB transaction and persists `undoTokenFor(...)` → `buildUndoPlan`).
- Quantity/amount are positive magnitudes; direction is in `TxType`.
- All test fixtures are synthetic (fake PAN pattern, fake MF ISINs).

## Pipeline

`ParseResult` (parser output) → `buildPreview(result, fileName, existing)`
classifies each row **New / Duplicate / Conflict** against ledger rows and
against earlier rows in the same file:

1. Same source + external id: identical → Duplicate, differing → Conflict.
2. Identical content fingerprint (SHA-256, BigDecimal-scale-insensitive)
   → Duplicate.
3. Same instrument + date + type + quantity with amount/price equal
   within tolerance → Duplicate, even across sources (same purchase in
   a broker export and a CAS). Different folio/account/PAN → not a
   duplicate. Matching is occurrence-aware: an extra copy beyond the
   ledger count is New.
4. Same instrument + date + type + quantity, price/amount differs beyond
   tolerance (default ₹0.01 / 0.000001 units) → Conflict.
5. Same instrument + date + type + amount, quantity differs → Conflict.

Conflicts are never auto-imported. `CommitOptions` carries per-row
resolutions (`SKIP` default, `IMPORT_AS_NEW`, `REPLACE_EXISTING`),
excluded rows, and an explicit `includeDuplicates` override.
`CommitPlan.replacedSnapshots` must be persisted with the commit.

Undo: `UndoStrategy.DELETE_AND_RESTORE` (delete inserted ids, restore
replaced snapshots) or `APPEND_REVERSALS` (opposite-leg transactions with
`undo:<commitId>:…` external ids; dividends/interest/charges have no
automatic reversal and are reported as warnings).

## CSV

`CsvParser` is strict RFC-4180-core: quoted fields, `""` escapes, embedded
commas/newlines, CRLF/LF/CR, BOM-aware UTF-8/UTF-16 decoding with a
Windows-1252 fallback (warned), comma/tab/semicolon delimiter detection,
unterminated/stray quotes and NUL bytes are hard errors, ragged rows are
errors in strict mode or padded-with-warning otherwise, size/row/field
caps. Title/preamble lines above the header are detected and skipped with
a PAN-sanitised warning. Header matching is tolerant: case, spaces,
underscores and punctuation are ignored and each field has several aliases.

`TabularParsers.parseCsv(bytes, forced = null)` auto-detects the format
from headers; pass `forced` when the user picks the source in review
(Groww/Kuvera/generic headers overlap, so detection there is a hint, not
proof — confidence is capped accordingly).

## Assumed broker formats (uncertainties)

These are the layouts the parsers target. Platforms change exports; the
alias lists absorb spelling changes, and unrecognised/missing cells become
`null` + warnings rather than failing the file. **Verify against real
exports before release** — no real user files were used here.

- **Zerodha tradebook** (`ZerodhaTradebookParser`): `symbol, isin,
  trade_date, exchange, segment, series, trade_type, auction, quantity,
  price, trade_id, order_id, order_execution_time` (+ optional F&O
  expiry/strike/option columns, kept in notes). Amount = quantity × price.
  Charges/taxes are absent → `null`. P&L and holdings exports are *not*
  this format and are not parsed yet.
- **Groww** (`GrowwParser`): two shapes, chosen by headers.
  Stocks order history (real columns, cross-checked against the
  Chavanni recipe): `Stock name, Symbol, ISIN, Type, Quantity, Value,
  Exchange, Exchange Order Id, Execution date and time, Order status`
  (no Price column; amount = Value). Mutual funds: `Scheme Name, Folio
  Number, ISIN, Transaction Type, Amount, NAV, Units, Date, Status`.
  Cancelled/rejected/failed/pending/open rows are skipped and counted;
  partially-executed rows import.
  *Uncertainty: Groww MF export column names vary by app version/section.*
- **Kuvera** (`KuveraParser`): real MF trades columns `Date, Folio
  Number, Name of the Fund, ISIN, Order, Units, NAV, Amount (INR)`
  (buy/sell wording in `Order`), plus tolerant aliases.
- **Upstox** (`UpstoxParser`): real equity tradebook columns
  `Trade Date, Trade Time, Scrip Name, ISIN, Exchange, Segment, Side,
  Quantity, Price, Trade Value, Trade Num`, plus tolerant aliases for
  order-history variants. Non-executed rows skipped.
- **Generic Homefolio/Chavanni CSV** (`GenericCsvParser`): canonical
  columns `date, type, symbol, isin, name, quantity, price, amount,
  charges, currency, folio, account, external_id, settlement_date, notes,
  pan` with aliases (ticker, qty/units/shares, nav/rate, …), including
  the Chavanni universal shape (`account,pan,kind,isin,ticker,name,
  event_type,trade_date,quantity,price,amount,fees`). This is the
  interchange format Homefolio itself should export. A `pan` column is
  masked immediately. Currency is `null` unless stated (Indian broker
  formats above imply `INR`).

Dates: ISO first, then day-first numeric (`dd-MM-yyyy`, `dd/MM/yyyy`),
`dd-MMM-yyyy`, `dd MMM yyyy`; trailing times ignored. US `MM/dd/yyyy` is
deliberately not guessed. Numbers tolerate Indian grouping
(`1,23,456.78`), ₹/Rs./INR, and accounting parentheses. Negative
quantity/amount or reversal wording flips a row to its opposite leg
exactly once (positive magnitudes, rawType preserved, review warning);
a bare "Reversal" with no base type stays unclassified.

## CAS (PDF statements)

PDFs are not parsed here. The Android app injects:

- `PdfTextExtractor` — PdfBox-Android implementation later. Must throw
  `WrongPdfPasswordException` for a wrong/missing password.
- `PasswordProvider` — Android Keystore-backed later. `CasImportService`
  asks once, re-prompts once on a wrong password, wipes the `CharArray`
  afterwards, and only ever passes a PAN-sanitised hint.

Text parsers are best-effort with per-record `confidence` + `warnings`;
review must surface low-confidence rows:

- **CAMS / KFintech / MFCentral detailed CAS** (`MutualFundCasParser`):
  registrar from header keywords; folio headers, scheme line carrying the
  ISIN, opening/closing unit balances, rows `date description amount
  units NAV [balance]` (redemptions parenthesised), NAV + valuation lines
  → holdings. Summary CAS (no transaction rows) yields holdings only at
  best; a warning says so when nothing is recognised. Multi-PAN statements
  attribute each block to the nearest preceding PAN (with a warning);
  IDCW payout → DIVIDEND (quantity null), IDCW reinvestment → PURCHASE,
  TDS → type=null review copy (tax credit, never a committable
  CHARGE), bonus units → CORPORATE_ACTION.
- **NSDL / CDSL CAS** (`DepositoryCasParser`): DP/Client ids (masked),
  holdings rows `ISIN name quantity price value`, transaction rows with
  date + ISIN + credit/debit. Layouts vary widely; confidence is capped
  and every transaction row warns to verify columns.

## XLSX

`SpreadsheetReader` interface + `ZipXmlXlsxReader`: minimal pure-JVM
ZIP/XML reader (shared/inline strings, numbers, booleans, multiple
sheets, Excel serial dates via `styles.xml`, cached formula values).
XXE-hardened XML, capped entries/sizes. Legacy `.xls` is rejected.
`XlsxImport.parse` picks the sheet/header row that best matches a known
broker format and delegates to the tabular parsers.

## Tests

JUnit 5, synthetic fixtures in `src/test/resources/fixtures/` (broker
CSVs, CAS text for CAMS/KFintech/MFCentral/NSDL/CDSL, a generated XLSX,
quoted-CSV). Covers each parser, CSV strictness/encoding, PAN masking
(including "raw PAN appears nowhere in output"), dedup/conflict rules,
commit resolutions, both undo strategies, password re-prompt + wiping,
and XLSX serial dates.

Standalone: `gradle test` in this directory (JDK 17). In the Android
build, include it as a Kotlin/JVM module; `settings.gradle.kts` here only
exists for standalone verification.
