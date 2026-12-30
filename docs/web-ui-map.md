# Chavanni Web UI Map — Homefolio Parity Checklist

> Keshav's direction: Homefolio UI **exactly like the web**, with **all client features**.
> This is the feature-by-feature checklist to build and verify against. Every item is
> unchecked until it exists in Homefolio *and* has been compared screen-by-screen with web.

## Scope & method (read first)

- **Source audited (static plain-text only):** `~/workspace/analysis/chavanni/frontend/src`
  — 435 files: `App.tsx`, `pages/` (9 screens), `components/` (shell, overview, holdings,
  inbox, tax, overlap, settings, nps, common, money, ui, datahealth), `charts/`,
  `design-system/`, `styles/` + `styles/themes/` (7 themes), `systems/` (4 alternate
  component kits), `theme/`, `hooks/`, `lib/`.
- **Not done:** Chavanni was not run/built; `~/workspace/chavanni-run` (personal data) was
  not read. No screenshots — layout below is from JSX + Tailwind classes + CSS tokens.
- **Evidence:** file paths below are relative to `frontend/src/` unless stated. Line-level
  detail lives in those files; this map names the file that owns each behaviour.
- **"Exactly like web" on Android means:** same information hierarchy, same labels, same
  order of sections/cards/tables, same filters/search/sort, same actions/dialogs, same
  design tokens (palette/fonts/spacing/radii), same empty/loading/error/privacy/sample
  states. The web's own responsive rules are the spec for phone vs tablet vs wide:
  phone (<768px) = bottom tab bar + card lists; tablet (768–1279px) = 60px icon rail;
  wide (≥1280px) = 188px labelled rail. Do not invent a different mobile IA.
