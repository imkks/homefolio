# core/feeds — public price feeds, consent-gated

Pure Kotlin/JVM (`com.homefolio.feeds`), no Android, no Homefolio server.
Prices are `BigDecimal` end to end. Transport is injected (`Fetcher`), so
this module opens no sockets and tests use fakes + fixture payloads only.

## Privacy invariants (enforced in code, not just documented)

- **Consent before first network**: `FeedConsent.canFetch` is false for every
  source until the user grants consent; `FeedGateway` throws
  `ConsentRequiredException` without calling the fetcher.
- **Per-source toggles**: each `FeedSource` can be turned off individually.
  Yahoo (undocumented fallback) is off by default even after consent.
- **"What left this phone" log**: every attempt — including blocked ones —
  records timestamp, source, purpose, response bytes, outcome, and the exact
  identifiers sent. Identifiers are a sealed type (`NoneBulk` /
  `SchemeCode` / `Symbol`), so a PAN, holding or amount cannot be
  represented in a request or a log entry. PAN-shaped symbols are rejected.
- **No analytics**, no account, no identifiers beyond scheme codes/symbols.
- **Rate-limit/backoff**: `RateLimitPolicy` (2s spacing per source, exp.
  backoff capped at 5 min, honours Retry-After, retries only 429/5xx/network).

## JSON choice

Hand-rolled `MiniJson` instead of kotlinx-serialization: dependency-light
(Kotlin stdlib + JDK only), numbers parse straight to `BigDecimal` from
source text (no `Double` anywhere near a price). Trade-off: no streaming;
payloads here are bounded (one scheme history / one symbol chart).

## Endpoints — formats researched 25 Dec 2026, live-verified same day

AMFI, mfapi.in and NSE were live-checked on 25 Dec 2026 (NAV/trade date
24 Dec 2026) with a handful of small requests; Yahoo was deliberately not
requested (undocumented, ToS unclear). Full record, excerpts and remaining
risks: `docs/feeds-verification.md`. Live-format fixtures sit next to the
synthetic ones in `src/test/resources/fixtures/` (`*-live-*`).

### AMFI NAVAll.txt — `GET https://portal.amfiindia.com/spages/NAVAll.txt`
Semicolon-delimited bulk file, heading lines (category, fund house)
interleaved with data rows; missing ISIN is `-`; dates `DD-MMM-YYYY`.
**Two layouts exist**: legacy 6 fields (`Code;ISIN;ISIN;Name;NAV;Date`) and
current 8 fields (adds `Plan;Option` before NAV). Parser keys off the header
line and accepts both. Stale/defunct schemes keep old NAV dates in the file;
`PriceCache` never lets an older as-of overwrite a newer one.
Sources: https://github.com/satwikbasu/indian-market-data-endpoints/blob/HEAD/endpoints/amfi-navall.md ·
https://fin.ejiapi.com/guides/amfi-nav-data · https://univest.in/blogs/amfi-nav

### mfapi.in — `GET https://api.mfapi.in/mf/{scheme_code}` (`?startDate=&endDate=` ISO)
`{meta:{fund_house,scheme_type,scheme_category,scheme_code,scheme_name,
isin_growth,isin_div_reinvestment}, data:[{date:"DD-MM-YYYY", nav:"45.12300"}],
status:"SUCCESS"}`. NAV is a string; newest first. `/latest` variant exists.
Sources: https://swastik.codes/marketplace/mfapi/indian-mutual-fund/docs/ ·
https://bytetools.bytevancer.com/public-apis/finance/mfapi-india ·
https://github.com/modbender/skill-library-mcp/blob/HEAD/data/mfapi/SKILL.md

### NSE bhavcopy — `GET https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_YYYYMMDD_F_0000.csv.zip`
UDiFF format since Jul 2024 (zip of one CSV; `TradDt` ISO date, `TckrSymb`,
`SctySrs`, `ClsPric`, …). Parser is header-driven and also accepts the legacy
`cm…bhav` layout (`SYMBOL,SERIES,OPEN,…,CLOSE,TIMESTAMP`) and the full
bhavdata layout (`SYMBOL,SERIES,DATE1,…,CLOSE_PRICE`). Trust each row's own
date, never the file name — a holiday request may re-serve the previous
session. Only `EQ` series is normal equity (`equities()` helper).
Sources: https://theprimetrader.com/articles/bhavcopy ·
https://www.nsehistoricaldata.co.in/guides/verify-nse-data-yourself ·
https://bharathshiksha.com/articles/122-bhavcopy-every-field-explained

