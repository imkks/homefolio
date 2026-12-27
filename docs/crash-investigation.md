# Homefolio startup crash — investigation (v3, versionCode 3 / 0.1.2)

## Root cause (proven by code audit)

`HomefolioStateHolder` (`app/.../ui/state/HomefolioState.kt`) had an `init`
block near the top of the class that launched a collector on the `privacy`
property:

```kotlin
init {
    viewModelScope.launch {
        privacy.collect { state -> /* schedule price refresh on consent */ }
    }
    ...
}
// ~525 lines later:
val privacy: StateFlow<PrivacyState> = privacyRepository.state
```

Kotlin initialises properties and `init` blocks in textual order, so during
construction the `privacy` backing field is still `null` when the `init`
block runs. `viewModelScope` uses `Dispatchers.Main.immediate`: when the
ViewModel is created on the main thread the `launch` body executes
synchronously, inline, before the constructor returns — `privacy.collect`
throws a `NullPointerException`. Even when creation happens on a background
thread (the checkpoint build creates it on `Dispatchers.IO`), the posted
launch races the rest of the constructor and can still read the
uninitialised field.

The NPE is thrown inside a root `launch` (no parent job, no
`CoroutineExceptionHandler`), so it goes straight to the thread's uncaught
exception handler and kills the process. It therefore bypassed
MainActivity's `runCatching`/error screen entirely — the app crashed on
every start, before any UI, with nothing shown to the user.

### Whole-file init-order audit

Every property declaration and the single `init` block in
`HomefolioState.kt` were checked. The `privacy.collect` above was the only
construction-time use of a later-declared property. Other forward
references are deferred and safe: the `onDeleteData` lambda passed to
`RoomPrivacyRepository` mentions `casPasswordStore` /
`_hasSavedCasPassword` (declared near the import section) but only runs on
a user-confirmed delete, long after construction. All other property
initializers (`amountsHidden`, `availableFinancialYears`,
`_hasSavedCasPassword`, the `stateIn` flows, …) reference only
earlier-declared properties.

## Contributing defects found in the same audit

1. **Crash-report screen unreachable.** MainActivity created the ViewModel
   in a `LaunchedEffect` even while a previous crash report was showing, so
   a deterministic startup crash re-crashed before the report could be read
   or dismissed. The checkpoint gate also ignored crash reports left by a
   launch that had reached the first screen (the report was read and
   silently cleared).
2. **Async DB errors bypassed the error screen.** The `Eagerly` `stateIn`
   upstreams (`data`, `snapshot`, `familySnapshot`, `importBatches`, …) and
   repository collectors had no `catch`: a Room/SQLCipher failure after
   construction would escape a root collector and crash the process.
   Worse, two catches masked failures: `RoomPortfolioDataSource` had an
   empty `.catch { }` (data silently never loads), and
   `RoomPrivacyRepository` converted any failure into
   `PrivacyState(loaded = true)` defaults (lock/consent state silently
   wrong). `AppPreferences` similarly masked DataStore failures as empty
   prefs, which looks like a fresh install over existing data.
3. **Biometric lock could prompt on a fresh install.** The cold-start lock
   decision depended only on the privacy policy (default: enabled), not on
   onboarding, so a first-run user could get a biometric prompt before
   seeing first-run. `BiometricManager.canAuthenticate` was also called
   without `runCatching` (it throws on some OEM builds).

## Fixes (v3)

