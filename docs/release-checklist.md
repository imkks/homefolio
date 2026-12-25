# Homefolio Android — Release Checklist

Status: V1, 25 Dec 2026. Every box is a gate: unchecked = do not ship.
Companions: [architecture.md](architecture.md), [threat-model.md](threat-model.md),
[acceptance-criteria.md](acceptance-criteria.md).

## 1. Privacy and Play declarations

- [ ] Play Data Safety form declares **no data collected and no data shared**,
      and this has been verified against the actual build: fresh install →
      consent → refresh all sources → inspect "What left this phone" log and
      confirm every request is a public market-data fetch containing no PAN,
      holdings, quantities, amounts, account data, or device identifiers.
- [ ] Dependency audit: no analytics, crash-reporting, ads, or attribution SDK
      in the release AAB (banned-dependency CI check green; merged manifest
      reviewed for unexpected components/permissions).
- [ ] Permissions minimal and justified in-listing: no contacts, SMS, location,
      or broad storage. File access via system picker (SAF) only.
- [ ] `allowBackup=false`; no device-transfer extraction; network security
      config HTTPS-only; no cleartext traffic in a proxy capture of a full
      session.
- [ ] Financial-features declaration completed truthfully: portfolio tracking /
      tax-estimate worksheet; no trading, no payments, no lending, no advice
      personalisation. Tax output labelled estimate with rules-checked date,
      in-app and in the listing.
- [ ] Store listing states plainly: no account, data only on this phone, no
      backup yet, uninstall/device loss deletes the ledger, keep original
      statements. No implied cloud safety. Screenshots use sample data only —
      no real PAN, names, or amounts; Midnight Champagne theme, no green.
- [ ] Sample-data mode works with zero setup so Play reviewers (and cautious
      users) can evaluate without importing real statements or granting
      anything. Reviewer notes explain offline-first + consent-before-network.
- [ ] Privacy policy URL live, consistent with Data Safety form and in-app
      copy; contact route monitored.
- [ ] F-Droid packaging (if shipping there) builds reproducibly from the same
      source; no proprietary dependency sneaks into that flavour.

## 2. Correctness gates

- [ ] Golden-fixture suite green in CI; any mismatch blocks release
      (see [golden-fixtures.md](golden-fixtures.md)).
- [ ] Property tests green: import-order independence, dedup idempotence,
      undo restores prior state, FIFO cost conservation.
- [ ] Parser fixtures present and green for every V1 source: CAMS, KFintech,
      MFCentral, NSDL, CDSL, Zerodha, Groww, Kuvera, Upstox, Chavanni CSV.
- [ ] Room migration tests pass from every shipped schema version to current;
      no destructive fallback anywhere.
- [ ] Tax rules data reviewed with effective dates; "rules checked as of" date
      in-app is current for this release; 112A worksheet + CSV export checked
      against a hand-worked example.

## 3. Functional release scenarios (manual, on a release build)

- [ ] **Airplane-mode full flow:** fresh install in airplane mode → sample
      data → manual entries → import a CAS from local storage → Summary,
      Holdings, lots, Tax, 112A export all work; price refresh explains it
      needs network and offers consent, without error walls or data loss.
- [ ] Wrong CAS password: plain-language error, nothing written, retry works.
- [ ] Duplicate import of the same statement: reported as already imported,
      figures unchanged.
- [ ] Huge CAS (100-page detailed): completes within budget, cancellable,
      no OOM, UI responsive.
- [ ] Feed outage (block each source in turn): last-known prices remain,
      labelled with as-of date and stale badge; no crash, no zeroed figures.
- [ ] App killed mid-import and mid-refresh: on relaunch, state is either
      fully before or fully after — never partial.
- [ ] Clock/timezone change (incl. travel across IST boundary): business dates,
      gains, and holding periods unchanged.
- [ ] Multi-PAN: family totals = sum of members; switching scope never leaks
      another member's figures; wrong-PAN statement import warns.
- [ ] Unknown-cost opening lot: shown as unknown everywhere, never ₹0,
      excluded-and-labelled in gains/XIRR.
- [ ] Delete statement files/passwords, delete one PAN, delete all data:
      each does exactly what its confirmation says; delete-all returns to
      first run; reinstall restores nothing.
