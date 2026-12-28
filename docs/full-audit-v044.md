# Full audit v0.4.4 (versionCode 19)

Gate: waited for CDSL fix agent — v18 APK appeared and tree went quiet
within ~2 minutes; integrated on top of v0.4.3/18, bumped to 0.4.4/19.
Keshav directive applied throughout: Chavanni logic is transliterated
line-by-line; where Chavanni has an answer it overrides audit
suggestions (notably settlement: blank narration settles).

## Fixed

| Sev | Finding | Fix | Test |
|---|---|---|---|
| P0 | Bonus cost-spread/scaled | Separate nil-cost lot dated credit date; whole-unit floor equity/ETF, MF fractional (`Projection.applyBonus`) | AuditV044Test, updated CorporateActionFifoTest |
| P0 | Split term/grandfathering | Lot/consumption carry `splitDate`; gain term from split, loss from original; grandfathering only if acquisition+split ≤31-Jan-2018 | AuditV044TaxTest |
| P0 | Fabricated acquisition date | OpeningLot/TransferIn unknown date stays null | AuditV044Test |
| P0 | Import REPLACE reversed before insert | Tx inserted first; reversal only for actually-inserted replacement | existing import tests |
| P0 | Room append FK crash on dedup-ignored duplicate reversal | Target resolved to existing id or rejected with reason | existing persistence tests |
| P0 | FIFO split by person | Canonical account+instrument queue; person is lot metadata; person-scope `unattributedExcludedCount` | AuditV044Test |
| P0 | Biometric cancel dead-end | Every terminal path callbacks once (cancel, busy, error, unavailable) | compile + manual |
| P0 | ValueChart fitted-text crash (11.5sp) | Pure `fittedScale`, floor ≤ base; FitFigure same | AuditV044Test-style unit via fittedScale (app) |
| P0 | Correct CDSL password rejected | canExtractContent gate removed when password opened doc; AES-256/R5-R6 needles; wrong-password diagnostic wins | PdfLoadPathTest |
| P0 | Commit generic failure | Cause surfaced + commit guard partitions null-qty/no-ISIN rows to skipped with named reasons; review counts reconciled | Pipeline tests |
| P1 | XIRR unpriced holdings | Detail+snapshot exclude unpriced open holdings with left-out disclosure; no zero terminal | existing |
| P1 | Harvesting quantity not FIFO | Suggested qty only for FIFO-first lot; lot-level note | tax tests |
| P1 | Price future/stale/split | Future-filter, 7-day previous window, stale flag, split/bonus-adjusted previous | existing |
| P1 | Dedup near-match before exact | Exact fingerprint first; fingerprint includes account/folio | ingest tests |
| P1 | Settlement release | Excluded broker row releases settled qty (quantity override); blank narration settles per Chavanni | SettlementTest |
| P1 | Holdings suppression | Only by mapped/inserted tx, not all preview tx | import tests |
| P1 | Person PAN-suffix collision / no-PAN multi | Review question, never silent merge | import tests |
| P1 | Backup merge ISIN conflict / blank ids | Guard + blank never matches | BackupTest |
| P1 | TaxPack CSV formula injection | Chavanni escape transliterated; TaxPack wired to Tax screen share | AuditV044TaxTest |
| P1 | CSV share binder crash | FileProvider EXTRA_STREAM; preview first 80 lines | compile |
| P1 | Main-thread tax/health | produceState + Dispatchers.Default + loaded gates | compile |
| P1 | UI | QuietAction 48dp, FirstRun icon contrast + disabled dim, reduced-motion, RadioButton role, duplicate ", selected" removed, health snooze/limit persist + live region, look-through masking/"a year"/empty state, tab dead band, DataHealth double margin, diagnostics wrap, Summary gap | compile |
| P1 | Privacy | Replace-restore lock clamp; no-credential stays locked w/ recovery; validate-before-snapshot + save result; delete-all clears share cache/crash/SAF grants; diagnostics PAN spaced/underscored + redact on read | existing |
| P1 | Parser fidelity | Positioned PdfBox extraction seam (TextPosition cells), forced depository routing, MF reversal exact-match cancellation, status whole-cell vocab + Order State alias, generic-alias import removed (blocking mapping question), statement-total mismatch quantified, ISIN-less rows counted/named | ingest tests |
| P2 | Cheap wins | CI :core:database:test, fetch-fonts curl -f, store listing backup/BSE/NPS/benchmark | — |

## Remains (ranked, honest)

1. Parser transliteration is partial: positioned seam exists as alternate
   pass, not primary column extraction; MF staged buffer (stamp-duty
   allocation, sign-fix order), broker exact-recipe fast paths, mapper
   questions/persistence, XLSX multi-sheet, DPC9 literal port — see
   docs/parser-transliteration.md. Critique rounds must continue.
2. ImportReview full LazyColumn (row cap not yet; eager Column remains
   for very large statements), backup/restore holder hoisting,
   scheduled-backup UI pending state, import cancel job wiring.
3. Dead-code sweep incomplete; 7 unreachable files remain listed
   (Overview/EpfTax/Speculative/BonusStripping/CaRatios/Disclosure/
   CarryForward) — wire-or-delete needs S1 tax-wiring decision.
   TaxPack is wired. Port-matrix CaRatios/Disclosure overclaims stand
   corrected here: engines exist, not wired to UI.
4. Keshav decisions: targetSdk 36, release R8/signing/AAB, name/
   trademark, baseline profile, strings.xml i18n, MF disclosure
   pipeline, merger/RSU/FX model, fetch-fonts commit+SHA pin (needs
   subsetting in CI).
5. Non-INR dividend/interest tax wiring count, request-log write-ahead,
   consent re-check inside per-holding loops (per-source exists),
   scheduled-backup foreign-folder takeover confirm UI.
