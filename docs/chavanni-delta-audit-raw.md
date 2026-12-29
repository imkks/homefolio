# Chavanni delta audit (raw) — 63e124e → 82c60bf vs Homefolio v0.4.5

Date: 29 Dec 2026. Read-only audit; Chavanni read as static plain text
(`git log/diff/show` only — nothing run/built/imported/executed).
Homefolio baseline: v0.4.5 (`e189e7d` per brief; `docs/port-matrix-v042.md`,
`docs/parser-parity-loop.md`).

## Headline

- Delta is **247 commits, 625 files, +93,500/−6,905 lines**. Note the
  framing: `63e124e` (25 Dec) is just after v0.6.0; `82c60bf` (29 Dec)
  contains the **v0.7.0 release (`baa4a7d`, 27 Dec) plus a large
  Unreleased tail** — it is not itself the 0.7.0 tag point. Evidence:
  `CHANGELOG.md` diff adds `[0.7.0] - 2026-12-27` and ~35 Unreleased
  entries on top of the 0.6.0 section.
- The delta's centre of gravity is a **whole foreign-assets vertical**
  Homefolio does not have: foreign-currency ledger + FX conversion,
  SBI TT rates, RSU/ESPP vests + sell-to-cover, Schwab + E*TRADE
  parsers, INDmoney USD recipe, US prices, foreign-share/RSU/dividend
  Indian tax, Schedule FA + Form 67/44 worksheets, tax residency.
  Homefolio today is INR-only by design guard (non-INR excluded, never
  read as rupees), so almost all of this is **Missing**, and it is one
  model+DB+tax programme, not a set of independent ports.
- **Kotak Neo: YES, latest Chavanni contains it** (see §1). Homefolio
  has no Kotak parser/recipe — only the name in file guidance. It is
  the cheapest high-value port in the delta (19-line recipe).
- Small, self-contained correctness ports exist and should go first:
  KFintech reprinted stamp-duty dedup, carry-forward leftover
  completion (speculation + years + unknown + tax pack), damaged-UTF-8
  refusal, blank-ISIN-beside-ISIN refusal, out-of-range number refusal,
  CDSL unchanged-balance skip verification, ordinary-govt-bond ≠ SGB.
