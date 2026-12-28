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

## Round 2 critique+fix A (MF CAS + depository)

Independent line-by-line re-diff (cas_pdf.py, mfcentral_cas.py,
cdsl_dpc9.py:588-1305). Grouped divergence count: **48 found /
25 fixed / 23 remaining** (remaining are intentional Homefolio
review-surfacing, model-forced, or casparser-source-unavailable;
see the Round 2 report for the enumeration).

Fixed: `_merge_scheme_rows` (folio+ISIN merge, cost-drop rule,
cross-block staged re-emit); BONUS stamp-duty eligibility;
segregation sign-fix keeps pre-flip type; summary NAV cost/close
fallback; MFCentral period-opening global warning; positioned
extraction primary for MF CAS + tab-cell normalization in the MF
parser; CDSL UDiFF/Easi CSV literal port of `parse_cdsl_csv`
(section/preamble/blank-reset, ISO exact-width + truncation, Src/
BO/ISIN guards, acctTp/booking-code tables, strict ISO date/qty/
direction, reversed-period, per-BO coverage/PAN/holder, ISO
narration/unclear/bonus quality, ISO SOH summary/breakup/taint,
legacy transfer-only typing, legacy SOH aggregation) gated by
`_is_cdsl_csv_head`; NSDL consolidated casparser-layout dispatch
(holdings only, NSDL balance-shortfall rule, source/issuer
labels); roster owner PAN attribution; MF dash-placeholder
numerics; opening-lot quality flags on depository holdings.

Still divergent (grouped): MF page-break dedupe proof, running-
balance resync, trailing-slot strictness, fixed column layout,
probe/summary-raise, folio/AMC/scheme identity capture, emit-drop
vs review-surfacing + cancelled-event list + fees shape,
snapshot/opening gating breadth, limits, investor metadata, loop
order/unclosed-warning grouping, positioned geometry; depository
XLSX tabular reader, casparser nsdl.py bonds/listing/holder
tuple (source not in Chavanni tree), whole-document phase scans,
`_merge_isin_rows` exact-dedup, balance-warning supersets,
zero-holdings/NPS fallback, pseudo-folio/price model, legacy
non-consolidated heuristics, CDSL CSV masking/null/skipped-count
model differences and named-warning supersets.

## Round 3 critique+fix (5 failing ingest tests + remaining groups)

Five failures resolved: 1 code fix (NSDL consolidated dispatch:
sole roster demat account attributed at HOLDING STATEMENT when no
DP Name section header precedes it; "Transaction Statement"
heading switches holdings mode off like "Statement of
Transactions"), 4 test corrections against the oracle (real UDiFF
header `SctiesSttlmTxId`, key `sctiessttlmtxid` cdsl_dpc9.py:692,977
+ oracle fixture; trailing newline so the open-last-row truncation
guard cdsl_dpc9.py:66-69,884-889 does not eat the final breakup
row in two fixtures; reversed/refunded are unknown status words —
status_columns.py:10-38 excludes them, mapped.py:403-410,437-455
questions/pends them, so they stay unclassified with a status
question, not skipped).

Remaining 23 grouped divergences re-critiqued; feasible fixes:
consolidated zero-holdings fallback is holdings-only (legacy
transaction-section rows dropped, counted and named; canonical
masks applied), exact-duplicate `_merge_isin_rows` dedup is named
(quantity still kept once vs oracle sum, cas_pdf.py:85-123), and
the CDSL reported-balance/no-holdings-rows warning branch matches
cas_pdf.py:514-524. The rest remain intentional review-surfacing
supersets, model-forced (positioned geometry, whole-document
phase scans, masking/null/skipped-count, cancelled-event/fees
shape, pseudo-folio/price), source-unavailable (casparser
nsdl.py bonds/listing/holder tuple), or large (XLSX tabular
reader, fixed MF column layout, page-break dedupe proof,
running-balance resync, limits, investor metadata). Not
gradle-verified in this round.

## Round 4 final critique B (broker/mapper/CSV/XLSX/JSON/pipeline/commit)

Verified done since the table above: exact ordered-heading recipes,
F&O allowlist all brokers, charges aliases summed with
total+components questioned, accountHash + Zerodha trade-id dedup/
sort, defaultMapping guesses nothing, date-order classify/resolve,
strict mapped numbers, XLSX sheet choice (core), CSV UTF-16/pipe,
statement-v1 bounds, two-pass global dedup assignment, REPLACE
one-to-one + stale-preview/commit blockers, saved-password reactive
retry, ZIP deterministic tie-break.

Fixed this round (was unclassified): app existing-transaction
wiring dropped source/externalId (`existingTransactions` set
UNKNOWN/null), so same-external-id, proven-distinct trade-id and
cross-source date-shift rules never fired against stored rows.
Import provenance now flows imports/import_items ->
PortfolioData.importProvenance -> ExistingTransaction, and a
duplicate row links its import item to the matched ledger event
so a manual entry matched by a tradebook gains provenance.
Residual: reassigned/undo-restored copies have no import item,
so their source/externalId are unknown again (fingerprint is
preserved for reassigned copies).

