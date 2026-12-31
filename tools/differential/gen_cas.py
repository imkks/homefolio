#!/usr/bin/env python3
"""Differential accuracy harness, area 1: CAMS/KFintech CAS.

Generates SYNTHETIC CAS statements (fake investor, PAN placeholder
ABCDE1234F, fake folios, valid-format fake ISINs with correct check
digits, invented AMCs/schemes/amounts) and derives the expected output
by actually running the oracle on them:

  * Chavanni v0.7.0 @82c60bf `cas_pdf._parse_cas_pdf_local`
    (the exact code path a CAMS/KFintech upload takes server-side,
    minus the limited-child subprocess wrapper), and
  * the pinned casparser `read_cas_pdf` it delegates to (raw scheme
    open/close/valuation + raw transaction types).

No real statement data is read; ~/workspace/chavanni-run/ is never
touched. The Chavanni tree is imported read-only from
~/workspace/analysis/chavanni/src.

Evidence strength / layer honesty
---------------------------------
Each case is one synthetic PDF. The oracle consumes the PDF bytes
(PDFium glyph extraction inside casparser). Homefolio's core unit
tests have no PDF extractor on the classpath (PdfBox lives in the
app module), so the Kotlin side consumes positioned word-box atoms
(`parseCamsCasAtoms`) derived from the *same* text placements used to
render the PDF: every placed string becomes one atom at its placed
coordinates. That proves the casparser-port logic (template, columns,
classification, staged emit, snapshots, cancelled legs) against the
oracle, but it does NOT prove PdfBox word-box extraction on a real
file, nor glyph-level geometry. That remaining gap is a device/
instrumented-test matter and is labelled as such in every expected
file (`evidence` block). Nothing here is a placeholder: if the oracle
cannot parse a generated case, this script fails loudly instead of
emitting weakened expectations.

Outputs (deterministic, sorted keys, no timestamps):
  core/ingest/src/test/resources/differential/cas/<case>.atoms.json
  core/ingest/src/test/resources/differential/cas/<case>.expected.json
  core/ingest/src/test/resources/differential/cas/<case>.pdf
  core/ingest/src/test/resources/differential/cas/index.json

Run (light, python only):
  ~/workspace/analysis/chavanni/.venv/bin/python tools/differential/gen_cas.py
from the homefolio-android root (paths are resolved relative to this
file, so any cwd works).
"""

from __future__ import annotations

import io
import json
import subprocess
import sys
from dataclasses import dataclass, field
from decimal import Decimal
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
OUT_DIR = (
    REPO
    / "core/ingest/src/test/resources/differential/cas"
)
CHAVANNI_DIR = Path.home() / "workspace/analysis/chavanni"
CHAVANNI_SRC = CHAVANNI_DIR / "src"
ORACLE_COMMIT = "82c60bf"


def check_oracle_pin() -> None:
    """Refuse to generate goldens from a different oracle HEAD,
    like gen_zerodha.py / gen_dedup.py."""
    head = subprocess.run(
        ["git", "-C", str(CHAVANNI_DIR), "rev-parse", "--short", "HEAD"],
        capture_output=True, text=True, check=False,
    ).stdout.strip()
    if head != ORACLE_COMMIT:
        raise SystemExit(
            f"oracle HEAD {head or 'unknown'} != pinned "
            f"{ORACLE_COMMIT}; refusing to generate expected "
            "values from a different oracle"
        )

PAN = "ABCDE1234F"  # synthetic placeholder, existing fixture convention
PAGE_W, PAGE_H = 842.0, 595.0  # A4 landscape points; CAS tables are wide


# ---------------------------------------------------------------------------
# Fake ISINs: INF + 8 chars + Luhn check digit (valid format, invented body)
# ---------------------------------------------------------------------------
def _isin_check_digit(body11: str) -> str:
    digits = ""
    for ch in body11:
        digits += str(int(ch, 36)) if ch.isalpha() else ch
    total = 0
    # Luhn over the converted digits, doubling every second from the right
    # of the (body+check) string, i.e. odd positions from the right of body.
    for i, d in enumerate(reversed(digits)):
        n = int(d)
        if i % 2 == 0:
            n *= 2
            if n > 9:
                n -= 9
        total += n
    return str((10 - total % 10) % 10)


def fake_isin(body8: str) -> str:
    body = "INF" + body8
    assert len(body) == 11, body
    return body + _isin_check_digit(body)


ISIN_A = fake_isin("000A0101")  # Alpha Flexi Cap
ISIN_B = fake_isin("000A0102")  # Alpha Index
ISIN_C = fake_isin("000B0101")  # Beta Flexi Cap
ISIN_D = fake_isin("000C0101")  # Gamma Liquid (summary)
ISIN_E = fake_isin("000C0102")  # Gamma Equity (summary, zero close)
ISIN_F = fake_isin("000D0101")  # Delta Flexi Cap (summary, no cost)



