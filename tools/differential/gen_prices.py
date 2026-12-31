#!/usr/bin/env python3
"""Differential price-feed fixtures: Homefolio parsers vs the Chavanni oracle.

Area 4 (prices) of the Homefolio<->Chavanni differential accuracy harness.

Oracle (READ-ONLY): ~/workspace/analysis/chavanni @ 82c60bf, parsers invoked
directly on synthetic text:
  - chavanni.core.feeds.amfi.parse_nav_all
  - chavanni.core.feeds.nse_bhavcopy.parse_bhavcopy_csv / _extract_csv_from_zip
    / HELD_PRICE_SERIES
  - chavanni.core.feeds.bse_bhavcopy.parse_bse_bhavcopy_csv /
    _is_bse_html_response

Run with the oracle venv python (it has httpx etc.):
  ~/workspace/analysis/chavanni/.venv/bin/python \
      ~/workspace/homefolio-android/tools/differential/gen_prices.py
Override the oracle checkout with CHAVANNI_ORACLE=/path (commit is verified;
a mismatch aborts unless CHAVANNI_ORACLE_ALLOW_OTHER_COMMIT=1).

Outputs (all synthetic; no real holdings, no chavanni-run data):
  core/feeds/src/test/resources/differential/prices/<case>.input.*
  core/feeds/src/test/resources/differential/prices/manifest.json

Labelling (no placeholder / no dressed-up reference values):
  - "oracle_rows" are produced ONLY by invoking the Chavanni parsers above.
  - "reference_*" fields are reference calculations for places where
    Homefolio's representation differs by documented design (raw AMFI
    Plan/Option columns vs Chavanni's normalised plan_type/option_type,
    full AMFI heading vs parsed category, the GB/SGB series Homefolio adds
    on top of HELD_PRICE_SERIES). They are weaker than oracle proof and are
    named as such in the manifest and in DifferentialPricesTest.
  - Prices are compared as EXACT decimal strings (oracle str(Decimal) vs
    Kotlin BigDecimal.toPlainString()). No paise tolerance anywhere.

Determinism: kept rows are dated <= 2026-12-24 and "future" rows are dated
2099, so the oracle's today_ist() future-row rejection is stable across
realistic regeneration dates. The BSE parser's injected "today" for the
Kotlin side is pinned in the manifest (2026-12-30).
"""

from __future__ import annotations

import io
import json
import os
import subprocess
import sys
import zipfile
from datetime import datetime
from pathlib import Path

ORACLE_COMMIT = "82c60bf"
HOMEFOLIO = Path(__file__).resolve().parents[2]
OUT_DIR = (
    HOMEFOLIO
    / "core/feeds/src/test/resources/differential/prices"
)
BSE_TODAY = "2026-12-30"


def load_oracle():
    oracle = Path(
        os.environ.get(
            "CHAVANNI_ORACLE",
            str(Path.home() / "workspace/analysis/chavanni"),
        )
    )
    if not (oracle / "src/chavanni/core/feeds/amfi.py").exists():
        sys.exit(f"oracle checkout not found at {oracle} (set CHAVANNI_ORACLE)")
    try:
        head = subprocess.run(
            ["git", "-C", str(oracle), "rev-parse", "--short", "HEAD"],
            capture_output=True, text=True, timeout=10,
        ).stdout.strip()
    except Exception:
        head = ""
    if head and not head.startswith(ORACLE_COMMIT):
        if os.environ.get("CHAVANNI_ORACLE_ALLOW_OTHER_COMMIT") != "1":
            sys.exit(
                f"oracle at {oracle} is {head}, expected {ORACLE_COMMIT}; "
                "refusing to regenerate expected values from a different "
                "oracle (set CHAVANNI_ORACLE_ALLOW_OTHER_COMMIT=1 to override)"
            )
        print(f"WARNING: oracle commit {head} != {ORACLE_COMMIT}", file=sys.stderr)
    sys.path.insert(0, str(oracle / "src"))
    from chavanni.core.feeds import amfi, bse_bhavcopy, nse_bhavcopy

    return oracle, head or "unknown", amfi, nse_bhavcopy, bse_bhavcopy


