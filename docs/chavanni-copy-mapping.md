# Chavanni database copy — table mapping, merge semantics, blockers

Leg B, 31 Dec 2026. Code: `app/data/chavannicopy/` +
`feature/settings/ChavanniCopySection.kt`. No Gradle build was run
for this leg (coordinator builds); tests are written but unrun.

Source of truth for the schema: Chavanni migrations
`001_initial.sql` … `018_dismissed_dividends.sql` (schema 18,
v0.7.0 @82c60bf; there is no 011 — 11 is the early numbering of
schema 1, `core/db/connect.py`). Backup format:
`core/db/full_backup.py` (encrypted) + `backup.py` (plain checked
SQLite copy = the same `chavanni.db`).

## Inputs accepted

1. Plain `chavanni.db` (SQLite magic sniffed, copied to cache,
   opened `OPEN_READONLY`, `PRAGMA integrity_check`, schema
   1–18; 11 folds to 1; newer than 18 refused honestly).
   **WAL warning:** a bare `.db` copied while Chavanni was running
   may be stale (recent rows in the `-wal` file); the UI, preview
   flags and guide recommend the encrypted backup instead.
   Unknown extra tables are named in the report flags, never read.
2. Encrypted `.chavanni-backup`: magic `CHAVANNI-ENC-V1`,
   scrypt(n=2^15, r=8, p=1) + HMAC verifier + chunked AES-256-GCM
   (AAD binds header/kind/index) around a tar. Only `chavanni.db`
   is extracted; `master.key`, `config.toml` and `imports/`
   statements inside the backup are never written anywhere.
   scrypt is implemented in-package (RFC 7914, vector-tested)
   because JCE has no scrypt provider — no new dependency.
   **No encryption blocker**: both paths work.

Only allowlisted tables are ever SELECTed. Skipped tables are not
read at all.

## Mapping (every schema-18 table)

Dispositions: **Mapped** = Room rows · **Preserved** = verbatim
(PAN-masked, decimals exact TEXT) in the encrypted `feed_state`
tenant `chavanni_copy_v1:table:<name>`, flagged, awaiting a real
table/consumer · **Both** · **Skipped** = never read.

| Chavanni table | Disposition | Homefolio home / reason |
|---|---|---|
| pans | Mapped | `people`, one per PAN, masked PAN only |
| accounts | Mapped | `accounts` under owner person, masked identifier; superseded → archived; no PAN → Unattributed |
| instruments | Mapped | `instruments` by ISIN/AMFI/symbol; kind→asset class (etf→EQUITY, custom→OTHER flagged in details) |
| ledger_events | Mapped | `ledger_events` (type map below); unholdable rows preserved in `ledger_events_unmapped` + flagged |
| prices | Mapped | `prices`, source normalised, fetched_at = end of price day so fresher feed wins |
| import_files | Mapped | `imports` history + one `CHAVANNI_COPY` batch per source file |
| statement_snapshots | Mapped | StatementSnapshotStore rows per import batch (reconcile) |
| corporate_actions | Both | SPLIT/BONUS → per-account ledger events (bonus suppressed where units already credited); MERGER/DEMERGER/other + retired preserved + flagged |
| instrument_links | Both | Old-ISIN events/prices resolve to successor (as Chavanni reads); links preserved |
| account_links | Preserved | No table yet |
| alert_rules, alerts | Preserved | Homefolio alerts are computed, not rule-driven; snooze/dismiss state kept |
| app_settings | Preserved | Secret-shaped keys dropped + flagged; staleness days not yet wired to FreshnessThresholds |
| broker_recipes | Preserved | No consumer yet |
| bse_scrip_registry | Both (held ISINs only) | Merges into `isin_registry`; also preserved verbatim |
| column_mappings | Preserved | Chavanni mapping JSON ≠ Homefolio mapper format; not injected |
| corporate_action_feed | Preserved | No table yet |
| dismissed_dividends, dismissed_notes | Preserved | No table yet |
| dividend_announcements, dividend_announcement_files | Preserved | No table yet |
| fund_expense_ratios | Preserved (held schemes only) | TER/exit-load; Chavanni keeps all AMFI schemes |
| fx_rates | Preserved | Exact TEXT rates for foreign vertical; not yet consumed |
| import_commits, saved_records, user_actions | Preserved | Integrity/edit history (hashes) |
| import_file_coverage, statement_account_lists | Preserved | Coverage/completeness records |
| mf_portfolio_holdings | Both | Lands in DB v7 `mf_portfolio_holdings` (india_mf_info groups replace on bulk sync, other sources as `chavanni_copy`); also preserved verbatim |
| nav_2018_01_31 | Preserved | Grandfathering FMV; no column yet |
| nse_bhavcopy_isins | Both (held ISINs only) | Merges into `isin_registry`; also preserved verbatim |
| price_feed_candidates | Preserved (held ISINs only) | Bulk public data |
| scheme_classification | Preserved | Tax classification history; no table yet |
| skipped_conflicts | Preserved | PAN → person_id + masked |
| tax_residency | Preserved | PAN → person_id; tax engine does not read it yet |
| secrets, sessions, webauthn_credentials, recovery_keys, bootstrap_tokens, start_signin_codes, mcp_tokens, connected_app_runs | Skipped | Auth/secrets/tokens never move, never read |
| alert_webhook_config, alert_deliveries | Skipped | Webhook config can hold a secret URL; outbox |
| user_plugins, plugin_state, plugin_cards | Skipped | WASM plugins do not move |
| review_items, review_submissions, review_item_files | Skipped | Connected-app review queue + blobs |
| job_runs | Skipped | Server job log |