# Helvetica AFM advance widths (units per 1000em) for ASCII printable.
_HELVETICA_WIDTHS = {
    " ": 278, "!": 278, '"': 355, "#": 556, "$": 556, "%": 889,
    "&": 667, "'": 222, "(": 333, ")": 333, "*": 389, "+": 584,
    ",": 278, "-": 333, ".": 278, "/": 278,
    "0": 556, "1": 556, "2": 556, "3": 556, "4": 556,
    "5": 556, "6": 556, "7": 556, "8": 556, "9": 556,
    ":": 278, ";": 278, "<": 584, "=": 584, ">": 584, "?": 556,
    "@": 1015,
    "A": 667, "B": 667, "C": 722, "D": 722, "E": 667, "F": 611,
    "G": 778, "H": 722, "I": 278, "J": 500, "K": 667, "L": 556,
    "M": 833, "N": 722, "O": 778, "P": 667, "Q": 778, "R": 722,
    "S": 667, "T": 611, "U": 722, "V": 667, "W": 944, "X": 667,
    "Y": 667, "Z": 611,
    "[": 278, "\\": 278, "]": 278, "^": 469, "_": 556, "`": 333,
    "a": 556, "b": 556, "c": 500, "d": 556, "e": 556, "f": 278,
    "g": 556, "h": 556, "i": 222, "j": 222, "k": 500, "l": 222,
    "m": 833, "n": 556, "o": 556, "p": 556, "q": 556, "r": 333,
    "s": 500, "t": 278, "u": 556, "v": 500, "w": 722, "x": 500,
    "y": 500, "z": 500,
    "{": 334, "|": 260, "}": 334, "~": 584,
}

# ---------------------------------------------------------------------------
# Placement model: one placed string == one PDF text op == one HF atom
# ---------------------------------------------------------------------------
@dataclass
class Item:
    x: float  # left edge (or right edge when align == "right")
    y: float  # baseline, top-down points
    text: str
    size: float = 9.0
    align: str = "left"
    width: float | None = None  # explicit atom width override

    def est_width(self) -> float:
        if self.width is not None:
            return self.width
        # Real Helvetica AFM advances (per 1000em), so atom boxes match
        # the PDF glyph extents the oracle extracts.
        return (
            sum(_HELVETICA_WIDTHS.get(c, 556) for c in self.text)
            / 1000.0
            * self.size
        )

    def x0(self) -> float:
        return self.x - self.est_width() if self.align == "right" else self.x

    def x1(self) -> float:
        return self.x if self.align == "right" else self.x + self.est_width()


@dataclass
class Page:
    items: list[Item] = field(default_factory=list)

    def add(self, x, y, text, size=9.0, align="left", width=None):
        self.items.append(Item(x, y, text, size, align, width))

    def right(self, end_x, y, text, size=9.0):
        self.add(end_x, y, text, size, align="right")


def _esc(s: str) -> str:
    return s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")


def render_pdf(pages: list[Page]) -> bytes:
    """Minimal deterministic PDF 1.4, Helvetica, one Tj per item."""
    bodies: dict[int, bytes] = {}
    page_ids, content_ids = [], []
    n = 4
    for _ in pages:
        page_ids.append(n)
        content_ids.append(n + 1)
        n += 2
    bodies[1] = b"<< /Type /Catalog /Pages 2 0 R >>"
    kids = b" ".join(b"%d 0 R" % i for i in page_ids)
    bodies[2] = b"<< /Type /Pages /Kids [" + kids + b"] /Count %d >>" % len(pages)
    bodies[3] = b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
    for pi, page in enumerate(pages):
        lines = []
        for it in page.items:
            lines.append(
                f"BT /F1 {it.size:.1f} Tf {it.x0():.1f} "
                f"{PAGE_H - it.y:.1f} Td ({_esc(it.text)}) Tj ET"
            )
        stream = "\n".join(lines).encode("ascii")
        bodies[content_ids[pi]] = (
            b"<< /Length %d >>\nstream\n" % len(stream) + stream + b"\nendstream"
        )
        bodies[page_ids[pi]] = (
            f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {PAGE_W:.0f} "
            f"{PAGE_H:.0f}] /Resources << /Font << /F1 3 0 R >> >> "
            f"/Contents {content_ids[pi]} 0 R >>"
        ).encode("ascii")
    out = bytearray(b"%PDF-1.4\n")
    offsets = {}
    for i in sorted(bodies):
        offsets[i] = len(out)
        out += b"%d 0 obj\n" % i + bodies[i] + b"\nendobj\n"
    xref = len(out)
    max_id = max(bodies)
    out += b"xref\n0 %d\n" % (max_id + 1) + b"0000000000 65535 f \n"
    for i in range(1, max_id + 1):
        out += b"%010d 00000 n \n" % offsets[i]
    out += (
        b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n"
        % (max_id + 1, xref)
    )
    return bytes(out)


