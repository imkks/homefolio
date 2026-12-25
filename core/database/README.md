# core/database — Room + SQLCipher (`com.homefolio.database`)

The single durable store for Homefolio: ledger events, people / accounts /
instruments, price observations, import batches, feed consent + request log,
and settings. SQLCipher-encrypted at rest, Room Flows out to repositories,
domain mapping to `core:model` only (architecture §2 rule 4: this module
depends on `core:model` and nothing else in the app; feeds/privacy/ingest
values are stored as their enum **names** in TEXT and mapped by the app
layer, so no sideways dependencies).

## Locked rules

- **Append-only ledger.** `ledger_events` is INSERT-only in normal operation.
  No update DAO method, no per-row delete. Corrections and import undo append
  a `REVERSAL` row (`reversal_of` → original, UNIQUE so an event is reversed
  at most once). The only deletes are `wipe*` DAO methods for the
  user-confirmed delete-data plan, plus request-log retention pruning.
- **Money/quantity/price are `BigDecimal` in Kotlin, TEXT in SQLite**
  (canonical `toPlainString()`), never `REAL`/`Double`. Scale round-trips.
- **Unknown is NULL, never 0 / epoch.** Unknown cost, unknown IST business
  date, missing price (absent row), unattributed person — all NULL/absent,
  with `quality_state`/`quality_reasons` labelling partial data.
- **IST business dates** stored explicitly as ISO `LocalDate` TEXT; device
  timezone/clock changes cannot rewrite history. `Instant`s are epoch-millis
  ordering metadata only.
- **UUID primary keys** (TEXT), generated on-device — no auto-increment
  identity to collide across devices when backup arrives.
- **No raw PAN anywhere**: not in a column (masked display strings only,
  entity init blocks reject raw-PAN shapes), not in logs, not in filenames
  (`homefolio.db`, `db_key_wrapped.bin`), not in the request log (closed
  `NONE_BULK` / `SCHEME:<digits>` / `SYMBOL:<symbol>` vocabulary, no URL
  column at all).
- **No destructive migration, ever** (see Migration policy).
- **No network, no analytics** in this module.

## Schema (version 1)

| Table | Purpose / key points |
|---|---|
| `people` | Family members. `pan_masked` only (`ABC****F`), deliberately **not** unique (masks can collide). Soft-archive via `archived_at`. |
| `accounts` | Demat/folio/bank/… per person (FK RESTRICT). Masked identifier display only. Soft-archive. |
| `instruments` | Holdable instruments. `isin` UNIQUE (NULLs exempt) so imports reuse/merge; `(asset_class, scheme_code)` and `(asset_class, symbol)` indexed for identity matching. |
| `ledger_events` | One polymorphic append-only table mirroring `core:model` `LedgerEvent` subtypes (`type` discriminator; type-specific payload columns nullable). UNIQUE `(dedup_key, occurrence_index)` — NULL dedup keys (manual events) never collide, re-import is idempotent, identical same-day SIPs survive via occurrence index. UNIQUE `reversal_of`. `person_id` denormalised for per-PAN scope queries (NULL = unattributed, excluded from per-person scope). `import_id` provenance. One `currency` per row (INR in V1). |
| `prices` | EOD NAV/close history, PK `(instrument_id, source, as_of)`. `feed_instrument_key` keeps the scheme code/symbol fetched under. Only held/watched instruments persisted (bulk files filtered at write). Upsert is no-regress: same key only replaced by a strictly later fetch; older `as_of` can never shadow newer in latest queries. |
| `request_log` | "What left this phone": timestamp, source/purpose/outcome (feeds enum names), `identifiers_sent`, response bytes, HTTP status. No URL/headers/body. Retention prune keeps newest 500 (mirrors `core:feeds`). |
| `imports` | Committed batch record (preview/review is transient, never persisted): source kind (ingest enum name), PAN-sanitised file name, SHA-256 `file_hash` for re-import detection, masked PAN, period, status `COMMITTED`/`UNDONE`, preview counts, sanitised warnings. Statement bytes are **not** stored. |
| `import_items` | Batch → event provenance with classification `NEW`/`DUPLICATE`/`CONFLICT`/`SKIPPED`, source row, external id. Undo reverses exactly the still-live `NEW` events. |
| `settings` | Singleton row (seeded on create): feed consent state (default `NOT_ASKED` — zero network before consent) + decided-at, app-lock method/timeout/hide-in-recents/mask-amounts (privacy defaults), monotonic `ledger_version` incremented in the same transaction as every ledger commit/reversal for derived-cache invalidation. |
| `feed_source_toggles` | Per-source on/off by feeds `FeedSource` name. Missing row = source default (Yahoo off). Revoking consent clears toggles. |

Foreign keys are RESTRICT throughout: reference rows cannot be deleted out
from under the ledger. Archive instead; hard-delete only via delete-data.

DAOs expose `Flow` observation + `suspend` one-shots. Cross-DAO atomicity is
the repository's job via `database.withTransaction { }` (room-ktx): import
commit = import row + items + events + `ledger_version` bump, all or
nothing; undo = reversals + mark `UNDONE` + version bump. Event inserts use
`IGNORE` and return row ids (`-1` = duplicate) mirroring `core:ledger`
`AppendResult.Duplicate` — callers must check them (a swallowed
`reversal_of` clash means "already reversed", not success). Projection
ordering stays in `core:ledger` (`LedgerOrdering`); SQL only guarantees
stable storage order.

