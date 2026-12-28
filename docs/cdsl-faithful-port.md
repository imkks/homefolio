# CDSL CAS — faithful port notes (for parser-programme coordinator)

Keshav directive: port the code, each line the same, just translate to Kotlin.

## Oracle chain (proven)
- Chavanni has **no native CDSL PDF text parser**.
  `src/chavanni/core/ingest/parsers/cas_pdf.py:1` "powered by casparser";
  `pyproject.toml` pins
  `casparser @ git+https://github.com/codereverser/casparser.git@0c1300a57c2275fe5830c4e77e61f5868e0cc0d6`.
- casparser `casparser/parsers/detect.py:detect_file_type` — CDSL iff first
  2 pages contain `Central Depository Services (India) Limited`.
- casparser `casparser/parsers/cdsl.py:parse_cdsl` — 3 phases:
  1. page-2 account roster (summary demat rows + MF-folios pseudo-account,
     owners from `(PAN: …)` lines),
  2. descriptive MF blocks → scheme-code → {scheme_name, folio, isin, ucc},
  3. holdings walk: `DP Name … BO ID/DPID` / `DP ID … CLIENT ID` section
     headers, `statement of transactions` switches holdings mode OFF,
     `holding statement … as on` → equities mode,
     `mutual fund units held as on` → MF-folios mode.
  Holdings row (`_parse_holdings_row`): ISIN | Security | Current Bal |
  Frozen | Pledge | Pledge Setup | Free | Market Price | Value —
  positional: num_shares = first data cell, price = second-last,
  value = last. INF ISINs in that table route to mutual_funds (ETFs).
  MF row (`_parse_mf_holdings_row`): name | ISIN | folio | [ARN/DIRECT] |
  units | NAV | [invested] | value | [TER, commission, profit, return%];
  discriminator = cell after folio (non-numeric ⇒ distribution column);
  folio tail splice (`910121125` + `82/0`); missing-ISIN inference from
  scheme-meta; `_resolve_cdsl_mf_pnl_returns` picks profit by
  value−invested identity, not position.
- Chavanni `cas_pdf.py:_parse_demat_cas` (line 277) + `_merge_isin_rows`,
  `_real_total_cost` (zero = none), `_opening_quality`
  (cost_known, acquired_known=false), `_dec`, `_parse_date`:
  demat CAS = closing holdings only, OPENING_LOT per holding, qty<=0
  skipped, MF-folios pseudo-account → per-folio mf_folio accounts
  (folio or `SOA-MF`), MF cost = total_cost else value, price = avg_cost
  else NAV, balance-shortfall warnings (NSDL >₹1; CDSL only zero rows +
  balance >₹1), NPS-only error / NPS-skipped warning, closing-holdings
  warning. No transactions ever.

## Homefolio implementation
`core/ingest/.../CdslCas.kt` transliterates both layers with citations;
dispatch in `DepositoryCasParser.parse` (Cas.kt) only for CDSL-detected
text matching casparser's marker/layout; legacy heuristic parser remains
for NSDL + non-consolidated variants and as zero-holdings fallback with a
named warning. Tests: `CdslFaithfulTest.kt` (6) + existing
`CdslCasPdfTest.kt` legacy shapes unchanged.

## Three video bugs — causes
1. **Correct password rejected**: PDF opens, permission bit blocks text
   extraction; PdfBox honoured it. casparser/pypdfium2 ignores the bit.
   Fix in `PdfBoxTextExtractor.kt`: non-blank password supplied ⇒
   `setAllSecurityToBeRemoved(true)` in memory before permission check.
   Hint (`StatementImport.kt` CAS_PASSWORD_HINT): first/sole holder PAN
   capitals, nothing added (official CDSL/NSDL FAQ); some copies
   PAN+DOB DDMMYYYY; check covering email.
2. **Holdings columns not recognised / UCC-folio rows as holdings**:
   legacy parser treated descriptive MF blocks (Scheme/ISIN/UCC/Folio)
   and section rows as holdings, units/NAV unknown, 27 skipped.
   Faithful parser treats those blocks as scheme-meta only; holdings
   come solely from HOLDING STATEMENT + MUTUAL FUND UNITS HELD tables,
   positional columns (Current Bal, not Free/Pledge; invested =
   total_cost separate from value — explains units×NAV ≠ value row).
3. **Commit stage generic failure**: `maskAccountRef` emits `XXXX1234`;
   `AccountEntity` required `•`/`*` in identifierMasked ⇒ throw at
   commit, swallowed into generic message. Fix: `Entities.kt` accepts
   `XXXX` prefix; commit catch surfaces PAN-masked real cause.

## Divergences (documented in CdslCas.kt header)
- casparser consumes positioned atoms→Block/Cell (pypdfium2); PdfBox
  gives lines. Cell = token, block = line (+1 wrapped continuation);
  page numbers unavailable ⇒ roster/holdings scans whole-document,
  same markers/modes. Roster-miss accounts are created instead of
  dropping holdings (casparser cur_account=None drops them).
- `resolve_isin_by_amc_code` / MFISINDb (casparser-isin DB) not on
  device: scheme-meta inference kept, DB inference returns null + note.
- Unknown MF cost → null averageCost (Homefolio model), not
  Chavanni amount=value with cost_known=false.
- PAN masked at parse; bonds[] never populated by casparser CDSL, so
  Chavanni bond branch has no CDSL input.
- Hindi-font overlay PDFs: casparser itself notes ~half cells can be
  unreadable; atom overlay filter in extract.py not reproduced —
  legacy fallback + balance-mismatch warning cover partial reads.

## Verification state
- Full build earlier today (pre-faithful parser): 967 tests green,
  v18 APK signer = v17 (that APK predates faithful parser + video fixes;
  do not ship as final).
- After faithful parser: `:core:ingest:test` 240 tests, CdslFaithfulTest
  6/6 + CdslCasPdfTest 7/7 green; 2 failures in MF SIP dedup
  (AdversarialCasTest:1065, ParserSweepTest:352) from coordinator's
  concurrent Pipeline.kt edits, not CDSL — coordinator to resolve in
  integrated release (version already 0.4.4/vc19 in tree; no separate
  v0.4.3/v18 ship, no push from CDSL agent to avoid tree conflict).
- Not device-verified. Keshav's real CDSL TXN.pdf stays on device;
  retry = install integrated APK over current, import original PDF,
  password PAN capitals (PAN+DOB only if covering email says so),
  spot-check holdings count/units/value vs statement totals.

## Audit addenda (child critiques, for coordinator)
- Password: `setAllSecurityToBeRemoved(true)` alone does NOT clear
  PdfBox `currentAccessPermission`; the real fix is not gating
  extraction after a successful load (now in tree: blank password
  re-prompts, supplied password extracts anyway, matching pdfium).
  Remaining: corrupt-vs-wrong-password classification can dead-end
  re-prompt; unsupported-encryption throws on first variant; add
  lowercase password variant.
- Commit: canonicalise X-masks to `••••••<last4>` in resolver before
  matching/storage (manual accounts use bullets; exact-string match
  splits identity) — do before X-masked accounts persist. Entity now
  accepts short X-masks too. Filename sanitised PAN `XXXXX1234F` can
  still trip ImportEntity PAN_SHAPED when delimited.
- Legacy parser critiques (pay-in/out inversion, stale headerCols,
  summary+detailed double-count, raw-line folio leak) apply to
  NSDL/legacy path only; faithful CDSL path bypasses them.
