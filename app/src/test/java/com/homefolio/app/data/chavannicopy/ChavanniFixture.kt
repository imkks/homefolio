package com.homefolio.app.data.chavannicopy

/**
 * Synthetic Chavanni schema-18 snapshot, built from the migration
 * SQL shapes (columns/types per table) with invented people,
 * folios and amounts. No real database was read to make this.
 *
 * Two PANs (Asha / Rohan), MF + equity + EPF + FD + foreign USD,
 * unknown-cost opening lot, a reversal, an unholdable event type,
 * split + merger corporate actions, prices, snapshots, FX,
 * look-through, tax residency, alerts and a secret-shaped setting
 * that must not copy.
 */
object ChavanniFixture {

    const val PAN_ASHA = "ABCDE1234F"
    const val PAN_ROHAN = "FGHIJ5678K"

    private fun row(vararg pairs: Pair<String, String?>): ChavanniRow =
        mapOf(*pairs)

    fun snapshot(
        epfSecondContribution: String = "50000",
        epfValuation: String = "158000",
    ): ChavanniSourceSnapshot {
        val rows = mutableMapOf<String, List<ChavanniRow>>()

        rows["pans"] = listOf(
            row(
                "pan" to PAN_ASHA, "label" to "Asha",
                "is_primary" to "1",
                "created_at" to "2024-01-01T00:00:00+00:00",
                "pan_id" to "p000000000001",
            ),
            row(
                "pan" to PAN_ROHAN, "label" to "Rohan",
                "is_primary" to "0",
                "created_at" to "2024-01-02T00:00:00+00:00",
                "pan_id" to "p000000000002",
            ),
        )
        rows["accounts"] = listOf(
            row(
                "id" to "1", "kind" to "mf_folio",
                "institution" to "CAMS", "external_id" to "12345678/90",
                "owner_pan" to PAN_ASHA, "holding_pattern" to "single",
                "status" to "active",
                "created_at" to "2024-01-01T00:00:00+00:00",
            ),
            row(
                "id" to "2", "kind" to "demat",
                "institution" to "Zerodha", "external_id" to "AB1234",
                "owner_pan" to PAN_ASHA, "holding_pattern" to "single",
                "status" to "active",
                "created_at" to "2024-01-01T00:00:00+00:00",
            ),
            row(
                "id" to "3", "kind" to "epf",
                "institution" to "EPFO", "external_id" to "UAN100200300",
                "owner_pan" to PAN_ASHA, "holding_pattern" to "single",
                "status" to "active",
                "created_at" to "2024-01-01T00:00:00+00:00",
            ),
            row(
                "id" to "4", "kind" to "fixed_deposit",
                "institution" to "HDFC Bank",
                "external_id" to "FD99887766",
                "owner_pan" to PAN_ROHAN, "holding_pattern" to "single",
                "status" to "active",
                "created_at" to "2024-01-02T00:00:00+00:00",
            ),
            row(
                "id" to "5", "kind" to "mf_folio",
                "institution" to "KFintech",
                "external_id" to "87654321/10",
                "owner_pan" to PAN_ROHAN, "holding_pattern" to "single",
                "status" to "active",
                "created_at" to "2024-01-02T00:00:00+00:00",
            ),
            row(
                "id" to "6", "kind" to "broker",
                "institution" to "Example US Broker",
                "external_id" to "US9988",
                "owner_pan" to PAN_ASHA, "holding_pattern" to "single",
                "status" to "active",
                "created_at" to "2024-01-01T00:00:00+00:00",
            ),
        )
        rows["instruments"] = listOf(
            row(
                "id" to "1", "kind" to "mutual_fund",
                "isin" to "INF209K01UN8", "amfi_code" to "120503",
                "name" to "Example Flexi Cap Fund Direct Growth",
                "amc" to "Example AMC", "category" to "Equity",
                "sub_category" to "Flexi Cap", "plan_type" to "direct",
                "option_type" to "growth", "currency" to "INR",
                "metadata" to "{}",
            ),
            row(
                "id" to "2", "kind" to "equity",
                "isin" to "INE002A01018", "ticker" to "RELIANCE",
                "exchange" to "NSE", "name" to "Reliance Industries",
                "sector" to "Energy", "market_cap" to "Large",
                "currency" to "INR",
                "metadata" to "{}",
            ),
            row(
                "id" to "3", "kind" to "epf", "name" to "EPF",
                "currency" to "INR", "metadata" to "{}",
            ),
            row(
                "id" to "4", "kind" to "fixed_deposit",
                "name" to "HDFC Bank Fixed Deposit",
                "currency" to "INR",
                "metadata" to """{"fixed_deposit":{"rate":"7.1"}}""",
            ),
            row(
                "id" to "5", "kind" to "mutual_fund",
                "isin" to "INF174K01LS2", "amfi_code" to "118989",
                "name" to "Example Index Fund Direct Growth",
                "amc" to "Example AMC", "category" to "Equity",
                "sub_category" to "Index", "currency" to "INR",
                "metadata" to "{}",
            ),
            row(
                "id" to "6", "kind" to "equity",
                "isin" to "US0378331005", "ticker" to "AAPL",
                "exchange" to "NASDAQ", "name" to "Apple Inc",
                "currency" to "USD", "metadata" to "{}",
            ),
        )
        rows["import_files"] = listOf(
            row(
                "id" to "1", "sha256" to "a".repeat(64),
                "filename" to "cas_$PAN_ASHA.pdf",
                "parser_version" to "cas-1",
                "source_kind" to "cas_cams",
                "imported_at" to "2024-02-01T00:00:00+00:00",
                "status" to "committed", "summary" to "{}",
            ),
        )

        fun event(
            id: Int,
            type: String,
            account: Int,
            instrument: Int,
            date: String,
            quantity: String,
            price: String,
            amount: String,
            fees: String = "0",
            currency: String = "INR",
            source: String = "cas_cams",
            importFile: String? = "1",
            detail: String = "{}",
            related: String? = null,
        ): ChavanniRow = row(
            "id" to id.toString(), "event_type" to type,
            "account_id" to account.toString(),
            "instrument_id" to instrument.toString(),
            "trade_date" to date, "quantity" to quantity,
            "price" to price, "amount" to amount, "fees" to fees,
            "currency" to currency, "related_event_id" to related,
            "source_kind" to source, "import_file_id" to importFile,
            "dedup_key" to "dedup-$id", "occurrence_index" to "0",
            "detail" to detail,
            "created_at" to "2024-02-01T00:00:00+00:00",
            "origin" to null,
        )

        rows["ledger_events"] = listOf(
            event(
                1, "BUY", 1, 1, "2024-01-10",
                "100.500", "49.7512", "5000.00",
            ),
            // Exact-decimal canary: scale must survive untouched.
            event(
                2, "BUY", 1, 1, "2024-02-10",
                "10000", "123.45678901", "1234567.8901",
            ),
            event(
                3, "BUY", 2, 2, "2024-01-15",
                "10", "2500", "25000", fees = "25.50",
                source = "zerodha_tradebook", importFile = null,
            ),
            event(
                4, "SELL", 2, 2, "2024-06-15",
                "4", "2600", "10400", fees = "10",
                source = "zerodha_tradebook", importFile = null,
            ),
            event(
                5, "DIVIDEND", 2, 2, "2024-07-01",
                "6", "83.3333", "500",
                source = "manual", importFile = null,
            ),
            // Unknown cost + unknown acquisition date opening lot.
            event(
                6, "OPENING_LOT", 5, 5, "2024-01-05",
                "50", "0", "0",
                detail = """{"cost_known":false,""" +
                    """"acquired_known":false}""",
            ),
            event(
                7, "CONTRIBUTION", 3, 3, "2023-04-01",
                "1", "1", "100000",
                source = "manual", importFile = null,
                detail = """{"employee_amount":"60000",""" +
                    """"employer_amount":"40000"}""",
            ),
            event(
                8, "INTEREST", 3, 3, "2024-03-31",
                "1", "1", "8000",
                source = "manual", importFile = null,
            ),
            event(
                9, "CONTRIBUTION", 3, 3, "2024-04-01",
                "1", "1", epfSecondContribution,
                source = "manual", importFile = null,
            ),
            event(
                10, "VALUATION", 3, 3, "2024-04-02",
                "1", "1", epfValuation,
                source = "manual", importFile = null,
            ),
            event(
                11, "CONTRIBUTION", 4, 4, "2024-01-20",
                "1", "1", "200000",
                source = "manual", importFile = null,
            ),
            event(
                12, "INTEREST", 4, 4, "2025-01-20",
                "1", "1", "12000",
                source = "manual", importFile = null,
            ),
            event(
                13, "BUY", 6, 6, "2024-03-01",
                "2", "150", "300", currency = "USD",
                source = "schwab_brokerage", importFile = null,
            ),
            // A buy that Chavanni later reversed.
            event(
                14, "BUY", 1, 1, "2024-03-10",
                "10", "50", "500",
            ),
            event(
                15, "REVERSAL", 1, 1, "2024-03-10",
                "10", "50", "500",
                source = "reversal", related = "14",
                detail = """{"reason":"entered twice"}""",
            ),
            // Unholdable type: preserved + flagged, never inserted.
            event(
                16, "SOME_FUTURE_TYPE", 1, 1, "2024-03-11",
                "1", "1", "1",
                source = "manual", importFile = null,
            ),
            event(
                17, "SWITCH_IN", 1, 1, "2024-05-01",
                "20", "55", "1100",
            ),
            event(
                18, "SEGREGATION", 5, 5, "2024-05-02",
                "5", "0", "0",
                detail = """{"cost_known":false,""" +
                    """"acquired_known":false}""",
            ),
        )
        rows["prices"] = listOf(
            row(
                "instrument_id" to "1", "as_of" to "2025-01-31",
                "source" to "amfi", "price" to "55.1234",
                "prev_close" to null, "currency" to "INR",
            ),
            row(
                "instrument_id" to "2", "as_of" to "2025-01-31",
                "source" to "nse_bhavcopy", "price" to "2650.25",
                "prev_close" to "2600", "currency" to "INR",
            ),
            row(
                "instrument_id" to "5", "as_of" to "2025-01-31",
                "source" to "amfi", "price" to "80",
                "prev_close" to null, "currency" to "INR",
            ),
        )
        rows["corporate_actions"] = listOf(
            row(
                "id" to "1", "instrument_id" to "2",
                "action_kind" to "SPLIT", "ex_date" to "2024-08-01",
                "ratio_num" to "2", "ratio_den" to "1",
                "detail" to "{}", "source" to "manual",
                "created_at" to "2024-08-01T00:00:00+00:00",
            ),
            row(
                "id" to "2", "instrument_id" to "2",
                "action_kind" to "MERGER", "ex_date" to "2024-09-01",
                "ratio_num" to "1", "ratio_den" to "1",
                "detail" to "{}", "source" to "manual",
                "created_at" to "2024-09-01T00:00:00+00:00",
                "new_instrument_id" to "6",
            ),
        )
        rows["statement_snapshots"] = listOf(
            row(
                "id" to "1", "import_file_id" to "1",
                "account_id" to "1", "instrument_id" to "1",
                "as_of" to "2024-02-29",
                "reported_units" to "10100.500",
                "reported_value" to "560000.25",
                "source_kind" to "cas_cams",
            ),
        )
        rows["fx_rates"] = listOf(
            row(
                "base" to "USD", "quote" to "INR",
                "as_of" to "2025-01-31", "source" to "sbi_tt",
                "rate" to "83.2500", "source_ref" to null,
            ),
        )
        rows["mf_portfolio_holdings"] = listOf(
            row(
                "id" to "1", "scheme_id" to "1", "month" to "2025-01",
                "holding_isin" to "INE002A01018",
                "holding_name" to "Reliance Industries",
                "weight" to "4.2500", "asset_type" to "equity",
                "sector" to "Energy", "is_hedged" to "0",
                "source" to "amc_disclosure",
            ),
        )
        rows["tax_residency"] = listOf(
            row(
                "pan" to PAN_ASHA, "fy" to "2024-25",
                "resident_ordinarily" to "1",
                "updated_at" to "2025-01-01T00:00:00+00:00",
            ),
        )
        rows["column_mappings"] = listOf(
            row(
                "id" to "1", "import_file_id" to "1",
                "file_kind" to "generic_csv", "signature" to "sig-1",
                "mapping_json" to """{"date":"Date"}""",
                "created_at" to "2024-02-01T00:00:00+00:00",
            ),
        )
        rows["fund_expense_ratios"] = listOf(
            row(
                "scheme_code" to "120503", "isin" to "INF209K01UN8",
                "ter_regular" to "1.0500", "ter_direct" to "0.5500",
                "ter_date" to "2025-01-01",
                "fetched_at" to "2025-01-02T00:00:00+00:00",
                "exit_load" to "1% within 1 year",
            ),
            row(
                "scheme_code" to "999999", "isin" to "INF999K01ZZ9",
                "ter_direct" to "0.9000",
                "fetched_at" to "2025-01-02T00:00:00+00:00",
            ),
        )
        rows["nav_2018_01_31"] = listOf(
            row(
                "instrument_id" to "1", "fmv" to "32.4500",
                "source" to "amfi",
            ),
        )
        rows["scheme_classification"] = listOf(
            row(
                "instrument_id" to "1",
                "effective_from" to "2023-04-01",
                "effective_to" to null, "basis" to "equity_65",
                "source" to "amfi_category",
            ),
        )
        rows["alerts"] = listOf(
            row(
                "id" to "1", "source" to "core",
                "dedup_key" to "stale-1", "rule_id" to "statement_stale",
                "severity" to "warning", "title" to "Statement stale",
                "body" to "No CAS in 40 days", "state" to "dismissed",
                "figure_unknown" to "0",
                "dismissed_at" to "2025-01-01T00:00:00+00:00",
                "first_seen_at" to "2024-12-01T00:00:00+00:00",
                "last_seen_at" to "2024-12-01T00:00:00+00:00",
                "created_at" to "2024-12-01T00:00:00+00:00",
                "updated_at" to "2025-01-01T00:00:00+00:00",
            ),
        )
        rows["alert_rules"] = listOf(
            row(
                "rule_id" to "statement_stale", "enabled" to "1",
                "severity" to "warning", "config_json" to "{}",
                "updated_at" to "2025-01-01T00:00:00+00:00",
            ),
        )
        rows["app_settings"] = listOf(
            row(
                "key" to "staleness_cas_days", "value" to "35",
                "updated_at" to "2025-01-01T00:00:00+00:00",
            ),
            row(
                "key" to "webhook_secret", "value" to "must-not-copy",
                "updated_at" to "2025-01-01T00:00:00+00:00",
            ),
        )
        rows["instrument_links"] = emptyList()
        rows["account_links"] = listOf(
            row(
                "id" to "1", "account_id" to "1",
                "target_kind" to "demat", "instrument_id" to null,
                "holds_in_account_id" to "2",
                "created_at" to "2024-01-01T00:00:00+00:00",
            ),
        )

        val present = ChavanniTableRegistry.specs.map { it.table }
            .toSet() + setOf("sqlite_sequence")
        return ChavanniSourceSnapshot(
            schemaVersion = 18,
            presentTables = present,
            rows = rows,
            fileSha256 = "b".repeat(64),
            fromEncryptedBackup = false,
        )
    }
}
