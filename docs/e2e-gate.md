# Homefolio E2E journey gate — loop-the-loop rewrite

Status: gate, 30 Dec 2026. Direction (Keshav): after the v23 device
regex crash and the v24 import-wizard faults (no multi-file/sequence
upload, 18 admin/MISC needs-review rows blocking Add, low-confidence /
ISIN-less holdings) that code-vs-code parity loops missed — *"do e2e
journey walkthrough like a user"*, *"keep all this in mind and do a
loop critique again"*. Companions:
[acceptance-criteria.md](acceptance-criteria.md),
[golden-fixtures.md](golden-fixtures.md),
[release-checklist.md](release-checklist.md),
[parity-loop-2026-12-30.md](parity-loop-2026-12-30.md),
[web-ui-map.md](web-ui-map.md), [web-ui-gap.md](web-ui-gap.md).

**The rule this document exists to enforce:** no Homefolio build is
"done", "ready", or "at parity" on JVM tests and parser parity alone.
A build passes only when a walker who did not write the fix has walked
the full user journeys in §4 on the actual APK, on an Android runtime,
with real-shaped fixtures, and a full round found nothing. Anything
not walked is reported as not walked — never implied covered.

**Loop-the-loop:** the gate itself is critiqued every round. Every
defect found by a user, a device, or a later round that an earlier
round should have caught is first a **gate defect**: name the miss
class, add it to §3/§5 with its required evidence, and only then fix
the code. A fix without a gate amendment does not close the loop;
the next build re-walks the amended gate from the top.

---

## 1. Why the previous rounds missed what they missed

The rounds were not lazy; they were aimed at the wrong oracle. Each
miss below is a class, not an incident — the incident is just where
the class first became visible.

1. **Code-vs-code was the oracle; the user was not.** Parity rounds
   diffed Kotlin against Chavanni Python and counted divergences.
   That answers "does this function match?" — never "can a person
   get from a mail attachment to correct holdings?" Multi-file
   sequencing, wizard step order, what Add does when 18 rows cannot
   be added, and every screen after Add are not in either codebase's
   diff; they exist only in the walk. Zero *unclassified*
   divergences coexisted with an unusable import.
2. **JVM green was read as Android green.** Unit tests run on the
   host JVM. Android's ICU regex engine rejects constructs the JVM
   accepts — v23 shipped 32 patterns with the Java-only `(?U)` flag
   (`AndroidRegexCompatTest` now documents this), and the first CAS
   import, including from onboarding, died in
   `ExceptionInInitializerError` while every test stayed green. The
   same gap covers PdfBox-on-device, SQLCipher native libs, Compose
   measure/layout (the v15 infinite-vertical-scroll crash),
   Fragment/ActivityResult versions (the v0.3.5 picker crash),
   Keystore/biometrics, SAF grants, and WorkManager. There is still
   **no `androidTest` source set in the repo** — nothing in CI has
   ever executed the app on an Android runtime.
3. **Fixtures were clean where real files are not.** Synthetic CAS
   fixtures had tidy rows, present ISINs, one folio, no admin noise.
   Real statements carry MISC/admin rows (SIP cancelled, nominee /
   KYC / mandate updates, stamp-duty and STT lines), wrapped names,
   glued tokens, joint holders, descriptive blocks that look like
   holdings, ISIN-less and low-confidence rows. A parser can be at
   parity on the fixture corpus and still turn a real CAS into
   18 blocking needs-review rows — which is what happened. Fixture
   *shape* was never gated, only fixture *results*.
4. **Single-file happy path stood in for the wizard.** Rounds
   imported one file, in-app, correctly passworded, into an empty
   ledger, and stopped at preview counts. The user's actual unit of
   work is a sequence: 2 CAMS CAS + 2 Zerodha tradebooks, in some
   order, overlapping, one of them a duplicate, arriving from mail.
   Queue order, per-file passwords, sibling re-preview after an
   earlier commit changes dedup, answer carry-over, and "what if
   file 2 fails" were unwalked because no single-file test can see
   them.
