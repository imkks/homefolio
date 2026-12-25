# Homefolio Android — V1 Acceptance Criteria

Status: V1, 25 Dec 2026. Each criterion is testable as written; "the app
handles it gracefully" is not a criterion. Companions:
[architecture.md](architecture.md), [threat-model.md](threat-model.md),
[golden-fixtures.md](golden-fixtures.md), [release-checklist.md](release-checklist.md).

Global rules applying to every feature below:

- Family/PAN scope is visible on every screen showing figures, and figures
  match the displayed scope.
- Masking (amounts/PAN), when on, applies everywhere including TalkBack,
  notifications, and recents; no figure leaks through an unmasked surface.
- No criterion may be satisfied by a network call to anything other than a
  consented public price source, and every such call appears in the request
  log.
- Midnight Champagne theme in light and dark; no green shades anywhere,
  including gain indicators; gain/loss always carries sign/label, not colour
  alone.

## 1. First run

- Given a fresh install with no network, when the user opens the app, then
  they can choose sample data, import a statement, or start manually — with
  no sign-up, account, or permission wall.
- Given first run, when onboarding is shown, then the backup-later warning is
  displayed before any import: data lives only on this phone, uninstall/loss
  deletes it, keep original statements (copy per threat-model §5).
- Given sample data mode, when the user explores Summary/Holdings/Tax, then
  sample figures are clearly labelled as sample and can be removed in one
  action without affecting real data added later.

## 2. Multi-PAN family ledger

- Given two PANs with holdings, when scope is Family, then totals equal the
  sum of the two PANs; when scope is one PAN, then only that member's
  holdings, gains, and tax figures appear anywhere, including exports.
- Given a statement whose detected PAN differs from the selected scope, when
  the user reaches import review, then a mismatch warning naming the masked
  PANs is shown and commit requires explicit confirmation.

## 3. Imports (preview → review → commit → undo)

Applies to CAMS/KFintech/MFCentral detailed CAS, NSDL/CDSL CAS, Zerodha/
Groww/Kuvera/Upstox CSV/XLSX tradebooks, and Chavanni CSV.

- Given a valid statement file, when the user imports it, then a preview shows
  parsed holdings/transactions, duplicates, conflicts, and warnings **before**
  anything is written; cancelling at preview/review leaves figures unchanged.
- Given the user confirms at review, when commit completes, then Summary,
  Holdings, and Tax reflect the import as one atomic change; killing the app
  mid-commit leaves either the old or the new state, never a partial import.
- Given a committed import, when the user chooses undo for that batch, then
  derived figures return exactly to their pre-import values.
- Given statement closing balances that disagree with replayed holdings, when
  review is shown, then the mismatch is listed as a reconciliation/quality
  issue in plain words; the app does not silently adjust holdings to match.
- **Duplicate import:** given a statement already imported, when the user
  imports the same file again, then the app reports it as already imported
  (duplicates identified at preview), commits zero new events, and every
  figure is unchanged. Given a newer statement overlapping partly with an
  older one, then only genuinely new transactions are added; identical
  same-day transactions that are legitimately distinct (occurrence index)
  both survive.
- **Wrong CAS password:** given a password-protected CAS, when the user enters
  a wrong password, then a plain-language error is shown, zero events are
  written, the password is not saved or logged, and the user can retry
  without restarting the import. Given repeated wrong attempts, then the app
  neither locks the user out nor reveals whether the file/PAN is valid beyond
  "could not open with that password".
- Given a corrupt, truncated, oversized, or misnamed file, when import is
  attempted, then it fails with a specific plain-language reason, writes
  nothing, and does not crash or hang.

## 4. Summary

- Given holdings and prices, when Summary is shown, then net worth, invested,
  gain, day change, XIRR, TWR vs Nifty 50, and asset mix are shown for the
  displayed scope, with prices-as-of date and data-quality state visible
  without drilling in.
- Given stale or missing prices, when Summary is shown, then figures use
  last-known prices, are labelled with their as-of date and a stale badge,
  and no holding is silently valued at ₹0 for lack of a price.

## 5. Holdings and holding detail