def atoms_json(pages: list[Page]) -> dict:
    return {
        "pages": [
            [
                {
                    "page": pi + 1,
                    "baselineY": round(it.y, 2),
                    "x0": round(it.x0(), 2),
                    "x1": round(it.x1(), 2),
                    "height": 8.0,
                    "text": it.text,
                    "fontName": "Helvetica",
                }
                for it in page.items
            ]
            for pi, page in enumerate(pages)
        ]
    }


# ---------------------------------------------------------------------------
# Statement layout builders (coordinates follow CamsCasPortTest's proven
# detailed/summary geometry so both parsers see the same template)
# ---------------------------------------------------------------------------
def detailed_header(page: Page, watermark: str, summary: bool = False) -> float:
    # Investor block, top-left column (casparser _investor.py requires
    # Email Id: -> name -> address -> Mobile: with x < 200).
    page.add(40, 36, "Email Id: synthetic.investor@example.invalid")
    page.add(40, 50, "Synthetic Investor")
    page.add(40, 64, "1 Example Street, Test Nagar")
    page.add(40, 78, "Mobile: 9000000000")
    title = (
        "Consolidated Account Summary"
        if summary
        else "Consolidated Account Statement"
    )
    page.add(300, 36, title, size=11)
    if summary:
        page.add(300, 52, "As on 31-Mar-2024")
    else:
        page.add(300, 52, "01-Apr-2023 To 31-Mar-2024")
    page.add(300, 68, watermark)
    return 104.0


# Detailed txn columns (right edges), as in CamsCasPortTest.
COL_AMOUNT, COL_UNITS, COL_PRICE, COL_BALANCE = 360.0, 430.0, 500.0, 570.0


def txn_column_header(page: Page, y: float) -> float:
    page.add(40, y, "Date")
    page.add(110, y, "Transaction")
    page.right(COL_AMOUNT, y, "Amount")
    page.right(COL_UNITS, y, "Units")
    page.right(COL_PRICE, y, "Price")
    page.add(530, y, "Unit", width=20)
    page.add(535, y + 10, "Balance", width=35)
    return y + 26


@dataclass
class Txn:
    date: str
    desc: str
    amount: str | None
    units: str | None
    price: str | None
    balance: str | None


@dataclass
class SchemeBlock:
    amc: str
    folio: str  # printed form, e.g. "012345678 / 90"
    rta_code: str
    scheme: str
    isin: str
    registrar: str
    opening: str
    txns: list[Txn]
    closing: str
    nav: str
    valuation: str
    cost: str


def detailed_pages(
    watermark: str, blocks: list[SchemeBlock]
) -> list[Page]:
    pages: list[Page] = []
    page = Page()
    pages.append(page)
    y = detailed_header(page, watermark)
    last_amc_folio: tuple[str, str] | None = None
    for block in blocks:
        needed = 96 + 14 * len(block.txns)
        if y + needed > PAGE_H - 30:
            page = Page()
            pages.append(page)
            y = 48.0
            last_amc_folio = None  # repeat AMC/folio on the new page
        if last_amc_folio != (block.amc, block.folio):
            page.add(40, y, block.amc, size=10)
            y += 16
            page.add(
                40,
                y,
                f"Folio No: {block.folio} PAN: {PAN} KYC: OK",
            )
            y += 18
            last_amc_folio = (block.amc, block.folio)
        page.add(
            40,
            y,
            f"{block.rta_code}-{block.scheme} - ISIN: {block.isin} "
            f"Registrar : {block.registrar}",
            width=520,
        )
        y += 16
        page.add(40, y, f"Opening Unit Balance: {block.opening}")
        y += 16
        y = txn_column_header(page, y)
        for t in block.txns:
            page.add(40, y, t.date)
            page.add(110, y, t.desc)
            if t.amount is not None:
                page.right(COL_AMOUNT, y, t.amount)
            if t.units is not None:
                page.right(COL_UNITS, y, t.units)
            if t.price is not None:
                page.right(COL_PRICE, y, t.price)
            if t.balance is not None:
                page.right(COL_BALANCE, y, t.balance)
            y += 14
        y += 4
        page.add(40, y, f"Closing Unit Balance: {block.closing}")
        y += 14
        page.add(40, y, f"NAV on 31-Mar-2024: INR {block.nav}")
        y += 14
        page.add(40, y, f"Valuation on 31-Mar-2024: INR {block.valuation}")
        y += 14
        page.add(40, y, f"Total Cost Value: {block.cost}")
        y += 26
    return pages


