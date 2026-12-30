# Homefolio E2E journey report — v0.5.2 / vc27

Round date: 30 Dec 2026. Gate: [e2e-gate.md](e2e-gate.md) §4/§6.
Headline is the journey table, per gate meta-cause. Per **G1**,
a journey is **Passed** only when walked on the shipped APK on an
Android runtime; JVM journey tests are supporting evidence, never
substitutes. **No device/emulator walk happened this round** (no
device available to the builder; still no `androidTest` source
set), so every journey below is honestly **Not walked** on device,
with the JVM evidence that does exist named per journey. This
build is therefore **in progress** by the gate's stop condition,
not "done" — Keshav's real files on his device remain the true
test (G2).

## Evidence bundle header (G8)

- Build: versionName `0.5.2`, versionCode `27`
  (`app/build.gradle.kts`, bumped this round from 0.5.1/vc26).
- APK: `Homefolio-debug-v27.apk` (45 MB, assembleDebug),
  SHA-256 `51f4dc46e51794816e7bca141bc20837229ed7c2c6638507a8601db3b21e3e8d`.
- Signer vs previous: **matches v26** — apksigner cert SHA-256
  `9f1231a7cbf2878921c6cc9ded4ae95983fed196f93334cf6821e504aabade92`
  on both `Homefolio-debug-v26.apk` and v27; install-over-the-top
  should work.
- Device/emulator + Android version: **none — not walked**.
  Walker: builder agent (not independent, G6 also unmet on device).
- Fixtures: synthetic, in `app/src/test/.../journey/JourneyHarness.kt`
  — CAMS CAS text (full folio `12345678 / 90`, 1 SIP purchase +
  18 admin "SIP Cancelled" rows), Zerodha tradebook CSV (1 buy,
  no client id → `ZERODHA-PRIMARY`), CDSL CAS text (DP/client id,
  Reliance 100 + HDFC 15 holdings). Real-shape features present:
  admin rows, full (unmasked) folio, unidentified broker account,
  password-protected CAS. Absent: wrapped/glued text, joint
  holders, multiple PANs, overlapping periods, real PdfBox bytes.
- Chavanni oracle: **not run this round** — no same-files figure
  reconciliation (G4 unmet); figures asserted are fixture-internal
  (e.g. priced net worth ₹3,64,000 in J1 harness).
- Build run: one sequential Gradle invocation
  (`./build.sh :app:testDebugUnitTest :core:*:test assembleDebug
  --max-workers=1`, RAM ~95 MB available at start, daemons reused).
  Supporting test evidence: **1,262 tests, 0 failures**
  (app 388 incl. 9 journey tests, ingest 484, ledger 140,
  feeds 117, tax 91, model 22, privacy 7, database 13).

## Journey table (gate §4)

| # | Journey | Result (device) | Supporting JVM evidence this round | Blocker / what remains |
|---|---|---|---|---|
| J1 | Fresh → onboarding → multi-file import → review → Add → holdings/prices/overview | **Not walked** | `ImportJourneyTest.fresh onboarding multi-file sequence password admin drop add holdings overview` passed: CAMS (18 admin rows auto-dropped) → Zerodha → CDSL sequence, holdings 125/110/15 units, unpriced overview honestly unknown (not ₹0), priced net worth exact. In-memory repository, fake PDF extractor. | Real picker multi-select, PdfBox on device, onboarding UI, consent prompt, Chavanni same-files figures (G4). |
| J2 | Duplicates & overlap | **Not walked** | `duplicate conflict and isin-less rows each have a user exit` + `re-import same file adds zero and Add reads zero` passed: duplicate row adds 0, conflict undecided adds 0 with keep-both/replace exits, ISIN-less row has exit. | Overlapping newer CAS, same file twice in one multi-pick, twin trades — on device with real files. |
| J3 | Wrong password / corrupt / share entry | **Not walked** | `wrong password cancel corrupt and share intent journeys` passed at state level. Share-from-mail fix in this build: manifest now declares `ACTION_SEND`/`ACTION_SEND_MULTIPLE` (PDF/CSV/XLSX/ZIP) and `MainActivity` extracts `EXTRA_STREAM` into the import wizard via `ShareImportIntent`. | Share sheet appearance from mail/Files apps, killed/locked/not-onboarded variants, oversized/renamed files — device only. This was gate §7 "intake absent"; code now exists, walk still owed. |
| J4 | After-import screens | **Not walked** | `AfterImportJourneyTest` (2 tests) passed: detail/tax/lookthrough/health/reconcile figures after import; backup encrypt → wrong-password refusal → restore exact ledger, delete and lock state. This test caught a real bug (below). | Every screen tapped/rendered, masking, chart scrub, undo-from-history, exports checked — device only. |
| J5 | Upgrade / migration | **Not walked** | Signer v27 == v26 (above). `upgrade migration chain is contiguous additive and non destructive` passed: all migrations emit only ALTER/CREATE, `addMigrations(*ALL_MIGRATIONS)` present, no destructive fallback in code. | Install-over-v26 with real data untested; Room schema JSON still only v1/v2/v6 (v3/4/5 missing, gate §3.8 failure stands). |
| J6 | Rotation / process death | **Not walked** | `rotation and process death keep a user exit` passed at state/source level: restored review is honestly empty (Add 0, nothing blocking, Back exit), route saver + share-intent cold-start guard present in source. | Actual rotate/kill at each wizard step, mid-commit kill — device only. |
| J7 | Offline price sync | **Not walked** | `price consent offline stale and partial journeys` passed with simulated fetchers: consent states, offline, stale labelling, partial source failure. | Airplane mode, real 403/429/soft-404, WorkManager, request log vs actual hosts — device/network only. |
| J8 | Every web button / card / graph | **Not walked** | None this round beyond unit tests; `web-ui-map.md` inventory remains static (gate §7). | Full tap inventory on device, both scopes, masking on/off, 200% font. |

## Defects found and fixed this round (gate loop)

1. **Full folio/client refs stored raw → Room commit throws**
   (found by J4 backup journey, would hit real CAMS imports):
   `canonicalMaskedRefDisplay` returned the raw ref when a
   statement printed it unmasked (CAMS folio `12345678 / 90`),
   so `Account.identifierMasked` and the account label carried
   the raw number and `AccountEntity` init rejected it.
   Fix (`StatementImport.kt`): digit-bearing full refs display
   as `XXXX<last4>`; candidate matching also accepts the stored
   masked tail (hash/AMC guards unchanged). Placeholder labels
   with no digits (`ZERODHA-PRIMARY`) round-trip verbatim —
   masking them broke dedup/conflict matching (caught by J2
   journey on the first fix attempt) — and `AccountEntity` now
   explicitly allows the `*-PRIMARY` placeholder form.
2. **Migration guard false positive** (J5 journey): the test
   matched the `// FORBIDDEN: .fallbackToDestructiveMigration`
   comment in `DatabaseFactory.kt`. Test now scans code lines
   only; the ban itself was never violated.
3. Version bump 0.5.1/vc26 → 0.5.2/vc27 (was still vc26 in tree).

## Not walked / still owed (plain list)

- All of J1–J8 on a device/emulator, by an independent walker (G1/G6).
- Keshav's real CAMS CAS + Zerodha tradebooks on his device:
  import, holdings, prices vs Chavanni (G2/G4) — the outstanding
  true test. Share-from-mail with a real mail app specifically.
- Room schema JSON for v3/v4/v5, or proof those versions never shipped.
- §5 attack probes (double-tap Add, kill mid-commit, wrong-PAN,
  masking leaks, low storage, …) — none walked this round.
- No push made; build is local + sent for device testing.
