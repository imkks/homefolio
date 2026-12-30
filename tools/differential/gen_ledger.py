#!/usr/bin/env python3
"""Differential accuracy harness, area 3: ledger / overview computation.

Feeds identical SYNTHETIC event sets to the oracle and records what it
computes, so the Homefolio core/ledger unit test
(`DifferentialLedgerTest`) can replay the same events through
HoldingsProjector + Analytics + Overview + Returns/Xirr and compare.

Oracle (read-only, never modified):
  Chavanni v0.7.0 @82c60bf, imported from
  ~/workspace/analysis/chavanni/src with its .venv python.
  The ledger is built IN MEMORY (models.Ledger / Account / Instrument /
  LedgerEvent / CorporateAction / PricePoint) exactly the way
  Chavanni's own tests build one (tests/portfolio/test_analytics.py
  `make_ledger`); no database, no network, no real data.
  ~/workspace/chavanni-run/ is never touched.

  Expected values come from the real oracle code paths:
    * engine.replay_lots            (FIFO lots, closed matches,
                                     speculative/intraday matches)
    * engine.compute_holdings       (per-instrument aggregation,
                                     avg cost, market value, day change,
                                     unrealised gain)
    * analytics.returns.portfolio_totals   (net worth / invested / gain /
                                     cost-unknown / unpriced / XIRR)
    * analytics.returns.day_change_summary
    * analytics.returns.portfolio_cashflows + returns_left_out
      (the exact cashflow list portfolio_totals feeds to xirr(),
       recomputed with the same left-out rule; the generator asserts
       xirr(cashflows) reproduces portfolio_totals' XIRR, and fails
       loudly otherwise)

Evidence strength / honesty labels (per case, in the JSON):
  * provenance "oracle": every expected number above is oracle output.
  * The one derived figure is `xirr.precise_rate`: the oracle's
    rate_pct is quantised to 0.1 percentage point (returns.xirr rounds
    to 1 decimal place), so a 1e-4-absolute rate comparison against it
    would be comparing against rounding, not accuracy. precise_rate is
    solved here by bisection / simple-return on the ORACLE cashflow
    list (ACT/365, same convention) and is labelled
    "reference_solver_on_oracle_cashflows" -- weaker than oracle, used
    only for the tight tolerance; the oracle rate_pct is also recorded
    and asserted within its own quantisation bound (0.051pp).
  * Representation mappings (same economics, different event model)
    are named in each case's `mapping_notes`, e.g. Chavanni SWITCH_OUT/
    SWITCH_IN vs Homefolio Sell/Buy; Chavanni CorporateAction SPLIT/
    BONUS (instrument-level) vs a Homefolio Split/Bonus event in the
    holding account; a CAS opening balance that tradebook lots already
    explain is represented post-reconciliation on BOTH sides (oracle:
    OPENING_LOT quantity=remainder with statement_units/
    statement_explained set, as load_ledger produces; Homefolio:
    OpeningLot of the remainder only, or no event when fully
    explained). This harness therefore proves projection/overview
    given reconciled events; it does NOT prove import reconciliation
    itself (that is the CAS/tradebook differential areas).
  * Known gaps are pinned, not dropped and not asserted loosely:
    merger/demerger cases carry full oracle expectations with
    hf_status "known_gap" (Homefolio's event model has no merger/
    demerger type -- classified missing in
    docs/parity-loop-2026-12-30.md). The dividend-reinvestment
    case is fully asserted: Chavanni treats DIVIDEND_REINVEST as
    internal (no external cashflow, dividend income), and
    Homefolio's DividendReinvest event now matches it.

Tolerances (asserted in DifferentialLedgerTest, stated here so the
fixtures carry them): units exact; money (avg cost per unit, invested,
market value, day change, realised/unrealised gain, cashflows) within
1 paisa (0.01); percentages within 0.01 percentage point; XIRR precise
rate within 1e-4 absolute, oracle rate_pct within 0.051pp.

Outputs (deterministic, sorted keys, no timestamps):
  core/ledger/src/test/resources/differential/ledger/<case>.json
  core/ledger/src/test/resources/differential/ledger/index.json

Run (light, python only, NO Gradle):
  ~/workspace/analysis/chavanni/.venv/bin/python tools/differential/gen_ledger.py
from anywhere (paths resolve relative to this file).
"""

from __future__ import annotations

import json
import sys
from datetime import date
from decimal import Decimal
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
OUT_DIR = REPO / "core/ledger/src/test/resources/differential/ledger"
CHAVANNI_SRC = Path.home() / "workspace/analysis/chavanni/src"
sys.path.insert(0, str(CHAVANNI_SRC))

from chavanni.core.analytics.returns import (  # noqa: E402
    day_change_summary,
    dividend_cash_received,
    portfolio_cashflows,
    portfolio_totals,
    returns_left_out,
    xirr,
)
from chavanni.core.ledger.engine import compute_holdings, replay_lots  # noqa: E402
from chavanni.core.ledger.models import (  # noqa: E402
    Account,
    CorporateAction,
    Instrument,
    Ledger,
    LedgerEvent,
    PanInfo,
    PricePoint,
)