- Look-through gained three UI-facing layers (company sources, fund/ETF
  drill-down, ETF overlap + Top pairs) on top of an engine Homefolio
  partially has; all remain blocked behind Homefolio's missing MF
  disclosure download pipeline (port-matrix remains #2).
- Announced dividends, published expense ratios (replacing the assumed
  0.75% Homefolio still uses), exit-load terms, missed-split ISIN-change
  lookup, and compact Indian formatting on summary surfaces are all
  new and Missing/Partial.
- Server-shaped delta (MCP/API/Inbox-review web UI, Windows start/stop,
  PR-checklist CI, static-check scripts) is Not-relevant to offline
  Android, except where the same core logic must surface in-app.

Status meanings as in port-matrix-v042: **Ported / Partial / Missing /
Not-relevant**. Priority: **P0** parser/tax correctness, small;
**P1** user-visible value, bounded; **P2** valuable but blocked/large;
**P3** polish; **—** not relevant. Priorities assume offline-first,
no-server, public-API-prices-ok positioning.

## 1. Kotak Neo — direct answer

**Yes.** Latest Chavanni (`82c60bf`) contains a Kotak Neo recipe:

- `src/chavanni/core/ingest/recipes/bundled/kotak_neo_transaction_statement.toml`
  — `id = "kotak_neo_transaction_statement"`, name "Kotak Neo —
  Transaction Statement", `status = "community"`, CSV, `kind =
  "shares_etf"`, `date_order = "dmy"`, `amount_basis =
  "before_charges"`, columns Trade Date/Time, Order Time, Security
  Name, ISIN, Exchange, Order Source, Transaction Type, Quantity,
  Market Rate, Total, GST, Brokerage, Misc., Total Charges, STT/CTT;
  fields map Total Charges→`fees`, STT/CTT→`stt`, Buy/Sell words.
- Added in `1216d1e` "Add a Kotak Neo broker recipe (#404)" (26 Dec),
  with `tests/fixtures/recipes/kotak_neo_transaction_statement/{sample.csv,expected.json}`;
  shipped in 0.7.0 changelog ("Kotak Neo import … (#404)").
- Bundled recipes at HEAD: `groww_stocks_order_history`,
  `indmoney_us_trades` (new), `kotak_neo_transaction_statement` (new),
  `kuvera_mf_trades`, `upstox_equity_tradebook` (base had only
  Groww/Kuvera/Upstox). No other Kotak recipe/parser in tree.
- **Homefolio: Missing.** `grep -ri kotak` in Kotlin = "Kotak
  Securities" in `core/ingest/.../FileGuidance.kt:58` (guidance list)
  and `KOTAKSILV` ticker comment in `FundClassification.kt:327`. No
  `KOTAK` parser kind (`Model.kt` has ZERODHA_TRADEBOOK/GROWW/KUVERA/
  UPSTOX); `BrokerParsers.kt` hard-codes only Groww/Kuvera/Upstox
  recipes. A Kotak Neo CSV today falls to the generic column mapper.
  Port = one more hard-coded `BrokerRecipe` + header signature +
  fixture from Chavanni's sample/expected. **P1 (near-P0: trivial).**

## 2. Delta table

| # | New/Changed in Chavanni (commit / file evidence) | Homefolio status | Priority |
|---|---|---|---|
| 1 | **Kotak Neo recipe** `1216d1e` (#404); `recipes/bundled/kotak_neo_transaction_statement.toml` + fixture | **Missing** — guidance name only; column-mapper interim (§1) | P1 |
| 2 | **INDmoney US stocks recipe + recipe `currency` key** `070f4e5`/`b18c2c6` (#478/#337); `recipes/bundled/indmoney_us_trades.toml` (`currency="USD"`, xlsx sheet "Trades Report", status FILLED=use), `recipes/schema.py` +31, `tests/ingest/test_recipe_currency.py` | **Missing** — "INDmoney" only in `FileGuidance.kt:59`; no recipe currency concept; USD rows would hit foreign-currency warning in `ColumnMapper.kt:2181` | P2 (needs #5) |
| 3 | **Recipe system changes** `recipes/{schema,store,contribute}.py`, `docs/extending/recipes.md`; dollar-STT/mixed-currency heading refusal `99ae91c` (#480) | **Partial** — recipes hard-coded in `BrokerParsers.kt`, no user/contributed recipe store (port-matrix C: recipe system Missing); currency-heading refusal not present | P2 / P1 for refusal |
| 4 | **Charles Schwab import** `c9dd151` (#419), `002611a` (#459 ask-whose + dollar conflicts); `parsers/schwab.py` +926, `tests/ingest/test_schwab.py`, e2e `schwab_import.spec.ts`. Brokerage + Equity Awards CSVs; vests/ESPP/transfers/splits listed for manual entry; award sale names needed vests | **Missing** — zero `schwab` hits in Kotlin | P2 (needs #5/#6) |
| 5 | **Foreign-currency ledger** `3700b6d` (#394 record USD trades/dividends+withholding+country), `fe6a9b8` (#393 convert to ₹ on ledger read), `core/fx.py` +530, migrations `010_fx_rates`, `012_currency_consistency`, `tests/ledger/test_foreign_{currency_trades,ledger_conversion}.py` | **Partial (guard only)** — `Money` carries currency, but `Projection.kt:150,523` excludes non-INR income ("no FX rate is recorded"), `Returns.kt:211-342` left-out `NON_INR_CURRENCY`; no FX model/DB. Port-matrix remains #3 already named this | P2 (programme) |
| 6 | **RSU vests + sell-to-cover** `5b2cc87` (#402/#331), `core/rsu.py` +610, `tests/ledger/test_rsu_vests_and_cover_sales.py`, `tests/tax/test_award_sale_vests.py`; net withholding ≠ sale, linked cover sale draws vest lot, optional employer ₹ FMV; vest-edit fixes `b0b0c8c` (#495), masking `89adad0` (#471) | **Partial (token only)** — `StatementV1.kt:32,535` accepts `RSU_VEST` → `TRANSFER_IN`; no vest/withheld/employer-FMV model, no cover-sale linkage | P2 (needs #5) |
| 7 | **E*TRADE Stock Plan parser** `d510fca` (#406/#333); `parsers/etrade.py` +1,755, `parsers/us_shares.py`, `tests/ingest/test_etrade_stock_plan.py`. BenefitHistory/G&L_Expanded/Cash_Transactions xlsx; wrong-report guidance; companion-file Quality reminders. Follow-ups: reversal-day leave-out + skipped-row counts `0b40f65` (#502), STOCK-PLAN→broker account `ed78bbf` (#523), ask-whose `002611a` | **Missing** — zero `etrade` hits in Kotlin | P2 (needs #5/#6) |
| 8 | **SBI TT buying FX rates** `f3ecb80` (#328), `be45698` (#456 wait-for-rate-before-tax), `feeds/sbi_fx.py`, `data/sbi_tt_buy_usd.csv` bundled archive, manual overrides, `web/routes/fx.py`, `tests/core/test_fx_rates.py`; downloaded only if ledger has foreign trade | **Missing** — no FX/SBI code; note bundled-archive approach fits offline positioning well | P2 (with #5) |
| 9 | **US prices + dollar holding detail** `495c42c` (#396/#332), split fixes `4962735` (#461), `3a9024a` (#489 unpriceable after unrecorded split), `7dbb932` (#496 both ratios), `453f2c5` (#499 rate-vs-price); Yahoo US closes behind per-holding opt-in, manual prices, $ price/cost/value + share-vs-FX gain split | **Partial** — Yahoo chart fallback exists (`feeds/Clients.kt:70`, `.NS` suffix Indian-only, ToS unresolved); no US symbols, no $ figures, no FX split | P2 |
| 10 | **Indian tax on foreign shares/RSU/dividends** `1269cae` (#412); `tax/foreign.py` +655, `tax/residency.py`, migration `013_tax_residency`, `tests/tax/test_foreign_share_tax.py`; ROR-only, SBI month-end rates, alternate method shown, "Not verified", foreign ETF/fund + pre-23-Jul-2024 sales by hand | **Missing** — only a class note "Foreign share: taxed as an other capital asset" (`LedgerTaxMapper.kt:176`); pre-2020 foreign-dividend taxable rule already Ported (`IncomeSummary.kt`) | P2 (needs #5/#8) |
| 11 | **Schedule FA + foreign tax worksheets** `b0b943a` (#416); `tax/foreign_assets.py` +1,378, `ForeignAssetsTab.tsx`, `tests/tax/test_foreign_assets.py`; calendar-year first/highest/closing, dividends/proceeds, Form 67/44 by country, missing-data named | **Missing** | P2/P3 (after #10) |
| 12 | **Tax rules additions** `tax/rules.py` (RULES_CHECKED_ON 19→26 Dec): foreign holding >24m, foreign sale/cost/dividend/tax SBI month-end (Rule 115/206, 128/76), employee-share cost s.49(2AA), foreign same-day = capital, Schedule FA rates, carry-forward s.74/73 (see #13); `docs/tax-rules.md`, `docs/tax-examples.md` | **Missing** for foreign set; carry-forward rules Partial (#13). No domestic rate/holding-period change in delta | P2 / P1 |
| 13 | **Carry-forward leftover (Schedule CFL)** `4a91fc7` (#197 report) + `6bc882d` (wire API/Tax/MCP/tax pack), `834546a` hand-derived tests, `tests/tax/test_carry_forward.py`, `test_loss_set_off.py` +242; ST/LT capital + speculation left after set-off, 8y/4y, "Not verified" note, unknown (`—`) when a sale figure unknown; still does **not** check filing date or brought-forward losses | **Partial** — Homefolio actually ahead in one way (`CarryForward.kt` vintages/expiry, estimator accepts brought-forward, `TaxScreen.kt:480-494` shows ST/LT carry-forward) but missing: speculation leftover, years-left, unknown-when-sale-unknown, tax-pack CFL rows. Small completion | **P1** |
| 14 | **KFintech CAS stamp-duty reprint dedup** `c9c4cd2` (#501), `parsers/cas_pdf.py` `_drop_reprinted_stamp_duty` (+29): drop duty row equal to previous when day has more duty rows than unit-adding rows (two equal purchases keep both); re-read corrects old imports | **Missing** — stamp allocation exists (`MfCasStaged.kt:186-264`) but no reprint dedup; fees double-counted on page-break reprints. Direct parser-parity break vs new Chavanni | **P0** |
| 15 | **CDSL unchanged-balance rows** `fcfc036` + `7f4f6f4` (#405): skip rows leaving balance unchanged (pay-in mark/release), trust agreeing closing balance | **Partial** — Homefolio warns on unchanged-balance rows (`Cas.kt:1974,2171`) rather than Chavanni's skip/trust semantics; needs parity check against new logic, esp. given real-CDSL history | **P0** (verify) |
| 16 | **Ordinary govt bonds ≠ SGB** `27f93e2` (#432) + `b054594` (#435), migration `014_ordinary_government_bonds`: G-Sec/SDL/T-bill in CDSL/CAS not SGB, not SGB-taxed, counted Fixed/Gold, existing rows corrected on update; NSE bhavcopy pricing `6cb1ca2` (#409) | **Partial/Missing** — `AssetClass.SGB` exists, no ordinary-bond class found; G-Sec name handling is a known FAIL case (`AdversarialCasTest.kt:792`); bhavcopy is equity-oriented | **P1** |
| 17 | **Indian-listed tax restriction** `befd78a` (#327), `ledger/listing.py` +264, `tests/tax/test_indian_listing.py` +1,111: no s.111A/112A, intraday matching, or Indian price/sector lookup without proven Indian listing; Quality asks once for no-ISIN holdings, price updates pause | **Partial** — foreign-ISIN note exists (`LedgerTaxMapper.kt:173-176`); no listing-confirmation state/question, no price-pause | P1 |
| 18 | **Ledger/tax invariants** `499d251` (#375): FIFO paise conservation, segregation lineage across own transfers, NPS cancelled-unit charge into scheme changes, SGB 30-day pre-issue bound; oracle/boundary tests `c2370dd` (#385); dividend half-up rounding | **Partial** — segregation handled at ingest (`Cas.kt:1366`) but lineage/paise-conservation/NPS-charge/SGB-bound not evidenced in Kotlin grep; verify each, port gaps | P1 (verify) |
| 19 | **Grouped NPS scheme-change import** `c7c385f` (#370): many schemes → one, credit ≤30 days later; ledger CSV `change_amount` column. NPS feed fixes `c8ba3c8` (#430 earlier-day NAVs), `5990a83` (#387 safe-egress/parser gaps) | **Missing/Partial** — `ColumnMapper.kt:456` says mapper "does not offer NPS contributions or scheme changes"; NPS NAV feed exists (`feeds/NpsNav.kt`), earlier-day-row handling unverified | P1/P2 |
| 20 | **Parser refusals/guards**: damaged UTF-8 refused naming line `98be544` (#485); blank-ISIN rows beside same symbol with ISIN refused `cc0c2e1` (#487); out-of-range numbers refused `e2c2226` (#413); UTF-16/Win-1252 decode (0.7.0 changelog) | **Partial** — strict UTF-8 in `StatementV1.kt:91`, BOM/UTF-16 in `Csv.kt:12-176` but invalid UTF-8 falls back to Win-1252 with warning (`Csv.kt:176`) vs Chavanni refusal for marked-UTF-8; blank-ISIN and magnitude refusals not found (StatementV1 bounds exist) | **P0/P1** |
| 21 | **Announced dividends** `9ec4451`+`8c518f9`+`965bdea`+`9ca74b8` (#506/#522/#381); `feeds/dividend_announcements.py`, `analytics/announced_dividends.py` +536, `ledger/announced_dividend_entries.py`, migrations `017/018`, `web/routes/dividends.py`, tests +607 API; NSE daily file, held-before-ex-date list, not-in-ledger flag, enter received-date to add (bulk), dismiss, share-changed refusal | **Missing** — zero announced-dividend code; no corporate-actions/dividend feed in `core/feeds` (port-matrix D remains). Fits offline+public-API positioning | P2 |
| 22 | **Look-through company sources** `d11364c`+`7d504c0`+`3aa695c` (#527): expand company → ₹ + share direct and via each fund/ETF, unrounded totals, negative offsets kept | **Partial** — engine aggregates `UnderlyingExposure` total only (`LookThrough.kt:76,427-453`), no per-source breakdown; UI is summary card (`LookThroughCard.kt`), disclosure pipeline not loaded | P2 (blocked) |
| 23 | **Look-through fund/ETF drill-down** `a5717db` (#530): expand covered fund/ETF → top holdings (₹ stake, weight) + sector mix | **Partial** — `FundLookThrough` + sector allocation exist in engine; no drill-down UI/data surface; same disclosure blocker | P2 (blocked) |
| 24 | **ETF overlap + Top pairs** `d1709c4`+`1aba16b` (#520): ETFs in pairwise Σmin overlap, ≥40% warning, Matrix/Top-pairs switch; AMFI-name matching for pre-sync ETFs `c745033` (#497); Regular-plan detection fix (#408) | **Partial** — `overlapMatrix`/`fundOverlap` exist (`LookThrough.kt:131-205,879-896`) incl. ETF kind, but no Top-pairs ranking/UI, AMFI-name match unverified | P2 (blocked) |
| 25 | **Published expense ratios / plan audit honesty** `497c4bc` (#488) + `14a9e04` (#486): weekly-downloaded Regular/Direct TERs replace assumed 0.75%, 10-yr figure dropped, unknown = `—`+reason, All-Direct only when proven; `feeds/fund_costs.py`, `ledger/expense_ratios.py`, migration `015` | **Missing (stale assumption)** — Homefolio still hard-codes 0.75% spread (`LookThrough.kt:302-313`, test expects ₹750 drag) — now a known-wrong figure vs Chavanni | P1 |
| 26 | **Exit-load terms in harvesting** `9e3f365` (#490): published terms verbatim + source/date or why absent; estimate still excludes exit load; `ledger/exit_loads.py`, migration `016`, `ExitLoadTerms.tsx` | **Missing** — zero exit-load code (harvesting itself exists) | P2 |
| 27 | **Missed splits / ISIN-change lookup** `4add5d2`/`5ab0da2`/`8424e4f` (#464/#474/#475/#507), `feeds/missed_isin_changes.py`, `ledger/listed_splits.py`; sale-without-purchase triggers NSE split search → Inbox proposal; split-date-doubt TWR handling; unrecorded split/bonus price honesty `c604486` (#493), `0de31a1` (#504), gap-fill price fixes `970a352`/`78466c8` (#467), Yahoo bonus/split correction `f70b0a2` (#418) | **Partial** — CA ratio matchers/proposal queue exist (port-matrix D/E); missed-split search, ISIN-change detection, unrecorded-split price honesty not evidenced | P1/P2 |
| 28 | **Compact Indian formatting** `1703b35`/`e174e51`/`1298536`/`da7525c`/`5c14945` (#521/#302); `frontend/src/lib/indianFormat.ts` (new): L/Cr 2dp, whole ₹ below ₹1L, boundary promotion (₹99,999.6→1.00 L; 99.995 L→1.00 Cr), exact-₹ tooltips; applied Summary/Quality/Look-through KPIs/movers/legends/coverage/risk notes; Net worth/1D/tables/detail/Tax stay exact | **Partial** — `formatIndianCompact` exists (`Money.kt:104-113`) but different rules (K tier, `₹3.4 L` 1dp, no boundary promotion) and used only in `ValueChart.kt`; summary KPIs not compact, no exact-value tooltip equivalent (long-press?) | P3 |
| 29 | **Returns/TWR fixes** `82be0c7` (#433 same-day switch ≠ new money), `df1601b` (#372 NPS scheme change), `f0ff170`/`0853271` (#369 large inflows), `499d251`/`d476376` (#374 wipeout −100%, benchmark tail, XIRR roots), `72b53e5` (#462 XIRR speed + same-day rebuy=switch), `8424e4f` (#507) | **Partial** — TWR/XIRR ported in v0.4.2 (stream A) but predate these fixes; each needs a parity test vs new Chavanni semantics | P1 (verify) |
| 30 | **Overview/holdings honesty**: empty-section state `03830a7` (#508), filtered total weight `26cdd9e` (#503), split-adjusted price-form start `051f869` (#511), price-chart split crash `ad73026` (#469), merger-note scoping `ed3fbac`/`bb1fcd6` (#512), bonus-warning scoping `80a2398` (#395), ask-whose-no-PAN `46ad29d` (#434) | **Partial** — equivalents unverified in Homefolio UI; ask-whose matters for Schwab/E*TRADE/Kotak-less-PAN imports generally | P2/P3 |
| 31 | **Income/quality depth**: NPS withdrawal fee shown `73c242e` (#483), tax-pack per-statement dates `12af284` (#397), sample-data expansion `d0de94e` (#442), data-health/quality growth (`analytics/data_health.py` +356, `ledger/quality.py` +1,111 — much is foreign/RSU-driven) | **Partial** — income/tax-pack/health exist (streams B/E/F); specific items unverified | P3 |
| 32 | **Privacy masking fixes** `feb4157` (#458), `10add45` (#494), `89adad0` (#471), `9ef69d5` (#415 limited-token $): harvesting warnings, bonus/EPF/PPF notes, import notices, EPF/PPF/FD preview units, tiny unit changes, RSU employer value | **Partial** — Homefolio privacy mode exists; audit each surface against list (RSU/$ items moot until #5) | P2 |
| 33 | **Inbox review redesign** `9720c60`/`cee6b66`/`50cbb04` (#498), approval before/after `3a8b567` (#399), settings unsaved-edits `170c590` (#534), phone figure cut-offs `80a2398`→`80a516a` (#473), table alignment `276454b`/`64c34a7` (#516) | **Not-relevant** as web UI; **Partial** as principle — Homefolio import preview/review should be checked for before/after + no-cut-off figures on phone | P3 |
| 34 | **Server/platform**: Windows start/stop+CI `6667edc` (#519), PR author checklist `5829af2` (#529), static checks `472e672`/`8f1d734` (#440/#441), MCP/API wiring (carry-forward, foreign worksheets), reference-output fixtures `8b341a8` (#326), file-lock `50b59b5`, restore-run fix `a0b0e8b` (#429) | **Not-relevant** (offline Android; no server/MCP/CLI) — except reference-output idea: byte-exact golden fixtures would strengthen parser parity | — / P3 |
| 35 | **Statement-v1 / universal CSV growth** `statement_schema.py` +325 (foreign/RSU fields, row-accurate errors `b0b0c8c`), `parsers/chavanni_csv.py`, `mapped.py` +326, `mapped_columns.py` +88, `file_guidance.py` +349 (E*TRADE/Schwab/INDmoney guidance), `cell_text.py` | **Partial** — statement-v1 + mapper ported pre-delta; new fields (currency, vest, withholding, country) and guidance entries Missing; row-error accuracy unverified | P1/P2 |

## 3. Recommended sequencing (for parent decision, not executed)

1. **Parser-parity patch (P0/P1, days):** Kotak Neo recipe (#1),
   stamp-duty reprint dedup (#14), CDSL unchanged-balance parity (#15),
   refusals (#20), govt-bond≠SGB (#16). All transliterable line-by-line
   per standing rule; fixtures exist upstream.
2. **Tax completion (P1):** carry-forward leftover speculation/years/
   unknown/tax-pack (#13), Indian-listing restriction (#17),
   invariants verify (#18), expense-ratio honesty — at minimum stop
   presenting assumed 0.75% as fact (#25).
3. **Foreign programme decision (P2, large):** #5+#8+#6+#4/#7/#2+
   #10/#11 is effectively Chavanni 0.7.0's headline. Needs explicit
   product call: model/DB migration (currency, FX table, vest lots),
   SBI bundled archive + refresh, Yahoo-US ToS (already unresolved for
   Indian fallback), "Not verified" tax labelling. Without it,
   Schwab/E*TRADE/INDmoney parsers have nowhere to land.
4. **Feeds/UI (P2, blocked):** announced dividends (#21) is
   independent and fits positioning; look-through layers (#22–24)
   wait on disclosure pipeline decision; compact formatting (#28) is
   cheap polish once summary surfaces are touched.

## 4. Method / limits

- Static reading only: `git log/diff/show/ls-tree` on Chavanni;
  grep/read on Homefolio Kotlin + `port-matrix-v042.md` +
  `parser-parity-loop.md`. No code executed, no tests run, no
  real-file verification — statuses are code-presence judgements, and
  "Partial (verify)" rows need fixture-level parity checks before
  being called Ported.
- 247-commit delta includes many merge/review/CI commits; table groups
  by capability with representative commit/file evidence rather than
  one row per commit. Frontend-only commits folded into their core
  capability row.
