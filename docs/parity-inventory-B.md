# Parity inventory B — Chavanni Inbox + Tax pages/components vs Homefolio

Static-text inventory only. No code edited, no Gradle run, no device check,
nothing executed. Chavanni: `~/workspace/analysis/chavanni/frontend/src/`
@ `82c60bf` (v0.7.0). Homefolio: `~/workspace/homefolio-android/`
(`app/src/main/java/com/homefolio/app/…` unless a `core/…` path is given),
tree as on disk 30 Dec 2026.

## How to read this

- **Present** — same feature/state/control in Homefolio static source
  (wording may differ where quoted).
- **Partial** — counterpart exists but data, controls, states or text
  diverge; the divergence is named. Never read Partial as "works".
- **Missing** — no Homefolio counterpart found in static source.
- **Server-only** — Chavanni feature is server/web-only by construction
  (multi-client review queue fed by MCP/REST tokens, webhook delivery
  from a server, passkey-scoped tokens, server-kept statement files,
  recipe store/contribution backend). Where Homefolio shows an honest
  "not here" note instead of a fake control, the note is quoted and the
  feature is still Missing/Server-only, not parity.
- Dynamic/server-supplied text (parser warnings, alert title/body,
  review-item titles/reasons/evidence, tax rule notes, quality briefs…)
  is inventoried as a *slot*, not quoted, because its wording lives in
  the Chavanni backend / Homefolio logic, outside these files.
- Cross-cutting props on nearly every Chavanni component: `privacy`
  (mask ₹/PAN), `sampleMode`, PAN scope, `themeKey`. Homefolio
  equivalents: amounts-hidden masking, sample ledger, shell PAN scope +
  asset bucket. Noted per row only where behaviour differs.
- Verdict counts are in §17, counted from the tables below.

## 0. File inventory (every file in scope)

### 0.1 Chavanni — 33 non-test files

| File | Lines | Role |
|---|---:|---|
| `pages/InboxPage.tsx` | 144 | Inbox shell, 4 tabs, stale banner, lazy Review/Alerts |
| `pages/TaxPage.tsx` | 635 | Tax shell, FY/PAN header, 4 summary cards, exports, tab dispatch |
| `components/inbox/InboxUploadTab.tsx` | 450 | Drop zone, queue, password, format override, export guide, commit result, contribute prompts |
| `components/inbox/InboxPreview.tsx` | 672 | Batch diff header, commit gating, account-owner/PAN cards, per-file accordions |
| `components/inbox/InboxPreviewItem.tsx` | 712 | Per-file diff table, filters, depository/instrument/conflict questions, reread impact |
| `components/inbox/ColumnMappingPanel.tsx` | 1010 | Manual column matching: sheet, fields, words, status, instruments, sample rows |
| `components/inbox/UnknownFileGuidance.tsx` | 120 | Unreadable-file guidance callout |
| `components/inbox/ContributeRecipeModal.tsx` | 200 | Generate broker recipe TOML + synthetic sample dialog |
| `components/inbox/InboxReviewTab.tsx` | 2079 | Review queue list + request pane (statement / change-set / corporate-action) |
| `components/inbox/ReviewParts.tsx` | 382 | Request row/title/icon, FigureRow field diffs, TotalsImpact |
| `components/inbox/HoldingImpactList.tsx` | 251 | Before/after holding impact rows for review |
| `components/inbox/RequestPane.tsx` | 32 | Phone overlay pane wrapper for a review request |
| `components/inbox/InboxAlertsTab.tsx` | 1320 | Alerts list, rules panel, phone-webhook panel |
| `components/inbox/InboxHistoryTab.tsx` | 333 | Import history table, reverse, read-again |
| `components/inbox/InboxStaleBanner.tsx` | 84 | "N sources need attention" banner |
| `components/inbox/reviewGrid.css` | 112 | Review-queue grid layout CSS |
| `components/tax/TaxRealizedTab.tsx` | 516 | Realized disposals table, section totals, carry-forward |
| `components/tax/TaxIncompleteSection.tsx` | 232 | Sales with unknown figures + fix actions |
| `components/tax/TaxSpeculativeSection.tsx` | 206 | Same-day speculative table |
| `components/tax/RuleDetails.tsx` | 166 | Per-sale expand: rules, cost source, assumptions, evidence badge |
| `components/tax/TaxHarvestTab.tsx` | 207 | Harvest intro, gain/loss/left-out sections |
| `components/tax/HarvestCards.tsx` | 140 | Harvest suggestion + left-out cards |
| `components/tax/ExitLoadTerms.tsx` | 61 | Exit-load terms expandable |
| `components/tax/TaxIncomeView.tsx` | 588 | Income cards, breakdown, OS periods, monthly chart, by-instrument, payout ledger |
| `components/tax/AnnouncedDividends.tsx` | 705 | Announced-dividend recording table/cards |
| `components/tax/ForeignAssetsTab.tsx` | 593 | Schedule FA Table A3 + foreign-tax worksheet |
| `components/tax/ForeignTax.tsx` | 274 | Residency question, foreign panel, gain/dividend details, employer-value form |
| `components/tax/TaxPanPicker.tsx` | 64 | "Select a Family Member (PAN)" cards |
| `components/holdings/TaxClassPanel.tsx` | 340 | Per-fund tax-class override with preview (opened from Tax/Holdings) |
| `components/common/EnterRateButton.tsx` | 27 | Enter missing FX rate (used by incomplete sales) |
| `hooks/useInboxImport.ts` | 2100 | Whole import state machine (batch, answers, commit, reread) |
| `lib/inbox.ts` | 293 | Inbox types, missing-points computation, diff filter type |
| `lib/tax.ts` | 113 | Evidence/bucket/cost-source labels, employer-value copy |

Test files present (assert the text above; not inventoried line-by-line):
`pages/TaxPage.test.tsx`; `components/inbox/{ColumnMappingPanel,
ContributeRecipeModal,EtradeInbox,HoldingImpactList,InboxAlertsTab,
InboxHistoryTab,InboxPreview,InboxPreviewItem,InboxPreviewItem.recipes,
InboxReviewTab,IndianListing327,ReviewParts}.test.tsx` +
`components/inbox/__tests__/InboxReviewTabCa.test.tsx`;
`components/tax/{AnnouncedDividends,ForeignAssetsTab,HarvestCards,
TaxRealizedTab}.test.tsx`; `hooks/useInboxImport{,.recipes}.test.tsx`.
No tests for `InboxPage`, `InboxUploadTab`, `InboxStaleBanner`,
`UnknownFileGuidance`, `RequestPane`, `TaxHarvestTab`, `TaxIncomeView`,
`TaxIncompleteSection`, `TaxSpeculativeSection`, `ForeignTax`,
`TaxPanPicker`, `RuleDetails`, `ExitLoadTerms`, `TaxClassPanel`.
E2E specs touching this slice: `frontend/e2e/{inbox-alerts,
inbox_and_layout_edges,inbox_pan_refresh,review-queue,
import_batch_reread,announced-dividends,foreign_assets,
foreign_share_tax,broker-recipes,etrade_stock_plan,schwab_import}.spec.ts`
(+ journeys/phone/layout specs).

