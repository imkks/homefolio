# Parity inventory D — Chavanni shell / design system / charts / theme / styles / hooks / lib / shared components vs Homefolio

Date: 30 Dec 2026. Static text only. No code edits, no Gradle, nothing run.

## Scope, sources, status words

- **Chavanni oracle:** `~/workspace/analysis/chavanni` at `82c60bf` (v0.7.0),
  `frontend/src/` plus `frontend/{index.html,design-system.html,theme-boot.plugin.ts}`.
  In scope, enumerated from disk: `App.tsx`, `main.tsx`,
  `components/shell/*` (3), `components/common/*` (14 non-test),
  `components/ui/*` (16), `components/money/Money.tsx`, `charts/*` (4),
  `theme/*` (4), `styles/**` (10), `hooks/*` (8 non-test), `lib/*` (33 non-test),
  `design-system/*` (2), `systems/**` (140 files: root 5 + glaze 32 + lime 30 +
  quartz 42 + sodium 31). **237 non-test source files**, listed file-by-file in
  Appendix A. 34 in-scope `*.test.*` files are inventoried in §12, not counted
  in the 237.
- **Out of scope for D** (other inventories): `pages/*` and domain components
  (`holdings/ inbox/ tax/ overview/ settings/ nps/ overlap/ datahealth/`),
  except where a chart call site or a shared-component consumer must be named
  to inventory chart types. `api/schema.d.ts`, `assets/*`, `test/*`,
  `vite-env.d.ts`, build config other than theme boot.
- **Homefolio:** current disk state of `~/workspace/homefolio-android`
  (`app/src/main/java/com/homefolio/app/**`, `core/**` for lib counterparts,
  `app/src/main/res/font/*`). This tree is mid-parity-work: Passbook shell,
  command palette and Summary rails already exist on disk and are credited
  below even where `docs/web-ui-gap.md` (earlier the same day) calls them
  missing. Nothing here is compile- or device-verified.
- **Present** = equivalent behaviour/look exists in Homefolio (Android idiom
  may differ: 48dp touch targets, back gesture, Material3 substrate).
  **Partial** = exists but narrower, ad-hoc instead of shared, one theme/mode
  only, or missing states/variants. **Missing** = no equivalent found;
  "(web-only)" marks server/browser concepts that should not be ported as-is
  but still count as Missing for parity accounting.
- A vendored-system primitive is **Missing** if its theme kit is not ported,
  even when a generic Passbook/Material equivalent exists; the equivalent is
  named so the remaining work reads as "re-skin + variant fidelity", not
  "build from zero".

## Headline

| Area | Chavanni | Homefolio | Verdict |
|---|---|---|---|
| Themes | 7 themes × light/dark, 89 `--cv-*` tokens each | 1 theme (Passbook) × light/dark, System/Light/Dark modes | **1/7 Present, 6/7 Missing** |
| Theme component kits | 4 vendored systems (Quartz, Glaze, Lime, Sodium) swapping real component bodies + icons | none; one Passbook component set | **0/4 Missing** |
| Token-only themes | Passbook (default), Graphite, High contrast use shared `components/ui` | Passbook only | Graphite + Contrast **Missing** (cheapest two: tokens only) |
| Shell | 8 destinations, rail/topbar/bottom-nav, scope+bucket, badges, sample/update strips, right panel, session-ended veil | 8 destinations, rail/topbar/bottom-nav, scope+bucket, badges, sample strip; detail is a full route, no right panel, no update strip, app-lock instead of session veil | **Partial** (close) |
| Command palette | Navigate + deeper links + actions + 7 themes + 3 modes + PAN scopes + holdings + remote catalog search | Navigate + privacy + 3 modes + PAN scopes only | **Partial** |
| Keyboard shortcuts | 13 listed global shortcuts + table `/`, row Enter/Space, focus-trap Tab/Esc, system-specific keys | No hardware-keyboard handling anywhere in `app/src/main` | **Missing** (all) |
| Base primitives | 20 shared primitives with exact variants/sizes/states (§5) | ~12 equivalents, several ad-hoc Material3 at call sites | **Partial** |
| Icons | 63 named icon jobs; Lucide default + Phosphor/Carbon/FontAwesome/squared-Lucide per kit | 26 hand-drawn glyphs, one set | **Partial** (37 jobs unmapped, 4 sets Missing) |
| Charts | ECharts SVG: line/area ×3 uses, donut pie, horizontal bar ×3, stacked bar ×2; every chart has Show-as-table, aria summary, empty + error states | Hand-drawn Canvas: scrubbing line, donut, stacked cashflow bars, weight bars; ChartCard table toggle | **Partial** (types mostly covered, fidelity/states not) |
| Hooks | 8 hooks owning auth, ledger cache/prefetch, inbox import, events editing, focus trap, media query | One 4,051-line `HomefolioStateHolder` + Room flows; no focus-trap/media-query equivalents | **Partial** |
| Lib | 33 pure-helper modules | Logic mostly in core/app under other names; ~8 helpers have no counterpart | **Partial** |
| Design-system gallery | Dev-only page: every primitive, light+dark side by side, theme switcher | No gallery/preview surface | **Missing** |

Biggest D gaps in impact order: (1) six themes + four kits — the whole
"pick your look" feature; (2) hardware-keyboard shortcuts incl. ⌘K/P/`g`-chords
(tablet/Chromebook/foldable users get nothing, and the palette advertises ⌘K
in the rail with no key behind it); (3) right-panel detail/manual/review
pattern (full-screen routes instead — a product-feel difference on wide
screens); (4) palette depth (holdings/catalog/deeper links/themes);
(5) shared-primitive gaps (Tabs, Tooltip, Popover, Menu, Callout, Select,
Checkbox as *shared* components); (6) InfoTip glossary + QualityBadge depth.

---

## 1. Shell and app-level state

### 1.1 Destinations, groups, order (`components/shell/AppShell.tsx`)

Web `NavTab` = `overview, holdings, health, tax, inbox, reconcile, overlap,
settings`. Rail order is grouped, not enum order:

| # | Group | Label (short) | Icon job | Scope bar? | Homefolio |
|---|---|---|---|---|---|
| 01 | Portfolio | Summary | LayoutDashboard | yes | Present — `Destination.Summary`, `HfIcons.summary` |
| 02 | Portfolio | Holdings | Layers | yes | Present |
| 03 | Portfolio | Quality | Activity | yes | Present (`HfIcons.quality`) |
| 04 | Portfolio | Look-through (Look) | PieChart | yes | Present (`HfIcons.lookThrough`) |
| 05 | Operations | Inbox | Inbox | **no** | Present, `scopeTab=false` |
| 06 | Operations | Reconcile | ArrowLeftRight | yes | Present |
| 07 | Tax & System | Tax | FileSpreadsheet | yes | Present |
| 08 | Tax & System | Settings | Settings | **no** | Present, `scopeTab=false` |

`pageName(tab)` fallback `"Chavanni"`; non-scope tabs show
`{page} · Household-wide` in the top bar. Homefolio: same 8, same groups,
same order, same scope-tab set (`ui/shell/AppShell.kt` `Destination`);
"Household-wide" suffix — **Partial** (top bar shows destination label;
verify suffix text on device). Extra Homefolio routes with no web tab:
FirstRun, Detail, ImportReview, Privacy, Licences (`MainActivity.Route`,
saveable across process death) — Present (extra).

### 1.2 Left rail (≥768px; 60px md, 188px xl)

Web: BrandMark 30 + wordmark "Chavanni" / tagline "Wealth passbook" (xl
only); numbered items `01`–`08` (xl, mono 2xs), icon-only at md with sr-only
label; active = 2px indicator bar + semibold ink, `aria-current="page"`;
badges: xl = mono count (99+ cap, warning/accent colour), md = pill overlay,
sr text "N item(s) need attention" or custom label; footer (xl): "Quick
jump ⌘K" button + keyboard-shortcuts icon button + "Saved locally".
Homefolio `LeftRail`: 60/188dp at 768/1280dp breakpoints, groups, numbers,
badges with 99+ cap — **Present** except: brand is `DoubleArchMark`, not the
¼ coin seal (**Partial**, §7.1); footer shows "Quick jump ⌘K" text but no
shortcuts button and no "Saved locally" line (**Partial**); ⌘K does nothing
(**Missing**, §9).

### 1.3 Top bar (sticky, measured height → `--cv-top-bar`)

Web, left: BrandMark 24 (mobile only); on scope tabs: "Scope" eyebrow (lg+),
PAN `Select` (plain/underlined appearance, options "Family (All PANs)" +
`panOptionLabel` per PAN, opaque `pan_id` values, hover/focus intent-prefetch
after 100/250ms), asset-bucket `SegmentedControl` (lg+ inline, below-bar
strip <1024px, spinner inside the loading bucket's segment, hover/focus
prefetch with cancel). Buckets (`lib/buckets.ts`): `all` All, `mutual_funds`
MFs, `stocks` Stocks, `etfs` ETFs, `nps` NPS, `fixed_gold` Fixed/Gold.
Right: loading badge "Updating…" (accent, spinning RefreshCw, polite live
region) + 2px pulsing indicator line under the bar; Search button
("Search… ⌘K", icon-only below xl); Privacy toggle (Eye/EyeOff,
"Privacy"/"Masked", `aria-pressed`, title names shortcut P); ThemeMenu;
Sign out icon button. Below: sample strip and update strip (§1.6).

Homefolio `TopBar`: scope menu (plain/underlined), bucket `LedgerSegmented`
inline ≥1024dp / strip below, search icon, privacy toggle, theme-mode menu,
updating spinner — **Present** for scope/bucket/privacy/updating;
**Partial** for: bucket ETF split is a name heuristic (`AssetBucket.isEtfName`,
flagged in code — an ETF without "ETF" in its name files under Stocks);
no hover/focus prefetch (web-only optimisation, correctly absent on touch);
theme menu offers modes only, no themes (§2); Search is icon-only at all
widths, no "Search… ⌘K" label. Sign out — **Missing (web-only)**; app lock
is the phone equivalent, deliberately not faked (noted in shell KDoc).

### 1.4 Mobile bottom nav (<768px, 56px)

Web primaries: Summary, Holdings, Quality, Tax, Inbox + "More" menu
(Reconcile, Look-through, Settings); icon + short label, active = accent
semibold, badge pill top-right (99+), More menu is a popup card
(`role=menu`, Esc closes + refocuses, outside-press closes, first item
focused on open), `aria-current` on More when a More tab is active.
Homefolio `BottomNav`: same 5 + More, same More contents/order, badges
summed onto More — **Present**; More is a Material `DropdownMenu`
(**Partial** focus/Esc semantics come from Material, not the web contract).

### 1.5 Right panel (`components/shell/RightPanel.tsx`, 170L)

