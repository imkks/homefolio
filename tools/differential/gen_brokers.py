#!/usr/bin/env python3
"""Differential fixture generator: broker recipes, Homefolio vs Chavanni.

Synthetic Groww/Kuvera/Upstox/Kotak CSVs in the exact bundled-recipe
heading shape, run through the Chavanni oracle
(``parsers/mapped.py:parse_with_recipe`` with the bundled recipes) to
produce expected events.  The Kotlin side (``DifferentialBrokersTest``)
parses the same fixture bytes with Homefolio's hand-written broker
parsers and must match oracle type/date/ISIN/quantity/price/amount/
fees exactly (decimal string equality after normalising scale), apart
from the pinned representation mappings documented in the test
(oracle fees 0 = Homefolio charges null; MF BUY/SELL =
PURCHASE/REDEMPTION) and the one pinned known-gap case
(``upstox_fo_known_gap``: the recipe ignores Segment and imports an
F&O row as equity; Homefolio skips non-delivery segments with a
warning -- flagged design divergence, exact counts pinned).

Run with the Chavanni venv python:

    ~/workspace/analysis/chavanni/.venv/bin/python \
        tools/differential/gen_brokers.py

Oracle commit is verified against EXPECTED_ORACLE_COMMIT and
generation refuses on mismatch.  All data synthetic; ISINs are
fictional bases with a computed check digit.
"""

from __future__ import annotations

import hashlib
import json
import os
import subprocess
import sys
from pathlib import Path

EXPECTED_ORACLE_COMMIT = "82c60bf17e3eb527fe77d8c1e4cc747a8d8f0bf1"
REPO_ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = REPO_ROOT / "core/ingest/src/test/resources/differential/brokers"


