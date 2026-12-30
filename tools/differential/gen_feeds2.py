#!/usr/bin/env python3
"""Differential fixtures: feeds round 2 (CA/dividends/fund-costs/FX/
historical/US/benchmark/MF-matching/NPS/equity-metadata) vs oracle.

Oracle (READ-ONLY): ~/workspace/analysis/chavanni @ 82c60bf, pure
functions invoked directly on synthetic inputs. No real holdings,
never ~/workspace/chavanni-run/.

Run: ~/workspace/analysis/chavanni/.venv/bin/python tools/differential/gen_feeds2.py
Outputs: core/feeds/src/test/resources/differential/feeds2/manifest.json
Kotlin side: DifferentialFeeds2Test (inputs embedded there must match
the cases below; manifest carries oracle outputs only).
"""
from __future__ import annotations

import io
import json
import os
import subprocess
import sys
import zipfile
from datetime import date, datetime, timezone
from decimal import Decimal
from pathlib import Path

ORACLE_COMMIT = "82c60bf"
HOMEFOLIO = Path(__file__).resolve().parents[2]
OUT = HOMEFOLIO / "core/feeds/src/test/resources/differential/feeds2"


def load_oracle():
    oracle = Path(os.environ.get(
        "CHAVANNI_ORACLE", str(Path.home() / "workspace/analysis/chavanni")))
    if not (oracle / "src/chavanni/core/feeds/corporate_actions_nse.py").exists():
        sys.exit(f"oracle checkout not found at {oracle}")
    head = subprocess.run(
        ["git", "-C", str(oracle), "rev-parse", "--short", "HEAD"],
        capture_output=True, text=True, timeout=10).stdout.strip()
    if head and not head.startswith(ORACLE_COMMIT) and \
            os.environ.get("CHAVANNI_ORACLE_ALLOW_OTHER_COMMIT") != "1":
        sys.exit(f"oracle at {oracle} is {head}, expected {ORACLE_COMMIT}")
    sys.path.insert(0, str(oracle / "src"))


def dec(v):
    return None if v is None else format(v, "f")


