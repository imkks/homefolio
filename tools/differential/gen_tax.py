#!/usr/bin/env python3
"""Differential harness, tax area: Homefolio core/tax vs Chavanni oracle.

Synthetic inputs only. Oracle pure functions invoked directly:
classify_disposal / lot_is_gain / grandfathering_applies (tax/rules.py),
_set_off via set_off_losses + ltcg_112a_headroom (tax/gains.py),
automatic_class (tax/fund_class.py), bonus-stripping windows
(tax/bonus_stripping.py), dividend periods + s.115BBDA constants
(analytics/income.py, tax/rules.py), EPF contribution parts
(ledger/engine.py), SGB accrued/clean price (sgb.py), xirr
(analytics/returns.py), period_start (analytics/overview.py),
format_inr (number_format.py).

Each fixture case also carries the Homefolio-side input mapping
(assetClass etc.) so DifferentialTaxTest can replay it. Cases where
Homefolio deliberately differs (name-only fund heuristic, bond/STT
extensions) are NOT in this file; they are flagged in README.md.

Run: ~/workspace/analysis/chavanni/.venv/bin/python tools/differential/gen_tax.py
"""
from __future__ import annotations

import json
import subprocess
import sys
from datetime import date
from decimal import Decimal
from pathlib import Path
from types import SimpleNamespace

ROOT = Path(__file__).resolve().parents[2]
ORACLE = Path.home() / "workspace/analysis/chavanni"
sys.path.insert(0, str(ORACLE / "src"))

head = subprocess.run(
    ["git", "-C", str(ORACLE), "rev-parse", "--short", "HEAD"],
    capture_output=True, text=True,
).stdout.strip()
if head != "82c60bf":
    raise SystemExit(f"oracle HEAD {head} != pinned 82c60bf; refusing")

from chavanni.core.analytics.income import (  # noqa: E402
    DIVIDEND_115BBDA_FROM, DIVIDEND_115BBDA_THRESHOLD, DIVIDEND_TAXABLE_FROM,
)
from chavanni.core.analytics.overview import period_start  # noqa: E402
from chavanni.core.analytics.returns import xirr  # noqa: E402
from chavanni.core.ledger.engine import _epf_contribution_parts  # noqa: E402
from chavanni.core.number_format import format_inr  # noqa: E402
from chavanni.core.sgb import effective_sgb_details, sgb_accrued_interest, sgb_clean_price  # noqa: E402
from chavanni.core.tax.bonus_stripping import (  # noqa: E402
    _in_buy_window, _in_sale_window, bonus_stripping_applies,
)
from chavanni.core.tax.fund_class import automatic_class  # noqa: E402
from chavanni.core.tax.gains import ltcg_112a_headroom, set_off_losses  # noqa: E402
from chavanni.core.tax.rules import (  # noqa: E402
    DIVIDEND_PERIODS, classify_disposal, equity_ltcg_exemption,
    grandfathering_applies, lot_is_gain, ltcg_112a_rate,
)

OUT = ROOT / "core/tax/src/test/resources/differential/tax"
OUT.mkdir(parents=True, exist_ok=True)


def d(s):
    return date.fromisoformat(s) if s else None


def dec(v):
    return None if v is None else str(v)


cases = []