Shared Chavanni dependencies outside scope: `components/ui`
(Card/Button/Badge/Callout/Tabs/SegmentedControl/Field/Input/Select/
NativeSelect/Checkbox/Dialog/Overlay…), `components/common/{InfoTip,
QualityBadge,PanText,ResultMessage,EmptyState,LedgerTable}`,
`components/money/Money`, `charts/LedgerChart` (ECharts),
`lib/{api,download,pan,privacy,sourceLabels,istDate,units,quality,
recipeStatus,eventEdit}`, `api/schema.d.ts` (DTOs). Backend endpoints
named in §16 are evidence only; backend code is out of scope.

### 0.2 Homefolio counterparts

| File | Lines | Covers |
|---|---:|---|
| `feature/inbox/InboxScreen.kt` | 1402 | Shell+tabs, stale banner, Import tab, History tab, password/sheet/column-mapping dialogs, saved mappings |
| `feature/inbox/InboxTabs.kt` | 731 | Tab strip, To-review tab, Alerts tab + rules |
| `feature/importreview/ImportReviewScreen.kt` | 2508 | Single-file preview/diff/decisions/commit/undo (the Preview+PreviewItem counterpart) |
| `feature/tax/TaxScreen.kt` | 1334 | Tax shell, FY selector, realised/harvest ledgers, headroom, exports |
| `feature/tax/TaxTabs.kt` | 1571 | Tab strip, exemption strip, realized/income/foreign sections, speculative |
| `feature/detail/HoldingTaxSection.kt` | 553 | Tax-class/FMV/STT/SGB edit dialog (TaxClassPanel counterpart) |
| `feature/healthdepth/HealthDepth.kt` (`Alerts`, ~l.618+) | — | Alert rules engine/config |
| `data/importing/{StatementImport,ImportReviewDecisions,MapperLifecycle,CasPasswordStore,PdfBoxTextExtractor}.kt` | 2759/922/372/151/778 | Parse/preview/commit plumbing behind Inbox |
| `core/tax/*.kt` (16 files) | 3329 | Estimator, classifier, harvesting, income, 112A, pack, speculative, carry-forward, bonus-stripping, EPF, SGB |
| `ui/state/HomefolioState.kt` | — | `taxState`, import state, alert dismiss/snooze/concentration prefs |

No Homefolio file corresponds to: `InboxReviewTab` queue store,
`ContributeRecipeModal`, `AnnouncedDividends` recording,
`ForeignAssetsTab`/`ForeignTax` computation, webhook panel.

## 1. Inbox shell (`InboxPage.tsx`)

| Chavanni feature / state / control | Verdict | Evidence / divergence |
|---|---|---|
| H1 "Inbox"; Tabs "Inbox views": `To review (n)`, `Alerts (n)`, `Import`, `History (n)` | Present | `InboxTabs.kt:InboxTabStrip` same 4 labels + counts (review/alerts only when >0, History always) |
| Default tab: review if pending>0, else alerts if active>0, else Import; user pick sticks; controlled via `activeSubTab`/`onChangeSubTab` (URL) | Partial | Same default logic `InboxScreen.kt` (~l.930); no URL/deep-link state (Android nav state only) |
| Lazy Review/Alerts with fallbacks "Loading review queue…"/"Loading alerts…" | Missing | No loading state; tabs render synchronously from local state |
| Tab switch clears import error | Partial | Error is per-import-state message; no explicit clear-on-tab-switch found |
| Unfinished-preview tracking (`unfinishedRef`/`onUnfinishedChange`): leaving page warns work is unfinished | Missing | No leave-warning; preview state just persists in `HomefolioState` |
| `sampleMode`, `privacy` props threaded to all tabs | Partial | Amounts-hidden threaded; sample ledger exists but Inbox does not special-case sample (Chavanni disables webhook/sync in sample) |
| Stale banner above every tab (see §2) | Partial | See §2 |

## 2. Stale banner (`InboxStaleBanner.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Warning callout "N source(s) need(s) attention", per-chip label + age ("prices as of…, last checked…", "Nd old", "never synced") | Partial | HF banner lists only `STATEMENT_STALE` alerts (`InboxScreen.kt` ~l.965), title/body from alert engine; no per-feed chips, no age/last-checked text |
| Feed chip action "Sync now"/"Syncing…" runs server job, disabled while any job runs or in sample ("Not available with sample data") | Missing | No sync button in banner; price refresh lives elsewhere (consent-gated). Server job itself Server-only, on-device refresh equivalent exists but is not wired here |
| Statement chip action "Import statement →" (hidden on Import tab) | Present | Same text/button, switches to Import tab; HF shows it whenever banner shows and tab ≠ Alerts (incl. on Import — minor divergence) |
| Job failure → error slot | Missing | No job, no error slot in banner |

## 3. Import / upload (`InboxUploadTab.tsx` + `useInboxImport.ts`)

| Feature | Verdict | Evidence |
|---|---|---|
| 3-step progress header "1 Select files → 2 Review changes & account owners → 3 Add to ledger" with done ✓/active states | Partial | HF static line "Select files → Review changes & account owners → Add to ledger" (`InboxScreen.kt`); no step state/✓ |
| Legend "+ New, ≈ Settles broker trades, ? Needs answer, = Duplicate, ! Conflict before writing anything to your ledger" | Partial | Same statuses exist in ImportReview summary rows; legend sentence absent from Import tab |
| Drag-and-drop zone + click-to-browse, `multiple`, accept `.pdf,.csv,.xlsx,.txt,.dpc9`, drag-active styling, "N file(s) queued — click or drop to add more" | Partial | Single-file `OpenDocument()` picker only (`InboxScreen.kt:131`); no drag-drop (Android), no multi-pick. HF accepts PDF/CSV/XLSX/ZIP/JSON by MIME — ZIP/JSON are HF additions, `.txt`/`.dpc9` (CDSL Easi) not in picker MIME list |
| Supported-formats line (CAMS/KFintech/MFCentral, NSDL/CDSL, Zerodha, E*TRADE, Schwab, Groww/Kotak Neo/Kuvera/Upstox, CDSL Easi, Chavanni CSV, any CSV/Excel by column matching) | Partial | HF line: "CAMS, KFintech or MFCentral CAS, NSDL/CDSL CAS, a Zerodha, Groww, Kuvera or Upstox export, any broker CSV/XLSX (columns matched for you), or a statement-v1 JSON…" — E*TRADE/Schwab/Kotak Neo/CDSL Easi/Chavanni-CSV absent, matching parser gaps (foreign vertical Missing, §15) |
| Queued-file chips (masked name, KB size, per-file Remove ✕), "Queued files (n, sorted by filename)", "Clear all" | Missing | One file at a time; no queue, sort, sizes, remove/clear |
| "CAS PDF password (if any)" field up front, placeholder "Leave blank to try saved CAS passwords from Settings" | Partial | HF asks reactively in a dialog ("Statement password", "This statement is password-protected… never leaves it", PAN hint, "Remember password on this phone, encrypted"); saved-password retry exists (`StatementImport.kt` ~l.762). No up-front field; remember-on-phone is HF addition |
| "Format override" select: Auto-detect + 11 forced formats (CAS, Zerodha CSV/XLSX, CDSL Easi tilde/CSV, E*TRADE ×3, Schwab ×2, Chavanni CSV) | Missing | Auto-detect only; no override control anywhere in HF Inbox |
| Submit "Preview diff"/"Preview N files"/"Previewing…", disabled states; step text + slow hint "Still reading, or waiting for another file to finish…" | Partial | Picking a file goes straight to preview ("Choose statement file"/"Reading statement"); no explicit Preview step, no per-file progress/slow text |
| "Download CSV template" (`chavanni_import_template.csv`, generated client-side) | Missing | No template download/share in HF |
| Collapsible "How to export your statements" guide, 8 cards (CAMS detailed-vs-summary, Zerodha Console path, Groww/Kuvera/Upstox paths, Any Other Broker, NSDL/CDSL+Easi, E*TRADE 3 files + skip list, Schwab 2 files, EPF/PPF/NPS via template) | Missing | No export guide; only the one-line format summary |
| Error callout slot | Present | `importState.message` shown on Import tab |
| Commit success callout (focus moved to it, announced once) + "Import notices (n)" warning list (privacy-masked) | Partial | HF success is ImportReview "Import added / N rows added…" screen with counts/notices; no focus/announce-once semantics, notices not a separate titled list |
| Post-commit "Contribute this format" prompts per manually-mapped file (Dismiss all / per-file dismiss) | Missing | See §7 |
| Batch semantics in hook: multi-file preview/commit, ordering (E*TRADE BenefitHistory before Cash), sibling re-preview, answer carry-over across re-previews, outdated-preview versioning, commit-click never auto-commits | Missing | Single-file state machine; the answer-preservation/outdated machinery has no counterpart because there is no batch. (Single-file equivalents: conflict/needs-review answers persist in `ImportReviewDecisions.kt`) |
| Share-from-mail / open-with file intake | Missing | No `ACTION_SEND`/`EXTRA_STREAM` intake in HF (grep: only outbound share). Chavanni web equivalent is drag-drop; Android expectation is share-sheet — absent either way |

