# Data-source URL audit — Chavanni v0.7.0 (82c60bf) vs Homefolio v0.7.0/vc30

31 Dec 2026. Every outbound URL in Chavanni `src/chavanni/**/*.py`
vs Homefolio `core/**` + `app/src/main/**` Kotlin.

| Source | Chavanni URL | Homefolio status |
|---|---|---|
| AMFI NAVAll | portal.amfiindia.com/spages/NAVAll.txt | Same |
| mfapi.in scheme history | api.mfapi.in/mf/{scheme_code} | Same (+ /latest) |
| Tigzig scheme details | api.tigzig.com/mf/v1/download/scheme_details_latest.csv.gz | Same |
| captn3m0 historical MF NAV | api.github.com/repos/captn3m0/historical-mf-data/releases/latest → funds.db.zst (384,011,766 B, v2026.12.31) | **New in v30**: bulk pipeline, streaming zstd, held-only extract, source `historical_mf_db`. Repo states no licence — credited in guide, direct download only, not redistributed |
| captn3m0 MF disclosures | api.github.com/repos/captn3m0/india-mutual-funds-info/releases/latest → portfolio.db.zst (245,817,056 B, v2026.12.26, MIT) | **New in v30**: bulk pipeline → `mf_portfolio_holdings` + ISIN registry, look-through fed |
| NSE bhavcopy (CM) | nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_{ymd}_F_0000.csv.zip | Same |
| NSE PR zip (corp actions) | nsearchives.nseindia.com/archives/equities/bhavcopy/pr/PR{dmy}.zip | Same |
| NSE historical EQUITIES | nsearchives.nseindia.com/content/historical/EQUITIES/{y}/{mon}/cm{d}{mon}{y}bhav.csv.zip | Not wired — gap-fill uses CM bhavcopy + Yahoo; flagged divergence |
| NSE index constituents | nsearchives.nseindia.com/content/indices/{file} | Same |
| niftyindices fallback | www.niftyindices.com/IndexConstituent/{file} | **New in v30**: fallback after NSE archive failure, Chavanni order/headers |
| BSE bhavcopy | www.bseindia.com/download/BhavCopy/Equity/BhavCopy_BSE_CM_0_0_0_{ymd}_F_0000.CSV | Same |
| NPS NAV | www.npscra.proteantech.in/download/NAV_File_{date}.zip | Same |
| Yahoo chart | query1.finance.yahoo.com/v8/finance/chart/{symbol} (+ %5ENSEI benchmark) | Same |
| SBI FX (sahilgupta) | raw.githubusercontent.com/sahilgupta/sbi-fx-ratekeeper/main/ | Same |

## Deliberate divergences (not data sources for the phone)

- Telegram bot / ntfy.sh alert webhooks — server notifications; not ported.
- GitHub update check (`api.github.com/repos/{GITHUB_REPO}/releases/latest`,
  release-tag links) — server self-update; not ported.
- Connected apps / MCP / plugins / passkeys / sessions — server concepts;
  Chavanni DB copy skips those tables by name, never reads them.
- localhost/hostname URLs — web server binding; n/a.
- casparser-isin bundled DB (31-Jan-2018 FMV seeding + AMFI-code lookup
  offline) — Python package data, not a URL; Homefolio flags FMV seeding
  as a remaining gap, AMFI codes now resolve via captn3m0 registry/AMFI.

## ISIN recognition order (v30)

india-mutual-funds-info registry → AMFI NAVAll → NSE bhavcopy →
BSE bhavcopy → index constituents (niftyindices fallback), field-level
merge, fill-only backfill of stored instruments after every bulk sync
and price refresh; truly unknown ISINs stay needs-review.