# --- classify_disposal -------------------------------------------------
# (id, oracle kwargs, hf lot fields)
CLASSIFY = [
    ("equity_long_pre_budget",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2022-01-10",
          sell_date="2024-07-22", sell_event_type="SELL", lot_event_type="BUY"),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2022-01-10", saleDate="2024-07-22",
          costTotal="100000", saleConsiderationTotal="200000")),
    ("equity_long_post_budget",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2022-01-10",
          sell_date="2024-07-23", sell_event_type="SELL", lot_event_type="BUY"),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2022-01-10", saleDate="2024-07-23",
          costTotal="100000", saleConsiderationTotal="200000")),
    ("equity_short_exact_12m",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2023-06-15",
          sell_date="2024-06-15", sell_event_type="SELL", lot_event_type="BUY"),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2023-06-15", saleDate="2024-06-15",
          costTotal="100000", saleConsiderationTotal="110000")),
    ("equity_long_12m_plus_1d",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2023-06-15",
          sell_date="2024-06-16", sell_event_type="SELL", lot_event_type="BUY"),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2023-06-15", saleDate="2024-06-16",
          costTotal="100000", saleConsiderationTotal="110000")),
    ("specified_mf_acq_2023_deemed_short",
     dict(kind="mutual_fund", scheme_basis="specified_mf", acq_date="2023-04-01",
          sell_date="2026-06-01", sell_event_type="REDEMPTION", lot_event_type="BUY"),
     dict(assetClass="DEBT_MF_SPECIFIED", acquisitionDate="2023-04-01", saleDate="2026-06-01",
          costTotal="100000", saleConsiderationTotal="130000")),
    ("specified_mf_acq_2023_03_31_long_36m",
     dict(kind="mutual_fund", scheme_basis="specified_mf", acq_date="2023-03-31",
          sell_date="2024-06-01", sell_event_type="REDEMPTION", lot_event_type="BUY"),
     dict(assetClass="DEBT_MF_SPECIFIED", acquisitionDate="2023-03-31", saleDate="2024-06-01",
          costTotal="100000", saleConsiderationTotal="110000")),
    ("residual_mf_long_post_budget_24m",
     dict(kind="mutual_fund", scheme_basis="other", acq_date="2022-01-10",
          sell_date="2024-08-01", sell_event_type="REDEMPTION", lot_event_type="BUY"),
     dict(assetClass="MF_OTHER", acquisitionDate="2022-01-10", saleDate="2024-08-01",
          costTotal="100000", saleConsiderationTotal="120000")),
    ("residual_mf_30m_pre_budget_short_36m",
     dict(kind="mutual_fund", scheme_basis="other", acq_date="2021-01-10",
          sell_date="2023-07-10", sell_event_type="REDEMPTION", lot_event_type="BUY"),
     dict(assetClass="MF_OTHER", acquisitionDate="2021-01-10", saleDate="2023-07-10",
          costTotal="100000", saleConsiderationTotal="120000")),
    ("fy2017_18_equity_long_exempt_loss",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2016-01-10",
          sell_date="2017-06-01", sell_event_type="SELL", lot_event_type="BUY", gain=False),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2016-01-10", saleDate="2017-06-01",
          costTotal="100000", saleConsiderationTotal="90000")),
    ("guessed_loss_long_fy2017_18",
     dict(kind="mutual_fund", scheme_basis="specified_mf", acq_date="2015-06-01",
          sell_date="2017-08-01", sell_event_type="REDEMPTION", lot_event_type="BUY",
          gain=False, guessed=True),
     dict(assetClass="DEBT_MF_SPECIFIED", acquisitionDate="2015-06-01", saleDate="2017-08-01",
          costTotal="100000", saleConsiderationTotal="90000", mfClassGuessed=True)),
    ("guessed_loss_long_post_budget",
     dict(kind="mutual_fund", scheme_basis="specified_mf", acq_date="2023-06-01",
          sell_date="2025-06-01", sell_event_type="REDEMPTION", lot_event_type="BUY",
          gain=False, guessed=True),
     dict(assetClass="DEBT_MF_SPECIFIED", acquisitionDate="2023-06-01", saleDate="2025-06-01",
          costTotal="100000", saleConsiderationTotal="90000", mfClassGuessed=True)),
    ("split_gain_term_from_split",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2020-01-10",
          sell_date="2024-06-01", sell_event_type="SELL", lot_event_type="BUY",
          split_date="2024-01-10", gain=True),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2020-01-10", saleDate="2024-06-01",
          costTotal="100000", saleConsiderationTotal="110000", splitDate="2024-01-10")),
    ("split_loss_term_from_acquisition",
     dict(kind="equity", scheme_basis="equity_oriented", acq_date="2020-01-10",
          sell_date="2024-06-01", sell_event_type="SELL", lot_event_type="BUY",
          split_date="2024-01-10", gain=False),
     dict(assetClass="LISTED_EQUITY", acquisitionDate="2020-01-10", saleDate="2024-06-01",
          costTotal="100000", saleConsiderationTotal="90000", splitDate="2024-01-10")),
]
for cid, okw, hf in CLASSIFY:
    kw = dict(okw)
    for k in ("acq_date", "sell_date", "split_date"):
        if k in kw:
            kw[k] = d(kw[k])
    r = classify_disposal(**kw)
    cases.append({
        "id": cid, "kind": "classify", "hf_lot": hf,
        "oracle": {"section": r.section, "term": r.term,
                   "rate_pct": dec(r.rate_pct),
                   "loss_not_set_off": r.loss_not_set_off,
                   "holding_from": r.holding_from.isoformat()},
    })

