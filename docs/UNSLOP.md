# Homefolio unslop — v0.2.0 (26 Dec 2026)

Unslop skill by Damir Sokolovsky (@heydamir), CC-BY-4.0. Keshav: "ui ux is so
sloppy… come up with better design, this is very basic" — full 9-pass run,
no approval wait, brand kept.

## Direction (5 lines)
- **Product.** A private family wealth ledger for India, kept at home on the phone — no account, no server.
- **Character.** Calm, exact, warm.
- **World.** Ink and ledger paper at night, brass fittings, a house arch.
- **Moments.** One per screen: Summary net-worth serif figure + crafted chart; Holdings total strip; Detail value + chart; Import new-count figure; Tax 112A headroom figure; Privacy "what left this phone" ledger.
- **Signature.** Double-arch mark (from the app icon) + ledger hairlines + serif tabular figures. Gains champagne ▲, losses muted rose ▼, no green anywhere.

## Audit (before)
Off-grid dp values (6/7/10/13/14/18/22) throughout; 8 corner radii (5–22dp,
pill monotony); 19 font sizes incl. 13/15/17/19/21; card-per-row monotony;
Material filled icons mixed with ●/○ nav dingbats and a ⌂; QualityBadge
glowing pills; 3 equal count cards with +/=/!; no motion language; no
haptics; figures not tabular; empty states plain text; chart basic.

## Passes (before → after)
1. **Spacing.** All spacing on 4dp grid (HfSpace tokens); remaining
   non-multiples are 1dp hairlines, 1.5dp icon stroke, chart strokes/dots.
2. **Color.** One ink ramp + champagne accent used once per screen; hairlines
   #262E47; no gradients/glow/shadows; contrast AA verified (muted 4.7:1+,
   champagne 7.6:1, rose 5.3:1).
3. **Icons.** Own thin-line set `HfIcons` (1.5 stroke, 24 grid, 20dp):
   summary arch, holdings leaves, inbox, more, search, add, back, eye,
   lock, shield, chart, doc, settings, chevron, check, x, refresh, share,
   trash, edit. Material icons 8 → 0, dingbats → 0, emoji 0.
4. **Copy.** Sentence case, plain, no exclamation, honest labels
   ("Preview …" exports, "Nothing has left yet", "Nothing personal, ever").
5. **Type.** 7-step scale (12/14/16/20/24/28/40 display), weights
   Normal/Medium/SemiBold, serif tabular figures everywhere money shows.
6. **Layout.** Ledger rows with hairlines replace card-per-row; one bright
   moment per screen, quiet chrome; arch-topped hero cards.
7. **Details.** Nested radii: cards 16, controls 12, inner 8, chips pill
   only; quiet status text instead of badges; segmented controls distinct
   from filter pills; chart: muted ledger grid, champagne 2dp line, end
   dot, draw-in; asset mix one stacked bar + ranked legend.
8. **Visuals.** Double-arch signature on first-run, empty states, lock,
   loading; designed empty states (arch + plain copy + one action).
9. **Motion.** One easing FastOutSlowIn, 240/280ms; entrance fade+8dp rise
   once, staggered; net-worth number tween; haptics on primary/selection/
   commit; no loops/bounce.

## Accessibility
48dp targets, TalkBack merged row descriptions with spoken values, hidden
amounts hidden from TalkBack too, radio semantics on selectors, live regions
on status/error, large-text wrapping (no ellipsis), colour never sole signal.

## Verification
BUILD SUCCESSFUL; 214/214 tests (core 165 + app 49, incl. init-order
regression); v0.2.0/versionCode 4; APK 42MB. Visual parity is code-audited
against Stitch Midnight Champagne screens — on-device check still Keshav's.
Functionality/callbacks preserved per-stream diff checks; no dead buttons.