Remaining in this scope, classified: mapper panel + saved-mapping
persistence + sheet-choice UI (large; core analyze/questions exist,
blocking questions demote to review warnings with ambiguous fields
nulled/warned, sheet choice surfaces as a parse error naming the
sheets); generic-alias parser at confidence >= 0.4 (intentional
superset, Chavanni is mapped-only); statement-v1 EPF/PPF/NPS/FD/
custom kinds skipped+counted (model-forced, no ledger kinds);
commit still-new recheck is dedup-IGNORE+count, not a blocker
(stale duplicate/replace/settled targets do block);
skipped-conflict decisions are not remembered across re-imports;
>300-char name/symbol/account refusal (preview.py
`_refuse_long_names`) not ported for broker/generic rows (limits
group); user-authored broker recipes not supported (bundled three
only); covering-folio duplicate detection is masked-identity
limited; dedup assignment identical-row grouping >64 is
performance-only. Not gradle-verified in this round.

## Round 4 FINAL critique A (MF CAS + depository)

Independent re-diff of cas_pdf.py, mfcentral_cas.py, cdsl_dpc9.py
plus the in-tree helpers they call (ledger/quality.py
is_bonus_credit, ledger/disclosure_rows.py isin_security_kind,
ledger/settlement.py classify_narration, ingest/accounts.py).
Unclassified divergences found and fixed (tests:
ParserParityRound4Test, not gradle-verified in this round):

1. Dead-trade gate skipped a REVERSAL-wording row even when the
   exact opposite leg was already staged, keeping the taxable
   original (oracle stages + cancels, cas_pdf.py:1027-1055, no
   balance column needed). Gate now bypassed when staged matching
   would cancel.
2. Sign-fix re-ran full classify, so an explicit "out" word beat
   the flipped sign ("Gift Out" balance-proven positive stayed
   GIFT_OUT; mfcentral_cas.py:933-963 derives direction from the
   flipped sign only). Directional raw/type now sign-derived.
3. Page-break dedupe signature compared printed tokens; oracle
   compares parsed date/Decimals (mfcentral_cas.py:984-991), so a
   reformatted repeat print ("5,000.00" -> "5000.0") double-counted.
4. Stamp/STT allocation treated an unmatched reversal (raw type
   still PURCHASE/SWITCH_IN) as a buy leg; oracle stages it as
   TRANSFER_IN/OUT + REVERSAL (cas_pdf.py:1056-1067), ineligible.
5. Explicit zero-unit non-dividend rows emitted as confident typed
   trades; oracle emit drops them (cas_pdf.py:1136-1151). Kept for
   review, untyped (dash/null units stay typed: quantity-unknown
   is a model distinction).
6. Global depository reversal cancellation matched a later leg and
   crossed accounts; oracle searches backwards within one account.
7. is_bonus_credit regexes were paraphrased: "Bonus Ltd" and
   "Bonus transmission" read as nil-cost bonus credits, "CA Bonus
   transfer" did not (quality.py:374-398 verbatim now).
8. _infer_kind bond-name branch ran before the share/trust ISIN
   check, which is in-tree (disclosure_rows.py:90-104), not
   source-unavailable: a share ISIN named "...Bond..." was custom.
9. _dec rejected Python-Decimal exponent/underscore quantities
   ("1E+2", "1_000") as malformed (cdsl_dpc9.py:88-97).
10. CDSL convert: NPS-only warning fired (and duplicated) when
    accounts existed but holdings were empty (oracle: NPS-only
    only when no accounts, cas_pdf.py:649-663); skippedRows was 0
    despite dropped no-ISIN/zero-qty rows.

Every remaining grouped divergence, classified:

- Intentional superset (accept/review instead of drop/raise):
  unknown narration, malformed grouping, summary holdings import,
  page-break narration join, emit-drop vs review rows, cancelled-
  event list shape, TDS/unallocated-tax visibility, dead-trade
  gate for non-oracle wording (cancelled/canceled/dishonor),
  extra narrations (registration, pledge-units, income
  distribution, interest/split fallback), structural-pattern
  supersets (optional colon, NAV/valuation variants), CAMS/
  KFintech opening lots, summary/detailed dedup keep-one exact
  repeat (named), balance-warning supersets, zero-holdings/NPS
  fallback to legacy instead of raise, running-balance resync
  after a warned mismatch, per-scheme unclosed warning instead
  of one grouped warning, no MFCentral resource caps
  (pages/chars/transactions/warnings/field length: accept-and-
  review; resource risk on huge files remains), XLSX depository
  tabular reader (no Chavanni XLSX form to transliterate).
- Model-forced: positioned geometry (text lines/tabs, no glyph
  coordinates, page index or is-first-on-page; boilerplate proxy
  for page breaks), fixed MF column layout vs header/trailing-
  slot reconstruction, whole-document phase scans vs page-scoped
  casparser scans, folio/AMC/scheme identity capture under
  masking (raw folio/BO/PAN never stored), investor metadata
  (name/email/joint holders not stored), fees/cancelled shape,
  pseudo-folio/price and unknown-cost-as-null, CSV/DPC9 masking
  + null price/amount + skipped-count model, legacy non-
  consolidated depository heuristics on flat text, instrument
  kind left to the downstream classifier in CdslCas (no AMFI/
  MFISIN DB on device), Decimal division scale in merged price.
- Source-unavailable: casparser nsdl.py bonds/listing/holder
  tuple and cdsl.py cell templates beyond the shared layout
  (library not in the Chavanni tree), MFISIN/AMFI DB and
  listed-FMV table lookups, casparser CAMS/KFintech internals
  behind _parse_mf_cas's dict contract.

No other unclassified MF CAS / depository divergence found in
this round. Remaining items above are parity gaps by design,
model, or missing source — not zero.