5. **Counts were checked; blockers were not.** Review screens were
   verified by row counts (new / duplicate / needs-review). Nobody
   asked the user's question: *is Add tappable, and if not, is the
   thing stopping me something I can actually fix?* Needs-review
   rows default to included (`NeedsReviewEdit.from` sets
   `included = true`), and included-but-unfixable rows block commit
   (`blockingReviewCount`). Admin/MISC rows the user cannot fix and
   did not ask about therefore held the whole import hostage behind
   an "exclude all" the user had to discover. Correct classification
   + hostile default = failed journey.
6. **Identity was assumed, not probed.** Holdings logic assumed an
   ISIN (or a resolvable symbol/folio) on every row. ISIN-less,
   symbol-only, renamed, merged, and low-confidence holdings fall
   out of identity keys, opening-lot rules, and price lookup in
   different places — each locally "handled", jointly producing
   holdings that vanish, double, or never price. Rounds checked
   each seam; nobody followed one ISIN-less holding from preview to
   Overview.
7. **Entry points were assumed to be the Inbox button.** Onboarding
   import, share-from-mail / open-with, restore-from-first-run, and
   sample→real transition are different code paths to the same
   wizard. The onboarding path crashed on the same regex while the
   Inbox path was the one being reasoned about; share intake did
   not exist at all (the manifest still declares no `ACTION_SEND` /
   `ACTION_VIEW` intake — only outbound share). A feature present
   behind one door and broken/absent behind another reads as
   "present" in a static audit.
8. **The walk stopped at Add.** Commit success was the finish line.
   Holdings, Overview totals, price refresh trigger, day change,
   Tax, Data Health, undo, and re-import — everything the user
   actually judges — were downstream and unexamined, so "imported"
   builds shipped with wrong/unpriced holdings (no post-import
   refresh trigger, consent trap, unbackfilled scheme codes: see
   parity-loop prices audit). After-Add is where correctness becomes
   visible; it was treated as someone else's round.
9. **Every walk started from a fresh install.** Upgrade-in-place —
   the only path existing users ever take — was not walked: Room
   migrations (DB is now v6; checked-in schemas exist only for
   1, 2, 6 — 3/4/5 were never generated, so `MigrationTestHelper`
   cannot even run those paths), signer continuity, prefs/consent
   carry-over, saved mappings/passwords, sample-data flag, and
   figures-identical-before/after. Fresh-install green says nothing
   about any of it.
10. **Network was mocked as success.** Price sync was tested with
    stubbed fetchers returning good payloads. The real chain —
    consent state, per-source toggles, NSE 403 / BSE soft-404 HTML,
    429s, empty files recorded as success, offline/airplane,
    revoke-mid-refresh, WorkManager deferral — is where prices
    silently never arrive. A parser-parity verdict on bhavcopy
    bytes does not price a single holding.
11. **Web parity was inventoried, not tapped.** `web-ui-map.md` /
    `web-ui-gap.md` enumerate Chavanni web buttons/cards/graphs and
    mark Homefolio Present/Partial/Missing from static reading.
    "Present" was never required to mean: reachable by tap, opens
    the right thing, shows the right numbers for the current scope,
    survives rotation, and has a working back path. Dead controls,
    wrong-scope figures, and chart scrub/empty states hide exactly
    there.

Meta-cause, stated plainly: rounds reported **test counts and
divergence counts** as the headline, and those numbers going up felt
like progress toward the user. They are necessary and nowhere near
sufficient. The headline of every future round is the journey table
in §4: walked / not walked / failed, with evidence.

---

## 2. Gate rules (non-negotiable)

- **G1 — Walked beats tested.** A journey is covered only by a walk
  on the shipped APK (device or emulator, Android runtime) recorded
  in the §4 table. JVM tests, source scans, and static audits are
  supporting evidence, never substitutes. Source-scan regression
  tests (regex compat, init order, fragment version, onboarding
  wiring) are explicitly labelled as what they are: guards, not
  walks.