# SGB redemption, later series, at a loss before 2026: loss not set off.
from chavanni.core.sgb import SgbDetails  # noqa: E402
r = classify_disposal(
    kind="sgb", scheme_basis="other", acq_date=date(2020, 1, 10),
    sell_date=date(2025, 6, 1), sell_event_type="REDEMPTION", lot_event_type="BUY",
    gain=False,
    sgb_details=SgbDetails(isin="IN0020200062", issue_date=date(2020, 4, 28),
                           maturity_date=date(2028, 4, 28), face_value=Decimal("4634"),
                           coupon_pct=Decimal("2.5"), series_name="2020-21-I"),
)
cases.append({
    "id": "sgb_later_series_redemption_loss_pre2026", "kind": "classify",
    "hf_lot": dict(assetClass="SOVEREIGN_GOLD_BOND", isin="IN0020200062",
                   acquisitionDate="2020-01-10", saleDate="2025-06-01",
                   costTotal="100000", saleConsiderationTotal="90000",
                   sgbHeldInDemat=True, sgbRedeemedAtMaturity=True),
    "oracle": {"section": r.section, "term": r.term, "rate_pct": dec(r.rate_pct),
               "loss_not_set_off": r.loss_not_set_off,
               "holding_from": r.holding_from.isoformat()},
})

# --- lot_is_gain / grandfathering --------------------------------------
for cid, sale, fees, cost in [
    ("sub_paisa_gain_is_not_a_gain", "100.004", "0", "100"),
    ("paisa_gain_is_a_gain", "100.01", "0", "100"),
    ("break_even_is_not_a_gain", "100", "0", "100"),
]:
    cases.append({"id": cid, "kind": "lot_is_gain",
                  "sale": sale, "sell_costs": fees, "cost": cost,
                  "oracle_gain": lot_is_gain(sale=Decimal(sale),
                                              sell_costs=Decimal(fees),
                                              cost=Decimal(cost))})
for cid, acq, split in [
    ("gf_acq_2018_01_31", "2018-01-31", None),
    ("gf_acq_2018_02_01", "2018-02-01", None),
    ("gf_split_after_2018", "2016-01-10", "2020-01-10"),
    ("gf_split_on_2018_01_31", "2016-01-10", "2018-01-31"),
]:
    cases.append({"id": cid, "kind": "grandfathering_applies",
                  "acq_date": acq, "split_date": split,
                  "oracle_applies": grandfathering_applies(d(acq), d(split))})

# --- set-off + headroom -------------------------------------------------
def row(section, gain, rate=None, loss_not_set_off=False):
    return SimpleNamespace(section=section, gain=Decimal(gain),
                           tax_rate_pct=Decimal(rate) if rate else None,
                           loss_not_set_off=loss_not_set_off)

