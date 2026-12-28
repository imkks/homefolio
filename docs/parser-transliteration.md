# Parser transliteration vs Chavanni (v0.4.4)

Directive (Keshav): line-by-line transliteration, same regexes/order/
fallbacks; Kotlin/Android-forced differences noted. Chavanni read as
static plain text only.

## Per-parser before/after

| Parser | Chavanni source | Divergence found | Alignment in v0.4.4 | Still divergent |
|---|---|---|---|---|
| CDSL/NSDL CAS | cas_pdf.py, cdsl_dpc9.py; casparser positioned extraction | Flat text + regex reconstruction; UCC section missing in legacy; no statement-total check; null-qty holdings reached commit | CdslCas.kt (CDSL agent) UCC/folio; positioned PdfBox seam (TextPosition cells, tab column joins) as alternate pass; total mismatch quantified; commit guard partitions null-qty/no-ISIN to skipped named; forced depository routing on issuer+DP/UCC; ISIN-less rows counted | Positioned extraction not primary; DPC9 literal port + truncation guard; summary/detailed dedup keep-detailed; per-BO maps |
| MF CAS CAMS/KFintech/MFCentral | cas_pdf.py _parse_mf_cas, _classify_transaction:648-776, mfcentral _finalize_scheme | Reversal as taxable opposite leg; stamp duty standalone | Reversal exact-match cancellation (both legs) in CasTextParsers; lateral-shift/gift direction already wording-based | Staged per-scheme buffer order classify→dedupe→sign-fix→running→reversal→allocate→emit; stamp/STT proportional allocation; opening-lot source gating; AMC+folio identity |
| Broker Zerodha/Groww/Kuvera/Upstox | zerodha.py, recipes/*.toml, status_columns.py | Status substring skip; Order State column missed | Whole-cell status vocab (STATUS_LEAVE_WORDS), Order State/Result aliases, unknown status = review warning | Exact ordered-heading recipe fast paths, required-header refusal, F&O allowlist all brokers, charges aliases summed, accountHash dedup, trade-id dedup/sort |
| Generic/mapper/XLSX/JSON | mapped.py, mapped_columns.py | Auto-map + generic-alias import, questions demoted | Generic-alias fallback removed: confidence<0.4 → blocking mapping guidance, nothing added | Mapper panel+persistence, defaultMapping guesses nothing, date-order classify/resolve, strict numbers, XLSX sheet choice, CSV UTF-16/pipe, statement-v1 bounds |
| Extraction/password/routing/commit | cas_pdf.py, mfcentral_cas.py, preview.py, common.py, settlement.py, commit.py | canExtractContent gate rejected correct password; AES needles missing; corrupt beat wrong-password; differentHolder account/folio; row-count alternate scoring | Gate removed when password opened; AES-256/R5-R6 needles; wrong-password wins; PAN-only holder; identity/skipped alternate scoring; settlement blank settles (Chavanni) | Dedup two-pass global assignment, REPLACE one-to-one + stale-preview, commit pre-validation blockers, saved-password reactive retry, ZIP tie-break |
| Ledger/FIFO/CA, tax | core/ledger, core/tax (Chavanni) | Bonus cost-spread; split term; person-split FIFO | Nil-cost bonus lot, splitDate term/grandfathering, canonical FIFO | Bonus-stripping wiring, carry-forward wiring |

Intentional divergences (documented): unknown narration → null/review;
malformed grouping → null+warn; summary holdings import; page-break
narration join; Android-only UI/lock/backup have no Chavanni answer.

Critique round 1 (this release): re-diffed settlement (blank settles —
audit suggestion reverted), hybrid MFCentral routing (forced depository
must not steal MF summary), reversal pairs (purchase/redemption + price
exact only). Further critique rounds required before claiming parity.
