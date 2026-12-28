package com.homefolio.app.data.diagnostics

/**
 * Diagnostics report + redaction, ported from Chavanni's
 * `core/diagnostics.py` / `core/log_redaction.py`: a plain-text
 * report a user can share in a bug report, built so it cannot carry
 * the ledger with it.
 *
 * Rules, by construction:
 * - Counts and states only — never names, masked identifiers,
 *   amounts, quantities or request-log identifier details.
 * - Free text that does ride along (the last crash trace) passes
 *   through [DiagnosticsRedactor] first: PAN-shaped strings, PRAN,
 *   bearer/cookie headers, email addresses, home-directory paths
 *   and long digit runs (account/folio numbers) are scrubbed.
 * - Nothing is sent anywhere by building the report; sharing is the
 *   user's explicit action in the UI.
 */
object DiagnosticsRedactor {

    // Indian PAN: 5 letters, 4 digits, 1 letter. Case-insensitive —
    // a lowercase PAN in a log line is still a PAN.
    private val PAN = Regex("""(?i)\b[A-Z]{5}[0-9]{4}[A-Z]\b""")
    // Spaced / underscored / hyphenated PAN variants.
    private val PAN_SEPARATED = Regex(
        """(?i)\b[A-Z]{5}[\s_-][0-9]{4}[\s_-][A-Z]\b""" +
            """|\b[A-Z][\s_-][A-Z][\s_-][A-Z][\s_-][A-Z][\s_-][A-Z][\s_-]""" +
            """[0-9][\s_-][0-9][\s_-][0-9][\s_-][0-9][\s_-][A-Z]\b""",
    )

    // NPS PRAN: 12 digits. Covered by the digit-run rule below too,
    // but named here because Chavanni redacts it explicitly.
    private val LONG_DIGITS = Regex("""\b\d{9,}\b""")
    private val EMAIL = Regex("""(?i)\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b""")
    private val BEARER = Regex("""(?i)(authorization\s*[:=]\s*bearer\s+)\S+""")
    private val COOKIE = Regex("""(?i)((?:set-)?cookie\s*:\s*).+""")
    private val HOME_PATH = Regex("""(/home/|/Users/)[^/\s]+""")
    private val APP_DATA_PATH = Regex("""(/data/(?:data|user/\d+)/)[^/\s]+""")

    fun redact(text: String): String = text
        .replace(BEARER, "$1<redacted>")
        .replace(COOKIE, "$1<redacted>")
        .replace(PAN_SEPARATED, "<pan>")
        .replace(PAN, "<pan>")
        .replace(EMAIL, "<email>")
        .replace(LONG_DIGITS, "<number>")
        .replace(HOME_PATH, "$1<user>")
        .replace(APP_DATA_PATH, "$1<app>")

    /** True when [text] still contains something [redact] would scrub. */
    fun containsSensitive(text: String): Boolean = redact(text) != text
}

/** Everything the report may say. Counts/states only — see file doc. */
data class DiagnosticsFacts(
    val generatedAtIst: String,
    val appVersion: String,
    val androidVersion: String,
    val deviceModel: String,
    val databaseSchemaVersion: Int,
    val dataMode: String,
    val peopleCount: Int,
    val accountCount: Int,
    val instrumentCount: Int,
    val eventCount: Int,
    val priceCount: Int,
    val feedConsentState: String,
    /** e.g. "AMFI: 12 ok, 1 failed" lines, newest sources first. */
    val requestLogSummary: List<String>,
    val scheduledBackupStatus: String,
    /** Raw last-crash trace, or null. Redacted while building. */
    val lastCrash: String?,
)

object DiagnosticsReport {

    private const val MAX_CRASH_LINES = 60

    fun build(facts: DiagnosticsFacts): String = buildString {
        appendLine("=== Homefolio diagnostics ===")
        appendLine("Generated at (IST): ${facts.generatedAtIst}")
        appendLine("App version: ${facts.appVersion}")
        appendLine("Android: ${facts.androidVersion}")
        appendLine("Device: ${facts.deviceModel}")
        appendLine("Database schema: v${facts.databaseSchemaVersion}")
        appendLine("Data mode: ${facts.dataMode}")
        appendLine()
        appendLine("=== Ledger (counts only) ===")
        appendLine("People: ${facts.peopleCount}")
        appendLine("Accounts: ${facts.accountCount}")
        appendLine("Instruments: ${facts.instrumentCount}")
        appendLine("Ledger entries: ${facts.eventCount}")
        appendLine("Stored prices: ${facts.priceCount}")
        appendLine()
        appendLine("=== Privacy ===")
        appendLine("Price-feed consent: ${facts.feedConsentState}")
        appendLine("Scheduled backup: ${facts.scheduledBackupStatus}")
        appendLine()
        appendLine("=== Requests that left this phone (summary) ===")
        if (facts.requestLogSummary.isEmpty()) {
            appendLine("(none recorded)")
        } else {
            facts.requestLogSummary.forEach { appendLine(it) }
        }
        appendLine()
        appendLine("=== Last crash (redacted) ===")
        val crash = facts.lastCrash?.takeIf { it.isNotBlank() }
        if (crash == null) {
            appendLine("(none recorded)")
        } else {
            crash.lines()
                .take(MAX_CRASH_LINES)
                .forEach { appendLine(DiagnosticsRedactor.redact(it)) }
        }
        appendLine()
        appendLine(
            "This report holds counts and states only — no names, " +
                "PANs, holdings or amounts.",
        )
    }
}