def isin(base11: str) -> str:
    assert len(base11) == 11
    for check in "0123456789":
        cand = base11 + check
        digits: list[int] = []
        for ch in cand:
            if ch.isdigit():
                digits.append(int(ch))
            else:
                v = ord(ch) - 65 + 10
                digits += [v // 10, v % 10]
        total = 0
        for i, d in enumerate(reversed(digits)):
            if i % 2 == 1:
                d *= 2
                if d > 9:
                    d -= 9
            total += d
        if total % 10 == 0:
            return cand
    raise AssertionError(base11)


EQ = isin("INE123A0101")   # fictional equity
MF = isin("INF123A0101")   # fictional mutual fund

CASES = [
    {
        "name": "groww_order_history",
        "recipe": "groww_stocks_order_history",
        "csv": (
            "Stock name,Symbol,ISIN,Type,Quantity,Value,Exchange,"
            "Exchange Order Id,Execution date and time,Order status\n"
            f"Acme Ltd,ACME,{EQ},BUY,10,1234.56,NSE,ORD1,"
            "05/04/2024 10:15:00,Executed\n"
            f"Acme Ltd,ACME,{EQ},SELL,4,560.00,NSE,ORD2,"
            "06/04/2024 11:00:00,Executed\n"
            f"Acme Ltd,ACME,{EQ},SELL,5,700.00,NSE,ORD3,"
            "06/04/2024 11:05:00,Pending\n"
        ),
    },
    {
        "name": "kuvera_mf_trades",
        "recipe": "kuvera_mf_trades",
        "csv": (
            "Date,Folio Number,Name of the Fund,ISIN,Order,Units,NAV,"
            "Amount (INR)\n"
            f"05/04/2024,FOLIO123,Acme Flexi Fund,{MF},buy,100.5,"
            "10.1234,1017.40\n"
            f"06/04/2024,FOLIO123,Acme Flexi Fund,{MF},sell,10,"
            "11.00,110.00\n"
        ),
    },
    {
        "name": "upstox_tradebook",
        "recipe": "upstox_equity_tradebook",
        "csv": (
            "Trade Date,Trade Time,Scrip Name,ISIN,Exchange,Segment,"
            "Side,Quantity,Price,Trade Value,Trade Num\n"
            f"05/04/2024,10:15:00,Acme Ltd,{EQ},NSE,EQ,BUY,10,"
            "123.45,1234.50,T1\n"
            f"06/04/2024,11:00:00,Acme Ltd,{EQ},NSE,EQ,SELL,4,"
            "140.00,560.00,T2\n"
        ),
    },
    {
        "name": "upstox_fo_known_gap",
        "recipe": "upstox_equity_tradebook",
        "known_gap": (
            "Recipe fields Segment=ignore, so oracle imports the FO "
            "row as equity; Homefolio skips non-delivery segment "
            "rows with a warning (flagged design divergence)."
        ),
        "homefolio_event_count": 1,
        "csv": (
            "Trade Date,Trade Time,Scrip Name,ISIN,Exchange,Segment,"
            "Side,Quantity,Price,Trade Value,Trade Num\n"
            f"05/04/2024,10:15:00,Acme Ltd,{EQ},NSE,EQ,BUY,10,"
            "123.45,1234.50,T1\n"
            f"05/04/2024,10:20:00,Acme Ltd,{EQ},NFO,FO,BUY,50,"
            "20.00,1000.00,T2\n"
        ),
    },
    {
        "name": "kotak_neo_statement",
        "recipe": "kotak_neo_transaction_statement",
        "csv": (
            "Trade Date,Trade Time,Order Time,Security Name,ISIN,"
            "Exchange,Order Source,Transaction Type,Quantity,"
            "Market Rate,Total,GST,Brokerage,Misc.,Total Charges,"
            "STT/CTT\n"
            f"05/04/2024,10:15:00,10:14:00,Acme Ltd,{EQ},NSE,App,"
            "Buy,10,123.45,1234.50,1.80,10.00,0.20,12.00,1.00\n"
            f"06/04/2024,11:00:00,10:59:00,Acme Ltd,{EQ},NSE,App,"
            "Sell,4,140.00,560.00,0.90,10.00,0.10,11.00,0.56\n"
        ),
    },
]


def main() -> int:
    chavanni = Path(
        os.environ.get(
            "CHAVANNI_DIR", str(Path.home() / "workspace/analysis/chavanni")
        )
    )
    head = subprocess.run(
        ["git", "-C", str(chavanni), "rev-parse", "HEAD"],
        capture_output=True, text=True, check=True,
    ).stdout.strip()
    if head != EXPECTED_ORACLE_COMMIT:
        print(f"oracle HEAD {head} != pinned {EXPECTED_ORACLE_COMMIT}",
              file=sys.stderr)
        return 1
    sys.path.insert(0, str(chavanni / "src"))
    from chavanni.core.ingest.parsers.mapped import parse_with_recipe
    from chavanni.core.ingest.recipes.store import load_bundled_recipes

    recipes = {r.id: r for r in load_bundled_recipes()}
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    manifest_cases = []
    for case in CASES:
        data = case["csv"].encode()
        result = parse_with_recipe(
            None, data, case["name"] + ".csv", recipes[case["recipe"]]
        )
        events = []
        for ev in result.events:
            inst = result.instruments[ev.instrument_key]
            events.append({
                "event_type": ev.event_type,
                "trade_date": ev.trade_date.isoformat(),
                "isin": inst.isin,
                "kind": inst.kind,
                "quantity": str(ev.quantity),
                "price": None if ev.price is None else str(ev.price),
                "amount": None if ev.amount is None else str(ev.amount),
                "fees": str(ev.fees),
                "detail": {k: str(v) for k, v in sorted(ev.detail.items())},
            })
        expected = {
            "case": case["name"],
            "file": case["name"] + ".csv",
            "recipe": case["recipe"],
            "provenance": "oracle: mapped.py parse_with_recipe, "
                          "bundled recipe, pinned commit",
            "events": events,
            "warnings": list(result.warnings),
        }
        if "known_gap" in case:
            expected["known_gap"] = case["known_gap"]
            expected["homefolio_event_count"] = case["homefolio_event_count"]
        (OUT_DIR / (case["name"] + ".csv")).write_bytes(data)
        (OUT_DIR / (case["name"] + ".expected.json")).write_text(
            json.dumps(expected, indent=2, sort_keys=True) + "\n"
        )
        manifest_cases.append({
            "name": case["name"],
            "file": case["name"] + ".csv",
            "expected_file": case["name"] + ".expected.json",
            "fixture_sha256": hashlib.sha256(data).hexdigest(),
        })
        print(case["name"], len(events), "oracle events")
    manifest = {
        "oracle": {"commit": EXPECTED_ORACLE_COMMIT,
                   "parser": "mapped.py parse_with_recipe (bundled recipes)"},
        "cases": manifest_cases,
    }
    (OUT_DIR / "manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
