# Chavanni delta + branch fix — Homefolio v0.4.6

Chavanni pulled (user-authorized) 63e124e (just after v0.6.0) → 82c60bf
(contains v0.7.0 baa4a7d + Unreleased tail), 247 commits. Static plain-text
reading only. Full 35-row delta table: `docs/chavanni-delta-audit-raw.md`.

## Delta headline
- Kotak Neo recipe DOES exist in latest Chavanni
  (`recipes/bundled/kotak_neo_transaction_statement.toml`, 1216d1e, community
  status) — branch provenance was right against latest, wrong against old.
- Centre of gravity: foreign-assets vertical (FX ledger, SBI TT rates,
  RSU/ESPP, Schwab/E*TRADE parsers, Schedule FA) — Homefolio Missing,
  one model+DB+tax programme, product call needed. Not attempted here.
- P0 small ports done: KFintech stamp-duty reprint dedup (c9c4cd2),
  CDSL unchanged-balance skip/trust (fcfc036/7f4f6f4), damaged marked
  UTF-8 refusal (98be544), blank-ISIN-beside-ISIN blocker (cc0c2e1).
- Carry-forward completion ported (speculative leftover null-not-zero,
  years-left 8y/4y, unknown-when-sale-unknown, tax-pack rows).
- Remains: foreign/RSU, look-through UI layers + disclosure pipeline,
  announced dividends, compact formatting alignment, govt bonds ≠ SGB,
  grouped NPS changes, missed-split ISIN lookup, exit-load terms.

## Branch feat/cas-parser-and-import-parity b2f1570 — fixed, superseded
Was DO-NOT-MERGE (no compile, heuristic invention, routing regression,
mapper hijack). Fixed in isolated clone, integrated to main tree v0.4.6;
branch itself not pushed/merged — superseded by this release.
- Compile constants defined; heuristic amounts deleted, positional
  templates or NeedsReview, unknown=null end-to-end.
- Summary/detailed per-ISIN exclusivity; MF merge ISIN-only.
- Routing: MF issuer/structure wins, depository needs layout markers.
- Blank cells preserved; named counted skips; UCC masked.
- Kotak exact-recipe only, charges three-way reconciliation, F&O gate,
  Buy/Sell only, DMY dates.
- NPS summary note removed; Chavanni count warning only, no leak.
- Mapper: remember default off, save only after commit, undo deletes,
  forget/edit, malformed quarantine, stale-state clear, masking,
  manual-entry escape, fileKind required, blocking questions explicit.
- Critique round fixed routing steal, stamp-duty fingerprint, blank-ISIN
  gaps, UTF-8 line counting, DPC9 decoding, Kotak date pivots, mapper
  masking/lifecycle; glued-decimal segmentation rewritten (code was wrong).

## Evidence
Clone: full test + assembleDebug green, 1,189 executions 0 failures
(app 272×2, ingest 369, ledger 106, tax 81, feeds 63, model 19, privacy 7).
Local integration build + signer + push recorded in release report.
Not device/real-file verified.
