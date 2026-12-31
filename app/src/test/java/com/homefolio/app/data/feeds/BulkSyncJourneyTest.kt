package com.homefolio.app.data.feeds

import com.homefolio.feeds.BulkArchiveKind
import com.homefolio.feeds.BulkArchives
import com.homefolio.feeds.InstrumentIdentity
import com.homefolio.feeds.IsinRegistryEntry
import com.homefolio.feeds.RegistryKind
import com.homefolio.feeds.RegistrySource
import com.homefolio.feeds.reRecognize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * E2E journey at logic level: unknown-ISIN import state -> bulk sync
 * registry -> recognised without re-import; sync failure (empty
 * registry) leaves needs-review intact. The Room/Android halves are
 * exercised by the coordinator build; the recognition contract itself
 * is pure and pinned here.
 */
class BulkSyncJourneyTest {

    @Test
    fun `unknown isin import heals after sync and not before`() {
        // What StatementIdentityResolver persists for an ISIN no bulk
        // file had ever proved: placeholder name, OTHER class, no code.
        val imported = InstrumentIdentity(
            key = "inst-unknown",
            isin = "INF000A01001",
            name = "INF000A01001",
            assetClass = "OTHER",
        )
        // Before any sync / after a failed sync: still needs-review.
        val failed = reRecognize(listOf(imported), emptyMap())
        assertEquals(0, failed.recognizedAfter)
        assertEquals(1, failed.stillUnknown)
        assertTrue(failed.backfills.isEmpty())

        // After the disclosure archive sync fills the registry:
        val registry = mapOf(
            "INF000A01001" to listOf(
                IsinRegistryEntry(
                    isin = "INF000A01001",
                    kind = RegistryKind.MF_SCHEME,
                    name = "Acme Flexicap Fund",
                    amfiCode = "122639",
                    source = RegistrySource.INDIA_MF_INFO,
                ),
            ),
        )
        val healed = reRecognize(listOf(imported), registry)
        assertEquals(1, healed.recognizedAfter)
        assertEquals(0, healed.stillUnknown)
        val backfill = healed.backfills.single()
        assertEquals("Acme Flexicap Fund", backfill.name)
        assertEquals("MUTUAL_FUND", backfill.assetClass)
        assertEquals("122639", backfill.schemeCode)
    }

    @Test
    fun `bulk download hosts are github only`() {
        assertTrue(
            BulkArchives.ALLOWED_HOSTS.all { it.endsWith("github.com") ||
                it.endsWith("githubusercontent.com") },
        )
        assertEquals(
            "https://api.github.com/repos/captn3m0/historical-mf-data/releases/latest",
            BulkArchiveKind.HISTORICAL_MF.releaseApiUrl,
        )
        assertEquals(
            "https://api.github.com/repos/captn3m0/india-mutual-funds-info/releases/latest",
            BulkArchiveKind.MF_PORTFOLIO.releaseApiUrl,
        )
        assertEquals(
            "historical_mf_db",
            BulkArchiveKind.HISTORICAL_MF.storedSource,
        )
        assertEquals(
            "india_mf_info",
            BulkArchiveKind.MF_PORTFOLIO.storedSource,
        )
    }
}