SETOFF = [
    ("setoff_112a_gain_112_loss_same_rate",
     [row("112A", "200000", "12.5"), row("112", "-50000", "12.5")], "125000"),
    ("setoff_st_loss_lowest_taxed_first",
     [row("112A", "200000", "12.5"), row("111A", "100000", "20"),
      row("SLAB", "-80000")], "125000"),
    ("setoff_lt_loss_cannot_touch_st",
     [row("111A", "100000", "20"), row("112", "-80000", "12.5")], "125000"),
    ("setoff_fy2425_two_112a_rates_exemption_low_first",
     [row("112A", "100000", "10"), row("112A", "100000", "12.5")], "125000"),
    ("setoff_loss_not_set_off_row_ignored",
     [row("112A", "200000", "12.5"),
      row("112", "-50000", "12.5", loss_not_set_off=True)], "125000"),
    ("setoff_slab_gain_left_larger_order",
     [row("SLAB", "100000"), row("112A", "200000", "12.5"),
      row("111A", "-150000", "20"), row("112", "-100000", "12.5")], "125000"),
]
for cid, rows, limit in SETOFF:
    so = set_off_losses(rows, Decimal(limit))
    cases.append({
        "id": cid, "kind": "set_off", "limit": limit,
        "rows": [{"section": r.section, "gain": str(r.gain),
                  "rate_pct": dec(r.tax_rate_pct),
                  "loss_not_set_off": r.loss_not_set_off} for r in rows],
        "oracle": {"tax_111a": str(so.tax_111a), "tax_112a": str(so.tax_112a),
                   "tax_112": str(so.tax_112),
                   "ltcg_112a_after_losses": str(so.ltcg_112a_after_losses),
                   "slab_left": str(so.slab_left),
                   "short_loss_left": str(so.short_loss_left),
                   "long_loss_left": str(so.long_loss_left)},
    })
for cid, rows, limit, rate in [
    ("headroom_unused_exemption", [row("112A", "25000", "12.5")], "125000", "12.5"),
    ("headroom_losses_shelter_more",
     [row("112A", "200000", "12.5"), row("112", "-100000", "12.5")], "125000", "12.5"),
    ("headroom_new_gain_pulls_loss_from_slab",
     [row("SLAB", "100000"), row("111A", "-100000", "20")], "125000", "12.5"),
]:
    cases.append({
        "id": cid, "kind": "headroom", "limit": limit, "rate_pct": rate,
        "rows": [{"section": r.section, "gain": str(r.gain),
                  "rate_pct": dec(r.tax_rate_pct),
                  "loss_not_set_off": r.loss_not_set_off} for r in rows],
        "oracle_headroom": str(ltcg_112a_headroom(rows, Decimal(limit), Decimal(rate))),
    })

# --- fund class (category present; name-only is a flagged HF design) ---
FUND = [
    ("fund_flexi_cap_category", "mutual_fund", "Sample Flexi Cap Fund",
     "Equity Scheme", "Flexi Cap Fund"),
    ("fund_liquid_category", "mutual_fund", "Sample Liquid Fund",
     "Debt Scheme", "Liquid Fund"),
    ("fund_gold_etf_category", "mutual_fund", "Sample Gold ETF",
     "Exchange Traded Funds (ETFs)", "Gold ETF"),
    ("fund_unknown_heading", "mutual_fund", "Sample Flexi Cap Fund",
     "Made Up Scheme", "Whatever Fund"),
    ("fund_no_category", "mutual_fund", "Sample Flexi Cap Fund", None, None),
    ("fund_thematic_overseas_name", "mutual_fund",
     "Sample US Technology Equity Fund of Funds", "Equity Scheme", "Sectoral/ Thematic"),
    ("fund_domestic_fof_bharat22", "mutual_fund", "Sample Bharat 22 Fund of Funds",
     "Other Scheme", "FoF Domestic"),
    ("fund_domestic_fof_conservative_hybrid", "mutual_fund",
     "Sample Conservative Hybrid Fund of Funds", "Other Scheme", "FoF Domestic"),
    ("fund_solution_pure_debt", "mutual_fund", "Sample Retirement Pure Debt Fund",
     "Solution Oriented Scheme", "Retirement Fund"),
    ("fund_old_income_cash_name", "mutual_fund", "Sample Cash Fund", "Income", None),
    ("fund_index_reit_name", "mutual_fund", "Sample REIT Index ETF",
     "Exchange Traded Funds (ETFs)", "Other ETF"),
    ("fund_ratio_gsec_hybrid", "mutual_fund",
     "Sample Nifty 100 Plus 8-13 Yr G-Sec 70:30 Index Fund",
     "Index Funds", "Equity Funds"),
    ("fund_ratio_gsec_hybrid_no_ratio", "mutual_fund",
     "Sample Nifty 100 Plus 8-13 Yr G-Sec Index Fund",
     "Index Funds", "Equity Funds"),
    ("fund_overseas_ai_name", "mutual_fund", "Sample Global AI Fund of Funds",
     "Other Scheme", "FoF Overseas"),
]
for cid, kind, name, cat, sub in FUND:
    fc = automatic_class(kind=kind, name=name, category=cat, sub_category=sub)
    heading = cat if sub is None else f"{cat} - {sub}"
    cases.append({
        "id": cid, "kind": "fund_class", "name": name,
        "hf_category": heading if cat else None,
        "oracle": {"before": fc.before, "from_fy2025": fc.from_fy2025,
                   "before_source": fc.before_source,
                   "from_fy2025_source": fc.from_fy2025_source},
    })

