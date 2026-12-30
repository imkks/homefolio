#!/usr/bin/env python3
"""Differential fixture generator: Zerodha tradebook, Homefolio vs Chavanni.

Generates synthetic Zerodha Console tradebooks (CSV + XLSX) and the
expected parse result obtained by running the Chavanni oracle parser
(src/chavanni/core/ingest/parsers/zerodha.py:parse_zerodha_tradebook)
on exactly those bytes.  The Kotlin side
(core/ingest DifferentialZerodhaTest) parses the same fixture files
with Homefolio and must match the oracle events/warnings exactly,
apart from the pinned, classified divergences listed per case in
``allowed_extra_homefolio_warnings`` (exact substrings + exact counts;
any other extra warning fails the test).

Provenance, per field (also recorded in manifest.json):
  oracle    events, warnings, period, account external id,
            parser version -- straight from Chavanni.
  reference input_rows (counted at construction), dropped_rows
            (input_rows - oracle events), expected_account_masked
            (mask of the oracle external id).  These are arithmetic
            on oracle output, NOT oracle proof, and are labelled as
            such wherever they appear.

Run with the Chavanni venv python so the oracle imports resolve:

    ~/workspace/analysis/chavanni/.venv/bin/python \
        tools/differential/gen_zerodha.py

Oracle location defaults to ~/workspace/analysis/chavanni and can be
overridden with CHAVANNI_DIR.  The oracle commit is verified against
EXPECTED_ORACLE_COMMIT and generation refuses to run on a different
commit, so expected values can never silently drift from the pinned
oracle.  Output is deterministic: fixed synthetic data, fixed zip
timestamps, stored (uncompressed) XLSX entries, sorted JSON keys.

All data is synthetic: fake client id AB1234, invented symbols, and
ISINs that are either the long-standing fixture ISINs already in this
repo or fictional bases with a computed ISIN check digit.
"""

from __future__ import annotations

import csv
import hashlib
import io
import json
import os
import subprocess
import sys
import zipfile
from datetime import date
from decimal import Decimal
from pathlib import Path
from xml.sax.saxutils import escape

EXPECTED_ORACLE_COMMIT = "82c60bf17e3eb527fe77d8c1e4cc747a8d8f0bf1"
REPO_ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = (
    REPO_ROOT
    / "core/ingest/src/test/resources/differential/zerodha"
)
CLIENT_PREAMBLE = "Tradebook for AB1234"

STD_HEADER = [
    "symbol", "isin", "trade_date", "exchange", "segment", "series",
    "trade_type", "auction", "quantity", "price", "trade_id",
    "order_id", "order_execution_time",
]
CHARGES_HEADER = STD_HEADER + ["brokerage", "stt", "gst", "total_charges"]


