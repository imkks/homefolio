#!/usr/bin/env python3
"""Differential dedup fixtures: Homefolio (core/ingest) vs Chavanni oracle.

Area 5 (dedup) of the Homefolio<->Chavanni differential accuracy harness.

Oracle evidence (strongest available, NOT a reference calculation):
every expected value below is produced by executing the pinned Chavanni
oracle (~/workspace/analysis/chavanni @82c60bf, read-only) through its
real import pipeline -- preview_import + commit_import against a fresh
temporary SQLite DB per case, holdings read back with
load_ledger/compute_holdings/replay_lots. Nothing is hand-computed.

Entry seams, stated plainly:
- Zerodha tradebook / CDSL UDiFF steps are raw file bytes on BOTH sides
  (oracle detect_and_parse; Homefolio TabularParsers.parseCsv).
- CAMS CAS steps enter at the post-extraction seam both codebases share
  in their own tests: oracle cas_pdf._parse_mf_cas over a casparser-shaped
  dict (the seam Chavanni's tests/ingest/test_double_imports.py uses),
  Homefolio an authored ParseResult (ParsedTransaction/CancelledLeg).
  PDF extraction itself is a different harness area; dedup/preview/commit
  logic under test is fully real on both sides. The generator asserts the
  oracle's parsed events/cancelled legs match the authored Homefolio rows
  (type/date/quantity/amount) so the two inputs cannot silently drift.

Counts, defined once:
- committed: oracle ImportResult.inserted_events / Homefolio
  CommitPlan.entries.size
- duplicate/conflict/settles: preview status counts
  (oracle DiffEvent.status / Homefolio Classification)
- parserSkipped: input rows that never became a preview row
  (oracle: inputRows - diffEvents - cancelledLegs;
   Homefolio: ParseResult.skippedRows)
- cancelledRemovals: stored rows the commit removes as statement-
  cancelled (oracle len(preview.cancelled_event_ids) /
   Homefolio CommitPlan.cancelledRemovals.size)
- unitsAfter / finalUnits: exact signed units per ISIN after the step.
- oracleAlreadyImported is asserted exactly: core/ingest carries
  the same file-hash + parser-version already-imported layer
  (buildPreview committedFileKeys), and the Kotlin harness hashes
  each step's file identity and carries committed keys forward.

All data synthetic. Never reads ~/workspace/chavanni-run/.

Usage:
  ~/workspace/analysis/chavanni/.venv/bin/python \
      tools/differential/gen_dedup.py [--oracle PATH] [--out PATH]
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import tempfile
from decimal import Decimal
from pathlib import Path
from unittest.mock import patch

sys.dont_write_bytecode = True  # oracle tree is read-only

ORACLE_COMMIT = "82c60bf"
PAN = "ABCDE1234F"  # synthetic, same convention as both test suites
REL = "INE002A01018"
FUND = "INF879O01027"
ZH = "symbol,isin,trade_date,exchange,segment,trade_type,quantity,price,trade_id\n"


def zrow(symbol, isin, date, segment, side, qty, price, trade_id=""):
    exch = "NSE"
    return f"{symbol},{isin},{date},{exch},{segment},{side},{qty},{price},{trade_id}\n"


def cas_row(date, description, amount, units, type_, balance=None,
            disposition="transaction"):
    return {
        "date": date, "description": description, "amount": amount,
        "units": units, "nav": "125.0000", "type": type_,
        "balance": balance, "disposition": disposition,
    }


# CAS row specs shared by the cases below. Balances are the printed
# running balance a real detailed CAS carries; Homefolio's fingerprint
# includes it (identical SIPs whose balance progresses are distinct).
EARLIER = cas_row("2026-02-05", "Purchase - SIP", "5000.00", "50.000",
                  "PURCHASE_SIP", balance="50.000")
SIP = cas_row("2026-03-05", "Purchase - SIP", "5000.00", "40.000",
              "PURCHASE_SIP", balance="90.000")
SIP_ALONE = cas_row("2026-03-05", "Purchase - SIP", "5000.00", "40.000",
                    "PURCHASE_SIP", balance="40.000")
BOUNCE = cas_row("2026-03-08", "SIP Dishonoured", "-5000.00", "-40.000",
                 "REVERSAL", disposition="cancelled_reversal")
SIP_CANCELLED = dict(SIP, disposition="cancelled_original")

CDSL_UDIFF = (
    '"BO ID","1208160012345678"\n'
    f'"PAN","{PAN}"\n'
    '"Period","01-11-2026 to 30-11-2026"\n\n'
    '"Txn Date","Settlement ID","ISIN","Security Description",'
    '"Debit/Credit","Quantity","Current Balance","Counter Party BO ID",'
    '"Description"\n'
    f'"23-11-2026","2026221","{REL}","RELIANCE","CR","10.000","10",'
    '"1208160000000000","Market Purchase"\n'
)

CASES = [
    {
        "id": "same_zerodha_file_twice",
        "title": "Same synthetic tradebook imported twice: second import "
                 "is all duplicates, holdings unchanged",
        "isins": [REL],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 501)
             + zrow("RELIANCE", REL, "2026-04-11", "EQ", "buy", 5, "1310.00", 502)},
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 501)
             + zrow("RELIANCE", REL, "2026-04-11", "EQ", "buy", 5, "1310.00", 502)},
        ],
    },
    {
        "id": "overlapping_zerodha_statements",
        "title": "Overlapping tradebooks: shared trade deduped, new trade commits",
        "isins": [REL],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 501)
             + zrow("RELIANCE", REL, "2026-04-11", "EQ", "buy", 5, "1310.00", 502)},
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH
             + zrow("RELIANCE", REL, "2026-04-11", "EQ", "buy", 5, "1310.00", 502)
             + zrow("RELIANCE", REL, "2026-04-15", "EQ", "buy", 2, "1320.00", 503)},
        ],
    },
    {
        "id": "overlapping_cas_statements",
        "title": "Overlapping CAMS CAS statements: shared SIP deduped, "
                 "new SIP commits",
        "isins": [FUND],
        "steps": [
            {"kind": "cams_cas", "fileName": "cas-a.pdf", "opening": "0.000",
             "rows": [EARLIER, SIP]},
            {"kind": "cams_cas", "fileName": "cas-b.pdf", "opening": "50.000",
             "rows": [SIP, cas_row("2026-04-05", "Purchase - SIP", "5000.00",
                                    "45.000", "PURCHASE_SIP",
                                    balance="135.000")]},
        ],
    },
    {
        "id": "twin_identical_trades_no_trade_id",
        "title": "Twin identical trades in one tradebook (no trade id, "
                 "occurrence copies): both commit; re-import duplicates both",
        "isins": [REL],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy",
                                  10, "1300.00") * 2},
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy",
                                  10, "1300.00") * 2 + "\n"},
        ],
    },
    {
        "id": "twin_identical_trades_distinct_trade_ids",
        "title": "Twin identical trades with distinct trade ids: both "
                 "commit; re-import duplicates both",
        "isins": [REL],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 501)
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 502)},
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 501)
             + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy", 10, "1300.00", 502)
             + "\n"},
        ],
    },
    {
        "id": "twin_same_trade_id_intra_file",
        "title": "Same trade id twice in one file: parser drops the repeat "
                 "(parserSkipped=1); re-import duplicates the survivor",
        "isins": [REL],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy",
                                  10, "1300.00", 501) * 2},
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH + zrow("RELIANCE", REL, "2026-04-10", "EQ", "buy",
                                  10, "1300.00", 501) * 2 + "\n"},
        ],
    },
    {
        "id": "cross_source_cas_then_zerodha_mf",
        "title": "Same MF purchase in CAMS CAS then Zerodha MF tradebook: "
                 "oracle behaviour recorded as-is",
        "isins": [FUND],
        "steps": [
            {"kind": "cams_cas", "fileName": "cas-a.pdf", "opening": "0.000",
             "rows": [SIP_ALONE]},
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-MF.csv",
             "content": ZH + zrow("PPFCF", FUND, "2026-03-05", "MF", "buy",
                                  40, "125.00", 777)},
        ],
    },
    {
        "id": "cross_source_zerodha_mf_then_cas",
        "title": "Same MF purchase in Zerodha MF tradebook then CAMS CAS: "
                 "oracle behaviour recorded as-is (asymmetric with the "
                 "reverse order)",
        "isins": [FUND],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-MF.csv",
             "content": ZH + zrow("PPFCF", FUND, "2026-03-05", "MF", "buy",
                                  40, "125.00", 777)},
            {"kind": "cams_cas", "fileName": "cas-a.pdf", "opening": "0.000",
             "rows": [SIP_ALONE]},
        ],
    },
    {
        "id": "cross_source_tradebook_then_cdsl_cas_settles",
        "title": "Equity buy in tradebook, delivery credit in CDSL CAS: "
                 "settles, no double count; same CDSL file again",
        "isins": [REL],
        "steps": [
            {"kind": "zerodha_csv", "fileName": "tradebook-AB1234-EQ.csv",
             "content": ZH + zrow("RELIANCE", REL, "2026-11-20", "EQ", "buy",
                                  10, "2950.50", 501)},
            {"kind": "cdsl_csv", "fileName": "nov.csv", "content": CDSL_UDIFF},
            {"kind": "cdsl_csv", "fileName": "nov.csv", "content": CDSL_UDIFF},
        ],
    },
    {
        "id": "cancelled_leg_removal_and_reimport",
        "title": "Statement A imports a SIP; statement B shows it "
                 "dishonoured (cancelled-leg removal); re-importing A "
                 "must not resurrect it; re-importing B removes nothing twice",
        "isins": [FUND],
        "steps": [
            {"kind": "cams_cas", "fileName": "cas-a.pdf", "opening": "0.000",
             "rows": [EARLIER, SIP]},
            {"kind": "cams_cas", "fileName": "cas-b.pdf", "opening": "0.000",
             "rows": [EARLIER, SIP_CANCELLED, BOUNCE]},
            {"kind": "cams_cas", "fileName": "cas-a-again.pdf",
             "opening": "0.000", "rows": [EARLIER, SIP]},
            {"kind": "cams_cas", "fileName": "cas-b-again.pdf",
             "opening": "0.000",
             "rows": [EARLIER, SIP_CANCELLED, BOUNCE]},
        ],
    },
    {
        "id": "identical_sip_amounts_different_dates",
        "title": "Identical SIP amounts/units on different dates are not "
                 "deduped; re-import duplicates both",
        "isins": [FUND],
        "steps": [
            {"kind": "cams_cas", "fileName": "cas-sip.pdf", "opening": "0.000",
             "rows": [EARLIER,
                      cas_row("2026-03-05", "Purchase - SIP", "5000.00",
                              "50.000", "PURCHASE_SIP", balance="100.000")]},
            {"kind": "cams_cas", "fileName": "cas-sip-again.pdf",
             "opening": "0.000",
             "rows": [EARLIER,
                      cas_row("2026-03-05", "Purchase - SIP", "5000.00",
                              "50.000", "PURCHASE_SIP", balance="100.000")]},
        ],
    },
    {
        "id": "identical_sip_same_date_twins_balance_progresses",
        "title": "Two identical same-day SIP mandates (printed balance "
                 "progresses 40 -> 80): both commit; re-import duplicates both",
        "isins": [FUND],
        "steps": [
            {"kind": "cams_cas", "fileName": "cas-twins.pdf",
             "opening": "0.000",
             "rows": [SIP_ALONE,
                      cas_row("2026-03-05", "Purchase - SIP", "5000.00",
                              "40.000", "PURCHASE_SIP", balance="80.000")]},
            {"kind": "cams_cas", "fileName": "cas-twins-again.pdf",
             "opening": "0.000",
             "rows": [SIP_ALONE,
                      cas_row("2026-03-05", "Purchase - SIP", "5000.00",
                              "40.000", "PURCHASE_SIP", balance="80.000")]},
        ],
    },
]


def norm_dec(value: Decimal) -> str:
    return format(value.normalize(), "f") if value != 0 else "0"


def hf_cas_step(step: dict) -> dict:
    """Authored Homefolio ParseResult for a CAS step, from the row specs."""
    transactions, cancelled = [], []
    for row in step["rows"]:
        if row["disposition"] == "transaction":
            transactions.append({
                "source": "CAMS_CAS", "isin": FUND,
                "name": "Parag Parikh Flexi Cap Fund - Direct Plan - Growth",
                "folioMasked": "XXXXXX3847", "accountMasked": "XXXXXX3847",
                "panMasked": "XXXXX1234F", "type": "PURCHASE",
                "tradeDate": row["date"],
                "quantity": norm_dec(abs(Decimal(row["units"]))),
                "price": norm_dec(Decimal(row["nav"])),
                "amount": norm_dec(abs(Decimal(row["amount"]))),
                "currency": "INR", "balance": row["balance"],
                "amc": "PPFAS Mutual Fund",
            })
        else:
            cancelled.append({
                "accountKey": "mf_folio:PPFAS Mutual Fund:10293847/01",
                "instrumentKey": FUND,
                # Cancelled legs carry the oracle TXN_MAP
                # event_type (BUY for a cancelled SIP), exactly
                # as Homefolio's parser records them.
                "eventType": ("BUY" if row["disposition"]
                              == "cancelled_original" else "TRANSFER_OUT"),
                "tradeDate": row["date"],
                "quantity": norm_dec(abs(Decimal(row["units"]))),
                "amount": norm_dec(abs(Decimal(row["amount"]))),
                "folioMasked": "XXXXXX3847", "panMasked": "XXXXX1234F",
            })
    return {"transactions": transactions, "cancelled": cancelled}


def oracle_cas_dict(step: dict) -> dict:
    rows = step["rows"]
    opening = Decimal(step["opening"])
    close = opening + sum(Decimal(r["units"]) for r in rows)
    return {
        "statement_period": {"from": "01-Jan-2026", "to": "31-Mar-2026"},
        "file_type": "CAMS", "cas_type": "DETAILED",
        "investor_info": {"name": "Aarav Sharma", "email": "a@example.test"},
        "folios": [{
            "folio": "10293847/01", "amc": "PPFAS Mutual Fund", "PAN": PAN,
            "schemes": [{
                "scheme": "Parag Parikh Flexi Cap Fund - Direct Plan - Growth",
                "isin": FUND, "open": step["opening"], "close": str(close),
                "valuation": {"date": "2026-03-31", "nav": "100", "value": "0"},
                "transactions": [
                    {"date": r["date"], "description": r["description"],
                     "amount": r["amount"], "units": r["units"],
                     "nav": r["nav"], "type": r["type"]}
                    for r in rows
                ],
            }],
        }],
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--oracle", default=str(
        Path.home() / "workspace/analysis/chavanni"))
    ap.add_argument("--out", default=None)
    args = ap.parse_args()
    oracle = Path(args.oracle)
    head = subprocess.run(
        ["git", "-C", str(oracle), "rev-parse", "--short", "HEAD"],
        capture_output=True, text=True, check=True).stdout.strip()
    if head != ORACLE_COMMIT:
        raise SystemExit(f"oracle HEAD {head} != pinned {ORACLE_COMMIT}")
    repo = Path(__file__).resolve().parents[2]
    out = Path(args.out) if args.out else (
        repo / "core/ingest/src/test/resources/differential/dedup"
        / "dedup_cases.json")

    sys.path.insert(0, str(oracle / "src"))
    from chavanni.core.config import Config
    from chavanni.core.db.connect import connect_rw
    from chavanni.core.db.migrate import migrate
    from chavanni.core.ingest.child_jobs import (
        statement_from_jsonable, statement_to_jsonable)
    from chavanni.core.ingest.parsers import cas_pdf
    from chavanni.core.ingest.pipeline import commit_import, preview_import
    from chavanni.core.ingest.pipeline.common import pan_confirmation_required
    from chavanni.core.ledger.engine import (
        compute_holdings, load_ledger, replay_lots)

    def units(conn, isins):
        ledger = load_ledger(conn)
        holdings = compute_holdings(ledger, replay_lots(ledger))
        return {isin: norm_dec(sum(
            (h.units for h in holdings if h.isin == isin), Decimal(0)))
            for isin in isins}

    out_cases = []
    for case in CASES:
        with tempfile.TemporaryDirectory(prefix="chavanni-dedup-") as td:
            base = Path(td)
            cfg = Config.load(data_dir=base / "data", config_dir=base / "cfg")
            cfg.ensure_dirs()
            migrate(cfg.db_path)
            conn = connect_rw(cfg.db_path)
            steps_out = []
            for step in case["steps"]:
                if step["kind"] == "cams_cas":
                    parsed = cas_pdf._parse_mf_cas(
                        oracle_cas_dict(step), source_kind="cas_cams",
                        parser_version="differential-dedup")
                    parsed = statement_from_jsonable(json.loads(json.dumps(
                        statement_to_jsonable(parsed))))
                    hf = hf_cas_step(step)
                    # The authored Homefolio rows must be the same
                    # post-extraction facts the oracle parser produced.
                    oracle_txs = sorted(
                        (e.event_type, e.trade_date.isoformat(),
                         norm_dec(abs(e.quantity)),
                         norm_dec(abs(e.amount))) for e in parsed.events)
                    hf_txs = sorted(
                        ("BUY" if t["type"] == "PURCHASE" else t["type"],
                         t["tradeDate"], t["quantity"], t["amount"])
                        for t in hf["transactions"])
                    assert oracle_txs == hf_txs, (
                        case["id"], oracle_txs, hf_txs)
                    oracle_cancelled = sorted(
                        (e.event_type, e.trade_date.isoformat(),
                         norm_dec(abs(e.quantity)),
                         norm_dec(abs(e.amount)))
                        for e in parsed.cancelled)
                    # Both sides carry the TXN_MAP event_type
                    # for cancelled legs (BUY, TRANSFER_OUT).
                    hf_cancelled = sorted(
                        (c["eventType"], c["tradeDate"],
                         c["quantity"], c["amount"])
                        for c in hf["cancelled"])
                    assert oracle_cancelled == hf_cancelled, (
                        case["id"], oracle_cancelled, hf_cancelled)
                    raw = f"%PDF {step['fileName']}".encode()
                    with patch(
                            "chavanni.core.ingest.pipeline.preview"
                            ".detect_and_parse", return_value=parsed):
                        preview = preview_import(conn, raw, step["fileName"])
                    input_rows = len(step["rows"])
                    cancelled_legs = len(parsed.cancelled)
                    step_out = {k: step[k] for k in
                                ("kind", "fileName", "opening", "rows")}
                    step_out["homefolio"] = hf
                else:
                    raw = step["content"].encode()
                    preview = preview_import(conn, raw, step["fileName"])
                    # Zerodha: header + data rows. CDSL UDiFF fixture:
                    # preamble + header + exactly one transaction row.
                    input_rows = (
                        len([ln for ln in step["content"].splitlines()
                             if ln.strip()]) - 1
                        if step["kind"] == "zerodha_csv" else 1)
                    cancelled_legs = len(preview.cancelled_event_ids)
                    step_out = {k: step[k] for k in
                                ("kind", "fileName", "content")}
                pans = {u.account_key: PAN
                        for u in preview.unconfirmed_accounts
                        if pan_confirmation_required(u)}
                result = commit_import(conn, cfg, preview, raw,
                                       pan_confirmations=pans)
                statuses = [d.status for d in preview.diff_events]
                step_out["expected"] = {
                    "statuses": statuses,
                    "committed": result.inserted_events,
                    "duplicate": statuses.count("duplicate"),
                    "conflict": statuses.count("conflict"),
                    "settles": statuses.count("settles"),
                    "parserSkipped": (input_rows - len(statuses)
                                      - cancelled_legs
                                      if step["kind"] == "cams_cas"
                                      else input_rows - len(statuses)),
                    "cancelledRemovals": len(preview.cancelled_event_ids),
                    "oracleAlreadyImported": preview.already_imported,
                    "unitsAfter": units(conn, case["isins"]),
                }
                steps_out.append(step_out)
            conn.close()
        out_cases.append({
            "id": case["id"], "title": case["title"],
            "oracle": "oracle-executed: preview_import+commit_import on a "
                      "fresh temp DB; holdings via compute_holdings",
            "steps": steps_out,
            "expectedFinalUnits": steps_out[-1]["expected"]["unitsAfter"],
        })
        print(case["id"],
              [(s["expected"]["statuses"], s["expected"]["committed"],
                s["expected"]["cancelledRemovals"],
                s["expected"]["unitsAfter"]) for s in steps_out])

    doc = {
        "area": "dedup",
        "oracleCommit": ORACLE_COMMIT,
        "evidence": "oracle-executed (Chavanni preview_import+commit_import, "
                    "fresh temp DB per case); CAS steps enter at the "
                    "post-extraction seam (cas_pdf._parse_mf_cas dict / "
                    "authored Homefolio ParseResult, cross-asserted in "
                    "the generator); Zerodha/CDSL steps are raw file "
                    "bytes on both sides",
        "generator": "tools/differential/gen_dedup.py",
        "cases": out_cases,
    }
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(doc, indent=2) + "\n")
    print("wrote", out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