# --- bonus stripping windows -------------------------------------------
for cid, kind, sale in [("bonus_units_2021", "mutual_fund", "2021-06-01"),
                        ("bonus_shares_2021", "equity", "2021-06-01"),
                        ("bonus_shares_2022_23", "equity", "2022-04-01"),
                        ("bonus_nps_never", "nps", "2025-06-01")]:
    cases.append({"id": cid, "kind": "bonus_applies", "instrument_kind": kind,
                  "sale_date": sale,
                  "oracle_applies": bonus_stripping_applies(kind, d(sale))})
ca = SimpleNamespace(ex_date=date(2024, 6, 14), record_date=date(2024, 6, 15))
for cid, acq in [("bonus_buy_3m_before_record", "2024-03-15"),
                 ("bonus_buy_day_before_window", "2024-03-14"),
                 ("bonus_buy_on_ex_date", "2024-06-14"),
                 ("bonus_buy_on_record_date", "2024-06-15")]:
    cases.append({"id": cid, "kind": "bonus_buy_window", "acq_date": acq,
                  "record_date": "2024-06-15", "ex_date": "2024-06-14",
                  "oracle_in": _in_buy_window(d(acq), ca.record_date, ca)})
for cid, sale in [("bonus_sale_on_record_date", "2024-06-15"),
                  ("bonus_sale_9m_after_record", "2025-03-15"),
                  ("bonus_sale_day_after_window", "2025-03-16")]:
    cases.append({"id": cid, "kind": "bonus_sale_window", "sale_date": sale,
                  "record_date": "2024-06-15",
                  "oracle_in": _in_sale_window(d(sale), ca.record_date)})

# --- income constants / periods -----------------------------------------
cases.append({
    "id": "dividend_periods_and_115bbda", "kind": "income_constants",
    "oracle": {
        "periods": [[p.key, p.label, p.start_month, p.start_day,
                     p.start_year_offset, p.end_month, p.end_day,
                     p.end_year_offset] for p in DIVIDEND_PERIODS],
        "taxable_from": DIVIDEND_TAXABLE_FROM.isoformat(),
        "bbda_from": DIVIDEND_115BBDA_FROM.isoformat(),
        "bbda_threshold": str(DIVIDEND_115BBDA_THRESHOLD),
        "exemption_2023_24": str(equity_ltcg_exemption("2023-24")),
        "exemption_2024_25": str(equity_ltcg_exemption("2024-25")),
        "ltcg_rate_2017_18": str(ltcg_112a_rate("2017-18")),
        "ltcg_rate_2024_25": str(ltcg_112a_rate("2024-25")),
    },
})