def isin_with_check_digit(base11: str) -> str:
    """Append the ISIN (Luhn) check digit to an 11-char base."""
    assert len(base11) == 11, base11
    for check in "0123456789":
        candidate = base11 + check
        digits: list[int] = []
        for ch in candidate:
            if ch.isdigit():
                digits.append(int(ch))
            else:
                value = ord(ch) - ord("A") + 10
                digits.extend((value // 10, value % 10))
        total = 0
        for i, d in enumerate(reversed(digits)):
            if i % 2 == 1:
                d *= 2
                if d > 9:
                    d -= 9
            total += d
        if total % 10 == 0:
            return candidate
    raise AssertionError(f"no check digit for {base11}")


# Long-standing synthetic fixture ISINs already used in this repo.
RELIANCE_ISIN = "INE002A01018"
TCS_ISIN = "INE467B01029"
INFY_ISIN = "INE009A01021"
NIFTYBEES_ISIN = "INF204KB14I2"
# Fictional instruments, valid-format ISINs with real check digits.
SAMPLEFLEXI_ISIN = isin_with_check_digit("INF000A0100")
TESTEQ_ISIN = isin_with_check_digit("INE111A0100")
ROUNDCO_ISIN = isin_with_check_digit("INE222B0100")


def csv_bytes(preamble: list[str], header: list[str],
              rows: list[list[str]]) -> bytes:
    buf = io.StringIO(newline="")
    writer = csv.writer(buf, lineterminator="\n")
    for line in preamble:
        writer.writerow([line])
    writer.writerow(header)
    for row in rows:
        assert len(row) == len(header), (row, header)
        writer.writerow(row)
    return buf.getvalue().encode("utf-8")


# ---------------------------------------------------------------- XLSX
# Minimal deterministic XLSX writer (stdlib zip + XML only; openpyxl is
# present in the oracle venv but its zip timestamps are not
# deterministic, and the Kotlin reader must parse the same file).
# Cell values: str -> inlineStr, int/float/Decimal -> numeric cell,
# ("date", "YYYY-MM-DD") -> Excel serial with a date number format,
# None -> omitted cell.

def _col_letters(index: int) -> str:
    letters = ""
    index += 1
    while index:
        index, rem = divmod(index - 1, 26)
        letters = chr(ord("A") + rem) + letters
    return letters


def _sheet_xml(rows: list[list[object]]) -> str:
    max_col = max((len(r) for r in rows), default=0)
    body = []
    for r_idx, row in enumerate(rows):
        cells = []
        for c_idx, value in enumerate(row):
            if value is None or value == "":
                continue
            ref = f"{_col_letters(c_idx)}{r_idx + 1}"
            if isinstance(value, tuple) and value[0] == "date":
                y, m, d = (int(p) for p in value[1].split("-"))
                serial = (date(y, m, d) - date(1899, 12, 30)).days
                cells.append(f'<c r="{ref}" s="1"><v>{serial}</v></c>')
            elif isinstance(value, (int, float, Decimal)):
                cells.append(f'<c r="{ref}"><v>{value}</v></c>')
            else:
                cells.append(
                    f'<c r="{ref}" t="inlineStr"><is>'
                    f'<t xml:space="preserve">{escape(str(value))}</t>'
                    f"</is></c>"
                )
        body.append(f'<row r="{r_idx + 1}">{"".join(cells)}</row>')
    dimension = f"A1:{_col_letters(max_col - 1)}{len(rows)}" if rows else "A1"
    return (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        '<worksheet xmlns="http://schemas.openxmlformats.org/'
        'spreadsheetml/2006/main">'
        f'<dimension ref="{dimension}"/>'
        f"<sheetData>{''.join(body)}</sheetData></worksheet>"
    )


def xlsx_bytes(sheets: list[tuple[str, list[list[object]]]]) -> bytes:
    sheet_tags = "".join(
        f'<sheet name="{escape(name)}" sheetId="{i + 1}" r:id="rId{i + 1}"/>'
        for i, (name, _) in enumerate(sheets)
    )
    workbook = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        '<workbook xmlns="http://schemas.openxmlformats.org/'
        'spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats'
        '.org/officeDocument/2006/relationships">'
        f"<sheets>{sheet_tags}</sheets></workbook>"
    )
    rels = "".join(
        f'<Relationship Id="rId{i + 1}" Type="http://schemas.'
        "openxmlformats.org/officeDocument/2006/relationships/worksheet"
        f'" Target="worksheets/sheet{i + 1}.xml"/>'
        for i in range(len(sheets))
    )
    rels += (
        f'<Relationship Id="rId{len(sheets) + 1}" Type="http://schemas.'
        "openxmlformats.org/officeDocument/2006/relationships/styles"
        '" Target="styles.xml"/>'
    )
    workbook_rels = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        '<Relationships xmlns="http://schemas.openxmlformats.org/'
        f'package/2006/relationships">{rels}</Relationships>'
    )
    root_rels = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        '<Relationships xmlns="http://schemas.openxmlformats.org/'
        'package/2006/relationships"><Relationship Id="rId1" '
        'Type="http://schemas.openxmlformats.org/officeDocument/2006/'
        'relationships/officeDocument" Target="xl/workbook.xml"/>'
        "</Relationships>"
    )
    overrides = "".join(
        f'<Override PartName="/xl/worksheets/sheet{i + 1}.xml" '
        'ContentType="application/vnd.openxmlformats-officedocument.'
        'spreadsheetml.worksheet+xml"/>'
        for i in range(len(sheets))
    )
    content_types = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/'
        'content-types"><Default Extension="rels" ContentType='
        '"application/vnd.openxmlformats-package.relationships+xml"/>'
        '<Default Extension="xml" ContentType="application/xml"/>'
        '<Override PartName="/xl/workbook.xml" ContentType="application/'
        'vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
        f"{overrides}"
        '<Override PartName="/xl/styles.xml" ContentType="application/'
        'vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>'
        "</Types>"
    )
    # Style index 1 = built-in date format 14 (mm-dd-yy), so both
    # openpyxl (oracle) and the Kotlin reader see real date cells.
    styles = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
        '<styleSheet xmlns="http://schemas.openxmlformats.org/'
        'spreadsheetml/2006/main"><fonts count="1"><font><sz val="11"/>'
        '<name val="Calibri"/></font></fonts><fills count="2">'
        '<fill><patternFill patternType="none"/></fill>'
        '<fill><patternFill patternType="gray125"/></fill></fills>'
        '<borders count="1"><border/></borders>'
        '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" '
        'borderId="0"/></cellStyleXfs>'
        '<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" '
        'borderId="0" xfId="0"/><xf numFmtId="14" fontId="0" fillId="0" '
        'borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs>'
        "</styleSheet>"
    )
    entries: list[tuple[str, str]] = [
        ("[Content_Types].xml", content_types),
        ("_rels/.rels", root_rels),
        ("xl/workbook.xml", workbook),
        ("xl/_rels/workbook.xml.rels", workbook_rels),
        ("xl/styles.xml", styles),
    ]
    entries += [
        (f"xl/worksheets/sheet{i + 1}.xml", _sheet_xml(rows))
        for i, (_, rows) in enumerate(sheets)
    ]
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_STORED) as zf:
        for name, body in entries:
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_STORED
            info.external_attr = 0o644 << 16
            zf.writestr(info, body.encode("utf-8"))
    return buf.getvalue()


