package com.homefolio.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration policy (locked):
 *
 * 1. Every shipped schema version has a hand-written migration path to
 *    current, covered by Room migration tests (MigrationTestHelper)
 *    running from each shipped version, with golden ledger fixtures
 *    replayed after migration to prove figures did not change.
 * 2. `fallbackToDestructiveMigration` (and its on-downgrade variant) is
 *    FORBIDDEN in every build type, debug included — debug habits leak
 *    into release, and in V1 this database is the user's only copy
 *    (allowBackup=false, backup is later). A missing migration must fail
 *    loudly in development, never wipe a household ledger in production.
 * 3. Migrations are additive where possible (new table / nullable column
 *    / index). Money columns stay TEXT decimal; unknown stays NULL — a
 *    migration must never backfill 0 or epoch for unknown cost/date.
 *    Enum renames are data migrations (UPDATE ... SET x = 'NEW' WHERE
 *    x = 'OLD'), never silent code renames.
 * 4. Downgrades are not supported: installing an older build over a
 *    newer database fails rather than guessing. (Play updates are
 *    forward-only in practice.)
 * 5. A halted release's schema change stays forward-fixable: once a
 *    version ships to anyone, its migration is immutable; fixes ship as
 *    the next version.
 *
 * Room AutoMigration may be used for purely additive changes in future,
 * but only with the same migration tests; anything touching
 * ledger_events payload semantics gets a manual migration like below.
 */

/**
 * v1 -> v2: `instruments.amfi_category` (nullable TEXT) — the AMFI
 * category heading captured on price refresh for mutual-fund tax
 * classification. Additive only; existing rows get NULL (unknown,
 * never guessed) until the next consent-gated NAV refresh fills it.
 */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE instruments ADD COLUMN amfi_category TEXT")
    }
}

/**
 * v2 -> v3: `prices.prev_close` (nullable TEXT decimal) — the previous
 * close printed in the same bhavcopy row (Chavanni prices.prev_close).
 * Additive only; existing rows get NULL (unknown, never 0) until the
 * next bhavcopy refresh fills the latest observation.
 */
val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE prices ADD COLUMN prev_close TEXT")
    }
}

/**
 * v3 -> v4: feed bookkeeping that must survive process death, or
 * every refresh re-asks holiday bhavcopies (gap-fill storm):
 * - `feed_state` key/value table (no-data days, empty-file retries,
 *   gap cooldown, lookup rotation, consent-trap repair record).
 * - `instruments.symbol_exchange` (nullable TEXT): which exchange
 *   file proved a backfilled symbol, so a BSE symbol is never asked
 *   on Yahoo as .NS. Existing rows get NULL (unknown provenance).
 * Additive only.
 */
val MIGRATION_3_4: Migration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `feed_state` (" +
                "`key` TEXT NOT NULL, `value` TEXT NOT NULL, " +
                "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`key`))",
        )
        db.execSQL("ALTER TABLE instruments ADD COLUMN symbol_exchange TEXT")
    }
}

/**
 * v4 -> v5: dedup memory that must survive process death, or a
 * reversed SIP resurrects and an already-imported file commits
 * again as a fresh batch:
 * - `import_cancelled_legs` table (statement-cancelled legs
 *   remembered per committed batch, Chavanni
 *   summary.$.cancelled).
 * - `imports.parser_version` (nullable TEXT): second half of
 *   the already-imported key (sha256 + parser_version).
 *   Existing batches get NULL (unknown, never guessed) and so
 *   do not short-circuit a re-import until re-committed.
 * Additive only.
 */
val MIGRATION_4_5: Migration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE imports ADD COLUMN parser_version TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `import_cancelled_legs` (" +
                "`id` TEXT NOT NULL, `import_id` TEXT NOT NULL, " +
                "`account_key` TEXT NOT NULL, " +
                "`instrument_key` TEXT NOT NULL, " +
                "`event_type` TEXT NOT NULL, `trade_date` TEXT, " +
                "`quantity` TEXT NOT NULL, `amount` TEXT NOT NULL, " +
                "`folio_masked` TEXT, `pan_masked` TEXT, " +
                "`mf_identity_hash` TEXT, " +
                "`holder_identity_hash` TEXT, " +
                "PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`import_id`) REFERENCES `imports`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE RESTRICT)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS " +
                "`index_import_cancelled_legs_import_id` " +
                "ON `import_cancelled_legs` (`import_id`)",
        )
    }
}