# --------------------------------------------------------------------------
# Synthetic inputs. Invented symbols / scheme names / ISIN-shaped codes only.
# ISINs are 12 chars, IN-prefixed (shape-valid; check digit not asserted by
# either parser for IN codes).
# --------------------------------------------------------------------------

AMFI_8FIELD = """\
Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date

Open Ended Schemes(Equity Scheme - Large Cap Fund)

Alpha Mutual Fund
100001;INFALPA01011;-;Alpha Large Cap Fund;Direct Plan;Growth Option;123.4567;24-Dec-2026
100002;-;INFALPA01029;Alpha Large Cap Fund;Direct Plan;IDCW Option;45.6789;24-Dec-2026
100003;INFALPA01037;-;Alpha Large Cap Fund;Regular Plan;Growth Option;120.0000;24-Dec-2026
100004;INFALPA01045;-;Alpha Missing Nav Fund;Direct Plan;Growth Option;-;24-Dec-2026
100005;INFALPA01052;-;Alpha Na Nav Fund;Direct Plan;Growth Option;N.A.;24-Dec-2026
100006;INFALPA01060;-;Alpha Zero Nav Fund;Direct Plan;Growth Option;0.0000;24-Dec-2026
100007;-;-;Alpha No Isin Fund;Direct Plan;Growth Option;10.5000;24-Dec-2026
100008;INFALPA01078;-;Alpha Grouped Nav Fund;Direct Plan;Growth Option;1,234.5678;24-Dec-2026
100009;INFALPA01086;-;Alpha Exponent Nav Fund;Direct Plan;Growth Option;1.25E2;24-Dec-2026
100010;INFALPA01094;-;Alpha Long Decimal Fund;Direct Plan;Growth Option;10.123456789;24-Dec-2026
100011;INFALPA01102;-;Alpha Future Nav Fund;Direct Plan;Growth Option;99.9900;04-Jan-2099

Open Ended Schemes(Debt Scheme - Money Market Fund)

Alpha Mutual Fund
100012;INFALPA01110;-;Alpha Stale Fund;;;14.9782;24-Apr-2020

Open Ended Schemes(Debt Scheme - Liquid Fund)

Beta Mutual Fund
200001;INFBETA01011;-;Beta Liquid Fund;Direct Plan;Growth Option;376.4321;23-Dec-2026
OpAlpha Mutual Fund
100013;INFALPA01128;-;Alpha After Damaged House Fund;Direct Plan;Growth Option;55.5500;24-Dec-2026
"""

AMFI_6FIELD = """\
Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date

Open Ended Schemes(Equity Scheme - Flexi Cap Fund)

Alpha Mutual Fund
100101;INFALPA02011;-;Alpha Flexi Cap Fund - Direct Plan - Growth;210.1234;24-Dec-2026
100102;-;INFALPA02029;Alpha Flexi Cap Fund - Direct Plan - IDCW;98.7654;24-Dec-2026
100103;INFALPA02037;-;Alpha Flexi Cap Fund - Regular Plan - Dividend;90.0000;24-Dec-2026
100104;INFALPA02045;-;Alpha Missing Nav Fund - Growth;-;24-Dec-2026
100105;-;-;Alpha No Isin Fund - Growth;10.5000;24-Dec-2026
100106;INFALPA02052;-;Alpha Stale Fund - Growth;11.1111;14-Jun-2017
100107;INFALPA02060;-;Alpha Future Fund - Growth;99.9900;04-Jan-2099
"""

# One file mixing both layouts (oracle decides per row; Homefolio keys the
# field count off the header line).
AMFI_MIXED_LAYOUT = """\
Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date
Open Ended Schemes(Equity Scheme - Large Cap Fund)
Alpha Mutual Fund
100201;INFALPA03011;-;Alpha Mixed Eight Fund;Direct Plan;Growth Option;10.1000;24-Dec-2026
100202;INFALPA03029;-;Alpha Mixed Six Fund - Growth;20.2000;24-Dec-2026
"""

