# Fonts — Homefolio Android

Bundled typefaces for the Midnight Champagne design. Wired in
`ui/components/Typography.kt` (`HomefolioSerif`, `HomefolioSans`,
`HomefolioMono`, `HfFigureStyles`) and exposed to existing screens through
`HfType.Display/Body/Mono` in `Tokens.kt`. Downloaded 25 Dec 2026.

## Families and roles

| Family | Role | Weights bundled | Upstream |
| --- | --- | --- | --- |
| Source Serif 4 | Display headlines, money figures | Regular 400, SemiBold 600 | Variable font, version 4.004 |
| Inter | Body / UI text | Regular 400, Medium 500, SemiBold 600 | Variable font, version 4.001 |
| IBM Plex Mono | Codes, ISINs, labels | Regular 400, Medium 500 | Static fonts, version 2.3 |

## Sources (official Google Fonts repository)

All files from `github.com/google/fonts` (the same files served by
fonts.google.com), `main` branch at download time:

- Source Serif 4 VF: https://github.com/google/fonts/raw/main/ofl/sourceserif4/SourceSerif4%5Bopsz%2Cwght%5D.ttf
  (upstream SHA-256 `97b2d4da6e3cb494b5a1e66ae176914d852ccabef49e0c02c0df25f3e39aca0b`, 1,209,508 bytes;
  axes `wght` 200–900, `opsz` 8–60)
- Inter VF: https://github.com/google/fonts/raw/main/ofl/inter/Inter%5Bopsz%2Cwght%5D.ttf
  (upstream SHA-256 `29160a80ff49ddcab2c97711247e08b1fab27a484a329ce8b813d820dc559031`, 876,576 bytes;
  axes `opsz` 14–32, `wght` 100–900)
- IBM Plex Mono Regular: https://github.com/google/fonts/raw/main/ofl/ibmplexmono/IBMPlexMono-Regular.ttf
  (upstream SHA-256 `6a3412f058c7d8dfd9170c41e85ade48e5156ecb89356110ca57a0a27734af46`, 135,580 bytes)
- IBM Plex Mono Medium: https://github.com/google/fonts/raw/main/ofl/ibmplexmono/IBMPlexMono-Medium.ttf
  (upstream SHA-256 `a9b4c49bb299e05b5f6c481e7fb5e78943d2793249a0c8874ab574a2d1ea6755`, 136,704 bytes)
- Licences: `ofl/sourceserif4/OFL.txt`, `ofl/inter/OFL.txt`,
  `ofl/ibmplexmono/OFL.txt` in the same repository (full text below).

## Why static weights, not the variable fonts

Compose can select variable-font weights (`FontVariation`, Compose UI 1.7+),
but rendering still depends on the device's variable-font support and the
`opsz` axis would need per-style settings to avoid text-optical shapes at
display sizes. Instantiating the exact weights the design uses is
deterministic on every API level (minSdk 26), lets us subset aggressively,
and is smaller in total than three subset variable fonts with full weight
ranges. Instances chosen: Source Serif 4 at `opsz` 24 (display-leaning
compromise for headlines/figures), Inter at `opsz` 14 (text). If a future
design needs more weights or optical sizing, re-instance from the upstream
variable fonts above.

## Bundled files

Total 718,608 bytes (702 KiB) before AAB compression — well
under the 2 MB budget.

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `res/font/ibm_plex_mono_medium.ttf` | 39,388 | `a5c9ee617ada5692989fba723f05b3b650f78d002a14c685750bb9edb1f555c6` |
| `res/font/ibm_plex_mono_regular.ttf` | 39,656 | `e03a2a668c718df4359cef11c1a22340f749c0a8c6a785dd0b8dd3bc1e7f27db` |
| `res/font/inter_medium.ttf` | 121,012 | `8537268c70bacc4136b88442a257d237a5248c5ded247bbae28143d7a35f3cbe` |
| `res/font/inter_regular.ttf` | 120,972 | `57a7c8ace1bc980514e2b0a260e2158d2185efebd04c8ec07d78c2fb9c2a0099` |
| `res/font/inter_semibold.ttf` | 121,292 | `ee1f69b7134b92830974f5968c6afd331ce05113f861825e44781a86b3460a64` |
| `res/font/source_serif_4_regular.ttf` | 138,076 | `b5bcffef1330713b8c2bcca92b51f8a80e95c1ab594d82abbb8343ad80d07119` |
| `res/font/source_serif_4_semibold.ttf` | 138,212 | `a1a4e3bc686e78e2a095d2d85911ad7f962a7928e58704e1d8c6ff5e7b74f2cb` |