@dataclass
class SummaryRow:
    amc: str
    folio: str
    isin: str
    scheme: str  # printed with rta-code prefix
    cost: str
    units: str
    nav_date: str
    nav: str
    market_value: str
    registrar: str


def summary_pages(watermark: str, rows: list[SummaryRow]) -> list[Page]:
    page = Page()
    y = detailed_header(page, watermark, summary=True)
    last_amc = None
    for row in rows:
        if row.amc != last_amc:
            page.add(40, y, row.amc, size=10)
            y += 20
            # Header clusters (CamsCasPortTest summary geometry).
            page.add(40, y, "Folio")
            page.add(68, y, "No.")
            page.add(120, y, "ISIN")
            page.add(220, y, "Scheme")
            page.add(255, y, "Name")
            page.add(380, y, "Cost")
            page.add(405, y, "Value")
            page.add(455, y, "Closing")
            page.add(495, y, "Unit")
            page.add(495, y + 10, "Balance")
            page.add(560, y, "NAV")
            page.add(580, y, "Date")
            page.add(640, y, "NAV")
            page.add(700, y, "Market")
            page.add(732, y, "Value")
            page.add(790, y, "Registrar")
            y += 30
            last_amc = row.amc
        page.add(40, y, row.folio)
        page.add(120, y, row.isin)
        page.add(220, y, row.scheme)
        # Right edges match the header clusters' right edges: casparser
        # summary numeric zones are [header_x1-42, header_x1+3], and a
        # value printed past the zone loses its last glyph.
        page.right(430, y, row.cost)
        page.right(527, y, row.units)
        page.add(560, y, row.nav_date)
        page.right(660, y, row.nav)
        page.right(755, y, row.market_value)
        page.add(790, y, row.registrar)
        y += 22
    return [page]


# ---------------------------------------------------------------------------
# Cases (all amounts/units/balances reconcile exactly by construction;
# the oracle output, not this table, is the expected value)
# ---------------------------------------------------------------------------
def case_detailed_multi() -> list[Page]:
    return detailed_pages(
        "CAMSCASWS",
        [
            SchemeBlock(
                amc="Alpha Mutual Fund",
                folio="012345678 / 90",
                rta_code="ABC123",
                scheme="Alpha Flexi Cap Fund - Growth",
                isin=ISIN_A,
                registrar="CAMS",
                opening="100.000",
                txns=[
                    Txn("01-Apr-2023", "Purchase - SIP", "5,000.00",
                        "50.000", "100.0000", "150.000"),
                    Txn("01-Apr-2023", "Stamp Duty", "0.25",
                        None, None, "150.000"),
                    Txn("02-May-2023",
                        "Reinvestment of IDCW @ Rs. 1.50 per unit",
                        "225.00", "1.500", "150.0000", "151.500"),
                    Txn("03-Jun-2023", "IDCW - Payout @ Rs.2.00 per unit",
                        "303.00", None, None, "151.500"),
                    Txn("04-Jul-2023", "Switch Out", "(2,000.00)",
                        "(10.000)", "200.0000", "141.500"),
                    Txn("04-Jul-2023", "STT Paid", "0.20",
                        None, None, "141.500"),
                    Txn("05-Aug-2023", "Bonus Units Allotted", "0.00",
                        "14.150", "140.0000", "155.650"),
                    Txn("06-Sep-2023", "Segregated Portfolio Allotment",
                        None, "2.000", "10.0000", "157.650"),
                    Txn("07-Oct-2023", "Redemption", "(3,000.00)",
                        "(15.000)", "200.0000", "142.650"),
                    Txn("07-Oct-2023", "STT Paid", "0.30",
                        None, None, "142.650"),
                    Txn("08-Nov-2023", "Purchase", "1,000.00",
                        "5.000", "200.0000", "147.650"),
                    Txn("09-Nov-2023", "Purchase Reversal", "(1,000.00)",
                        "(5.000)", "200.0000", "142.650"),
                ],
                closing="142.650",
                nav="210.0000",
                valuation="29,956.50",
                cost="20,000.00",
            ),
            SchemeBlock(
                amc="Alpha Mutual Fund",
                folio="87654321",
                rta_code="ABC124",
                scheme="Alpha Index Fund - Growth",
                isin=ISIN_B,
                registrar="CAMS",
                opening="0.000",
                txns=[
                    Txn("04-Jul-2023", "Switch In", "2,000.00",
                        "12.500", "160.0000", "12.500"),
                    Txn("01-Dec-2023", "Purchase - SIP", "4,000.00",
                        "25.000", "160.0000", "37.500"),
                    Txn("01-Dec-2023", "Stamp Duty", "0.20",
                        None, None, "37.500"),
                ],
                closing="37.500",
                nav="170.0000",
                valuation="6,375.00",
                cost="6,000.00",
            ),
            # Same folio number under another AMC: a different account.
            SchemeBlock(
                amc="Beta Mutual Fund",
                folio="87654321",
                rta_code="XYZ9",
                scheme="Beta Flexi Cap Fund - Growth",
                isin=ISIN_C,
                registrar="CAMS",
                opening="20.000",
                txns=[
                    Txn("10-Jan-2024", "Purchase", "3,300.00",
                        "30.000", "110.0000", "50.000"),
                ],
                closing="50.000",
                nav="115.0000",
                valuation="5,750.00",
                cost="5,200.00",
            ),
        ],
    )