- [ ] App lock: biometric + PIN fallback, auto-lock, hide-in-recents,
      masking (amounts/PAN) across Summary/Holdings/Tax/notifications/recents.

## 4. Accessibility

- [ ] TalkBack pass over every V1 screen: amounts, gains/losses (sign and
      direction spoken, not colour), scope, masking state, and quality reasons
      are announced correctly; masked amounts are not spoken in clear.
- [ ] All touch targets ≥ 48dp; no gesture-only actions without an accessible
      alternative.
- [ ] Font scaling to 200% with no clipped figures, overlapping text, or
      unreachable actions; large-text layouts checked on Summary, Holdings,
      import review, and Tax.
- [ ] Contrast meets WCAG AA in both light and dark Midnight Champagne themes,
      including champagne-gold text on ink-navy and ivory; gain/loss never by
      colour alone (and never green).
- [ ] Focus order logical; headings/labels present; charts (asset mix, TWR)
      have text equivalents with the same numbers.
- [ ] Hindi-ready string structure: no hard-coded user strings, plurals and
      number/date formatting locale-aware (Indian digit grouping), English V1.

## 5. Performance budgets (mid-range, 4 GB RAM device)

- [ ] Cold start to Summary < 1.5 s with 5,000 events (Baseline Profile
      shipped and verified applied).
- [ ] 100-page detailed CAS import < 20 s, cancellable, no OOM on a 3–4 GB
      device.
- [ ] Holdings list scrolls at 60 fps with a large portfolio; no jank from
      recomposition (macrobenchmark / frame metrics checked).
- [ ] Download size < 30 MB (signed AAB, per-device splits inspected).
- [ ] Price refresh default path is bulk files only; per-holding history is
      opt-in and rate-limited; WorkManager refresh respects constraints and
      backoff and does not wake-lock or drain battery (battery-historian spot
      check on Samsung/Xiaomi).
- [ ] R8 full mode on; no reflection breakage in parsers/serialisation;
      mapping file archived per release.

## 6. Device matrix

Test the release candidate, not a debug build, on:

- [ ] Low-end device, 3–4 GB RAM (import + cold start budgets).
- [ ] Mid-range Samsung (battery/background restrictions, WorkManager).
- [ ] Mid-range Xiaomi (aggressive battery killing, autostart behaviour).
- [ ] Pixel (reference Android behaviour, predictive back, edge-to-edge).
- [ ] One tablet or foldable (layout does not break; scope/masking visible).
- [ ] minSdk 26 device/emulator and current targetSdk behaviour; 16 KB
      page-size device/emulator with SQLCipher + PdfBox native libs.
- [ ] Devices with and without biometric hardware; PIN-only lock path.

## 7. Build and signing

- [ ] Signed AAB from CI with the release key; key custody documented and
      backed up offline (losing it blocks updates — treat like the product).
- [ ] Version code/name bumped; release notes written in plain language,
      including any tax-rules or parser changes.
- [ ] Unit + golden + instrumented tests green in CI on the exact commit
      being shipped; no skipped tests without a linked issue.
- [ ] ProGuard/R8, Baseline Profile, and native-lib page-size checks pass on
      the shipped artifact, not just the project.

## 8. Staged rollout

- [ ] Closed beta first: 15–25 users with real (diverse) statements across
      every parser source; import failures collected with consent and turned
      into anonymised fixtures before public launch.
- [ ] Beta exit criteria: no P0/P1 correctness or data-loss bugs open; golden
      suite covers every beta-found discrepancy; airplane-mode and delete-data
      flows re-verified on the beta build.
- [ ] Production staged rollout (e.g. 5% → 20% → 50% → 100%) with a halt
      criterion agreed in advance: any confirmed ledger-corruption, wrong-tax-
      figure, or privacy leak report halts rollout immediately.
- [ ] Play vitals monitored at each stage (crashes, ANRs) — the only telemetry
      in V1; support inbox monitored for import failures, with a fixture-first
      fix process (reproduce as anonymised fixture, then fix).
- [ ] Rollback reality understood: Play cannot downgrade users; a bad release
      is fixed forward. Room schema changes in a halted release must remain
      migratable by the fix — never ship a schema you cannot migrate away from.
- [ ] Post-launch: re-verify Data Safety accuracy after any dependency or
      feed change; tax-rules review scheduled around Budget/Finance Act
      changes; backup remains the top disclosed limitation until it ships.
