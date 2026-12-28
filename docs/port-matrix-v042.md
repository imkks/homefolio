# Port matrix v0.4.2 — Chavanni → Homefolio (consolidated)

Date: 28 Dec 2026. Version 0.4.2 / versionCode 17.
Method: six parallel streams read Chavanni (`~/workspace/analysis/chavanni`)
as static plain text only (nothing run/built/imported) and ported missing /
partial behaviour into Kotlin; this document consolidates their fragments
(`docs/port-matrix-parts/{A-ledger,B-tax,C-import,D-feeds-lookthrough,
E-health-depth,F-backup-privacy}.md`, which carry the row-level evidence)
after the integration + critique pass compiled, tested and fixed the lot.

Build evidence: `./build.sh :core:model:test :core:ledger:test :core:tax:test
:core:ingest:test :core:feeds:test :core:privacy:test :core:database:test
:app:testDebugUnitTest :app:assembleDebug` — **926 tests, 0 failures**
(model 19, ledger 100, tax 74, ingest 227, feeds 63, privacy 7,
database 16, app 420). Not device-verified; live-feed endpoints ported
from Chavanni recipes (BSE, NPS, equity metadata) are not live-checked.

Status meanings: **Ported** = rule + tests in Homefolio (core-only items
are listed as such below, not hidden); **Partial** = core present,
wiring/depth missing; **Missing** = not in Homefolio; **Not relevant /
Excluded** = deliberately not ported by the offline, no-server positioning.

## Counts per stream

Fragment rows overlap where two streams audited the same capability
(settlement, look-through, backup health); the E rows for those are
reclassified once here to the state after all six streams landed
(E14 Missing→Partial via F, E18 Missing→Partial via D, E28 Missing→Ported
via C). Totals are the sum of fragment rows with that adjustment.

| Stream | Rows | Ported | Partial | Missing | Not relevant |
|---|---|---|---|---|---|
| A ledger/returns/overview/income/gifts | 45 | 28 | 11 | 6 | 0 |
| B tax | 48 | 34 | 11 | 3 | 0 |
| C import/ingest | 34 | 20 | 9 | 3 | 2 |
| D feeds/look-through/risk | 24 | 12 | 10 | 2 | 0 |
| E health/reconcile/CA/depth/people/alerts | 80 | 55 | 13 | 9 | 3 |
| F backup/privacy/export/diagnostics | 50 | 17 | 9 | 1 | 23 |
| **Total** | **281** | **166** | **63** | **24** | **28** |

## Ported in this pass (v0.4.2)

- **A:** family-gift + own-transfer matching with unclear-never-guessed,
  left-out reason codes, acquisition-facts XIRR (snapshot date is not a
  purchase date), unvalued transfer-out honesty, non-INR guard, undated
  as-of exclusion, TWR annualised + split-adjusted carried prices +
  boundary-price disclosure, overview totals/allocation/movers/monthly
  cashflows/period starts, FY income report + interest split + Schedule
  OS dividend periods. Integration wiring: left-out reasons in Summary,
  TWR/benchmark "a year" only when annualised, income card, holding
  detail XIRR over all instrument legs for the person.
- **B:** EPF two-account Rule 9D split, bonus-stripping s.94(8) evaluator,
  intraday speculative matcher + 4-year set-off, carry-forward vintages,
  tax-pack CSV bundle, FY2017-18 s.10(38), MLD/unlisted-bond deemed-ST,
  guessed-class loss as LT + harvesting exclusion, certificate-SGB limb,
  pre-2020 payer domicile, Schedule OS periods in Tax UI, manual-review
  class, 10% listed-bond cap.
- **C:** generic column mapper (suggestion, type/status words, date-order
  evidence, amount-basis, kind refusal, saved-mapping encode/decode)
  auto-routed for unknown CSV/XLSX, settlement matching (per-day netting,
  5-day window, CDSL short codes) with preview/commit handling,
  statement-v1 JSON + Chavanni universal CSV, status-column detector,
  unknown-file guidance, instrument name/kind rules.
- **D:** look-through engine (coverage honesty, SEBI overlap, sector/cap,
  Herfindahl, plan/fee audit), disclosure-row classification, risk notes
  (all rule groups, pure function), BSE bhavcopy fallback, NPS NAV
  (opt-in), equity-metadata parser/merge, CA ratio matchers, Summary
  look-through card with honest not-loaded state.
- **E:** data-health depth (oversold, proceeds-unknown, balance stale,
  statement stale/coverage, ISIN-link, double-count, owner mismatch,
  people suggestion), reconcile vs statement, corporate-action purpose
  parser + proposal queue + coverage, NPS/EPF/FD/SGB instrument depth,
  repeat-monthly, account reassign (reversal + recreate), alerts
  (5 rules, dismiss/snooze), change-set validation/fingerprint.
