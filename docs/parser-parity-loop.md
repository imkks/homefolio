# Parser parity loop (v0.4.5)

Goal: every parser a line-by-line Kotlin transliteration of Chavanni,
critiqued in loop until a full critique finds zero unclassified
divergences. Chavanni read static plain-text only.

## Rounds
- R1 transliteration (5 streams): MF staged buffer/classifier/sign-fix/
  stamp-STT allocation/opening gating/AMC+folio; DPC9 literal port,
  per-BO maps, NSDL pay-in/out, positioned depository, X-mask canon;
  broker exact recipes/required headers/F&O allowlist/charges summed/
  accountHash/trade-id dedup; mapper questions/persistence/date-order/
  strict numbers/XLSX sheet choice/CSV UTF-16/statement-v1 bounds;
  dedup two-pass global assignment, REPLACE one-to-one/stale, commit
  blockers, saved-password retry, ZIP tie-break, filename PAN fix.
  Build: 3 test failures.
- R2 independent critique+fix (3 streams): MF _merge_scheme_rows,
  positioned MF primary, CDSL UDiFF CSV literal port, NSDL holdings-only;
  broker/mapper alignment; pipeline occurrence semantics + app wiring.
  Divergence: MF/depository 48 found/25 fixed/23 remaining grouped.
  Build: 5 failures (4 fixture/expectation vs oracle, 1 NSDL code).
- R3 critique+fix (2 streams): 5 failures resolved; broker/generic/
  mapper/pipeline 27 found/16 fixed/11 remaining grouped.
  Build: ingest+app green after Zerodha title routing fix.
- R4 final independent critique (2 streams): A found+fixed 10
  unclassified MF/depository divergences; B found+fixed 1 (app
  existing-transaction externalId/source provenance wiring).
  Remaining grouped divergences all classified: intentional
  review-surfacing superset, model-forced (PdfBox geometry, masking,
  null unknown), source-unavailable (casparser nsdl.py/cdsl.py
  internals, MFISIN/AMFI DB), large/UI (mapper panel persistence,
  sheet-choice UI), limits/perf. See parser-transliteration.md.

## Parity claim
Zero unclassified divergences in final critique. Not literal 100%
identity: classified divergences above remain, mostly deliberate
(review instead of Chavanni raise/drop; masked identity; PdfBox vs
pypdfium2 geometry). Real-file device verification still outstanding
(CDSL CAS on Keshav's phone is the true test).