PAN = "ABCDE1234F"  # synthetic placeholder, existing fixture convention
D = Decimal
ZERO = D("0")

TOLERANCES = {
    "units": "exact",
    "money_inr": "0.01",
    "percent_points": "0.01",
    "xirr_precise_rate_abs": "0.0001",
    "xirr_oracle_rate_pct_abs_pp": "0.051",
}

# ---------------------------------------------------------------------------
# Case definitions. One synthetic event set per case; the same JSON input
# block is replayed by the Kotlin test through the Homefolio model.
# Event kinds: buy, sell, switch_out, switch_in, dividend,
# dividend_reinvest, opening, transfer_out_depository, split, bonus,
# merger, demerger. `amount` is the gross total (fees separate, as in
# Chavanni); when absent it is quantity*price.
# ---------------------------------------------------------------------------

EQ = {"key": "eq", "kind": "equity", "name": "Synthetic Equity One",
      "isin": "INE000A01001", "ticker": "SYNEQ1"}
EQ2 = {"key": "eq2", "kind": "equity", "name": "Synthetic Equity Two",
       "isin": "INE000A01002", "ticker": "SYNEQ2"}
FUND = {"key": "fund", "kind": "mutual_fund", "name": "Synthetic Fund Growth",
        "isin": "INF000A01001", "amfi": "100001", "option": "growth"}
FUND_B = {"key": "fund_b", "kind": "mutual_fund", "name": "Synthetic Fund B IDCW",
          "isin": "INF000A01002", "amfi": "100002", "option": "idcw"}
NEWCO = {"key": "newco", "kind": "equity", "name": "Synthetic NewCo",
         "isin": "INE000A01005", "ticker": "SYNNEW"}

BROKER = {"key": "broker", "kind": "broker"}
DEMAT = {"key": "demat", "kind": "demat"}
FOLIO1 = {"key": "folio1", "kind": "mf_folio"}
FOLIO2 = {"key": "folio2", "kind": "mf_folio"}


def px(instrument, current, prev=None, current_date="2025-12-31",
       prev_date="2025-12-30"):
    return {"instrument": instrument, "current": current, "prev": prev,
            "current_date": current_date, "prev_date": prev_date}