- **G2 — Real-shaped fixtures.** Import journeys use fixtures that
  reproduce real statement shape: admin/MISC rows, ISIN-less and
  low-confidence rows, wrapped/glued text, joint holders, multiple
  folios/PANs, overlapping periods, password protection, totals that
  must reconcile. Anonymised real files (with consent) outrank
  synthetic ones; synthetic fixtures must state which real-shape
  features they include. Keshav's own files on his device remain the
  true test and are reported as outstanding until he confirms.
- **G3 — Every blocking state has a user-fixable exit, and
  unfixable rows never block.** If Add/commit is disabled, the
  screen names the exact rows and the exact action that unblocks,
  reachable in ≤2 taps from the message. Rows the user cannot fix
  by editing (admin/MISC, unknown type, non-INR, unmatched
  instrument) default to excluded/auto-skipped with a visible count
  and reason — they never hold commit hostage and never require
  discovering an "exclude all" control. The same rule applies to
  every dialog, consent sheet, lock screen, and error state: no
  dead ends, back/cancel always works, nothing typed is silently
  discarded.
- **G4 — Numbers reconcile to the oracle, on screen.** After-Add
  figures (holdings units/cost/value, Overview net worth / invested
  / gain / day change, Tax) are compared against Chavanni run on
  the same files, to the paisa where Chavanni is exact, with every
  difference classified in writing. "Looks right" is not evidence.
- **G5 — Failure is a journey too.** Wrong password, corrupt /
  truncated / misnamed / oversized file, picker cancel, SAF grant
  revoked, offline, source 403/429/soft-404, kill mid-commit,
  rotation/process death at every wizard step: each must end in a
  plain-language state with zero partial writes and a working
  retry/exit. A crash, hang, generic "stage: commit" error, or
  silent no-op is a gate failure regardless of test counts.
- **G6 — Independent walker.** The person/agent walking a round did
  not write the fixes being walked. Fixers may not mark their own
  journey passed. Critique rounds attack the gate (§5) as well as
  the build.
- **G7 — No placeholders, flag hesitation first** (Keshav,
  30 Dec 2026). If a journey cannot be walked properly — no device,
  no fixture, weaker library, missing pipeline — say so before the
  build is handed over, and mark the journey **Not walked** with
  the blocker. Never hand over a build known-improper for the user
  to discover.
- **G8 — Evidence bundle per build.** Version name/code, APK
  SHA-256, signer match vs previous APK, device/emulator + Android
  version, fixture IDs, Chavanni version/commit used as oracle,
  journey table with per-journey evidence (screenshots or video
  timestamps, logcat crash scan result, before/after figures).
  Evidence with real PAN/names/amounts never enters the repo;
  masked screenshots only.
- **G9 — Regression fixture per miss.** Every gate failure becomes
  an anonymised fixture or instrumented test before the fix counts
  as done, so the class cannot silently return. Parser fixes
  without fixtures do not merge (golden-fixtures §5).

Pass vocabulary, used exactly: **Passed** (walked, evidence
attached), **Failed** (walked, defect named), **Not walked**
(blocker named), **N/A** (reason named, e.g. server-only surface).
"Should work", "tests green", and "parity" are not pass states.

---

## 3. Miss-class checklist — required evidence

Each class: why it was missed → what evidence the gate now requires
→ fail condition. All boxes must be checked with evidence pointers,
not intentions, before a build is called done.

### 3.1 Device-runtime regex / static-init crashes
Missed because: JVM accepts what Android ICU rejects (`(?U)` in 32
patterns, v23); patterns compile lazily at first touch, so the crash
surfaces inside whichever journey touches the owning file first
(onboarding import, not app launch).
- [ ] APK installed and cold-started on an Android runtime; first
      CAS import walked from **both** onboarding and Inbox.
- [ ] Every main-source regex owner exercised on-device at least
      once per release (import each parser family, corporate-action
      purpose parse, disclosure/look-through, health-depth) — or an
      instrumented test that force-initialises each owner.