`Mappers.kt` converts entities ⇄ `core:model` types and revalidates through
domain constructors on read, so a corrupt row fails loudly instead of
projecting wrong money.

## Encryption & key management

- **SQLCipher** encrypts the whole database (WAL sidecars included).
  `DatabaseFactory.create()` wires Room with SQLCipher's
  `SupportOpenHelperFactory`, WAL journal mode, all migrations, and the
  settings-seed callback. No `allowMainThreadQueries`.
- **Passphrase**: random 32 bytes generated on-device on first run; never
  derived from PAN/DOB/PIN; never leaves the phone; exists unwrapped only in
  memory (caller's copy zeroed after handoff to the factory).
- **Wrapping**: AES-256-GCM key in the **Android Keystore** (StrongBox
  preferred where available, TEE otherwise, non-exportable). Only the wrapped
  blob (`IV ‖ ciphertext`) is stored, in `noBackupFilesDir` — backup/transfer
  cannot copy it even if `allowBackup` were flipped by mistake.
- **Biometric-optional**: the wrap key is deliberately **not** auth-bound.
  App lock (BiometricPrompt / device credential, `FLAG_SECURE`) gates the UI;
  background WorkManager price refresh must still write prices + request log
  with nobody present, and auth-bound keys risk invalidation on biometric
  enrolment changes. A future opt-in "strict" biometric-bound mode must
  disclose that trade-off and keep PIN fallback — never a home-grown PIN hash
  as sole protection.
- **Key loss = data loss.** If the Keystore key is invalidated or the wrapped
  blob is missing while a database exists, `DatabaseKeyUnavailableException`
  is thrown and **no new key is minted over existing data**. The app shows
  honest data-loss copy; recovery is re-import from original statements.
  There is no recovery/backdoor key in V1. CAS/statement passwords, if ever
  saved (default: not saved), use a separate Keystore-backed key — not this
  one.

## Backup (later) & `allowBackup=false`

V1 has **no backup and no sync**. The app manifest must set
`android:allowBackup="false"` with no device-transfer extraction, so Android
cloud backup / D2D cannot silently copy the ledger (threat model §5). This
is a disclosed trade-off: uninstall or Keystore invalidation permanently
loses the data. The schema is designed not to block future backup: UUID PKs,
append-only event stream, TEXT decimals, explicit IST dates, exportable
schema JSON. When backup ships it must be an explicit, user-initiated,
encrypted export — the wrapped DB key itself is never backed up.

## Migration policy

1. Every shipped schema has a hand-written migration to current, tested with
   `MigrationTestHelper` from each shipped version, replaying golden ledger
   fixtures after migration to prove figures are unchanged.
2. **`fallbackToDestructiveMigration` is forbidden in every build type** —
   in V1 this database is the user's only copy. A missing migration fails
   loudly in development instead.
3. Additive where possible (new table / nullable column / index). Money stays
   TEXT; unknown stays NULL — never backfill 0/epoch. Enum renames are data
   migrations. Downgrades unsupported. Shipped migrations are immutable;
   fixes ship as the next version.
4. `MIGRATION_1_2` is a documented placeholder that **throws** if invoked:
   replace it with real DDL + tests before bumping `VERSION` to 2. It is
   registered in `ALL_MIGRATIONS` now so the wiring is exercised; Room only
   calls it when opening a v1 DB with v2 code.
5. `exportSchema = true`: the foundation build must set the Room KSP
   `room.schemaLocation` arg and check `schemas/` JSON into version control.

## Delete-data execution order (FK-safe)

Partial deletes (core:privacy plan; holdings/identity auto-expand to price
cache + request log): `import_items` → `ledger_events` → `imports` →
`prices` → `request_log` → `accounts` → `instruments` → `people` →
toggles/settings, in one transaction, then vacuum/rekey as far as SQLCipher
allows. Full wipe: `DatabaseFactory.deleteDatabaseAndKey()` (close, delete
db + WAL sidecars, destroy wrapped key + Keystore entry).

## Build expectations (foundation stream owns `build.gradle.kts`)

Android library, package `com.homefolio.database`, depends on `:core:model`
only. Needs: Room runtime + KTX (Flow, `withTransaction`) + KSP compiler
(2.7-ish), `net.zetetic:sqlcipher-android` (current artifact;
`SupportOpenHelperFactory` + `System.loadLibrary("sqlcipher")` — if the
legacy `android-database-sqlcipher`/`SupportFactory` artifact is pinned
instead, only `DatabaseFactory.kt` changes), kotlinx-coroutines (via Room
KTX), minSdk 26. Verify SQLCipher native libs for 16 KB page size and pin +
update them like any parser dependency. Manifest: `allowBackup="false"`.

## Compile / verification risks

- Not compiled in this stream (no foundation build yet). Room 2.7-ish APIs
  used conservatively: entities/DAOs/Flow/`@Insert(IGNORE)` row ids,
  `Migration(1, 2)` with `SupportSQLiteDatabase`, `RoomDatabase.Callback`.
  If Room moves migrations to the new SQLite driver API, `Migrations.kt` and
  the seed callback are the touch points.
- `PriceDao.upsert` uses SQLite UPSERT syntax (≥ 3.24), satisfied by
  SQLCipher's bundled SQLite — do not reuse against old system SQLite.
- `exportSchema = true` without `room.schemaLocation` warns/errors at build
  time until the foundation sets it (intended forcing function).
- SQLCipher artifact choice (above) is the one external API that may need a
  one-file adjustment.