# No header line at all, legacy 6-field rows.
AMFI_NO_HEADER_6FIELD = """\
Open Ended Schemes(Equity Scheme - Large Cap Fund)
Alpha Mutual Fund
100301;INFALPA04011;-;Alpha Headerless Fund - Growth;30.3000;24-Dec-2026
"""

AMFI_HTML = """\
<!DOCTYPE html>
<html><head><title>Maintenance</title></head>
<body><h1>Site under maintenance</h1></body></html>
"""

_UDIFF_HEADER = (
    "TradDt,BizDt,Sgmt,Src,FinInstrmTp,FinInstrmId,ISIN,TckrSymb,SctySrs,"
    "XpryDt,FininstrmActlXpryDt,StrkPric,OptnTp,FinInstrmNm,OpnPric,HghPric,"
    "LwPric,ClsPric,LastPric,PrvsClsgPric,UndrlygPric,SttlmPric,OpnIntrst,"
    "ChngInOpnIntrst,TtlTradgVol,TtlTrfVal,TtlNbOfTxsExctd,SsnId,NewBrdLotQty,"
    "Rmks,Rsvd1,Rsvd2,Rsvd3,Rsvd4"
)


def _udiff_row(isin, symbol, series, close, prev, name="Synthetic Co",
               date="2026-12-24", scrip="500001"):
    return (
        f"{date},{date},CM,NSE,EQ,{scrip},{isin},{symbol},{series},,,,,"
        f"{name},100.00,110.00,90.00,{close},{close},{prev},,,0,0,1000,"
        f"100000.00,10,F1,1,,,,,"
    )


NSE_UDIFF = "\n".join([
    _UDIFF_HEADER,
    _udiff_row("INEALPA01011", "ALPHA", "EQ", "2940.25", "2895.00", "Alpha Industries"),
    _udiff_row("INEALPA01011", "ALPHA", "BL", "2900.00", "2895.00", "Alpha Industries"),
    _udiff_row("INEBETA01011", "BETA", "BE", "4140.00", "4090.00", "Beta Systems"),
    _udiff_row("INEGAMA01011", "GAMA", "SM", "150.50", "148.00", "Gama Smallcap"),
    _udiff_row("INEDELT01011", "DELT", "ST", "75.25", "74.00", "Delta Trade"),
    _udiff_row("INEEPSI01011", "EPSI", "BZ", "60.00", "61.00", "Epsilon Z"),
    _udiff_row("IN0020260101", "GSYNTH", "GS", "101.25", "101.00", "Synthetic GSec"),
    _udiff_row("IN1020260101", "SSYNTH", "SG", "100.50", "100.25", "Synthetic State Loan"),
    _udiff_row("IN2020260101", "TSYNTH", "TB", "99.75", "99.50", "Synthetic TBill"),
    _udiff_row("INEGOLD01011", "SGBSYNTH", "GB", "7500.00", "7450.00", "Synthetic SGB"),
    _udiff_row("INEZERO01011", "ZERO", "EQ", "0.00", "10.00", "Zero Close Co"),
    _udiff_row("INEBLNK01011", "BLNK", "EQ", "", "10.00", "Blank Close Co"),
    _udiff_row("INENOPR01011", "NOPR", "EQ", "200.00", "", "No Prev Co"),
    _udiff_row("INEZPRV01011", "ZPRV", "EQ", "200.00", "0.00", "Zero Prev Co"),
    _udiff_row("INEGPRV01011", "GPRV", "EQ", "200.00", "abc", "Garbage Prev Co"),
    _udiff_row("INEGCLS01011", "GCLS", "EQ", "abc", "10.00", "Garbage Close Co"),
    _udiff_row("", "NOISIN", "EQ", "200.00", "190.00", "No Isin Co"),
    _udiff_row("INELOWR01011", "lowr", "eq", "123.45", "120.00", "Lowercase Co"),
    _udiff_row("INEFUTR01011", "FUTR", "EQ", "200.00", "190.00", "Future Co",
               date="2099-01-04"),
    _udiff_row("INECOMA01011", "COMA", "EQ", '"1,234.50"', "1200.00", "Comma Close Co"),
    _udiff_row("INEPCOM01011", "PCOM", "EQ", "1234.50", '"1,200.00"', "Comma Prev Co"),
    _udiff_row("INEQUOT01011", "QUOT", "EQ", "300.00", "295.00",
               '"Quoted, Name Ltd"'),
]) + "\n"