# ------------------------------------------------------------- case specs
# allowed_extra: pinned classified divergences.  Homefolio adds these
# warnings where the oracle is silent; the test requires exactly these
# substrings with exactly these counts and nothing else extra.
CHARGES_WARNING = {
    "substring": "Zerodha tradebook carries no charges/taxes",
    "count": 1,
    "reason": "Homefolio states charges unknown (null); oracle "
              "silently records fees=0. Money is gross in both.",
}
PREAMBLE_WARNING = {
    "substring": "Skipped preamble line",
    "count": 1,
    "reason": "Homefolio CSV layer reports the client-id preamble "
              "line it skipped; oracle consumes it silently.",
}
NO_CLIENT_WARNING = {
    "substring": "No Zerodha client id was found",
    "count": 1,
    "reason": "Homefolio warns the account is unidentified "
              "(ZERODHA-PRIMARY); oracle records the same fallback "
              "account silently.",
}


def sheet_used_warning(count: int) -> dict:
    return {
        "substring": "used for import",
        "count": count,
        "reason": "Homefolio XLSX layer names each imported sheet; "
                  "oracle concatenates sections silently.",
    }


def build_cases() -> list[dict]:
    cases: list[dict] = []

    # 1. Equity buy/sell, BSE row, auction row, charges/tax columns
    #    present (must be ignored: amount stays gross qty x price),
    #    half-even paise rounding discriminators, rows out of
    #    chronological order (oracle sorts by date/exec time).
    rows = [
        ["TCS", TCS_ISIN, "2024-04-02", "NSE", "EQ", "EQ", "sell",
         "false", "5", "4100.00", "T1002", "O9002",
         "2024-04-02 10:00:00", "20.00", "5.00", "3.60", "28.60"],
        ["RELIANCE", RELIANCE_ISIN, "2024-04-01", "NSE", "EQ", "EQ",
         "buy", "false", "10", "2500.50", "T1001", "O9001",
         "2024-04-01 09:15:00", "20.00", "25.01", "3.60", "48.61"],
        ["INFY", INFY_ISIN, "2024-04-03", "BSE", "EQ", "EQ", "buy",
         "true", "20", "1500.25", "T1003", "O9003",
         "2024-04-03 11:00:00", "20.00", "30.01", "3.60", "53.61"],
        # 3 x 100.005 = 300.015 -> 300.02 (half-even, 2 is even)
        ["TESTEQ", TESTEQ_ISIN, "2024-04-04", "NSE", "EQ", "EQ", "buy",
         "false", "3", "100.005", "T1004", "O9004",
         "2024-04-04 09:20:00", "20.00", "0.30", "3.60", "23.90"],
        # 7 x 33.335 = 233.345 -> 233.34 (half-even; half-up = 233.35)
        ["ROUNDCO", ROUNDCO_ISIN, "2024-04-05", "NSE", "EQ", "EQ",
         "sell", "false", "7", "33.335", "T1005", "O9005",
         "2024-04-05 09:25:00", "20.00", "0.23", "3.60", "23.83"],
    ]
    cases.append({
        "name": "equity_charges",
        "file": "equity_charges.csv",
        "format": "csv",
        "data": csv_bytes([CLIENT_PREAMBLE], CHARGES_HEADER, rows),
        "input_rows": len(rows),
        "allowed_extra": [PREAMBLE_WARNING, CHARGES_WARNING],
        "covers": "equity buy/sell, BSE, auction, charges/tax columns "
                  "ignored (gross amount), half-even paise rounding, "
                  "chronological sort of out-of-order rows",
    })

    # 2. MF segment: fractional units, MF sell, ETF-in-MF-segment,
    #    MF row without ISIN, mixed with an equity row.
    rows = [
        ["SAMPLEFLEXI", SAMPLEFLEXI_ISIN, "2024-04-02", "NSE", "MF", "",
         "buy", "false", "12.345", "80.125", "", "O9101",
         "2024-04-02 10:00:00", "0.00", "0.00", "0.00", "0.00"],
        ["SAMPLEFLEXI", SAMPLEFLEXI_ISIN, "2024-04-09", "NSE", "MF", "",
         "sell", "false", "2.345", "81.505", "", "O9102",
         "2024-04-09 10:00:00", "0.00", "0.10", "0.00", "0.10"],
        ["NIFTYBEES", NIFTYBEES_ISIN, "2024-04-03", "NSE", "MF", "EQ",
         "buy", "false", "10", "250.00", "", "O9103",
         "2024-04-03 10:05:00", "0.00", "0.00", "0.00", "0.00"],
        ["SAMPLEDEBT", "", "2024-04-04", "NSE", "MF", "", "buy",
         "false", "100.500", "10.250", "", "O9104",
         "2024-04-04 10:10:00", "0.00", "0.00", "0.00", "0.00"],
        ["RELIANCE", RELIANCE_ISIN, "2024-04-05", "NSE", "EQ", "EQ",
         "buy", "false", "4", "2510.00", "T1101", "O9105",
         "2024-04-05 09:30:00", "20.00", "10.04", "3.60", "33.64"],
    ]
    cases.append({
        "name": "mf_segment",
        "file": "mf_segment.csv",
        "format": "csv",
        "data": csv_bytes([CLIENT_PREAMBLE], CHARGES_HEADER, rows),
        "input_rows": len(rows),
        "allowed_extra": [PREAMBLE_WARNING, CHARGES_WARNING],
        "covers": "MF segment buy/sell fractional units, ETF kind in "
                  "MF segment, MF without ISIN (warning + NSE:SYMBOL "
                  "key), mixed EQ row",
    })

    # 3. Identical twins (same everything except order_id, no
    #    trade_id: both must commit, occurrence 0 and 1), intraday
    #    buy+sell same day listed sell-first, same-timestamp
    #    buy/sell pair listed sell-first (buy sorts first).
    rows = [
        ["RELIANCE", RELIANCE_ISIN, "2024-04-08", "NSE", "EQ", "EQ",
         "buy", "false", "10", "2500.50", "", "O9201",
         "2024-04-08 09:15:00"],
        ["RELIANCE", RELIANCE_ISIN, "2024-04-08", "NSE", "EQ", "EQ",
         "buy", "false", "10", "2500.50", "", "O9202",
         "2024-04-08 09:15:00"],
        ["TCS", TCS_ISIN, "2024-04-08", "NSE", "EQ", "EQ", "sell",
         "false", "5", "4150.00", "T1202", "O9204",
         "2024-04-08 14:00:00"],
        ["TCS", TCS_ISIN, "2024-04-08", "NSE", "EQ", "EQ", "buy",
         "false", "5", "4100.00", "T1201", "O9203",
         "2024-04-08 09:30:00"],
        ["INFY", INFY_ISIN, "2024-04-08", "NSE", "EQ", "EQ", "sell",
         "false", "20", "1520.00", "T1204", "O9206",
         "2024-04-08 11:00:00"],
        ["INFY", INFY_ISIN, "2024-04-08", "NSE", "EQ", "EQ", "buy",
         "false", "20", "1500.25", "T1203", "O9205",
         "2024-04-08 11:00:00"],
    ]
    cases.append({
        "name": "twins_intraday",
        "file": "twins_intraday.csv",
        "format": "csv",
        "data": csv_bytes([CLIENT_PREAMBLE], STD_HEADER, rows),
        "input_rows": len(rows),
        "allowed_extra": [PREAMBLE_WARNING, CHARGES_WARNING],
        "covers": "identical twin trades both commit (occurrence "
                  "0/1), intraday buy+sell same day, exec-time sort, "
                  "buy-before-sell at equal timestamp",
    })

    # 4. Malformed rows + F&O exclusion + duplicate trade_id.
    #    Valid: 2 (one zero-price).  Dropped: bad date, bad/negative/
    #    zero qty, bad/negative price, missing symbol, unsupported
    #    trade_type, FO segment, F&O segment, duplicate trade_id.
    def row(symbol, isin, day, segment, side, qty, price, tid, oid,
            exch="NSE"):
        return [symbol, isin, day, exch, segment, "EQ", side, "false",
                qty, price, tid, oid, f"{day} 09:15:00"
                if len(day) == 10 and day[4] == "-" else ""]

    rows = [
        row("RELIANCE", RELIANCE_ISIN, "2024-04-10", "EQ", "buy",
            "10", "2500.50", "T2001", "O9301"),
        row("TCS", TCS_ISIN, "2024-04-10", "EQ", "sell", "5", "0",
            "T2002", "O9302"),
        row("INFY", INFY_ISIN, "2024-13-01", "EQ", "buy", "20",
            "1500.25", "T2003", "O9303"),
        row("INFY", INFY_ISIN, "2024-04-10", "EQ", "buy", "abc",
            "1500.25", "T2004", "O9304"),
        row("INFY", INFY_ISIN, "2024-04-10", "EQ", "buy", "-5",
            "1500.25", "T2005", "O9305"),
        row("INFY", INFY_ISIN, "2024-04-10", "EQ", "buy", "0",
            "1500.25", "T2006", "O9306"),
        row("INFY", INFY_ISIN, "2024-04-10", "EQ", "buy", "20",
            "xyz", "T2007", "O9307"),
        row("INFY", INFY_ISIN, "2024-04-10", "EQ", "buy", "20",
            "-10", "T2008", "O9308"),
        row("", RELIANCE_ISIN, "2024-04-10", "EQ", "buy", "10",
            "2500.50", "T2009", "O9309"),
        row("INFY", INFY_ISIN, "2024-04-10", "EQ", "hold", "20",
            "1500.25", "T2010", "O9310"),
        row("NIFTY24APRFUT", "", "2024-04-10", "FO", "buy", "50",
            "22500.00", "T2011", "O9311"),
        row("BANKNIFTY24APRFUT", "", "2024-04-10", "F&O", "sell",
            "15", "48000.00", "T2012", "O9312"),
        # Exact repeat incl. trade_id: intra-file duplicate, dropped
        # (contrast twins_intraday, where no trade_id means both stay).
        row("RELIANCE", RELIANCE_ISIN, "2024-04-10", "EQ", "buy",
            "10", "2500.50", "T2001", "O9301"),
    ]
    cases.append({
        "name": "malformed_fo",
        "file": "malformed_fo.csv",
        "format": "csv",
        "data": csv_bytes([CLIENT_PREAMBLE], STD_HEADER, rows),
        "input_rows": len(rows),
        "allowed_extra": [PREAMBLE_WARNING, CHARGES_WARNING],
        "covers": "malformed bad date/qty/price, negative/zero qty, "
                  "negative price, missing symbol, unsupported "
                  "trade_type, F&O segment exclusion (FO and F&O), "
                  "duplicate trade_id dropped, zero-price row kept "
                  "with warning",
    })

    # 5. XLSX single sheet: numeric qty/price/charges cells, real
    #    Excel date cells for trade_date, MF row, FO row dropped.
    header = CHARGES_HEADER
    sheet_rows: list[list[object]] = [
        [CLIENT_PREAMBLE],
        list(header),
        ["RELIANCE", RELIANCE_ISIN, ("date", "2024-04-01"), "NSE",
         "EQ", "EQ", "buy", "false", 10, Decimal("2500.50"), "T3001",
         "O9401", "2024-04-01 09:15:00", Decimal("20.00"),
         Decimal("25.01"), Decimal("3.60"), Decimal("48.61")],
        ["SAMPLEFLEXI", SAMPLEFLEXI_ISIN, ("date", "2024-04-02"),
         "NSE", "MF", "", "buy", "false", Decimal("12.5"),
         Decimal("80.125"), "", "O9402", "2024-04-02 10:00:00",
         0, 0, 0, 0],
        ["NIFTY24APRFUT", "", ("date", "2024-04-02"), "NSE", "FO",
         "", "buy", "false", 50, Decimal("22500.00"), "T3002",
         "O9403", "2024-04-02 10:05:00", Decimal("20.00"), 0, 0,
         Decimal("20.00")],
        ["TCS", TCS_ISIN, ("date", "2024-04-03"), "NSE", "EQ", "EQ",
         "sell", "false", 5, Decimal("4100.00"), "T3003", "O9404",
         "2024-04-03 10:00:00", Decimal("20.00"), Decimal("5.00"),
         Decimal("3.60"), Decimal("28.60")],
    ]
    cases.append({
        "name": "xlsx_equity_mf",
        "file": "xlsx_equity_mf.xlsx",
        "format": "xlsx",
        "data": xlsx_bytes([("Tradebook", sheet_rows)]),
        "input_rows": 4,
        "allowed_extra": [sheet_used_warning(1), CHARGES_WARNING],
        "covers": "XLSX numeric cells, Excel date cells, MF segment "
                  "in XLSX, F&O row dropped in XLSX, charges ignored",
    })

    # 6. XLSX multi-sheet: Equity sheet + MF sheet (both standard
    #    tradebook headers, concatenated) + Notes sheet (no header;
    #    oracle ignores it silently, Homefolio names it).
    equity_sheet: list[list[object]] = [
        [CLIENT_PREAMBLE],
        list(STD_HEADER),
        ["RELIANCE", RELIANCE_ISIN, "2024-04-01", "NSE", "EQ", "EQ",
         "buy", "false", "10", "2500.50", "T4001", "O9501",
         "2024-04-01 09:15:00"],
        ["TCS", TCS_ISIN, "2024-04-02", "NSE", "EQ", "EQ", "sell",
         "false", "5", "4100.00", "T4002", "O9502",
         "2024-04-02 10:00:00"],
    ]
    mf_sheet: list[list[object]] = [
        list(STD_HEADER),
        ["SAMPLEFLEXI", SAMPLEFLEXI_ISIN, "2024-04-03", "NSE", "MF",
         "", "buy", "false", "12.345", "80.125", "", "O9503",
         "2024-04-03 10:00:00"],
        ["NIFTYBEES", NIFTYBEES_ISIN, "2024-04-04", "NSE", "MF", "EQ",
         "sell", "false", "10", "255.50", "", "O9504",
         "2024-04-04 10:00:00"],
    ]
    notes_sheet: list[list[object]] = [
        ["Notes", "Synthetic export, no trades on this sheet"],
        ["Generated for differential testing only"],
    ]
    cases.append({
        "name": "xlsx_multisheet",
        "file": "xlsx_multisheet.xlsx",
        "format": "xlsx",
        "data": xlsx_bytes([
            ("Equity", equity_sheet),
            ("MutualFunds", mf_sheet),
            ("Notes", notes_sheet),
        ]),
        "input_rows": 4,
        "allowed_extra": [
            sheet_used_warning(2),
            {
                "substring": "was not imported (no Zerodha tradebook "
                             "signature heading)",
                "count": 1,
                "reason": "Homefolio names the non-tradebook Notes "
                          "sheet; oracle ignores headerless sheets "
                          "silently. No trades are lost either way.",
            },
            CHARGES_WARNING,
        ],
        "covers": "multi-sheet XLSX concatenation (EQ + MF sheets), "
                  "headerless Notes sheet, string-typed XLSX cells",
    })

    # 7. Spaced/minimal headers, no preamble (unidentified account),
    #    no ISIN/segment/exchange/trade_id columns.
    header = ["Symbol", "Trade Date", "Buy/Sell", "Qty.", "Avg. Price"]
    rows = [
        ["RELIANCE", "2024-04-01", "Buy", "10", "2500.50"],
        ["TCS", "2024-04-02", "Sell", "5", "4100"],
    ]
    cases.append({
        "name": "spaced_headers_no_client",
        "file": "spaced_headers_no_client.csv",
        "format": "csv",
        "data": csv_bytes([], header, rows),
        "input_rows": len(rows),
        "allowed_extra": [CHARGES_WARNING, NO_CLIENT_WARNING],
        "covers": "spaced alias headers, missing ISIN warning, "
                  "missing segment/exchange defaults, no client id "
                  "(ZERODHA-PRIMARY fallback)",
    })

    return cases


