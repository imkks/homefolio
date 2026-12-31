package com.homefolio.app.data.chavannicopy

/**
 * Chavanni database copy ("copy the db data"): read a Chavanni
 * `chavanni.db` (plain SQLite, schema 1..18; 11 is the early
 * numbering of schema 1) or an encrypted `.chavanni-backup`
 * (full_backup.py: scrypt + chunked AES-GCM around a tar holding
 * `chavanni.db`) and merge it into Homefolio's Room ledger.
 *
 * Rules that shape everything in this package:
 * - The source is opened read-only and only allowlisted tables are
 *   ever SELECTed. Auth/secret/token/plugin/review-blob tables are
 *   never read at all — not copied, not counted row by row, only
 *   named in the report as deliberately skipped.
 * - A raw PAN or raw account/folio number is never stored. People
 *   keep the masked PAN, accounts the masked identifier, and every
 *   identity key that must survive for re-import dedup is a SHA-256
 *   hash. Verbatim-preserved rows are PAN-masked before storage.
 * - Money/quantity/price TEXT is parsed with [java.math.BigDecimal]
 *   straight from the stored string. No Double anywhere.
 * - Nothing is silently dropped. Every Chavanni table is either
 *   mapped into Room, preserved verbatim (masked) in the encrypted
 *   `feed_state` tenant `chavanni_copy_v1:` because Homefolio has
 *   no table/consumer for it yet, or named as a deliberate skip.
 *   The registry below is the contract; the report repeats it with
 *   counts so the user sees exactly what happened.
 * - One Room transaction commits the whole copy. Cancel or any
 *   failure before commit leaves Homefolio byte-identical.
 */

/** What happens to one Chavanni table during a copy. */
enum class ChavanniTableDisposition {
    /** Rows become Homefolio Room rows (people/accounts/ledger/...). */
    MAPPED,

    /**
     * Rows are preserved verbatim (PAN-masked, decimals as exact
     * TEXT) in the encrypted feed_state tenant because Homefolio
     * has no table or consumer for them yet. Flagged in the
     * report; a future schema migration can lift them into real
     * tables without re-reading the Chavanni file.
     */
    PRESERVED,

    /** Mapped where the model holds it AND preserved verbatim. */
    MAPPED_AND_PRESERVED,

    /** Deliberately never read (auth, secrets, tokens, plugins...). */
    SKIPPED,
}

data class ChavanniTableSpec(
    val table: String,
    val disposition: ChavanniTableDisposition,
    /** Why — shown in the guide/report, never a bare table name. */
    val reason: String,
    /**
     * Columns forming the row identity for preserved-row merge
     * (union across re-copies, incoming wins). Empty = whole row.
     */
    val preservedKeyColumns: List<String> = emptyList(),
    /** Restrict preserved rows to instruments the copy holds. */
    val heldInstrumentsOnly: Boolean = false,
)

/**
 * Every table in Chavanni schema 18 (migrations 001..018; there is
 * no 011 — 11 is the early numbering of schema 1, connect.py).
 * Enumerated from the migration SQL, not from a live database.
 */
object ChavanniTableRegistry {
    private fun mapped(table: String, reason: String) =
        ChavanniTableSpec(table, ChavanniTableDisposition.MAPPED, reason)

    private fun preserved(
        table: String,
        reason: String,
        key: List<String> = emptyList(),
        heldOnly: Boolean = false,
    ) = ChavanniTableSpec(
        table, ChavanniTableDisposition.PRESERVED, reason, key, heldOnly,
    )

    private fun both(
        table: String,
        reason: String,
        key: List<String> = emptyList(),
        heldOnly: Boolean = false,
    ) = ChavanniTableSpec(
        table, ChavanniTableDisposition.MAPPED_AND_PRESERVED, reason,
        key, heldOnly,
    )

    private fun skipped(table: String, reason: String) =
        ChavanniTableSpec(table, ChavanniTableDisposition.SKIPPED, reason)