- **Server-shaped features** (passkeys, MCP tokens, WASM plugins, phone webhook, feed
  sync jobs, second-backup folder, sessions): the *UI* is mapped in full below so nothing
  is silently dropped. Each needs an explicit Homefolio decision (on-device equivalent /
  deferred with Keshav's call) — flagged `⚠ decision` where it applies. Never substitute a
  placeholder that looks done.
- **Unknowns rule (web-wide):** missing price/cost/value renders `—` with a reason
  (quality badge / tooltip), never ₹0 or a guess (`components/money/Money.tsx`,
  `components/common/QualityBadge.tsx`, `lib/quality.ts`).

---

## 1. App shell, navigation, global state

Evidence: `App.tsx` (2051L, routing/state/dialogs), `components/shell/AppShell.tsx`,
`components/shell/RightPanel.tsx`, `components/shell/SessionEnded.tsx`,
`components/common/CommandPalette.tsx`, `lib/buckets.ts`, `lib/keyboard.ts`.

### 1.1 Destinations (8, exact labels/order/icons)

Nav groups in rail (`AppShell.tsx` `NAV_GROUPS`); flat order is numbered `01`–`08` at xl:

- [ ] **Portfolio:** Summary (`overview`, LayoutDashboard) · Holdings (`holdings`, Layers)
      · Quality (`health`, Activity) · Look-through (`overlap`, PieChart; short "Look")
- [ ] **Operations:** Inbox (`inbox`, Inbox) · Reconcile (`reconcile`, ArrowLeftRight)
- [ ] **Tax & System:** Tax (`tax`, FileSpreadsheet) · Settings (`settings`, Settings)
- [ ] Note the page *titles* differ from nav labels in places: Overview→"Summary",
  DataHealth→"Quality", OverlapRisk→"Look-through". Keep both exactly.
- [ ] Deep links / restore state: tab + sub-tab + instrument + PAN scope + settings
  sub-tab/account/instrument/FX-date + inbox job survive reload/back (`App.tsx` URL-hash
  sync; PAN never in URL — opaque `pan_id` only). Android equivalent: saved-state /
  deep-link restore with same granularity, PAN masked everywhere.

### 1.2 Left rail (≥768px)

- [ ] 60px icon-only rail at md, 188px at xl; sticky full-height, `bg-rail`, right rule
      (`border-rule`). Header height = `--spacing-header` = 52px (`13×4px`, `styles/names.css`).
- [ ] Rail header: BrandMark 30px + (xl only) "Chavanni" serif-display 20px semibold +
      "WEALTH PASSBOOK" eyebrow (label font, 2xs, caps, tracking-caps, muted).
- [ ] Nav item: index `01` mono 2xs (xl) / icon 16px (<xl) / label serif-display 14px (xl);
      active = ink + semibold + 2px `bg-indicator` bar at left (inset 6px top/bottom);
      inactive = ink-muted, hover ink. `aria-current="page"`.
- [ ] Nav badges: count right-aligned mono 2xs (xl) or 15px pill on icon (<xl), `99+` cap;
      warning tone vs accent/info tone; sr-only "N items need attention".
      Badge sources (`App.tsx` `navBadges`): Inbox = pending-review + other active alerts
      (else stale-chip count), Reconcile = mismatch count, Quality = attention count.
- [ ] Rail footer (xl only): "Quick jump ⌘K" small button + Keyboard-shortcuts icon button;
      below, mono 2xs muted "Saved locally".

### 1.3 Top bar (sticky, all widths)

- [ ] Height 52px, `bg-surface`, bottom `border-rule-strong`, px 12px (sm: 24px).
- [ ] Left, scope tabs only (Summary/Holdings/Quality/Tax/Reconcile/Look-through):
      "SCOPE" eyebrow (lg+), PAN scope Select (plain/underlined appearance):
      "Family (All PANs)" + one option per PAN (masked label via `lib/pan.ts`);
      asset-type SegmentedControl (lg+ in bar; <lg in a second strip under the bar,
      horizontally scrollable): **All · MFs · Stocks · ETFs · NPS · Fixed/Gold**
      (`lib/buckets.ts`). Changing scope closes any open holding panel.
- [ ] Left, non-scope tabs (Inbox/Settings): page name 13px semibold + "· Household-wide"
      muted (sm+). Mobile: BrandMark 24px at far left.
- [ ] Right: loading Badge (spinning RefreshCw + "Updating…", accent, aria-live) +
      2px pulsing indicator line under bar; Search ghost button ("Search… ⌘K", collapses
      to icon); Privacy toggle button (Eye/EyeOff, "Privacy"/"Masked", `aria-pressed`,
      shortcut P); Theme menu button; Sign-out icon button.
- [ ] Sample-data strip (when active): highlight-soft band, "SAMPLE DATA" eyebrow +
      "Made-up numbers. Your ledger is unchanged; feeds do not run." + **Leave** button.
- [ ] Update strip (when newer build): "Chavanni was updated. Reload to use the new
      version." + **Reload**. ⚠ decision: Android equivalent = update-available banner.

### 1.4 Mobile bottom nav (<768px)

- [ ] Fixed 56px bar, `bg-surface-raised`, top rule-strong; 5 primary tabs
      (Summary, Holdings, Quality, Tax, Inbox) icon 16px + 12px label, active = accent +
      semibold; badge pill top-right (warning/accent filled, 99+ cap).
- [ ] **More** (MoreHorizontal) opens 192px popup menu above bar: Reconcile,
      Look-through, Settings (icon+label rows, active = accent-soft/accent semibold);
      Esc/outside-press closes, focus management.
- [ ] Main content: `p-4 sm:p-6`, bottom padding 96px mobile / 32px md+, max-width 1600px.

### 1.5 Right panel (detail / manual entry / review request)

Evidence: `components/shell/RightPanel.tsx`.

- [ ] Slide-over from right below top bar; on wide screens it *pushes* content
      (non-modal), on narrow it overlays with scrim (`bg-scrim`, z-scrim 30 / panel 40).
- [ ] Header: title 16px semibold (truncate) + subtitle mono-code muted + Esc kbd hint +
      Close icon button; body scrolls; sticky footer actions where the form defines them.
- [ ] Unsaved-typing guard: closing with typed text asks "Close without saving? /
      What you typed will be lost." [Keep editing] [Discard]. Back/Esc/nav-away all route
      through the same guard (`leavePanel`).
- [ ] Focus trap, Esc closes topmost layer only, focus returns to the row that opened it.
- [ ] Used by: Holding detail, Add/Duplicate manual transaction, Inbox review request
      pane, page-load error in panel context.

### 1.6 Command palette & keyboard

Evidence: `components/common/CommandPalette.tsx`, `App.tsx` key handler, `lib/keyboard.ts`.

- [ ] ⌘/Ctrl+K palette (dialog, top-offset, search input "Jump to a screen, holding, PAN
      scope, or action…"): grouped results — 8 screens (with `g x` shortcut hints),
      actions (Add manual transaction or asset; Sync feeds; Enable/Disable privacy
      masking), Theme: <each of 7>, Light-or-dark: System/Light/Dark, PAN scopes
      (Family + each PAN), deeper links (Import a statement, To review, Alerts & phone
      webhook, Import history, Settings: General/Family & PANs/Sync & Backups/
      Extensions/Security & Secrets/Connected apps & AI), holdings (by name), catalogue
      instruments. Arrow keys + Enter, active row accent-soft, Esc closes.
- [ ] `?` shortcuts dialog listing: ⌘/Ctrl+K, P privacy, `/` focus table filter,
      ? shortcuts, Esc close, `g o/h/d/t/i/r/l/s` go-to chords (900ms window).
- [ ] Shortcuts inert while typing in input/textarea/select/combobox/listbox/menu.
- [ ] Android: hardware-keyboard support for the same chords where a keyboard exists;
      palette reachable from top-bar Search button regardless.

### 1.7 Global states

- [ ] Boot: "Loading Chavanni…" centred muted; auth unreachable card ("Chavanni could
      not be reached…" + Try again); per-tab loading card with tab-specific label;
      lazy-page load error boundary ("This page could not be loaded" / Try again /
      Reload page) — `components/common/PageLoadError.tsx`.
- [ ] Stale-scope banner: "Showing **<old scope>** — loading **<new scope>**…" spinner,
      old content dimmed/inert at 60% opacity until new scope lands; error keeps last
      good figures + "Could not refresh this page" callout + Try again.
- [ ] Restore banner: success callout "Restored backup: <file>", previous-state location,
      paused tokens/webhook/plugins note, passkey warning + "Open Security & Secrets".
- [ ] Banner error callout (dismissible result messages use `ResultMessage`, sticky below
      top bar). Session-ended: full-screen sign-in overlay over the app (`SessionEnded.tsx`)
      without losing place. ⚠ decision: Android lock-screen equivalent.
- [ ] Privacy mode global: every ₹ amount → `₹ •••••` (mono), PANs masked, plugin cards
      and quality text masked, charts keep shape but mask values; toggle persists only
      for the session on web (state, not storage).

---

## 2. Design system — tokens, type, primitives

Evidence: `styles/theme.css`, `styles/names.css`, `styles/reset.css`,
`styles/themes/*.css`, `theme/themes.ts`, `theme/fonts.ts`, `theme/store.ts`,
`theme/boot.js`, `components/ui/*`, `design-system/Gallery.tsx`, `systems/*`.

### 2.1 Architecture (3 layers — port the layering, not just colours)

- [ ] Layer 1 themes: each theme sets the same `--cv-*` roles for light **and** dark
      (colour, type, corners, labels, lift/shadow). `<html data-look data-theme>` picks.
- [ ] Layer 2 shared scales (`names.css`): spacing/type/leading/stacking/motion identical
      in every theme so layout never moves between themes.
- [ ] Layer 3 role names as classes (`bg-surface`, `text-ink-muted`, `rounded-card`…);
      components never branch on theme. Tailwind's own palette/scales are disabled
      (`reset.css`) — only role names exist. Android: one token object per theme+mode,
      composables read roles only.
- [ ] Theme choice + mode persist per device (`chavanni_look` / `chavanni_theme`),
      applied before first paint (`boot.js`); system mode follows OS; cross-tab sync;
      status-bar colour follows `--cv-surface`. Android: DataStore + no-flash apply.

### 2.2 Shared scales (exact)

- [ ] Spacing grid **4px**, half-steps 2px (`--spacing: 4px`); header 52px.
- [ ] Type scale (px/line-height): 2xs theme-set (10–12)/14 · xs theme-set (11–12)/16 ·
      sm 12/18 · base 13/20 (dense table body) · md 14/22 (page body) · lg 16/24 ·
      xl 20/28 · 2xl 24/32 · 3xl 32/40 · 4xl 40/48 · 5xl 48/56. Body font-size 14px,
      tabular-nums everywhere, antialiased.
- [ ] Tracking: tight −0.025em, snug −0.015em; label tracking scales with theme
      `--cv-label-spread`: wide 0.025em, wider 0.05em, caps 0.08em, label 0.13em (×spread).
- [ ] Leading: none 1, display 1.15, tight 1.25, snug 1.375, normal 1.5, relaxed 1.625.
- [ ] Motion: fast 120ms (hover/press), base 160ms (reveals), slow 220ms (panels);
      ease-out `cubic-bezier(0.2,0.8,0.2,1)`; **numbers never animate**;
      `prefers-reduced-motion` collapses all durations. Presets: colors, press (1px
      nudge), pop (fade+scale 95%), enter (fade+rise), fade, slide, tab underline.
- [ ] Stacking: sticky-cell 2, sticky-head 3, sticky-corner 4, lifted 10, chrome 20,
      scrim 30, panel 40, dialog 50, popover 60, tooltip 70.
- [ ] Focus-visible: `--cv-focus-width` solid `--cv-focus`, offset 2px; forced-colors
      outline on `aria-current`. Scroll padding clears top bar / bottom nav.
- [ ] Eyebrow label (`.cv-eyebrow`): label font, 2xs/14, label-case, tracking-caps,
      ink-muted. Kbd chip: min 20×20px, code font xs, rule-strong border, surface bg,
      radius min(item,4px).
- [ ] Card (`.cv-card`): surface-raised bg, 1px rule border, radius-card, shadow-card,
      border-colour transition fast.

### 2.3 Themes (7 × light/dark — all must exist; picker order exact)

`theme/themes.ts`: default **Passbook**. Exact per-theme token values are in
**Appendix A** (generated from the CSS, light + dark, every `--cv-*` role).

| # | Theme | Picker description | Fonts (text/display/code) | Label case | Radii (control/field/card/box/popup/item/track/badge) | Own component kit? |
|---|---|---|---|---|---|---|
| 1 | Passbook (default) | Paper and ink, serif titles | Inter / Source Serif 4 / IBM Plex Mono (label=code) | UPPER, spread 1 | all 2px (total-rule 3px double) | No — shared UI |
| 2 | Graphite | Plain greys and orange | Geist Variable / =text / Geist Mono Variable | none, 0 | 9999/8/14/10/12/6/8/9999 | No — shared UI |
| 3 | Quartz | Cold greys, blue lines | Mona Sans Variable / =text / Paper Mono Variable | none, 0 | 6/6/10/6/10/4/6/4 | Yes — `systems/quartz` |
| 4 | Glaze | Black and white, glassy | Geist Variable / =text / Geist Mono Variable | none, 0 | 9999/10/11/10/10/6/9/6 | Yes — `systems/glaze` |
| 5 | Lime | Warm, round and bright | Hanken Grotesk Variable / =text / ui-monospace | none, 0 | 9999/12/16/12/16/8/12/9999 | Yes — `systems/lime` |
| 6 | Sodium | Sharp, mono, yellow | Inter / =text / Commit Mono (label+control=code, UPPER) | UPPER, 0.6 | all 0 | Yes — `systems/sodium` |
| 7 | High contrast | Strongest text and edges | Inter / =text / IBM Plex Mono | none, 0; 2xs/xs = 12px; focus 3px; no shadows | 6/6/8/6/8/4/6/4 | No — shared UI |

- [ ] Modes: System / Light / Dark (`MODES`), independent of theme.
- [ ] Self-hosted fonts only, loaded on demand (`theme/fonts.ts`): IBM Plex Mono 400/600,
      Inter 400/600 + Inter Variable opsz, Source Serif 4 400/600, Geist Variable,
      Geist Mono Variable, Hanken Grotesk Variable, Commit Mono 400, Paper Mono
      Variable, Mona Sans Variable (wdth). Geist metric-matched Arial fallback face
      (size-adjust 101.47%) so text doesn't move on load. Android: bundle equivalents,
      same weights; flag any font that cannot be bundled before substituting.
- [ ] Theme picker (`components/common/ThemePicker.tsx`): top-bar Theme menu + full
      picker in Settings→General; each theme = live preview card (mini rail, card,
      primary button, chart lines in that theme's own tokens, light+dark), name +
      description, radio semantics; "Light or dark" segmented System/Light/Dark;
      failed theme download keeps previous theme + "Try again". Preview height 80px,
      card radius, shadow-card.
- [ ] Alternate kits (Quartz/Glaze/Lime/Sodium): those themes swap the *components*
      (button/card/field/dialog/menu/segmented/select/switch/tabs/tooltip/badge/
      callout/checkbox/kbd/popover/skeleton/status + kit-specific extras e.g. Quartz
      OTP/number/password/search/secret inputs, Sodium frame/tag/running-mark, Lime
      list/progress/alert-dialog) while keeping the same props/API (`systems/kit.tsx`,
      `components/ui/themed.tsx`). Layout, labels, order do not change. Android parity =
      same component API, per-theme rendering for those 4 themes; do not ship the 4
      themes with Passbook components and call it exact.
- [ ] Design-system gallery (`design-system/Gallery.tsx`): light-left/dark-right panels
      per theme showing colour roles, type ramp, buttons (variants/sizes/states/icon),
      tabs+segmented, fields, switch/checkbox, badges (soft/outline), callouts,
      overlays (dialog/confirm/popover/tooltip/menu), card. Android: keep an equivalent
      internal gallery screen for visual diffing (not user-facing nav).

### 2.4 UI primitives (`components/ui/` — exact sizes/variants)

- [ ] **Button** (`Button.tsx`): variants primary (primary-finish: fill+finish image+
      edge+button shadow), secondary (button bg, rule-button border, hover button-hover;
      aria-pressed → accent border/text), ghost, ghost-danger, danger (loss fill),
      danger-quiet, link (accent, underline on hover, h-auto px-0). Sizes sm h28 px10
      text-sm · md h32 px12 text-base · lg h40 px16 text-md; gap 6/6/8; radius-control;
      semibold, control-text (font/case/tracking per theme); icon 14px; loading spinner;
      1px press nudge. IconButton: square 28/32/40, ghost default, required label.
- [ ] **Card** (`Card.tsx`): `.cv-card` + padding passed by caller (typically p-4/p-5/p-6);
      `as=section` variant; scrollable-card focus handling.
- [ ] **Field/Input/Textarea** (`Field.tsx`): label text-sm semibold (+ "Optional" muted),
      description text-xs muted, error text-xs error; control: radius-field, rule-control
      border, surface bg, placeholder muted, hover ink-muted border, focus accent border,
      invalid error border, read-only sunken bg; sizes sm h28 px8 text-sm · md h32 px10
      text-base · lg h40 px12 text-md; mono option; leading icon (pl-32) / trailing slot
      (pr-32); textarea min-h 80px.
- [ ] **Select** (`Select.tsx`): boxed (control styling) + plain (underlined, semibold,
      for PAN scope); popup radius-popup, rule-strong border, surface-raised, p-4px,
      shadow-overlay; item min-h32, py6 pl28 pr12, highlighted surface-hover, check icon
      accent at left, optional mono hint line; NativeSelect variant (appearance-none,
      chevron, full-width or auto). Type-ahead jump in dropdowns.
- [ ] **Tabs** (`Tabs.tsx`): underline tabs h36 px12 text-md, muted→ink hover, active ink
      semibold + 2px indicator underline (animated slide); optional mono count;
      horizontally scrollable with edge fade (`.cv-more-sideways`), no scrollbar,
      active tab scrolled into view.
- [ ] **SegmentedControl**: track = surface-track bg, rule border, radius-track, p-2px,
      gap 2px, scrollable w/ fade; segment sm h24 px8 text-sm / md h28 px10 text-base,
      radius-item, muted; pressed = surface-raised + ink semibold + inset ring shadow.
      Optional full-width equal segments.
- [ ] **Badge**: h20 px6, radius-badge, border, icon 12px; tones neutral/accent/gain/loss/
      warning/highlight/error × soft (tint bg + tone text + tone/30–40 border) / outline
      (tone text + tone/60 border); caps variant (label font 2xs tracking-wider), mono
      variant (code xs), code variant.
- [ ] **Callout**: radius-box border, px12 py10, text-base, icon 16px tone-coloured;
      tones info (sunken/rule-strong), warning, error (role=alert), success (gain);
      optional semibold title + muted body + right action slot.
- [ ] **Switch**: track 32×18px pill, rule-control border, surface-track → check fill when
      on; thumb 14px surface-raised + thumb shadow. **Checkbox**: 16px, radius-check
      (min(item,4px)), check fill + check-ink tick/indeterminate dash. Both with
      label text-base + description text-xs muted, disabled 50%.
- [ ] **Overlays** (`Overlay.tsx`): Dialog w min(520px, 100vw−32), top 12vh, max-h 76vh,
      radius-popup, p-20, shadow-overlay, scrim; title text-xl, description text-base
      muted, footer right-aligned gap8; ConfirmDialog w min(440px,…), primary/danger
      confirm, busy state, inline error callout. Popover w288 p-12 text-sm; Tooltip
      ink bg / surface text, text-xs, radius-item, max-w 256; Menu min-w176, item rows
      with icon + danger tone. All: Esc, focus trap, collision padding 8px.
- [ ] **Spinner**: LoaderCircle spin. **Icons** (`ui/icons.tsx` + `lucide.ts`): Lucide set
      (Activity, AlertTriangle/TriangleAlert, Arrow*, BookOpen, Bot, Check, CheckCircle2/
      CircleCheck, Chevron*, CircleAlert, Clock, Copy, Database, Download, ExternalLink,
      Eye/EyeOff, FileSpreadsheet, FileText, HardDrive, HelpCircle, Inbox, Info, KeyRound,
      Keyboard, Layers, LayoutDashboard, LoaderCircle, Lock, LogOut, Minus,
      MoreHorizontal, Network, Palette, Pause, Pencil, PieChart, Play, Plus, Puzzle,
      RefreshCw, RotateCcw, Search, Settings, Shield/ShieldCheck, Sliders, Sparkles,
      SunMoon, Trash2, TrendingDown/Up, Undo2, Upload, Users, X) — theme kits may redraw
      icons (`systems/*/icons.tsx`); default stroke/size per call site (mostly 14–16px).
- [ ] **BrandMark** (`common/BrandMark.tsx`): seal disc (fill-seal, seal-ring stroke,
      seal-ink glyph, serif). **EmptyState**: card p-20/24, serif-display text-xl title,
      text-base muted body max-w-2xl, action row. **LongText**: 3-line clamp +
      Show all/less. **PanText**: mono masked PAN + eye reveal/hide toggle.
      **ResultMessage**: sticky-below-top-bar callout + Dismiss. **ShortfallNotice**:
      warning + [Cancel] [Record anyway] with shortfall list. **RecoveryKeyNotice**:
      gain-soft box, mono key select-all, Copy + saved-checkbox flow. **EnterRateButton**,
      **InfoTip** (see §3.3), **QualityBadge** (see §3.2), **ThemePicker** (see §2.3).

### 2.5 Ledger table (the one table pattern everywhere)

Evidence: `components/common/LedgerTable.tsx`, `styles/theme.css` `.cv-ledger-table`.

- [ ] Card wrapper, horizontal scroll (focusable, aria "Scrollable table"); header sticky
      top, sunken bg, label font 2xs caps tracking-caps muted, px12 py8, bottom
      rule-strong, nowrap; first column sticky-left (raised bg, inset right rule;
      corner z above header). Numeric columns right-aligned; sort arrow precedes numeric
      headings so heading stays over figures.
- [ ] Rows h40px, px12 py8, bottom rule, hover surface-hover; selected row accent-soft +
      inset 3px indicator bar; expanded row sunken, cell sticky-left width
      min(100%, 100vw−40px), padding 12/16. Footer: semibold, sunken, top rule-strong +
      theme total-rule (e.g. double rule in Passbook). Compact variant: header px8 py6,
      rows h32 px8 py4.
- [ ] Toolbar: search/filter input (max-w 320px desktop, full mobile) with Search icon,
      clear (×) button when filled else `/` kbd hint; caller toolbar slot; row count
      "N rows" / "Showing X of Y" muted text-sm.
- [ ] Sort: click header toggles asc/desc (ArrowUp/Down accent 12px), initial sorting per
      table; filter = global text filter over visible values (+ codes where specified).
- [ ] Row click (where defined): pointer + Enter/Space, focus retained for panel return.
- [ ] Incremental reveal: `rowsAtOnce` — "X of Y rows shown" + [Show N more]; filter/sort/
      totals always over all rows. Empty: centred muted message sticky in viewport.
- [ ] Phone card mode (`renderCards`): same filtered+sorted rows as cards <768px, table
      ≥768px (used by Positions, Reconcile, review lists). Never a different dataset.


---

## 3. Money, quality, explanations, charts

### 3.1 Money & returns (`components/money/Money.tsx`, `lib/indianFormat.ts`, `lib/privacy.ts`)

- [ ] Indian digit grouping (en-IN); compact = ₹x.xx L (≥1L) / ₹x.xx Cr (≥1Cr) with exact
      value in tooltip; decimals per call site (default 0); USD `$` + en-US grouping;
      other currencies `CODE ` prefix.
- [ ] Signed mode: `+`/`−` (minus sign U+2212), gain/loss/muted tone, optional ▲/▼ arrow;
      pct suffix ` (+x.x%)`, wrap-to-own-line and fixed-width-in-column variants so
      columns align. Privacy: `₹ •••••` mono, aria "amount hidden", pct still shown.
- [ ] Unknown: `—` muted, title "Price or value unavailable". Never ₹0 for unknown.
- [ ] ReturnBadge: ▲/▼ + signed % 1-decimal + `p.a.` (space reserved in columns),
      gain/loss tone, sub-label "TWR · portfolio" / "XIRR · your money"; missing =
      `—`, or warning "Left out" with reason tooltip when deliberately excluded.

### 3.2 Data-quality badge (`components/common/QualityBadge.tsx`, `lib/quality.ts`)

- [ ] One shared badge beside any figure that is estimated/incomplete/left-out: label
      font 2xs caps tracking-wider, dotted underline, tone by state; exact figures show
      no badge. Click/hover opens explanation: per-reason label + note, counts, affected
      value, "left out of this estimate" vs "counted, but the figure may change",
      and "Open the fix →" deep link where one exists. Privacy masks ₹ in the text.
- [ ] Compact variant for stat cards/tables; aria "Explain <subject>: <label>".

### 3.3 InfoTip glossary (`components/common/InfoTip.tsx`)

- [ ] `?`/info icon button → popover (focus-trapped, Esc, repositioning) with term title
      + plain-words explanation; built-in glossary (net worth incomplete, equity LTCG
      112A, STCG 111A, specified funds 50AA, speculative, other sources, effective
      stocks, exemption order, loss set-off, …) plus per-call-site explanations.
      Same terms/wording in Homefolio — do not paraphrase tax explanations.

### 3.4 Charts (`charts/LedgerChart.tsx`, `charts/theme.ts`, `charts/dateAxis.ts`)

- [ ] Every chart is a Card (p-16) with: title text-base semibold tracking-tight,
      subtitle text-xs muted, header-extra controls (segmented filters), and
      **[Show as table] / [Chart (N)]** toggle — table = compact ledger table,
      max-h 300px scroll, numeric right-aligned, "No data points available for this
      period yet." empty row. This toggle is mandatory on every chart, no exceptions.
- [ ] ECharts SVG renderer, lazy-loaded; theme tokens read live (font, ink, ink-muted,
      rule, chart-main, chart-compare, gain, loss, surface-raised, palette chart-1…10
      [6 theme colours + 4 lighter mixes], area gradient from/to); redraw on theme/mode
      change; resize observer; load failure = "This chart could not be loaded." +
      [Reload page]; empty = centred muted message at chart height; `role=img` +
      aria summary. Numbers/labels never animate in a way that changes values.
- [ ] Date axis: true time scale, min interval 1 day, labels yyyy/MMM/d MMM,
      tooltip heading full day-month; axis labels 10–11px ink-muted, dashed rule split
      lines, tooltip surface-raised/rule border/ink 12px.
- [ ] Chart inventory (title · type · height · controls):
  - [ ] Overview performance (265px): line, Portfolio TWR (main, 2.4px, area gradient)
        vs benchmark dashed compare 1.8px — or Wealth mode: Portfolio Value vs Net
        Invested dashed muted; period segmented **1M 6M 1Y 5Y FY CY ALL**
        (`lib/overview.ts` `PERIODS`), measure segmented "Returns vs Nifty 50" /
        "Wealth Growth (₹)"; subtitle "Period: X · Daily mark-to-market replay";
        table Date/Portfolio Value/Invested/TWR %/Benchmark % (`OverviewPerformanceChart.tsx`,
        `lib/overviewCharts.ts`).
  - [ ] Asset Mix donut (pie, palette order, centre total) + legend rows
        (swatch/label/value/share) — `OverviewAllocation.tsx`.
  - [ ] Top Sector Exposure (200px) + Look-through Sector Exposure (235px): horizontal
        bars, main colour, barMaxWidth 14, radius [0,4,4,0], % label right, sector
        names truncated 20 chars on axis, full name+value in tooltip.
  - [ ] Equity Market Cap Mix / Market Cap Allocation (235px): Large/Mid/Small bars;
        breakdown segmented (sector vs market-cap views) in Overview allocation.
  - [ ] Monthly Cashflows (Last 12M) (236px): stacked bars Inflows gain / Outflows loss
        (negative), barMaxWidth 16, unclear month marked `*`, subtitle net 12M flow.
  - [ ] Monthly Dividend & Interest Cashflow (Apr–Mar) (230px): 4 stacked bar series
        Taxable Dividends / Exempt Dividends / Taxable Interest·SGB / Exempt Interest.
  - [ ] Holding Price/NAV history (170px, in detail panel): line, "Adjusted for splits
        and bonuses" subtitle when adjusted.
- [ ] Inline mini-bars (not ECharts): weight bars, exemption-used bar, coverage bar,
      concentration bar — h4–8px pill track surface-track, fill indicator/warning/gain,
      scaleX motion-slide. Keep exact heights/colours per call site below.

---

## 4. Summary (Overview)

Evidence: `pages/OverviewPage.tsx` + `components/overview/*`. Layout: `space-y-5`;
main column + 264px margin-notes rail at xl (`grid-cols-[minmax(0,1fr)_264px] gap-28`),
single column below. Section order is fixed:

1. UpdateNotice (if any) → 2. Hero → 3. Freshness strip → 4. Performance chart →
5. Allocation → 6. Plugin cards → 7. Top holdings + Monthly cashflows →
8. Movers → 9. Allocation table → 10. Recent activity → (rail) Margin notes.

- [ ] **Empty states first:** zero holdings+events → Onboarding (fresh install) or
      SectionEmpty (bucket/PAN/sample scope empty) + plugin cards; see below.
- [ ] **UpdateNotice** (`UpdateNotice.tsx`): dismissible/snoozable ("Later", re-ask
      interval) update card with per-install-type steps (Mac app / desktop app / CLI /
      Docker command blocks with copy), "What's new", "Full guide", reassurance
      "Your data stays. Chavanni saves a backup before it changes anything."
      ⚠ decision: Android store/update equivalent wording.
- [ ] **Hero** (`OverviewHero.tsx`): top rule 2px ink, py-16; left: "NET WORTH" eyebrow
      (+ quality badge + "Fix in Quality →" when incomplete), serif-display figure
      text-5xl (text-4xl phone) tracking-tight leading-none, day change signed money +
      pct (gain/loss), "as of" date, sync state + [Sync feeds] (disabled in sample:
      "Feeds are off with sample data"); right/below: stat row divided by rules —
      Invested Capital (cost basis across active lots), Unrealized P&L signed+pct
      ("Above/Below cost"), Portfolio TWR, Your Money (XIRR), each with InfoTip;
      benchmark note ("No return in this period to compare with Nifty 50" /
      "Sync feeds for Nifty 50"); bonus-stripping cost note where applicable.
- [ ] **Freshness strip** (`OverviewFreshness.tsx`): bordered top/bottom strip, eyebrow +
      chips per feed/source (dot gain/warning, label, age), stale chips warning +
      semibold, click → Quality/Inbox fix; expandable detail.
- [ ] **Performance chart:** §3.4. Period selection persists across scope changes.
- [ ] **Allocation** (`OverviewAllocation.tsx`): two-card row (lg 2-col): Asset Mix
      donut + table toggle (Category/Value/Share/Total) and Equity breakdown card with
      segmented breakdown switch (Top Sectors ↔ Equity Market Cap Mix), sector bar
      chart / market-cap view, legend rows with swatches; empty states ("No equity
      holdings in this scope.", prices-not-synced + [Sync feeds], sample-data note);
      chart-load error + [Reload page].
- [ ] **Plugin cards** (`OverviewPluginCards.tsx`): grid sm 3-col of extension cards —
      title, generated-at, stale/out-of-date/updating badges, unverified warning
      ("Unverified plugin content hidden in privacy mode."), stat blocks, bars,
      detail rows; privacy hides figures/details. ⚠ decision: plugin system on Android.
- [ ] **Top Holdings by Weight** (`OverviewTopHoldings.tsx`): card + compact table
      Holding/Weight (bar+%})/Value/P&L %; "Click any row to inspect lots &
      transactions", [All →] to Holdings; row click opens holding detail panel;
      beside it Monthly Cashflows chart (lg 2-col).
- [ ] **Movers** (`OverviewMovers.tsx`): md 2-col cards Top Gainers / Losers·Laggards,
      divided rows (name, value, signed gain/pct), row click → holding; footer links
      "All holdings →", "Tax harvesting →", "Overlap & risk →"; empty lines
      ("No priced holdings with gains yet.", "No holding is below its cost") +
      left-out gaps note when quality excludes holdings.
- [ ] **Allocation table** (`OverviewAllocationTable.tsx`): "Asset allocation summary"
      ledger table Bucket (swatch+label)/Invested/Current value/Weight/Unrealized gain,
      Total footer; Invested column hidden <md.
- [ ] **Recent activity** (`OverviewRecentActivity.tsx`): "Recent activity" +
      [Open full ledger →]; table Date/Type (tone pill: buy/switch-in/opening/SGB/RSU
      gain-soft, sell/switch-out/redemption loss-soft, dividend/interest
      highlight-soft)/Instrument/Account/Units/Amount; phone = divided list rows;
      row click → holding/event.
- [ ] **Margin notes rail** (`OverviewMarginNotes.tsx`): sticky below top bar,
      "WORTH KNOWING" eyebrow, serif text-lg heading, notes with severity dot
      (warning/indicator), title+body+link, [Snooze 14d] / dismiss per note;
      empty "Nothing needs attention in this scope." Restore via Settings→General.
- [ ] **Onboarding** (`OverviewOnboarding.tsx`, fresh/empty): serif text-3xl
      "Start with your statements, or explore sample data", local-ledger explanation,
      recommended-first-step card (KFintech CAS / MFCentral links, Detailed vs Summary
      statement guidance), [Import statements] primary, [Add a holding manually],
      sample-data card ("Try imports, edits, exports and backups safely." +
      [Explore with sample data]), second-backup-folder prompt card
      [Set up backup folder]. Max-w-5xl, p-32 card, lg 2-col option grid.
- [ ] **SectionEmpty** (`OverviewSectionEmpty.tsx`): scope-specific serif text-2xl/3xl
      ("No mutual funds/stocks/ETFs/NPS/fixed-income or gold/holdings in this view
      yet") + contextual actions ([Open NPS in Holdings], [Import CSV in Inbox],
      [Add a holding manually], [Import statements]).

---

## 5. Holdings (+ holding detail, manual entry, NPS)

Evidence: `pages/HoldingsPage.tsx`, `components/holdings/*`, `components/nps/*`,
`hooks/useHoldingsEvents.tsx`, `hooks/useAllEvents.ts`, `lib/manualEntry.ts`,
`lib/eventEdit.ts`, `lib/holdingsPanel.ts`, `lib/holdingsTotals.ts`.

### 5.1 Page header & tabs

- [ ] `space-y-4`; sr-only h1 "Holdings"; header row wrap: Tabs left —
      **Positions (N) · Open lots (N) · Ledger events (N)**; actions right:
      [＋ Add transaction / asset] primary, [⬆ Import CAS / Excel],
      [⬇ Full ledger archive] (ledger.zip; title explains contents),
      [⬇ Export CSV] (scoped to PAN; sample filenames prefixed `chavanni_sample_`).
      Android: same 4 actions (share/save-file equivalents), same labels.
- [ ] Notice/action success + error callouts; delete-shortfall confirmation
      (ShortfallNotice, [Delete anyway]) for single + bulk deletes.
- [ ] NPS panel placement rule: before positions if scope already has NPS (or NPS
      bucket), after positions otherwise; only in All/NPS buckets; place doesn't jump
      while adding first contribution.

### 5.2 Positions tab (`HoldingsPositionsTab.tsx`)

- [ ] Summary strip: Positions count, Invested, Current Value, Unrealized P&L
      (signed+pct) as stat cards/labels; quality badges where totals are incomplete.
- [ ] Filter segmented "Show holdings": **All · In profit · In loss · Regular plans**
      (persisted across tab visits); LedgerTable search filter + row count.
- [ ] Table columns: Holding (name + ISIN/ticker/FD-reference/kind mono subline +
      badges: Locked, Regular, plan/quality) · Weight (bar + %) · Units · Avg cost ·
      Price/NAV (+date/source) · Invested · Market value · Unrealized P&L (money+pct
      in-column) · XIRR. Sortable numeric columns; selected row highlighted (open
      panel); row click/Enter opens detail panel; footer totals row.
- [ ] Sold-out instruments section: table Date/Units/Account/Why with [Details →].
- [ ] Unmatched sales surfaced with reason + fix entry points.
- [ ] Phone cards: name/ISIN, value, P&L, weight bar, "Tap for details"; sort Select
      "Sort holdings by": Default order, Weight/Units/Avg cost/Price·NAV/Invested/
      Market value/Unrealized P&L each (high to low) and (low to high).
- [ ] Empty: EmptyState "No holdings yet" + import/add guidance; filtered-empty
      "No holdings match this filter."

### 5.3 Open lots tab (`HoldingsLotsTab.tsx`)

- [ ] LedgerTable search + columns: Acq date · Instrument · Account · Open units ·
      Cost basis · Market value · Term (holding days / ST-LT); unknown cost/date
      cells show reason ("Needs a price and a known cost", "Needs the purchase date",
      "Unknown"); row click → holding detail; empty states as Positions.

### 5.4 Ledger events tab (`HoldingsEventsTab.tsx`, `hooks/useHoldingsEvents.tsx`)

- [ ] Loads all events for scope (progress/retry on failure, "This list may be out of
      date" warning); filter segmented "Show transactions": **All · Buys · Sells ·
      Div & Int · PF / Other**; search filter (matches on-screen words and export codes).
- [ ] Columns: Sel (checkbox) · Date · Event (type pill) · Instrument · Account ·
      Units · Price · Amount · Source · Actions (edit, duplicate, delete).
- [ ] Bulk: [Select all (N)] for filtered rows, selected-count bar, bulk delete with
      confirm; NPS scheme-change delete warns all rows of the change go together;
      success/error callouts ("Deleted transaction #N." etc.).
- [ ] Inline edit form expands under row (see §5.7); delete confirm + shortfall flow.
- [ ] Empty: "No transactions yet" / "No transactions match this filter."

### 5.5 Holding detail panel (`HoldingDetailPanel.tsx` + sub-panels, right panel)

Order top→bottom; subtitle = kind · ISIN/ticker · account/PAN context:

- [ ] **Summary** (`HoldingDetailSummary.tsx`): Market value, Unrealized P&L (+pct),
      Cost basis, XIRR Return stat grid (2-col); units/avg cost/price+date+source,
      day's change (FX-converted note for foreign), quality badges; pending-bonus
      note; [Record transaction for this holding].
- [ ] **Price/NAV history chart** (170px, §3.4) when history exists.
- [ ] **Enter price by hand**: [Enter price by hand] → Price date + Closing price
      (currency) fields, [Set price]/[Save price], [Remove typed price] + cancel;
      "No price stored" state; errors inline.
- [ ] **Classification questions** when unknown: Indian exchange listing
      (Listed in India / Not listed / Reset), Company share vs ETF-or-fund — saved
      answers with error handling; these drive tax/look-through.
- [ ] **31 Jan 2018 FMV** (`Fmv2018Panel.tsx`, equity/MF): value or "Not known",
      source (entered by you / family-wide), [Enter value] form, [Remove]; highlight
      box when missing and needed for 112A.
- [ ] **Tax class** (`TaxClassPanel.tsx`, funds): automatic vs your choice
      (Specified fund s.50AA/s.76 vs Other fund), sale-impact preview split
      "Sold before/from 1 Apr 2025", [Save my choice], [Back to automatic] with
      preview of sales that change; slab-estimate disclaimer.
- [ ] **FD details** (`FixedDepositDetails.tsx`): rate, opening/maturity, reported
      principal, projected maturity value, principal/interest/withdrawals/balance;
      [Edit FD details] form (rate %, maturity, reference), [Record FD transaction].
- [ ] **SGB details** (`SgbDetailsPanel.tsx`): issue/maturity dates, nominal issue
      price/g, coupon % p.a.; source built-in table vs entered by you; edit form.
- [ ] **Open lots** (`HoldingDetailLots.tsx`): compact table Acq/Account/Units/Cost/
      Term; per-lot [Enter cost & date] when missing (`CostEntryForm.tsx`: cost +
      purchase date, either or both, warning box).
- [ ] **Transactions** (`HoldingDetailTransactions.tsx`): compact transactions table
      Date/Type/Qty/Amount/Action (+ quality badge, FX-rate [Enter rate] when missing,
      cover-sale/linked-vest marks, balance snapshots for balance assets); per-row
      Edit / Duplicate / Delete (confirm inline, [Delete anyway] shortfall flow);
      scrollable max-height.
- [ ] **Corporate actions** (`CorporateActions.tsx`): history list (bonus, split/
      consolidation, demerger, merger shares-only, ISIN change) with effect preview
      ("What this will do", units/cost before-after per account), [Add corporate
      action] form: kind select, ex-date, record date (required/optional per kind),
      ratio fields (shares held per bonus / old→new), new ISIN + new company name,
      cost-share % for demerger, allotment date; statement bonus-credit confirm;
      edit/delete with confirm; "Show/Hide earlier versions and deleted actions";
      loading/preview/error states ("Working out the effect…", "Nothing was changed
      or deleted.").
- [ ] **Danger zone** (`HoldingDetailDangerZone.tsx`): loss-soft box,
      "Danger zone · Remove holding", [Remove holding & all transactions] with
      confirm + "Ignore in future CAS / broker imports" checkbox; error state.

### 5.6 Manual add / duplicate panel (`ManualEventPanel.tsx`, `ManualEventFields.tsx`)

Right panel, title "Add manual transaction or asset" / "Duplicate transaction";
subtitle "Adds a dated transaction you can edit or reverse later"; sticky footer
[Cancel] [Save transaction] (variants: "Save as a different share",
"Save in the joint folio", "Saving…").

- [ ] **What are you adding?** asset-kind select: Stock · ETF · Mutual Fund · SGB ·
      EPF · PPF · Fixed Deposit · Custom Asset (+ NPS handled in NPS panel; foreign
      equity via currency). Currency INR (₹) / USD ($) where applicable.
- [ ] **Catalog search** (NSE/AMFI kinds, INR): "Search NSE / AMFI catalog" optional
      field, results dropdown (name, kind · ISIN/ticker) fills instrument details.
- [ ] **Instrument section:** name, ISIN (optional, e.g. INE040A01034), ticker
      (optional); FD: account/receipt reference, annual rate %, maturity.
- [ ] **Owner & account:** Owner PAN select (+ "Enter another PAN…" / "Use saved"),
      account select by name or new ("Account name (optional)", hint
      `e.g. HOME-1; blank uses MANUAL-<last 4 of PAN>`), joint-folio handling.
- [ ] **Transaction details** (fields adapt to kind+event type — `lib/manualEntry.ts`
      field plan): event type (Buy/Sell/Dividend/Interest/Contribution/Opening lot/
      Valuation/RSU vest/ESPP/transfer… as applicable), trade/payment/allotment-vest/
      first date, units, price/NAV, amount (auto qty×price or entered), fees,
      tax date + tax country (foreign), RSU: shares vested, employer ₹ value/share,
      tax at vest, shares withheld vs sold-to-cover (+cover sale date), ESPP employee
      amount; EPF: employee/employer amounts, taxable-account part, opening-balance
      pre-1-Apr-2021 non-taxable note; dividend foreign tax withheld (optional).
- [ ] **Monthly repeat** (balance-asset contribution/interest): "Repeat every month
      until" date, generated date chips (press to leave one out), 10-year cap error
      ("Up to 10 years can be added at once…"), already-recorded dates marked.
- [ ] Validation + shortfall confirm ([Record anyway]), duplicate detection
      (same account/type/kind/name warning), save errors inline; focus starts on
      kind (or date for duplicate); typed-text close guard (§1.5).

### 5.7 Event edit form (`EventEditFields.tsx`, `HoldingEventEditForm.tsx`, `HoldingsEventEditForm.tsx`)

- [ ] Inline expanded form: event type, units, price, fees (optional), amount,
      dates (trade/payment/tax), tax country, RSU/ESPP fields (vested/withheld,
      linked vest select "None (use FIFO)", employer value), EPF employee/employer/
      taxable-part fields; note "Changing the amount here does not mark it as known."
      where applicable; [Cancel] [Save changes]; shortfall [Record anyway]; errors.

### 5.8 NPS (`components/nps/*`, inside Holdings)

- [ ] Panel header "NPS holdings" + [Add or manage NPS] toggle; summary table
      Scheme/Tier (I locked/II)/Units/Cost/NAV/Value/Gain/XIRR + recent activity list;
      "Download NPS NAVs automatically" switch (+ off-state note); terms link.
- [ ] Forms as tabs/segmented "NPS forms": **Add account** (Owner PAN, PRAN 12 chars,
      Tier) · **Contribution** (account, scheme code e.g. SM001003, pension fund
      manager, asset class E/C/G/A, scheme name optional, date, units, NAV, total
      optional, employee/employer/voluntary shares must sum to total) ·
      **Scheme change** (from scheme/account/units leaving/date → to code/manager/
      class/tier/units arriving/name; cost carries) · **Charge** (scheme, units
      cancelled, date, account; "cancels units, no taxable sale") · **Enter NAV**
      (scheme, NAV date, NAV ₹). Each: prerequisites ("Add an NPS account first.",
      "Record a contribution first…"), shortfall confirm, success/error messages.


---

## 6. Inbox (Import · To review · Alerts · History)

Evidence: `pages/InboxPage.tsx`, `components/inbox/*`, `hooks/useInboxImport.ts`,
`lib/inbox.ts`, `components/inbox/reviewGrid.css`. Header: h1 "Inbox" text-xl +
Tabs right: **To review (N) · Alerts (N) · Import · History (N)** (counts only when
>0 for review/alerts). Default tab: review if pending, else alerts if active, else
Import. Stale banner above tabs content (`InboxStaleBanner.tsx`): stale-source chips
with [Sync now] / "Import statement →" actions, sample-mode note. Unfinished import
blocks reload/navigation without warning (typed/work guard).

### 6.1 Import tab (`InboxUploadTab.tsx`, `InboxPreview.tsx`, `InboxPreviewItem.tsx`)

- [ ] Dropzone card (dashed border): "Drop statement files here or click to browse
      (single or multiple)"; selected-file list with per-file status
      (ready/parse error/already imported), remove, [Clear all]; multi-file batch.
- [ ] Options row: "CAS PDF password (if any)" field (hint: leave blank to try saved
      CAS passwords from Settings); "Format override" select: Auto-detect · CAS PDF
      (CAMS/KFintech/MFCentral/NSDL/CDSL) · Zerodha Tradebook CSV · Zerodha Tradebook
      XLSX · CDSL Easi transaction file (tilde-delimited) · CDSL Easi
      Transaction-cum-Holding CSV · E*TRADE Benefit History / Gains & Losses /
      Cash Transactions (XLSX) · Schwab Equity Awards / brokerage history (CSV) ·
      Chavanni Universal CSV.
- [ ] [Download CSV template]; "How to export your statements" guide sections:
      CAMS/KFintech/MFCentral (Detailed CAS PDF), Zerodha Console → Reports →
      Tradebook, Groww/Kuvera/Upstox paths, Any Other Broker, NSDL/CDSL Demat CAS &
      CDSL Easi, E*TRADE Stock Plan (BenefitHistory.xlsx, G&L_Expanded.xlsx,
      Cash_Transactions, ByBenefitType), Charles Schwab, EPF/PPF/NPS via template.
      Keep every path string exact.
- [ ] Flow steps indicator: Select files → Review changes & account owners →
      Add to ledger; [Preview diff] primary action; previewing/committing busy states.
- [ ] **Preview** (per file + batch summary): file verdict (already imported, parse
      error, secondary joint copy skipped), accounts in file, owner assignment
      ("Choose whose file(s) these are": PAN select per account, "PAN for all
      accounts in this file", Other PAN…, reveal/hide PAN, matched existing PAN,
      [Use for all]), confirmations checklist ("Before you can commit:": hand edits/
      deletions will be lost; non-Indian ISIN amounts read as rupees), diff table
      (Date/Type/Instrument/Account/Amount/Reason·Action), holding impact
      before→after units/value/cost (`HoldingImpactList.tsx`), questions needing
      answers (matching shares: Keep both / Save as separate·different share /
      transfer in with/without cost / sale price unknown / transfer out / skip
      variants; depository settlement questions), [Preview again], [Close preview],
      commit button states ("Nothing to commit yet", "Confirm PAN before commit",
      "Confirm rupee amounts first", "Commit changes", "Commit re-read (nothing
      changes)"), commit error + answer-reset handling.
- [ ] **Unknown file guidance** (`UnknownFileGuidance.tsx`): why it failed (locked/
      damaged/not a CAS/rows unreadable), columns found chips, supported formats,
      "Download this instead" guidance, [Match the columns yourself].
- [ ] **Column mapping** (`ColumnMappingPanel.tsx`, dialog/panel): "Match the columns
      yourself"; sheet picker ("Which sheet should I read?"), holdings kind
      (Shares or ETFs / Mutual funds), account name, per-column meaning selects
      (Date, Buy or Sell (type), Buy quantity, Sell quantity, Name, Quantity, Price,
      Amount, Fees or charges (added together), Transaction ID, Folio or account,
      Not used…), amount before/after charges, date order (DMY vs MDY with examples),
      buy/sell determination (sign of quantity / separate columns / all purchases /
      type-column words mapping Buy/Sell/Leave out), order-status column handling
      (Use these rows), instrument matching (catalogue closest matches, enter ISIN,
      save without ISIN / as different share), live preview "First rows as Chavanni
      reads them" table (Date/Type/Name/Quantity/Price/Amount/Fees), "Still needed"
      list, saved-mapping prefill + [Delete saved mapping], [Continue to preview].
- [ ] **Contribute format** (`ContributeRecipeModal.tsx`): [Contribute this format] →
      dialog: Broker or platform, Report name, Where to download it (optional),
      [Generate recipe & sample] → generated recipe TOML + synthetic sample preview
      (mono scroll boxes), [Download recipe (.toml)], [Download sample],
      [Open GitHub contribution form], [Regenerate files]. Local-only generation note.
      ⚠ decision: GitHub hand-off on Android (share sheet equivalent).

### 6.2 To review tab (`InboxReviewTab.tsx`, `ReviewParts.tsx`, `RequestPane.tsx`)

- [ ] Queue list (left/main) + request pane (right panel on wide, stacked on phone;
      `reviewGrid.css` grid): pending items first, resolved below; item rows: kind
      icon, title (operation-aware), source (Found by Chavanni / Transcribed by an
      agent / Inferred from prices), waited-since, status badges (Ready, Changed
      since proposed, Blocked, Skipped, In your holdings, Skipped (changed)),
      owner/PAN, value impact. [Refresh] queue.
- [ ] Empty: "Nothing waiting for review — Files, corporate actions and edits wait
      here until you approve them." Loading card "Loading review queue…";
      load-error card + [Try again].
- [ ] Request detail: title, reason, evidence (file download [Download file],
      statement rows), "What you hold now" vs "What changes" holding-impact list,
      transaction changes table (proposed edits/deletions with tick/untick per row,
      [Untick all changed rows]), totals impact (cost basis, realized gains FY,
      estimated tax), corporate-action/change-set rendering, account-owner
      confirmation (PAN selects), depository settlement questions, matching-share
      choices (Different share / Skip / Replace existing / Keep both), password
      unlock for protected PDFs ("Enter the statement password… (never saved to
      disk)" + [Unlock & preview]), rupee-amount confirmation checkbox, unit-
      shortfall confirm, stale-preview [Refresh preview], out-of-scope PAN warning.
- [ ] Actions: Approve/apply (label per kind), Reject / "Neither / Dismiss",
      Reopen resolved, Undo applied; busy/computing states ("Computing preview…");
      result messages; [Open holding] / [Open this transaction] links;
      "Match columns in Import" hand-off for unmapped files.

### 6.3 Alerts tab (`InboxAlertsTab.tsx`)

- [ ] Header row: state filter segmented "Show alerts": **Active · Snoozed ·
      Dismissed · Resolved · All**; [Run now] (fixed built-in rules, daily + manual);
      loading/empty per state ("No active alerts." / "No <state> alerts.").
- [ ] Alert cards/rows: severity badge (Info/Warning/Action), title/body (₹ masked in
      privacy), scope, age, linked action button (Open Tax/Holdings/Quality/
      To review/Import/Sync & Backups), [Snooze 7d] [Snooze 30d] [Dismiss] /
      [Reopen]; delivery status line (Delivered / blocked by privacy guard / skipped
      below severity / paused after restore / error + [Retry delivery]).
- [ ] **Alert rules** section: rule list with enable switches + parameters per rule
      (min headroom ₹, window start/end MM-DD presets "From 1 March"/"Year-round",
      max import age days, max data age days, max weight %, scope Whole family /
      Per person), save per rule, errors.
- [ ] **Phone webhook** section: enable switch, preset select (Telegram/Discord/
      Slack/Custom), minimum severity select, destination fields per preset
      (Telegram Chat ID + token, URL, auth header name/value, content-type),
      saved-secret clear buttons (Clear saved token/topic/URL/header),
      reconfirm-after-restore flow ("Review webhook…" + resume), [Save webhook],
      [Send test] (save first), sample-mode disabled note.
      ⚠ decision: webhook/network egress vs Homefolio offline promise.

### 6.4 History tab (`InboxHistoryTab.tsx`)

- [ ] Ledger table: Filename · Source · Imported at · Events · Status · Action;
      source labels incl. "Transcribed by an agent"; row detail: decisions made
      ("No other decisions were needed."), hand edits that reversal would lose.
- [ ] Actions per import: [Reverse import] (confirm; warns hand edits lost),
      [Read this file again] (re-read saved file; password prompt for locked PDFs
      "Read with password"; replace flow), dismiss messages; empty state + go to
      Import. Privacy masks filenames/amounts as on web.

---

## 7. Tax

Evidence: `pages/TaxPage.tsx`, `components/tax/*`, `lib/tax.ts`.
Scope: PAN scope applies; family scope shows picker/empty guidance instead of figures.

### 7.1 Header, tabs, downloads

- [ ] Header wrap: h1 changes by tab — "Tax & Schedule 112A" / "Dividends & Interest
      Income" / "Foreign Assets & Tax" (text-xl semibold) + scope pill (PAN label +
      masked PAN with reveal, or "Family Scope") + Financial Year select (w-208,
      "FY 2025-26 (Apr–Mar)" options).
- [ ] Downloads right: [Download tax pack] primary (single PAN; status line under it:
      complete/incomplete in gain/warning tone) + [Export Schedule 112A CSV]
      (gains tabs) or [Export Income CSV] (income tab); download error callout.
      Android: same files via share/save.
- [ ] Tabs: **Realized gains (N)** (family: "Realized gains & 112A") ·
      **Tax harvesting** · **Dividends & Interest (N)** · **Foreign assets**
      (only when foreign holdings exist).
- [ ] Banners: tax-rate labels not verified for FY (warning + note); tax-quality
      brief (warning, per-group left-out/counted lines); foreign-tax residency panel
      on realized/income tabs (`ForeignTax.tsx`: residency question, clear answer,
      other-method comparison, employer-value entry).
- [ ] Family scope: TaxPanPicker card ("Select a Family Member (PAN)", member buttons
      with Primary badge, masked PAN, arrow) and/or empty card (Import statements /
      Add a PAN in Settings actions).

### 7.2 Exemption summary strip (single PAN, gains/harvest tabs)

4 stat cards (sm 2-col, lg 4-col, p-16): label caps + InfoTip, text-xl figure +
quality badge, sub-line, progress bar where shown:

- [ ] Equity LTCG (112A label per FY): gain signed+arrow, exemption-used bar
      (gain/warning tone), "Tax-free room left: ₹…".
- [ ] Equity STCG (111A): gain + rate/exemption-order note (segmented/info:
      "Exemption set against 10% gains first" reading toggle).
- [ ] Debt/specified funds (slab) + Other LTCG cards with "gains taxed at slab
      rates" / section notes.
- [ ] Est. CG Tax (all capital gains): estimate, "Not verified" badge, loss set-off
      InfoTip, "What this estimate leaves out (N)" expander, exemption-order note.
- [ ] Caption: "Filters only change the rows below; totals cover all this PAN's assets."
      / "Losses set off lowest-taxed first" where shown.

### 7.3 Realized gains tab (`TaxRealizedTab.tsx` + sections)

- [ ] Totals by section and rate table: Section · Rate · Rows · Sale value · Cost ·
      Expenses · Gain; loss carry-forward table (Loss type · Amount · Can be carried:
      STCL/LTCL/speculation) + rules InfoTip.
- [ ] Realized disposals LedgerTable: search "Filter realized disposals…", columns
      Sell date · Acq date · Instrument · Section · Units · Cost (₹) · Proceeds (₹) ·
      Gain (₹); expandable rows → RuleDetails (rule version, cost source, reading,
      data quality, assumptions, evidence badges, foreign gain details, employer
      value edit [Enter/Change employer value], tax-class link "Tax class… /
      Class set by you", ignored-loss note).
- [ ] Incomplete sales section (`TaxIncompleteSection.tsx`): rows needing price/cost/
      date/employer value/SGB details with inline fixes ([Enter cost & date] form,
      [Enter rate], [Open Inbox] "Import your broker's tradebook for the price",
      [Enter it in Holdings]) + rules expander per row.
- [ ] Speculative/intraday section (`TaxSpeculativeSection.tsx`): "Not verified"
      badge, table Date·Instrument·Account·Units·Buy value/fees·Sale value/fees·
      STT·Gain, expandable rule details, empty line per asset filter.
- [ ] Announced dividends (`AnnouncedDividends.tsx`, in income flow): "Dividends
      announced on shares you held" table Share·Account·Units held·Per share·
      Gross amount (₹) [editable]·Status (Recorded/Possibly recorded/Not recorded/
      May need shareholder approval)·Date received [editable]·Actions; tick-to-add,
      match suggestions ("This may be it:" / "This is a different dividend"),
      validation messages, [Add dividends], [Bring back] dismissed, stale-list note,
      loading/error + [Try again], privacy blocks gross entry.

### 7.4 Tax harvesting tab (`TaxHarvestTab.tsx`, `HarvestCards.tsx`, `ExitLoadTerms.tsx`)

- [ ] Intro card: "Tax harvesting and tax-free room", tax-free room figure incl.
      realised losses offset first; no-room / no-options states.
- [ ] Suggestion cards (gain + loss): holding, "Sell (oldest units first)" units,
      proceeds, gain/loss, short/long-term split, total result, sections, quality
      badge, exit-load terms (Show full terms/less), "Rules, sections & assumptions"
      expander; left-out cards explaining why a holding has no suggestion;
      completeness line ("Every holding with units is either listed…").
- [ ] Empty: "No holdings to review yet" + import/add guidance.

### 7.5 Dividends & Interest tab (`TaxIncomeView.tsx`)

- [ ] Stat cards: Taxable dividends & interest, Total dividends, Gross interest,
      exempt splits (pre-Apr-2020 dividends, PPF/exempt EPF) — lg 4-col.
- [ ] Income breakdown table (dividends, EPF taxable/exempt/unknown-split interest,
      SGB coupons, PPF interest, other taxable interest) with quality badges +
      dividend tax rules InfoTip.
- [ ] Dividends by period table (ITR-2 Schedule OS item 10): Period · Taxable ·
      Exempt · Total.
- [ ] Monthly Dividend & Interest Cashflow chart (230px, §3.4).
- [ ] By Instrument table: Instrument · Payouts · Unknown; expandable payout rows
      Date · Type · Amount · Rule (rule details expander).
- [ ] Announced dividends section (§7.3). Empty: "No dividends or interest yet".

### 7.6 Foreign assets tab (`ForeignAssetsTab.tsx`, `ForeignTax.tsx`)

- [ ] Header: Schedule FA applicability line for the FY ("Schedule FA applies /
      doesn't apply to this year's return"), "Not verified" badge, missing-items
      list ("Missing for Schedule FA": country, prices…) + [Get missing prices],
      loading/error + [Try again].
- [ ] Schedule FA Table A3 rows: expandable per holding — country, ISIN, units,
      first/highest/closing value, sale proceeds, dividends, rates & payments
      detail (SBI TT rates, dates shown), [Open holding].
- [ ] Foreign dividends table: Income · Foreign tax (or "Not recorded. Edit the
      dividend to add it.") · total foreign tax; sales summary; residency/other-
      method panel (§7.1). Empty: "No foreign dividends in this year."


---

## 8. Look-through (Overlap & Risk)

Evidence: `pages/OverlapRiskPage.tsx`, `components/overlap/*`. `space-y-6`,
h1 "Look-through" text-xl. Section order fixed:

- [ ] Empty: EmptyState "Nothing to look through yet" + [Import statements].
- [ ] **Coverage card** (p-16): "Look-through coverage" — "Covers ₹X of ₹Y (Z%)"
      text-xl + quality badges; coverage bar; breakdown lines Covered / Not in
      shares / Uncovered values; explanatory muted lines; disclosure freshness.
- [ ] **Stat cards** (sm 2 / lg 4): Covered Value ("Direct shares + fund share rows") ·
      Effective Stocks (1/Σw²) + health badge (Concentrated/Moderate/Diversified) ·
      Top-10 Concentration ("Of company exposure", bar) · Regular-plan extra cost/yr
      ("Over Direct, at published expense ratios"; "No plan commission drag" /
      "No mutual funds" / sample-data unavailable states).
- [ ] **Uncovered holdings** (`UncoveredHoldingsTable.tsx`): LedgerTable search
      "Search uncovered holdings, reasons, or disclosure month…", columns Holding ·
      Class · Value · Reason · Disclosure; caption "Left out of covered value; still
      in the total base"; all-covered success line.
- [ ] **Fund look-through** (`FundLookThroughTable.tsx`, when funds exist): search
      "Search fund, class, disclosure month or reason…", columns Fund/ETF (name +
      ISIN/No ISIN) · Class · Market Value · Looks through · Disclosure · Listed % ·
      Shares % · Not in shares (listed); expandable fund rows → sector mix + top
      holdings detail; caption re disclosure month / not-in-shares.
- [ ] **Charts row** (lg 2-col): Look-through Sector Exposure (235px) + Market Cap
      Allocation (235px) (§3.4); not-synced callout "Mutual fund portfolio
      disclosures not yet synced" + [Sync MF Holdings Now] (spinner, sample-disabled,
      failure message).
- [ ] **Overlap matrix** (`OverlapMatrix.tsx`): "Fund & ETF Pairwise Overlap
      (Σ min(wA, wB))" + InfoTip; view segmented **Matrix · Top pairs**; matrix =
      heat cells (tone by overlap %, swatch legend), scheme labels truncated;
      top-pairs table Scheme A · Scheme B · Common stocks · Overlap; phone = pairs list.
- [ ] **Underlying stocks** (`UnderlyingStocksTable.tsx`): search "Search company,
      ISIN, sector, or fund…", columns Company (name+ISIN) · Sector/Cap · Direct % ·
      Via funds & ETFs % · Total % of companies (weight bar) · Total Value ·
      Held via funds/ETFs; expandable company rows → per-fund source breakdown
      (Direct only / Held via…); row click → holding where direct.
- [ ] **Plan audit** (`PlanAuditTable.tsx`): "Direct vs Regular Plan Audit", summary
      Regular/Direct totals + dated line; table Mutual Fund Scheme · Plan
      (Regular/Direct/Unknown badge) · Market Value · Regular % · Direct % ·
      Extra cost/yr · Dated; phone cards.

---

## 9. Quality (Data Health)

Evidence: `pages/DataHealthPage.tsx`, `components/datahealth/BackupHealthSection.tsx`,
`lib/dataHealth.ts`. `space-y-5`, h1 "Quality" text-2xl + scope/period badge.

- [ ] Empty: card p-24/32 max-w-3xl, accent caps badge, serif text-2xl
      "Nothing to check yet"-style heading, [Import statements]; still shows
      "What to fix first" groups if any exist.
- [ ] **Completeness card** (p-20/24): big % / value-known figure text-2xl,
      "Complete value" label, known vs unknown value lines ("Value not known",
      "No holding has a value yet — there is no completeness percentage."),
      status badge (warning count / gain "Everything checked is in order"),
      success callout "Everything checked is fine." when clean; counts line
      (holdings/accounts/feeds checked).
- [ ] **What to fix first**: grouped issue cards ordered by affected value (unknown
      last): group header sunken (title text-md semibold, count badge, affected
      value, explanation), issue rows (title, detail, count, value, [Open the fix →]
      deep link to exact screen/panel/field); show-more/fewer per group
      ([Show fewer] / preview limit); instrument-question groups with bulk answer
      controls: "Listed in India / Not listed" and "Company share / ETF or fund"
      per instrument + [All listed…]/[All company shares]/[All ETFs or funds]
      bulk buttons + [Save answers]; ISIN-link issues with inline confirm box
      ("Link old ISIN to new", [Confirm link]/[Link]/[Cancel], error line).
- [ ] **Statement sources** card (xl 2/3 width): per source row — name, status badge
      (Due now warning / Up to date gain / No renewal limit), "Last import:",
      "Covers:" period, "Gap before the next statement:", next-due date;
      empty "No statements imported yet."
- [ ] **Feeds** card: "The date of the data itself, the latest run and any error."
      per feed row — name, Fresh/stale badge, data-as-of date, "Last run:" status +
      IST time, error text (privacy-masked); "Never run" / "Dates not stated" /
      "No data yet" states.
- [ ] **Last good backup** (`BackupHealthSection.tsx`): info callout (what database
      copies leave out: master key/config/raw statements; encrypted copies include
      them), last-good date box (stale = warning tint + Old badge + "N days old; the
      limit is M days."), kind+file, damaged-files error box, second-folder box
      (path, last good copy, same-disk warning, error, [Fix in Settings]),
      last backup run status/time/error, restore-check note; no-backup warning +
      [Open backup settings].

---

## 10. Reconcile

Evidence: `pages/ReconcilePage.tsx`. `space-y-4`, h1 "Reconcile statements vs
computed ledger" text-xl + status badge.

- [ ] Empty: EmptyState "Nothing checked yet" + [Import statements].
- [ ] Summary strip: 4 stat cards (px14 py10) Checked · Matched ✓ · Mismatches ·
      Can't compare (counts, tone by value) + filter segmented "Show rows":
      **All · Mismatches · Matches · Can't compare** (labels with counts).
- [ ] Warning callouts: mismatch summary list; transcribed-by-agent rows note
      ("Transcribed by an agent" badge on affected rows).
- [ ] Desktop table (compact ledger): Status (badge Match gain / Mismatch warning /
      Can't compare neutral) · Instrument · Account · As of · Statement units ·
      Computed units · Difference (signed, loss/gain tone) · Statement value ·
      Action ([Inspect / fix →] link button → holding/import fix; opening-lot fix
      variant). Expandable/details row: breakdown text (per-source units),
      statement provenance.
- [ ] Phone cards: divided card list, `<details>` rows — instrument + status,
      units diff line, expanded breakdown + [Inspect / fix →] (min-h 32 touch).
- [ ] All-match success state ("All statements match"); filtered-empty
      "No rows match this filter."

---

## 11. Settings

Evidence: `pages/SettingsPage.tsx`, `components/settings/*`, `lib/settingsTabs.ts`.
Header: h1 "Settings" + muted description "Manage appearance, family PANs, automated
sync schedules, passkeys, encrypted CAS passwords, and AI MCP access." Tabs with
icons: **General** (Sliders) · **Family & PANs** (Users) · **Sync & Backups**
(Database) · **Extensions** (Puzzle) · **Security & Secrets** (Lock) ·
**Connected apps & AI** (Network). Sample-mode info callout (what belongs to sample
DB vs real install; theme applies to both). Success/error ResultMessages.
Cards throughout: p-20, title text-lg semibold + icon accent 16px, muted text-sm
description, tables in bordered radius-box wells.

### 11.1 General (`SettingsGeneralTab.tsx`, `SettingsThemeCard.tsx`)

- [ ] Theme card: "Theme — Changes how the app looks on this device only. Your data
      and layout stay the same." + full ThemePicker (§2.3: 7 previews + System/
      Light/Dark).
- [ ] Margin notes card: dismissed/snoozed Summary notes explanation, count,
      [Restore notes] (or "No dismissed or snoozed notes."), error handling.

### 11.2 Family & PANs (`SettingsFamilyTab.tsx`)

- [ ] Add/rename family PAN form (grid): PAN (10 chars, mono, e.g. ABCDE1234F),
      Member label (e.g. Aarav (Primary)), Role/Primary toggle, [Save PAN];
      PAN table/list: label, masked PAN (reveal), Primary badge.
- [ ] Accounts & Folios table: Kind · Institution · Account/Folio · Owner PAN
      (select + [Apply] reassign) · Settles into (demat link select: linked demat /
      "A demat that isn't in Chavanni" / Not linked; "These are separate units"
      note); focus highlight when arriving from Quality fix link (account/instrument).

### 11.3 Sync & Backups (`SettingsSystemTab.tsx` + cards)

- [ ] **Scheduled jobs table**: Job · Enabled (switch) · Schedule (IST cron, editable
      + Custom cron) · Next run (IST) · Last run · Action ([Save], [Run now]);
      sample-mode disabled notes. Jobs include feed syncs, corporate actions,
      backups, alerts (exact job names from data).
- [ ] **Feed preferences**: corporate-action data (NSE & BSE) toggle, per-holding
      price lookups / Yahoo Finance toggles, NPS NAV auto-download (also in NPS
      panel), backfill history (Backfill from/to dates + [Backfill history]).
- [ ] **Freshness & staleness thresholds (days)**: numeric fields per source
      (broker/depository statements Zerodha & CDSL, corporate-action announcements,
      Chavanni CSV, …) + [Save thresholds]; "No threshold changes to save." state.
- [ ] **Database & Backups** (`DatabaseBackupCard.tsx`): [Run backup now], backups
      table Backup file · Tier (Daily/Monthly/Before migration/upgrade/restore…) ·
      Size · Action ([Restore] → RestoreConfirmDialog, copy path/restore command);
      "What each copy leaves out:" explainer; sample-mode restore disabled.
- [ ] **Complete encrypted backup** (`FullBackupCard.tsx`): passphrase + confirm
      (min length), [Download encrypted full backup]; restore: file picker
      (.chavanni-backup) + passphrase + [Restore from encrypted backup] → confirm
      dialog; "Restoring on a new machine" guidance; mismatch/sample errors.
- [ ] **Second backup folder** (`SecondBackupCard.tsx` + `SecondBackupEncryption.tsx`):
      path field (e.g. /media/you/backup-drive/chavanni), [Save folder]/[Clear],
      "Use this folder for this installation" confirm, health status (Healthy / Last
      copy is old / No copy yet), encryption section: [Encrypt copies here] →
      folder passphrase ×2, [Turn on encryption]/[Change passphrase]/[Turn off
      encryption] confirms, [Delete unencrypted copies] confirm.
      ⚠ decision: Android folder/SAF equivalent.
- [ ] **RestoreConfirmDialog**: replaces-current warning, safety-net copy note,
      file mono box, [Cancel] [Restore backup], busy/error.
- [ ] **Original statements** (`StatementFilesCard.tsx`): keep-originals switch,
      [Delete saved statements] → confirm dialog (holdings/undo stay; re-read needs
      re-upload; old backups may contain files), result message.
- [ ] **Exchange Rates (USD → INR)** (`ExchangeRatesCard.tsx`): check-rate-for-date
      (date field, [Check], result: rate, rate date used, SBI sheet source/bundled
      note), manual override form (date + USD→INR rate, "Wins over the SBI archive…"),
      overrides table Date · Pair · Rate (₹) · Source · Action (remove).
- [ ] **Broker Recipes** (`BrokerRecipesCard.tsx`): table Recipe · Status
      (Bundled/Unverified/…) · Format (Mutual funds / Shares·ETFs) · Enabled switch ·
      Action ([Remove] user recipes; "Chavanni no longer reads this broker" state),
      [Load .toml recipe] file action, "How to build a recipe" link, loading/empty.
- [ ] **Saved Column Mappings** (`SavedColumnMappingsCard.tsx`): table Columns ·
      File · Holdings kind · Saved · Action (delete); loading/empty.
- [ ] **Ignored Instruments**: table Instrument · ISIN/Ticker · Kind · Ignored at ·
      [Restore]; empty state.
- [ ] **Diagnostics & Logs** (`DiagnosticsCard.tsx`): version/scheduler summary,
      [View/Hide recent logs] (diagnostic + scheduler log wells, mono pre-wrap,
      max-h scroll), [Download diagnostics (.txt)], load/download errors.

### 11.4 Extensions (`SettingsExtensionsTab.tsx`)

- [ ] Sandboxed WASM plugins master switch ("Enable sandboxed WASM plugins",
      Plugins on / All plugins off), "How to build a plugin" link.
- [ ] Installed plugins list: name, Bundled/Unverified badges + unverified warning,
      permissions list, enable switch, [Preview on sample data] (runs in sandbox,
      shows sample card/alerts/proposals or "returned no card…"), [Last run & logs]
      expander, [Remove], [Install local plugin (.zip)] + replace-existing confirm.
- [ ] Built-in corporate-action proposer card: enable, [Run proposer now] /
      [Enable & run now] / [Resume & run], settings (where proposals go:
      Inbox → To review; replace-with-AI-agent link to Connected apps), last-run
      outcome counts, sample-mode note. ⚠ decision: WASM plugins on Android.

### 11.5 Security & Secrets (`SettingsSecurityTab.tsx` + cards, lg 2-col grid)

- [ ] **Registered Passkeys** (`SettingsPasskeysCard.tsx`): table Label · Created ·
      Last used · Action ([Remove] inline confirm); register form (passkey label,
      default "Workstation Passkey", [Register new passkey]); passkeys-for-other-
      addresses note; issued recovery key notice after registration.
      ⚠ decision: Android passkey/biometric equivalent.
- [ ] **Recovery key** (`SettingsRecoveryKeyCard.tsx`): status (created date/never),
      [Create key]/[Replace key] confirm → shown-once RecoveryKeyNotice (copy +
      saved checkbox); old key invalidated note.
- [ ] **Encrypted Secrets & CAS PDF Passwords** (`SettingsSecretsCard.tsx`): save
      form (Secret name e.g. cas_password_aarav, Secret/CAS password, prefix
      guidance), secrets table Secret name · Action ([Delete] confirm; values never
      shown), empty state.
- [ ] **Signed-in sessions** (`SettingsSessionsCard.tsx`): table Device · Signed in ·
      Last seen · Expires · Action ([Sign out]; "This device" mark),
      [Sign out all other sessions] confirm. ⚠ decision: single-device equivalent.

### 11.6 Connected apps & AI (`SettingsMcpTab.tsx`, `SettingsMcpConfig.tsx`)

- [ ] Header card: "Connected apps & AI", network MCP enable switch, docs links
      (Connected apps & API docs, CLI & MCP docs), privacy note, "Inbox approval
      required for changes" + Auto-apply CAS explanation.
- [ ] Issue token form: Client name (e.g. Laptop Claude Code, default
      "Remote Claude / Cursor"), permission preset radio cards — Read only / Submit
      only / AI agent (descriptions exact), PAN scope (All PANs / selected), expiry
      select (30 days/90 days/1 year/never), auto-apply verified CAS switch
      (off by default), [Create token] → shown-once token box + copy (fallback
      select-by-hand message).
- [ ] Tokens table: Label · Prefix · Permissions · PANs · App activity/Last seen ·
      Status (Active/Paused/Expired/Revoked/Expiring soon) · Action
      ([Pause]/[Resume]/[Revoke] confirm).
- [ ] Client config cards: Remote (Streamable HTTP) + Local (stdio) config snippets
      mono wells with copy buttons, "No token required" state.
      ⚠ decision: MCP/API server on Android — map UI, decide scope explicitly.

---

## 12. Auth (sign-in / register / recover)

Evidence: `pages/AuthScreen.tsx`, `components/common/BrandMark.tsx`,
`components/common/ThemePicker.tsx`, `lib/webauthn.ts`, `lib/signInLink.ts`.
⚠ decision overall: passkey model → Android biometric/device-credential equivalent,
but keep screen structure, modes, and wording adapted only where the mechanism differs.

- [ ] Layout: full-screen grid lg `1.05fr/1fr`; left brand panel (brand bg): BrandMark,
      "Chavanni" + "Indian Family Wealth Ledger", serif text-3xl/4xl
      "Your family's money, accounted on your own ledger.", feature list with icons
      (Private ledger: … · Multi-PAN tax: … · Local-first: …), decorative rings
      (brand-line strokes, lifted content); right: centred card max-w-md p-24/32 +
      ThemePicker below/above.
- [ ] Status callouts: signed-out, sample-data active, sign-in-link error, webauthn
      error, generic error (error callout at card bottom).
- [ ] **Passkey mode** (has passkeys): "Unlock your ledger", "Sign in with your
      hardware key, Touch ID, or browser passkey.", primary full-width
      [Sign in with Passkey] (accent, py10), links: "Use 128-bit recovery key",
      "Moved to a new address? Register with a bootstrap token"; desktop-app variant
      ("Or open/reopen the Chavanni app again to sign in automatically").
- [ ] **Start/launch mode** (local start, no passkey yet): "Sign in to Chavanni" /
      create-owner flow with start-command box (mono command + copy button) when not
      desktop app.
- [ ] **Recovery mode**: "Recover access", recovery-key field (mono, placeholder
      `XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XX`), [Verify recovery key] primary lg full,
      [Back to passkey sign in].
- [ ] **Bootstrap/register mode**: badge (Recovery Setup / New Address Setup),
      heading variants ("Create your owner passkey" / "Register passkey for this
      address" / "Register replacement passkey"), Step 1 segmented "Where Chavanni
      runs" (Local CLI / Docker) + command box + copy, Step 2 bootstrap-token field
      ("Paste token from terminal…"), primary register button, footer link back.
- [ ] **Recovery-key shown state**: success heading "Passkey registered. Save your
      recovery key.", key box + copy, "I have saved this recovery key in a safe
      place." checkbox gating [Continue to Ledger Workbench].
- [ ] Busy/disabled states on all auth buttons; exact error strings per failure
      (cancelled, verification failed, token rejected, invalid recovery key…).

---

## 13. Cross-cutting client features checklist

- [ ] **Privacy masking** everywhere: money, PANs, filenames, quality/alert text,
      plugin cards, chart values; reveal-PAN eye toggles per PAN display.
- [ ] **Sample data mode**: enter from onboarding, persistent strip + Leave, feeds/
      sync/webhook/restore/plugins restrictions with exact disabled notes, sample
      filenames on exports, settings isolation callout.
- [ ] **Sync actions**: Sync feeds (hero/allocation/command palette), Sync MF holdings
      (look-through), per-job Run now (Settings/Quality/Inbox stale banner) with
      spinner + result/error; ⚠ Android = on-device fetch equivalents, same labels.
- [ ] **Exports/downloads**: ledger.zip, ledger.csv (PAN-scoped), tax pack zip,
      Schedule 112A CSV, income CSV, CSV import template, recipe TOML + sample,
      encrypted full backup, diagnostics txt, statement file download (review).
- [ ] **Search/filter/sort** on every LedgerTable (§2.5) + command palette global
      search + catalog search (manual entry) + column-mapping instrument search.
- [ ] **Dialogs inventory**: confirm (generic), restore confirm, delete confirms
      (holding/event/import/secret/passkey/token/plugin/mapping/statements),
      contribute-recipe, column-mapping, shortcuts, command palette, theme menu,
      More menu, InfoTip/quality popovers, select/menu/popover/tooltip primitives.
- [ ] **Forms inventory**: manual event, event edit, cost entry, price entry, FD/SGB/
      FMV/tax-class/corporate-action, NPS ×5, column mapping, PAN, account link,
      alert rules, webhook, exchange rate, backup passphrases, second-folder,
      thresholds, cron, plugin install, passkey label, secret, MCP token, auth ×4.
      All with label/description/error/optional pattern (§2.4), busy + inline errors.
- [ ] **Accessibility**: aria labels on icon buttons/tables/charts/nav, aria-current,
      aria-pressed toggles, live regions for loading/results, focus traps + return,
      Esc layering, keyboard chords, forced-colors, reduced motion, sr-only headings
      where visual heading is omitted (Holdings), chart table alternative.
- [ ] **Responsive**: breakpoints sm 640 / md 768 / lg 1024 / xl 1280 used as in web;
      tables→cards, rail collapse, scope strip, stat grids 1→2→4, allocation/movers/
      charts 1→2, overview margin rail at xl, settings security 1→2, auth stack.
- [ ] **Labels/wording**: plain-words labels from `lib/labels.ts` (account kinds:
      Mutual fund folio/Demat/Broker/EPF,PPF or deposit/Entered by hand/NPS;
      instrument kinds: Share/Mutual fund/ETF/SGB/EPF/PPF/NPS/Fixed deposit/Custom
      asset; price sources: NSE/BSE Bhavcopy, AMFI NAV, Protean NPS NAV, Yahoo
      Finance/(US), Entered by hand; event types sentence-cased with SGB/RSU/NPS
      caps) and `lib/sourceLabels.ts` statement-source names. Copy strings exactly;
      do not reword user-facing text during port.

---

## Appendix A — Exact theme tokens (generated from `styles/themes/*.css`)

Every `--cv-*` role per theme: shared block (type/corners/labels) + light + dark.
Chart colours 7–10 are derived in `styles/theme.css` as 55% mixes of chart-3…6
toward surface-raised. This appendix is generated; if it disagrees with the CSS, the
CSS wins and this file must be regenerated.


### A.1 passbook — `styles/themes/passbook.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Inter", system-ui, -apple-system, sans-serif | — | — |
| `--cv-font-display` | "Source Serif 4", Georgia, serif | — | — |
| `--cv-font-code` | "IBM Plex Mono", ui-monospace, SFMono-Regular, monospace | — | — |
| `--cv-font-label` | var(--cv-font-code) | — | — |
| `--cv-font-control` | var(--cv-font-text) | — | — |
| `--cv-weight-strong` | 600 | — | — |
| `--cv-weight-display` | 600 | — | — |
| `--cv-tracking-display` | -0.015em | — | — |
| `--cv-text-2xs` | 10px | — | — |
| `--cv-text-xs` | 11px | — | — |
| `--cv-label-case` | uppercase | — | — |
| `--cv-label-spread` | 1 | — | — |
| `--cv-control-case` | none | — | — |
| `--cv-control-tracking` | 0em | — | — |
| `--cv-radius-control` | 2px | — | — |
| `--cv-radius-field` | 2px | — | — |
| `--cv-radius-card` | 2px | — | — |
| `--cv-radius-box` | 2px | — | — |
| `--cv-radius-popup` | 2px | — | — |
| `--cv-radius-item` | 2px | — | — |
| `--cv-radius-track` | 2px | — | — |
| `--cv-radius-badge` | 2px | — | — |
| `--cv-focus-width` | 2px | — | — |
| `--cv-total-rule` | 3px double | — | — |
| `--cv-surface` | — | #f3ead8 | #10131c |
| `--cv-rail` | — | #efe4cf | #131724 |
| `--cv-surface-raised` | — | #f8f2e4 | #171c2a |
| `--cv-surface-sunken` | — | #eadfc8 | #0d1018 |
| `--cv-surface-hover` | — | #eadfc8 | #0d1018 |
| `--cv-surface-track` | — | #eadfc8 | #0d1018 |
| `--cv-scrim` | — | rgba(27, 39, 72, 0.32) | rgba(4, 6, 12, 0.6) |
| `--cv-ink` | — | #1b2748 | #ece6d8 |
| `--cv-ink-muted` | — | #5a5244 | #9a9586 |
| `--cv-rule` | — | #d3c3a5 | #2b3245 |
| `--cv-rule-strong` | — | #b3a07e | #3e475c |
| `--cv-rule-control` | — | #8b7b5f | #626e8a |
| `--cv-rule-button` | — | #8b7b5f | #626e8a |
| `--cv-primary` | — | #a83424 | #e0836c |
| `--cv-primary-hover` | — | #8c291c | #eb9b87 |
| `--cv-primary-edge` | — | #a83424 | #e0836c |
| `--cv-primary-ink` | — | #fff8ec | #1c0f0b |
| `--cv-primary-finish` | — | none | none |
| `--cv-primary-finish-hover` | — | none | none |
| `--cv-button` | — | #f8f2e4 | #171c2a |
| `--cv-button-hover` | — | #eadfc8 | #0d1018 |
| `--cv-accent` | — | #a83424 | #e0836c |
| `--cv-accent-hover` | — | #8c291c | #eb9b87 |
| `--cv-accent-ink` | — | #fff8ec | #1c0f0b |
| `--cv-accent-soft` | — | #f0ddd3 | #33201d |
| `--cv-indicator` | — | #a83424 | #e0836c |
| `--cv-focus` | — | #a83424 | #e0836c |
| `--cv-check` | — | #a83424 | #e0836c |
| `--cv-check-edge` | — | #a83424 | #e0836c |
| `--cv-check-ink` | — | #fff8ec | #1c0f0b |
| `--cv-highlight` | — | #7c4e06 | #dfa74b |
| `--cv-highlight-soft` | — | #f4e5c8 | #2e2515 |
| `--cv-gain` | — | #1f5d43 | #64c99a |
| `--cv-gain-soft` | — | #e2ede4 | #142b23 |
| `--cv-loss` | — | #a83424 | #e0836c |
| `--cv-loss-soft` | — | #f4dfd8 | #321d19 |
| `--cv-loss-ink` | — | #fff8ec | #1c0f0b |
| `--cv-warning` | — | #7c4e06 | #e0aa50 |
| `--cv-warning-ink` | — | #fff8ec | #161816 |
| `--cv-warning-soft` | — | #f7eacd | #2c2414 |
| `--cv-error` | — | #a83424 | #f08d7f |
| `--cv-error-soft` | — | #f4dfd8 | #331d1a |
| `--cv-shadow-card` | — | none | none |
| `--cv-shadow-button` | — | none | none |
| `--cv-shadow-raised` | — | 0 18px 36px -20px rgba(27, 39, 72, 0.45), 0 2px 8px -2px rgba(27, 39, 72, 0.18) | 0 22px 44px -18px rgba(0, 0, 0, 0.7), 0 2px 8px -2px rgba(0, 0, 0, 0.45) |
| `--cv-shadow-overlay` | — | 0 24px 48px -16px rgba(27, 39, 72, 0.4), 0 4px 12px -4px rgba(27, 39, 72, 0.2) | 0 28px 56px -16px rgba(0, 0, 0, 0.75), 0 4px 12px -4px rgba(0, 0, 0, 0.5) |
| `--cv-chart-main` | — | #a83424 | #e0836c |
| `--cv-chart-compare` | — | #7c4e06 | #dfa74b |
| `--cv-chart-1` | — | #1b2748 | #ece6d8 |
| `--cv-chart-2` | — | #a83424 | #e0836c |
| `--cv-chart-3` | — | #9c6510 | #dfa74b |
| `--cv-chart-4` | — | #3f6b5a | #64c99a |
| `--cv-chart-5` | — | #5b6f96 | #8aa4d6 |
| `--cv-chart-6` | — | #7a5a86 | #c5a3d4 |
| `--cv-chart-area-from` | — | rgba(27, 39, 72, 0.16) | rgba(236, 230, 216, 0.14) |
| `--cv-chart-area-to` | — | rgba(27, 39, 72, 0) | rgba(236, 230, 216, 0) |
| `--cv-brand` | — | #17223f | #17223f |
| `--cv-brand-ink` | — | #f4ecdc | #f4ecdc |
| `--cv-brand-ink-muted` | — | #cfc7b4 | #cfc7b4 |
| `--cv-brand-ink-subtle` | — | #a7a08f | #a7a08f |
| `--cv-brand-line` | — | #c08a2a | #c08a2a |
| `--cv-brand-icon` | — | #dfa74b | #dfa74b |
| `--cv-seal` | — | #17223f | #17223f |
| `--cv-seal-ring` | — | #c08a2a | #c08a2a |
| `--cv-seal-ink` | — | #f4ecdc | #f4ecdc |

Selectors: `o add a theme: docs/design-system.md, "Themes". */ :root, [data-look="passbook"]`, `:root, [data-look="passbook"]`, `:root[data-theme="dark"], [data-look="passbook"][data-theme="dark"]`

### A.2 graphite — `styles/themes/graphite.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Geist Variable", "Geist Fallback", ui-sans-serif, system-ui, sans-serif | — | — |
| `--cv-font-display` | var(--cv-font-text) | — | — |
| `--cv-font-code` | "Geist Mono Variable", ui-monospace, SFMono-Regular, monospace | — | — |
| `--cv-font-label` | var(--cv-font-text) | — | — |
| `--cv-font-control` | var(--cv-font-text) | — | — |
| `--cv-weight-strong` | 550 | — | — |
| `--cv-weight-display` | 600 | — | — |
| `--cv-tracking-display` | -0.025em | — | — |
| `--cv-text-2xs` | 11px | — | — |
| `--cv-text-xs` | 12px | — | — |
| `--cv-label-case` | none | — | — |
| `--cv-label-spread` | 0 | — | — |
| `--cv-control-case` | none | — | — |
| `--cv-control-tracking` | 0em | — | — |
| `--cv-radius-control` | 9999px | — | — |
| `--cv-radius-field` | 8px | — | — |
| `--cv-radius-card` | 14px | — | — |
| `--cv-radius-box` | 10px | — | — |
| `--cv-radius-popup` | 12px | — | — |
| `--cv-radius-item` | 6px | — | — |
| `--cv-radius-track` | 8px | — | — |
| `--cv-radius-badge` | 9999px | — | — |
| `--cv-focus-width` | 2px | — | — |
| `--cv-total-rule` | 1px solid | — | — |
| `--cv-surface` | — | #ffffff | #161616 |
| `--cv-rail` | — | #f5f5f5 | #101010 |
| `--cv-surface-raised` | — | #ffffff | #1c1c1c |
| `--cv-surface-sunken` | — | #fafafa | #121212 |
| `--cv-surface-hover` | — | #f4f4f5 | #262626 |
| `--cv-surface-track` | — | #efeff0 | #262626 |
| `--cv-scrim` | — | rgba(13, 13, 18, 0.32) | rgba(0, 0, 0, 0.6) |
| `--cv-ink` | — | #202020 | #ededed |
| `--cv-ink-muted` | — | #696969 | #a0a0a0 |
| `--cv-rule` | — | rgba(0, 0, 0, 0.08) | rgba(255, 255, 255, 0.08) |
| `--cv-rule-strong` | — | rgba(0, 0, 0, 0.14) | rgba(255, 255, 255, 0.15) |
| `--cv-rule-control` | — | #8a8a8a | #707070 |
| `--cv-rule-button` | — | rgba(0, 0, 0, 0.14) | rgba(255, 255, 255, 0.15) |
| `--cv-primary` | — | #2d2d2d | #ededed |
| `--cv-primary-hover` | — | #454545 | #ffffff |
| `--cv-primary-edge` | — | #2d2d2d | #ededed |
| `--cv-primary-ink` | — | #ffffff | #161616 |
| `--cv-primary-finish` | — | none | none |
| `--cv-primary-finish-hover` | — | none | none |
| `--cv-button` | — | #ffffff | #1c1c1c |
| `--cv-button-hover` | — | #f4f4f5 | #262626 |
| `--cv-accent` | — | #c2361a | #f99b86 |
| `--cv-accent-hover` | — | #a52c14 | #fbb3a2 |
| `--cv-accent-ink` | — | #ffffff | #1c0f0b |
| `--cv-accent-soft` | — | #fff1ed | #3d1f18 |
| `--cv-indicator` | — | #fd4b23 | #fd6a48 |
| `--cv-focus` | — | #c2361a | #f99b86 |
| `--cv-check` | — | #c2361a | #f99b86 |
| `--cv-check-edge` | — | #c2361a | #f99b86 |
| `--cv-check-ink` | — | #ffffff | #1c0f0b |
| `--cv-highlight` | — | #8a6000 | #f1ad41 |
| `--cv-highlight-soft` | — | #fdf6e3 | #362a14 |
| `--cv-gain` | — | #0f7d4f | #4ade80 |
| `--cv-gain-soft` | — | #ebf8f2 | #162a22 |
| `--cv-loss` | — | #c4282e | #f87171 |
| `--cv-loss-soft` | — | #fdeeee | #371a18 |
| `--cv-loss-ink` | — | #ffffff | #1c0f0b |
| `--cv-warning` | — | #8a6000 | #f1ad41 |
| `--cv-warning-ink` | — | #ffffff | #161616 |
| `--cv-warning-soft` | — | #fdf6e3 | #362a14 |
| `--cv-error` | — | #c4282e | #f87171 |
| `--cv-error-soft` | — | #fdeeee | #371a18 |
| `--cv-shadow-card` | — | 0 1px 4px rgba(0, 0, 0, 0.05) | none |
| `--cv-shadow-button` | — | 0 2px 4px rgba(0, 0, 0, 0.08), inset 0 1px 0 rgba(255, 255, 255, 0.18) | 0 1px 2px rgba(0, 0, 0, 0.4) |
| `--cv-shadow-raised` | — | 0 16px 32px -12px rgba(13, 13, 18, 0.18), 0 1px 2px rgba(13, 13, 18, 0.05) | 0 16px 32px -12px rgba(0, 0, 0, 0.6) |
| `--cv-shadow-overlay` | — | 0 24px 48px -16px rgba(13, 13, 18, 0.24), 0 2px 6px rgba(13, 13, 18, 0.06) | 0 24px 48px -16px rgba(0, 0, 0, 0.75), 0 2px 8px rgba(0, 0, 0, 0.4) |
| `--cv-chart-main` | — | #fd4b23 | #fd6a48 |
| `--cv-chart-compare` | — | #2f7df0 | #69a7fb |
| `--cv-chart-1` | — | #fd4b23 | #fd6a48 |
| `--cv-chart-2` | — | #2f7df0 | #69a7fb |
| `--cv-chart-3` | — | #b17f00 | #f1cd58 |
| `--cv-chart-4` | — | #12935c | #1ec47e |
| `--cv-chart-5` | — | #e0468a | #fc75ac |
| `--cv-chart-6` | — | #7d63ea | #a593f7 |
| `--cv-chart-area-from` | — | rgba(253, 75, 35, 0.18) | rgba(253, 106, 72, 0.2) |
| `--cv-chart-area-to` | — | rgba(253, 75, 35, 0) | rgba(253, 106, 72, 0) |
| `--cv-brand` | — | #1c1c1c | #101010 |
| `--cv-brand-ink` | — | #f5f5f5 | #f5f5f5 |
| `--cv-brand-ink-muted` | — | #b8b8b8 | #b8b8b8 |
| `--cv-brand-ink-subtle` | — | #969696 | #969696 |
| `--cv-brand-line` | — | #fd6a48 | #fd6a48 |
| `--cv-brand-icon` | — | #fd6a48 | #fd6a48 |
| `--cv-seal` | — | #d93a16 | #d93a16 |
| `--cv-seal-ring` | — | #ffc9bb | #ffc9bb |
| `--cv-seal-ink` | — | #ffffff | #ffffff |

Selectors: `TICES.md. passbook.css explains what each role is for. */ [data-look="graphite"]`, `[data-look="graphite"]`, `[data-look="graphite"][data-theme="dark"]`

### A.3 quartz — `styles/themes/quartz.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Mona Sans Variable", ui-sans-serif, system-ui, sans-serif | — | — |
| `--cv-font-display` | var(--cv-font-text) | — | — |
| `--cv-font-code` | "Paper Mono Variable", ui-monospace, "SF Mono", Menlo, monospace | — | — |
| `--cv-font-label` | var(--cv-font-text) | — | — |
| `--cv-font-control` | var(--cv-font-text) | — | — |
| `--cv-weight-strong` | 500 | — | — |
| `--cv-weight-display` | 500 | — | — |
| `--cv-tracking-display` | -0.02em | — | — |
| `--cv-text-2xs` | 11px | — | — |
| `--cv-text-xs` | 12px | — | — |
| `--cv-label-case` | none | — | — |
| `--cv-label-spread` | 0 | — | — |
| `--cv-control-case` | none | — | — |
| `--cv-control-tracking` | 0em | — | — |
| `--cv-radius-control` | 6px | — | — |
| `--cv-radius-field` | 6px | — | — |
| `--cv-radius-card` | 10px | — | — |
| `--cv-radius-box` | 6px | — | — |
| `--cv-radius-popup` | 10px | — | — |
| `--cv-radius-item` | 4px | — | — |
| `--cv-radius-track` | 6px | — | — |
| `--cv-radius-badge` | 4px | — | — |
| `--cv-focus-width` | 2px | — | — |
| `--cv-total-rule` | 1px solid | — | — |
| `--cv-surface` | — | #fdfeff | #0f131a |
| `--cv-rail` | — | #fdfeff | #0f131a |
| `--cv-surface-raised` | — | #fdfeff | #0f131a |
| `--cv-surface-sunken` | — | #f5f7f8 | #151921 |
| `--cv-surface-hover` | — | rgba(20, 20, 39, 0.05) | rgba(235, 235, 255, 0.05) |
| `--cv-surface-track` | — | #eff1f3 | #191e27 |
| `--cv-scrim` | — | rgba(17, 21, 33, 0.24) | rgba(238, 242, 247, 0.24) |
| `--cv-ink` | — | #101621 | #f0f4f7 |
| `--cv-ink-muted` | — | rgba(17, 21, 33, 0.66) | rgba(240, 244, 247, 0.66) |
| `--cv-rule` | — | rgba(13, 26, 38, 0.08) | rgba(242, 242, 242, 0.08) |
| `--cv-rule-strong` | — | rgba(14, 21, 35, 0.14) | rgba(240, 245, 245, 0.2) |
| `--cv-rule-control` | — | rgba(16, 22, 34, 0.5) | rgba(239, 243, 247, 0.5) |
| `--cv-rule-button` | — | rgba(19, 25, 31, 0.16) | rgba(243, 243, 249, 0.16) |
| `--cv-primary` | — | #101621 | #f0f4f7 |
| `--cv-primary-hover` | — | #313740 | #ffffff |
| `--cv-primary-edge` | — | #101621 | #f0f4f7 |
| `--cv-primary-ink` | — | #fefeff | #0f131a |
| `--cv-primary-finish` | — | linear-gradient(#363b45, #0f151f) | linear-gradient(#ffffff, #dde0e3) |
| `--cv-primary-finish-hover` | — | linear-gradient(#494e56, #282d37) | linear-gradient(#ffffff, #ffffff) |
| `--cv-button` | — | #fefeff | #0f131a |
| `--cv-button-hover` | — | #f7f7f8 | #191e27 |
| `--cv-accent` | — | #101621 | #f0f4f7 |
| `--cv-accent-hover` | — | #101621 | #f0f4f7 |
| `--cv-accent-ink` | — | #fdfeff | #0f131a |
| `--cv-accent-soft` | — | rgba(11, 22, 33, 0.09) | rgba(244, 244, 244, 0.09) |
| `--cv-indicator` | — | #006bbb | #73a9e1 |
| `--cv-focus` | — | #101621 | #f0f4f7 |
| `--cv-check` | — | #101621 | #f0f4f7 |
| `--cv-check-edge` | — | #101621 | #f0f4f7 |
| `--cv-check-ink` | — | #fefeff | #0f131a |
| `--cv-highlight` | — | #855412 | #f5ad5a |
| `--cv-highlight-soft` | — | #ffefde | #422a0e |
| `--cv-gain` | — | #327957 | #72c298 |
| `--cv-gain-soft` | — | #dffaea | #123927 |
| `--cv-loss` | — | #b72728 | #fe8b82 |
| `--cv-loss-soft` | — | #ffe6e3 | #451e1b |
| `--cv-loss-ink` | — | #fefeff | #080b11 |
| `--cv-warning` | — | #855412 | #f5ad5a |
| `--cv-warning-ink` | — | #fefeff | #080b11 |
| `--cv-warning-soft` | — | #ffefde | #422a0e |
| `--cv-error` | — | #b72728 | #fe8b82 |
| `--cv-error-soft` | — | #ffe6e3 | #451e1b |
| `--cv-shadow-card` | — | none | none |
| `--cv-shadow-button` | — | inset 0 1px 0 rgba(255, 255, 255, 0.2), 0 1px 1px rgba(16, 22, 33, 0.22), 0 2px 5px -2px rgba(16, 22, 33, 0.3) | 0 1px 2px rgba(0, 0, 0, 0.5) |
| `--cv-shadow-raised` | — | 0 12px 24px -12px rgba(16, 22, 33, 0.2) | 0 12px 24px -12px rgba(0, 0, 0, 0.6) |
| `--cv-shadow-overlay` | — | 0 12px 24px -12px rgba(16, 22, 33, 0.2), 0 1px 2px rgba(16, 22, 33, 0.06) | 0 12px 24px -12px rgba(0, 0, 0, 0.7), 0 1px 2px rgba(0, 0, 0, 0.4) |
| `--cv-chart-main` | — | #006bbb | #73a9e1 |
| `--cv-chart-compare` | — | #7b7e85 | #969a9f |
| `--cv-chart-1` | — | #006bbb | #73a9e1 |
| `--cv-chart-2` | — | #0f9293 | #5de9e9 |
| `--cv-chart-3` | — | #705bbe | #a498e5 |
| `--cv-chart-4` | — | #327957 | #72c298 |
| `--cv-chart-5` | — | #b97410 | #fda93f |
| `--cv-chart-6` | — | #8e6c96 | #dcb4e5 |
| `--cv-chart-area-from` | — | rgba(0, 106, 187, 0.16) | rgba(115, 170, 225, 0.2) |
| `--cv-chart-area-to` | — | rgba(0, 0, 0, 0) | rgba(0, 0, 0, 0) |
| `--cv-brand` | — | #101621 | #0f131a |
| `--cv-brand-ink` | — | #f0f4f7 | #f0f4f7 |
| `--cv-brand-ink-muted` | — | #b1b6bb | #b1b6bb |
| `--cv-brand-ink-subtle` | — | #969ba1 | #969ba1 |
| `--cv-brand-line` | — | #0f9293 | #0f9293 |
| `--cv-brand-icon` | — | #5de9e9 | #5de9e9 |
| `--cv-seal` | — | #101621 | #101621 |
| `--cv-seal-ring` | — | #5de9e9 | #5de9e9 |
| `--cv-seal-ink` | — | #fefeff | #fefeff |

Selectors: `id font it names first. passbook.css explains the roles. */ [data-look="quartz"]`, `[data-look="quartz"]`, `[data-look="quartz"][data-theme="dark"]`

### A.4 glaze — `styles/themes/glaze.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Geist Variable", "Geist Fallback", ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif | — | — |
| `--cv-font-display` | var(--cv-font-text) | — | — |
| `--cv-font-code` | "Geist Mono Variable", ui-monospace, "SF Mono", Menlo, Consolas, monospace | — | — |
| `--cv-font-label` | var(--cv-font-text) | — | — |
| `--cv-font-control` | var(--cv-font-text) | — | — |
| `--cv-weight-strong` | 500 | — | — |
| `--cv-weight-display` | 500 | — | — |
| `--cv-tracking-display` | -0.025em | — | — |
| `--cv-text-2xs` | 11px | — | — |
| `--cv-text-xs` | 12px | — | — |
| `--cv-label-case` | none | — | — |
| `--cv-label-spread` | 0 | — | — |
| `--cv-control-case` | none | — | — |
| `--cv-control-tracking` | 0em | — | — |
| `--cv-radius-control` | 9999px | — | — |
| `--cv-radius-field` | 10px | — | — |
| `--cv-radius-card` | 11px | — | — |
| `--cv-radius-box` | 10px | — | — |
| `--cv-radius-popup` | 10px | — | — |
| `--cv-radius-item` | 6px | — | — |
| `--cv-radius-track` | 9px | — | — |
| `--cv-radius-badge` | 6px | — | — |
| `--cv-focus-width` | 2px | — | — |
| `--cv-total-rule` | 1px solid | — | — |
| `--cv-surface` | — | #fbfbfa | #0c0c0c |
| `--cv-rail` | — | #fbfbfa | #0c0c0c |
| `--cv-surface-raised` | — | #ffffff | #1f1f1f |
| `--cv-surface-sunken` | — | #f1f1f0 | #161616 |
| `--cv-surface-hover` | — | rgba(0, 0, 0, 0.06) | rgba(238, 238, 238, 0.06) |
| `--cv-surface-track` | — | #efefef | #2a2a2a |
| `--cv-scrim` | — | rgba(4, 4, 4, 0.24) | rgba(0, 0, 0, 0.64) |
| `--cv-ink` | — | rgba(5, 5, 5, 0.8) | #f4f4f3 |
| `--cv-ink-muted` | — | rgba(5, 5, 5, 0.6) | rgba(243, 243, 243, 0.6) |
| `--cv-rule` | — | rgba(0, 0, 0, 0.06) | rgba(238, 238, 238, 0.06) |
| `--cv-rule-strong` | — | rgba(10, 10, 10, 0.1) | rgba(245, 245, 245, 0.1) |
| `--cv-rule-control` | — | rgba(7, 7, 7, 0.15) | rgba(242, 242, 242, 0.15) |
| `--cv-rule-button` | — | rgba(7, 7, 7, 0.15) | rgba(242, 242, 242, 0.15) |
| `--cv-primary` | — | #3d3d3d | #dcdcdb |
| `--cv-primary-hover` | — | #4a4a4a | #e8e8e7 |
| `--cv-primary-edge` | — | rgba(0, 0, 0, 0.55) | rgba(255, 255, 255, 0.22) |
| `--cv-primary-ink` | — | #ffffff | #1a1a1a |
| `--cv-primary-finish` | — | linear-gradient(#6b6b6b, #3d3d3d 50%, #232323) | linear-gradient(#fbfbfa, #dcdcdb 50%, #bdbdbc) |
| `--cv-primary-finish-hover` | — | linear-gradient(#737373, #494949 50%, #2e2e2e) | linear-gradient(#ffffff, #e8e8e7 50%, #cbcbca) |
| `--cv-button` | — | #ffffff | #1f1f1f |
| `--cv-button-hover` | — | #f8f8f8 | #262626 |
| `--cv-accent` | — | rgba(5, 5, 5, 0.8) | #f4f4f3 |
| `--cv-accent-hover` | — | #050505 | #f4f4f3 |
| `--cv-accent-ink` | — | #ffffff | #050505 |
| `--cv-accent-soft` | — | rgba(10, 10, 10, 0.1) | rgba(245, 245, 245, 0.1) |
| `--cv-indicator` | — | #050505 | #f4f4f3 |
| `--cv-focus` | — | rgba(5, 5, 5, 0.8) | #f4f4f3 |
| `--cv-check` | — | #1d1d1d | #ffffff |
| `--cv-check-edge` | — | #1d1d1d | #ffffff |
| `--cv-check-ink` | — | #ffffff | #050505 |
| `--cv-highlight` | — | #8a5a00 | #f5c065 |
| `--cv-highlight-soft` | — | #fbf0d9 | #2a2010 |
| `--cv-gain` | — | #1a7640 | #6fd69a |
| `--cv-gain-soft` | — | #e6f4ea | #13261a |
| `--cv-loss` | — | #b23c29 | #f2917f |
| `--cv-loss-soft` | — | #fbe9e5 | #2c1714 |
| `--cv-loss-ink` | — | #ffffff | #050505 |
| `--cv-warning` | — | #8a5a00 | #f5c065 |
| `--cv-warning-ink` | — | #ffffff | #050505 |
| `--cv-warning-soft` | — | #fbf0d9 | #2a2010 |
| `--cv-error` | — | #b23c29 | #f2917f |
| `--cv-error-soft` | — | #fbe9e5 | #2c1714 |
| `--cv-shadow-card` | — | 0 0 0 3px #f1f1f0, 0 0 0 4px rgba(5, 5, 5, 0.06) | 0 0 0 3px #161616, 0 0 0 4px rgba(244, 244, 243, 0.06) |
| `--cv-shadow-button` | — | inset 0 1px 0 rgba(255, 255, 255, 0.3) | inset 0 1px 0 rgba(255, 255, 255, 0.9) |
| `--cv-shadow-raised` | — | 0 0 0 3px #f1f1f0, 0 0 0 4px rgba(5, 5, 5, 0.1) | 0 0 0 3px #161616, 0 0 0 4px rgba(244, 244, 243, 0.1) |
| `--cv-shadow-overlay` | — | 0 0 0 3px #f1f1f0, 0 0 0 4px rgba(5, 5, 5, 0.1), 0 16px 32px -12px rgba(5, 5, 5, 0.18) | 0 0 0 3px #161616, 0 0 0 4px rgba(244, 244, 243, 0.1), 0 16px 32px -12px rgba(0, 0, 0, 0.7) |
| `--cv-chart-main` | — | #373737 | #f4f4f3 |
| `--cv-chart-compare` | — | #8a8a8a | #8f8f8e |
| `--cv-chart-1` | — | #373737 | #f4f4f3 |
| `--cv-chart-2` | — | #8a8a8a | #8f8f8e |
| `--cv-chart-3` | — | #2c9a59 | #3fbf75 |
| `--cv-chart-4` | — | #b8750a | #f0a531 |
| `--cv-chart-5` | — | #e35e49 | #ec6f5a |
| `--cv-chart-6` | — | #5f5f5f | #bdbdbc |
| `--cv-chart-area-from` | — | rgba(58, 58, 58, 0.12) | rgba(247, 247, 247, 0.12) |
| `--cv-chart-area-to` | — | rgba(0, 0, 0, 0) | rgba(0, 0, 0, 0) |
| `--cv-brand` | — | #111111 | #161616 |
| `--cv-brand-ink` | — | #f4f4f3 | #f4f4f3 |
| `--cv-brand-ink-muted` | — | #b4b4b3 | #b4b4b3 |
| `--cv-brand-ink-subtle` | — | #939392 | #939392 |
| `--cv-brand-line` | — | #8f8f8f | #8f8f8f |
| `--cv-brand-icon` | — | #f4f4f3 | #f4f4f3 |
| `--cv-seal` | — | #2b2b2b | #2b2b2b |
| `--cv-seal-ring` | — | #8f8f8f | #8f8f8f |
| `--cv-seal-ink` | — | #ffffff | #ffffff |

Selectors: `aid font it names first. passbook.css explains the roles. */ [data-look="glaze"]`, `[data-look="glaze"]`, `[data-look="glaze"][data-theme="dark"]`

### A.5 lime — `styles/themes/lime.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Hanken Grotesk Variable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif | — | — |
| `--cv-font-display` | var(--cv-font-text) | — | — |
| `--cv-font-code` | ui-monospace, "SF Mono", Menlo, Consolas, monospace | — | — |
| `--cv-font-label` | var(--cv-font-text) | — | — |
| `--cv-font-control` | var(--cv-font-text) | — | — |
| `--cv-weight-strong` | 600 | — | — |
| `--cv-weight-display` | 600 | — | — |
| `--cv-tracking-display` | -0.01em | — | — |
| `--cv-text-2xs` | 11px | — | — |
| `--cv-text-xs` | 12px | — | — |
| `--cv-label-case` | none | — | — |
| `--cv-label-spread` | 0 | — | — |
| `--cv-control-case` | none | — | — |
| `--cv-control-tracking` | 0em | — | — |
| `--cv-radius-control` | 9999px | — | — |
| `--cv-radius-field` | 12px | — | — |
| `--cv-radius-card` | 16px | — | — |
| `--cv-radius-box` | 12px | — | — |
| `--cv-radius-popup` | 16px | — | — |
| `--cv-radius-item` | 8px | — | — |
| `--cv-radius-track` | 12px | — | — |
| `--cv-radius-badge` | 9999px | — | — |
| `--cv-focus-width` | 2px | — | — |
| `--cv-total-rule` | 1px solid | — | — |
| `--cv-surface` | — | #ffffff | #0e0e0c |
| `--cv-rail` | — | #ffffff | #0e0e0c |
| `--cv-surface-raised` | — | #f6f5f2 | #1a1a17 |
| `--cv-surface-sunken` | — | #efeeea | #262622 |
| `--cv-surface-hover` | — | #efeeea | #262622 |
| `--cv-surface-track` | — | #efeeea | #262622 |
| `--cv-scrim` | — | rgba(16, 16, 14, 0.5) | rgba(0, 0, 0, 0.64) |
| `--cv-ink` | — | #0f0f0d | #f4f3ee |
| `--cv-ink-muted` | — | #6b6a63 | #9a9890 |
| `--cv-rule` | — | #e6e4df | #2e2e29 |
| `--cv-rule-strong` | — | #cfcdc6 | #3f3f39 |
| `--cv-rule-control` | — | #85827a | #8a8880 |
| `--cv-rule-button` | — | #cfcdc6 | #3f3f39 |
| `--cv-primary` | — | #e4f222 | #cad649 |
| `--cv-primary-hover` | — | #e4f42c | #d6e262 |
| `--cv-primary-edge` | — | #c4d211 | #bac534 |
| `--cv-primary-ink` | — | #0f0f0d | #0f0f0d |
| `--cv-primary-finish` | — | linear-gradient(rgba(255, 255, 255, 0.3), rgba(255, 255, 255, 0) 45%), radial-gradient(70% 60% at 50% 115%, rgba(255, 255, 255, 0.32), rgba(255, 255, 255, 0) 70%), linear-gradient(#dbec1c, #f6ff7c) | linear-gradient(rgba(255, 255, 255, 0.07), rgba(255, 255, 255, 0) 45%), radial-gradient(70% 60% at 50% 115%, rgba(255, 255, 255, 0.08), rgba(255, 255, 255, 0) 70%), linear-gradient(#c2cd3f, #d1e376) |
| `--cv-primary-finish-hover` | — | linear-gradient(rgba(255, 255, 255, 0.3), rgba(255, 255, 255, 0) 45%), radial-gradient(70% 60% at 50% 115%, rgba(255, 255, 255, 0.32), rgba(255, 255, 255, 0) 70%), linear-gradient(#e4f42c, #faff9c) | linear-gradient(rgba(255, 255, 255, 0.07), rgba(255, 255, 255, 0) 45%), radial-gradient(70% 60% at 50% 115%, rgba(255, 255, 255, 0.08), rgba(255, 255, 255, 0) 70%), linear-gradient(#c8d447, #d8e983) |
| `--cv-button` | — | #ffffff | #262622 |
| `--cv-button-hover` | — | #efeeea | #32322d |
| `--cv-accent` | — | #0f0f0d | #f4f3ee |
| `--cv-accent-hover` | — | #0f0f0d | #f4f3ee |
| `--cv-accent-ink` | — | #ffffff | #0f0f0d |
| `--cv-accent-soft` | — | #f5f9c4 | #2b2e0c |
| `--cv-indicator` | — | #0f0f0d | #f4f3ee |
| `--cv-focus` | — | #7c8700 | #cad649 |
| `--cv-check` | — | #e4f222 | #cad649 |
| `--cv-check-edge` | — | #7c8700 | #cad649 |
| `--cv-check-ink` | — | #0f0f0d | #0f0f0d |
| `--cv-highlight` | — | #8a5200 | #ffc85c |
| `--cv-highlight-soft` | — | #fff3d6 | #2e2209 |
| `--cv-gain` | — | #17703a | #6ee79b |
| `--cv-gain-soft` | — | #e5f5ea | #12281a |
| `--cv-loss` | — | #b42323 | #ff8a8a |
| `--cv-loss-soft` | — | #fdebeb | #2d1415 |
| `--cv-loss-ink` | — | #ffffff | #0f0f0d |
| `--cv-warning` | — | #8a5200 | #ffc85c |
| `--cv-warning-ink` | — | #ffffff | #0f0f0d |
| `--cv-warning-soft` | — | #fff3d6 | #2e2209 |
| `--cv-error` | — | #b42323 | #ff8a8a |
| `--cv-error-soft` | — | #fdebeb | #2d1415 |
| `--cv-shadow-card` | — | 0 1px 2px rgba(40, 36, 20, 0.06), 0 1px 1px rgba(40, 36, 20, 0.04) | 0 1px 2px rgba(0, 0, 0, 0.4) |
| `--cv-shadow-button` | — | inset 0 1px 0 rgba(255, 255, 255, 0.75), inset 0 -1.5px 2px rgba(255, 255, 255, 0.7) | inset 0 1px 0 rgba(255, 255, 255, 0.3) |
| `--cv-shadow-raised` | — | 0 8px 24px -6px rgba(40, 36, 20, 0.16), 0 2px 6px rgba(40, 36, 20, 0.06) | 0 8px 24px -6px rgba(0, 0, 0, 0.6) |
| `--cv-shadow-overlay` | — | 0 24px 48px -12px rgba(40, 36, 20, 0.24), 0 4px 12px rgba(40, 36, 20, 0.08) | 0 24px 48px -12px rgba(0, 0, 0, 0.7) |
| `--cv-chart-main` | — | #7c8700 | #cad649 |
| `--cv-chart-compare` | — | #4a4943 | #c9c7be |
| `--cv-chart-1` | — | #7c8700 | #cad649 |
| `--cv-chart-2` | — | #1b1b18 | #f4f3ee |
| `--cv-chart-3` | — | #1e8e4a | #4ade80 |
| `--cv-chart-4` | — | #b87300 | #ffb224 |
| `--cv-chart-5` | — | #2f7f86 | #6cc3ca |
| `--cv-chart-6` | — | #85827a | #9a9890 |
| `--cv-chart-area-from` | — | rgba(196, 211, 16, 0.32) | rgba(200, 216, 72, 0.18) |
| `--cv-chart-area-to` | — | rgba(0, 0, 0, 0) | rgba(0, 0, 0, 0) |
| `--cv-brand` | — | #0f0f0d | #1a1a17 |
| `--cv-brand-ink` | — | #f4f3ee | #f4f3ee |
| `--cv-brand-ink-muted` | — | #c9c7be | #c9c7be |
| `--cv-brand-ink-subtle` | — | #9a9890 | #9a9890 |
| `--cv-brand-line` | — | #cad649 | #cad649 |
| `--cv-brand-icon` | — | #e4f222 | #e4f222 |
| `--cv-seal` | — | #e4f222 | #e4f222 |
| `--cv-seal-ring` | — | #7c8700 | #7c8700 |
| `--cv-seal-ink` | — | #0f0f0d | #0f0f0d |

Selectors: `lours, so those are ours. passbook.css explains the roles. */ [data-look="lime"]`, `[data-look="lime"]`, `[data-look="lime"][data-theme="dark"]`

### A.6 sodium — `styles/themes/sodium.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Inter", ui-sans-serif, system-ui, -apple-system, "Segoe UI", sans-serif | — | — |
| `--cv-font-display` | var(--cv-font-text) | — | — |
| `--cv-font-code` | "Commit Mono", ui-monospace, "SF Mono", Menlo, Consolas, monospace | — | — |
| `--cv-font-label` | var(--cv-font-code) | — | — |
| `--cv-font-control` | var(--cv-font-code) | — | — |
| `--cv-weight-strong` | 400 | — | — |
| `--cv-weight-display` | 400 | — | — |
| `--cv-tracking-display` | -0.035em | — | — |
| `--cv-text-2xs` | 11px | — | — |
| `--cv-text-xs` | 12px | — | — |
| `--cv-label-case` | uppercase | — | — |
| `--cv-label-spread` | 0.6 | — | — |
| `--cv-control-case` | uppercase | — | — |
| `--cv-control-tracking` | 0.05em | — | — |
| `--cv-radius-control` | 0px | — | — |
| `--cv-radius-field` | 0px | — | — |
| `--cv-radius-card` | 0px | — | — |
| `--cv-radius-box` | 0px | — | — |
| `--cv-radius-popup` | 0px | — | — |
| `--cv-radius-item` | 0px | — | — |
| `--cv-radius-track` | 0px | — | — |
| `--cv-radius-badge` | 0px | — | — |
| `--cv-focus-width` | 2px | — | — |
| `--cv-total-rule` | 1px solid | — | — |
| `--cv-surface` | — | #ffffff | #141412 |
| `--cv-rail` | — | #fafaf7 | #1c1b19 |
| `--cv-surface-raised` | — | #ffffff | #141412 |
| `--cv-surface-sunken` | — | #fafaf7 | #1c1b19 |
| `--cv-surface-hover` | — | rgba(26, 26, 26, 0.04) | rgba(255, 255, 230, 0.04) |
| `--cv-surface-track` | — | #f4f3ee | #22211e |
| `--cv-scrim` | — | rgba(22, 22, 19, 0.32) | rgba(0, 0, 0, 0.64) |
| `--cv-ink` | — | #161512 | #f5f3ee |
| `--cv-ink-muted` | — | #55524a | #c4c0b6 |
| `--cv-rule` | — | #efede6 | #22211e |
| `--cv-rule-strong` | — | #e2dfd5 | #2c2a25 |
| `--cv-rule-control` | — | #8a8478 | #736d61 |
| `--cv-rule-button` | — | #e2dfd5 | #2c2a25 |
| `--cv-primary` | — | #ffd400 | #3a3107 |
| `--cv-primary-hover` | — | #ffdf3d | #4a3f09 |
| `--cv-primary-edge` | — | #d9b400 | #ffd400 |
| `--cv-primary-ink` | — | #161512 | #ffd400 |
| `--cv-primary-finish` | — | radial-gradient(95% 140% at 50% 150%, rgba(255, 255, 255, 0.55), rgba(255, 255, 255, 0) 68%), linear-gradient(rgba(255, 255, 255, 0.25), rgba(255, 255, 255, 0) 40%) | radial-gradient(95% 140% at 50% 150%, rgba(255, 212, 0, 0.22), rgba(255, 212, 0, 0) 68%), linear-gradient(rgba(255, 212, 0, 0.1), rgba(255, 212, 0, 0) 40%) |
| `--cv-primary-finish-hover` | — | radial-gradient(95% 140% at 50% 150%, rgba(255, 255, 255, 0.85), rgba(255, 255, 255, 0) 68%), linear-gradient(rgba(255, 255, 255, 0.38), rgba(255, 255, 255, 0) 40%) | radial-gradient(95% 140% at 50% 150%, rgba(255, 212, 0, 0.36), rgba(255, 212, 0, 0) 68%), linear-gradient(rgba(255, 212, 0, 0.16), rgba(255, 212, 0, 0) 40%) |
| `--cv-button` | — | #f8f7f3 | #181715 |
| `--cv-button-hover` | — | #fefefd | #21201e |
| `--cv-accent` | — | #7a5d00 | #ffd400 |
| `--cv-accent-hover` | — | #7a5d00 | #ffd400 |
| `--cv-accent-ink` | — | #ffffff | #141412 |
| `--cv-accent-soft` | — | #fff4bf | #3a3107 |
| `--cv-indicator` | — | #c9a700 | #ffd400 |
| `--cv-focus` | — | #7a5d00 | #ffd400 |
| `--cv-check` | — | #ffd400 | #3a3107 |
| `--cv-check-edge` | — | #a88c00 | #ffd400 |
| `--cv-check-ink` | — | #161512 | #ffd400 |
| `--cv-highlight` | — | #7a5d00 | #ffd400 |
| `--cv-highlight-soft` | — | #fff4bf | #3a3107 |
| `--cv-gain` | — | #2c6a3a | #8cc79a |
| `--cv-gain-soft` | — | #e8f2ea | #17271b |
| `--cv-loss` | — | #b3261e | #ff6b57 |
| `--cv-loss-soft` | — | #fdecea | #3a1915 |
| `--cv-loss-ink` | — | #ffffff | #141412 |
| `--cv-warning` | — | #a14b00 | #ff9a52 |
| `--cv-warning-ink` | — | #ffffff | #141412 |
| `--cv-warning-soft` | — | #fdeee0 | #33200f |
| `--cv-error` | — | #b3261e | #ff6b57 |
| `--cv-error-soft` | — | #fdecea | #3a1915 |
| `--cv-shadow-card` | — | none | none |
| `--cv-shadow-button` | — | none | none |
| `--cv-shadow-raised` | — | none | none |
| `--cv-shadow-overlay` | — | 0 0 0 1px #8a8478 | 0 0 0 1px #736d61 |
| `--cv-chart-main` | — | #a88c00 | #ffd400 |
| `--cv-chart-compare` | — | #2e3a4a | #7f97b8 |
| `--cv-chart-1` | — | #a88c00 | #ffd400 |
| `--cv-chart-2` | — | #2e3a4a | #7f97b8 |
| `--cv-chart-3` | — | #8a8478 | #8f8a76 |
| `--cv-chart-4` | — | #5b4a1a | #ebdc9c |
| `--cv-chart-5` | — | #c25e00 | #ff9a52 |
| `--cv-chart-6` | — | #2c6a3a | #8cc79a |
| `--cv-chart-area-from` | — | rgba(255, 211, 0, 0.32) | rgba(255, 211, 0, 0.18) |
| `--cv-chart-area-to` | — | rgba(0, 0, 0, 0) | rgba(0, 0, 0, 0) |
| `--cv-brand` | — | #161512 | #161512 |
| `--cv-brand-ink` | — | #f5f3ee | #f5f3ee |
| `--cv-brand-ink-muted` | — | #c4c0b6 | #c4c0b6 |
| `--cv-brand-ink-subtle` | — | #a19c90 | #a19c90 |
| `--cv-brand-line` | — | #ffd400 | #ffd400 |
| `--cv-brand-icon` | — | #ffd400 | #ffd400 |
| `--cv-seal` | — | #ffd400 | #ffd400 |
| `--cv-seal-ring` | — | #7a5d00 | #7a5d00 |
| `--cv-seal-ink` | — | #161512 | #161512 |

Selectors: `that can be told apart. passbook.css explains the roles. */ [data-look="sodium"]`, `[data-look="sodium"]`, `[data-look="sodium"][data-theme="dark"]`

### A.7 contrast — `styles/themes/contrast.css`

| Token | Shared (both modes) | Light | Dark |
|---|---|---|---|
| `--cv-font-text` | "Inter", system-ui, -apple-system, sans-serif | — | — |
| `--cv-font-display` | var(--cv-font-text) | — | — |
| `--cv-font-code` | "IBM Plex Mono", ui-monospace, SFMono-Regular, monospace | — | — |
| `--cv-font-label` | var(--cv-font-text) | — | — |
| `--cv-font-control` | var(--cv-font-text) | — | — |
| `--cv-weight-strong` | 600 | — | — |
| `--cv-weight-display` | 600 | — | — |
| `--cv-tracking-display` | -0.02em | — | — |
| `--cv-text-2xs` | 12px | — | — |
| `--cv-text-xs` | 12px | — | — |
| `--cv-label-case` | none | — | — |
| `--cv-label-spread` | 0 | — | — |
| `--cv-control-case` | none | — | — |
| `--cv-control-tracking` | 0em | — | — |
| `--cv-radius-control` | 6px | — | — |
| `--cv-radius-field` | 6px | — | — |
| `--cv-radius-card` | 8px | — | — |
| `--cv-radius-box` | 6px | — | — |
| `--cv-radius-popup` | 8px | — | — |
| `--cv-radius-item` | 4px | — | — |
| `--cv-radius-track` | 6px | — | — |
| `--cv-radius-badge` | 4px | — | — |
| `--cv-focus-width` | 3px | — | — |
| `--cv-total-rule` | 2px solid | — | — |
| `--cv-surface` | — | #ffffff | #000000 |
| `--cv-rail` | — | #ffffff | #000000 |
| `--cv-surface-raised` | — | #ffffff | #0c0c0c |
| `--cv-surface-sunken` | — | #f0f0f0 | #1c1c1c |
| `--cv-surface-hover` | — | #e4e4e4 | #2b2b2b |
| `--cv-surface-track` | — | #e4e4e4 | #2b2b2b |
| `--cv-scrim` | — | rgba(0, 0, 0, 0.6) | rgba(0, 0, 0, 0.75) |
| `--cv-ink` | — | #000000 | #ffffff |
| `--cv-ink-muted` | — | #393939 | #d0d0d0 |
| `--cv-rule` | — | #888888 | #696969 |
| `--cv-rule-strong` | — | #595959 | #9a9a9a |
| `--cv-rule-control` | — | #1a1a1a | #d0d0d0 |
| `--cv-rule-button` | — | #1a1a1a | #d0d0d0 |
| `--cv-primary` | — | #013db0 | #a9c7ff |
| `--cv-primary-hover` | — | #012a7a | #d3e2ff |
| `--cv-primary-edge` | — | #013db0 | #a9c7ff |
| `--cv-primary-ink` | — | #ffffff | #000000 |
| `--cv-primary-finish` | — | none | none |
| `--cv-primary-finish-hover` | — | none | none |
| `--cv-button` | — | #ffffff | #0c0c0c |
| `--cv-button-hover` | — | #e4e4e4 | #2b2b2b |
| `--cv-accent` | — | #013db0 | #a9c7ff |
| `--cv-accent-hover` | — | #012a7a | #d3e2ff |
| `--cv-accent-ink` | — | #ffffff | #000000 |
| `--cv-accent-soft` | — | #e3ecff | #10254f |
| `--cv-indicator` | — | #013db0 | #a9c7ff |
| `--cv-focus` | — | #000000 | #ffd84d |
| `--cv-check` | — | #013db0 | #a9c7ff |
| `--cv-check-edge` | — | #013db0 | #a9c7ff |
| `--cv-check-ink` | — | #ffffff | #000000 |
| `--cv-highlight` | — | #634103 | #ffd27a |
| `--cv-highlight-soft` | — | #fff3da | #33260a |
| `--cv-gain` | — | #05532e | #7be0a0 |
| `--cv-gain-soft` | — | #e2f5ea | #0c2e1a |
| `--cv-loss` | — | #950107 | #ffb0a6 |
| `--cv-loss-soft` | — | #ffeceb | #431210 |
| `--cv-loss-ink` | — | #ffffff | #000000 |
| `--cv-warning` | — | #634103 | #ffd27a |
| `--cv-warning-ink` | — | #ffffff | #000000 |
| `--cv-warning-soft` | — | #fff3da | #33260a |
| `--cv-error` | — | #950107 | #ffb0a6 |
| `--cv-error-soft` | — | #ffeceb | #431210 |
| `--cv-shadow-card` | — | none | none |
| `--cv-shadow-button` | — | none | none |
| `--cv-shadow-raised` | — | 0 0 0 1px #000000 | 0 0 0 1px #ffffff |
| `--cv-shadow-overlay` | — | 0 0 0 1px #000000 | 0 0 0 1px #ffffff |
| `--cv-chart-main` | — | #013db0 | #89b2fe |
| `--cv-chart-compare` | — | #b53e20 | #ffa07a |
| `--cv-chart-1` | — | #013db0 | #89b2fe |
| `--cv-chart-2` | — | #b53e20 | #ffa07a |
| `--cv-chart-3` | — | #047554 | #7ac193 |
| `--cv-chart-4` | — | #875f02 | #e0bd6a |
| `--cv-chart-5` | — | #b0377b | #f29cc6 |
| `--cv-chart-6` | — | #7d4dbe | #c3a8f5 |
| `--cv-chart-area-from` | — | rgba(1, 61, 176, 0.14) | rgba(137, 178, 254, 0.22) |
| `--cv-chart-area-to` | — | rgba(1, 61, 176, 0) | rgba(137, 178, 254, 0) |
| `--cv-brand` | — | #000000 | #000000 |
| `--cv-brand-ink` | — | #ffffff | #ffffff |
| `--cv-brand-ink-muted` | — | #e0e0e0 | #e0e0e0 |
| `--cv-brand-ink-subtle` | — | #c7c7c7 | #c7c7c7 |
| `--cv-brand-line` | — | #ffffff | #ffffff |
| `--cv-brand-icon` | — | #ffd84d | #ffd84d |
| `--cv-seal` | — | #000000 | #000000 |
| `--cv-seal-ring` | — | #ffd84d | #ffd84d |
| `--cv-seal-ink` | — | #ffffff | #ffffff |

Selectors: `ries * meaning alone. passbook.css explains the roles. */ [data-look="contrast"]`, `[data-look="contrast"]`, `[data-look="contrast"][data-theme="dark"]`

---

## Appendix B — Source file inventory (evidence index)

Non-test files audited, grouped. Test files (`*.test.tsx/ts`, ~90) were used only as behaviour hints; `api/schema.d.ts` is generated API types (data shapes, not UI).

- `pages/`: `AuthScreen.tsx`, `DataHealthPage.tsx`, `HoldingsPage.tsx`, `InboxPage.tsx`, `OverlapRiskPage.tsx`, `OverviewPage.tsx`, `ReconcilePage.tsx`, `SettingsPage.tsx`, `TaxPage.tsx`
- `components/shell/`: `AppShell.tsx`, `RightPanel.tsx`, `SessionEnded.tsx`
- `components/overview/`: `OverviewAllocation.tsx`, `OverviewAllocationTable.tsx`, `OverviewFreshness.tsx`, `OverviewHero.tsx`, `OverviewMarginNotes.tsx`, `OverviewMovers.tsx`, `OverviewOnboarding.tsx`, `OverviewPerformanceChart.tsx`, `OverviewPluginCards.tsx`, `OverviewRecentActivity.tsx`, `OverviewSectionEmpty.tsx`, `OverviewTopHoldings.tsx`, `UpdateNotice.tsx`
- `components/holdings/`: `CorporateActions.tsx`, `CostEntryForm.tsx`, `EventEditFields.tsx`, `FixedDepositDetails.tsx`, `Fmv2018Panel.tsx`, `HoldingDetailDangerZone.tsx`, `HoldingDetailLots.tsx`, `HoldingDetailPanel.tsx`, `HoldingDetailPriceChart.tsx`, `HoldingDetailSummary.tsx`, `HoldingDetailTransactions.tsx`, `HoldingEventEditForm.tsx`, `HoldingsEventEditForm.tsx`, `HoldingsEventsTab.tsx`, `HoldingsLotsTab.tsx`, `HoldingsPositionsTab.tsx`, `ManualEventFields.tsx`, `ManualEventPanel.tsx`, `SgbDetailsPanel.tsx`, `TaxClassPanel.tsx`
- `components/inbox/`: `ColumnMappingPanel.tsx`, `ContributeRecipeModal.tsx`, `HoldingImpactList.tsx`, `InboxAlertsTab.tsx`, `InboxHistoryTab.tsx`, `InboxPreview.tsx`, `InboxPreviewItem.tsx`, `InboxReviewTab.tsx`, `InboxStaleBanner.tsx`, `InboxUploadTab.tsx`, `RequestPane.tsx`, `ReviewParts.tsx`, `UnknownFileGuidance.tsx`, `reviewGrid.css`
- `components/tax/`: `AnnouncedDividends.tsx`, `ExitLoadTerms.tsx`, `ForeignAssetsTab.tsx`, `ForeignTax.tsx`, `HarvestCards.tsx`, `RuleDetails.tsx`, `TaxHarvestTab.tsx`, `TaxIncomeView.tsx`, `TaxIncompleteSection.tsx`, `TaxPanPicker.tsx`, `TaxRealizedTab.tsx`, `TaxSpeculativeSection.tsx`
- `components/overlap/`: `FundLookThroughTable.tsx`, `OverlapMatrix.tsx`, `PlanAuditTable.tsx`, `UncoveredHoldingsTable.tsx`, `UnderlyingStocksTable.tsx`
- `components/settings/`: `BrokerRecipesCard.tsx`, `DatabaseBackupCard.tsx`, `DiagnosticsCard.tsx`, `ExchangeRatesCard.tsx`, `FullBackupCard.tsx`, `RestoreConfirmDialog.tsx`, `SavedColumnMappingsCard.tsx`, `SecondBackupCard.tsx`, `SecondBackupEncryption.tsx`, `SettingsExtensionsTab.tsx`, `SettingsFamilyTab.tsx`, `SettingsGeneralTab.tsx`, `SettingsMcpConfig.tsx`, `SettingsMcpTab.tsx`, `SettingsPasskeysCard.tsx`, `SettingsRecoveryKeyCard.tsx`, `SettingsSecretsCard.tsx`, `SettingsSecurityTab.tsx`, `SettingsSessionsCard.tsx`, `SettingsSystemTab.tsx`, `SettingsThemeCard.tsx`, `StatementFilesCard.tsx`
- `components/nps/`: `NpsAccountForm.tsx`, `NpsChargeForm.tsx`, `NpsContributionForm.tsx`, `NpsNavForm.tsx`, `NpsPanel.tsx`, `NpsSchemeChangeForm.tsx`, `NpsSummary.tsx`, `npsShared.ts`
- `components/common/`: `BrandMark.tsx`, `CommandPalette.tsx`, `EmptyState.tsx`, `EnterRateButton.tsx`, `InfoTip.tsx`, `LedgerTable.tsx`, `LongText.tsx`, `PageLoadError.tsx`, `PanText.tsx`, `QualityBadge.tsx`, `RecoveryKeyNotice.tsx`, `ResultMessage.tsx`, `ShortfallNotice.tsx`, `ThemePicker.tsx`
- `components/money/`: `Money.tsx`
- `components/ui/`: `Badge.tsx`, `Button.tsx`, `Callout.tsx`, `Card.tsx`, `Field.tsx`, `Overlay.tsx`, `SegmentedControl.tsx`, `Select.tsx`, `Spinner.tsx`, `Switch.tsx`, `Tabs.tsx`, `cx.ts`, `icons.tsx`, `index.ts`, `lucide.ts`, `themed.tsx`
- `components/datahealth/`: `BackupHealthSection.tsx`
- `charts/`: `LedgerChart.tsx`, `dateAxis.ts`, `echartsLoader.ts`, `theme.ts`
- `design-system/`: `Gallery.tsx`, `main.tsx`
- `styles/`: `names.css`, `reset.css`, `theme.css`
- `styles/themes/`: `contrast.css`, `glaze.css`, `graphite.css`, `lime.css`, `passbook.css`, `quartz.css`, `sodium.css`
- `theme/`: `boot.js`, `fonts.ts`, `store.ts`, `themes.ts`
- `systems/`: `LICENSE`, `env.d.ts`, `index.ts`, `kit.tsx`, `reset.css`
- `hooks/`: `useAllEvents.ts`, `useAuthStatus.ts`, `useFocusTrap.ts`, `useHoldingDetail.ts`, `useHoldingsEvents.tsx`, `useInboxImport.ts`, `useLedgerData.ts`, `useMediaQuery.ts`
- `lib/`: `api.ts`, `buckets.ts`, `corporateAction.ts`, `cron.ts`, `dataHealth.ts`, `download.ts`, `duplicateEvent.ts`, `eventEdit.ts`, `holdingsPanel.ts`, `holdingsTotals.ts`, `inbox.ts`, `indianFormat.ts`, `istDate.ts`, `keyboard.ts`, `labels.ts`, `manualAccounts.ts`, `manualEntry.ts`, `monthly.ts`, `overview.ts`, `overviewCharts.ts`, `pan.ts`, `privacy.ts`, `quality.ts`, `recipeStatus.ts`, `saveKey.ts`, `settingsTabs.ts`, `signInLink.ts`, `sourceLabels.ts`, `tax.ts`, `units.ts`, `unmatched.ts`, `url.ts`, `webauthn.ts`
- Root: `App.tsx`, `main.tsx`, `assets/favicon.svg`, `assets/chavanni_import_template.csv`
- `systems/glaze|quartz|lime|sodium/`: each `app.css base.css tokens.css styles.css kit.tsx icon.tsx icons.tsx` + `ui/*` kit components + `lib/*` (see §2.3).

*End of map. Build order suggestion: §2 tokens/primitives → §1 shell → §4 Summary → §5 Holdings → §6 Inbox → §7 Tax → §8 Look-through → §9 Quality → §10 Reconcile → §11 Settings → §12 Auth, checking items off only after side-by-side comparison with web at phone + tablet + wide widths, in Passbook light/dark first, then remaining themes.*
