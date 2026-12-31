package com.homefolio.app.data.feeds

import com.homefolio.database.InstrumentEntity
import com.homefolio.database.IsinRegistryEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.IsinRegistryEntry
import com.homefolio.feeds.RegistryKind
import com.homefolio.feeds.RegistrySource
import com.homefolio.model.AssetClass
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Fix-round regressions: Wi-Fi block, per-source off switch gate,
 * historical targets (equity ETFs, duplicate code last-wins),
 * registry first/last-seen preservation.
 */
class BulkFixRoundTest {

    private val now: Instant = Instant.parse("2026-12-31T00:00:00Z")

    @Test
    fun `wifi only blocks metered and allows unmetered`() {
        assertTrue(bulkWifiBlock(wifiOnly = true, isUnmetered = false) != null)
        assertNull(bulkWifiBlock(wifiOnly = true, isUnmetered = true))
        assertNull(bulkWifiBlock(wifiOnly = false, isUnmetered = false))
    }

    @Test
    fun `explicit off switch blocks even the download tap`() {
        val consent = FeedConsent(
            state = ConsentState.GRANTED,
            toggles = mapOf(FeedSource.MF_PORTFOLIO_BULK to false),
        )
        val gate = bulkSourceGate(
            consent, FeedSource.MF_PORTFOLIO_BULK,
            explicitOptIn = true, displayName = "Fund disclosures",
        )
        assertTrue(gate.blockMessage!!.contains("switched off"))
        assertFalse(gate.needsOptInWrite)
    }

    @Test
    fun `never opted in needs the explicit tap and then persists`() {
        val consent = FeedConsent(state = ConsentState.GRANTED)
        val blocked = bulkSourceGate(
            consent, FeedSource.HISTORICAL_MF_BULK,
            explicitOptIn = false, displayName = "NAV history",
        )
        assertTrue(blocked.blockMessage != null)
        val tap = bulkSourceGate(
            consent, FeedSource.HISTORICAL_MF_BULK,
            explicitOptIn = true, displayName = "NAV history",
        )
        assertNull(tap.blockMessage)
        assertTrue(tap.needsOptInWrite)
        val on = bulkSourceGate(
            consent.copy(
                toggles = mapOf(FeedSource.HISTORICAL_MF_BULK to true),
            ),
            FeedSource.HISTORICAL_MF_BULK,
            explicitOptIn = false, displayName = "NAV history",
        )
        assertNull(on.blockMessage)
        assertFalse(on.needsOptInWrite)
    }

    private fun instrument(
        name: String,
        assetClass: AssetClass,
        isin: String?,
        schemeCode: String?,
    ): InstrumentEntity = InstrumentEntity(
        id = UUID.randomUUID(),
        assetClass = assetClass,
        name = name,
        isin = isin,
        schemeCode = schemeCode,
        createdAt = now,
        updatedAt = now,
    )

    private fun event(instrumentId: UUID): LedgerEventEntity =
        LedgerEventEntity(
            id = UUID.randomUUID(),
            type = LedgerEventType.BUY,
            accountId = UUID.randomUUID(),
            instrumentId = instrumentId,
            businessDate = LocalDate.parse("2024-01-01"),
            recordedAt = now,
        )

    @Test
    fun `historical targets include equity etfs and last duplicate wins`() {
        val etf = instrument(
            "Nifty BeES ETF", AssetClass.EQUITY, "INF204KB14I2", "111111",
        )
        val fundA = instrument(
            "Fund A", AssetClass.MUTUAL_FUND, "INF209K01UN8", "222222",
        )
        val fundB = instrument(
            "Fund B (same code)", AssetClass.MUTUAL_FUND,
            "INF209K01UN8", "222222",
        )
        val share = instrument(
            "Reliance", AssetClass.EQUITY, "INE002A01018", null,
        )
        val instruments = listOf(etf, fundA, fundB, share)
        val targets = historicalTargets(
            instruments,
            instruments.map { event(it.id) },
            emptyMap(),
            LocalDate.parse("2026-12-31"),
        )
        assertEquals(setOf("111111", "222222"), targets.targets.keys)
        // Duplicate scheme code: last instrument wins.
        assertEquals(
            fundB.id,
            targets.keyToInstrument[targets.targets["222222"]],
        )
    }

    @Test
    fun `registry entity round trip preserves first and last seen`() {
        val entry = IsinRegistryEntry(
            isin = "INE002A01018",
            kind = RegistryKind.EQUITY,
            name = "Reliance Industries",
            symbol = "RELIANCE",
            exchange = "NSE",
            source = RegistrySource.NSE_BHAVCOPY,
            firstSeen = LocalDate.parse("2024-01-01"),
            lastSeen = LocalDate.parse("2025-06-01"),
        )
        val entity = entry.toEntity(now)
        assertEquals(LocalDate.parse("2024-01-01"), entity.firstSeen)
        assertEquals(LocalDate.parse("2025-06-01"), entity.lastSeen)
        val back = entity.toEntry()
        assertEquals(entry.firstSeen, back.firstSeen)
        assertEquals(entry.lastSeen, back.lastSeen)
        // Existing-row shape used by historicalTargets registry map.
        val stored: IsinRegistryEntity = entity
        assertEquals("INE002A01018", stored.isin)
    }
}