def main():
    load_oracle()
    from chavanni.core.feeds import corporate_actions_nse as ca
    from chavanni.core.feeds import dividend_announcements as dv
    from chavanni.core.feeds import equity_metadata as em
    from chavanni.core.feeds import fund_costs as fc
    from chavanni.core.feeds import historical_equity as he
    from chavanni.core.feeds import historical_mf as hm
    from chavanni.core.feeds import mf_portfolios as mp
    from chavanni.core.feeds import nps as nps_feed
    from chavanni.core.feeds.benchmark import _parse_benchmark_payload
    from chavanni.core.feeds.ca_ratios import parse_nse_purpose
    from chavanni.core import fx

    cases = {}

    # --- corporate actions bc csv ---
    bc = (
        "SYMBOL,SERIES,EX_DT,RECORD_DT,PURPOSE\n"
        "ACME,EQ,10/01/2026,10/01/2026,BONUS 1:1\n"
        "ACME,BE,10/01/2026,10/01/2026,BONUS 1:1\n"
        "BETA,EQ,12-Jan-2026,-,FV SPLT FRM RS 10 TO RE 1\n"
        "GAMMA,EQ,2026-01-15,2026-01-15,INTDIV - RS 3 PER SH\n"
        "DELTA,EQ,-,20-01-2026,DEMERGER\n"
        "EPS,EQ,22/01/2026,22/01/2026,RIGHTS 1:4/AGM\n"
        "ZETA,BL,22/01/2026,22/01/2026,BONUS 2:1\n"
        "ETA,EQ,23/01/2026,23/01/2026,CNSLDATNRE1 TO RS10\n"
        "THETA,EQ,-,-,BONUS 1:2\n"
        "IOTA,EQ,24/01/2026,24/01/2026,DIV/SPDV - RS 2 & 1\n"
    )
    rows = ca.parse_nse_bc_csv(bc, trade_date=date(2026, 1, 5))
    cases["bc_structural"] = [{
        "symbol": r.symbol, "series": r.series,
        "ex_date": r.ex_date.isoformat(),
        "record_date": r.record_date.isoformat() if r.record_date else None,
        "purpose": r.raw_purpose, "category": r.event_category,
        "from_record": r.ex_date_from_record_date,
    } for r in rows]
    divs, note = ca.parse_nse_dividends(bc)
    cases["bc_dividends"] = {
        "rows": [{"symbol": r.symbol,
                  "ex_date": r.ex_date.isoformat() if r.ex_date else None,
                  "record_date": r.record_date.isoformat() if r.record_date else None,
                  "purpose": r.raw_purpose} for r in divs],
        "note": note,
    }
    purposes = [
        "BONUS 1:1", "FV SPLT FRM RS 10 TO RE 1", "CNSLDATNRE1 TO RS10",
        "FACE VALUE SPLIT (SUB-DIVISION) FROM RS 5 TO RS 1/BONUS 3:2",
        "CONSOLIDATION FROM RS 1 TO RS 10", "BONUS 2:2", "DEMERGER",
        "SPLIT", "BONUS",
    ]
    cases["classify"] = {p: ca.classify_nse_purpose(p) for p in purposes}
    cases["routine"] = {p: ca._is_purely_routine_purpose(p) for p in purposes + [
        "INTDIV - RS 3 PER SH", "AGM", "DIV 50%", "BUYBACK/INTDIV RS 1",
        "INTDIV RS 1/BONUS 1:1", ""]}
    cases["parse_purpose"] = {}
    for p in purposes:
        cat = ca.classify_nse_purpose(p)
        parsed = parse_nse_purpose(p, event_category=cat)
        cases["parse_purpose"][p] = {
            "category": cat, "split": parsed.split_ratio,
            "bonus": parsed.bonus_ratio, "unparseable": parsed.unparseable,
        }
    div_purposes = [
        "INTDIV - RS 3 PER SH", "DIV/SPDV RS 8.35/RS 3.35",
        "INTDIV- RS 9 SPLDV RS 18", "DIV 50%", "FINAL DIVIDEND RS 2.50/-",
        "BONUS 1:1/INTDIV RS 2", "INTDV RS 0", "SPDV-1.50",
    ]
    cases["dividend_amounts"] = {p: {
        "is_dividend": dv.is_dividend_purpose(p),
        "per_share": dec(dv.dividend_per_share(p)),
        "all_interim": dv.all_interim(p),
    } for p in div_purposes}

    # --- fund costs ---
    fc_csv = (
        "scheme_code,isin,isin2,ter_date,ter_regular,ter_direct,source,"
        "is_active,ssd_exit_load,ssd_doc_date,ssd_withheld_fields\n"
        "100001,inf000a01001,,2026-12-01,1.50,0.50,MF,true,"
        "\"1% if redeemed within 1 year\",2026-09-01 13:54:38,\n"
        "100002,INF000A01002,INF000A01003,2027-01-01,11,abc,MF,false,"
        "secret,2026-09-01,reason:exit_load\n"
        "100003,,,,,,SIF,true,x,2026-09-01,\n"
        "100004,INF000A01004,,2026-12-01,1e-1,0.25,MF,TRUE,,bad,\n"
    )
    fc_rows = fc._parse(io.StringIO(fc_csv), date(2026, 12, 30))
    cases["fund_costs"] = [list(r) for r in fc_rows]

    # --- FX ---
    fx_csv = (
        "DATE,TT BUY,PDF FILE\n"
        "2026-12-24 10:00:00,89.10,https://github.com/sahilgupta/x/a.pdf\n"
        "2026-12-24 15:00:00,89.25,https://evil.example/a.pdf\n"
        "2026-12-25,0,\n"
        "2026-12-26,89.40,\n"
    )
    parsed_fx = fx.parse_sbi_usd_csv(fx_csv, max_date=date(2026, 12, 30))
    cases["fx_parse"] = {d.isoformat(): [dec(r), ref]
                         for d, (r, ref) in parsed_fx.items()}
    store = fx.FxRateStore(
        quote="INR",
        manual={"USD": {date(2026, 12, 20): (Decimal("88.00"), None)}},
        sbi={"USD": parsed_fx},
        bundled={"USD": {date(2026, 12, 19): (Decimal("87.50"), None)}},
    )
    cases["fx_lookup"] = {}
    for label, fn in [
        ("exact", lambda: store.lookup("USD", date(2026, 12, 26))),
        ("carry", lambda: store.lookup("USD", date(2026, 12, 29))),
        ("manual_older_vs_sbi_newer", lambda: store.lookup("USD", date(2026, 12, 24))),
        ("too_far", lambda: store.lookup("USD", date(2027, 1, 10))),
        ("identity", lambda: store.lookup("INR", date(2026, 12, 26))),
        ("tax_outside_span", lambda: store.tax_lookup("USD", date(2026, 12, 21))),
    ]:
        hit = fn()
        cases["fx_lookup"][label] = None if hit is None else {
            "as_of": hit.as_of.isoformat(), "rate": dec(hit.rate),
            "source": hit.source, "carried": hit.carried_back_days,
        }

    # --- historical mf / benchmark ---
    mfapi = {"data": [
        {"date": "24-12-2026", "nav": "212.19830"},
        {"date": "bad", "nav": "1"},
        {"date": "23-12-2026", "nav": "-5"},
        {"date": "22-12-2026", "nav": "210"},
        {"date": "21-12-2026"},
        "junk",
    ]}
    cases["mfapi_rows"] = [[d, dec(v)] for d, v in hm.parse_mfapi_nav_rows(mfapi)]
    cases["benchmark_mfapi"] = _parse_benchmark_payload(mfapi)
    yahoo = {"chart": {"result": [{
        "timestamp": [1766534400, 1766620800, 1766707200],
        "indicators": {"quote": [{"close": [25000.126, None, 25100.0]}]},
    }]}}
    cases["benchmark_yahoo"] = _parse_benchmark_payload(yahoo)

    # --- Yahoo US ---
    cases["us_symbol"] = {t: he.yahoo_us_symbol(t) for t in
                          ["BRK.B", "BRK B", "BRK/B", "AAPL", "..A", "/A", "BRK..B", ""]}
    us_payload = {"chart": {"result": [{
        "meta": {"currency": "USD", "exchangeTimezoneName": "America/New_York",
                 "currentTradingPeriod": {"regular": {
                     "start": 1766759400, "end": 1766782800}}},
        "timestamp": [1766419200, 1766505600, 1766592000, 1766678400],
        "indicators": {"quote": [{"close": [100.0, None, 101.23456, 102.0]}]},
        "events": {"splits": {"1": {"date": 1766678400, "numerator": 2,
                                     "denominator": 1}}},
    }]}}
    closes, splits, err = he._parse_yahoo_us_chart(
        us_payload, {}, now_utc=datetime(2026, 12, 30, tzinfo=timezone.utc))
    cases["us_chart"] = {
        "closes": [[d.isoformat(), dec(p), dec(pc)] for d, p, pc in closes],
        "splits": {d.isoformat(): f for d, f in splits.items()},
        "error": err,
    }

    # --- MF portfolio matching ---
    names = [
        "Acme Bluechip Fund - Direct Plan - Growth",
        "IB01-Acme Large Cap Fund (erstwhile Bluechip Fund)",
        "Acme Flexi Cap Fund - Regular Plan - IDCW Payout",
        "PPFAS Long Term Value Fund",
    ]
    cases["scheme_words"] = {n: mp._scheme_words(n) for n in names}
    cases["scheme_norm"] = {n: list(mp._normalize_scheme_name(n)) for n in names}
    cases["normalize_month"] = {m: mp._normalize_month(m) for m in
                                ["2026-09", "2026-09-30", "202609", "202613", "x"]}

    # --- NPS mixed dates ---
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("NAV_File_24122026.out",
                   "12/24/2026,PFM001,Acme Pension,SM001001,Acme Scheme E Tier I,45.1234\n"
                   "12/22/2026,PFM002,Beta Pension,SM002001,Beta Scheme C Tier I,30.5000\n"
                   "12/24/2026,PFM001,Acme Pension,SM001001,Acme Scheme E Tier I,45.1234\n")
    nps_rows = nps_feed.parse_nps_nav_zip(
        buf.getvalue(), expected_date=date(2026, 12, 24), today=date(2026, 12, 28))
    cases["nps_mixed"] = [{
        "date": r.nav_date.isoformat(), "pfm": r.pfm_id,
        "code": r.scheme_code, "nav": dec(r.nav),
    } for r in nps_rows]

    # --- equity metadata ---
    eq_csv = (
        "Company Name,Industry,Symbol,Series,ISIN Code\n"
        "\"Acme, Ltd\",Financial Services,ACME,EQ,INE000A01001\n"
        "Beta Ltd,,BETA,EQ,\n"
        ",, ,EQ,\n"
    )
    cases["equity_metadata"] = em.parse_nse_index_csv(eq_csv)
    cases["etf_classify"] = {
        n: list(em.classify_etf_metadata(n)) for n in
        ["Nifty Bank ETF", "Nasdaq 100 ETF", "Midcap 150 ETF", "Gold ETF"]}

    OUT.mkdir(parents=True, exist_ok=True)
    manifest = {"oracle_commit": ORACLE_COMMIT, "cases": cases}
    (OUT / "manifest.json").write_text(
        json.dumps(manifest, indent=1, sort_keys=True) + "\n")
    print(f"wrote {OUT / 'manifest.json'} ({len(cases)} case groups)")


if __name__ == "__main__":
    main()
