# Homefolio Android — Threat Model

Status: V1, 25 Dec 2026. Companion to [architecture.md](architecture.md).

Homefolio's promise — "Your portfolio ledger lives on your phone. We never see
it." — is only true if the design below holds. There is no Homefolio server,
account, analytics, or crash SDK in V1, which removes whole adversary classes
(server breach, credential stuffing, insider access to user data) and
concentrates risk on the device, the statement files, and the few public
network calls.

## 1. Assets (in sensitivity order)

| Asset | Why it matters | Where it lives |
|---|---|---|
| PAN(s), incl. family members' | Permanent identifier; enables impersonation/fraud elsewhere | Encrypted DB only; masked in UI by default |
| Full holdings, transactions, cost basis, gains | Complete financial picture of a household | Encrypted DB; derived views in memory |
| Statement files (CAS PDFs, tradebooks) | Source documents; often contain PAN, folio/account numbers, address/email | User's storage; app copy only if explicitly kept |
| CAS passwords | Often derived from PAN/DOB by issuers; unlocks statements | Memory only by default; Keystore-encrypted if user opts to save |
| DB encryption key / app-lock credential | Unlocks everything above | Android Keystore (wrapped); never leaves device |
| Tax worksheets / 112A exports | PAN + gains in a portable file | Only where the user saves/shares them |
| Price-request metadata | Which schemes/symbols were queried can hint at holdings | Request log on-device; visible to feed hosts |
| Request log itself | Reveals usage patterns and queried instruments | Encrypted DB |

## 2. Adversaries and scenarios

1. **Lost/stolen phone, locked.** Attacker has the device, not the PIN.
   Defence: SQLCipher DB with Keystore-wrapped key, app lock, `allowBackup=false`,
   no sensitive data in notifications/recents (optional hide-in-recents).
   Residual: weak device PIN, unpatched OS, forensic extraction on old devices.
2. **Shoulder-surfing / casual snooping** (family member, colleague, repair shop).
   Defence: PAN masking, amount masking, auto-lock, biometric/PIN app lock,
   masked TalkBack announcements when masking is on.
   Residual: user disables masking/lock; screenshots the user takes themselves.
3. **Malicious or compromised app on the same device.** Defence: app-private
   storage, no exported components exposing data, no world-readable files,
   share-sheet exports only on explicit user action, clipboard avoided for PAN/
   amounts (or cleared promptly if copy is offered).
   Residual: accessibility-service / overlay malware on a compromised device is
   out of scope for any app; state this honestly, do not over-claim.
4. **Rooted / unlocked-bootloader device, or attacker with the unlocked phone.**
   Largely out of scope: with the device unlocked and app lock bypassed or
   disabled, local encryption cannot help. Mitigation is app lock + auto-lock +
   honest copy. Never claim protection against a fully compromised device.
5. **Network observer / feed host.** Sees that this IP fetched AMFI/NSE/mfapi/
   Yahoo data, and for per-symbol queries, which symbols. Defence: HTTPS only,
   bulk files by default (reveals nothing about holdings), per-holding history
   opt-in, no PAN/quantity/amount/account data in any request, no identifiers
   beyond what the public endpoint requires, consent + per-source toggles +
   request log. Residual: IP address and timing are visible to the host/ISP;
   disclose this in the consent sheet in plain words.
6. **Malicious statement file** (crafted PDF/XLSX/CSV sent to the user).
   Defence: parsers treat input as hostile — size/page/row caps, no external
   entities, no formula/macro evaluation, memory-bounded page-by-page PDF
   extraction off the main thread, preview-before-commit so parsed content is
   reviewed before it touches the ledger. Residual: parser-library CVEs;
   keep PdfBox-Android updated and fuzz parsers with fixture mutations.
7. **Wrong-person / wrong-PAN import.** A family member's CAS imported under
   another PAN corrupts tax figures. Defence: detect PAN in the statement where
   present, show it masked at review, warn on mismatch with the selected scope,
   require explicit confirmation to proceed.
8. **The developer / a future SDK.** Defence by construction: no analytics, no
   crash SDK, no ads SDK, no remote config that could exfiltrate, banned-
   dependency CI check, Play Data Safety "no data collected/shared" verified
   against the actual request log before release. Any future telemetry is a
   new consent decision, not a silent update.
9. **Cloud backup / device transfer leakage.** Defence: `allowBackup=false`,
   no D2D extraction in V1. Residual: user manually copies exports/statements
   to cloud storage — warn at export time, once, in plain words.