Web: one slide-over/docked panel hosting holding detail, manual entry, or
review request. <1440px: fixed overlay 448px (full-width on phones) with
scrim below the top bar; ≥1440px: sticky docked column, non-modal (Tab
follows page order). Header: title, mono subtitle, `Esc` kbd hint (sm+),
close icon button. Footer slot with safe-area padding. Typed-text guard:
first-focus values of form inputs/textareas (not search/checkbox/radio) are
snapshotted; any close path — close button, scrim, Esc, nav, scope/bucket
change, palette jump — goes through `leavePanel()` and, if text changed,
shows inline "Close without saving? What you typed will be lost." with
**Keep editing** (focused, returns to last field) / **Discard**
(`onDiscard`). `panelHasTypedText()` exposes the guard. Focus trap with
return-focus key (§10.3).

Homefolio: **Missing** as a pattern. Holding detail and import review are
full-screen routes; manual entry is dialogs. No docked panel at any width,
no typed-text leave guard shared across nav/scope changes (individual forms
may warn; no shell-level contract). This is the largest shell-feel gap on
tablets/foldables.

### 1.6 Strips, banners, global states (`App.tsx`, 2,051L)

| Web state/surface | Behaviour | Homefolio |
|---|---|---|
| Sample strip | "Sample data / Made-up numbers. Your ledger is unchanged; feeds do not run." + Leave (deletes sample DB); feeds off, sync action hidden in palette | **Present** — same copy in `AppShell`, Leave → `startManually()`; palette has no sync action to hide |
| Update strip | "Chavanni was updated. Reload to use the new version." + Reload, guarded by leave-panel + unfinished-import `beforeunload` | **Missing (web-only)** — no update check; Play/direct install owns this |
| Banner error | Dismissible-by-replacement error Callout above page; set by any page via `setBannerError` | **Partial** — errors are per-screen/dialog; no one global banner slot |
| Restore banner | Success Callout: "Restored backup: {source}", previous state saved under `backups/pre-restore/`, tokens/webhook/plugins paused notice, passkey warning + "Open Security & Secrets" link, Dismiss | **Partial** — restore exists (backup section/first-run), no global post-restore banner with paused-integrations/passkey wording (integrations are web-only) |
| Stale-scope veil | While a new PAN/bucket loads: old page stays, dimmed + `inert` + `aria-busy`, status "Showing **X** — loading **Y**…"; on error, error card replaces | **Missing** — scope switch re-renders from local DB; no stale-scope state (arguably unnecessary offline, but the "which scope am I looking at" guarantee is unproven during recompute) |
| Tab loading / tab error | Per-tab loading card with tab-specific label; error card "Chavanni can't be reached" / "Could not refresh this page" + "Showing figures from the last successful load." + Try again | **Partial** — `LedgerLoadingState`, startup-error and last-launch-stopped screens exist; no per-destination loading/error card with last-good-figures semantics |
| Auth gate | `auth===null` → loading; auth error → "Chavanni could not be reached… Try again"; locked (unauthenticated or non-full scope) → AuthScreen; document title "Sign in" vs page name | **Partial (web-only shape)** — FirstRun + app-lock gate + startup error; no server-reachability state |
| Session ended veil | `SessionEnded`: pages stay mounted but `inert` + hidden, sign-in portal above, keydown stopped so drafts survive; restores focus/scroll | **Missing (web-only)** — app lock covers the intent; draft-preservation-across-lock is not a stated guarantee |
| Nav badges | Inbox = pending-review + other-alerts (warning if alerts, else info; label "N items to review, M active alerts"), else stale-source count; Reconcile = mismatch count (or 1 from risk note); Quality = attention count | **Partial** — badges exist (`MainActivity` ShellRoute: Quality incomplete, Inbox review/alerts); Reconcile badge and stale-source fallback and custom sr labels not mirrored |
| Polling | 30s + focus/visibility poll for pending-review/alert counts, page-is-old, ledger/plugin versions; inbox default sub-tab = review if pending, else alerts if active (once, unless user picked) | **Missing (web-only)** — local data needs no poll; inbox default-tab logic has no equivalent stated |
| Deep links / URL state | Hash routing `#tab?instrument=&tab=&job=&pan_id=&fy=&account=&fx_date=&bonus_credit=&edit_event=&fix=`; legacy `?tab=jobs` inbox URL migrated; PAN never in URL (opaque id, stripped on load); sign-in code in hash; quality fix-links parsed into tab+params (`navigateQualityPath`) | **Partial** — route survives process death; no external deep-link scheme, no instrument/fix/edit-event link targets, quality fix-links are in-app navigation only |
| Unfinished import guard | `beforeunload` warning while preview unfinished; leave-panel guard on nav | **Partial** — import preview is a route; no shell-level leave warning inventoried |
| Lazy pages | 9 pages + detail/manual panels code-split; idle prefetch of page files after first page ready (1s); ECharts separate | **Missing (web-only)** — single APK; startup checkpoint/loading screen is the analogue |
| Document title | `{page} · Chavanni`-style title follows tab/auth | **Missing (web-only)** — recents label is static |
| Prefetch | Bucket/PAN-choice hover-intent prefetch with abort/cancel, viewport-gated | **Missing (web-only)** |

### 1.7 App-level state inventory (`App.tsx` useState/useRef)

Web state, grouped: routing (`tab`, `inboxSubTab`+explicit flag, `inboxJob`,
`settingsSubTabRequest`, `settingsAccountRequest`,
`settingsInstrumentRequest`, `settingsFxDateRequest`,
`selectedInstrumentId`, `bonusCreditOpen`, `pendingEditEventId`,
`pendingFix`, `manualPanelOpen`, `manualPrefill`, `holdingsNotice`);
scope (`selectedPan`, `selectedBucket`, `selectedPeriod` default `1Y`,
`selectedFy`); chrome (`paletteOpen`, `shortcutsOpen`, `privacy`,
`bannerError`, `restoreBanner`, `pageIsOld`, `sessionEnded`,
`inboxUnfinished`); polled counts (pending review, active/other alerts +
versions); refs (pending PAN from URL, g-chord timestamp, synced-URL guard,
session/focus/recovery-key flags, ledger/plugin version notes).

Homefolio equivalents: route + bucket in `MainActivity` (saveable), scope/
privacy/FY/sample/price-refresh in `HomefolioStateHolder` StateFlows,
palette open in `AppShell`. **Partial**: period selection lives in Summary
(not shell-global), no settings/inbox deep-link request state, no
pending-fix/edit-event/bonus-credit panel state (detail route + dialogs
instead), privacy is persisted + hide-on-open (web privacy is session-only,
default off — Homefolio is stronger here, note the difference), theme mode
persisted in prefs (web: localStorage, §2.4).

---

## 2. Themes — all seven

### 2.1 The seven (`theme/themes.ts`, picker order is exact)

| # | Id | Name | Description (picker) | Kit? | Fonts (text / display / code) | Homefolio |
|---|---|---|---|---|---|---|
| 1 | `passbook` | Passbook | Paper and ink, serif titles | no — shared UI | Inter / Source Serif 4 / IBM Plex Mono | **Present** light+dark |
| 2 | `graphite` | Graphite | Plain greys and orange | no — shared UI | Geist / Geist / Geist Mono | **Missing** |
| 3 | `quartz` | Quartz | Cold greys, blue lines | **yes** | Mona Sans / Mona Sans / Paper Mono | **Missing** |
| 4 | `glaze` | Glaze | Black and white, glassy | **yes** | Geist / Geist / Geist Mono | **Missing** |
| 5 | `lime` | Lime | Warm, round and bright | **yes** | Hanken Grotesk / same / system mono | **Missing** |
| 6 | `sodium` | Sodium | Sharp, mono, yellow | **yes** | Inter (variable) / Inter / Commit Mono | **Missing** |
| 7 | `contrast` | High contrast | Strongest text and edges | no — shared UI | Inter / Inter / IBM Plex Mono | **Missing** |

Default `passbook`. Modes independent of theme: `system | light | dark`
(labels System/Light/Dark) — Homefolio **Present** (`ThemeMode`, persisted,
system bars follow). Every theme has light **and** dark values, tuned
separately, never inverted; `color-scheme` set per mode.

### 2.2 Token contract (`styles/themes/*.css`)

Each theme file: shared block (type, corners, labels — same day/night) +
light block + dark block. **89 unique `--cv-*` roles, identical set in all
7 files** (verified: union = intersection = 89; 154 declarations per file).
Roles: surfaces (`surface, rail, surface-raised, surface-sunken,
surface-hover, surface-track, scrim`), ink (`ink, ink-muted`), rules
(`rule, rule-strong, rule-control, rule-button`), primary (`primary,
primary-hover, primary-edge, primary-ink, primary-finish,
primary-finish-hover`), button (`button, button-hover`), accent (`accent,
accent-hover, accent-ink, accent-soft`), `indicator, focus, focus-width`,
check (`check, check-edge, check-ink`), highlight (`highlight,
highlight-soft`), gain/loss/warning/error (+soft, loss-ink, warning-ink),
charts (`chart-main, chart-compare, chart-1…6, chart-area-from,
chart-area-to`; chart-7…10 derived in `theme.css` as 55% oklab mixes of
3…6 toward surface-raised), brand (`brand, brand-ink, brand-ink-muted,
brand-ink-subtle, brand-line, brand-icon`), seal (`seal, seal-ring,
seal-ink`), type (`font-text, font-display, font-code, font-label,
font-control, weight-strong, weight-display, tracking-display, text-2xs,
text-xs, label-case, label-spread, control-case, control-tracking`),
corners (`radius-control/field/card/box/popup/item/track/badge`),
`total-rule`, shadows (`shadow-card, shadow-button, shadow-raised,
shadow-overlay`). Passbook also applies at `:root`, so a role another theme
omitted would fall back to Passbook (none currently omit any).

Homefolio `PassbookPalette`: 62 colour fields light + dark (all colour
roles above incl. chart-7…10 as `lerp` derivations, brand, seal) —
**Present** for Passbook colours. Non-colour roles are hard-coded for
Passbook only (`PassbookScale`: radius 2dp everywhere, focus 2dp, header
52, rail 60/188, motion 120/160/220; `HfTextStyles` eyebrow 10sp uppercase
mono tracking 0.08em; total rule 3px double in table footer) — **Partial**:
no per-theme type/corner/label/shadow/finish token object exists, so
Graphite/Contrast cannot be added by dropping in values; the palette type
itself must grow. Primary-finish gradients (Glaze/Lime/Quartz/Sodium) have
no Compose representation at all — **Missing**.

### 2.3 Per-theme character (non-colour tokens, exact)

| Theme | Radii (control/field/card/box/popup/item/track/badge) | Labels | Controls | Weights strong/display | 2xs/xs | Focus | Total rule | Shadow character |
|---|---|---|---|---|---|---|---|---|
| Passbook | 2/2/2/2/2/2/2/2 | uppercase, spread 1, mono label font | sentence case | 600/600 | 10/11 | 2px | 3px double | card/button none; raised/overlay soft indigo |
| Graphite | pill/8/14/10/12/6/8/pill | sentence, spread 0 | sentence | 550/600 | 11/12 | 2px | 1px | soft card, deep overlay |
| Quartz | 6/6/10/6/10/4/6/4 | sentence, 0 | sentence | 500/500 | 11/12 | 2px | 1px | card none, tight overlay |
| Glaze | pill/10/11/10/10/6/9/6 | sentence, 0 | sentence | 500/500 | 11/12 | 2px | 1px | double-ring shell (3px+4px), glassy primary gradient |
| Lime | pill/12/16/12/16/8/12/pill | sentence, 0 | sentence | 600/600 | 11/12 | 2px | 1px | warm soft; lime primary gradient + glow |
| Sodium | 0 everywhere | uppercase, spread 0.6, mono labels | **uppercase mono, tracking 0.05em** | 400/400 | 11/12 | 2px | 1px | none; overlay = 1px outline; yellow radial finish |
| Contrast | 6/6/8/6/8/4/6/4 | sentence, 0 | sentence | 600/600 | **12/12** | **3px** | 2px solid | none; raised/overlay = 1px black/white outline |