    val specs: List<ChavanniTableSpec> = listOf(
        mapped("pans", "People, one per PAN, masked PAN only"),
        mapped("accounts", "Accounts under their PAN's person, masked identifier"),
        mapped(
            "instruments",
            "Instruments by ISIN / AMFI code / symbol, with " +
                "sector/market-cap filled into the instrument " +
                "columns (fill-only on existing rows)",
        ),
        mapped(
            "ledger_events",
            "Ledger events; types Homefolio cannot hold are " +
                "aggregated (cash balances) or flagged, never dropped",
        ),
        mapped("prices", "Price history per instrument"),
        mapped("import_files", "Import history batches"),
        mapped(
            "statement_snapshots",
            "Statement closing balances for reconcile",
        ),
        both(
            "corporate_actions",
            "Split/bonus applied as ledger events; merger/demerger " +
                "and retired rows preserved verbatim and flagged",
            key = listOf("id"),
        ),
        both(
            "instrument_links",
            "Old-ISIN rows resolve to the successor instrument, " +
                "as Chavanni reads them; links preserved verbatim",
            key = listOf("id"),
        ),
        preserved(
            "account_links",
            "Demat/folio holding links; no Homefolio table yet",
            key = listOf("id"),
        ),
        preserved(
            "alert_rules",
            "Alert rule settings; Homefolio alerts are computed, " +
                "not rule-driven yet",
            key = listOf("rule_id"),
        ),
        preserved(
            "alerts",
            "Inbox alert history incl. snoozed/dismissed state; " +
                "no Homefolio table yet",
            key = listOf("source", "dedup_key"),
        ),
        preserved(
            "app_settings",
            "Chavanni settings (staleness days etc.); secret-shaped " +
                "keys are never copied",
            key = listOf("key"),
        ),
        preserved(
            "broker_recipes",
            "User broker CSV recipes; no Homefolio consumer yet",
            key = listOf("id"),
        ),
        both(
            "bse_scrip_registry",
            "BSE scrip registry for held ISINs merges into the " +
                "ISIN registry (recognition); rows also preserved " +
                "verbatim",
            key = listOf("scrip_code", "isin"),
            heldOnly = true,
        ),
        preserved(
            "column_mappings",
            "Saved column mappings; Chavanni's mapping format is " +
                "not Homefolio's mapper format, so not injected",
            key = listOf("id"),
        ),
        preserved(
            "corporate_action_feed",
            "Exchange corporate-action feed rows; no table yet",
            key = listOf("id"),
        ),
        preserved(
            "dismissed_dividends",
            "Dismissed announced dividends; no table yet",
        ),
        preserved(
            "dismissed_notes",
            "Dismissed data-quality notes; no table yet",
            key = listOf("note_key"),
        ),
        preserved(
            "dividend_announcements",
            "Announced dividends feed; no table yet",
            key = listOf("id"),
        ),
        preserved(
            "dividend_announcement_files",
            "Announced-dividend file bookkeeping",
            key = listOf("file_date"),
        ),
        preserved(
            "fund_expense_ratios",
            "Expense ratios / exit loads for held schemes only " +
                "(Chavanni keeps every AMFI scheme)",
            key = listOf("scheme_code"),
            heldOnly = true,
        ),
        preserved(
            "fx_rates",
            "FX rates (SBI TT + manual); preserved exact for the " +
                "foreign-assets vertical, not yet consumed",
            key = listOf("base", "quote", "as_of", "source"),
        ),
        preserved(
            "import_commits",
            "Import integrity chain (content hashes)",
            key = listOf("seq"),
        ),
        preserved(
            "import_file_coverage",
            "Per-account statement coverage windows",
            key = listOf("import_file_id", "account_id"),
        ),
        both(
            "mf_portfolio_holdings",
            "Fund look-through holdings for held schemes land in " +
                "the disclosure store the look-through screen " +
                "reads (india_mf_info groups replace on bulk " +
                "sync; other sources keep as chavanni_copy); " +
                "rows also preserved verbatim",
            key = listOf("id"),
        ),
        preserved(
            "nav_2018_01_31",
            "31-Jan-2018 grandfathering FMV per instrument; no " +
                "Homefolio column yet",
            key = listOf("instrument_id", "source"),
        ),
        both(
            "nse_bhavcopy_isins",
            "NSE bhavcopy ISIN membership for held ISINs merges " +
                "into the ISIN registry (recognition); rows also " +
                "preserved verbatim",
            key = listOf("isin"),
            heldOnly = true,
        ),
        preserved(
            "price_feed_candidates",
            "Price-feed ticker candidates for held ISINs only",
            key = listOf("isin", "trade_date", "source"),
            heldOnly = true,
        ),
        preserved(
            "saved_records",
            "Saved-record integrity counters",
            key = listOf("scope"),
        ),
        preserved(
            "scheme_classification",
            "Scheme tax classification history; no table yet",
            key = listOf("instrument_id", "effective_from"),
        ),
        preserved(
            "skipped_conflicts",
            "Skipped import conflicts (PAN replaced by person id)",
            key = listOf("id"),
        ),
        preserved(
            "statement_account_lists",
            "Statement account-list completeness records",
            key = listOf("id"),
        ),
        preserved(
            "tax_residency",
            "Resident-and-ordinarily-resident answers per person " +
                "and year (PAN replaced by person id); tax engine " +
                "does not read them yet",
            key = listOf("person_id", "fy"),
        ),
        preserved(
            "user_actions",
            "Manual edit/delete history (content hashes)",
            key = listOf("seq"),
        ),
        // --- Deliberately never read -----------------------------------
        skipped("secrets", "Encrypted secrets stay in Chavanni"),
        skipped("sessions", "Web sessions do not move to the phone"),
        skipped("webauthn_credentials", "Passkeys do not move"),
        skipped("recovery_keys", "Recovery keys do not move"),
        skipped("bootstrap_tokens", "Sign-in tokens do not move"),
        skipped("start_signin_codes", "Sign-in codes do not move"),
        skipped("mcp_tokens", "Connected-app / MCP tokens do not move"),
        skipped(
            "connected_app_runs",
            "Connected-app run summaries do not move",
        ),
        skipped(
            "alert_webhook_config",
            "Webhook config can hold a secret URL; not copied",
        ),
        skipped("alert_deliveries", "Webhook delivery outbox"),
        skipped("user_plugins", "WASM plugins do not move"),
        skipped("plugin_state", "Plugin state does not move"),
        skipped("plugin_cards", "Plugin cards do not move"),
        skipped(
            "review_items",
            "Review queue belongs to Chavanni's connected apps",
        ),
        skipped("review_submissions", "Review submissions do not move"),
        skipped(
            "review_item_files",
            "Review file blobs do not move",
        ),
        skipped("job_runs", "Server job log, not portfolio data"),
    )