CASES = [
    {
        "id": "fifo_partial_sell_fees",
        "title": "FIFO partial sell across two lots, with buy/sell fees",
        "covers": ["buy", "sell", "fifo", "partial_sell", "realised_gain",
                   "fees", "day_change", "xirr"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "fees": "10", "source": "broker_tradebook"},
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-06-03", "quantity": "50", "price": "12",
             "fees": "6", "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-01-02", "quantity": "120", "price": "15",
             "fees": "18", "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "20", "19")],
    },
    {
        "id": "fifo_paisa_allocation",
        "title": "Paisa allocation: 3 units for Rs100 sold one at a time",
        "covers": ["fifo", "partial_sell", "paisa_rounding", "realised_gain"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "3", "price": "33.333333",
             "amount": "100", "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-01-02", "quantity": "1", "price": "40",
             "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-02-03", "quantity": "1", "price": "41",
             "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "50", "49")],
        "notes": ["Oracle allocates the residual paisa to the second "
                  "slice (33.33 + 33.34); Homefolio's scale-8 split "
                  "rounds both slices to 33.33 by inspection, so "
                  "realised gain may differ by exactly 1 paisa -- "
                  "inside the stated money tolerance, recorded here "
                  "rather than hidden."],
    },
    {
        "id": "intraday_netting_fees",
        "title": "Same-day buy/sell nets intraday; older lot untouched",
        "covers": ["intraday_netting", "speculative", "fees", "xirr"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "10", "price": "100",
             "source": "broker_tradebook"},
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "10", "price": "110",
             "fees": "11", "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "10", "price": "120",
             "fees": "12", "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "130", "125")],
    },
    {
        "id": "intraday_partial_net_buy",
        "title": "Partial intraday match leaves a net-buy lot at split cost",
        "covers": ["intraday_netting", "speculative", "paisa_split"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "10", "price": "100",
             "source": "broker_tradebook"},
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "3", "price": "33.333333",
             "amount": "100", "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "1", "price": "40",
             "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "120", "118")],
    },
    {
        "id": "intraday_net_sell_consumes_oldest",
        "title": "Net sell after intraday match consumes oldest lots FIFO",
        "covers": ["intraday_netting", "speculative", "fifo", "realised_gain"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "10", "price": "100",
             "source": "broker_tradebook"},
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "4", "price": "110",
             "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "10", "price": "120",
             "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "130", "125")],
    },
    {
        "id": "split_then_partial_sell",
        "title": "2:1 split scales units, cost preserved; sell after split",
        "covers": ["split", "fifo", "realised_gain", "avg_cost"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "101", "price": "100",
             "source": "broker_tradebook"},
            {"kind": "split", "account": "broker", "instrument": "eq",
             "date": "2025-02-03", "ratio_num": "2", "ratio_den": "1"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-06-02", "quantity": "102", "price": "60",
             "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "65", "63")],
        "mapping_notes": ["Oracle: instrument-level CorporateAction "
                          "SPLIT. Homefolio: Split event in the holding "
                          "account (its projection applies a corporate "
                          "action per account)."],
    },
    {
        "id": "bonus_equity_whole_unit_floor",
        "title": "1:2 equity bonus floors to whole shares, nil-cost lot",
        "covers": ["bonus", "whole_unit_floor", "avg_cost"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "101", "price": "100",
             "source": "broker_tradebook"},
            {"kind": "bonus", "account": "broker", "instrument": "eq",
             "date": "2025-02-03", "ratio_num": "1", "ratio_den": "2",
             "allotment_date": "2025-02-10"},
        ],
        "prices": [px("eq", "60", "58")],
        "mapping_notes": ["Oracle: CorporateAction BONUS with allotment "
                          "date; bonus lot starts on allotment date. "
                          "Homefolio: Bonus event dated the credit "
                          "(allotment) date."],
    },
    {
        "id": "bonus_mf_fractional",
        "title": "1:2 MF bonus keeps fractional units",
        "covers": ["bonus", "fractional_units", "mutual_fund"],
        "accounts": [FOLIO1], "instruments": [FUND],
        "events": [
            {"kind": "buy", "account": "folio1", "instrument": "fund",
             "date": "2024-01-02", "quantity": "100.5", "price": "10",
             "amount": "1005", "source": "cas_mf"},
            {"kind": "bonus", "account": "folio1", "instrument": "fund",
             "date": "2025-02-03", "ratio_num": "1", "ratio_den": "2",
             "allotment_date": "2025-02-10"},
        ],
        "prices": [px("fund", "8", "7.8")],
        "mapping_notes": ["MF previous price is the prior stored NAV "
                          "(prev_date), not a prev_close field; the "
                          "generator emits two NAV points for funds and "
                          "a prev_close for equities, matching "
                          "compute_holdings' day-change rule."],
    },
    {
        "id": "dividend_idcw_payout",
        "title": "IDCW payout dividend is income + cashflow, units unchanged",
        "covers": ["dividend", "idcw", "income", "xirr"],
        "accounts": [FOLIO1], "instruments": [FUND_B],
        "events": [
            {"kind": "buy", "account": "folio1", "instrument": "fund_b",
             "date": "2024-01-02", "quantity": "250", "price": "20",
             "source": "cas_mf"},
            {"kind": "dividend", "account": "folio1", "instrument": "fund_b",
             "date": "2025-06-02", "amount": "500", "source": "cas_mf"},
            {"kind": "dividend", "account": "folio1", "instrument": "fund_b",
             "date": "2025-09-01", "amount": "250", "fees": "25",
             "source": "cas_mf"},
        ],
        "prices": [px("fund_b", "22", "21.5")],
        "mapping_notes": ["Oracle DIVIDEND amount is gross with fees "
                          "separate (cash received = amount - fees); "
                          "Homefolio Dividend amount is the net cash "
                          "received."],
    },
    {
        "id": "dividend_reinvest",
        "title": "IDCW reinvestment credits units (internal, income)",
        "covers": ["dividend", "idcw", "reinvest"],
        "accounts": [FOLIO1], "instruments": [FUND_B],
        "events": [
            {"kind": "buy", "account": "folio1", "instrument": "fund_b",
             "date": "2024-01-02", "quantity": "250", "price": "20",
             "source": "cas_mf"},
            {"kind": "dividend_reinvest", "account": "folio1",
             "instrument": "fund_b", "date": "2025-06-02",
             "quantity": "25", "price": "20", "amount": "500",
             "source": "cas_mf"},
        ],
        "prices": [px("fund_b", "22", "21.5")],
        "mapping_notes": ["Homefolio replay maps dividend_reinvest to "
                          "the DividendReinvest event: buy-like lot, "
                          "dividend income, no external cashflow."],
    },
    {
        "id": "switch_between_funds",
        "title": "Switch out of fund A (realised gain) into fund B",
        "covers": ["switch", "realised_gain", "xirr", "day_change"],
        "accounts": [FOLIO1], "instruments": [FUND, FUND_B],
        "events": [
            {"kind": "buy", "account": "folio1", "instrument": "fund",
             "date": "2024-01-02", "quantity": "1000", "price": "10",
             "source": "cas_mf"},
            {"kind": "switch_out", "account": "folio1", "instrument": "fund",
             "date": "2025-01-02", "quantity": "400", "price": "12.5",
             "amount": "5000", "source": "cas_mf"},
            {"kind": "switch_in", "account": "folio1", "instrument": "fund_b",
             "date": "2025-01-02", "quantity": "250", "price": "20",
             "amount": "5000", "source": "cas_mf"},
        ],
        "prices": [px("fund", "15", "14.5"), px("fund_b", "22", "21")],
        "mapping_notes": ["Oracle SWITCH_OUT/SWITCH_IN; Homefolio "
                          "Sell/Buy (current ingest mapping). Both "
                          "engines emit gross switch legs as cashflows "
                          "on the same date."],
    },
    {
        "id": "multi_folio_same_scheme",
        "title": "Same scheme in two folios aggregates to one holding",
        "covers": ["multi_folio", "aggregation", "fractional_units",
                   "day_change"],
        "accounts": [FOLIO1, FOLIO2], "instruments": [FUND],
        "events": [
            {"kind": "buy", "account": "folio1", "instrument": "fund",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "cas_mf"},
            {"kind": "buy", "account": "folio2", "instrument": "fund",
             "date": "2024-06-03", "quantity": "50.5", "price": "12",
             "amount": "606", "source": "cas_mf"},
        ],
        "prices": [px("fund", "15", "14.5")],
    },
    {
        "id": "cas_tradebook_opening_fully_explained",
        "title": "CAS opening fully explained by tradebook lots: no double count",
        "covers": ["cas_tradebook_pooling", "opening_explained",
                   "no_double_count"],
        "accounts": [DEMAT], "instruments": [EQ],
        "sanity_units": {"eq": "100"},
        "events": [
            {"kind": "buy", "account": "demat", "instrument": "eq",
             "date": "2024-01-02", "quantity": "60", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "buy", "account": "demat", "instrument": "eq",
             "date": "2024-06-03", "quantity": "40", "price": "12",
             "source": "broker_tradebook"},
            {"kind": "opening", "account": "demat", "instrument": "eq",
             "date": "2025-01-02", "quantity": "0",
             "statement_units": "100", "statement_explained": "100",
             "source": "cas_cdsl"},
        ],
        "prices": [px("eq", "15", "14")],
        "mapping_notes": ["Tradebook buys are shown settled into the "
                          "demat account: that is the post-load_ledger "
                          "state in Chavanni (settlement derivation "
                          "moves broker trades into the linked demat; "
                          "replay then re-derives the statement "
                          "opening's added units as 0). Homefolio "
                          "emits no OpeningLot for a fully explained "
                          "balance (quantity must be > 0). The "
                          "settlement/reconciliation derivation itself "
                          "is import-layer behaviour, not asserted "
                          "here; linked pooling across broker/demat "
                          "accounts is asserted by the disposal cases."],
    },
    {
        "id": "cas_tradebook_opening_partial_explained",
        "title": "CAS opening partly explained: unknown-cost remainder only",
        "covers": ["cas_tradebook_pooling", "opening_explained",
                   "unknown_cost", "xirr_left_out"],
        "accounts": [DEMAT], "instruments": [EQ],
        "sanity_units": {"eq": "130"},
        "events": [
            {"kind": "buy", "account": "demat", "instrument": "eq",
             "date": "2024-01-02", "quantity": "60", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "buy", "account": "demat", "instrument": "eq",
             "date": "2024-06-03", "quantity": "40", "price": "12",
             "source": "broker_tradebook"},
            {"kind": "opening", "account": "demat", "instrument": "eq",
             "date": "2025-01-02", "quantity": "30",
             "statement_units": "130", "statement_explained": "100",
             "source": "cas_cdsl"},
        ],
        "prices": [px("eq", "15", "14")],
        "mapping_notes": ["Remainder 30 units unknown cost/date on both "
                          "sides; invested/gain/XIRR must stay unknown, "
                          "never known-only subtotals."],
    },
    {
        "id": "cas_demat_disposal_pools_tradebook",
        "title": "Priced demat disposal pools same-PAN broker tradebook lots",
        "covers": ["cas_tradebook_pooling", "linked_pooling",
                   "realised_gain"],
        "accounts": [BROKER, DEMAT], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "sell", "account": "demat", "instrument": "eq",
             "date": "2025-01-02", "quantity": "60", "price": "15",
             "source": "cas_cdsl", "depository": True},
        ],
        "prices": [px("eq", "16", "15.5")],
        "mapping_notes": ["Homefolio: broker and demat are both DEMAT "
                          "accounts of one person; ProjectionContext "
                          "pooling draws the broker lot."],
    },
    {
        "id": "cas_demat_unpriced_debit_pools",
        "title": "Unpriced depository debit pools lots; gain/XIRR unknown",
        "covers": ["cas_tradebook_pooling", "linked_pooling",
                   "unknown_proceeds", "xirr_left_out"],
        "accounts": [BROKER, DEMAT], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "transfer_out_depository", "account": "demat",
             "instrument": "eq", "date": "2025-01-02", "quantity": "60",
             "source": "cas_cdsl"},
        ],
        "prices": [px("eq", "15", "14")],
        "mapping_notes": ["Oracle TRANSFER_OUT depository row (market-"
                          "sale narration, no price): closed match with "
                          "sale_price_known=false. Homefolio: Sell with "
                          "unknown price, CAS_IMPORT source, pooling "
                          "consumes the broker lot; realised gain null."],
    },
    {
        "id": "unpriced_and_unknown_cost_exclusion",
        "title": "Unpriced + priced-unknown-cost holdings excluded correctly",
        "covers": ["unpriced_exclusion", "unknown_cost", "multi_folio",
                   "day_change_denominator", "xirr_left_out"],
        "accounts": [FOLIO1, FOLIO2, BROKER],
        "instruments": [FUND, FUND_B, EQ2],
        "events": [
            {"kind": "buy", "account": "folio1", "instrument": "fund",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "cas_mf"},
            {"kind": "buy", "account": "folio2", "instrument": "fund",
             "date": "2024-06-03", "quantity": "50.5", "price": "12",
             "amount": "606", "source": "cas_mf"},
            {"kind": "opening", "account": "folio1", "instrument": "fund_b",
             "date": "2025-01-02", "quantity": "20",
             "statement_units": "20", "source": "cas_mf"},
            {"kind": "buy", "account": "broker", "instrument": "eq2",
             "date": "2024-03-01", "quantity": "10", "price": "100",
             "source": "broker_tradebook"},
        ],
        "prices": [px("fund", "15", "14.5"), px("fund_b", "20", "19")],
        "notes": ["eq2 has no price: excluded from net worth/invested/"
                  "gain/day-change and left out of XIRR entirely."],
    },
    {
        "id": "opening_lot_known_cost_and_date",
        "title": "Opening lot with entered cost + acquisition date",
        "covers": ["opening_lot", "known_cost", "xirr_cashflow_date"],
        "sanity_units": {"fund": "150"},
        "accounts": [FOLIO1], "instruments": [FUND],
        "events": [
            {"kind": "opening", "account": "folio1", "instrument": "fund",
             "date": "2025-01-02", "quantity": "100", "amount": "800",
             "statement_units": "100",
             "acquired_date": "2023-01-02", "source": "cas_mf"},
            {"kind": "buy", "account": "folio1", "instrument": "fund",
             "date": "2025-06-03", "quantity": "50", "price": "12",
             "source": "cas_mf"},
        ],
        "prices": [px("fund", "15", "14.5")],
        "mapping_notes": ["Cashflow for the opening lot falls on the "
                          "acquisition date, not the statement date, "
                          "on both sides. FIFO order follows "
                          "acquisition date."],
    },
    {
        "id": "short_period_xirr_not_annualised",
        "title": "Under-one-year span: simple return, not annualised",
        "covers": ["xirr", "short_period", "partial_sell"],
        "as_of": "2025-07-01",
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2025-01-02", "quantity": "100", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-04-01", "quantity": "40", "price": "12",
             "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "13", "12.5", current_date="2025-06-30",
                      prev_date="2025-06-27")],
    },
    {
        "id": "sell_all_closed_position",
        "title": "Sold to zero: no holding, realised gain, XIRR from flows",
        "covers": ["closed_position", "realised_gain", "xirr", "totals_zero"],
        "accounts": [BROKER], "instruments": [EQ],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "sell", "account": "broker", "instrument": "eq",
             "date": "2025-01-02", "quantity": "100", "price": "15",
             "source": "broker_tradebook"},
        ],
        "prices": [px("eq", "16", "15.5")],
    },
    {
        "id": "merger_known_gap",
        "title": "Merger 1 new share per 2 held, cost carried (KNOWN GAP)",
        "covers": ["merger", "known_gap"],
        "accounts": [BROKER], "instruments": [EQ, NEWCO],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "merger", "account": "broker", "instrument": "eq",
             "new_instrument": "newco", "date": "2025-02-03",
             "ratio_num": "1", "ratio_den": "2"},
        ],
        "prices": [px("newco", "30", "29")],
        "hf_status": "known_gap",
        "known_gap_reason": "Homefolio event model has no merger type "
                            "(10 event types; merger/demerger lot carry "
                            "classified missing/large in "
                            "docs/parity-loop-2026-12-30.md). Oracle "
                            "expectation pinned here so the case is "
                            "ready to assert the day the model lands; "
                            "a red test today would block every build "
                            "for an already-classified gap.",
    },
    {
        "id": "demerger_known_gap",
        "title": "Demerger 1:1, 80% cost retained (KNOWN GAP)",
        "covers": ["demerger", "known_gap", "cost_apportionment"],
        "accounts": [BROKER], "instruments": [EQ, NEWCO],
        "events": [
            {"kind": "buy", "account": "broker", "instrument": "eq",
             "date": "2024-01-02", "quantity": "100", "price": "10",
             "source": "broker_tradebook"},
            {"kind": "demerger", "account": "broker", "instrument": "eq",
             "new_instrument": "newco", "date": "2025-02-03",
             "ratio_num": "1", "ratio_den": "1",
             "retained_cost_pct": "80"},
        ],
        "prices": [px("eq", "12", "11"), px("newco", "4", "3.5")],
        "hf_status": "known_gap",
        "known_gap_reason": "Same as merger_known_gap: no demerger "
                            "event type / cost apportionment in "
                            "Homefolio yet. Oracle expectation pinned, "
                            "not asserted, not dropped.",
    },
]