NSE_LEGACY = """\
SYMBOL,SERIES,OPEN,HIGH,LOW,CLOSE,LAST,PREVCLOSE,TOTTRDQTY,TOTTRDVAL,TIMESTAMP,TOTALTRADES,ISIN
ALPHA,EQ,2900.00,2950.50,2880.00,2940.25,2941.00,2895.00,1234567,3620000000.00,24-DEC-2026,45678,INEALPA01011
BETA,BE,4100.00,4150.00,4080.00,4140.00,4140.00,4090.00,654321,2700000000.00,24-DEC-2026,23456,INEBETA01011
ALPHA,BL,2900.00,2950.50,2880.00,2900.00,2901.00,2895.00,111,100000.00,24-DEC-2026,10,INEALPA01011
ZERO,EQ,10.00,10.00,10.00,0.00,0.00,10.00,0,0.00,24-DEC-2026,0,INEZERO01011
NOPR,EQ,200.00,200.00,200.00,200.00,200.00,,100,20000.00,24-DEC-2026,5,INENOPR01011
NOISIN,EQ,200.00,200.00,200.00,200.00,200.00,190.00,100,20000.00,24-DEC-2026,5,
lowr,eq,123.45,123.45,123.45,123.45,123.45,120.00,100,12345.00,24-DEC-2026,5,INELOWR01011
"""

NSE_HTML = """\
<!DOCTYPE html>
<html><head><title>Not Found</title></head>
<body><h1>Page not found</h1></body></html>
"""

_BSE_HEADER = _UDIFF_HEADER


def _bse_row(isin, symbol, series, close, prev, name="Synthetic BSE Co",
             date="2026-12-24", scrip="500001"):
    return (
        f"{date},{date},CM,BSE,EQ,{scrip},{isin},{symbol},{series},,,,,"
        f"{name},100.00,110.00,90.00,{close},{close},{prev},,,0,0,1000,"
        f"100000.00,10,F1,1,,,,,"
    )


BSE_CSV = "\n".join([
    _BSE_HEADER,
    _bse_row("INEALPA01011", "ALPHA", "A", "2940.25", "2895.00", "Alpha Industries", scrip="500101"),
    _bse_row("INEBETA01011", "BETA", "B", "4140.00", "4090.00", "Beta Systems", scrip="500102"),
    _bse_row("INEGAMA01011", "GAMA", "T", "150.50", "148.00", "Gama Trade", scrip="500103"),
    _bse_row("INEZERO01011", "ZERO", "A", "0.00", "10.00", "Zero Close Co", scrip="500104"),
    _bse_row("INEBLNK01011", "BLNK", "A", "", "10.00", "Blank Close Co", scrip="500105"),
    _bse_row("INENOPR01011", "NOPR", "A", "200.00", "", "No Prev Co", scrip="500106"),
    _bse_row("INEZPRV01011", "ZPRV", "A", "200.00", "0.00", "Zero Prev Co", scrip="500107"),
    _bse_row("INEGPRV01011", "GPRV", "A", "200.00", "abc", "Garbage Prev Co", scrip="500108"),
    _bse_row("NOTANISIN", "BADISIN", "A", "200.00", "190.00", "Bad Isin Co", scrip="500109"),
    _bse_row("inelowr01011", "lowr", "a", "123.45", "120.00", "Lowercase Co", scrip="500110"),
    _bse_row("INEFUTR01011", "FUTR", "A", "200.00", "190.00", "Future Co",
             date="2099-01-04", scrip="500111"),
    _bse_row("INENSCR01011", "NOSCRIP", "A", "200.00", "190.00", "No Scrip Co", scrip=""),
    _bse_row("INECOMA01011", "COMA", "A", '"1,234.50"', "1200.00", "Comma Close Co", scrip="500112"),
    _bse_row("INETIME01011", "TIME", "A", "300.00", "295.00", "Datetime Co",
             date="2026-12-24 00:00:00", scrip="500113"),
]) + "\n"