## Subsetting

Built with fontTools 4.46 (`varLib.instancer` + `pyftsubset`): instantiate
weight/optical size, then subset to Latin (Basic, Latin-1 Supplement,
Extended-A/B), combining diacritics, general punctuation (— – · • ‘ ’ “ ” …),
currency block (includes ₹ U+20B9), ™, arrows, − × ≈ ≠ ≤ ≥, ▲ ▼ ● ○ and ✓.
Layout features kept: `kern liga clig calt ccmp locl tnum lnum pnum onum
zero frac case ordn sups subs sinf dnom numr smcp c2sc` (where the family
has them). Hinting dropped (Android ignores it); name table and licence
metadata retained.

Coverage notes (verified against each file's cmap):

- ₹, —, ·, −, •, § present in all three families.
- ▲ ▼ present in Source Serif 4 and Inter; **absent in IBM Plex Mono**
  (upstream has no geometric shapes) — Android font fallback renders them
  from a system font if used in mono text. Prefer serif/sans for ▲/▼ deltas.
- ● ○ present only in Inter; fallback applies in serif/mono.
- Tabular figures: Source Serif 4 and Inter carry a real `tnum` feature
  (kept in the subset); IBM Plex Mono has no `tnum` because its digits are
  fixed-width by design. `HfFigureStyles` sets `fontFeatureSettings = "tnum"`
  for all three (no-op for mono).

## How screens consume this

- Existing code: no change — `HfType.Display/Body/Mono` now resolve to the
  bundled families. Weights already requested (`Normal`, `SemiBold`) exist;
  `FontWeight.Medium` is available for Inter and Plex Mono. Do not request
  Bold/ExtraBold etc. — Compose would synthesise faux bold; add a real
  weight file instead.
- New code: `HomefolioSerif` / `HomefolioSans` / `HomefolioMono` from
  `com.homefolio.app.ui.components`.
- Money/figures: use `HfFigureStyles.Serif/Sans/Mono` and `.copy(...)` size,
  weight and colour, so digits are tabular. Or set
  `fontFeatureSettings = HfTabularFigures` on an existing style.

## Licence summary (SIL Open Font License 1.1)

All three families are OFL 1.1: free to use, embed, bundle and redistribute
with the app, including commercially; the fonts may not be sold by
themselves, may not be relicensed, and each copy must carry the copyright
notice and licence (this file; the fonts' name tables also retain licence
metadata). Copyright lines:

- Source Serif 4: Copyright 2014 The Source Serif 4 Project Authors
  (https://github.com/adobe-fonts/source-serif)
- Inter: Copyright 2020 The Inter Project Authors (https://github.com/rsms/inter)
- IBM Plex Mono: Copyright © 2017 IBM Corp. with Reserved Font Name "Plex"

Subsetting/instancing creates a Modified Version. Only Plex declares a
Reserved Font Name, so the bundled mono files' internal font name is
"Homefolio Mono" / "Homefolio Mono Medium" (resource file names keep the
upstream provenance); Inter and Source Serif 4 declare no reserved name and
keep theirs. Before release, surface this attribution in-app (e.g. Privacy
centre / open-source licences screen) — that screen is outside the fonts
stream's scope.

## Full licence text

The three upstream `OFL.txt` files differ only in the copyright line above;
the licence body is identical:

```
-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded, 
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.
```