# ---------------------------------------------------------------------------
# Oracle construction
# ---------------------------------------------------------------------------

EVENT_TYPE = {
    "buy": "BUY", "sell": "SELL", "switch_out": "SWITCH_OUT",
    "switch_in": "SWITCH_IN", "dividend": "DIVIDEND",
    "dividend_reinvest": "DIVIDEND_REINVEST", "opening": "OPENING_LOT",
    "transfer_out_depository": "TRANSFER_OUT",
}
CA_KIND = {"split": "SPLIT", "bonus": "BONUS", "merger": "MERGER",
           "demerger": "DEMERGER"}


def build_oracle_ledger(case):
    as_of = date.fromisoformat(case.get("as_of", "2026-01-01"))
    account_ids = {a["key"]: i + 1 for i, a in enumerate(case["accounts"])}
    inst_ids = {s["key"]: i + 1 for i, s in enumerate(case["instruments"])}
    accounts = {
        account_ids[a["key"]]: Account(
            account_ids[a["key"]], a["kind"], "Synthetic Institution",
            a["key"].upper(), PAN, "single", None, "active", None)
        for a in case["accounts"]
    }
    instruments = {}
    for s in case["instruments"]:
        instruments[inst_ids[s["key"]]] = Instrument(
            inst_ids[s["key"]], s["kind"], s.get("isin"), s.get("amfi"),
            s.get("ticker"), "NSE" if s.get("ticker") else None,
            s["name"], None, None, None, None, s.get("option"),
            None, None, None, "INR", {})
    events = []
    actions = {}
    eid = 0
    for e in case["events"]:
        kind = e["kind"]
        if kind in CA_KIND:
            detail = {}
            if e.get("retained_cost_pct"):
                detail["retained_cost_pct"] = e["retained_cost_pct"]
            ca = CorporateAction(
                id=len(actions) + 1,
                instrument_id=inst_ids[e["instrument"]],
                action_kind=CA_KIND[kind],
                ex_date=date.fromisoformat(e["date"]),
                record_date=None,
                ratio_num=D(e["ratio_num"]), ratio_den=D(e["ratio_den"]),
                detail=detail, source="manual",
                allotment_date=(date.fromisoformat(e["allotment_date"])
                                if e.get("allotment_date") else None),
                new_instrument_id=(inst_ids[e["new_instrument"]]
                                   if e.get("new_instrument") else None),
            )
            actions.setdefault(ca.instrument_id, []).append(ca)
            continue
        eid += 1
        qty = D(e.get("quantity", "0"))
        price = D(e.get("price", "0"))
        if "amount" in e:
            amount = D(e["amount"])
        elif kind == "opening":
            amount = ZERO
        else:
            amount = qty * price
        if kind == "opening" and qty > 0 and amount > 0 and price == 0:
            price = amount / qty
        detail = {}
        if kind == "opening":
            detail["opening_balance_only"] = True
            if amount <= 0:
                detail["cost_known"] = False
                detail["acquired_known"] = False
            if e.get("acquired_date"):
                detail["original_acq_date"] = e["acquired_date"]
        if kind == "transfer_out_depository" or e.get("depository"):
            detail["cdsl_depository_txn"] = True
            if kind == "transfer_out_depository":
                detail["description"] = "Market sale"
        events.append(LedgerEvent(
            id=eid, event_type=EVENT_TYPE[kind],
            account_id=account_ids[e["account"]],
            instrument_id=inst_ids[e["instrument"]],
            trade_date=date.fromisoformat(e["date"]), settle_date=None,
            quantity=qty, price=price, amount=amount,
            fees=D(e.get("fees", "0")), currency="INR",
            related_event_id=None,
            source_kind=e.get("source", "manual"), import_file_id=None,
            dedup_key=f"differential-{case['id']}-{eid}",
            occurrence_index=0, detail=detail,
            statement_units=(D(e["statement_units"])
                             if e.get("statement_units") else None),
            statement_explained=(D(e["statement_explained"])
                                 if e.get("statement_explained") else None),
        ))
    prices = {}
    kind_by_key = {s["key"]: s["kind"] for s in case["instruments"]}
    for p in case["prices"]:
        iid = inst_ids[p["instrument"]]
        cur_date = date.fromisoformat(p["current_date"])
        if kind_by_key[p["instrument"]] == "mutual_fund":
            pts = []
            if p.get("prev"):
                pts.append(PricePoint(
                    iid, date.fromisoformat(p["prev_date"]), "amfi_nav",
                    D(p["prev"]), None, "INR"))
            pts.append(PricePoint(iid, cur_date, "amfi_nav",
                                  D(p["current"]), None, "INR"))
            prices[iid] = pts
        else:
            prices[iid] = [PricePoint(
                iid, cur_date, "test", D(p["current"]),
                D(p["prev"]) if p.get("prev") else None, "INR")]
    ledger = Ledger(
        as_of=as_of, pans={PAN: PanInfo(PAN, "Synthetic", True, "p1")},
        accounts=accounts, instruments=instruments, events=events,
        corporate_actions=actions, prices_by_inst=prices,
        scheme_classes={}, nav_2018={}, snapshots=[], mf_holdings={},
        import_latest_dates={})
    return ledger, account_ids, inst_ids


