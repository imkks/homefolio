# Impeccable / unslop pass — v0.3.9

Audit-driven polish of v0.3.8. Functionality, data and the Midnight
Champagne direction are unchanged; no green anywhere. Craft floor read
before edits (`impeccable/reference/craft-floor.md`): contrast, spacing
rhythm, type floor, one authored motion moment, full states, copy that
names its action and recovery.

## Before → after counts

| Measure | v0.3.8 | v0.3.9 |
|---|---|---|
| ai-design-check findings (71 rules) | 0 | 0 |
| Raw `sp` / `Color(0x…)` outside tokens | 0 | 0 |
| Gradients / glow / emoji / stock icons / stock dialogs | 0 | 0 |
| `hfEntrance` call sites (mechanical cascades) | 49 | 19 (hero/first block per screen) |
| Direct `performHapticFeedback` outside `HfHaptics` | 35 | 0 |
| Copy-pasted `OutlinedTextFieldDefaults.colors` blocks | 6 | 1 (inside `hfFieldColors()`) |
| `CardTitle.copy(fontWeight = Normal)` | 7 | 0 (`HfTextStyles.Input` 15/20) |
| Redundant `tnum` copies outside Typography | 13 | 0 |
| `Label` weight overrides | 14 | 0 (SemiBold decided once) |
| Private delta implementations (Tax) | 1 | 0 (one `DeltaText`) |
| Private Filter/Sort chips (Holdings) | 2 | 0 (one `HfChip`) |
| `TextButton` sites | 3 | 0 (`QuietAction`) |
| `HorizontalDivider` sites | 2 | 0 (`Hairline()`) |
| Side-stripe bars | 2 | 0 (tint + full border) |
| MaterialTheme sites with Shapes + full colorScheme | 0/5 | 5/5 |
| Material typography slots mapped | 10/15 | 15/15 |
| Loading labels with `…` | 6 | 0 |
| "Got it" / "Net worth" / "tax-free" / "p.a." / "pts" (user copy) | present | 0 |
| Raw `error.message` shown to the user | 5 sites | 0 (startup copy-details only) |
| Entrance / tween durations | 280/300/320ms | 240ms token |
| Tests | 449 | 449 passing, 0 failures |

## What changed, by audit area

**Colour.** `enableEdgeToEdge` with `SystemBarStyle.dark` on both bars
(light-mode phones no longer get invisible icons). New
`HfColors.Outline` (= SegmentSlate) for unfocused field borders,
SecondaryButton and unselected chips (hairline failed WCAG 1.4.11);
MutedSlate `#7E8698 → #8891A5` for AA on Higher/Tint. Complete Material
`colorScheme` (no stock purple), `Shapes` at all 5 MaterialTheme sites,
button elevation 0. `DeltaText` hidden/zero is ivory with no arrow
(no direction leak, zero is not a gain); Tax's private delta deleted.
Accent demotions: shield-complete → Secondary, exempt PPF → Ivory,
Privacy heading → Ivory, version → MutedSlate, New/Added/Matched →
Ivory, fix-hints → Secondary, both side-stripe bars removed.
Range/AutoLock selected states gained a champagne border;
`OnChampagneWash` token; Icons `Color.Black` → token.

**Type.** Money never ellipsises: `KeyValueRow` values and the stray
money rows in ImportReview/Tax/Detail are fitted (`FitText`); Holdings
row value/gain dropped SectionTitle 18 → Figure 15. One fit helper with
role floors, scaled tracking and 0.5sp quantisation. Tax per-person
headroom FigureLarge 28 → SectionTitle 18; DataHealth count
DisplayFigure 36 → FigureLarge 28. `Input` token replaces the seven
`CardTitle.copy(Normal)` sites and the FMV/search field styles; Label
weight decided once; all 15 Material typography slots mapped; tab
weight constant; Caption/Mono tracking +0.1.