def case_detailed_reversals() -> list[Page]:
    # KFintech: unmatched reversal (original in an earlier statement),
    # paired SIP + rejection, reprinted stamp duty (KFintech dedup),
    # TDS row (oracle drops; Homefolio keeps a type=null review
    # copy, never a committable CHARGE), gift in,
    # zero/negative IDCW payout (oracle drops at emit; Homefolio keeps
    # non-committable review copies), switch-in merger.
    return detailed_pages(
        "KFINCASWS",
        [
            SchemeBlock(
                amc="Gamma Mutual Fund",
                folio="13572468",
                rta_code="GHI55",
                scheme="Gamma Equity Fund - Growth",
                isin=ISIN_E,
                registrar="KFINTECH",
                opening="200.000",
                txns=[
                    Txn("03-Apr-2023",
                        "SIP Rejection - Insufficient Balance",
                        "(1,000.00)", "(10.000)", "100.0000", "190.000"),
                    Txn("02-May-2023", "Purchase - SIP", "6,000.00",
                        "60.000", "100.0000", "250.000"),
                    Txn("02-May-2023", "Stamp Duty", "0.30",
                        None, None, "250.000"),
                    Txn("02-May-2023", "Stamp Duty", "0.30",
                        None, None, "250.000"),
                    Txn("05-May-2023", "SIP Rejection - Payment Not Received",
                        "(6,000.00)", "(60.000)", "100.0000", "190.000"),
                    Txn("01-Jun-2023", "IDCW - Payout @ Rs.1.00 per unit",
                        "190.00", None, None, "190.000"),
                    Txn("01-Jun-2023", "TDS on IDCW", "19.00",
                        None, None, "190.000"),
                    Txn("15-Jun-2023", "Gift In Folio No: 24681357",
                        "1,200.00", "10.000", "120.0000", "200.000"),
                    Txn("01-Jul-2023", "Switch In - Merger", "2,600.00",
                        "20.000", "130.0000", "220.000"),
                    Txn("01-Aug-2023", "IDCW - Payout @ Rs.0.50 per unit",
                        "(110.00)", None, None, "220.000"),
                    Txn("01-Sep-2023", "IDCW - Payout @ Rs.0.00 per unit", "0.00",
                        "0.000", None, "220.000"),
                    Txn("02-Oct-2023", "Redemption", "(4,400.00)",
                        "(20.000)", "220.0000", "200.000"),
                    Txn("02-Oct-2023", "STT Paid", "0.44",
                        None, None, "200.000"),
                ],
                closing="200.000",
                nav="230.0000",
                valuation="46,000.00",
                cost="21,000.00",
            ),
        ],
    )


def case_summary_multi() -> list[Page]:
    return summary_pages(
        "CAMSCASWS",
        [
            SummaryRow(
                amc="Alpha Mutual Fund", folio="012345678", isin=ISIN_A,
                scheme="ABC123-Alpha Flexi Cap Fund Growth",
                cost="20,000.00", units="142.650",
                nav_date="31-Mar-2024", nav="210.0000",
                market_value="29,956.50", registrar="CAMS",
            ),
            SummaryRow(
                amc="Alpha Mutual Fund", folio="87654321", isin=ISIN_B,
                scheme="ABC124-Alpha Index Fund Growth",
                cost="6,000.00", units="37.500",
                nav_date="31-Mar-2024", nav="170.0000",
                market_value="6,375.00", registrar="CAMS",
            ),
            # Same folio number, another AMC; zero closing units.
            SummaryRow(
                amc="Beta Mutual Fund", folio="87654321", isin=ISIN_C,
                scheme="XYZ9-Beta Flexi Cap Fund Growth",
                cost="0.00", units="0.000",
                nav_date="31-Mar-2024", nav="115.0000",
                market_value="0.00", registrar="CAMS",
            ),
            SummaryRow(
                amc="Gamma Mutual Fund", folio="13572468", isin=ISIN_D,
                scheme="GHI56-Gamma Liquid Fund Growth",
                cost="50,000.00", units="4,950.495",
                nav_date="31-Mar-2024", nav="10.5000",
                market_value="51,980.20", registrar="KFINTECH",
            ),
            # No cost printed (0.00): oracle OPENING_LOT amount
            # falls back to market value with cost_known=false
            # (cas_pdf.py:1316-1317); Homefolio keeps costValue
            # absent / costKnown=false (classified divergence).
            SummaryRow(
                amc="Delta Mutual Fund", folio="24681357", isin=ISIN_F,
                scheme="DLT7-Delta Flexi Cap Fund Growth",
                cost="0.00", units="100.000",
                nav_date="31-Mar-2024", nav="50.0000",
                market_value="5,000.00", registrar="CAMS",
            ),
        ],
    )