def dec_str(v):
    if v is None:
        return None
    return format(D(v).normalize(), "f") if D(v) != 0 else "0"


def precise_xirr(cashflows):
    """Reference solver on the oracle cashflow list (labelled weaker).

    Same convention as both engines: ACT/365 from the earliest flow;
    span < 365 days is the simple return, not annualised.
    Returns (rate_fraction_str, annualised) or (None, annualised).
    """
    by_date = {}
    for d, amt in cashflows:
        by_date[d] = by_date.get(d, ZERO) + amt
    flows = sorted((d, a) for d, a in by_date.items() if a != 0)
    if len(flows) < 2:
        return None, False
    span = (flows[-1][0] - flows[0][0]).days
    if span <= 0 or not (any(a > 0 for _, a in flows)
                         and any(a < 0 for _, a in flows)):
        return None, False
    if span < 365:
        invested = sum((-a for _, a in flows if a < 0), ZERO)
        returned = sum((a for _, a in flows if a > 0), ZERO)
        if invested <= 0:
            return None, False
        return dec_str((returned - invested) / invested), False
    start = flows[0][0]
    pts = [((d - start).days / 365.0, float(a)) for d, a in flows]

    def npv(r):
        return sum(a / (1.0 + r) ** t for t, a in pts)

    lo, hi = -0.999999, 100.0
    flo, fhi = npv(lo), npv(hi)
    if flo == 0:
        return repr(lo), True
    if (flo < 0) == (fhi < 0):
        return None, True
    for _ in range(300):
        mid = (lo + hi) / 2.0
        fm = npv(mid)
        if abs(fm) < 1e-14 or hi - lo < 1e-15:
            lo = hi = mid
            break
        if (fm < 0) == (flo < 0):
            lo, flo = mid, fm
        else:
            hi = mid
    return repr((lo + hi) / 2.0), True