**Layout.** Private ledger rows (Tax candidate, Detail lot/event,
ImportReview rows) fit/stack like `KeyValueRow`; Settings ManageRow
caps lines and stacks actions when narrow; EmptyState scrolls;
ScopeChips cap name/identifier and scroll the selected chip into view;
Tax uses the 48dp hide-amounts icon button; header title edge reserved
below 360dp and Detail subtitle indent fixed to the title edge;
DataHealth double padding removed (40 → 20dp edge), entry row geometry
matches MoreRow, chevron −1dp; safe-drawing insets and a centred
640dp max content width; 8dp between Archive/Edit, Edit/Remove,
Add/eye and in ApplyAll (vertical too); chart plot inset unified at
8dp with the readout line always reserved; ratio fields stay two
columns; Inbox checkbox offset/nesting fixed (single toggleable node).

**Icons/details.** One `HfChip` (Holdings filter/sort and Range use
it); shared `HfTextField`/`hfFieldColors` (six colour blocks deleted);
More/DataHealth icon tiles dropped, `HfIconTile` kept for FirstRun;
DropdownMenu shadow/tonal elevation 0; three TextButtons →
QuietAction; back button clipped to ControlRadius; arch inner line is
visible SegmentSlate with size-scaled stroke, DataHealth 20dp mark
fixed, `StartupArchSize`/`ArchMark` alias deleted; `BarRadius` token;
asset mix has six distinct segment colours; chart grid/wash/dot
unified, legend swatch is a line sample, empty chart says so,
crosshair is MutedSlate; ledger/tab ripples clipped; `Hairline()`
everywhere.

**Copy.** Privacy consent names AMFI/NSE public files plus mfapi.in
and Yahoo Finance, drops "nothing personal ever", and discloses the
500-request log cap. "Latest price:" uses the real price date (or says
none is stored). "Net worth" → "Portfolio value" with an
excludes-unpriced line; day change is "since previous prices". Raw
errors replaced with plain, actionable text (import/undo/backup/lock).
Parser warnings are plain language under "Check these before adding".
Tax disclaimer sits above headroom, "tax-free" → exemption wording,
estimated tax always shown and labelled. Delete-statement-files is an
info row; backup location is Privacy centre only. Commit → add,
scope → people/shown, events → transactions, closed positions →
fully sold holdings, holder → person, plurals fixed, pts →
percentage points, p.a. → a year, numbers-basis captions added,
Settings' four privacy rows collapsed to one, reassurance deduped.
Loading labels lose `…`; buttons name their object (Back to Inbox,
Save backup/person/account/tax details, Open/Share/Replace/Merge
backup, Add holding/transaction); Got it → Close.

**Motion/states/a11y.** `hfEntrance` runs once per screen on the
hero/first block, is invisible and non-interactive until shown,
honours reduced motion (animator scale 0) and caps stagger at 160ms.
Lock unknown → loading (not the lock screen); authenticating disables
and relabels Unlock; double haptics removed. Summary/DataHealth
loading ≠ empty (`LedgerLoadingState`, no live actions); Detail
loading vs missing; ImportReview never fabricates a preview;
DataHealth has retry. Startup error has Try again + Copy details;
loading shows no checkpoint/version. Haptics centralised in
`HfHaptics` (confirm/reject/scrub tick), navigation silent. Headings
in headers/SectionTitle/EmptyState/HfDialog, arch decorative, live
regions on status/errors, tabs selectable, checkbox/switch single
node. FirstRun doors disable while busy; busy disables the import
decision surface and dialog dismiss. Durations unified at 240ms;
portfolio figure snaps its first value; scrub haptics throttled.

## Deferred

- ScopeChips keep their custom chip (masked PAN in mono beside the
  name does not fit `HfChip`'s single label); Range/Holdings use
  `HfChip`.
- NeedsReview include switch keeps its visible Included/Excluded
  caption as a separate text node (the switch itself is one node).
- On-device visual verification still pending (no device in this
  environment); layout fixes are code-audited at 320dp / font_scale
  1.3 assumptions from the audit.
- Release R8/AAB/signing and the Homefolio name decision remain open
  from earlier releases.