- **F:** scheduled encrypted backups to a SAF folder (marker fail-closed,
  7 daily/3 monthly retention, read-back verify), pre-restore snapshot +
  undo restore, CSV formula-injection escaping, diagnostics report with
  redaction, crash-log redaction, delete-all clearing backup config.

## Critique-round fixes (integration, with regression tests)

Adversarial re-check of the new logic against Chavanni edge cases found
and fixed: EPF ₹5L threshold required both splits recorded (was granted
on estimated own part), duplicate-FY double threshold, orphan interest
split unknown; bonus-stripping buy window is strict before record/ex
date and unknown purchase date marks bonus cost unknown; cumulative
rounding in bonus/speculative/look-through allocations (per-slice
rounding could overshoot and go negative); gift pairing blocked by an
explicit link to a third account; split factor applied once when
recorded per account (gifts + price adjustment, scope-independent);
XIRR acquisition date after terminal leaves the instrument out;
look-through negative weights invalid / negative values uncovered;
settlement stored rows are depository-only and grouped per holder;
column mapper zero price unknown, ISIN shape + check digit, foreign
currency column warned; scheduled-backup duplicate-name prune, future
last-success, SAF rename detection by document id; account reassign is
one transaction with deterministic copy identity and the original
fingerprint preserved for import dedup. Tests proven wrong against
Chavanni semantics and corrected (documented in the test files):
look-through sector fixture, equity-metadata opt-in toggle, PRAN length,
concentration per-holding alerts, harvesting guessed-class fixture.

## Core-only (ported + tested, no app wiring yet — honest list)

`Overview.*` (totals/allocation/movers/monthly/periods — Summary still
uses its own snapshot derivation), `EpfTax`, `BonusStripping`,
`Speculative`, `CarryForward`, `TaxPack` (ledger-replay/app wiring
remains), column-mapper interactive picker + persisted saved mappings
(encode/decode/signature ready; auto-route uses defaults), risk-note
inputs beyond the look-through report (reconcile/double-count/headroom/
LTCG/stale-import DTOs exist, app does not feed them; no dismiss UI),
`fullerInstrumentName` merge path, equity-metadata fetch/persistence,
income CSV export. These are Partial rows in the fragments, not dead
code by accident: each has tests and a named wiring step below.

## Remains, ranked

1. **Real-file verification** — CAS/broker/mapped-column imports and the
   new BSE/NPS/metadata endpoints on device; parser tests are synthetic.
2. **MF disclosure download pipeline** (blocks overlap UI) — zstd SQLite
   bulk source needs a dependency + licence/ToS decision, or AMC files /
   user-imported disclosure CSV. Engine is ready; card says not loaded.
3. **Ledger model depth** — pending bonus, demerger/merger/ISIN-change,
   account links (broker↔demat), custom/RSU/foreign-currency model,
   cash-ledger kinds (EPF/PPF/FD/NPS contribution history). Each needs
   model + DB migration + import/tax interaction together.
4. **Tax ledger integration** — bonus-stripping/intraday/EPF/carry-forward
   into replay, harvesting and Tax UI; brought-forward entry UI;
   per-period class override + preview; rule-evidence payload.
5. **Import depth** — interactive column picker, depository group
   questions + read-time settlement re-derivation, remembered conflict
   skips, joint-holder routing, recipe system, share-target import,
   more broker parsers (column mapper is the interim path).
6. **Feeds depth** — corporate-actions feed + proposal sync, historical
   bulk archives (same zstd blocker), Yahoo backfill/benchmark fallback
   (ToS), import-triggered immediate refresh, equity-metadata columns.
7. **Health/backup depth** — persisted statement snapshots, backup
   section in Data Health + damaged-copy scan, CSV save-to-file,
   tax-pack ZIP, sample-mode separate DB, alert settings UI.
8. **Release** — R8/AAB/signing, Homefolio name/trademark decision,
   tracked build artifacts on GitHub (untrack script prepared earlier).

## Intentionally not ported

Chavanni's server-shaped surface (F §4, 23 rows): web server, REST API,
MCP server + tokens, CLI, desktop launchers, Docker, Caddy/systemd
deploy, WASM plugins, passkeys/sessions, rate limiting, IMAP CAS email
fetching, React SPA, server cron/jobs, webhook alert delivery
(Telegram/ntfy/Discord/Slack), self-update checks, POSIX permission
hardening. Plus, by the offline privacy positioning: plaintext DB
copies, statement-file retention, retained-file re-read, sandboxed
parser child processes, ledger archive ZIP with raw PANs (masked-only
stance; `.hfbackup` is the move-data format), and dividend stripping
s.94(7) / slab-tax computation / indexation, which Chavanni itself does
not implement (flagged in B, not silently dropped).
