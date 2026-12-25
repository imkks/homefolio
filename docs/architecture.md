# Homefolio Android — Architecture

Status: V1 production architecture, 25 Dec 2026
Source spec: `~/workspace/your_files/chavanni-android-v1-production-spec.md`

> Naming/design note: the spec's **Passbook** design is superseded. The product is
> **Homefolio**, with the **Midnight Champagne** palette (deep ink-navy, champagne
> gold, ivory), premium finish, and **no green shades** — including for gains.
> Gain/loss is never conveyed by colour alone (sign, arrow, and label always
> accompany it). All other spec decisions stand.

## 1. Product constraints that shape the architecture

- Native Kotlin + Jetpack Compose, single Activity. No WebView, no embedded
  Python, no cross-platform runtime.
- Offline-first: every V1 flow except an explicit public-price refresh works
  with the radio off. Offline is the normal state, not an error state.
- No Homefolio/Chavanni server, no account, no sign-up, no analytics, no crash
  SDK in V1. Play vitals only.
- The only network egress is to public market-data sources, only after consent,
  per-source toggleable, and every request is written to a user-visible request
  log ("What left this phone").
- Multi-PAN family ledger; Family/PAN scope is always visible in the UI and is
  an explicit parameter of every query and computation, never ambient state.
- Backup/restore is **later**. V1 sets `allowBackup=false`. The data model must
  not block backup: UUID primary keys, append-only events, exportable schema.
- Correctness over novelty: the desktop implementation is the reference for
  ledger/tax semantics; Android proves parity with golden fixtures
  (see [golden-fixtures.md](golden-fixtures.md)).

## 2. Module map

```
app                         shell, navigation, Midnight Champagne theme, DI wiring
core:model                  money, dates, IDs, domain value types (pure Kotlin)
core:ledger                 append-only events, FIFO replay, dedup, quality model
core:tax                    dated tax rules as data, gains, harvesting, 112A
core:ingest                 CAS PDF + broker CSV/XLSX + Chavanni CSV parsers,
                            preview → review → commit → undo
core:feeds                  AMFI / NSE / mfapi.in / Yahoo clients, cache,
                            rate limits, consent, request log
core:database               Room entities, DAOs, migrations, SQLCipher setup
feature:summary             net worth, XIRR/TWR, asset mix, data quality
feature:holdings            list, detail, FIFO lots, events, manual entries
feature:inbox               import entry points, review, reconciliation, undo
feature:tax                 realised gains, harvesting, income, 112A export
feature:settings            privacy, app lock, masking, feeds, delete data
```

### Module dependency rules (enforced, not aspirational)

1. Dependencies point one way: `app → feature:* → core:* → core:model`.
   No feature depends on another feature; shared UI lives in `app` theme or a
   `core:ui` extracted only when a second consumer actually appears.
2. `core:model`, `core:ledger`, and `core:tax` are **pure Kotlin/JVM** — no
   Android, Room, Compose, or network imports. They are unit- and
   golden-fixture-testable on the JVM in milliseconds, and portable if a second
   platform ever happens.
3. `core:ingest` and `core:feeds` depend on `core:model` (and `core:ledger`
   event types for ingest) but never on `core:database` or any feature. Parsers
   produce candidate events; feed clients produce price observations. Neither
   writes to Room directly — the app/feature layer persists results through
   repositories. This keeps parsers fuzzable and feed clients mockable.
4. `core:database` depends on `core:model` only. It owns entities/DAOs and the
   mapping to/from domain types; Room types never leak into features or core
   logic.
5. Features depend on repository interfaces, not DAOs or feed clients.
6. No module may add a network dependency except `core:feeds`. No module may
   add an analytics/crash SDK at all in V1. Both are checked in CI (dependency
   graph / banned-dependency check), because "no data collected" is a Play
   Data Safety claim, not a preference (see
   [release-checklist.md](release-checklist.md)).
7. Cycles are a build failure. A new cross-cutting need is solved by moving the
   type down into `core:model` or inverting with an interface, never by a
   sideways feature dependency.

## 3. Unidirectional data flow (UDF)

- Each screen has one ViewModel exposing a single immutable `StateFlow<UiState>`
  and accepting intents/events (`onEvent(...)`). Compose renders state and
  emits events; it holds no business logic and no second copy of ledger data.
- Data flows one way: **Room → repository (Flow) → ViewModel → UiState →
  Compose**. User actions flow back as events to the ViewModel, which calls a
  use-case/repository; the result re-enters via the Room Flow. The UI never
  reads the network, a parser, or a file directly.
- Derived figures (net worth, XIRR, TWR, gains, harvesting) are computed by
  `core:ledger`/`core:tax` from events + price observations, off the main
  thread, and cached by input version (see §5). A screen never computes money
  math in a composable.
- One-shot effects (navigation, snackbar, share sheet) go through a separate
  effect channel, not sticky state, so rotation/process death cannot replay
  them.