Plus synthetic preserved sets so no column of a mapped table is
silently dropped: `person_details` (is_primary), `account_details`
(kind, holding pattern, status, superseded_by),
`instrument_details` (amc, category, plan/option, sector,
market cap, ter, metadata), `ledger_event_details` (detail JSON
masked — EPF employee/employer split, RSU/FD terms, cost flags —
settle_date, origin, source_kind), `ledger_events_unmapped`,
identity map, and a meta row (schema, counts, flags; no values).

### Ledger event type map

BUY/SWITCH_IN/SGB_ISSUE/RSU_VEST→BUY · SELL/REDEMPTION/
SWITCH_OUT→SELL (proceeds = amount − fees; buy cost = amount +
fees, Chavanni's gross-amount convention) · DIVIDEND_REINVEST→
DIVIDEND_REINVEST · DIVIDEND→DIVIDEND · INTEREST→INTEREST ·
OPENING_LOT→OPENING_LOT · TRANSFER_IN/OUT→same ·
SWITCH_IN_MERGER/SEGREGATION→TRANSFER_IN (cost/acquired carried,
unknown stays null) · SWITCH_OUT_MERGER→TRANSFER_OUT (no fake
taxable sale) · REVERSAL→REVERSAL via related_event_id ·
CONTRIBUTION/WITHDRAWAL/VALUATION/OPENING_LOT/INTEREST on
epf/ppf/fixed_deposit → aggregated (below) · VALUATION on custom
→ price observation (amount ÷ quantity) · anything else →
preserved + flagged, never inserted.

`detail.cost_known=false` → null cost + UNKNOWN_COST;
`acquired_known=false` → null acquired date + UNKNOWN_DATE;
`original_acq_date` carried. Foreign-currency rows keep their
currency exact (no conversion, no Double) and are flagged —
rupee valuation waits on the FX vertical.

### Cash balances (EPF/PPF/FD)

Homefolio has no CONTRIBUTION/WITHDRAWAL/VALUATION event, so each
(account, instrument) group replays Chavanni's cash semantics
(same-day phase order, last valuation of the day wins, valuation
mismatch ⇒ invested unknown) into one OPENING_LOT of 1 unit at
invested cost (null when Chavanni marks it unknown) + a
`CHAVANNI_COPY` price at the balance. INTEREST rows also stay as
income events. Full contribution history is in
`ledger_event_details`. A later copy whose balance/invested moved
reverses the old aggregate lot and issues a new one.

## Merge / idempotency semantics

Deterministic identity, then INSERT OR IGNORE in one Room
transaction: person = hash(PAN), account = hash(kind, institution,
external id, owner), instrument = ISIN/AMFI/symbol, event =
Chavanni's unique key (source_kind, account, dedup_key,
occurrence_index), import file = (sha256, parser_version), copy
batch = hash(source file). Raw PAN/folio never stored; identity
keys are SHA-256 hashes in the tenant identity map.

Before minting, reuse order: previous copy's identity map → unique
existing match (person: masked PAN + name; account: person + type
+ institution + masked identifier; instrument: ISIN, then scheme
code, then symbol). Ambiguous matches are never guessed — a
separate row is created, because merging two PANs is the one
unforgivable error. Existing rows are never edited except filling
a missing instrument code/symbol/category and the cash-lot
reversal above. Preserved rows union by natural key, incoming
wins. Re-copy = counted duplicates, zero new ledger rows.

Known merge limit, flagged in UI/report: rows previously imported
from statements (ingest dedup keys) are not recognised as the same
rows, so copying into a Homefolio that already imported the same
statements can double-count. Copy into a fresh Homefolio, or
accept the preview counts.

Cancel/rollback: read/plan writes nothing; commit is one
`withTransaction`, cancellation checked between 500-event chunks,
throwing rolls everything back. Cache copy of the picked file is
deleted on every path. Passphrase wiped after use.

## Schema wished for (Leg A / coordinator)

Real tables would retire the preserved tenant: `fx_rates`,
`corporate_actions` (merger/demerger events), `mf_portfolio_
holdings`, `fund_expense_ratios`, `nav_2018_01_31`,
`scheme_classification`, `tax_residency`, `alerts`/`alert_rules`,
`column_mappings` (with format translation), `account_links`,
plus ledger event types CONTRIBUTION/WITHDRAWAL/VALUATION (or a
cash-ledger model) and instrument columns amc/category/plan/ter.
Until then nothing is dropped — it is preserved exact and named.

## Coordinator wiring

1. Construct `ChavanniCopyImporter(database, context)` beside
   `backupStore()` in the state holder; expose like it.
2. Place `ChavanniCopySection(importer, onCopied, onGuide)` in
   Settings → Sync & Backups; `ChavanniCopyOnboardingDoor` among
   first-run doors; `onCopied` refreshes portfolio state (and
   marks onboarded on the door path).
3. Merge `docs/chavanni-copy-guide-section.html` into the guide.
4. Build + run `data/chavannicopy` tests; device-check picker,
   passphrase dialog, preview, cancel mid-commit, and a real
   `chavanni.db` + `.chavanni-backup` copy vs Chavanni totals.
