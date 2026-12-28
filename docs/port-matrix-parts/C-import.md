# Stream C — Import/ingest port matrix (Chavanni → Homefolio)

Date: 28 Dec 2026. Base: Homefolio v0.4.1 (parsers hardened v0.4.0,
see `docs/parser-robustness-v040.md`). Chavanni read as static
plain text only (`core/ingest/**`, plus `core/ledger/settlement.py`
for settlement matching). Nothing in Chavanni was run. Homefolio
was **not built** in this stream (per instructions); new tests are
written but unverified by execution.

Status: **Ported** (parity for the mobile model) / **Partial** /
**Missing** / **Excluded** (server/desktop-only by positioning).

## Counts

34 audited areas: **20 Ported, 9 Partial, 3 Missing, 2 Excluded.**
Ported in this stream: generic column mapper (core + auto-routing),
settlement matching, statement-v1 JSON, Chavanni universal CSV,
status-column detector, file guidance, instrument name/kind rules.

## Matrix

| # | Chavanni area | Status | Evidence / divergence |
|---|---|---|---|
| 1 | `parsers/cas_pdf.py` CAMS/KFintech detailed CAS | Ported | `Cas.kt` MutualFundCasParser; v0.4.0 header-driven columns, opening lots, balance reconciliation, wrapping, classification (parser-robustness doc). Real-file verification still outstanding. |
| 2 | `parsers/mfcentral_cas.py` | Ported | Same parser + narration classifier in `Values.kt mapTxType`, cross-checked vs MFCentral ordering. |
| 3 | NSDL/CDSL demat CAS PDF | Ported | `Cas.kt` DepositoryCasParser, confidence-capped; amount never invented. |
| 4 | `parsers/cdsl_dpc9.py` DPC9 + UDiFF + Easi CSV | Ported | `BrokerParsers.kt` DepositoryTabularParser + `parseDepositoryDpc9`; breakup vs total cross-checked. |
| 5 | `parsers/zerodha.py` tradebook CSV/XLSX | Ported | ZerodhaTradebookParser; delivery-segment gate, status words, header scoring. |
| 6 | Recipes: Groww/Kuvera/Upstox (`recipes/bundled/*.toml`) | Ported (formats) | Groww/Kuvera/Upstox parsers hard-coded with real headers (v0.3.8 sweep). |
| 7 | Recipe system (`recipes/schema|store|contribute.py`, TOML, enable/disable, ambiguity) | Missing | No user/community recipe import. Column mapper covers unknown formats instead; recipe contribution flow is desktop/server-shaped. |
| 8 | `parsers/mapped_columns.py` + `mapped.py` generic column mapper | **Ported (this stream)** | `ColumnMapper.kt`: field suggestion (Chavanni hints incl. NPS/PRAN ignore, unit-price vs units, buy/sell qty), type sources (column / quantity-sign / buy-sell columns / all-purchases), word meanings with restricted switch/dividend/bonus/split → leave-out, status meanings, date-order evidence+question, amount-basis (before/after charges, Chavanni rounding tolerance, stored gross), charges-are-credits, fees+STT summing, total/footnote left-out counting, kind refusal (SGB≠MF, fund ISIN≠share), saved-mapping signature + encode/decode. Auto-routed in CSV/XLSX when no broker format fits (confidence < 0.4); mapping summary + blocking questions surface as review warnings. Divergence: no interactive per-column picker UI yet and saved mappings are not persisted by the app; unanswered rows stay needs-review instead of blocking the file. Catalogue/instrument-choice questions (AMFI catalogue matching) not ported. |
| 9 | `parsers/status_columns.py` | **Ported (this stream)** | `StatusColumns.kt`: leave/use word sets, status-heading rule (not bare State), unlabelled-column detection, damaged-cell (mixed) issues, unicode word splitting. Used by column mapper; broker parsers keep their own non-executed handling. |
| 10 | `parsers/chavanni_csv.py` universal CSV | **Ported (this stream)** | `ChavanniCsvParser` in `StatementV1.kt`, detected by trade_date+event_type headings in CSV and XLSX routing; spreadsheet-damage refusals (decimal comma, shortened E+ account numbers, non-ISO dates, exported-ledger format_version). Kinds HF cannot model (epf/ppf/nps/fixed_deposit/custom) skipped+counted with warning. |
| 11 | `parsers/standard_statement.py` + `statement_schema.py` statement-v1 JSON | **Ported (this stream)** | `StatementV1Parser` + strict MiniJson (no NaN/Infinity, duplicate keys refused, depth/size caps): unknown keys, non-string decimals, bad PAN/date named as `events[i].field`; snapshots → holdings; VALUATION → holding; DIVIDEND_REINVEST/SWITCH_*_MERGER/SEGREGATION/SGB_ISSUE/RSU_VEST mapped; PAN group inference; transcribed-by-agent warning. Routed by content in app (`StatementFormat.JSON`), JSON mime in picker. NPS/FD/EPF detail validation (PRAN pairing, FD terms, EPF splits) not ported — those kinds skip+count. |
| 12 | `file_guidance.py` unknown-file guidance | **Ported (this stream)** | `FileGuidance.kt`: kind/brand detection, fixed-word-only column echo with PAN/long-number masking, holdings/P&L snapshot notes, supported-format list with download hints. Wired as warning when tabular routing cannot match columns. XLSX sheet-scan/formula/hidden-sheet inspection not ported (Xlsx reader already warns on sheets). |
| 13 | `instrument_names.py` fuller_name | **Ported (this stream)** | `fullerInstrumentName` in `InstrumentNames.kt` (placeholder/ticker/ISIN names, .NS/.BO and EQ/BE suffixes). Not yet applied in identity resolver merge path. |
| 14 | `instrument_kind.py` kind rules | **Ported (this stream, partial tables)** | `instrumentKindForRow`: segment MF, SGB name/ticker, ETF name, fund-ISIN (INF) refusal both ways. SGB tranche-by-ISIN and disclosure security-kind tables stay in core:tax/app, not duplicated. |
| 15 | `depository.py` + `ledger/settlement.py` settlement matching | **Ported (this stream)** | `Settlement.kt`: per-day netting, 5-day window, credits-before-debits, earliest-day-first, capacity used once, off-market/unclear never settle, CDSL short codes (ON/EP/OF/SETTLEMENT/MDR/MCR with reference-tail guard), market-sale narration. `Pipeline.buildPreview` reclassifies New depository rows as `Classification.Settled` (stored depository rows consume capacity first); commit plan skips fully-settled, partly-settled remainder needs answer (`includeSettledRemainder` imports remainder only, cost unknown). Review UI labels settled rows; app commit never inserts them. Not ported: depository group questions (credit/bonus/debit/market-sale answer flows), own-demat cost carry, read-time re-derivation when a later tradebook arrives (settlement is decided at preview; a credit imported before its tradebook stays a transfer). |
| 16 | `conflicts.py` remembered conflict skips | Partial | Per-row conflict resolution exists (keep/keep-both/replace); decisions are not remembered across re-imports by fingerprint (incoming/ledger partner fingerprints not ported). |
| 17 | `accounts.py` account matching | Partial | `StatementIdentityResolver`: masked-PAN person, account by masked ref+label, deterministic ids, folio/demat typing (now kind-hint aware). Missing: joint-holder routing, owner-conflict confirmation, shared-folio confirmation, folio merge/preferred institution, manual-account identity rules, PAN confirmation questions. Masked-only identity is a deliberate privacy divergence. |
| 18 | `models.py` dedup key / occurrence | Ported | Fingerprint incl. printed balance + occurrence-aware preview classification; cross-source near-match, currency in near-match (v0.4.0). |
| 19 | `pipeline/preview.py` preview groups | Partial | New/duplicate/conflict/**settles**/needs-review groups now exist; Chavanni question groups (depository answers, account confirmation, ignored instruments) do not. Cancelled-by-statement rows: partial via CAS classification. |
| 20 | `pipeline/commit.py` commit blockers/revalidation | Partial | Commit plan + app transaction; no revalidation that rows are still new at commit time, no commit-blocker list UI. |
| 21 | `pipeline/undo.py` undo preserving manual edits | Partial | Batch reversal undo exists; replay-preserving-manual-edits undo not ported. |
| 22 | `pipeline/reread.py` retained files + re-read | Excluded | Statement bytes deliberately not retained (privacy positioning). |
| 23 | `pipeline/common.py` cross-source dedup/conflicts | Ported | Pipeline near-match/conflict rules; suppressed/ignored-instrument dedup missing (no ignored list). |
| 24 | `parsers/csv_guard.py` strict CSV guard | Partial | `Csv.kt` strict tokenizer (stray/unterminated quotes hard errors, caps, encoding fallback) + grouping repair; csv_guard's merged-cell/row-like-line and strict-heading-column validation not ported. |
| 25 | `xlsx_workbook.py` checked XLSX | Ported | `Xlsx.kt` zip/XML reader with XXE/zip-bomb caps, sheet scoring, other-sheet warnings. Formula-cell and hidden-sheet notices partial. |
| 26 | `parsers/interface.py` detect-with-reason registry | Partial | Header-confidence detection + content routing in app; no per-parser detection reason/confidence surfaced in UI beyond warnings. |
| 27 | `child_jobs.py` / `limited_child.py` sandboxed parser process | Excluded | N/A mobile; app sandbox + size/row caps instead. |
| 28 | Saved CAS passwords (`core/secrets.py` equivalent) | Ported | Keystore `CasPasswordStore`, spelling-variant attempts, PAN hint. |
| 29 | Generic fixed-alias CSV (HF-only fallback) | Ported | GenericCsvParser remains for documented interchange columns; column mapper now handles the rest. |
| 30 | Preview reconciliation vs statement totals | Ported | CAS balance reconciliation + review counts (v0.4.0); broker-file total-row reconciliation partial. |
| 31 | Reversal detection (bounced SIP etc.) | Partial | Broker/CAS reversals parsed and classified; preview naming of reversal pairs partial. |
| 32 | Multi-PAN / joint / nominee attribution | Partial | Nominee/co-holder never holder, per-row masked PAN, multi-PAN warning; joint ownership model missing (see #17). |
| 33 | Share-target / VIEW intent import | Missing | Picker only (platform feature, not Chavanni parity). |
| 34 | More brokers (Dhan/Angel/ICICI/HDFC), NPS/EPF/PPF/AIS statements | Missing in both | Column mapper is the interim path for unknown broker CSV/XLSX. Counted Missing here for HF roadmap honesty. |

## Ported this stream — files

Core (`core/ingest/.../com/homefolio/ingest/`):
- `Settlement.kt` (new), `StatusColumns.kt` (new),
  `ColumnMapper.kt` (new), `StatementV1.kt` (new: statement-v1 +
  Chavanni CSV + MiniJson), `FileGuidance.kt` (new),
  `InstrumentNames.kt` (new)
- `Model.kt`: SourceKind.COLUMN_MAPPING/CHAVANNI_CSV/STATEMENT_V1,
  `Classification.Settled`, `ImportPreview.settlesCount`
- `Pipeline.kt`: settlement classification pass, commit-plan
  settled handling, `includeSettledRemainder`
- `Parsers.kt` / `Xlsx.kt`: Chavanni-CSV + column-mapper routing,
  unknown-file guidance warning

App (import UI wiring only):
- `data/importing/StatementImport.kt`: JSON format routing,
  source labels/scores, kind-hint asset class/account type
- `data/importing/ImportReviewDecisions.kt`: settled rows never
  inserted, excluded from needs-review
- `data/mapper/IngestLedgerMapper.kt`: event source for new kinds
- `data/persistence/RoomImportRepository.kt`: settled persisted
  as duplicate-class import item
- `feature/importreview/ImportReviewScreen.kt`: settled labels
- `feature/inbox/InboxScreen.kt`: JSON/text mimes, supported-format copy

Tests (new, not executed — no build this stream):
- `SettlementTest.kt` (9 tests), `ColumnMapperTest.kt` (10),
  `StatementV1Test.kt` (4) in `core/ingest/src/test/...`

## Remains (ranked)

1. Interactive column-mapper picker UI + persisted saved mappings
   (core analyze/questions/encode/signature ready).
2. Depository group questions + read-time settlement re-derivation
   (credit imported before its tradebook).
3. Remembered conflict skips; joint/owner-conflict account rules.
4. Recipe system; share-target import; more broker parsers.
5. Real-file verification of CAS/broker/mapped formats on device.
