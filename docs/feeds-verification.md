# Feeds & fixtures verification — 25 Dec 2026

Live format check for `core/feeds` parsers plus fixture hardening for
`core/ingest`. All requests were one-off, small, and made with an
identifying User-Agent (`Homefolio-dev-verification/0.1`). No personal
data was sent or stored; excerpts below and in test fixtures are public
market data only. NAV/trade date observed: **24 Dec 2026** (25 Dec is a
holiday; files were already serving the 24th).

## Requests made (complete list)

| # | Request | Result |
|---|---------|--------|
| 1 | `GET https://www.amfiindia.com/spages/NAVAll.txt` (Range 0–16383) | 302 → `portal.amfiindia.com/spages/NAVAll.txt` |
| 2 | same, following redirect, Range honoured | 206, 16,384 of 1,542,559 bytes, `text/plain`, ETag + `Last-Modified: Fri, 25 Dec 2026 15:59:33 GMT`, `Accept-Ranges: bytes` |
| 3 | `GET https://api.mfapi.in/mf/125497/latest` | 200, 332 bytes, `application/json` |
| 4 | `GET https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv.zip` (Range 0–2047) | 206, zip, 208,338 bytes total, no cookies needed |
| 5 | same NSE zip, full (the app's actual payload size) | 200, 208,338 bytes |
| — | Yahoo chart | **not requested** (see below) |

## AMFI NAVAll — verified, one parser bug found & fixed

Live layout is the **8-field** one, header verbatim:

```
Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date
```

Sample of the first 210 lines (149 data rows):

- CRLF line endings; blank lines contain a **single space** (`" \r\n"`).
- Headings interleaved: `Open Ended Schemes(Children’s Fund - Childrens' Fund)`
  (note the UTF-8 curly apostrophe), then AMC name, then rows.
- Dates `24-Dec-2026` (`dd-MMM-yyyy`, title-case month) as assumed.
- NAVs ungrouped, mostly 4 decimals, some 3 (`35.332`) and 2.
- Plan is `Direct Plan` / `Regular Plan`; Option wording varies a lot:
  `Growth Option`, `Growth`, `GROWTH`, `IDCW`, `Monthly IDCW`,
  `IDCW (Income Distribution CUM Capital Withdrawal)`, … — stored raw.
- Missing ISIN is `-`; reinvestment ISIN present on IDCW rows.
- **Stale/defunct schemes stay in the file with years-old NAV dates**
  (in the sample: 2015–2025) — and those rows have **empty Plan/Option**,
  not `-`:

  ```
  130947;INF109KA1I84;-;ICICI Prudential Corporate Bond Fund;;;14.9782;24-Apr-2020
  ```

  The parser returned `plan = ""`, violating unknown=null. **Fixed:**
  empty/`-` Plan and Option now map to `null`; a row with an empty scheme
  name is skipped and counted; grouped NAVs (`1,376.4321`) are tolerated;
  category headings are keyed on `Schemes(` instead of any `(` so an AMC
  name containing parentheses is not misread as a category.
- Whole file is ~1.5 MB. It supports Range/ETag, so the app layer can do
  conditional GETs later; the parser does not need it.

Fixture: `core/feeds/src/test/resources/fixtures/amfi-navall-live-2026-12-24.txt`
(verbatim rows incl. CRLF, space-blank lines, the stale empty-plan row).

Not verified: publish time of day, behaviour on a trading-day evening,
whether the legacy 6-field layout ever reappears (parser accepts both).

## mfapi.in — verified, matches parser

`GET /mf/125497/latest` returned exactly the assumed shape (note: scheme
125497 is SBI Small Cap, not the fund named in the older synthetic
fixture — that fixture remains synthetic and is labelled as such by its
fake ISIN):

```json
{"meta":{"fund_house":"SBI Mutual Fund","scheme_type":"Open Ended Schemes",
"scheme_category":"Equity Scheme - Small Cap Fund","scheme_code":125497,
"scheme_name":"SBI SMALL CAP FUND - Direct Plan - Growth",
"isin_growth":"INF200K01T51","isin_div_reinvestment":null},
"data":[{"date":"24-12-2026","nav":"212.19830"}],"status":"SUCCESS"}
```

- `scheme_code` is a JSON number, NAV a string with 5 decimals, dates
  `dd-MM-yyyy`, `status:"SUCCESS"`, `/latest` = same shape, 1-element data.
- Hardening added anyway: empty-string meta fields → `null`; a numeric
  (non-string) NAV is tolerated. `Endpoints.mfApiLatest` +
  `FeedGateway.latestNav` added (same consent/log path as history).

Fixture: `mfapi-latest-live.json` (verbatim payload).

Not verified (deliberately, to stay polite): unknown-scheme behaviour
(404 vs status field), rate limits / fair-use terms, full-history payload
size for old schemes. Check terms before release; the gateway's
rate-limit policy already spaces requests.

## NSE bhavcopy — verified live

The UDiFF zip for 24-Dec-2026 downloaded with a plain identifying
User-Agent, **no cookies or browser headers**. Inside: one CSV named
`BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv`, 3,747 rows, LF endings, no
quoted fields, header **byte-identical to the synthetic fixture header**
(34 columns, same order). `TradDt` is ISO `2026-12-24` on every row.

Findings that matter:

- **Same symbol, multiple series, different closes** — e.g. RELIANCE in
  `BL` (1225.20) and `EQ` (1228.80). Prices must be built from a
  series-filtered list, never all rows keyed by symbol.
  `NseBhavcopyParser.equities()` already does this; now documented why.
- Series present include `EQ` (2,814), `SM`, `BE`, `ST`, `GS`, **`GB`
  (41 Sovereign Gold Bond tranches, e.g. `SGBJUN28`)**, `BZ`, `IV`, …
  Added `sovereignGoldBonds()` (series `GB`) so SGB holdings can be priced
  from the same bulk file.
- Volume is an integer; parser now also tolerates `12345.00`.
- No empty/zero closes in the file; parser still skips those defensively.

Fixture: `nse-bhavcopy-udiff-live-2026-12-24.csv` (header + SGBJUN28 GB
row + both RELIANCE rows, verbatim).

Not verified: holiday-date behaviour (does the archive 404 or re-serve
the previous session? — parser trusts each row's own `TradDt`, so either
is safe), NSE terms for redistribution inside a shipped app.

## Yahoo chart — not live-checked, on purpose

Undocumented endpoint, no official public API, terms-of-service
suitability for a shipped app is unclear. It stays **fallback-only,
off by default, consent-gated** in code. No request was made for this
verification. Before enabling it in a release: confirm ToS position,
treat 429 as a hard stop for the source (rate-limit policy already
backs off), and expect the shape to change without notice. The parser
fixture remains synthetic.

## Ingest fixture hardening (synthetic, no live data)

New fixtures: `cas_edge_cases.txt`, `depository_sgb_corp.txt`,
`broker_reversals.csv`. Behaviour fixed/added:

- **Password-protected marker:** `isPasswordProtectedPdf` scans for the
  `/Encrypt` trailer reference. Unprotected PDFs no longer prompt;
  protected ones prompt before first extraction; a missed marker still
  falls back via `WrongPdfPasswordException`. Extracted text that is a
  "password protected" notice now produces a named warning.
- **Multi-PAN / multi-folio:** MF and depository CAS rows and holdings
  are attributed to the nearest preceding PAN (and DP/Client), with a
  "statement contains N PANs" warning. Generic CSV keeps per-row PAN and
  warns likewise. Raw PANs still never appear in any output (asserted).
- **SIP instalments:** `SIP Purchase - Instalment 1`,
  `Systematic Investment`, … parse as PURCHASE; identical SIP row twice
  in one CAS is a batch duplicate.
- **Switch in/out pair** with parenthesised switch-out amounts.
- **IDCW:** payout → DIVIDEND with quantity `null` (0.000 units printed);
  reinvestment → PURCHASE (units credited at NAV, rawType preserved);
  `TDS on IDCW` → CHARGE, checked before the IDCW rule.
- **Bonus/split corporate actions:** MF bonus units and depository
  bonus/split credits → CORPORATE_ACTION (specific action wording now
  beats generic Credit/Debit in depository rows; SGB interest credit →
  INTEREST with amount, dividend credit → DIVIDEND with amount).
- **SGB tranches:** depository holdings numbers are now the *trailing*
  numeric tokens, so `2.5% GOLDBONDS 2028 SR III 10 12440.61 …` yields
  quantity 10 g, not 2.5 or 2028 (this was a real bug). Distinct tranche
  ISINs stay distinct holdings.
- **Duplicate re-import:** re-importing the same CAS classifies every row
  Duplicate and produces an empty commit plan; overlapping-period import
  classifies only the overlap as duplicate.
- **Broker CSV:** quoted commas in names, Indian grouping
  (`"1,23,456.00"`), and **negative/reversal rows** in all five parsers:
  negative quantity/amount or reversal wording flips the type to its
  opposite leg exactly once, stores positive magnitudes, preserves
  rawType, and warns for review. A bare `Reversal` with no base type
  stays unclassified rather than guessing direction.

## Tests

18 new tests (`LiveFormatTest` 6, `EdgeCasesTest` 12). Gradle/JUnit jars
were not available and VM RAM was tight, so tests were run ad hoc:
main sources compiled with the Kotlin 2.0.21 embeddable compiler at
`-Xmx256m`, test sources compiled against minimal JUnit/kotlin.test
stubs in `/tmp` (real assertions), and every `@Test` method executed
reflectively: **76 passed, 0 failed** across feeds + ingest.
`XlsxTest` (4 tests, untouched code) was excluded from that run because
it accesses an `internal` function, which needs Gradle's friend-module
setup. Re-run the real Gradle test task when the toolchain allows.

## Remaining format risks

1. **Real CAS PDFs** (CAMS/KFintech/MFCentral/NSDL/CDSL) still unverified
   against extracted text from actual statements — layouts, column order
   in extracted text, and summary-vs-detailed variants may differ.
   Confidence scores + review warnings are the mitigation; get sample
   statements (own/family, consent) before release.
2. **Broker export headers** (Groww/Kuvera/Upstox especially) are assumed;
   alias lists absorb spelling changes but a renamed column becomes
   null + warning, not a failure. Verify against real exports.
3. **mfapi.in terms/rate limits** and unknown-scheme behaviour unverified.
4. **AMFI publish timing** and 6-field layout reappearance unverified
   (both layouts parse; staleness policy covers old NAV dates).
5. **NSE holiday behaviour + redistribution terms** unverified; row-date
   trust makes the parser safe either way.
6. **Yahoo ToS** unresolved — keep off by default until decided.
7. IDCW reinvestment as PURCHASE and reversal-row type flipping are
   *semantic choices* encoded in the parsers; tax/ledger code should
   confirm they match its lot accounting (rawType is preserved).
