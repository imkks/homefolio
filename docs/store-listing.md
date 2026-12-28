# Homefolio — Google Play store listing (V1 draft)

Status: draft for coordinator review. Copy is written to match what V1
actually does: offline-first, no account, no Homefolio server, no
analytics, public price feeds only with consent, encrypted backup (manual + scheduled to a folder you pick).
Do not soften the backup or tax warnings to make the listing convert
better — they are the trust proposition.

Character limits are Google Play's: title 30, short description 80,
full description 4,000. Counts below were computed on the exact strings
in the code blocks (Unicode code points, em dash counts as one).

---

## 1. Title

Requested working title:

```
Homefolio — Private Portfolio Ledger
```

**36 / 30 characters — over the Play limit, cannot be used as-is.**

Recommended (keeps the searchable category words; "private" moves to
the short description, where it leads):

```
Homefolio: Portfolio Ledger
```

**27 / 30 characters.**

Alternative if "private" in the title matters more than "portfolio":

```
Homefolio — Private Ledger
```

**26 / 30 characters.**

Note: the launcher label (`android:label`) can stay simply
`Homefolio`; the Play title and the on-device label do not have to match.

## 2. Short description (80 max)

```
Private family portfolio ledger for India. Offline, no account, no server.
```

**74 / 80 characters.**

## 3. Full description (4,000 max)

```
Homefolio is a private ledger for your family's investments in India — mutual funds, shares and demat holdings for every member of the household, in one calm place, on your phone only.

No account. No sign-up. No Homefolio server. Your portfolio is never uploaded anywhere, because there is nowhere to upload it to.

HOW IT WORKS
• Import the statements you already receive. Homefolio reads them on this phone and builds your ledger from them — nothing is sent anywhere for parsing.
• Supported statements: CAMS, KFintech and MFCentral consolidated account statements (CAS); NSDL and CDSL CAS; broker tradebooks from Zerodha, Groww, Kuvera and Upstox; Chavanni CSV. You can also add holdings manually.
• Every import is shown to you for review before it touches your ledger, and importing the same statement twice adds nothing.
• See the whole household together, or one member at a time: current value, invested amount, gains, and how the portfolio is spread.

WHAT LEAVES THIS PHONE
Almost nothing, and only with your permission. To show current values, Homefolio can fetch public prices (for example AMFI mutual fund NAVs, NSE and BSE price files, NPS NAVs and a Nifty benchmark series) after you agree, with a separate on/off switch for each source. These are public files that reveal nothing about your holdings. Optional per-symbol price history, if you turn it on, asks a public source about specific schemes or symbols, so that source can see which symbols were asked about. Homefolio keeps a plain-language log inside the app — "What left this phone" — listing every such request. There is no analytics, no advertising, no tracking, and no account to breach.

PLEASE READ: NO BACKUP YET
Your data lives only on this phone. There is no cloud backup and no way for us to recover your ledger if the phone is lost. You can export an encrypted backup file (and schedule backups to a folder you pick) protected by a password only you know; keep that file and password safe, and keep your original CAS and broker statements too.

TAX FIGURES ARE ESTIMATES
Homefolio shows capital-gains figures worked out from the statements you imported, to help you and your tax adviser see the picture. They are estimates, not tax advice and not a tax filing. Statement gaps, corporate actions and rule changes can make them differ from your actual liability. Please confirm figures with a qualified tax professional before filing.

Homefolio does not buy or sell anything, does not connect to your bank, broker or demat account, and does not recommend investments. It is a ledger: your records, kept at home.
```

**2,574 / 4,000 characters.**

Copy rules for future edits:

- Never claim backup, sync, recovery, "bank-grade security", returns,
  or tax accuracy that V1 does not have.
- If a statement format or feed source is added/removed, update the
  supported list and §5/§8 in the same change.
- No keyword stuffing, no competitor comparisons, no "best/#1" claims
  (Play metadata policy), no prices or promotions in the description.

## 4. Categorisation and declarations

| Play Console field | V1 answer |
|---|---|
| App category | Finance |
| Tags | Portfolio tracker / Personal finance (pick from Play's list at submission) |
| Contains ads | No |
| In-app purchases | No |
| Target audience | 18 and over (a household finance ledger; keeps the app out of Families policy scope) |
| News app | No |
| COVID-19 / government app | No |
| Financial features declaration | Complete it; Homefolio offers no lending, banking, payments, trading, crypto or investment advice. If Play's form offers a "portfolio tracking / other" type, select that rather than skipping the declaration — finance-category apps are expected to file it. Coordinator to confirm the exact option labels at submission time, as the form changes. |
| Health / other declarations | Not applicable |

## 5. Data Safety form

Headline answers: **No data collected. No data shared.**

Rationale, per Play's definitions (collected/shared = transmitted off
the device to the developer or a third party):