- Given a large portfolio, when the user searches/filters/sorts Holdings, then
  results update without jank and totals shown match the filtered scope
  labelling (filtered subtotal is never presented as portfolio total).
- Given a holding, when detail is opened, then FIFO lots (acquisition date,
  quantity, cost), events, and quality reasons in plain words are shown; lot
  quantities sum to the holding quantity and lot costs sum to invested cost.

## 6. Manual entries and unknown cost

- Given manual entry, when the user adds buy/sell, EPF, PPF, NPS, FD, SGB, or
  an opening lot, then it enters the same append-only ledger, replay, and
  quality model as imported events, and can be reversed.
- **Unknown cost is never ₹0:** given an opening lot with unknown cost and/or
  unknown acquisition date, when it appears in Holdings/detail, then cost is
  shown as "Unknown" (never ₹0, never today's date), the holding carries a
  plain-words quality reason, and gain/XIRR/tax figures either exclude it
  with a visible label or are marked incomplete — they never compute as if
  cost were zero. Given the user later supplies the cost/date, then figures
  update and the quality reason clears.

## 7. Tax

- Given realised disposals in a financial year, when Tax is opened for a PAN,
  then realised gains by holding period, dividends/interest, harvesting
  headroom and candidates, and the Schedule 112A worksheet match golden
  fixtures for the same inputs, per-PAN (never pooled across family).
- Given the Tax screen or any export, then an estimate disclaimer with the
  rules-checked date is visible; figures are never presented as a filed
  return or personalised advice.
- Given the user exports the 112A worksheet as CSV, then the file contains
  exactly the worksheet figures for the displayed PAN/year, is created only
  on that explicit action, and its filename contains no PAN or holder name.

## 8. Public price refresh, consent, and feed outage

- Given no prior consent, when any refresh is first triggered (manual or
  scheduled), then the consent sheet is shown first, naming sources, what is
  sent (public identifiers only), what is never sent, and IP visibility; no
  request is made before consent.
- Given consent and a refresh, when it completes, then prices update in Room,
  prices-as-of advances, and every request appears in "What left this phone"
  with source, host, purpose, time, and result.
- Given a source toggled off in Settings, when refresh runs, then no request
  is made to that source, manually or via WorkManager.
- **Feed outage:** given a source is unreachable, returns errors, or rate-
  limits (429), when refresh runs, then last-known prices remain in use with
  as-of/stale labelling, other sources still update, no figure drops to ₹0,
  the failure is recorded in the request log, and the app does not retry in a
  storm or fall back to cleartext.
- Given airplane mode, when the user uses every non-refresh feature
  (import, manual entry, Summary, Holdings, Tax, export, settings), then all
  work fully; only refresh explains it needs network.

## 9. Privacy, lock, and delete

- Given masking on, when any screen, notification, recents thumbnail, or
  TalkBack announcement is produced, then amounts and PAN are masked.
- Given app lock enabled, when the app is backgrounded past the auto-lock
  timeout or the device locks, then reopening requires biometric/PIN and no
  figures are visible before unlock.
- Given delete statement files/passwords, when confirmed, then saved
  statement copies and CAS passwords are gone and the ledger is untouched.
- Given delete all data, when confirmed behind app lock, then the app returns
  to first-run state, saved passwords/statements/log are gone, and reinstall
  restores nothing (`allowBackup=false`).

## 10. Accessibility and platform

- Given TalkBack, 200% font scaling, and 48dp targets, when every V1 screen
  is traversed, then all figures/actions are reachable and correctly
  announced, with no clipped amounts (per release-checklist §4).
- Given a 3–4 GB device with 5,000 events and a 100-page CAS, when cold start
  and import are measured, then budgets in release-checklist §5 are met.
- Given clock/timezone changes, when figures are recomputed, then business
  dates, holding periods, and gains are unchanged.

## 11. Explicitly not V1 (must not half-exist)

Backup/restore, desktop sync, look-through/overlap, corporate-action
auto-proposals, generic CSV/XLSX column mapper, plugins/MCP, email fetching,
widgets, notifications with amounts, iOS. Acceptance: none is reachable in
the V1 build, and no copy implies they exist; the data model (UUIDs,
append-only events) merely must not block them.
