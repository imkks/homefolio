# Port matrix F — backup / privacy / export / diagnostics / misc

Date: 28 Dec 2026. Method: static plain-text reading only.
Chavanni `~/workspace/analysis/chavanni` (nothing run);
Homefolio v0.4.1 (versionCode 16) after this stream's ports.
Status: **Ported** / **Partial** / **Missing** / **Not-relevant**
(deliberately excluded by the offline, no-server positioning).
"★" = ported in this stream.

Counts: **17 Ported, 9 Partial, 1 Missing, 23 Not-relevant**
(50 rows; the Not-relevant inventory is §4).

## 1. Backup & restore

| # | Chavanni | Status | Homefolio evidence / gap |
|---|---|---|---|
| 1 | Encrypted full backup file, passphrase, AES-GCM chunks, AAD-bound header (`core/db/full_backup.py`) | Ported | `.hfbackup` AES-256-GCM, header as AAD, PBKDF2-HMAC-SHA256 600k (scrypt not a dependency; downgrade/DoS bounds on iterations) — `data/backup/BackupFormat.kt` |
| 2 | New backup read back through restore checks before reported written (`full_backup.py:_verify_new_backup`, `scripts/check_encrypted_backup.py`) | Ported ★ | `RoomBackupStore.exportEncrypted` decrypts+decodes and compares counts before returning; scheduled copies inherit it |
| 3 | Scheduled daily/monthly backups with retention (`core/jobs.py:backup_database`, `core/scheduler.py`) | Ported ★ | `ScheduledBackupWorker` (WorkManager, daily, bounded retry) writes daily+monthly `.hfbackup` to a SAF folder; `data/backup/ScheduledBackup*.kt`, UI in Privacy centre |
| 4 | Second backup folder (cloud/USB) with installation marker; missing/foreign marker fails closed, marker only created at setup (`core/backup_folders.py`) | Ported ★ | `ScheduledBackup.markerContent/markerMatches`; setup writes marker, worker only checks it. SAF tree URI + persistable grant instead of a filesystem path |
| 5 | Encrypted second-folder copies, retention 7 daily / 3 monthly, prune only own copies (`core/backup_encryption.py`, `backup_folders.py:prune_own_copies`) | Ported ★ | `ScheduledBackup.DAILY_KEEP=7/MONTHLY_KEEP=3`, `namesToPrune` touches only own well-formed names (impossible dates/near-misses kept) |
| 6 | Backup passphrase kept in encrypted `secrets` table so scheduled runs can encrypt (`backup_encryption.py`) | Ported ★ | Keystore-wrapped blob (`KeystoreBlob`, StrongBox where available); UI copy discloses it must run while locked. Forgotten-password = copies unopenable, stated plainly |
| 7 | Atomic restore: stage, journal, rename-only install, rollback/recovery on kill (`core/db/atomic_restore.py`) | Ported | Single Room transaction for replace and merge (kill = old or new, never mixed) + ★ in-transaction re-read count verification before commit (`RoomBackupStore`) |
| 8 | Pre-restore bundle of old state; restore is undoable (`atomic_restore.py`, `db/restore.py` pre-restore copy) | Ported ★ | `PreRestoreSnapshot`: current payload sealed in a Keystore blob before any restore; "Undo last restore" in Privacy; cleared after undo and on delete-all |
| 9 | Restore preview / merge dedup (ledger archive import idempotent, `core/ledger_export.py`) | Ported | Preview counts + merge plan recomputed inside the transaction; merge twice = no-op (tested pre-existing) — `BackupMerge.kt` |
| 10 | Checked SQLite backup, `PRAGMA integrity_check`, busy timeout, partial-copy cleanup (`core/db/backup.py`) | Partial | No plaintext DB copies exist to check (SQLCipher, `allowBackup=false`); integrity analogue is export read-back verify (#2) + GCM auth. No standalone DB integrity-check surface |
| 11 | Backup health: last good backup, damaged files, second-folder state (`frontend/.../BackupHealthSection.tsx`, `jobs.py:_previous_second_last_good`) | Partial ★ | Last-success date + plain failure status in Privacy and in diagnostics report; not in Data Health, and no damaged-copy scan of the SAF folder |
| 12 | Second-folder extras: same-drive warning, other-installation confirm-and-adopt, per-copy sha256 metadata (`backup_folders.py`) | Partial | Marker fail-closed ported (#4); SAF gives no reliable same-drive signal and no copy-metadata sidecars are written. Foreign marker = stop + re-pick folder, never adopt silently |
| 13 | Plaintext local daily/monthly DB copies, 14/12 retention (`jobs.py`) | Not-relevant | Deliberately never: plaintext ledger copies on the phone contradict the threat model; only encrypted copies are written |
| 14 | Detect/delete plaintext copies when encryption is turned on (`backup_encryption.py:has_plain_copies/delete_plain_copies`) | Not-relevant | Homefolio never writes a plaintext copy, so there is nothing to detect |
| 15 | Full backup carries master key, `config.toml`, installation id, raw statements (`full_backup.py`) | Not-relevant | By design excluded: DB key/CAS passwords/feed consent/request log never travel; statement files are never retained. A restored phone re-asks consent and passwords |
| 16 | Restore finalisation pauses MCP tokens, alert webhook, plugins; finishes running jobs (`db/restore.py:finalize_staged_database`) | Not-relevant | No tokens/webhooks/plugins exist; the mobile analogue — consent reset to NOT_ASKED + toggles/log cleared on replace — is ported |
| 17 | Restore in-use flock, refuses while app/scheduler/MCP running (`db/restore.py:DatabaseAccessLock`) | Not-relevant | Single-process app; Room transaction + merge-plan recompute cover the race |
| 18 | Refuse backup from newer schema; migrate staged copy before install (`db/restore.py`, `atomic_restore.py:validate_db_bytes`) | Partial | Format-version/KDF refusal with plain copy and hostile-payload validation (size/row caps, entity revalidation, referential checks) ported; payload is schema-versioned JSON, not a DB file, so no staged migration |

## 2. Export

| # | Chavanni | Status | Homefolio evidence / gap |
|---|---|---|---|
| 19 | Ledger events CSV download (`web/routes/exports.py`, `ledger_export.py:export_ledger_csv`) | Partial | Ledger CSV exists (masked identifiers only, reversed rows dropped, unknown stays blank) but is a spreadsheet copy, not Chavanni's full-fidelity event columns; share-text only, no save-to-file |
| 20 | Spreadsheet formula-injection escaping, lossless inverse (`export_format.py:escape_csv_cell`) | Ported ★ | `data/export/CsvSafety.kt` used by ledger + tax-summary CSV; same rule inlined in `core:tax` Schedule 112A worksheet |
| 21 | Ledger archive ZIP (manifest + per-table CSVs), re-importable, empty-DB only, all rows validated pre-commit (`ledger_export.py`, `export_format.py:ARCHIVE_FILES`) | Missing | `.hfbackup` covers moving data (encrypted, mergeable). A plaintext archive would carry raw PANs in Chavanni's format; Homefolio stores masked PANs only, so a faithful archive is impossible without changing the privacy stance. Remains missing by design unless a masked archive format is wanted |
| 22 | Tax-pack ZIP (summary HTML + CSVs + left-outs) (`core/tax/pack.py`) | Partial | 112A worksheet CSV + tax summary CSV with preview/share; no ZIP, no HTML summary, no left-outs file (tax stream owns depth) |
| 23 | Save exports to a file (browser download) | Partial | Backup saves via SAF CreateDocument; CSV exports are share-as-text only. Save-to-file for CSVs remains |

## 3. Privacy / diagnostics / misc-relevant

| # | Chavanni | Status | Homefolio evidence / gap |
|---|---|---|---|
| 24 | Diagnostics payload + downloadable text: versions, schema, job runs, redacted log tail (`core/diagnostics.py`, Settings `DiagnosticsCard`) | Ported ★ | `data/diagnostics/Diagnostics.kt` + Privacy-centre section: preview exact text, then share. Counts/states only, request-log summary by source/outcome, scheduled-backup status, redacted last crash. No job-run history (no server jobs; worker status line instead) |
| 25 | Log redaction: PAN/PRAN, bearer/cookie, home paths (`core/log_redaction.py`, diagnostics scrubbing) | Ported ★ | `DiagnosticsRedactor` (PAN, email, 9+ digit runs, bearer/cookie, home/app paths); `CrashLog` now redacts before writing to disk and on peek |
| 26 | Saved CAS passwords encrypted at rest (`core/secrets.py`) | Ported | Keystore AES-GCM blob, opt-in, deletable in Privacy (`CasPasswordStore`) |
| 27 | Amount/PAN masking, privacy mode (`frontend/src/lib/privacy.ts`) | Ported | Masking incl. TalkBack, hide-amounts switches, masked PAN only in DB (ahead of Chavanni: DB itself is SQLCipher-encrypted, Chavanni's is plaintext SQLite) |
| 28 | Consent + egress visibility | Ported | Consent sheet, per-source toggles, "what left this phone" request log (newest 500), bulk-first feeds — stronger than Chavanni's per-holding lookup toggle |
| 29 | Safe egress for webhooks: HTTPS-only, SSRF/IP pinning, no redirects, deadline/size caps, safe error codes (`core/egress.py`) | Not-relevant | No user-supplied URLs or webhooks exist. The feed analogue is ported: fixed HTTPS hosts with host allowlist check (`core:feeds Clients.kt`), cleartext disabled in network security config, size/timeout caps |
| 30 | Config file + env dirs + staleness defaults (`core/config.py`) | Partial | No user config file (mobile); settings live in encrypted Room tables + DataStore, staleness rules are constants in feeds/data-health. Nothing user-editable to validate |
| 31 | Sample vs real data mode, separate DB/imports/backups/key, mode file outside DB (`core/data_mode.py`) | Partial | Labelled sample mode with banner and restore warnings; ★ scheduled backups refuse to run in sample mode (guard analogue). Sample shares the one encrypted DB rather than a separate database |
| 32 | One IST business clock; UTC storage, IST dates/FY (`core/clock.py`) | Ported | `core:model Dates.kt` IST + IST use in state/feeds/backup naming. Two device-zone `LocalDate.now()` defaults remain (`LedgerTaxMapper`, `ImportReviewDecisions`) — owned by tax/import streams |
| 33 | Delete-all / data deletion guarantees | Ported | Typed confirmation, tables wiped, DB file + Keystore key destroyed on restart, ★ scheduled-backup config/password and pre-restore snapshot cleared too. Exported files cannot be recalled — copy says so |
| 34 | Statement-file retention with opt-out (`core/statement_files.py`, `keep_statements_enabled`) | Not-relevant | Excluded by privacy design: imports parse the picked file and keep no copy; Privacy centre states this |

## 4. Intentionally not ported — inventory for matrix completeness

| # | Chavanni module | Why not relevant |
|---|---|---|
| 35 | Web server / FastAPI app (`src/chavanni/web/app.py`, `runtime_state.py`, `restore_coordinator.py`) | No server; native single-device app |
| 36 | REST API routes (`web/routes/*`, `web/schemas.py`, `presenters.py`) | No server API; UI reads Room directly |
| 37 | MCP server + tokens (`src/chavanni/mcp/server.py`) | Excluded: no connected-apps surface on device |
| 38 | CLI (`src/chavanni/cli/*`: start/run/import/migrate/secret/auth) | No shell on the phone; actions are in-app |
| 39 | Desktop launchers/updaters (`desktop/linux`, `desktop/macos`) | Android app; Play/store update path instead |
| 40 | Docker + compose (`Dockerfile`, `docker-compose.yml`) | Nothing to containerise |
| 41 | Deploy: Caddy + systemd units (`deploy/`) | No hosted deployment |
| 42 | WASM plugins + extension contract/runner (`core/extensions/*`, `plugins/asset-drift`, `plugins/goal-projection`) | No plugin runtime; features ship native or not at all |
| 43 | Passkeys / WebAuthn, sessions, recovery (`web/auth.py`, migration `002_…passkey…`) | Server auth model; replaced by biometric/device-credential app lock + FLAG_SECURE |
| 44 | Rate limiting / request limits / security headers (`web/rate_limit.py`, `request_limits.py`, `security_headers.py`) | No HTTP server to protect; feed-side 429/backoff handling lives in `core:feeds` |
| 45 | IMAP CAS email fetching + DKIM (`apps/imap-cas/*`) | Excluded: no email access; user picks statement files via SAF/share |
| 46 | Frontend SPA (`frontend/src/*` React pages/components/themes) | Native Compose UI; only behaviour, not code, ports |
| 47 | Server cron scheduler + job runner (`core/scheduler.py`, `core/jobs.py` sync/alert jobs) | WorkManager periodic workers (price refresh, ★ scheduled backup) are the mobile analogue |
| 48 | Alerts + webhook delivery (Telegram/ntfy etc.) (`core/alerts.py`, `alert_rules.py`) | No outbound delivery channels; would need the egress stack (#29) and a new consent decision |
| 49 | Self-update checks (`core/updates.py`, `install_kind.py`, `installation.py` update paths) | Store-managed updates (installation id concept reused only as the backup-folder marker id) |
| 50 | Server file-permission hardening (`core/permissions.py` private modes/flocks) | Android app-private storage + SAF grants replace POSIX modes |

## 5. What remains, and why

- **Ledger archive ZIP (#21)** — missing by design: Chavanni's
  archive is plaintext and carries raw PANs; Homefolio's masked-only
  stance makes a faithful port impossible. `.hfbackup` is the
  move-data format. Revisit only if a masked, spreadsheet-friendly
  archive is explicitly wanted.
- **CSV save-to-file (#19/#23) and tax-pack ZIP (#22)** — feasible,
  small; not done here to avoid colliding with the tax stream's
  screens. Share-text works today.
- **Backup-health depth (#11/#12)** — no Data Health backup section
  and no damaged-copy scan of the SAF folder; last-success/status in
  Privacy + diagnostics covers the honest-signal need for now.
- **Sample-mode separate DB (#31)** — larger refactor, low value
  while sample is clearly labelled and scheduled backups refuse to
  run in it.
- **Device verification** — scheduled backup (SAF grant persistence,
  provider rename behaviour, worker while locked), undo restore and
  diagnostics share are not yet device-verified; this stream did
  not build (per instructions), so compile/device checks are owed
  by the integration pass.