def expected_for(case):
    ledger, account_ids, inst_ids = build_oracle_ledger(case)
    key_by_account = {v: k for k, v in account_ids.items()}
    key_by_inst = {v: k for k, v in inst_ids.items()}

    rep = replay_lots(ledger)
    if rep.unmatched_disposals:
        raise SystemExit(
            f"{case['id']}: oracle reports unmatched disposals "
            f"{rep.unmatched_disposals}; fix the case, do not weaken it")
    holdings = compute_holdings(ledger, rep)
    for key, units in case.get("sanity_units", {}).items():
        got = next((h.units for h in holdings
                    if key_by_inst[h.instrument_id] == key), None)
        if got != D(units):
            raise SystemExit(
                f"{case['id']}: sanity units for {key}: expected "
                f"{units}, oracle holding has {got}; the case "
                "representation is wrong, fix it, do not weaken it")
    totals = portfolio_totals(ledger, holdings, replay=rep)
    day = day_change_summary(holdings)

    # The exact cashflows portfolio_totals feeds xirr(): same left-out
    # rule, recomputed from the oracle APIs, then verified.
    left_out = returns_left_out(ledger, rep)
    xirr_value = (
        sum((h.market_value for h in holdings
             if h.market_value is not None
             and h.instrument_id not in left_out.xirr_ids), ZERO)
        if totals.net_worth is not None else None)
    cashflows = portfolio_cashflows(
        ledger, current_value=xirr_value,
        exclude_instruments=left_out.xirr_ids)
    check = xirr(cashflows)
    if (check.rate_pct, check.annualised) != (
            totals.xirr.rate_pct, totals.xirr.annualised):
        raise SystemExit(
            f"{case['id']}: recomputed cashflows give xirr {check}, "
            f"portfolio_totals says {totals.xirr}; harness bug, stop")
    precise, precise_annualised = precise_xirr(cashflows)
    if totals.xirr.rate_pct is not None:
        if precise is None:
            raise SystemExit(f"{case['id']}: oracle XIRR present but "
                             "reference solver found none; stop")
        if abs(D(precise) * 100 - totals.xirr.rate_pct) > D("0.051"):
            raise SystemExit(
                f"{case['id']}: precise rate {precise} disagrees with "
                f"oracle rate_pct {totals.xirr.rate_pct} beyond "
                "quantisation; stop")

    closed = rep.closed_matches
    realised = {
        "units": dec_str(sum((m.units for m in closed), ZERO)),
        "proceeds": dec_str(
            sum((m.sale_amount - m.allocated_sell_fees - m.stt
                 for m in closed), ZERO)
            if closed and all(m.sale_price_known for m in closed)
            else (ZERO if not closed else None)),
        "cost_basis_known": dec_str(sum(
            (m.cost_amount + m.allocated_acq_fees
             for m in closed if m.cost_known), ZERO)),
        "unknown_cost_units": dec_str(sum(
            (m.units for m in closed if not m.cost_known), ZERO)),
        "gain": dec_str(
            sum((m.sale_amount - m.allocated_sell_fees - m.stt
                 - m.cost_amount - m.allocated_acq_fees
                 for m in closed), ZERO)
            if closed and all(m.cost_known and m.sale_price_known
                              for m in closed)
            else (ZERO if not closed else None)),
    }
    spec = rep.speculative_matches
    if any(s.buy_stt != 0 or s.sale_stt != 0 for s in spec):
        raise SystemExit(f"{case['id']}: STT present; Homefolio has no "
                         "STT field, case must not silently include it")
    speculative = {
        "units": dec_str(sum((s.units for s in spec), ZERO)),
        "buy_amount": dec_str(sum(
            (s.buy_amount + s.buy_fees for s in spec), ZERO)),
        "sell_amount": dec_str(sum(
            (s.sale_amount - s.sale_fees for s in spec), ZERO)),
        "gain": dec_str(sum(
            (s.sale_amount - s.sale_fees - s.buy_amount - s.buy_fees
             for s in spec), ZERO)),
    }
    # Dividend income per analytics/income.py:52 INCOME_EVENT_TYPES:
    # cash dividends received plus reinvested dividends at their
    # gross amount (ev.amount; fees are separate).
    dividends = sum(
        (dividend_cash_received(ev) for ev in ledger.events
         if ev.event_type == "DIVIDEND"), ZERO) + sum(
        (ev.amount for ev in ledger.events
         if ev.event_type == "DIVIDEND_REINVEST"), ZERO)

    return {
        "holdings": [
            {
                "instrument": key_by_inst[h.instrument_id],
                "units": dec_str(h.units),
                "avg_cost": dec_str(h.avg_cost),
                "cost_basis": dec_str(h.cost_basis),
                "market_value": dec_str(h.market_value),
                "day_change": dec_str(h.day_change),
                "day_change_pct": dec_str(h.day_change_pct),
                "unrealised_gain": dec_str(h.unrealized_gain),
                "account_keys": sorted(key_by_account[a]
                                       for a in h.account_ids),
            }
            for h in sorted(holdings, key=lambda h: key_by_inst[h.instrument_id])
        ],
        "totals": {
            "net_worth": dec_str(totals.net_worth),
            "invested": dec_str(totals.invested),
            "gain": dec_str(totals.gain),
            "gain_pct": dec_str(totals.gain_pct),
            "cost_unknown_count": totals.cost_unknown_count,
            "cost_unknown_value": dec_str(totals.cost_unknown_value),
            "unpriced_count": totals.unpriced_count,
            "holdings_count": len(holdings),
        },
        "day_change": {
            "amount": dec_str(day.change),
            "pct": dec_str(day.change_pct),
            "holdings_count": day.holdings_count,
        },
        "realised": realised,
        "speculative": speculative,
        "income_dividends": dec_str(dividends),
        "cashflows": [[d.isoformat(), dec_str(a)]
                      for d, a in sorted(cashflows)],
        "xirr": {
            "oracle_rate_pct": dec_str(totals.xirr.rate_pct),
            "annualised": totals.xirr.annualised,
            "precise_rate": precise,
            "precise_annualised": precise_annualised,
            "precise_provenance":
                "reference_solver_on_oracle_cashflows",
            "excluded_count": totals.xirr_excluded_count,
        },
    }