- There is no Homefolio server and no account; the developer receives
  nothing. The app contains no analytics, advertising or crash-reporting
  SDKs.
- Statement files are picked by the user and parsed on-device. Holdings,
  PANs, amounts and statement passwords are stored only in the app's
  encrypted on-device database and are never transmitted.
- The only network traffic is optional, consent-gated fetching of
  public price data (AMFI / NSE bulk public files; optional per-symbol
  history from mfapi.in / Yahoo if the user enables it). Requests carry
  no account identifier, no holdings and no personal data — the bulk
  files are the same public files anyone can download.
- Data is encrypted in transit (HTTPS to the public feed hosts) and at
  rest on the device (SQLCipher, Keystore-wrapped key).
- Users can delete all data in-app; because nothing is held server-side,
  there is no server deletion request to make. Play's "data deletion"
  URL field can point at the privacy policy section explaining this.

Two judgement calls the coordinator must settle **before** submitting,
because they are the only places "no data collected/shared" could be
challenged:

1. **IP address visibility.** Any HTTPS fetch reveals the device's IP
   address to the feed host (AMFI/NSE/mfapi/Yahoo), as with any website
   visit. This is inherent to fetching public data and is not data the
   developer collects, but if Play review treats third-party IP receipt
   as "sharing", the fallback declaration is: *Device or other IDs —
   shared, for app functionality, optional (only when the user enables
   price refresh)*. The privacy policy must disclose IP visibility
   either way (see §8).
2. **Per-symbol history queries.** If enabled, the queried scheme/symbol
   codes are visible to that host, which could be read as sharing
   financial information. Cleanest V1 options, in order of preference:
   (a) ship V1 with bulk public files only and keep the unqualified
   "no data shared" answer; (b) keep per-symbol history but declare
   *Financial info — shared, app functionality, optional, user-initiated*
   and keep the in-app consent wording that says exactly this.
   Do not ship per-symbol queries while declaring nothing is shared
   without a deliberate, recorded decision.

Also answer consistently elsewhere in the form: no data collected means
the per-type table stays empty, "data encrypted in transit" = yes,
"users can request deletion" = yes (in-app delete-all; nothing held by
the developer).

## 6. Content rating (IARC questionnaire)

Expected answers — all "No": violence, sexual content, profanity,
controlled substances, gambling (including simulated gambling),
user-generated content shared with others, user-to-user communication,
location sharing, personal information shared with third parties,
digital purchases. The app displays the user's own financial records
back to them; it contains no advice, trading or gambling mechanics.

Expected outcome: Everyone / PEGI 3 equivalent. Do not state a rating
in marketing copy until IARC issues it; the questionnaire, not this
document, decides. Target audience (18+) in §4 is a separate Play
Console field from the content rating and does not conflict with an
Everyone rating.

## 7. Graphics

### App icon (Play listing, 512 × 512)

Export a 512 × 512 px, 32-bit PNG (with alpha) from the same artwork
as `res/drawable/ic_launcher_foreground.xml` on the ink-navy
`#0B1020` background: ivory outer arch, champagne inner arch and dot,
champagne plinth. Full-bleed square, no pre-rounded corners, no drop
shadow, no text — Play applies its own masking. Keep the mark inside
the central ~66% so it matches the adaptive icon's safe zone. The
512 px export is a store asset, not an app resource; it is not in this
repo yet and must be produced (and eyeballed at 48 px) before submission.

### Feature graphic (1024 × 500) — brief

- Canvas 1024 × 500 px, PNG or JPEG, no alpha. Ink-navy `#0B1020`
  full-bleed background, flat colour, no gradient, **no green**.
- Left third: the arch-and-dot mark, large (mark height ≈ 260 px),
  ivory/champagne as in the icon. Optionally echo one oversized,
  hairline arch outline cropped by the right edge at low opacity —
  subtle, architectural, never a chart line or upward arrow.
- Right two-thirds, left-aligned: "Homefolio" in an ivory serif
  (Source Serif 4 or the closest licensed equivalent), ≈ 92 px;
  beneath it, one line in champagne sans (Inter), ≈ 34 px, letterspaced
  small caps: "PRIVATE PORTFOLIO LEDGER". Nothing else — no screenshots,
  no device frames, no badges, no claims.