### Yahoo chart (fallback, undocumented) — `GET https://query1.finance.yahoo.com/v8/finance/chart/{SYMBOL}?range=1mo&interval=1d`
`chart.result[0]`: parallel `timestamp[]` + `indicators.quote[0].close[]`
(nulls on non-trading days), optional `indicators.adjclose[0].adjclose[]`,
`meta` with `symbol/currency/exchangeTimezoneName`; `chart.error` non-null
on failure. Indian listings need `.NS`/`.BO` suffix. Yahoo has no official
public API (discontinued 2017); endpoint can change/rate-limit without
notice — hence fallback-only, opt-in, never the primary source.
Sources: https://finexly.com/blog/yahoo-finance-api-exchange-rates-alternatives ·
https://raw.githubusercontent.com/tvtrvn/historical-trade-sim/main/backend/app/services/marketdata/yahoo.py ·
https://github.com/cibis/agentyard/blob/HEAD/skills/yahoo-finance/SKILL.md

## Verified live 25 Dec 2026 / still unverified

Verified: AMFI serves the 8-field layout from `portal.amfiindia.com`
(www host 302-redirects there), CRLF, stale rows with empty Plan/Option;
mfapi `/latest` shape matches history; NSE UDiFF zip downloads without
cookies and its header matches the fixture byte-for-byte, same symbol can
appear in several series (filter by series), SGBs trade in series `GB`.

Still unverified: AMFI publish time; mfapi rate limits/terms and
unknown-scheme behaviour; NSE holiday behaviour and redistribution terms;
Yahoo ToS suitability and 429 behaviour (keep fallback-only, off by
default, identifying UA, 429 = hard stop). See `docs/feeds-verification.md`.

## Known divergences from the Chavanni oracle (@82c60bf)

Deliberate, pinned by tests (`PricesCritiqueFixTest`) — not silent
drift, and not to be "fixed" towards the oracle without a decision:

- **BSE empty ISIN: row dropped, oracle crashes.** A BSE row whose
  ISIN is empty, whitespace-only or missing (short row) is skipped
  and counted. The oracle crashes the whole parse on it
  (`clean_isin("")` → `None`, `valid_isin_format(None)` raises
  `TypeError`); replicating that would lose every other row's price
  to one blank ISIN. Fixture:
  `src/test/resources/differential/prices/bse_empty_isin_known_divergence.input.csv`
  (deliberately not a manifest case — the oracle produces no rows).
- **NSE zip cap 32 MiB, oracle 150 MiB.** `MAX_UNCOMPRESSED_BYTES`
  stays 32 MiB for phone memory: the decompressed CSV is held as
  bytes + decoded `String` + record lists, so the oracle's 150 MiB
  (`MAX_ZIP_UNCOMPRESSED`) is an OOM/zip-bomb risk on device; the
  live CSV is well under 1 MB. The cap applies to the entry actually
  opened (first `.csv` name, last duplicate with that name — that
  part matches the oracle). The oracle's extra pre-check of the
  first entry's declared `file_size` against 150 MiB is not
  replicated, so a crafted zip whose first duplicate exceeds
  150 MiB while its last duplicate is small parses here and raises
  there.

Everything else in the price parsers aims at exact oracle match,
including the unglamorous edges: BSE basic ISO week dates
(`2026W524`), AMFI Python `splitlines()` boundaries (`\f`, `\v`,
U+2028, U+0085, …), the Python `strip()` whitespace set (incl.
U+0085/U+00A0) in NSE/BSE fields and the BSE HTML sniff, duplicate
`.csv` zip entries (last wins), and the Python csv field-size limit
(a parsed field over 131072 chars fails the whole parse).

## Layout

- `FeedSource.kt` — source enum + consent/toggle model
- `RequestLog.kt` — sealed sent-identifiers + "what left this phone" log
- `PriceCache.kt` — `PricePoint`, staleness policy, no-regress cache
- `MiniJson.kt` — dependency-light JSON → `BigDecimal`
- `Parsers.kt` — AMFI / mfapi / NSE (CSV+zip) / Yahoo parsers
- `BseBhavcopy.kt` — BSE UDiFF bhavcopy parser + HTML soft-404 sniff
- `Clients.kt` — `Fetcher`, endpoint builders, consent-gating `FeedGateway`
- `RateLimit.kt` — spacing + backoff policy model