CASES = {
    "detailed_multi_folio": {
        "build": case_detailed_multi,
        "source_hint": "CAMS_CAS",
        "covers": [
            "detailed CAMS, 2 AMCs, 3 folios, same folio number under "
            "two AMCs, leading-zero folio with /90 suffix",
            "purchase SIP + stamp duty allocation",
            "IDCW reinvestment and IDCW payout (no units printed)",
            "switch out + STT allocation, switch in (other folio)",
            "bonus units, segregated portfolio allotment",
            "redemption + STT allocation",
            "purchase + purchase-reversal cancelled pair",
            "opening/closing balance reconciliation per scheme",
        ],
    },
    "detailed_reversals_charges": {
        "build": case_detailed_reversals,
        "source_hint": "KFINTECH_CAS",
        "covers": [
            "detailed KFintech single folio/scheme",
            "unmatched SIP-rejection reversal (original in earlier "
            "statement) staged as transfer out",
            "SIP purchase + rejection cancelled pair",
            "reprinted KFintech stamp duty counted once",
            "IDCW payout + TDS row (oracle drops TDS)",
            "gift in, switch-in merger",
            "negative and zero IDCW payout (oracle emit-drops)",
            "redemption + STT allocation",
            "opening/closing balance reconciliation",
        ],
    },
    "summary_multi_amc": {
        "build": case_summary_multi,
        "source_hint": "CAMS_CAS",
        "covers": [
            "summary CAMS, 4 AMCs, 5 folios/schemes",
            "same folio number under two AMCs",
            "zero closing units scheme",
            "closing units / cost / NAV / market value per scheme",
            "summary opening-lot representation",
            "no-cost summary scheme (cost 0.00, units/value "
            "positive): oracle amount=value fallback, "
            "cost_known=false",
        ],
    },
}



# Construction truth (what was printed on the synthetic statement).
# Labelled "construction", never oracle: the oracle detailed layer
# drops the printed ISIN when its MFISIN database misses (fake ISIN),
# and the oracle summary layer keys folios by folio number alone, so
# the Beta scheme below is reported under the Alpha folio/account.
# Homefolio deliberately differs on both (printed ISIN kept;
# (amc, folio) account identity); the Kotlin test asserts those
# classified divergences explicitly instead of hiding them.
PRINTED_SCHEMES = {
    "detailed_multi_folio": [
        {"scheme": "Alpha Flexi Cap Fund - Growth",
         "amc": "Alpha Mutual Fund", "folio": "012345678/90",
         "isin": ISIN_A},
        {"scheme": "Alpha Index Fund - Growth",
         "amc": "Alpha Mutual Fund", "folio": "87654321",
         "isin": ISIN_B},
        {"scheme": "Beta Flexi Cap Fund - Growth",
         "amc": "Beta Mutual Fund", "folio": "87654321",
         "isin": ISIN_C},
    ],
    "detailed_reversals_charges": [
        {"scheme": "Gamma Equity Fund - Growth",
         "amc": "Gamma Mutual Fund", "folio": "13572468",
         "isin": ISIN_E},
    ],
    "summary_multi_amc": [
        {"scheme": "Alpha Flexi Cap Fund Growth",
         "amc": "Alpha Mutual Fund", "folio": "012345678",
         "isin": ISIN_A},
        {"scheme": "Alpha Index Fund Growth",
         "amc": "Alpha Mutual Fund", "folio": "87654321",
         "isin": ISIN_B},
        {"scheme": "Beta Flexi Cap Fund Growth",
         "amc": "Beta Mutual Fund", "folio": "87654321",
         "isin": ISIN_C},
        {"scheme": "Gamma Liquid Fund Growth",
         "amc": "Gamma Mutual Fund", "folio": "13572468",
         "isin": ISIN_D},
        {"scheme": "Delta Flexi Cap Fund Growth",
         "amc": "Delta Mutual Fund", "folio": "24681357",
         "isin": ISIN_F},
    ],
}