def main():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    index = []
    for case in CASES:
        expected = expected_for(case)
        hf_status = case.get("hf_status", "assert")
        doc = {
            "case": case["id"],
            "title": case["title"],
            "covers": case["covers"],
            "provenance": "oracle",
            "oracle": {
                "repo": "chavanni @82c60bf (v0.7.0), read-only",
                "apis": ["ledger.engine.replay_lots",
                         "ledger.engine.compute_holdings",
                         "analytics.returns.portfolio_totals",
                         "analytics.returns.day_change_summary",
                         "analytics.returns.portfolio_cashflows",
                         "analytics.returns.returns_left_out"],
                "ledger_construction": "in-memory models.Ledger, "
                                       "synthetic events only",
            },
            "hf_status": hf_status,
            "tolerances": TOLERANCES,
            "input": {
                "as_of": case.get("as_of", "2026-01-01"),
                "accounts": case["accounts"],
                "instruments": case["instruments"],
                "events": case["events"],
                "prices": case["prices"],
            },
            "expected": expected,
        }
        for field in ("mapping_notes", "notes", "known_divergences",
                      "known_gap_reason"):
            if case.get(field):
                doc[field] = case[field]
        path = OUT_DIR / f"{case['id']}.json"
        path.write_text(json.dumps(doc, indent=1, sort_keys=True) + "\n")
        index.append({
            "case": case["id"],
            "covers": case["covers"],
            "hf_status": hf_status,
            "provenance": "oracle",
            "holdings": len(expected["holdings"]),
            "xirr_oracle_rate_pct": expected["xirr"]["oracle_rate_pct"],
        })
        print(f"{case['id']}: holdings={len(expected['holdings'])} "
              f"net_worth={expected['totals']['net_worth']} "
              f"invested={expected['totals']['invested']} "
              f"xirr_pct={expected['xirr']['oracle_rate_pct']} "
              f"hf_status={hf_status}")
    (OUT_DIR / "index.json").write_text(
        json.dumps({"cases": index}, indent=1, sort_keys=True) + "\n")
    print(f"wrote {len(index)} cases to {OUT_DIR}")


if __name__ == "__main__":
    main()