Out of scope for V1 (say so, don't imply otherwise): compromised OS/root,
coerced unlock, issuer/broker-side breaches, the user's email/cloud where
statements originally arrived.

## 3. PAN and statement handling rules

- PAN is stored only in the encrypted DB, displayed masked by default
  (e.g. first/last characters hidden per masking setting), and revealed only
  by explicit user action behind app lock.
- PAN never appears in: logs, filenames, notifications, request URLs/headers,
  analytics (none), share text, or error messages. Export filenames use
  neutral names + date, not PAN or holder name.
- Statement files: parse from the user-picked location (SAF); do not copy into
  app storage by default. If the user opts to keep a copy, store it in
  app-private encrypted-at-rest storage, list it in Settings, and offer
  one-tap delete. Original files in Downloads/email remain the user's
  responsibility — onboarding advises keeping originals for re-import.
- CAS passwords: prompted per import by default; saving is opt-in per
  statement source, encrypted with a Keystore-backed key, deletable in
  Settings ("delete statement files/passwords" is separate from delete-all).
  Never log, never prefill into a visible field, clear from memory after use
  as far as the platform allows.
- Screenshots/recents: offer hide-in-recents; mask amounts/PAN in any
  system-visible surface. Notifications, if any in V1, contain no amounts,
  PAN, or holding names.
- Family data: each PAN's data is equally sensitive. Scope switching must not
  leak one member's figures into another's view, export, or tax worksheet.
  There is no per-member access control in V1 — anyone who unlocks the app
  sees the family ledger; state this in onboarding for shared phones.

## 4. Network disclosure

- First network call requires the consent sheet: what will be fetched, from
  whom, what is sent (public scheme/symbol identifiers only), what is never
  sent (PAN, holdings, amounts), and that the host sees the device's IP.
- Per-source toggles (AMFI, NSE, mfapi.in, Yahoo). Off means off: no manual,
  scheduled, or retry traffic to that source.
- "What left this phone" log: every request with source, host, purpose,
  timestamp, and result, stored in the encrypted DB, viewable and clearable
  in Settings. The log is the evidence behind the Data Safety declaration.
- Bulk-first: AMFI NAV and NSE bhavcopy files reveal nothing about holdings.
  Per-symbol history (mfapi/Yahoo) is opt-in, rate-limited, and labelled in
  consent as revealing queried symbols to that host.
- HTTPS only via network security config; no cleartext fallback when a feed
  fails — stale prices with an as-of label instead.
- No request may include PAN, folio/account numbers, quantities, amounts,
  device identifiers, or a user-agent that fingerprints beyond the platform
  default needed by the source.

## 5. Backup-later risk (the biggest V1 honesty obligation)

V1 has **no backup and no sync**, and `allowBackup=false` means Android cloud
backup will not rescue the ledger either. Losing, breaking, resetting, or
uninstalling from the phone — or Keystore key invalidation — permanently
deletes the ledger. The mitigation is re-import from original statements,
which is why onboarding must tell users to keep them. This is a deliberate
trust-first trade-off (nothing leaves the phone), but it will cause real data
loss for some users if under-communicated.

Required honest copy — onboarding (before first import, not buried in settings):

> **Your data lives only on this phone.**
> Homefolio has no account and no cloud backup. If you lose this phone,
> uninstall the app, or reset the device, your ledger is gone and we cannot
> recover it. Keep your original CAS and broker statements — you can always
> re-import them to rebuild. Backup is planned for a later version.

Also required, in shorter form: Play store listing, first-import confirmation,
and Settings → Privacy. Do not soften "gone" into "may be unavailable". Do not
promise a backup date.

Design obligations so backup can arrive later without migration pain: UUID
keys, append-only events with reversals, exportable schema, no device-bound
identity baked into event payloads.

## 6. Delete-data guarantees

- **Delete all data** (Settings → Privacy, behind app lock + explicit
  confirmation naming what is deleted): removes the encrypted DB and its
  Keystore keys, saved CAS passwords, kept statement copies, request log,
  price cache, and settings; returns the app to first-run state. Deleting the
  keys crypto-shreds any residual ciphertext.
- **Delete statement files/passwords** separately, without touching the ledger.
- **Delete one PAN** removes that member's events via the same crypto-shredding
  limits: rows are removed and the DB vacuumed/rekeyed as far as SQLCipher
  allows; be honest that flash-storage wear-levelling means forensic
  non-recoverability cannot be absolutely guaranteed on the physical medium.
- Deletion is local and immediate; there is no server copy to request deletion
  from, and the UI says exactly that.
- Exports already saved/shared by the user cannot be recalled; the delete flow
  reminds the user of exported files in one line, without blocking deletion.
- Uninstall removes app-private data; with `allowBackup=false` nothing is
  restored on reinstall. State this next to delete-all, since users conflate
  the two.

## 7. Residual risks accepted for V1

- Unlocked/compromised device defeats local protections (app lock is the
  mitigation, not a guarantee).
- No backup ⇒ irreversible data loss on device loss (disclosed, §5).
- Per-symbol feed queries reveal queried symbols + IP to that host (opt-in,
  disclosed, logged).
- Parser supply chain (PdfBox-Android, SQLCipher) — pinned, updated, fuzzed,
  16 KB page-size checked.
- Tax figures are estimates from dated rules; wrong inputs (unknown cost,
  missing statements) produce wrong outputs — surfaced via data-quality
  reasons, never hidden.