- Scope (Family vs a single PAN) and masking (amounts/PAN hidden) are explicit
  inputs to UiState derivation. Changing scope re-derives from the same source
  of truth; there is no per-screen cached total that can disagree with another
  screen.
- Loading, empty, stale, and error are first-class UiState variants. In
  particular "prices as of <date>" and data-quality reasons are part of state,
  not toasts.

## 4. Room as the single source of truth

- Room/SQLite (SQLCipher-encrypted, §7) is the only durable store for ledger
  events, instruments, price observations, import batches, feed consent,
  request log, and settings. Preferences that affect figures live in Room too;
  DataStore is only for non-sensitive UI prefs, if used at all.
- Network and parsers write **into** Room inside transactions; the UI observes
  Room Flows. Killing the app mid-import or mid-refresh therefore leaves either
  the old state or the fully committed new state — never a half-import.
- Money and quantity are `BigDecimal` in code and stored as **TEXT** (canonical
  decimal string) in Room — never `REAL`/`Double`. Paisa rounding rules are
  ported from desktop and covered by golden fixtures.
- Dates are IST business dates. Store the business date explicitly; do not
  derive it from a device timestamp at read time, so timezone/clock changes
  cannot rewrite history.
- All primary keys are UUIDs generated on-device. No auto-increment identity
  that would collide across devices when backup/sync arrives.
- Migrations: every shipped schema has a tested migration path to current
  (Room migration tests in CI). No destructive fallback migration, ever — the
  ledger is the user's only copy in V1.

## 5. Append-only ledger and FIFO

- The ledger is an **append-only event log**: buys, sells, switches, dividends,
  interest, corporate actions, manual opening lots, and **reversal events**.
  Corrections and undo append a reversal; rows are never edited or deleted in
  normal operation. (Delete-all-data is the one deliberate exception, §7 /
  threat model.)
- Replay is deterministic: events sort by business date with a documented,
  stable same-day ordering rule mirroring desktop semantics, then by a
  monotonic sequence. Same input set ⇒ same holdings, lots, and gains,
  regardless of import order.
- FIFO lot matching runs during replay in `core:ledger`: a disposal consumes
  the oldest open lots first; partial consumption splits a lot and preserves
  its original acquisition date and cost basis per unit. Cost conservation is
  an invariant: consumed cost + remaining cost = original cost, to the paisa.
- **Unknown cost/date is represented as unknown** (`null` cost with a quality
  reason), never as ₹0 and never as "today". Unknown-cost lots are excluded
  from gain/XIRR figures that would be falsified by guessing, and the UI says
  why in plain words. See acceptance criteria.
- Deduplication: each imported event carries a dedup key derived from its
  source facts plus an **occurrence index**, so genuinely identical same-day
  transactions (e.g. two equal SIP instalments) both survive while re-importing
  the same statement adds nothing. Dedup is idempotent — importing the same
  file twice is a no-op the second time, reported as such.
- Import is a transaction with a batch record: preview (parse, no writes) →
  review (user confirms/edits) → commit (one Room transaction) → undo
  (append reversals for exactly that batch). Statement snapshot reconciliation
  compares parsed closing balances against replayed holdings and surfaces
  mismatches as quality issues rather than silently adjusting.
- Derived state (holdings, lots, gains) is a pure function of events + prices.
  It may be cached/materialised for speed, keyed by a ledger version counter
  that increments on every commit/reversal; a stale cache is detectable and
  rebuildable, never authoritative.
- XIRR/TWR: XIRR over dated cash flows with explicit handling of unknown-cost
  openings (excluded and labelled, not zero-filled); TWR chain-linked against
  Nifty 50 benchmark observations with the same as-of dates. Both are
  golden-fixture covered, including leap years and same-day flows.

## 6. Tax engine

- `core:tax` holds **dated rules as data** (section, holding-period threshold,
  rate, effective-from/to, grandfathering FMV date 31 Jan 2018 where
  applicable) — not constants scattered through code. A Budget change is a data
  update plus fixtures, and the UI shows an estimate disclaimer with a
  "rules checked as of" date.
- Covers realised gains by holding period, harvesting headroom/candidates
  (including the section 112A exemption headroom logic), dividends/interest,
  and the Schedule 112A worksheet view + CSV export.
- Tax output is an estimate/worksheet, never presented as filing. Export is a
  user-initiated share/save of a generated CSV; nothing is uploaded.

## 7. Encryption and key management

- Database: **SQLCipher**-encrypted Room database. The database passphrase is a
  random key generated on-device, wrapped by a key in the **Android Keystore**
  (hardware-backed where available). The unwrapped passphrase exists only in
  memory for the unlocked session.
- CAS/statement passwords, if the user chooses to save them, are encrypted with
  a separate Keystore-backed key; default is **not saved** — prompt per import.
  Passwords never appear in logs, filenames, notifications, or the request log.