- [ ] `AndroidRegexCompatTest` (both copies) green **and** treated
      as a guard only; new regex constructs reviewed against ICU,
      not Java, syntax.
- [ ] Import error handling catches `LinkageError` / static-init
      failure and shows a message; verified by walk or instrumented
      test, not only by source scan.
- Fail if: any `ExceptionInInitializerError`, `PatternSyntaxException`,
  or uncaught `Error` in logcat during any journey.

### 3.2 Real CAS shape
Missed because: fixtures were cleaner than statements.
- [ ] Fixture set includes, per CAS family (CAMS/KFintech/MFCentral,
      NSDL, CDSL): admin/MISC rows, stamp-duty/STT/TDS lines,
      cancelled/rejected rows, wrapped scheme names across page
      breaks, glued ISIN/date/amount tokens, joint/nominee PAN,
      multiple folios and PANs, descriptive blocks that are not
      holdings, summary vs detailed variants, password-protected
      and unprotected copies.
- [ ] Preview row counts, needs-review count, skipped-admin count,
      and closing-total reconciliation recorded and matched against
      Chavanni on the same file.
- [ ] Holdings after Add match statement closing units per folio;
      invested vs current value not conflated.
- Fail if: admin rows reach needs-review as user-fixable work,
  holdings count differs from Chavanni unexplained, or totals
  mismatch is silent.

### 3.3 Multi-file wizard / sequence upload
Missed because: single-file state machine; sequence semantics
unwalked (and initially absent).
- [ ] Pick ≥4 files in one picker action (2 CAS + 2 tradebooks
      shape); queue shows order, per-file status, remove/clear.
- [ ] Walk the full sequence: password prompt per protected file,
      review → Add per file, next file starts only on explicit
      advance or defined auto-advance; a failing/corrupt file in
      the middle does not stop or corrupt the rest.
- [ ] Order dependence checked: tradebook-then-CAS and
      CAS-then-tradebook converge to the same holdings (settlement /
      dedup across siblings), or differences are classified.
- [ ] Answers (conflicts, exclusions, mapping) survive moving
      between files; re-preview after a sibling commit does not
      resurrect committed rows as new.
- [ ] Cancel/skip one file, back out mid-queue, rotate mid-queue:
      queue state and committed files remain correct.
- Fail if: user must re-pick files one by one, sequence order
  changes totals unexplained, or one bad file blocks the batch.

### 3.4 Blocking admin / needs-review rows
Missed because: counts checked, tappability of Add not checked;
unfixable rows defaulted to included.
- [ ] Fixture with ≥10 admin/MISC + unfixable needs-review rows:
      Add is enabled on arrival, admin rows shown as auto-skipped
      with count/reason, unfixable rows default-excluded.
- [ ] Every remaining blocker names its rows and fix action;
      fix/exclude per row and exclude-all both reachable and
      reflected in commit count before tapping Add.
- [ ] Commit result accounts for every preview row:
      added + duplicate + conflict-skipped + review-skipped +
      admin-skipped + superseded = preview total, on screen.
- Fail if: Add is disabled by anything the user cannot fix, or any
  row is silently dropped.

### 3.5 ISIN-less / low-confidence holdings
Missed because: identity assumed; seams checked separately.
- [ ] Fixture with ISIN-less, symbol-only, renamed/merged, and
      low-confidence (<0.8) rows walked preview → Add → Holdings →
      detail → price refresh → Overview → Tax.
- [ ] Each such holding is visible (never vanished), labelled with
      its identity problem in plain words, priced or explicitly
      unpriced (never ₹0), and has a user path to fix identity
      (edit/link/enter ISIN) or a stated reason none exists.
- [ ] No double-count when the same holding later arrives with an
      ISIN (link/merge behaviour walked, undo checked).
- Fail if: holding disappears, values at ₹0, or blocks import.

### 3.6 Onboarding / share entry
Missed because: Inbox assumed the only door; share intake absent.
- [ ] Fresh install: every first-run option walked — sample,
      import, manual, restore backup — including back/cancel from
      each, and sample→real import transition (sample figures gone,
      real figures only).