| # | Fix | Files |
|---|-----|-------|
| 1 | Init collector now collects `privacyRepository.state` (declared above `init`); warning comment added. | `HomefolioState.kt` |
| 2 | ViewModel creation gated until the previous-launch gate is dismissed; gate now triggers on a previous crash report **or** a checkpoint before `first_screen`. | `MainActivity.kt` |
| 3 | `startupError: StateFlow<Throwable?>` in the holder (declared before all repositories, first error wins, persisted via `CrashLog`). `catchStartupError` (rethrows `CancellationException`) on every `Eagerly` `stateIn` upstream and both init collectors. `onError` callbacks wired into `RoomPortfolioDataSource` (empty catch removed), `RoomPrivacyRepository` (surfaces error; `loaded = true` only so the lock gate can't hang behind the error screen) and `AppPreferences`. MainActivity observes `startupError` and shows the startup error screen. | `HomefolioState.kt`, `ui/state/StartupError.kt`, `RoomPortfolioDataSource.kt`, `RoomPrivacyRepository.kt`, `AppPreferences.kt`, `MainActivity.kt` |
| 4 | Lock gated on `onboarded == true` via pure `initialLockState()` (fresh install → straight to first-run; unknown → wait behind lock screen; onboarded → policy decides). `ON_START` relock and `tryUnlock` guarded the same way. `canAuthenticate` wrapped in `runCatching` → `onUnavailable`. | `MainActivity.kt`, `security/AppLockDecision.kt`, `security/AppLockGate.kt` |
| 5 | Startup checkpoints (already present from the checkpoint build, kept and integrated): persisted synchronously to `filesDir/startup_checkpoint.txt` (write-then-rename), steps `app_oncreate → activity_oncreate → loading_shown →` DB factory steps (`before_first_query`, `after_first_query`, …) `→ holder_init → collectors_started → first_screen`. Loading screen shows the live step; next launch after an early stop shows "stopped at: \<step\>" plus any crash report and waits for Continue. | `StartupCheckpoint.kt`, `HomefolioApplication.kt`, `CrashLog.kt`, `MainActivity.kt`, `HomefolioState.kt` |
| 6 | Version bumped to versionCode 3 / versionName 0.1.2 (already present when this fix landed; verified, not re-bumped). | `app/build.gradle.kts` |
| 7 | Regression guards, no new dependencies: `InitOrderRegressionTest` statically scans `HomefolioState.kt` and fails if any `init` block references a property declared below it; also tests `catchStartupError` routing + cancellation. `AppLockDecisionTest` covers the fresh-install lock gate. | `app/src/test/.../InitOrderRegressionTest.kt`, `AppLockDecisionTest.kt` |

No user data is deleted by any of these paths: the error and
previous-launch screens only display evidence and wait; the existing
fresh-database recovery in `DatabaseFactory.createVerified` still only
triggers when neither a database nor a wrapped key existed.

## Timeline

- v2 (versionCode 2): shipped with the init-order defect; crashed on start.
- Checkpoint build: added `StartupCheckpoint`/`CrashLog`, loading/error
  screens, IO-thread ViewModel creation, versionCode 3 / 0.1.2 — this made
  the failure observable but did not remove the root cause.
- This fix: root cause removed, async errors routed to the error screen,
  crash gate and lock gate corrected, regression tests added, full unit
  test suite + debug APK rebuilt: app 49/49 (incl. 6 new regression
  tests), core model 18 + ledger 30 + tax 30 + ingest 51 + feeds 29 +
  privacy 7, all passing; `Homefolio-debug-v3.apk` (43,183,319 bytes,
  versionCode 3 / 0.1.2).

## Not yet verified

No device/emulator run was available in this environment: the fix is
proven by code audit + unit tests + a successful assemble, not by an
on-device launch. First on-device check: fresh install should reach
first-run with no biometric prompt; an upgraded install with existing data
should reach Summary (or the lock screen if app lock was enabled).

## v0.3.4 file-picker crash (27 Dec 2026) — fixed in v0.3.5

**Symptom:** tapping statement import crashed instantly:
`IllegalArgumentException: Can only use lower 16 bits for requestCode`
at `FragmentActivity.checkForValidRequestCode`, via
`ActivityResultRegistry` launch from
`InboxScreen.StatementImportHost` (line 105). First real on-device tap
of a file picker; import had only ever been unit-tested with fixtures.

**Proven root cause (dependency + bytecode inspection):**
- `MainActivity : FragmentActivity()` (required for BiometricPrompt).
- No fragment dependency was declared anywhere. `androidx.biometric:biometric:1.1.0`'s
  POM depends on `androidx.fragment:fragment:1.2.5` (2020), and that was
  the only fragment in the resolved graph / Gradle cache.
- `androidx.activity:activity:1.9.3`'s `ActivityResultRegistry.generateRandomNumber()`
  returns `65536 + Random.nextInt(2147418112)` — request codes are
  **always** above 0xFFFF, by design, to avoid colliding with fragment
  request codes.
- Fragment 1.2.5's `FragmentActivity.startActivityForResult` (javap-verified)
  calls `checkForValidRequestCode`, which throws for any code > 0xFFFF.
  It predates ActivityResultRegistry cooperation (added in fragment 1.3).
- Result: **every** `rememberLauncherForActivityResult` launch crashed —
  statement import (`InboxScreen.kt`), backup export + restore and
  first-run restore (`BackupSection.kt`, 3 launchers). 4 launcher sites,
  all affected, all fixed by the same dependency change.

**Why tests didn't catch it:** 358 unit tests, none launches an
ActivityResultLauncher or instantiates FragmentActivity; no Robolectric
in the project. The version skew (activity 1.9.3 vs fragment 1.2.5) was
invisible until a picker was tapped on hardware.

**Fix (v0.3.5 / versionCode 10):** explicit
`androidx.fragment:fragment-ktx:1.8.5` (aligns with activity 1.9.3,
lifecycle 2.8.7, compileSdk 35), declared in `gradle/libs.versions.toml`
+ `app/build.gradle.kts` with warning comments. Biometric stays 1.1.0
(no newer stable); it works against fragment 1.8.5. No reflection, no
`startActivityForResult` override. Regression guard:
`FragmentVersionRegressionTest` fails if the explicit fragment
dependency is removed or downgraded below 1.6.

**Not yet verified:** the picker itself still needs an on-device tap
(import, backup export, backup restore) — compile + unit tests only.