/**
 * v5 -> v6: `ledger_events.type` gains the `DIVIDEND_REINVEST`
 * value (Chavanni DIVIDEND_REINVEST: buy-like lot, dividend income,
 * no external cash flow). The type column is TEXT with no CHECK
 * constraint and the payload reuses the BUY columns
 * (quantity/price_per_unit/total_cost/fees), so there is no DDL.
 *
 * Existing rows are deliberately NOT rewritten: before v6 an
 * imported reinvestment was stored as a plain BUY and is
 * indistinguishable from a purchase, so no UPDATE could tell them
 * apart without guessing. Those legacy rows keep their old
 * treatment (purchase flow in returns, no dividend income) until
 * the user reverses/removes the import batch and re-imports the
 * statement, which now records DIVIDEND_REINVEST; a plain re-import
 * over the legacy rows dedups against them (the ingest fingerprint
 * canonicalises the reinvest type to its legacy PURCHASE form) and
 * does not double-count. The version bump exists so a v5 build
 * never opens a database that may contain the new type value.
 */
val MIGRATION_5_6: Migration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // No DDL and no data rewrite: see KDoc above.
    }
}

/**
 * v6 -> v7: bulk-download reference data (captn3m0 archives, bhavcopy
 * registries, index constituents):
 * - `mf_portfolio_holdings`: held schemes' monthly disclosures
 *   (Chavanni mf_portfolio_holdings; weight TEXT decimal).
 * - `isin_registry`: merged ISIN -> scheme/symbol/sector/cap facts so
 *   recognition works offline after a sync.
 * - `instruments.sector` / `instruments.market_cap` (nullable TEXT):
 *   Chavanni instruments.sector/market_cap. Existing rows get NULL
 *   (unknown, never guessed) until a bulk/equity-metadata sync fills
 *   them. Additive only.
 */
val MIGRATION_6_7: Migration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE instruments ADD COLUMN sector TEXT")
        db.execSQL("ALTER TABLE instruments ADD COLUMN market_cap TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `mf_portfolio_holdings` (" +
                "`id` TEXT NOT NULL, `scheme_id` TEXT NOT NULL, " +
                "`month` TEXT NOT NULL, `holding_isin` TEXT NOT NULL, " +
                "`holding_name` TEXT NOT NULL, `weight` TEXT NOT NULL, " +
                "`asset_type` TEXT NOT NULL, `sector` TEXT, " +
                "`market_cap` TEXT, `is_hedged` INTEGER NOT NULL, " +
                "`source` TEXT NOT NULL, `fetched_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`scheme_id`) REFERENCES `instruments`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE RESTRICT)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS " +
                "`index_mf_portfolio_holdings_scheme_id_month_source` " +
                "ON `mf_portfolio_holdings` (`scheme_id`, `month`, `source`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS " +
                "`index_mf_portfolio_holdings_holding_isin` " +
                "ON `mf_portfolio_holdings` (`holding_isin`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `isin_registry` (" +
                "`isin` TEXT NOT NULL, `kind` TEXT NOT NULL, `name` TEXT, " +
                "`amfi_code` TEXT, `symbol` TEXT, `exchange` TEXT, " +
                "`sector` TEXT, `market_cap` TEXT, `scrip_code` TEXT, " +
                "`series` TEXT, `source` TEXT NOT NULL, " +
                "`first_seen` TEXT, `last_seen` TEXT, " +
                "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`isin`))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_isin_registry_kind` " +
                "ON `isin_registry` (`kind`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_isin_registry_symbol` " +
                "ON `isin_registry` (`symbol`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_isin_registry_amfi_code` " +
                "ON `isin_registry` (`amfi_code`)",
        )
    }
}

/** Every migration, in order. Passed to Room.databaseBuilder.addMigrations. */
val ALL_MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
)