# ------------------------------------------------------------ oracle run

def load_oracle():
    oracle_dir = Path(
        os.environ.get(
            "CHAVANNI_DIR",
            str(Path.home() / "workspace/analysis/chavanni"),
        )
    )
    commit = subprocess.run(
        ["git", "-C", str(oracle_dir), "rev-parse", "HEAD"],
        capture_output=True, text=True, check=False,
    ).stdout.strip()
    if commit != EXPECTED_ORACLE_COMMIT:
        raise SystemExit(
            f"oracle commit {commit or 'unknown'} != pinned "
            f"{EXPECTED_ORACLE_COMMIT}; refusing to generate expected "
            "values from a different oracle"
        )
    sys.path.insert(0, str(oracle_dir / "src"))
    from chavanni.core.ingest.parsers.zerodha import (
        parse_zerodha_tradebook,
    )

    return parse_zerodha_tradebook, commit


def dec_str(value: Decimal) -> str:
    """Plain decimal string, trailing zeros stripped (exact value)."""
    return format(value.normalize(), "f")


def expected_for(case: dict, parse_fn) -> dict:
    statement = parse_fn(
        case["data"],
        is_xlsx=(case["format"] == "xlsx"),
        filename=case["file"],
    )
    events = []
    for event in statement.events:
        instrument = statement.instruments[event.instrument_key]
        events.append({
            "date": event.trade_date.isoformat(),
            "symbol": instrument.ticker,
            "isin": instrument.isin,
            "instrument_key": event.instrument_key,
            "kind": instrument.kind,
            "exchange": instrument.exchange,
            "side": event.event_type,
            "quantity": dec_str(event.quantity),
            "price": dec_str(event.price),
            # Amount is paise-quantised by the oracle; keep the
            # exact 2dp string so the Kotlin side must match scale.
            "amount": format(event.amount, ".2f"),
            "fees": dec_str(event.fees),
            "occurrence_index": event.occurrence_index,
            "trade_id": event.detail.get("trade_id") or None,
            "segment": event.detail.get("segment"),
        })
    account = statement.accounts[0]
    external_id = account.external_id
    # Reference calc (labelled): Homefolio masks all but the last 4
    # chars of the client id; the unidentified fallback stays whole.
    if external_id == "ZERODHA-PRIMARY":
        masked = external_id
    else:
        client = external_id.removeprefix("ZERODHA-")
        masked = "X" * max(0, len(client) - 4) + client[-4:]
    return {
        "case": case["name"],
        "file": case["file"],
        "format": case["format"],
        "covers": case["covers"],
        "provenance": {
            "events": "oracle",
            "warnings": "oracle",
            "period_start": "oracle",
            "period_end": "oracle",
            "account_external_id": "oracle",
            "parser_version": "oracle",
            "input_rows": "reference: counted at construction",
            "dropped_rows": "reference: input_rows - oracle events",
            "expected_account_masked":
                "reference: mask of oracle external id",
            "allowed_extra_homefolio_warnings":
                "pinned classified divergences, exact counts",
        },
        "parser_version": statement.parser_version,
        "account_external_id": external_id,
        "expected_account_masked": masked,
        "period_start": (
            account.coverage_start.isoformat()
            if account.coverage_start else None
        ),
        "period_end": (
            account.coverage_end.isoformat()
            if account.coverage_end else None
        ),
        "input_rows": case["input_rows"],
        "dropped_rows": case["input_rows"] - len(events),
        "events": events,
        "warnings": list(statement.warnings),
        "allowed_extra_homefolio_warnings": case["allowed_extra"],
    }