BSE_HTML = """\
<!DOCTYPE html>
<html lang="en"><head><title>BSE India</title></head>
<body><div id="root">Loading...</div></body></html>
"""

BSE_MISSING_COLUMNS = """\
TradDt,ISIN,TckrSymb,ClsPric
2026-12-24,INEALPA01011,ALPHA,2940.25
"""


# --------------------------------------------------------------------------
# Reference calculation (WEAKER than oracle): Homefolio's documented raw
# representation of an AMFI row (Parsers.kt AmfiNav): raw Plan/Option column
# text ("-"/empty -> null), raw scheme name (no plan/option augmentation),
# full category heading line. Used only to pin that representation exactly;
# it is NOT Chavanni behaviour and is labelled reference_* in the manifest.
# --------------------------------------------------------------------------

def amfi_reference_fields(text: str) -> dict[tuple[str, str], dict]:
    refs: dict[tuple[str, str], dict] = {}
    category_heading = None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        if ";" not in line:
            if "Schemes(" in line:
                category_heading = line
            continue
        parts = [p.strip() for p in line.split(";")]
        if parts[0].lower() == "scheme code" or not parts[0].isdigit():
            continue
        if len(parts) not in (6, 8):
            continue
        try:
            iso = datetime.strptime(parts[-1], "%d-%b-%Y").date().isoformat()
        except ValueError:
            continue
        def raw_or_null(v):
            return None if v in ("", "-") else v
        key = (parts[0], iso)
        if key in refs:
            raise AssertionError(f"duplicate AMFI reference key {key}")
        refs[key] = {
            "reference_scheme_name_raw": parts[3],
            "reference_plan_raw": raw_or_null(parts[4]) if len(parts) == 8 else None,
            "reference_option_raw": raw_or_null(parts[5]) if len(parts) == 8 else None,
            "reference_category_heading": category_heading,
        }
    return refs


def amfi_case(amfi, case_id: str, text: str, notes: str) -> dict:
    stats: dict[str, int] = {}
    rows = amfi.parse_nav_all(text, stats=stats)
    refs = amfi_reference_fields(text)
    oracle_rows = []
    for r in rows:
        key = (r.amfi_code, r.nav_date.isoformat())
        if key not in refs:
            raise AssertionError(f"{case_id}: oracle row {key} has no reference fields")
        oracle_rows.append({
            "scheme_code": r.amfi_code,
            "isin_growth": r.isin_growth,
            "isin_reinvest": r.isin_reinvest,
            "scheme_name_oracle": r.scheme_name,
            "nav": str(r.nav),
            "nav_date": r.nav_date.isoformat(),
            "amc": r.amc,
            "category_oracle": r.category,
            "sub_category_oracle": r.sub_category,
            "plan_type_oracle": r.plan_type,
            "option_type_oracle": r.option_type,
            **refs[key],
        })
    return {
        "id": case_id,
        "kind": "amfi",
        "input_file": f"{case_id}.input.txt",
        "source": "oracle: chavanni.core.feeds.amfi.parse_nav_all",
        "notes": notes,
        "oracle_future_dated_rows_skipped": stats.get("future_dated_rows_skipped", 0),
        "oracle_rows": oracle_rows,
        "_input_text": text,
    }


