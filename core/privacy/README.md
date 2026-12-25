# core/privacy — masking, app-lock, delete plan, disclosure

Pure Kotlin/JVM (`com.homefolio.privacy`), no Android, no network, no
analytics. Policy models only — the Android layer enforces them
(BiometricPrompt, `FLAG_SECURE`, Room/DataStore deletion).

- `Masking.kt` — PAN validation/masking (`ABCDE1234F` → `AB•••••••F`),
  PAN redaction inside free text, folio/account tail masking, amount
  masking + Indian digit grouping (`12,34,567.80`). PAN is never sent over
  the network or logged (enforced structurally in `core/feeds`); masking
  here covers screenshots, recents thumbnails and shoulder-surfing.
- `AppLock.kt` — lock method, auto-lock timeout, hide-in-recents flag,
  mask-amounts-while-locked; `shouldLock(backgroundedAt, now)` decision.
  Defaults: biometric-or-device-credential, 1 minute, hide recents on.
- `DeleteData.kt` — ordered delete-data plan over every on-device category.
  Deleting holdings/identity auto-expands to price cache + request log so
  no remnant reveals what was held. Building a plan deletes nothing.
- `Disclosure.kt` — consent-sheet builder: per-source host/purpose/what is
  sent/default, the never-sent list (PAN, name, holdings, amounts), and
  the "what left this phone" log promise. Input is a plain
  `SourceDisclosure` list so this module does not depend on `core/feeds`;
  the app maps each feed source to one entry.