KNOWN_DIVERGENCES = [
    "detailed printed ISIN: Homefolio keeps the inline printed ISIN; "
    "casparser detailed returns ISIN only from its MFISIN database, "
    "so a fake/unlisted ISIN yields oracle identity MF:<scheme name>. "
    "Scheme name/AMC/folio/amounts are still oracle-compared exactly.",
    "summary folio identity: casparser summary keys folios by folio "
    "number alone (same folio under two AMCs merges into the first "
    "AMC's folio/account); Homefolio keys (amc, folio).",
    "TDS/MISC/UNKNOWN and emit-dropped (negative/zero) dividend rows: "
    "oracle drops them (cas_pdf.py:1083-1084); Homefolio keeps them "
    "visible as type=null non-committable review copies (TDS is a "
    "tax credit, not an expense/CHARGE; flagged decision for "
    "Keshav/Shantanu to reverse explicitly). Review rows never "
    "enter the reversal pool or emit as cancelled legs. "
    "Counts/amounts are derived from the oracle raw layer in the test.",
    "dividend payout with no NAV printed: oracle price 0, Homefolio "
    "null (unknown is null in its model; quantity is 0 in both).",
    "summary opening lot: oracle OPENING_LOT event vs Homefolio "
    "summary-opening holding; detailed opening balance: oracle "
    "snapshot only vs Homefolio snapshot-reconcile holding "
    "(committable=false).",
    "summary opening lot with no cost printed: oracle OPENING_LOT "
    "amount falls back to valuation value with cost_known=false "
    "(cas_pdf.py:1316-1317); Homefolio summary-opening holding "
    "keeps costValue absent and costKnown=false with "
    "currentValue=value and price=NAV (or value/close), so the "
    "value is never mistaken for a known cost. Asserted exactly "
    "in the test, not hidden.",
]

# ---------------------------------------------------------------------------
# Oracle invocation
# ---------------------------------------------------------------------------
def _dec_str(value) -> str | None:
    if value is None:
        return None
    d = value if isinstance(value, Decimal) else Decimal(str(value))
    return format(d.normalize(), "f") if d != 0 else "0"


def oracle_expected(pdf: bytes) -> dict:
    sys.path.insert(0, str(CHAVANNI_SRC))
    import casparser  # pinned in the Chavanni venv
    from chavanni.core.ingest.parsers.cas_pdf import _parse_cas_pdf_local

    stmt = _parse_cas_pdf_local(pdf)
    raw_obj = casparser.read_cas_pdf(
        io.BytesIO(pdf), password="", output="dict"
    )
    raw = (
        raw_obj
        if isinstance(raw_obj, dict)
        else raw_obj.model_dump(by_alias=True)
    )

    accounts = []
    for acc in stmt.accounts:
        accounts.append(
            {
                "account_key": acc.account_key,
                "amc": acc.institution,
                "folio": acc.external_id,
                "pan_masked": (
                    "XXXXX" + acc.detected_pan[5:]
                    if acc.detected_pan
                    else None
                ),
                "coverage_start": (
                    acc.coverage_start.isoformat()
                    if acc.coverage_start
                    else None
                ),
                "coverage_end": (
                    acc.coverage_end.isoformat() if acc.coverage_end else None
                ),
            }
        )
    acc_by_key = {a["account_key"]: a for a in accounts}

    def event_json(ev) -> dict:
        acc = acc_by_key.get(ev.account_key, {})
        return {
            "account_key": ev.account_key,
            "amc": acc.get("amc"),
            "folio": acc.get("folio"),
            "isin": ev.instrument_key,
            "event_type": ev.event_type,
            "date": ev.trade_date.isoformat(),
            "quantity": _dec_str(ev.quantity),
            "price": _dec_str(ev.price),
            "amount": _dec_str(ev.amount),
            "fees": _dec_str(ev.fees),
            "stt": _dec_str(ev.detail.get("stt")),
            "description": ev.description,
            "detail": {
                k: (str(v) if not isinstance(v, bool) else v)
                for k, v in sorted(ev.detail.items())
                if k not in ("description", "stt")
            },
        }

    snapshots = []
    for snap in stmt.snapshots:
        acc = acc_by_key.get(snap.account_key, {})
        snapshots.append(
            {
                "account_key": snap.account_key,
                "amc": acc.get("amc"),
                "folio": acc.get("folio"),
                "isin": snap.instrument_key,
                "as_of": snap.as_of.isoformat(),
                "reported_units": _dec_str(snap.reported_units),
                "reported_value": _dec_str(snap.reported_value),
            }
        )

    # Raw casparser layer: scheme identity, open/close, valuation,
    # raw transaction types (the layer Homefolio's port transliterates).
    raw_schemes = []
    for folio in raw.get("folios") or []:
        for scheme in folio.get("schemes") or []:
            val = scheme.get("valuation") or {}
            raw_schemes.append(
                {
                    "amc": folio.get("amc"),
                    "folio": folio.get("folio"),
                    "scheme": scheme.get("scheme"),
                    "isin": scheme.get("isin"),
                    "rta": scheme.get("rta"),
                    "rta_code": scheme.get("rta_code"),
                    "open": _dec_str(scheme.get("open")),
                    "close": _dec_str(scheme.get("close")),
                    "close_calculated": _dec_str(
                        scheme.get("close_calculated")
                    ),
                    "valuation": {
                        "date": str(val.get("date")) if val.get("date") else None,
                        "nav": _dec_str(val.get("nav")),
                        "value": _dec_str(val.get("value")),
                        "cost": _dec_str(val.get("cost")),
                    },
                    "transactions": [
                        {
                            "date": str(t.get("date")),
                            "description": t.get("description"),
                            "type": str(
                                getattr(t.get("type"), "name", t.get("type"))
                            ),
                            "amount": _dec_str(t.get("amount")),
                            "units": _dec_str(t.get("units")),
                            "nav": _dec_str(t.get("nav")),
                            "balance": _dec_str(t.get("balance")),
                        }
                        for t in scheme.get("transactions") or []
                    ],
                }
            )

    period = raw.get("statement_period") or {}
    return {
        "source_kind": stmt.source_kind,
        "parser_version": stmt.parser_version,
        "cas_type": str(getattr(raw.get("cas_type"), "name", raw.get("cas_type"))),
        "file_type": str(getattr(raw.get("file_type"), "name", raw.get("file_type"))),
        "statement_period": {
            "from": str(period.get("from") or period.get("from_") or "") or None,
            "to": str(period.get("to") or "") or None,
        },
        "accounts": accounts,
        "events": [event_json(e) for e in stmt.events],
        "cancelled": [event_json(e) for e in stmt.cancelled],
        "snapshots": snapshots,
        "warnings": list(stmt.warnings),
        "raw_schemes": raw_schemes,
    }