def main() -> None:
    parse_fn, commit = load_oracle()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    manifest_cases = []
    for case in build_cases():
        expected = expected_for(case, parse_fn)
        fixture_path = OUT_DIR / case["file"]
        fixture_path.write_bytes(case["data"])
        expected_name = f"{case['name']}.expected.json"
        (OUT_DIR / expected_name).write_text(
            json.dumps(expected, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
        )
        manifest_cases.append({
            "name": case["name"],
            "file": case["file"],
            "format": case["format"],
            "expected_file": expected_name,
            "covers": case["covers"],
            "fixture_sha256": hashlib.sha256(case["data"]).hexdigest(),
            "input_rows": expected["input_rows"],
            "events": len(expected["events"]),
            "dropped_rows": expected["dropped_rows"],
            "oracle_warnings": len(expected["warnings"]),
        })
        print(
            f"{case['name']}: input={expected['input_rows']} "
            f"events={len(expected['events'])} "
            f"dropped={expected['dropped_rows']} "
            f"oracle_warnings={len(expected['warnings'])}"
        )
    manifest = {
        "schema": 1,
        "area": "zerodha_tradebook",
        "oracle": {
            "repo": "chavanni",
            "commit": commit,
            "parser": "src/chavanni/core/ingest/parsers/zerodha.py:"
                      "parse_zerodha_tradebook",
        },
        "generator": "tools/differential/gen_zerodha.py",
        "provenance": {
            "events_warnings_period_account": "oracle",
            "input_rows_dropped_rows_masked_account":
                "reference arithmetic on oracle output, labelled "
                "per case; not oracle proof",
        },
        "cases": manifest_cases,
    }
    (OUT_DIR / "manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )
    print(f"wrote {len(manifest_cases)} cases to {OUT_DIR}")


if __name__ == "__main__":
    main()