    val byTable: Map<String, ChavanniTableSpec> =
        specs.associateBy { it.table }

    /** Tables the reader may SELECT. Everything else is never read. */
    val readableTables: Set<String> = specs
        .filter { it.disposition != ChavanniTableDisposition.SKIPPED }
        .map { it.table }
        .toSet()

    /** Core tables without which the file is not a Chavanni database. */
    val requiredTables: Set<String> = setOf(
        "pans", "accounts", "instruments", "ledger_events",
    )

    /** Highest Chavanni schema this copy understands (v0.7.0). */
    const val MAX_SCHEMA_VERSION = 18

    /** Early releases numbered schema 1 as 11 (connect.py). */
    const val EARLY_SCHEMA_VERSION = 11

    fun effectiveSchemaVersion(storedUserVersion: Int): Int =
        if (storedUserVersion == EARLY_SCHEMA_VERSION) 1
        else storedUserVersion
}

/** One source row: column name to exact TEXT value (null = SQL NULL). */
typealias ChavanniRow = Map<String, String?>

/**
 * Everything read from the source file, before planning. Rows are
 * exact TEXT; numeric parsing happens in the planner so scale is
 * never lost to a Double on the way in.
 */
data class ChavanniSourceSnapshot(
    /** Effective schema version (11 already folded to 1). */
    val schemaVersion: Int,
    /** Tables present in the file (names only). */
    val presentTables: Set<String>,
    /** Rows per readable table; absent table = absent key. */
    val rows: Map<String, List<ChavanniRow>>,
    /** SHA-256 hex of the database bytes, for the import record. */
    val fileSha256: String,
    /** True when the source was an encrypted .chavanni-backup. */
    val fromEncryptedBackup: Boolean,
) {
    fun rowsOf(table: String): List<ChavanniRow> = rows[table].orEmpty()
}

/** Per-table outcome counts for the report. */
data class ChavanniTableOutcome(
    val table: String,
    val disposition: ChavanniTableDisposition,
    val reason: String,
    /** Rows seen in the source (0 for skipped: never read). */
    val sourceRows: Int = 0,
    /** Rows newly written by this copy. */
    val added: Int = 0,
    /** Rows already present (idempotent re-copy). */
    val duplicates: Int = 0,
    /** Rows deliberately not written, each with a flag below. */
    val flagged: Int = 0,
)

/**
 * The copy report: counts the user can verify, plus every flag —
 * a row Homefolio could not hold is named here, never vanished.
 * Contains no PAN, folio, amount or name from the source.
 */
data class ChavanniCopyReport(
    val schemaVersion: Int,
    val fromEncryptedBackup: Boolean,
    val tables: List<ChavanniTableOutcome>,
    /** Human flags, e.g. unholdable event types with counts. */
    val flags: List<String>,
    val peopleAdded: Int,
    val accountsAdded: Int,
    val instrumentsAdded: Int,
    val eventsAdded: Int,
    val eventsDuplicate: Int,
    val pricesAdded: Int,
) {
    /** One-line summary for the section/status line. */
    fun summaryLine(): String =
        "Copied $eventsAdded entries" +
            (if (eventsDuplicate > 0) {
                " ($eventsDuplicate already here)"
            } else {
                ""
            }) +
            " · $peopleAdded people · $accountsAdded accounts · " +
            "$instrumentsAdded instruments"
}

/** Copy stages, in order, for progress text. */
enum class ChavanniCopyStage(val label: String) {
    READING_FILE("Reading the file"),
    DECRYPTING_BACKUP("Opening the encrypted backup"),
    CHECKING_DATABASE("Checking the database"),
    PLANNING("Working out what is new"),
    COMMITTING("Copying into Homefolio"),
    DONE("Done"),
}

data class ChavanniCopyProgress(
    val stage: ChavanniCopyStage,
    /** Rows processed in this stage, when countable. */
    val done: Int = 0,
    val total: Int = 0,
)

/** Honest, user-facing copy failure. Nothing was changed. */
class ChavanniCopyException(message: String) : Exception(message)

/** The picked file is an encrypted backup; a passphrase is needed. */
class ChavanniPassphraseRequired :
    Exception("Encrypted Chavanni backup: passphrase required")