def nse_projection(rows) -> list[dict]:
    return [{
        "isin": r.isin,
        "symbol": r.symbol,
        "series": r.series,
        "close": str(r.close_price),
        "prev_close": str(r.prev_close) if r.prev_close is not None else None,
        "trade_date": r.trade_date.isoformat(),
        "company_oracle": r.company,
    } for r in rows]


def nse_case(nse, case_id: str, kind: str, text: str, notes: str) -> dict:
    stats: dict[str, int] = {}
    rows = nse.parse_bhavcopy_csv(text, stats=stats)
    held = [r for r in rows if r.series in nse.HELD_PRICE_SERIES]
    # Reference (WEAKER): Homefolio adds GB (SGB) on top of the oracle set,
    # documented in Parsers.kt. Expected Homefolio-held = oracle-held + GB.
    held_reference = [r for r in rows
                      if r.series in nse.HELD_PRICE_SERIES or r.series == "GB"]
    return {
        "id": case_id,
        "kind": kind,
        "input_file": f"{case_id}.input.csv",
        "source": "oracle: chavanni.core.feeds.nse_bhavcopy.parse_bhavcopy_csv"
                  " + HELD_PRICE_SERIES (parse keeps every series; the held-"
                  "series filter is the sync-layer rule)",
        "notes": notes,
        "oracle_future_dated_rows_skipped": stats.get("future_dated_rows_skipped", 0),
        "oracle_held_series": sorted(nse.HELD_PRICE_SERIES),
        "oracle_rows": nse_projection(rows),
        "oracle_held_rows": nse_projection(held),
        "reference_homefolio_held_rows": nse_projection(held_reference),
        "_input_text": text,
    }