Display tracking: Passbook −0.015em, Graphite/Glaze −0.025, Quartz/Contrast
−0.02, Lime −0.01, Sodium −0.035. Homefolio: Passbook row **Present**
(radius/focus/labels/eyebrow; display tracking approximated in text styles);
other six rows **Missing**. Note Contrast's accessibility deltas (12px
minimum labels, 3px focus, outline shadows) — the highest-value missing
theme after Passbook.

### 2.4 Theme store, boot, picker (`theme/store.ts`, `boot.js`, `ThemePicker.tsx`)

Web behaviour, all of it: choice persisted per device (`chavanni_look`,
`chavanni_theme`); boot script sets `data-look`/`data-theme` before first
paint (no white flash; storage-blocked → defaults); `useTheme()` external
store `{theme, mode, resolved, key, kit, failed}` where `key =
"{theme}-{resolved}"` drives chart redraws; system-mode follows
`prefers-color-scheme` live; cross-tab sync via `storage` event, deferred
if the user has typed on the page (kit swap rebuilds controls and would
drop focus/text); kit themes lazy-load code+CSS on first choice, last
choice wins, failure keeps previous theme and surfaces `failed` in the
picker with Try again; saved kit theme waits ≤1.5s at startup then opens
on shared components and swaps in (unless typing); meta `theme-color`
follows `--cv-surface`; scope class (`glaze`/`quartz`/…) toggled on
`<html>`. Picker: mode segmented control + radio grid (2 cols, wide variant
3/4 cols) of live miniature previews (rail, card, ₹4.5 Cr in display face,
primary swatch, main+compare chart lines) rendered with each theme's own
tokens in the resolved mode, name + description, check on selected, focus
restored after kit-swap rebuild; top-bar `ThemeMenu` popover (352px,
scroll-capped) with warning icon + aria-label when a theme failed.
Settings → General embeds the wide picker.

Homefolio: mode persisted + applied pre-composition, system bars follow —
**Present** for modes. Theme choice, previews, failed-load state, cross-tab
sync — **Missing** (single theme; Settings and shell both state the other
six are "not ported yet"). Chart redraw on mode change happens via palette
snapshot state — **Present** equivalent of `key`.

### 2.5 Fonts (`theme/fonts.ts`)