- [ ] Share-from-mail and open-with (PDF/CSV/XLSX) from at least
      two source apps; Homefolio appears in the share sheet, lands
      in the same wizard with password prompt, and works when the
      app was killed / locked / never onboarded. Until intake
      exists this is **Failed/Not walked**, never implied.
- [ ] Onboarding import crash class (§3.1) explicitly re-walked.
- Fail if: any entry door crashes, dead-ends, or bypasses review.

### 3.7 After-Add screens
Missed because: commit treated as finish line.
- [ ] Immediately after Add, walk: committed summary counts →
      Holdings (units, avg cost, value, filters, search, sort) →
      holding detail (lots sum to quantity/cost) → Summary/
      Overview (net worth, invested, gain, day change, asset mix,
      chart) → Tax → Data Health → Inbox history.
- [ ] Figures reconciled to Chavanni same-files oracle (G4);
      prices present or staleness honestly labelled with as-of.
- [ ] Undo the import from history: every figure returns to
      pre-import values; redo/re-import restores them.
- [ ] Empty-scope variants: PAN/bucket with no holdings, fully
      sold position, zero-holding statement — no crash, no
      infinite-scroll/layout failure, honest empty states.
- Fail if: any after-Add screen crashes, shows wrong-scope or
      stale figures unlabelled, or disagrees with the oracle
      unexplained.

### 3.8 Upgrade / migration
Missed because: fresh installs only.
- [ ] Install previous shipped APK, load real-shaped data (imports,
      manual entries, consent, saved mapping/password, masking,
      lock), record figures; install candidate over it (same
      signer verified); figures, settings, and history identical;
      import + price refresh still work.
- [ ] Room migration path from **every** shipped schema version to
      current exercised; schema JSON checked in for every version
      (currently missing 3/4/5 — gate failure until generated or
      the versions are proven never-shipped); no destructive
      fallback anywhere.
- [ ] Downgrade/older-backup restore and newer-backup restore both
      end in plain-language refusal or correct restore, never
      partial data.
- Fail if: data loss, figure change, forced re-onboarding, or
  migration crash on any shipped-version path.

### 3.9 Price sync (incl. offline)
Missed because: fetchers stubbed as success; consent/trigger chain
unwalked.
- [ ] Post-import: prices refresh automatically with consent, or
      consent prompt appears in the committed state — holdings
      never silently unpriced.
- [ ] Consent matrix walked: never-asked, granted, denied, revoked
      mid-refresh, per-source toggles off (manual + WorkManager
      honour them), request log shows exactly what left the phone.
- [ ] Failure matrix walked or faithfully simulated per source:
      offline/airplane, 403, 429, soft-404 HTML with HTTP 200,
      empty file, malformed rows, stale data — last-known prices
      remain, as-of/stale labelled, no ₹0, no retry storm, other
      sources still update.
- [ ] MF NAV, equity close, prev-close/day-change, benchmark each
      verified against source values for the fixture holdings;
      ISIN-less/symbol-only holdings' pricing behaviour explicit.
- Fail if: prices silently absent/stale-unlabelled, consent
  bypassed, or a source failure zeroes or blocks the rest.

### 3.10 Web tap-paths (every button / card / graph)
Missed because: static Present/Partial inventory.
- [ ] Tap inventory generated from `web-ui-map.md` + current UI:
      every button, card, chip, tab, chart, and row action on
      Summary, Holdings/detail, Inbox (4 tabs), Tax, LookThrough,
      DataHealth/Quality, Reconcile, Settings/Privacy/Backup.
- [ ] Each control tapped in the walk: opens the right surface,
      figures match current PAN/bucket scope and masking state,
      back returns to the right place, disabled states explain
      themselves, no dead/no-op controls.
- [ ] Charts walked: range/measure switches, scrub, empty/single-
      point/all-unknown series, benchmark absent, masked mode —
      values announced/readable, no clipping at 200% font scale.