def make_zip(entries: list[tuple[str, str]]) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        for name, text in entries:
            info = zipfile.ZipInfo(name, date_time=(2026, 12, 24, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            zf.writestr(info, text)
    return buf.getvalue()


def main() -> None:
    oracle_path, oracle_head, amfi, nse, bse = load_oracle()
    cases: list[dict] = []

    cases.append(amfi_case(
        amfi, "amfi_8field", AMFI_8FIELD,
        "8-field layout; growth+IDCW same scheme family (100001/100002); "
        "missing NAV '-', 'N.A.', zero NAV, both-ISIN '-', grouped NAV, "
        "exponent NAV, >8dp NAV, future NAV date, stale 2020 row with empty "
        "Plan/Option, second fund house/category, damaged fund-house line "
        "'OpAlpha Mutual Fund'."))
    cases.append(amfi_case(
        amfi, "amfi_6field", AMFI_6FIELD,
        "Legacy 6-field layout; growth/IDCW/dividend plan+option inferred "
        "from scheme name by the oracle; missing NAV '-', both-ISIN '-', "
        "stale row, future row."))
    cases.append(amfi_case(
        amfi, "amfi_mixed_layout", AMFI_MIXED_LAYOUT,
        "8-field header with one 8-field and one 6-field row; oracle "
        "decides per row."))
    cases.append(amfi_case(
        amfi, "amfi_no_header_6field", AMFI_NO_HEADER_6FIELD,
        "Headerless legacy 6-field rows; oracle needs no header."))
    cases.append(amfi_case(
        amfi, "amfi_html_maintenance", AMFI_HTML,
        "HTML maintenance page: oracle parse yields no rows (sync layer "
        "then fails on zero usable rows)."))

    cases.append(nse_case(
        nse, "nse_udiff", "nse_csv", NSE_UDIFF,
        "UDiFF layout; EQ/BE/SM/ST/BZ/GS/SG/TB held series, BL filtered, "
        "GB reference extension, zero/blank/garbage close, blank/zero/"
        "garbage/comma prev_close, comma close, missing ISIN, lowercase "
        "symbol+series, future trade date, quoted company name with comma, "
        "same ISIN in EQ and BL with different closes."))
    cases.append(nse_case(
        nse, "nse_legacy", "nse_csv", NSE_LEGACY,
        "Pre-2024 legacy cm bhavcopy layout (SYMBOL/SERIES/CLOSE/PREVCLOSE/"
        "TIMESTAMP dd-MMM-yyyy); EQ/BE kept, BL filtered, zero close, "
        "blank prev_close, missing ISIN, lowercase symbol+series."))
    cases.append(nse_case(
        nse, "nse_html_soft404", "nse_csv", NSE_HTML,
        "HTML page instead of CSV: oracle parse yields no rows."))

    # Zip-wrapped UDiFF (oracle _extract_csv_from_zip + parse; Homefolio
    # NseBhavcopyParser.parseZip). A non-CSV entry precedes the CSV.
    zip_bytes = make_zip([
        ("readme.txt", "synthetic bhavcopy archive\n"),
        ("BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv", NSE_UDIFF),
    ])
    zip_case = nse_case(
        nse, "nse_udiff_zip", "nse_zip",
        nse._extract_csv_from_zip(zip_bytes),
        "Zip-wrapped UDiFF CSV with a leading non-CSV entry; expected rows "
        "are the oracle parse of the oracle-extracted CSV text.")
    zip_case["input_file"] = "nse_udiff_zip.input.zip"
    zip_case["source"] = ("oracle: chavanni.core.feeds.nse_bhavcopy."
                          "_extract_csv_from_zip + parse_bhavcopy_csv")
    zip_case["_input_bytes"] = zip_bytes
    del zip_case["_input_text"]
    cases.append(zip_case)

    # Zip with no CSV entry: oracle raises ValueError.
    no_csv_zip = make_zip([("readme.txt", "no csv here\n")])
    try:
        nse._extract_csv_from_zip(no_csv_zip)
        raise AssertionError("oracle unexpectedly accepted zip without CSV")
    except ValueError as exc:
        oracle_error = f"ValueError: {exc}"
    cases.append({
        "id": "nse_zip_no_csv",
        "kind": "nse_zip_error",
        "input_file": "nse_zip_no_csv.input.zip",
        "source": "oracle: chavanni.core.feeds.nse_bhavcopy._extract_csv_from_zip",
        "notes": "Zip without a .csv entry must fail, never yield zero rows silently.",
        "oracle_error": oracle_error,
        "_input_bytes": no_csv_zip,
    })

    # BSE CSV.
    bse_rows = bse.parse_bse_bhavcopy_csv(BSE_CSV)
    cases.append({
        "id": "bse_csv",
        "kind": "bse_csv",
        "input_file": "bse_csv.input.csv",
        "source": "oracle: chavanni.core.feeds.bse_bhavcopy.parse_bse_bhavcopy_csv",
        "notes": "BSE UDiFF layout; series A/B/T all parsed (no series "
                 "filter at parse layer), zero/blank close, blank/zero/"
                 "garbage prev_close, invalid ISIN shape, lowercase "
                 "ISIN/symbol/series, future date, blank scrip code, "
                 "comma close, TradDt with time suffix.",
        "today": BSE_TODAY,
        "oracle_rows": [{
            "trade_date": r.trade_date.isoformat(),
            "scrip_code": r.scrip_code,
            "isin": r.isin,
            "symbol": r.symbol,
            "name": r.name,
            "series": r.series,
            "close": str(r.close_price),
            "prev_close": str(r.prev_close) if r.prev_close is not None else None,
        } for r in bse_rows],
        "_input_text": BSE_CSV,
    })

    # BSE HTML soft-404: oracle detects via _is_bse_html_response (content
    # type first, then doctype sniff) and treats it like a 404 in sync;
    # feeding it to the CSV parser raises ValueError (missing columns).
    import httpx
    html_bytes = BSE_HTML.encode()
    detected_by_type = bse._is_bse_html_response(httpx.Response(
        200, content=html_bytes, headers={"content-type": "text/html; charset=utf-8"}))
    detected_by_sniff = bse._is_bse_html_response(httpx.Response(
        200, content=html_bytes, headers={"content-type": "text/csv"}))
    detected_type_only = bse._is_bse_html_response(httpx.Response(
        200, content=BSE_CSV.encode(), headers={"content-type": "text/html"}))
    try:
        bse.parse_bse_bhavcopy_csv(BSE_HTML)
        raise AssertionError("oracle unexpectedly parsed BSE HTML as CSV")
    except ValueError as exc:
        html_parse_error = f"ValueError: {exc}"
    cases.append({
        "id": "bse_html_soft404",
        "kind": "bse_html",
        "input_file": "bse_html_soft404.input.html",
        "source": "oracle: chavanni.core.feeds.bse_bhavcopy._is_bse_html_response"
                  " + parse_bse_bhavcopy_csv",
        "notes": "HTTP-200 HTML soft-404/SPA page: detected as HTML (sync "
                 "treats as no-file/404, never as prices); direct CSV parse "
                 "fails on missing required columns.",
        "today": BSE_TODAY,
        "oracle_html_detected_by_content_type": detected_by_type,
        "oracle_html_detected_by_sniff": detected_by_sniff,
        "oracle_html_detected_content_type_only": detected_type_only,
        "oracle_parse_error": html_parse_error,
        "_input_text": BSE_HTML,
    })

    # BSE missing required columns (not HTML): oracle raises ValueError.
    try:
        bse.parse_bse_bhavcopy_csv(BSE_MISSING_COLUMNS)
        raise AssertionError("oracle unexpectedly parsed BSE CSV with missing columns")
    except ValueError as exc:
        missing_error = f"ValueError: {exc}"
    cases.append({
        "id": "bse_missing_columns",
        "kind": "bse_csv_error",
        "input_file": "bse_missing_columns.input.csv",
        "source": "oracle: chavanni.core.feeds.bse_bhavcopy.parse_bse_bhavcopy_csv",
        "notes": "Layout change / truncated header must fail loudly.",
        "today": BSE_TODAY,
        "oracle_error": missing_error,
        "_input_text": BSE_MISSING_COLUMNS,
    })

    # BSE empty body: oracle raises ValueError.
    try:
        bse.parse_bse_bhavcopy_csv("")
        raise AssertionError("oracle unexpectedly parsed empty BSE CSV")
    except ValueError as exc:
        empty_error = f"ValueError: {exc}"
    cases.append({
        "id": "bse_empty",
        "kind": "bse_csv_error",
        "input_file": "bse_empty.input.csv",
        "source": "oracle: chavanni.core.feeds.bse_bhavcopy.parse_bse_bhavcopy_csv",
        "notes": "Empty body must fail loudly.",
        "today": BSE_TODAY,
        "oracle_error": empty_error,
        "_input_text": "",
    })

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for case in cases:
        path = OUT_DIR / case["input_file"]
        if "_input_bytes" in case:
            path.write_bytes(case.pop("_input_bytes"))
        else:
            path.write_text(case.pop("_input_text"), encoding="utf-8", newline="\n")

    manifest = {
        "area": "prices (differential harness area 4)",
        "oracle": f"chavanni @ {oracle_head} (expected {ORACLE_COMMIT})",
        "oracle_path": str(oracle_path),
        "generator": "tools/differential/gen_prices.py",
        "price_comparison": "exact decimal string, no tolerance",
        "labelling": "oracle_* = invoked Chavanni parser output; "
                     "reference_* = weaker reference calculation for "
                     "documented Homefolio representation differences",
        "cases": cases,
    }
    (OUT_DIR / "manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=False) + "\n",
        encoding="utf-8", newline="\n")

    for case in cases:
        n = len(case.get("oracle_rows", []))
        print(f"{case['id']}: kind={case['kind']} oracle_rows={n} "
              f"input={case['input_file']}")
    print(f"wrote {len(cases)} cases to {OUT_DIR}")


if __name__ == "__main__":
    main()