- App lock (biometric/PIN) gates access to the unwrapped key; auto-lock after a
  user-chosen timeout and on backgrounding per setting; optional hide-in-recents
  (`FLAG_SECURE`-style protection for sensitive screens). Biometric unlock uses
  a Keystore key bound to biometric auth where the device supports it, with PIN
  fallback — never a home-grown PIN hash as the sole protection for the DB key.
- `allowBackup=false` and no device-transfer extraction until real backup
  ships, so Android cloud backup / D2D cannot silently copy the ledger. This is
  a deliberate V1 risk trade-off, disclosed honestly (threat model §5).
- Network security config: HTTPS only, no cleartext, no user-CA trust for feed
  hosts. Certificate handling stays platform-default unless pinning is adopted
  with a rotation plan — a broken pin must not brick price refresh.
- No PAN, amounts, or statement content in logs, crash output (none collected),
  filenames, notifications, or analytics (none). Release builds strip/avoid
  verbose logging; log statements are reviewed as a release gate.
- Key loss = data loss: if the Keystore key is invalidated (e.g. lock-screen
  reset on some devices), the encrypted DB is unrecoverable. Onboarding copy
  must say data lives only on this phone; recovery is re-import from original
  statements. Do not add a backdoor/recovery key in V1.

## 8. Ingest

- CAS PDFs (CAMS, KFintech, MFCentral detailed CAS; NSDL/CDSL CAS):
  PdfBox-Android (Apache-2.0) text extraction, on-device, off main thread,
  page-by-page, memory-bounded, cancellable. Validate against anonymised real
  fixtures from every issuer before committing to the library (spike gate).
- Broker tradebooks (Zerodha, Groww, Kuvera, Upstox CSV/XLSX) and Chavanni CSV:
  strict CSV parser with encoding detection; lightweight custom XLSX reader
  (ZIP + sharedStrings + sheet XML) for known tradebook shapes — no Apache POI.
- Parsers are pure: bytes/text in → candidate events + warnings out. They never
  write to Room, never touch the network, and treat file content as hostile
  input (size/page caps, no external entities, no formula evaluation).
- A wrong CAS password, corrupt file, or unrecognised format fails the preview
  with a plain-language reason and writes nothing.

## 9. Feeds and WorkManager

- Sources: AMFI NAV, NSE bhavcopy, mfapi.in scheme history, Yahoo Finance
  equity history/benchmark fallback. Bulk files are the default path;
  per-holding history is opt-in and rate-limited.
- Consent sheet before the first network call; per-source toggles in Settings;
  turning a source off stops both manual and scheduled calls to it.
- Every request (source, host, purpose, timestamp, bytes, success/failure) is
  appended to the request log in Room and shown in "What left this phone".
  Requests contain only public identifiers needed for prices (scheme/ISIN/
  symbol) — never PAN, holdings quantity, amounts, or account data. Prefer bulk
  files precisely because they reveal nothing about what the user holds.
- **WorkManager** runs periodic refresh with constraints (network connected;
  unmetered/charging only if the user opts in) and exponential backoff.
  Refresh also runs on open if prices are stale. WorkManager work is unique
  (one refresh chain), idempotent, and writes price observations into Room in a
  transaction; failure leaves prior prices intact and labelled with their
  as-of date.
- Feed outage is a degraded state, not an error wall: Summary/Holdings keep
  working on last-known prices with a visible "prices as of" and stale badge.
- Rate limits and `Retry-After`/429 handling are respected per source; a 429
  stops that source for the run — no retry storm, no alternate-endpoint
  hammering.

## 10. Performance and platform budgets

Mid-range phone, 4 GB RAM (full gates in release-checklist.md):

- Cold start to Summary < 1.5 s with 5,000 events (Baseline Profile, R8 full
  mode, lazy derivation, no work on the main thread).
- 100-page detailed CAS import < 20 s, cancellable, no OOM.
- Holdings scroll at 60 fps; stable keys, no recomposition storms.
- Download size < 30 MB; 16 KB page-size compatible native libraries
  (SQLCipher/PdfBox included in that check).
- minSdk 26, targetSdk at current Play requirement, edge-to-edge, predictive
  back.

## 11. Decisions locked / open risks

Locked: native Kotlin/Compose; Room source of truth; append-only ledger;
BigDecimal-as-TEXT; SQLCipher + Keystore; no server/account/analytics;
consent + request log for public APIs; backup later with UUID/append-only
model; Homefolio Midnight Champagne, no green.

Open risks: PdfBox-Android fidelity/memory on real CAS variants (spike first);
SQLCipher native-lib size and 16 KB page compatibility; Keystore invalidation
edge cases; feed source terms/availability changing (bulk-first design limits
blast radius); tax-rule changes between "rules checked" date and filing.