## 4. Batch preview + account owners (`InboxPreview.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Card heading "Diff preview: <file>" / "Batch diff preview: N files"; totals line `+n new, ≈ n settle broker trades, ? n need an answer, = n duplicate, ! n conflict (skip preselected), ↺ n skipped before, n closing snapshots`, reread suffixes, "n failed to parse" | Partial | HF ImportReview: file/period/txn/holding/skipped header + summary rows (Will be added/Duplicate/Cancelled/Needs review/Conflict/Warnings/Skipped/closing total). No settles/questions/skipped-before/snapshots totals in header (settled remainder is its own card, §5) |
| "Before you can commit:" missing-points callout (focus to first point) | Partial | HF blocks Add with count text ("…blocking…") and per-section guidance; no consolidated missing-points list |
| Lost-edits confirm checkbox "I understand n change(s) I made by hand will be lost" gating commit | Partial | HF reverse-import dialog warns generically "Hand edits… can be lost"; no enumerated lost edits, no pre-commit checkbox (reread flow absent, §10) |
| Foreign-rupee confirm "I understand amounts for <instruments> will be read as rupees (₹)" | Missing | No non-Indian-ISIN rupee confirmation in HF import |
| Commit button label state machine: Committing…/Waiting for preview…/Already imported/Nothing to commit yet/Fix n missing points first/Preview again to commit/Confirm n lost changes first/Confirm rupee amounts first/Commit re-read (nothing changes)/Commit changes/Commit N files (M txns)/Commit M transaction(s); blocked-reason text beside it | Partial | HF "Add N transactions" / "Adding rows" + blocking-count text; most label states absent (no batch/reread/already-imported-as-button-state) |
| "Preview again" (outdated/failed) and "Close preview" buttons | Partial | HF "Cancel import" exists; no Preview-again (no outdated state), no Close-preview distinct from cancel |
| "Whose account is this?"/"Accounts in this file" owner cards per account: institution·external-id, status line (Secondary joint copy (skipped)/Choose whose file(s) these are/Use the shared PAN above/Confirm PAN before commit/PAN chosen before commit/Matched existing PAN/PAN detected in file/PAN confirmed), file list, "One choice covers all n files…" | Partial | HF "Accounts" section lists person (masked PAN ending)/row counts, "No person identified on this statement" — read-only. No owner choice, no joint-copy status, no per-account status line |
| Shared-PAN card "One PAN for n accounts in this file… Enter it once…" + "Use for all" (Enter applies) | Missing | No PAN entry in HF import at all |
| Per-account PAN control: select existing PAN / "Other PAN…" custom input (masked, Reveal/Hide PAN toggle, Enter re-previews, never commits), "Change" button, account error callout | Missing | HF never asks for PAN; identity is masked-PAN derived from file. Raw PAN entry/reveal has no counterpart (by design — HF stores masked only) |
| "Link to existing account" select (Auto (create or match) + existing accounts with owner PAN/No PAN) | Missing | No account-linking control in HF import |
| Per-file accordion rows: filename, source label, `+n new, ≈ n settle trades, ? n to answer, ↺ n skipped before, = n dup, ! n conflict`; badges Parse error / Answer reset / Commit error / Committed +n · settled n / Already imported | Partial | Single file, no accordion; HF summary rows + warnings cover parse/commit outcomes; "Answer reset" and per-file committed/settled badges absent |

