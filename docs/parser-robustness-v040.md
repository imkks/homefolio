# Parser robustness — v0.4.0 (28 Dec 2026)

Overnight swarm, 3 rounds: implement → adversarial critique (44 + 39 nasty
fixtures) → fix → re-critique → fix. Chavanni (`cas_pdf.py`,
`mfcentral_cas.py`, depository/broker parsers) read as plain-text oracle.
Goal: upload the exact CAS PDF received by email and it imports correctly,
or the failure names its stage in plain words.

## Why a real CAS couldn't load (ranked, all addressed)

1. Password dialog dead end — no hint CAS password is usually PAN in
   capitals; lowercase/spaced PAN rejected as wrong. Now: hint shown,
   spelling variants (trim/upper/space- and separator-stripped, DOB
   DDMMYYYY) tried before declaring wrong.
2. Picker greying out the file — MIME list now includes x-pdf, zip,
   x-zip-compressed, binary/octet-stream; content sniffing routes anyway.
3. Misrouting — `%PDF` had to be at byte 0, exact MIME, PK always XLSX.
   Now junk-prefixed/mislabelled/extensionless/zipped CAS route by content;
   DOCX is never XLSX; ZIP entries scored by content (detailed beats
   summary/P&L), not size, with not-imported counts warned.
4. Swallowed extractor failures — every load failure is now staged
   (read/route/decrypt/extract/parse/commit/undo) with actionable text.
5. Extraction layout — alternate PdfBox layouts retried when yield is
   suspiciously low (not only zero), best evidence kept; glued tokens
   (ISIN/date/amount), NBSP/ligatures/fullwidth repaired.
6. Permission-locked / empty-user-password PDFs prompt instead of
   reporting "scanned". Remembered-password save can no longer crash or
   wedge. Summary CAS, P&L PDF, scanned, HTML-as-PDF, truncated files each
   get their own explanation.

## Divergence vs Chavanni → fixed

| Area | Was | Now |
|---|---|---|
| MF CAS rows | single-line regex, decimals mandatory, assumed column order | printed header drives columns; header challengeable only when arithmetic+balance uniquely prove a permutation; stale header resets per scheme |
| Opening balance | never read; opening units lost | opening lot emitted distinct, exempt from covered-by-transactions, excluded from closing reconciliation |
| Balance check | none | opening + signed units vs every printed balance/closing; mismatch warns + caps confidence |
| Wrapping | wrapped scheme/narration dropped | joined across lines and page headers/footers; next scheme never swallowed |
| Classification | cancelled imported, IDCW guessed, STP mislabelled | cancelled/rejected flip only if balance proves it, else skip-counted; IDCW payout vs reinvest by units; switch/STP/SWP direction explicit→signed, never guessed; unknown → NeedsReview |
| Numbers | space-grouped read as 0, double-negative flipped, parenthesised shifted columns | Indian/space grouping, spaced parens, trailing minus, dash placeholders, malformed grouping nulled |
| Identity | nominee/joint PAN stole attribution, folio mask collisions merged | nominee/co-holder/second-applicant never holder; raw folio compared internally, mask disambiguated, raw never stored/output; dotted PAN masked |
| Depository | no tabular parser; holdings columns misread; amount invented | CDSL/NSDL legacy + ISO UDiFF + DPC9; breakup vs total cross-checked, corrected duplicates replace never sum, amount never derived |
| Broker CSV/XLSX | F&O as equity, summary preamble won header, unquoted grouping = ₹1 | delivery-segment gate, header scoring, grouping repair with capped confidence, totals/footer phantoms skipped counted |
| Dedup/commit | identical SIPs deduped, type-null rows inserted, holder last-4 | fingerprint includes printed balance; commit plan excludes needs-review by default; full masked identity; currency in near-match |
| Review | warnings truncated, NAV/folio invisible, no reject | all warnings counted, per-row type/date/units/NAV/folio/PAN, units×NAV flag, per-row include/exclude toggle, reconciliation always rendered |

## Evidence

- 590 tests, 0 failures (ingest 203 incl. AdversarialCasTest 44,
  AdversarialRound2Test 39, CasRobustness, DepositoryCasRobustness,
  Round3Cas; app 190). BUILD SUCCESSFUL via `./build.sh`.
- APK `Homefolio-debug-v15.apk` 43MB, v0.4.0/versionCode 15, signer
  SHA-256 matches v14 — installs over the top.
- Synthetic encrypted-PDF end-to-end test is infeasible on JVM
  (PdfBox-Android needs Android assets/Log); stages unit-tested with
  fakes. Decrypt+extract of a real registrar PDF needs device.

## Remaining risks

- Text-only parsing cannot recover true column positions; headerless
  remap is heuristic and always warned at low confidence.
- Narration/scheme continuation is heuristic; mitigated, not eliminated.
- Fingerprint format changed (balance appended): re-imports of pre-v0.4.0
  statements rely on near-match dedup.
- ISIN check-digit warnings fire on synthetic fixtures; correct for real.
- Summary CAS imports holdings as opening lots (unknown cost/date) rather
  than rejecting; policy change is one line if preferred.
- Not device-verified. Real CAS verification still needs Keshav's file.

## What Keshav should test (file stays on device)

1. Install v15 over v14. Inbox → import the exact CAS PDF from email.
2. Password: try PAN in capitals; lowercase should also work now.
3. In review, check counts: transactions, holdings, warnings, skipped —
   spot-check 3 rows field-by-field (date, scheme, units, NAV, amount,
   folio) against the PDF, especially SIP/switch/IDCW rows.
4. Check reconciliation card: ledger vs statement closing difference.
5. If anything fails, the error now names the stage — screenshot that
   message; do not send the statement file itself anywhere.