- Keep all text and the mark ≥ 64 px from every edge (Play crops and
  overlays UI on some surfaces). Check legibility at 25% scale.
- Alt text for the graphic: "Homefolio — private portfolio ledger.
  An ivory and champagne arch with a dot, on ink-navy."

### Screenshots — shot list (phone)

Play requires 2–8 phone screenshots, 16:9 or 9:16, each side
320–3840 px. Capture at 1080 × 2400 (or the reference device's native
resolution) from a release build, **sample data only** — never a real
statement, PAN, folio or amount. Amounts visible (not hidden) except
where noted; status bar clean (full battery, no notifications, clock
set to a neutral time). Recommended order — the first two do most of
the work:

| # | Screen (of the 7) | What to show | Caption (overlay, if used) |
|---|---|---|---|
| 1 | Summary | Household total, gain, asset mix; sample family | "Your family's portfolio, at a glance" |
| 2 | Privacy centre | "What left this phone" log + per-source toggles | "No account. No server. See exactly what leaves this phone" |
| 3 | Holdings | Grouped holdings across members | "Every member, every holding, one ledger" |
| 4 | Import review | Parsed statement preview before confirming | "Import CAMS, KFintech, NSDL, CDSL and broker statements — read on your phone" |
| 5 | Holding detail | One holding's lots/history | "Cost, gains and history for each holding" |
| 6 | Tax | Capital-gains estimate with its disclaimer visible | "Capital-gains estimates to discuss with your tax adviser" |
| 7 | First-run | Sample / import / manual choices + no-backup-yet notice | "Start with sample data. Your data stays on your phone" |

If captions are overlaid, set them in ivory Inter on ink-navy above the
screen capture (do not cover app UI), one line each, and keep the
wording within what V1 does — especially shot 7, which must not imply
backup exists. Tablet screenshots: only if tablet layouts are actually
supported and tested; otherwise skip rather than stretching phone shots.

## 8. Privacy policy — outline (required by Play even with no collection)

Play requires a publicly reachable privacy policy URL for every app,
including one that collects nothing. Host it on a stable page the
developer controls (not a PDF, not behind a login), link it in Play
Console and inside the app (Privacy centre), and keep the URL alive
for as long as the app is listed. Sections:

1. **Who we are** — developer name, contact email for privacy questions
   (coordinator to supply; use a monitored address, not a personal one
   if avoidable). Effective date and version.
2. **The short version** — no account, no server, no analytics/ads,
   nothing collected, nothing sold or shared; data lives on the device.
3. **What stays on your phone** — holdings, transactions, member names,
   PANs detected in statements, statement files/passwords if the user
   opts to keep them; encrypted at rest; `allowBackup=false` in V1 and
   what that means (no Android cloud backup either).
4. **What leaves your phone, and when** — only optional public price
   fetches after consent; name each source (AMFI, NSE, and mfapi.in /
   Yahoo if per-symbol history ships); bulk files reveal nothing about
   holdings; per-symbol queries reveal the queried symbols to that host;
   any fetch reveals the device IP address to the host, as visiting a
   website does; per-source toggles and the in-app request log; link to
   each host's own privacy policy.
5. **Permissions** — Internet (only for the price fetches above),
   biometric (optional app lock, handled by Android; biometric data
   never reaches the app). No contacts, location, camera or storage-wide
   access; statement files are chosen by the user via the system picker.
6. **No backup yet** — data lives only on the phone; loss/reset means
   re-importing original statements; keep originals safe. Update this
   section the release backup ships, before it ships.
7. **Your controls** — delete statement files/passwords, delete one
   member, delete all data (in-app, immediate, nothing server-side to
   request); revoke feed consent per source at any time.
8. **Children** — not directed at children; target audience 18+.
9. **Tax/financial disclaimer** — estimates only, not advice, not a
   filing; consult a qualified professional. (Also in the listing, §3.)
10. **Changes to this policy** — how changes are announced (in-app
    notice + updated effective date); a change that adds any data
    collection requires fresh in-app consent, not just a policy edit.
11. **Contact** — email from §1; response expectations.

The policy, the Data Safety form (§5) and the in-app Privacy centre
must say the same thing. If any one of the three changes, change all
three in the same release.

## 9. Release notes (template, 500 max per language)

```
First release. Import CAMS, KFintech, MFCentral, NSDL and CDSL statements and broker tradebooks; see your family's holdings together; optional public price updates with your permission. No account, no server — your data stays on your phone. Encrypted backup export and scheduled folder backup are included; keep the backup password safe.
```

**321 / 500 characters.**