Self-hosted, downloaded only when used: IBM Plex Mono 400/600, Inter
400/600, Source Serif 4 400/600 (Passbook/Contrast), Geist + Geist Mono
variable (Graphite/Glaze, with metric-matched "Geist Fallback" @font-face so
text doesn't move on arrival), Hanken Grotesk variable (Lime), Commit Mono
400 (Sodium), Inter variable opsz (Sodium text), Paper Mono variable +
Mona Sans variable wdth (Quartz). Homefolio bundles Passbook's three
families as subset TTFs (Inter 400/500/600, Source Serif 4 400/600, IBM
Plex Mono 400/500) — **Present** for Passbook (600 mono / 500 serif deltas
are minor); Geist, Hanken, Commit, Paper, Mona — **Missing** (needed by
their themes; APK-size decision per theme).


---

## 3. Styles and shared scales (`styles/*`)

Three layers: (1) theme roles (§2.2), (2) shared scales, (3) role names as
Tailwind classes. Tailwind's own palette/scales are switched off
(`styles/reset.css`: colour/text/radius/shadow/font/weight/tracking/leading
all `initial`; `systems/reset.css`: everything `initial` before a system's
names go on) so only named roles exist. Components never branch on theme.

| Scale/rule (`styles/names.css`, `theme.css`) | Exact values | Homefolio |
|---|---|---|
| Spacing | 4px grid, 2px half-steps; header 52px (`--spacing-header`) | **Present** — `HfSpace` 4/8/12/16/20/24/32, `PassbookScale.HeaderHeight` 52 |
| Type scale | 2xs 10/14, xs 11/16, sm 12/18, base 13/20, md 14/22, lg 16/24, xl 20/28, 2xl 24/32, 3xl 32/40, 4xl 40/48, 5xl 48/56 (theme may override via `--cv-text-*`/`--cv-lead-*`; only 2xs/xs currently vary) | **Partial** — `HfTextStyles` 40/32/24/16/14/13/12/11/10 with own line heights; no 48/20 steps as named styles, sizes at/below web after device feedback |
| Tracking | tight −0.025, snug −0.015, normal 0; label tracking wide/wider/caps/label = 0.025/0.05/0.08/0.13em × label-spread | **Partial** — eyebrow 0.08em present; other label steps not tokenised |
| Leading | none 1, display 1.15, tight 1.25, snug 1.375, normal 1.5, relaxed 1.625 | **Partial** — per-style line heights, no named leading scale |
| Radii names | control/field/card/box/popup/item/track/badge/check(min(item,4px))/swatch 2/full | **Partial** — all collapse to 2dp Passbook; names exist as `HfShape` fields but one value |
| Shadows | card/button/raised/overlay per theme + ring/mark/edge inset rules; thumb shadow | **Partial** — flat by design in PassbookTheme (borders carry separation); raised/overlay elevation not reproduced |
| Z-index | sticky-cell 2, sticky-head 3, sticky-corner 4, lifted 10, chrome 20, scrim 30, panel 40, dialog 50, popover 60, tooltip 70 | **Partial** — Compose/Material layering; no named z scale, sticky table header/column absent (§7.4) |
| Motion | durations 120/160/220ms, ease-out cubic-bezier(0.2,0.8,0.2,1); utilities motion-colors/press/pop/enter/fade/slide/underline; numbers never animate; `prefers-reduced-motion` kills transitions/animations | **Partial** — `HfMotion` same durations/easing, `hfReducedMotion` + entrance; pop/underline/slide presets not shared primitives |
| Base | tabular nums everywhere, antialiased, focus-visible outline = focus-width solid focus + 2px offset, forced-colors current-item outline, scroll-padding for sticky bars, pointer/not-allowed cursors, `[data-look]` sub-tree theming (previews/gallery) | **Partial** — tabular via `tnum` in every style; focus ring is Material's; forced-colors/high-contrast system setting not honoured; sub-tree theming impossible with one palette |
| Components CSS | `.cv-eyebrow`, `.cv-card`, `.cv-kbd` (20px min, mono xs), ledger-table styles (§7.4), `.cv-below-top-bar` sticky result, `.cv-more-sideways` scroll-edge fade (28px, scroll-driven), panel slide | **Partial** — eyebrow/card/table present as composables; kbd chip, sideways fade, below-top-bar sticky missing |
| Utilities | `label-case`, `control-text`, `primary-finish` (fill+finish+edge+shadow, hover finish, forced-colors off) | **Missing** as token-driven utilities (Passbook finish is `none`, so invisible today; blocks Glaze/Lime/Quartz/Sodium) |

Per-system style files (`systems/{glaze,lime,quartz,sodium}/{tokens,base,
app,styles}.css`, 16 files): each system's own token names, type classes
(`type-body-sm`, `text-1sm`, …), scope class, and app-level overrides,
loaded only with its kit. All **Missing** with their kits (§6). Vendored
source is copied by `scripts/vendor-systems.py` from design.how and must
not be hand-edited (Chavanni AGENTS.md) — a port should likewise treat
variant values as source data, not redesign them.

---

## 4. Design-system gallery (`design-system/Gallery.tsx`, `main.tsx`, `design-system.html`)

Dev-only page (not in production build): sticky header "Chavanni design
system", theme segmented switcher (all 7), light panel left / dark panel
right, each panel: Colour roles (25 swatches with job descriptions), Type
(11 steps with px + use, ₹4,54,90,523 specimen, eyebrow), Button (all
variants × sizes × disabled/loading, icon buttons), Tabs + segmented
control, Fields (mono/error/optional/disabled, Select plain+box, Switch,
Checkbox incl. indeterminate), Badges (7 tones soft + outline/mono), Callouts
(4 tones), Overlays (Tooltip, Popover, Menu, Dialog, ConfirmDialog), Card.
Homefolio: **Missing** — no gallery, preview, or screenshot-test surface
inventoried; primitive regressions are caught on real screens/device.

---

## 5. Base primitives (`components/ui/*`, 16 files)

Shared contract: screens import from `components/ui/index.ts`; `themed()`
swaps in the kit body when a theme brings one (§6.1); `cx.ts` is
tailwind-merge taught the system scale names. Sizes below are web px;
Homefolio touch targets stay 48dp where noted — that delta is accepted,
not a gap.

| Primitive | Variants / sizes / states (exact) | Homefolio |
|---|---|---|
| `Button` | variants primary/secondary/ghost/ghost-danger/danger/danger-quiet/link; sizes sm 28/md 32/lg 40px; icon + iconEnd slots (14px glyphs); loading = spinner replaces icon, press ignored, `aria-busy`, full strength; disabled 50%; press nudge 1px; secondary `aria-pressed` toggle state; `buttonClass()` for non-button elements | **Partial** — `PrimaryButton`/`SecondaryButton`/`QuietAction` cover primary/secondary/ghost/link-ish; no danger/danger-quiet/ghost-danger shared variants, no size scale, no loading state, no pressed-toggle styling contract |
| `IconButton` | required `label` (aria + title), ghost default, sm/md/lg squares 28/32/40, loading | **Partial** — `ShellIconButton` + ad-hoc icon buttons; no shared component with required label |
| `Badge` | tones neutral/accent/gain/loss/warning/highlight/error; soft/outline; mono/caps/code text modes; 20px, gap-1, 12px glyphs | **Present**-ish — `PassbookBadge` same 7 tones, soft/outline, 20dp; mono/caps/code modes collapse to eyebrow caps (**Partial** on text modes) |
| `Callout` | tones info/warning/error/success with matching icons; title, action slot; error = `role=alert`, role overridable | **Partial** — callout-shaped rows exist per screen; no shared Callout with tone icons/action |
| `Card` | polymorphic `as` div/section/form/ul/aside/header/article/details/li; kit two-box (outer/inner/pad) split with layout classes routed to outer | **Present** — `SectionCard`/`HeroCard`; polymorphic semantics N/A on Android |
| `Field` | label, description, error (announced, invalid marking), Optional suffix, disabled | **Partial** — labels/errors per form; no shared Field wrapper |
| `Input` | sizes sm/md/lg (28/32/40), mono, leading icon, trailing end slot, invalid/disabled states | **Partial** — `HfTextField` + `hfFieldColors`; no size scale or icon/end slots as shared API |
| `Textarea` | min-height 80px, same control styling | **Partial** — multiline text fields at call sites |
| `Select` | Base UI listbox: label, placeholder, options with hint second line + disabled, mono, sizes, appearance box/plain (plain = underlined scope style), check indicator, popup collision handling | **Partial** — Material `DropdownMenu` at 5 call sites (scope, theme, More, tax, inbox); no shared Select, no hint lines, no plain appearance outside scope |
| `NativeSelect` | real `<select>`, fullWidth toggle, mono, sizes | **Missing (web-only shape)** — Android dropdown covers intent |
| `SegmentedControl` | sm 24/md 28px segments, fill mode, disabled items, sideways scroll + edge fade, pressed = raised + ring, forced-colors pressed | **Present**-ish — `LedgerSegmented` (48dp, scrollable); no fill mode, no disabled items, no fade (**Partial** details) |
| `Switch` | 32×18 track, 14px thumb, checked/disabled, label + description, aria-label override | **Present** — `HomefolioSwitch`/`SwitchRow` |
| `Checkbox` | 16px, checked/indeterminate (Minus glyph)/disabled, label + description | **Partial** — Material `Checkbox` in Inbox only; no shared labelled/indeterminate component |
| `Tabs` + `TabPanel` | 36px tabs, count badge (mono xs), disabled, animated indicator underline, active tab scrolled into view, panel focus outline | **Partial** — tab-like rows per screen (Holdings/Tax/Inbox tabs); no shared Tabs, no counts/indicator contract |
| `Tooltip` + provider | 256px max, ink-on-surface inverse, side offset 6, pop motion | **Missing** — no tooltip component (long-press hints absent; InfoTip dialog is the substitute) |
| `Popover` | trigger, title, hover-open option, side/align, 288px, collision padding | **Missing** as primitive — dialogs/menus substitute |
| `Dialog` | 520px max, top 12vh, max-h 76vh scroll, title/description/footer, close X, scrim, enter motion | **Present**-ish — `HfDialog` (520dp max width token); no description/footer-slot contract parity |
| `ConfirmDialog` | 440px, tone primary/danger, error Callout inside, busy state blocks close, Enter defaults to dismiss in kits (hard-to-undo safety) | **Partial** — confirm dialogs per flow; no shared component, busy/error contract not uniform |
| `Menu` | items with icon/disabled/danger, align start/end | **Partial** — Material DropdownMenu ad-hoc; no shared Menu API |
| `Spinner` | 14px LoaderCircle spin, reduced-motion off | **Partial** — Material progress indicators; no shared Spinner |
| `icons.tsx` / `lucide.ts` | 63 icon jobs (§5.1), kit-swappable, `strokeWidth`/`aria-hidden` props | **Partial** — 26 glyphs, one set (§5.1) |
| `cx.ts`, `themed.tsx`, `index.ts` | class merge with scale awareness; kit swap wrapper; barrel exports | **Missing (web-only mechanism)** — Compose needs a theme-object equivalent when kits land |

### 5.1 Icon jobs (63)

Activity, AlertTriangle, ArrowDown, ArrowLeftRight, ArrowRight, ArrowUp,
ArrowUpRight, BookOpen, Bot, Check, CheckCircle2, ChevronDown,
ChevronRight, ChevronUp, CircleAlert, CircleCheck, Clock, Copy, Database,
Download, ExternalLink, Eye, EyeOff, FileSpreadsheet, FileText, HardDrive,
HelpCircle, Inbox, Info, KeyRound, Keyboard, Layers, LayoutDashboard,
LoaderCircle, Lock, LogOut, Minus, MoreHorizontal, Network, Palette,
Pause, Pencil, PieChart, Play, Plus, Puzzle, RefreshCw, RotateCcw, Search,
Settings, Shield, ShieldCheck, Sliders, Sparkles, SunMoon, Trash2,
TrendingDown, TrendingUp, TriangleAlert, Undo2, Upload, Users, X.

Default set Lucide; kits remap every job: Glaze = Phosphor at 14px, Lime =
Carbon at 16px, Quartz = Font Awesome Free solid at 16px, Sodium = Lucide
with square caps/joins at 16px (each `systems/*/icons.tsx` is a full
63-job mapping table). Homefolio `HfIcons`: summary, holdings, inbox, more,
search, add, back, eye, eyeOff, shield, chart, doc, settings, chevron,
chevronRight, chevronDown, alert, check, x, refresh, edit, quality,
lookThrough, reconcile, tax, theme (26, thin-line 1.5 stroke on 24 grid,
20dp). **Partial**: nav/search/privacy/settings covered; ~37 jobs (bot,
database, download/upload, key, keyboard, lock, palette, pause/play,
puzzle, shield-check, sliders, sparkles, sun-moon, trash, trending, undo,
users, external, copy, clock, hard-drive, network, book, arrows…) have no
glyph — screens either omit the icon or reuse a near one. All four kit
icon sets **Missing**.

---

## 6. Vendored theme systems (`systems/**`, 140 files)

### 6.1 Kit contract (`systems/kit.tsx`, `systems/index.ts`)

`createKit(options)` maps one system's parts behind the shared primitive
API. `Parts` (44 slots): Button, Badge, Alert+Title+Description+Action,
Field+Label+Description+Error, Textarea, Select+Trigger+Value+Content+Item,
SegmentedControl+Item, Switch, Checkbox, Tabs+List+Trigger+Content,
Tooltip+Trigger+Content, Popover+Trigger+Content+Title, Dialog+Content+
Header+Title+Description+Body+Footer, ConfirmRoot+ConfirmContent,
DropdownMenu+Trigger+Content+Item. Plus per-kit: Input, NativeSelect,
icons (63 jobs), `buttonClass`, `controlClass`, middle size name
(`default`, Lime `md`), button variant map (7 shared → system variants),
badge tone map (7 → system, + outline), alert tone map (4 → system),
label/hint/code text classes, card outer/inner/pad, popover/dialog/sheet
surfaces, optional menu-danger prop and tabs props. Adapter behaviours:
empty-string select value sentinel (∅) so "Everyone" is a real choice;
select hints; segmented sideways scroll; labelled switch/checkbox with
aria wiring; tab counts; confirm dialog Enter=dismiss; menu danger variant.
Loader: dynamic import per theme, one in flight, CSS-failure retry memory,
`needsKit`/`kitFor`. Licence file + `env.d.ts` at systems root.

Homefolio: **Missing** entire contract. There is no theme-object that swaps
component bodies, icons, card structure, or surfaces; `LocalPassbook`
swaps colours only. Porting kits means a Compose `Kit` interface mirroring
the 20 shared primitives + icon set + card/surface shapes, with four
implementations — or a deliberate decision to ship token-only themes
(Graphite/Contrast shape) for all seven and accept that Quartz/Glaze/Lime/
Sodium look like recolours, not their real components. That decision is
the single biggest D fork; it is not made in code today.

### 6.2 Per-system primitive files (all Missing; generic equivalent in §5)

**Glaze** (`systems/glaze/`, 32 files, 4,368L): ui/alert (Alert, Title,
Description, Action, Close, variants, status), badge, button, card
(Header/Title/Description/Action/Content/Footer/Meta/Link), checkbox
(+Group), copy-button, dialog (Trigger/Portal/Overlay/Content/Header/Body/
Footer/Title/Description/Close/Action/ConfirmField, variants, foot-slot
hook), dropdown-menu (Group/Label/Item/LinkItem/CheckboxItem/RadioGroup/
RadioItem/Separator/Shortcut/Sub/SubTrigger/SubContent), field (Content/
Description/Error/Group/Label/Legend/Separator/Set/Title, Form/Actions/
Status, Label/Hint), input (modes incl. search with shortcut claim,
Action/Control/Leading/Root/Trailing), kbd (Kbd/Group, platform shortcut
rendering), panel, popover (Close/Header/Title/Description/Info),
segmented-control, select (Group/Label/Item/ScrollButtons/Separator/
Trigger/Value + NativeSelect), skeleton (Text/Swap), status (Mark, glyph,
labels, rank), switch, tabs (Count), textarea, tooltip (Chip/Provider/
Shortcut). lib: children (`isPart`), overlay (open-state machine, default
action, scroll body, surface/shell/panel/motion classes, menu classes),
portal (provider, modal, Tab cycling, coarse-pointer), utils (cn,
mergeClass/Refs, controlHeight). icon.tsx (own glyph set), icons.tsx
(Phosphor map), kit.tsx, tokens/base/app/styles.css. Kit mapping notes:
link button = ghost + underline text style; badge accent→neutral,
gain→ok, loss/error→fail, warning/highlight→warn; card = shell+panel,
pad 12; confirm = alertdialog small.

**Lime** (`systems/lime/`, 30 files, 2,002L): ui/alert-dialog, badge,
button (+own Spinner), card, checkbox, dialog, dropdown-menu (Sub,
Checkbox/Radio items, Separator), field (Label/Description/Error only —
thinnest field), input (`fieldControl` variants; no icon slot — kit builds
icon/end wrapper from tokens), list (List/Item/Icon — Lime-only primitive),
popover, progress (Lime-only), segmented, select, skeleton, status
(STATUS_META), switch, tabs, textarea, tooltip. No alert (kit synthesises
from tokens + Carbon filled icons), no kbd, no copy-button, no panel.
lib: popup classes, portal provider, utils. icon.tsx (Carbon subset),
icons.tsx (Carbon map), kit.tsx (middle size `md`, menuDanger
`{destructive:true}`, alert look table), tokens/base/app/styles.css.

**Quartz** (`systems/quartz/`, 42 files, 5,786L — largest): ui/alert
(+tone/placement), badge (+CodeTag with code status/tone, kind labels),
button (+name check), card (Trigger/Meta/Action), checkbox (+Group),
copy-button, dialog (ConfirmField etc.), dropdown-menu (full set),
field (full set + field box/control variants), input split into modes:
copy, number (steppers, Shift×10, hold-to-repeat), otp, parts
(Action/Control/Prefix/Root/Suffix, controllable state), password
(generate), search (shortcut claim), secret (mask), plus root Input;
kbd, panel (Header/Title/Meta/Action/Body/Footer), popover (Info),
segmented-control, select (+NativeSelect optgroup/option), skeleton
(Text/Swap), status (StatusArc, InkSlot), switch, tabs (closable tabs:
Alt+←/→ move, Delete/Backspace close, drag reorder), textarea, tooltip
(Chip/Shortcut). lib: children, css-var, format (durations/counts/bytes/
elapsed — Quartz-only helpers), kind, overlay, portal, utils
(withDefaults). icon.tsx (largest glyph set), icons.tsx (Font Awesome
map), kit.tsx (badge tones mostly collapse to secondary; success alert =
neutral; danger-quiet = destructive), tokens/base/app/styles.css.

**Sodium** (`systems/sodium/`, 31 files, 4,178L): ui/alert, button,
checkbox (+Group), copy-button, dialog (header/title classes, wrapping
title override in kit), dropdown-menu (full set), field (full set), frame
(Header/Title/Status/Value/Actions/Body/Description/Footer/Meta —
Sodium-only, replaces card), input (search shortcut claim, Pending),
kbd, popover (Info), running-mark (Sodium-only animated mark),
segmented-control, select (+NativeSelect), skeleton (Text/Rows/Swap),
status (Mark, labels, rank), switch, tabs (Count, active-in-view hook),
tag (badge substitute), textarea, tooltip. No badge/card/panel files.
lib: overlay (modal/header/body/footer/meta/error classes), portal, utils
(reducedMotion). icon.tsx (squared Lucide), icons.tsx (all 63 jobs via
squared map), kit.tsx (Badge=Tag, card outer=frame, pad `p-inset`),
tokens/base/app/styles.css.

Extras beyond the shared API that a kit port must decide on: Skeleton/
SkeletonText/SkeletonSwap (all four; Lime plain), Status/StatusMark with
rank+labels (Glaze/Quartz/Sodium; Lime STATUS_META), Kbd/KbdGroup with
platform-aware shortcut glyphs (Glaze/Quartz/Sodium), CopyButton
(Glaze/Quartz/Sodium), Panel (Glaze/Quartz), List + Progress (Lime),
Frame + RunningMark + Tag (Sodium), Quartz input modes (number/otp/
password/secret/copy/search) and closable/reorderable tabs, dropdown
sub-menus/radio/checkbox items/link items/shortcut slots (all four),
dialog ConfirmField + Action slots (Glaze/Quartz/Sodium), field
Form/FormActions/FormStatus/FieldSet/Legend/Separator (Glaze/Quartz/
Sodium). Homefolio equivalents today: none shared; skeleton = loading
states, status = badges, copy = clipboard in one place (MainActivity),
progress = Material indicators. All **Missing** as theme-system surface.


---

## 7. Shared components (`components/common/*`, `components/money/*`)

### 7.1 BrandMark
Scalloped quarter-rupee coin seal, ring + dashed inner ring + serif ¼,
theme colours via seal/seal-ring/seal-ink, size prop (28 default; 30 rail,
24 mobile). Homefolio: `DoubleArchMark` (arch glyph, accent tint) +
launcher/splash drawables — **Partial**: brand mark exists, is not the ¼
seal, does not read seal tokens (palette carries them unused for this).

### 7.2 CommandPalette (577L) + shortcuts dialog
Sections in order: Navigate (8 screens with subs + `g`-chord hints),
Actions (Add manual transaction or asset; Sync feeds — hidden in sample
mode; Enable/Disable privacy masking, shortcut P), Theme (7 themes with
description or "Currently active", 3 modes), Switch PAN Scope (Family +
each PAN), and while searching also: deeper links (10: Import a statement,
To review, Alerts & phone webhook, Import history, Settings General/
Family & PANs/Sync & Backups/Extensions/Security & Secrets/Connected apps
& AI — each with keyword synonyms), Holdings (every holding, ISIN/ticker/
kind sub, opens detail), Catalog (remote instrument search ≥2 chars,
160ms debounce, ≤6 hits, excludes held, stale results suppressed).
Matching: every query word must appear in label+sub+section+keywords;
exact-label matches first; remote hits appended. Keyboard: ↑/↓ wrap,
Enter runs + closes; focus trap priority 1; query/active reset on open;
input autofocused. Shortcuts dialog lists the 13 shortcuts (§9) in the
same shell. Palette surface follows kit dialog surface when themed.

Homefolio palette (`AppShell.CommandPalette`): Navigate (8), privacy
toggle, 3 modes, PAN scopes; substring match on label. **Partial**:
missing deeper links, manual-add action, sync action, 7 themes, holdings
search, catalog search, keyword synonyms, exact-first ranking, shortcut
hints on rows, ↑/↓/Enter keyboard operation, shortcuts dialog.

### 7.3 EmptyState, LongText, ResultMessage, PageLoadError
- `EmptyState`: Card, serif xl title, muted body (max-w-2xl), action row.
  Homefolio `EmptyState` composable — **Present**.
- `LongText`: >420 chars clamps to 3 lines with Show all/Show less
  (`aria-expanded`). Homefolio: **Missing** shared component (expandable
  text is per-screen; "Show all" strings exist in 5 screens).
- `ResultMessage`: success/error Callout, sticky below top bar
  (`cv-below-top-bar`), dismiss X, alert/status role. Homefolio:
  **Partial** — result text per screen/dialog, no sticky shared message.
- `PageLoadErrorBoundary`: catches chunk-load failure per tab/panel
  (resetKey clears), probes `/api/auth/status` to distinguish "Chavanni
  can't be reached / Check that the server is running" from "This page
  could not be loaded / …update replaced the app files…", Try again /
  Reload page with loading state, panel variant renders inside RightPanel.
  Homefolio: **Partial (web-only cause)** — startup-error/last-launch
  screens cover the phone analogue; no per-destination error boundary.

### 7.4 LedgerTable (259L) + table CSS
Props: data, TanStack columns, search placeholder (default "Filter
rows…"), row click, footer row (node or fn of filtered rows), empty
message (default "No matching records."), initial sorting, numeric column
ids, toolbar render prop (filtered rows), row id, selected row id, compact,
default filter, expanded row (controlled), phone card render prop (same
filtered/sorted rows), rowsAtOnce incremental reveal ("N of M rows shown",
"Show K more", Indian grouping; filter/sort/totals always over all rows).
Behaviour: global filter with clear button and `/` kbd hint, "Showing X of
Y" / "N rows" count, sortable headers (arrow before label on numeric
columns), sticky first column + sticky header, selected row accent wash +
3px indicator, expanded row sunken cell sticky-left width-capped, footer
with total rule, row keyboard Enter/Space, `/` focuses filter (§9), empty
message sticky in view on wide tables. CSS: 40px rows (32 compact),
sunken caps header, hover wash, transactions-table tight padding +
quality-badge wrap caps (90px, 58px mobile).

Homefolio `LedgerTable` (596L with badge/segmented/infotip/chartcard):
columns (label/width/alignEnd), string cells with colours/swatch/selected,
footer, compact, searchable + hint, rowsAtOnce, click-header sort,
horizontal scroll, double-rule total. **Partial**: cells are strings, not
composable content (no badges/buttons/Money inside cells as shared API);
no expanded rows, no phone-card alternate rendering, no sticky first
column/header (stated in KDoc), no selected-row indicator contract, no
toolbar render prop, no `/` focus, row activation is touch only.

### 7.5 InfoTip (463L) + glossary
Accessible popover: hover/focus/tap opens, second tap closes, Esc closes
only the tip (capture-phase), outside press/focus-leave/scroll-out-of-view
closes, one tip open at a time, 150ms hover bridge to fix link, body
scrolls internally with title+link pinned, Tab order hand-managed
(trigger → link/scrollable body → next page control, trap-aware), kit
surface when themed, `plainTaxNote` strips doc references. Glossary
(10 terms, exact): TWR, XIRR, SEC_112A, SEC_111A, SEC_50AA,
GRANDFATHERING (31 Jan 2018), EFFECTIVE_STOCKS, SEBI_OVERLAP,
INTRADAY_SPECULATIVE, IFOS — each term + plain explanation; or free
label/explanation + optional fix link (`linkPath`/`linkLabel`, in-app
navigation preserving scope/privacy).

Homefolio `PassbookInfoTip`: "?" button opening a dialog with term +
explanation. **Partial**: no glossary (callers pass strings; the 10
canonical explanations are not in the app as shared text), no fix link,
dialog instead of anchored popover, no hover/focus-open.

### 7.6 QualityBadge + EnterRateButton + PanText
- `QualityBadge`: renders nothing for exact/empty quality; dotted-underline
  caps label (highlight tone for estimated, accent otherwise), InfoTip with
  reason-by-reason explanation, amounts masked in privacy incl. screen
  readers, fix link via context (`navigate`, `hideLink`, in-place `fix`),
  aria "Explain {subject}: {label}", compact flag. Context
  `QualityUiContext {privacy, navigate, hideLink, fix}` provided by App.
  Homefolio: `QualityBadge` in SummaryRails is an "Incomplete" badge +
  "Fix in Quality →" for a count; quality reasons exist in model/formatting.
  **Partial**: no per-figure badge with reasons/explanation/fix-link
  contract, no estimated-vs-other tone rule, no context.
- `EnterRateButton`: appears only when quality waits on an FX rate, link/
  secondary variants, wraps in narrow columns, navigates via quality
  context. Homefolio: **Missing** (no FX-rate-waiting state surfaced this
  way; foreign vertical absent).
- `PanText`: masked `••••••234F` by default, per-PAN reveal eye toggle,
  privacy mode forces mask + hides toggle, empty placeholder, aria
  "PAN hidden"/"PAN {pan}". Homefolio: PANs masked in scope options/data;
  no shared reveal component — **Partial** (masking present, reveal absent;
  arguably safer, but not parity).

### 7.7 RecoveryKeyNotice, ShortfallNotice, ThemePicker
- `RecoveryKeyNotice`: one-time key panel, mono select-all key, copy button
  with Copied state (1.8s), clipboard-failure fallback text, aria-live,
  "I have saved it" dismiss, h2/h3 title level. Homefolio: **Missing**
  (recovery-key wording exists in Settings/database key manager; no shared
  notice, no copy affordance inventoried).
- `ShortfallNotice`: 409 shortfall list (instrument · account · date ·
  units short, Indian grouping ≤4dp), "Record anyway"/custom confirm,
  Cancel, busy "Saving…", role=alert. Homefolio: shortfall logic in ledger
  projection + holdings/tax wording — **Partial**: no shared confirm-anyway
  notice component.
- `ThemePicker`/`ThemeMenu`: §2.4. Homefolio mode menu only — **Partial**.

### 7.8 Money + ReturnBadge (`components/money/Money.tsx`, 195L)
`Money`: value string/number/null; null/non-finite → "—" (title "Price or
value unavailable"); currencies INR ₹ / USD $ / other ISO prefix; compact
Indian L/Cr with exact-value title; decimals; signed (+/−, gain/loss tone,
neutral-zero option); arrows ▲/▼; pct suffix (+1.2%) with wrap-to-own-line
or fixed-width column alignment; privacy → `₹ •••••` mono, aria "amount
hidden", pct still shown; tabular nums forced. `ReturnBadge`: TWR/XIRR,
▲/▼ + signed 1dp %, "p.a." (invisible spacer in column mode), sublabel
"portfolio"/"your money", compact mode, left-out state ("Left out" +
reason title/aria) vs plain "—".
Homefolio: `Formatting.kt` moneyText/signedMoneyText/percentText +
`Money.kt` indianGrouping/signed rupees/percent + `DeltaText`/`FitFigure`.
**Partial**: Indian grouping, masking, signed tones present; no single
Money component contract (compact L/Cr + exact title, currency variants,
pct column alignment, arrows, neutral-zero), no ReturnBadge with
left-out state and p.a. alignment.

---

## 8. Charts (`charts/*` + every call site)

### 8.1 Wrapper and tokens
`LedgerChart`: Card section, title (h2/h3), subtitle, header-extra slot,
**Show as table / Chart (N)** toggle always present, data table (compact
ledger table, numeric right-align, max-h 300 scroll, focusable, aria
label, empty row "No data points available for this period yet."), empty
state (message at chart height, no ECharts load), error state ("This
chart could not be loaded." + Reload page, role=alert), `role=img` +
aria summary, default height 240, SVG renderer, ResizeObserver resize,
dispose on unmount, redraw on `themeKey` (theme+mode+privacy+period as
composed by callers), option built from read tokens. `readChartTokens`:
font, ink, inkMuted, rule, main, compare, gain, loss, surfaceRaised,
palette[10], areaFrom/To — read from CSS vars, oklch/color-mix normalised
by painting a 1px canvas probe. `dateAxis`: true time axis, min interval
1 day, label formats {yyyy}/{MMM}/{d MMM}, hideOverlap, tooltip heading
full day-month. `loadECharts`: lazy singleton dynamic import.

Homefolio: `ChartCard` (title/subtitle/Show-as-table toggle) + Canvas
charts reading `LocalPassbook` palette (chart-main/compare/1…10/area
present). **Partial**: no aria-summary contract per chart (ValueChart has
scrub semantics — stronger there), no chart error state, no empty-message
state in ChartCard, table is caller-supplied composable (not headers/rows
data), heights per call site, no date-axis helper (ValueChart does its
own day-span scaling + labels).

### 8.2 Every chart type and call site (8 LedgerChart + 1 direct ECharts)

| # | Chart (title) | Type/series | Key options | Table | Homefolio |
|---|---|---|---|---|---|
| 1 | Time-Weighted Return vs {benchmark} / Portfolio Growth vs Net Invested (`OverviewPerformanceChart`, h265, h2) | Line+area: Portfolio TWR (main 2.4px, area gradient) vs benchmark (compare dashed 1.8, connectNulls); wealth mode: Portfolio Value (main 2.2 + area) vs Net Invested (muted dashed 1.6) | date axis, % or compact-₹ axis, axis tooltip (+1.2% / compact ₹, privacy-masked), legend top-right, period + mode segmented in header | date/TWR/benchmark or value/invested rows | **Partial** — `ValueChart` scrubbing line with benchmark + invested; period selector present; tooltip = scrub readout; legend/axis fidelity differs |
| 2 | Monthly Cashflows (Last 12M) (`OverviewTopHoldings`, h236) | Stacked vertical bars: Inflows gain / Outflows loss (negative), stack `cf`, max width 16, rounded ends | category months (`*` = unclear), compact-₹ axis, legend, net-12M subtitle, unclear-month note under chart | Month/Inflows/Outflows/Net, privacy-masked | **Partial** — `CashflowsCard` Canvas stacked bars in SummaryRails; unclear-month marking/note not mirrored |
| 3 | Top Sector Exposure (`OverviewAllocation`, h200) | Horizontal bars, single series main, max width 14, right labels `{c}%` | % axis, truncated sector labels (20 chars), tooltip % + compact ₹, breakdown segmented (sector/market-cap) in header, empty message "No equity sector data in this scope yet…" | Sector/Value/Share | **Partial** — sector shown as largest-sector row / look-through screen bars; no shared horizontal-bar chart |
| 4 | Asset mix donut (`OverviewAllocation`, direct ECharts, not LedgerChart) | Pie/donut radius 58–84%, palette colours | centre/legend + allocation table beside, own Show-as-table toggle | allocation table | **Partial** — `AllocationCard` Canvas donut (drawArc) + `AllocationTableCard`; centre label/legend fidelity differs |
| 5 | Price / NAV history (`HoldingDetailPriceChart`, h170) | Line+area, main, split/bonus-adjusted subtitle when applicable | date axis, ₹ axis, privacy in themeKey | last 20 points reversed: Date/Price/Source, masked | **Partial** — detail `ValueChart`/`LineChart`; source column + adjusted subtitle not mirrored |
| 6 | Monthly Dividend & Interest Cashflow (Apr–Mar) (`TaxIncomeView`, h230) | Stacked vertical bars ×4: taxable div, exempt div, taxable int, exempt int (stack `inc`) | month categories, legend, compact axis | Month + 4 series + Unknown Int + Total (7 cols) | **Partial/Missing** — income summary exists; 4-series stacked monthly chart + unknown-interest column not inventoried in Tax UI |
| 7 | Look-through Sector Exposure (`OverlapRiskPage`, h235) | Horizontal bars | % weight, value tooltip | Sector/Value/Weight % | **Partial** — look-through screen exists; chart form differs |
| 8 | Market Cap Allocation (`OverlapRiskPage`, h235) | Horizontal bars (Large/Mid/Small) | as above | Market Cap/Value/Weight % | **Partial** — as above |
| 9 | Market-cap proportional strip + weight bars (non-ECharts) | Proportional strip / inline weight bar | palette segments | — | **Present**-ish — `WeightBar`, allocation strip rows |

No scatter/heatmap/treemap/sankey/radar/gauge/custom series anywhere in
the frontend; no dataZoom/brush/markLine/visualMap. Chart-type universe =
**line, area-line, donut pie, horizontal bar, stacked vertical bar** only.
Homefolio covers line/donut/stacked-bar/weight-bar natively; horizontal
bar is the missing shared type. Privacy: every web chart masks amounts in
tooltips **and** tables and re-keys on privacy toggle — Homefolio masking
in chart tables/readouts must be verified per chart (**Partial** until
checked on device).

---

## 9. Keyboard shortcuts — every one

### 9.1 Listed global shortcuts (`CommandPalette.SHORTCUTS_LIST`, 13)

| Keys | Action | Guard | Homefolio |
|---|---|---|---|
| ⌘/Ctrl+K | Toggle quick jump & command palette | works while typing; closes shortcuts dialog | **Missing** |
| P | Toggle privacy masking | not while typing, no ⌘/Ctrl/Alt | **Missing** |
| / | Focus filter input in active ledger table | not while typing, no modifiers; per-table listener | **Missing** |
| ? | Show/hide keyboard shortcuts | not while typing | **Missing** (no dialog) |
| Esc | Close active drawer or dialog | topmost focus trap only; panel fallback handler | **Partial** — Android back/dismiss only |
| g o | Go to Summary | 900ms chord window, not while typing | **Missing** |
| g h | Go to Holdings | as above; keeps instrument panel | **Missing** |
| g d | Go to Quality | as above | **Missing** |
| g t | Go to Tax | as above | **Missing** |
| g i | Go to Inbox | as above | **Missing** |
| g r | Go to Reconcile | as above | **Missing** |
| g l | Go to Look-through | as above | **Missing** |
| g s | Go to Settings | as above | **Missing** |

Chord navigation goes through `leavePanel()` (typed-text guard), clears
settings/inbox-job requests, closes detail/manual except for Holdings.
`takesTyping` (`lib/keyboard.ts`): input/textarea/select/contentEditable
and dropdown buttons count as typing. Palette rows show shortcut hints
(`g o`…`g s`, `P`); rail/topbar show ⌘K; privacy button title names P;
shortcuts icon button title "Keyboard shortcuts (?)".

### 9.2 Unlisted / contextual keys

Palette ↑/↓/Enter (§7.2); LedgerTable row Enter/Space activation; More
menu Esc + refocus; RightPanel Esc (trap) + `Esc` kbd hint; InfoTip Esc
(capture, tip only), Tab/Shift+Tab hand-off; focus trap Tab/Shift+Tab
cycling, Esc close, return focus (§10.3); dialog/menu/select/popover/
tooltip Base UI keys (arrows, Home/End, typeahead, Esc) in shared UI;
SessionEnded blocks all keydown to hidden pages. Kit-specific: dropdown
Shift+F10 opens (Glaze/Quartz/Sodium); search inputs claim a single-key
shortcut with owner arbitration + Esc clears (Glaze/Quartz/Sodium input);
Quartz tabs Alt+←/→ move, Delete/Backspace close closable tab; Quartz
number input arrows/steppers with Shift×10 and hold-repeat; kit dialogs
Enter = default action except ConfirmDialog Enter = dismiss; Kbd renders
platform glyphs (⌘ vs Ctrl). Homefolio: **Missing** all hardware-keyboard
handling (`onKeyEvent`/`onPreviewKeyEvent` absent from `app/src/main`);
touch/back-gesture equivalents only. The rail's "Quick jump ⌘K" label
advertises a key that does nothing — fix by implementing or relabelling.


---

## 10. Hooks (`hooks/*`, 8 files)

| Hook | State / behaviour | Homefolio |
|---|---|---|
| `useAuthStatus` (40L) | auth, authError, signInError; loads `/api/auth/status`, reload after login/logout, sign-in-link code handling | **Missing (web-only)** — app lock + first-run |
| `useLedgerData` (1,677L) | All tab data: meta, overview, dataHealth, holdings+summary, lots, events, unmatchedSales, gains, harvest, income, taxLabels, reconcileRows, doubleCounts, lookThrough, imports, settingsSummary, mcpTokens, passkeys, sessions, recoveryKeyStatus, secretNames; syncing, tabLoading, tabErrorState, loadedTabs/Epochs/Scopes, retainedTab, dataEpoch; cache by scope/period/FY with units budget, abort controllers, request sequencing, hover/idle/PAN prefetch with cancel, stale-scope retention, ledger/plugin version notes, reset on logout/data-mode switch | **Partial** — `HomefolioStateHolder` + Room flows + snapshot/scope/FY flows cover data; no per-tab loaded/error/epoch model, no cache/prefetch (local DB), settings/security datasets differ (web-only tokens/passkeys/sessions) |
| `useInboxImport` (2,100L) | files, dragActive, password, sourceKind, stepText, batchItems, expandedIds, diffFilter, panMap, accountErrors, customPanAccounts, revealedPanInputs, accountOverrides, panBeforeLink, commitResult/Warnings, manualCommits, previewFocusTick, previewing/previewSlow, committing, error, runningJob, guideOpen, undoResult, confirmLostEdits, confirmForeignRupees, previewStateVersion; preview-state versioning + re-preview scheduling, conflict/depository answer retention only where rows still fit | **Partial** — import state in `HomefolioStateHolder` (`ImportUiState`, phases, password/sheet/column-mapping prompts) + ImportReview screen; drag-drop, batch, guide, lost-edits/foreign-rupees confirms, running-job state not mirrored as one hook contract |
| `useHoldingsEvents` (413L) | evFilter, selectedEventIds, editingEv, editDraft, confirmDeleteEvId, confirmBulkDelete, actionBusy/Err/Msg, edit/delete shortfalls; bulk delete, duplicate, statement-balance-no-op detection | **Partial** — per-holding transactions with edit/reverse; no global events list state, bulk selection/delete, or shortfall-confirm flow |
| `useAllEvents` (59L) | all, error, attempt; lazy-load full event list when wanted, refresh replaces | **Partial** — events in portfolio data flow; no lazy all-events state |
| `useHoldingDetail` (37L) | holdingDetail for selected instrument, reload on change | **Partial** — `holdingDetail()` computed in state holder for Detail route |
| `useFocusTrap` (191L) | Trap stack with priority (palette/shortcuts above panel), Tab/Shift+Tab cycling, Esc close, initial focus, return focus (key-aware), nonModal mode (≥1440 panel), `hasOpenFocusTrap`/`getTopFocusTrapRoot` for InfoTip/panel coordination | **Missing** — Material dialog focus only; no trap stack/priority/non-modal contract (matters when right panel + palette + infotip coexist on wide screens) |
| `useMediaQuery` (17L) | matches state for a query (panel non-modal ≥1440) | **Partial** — `BoxWithConstraints` width breakpoints in shell; no shared query hook |

---

## 11. Lib (`lib/*`, 33 files)

Status is about the helper existing with the same contract, wherever it
lives in Homefolio (core/app). Domain logic depth is other inventories'.

| File | Exports / contract | Homefolio |
|---|---|---|
| `api.ts` (135L) | `apiFetch/apiJson/apiBlob/apiResponse`, `ApiError` with structured bodies incl. 409 `Shortfall[]`, data-mode headers (sample/real write guard), signed-out handler | **Missing (web-only)** — no HTTP API; feed clients + consent gate are the analogue |
| `buckets.ts` | `ASSET_BUCKETS` (6), `bucketLabel` | **Present** — `AssetBucket` (ETF heuristic, §1.3) |
| `corporateAction.ts` (242L) | kinds BONUS/SPLIT/DEMERGER/MERGER/ISIN_CHANGE, form values, create/update bodies, readyForPreview, unitWord, formFromSaved, bonus-credit prefill, editable kinds, actionKindWord, maxAllotmentDate, EARLIEST_ACTION_DATE | **Partial** — corporate actions in ledger/manual forms; merger/demerger/ISIN-change form contract not mirrored |
| `cron.ts` | `CRON_PRESETS` schedule presets for Settings | **Missing** — WorkManager schedules, no cron presets (exact cron impossible on Android) |
| `dataHealth.ts` (126L) | groupHealthItems (value-ordered groups), formatHealthPct, attention/unpriced/complete labels, `LatestOnly` newest-request-wins | **Partial** — DataHealth grouping in feature code; LatestOnly has no counterpart |
| `download.ts` | filenameFromDisposition, downloadBlob | **Partial (web-only shape)** — share-sheet/SAF export instead; no disposition parsing |
| `duplicateEvent.ts` | duplicateDisabledReason (opening/value/transfer can't duplicate), duplicateForm | **Partial** — duplicate handling in holdings/import; reason contract not shared |
| `eventEdit.ts` (562L) | EventFormValues/Source/Payload, beforeEpfTaxableStart, eventFormValues, changedEventFields, editEventChanges, rupeesInput, derivedPriceHint, eventEditHint, eventEditSavedMessage; strict decimal + BUY/SELL rounding tolerance matching API | **Partial** — manual edit/reverse + validation; hint/changed-fields/saved-message helpers not mirrored |
| `holdingsPanel.ts` | ACQUIRED_ON_EVENT_TYPES, needsCostOrDate, rateLink, isFdSnapshot, hidesEventUnitsAndPrice, eventEditDisabledReason, showsEventAmount, HoldingFix (cost/value/fmv/price), holdingFixIn, missingFigureNeed | **Partial** — fix paths via detail/data-health; rateLink/FD-snapshot/hide-units rules not shared |
| `holdingsTotals.ts` | holdingTotals → netWorth/invested/gain/gainPct/costUnknown/unpriced (tax cost basis aware) | **Partial** — snapshot totals in projection; unknown-cost/unpriced counts surfaced differently |
| `inbox.ts` (293L) | DTO aliases, InboxSubTab, UnknownFileDetail, ColumnMappingSuggestedDetail, LostEditDetail, UndoResult, BatchItem, cardKey, choicesForFile, batchMissingPoints, fileId, hasUnfinishedPreview, DiffFilter (8 values), InboxPageProps | **Partial** — import models in ingest/app; diff-filter/batch/lost-edit contracts differ |
| `indianFormat.ts` | formatIndianNumber: en-IN grouping, compact L/Cr with promotion edges (₹1L rounding, 1.00 Cr cap) | **Partial** — indianGrouping + moneyText; compact promotion edges not proven identical |
| `istDate.ts` | todayIst, currentFyIst, formatIst/Date/DayMonth, formatIstTimeOrDay, pricesAsOfLabel, lastCheckedLabel | **Partial** — IST today/FY in core/app; freshness label wording not shared |
| `keyboard.ts` | takesTyping (input/textarea/select/editable/dropdown-button) | **Missing** — no shortcut system to guard (§9) |
| `labels.ts` | ACCOUNT/INSTRUMENT_KIND_LABELS, PRICE_SOURCE_LABELS, accountKindLabel, instrumentKindLabel, eventTypeLabel ("SWITCH_IN" → "Switch in") | **Partial** — labels in Formatting/model; price-source labels in data-health; single source not enforced |
| `manualAccounts.ts` (134L) | isBalanceAsset, manualAccountChoices, chosenAccountId, eventTypesForKind, eventTypeForKind, editEventTypesForKind | **Partial** — manual forms + account types; kind→event-type matrix not shared |
| `manualEntry.ts` (170L) | INR_ONLY_KINDS, currencySymbol, supportsCatalogSearch, showsInstrumentIdentifiers, placeholders, manualPanelTitle, manualFieldPlan (mode/quantity/price/amount rules), canRepeatMonthly, submittedQuantity/Price | **Partial** — ManualForms/ManualValidation; field-plan contract not mirrored |
| `monthly.ts` | nextMonthly (month-end clamp), MAX_REPEATS, monthOf, monthlyDates | **Partial** — monthlyDates in HealthDepth/state; cap/clamp parity unverified |
| `overview.ts` | PERIODS, OverviewNavigate, fmtCompactInr, truncLabel, eventTypePillClass, chartSwatches | **Partial** — periods/compact in Summary; pill classes/swatches are Passbook palette |
| `overviewCharts.ts` (240L) | buildHeroChartOption (TWR/wealth), buildSectorBarOption, buildMonthlyCashflowOption | **Partial** — chart building inside ValueChart/SummaryRails (§8.2) |
| `pan.ts` (204L) | PAN_PATTERN, setKnownPans, maskPan, maskPanText (mask PANs in free text/filenames any spelling), panById, panOptionLabel, accountNameWithOwner, splitPanFromSearch/Hash | **Partial** — masking in privacy/sanitize; free-text/filename masking + URL splitting not mirrored |
| `privacy.ts` | maskInrText (₹/$/ISO amounts in free text), screenText (PAN always, amounts in privacy) | **Partial** — amounts hidden at figure level; free-text amount masking not a shared helper |
| `quality.ts` (70L) | QualityLike, maskQualityText, qualityExplanation, qualityBrief (left-out vs counted-unverified lines), qualityBadgeAriaLabel, hasQualityBadge | **Partial** — quality reasons/labels exist; brief/explanation wording contract absent (§7.6) |
| `recipeStatus.ts` | recipeStatusLabel/Tone | **Partial** — recipe status in BrokerParsers; label/tone not shared UI |
| `saveKey.ts` | makeSaveKey — one random idempotency key per open form | **Partial** — idempotency in ledger/import; per-form save key absent |
| `settingsTabs.ts` | SettingsSubTab, DEFAULT_SETTINGS_TAB, parseSettingsSubTab | **Missing** — Settings is one scrolling screen + Privacy/Licences routes, no sub-tabs |
| `signInLink.ts` | signInCode, signInWithCode | **Missing (web-only)** |
| `sourceLabels.ts` | sourceKindLabel, STATEMENT_FILE_ACCEPT, CDSL tilde/CSV source kinds | **Partial** — source kinds in ingest; accept-filter/labels not shared |
| `tax.ts` (113L) | formatSectionRef, plainBucket, rowEvidence/evidenceLabel, EMPLOYER_VALUE_LABEL/HELP, costSourceLabel, lowerOrUpper, fmtCompactInrAxis, plainTaxNote, unitsLabel | **Partial** — tax wording in TaxScreen/core; evidence/plain-note helpers absent |
| `units.ts` | formatUnits (Indian grouping), unitsText ("1 unit"/"150 units"), groupDigits | **Partial** — quantityText in Formatting; unit-word contract unverified |
| `unmatched.ts` | unmatchedDisposalNoun (sale/transfer/disposal), badge label, section title, unit verb | **Partial** — unmatched sales in data-health/import; wording helpers absent |
| `url.ts` (55L) | normalizeSpaPathname, buildSameOriginUrl (hostile-path hardening) | **Missing (web-only)** |
| `webauthn.ts` (94L) | prepareCreation/RequestOptions, serializeAttestation/AssertionCredential | **Missing (web-only)** — biometric app lock instead |

---

## 12. In-scope tests (34 files)

Web: charts/LedgerChart; common CommandPalette, LedgerTable, LongText,
PageLoadError, QualityBadge; money/Money; shell/RightPanel; hooks
useAllEvents, useFocusTrap, useHoldingsEvents, useInboxImport (+recipes),
useLedgerData; lib api, corporateAction, cron, dataHealth, duplicateEvent,
eventEdit, holdingsPanel, holdingsTotals, istDate, keyboard, manualAccounts,
manualEntry, overview, overviewCharts, pan, privacy, quality, sourceLabels,
uiHelpers, url; theme/store. No tests inside `systems/**` or
`components/ui/*` (gallery + kit mapping are the check). Homefolio test
coverage of shell/theme/charts/primitives was not inventoried here beyond
noting ChartScrub is pure logic; treat test parity as **Partial/unproven**
for D surfaces.

## 13. Frontend root static text

`index.html`: title "Chavanni — Family Portfolio & Tax Workbench",
theme-color #f3ead8 (Passbook light surface), favicon.svg, viewport.
`design-system.html`: "Chavanni design system" (§4). `theme-boot.plugin.ts`:
pre-paint theme script injection, hashed asset in build (CSP: no inline
scripts), inline in dev. Homefolio: app label/icon/splash + theme-mode
applied before composition — **Partial** (brand/title differ by product
name; no pre-paint flash equivalent needed beyond window background).

---

## Appendix A — File-by-file status (237 non-test files)

Status per file = the file's surface as a whole (§§1–11 give the detail).
`P` Present, `Pa` Partial, `M` Missing.


### Shell / app (5)

- `App.tsx` — Pa
- `main.tsx` — Pa
- `components/shell/AppShell.tsx` — Pa
- `components/shell/RightPanel.tsx` — M
- `components/shell/SessionEnded.tsx` — M

### components/common (14)

- `components/common/BrandMark.tsx` — Pa
- `components/common/CommandPalette.tsx` — Pa
- `components/common/EmptyState.tsx` — P
- `components/common/EnterRateButton.tsx` — M
- `components/common/InfoTip.tsx` — Pa
- `components/common/LedgerTable.tsx` — Pa
- `components/common/LongText.tsx` — M
- `components/common/PageLoadError.tsx` — Pa
- `components/common/PanText.tsx` — Pa
- `components/common/QualityBadge.tsx` — Pa
- `components/common/RecoveryKeyNotice.tsx` — M
- `components/common/ResultMessage.tsx` — Pa
- `components/common/ShortfallNotice.tsx` — Pa
- `components/common/ThemePicker.tsx` — Pa

### components/ui (16)

- `components/ui/Badge.tsx` — Pa
- `components/ui/Button.tsx` — Pa
- `components/ui/Callout.tsx` — Pa
- `components/ui/Card.tsx` — Pa
- `components/ui/Field.tsx` — Pa
- `components/ui/Overlay.tsx` — Pa
- `components/ui/SegmentedControl.tsx` — Pa
- `components/ui/Select.tsx` — Pa
- `components/ui/Spinner.tsx` — Pa
- `components/ui/Switch.tsx` — Pa
- `components/ui/Tabs.tsx` — Pa
- `components/ui/cx.ts` — M
- `components/ui/icons.tsx` — Pa
- `components/ui/index.ts` — M
- `components/ui/lucide.ts` — Pa
- `components/ui/themed.tsx` — M

### components/money (1)

- `components/money/Money.tsx` — Pa

### charts (4)

- `charts/LedgerChart.tsx` — Pa
- `charts/dateAxis.ts` — Pa
- `charts/echartsLoader.ts` — M
- `charts/theme.ts` — Pa

### theme (4)

- `theme/boot.js` — Pa
- `theme/fonts.ts` — Pa
- `theme/store.ts` — Pa
- `theme/themes.ts` — Pa

### styles (10)

- `styles/names.css` — Pa
- `styles/reset.css` — Pa
- `styles/theme.css` — Pa
- `styles/themes/contrast.css` — M
- `styles/themes/glaze.css` — M
- `styles/themes/graphite.css` — M
- `styles/themes/lime.css` — M
- `styles/themes/passbook.css` — P
- `styles/themes/quartz.css` — M
- `styles/themes/sodium.css` — M

### hooks (8)

- `hooks/useAllEvents.ts` — Pa
- `hooks/useAuthStatus.ts` — M
- `hooks/useFocusTrap.ts` — M
- `hooks/useHoldingDetail.ts` — Pa
- `hooks/useHoldingsEvents.tsx` — Pa
- `hooks/useInboxImport.ts` — Pa
- `hooks/useLedgerData.ts` — Pa
- `hooks/useMediaQuery.ts` — Pa

### lib (33)

- `lib/api.ts` — M
- `lib/buckets.ts` — P
- `lib/corporateAction.ts` — Pa
- `lib/cron.ts` — M
- `lib/dataHealth.ts` — Pa
- `lib/download.ts` — Pa
- `lib/duplicateEvent.ts` — Pa
- `lib/eventEdit.ts` — Pa
- `lib/holdingsPanel.ts` — Pa
- `lib/holdingsTotals.ts` — Pa
- `lib/inbox.ts` — Pa
- `lib/indianFormat.ts` — Pa
- `lib/istDate.ts` — Pa
- `lib/keyboard.ts` — M
- `lib/labels.ts` — Pa
- `lib/manualAccounts.ts` — Pa
- `lib/manualEntry.ts` — Pa
- `lib/monthly.ts` — Pa
- `lib/overview.ts` — Pa
- `lib/overviewCharts.ts` — Pa
- `lib/pan.ts` — Pa
- `lib/privacy.ts` — Pa
- `lib/quality.ts` — Pa
- `lib/recipeStatus.ts` — Pa
- `lib/saveKey.ts` — Pa
- `lib/settingsTabs.ts` — M
- `lib/signInLink.ts` — M
- `lib/sourceLabels.ts` — Pa
- `lib/tax.ts` — Pa
- `lib/units.ts` — Pa
- `lib/unmatched.ts` — Pa
- `lib/url.ts` — M
- `lib/webauthn.ts` — M

### design-system (2)

- `design-system/Gallery.tsx` — M
- `design-system/main.tsx` — M

### systems (root) (5)

- `systems/LICENSE` — M
- `systems/env.d.ts` — M
- `systems/index.ts` — M
- `systems/kit.tsx` — M
- `systems/reset.css` — M

### systems/glaze (32)

- `systems/glaze/app.css` — M
- `systems/glaze/base.css` — M
- `systems/glaze/icon.tsx` — M
- `systems/glaze/icons.tsx` — M
- `systems/glaze/kit.tsx` — M
- `systems/glaze/lib/children.ts` — M
- `systems/glaze/lib/overlay.ts` — M
- `systems/glaze/lib/portal.ts` — M
- `systems/glaze/lib/utils.ts` — M
- `systems/glaze/styles.css` — M
- `systems/glaze/tokens.css` — M
- `systems/glaze/ui/alert.tsx` — M
- `systems/glaze/ui/badge.tsx` — M
- `systems/glaze/ui/button.tsx` — M
- `systems/glaze/ui/card.tsx` — M
- `systems/glaze/ui/checkbox.tsx` — M
- `systems/glaze/ui/copy-button.tsx` — M
- `systems/glaze/ui/dialog.tsx` — M
- `systems/glaze/ui/dropdown-menu.tsx` — M
- `systems/glaze/ui/field.tsx` — M
- `systems/glaze/ui/input.tsx` — M
- `systems/glaze/ui/kbd.tsx` — M
- `systems/glaze/ui/panel.tsx` — M
- `systems/glaze/ui/popover.tsx` — M
- `systems/glaze/ui/segmented-control.tsx` — M
- `systems/glaze/ui/select.tsx` — M
- `systems/glaze/ui/skeleton.tsx` — M
- `systems/glaze/ui/status.tsx` — M
- `systems/glaze/ui/switch.tsx` — M
- `systems/glaze/ui/tabs.tsx` — M
- `systems/glaze/ui/textarea.tsx` — M
- `systems/glaze/ui/tooltip.tsx` — M

### systems/lime (30)

- `systems/lime/app.css` — M
- `systems/lime/base.css` — M
- `systems/lime/icon.tsx` — M
- `systems/lime/icons.tsx` — M
- `systems/lime/kit.tsx` — M
- `systems/lime/lib/popup.ts` — M
- `systems/lime/lib/portal.tsx` — M
- `systems/lime/lib/utils.ts` — M
- `systems/lime/styles.css` — M
- `systems/lime/tokens.css` — M
- `systems/lime/ui/alert-dialog.tsx` — M
- `systems/lime/ui/badge.tsx` — M
- `systems/lime/ui/button.tsx` — M
- `systems/lime/ui/card.tsx` — M
- `systems/lime/ui/checkbox.tsx` — M
- `systems/lime/ui/dialog.tsx` — M
- `systems/lime/ui/dropdown-menu.tsx` — M
- `systems/lime/ui/field.tsx` — M
- `systems/lime/ui/input.tsx` — M
- `systems/lime/ui/list.tsx` — M
- `systems/lime/ui/popover.tsx` — M
- `systems/lime/ui/progress.tsx` — M
- `systems/lime/ui/segmented.tsx` — M
- `systems/lime/ui/select.tsx` — M
- `systems/lime/ui/skeleton.tsx` — M
- `systems/lime/ui/status.tsx` — M
- `systems/lime/ui/switch.tsx` — M
- `systems/lime/ui/tabs.tsx` — M
- `systems/lime/ui/textarea.tsx` — M
- `systems/lime/ui/tooltip.tsx` — M

### systems/quartz (42)

- `systems/quartz/app.css` — M
- `systems/quartz/base.css` — M
- `systems/quartz/icon.tsx` — M
- `systems/quartz/icons.tsx` — M
- `systems/quartz/kit.tsx` — M
- `systems/quartz/lib/children.ts` — M
- `systems/quartz/lib/css-var.ts` — M
- `systems/quartz/lib/format.ts` — M
- `systems/quartz/lib/kind.ts` — M
- `systems/quartz/lib/overlay.ts` — M
- `systems/quartz/lib/portal.ts` — M
- `systems/quartz/lib/utils.ts` — M
- `systems/quartz/styles.css` — M
- `systems/quartz/tokens.css` — M
- `systems/quartz/ui/alert.tsx` — M
- `systems/quartz/ui/badge.tsx` — M
- `systems/quartz/ui/button.tsx` — M
- `systems/quartz/ui/card.tsx` — M
- `systems/quartz/ui/checkbox.tsx` — M
- `systems/quartz/ui/copy-button.tsx` — M
- `systems/quartz/ui/dialog.tsx` — M
- `systems/quartz/ui/dropdown-menu.tsx` — M
- `systems/quartz/ui/field.tsx` — M
- `systems/quartz/ui/input/copy.tsx` — M
- `systems/quartz/ui/input/number.tsx` — M
- `systems/quartz/ui/input/otp.tsx` — M
- `systems/quartz/ui/input/parts.tsx` — M
- `systems/quartz/ui/input/password.tsx` — M
- `systems/quartz/ui/input/search.tsx` — M
- `systems/quartz/ui/input/secret.tsx` — M
- `systems/quartz/ui/input.tsx` — M
- `systems/quartz/ui/kbd.tsx` — M
- `systems/quartz/ui/panel.tsx` — M
- `systems/quartz/ui/popover.tsx` — M
- `systems/quartz/ui/segmented-control.tsx` — M
- `systems/quartz/ui/select.tsx` — M
- `systems/quartz/ui/skeleton.tsx` — M
- `systems/quartz/ui/status.tsx` — M
- `systems/quartz/ui/switch.tsx` — M
- `systems/quartz/ui/tabs.tsx` — M
- `systems/quartz/ui/textarea.tsx` — M
- `systems/quartz/ui/tooltip.tsx` — M

### systems/sodium (31)

- `systems/sodium/app.css` — M
- `systems/sodium/base.css` — M
- `systems/sodium/icon.tsx` — M
- `systems/sodium/icons.tsx` — M
- `systems/sodium/kit.tsx` — M
- `systems/sodium/lib/overlay.ts` — M
- `systems/sodium/lib/portal.ts` — M
- `systems/sodium/lib/utils.ts` — M
- `systems/sodium/styles.css` — M
- `systems/sodium/tokens.css` — M
- `systems/sodium/ui/alert.tsx` — M
- `systems/sodium/ui/button.tsx` — M
- `systems/sodium/ui/checkbox.tsx` — M
- `systems/sodium/ui/copy-button.tsx` — M
- `systems/sodium/ui/dialog.tsx` — M
- `systems/sodium/ui/dropdown-menu.tsx` — M
- `systems/sodium/ui/field.tsx` — M
- `systems/sodium/ui/frame.tsx` — M
- `systems/sodium/ui/input.tsx` — M
- `systems/sodium/ui/kbd.tsx` — M
- `systems/sodium/ui/popover.tsx` — M
- `systems/sodium/ui/running-mark.tsx` — M
- `systems/sodium/ui/segmented-control.tsx` — M
- `systems/sodium/ui/select.tsx` — M
- `systems/sodium/ui/skeleton.tsx` — M
- `systems/sodium/ui/status.tsx` — M
- `systems/sodium/ui/switch.tsx` — M
- `systems/sodium/ui/tabs.tsx` — M
- `systems/sodium/ui/tag.tsx` — M
- `systems/sodium/ui/textarea.tsx` — M
- `systems/sodium/ui/tooltip.tsx` — M

**Total: 237 files — Present 3, Partial 68, Missing 166.** The Missing count is dominated by the 140 vendored-system files and 6 theme files; excluding `systems/**`, the shared surface is 97 files with 26 Missing.
