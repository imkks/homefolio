package com.homefolio.app.feature.healthdepth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Editable freshness thresholds: defaults match the previous
 * hard-coded Staleness limits exactly, overrides apply per
 * category, "no limit" turns a check off, codec is strict.
 */
class FreshnessThresholdsTest {

    @Test
    fun `defaults match previous hard-coded limits`() {
        assertEquals(35, Staleness.statementLimitDays("cas_cams"))
        assertEquals(35, Staleness.statementLimitDays("cas_kfintech"))
        assertEquals(35, Staleness.statementLimitDays("cas_mfcentral"))
        assertEquals(35, Staleness.statementLimitDays("cas_cdsl"))
        assertEquals(35, Staleness.statementLimitDays("cas_nsdl"))
        assertEquals(35, Staleness.statementLimitDays("zerodha_tradebook"))
        assertEquals(35, Staleness.statementLimitDays("cdsl_dpc9"))
        assertEquals(90, Staleness.statementLimitDays("chavanni_csv"))
        assertNull(Staleness.statementLimitDays("unknown_source"))
        assertEquals(3, Staleness.feedLimitDays("sync-nav"))
        assertEquals(4, Staleness.feedLimitDays("sync-bhavcopy"))
        assertEquals(4, Staleness.feedLimitDays("sync-corporate-actions"))
        assertEquals(5, Staleness.feedLimitDays("sync-other"))
    }

    @Test
    fun `override applies to its whole category only`() {
        val thresholds = FreshnessThresholds.DEFAULTS.withOverride(
            ThresholdCategory.CAS_MF, 60,
        )
        assertEquals(
            60,
            Staleness.statementLimitDays("cas_cams", thresholds),
        )
        assertEquals(
            60,
            Staleness.statementLimitDays("cas_mfcentral", thresholds),
        )
        // Depository CAS is the broker category, untouched.
        assertEquals(
            35,
            Staleness.statementLimitDays("cas_cdsl", thresholds),
        )
    }

    @Test
    fun `no limit turns the statement check off`() {
        val thresholds = FreshnessThresholds.DEFAULTS.withOverride(
            ThresholdCategory.CSV, null,
        )
        assertNull(
            Staleness.statementLimitDays("chavanni_csv", thresholds),
        )
        // Feed no-limit never fires the stale check.
        val feedThresholds = FreshnessThresholds.DEFAULTS.withOverride(
            ThresholdCategory.AMFI_NAV, null,
        )
        assertEquals(
            Int.MAX_VALUE,
            Staleness.feedLimitDays("sync-nav", feedThresholds),
        )
    }

    @Test
    fun `codec round trips and drops malformed entries`() {
        val thresholds = FreshnessThresholds(
            mapOf("cas_mf" to 60, "csv" to null),
        )
        assertEquals(
            thresholds,
            FreshnessThresholds.decode(thresholds.encode()),
        )
        assertEquals(
            FreshnessThresholds.DEFAULTS,
            FreshnessThresholds.decode(""),
        )
        assertEquals(
            FreshnessThresholds(mapOf("cas_mf" to 60)),
            FreshnessThresholds.decode(
                "cas_mf=60;bogus=10;csv=99999;amfi_nav=abc;broken",
            ),
        )
    }

    @Test
    fun `reset returns to default`() {
        val thresholds = FreshnessThresholds.DEFAULTS
            .withOverride(ThresholdCategory.CSV, 30)
            .withoutOverride(ThresholdCategory.CSV)
        assertEquals(90, thresholds.daysFor(ThresholdCategory.CSV))
        assertEquals("", thresholds.encode())
    }
}
