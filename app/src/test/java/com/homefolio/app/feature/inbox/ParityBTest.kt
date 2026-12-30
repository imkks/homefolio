package com.homefolio.app.feature.inbox

import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.app.ui.state.AlertRuleSettings
import com.homefolio.app.ui.state.ImportFormatOverride
import com.homefolio.ingest.TabularParsers
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ParityBTest {

    @Test
    fun `alert rule settings round trip through encoding`() {
        val settings = AlertRuleSettings(
            enabled = setOf(
                Alerts.RuleId.LTCG_112A_HEADROOM,
                Alerts.RuleId.HOLDING_CONCENTRATION,
            ),
            severityByRule = Alerts.RuleId.entries.associateWith {
                Alerts.Severity.INFO
            } + (Alerts.RuleId.LTCG_112A_HEADROOM to
                Alerts.Severity.CRITICAL),
            headroomMinInr = BigDecimal(75000),
            headroomWindowStartMmDd = null,
            headroomWindowEndMmDd = null,
            statementMaxAgeDays = 45,
            priceMaxAgeDays = 7,
            concentrationPerPerson = true,
        )
        val decoded = AlertRuleSettings.decode(settings.encode())
        assertEquals(settings.enabled, decoded.enabled)
        assertEquals(settings.severityByRule, decoded.severityByRule)
        assertEquals(
            0,
            settings.headroomMinInr.compareTo(decoded.headroomMinInr),
        )
        assertNull(decoded.headroomWindowStartMmDd)
        assertNull(decoded.headroomWindowEndMmDd)
        assertEquals(45, decoded.statementMaxAgeDays)
        assertEquals(7, decoded.priceMaxAgeDays)
        assertTrue(decoded.concentrationPerPerson)
        assertTrue(
            Alerts.validateConfig(decoded.toConfig(25)).isEmpty(),
        )
    }

    @Test
    fun `garbled alert settings decode to defaults`() {
        val decoded = AlertRuleSettings.decode("nonsense|=|sev=X:Y")
        assertEquals(AlertRuleSettings().enabled, decoded.enabled)
        assertEquals(
            0,
            BigDecimal(50_000).compareTo(decoded.headroomMinInr),
        )
    }

    @Test
    fun `csv template rows match heading count and parse`() {
        val lines = CHAVANNI_CSV_TEMPLATE.trim().lines()
        val headings = lines.first().split(',')
        assertTrue("trade_date" in headings)
        assertTrue("event_type" in headings)
        lines.drop(1).forEach { line ->
            assertEquals(
                headings.size,
                line.split(',').size,
                "template row column count: $line",
            )
        }
        val result = TabularParsers.parseCsv(
            CHAVANNI_CSV_TEMPLATE.toByteArray(),
        )
        assertTrue(
            result.transactions.isNotEmpty() ||
                result.holdings.isNotEmpty(),
            "template example rows must read as a Chavanni CSV",
        )
    }

    @Test
    fun `tabular overrides force a real core parser`() {
        val tabular = listOf(
            ImportFormatOverride.ZERODHA,
            ImportFormatOverride.GROWW,
            ImportFormatOverride.KUVERA,
            ImportFormatOverride.UPSTOX,
            ImportFormatOverride.KOTAK_NEO,
            ImportFormatOverride.DEPOSITORY_TABULAR,
            ImportFormatOverride.GENERIC_CSV,
        )
        tabular.forEach { override ->
            assertTrue(
                override.tabularParser != null &&
                    override.tabularParser in TabularParsers.all,
                "$override must force a core tabular parser",
            )
        }
        assertNull(ImportFormatOverride.AUTO.tabularParser)
        assertNull(ImportFormatOverride.MATCH_COLUMNS.tabularParser)
    }
}