- [ ] Missing web surfaces recorded as Missing with product-call
      owner (foreign assets, overlap matrix, etc.) — never faked
      with placeholder figures or dead buttons (G7).
- Fail if: any reachable control is dead, wrong-scope, crashes, or
  shows invented data.

---

## 4. Journey table — the 8 journeys (template + required steps)

Copy this table into each round's report. Fill **Result** and
**Evidence** per build; a journey with empty evidence is Not walked.
Start states matter: "fresh" = fresh install, no data, no consent;
"loaded" = fixture portfolio committed and priced.

| # | Journey | Start state → tap-level steps | Expected user-visible result | Oracle / numbers | Evidence required | Result |
|---|---|---|---|---|---|---|
| J1 | Fresh → onboarding → multi-file import → review → Add → holdings/prices/overview | Fresh, online. Open app → first-run **Import a statement** → pick 2 CAMS CAS + 2 Zerodha tradebooks in one picker action → enter CAS passwords → per file: review counts, resolve/exclude needs-review, **Add** → advance queue → after last file open Holdings, then Summary | Queue completes in order; Add never blocked by admin/unfixable rows; holdings units/cost match statements; prices refresh (or consent prompt in committed state); Overview net worth/invested/gain/day-change present and labelled as-of | Chavanni same 4 files: per-holding units, avg cost, value; Overview totals to paisa; preview/commit counts per file | Screen recording or timestamped screenshots per file + after-Add screens; logcat crash scan; figures table vs oracle | ☐ Passed ☐ Failed ☐ Not walked |
| J2 | Duplicates & overlap | Loaded (J1 done). Re-import same CAS; re-import same tradebook; import newer overlapping CAS; import same file twice inside one multi-pick | Each reported already-imported/duplicate at preview; zero new events; figures byte-identical; overlap adds only genuinely new rows; identical same-day twin trades both survive | Event count + Overview totals before/after each step; Chavanni dedup result | Before/after figures + preview screenshots per step | ☐ Passed ☐ Failed ☐ Not walked |
| J3 | Wrong password / corrupt / share entry | Fresh and loaded variants. (a) CAS with wrong password ×3, then correct; (b) truncated PDF, CSV renamed .xlsx, oversized file, empty file; (c) share CAS PDF from mail app and open-with from Files, app killed and app locked variants | (a) Plain error, nothing written, retry in place, correct password then works; (b) specific plain reason per file, nothing written, no crash/hang, queue continues; (c) lands in wizard with password prompt, review before any write | Ledger event count unchanged on every failure; error text recorded verbatim | Screenshots of each error state + event-count proof | ☐ Passed ☐ Failed ☐ Not walked |
| J4 | After-import screens | Loaded via J1. Walk committed summary → Holdings (filters/search/sort, fully-sold, empty PAN scope) → holding detail (lots, events, tax section) → Summary (chart ranges, scrub, asset mix, masking on/off) → Tax (FY switch, 112A, harvesting, exports) → Data Health → Inbox history → Undo import → verify → re-import | Every screen correct-scope, masked correctly, no crash/clipping; lots sum to holding; undo restores pre-import figures exactly; exports contain displayed figures, no PAN in filename | Chavanni figures per screen; lot sums; export file contents checked | Per-screen screenshots (masked) + figures table + export check note | ☐ Passed ☐ Failed ☐ Not walked |
| J5 | Upgrade / migration | Previous shipped APK + real-shaped data + consent/masking/lock/saved mapping. Record figures → install candidate over it → cold start → walk Summary/Holdings/Tax/Settings → import one more file → price refresh | Same signer, no re-onboarding, figures/settings/history identical, migration invisible, new import + refresh work | Pre/post figures table identical; schema version from→to recorded | Signer check output, pre/post screenshots, migration path note | ☐ Passed ☐ Failed ☐ Not walked |
| J6 | Rotation / process death | Loaded + mid-wizard variants. Rotate and background/kill (Don't-keep-activities or `am kill`) at: password dialog, sheet choice, column mapping, review with answers entered, mid-commit, committed screen, chart scrub, manual entry half-typed | State restored or honestly restarted with nothing half-written; review answers not silently lost; commit is all-or-nothing; no crash, no duplicate commit on relaunch | Event count + figures before/after each kill; answers present/absent recorded | Per-point result list + logcat scan | ☐ Passed ☐ Failed ☐ Not walked |
| J7 | Offline price sync | Loaded, priced. Airplane mode: open app, walk all non-refresh screens, trigger refresh, import a statement offline. Then online with one source blocked/403/429 (or simulated), consent denied variant, revoke-mid-refresh variant | Offline: everything except refresh works; refresh explains network need; import commits, holdings unpriced-labelled not ₹0. Blocked source: others update, stale labelled, request log exact, no retry storm | Prices/as-of per source before/after; request-log entries vs actual hosts | Screenshots + request-log capture + as-of table | ☐ Passed ☐ Failed ☐ Not walked |
| J8 | Every web button / card / graph | Loaded, each PAN scope + family, masking on and off. Tap every control in the §3.10 inventory across Summary, Holdings/detail, Inbox tabs, Tax tabs, LookThrough, Quality, Reconcile, Settings/Privacy/Backup; switch every chart range/measure; scrub every graph | Each control does what its label says, right scope/masking, working back path, honest disabled/empty states; missing web surfaces listed Missing, none faked | `web-ui-map.md` inventory as checklist; figures spot-checked vs oracle per screen | Completed tap inventory with per-control result; screenshots of failures | ☐ Passed ☐ Failed ☐ Not walked |

Round report header (required): build version/code, APK SHA-256,
signer vs previous, device/emulator + Android version, walker
(not the fixer), fixture IDs + shape notes, Chavanni oracle
version/commit, date. A table without the header is not evidence.

---

## 5. Independent attack — unwalked states to probe every round

The walker must actively try to break the build beyond §4. Each
probe: state → invariant that must hold. Any violation is a gate
failure and a new §3 class candidate. (P0 = data loss / crash /
wrong money / privacy leak; P1 = dead end / wrong label / silent
staleness.)

**Import wizard**
- P0 Double-tap Add / tap Add during busy; back during commit;
  kill mid-commit → exactly one commit, all-or-nothing.
- P0 Import into sample mode; import with wrong-PAN statement;
  joint-holder CAS under each PAN scope → scope warning, no
  cross-PAN leakage in any figure or export.
- P1 Picker cancel at every stage; SAF grant revoked between pick
  and read; file deleted after queueing → plain error, queue
  continues, grants released.
- P1 Sheet-choice and column-mapping dialogs: rotate, back,
  half-answered submit, saved-mapping reuse/edit/forget, mapping
  for a file that then fails → no silent defaults, answers kept.
- P0 Zero-holding / only-redemptions / fully-sold statement;
  100-page CAS on low-RAM device → completes or cancels cleanly,
  no OOM, UI responsive.
- P1 Needs-review edit with invalid/half-typed/future dates,
  negative quantity, crore amounts, 6-decimal units → inline
  errors, commit count honest, nothing coerced to zero.

**Ledger / after-Add**
- P0 Undo after hand-editing an imported row; undo twice; delete
  person/account with holdings; archive then import for them →
  warnings name what is lost, figures never silently change.
- P0 Sale exceeding holdings (shortfall), bonus/split/merger
  rows, switch in/out, IDCW payout vs reinvest → quality reasons
  in plain words, tax excludes/labels unknowns, never ₹0 cost.
- P1 Crore-scale amounts, 60-char names, 320dp width, 200% font,
  TalkBack traversal, RTL → no clipped figures, actions reachable,
  masked amounts not spoken.
- P1 Clock/timezone travel across IST and FY boundary; device
  date set future/past → business dates and holding periods
  unchanged, price as-of honest.

**Privacy / lock / data lifecycle**
- P0 Masking on: recents thumbnail, notifications, share/export
  filenames, diagnostics, TalkBack → no amount/PAN leak.
- P0 App lock: biometric cancel/failure, PIN fallback, enrolment
  change, background past timeout mid-import → no figures before
  unlock, wizard state not lost or honestly restarted.
- P0 Delete statement files/passwords, delete one PAN, delete
  all → exactly what confirmation says; delete-all returns to
  first run; reinstall restores nothing; scheduled-backup folder
  grant untouched by import-queue grant release.
- P0 Backup export → wipe → restore; restore older/newer format;
  merge restore over existing data; wrong backup password →
  correct figures or plain refusal, never partial.

**Prices / feeds**
- P1 Consent granted then source toggled off; WorkManager refresh
  under battery saver / Doze; refresh during import commit;
  two refreshes racing → one rerun queued, no duplicate writes,
  toggles honoured everywhere.
- P1 Weekend/holiday (no new bhavcopy), NAV date lag, split
  ex-date day-change, delisted/renamed symbol → as-of/stale
  labels correct, day change not fabricated.

**Platform**
- P0 Low storage during import/backup; SQLCipher key unavailable;
  minSdk device; 16 KB page-size device; foldable/tablet resize
  mid-wizard → plain errors, no data loss, layout intact.
- P1 Split-screen, picture-in-picture return, notification shade
  pull during dialogs, incoming call during password entry →
  state survives, password not logged/shown.

---

## 6. Loop protocol

1. **Freeze candidate.** Version/code bumped, APK built once,
   SHA-256 + signer recorded. Fixes after freezing = new candidate,
   table restarts.
2. **Walk.** Independent walker runs J1–J8 + §5 probes, filling the
   table with evidence. JVM suite results attached as supporting
   evidence only.
3. **Critique the gate.** Walker lists: defects found, states not
   reachable, fixtures whose shape is still too clean, controls not
   in the tap inventory. Each becomes a §3/§5 amendment or a named
   Not-walked blocker (G7).
4. **Fix + fixture.** Every failure gets a regression fixture /
   instrumented test (G9) and a fix; fixer does not re-walk own fix.
5. **Re-walk from the top.** Full table, not only failed journeys —
   fixes regress neighbours (the queue fix breaks single-file;
   the regex fix breaks onboarding). A round is clean only when
   J1–J8 pass in one round on one APK.
6. **Report honestly.** Headline = journey table. Then: classified
   divergences vs Chavanni, Not-walked list with blockers, device-
   verification still owed by Keshav (real files), push/send state.
   Test counts appear below the table, never as the headline.

Stop condition: one full clean round (step 5) **and** Keshav's real
files verified on his device, or his explicit word to ship with the
Not-walked list in front of him. Anything else is "in progress",
reported as such.

---

## 7. Known gate gaps at rewrite time (30 Dec 2026)

Recorded so the first walk starts from truth, not optimism. Verify
each at walk time; this list is not a substitute for walking.

- No `androidTest` source set exists — nothing executes on an
  Android runtime in CI; §3.1 evidence is manual until instrumented
  tests land.
- Room schema JSON checked in only for v1, v2, v6 (DB at v6);
  v3/v4/v5 migration paths cannot run `MigrationTestHelper` and
  are unproven for any user who shipped on them (§3.8).
- Manifest declares no share/open-with intake (`ACTION_SEND` /
  `ACTION_VIEW`); J3(c) cannot pass until it exists (§3.6).
- Needs-review rows still default to included, so unfixable rows
  block Add until excluded (§3.4) — the v24 fault class is
  mitigated by exclude-all, not yet removed by default.
- Multi-file queue exists in state (`importQueue`,
  `OpenMultipleDocuments`) but sequence semantics in §3.3 are
  unwalked on device.
- Web tap inventory (§3.10) has never been executed; Present/
  Partial verdicts in `web-ui-gap.md` are static.
- Keshav's real CAMS/Zerodha files on his device: still the
  outstanding true test for import/holdings/prices.