# --- EPF contribution parts ----------------------------------------------
for cid, detail, amount in [
    ("epf_both_recorded", {"employee_amount": "300000", "employer_amount": "0"}, "300000"),
    ("epf_only_employee", {"employee_amount": "300000"}, "360000"),
    ("epf_only_employer", {"employer_amount": "60000"}, "360000"),
    ("epf_neither", {}, "360000"),
    ("epf_negative_employee_ignored",
     {"employee_amount": "-5", "employer_amount": "60000"}, "360000"),
]:
    ev = SimpleNamespace(detail=detail, amount=Decimal(amount))
    emp, emplr, recorded = _epf_contribution_parts(ev)
    cases.append({"id": cid, "kind": "epf_parts", "detail": detail,
                  "amount": amount,
                  "oracle": {"employee": str(emp), "employer": str(emplr),
                             "employee_recorded": recorded}})

# --- SGB accrued / clean price -------------------------------------------
details = effective_sgb_details("IN0020230184")  # 2023-24 Series IV, public table
for cid, on, close in [("sgb_accrued_mid_period", "2024-05-21", "7000"),
                       ("sgb_accrued_on_coupon_date", "2024-08-21", "7000"),
                       ("sgb_accrued_before_issue", "2024-02-20", "7000"),
                       ("sgb_accrued_after_maturity", "2032-02-22", "7000")]:
    on_d = date(2024, 2, 21) if cid == "sgb_accrued_on_coupon_date" else d(on)
    if cid == "sgb_accrued_on_coupon_date":
        on_d = date(2024, 8, 21)  # issue 2024-02-21 + 6 months
    accrued = sgb_accrued_interest(details, on_d)
    clean, known = sgb_clean_price(details, Decimal(close), on_d)
    cases.append({"id": cid, "kind": "sgb_price", "isin": "IN0020230184",
                  "on_date": on_d.isoformat(), "close": close,
                  "issue_date": details.issue_date.isoformat(),
                  "maturity_date": details.maturity_date.isoformat(),
                  "face_value": str(details.face_value),
                  "coupon_pct": str(details.coupon_pct),
                  "oracle": {"accrued": str(accrued), "clean": str(clean),
                             "basis_known": known}})

# --- XIRR ------------------------------------------------------------------
for cid, flows in [
    ("xirr_simple_under_year", [("2025-01-01", "-100000"), ("2025-07-01", "110000")]),
    ("xirr_annualised_two_year", [("2023-01-01", "-100000"), ("2025-01-01", "121000")]),
    ("xirr_multi_root", [("2020-01-01", "-100"), ("2021-01-01", "230"),
                         ("2022-01-01", "-132")]),
    ("xirr_no_sign_change", [("2023-01-01", "-100"), ("2025-01-01", "-50")]),
    ("xirr_root_beyond_10000pct", [("2023-01-01", "-100"), ("2025-01-01", "2000000")]),
]:
    r = xirr([(d(day), Decimal(amt)) for day, amt in flows])
    cases.append({"id": cid, "kind": "xirr", "flows": flows,
                  "oracle": {"rate_pct": dec(r.rate_pct),
                             "annualised": r.annualised,
                             "multi_root_warning": r.multi_root_warning}})

# --- period_start / format_inr ---------------------------------------------
for period in ["1M", "6M", "1Y", "5Y", "FY", "CY", "ALL", "1m"]:
    cases.append({"id": f"period_start_{period}", "kind": "period_start",
                  "period": period, "today": "2026-12-30",
                  "oracle_start": period_start(period, date(2026, 12, 30)).isoformat()})
for cid, amount, decimals in [("format_inr_lakh", "123456.78", 2),
                              ("format_inr_negative", "-1234", 2),
                              ("format_inr_zero_decimals", "49398115.4", 0)]:
    cases.append({"id": cid, "kind": "format_inr", "amount": amount,
                  "decimals": decimals,
                  "oracle_text": format_inr(Decimal(amount), decimals)})

doc = {"oracle_commit": "82c60bf", "provenance": "oracle",
       "tolerances": {"money": "0.01", "rate_pct": "exact oracle quantised"},
       "cases": cases}
(OUT / "tax.json").write_text(json.dumps(doc, indent=1, sort_keys=True) + "\n")
print(f"wrote {len(cases)} cases to {OUT / 'tax.json'}")