def main() -> int:
    check_oracle_pin()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    index = {"cases": []}
    for name, spec in sorted(CASES.items()):
        pages = spec["build"]()
        pdf = render_pdf(pages)
        expected = oracle_expected(pdf)
        # Fail loudly rather than emit a weakened/empty expectation.
        if not expected["accounts"] or not expected["raw_schemes"]:
            raise SystemExit(f"{name}: oracle produced no accounts/schemes")
        if "summary" not in name and not expected["events"]:
            raise SystemExit(f"{name}: oracle produced no events")
        doc = {
            "case": name,
            "provenance": "oracle",
            "oracle": (
                "Chavanni v0.7.0 @82c60bf cas_pdf._parse_cas_pdf_local "
                "+ pinned casparser read_cas_pdf, run on the synthetic "
                f"PDF {name}.pdf generated by gen_cas.py"
            ),
            "evidence": {
                "oracle_input": "synthetic PDF bytes (PDFium glyph extraction)",
                "homefolio_input": (
                    "positioned word-box atoms from the same text "
                    "placements (parseCamsCasAtoms); PdfBox extraction "
                    "on a real file is NOT covered by this harness"
                ),
                "synthetic": (
                    "fake investor/PAN placeholder/folios/ISINs/AMCs; "
                    "no real statement data"
                ),
            },
            "covers": spec["covers"],
            "printed_schemes": {
                "provenance": "construction",
                "schemes": PRINTED_SCHEMES[name],
            },
            "known_divergences": {
                "provenance": "classified-reference",
                "items": KNOWN_DIVERGENCES,
            },
            "source_hint": spec["source_hint"],
            "expected": expected,
        }
        (OUT_DIR / f"{name}.pdf").write_bytes(pdf)
        (OUT_DIR / f"{name}.atoms.json").write_text(
            json.dumps(atoms_json(pages), indent=1, sort_keys=True) + "\n"
        )
        (OUT_DIR / f"{name}.expected.json").write_text(
            json.dumps(doc, indent=1, sort_keys=True) + "\n"
        )
        index["cases"].append(
            {
                "case": name,
                "source_hint": spec["source_hint"],
                "provenance": "oracle",
                "events": len(expected["events"]),
                "cancelled": len(expected["cancelled"]),
                "snapshots": len(expected["snapshots"]),
                "accounts": len(expected["accounts"]),
            }
        )
        print(
            f"{name}: accounts={len(expected['accounts'])} "
            f"events={len(expected['events'])} "
            f"cancelled={len(expected['cancelled'])} "
            f"snapshots={len(expected['snapshots'])} "
            f"cas_type={expected['cas_type']} file_type={expected['file_type']}"
        )
    (OUT_DIR / "index.json").write_text(
        json.dumps(index, indent=1, sort_keys=True) + "\n"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
