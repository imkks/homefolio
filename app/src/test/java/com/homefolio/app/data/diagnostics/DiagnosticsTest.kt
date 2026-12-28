package com.homefolio.app.data.diagnostics

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Diagnostics redaction + report shape (Chavanni diagnostics port). */
class DiagnosticsTest {

    @Test
    fun `redactor scrubs pan email account digits headers and paths`() {
        val raw = "import failed for ABCDE1234F / abcde1234f, mail a.b@example.com, " +
            "folio 123456789012, Authorization: Bearer secret-token, " +
            "Cookie: session=abc, at /home/keshav/file and " +
            "/data/user/0/com.homefolio.app/files"
        val redacted = DiagnosticsRedactor.redact(raw)
        assertFalse(redacted.contains("ABCDE1234F"))
        assertFalse(redacted.contains("abcde1234f"))
        assertFalse(redacted.contains("a.b@example.com"))
        assertFalse(redacted.contains("123456789012"))
        assertFalse(redacted.contains("secret-token"))
        assertFalse(redacted.contains("session=abc"))
        assertFalse(redacted.contains("keshav"))
        assertTrue(redacted.contains("<pan>"))
        assertFalse(DiagnosticsRedactor.containsSensitive(redacted))
        assertTrue(DiagnosticsRedactor.containsSensitive(raw))
    }

    @Test
    fun `report holds counts only and redacts the crash trace`() {
        val report = DiagnosticsReport.build(
            DiagnosticsFacts(
                generatedAtIst = "2026-12-28 09:00:00",
                appVersion = "0.4.1 (16)",
                androidVersion = "15 (API 35)",
                deviceModel = "Google Pixel",
                databaseSchemaVersion = 2,
                dataMode = "real",
                peopleCount = 2,
                accountCount = 3,
                instrumentCount = 10,
                eventCount = 42,
                priceCount = 10,
                feedConsentState = "GRANTED",
                requestLogSummary = listOf("AMFI daily NAV file: 2 ok, 0 not ok (2 logged)"),
                scheduledBackupStatus = "on, last copy 2026-12-28",
                lastCrash = "java.lang.IllegalStateException: bad row ABCDE1234F\n" +
                    "\tat com.homefolio.app.MainActivity.onCreate(MainActivity.kt:1)",
            ),
        )
        assertTrue(report.contains("Ledger entries: 42"))
        assertTrue(report.contains("AMFI daily NAV file: 2 ok"))
        assertFalse(report.contains("ABCDE1234F"))
        assertTrue(report.contains("<pan>"))
    }

    @Test
    fun `report without crash or requests says so plainly`() {
        val report = DiagnosticsReport.build(
            DiagnosticsFacts(
                generatedAtIst = "2026-12-28 09:00:00",
                appVersion = "0.4.1 (16)",
                androidVersion = "15 (API 35)",
                deviceModel = "Google Pixel",
                databaseSchemaVersion = 2,
                dataMode = "sample",
                peopleCount = 0,
                accountCount = 0,
                instrumentCount = 0,
                eventCount = 0,
                priceCount = 0,
                feedConsentState = "NOT_ASKED",
                requestLogSummary = emptyList(),
                scheduledBackupStatus = "off",
                lastCrash = null,
            ),
        )
        assertTrue(report.contains("(none recorded)"))
        assertTrue(report.contains("Data mode: sample"))
    }
}
