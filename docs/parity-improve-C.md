# Parity improve C — implementation note

Scope: `feature/lookthrough`, `feature/reconcile`, `feature/datahealth`,
`feature/settings`, plus persistence/state wiring needed to make those
surfaces real. No Gradle run (parent builds); compile-safety is by
inspection against current signatures. No placeholders: where a pipeline
does not exist, the UI says so and no fake control is shown.

## Implemented

### Reconcile — persisted statement snapshots

- Import commit now captures statement closing balances in the same
  transaction as the import row (`RoomImportRepository` →
  `StatementSnapshotStore.capture`), resolved to ledger
  account/instrument/person ids. Ambiguous identity, undated balances,
  negative quantities and opening balances are skipped, never guessed.
  Detailed-CAS closing units printed on an opening/snapshot-reconcile
  holding are dated by period end/valuation date (not the opening
  date), and the closing/snapshot-reconcile twin pair collapses to one
  snapshot preferring the closing line with the printed value.
- Storage: one row per import batch in the existing encrypted
  SQLCipher `feed_state` key/value table under
  `statement_snapshots_v1:<batchId>`. Deliberately not DataStore prefs
  (unencrypted; quantities/values are ledger amounts and AppPreferences
  follows "no amounts or names") and not a new DB v7 table yet (schema
  JSON + migration test cannot be generated/verified without Gradle).
- Readers filter to COMMITTED batches, so undoing an import removes
  its balances from Reconcile. Holdings/identity delete and backup
  restore wipe all `feed_state`; price-cache/consent-only delete
  preserves snapshots (they describe the ledger, not the cache);
  ledger-replace paths (sample load/manual start) delete only the
  snapshot prefix so orphan amounts do not outlive the ledger.
- Snapshots are not in the encrypted backup; restore wipes them. The
  Reconcile intro says this plainly. Dedicated v7 table + backup
  inclusion is the follow-up.
- Reconcile screen merges persisted balances (scope/bucket filtered,
  sample excluded) with hand-entered balances; a hand entry for the
  same account/instrument/date wins for the visit without deleting
  the snapshot. Rows show provenance (imported source / manual /
  mixed), statement value as printed (unknown stays unknown, never
  ₹0), remove/clear only for manual entries.
- Double-count callout on Reconcile using
  `Reconcile.possibleDoubleCounts`, with the undo-and-reimport remedy;
  quantities masked when amounts are hidden. Page-level mismatch hint
  callout added.

### Quality — instrument questions + ISIN-link confirm

- Batch questions section (fully shown, per-row toggle chips, bulk
  set-all, one Save answers, busy/error/success states):
  1. Fund tax class for open mutual funds where neither a user
     override nor the AMFI category settles the class. Answer persists
     as the existing `TaxOverride` (other override fields preserved).
  2. Instrument kind for open holdings recorded as `AssetClass.OTHER`
     ("Company share" vs "ETF or fund"), persisted by updating the
     instrument asset class.
  Chavanni's literal listing/foreign-kind questions cannot persist:
  the instrument model has no listing/company-share fields and the
  foreign vertical is absent (core blocker below).
- Settled tax class is now one definition shared by the Quality group
  and the questions: user override present, or AMFI category
  classification is not a guess.
- ISIN-link confirm under "Possible same holding twice" items:
  "Link old ISIN to new" → inline Confirm link box → link only on
  confirm. Linking reverses each live source entry and recreates it
  under the ISIN instrument (same date/quantity/cost, deterministic
  copy ids, dedup-key prefix), following the append-only
  account-reassign pattern; confirm text explains history remains as
  reversal + recreated entry. A source tax override carries to the
  target when the target has no tax class. Proper Chavanni-style
  `ISIN_CHANGE` corporate-action/projection aliasing remains a core
  blocker; import undo after a merge will not remove recreated copies
  because the originals are already reversed.
- Statement sources show real covers/gaps from persisted import
  periods (`ImportBatch.periodStart/periodEnd` now exposed). Only
  both-bound periods form coverage intervals; single-bound periods
  are not fabricated into one-day intervals.

### Look-through — Sync MF Holdings honest pipeline state

- No disclosure source exists (no FeedSource for MF portfolio
  disclosures, no AMC parser, no disclosure storage), so the action
  runs the real prerequisite check in order instead of pretending to
  sync: sample data → not available; feed consent not granted →
  blocked; otherwise → no disclosure source built in.
- Result (instant + outcome code) persists in prefs; the callout
  shows last checked and "Nothing was downloaded." Button disabled in
  sample data with the Chavanni caption. Shown when funds are
  uncovered for `NO_DISCLOSURE`, after exposure and before overlap.

### Settings — confirms and buildable gaps

- Editable freshness thresholds with edit dialog, No limit, Reset to
  default and validation: CAS MF statements (default 35d, max 3650),
  broker & depository statements (35/3650), CSV statements (90/3650),
  AMFI NAV feed (3/365), NSE bhavcopy feed (4/365). Wired into Quality
  statement sources, statement-due items and staleness alerts. No
  fields for corporate-action announcements or MF disclosures because
  neither pipeline runs on the phone; the section says so.
- Saved column mapping forget now asks first (destructive confirm
  naming the mapping; imported data stays), then reports deletion.
  Archive person/account and delete CAS password already had
  confirms.
- Honest "Ignored instruments" section: no ignore-on-import mechanism
  exists, nothing is skipped or restorable, and re-import behaviour
  is stated. No fake restore control.

## Tests added (not run — no Gradle)

- `StatementSnapshotStoreTest`: capture closing vs opening/
  snapshot-reconcile, closing-units dating, twin collapse, undated,
  ambiguous identity, zero/negative, codec round-trip/malformed.
- `FreshnessThresholdsTest`: defaults equal previous hard-coded
  limits, category override isolation, no-limit behaviour, codec
  strictness, reset.
- `InstrumentQuestionsTest`: unsettled vs category/override-settled
  tax class, OTHER kind question, Sync MF check outcome ordering.

## Core blockers / not buildable in this slice

- MF disclosure download/parser/storage pipeline (blocks real Sync MF
  Holdings, fund look-through rows, overlap matrix values, sector/cap
  for funds, MF-disclosure threshold/feed).
- TER/expense-ratio feed (blocks Regular-plan extra cost and plan
  audit figures).
- Foreign-assets vertical: FX ledger/rates, listing and company-share
  instrument fields, Schedule FA (blocks literal Chavanni instrument
  questions and the FX settings card).
- Proper `ISIN_CHANGE` corporate-action/projection aliasing (current
  link is a user-confirmed append-only merge).
- Ignored-instrument import mechanism (ignore on remove, skip on
  future imports, restore list).
- Dedicated statement-snapshot DB table (v7) with generated schema,
  migration test and encrypted-backup inclusion.
- Server-only surfaces: statement-file retention, broker recipes,
  MCP/passkeys/sessions/recovery, WASM extensions, cron jobs/CA
  backfill, DB-tier/second-folder/full-backup trio, settles-into
  account linking/primary-PAN model.

## Ownership exceptions (adjacent wiring, flagged)

Minimal edits outside the owned feature packages were necessary:
`ui/state/HomefolioState.kt` (flows + answer/link/check actions),
`core/database` DAOs/entities KDoc, `feature/healthdepth`
(thresholds model + staleness/alert limits), and
`data/repository/Repositories.kt` (`ImportBatch` period fields).
Parallel agents were actively editing shared files during this work;
re-check shared-file hunks before building.