## 5. Per-file diff (`InboxPreviewItem.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Recipe-ambiguous callout: "Use <recipe>" buttons + status badges + "Match the columns yourself" | Missing | No broker-recipe system in HF (recipes frozen in parser code) |
| Unknown-file guidance (see §7) / mapping-offer error + match-columns button / plain parse error | Partial | HF parse errors are message text; structured guidance absent (§7) |
| "Transcribed by an agent — check every row…" banner | Missing | No agent-transcription provenance in HF |
| "Matched recipe: <name>" + verified/unverified badge + unverified caution + match-columns override | Missing | As above |
| "Change the column matching" re-open for mapped files | Present | HF "Edit mapping" in ImportReview column-mapping section |
| Preview/answer/commit notice callouts (slots) | Partial | HF warnings section ("Check these before adding (n)", grouped ×count) covers parser notices; answer-reset notice absent |
| Instrument questions: prompt callout, "Use <name> (ISIN)"/"Same as <name>"/"Save as a different share" toggle buttons | Missing | No same/different-share question in HF preview; identity resolved by parser or needs-review edit |
| "Parser & reconciliation notices (n)" list | Present | HF warnings list (privacy-masked) |
| Already-imported callout: rows left out, "Read this file again" (suppressed while other files wait), removed-rows recovery explanation | Partial | HF duplicates are counted/skipped with reasons; no already-imported callout, no read-again, no recovery text |
| Reread impact: "Nothing changes in your holdings." / unanswered prompt / Holding–Units before–after table (balance assets as money) / units-same note / undo-decisions list / lost-edits list | Missing | No reread flow (§10) |
| Diff filter segmented control "Show rows": All/+ New/≈ Settles/? Questions/↺ Skipped before/! Conflicts/= Duplicates (conditional segments, counts) | Missing | HF transaction list is unfiltered (sections for conflicts/needs-review instead); no status filter |
| Depository group cards: instrument, masked PAN, Add/Skip units, select with question-kind labels (Add as bonus (cost ₹0)/transfer in (keeps cost)/(cost unknown)/sale (price unknown)/transfer out; Skip (already counted)/(leave the units); "(suggested)" marker, not preselected), no-question reasons | Partial | HF "Unmatched depository remainder" card: Add remainder/Skip remainder per row with settled/unmatched units. No bonus/transfer/sale kind labels, no suggested marker, no PAN, grouped by row not instrument |
| "Settles n depository rows already in your ledger" callout + per-row credit/debit, remainder-unsettled list | Partial | HF settled quantity stated per remainder row; no settled-rows callout/list |
| Diff table columns Diff/Date/Type/Instrument/Account/Units/Amount/Reason-Action; status badges (+ New/≈ Settles trades/? Needs answer/! Problem/! Conflict/Skipped before/= Duplicate/Already counted); FD reference; foreign amount + INR equivalent (@ ₹rate, date) / "Rate not fetched yet" / "No rate for <date>"; "Tax withheld: … (country)" | Partial | HF transaction rows: name/status/type/date/units/price/amount, folio/account, PAN masked, statement row #, low-confidence and units×NAV mismatch flags (HF additions). No table columns, no FX conversion/withholding display (foreign Missing), no Already-counted/Skipped-before statuses |
| Conflict resolution select per row: Skip (keep existing)/Skip again/Keep both/Replace existing (#id), skip preselected | Present | HF conflict cards: Keep existing/Keep both/Replace + "Apply to all" (HF addition) + compare panes "On this statement"/"Already in your ledger" |
| Needs-review row editing (HF-side counterpart) | Present | HF goes further: fix date/quantity/amount inline, Include/Exclude per row, "Exclude all of these rows" — Chavanni questions are answer-only, no row field editing in preview |

## 6. Column mapping (`ColumnMappingPanel.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Panel "Match the columns yourself", Close button; live plan re-check on every answer (debounced, newest-wins, fields stay usable/focused) | Partial | HF `ColumnMappingDialog` in `InboxScreen.kt` ("Match columns", file·sheet subtitle); validation on Import, no live plan/sample re-render |
| Sheet picker "Which sheet should I read?" + hidden-sheet/formula/NPS notice callouts (slots) | Partial | HF separate "Choose sheet" dialog (Hidden/Empty labels, "Add manually instead"); formula/NPS notices absent |
| Columns table: each heading → meaning select (Ignore/Date/Buy or Sell (type)/Name/ISIN/Ticker/Quantity/Buy quantity/Sell quantity/Price/Amount/Fees or charges/STT/Transaction ID/Folio or account…) | Present | HF column rows with same field set (Ignore/Date/Type/Name/ISIN/Ticker/Quantity/Buy qty/Sell qty/Price/Amount/Fees/STT/Trade ID/Account) |
| "What kind of holdings are in this file?" Shares or ETFs / Mutual funds | Present | HF "Holdings in this file (required)": Mutual funds / Shares / ETFs |
| "Account name" input, placeholder "For example Groww, or my folio" | Present | HF "Account name (required/optional)", "e.g. Zerodha demat" |
| "The amount is:" Before charges / After charges; "Negative charges are credits" checkbox (conditional credit question) | Partial | HF amount-basis choice present; negative-charges-as-credits question absent |
| "How are dates written in this file?" Day/Month/Year vs Month/Day/Year with worked examples | Partial | HF "Date order (required)" choice; worked-example labels absent |
| "How do we tell a buy from a sell?" quantity sign / separate Buy+Sell columns / all purchases (+ hint to use type column) | Present | HF "Trade direction": Type column / Qty sign (+/-) / All buys (buy-sell-columns via Buy qty+Sell qty fields) |
| "Words in the type column": per-word meaning Buy/Sell/Leave these rows out (restricted words unanswered until leave-out chosen) | Missing | No type-word mapping in HF dialog |
| "Order status columns": per status-word Use these rows / leave out | Missing | No status-word mapping |
| "Instruments" questions: closest catalogue matches select, "Save as a different share (no ISIN)", "Enter an ISIN instead…" + ISIN input ("For example INF123A01010"), partial-ISIN handling | Missing | No instrument-identity questions in HF mapping |
| "First rows as Chavanni reads them" sample table Date/Type/Name/Quantity/Price/Amount/Fees (privacy-masked) | Missing | No sample-row preview; HF shows notes count ("• and n more notes") only |
| Error states: "Could not read this file" + Try again/Close; "Fix these before importing (n)" list; "Still needed" list; stale-plan handling | Partial | HF required-field labels + import error message; no fix-list/still-needed enumeration |
| Saved mapping prefill notice "Saved mapping for these columns is filled in…", "Delete saved mapping" (in panel) | Partial | HF saved mappings listed on Import tab with Edit/Forget; remember/update tickboxes in dialog ("Remember for this format after the import is added (headings only, no balances). Discarding or undoing removes it." / update-existing variant); no in-panel delete, no prefill notice |
| "Continue to preview" gated on plan readiness | Partial | HF "Import rows"/"Importing" button in dialog goes to preview; gating is required-fields only |
| "Show rows needing review in the preview (they are not added until I answer them)" tickbox | Present | HF-only addition in mapping dialog (no Chavanni counterpart) |
| Server plan endpoint `/api/imports/mapping/plan`, saved-mapping DELETE | Server-only | HF mapping is on-device; endpoint itself has no counterpart, behaviour rows above |

## 7. Unknown file + recipes (`UnknownFileGuidance.tsx`, `ContributeRecipeModal.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Guidance title variants: matched-recipe-but-unreadable / matched-needs-answers / "This looks like a <brand> export (<kind>)" / damaged PDF / "Chavanni can't read this <kind> yet" | Missing | HF error is a single message string; no brand/kind classification UI |
| Kind-specific lines: damaged → download again; locked → password; PDF → not a CAS; csv/excel → no headings found | Partial | HF messages cover locked-PDF and not-a-CAS in prose (`StatementImport.kt` ~l.1249); damaged/no-headings variants not distinguished in UI |
| "Columns found" badges (+ "and n others"), "Rows that couldn't be read" list, "Saved mapping still needs answers" list | Missing | No columns-found display in HF |
| "Match the columns yourself" button (when matchable) | Present | HF mapping dialog opens for unknown CSV/XLSX layouts ("This file layout is not built in yet. Pick what each column means…") |
| "Supported formats" list + "Download this instead" recommendations | Missing | No supported/recommended-download lists |
| Contribute dialog: broker/report/download-hint fields, "Generate recipe & sample"/"Regenerate files", generated TOML + synthetic sample previews, "Download recipe (.toml)", "Download sample", "Open GitHub contribution form", zero-personal-data copy | Missing | No recipe generation/contribution in HF. Generation is local in Chavanni too (only the GitHub form is external), so this is Missing, not Server-only |
| Broker recipe matching/ambiguity/unverified status in preview (see §5) | Missing | No user/bundled recipe store, install, enable/disable in HF Inbox (Settings recipe card is inventory C) |

## 8. Review queue (`InboxReviewTab.tsx`, `ReviewParts.tsx`, `HoldingImpactList.tsx`, `RequestPane.tsx`)

The queue is fed by other clients (MCP/REST tokens, plugins, corporate-action
proposer) submitting statements/change-sets for approval. That producer
side is Server-only; the approval UI is inventoried below.

| Feature | Verdict | Evidence |
|---|---|---|
| Empty state "Nothing waiting for review / Files, corporate actions and edits wait here until you approve them." | Present | Identical text in HF `InboxReviewTab` + "Import a statement" button (HF addition) |
| Loading "Loading review queue…"; load-error callout "The review queue couldn't be loaded"/"This list couldn't be refreshed, so it may be out of date" + Try again | Missing | No async queue load in HF |
| Pending (n) / Resolved (n) lists; request rows with kind icon, title (own "Company: action (date)" split), meta (kind · summary · producer), "· Needs details", "· Inferred from prices", settled outcome+day | Partial | HF lists live preview needs-review rows ("Needs your answer (n)", name/date/PAN/reasons/amount, "Found by Chavanni", Ready to fix/Blocked) + Imports in review + Resolved import batches. No change-set/corporate-action requests, no producer, no inferred/needs-details flags. HF comment admits: "no persisted cross-import review-request store yet… says so instead of faking a second approval path" (`InboxTabs.kt` ~l.168) |
| Request pane: phone overlay over list ("Request n of m"/"Resolved request", Back closes, history-entry restore, return-from-holding reopen) / desktop side pane | Missing | HF review is a full screen (ImportReview), no queue pane |
| Detail header: title (holding link), kind/source, "Found by Chavanni"/"From <producer>" + date, "n submissions merged", outcome+date, Transcribed-by-agent / Inferred-from-prices badges | Missing | No producer/merged/transcribed metadata in HF |
| Actions by state: pending Refresh / Reject-or-Dismiss-or-Neither-Dismiss / Open holding (needs-details) / Approve; applied Undo; rejected/undone/failed Reopen; busy labels Approving…/Dismissing…/Undoing…/Reopening… | Partial | HF approve-equivalent is Add in ImportReview; undo exists post-import and in History. No Reject/Dismiss/Reopen of a request, no Refresh preview |
| Result messages "Approved/Rejected/Reopened/Undid "<title>"." dismissible; error message with item title | Partial | HF import-added/undone screens; no per-request result message |
| Stale-preview banner + "Refresh preview" (409 `preview_stale`, option choice preserved) | Missing | No server preview to go stale |
| "Out-of-scope PAN" warning (token read-scope) | Server-only | Token scopes do not exist on-device |
| Guidance slot; proposal warnings list | Partial | HF warnings list in ImportReview |
| "Choose which proposal to apply" radio options (inferred badge, "Proposed by <producer>") | Missing | No competing proposals in HF |
| Applied summary "Edited n · Deleted n", change-set warnings/blocking errors | Missing | No change-sets |
| Shortfall confirmation: message, per-disposal shortfall list, "Confirm unit shortfall and approve anyway" checkbox (signature-bound) | Missing | HF blocks needs-review rows instead; no shortfall-approve path |
| "Proposed edits (n)"/"Proposed deletions (n)"/"Proposed operations (n)" with per-op include checkbox, status badge (Ready/Changed since proposed/Blocked/Skipped/Skipped (changed)), field diffs (before → after, (derived)), reason, owner PAN, "Untick all changed rows", linked RSU-cover/NPS-leg deletion notes with holding links | Missing | No proposed edit/delete ops in HF. (Manual edit/delete of own transactions exists in Holdings — inventory A — not as approvable proposals) |
| "What changes"/"What you hold now" holding impact list (units/balance/cost/stated-value before→after, known↔unknown transitions) | Partial | HF ImportReview reconciliation card compares statement closing total vs ledger per holding (Matches/Does not match/Nothing to compare) — different computation, no cost/stated-value impact |
| Totals impact (Cost basis/Realized gains/Estimated tax before→after, unchanged-totals sentence) + per-FY "Realized gains & estimated tax impact" with owner PAN | Missing | No approve-impact preview in HF |
| Evidence section: source, quote, web links | Missing | No evidence attachments |
| Auto-apply reasons list ("waited for manual review" why) | Missing | No auto-apply |
| Statement request: password form "This PDF is password-protected" + Unlock & preview (typed password forgotten on discard), "Download file", "Match columns in Import" hand-off, warnings, counts heading "n new transactions…", row list (max 100 listed) with status badges, FX/withholding display, conflict selects | Partial | HF equivalents exist only for own picked file (§3–§5); queued-file download/password/match-columns hand-off Missing; row cap absent (all rows listed) |
| Statement questions in queue: Confirm account owners (PAN select), Depository settlement questions (Add units/Skip), Confirm matching shares (Use/Different share), foreign-ISIN rupee checkbox | Partial | Depository remainder Present (§5); owner-PAN/matching-share/rupee questions Missing as in §4–§5 |
| Review endpoints `/api/review-items…` (list/detail/preview/approve/reject/reopen/undo/file) | Server-only | No counterpart; HF queue is local preview state |

## 9. Alerts (`InboxAlertsTab.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| State filter segmented "Show alerts": Active (n)/Snoozed (n)/Dismissed (n)/Resolved (n)/All | Present | Same 5 filters with counts (`InboxTabs.kt:AlertStateFilter`) |
| "Run now"/"Checking…" re-checks all enabled rules (daily server job too) | Partial | HF "Run now" re-evaluates live rules and reports "Checked just now: n active alert(s)"; evaluation is already live on ledger change, no daily job (WorkManager equivalent not wired to alerts) |
| "Rules" toggle panel; "Phone webhook · Off/On · <preset>/Paused/Sample mode" toggle | Partial | HF rules are always-visible section, no toggle; webhook button absent (see below) |
| Post-restore paused-webhook banner + Review webhook/Resume | Server-only | No webhook/restore-pause concept in HF |
| Rules panel: "Alert rules / Fixed built-in rules checked daily and whenever you click Run now.", Close, "Loading rules…" | Partial | HF "Alert rules" section lists rule titles; no daily-check copy, no loading state |
| Per-rule enable checkbox + severity select Info/Warning/Action + Save/Saving… | Missing | HF rules cannot be enabled/disabled or re-severitised in UI; config defaults only (`Alerts.Config`). Severity exists in engine (INFO/WARNING/CRITICAL — note CRITICAL vs Chavanni Action naming) |
| Rule-specific config: 112A headroom min ₹ + window start/end MM-DD + "From 1 March"/"Year-round" presets; statement max import age days (blank=Settings); price-feed max data age days; concentration max weight % + Scope Whole family/Per person | Partial | Engine config + validation mirror Chavanni bounds (`HealthDepth.kt` ~l.646), but UI exposes only concentration % chips (25/40/60). Headroom/age/window/scope controls Missing; headroom + corporate-action inputs never supplied by `rememberInboxAlerts` (only concentration, statements, `sync-nav` feed date) so those two rules cannot fire |
| Webhook panel: enable, preset Telegram/ntfy/Discord/Slack/Custom, minimum severity, per-preset credential fields with saved-secret hints + Clear-saved checkboxes, custom URL/auth header/content-type/body template `{title}/{body}/{link}`, allow-local-address + reconfirm checkboxes, Save webhook, Send test ("Save your changes to send a test."), sample-mode disabled copy | Server-only | HF explicitly: "No phone webhook: Homefolio does not send alerts to Telegram, Discord, Slack or any other service. Alerts wait here and in Quality until you open the app." (`InboxTabs.kt` ~l.610). Deliberate offline-policy exclusion, still not parity |
| Alert cards: severity badge, "Unknown figure" badge, source label, title/body (privacy-masked), deep-link button (Open Tax/Holdings/Quality/To review/Import/Open), Snooze 7d/Snooze 30d/Dismiss, Reopen (snoozed/dismissed/resolved) | Partial | HF alert rows: severity·title, body, Snoozed-until/Dismissed state, Snooze 7d/30d, Dismiss; statement-stale gets "Import statement →". No per-alert Reopen (bulk "Reopen n dismissed alert(s)" instead), no deep-links to Tax/Holdings/Quality, no Unknown-figure badge, no source label |
| Delivery status per alert: Delivered/Queued/Delivery error + attempt count + Retry delivery; blocked-by-privacy / below-severity / paused-after-restore skipped reasons | Server-only | No delivery in HF |
| Empty states: "No active alerts." (+ "Click Run now to check…"), per-filter empties, loading "Loading alerts…" | Partial | HF "No active alerts."/"No <filter> alerts."/"No resolved alerts." + resolved-explanation text; no loading state |
| Error/status result messages (load/run/action/rule/webhook failures, "Saved rule…", "Saved phone webhook settings.", test/resume results) | Partial | HF run-result message only; no error slot for alert actions |
| Alert endpoints `/api/alerts…`, `/api/alerts/rules…`, `/api/alerts/webhook…` | Server-only | On-device engine instead |

## 10. History (`InboxHistoryTab.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Empty card "No statements imported yet. Import a CAS PDF or broker tradebook above…" | Partial | HF "No imports yet / Statements you add will appear here, and each one can be undone." + Choose statement file button |
| Table ID/Filename/Source/Imported at/Events/Status/Action; filename masked; Auto-applied · producer badge; Transcribed by an agent badge; status badge (committed/…) | Partial | HF history rows (not table): filename (hidden in privacy), source label, date, added/duplicate/conflict counts, status Added/Undone/In review, totals header "Transactions added n from m imports". No ID, no auto-applied/transcribed badges |
| "n row(s) not added" expandable per import with reasons (privacy-masked) | Missing | HF shows duplicate/conflict counts only; not-added rows/reasons not retained per batch |
| Reverse flow: Checking… → confirm inline Reverse import/Cancel, preceded by enumerated hand-edits-that-will-be-lost list; refused reverse not offered | Partial | HF Reverse → dialog "Reverse this import?" with generic hand-edit warning, Reverse import/Keep import. No enumerated lost edits, no checking state |
| Undo result callout: reversed/restored counts, "People, accounts and instruments created by the import stay.", auto-decisions list or "No other decisions were needed.", Dismiss | Partial | HF "Import undone / Your ledger is back to how it was before this import." No counts, decisions, or stay-note |
| "Read this file again" per import (server-kept original), replace-unfinished-preview confirm ("Replace them"/Cancel), locked-PDF password prompt + "Read with password", saved-file-missing error | Missing | HF does not keep original statement files; no reread. Server-kept files are Server-only as implemented, but on-device keeping is possible — counted Missing |
| History count in tab label | Present | §1 |

## 11. Tax shell (`TaxPage.tsx`, `TaxPanPicker.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| H1 by tab: "Tax & Schedule 112A" / "Dividends & Interest Income" / "Foreign Assets & Tax" | Partial | HF title "Tax" + tab labels; foreign section has own "Foreign Assets & Tax" heading |
| Scope chip: person label + "PAN" + masked PAN, or "Family Scope" | Present | HF scope chip (person/masked id or Family Scope) + FY; shell bucket also scopes tax (HF addition) |
| "Financial Year" select, options "FY <fy> (Apr–Mar)" | Present | HF FY pill+menu, same label format |
| "Download tax pack" primary (per-PAN only) + status line Complete / "Incomplete: n thing(s) missing" (`aria-describedby`) + download error callout | Partial | HF "Download tax pack (share CSVs)" shares concatenated per-person CSVs as text; no ZIP, no Complete/Incomplete status, no error state. Pack contents §14 |
| "Export Schedule 112A CSV" (realized/harvest, per-PAN) / "Export Income CSV" (income tab), sample-prefixed filenames | Partial | HF "Preview Schedule 112A worksheet" + share dialog (80-line preview, privacy-hidden preview block, Share/Close); "Export Income CSV" label present but also via preview/share. No direct file download, filenames differ |
| "Preview tax summary CSV" | Present | HF-only addition (no Chavanni counterpart) |
| Not-verified tax-labels warning callout (FY rates + 111A note slot) | Partial | HF disclaimer "Estimate only, based on rules checked <date>. Not tax advice. Confirm with your CA before filing." + per-figure not-verified notes; no FY-labels warning banner |
| Tabs "Tax views": `Realized gains (n)`/`Realized gains & 112A`, `Tax harvesting`, `Dividends & Interest (n)`, `Foreign assets` (only when person+year has foreign worksheets; choice remembered when tab disappears) | Present | Same 4 tabs/counts; HF foreign tab shown when foreign holdings recorded (not worksheets), falls back to Realized similarly |
| Foreign-tax panel above realized/income when applicable (§15) | Missing | §15 |
| Tax-quality warning callout (quality brief lines) when not exact | Partial | HF unknown/partial notes at figures + leaves-out list; no quality-brief callout |
| 4 summary cards (per-PAN, realized/harvest): Equity LTCG (112A label+InfoTip) amount + exemption progress bar (tone ≥80%/≥100%) + Tax-free room left + Exemption left + headroom explanation variants + exemption-order Not-verified note; Equity STCG (111A) + Est. tax; Debt/specified (50AA, +foreign-in-slab suffix) + Other LTCG; Est. CG Tax card (leaves-out InfoTip count, Taxable 112A, exemption-order note, "Losses set off lowest-taxed first" + Not verified + InfoTip) | Partial | HF `ExemptionStrip` has same 4 figures (112A+room, 111A, debt/other, est. CG tax incl. 4% cess, leaves-out expandable, exemption-order/loss-set-off not-verified text) but family-scope aggregates across PANs with per-PAN headroom panel below; progress bar is in per-person headroom panel, not the card; InfoTips replaced by inline text; unknown-figure handling present (—/partial) |
| "Filters only change the rows below; totals cover all this PAN's assets." (asset filter active) | Partial | HF equivalent: "Totals cover the selected scope and asset bucket; the search below only filters rows." — bucket scopes totals too, unlike Chavanni rows-only filter |
| No-PAN empty card "No family members yet…" + Import statements / Add a PAN in Settings buttons | Partial | HF "No people shown yet / Add holdings, or explore the sample data…" + bucket-empty card "Show all buckets"; no Import/Add-PAN actions |
| PAN picker (family scope, gains tabs): "Select a Family Member (PAN)", per-PAN exemption explanation, person cards (label, Primary badge, masked PAN, "View FY <fy> tax worksheet") | Missing | HF family scope shows all people + unattributed bucket at once; no picker gate. Single-PAN auto-select also absent (scope is shell-level) |
| Footer rules disclaimer slot, fallback "Estimate, not tax advice." | Present | HF disclaimer line (above) on realized tab; not a footer on every tab |
| Prices-as-of line | Present | HF-only: "Latest price: <date>"/"No prices stored yet" in header |

## 12. Realized gains (`TaxRealizedTab.tsx`, `TaxIncompleteSection.tsx`, `TaxSpeculativeSection.tsx`, `RuleDetails.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Disposals table (LedgerTable): search filter "Filter rows…" + clear, "Showing n of m", sortable columns, row-limit + Show-more, mobile cards, footer totals | Partial | HF realized list with "Filter realized disposals…" search + no-match empty; no column sorting, no showing-count, no show-more (all rows), cards only |
| Columns Sell date (expand toggle) / Acq date / Instrument / Section / Units / Cost (₹) / Proceeds (₹) / Gain (₹) | Partial | HF disposal rows show name, section, sold/acquired dates, units, cost, proceeds, gain in card layout; no columnar table |
| Instrument cell badges: Tax class… button (MF/ETF/INF), holding days·term·from-date, quality badge, "Class set by you", bonus-stripping Loss ignored/Bonus cost +/unallocated-loss warning, "2018 Grandfathered", "Check employer value"/Enter employer value, "2018 value entered by you" | Partial | HF row shows section/term/threshold, grandfathering + loss-not-set-off notes in rule expand. No tax-class button on row (holding page instead), no quality badge, no bonus-stripping figures (evaluator exists in `core/tax/BonusStripping.kt` with zero main callers — unwired), no employer-value, no class-set/2018-entered badges |
| Section cell: section badge + evidence badge (Verified/Based on secondary sources/Not verified/Unsupported) | Partial | HF section label + rate in expand; no per-row evidence badge |
| Expanded sale details: RuleDetails (rules behind figure, rule version, cost source, reading, data quality, assumptions, unsupported note), foreign gain details, employer-value form, cost-entry form | Partial | HF "Show/Hide rule details": Section/Rate/Term/threshold/112A-eligibility/grandfathering/transfer expenses. No rule version/cost source/assumptions/evidence payload, no foreign/employer/cost forms |
| Empty messages (filtered vs unfiltered vs incomplete-only variants naming PAN/FY/asset type) | Partial | HF "No sales in FY … yet."/"No disposals match this filter."; variants not distinguished |
| "Totals by section and rate" table Section/Rate/Rows/Sale value/Cost/Expenses/Gain (+footer) | Present | HF same section totals (rows, sale, cost, expenses, partial-unknown note) |
| "Loss left to carry forward" table Loss type/Amount (₹)/Can be carried (ST/LT/speculation, years from core, Not verified, unknown → dashes, hidden when none+known) + Schedule CFL note + InfoTip | Present | HF carry-forward section STCL/LTCL/speculation with 8y/8y/4y limits + unknown-sale caveat; no CFL wording/InfoTip |
| Incomplete sales section: heading/count, per-row status-specific fix action (Enter cost & date / Enter employer value / Enter SGB details / Import tradebook for price / Open Inbox / Enter it in Holdings / Check this row), quality note, rule expand, missing-FX-rate EnterRateButton | Partial | HF "Incomplete sales (n)" with reason text per row (cost/date/2018/STT guidance in prose); no fix-action buttons, no SGB/employer/FX-rate entry from Tax |
| Speculative section: heading + Not verified + How-this-was-checked expand, table Date/Instrument/Account/Units/Buy value/Buy fees/Sale value/Sale fees/STT/Gain/Rules, footer totals, empty/filtered-empty text | Partial | HF "Speculative / intraday (n)" rows (units, buy, sale, net gain, slab/carry note, not-verified matching note, "STT is not recorded separately here"); no fees/STT columns, no account, no table/footer |
| Cost-entry from Tax (PATCH event cost+date) | Missing | HF fixes cost on holding page only |

## 13. Harvesting (`TaxHarvestTab.tsx`, `HarvestCards.tsx`, `ExitLoadTerms.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Empty card "No holdings to review yet…" | Partial | HF "No candidates right now" + excluded-lots note; no holdings-empty card |
| Intro card "Harvesting options to discuss:" + quality badge + headroom states (unknown → no gain suggestions; ≤0 → limit used; >0 → amount fits limit, losses-offset note, not-advice) + estimate/exemption-order/quality/option/separate-lists notes (slots) | Partial | HF intro card: room left (family aggregate), losses offset first, not-a-recommendation + repurchase-reset warning. Unknown-headroom state not distinguished; note slots absent |
| Year note state (past FY: suggestions suppressed, note only) | Partial | HF harvesting only for current FY: "Worked out for the current year… Pick that year above" — equivalent gating, different copy |
| "Gain suggestions to discuss (n)" + Total; empty variants (unknown room/no room/no options) | Partial | HF gain candidates listed per person without section heading/total; empty covered by no-candidates note |
| "Loss suggestions to discuss (n)" + Total + loss-offset note; empty text | Partial | HF loss candidates with can-offset + estimated saving (HF addition); no heading/total/note |
| Suggestion card: instrument, account · sale date, Total result, Sell (oldest units first) units at price (price date), Short term/Long term split, bonus-stripping adjustment line, section badges + evidence, quality badge, "Rules, sections & assumptions" expand, warnings list, exit-load terms | Partial | HF candidate row: name, unrealised gain/loss, "Book <amount> within <person>'s headroom" / can-offset. No units-to-sell, price, ST/LT split, sections, rules, warnings, exit load |
| Exit-load terms expandable (Show full terms/Show less, dash+reason when none, absent for non-funds) | Missing | No exit-load data/UI in HF (fund-costs feed absent) |
| "Left out, with the reason (n)" cards: instrument, account, units, Locked ELSS units + unlock dates, reasons; empty "Every holding with units is either listed…" | Partial | HF "Left out (n lots)" reason lines per person; no instrument/units/ELSS-lock detail, no empty-state text |
| Becoming-long-term-soon candidates | Present | HF-only addition ("Becomes long-term in n days") |
| Harvest computation depth (trial replay, bonus-stripping-aware, move-aware) | Partial | Static evidence: HF `core/tax/Harvesting.kt` headroom allocation; suggestion-card fields above show the shallower output. (Computation parity itself is inventory/port-matrix scope, not this UI inventory) |

## 14. Income + announced dividends (`TaxIncomeView.tsx`, `AnnouncedDividends.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Empty card "No dividends or interest yet…" | Present | HF "No dividends or interest yet." in breakdown (shorter) |
| 4 cards: Total Income (FY), Taxable dividends & interest (IFOS tip, Not verified, Dividends/Interest split, unknown-interest-left-out), Exempt Dividends (pre-Apr 2020), Exempt Interest (PPF/Exempt EPF); quality badges | Partial | HF income totals: Taxable dividends & interest, total, Exempt (PPF), Conditional (EPF/NPS), unknown-entry notes. No pre-2020 exempt-dividend card, no IFOS/quality badges |
| "Income breakdown" rows: Total dividends/Gross interest/EPF taxable/EPF exempt/EPF unknown-split/SGB coupons/PPF interest/Other taxable interest | Partial | HF breakdown by kind (Dividends shares, MF IDCW, FD/savings/bond interest, SGB coupons, PPF, EPF, NPS annuity/withdrawal/growth, Other) — EPF split rows absent |
| "Dividends by period (Form ITR-2, Schedule OS item 10)" table Period/Taxable/Exempt/Total + basis note | Partial | HF "Dividends by period (Schedule OS)" period totals; no taxable/exempt split columns, no basis note |
| Income-quality warning callout | Partial | HF unknown/partial notes at totals |
| "Dividend tax rules" card: per-rule section badge + note, 115BBDA excess line | Partial | HF single pre/post-Apr-2020 dividend note; no rule list, no 115BBDA line |
| Monthly chart "Monthly Dividend & Interest Cashflow (Apr–Mar)": ECharts stacked bars (taxable/exempt div, taxable/exempt interest), aria summary, data-table fallback Month/Taxable Div/Exempt Div/Taxable Int/Exempt Int/Unknown Int/Total, privacy masking | Partial | HF "Monthly dividend & interest cashflow (Apr–Mar)" strip (single-series bars, month labels, partial/unknown note, spoken amounts); no stacking by tax treatment, no data table |
| "By Instrument" table Instrument/Payouts/Taxable/Exempt/Unknown/Total + quality badges | Partial | HF "By instrument (n)" expandable rows (payout count, per-currency totals, unknown count, Show/Hide payouts); no taxable/exempt/unknown columns |
| "Payout Ledger (n)" table Date/Instrument/Type/Amount/Taxable/Exempt/Rule with per-row rule expand (evidence+quality), foreign native/withholding display | Partial | HF payout rows inside by-instrument expand (kind label, date, amount per currency); no ledger table, taxable/exempt split, or rule expand |
| Announced dividends section (in income tab, not FY-limited): heading, units-day-before-ex-date/gross-before-TDS copy, coverage note (where coverage starts, gaps, "Open Sync & Backups" when no file read) | Missing | HF honest placeholder only: "Dividends announced on shares you held / Not available yet: dividend announcements are not downloaded or matched to your holdings on this phone…" (`TaxTabs.kt` ~l.1400) |
| Announced table/cards Share/Account/Units held/Per share/Gross amount (₹)/Status/Date received/Actions; statuses Recorded/Possibly recorded/Not recorded; may-need-approval badge + callout; person named in family scope | Missing | As above |
| Recording flow: date-received + gross inputs with per-row validation, possibly-recorded tick ("This may be it"/"This is a different dividend"), Clear, Dismiss/Bring back, Show recorded (n)/Show dismissed (n) toggles, "Add n dividends" gated with incomplete reasons, idempotent retry, result message, load-error Try again with stale list kept | Missing | No recording flow; endpoints `/api/dividend-announcements…` Server-only as implemented (feed+matching), UI counted Missing |
| Tax pack contents behind Download: ZIP with summary HTML, gains/totals/112A/speculative/dividends-by-period/other-income/left-out CSVs, interest/SGB/EPF splits, accounts/statements, rules, missing-items | Partial | HF `core/tax/TaxPack.kt` builds capital-gains/totals/112A/speculative/dividends-by-period/other-income/left-out CSVs, shared as concatenated text; no ZIP/HTML/splits/accounts/rules/missing-items (admitted in TaxPack header comment) |

## 15. Foreign (`ForeignAssetsTab.tsx`, `ForeignTax.tsx`, `TaxClassPanel.tsx`)

| Feature | Verdict | Evidence |
|---|---|---|
| Foreign tab gating + residency question (ROR yes/no, Clear answer, per-FY answer, refused-answer handling, figures withheld until answered) | Missing | HF foreign tab is a placeholder (below); no residency question/storage. Residency computation Server-only in Chavanni backend, question UI Missing |
| "Foreign shares and dividends" panel (realized/income tabs): Not verified, worked-out/left-out/not-worked-out states, other-method totals expand ("The other common method", short/long gains, unknown count) | Missing | No foreign panel on realized/income |
| Schedule FA Table A3: Share/First value/Highest value/Closing value/Dividends/Sale proceeds table + mobile cards + Total row; per-row Details expand (native amount, rate, rate/price dates, units first/end, ISIN+country check, dividend/sale payment lists at own-day rates); kind notes (ETF or fund / not known); Not-due figures | Missing | HF: "Schedule FA cannot be worked out on this phone yet: there is no FX ledger, SBI TT rate table or Schedule FA computation in Homefolio, so no FA figures are shown rather than guessed. Not verified — ask your CA whether Schedule FA applies…" + foreign holdings list + recorded foreign dividends list (`TaxTabs.kt:TaxForeignSection`) |
| "Missing for Schedule FA" card: missing items with columns + what-to-do, Open holding buttons, "Get missing prices" (Yahoo history incl. sold shares) + result callout | Missing | No missing-items list or price fetch for FA |
| Foreign-tax worksheet: Income/Foreign tax per row, "Foreign tax in all:", not-recorded withholding note, accountant/not-reached callout, no-dividends empty | Missing | Recorded foreign dividends listed only; no worksheet/withholding totals |
| Foreign gain/dividend detail expands (cost/sale rates, other method, dividend rate, foreign tax, "No Foreign Tax Credit is worked out") | Missing | No FX-rate display anywhere in HF Tax |
| Employer-value form: "Full market value per share used for salary tax (₹)" + help, Save value/Cancel, validation | Missing | No RSU/ESPP employer-value entry |
| Loading/error states: "Loading the worksheets…", load error + Try again | Missing | No async worksheet |
| Tax-class panel: current effective class Sold before/from 1 Apr 2025, per-period class selects, preview of affected sales (per-FY tax/slab before→after, per-sale gain change), Save my choice / Back to automatic / Preview going back, load/preview/save errors | Partial | HF `HoldingTaxSection` dialog: single fund-tax-class select (Automatic + 11 classes), 31-Jan-2018 value, STT buy/sell, SGB held-from-issue/maturity flags, Save tax details. No per-period classes, no affected-sales preview, no back-to-automatic preview. Opened from holding page, not from Tax row |
| Foreign endpoints `/api/tax/foreign-worksheets…`, `/api/tax/residency`, classification `/api/instruments/{id}/classification` | Server-only | Computation absent on-device (FX ledger/SBI TT/FA), not merely endpoint shape |

## 16. Dialogs, graphs, tables, filters — consolidated check

Dialogs/overlays in scope (Chavanni): ContributeRecipeModal (Missing),
RequestPane phone overlay (Missing), InfoTip popovers (Partial — inline
text), LedgerTable mobile cards (Partial). HF dialogs in scope:
statement password (Present, HF-shaped), Choose sheet (Present),
Column mapping (Partial, §6), Reverse import confirm (Partial, §10),
CSV preview/share (Partial, §11), Tax details edit (Partial, §15),
price-feed consent after import (Present, HF-only).

Graphs: exemption progress bar (Present, per-person), monthly income
stacked bar + data table (Partial, §14). No other charts in Inbox/Tax.

Tables: history (Partial), diff (Partial), mapping sample rows
(Missing), section totals (Present), carry-forward (Present),
speculative (Partial), OS periods (Partial), by-instrument (Partial),
payout ledger (Partial), announced dividends (Missing), FA A3
(Missing), foreign-tax worksheet (Missing), reread units (Missing).

Filters/search: diff status segmented (Missing), alerts state filter
(Present), realized search (Present; sorting Missing), tax asset-bucket
filter (Partial — scopes totals), FY select (Present), PAN scope
(Partial — no picker), format override (Missing), announced
recorded/dismissed toggles (Missing).

Server-only summary (not counted as HF defects beyond parity):
review-queue producers + endpoints, out-of-scope PAN tokens, webhook
delivery + restore-pause + delivery status, server job sync, saved
statement files as implemented, mapping-plan/recipe/dividend/
foreign-worksheet/residency/classification endpoints as implemented.
Everything else Missing above is buildable on-device.

## 17. Counts + headline gaps

178 inventoried feature/state/control rows in §1–§15: **Present 26 · Partial 85 · Missing 59 · Server-only 8**. Partial is the dominant verdict: the Inbox/Tax skeleton (tabs, single-file preview, alerts list, tax cards/totals) exists, while batch, queue, provenance and foreign depth do not.

Headline Missing (buildable on-device): multi-file batch import +
queue; format override; CSV template + export guide; account-owner/
PAN/link choices in preview; diff status filter; instrument-identity
questions; type/status word mapping + mapping sample rows; unknown-file
guidance; recipe contribution; persisted review queue with
approve/reject/reopen (producer side Server-only); alert rule
enable/severity/config controls (+ headroom/CA rules never fed);
history not-added rows + reread; PAN picker; per-row evidence/rule
payload; bonus-stripping wiring; harvest card depth + exit load;
announced-dividend recording; entire foreign vertical (residency, FA
A3, FX, employer value); tax-class per-period preview.

Headline Partial themes: HF collapses Chavanni's batch/queue/table
surfaces into single-file cards; totals/unknown-handling are broadly
Present, but per-row provenance (evidence, quality, producer, recipe),
fix-action buttons, and enumerated confirmations (lost edits, missing
points, decisions) are consistently thinner.
