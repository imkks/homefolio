package com.homefolio.app.data.backup

import com.homefolio.database.InstrumentEntity
import com.homefolio.database.IsinRegistryEntity
import com.homefolio.database.MfPortfolioHoldingEntity
import com.homefolio.model.AssetClass
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Fix-round item 1: backup carries bulk reference tables
 * (disclosures + registry) and instrument sector/cap; older
 * backups without the arrays decode as empty; merge dedupes
 * disclosures by content (bulk sync mints random ids) and
 * never overwrites existing registry rows.
 */
class BackupBulkTablesTest {

    private val now: Instant = Instant.parse("2026-12-31T00:00:00Z")
    private val schemeId: UUID =
        UUID.fromString("11111111-1111-1111-1111-111111111111")

    private fun payload(
        disclosureId: UUID =
            UUID.fromString("22222222-2222-2222-2222-222222222222"),
    ): BackupPayload = BackupPayload(
        exportedAt = now,
        people = emptyList(),
        accounts = emptyList(),
        instruments = listOf(
            InstrumentEntity(
                id = schemeId,
                assetClass = AssetClass.MUTUAL_FUND,
                name = "Example Flexi Cap Fund",
                isin = "INF209K01UN8",
                schemeCode = "120503",
                sector = "Diversified",
                marketCap = "Flexi",
                createdAt = now,
                updatedAt = now,
            ),
        ),
        events = emptyList(),
        prices = emptyList(),
        imports = emptyList(),
        importItems = emptyList(),
        disclosures = listOf(
            MfPortfolioHoldingEntity(
                id = disclosureId,
                schemeId = schemeId,
                month = "2026-11",
                holdingIsin = "INE002A01018",
                holdingName = "Reliance Industries",
                weight = BigDecimal("4.2500"),
                assetType = "Equity",
                sector = "Energy",
                marketCap = "Large",
                source = "india_mf_info",
                fetchedAt = now,
            ),
        ),
        registry = listOf(
            IsinRegistryEntity(
                isin = "INE002A01018",
                kind = "EQUITY",
                name = "Reliance Industries",
                symbol = "RELIANCE",
                exchange = "NSE",
                sector = "Energy",
                marketCap = "Large",
                source = "NSE_BHAVCOPY",
                firstSeen = LocalDate.parse("2024-01-01"),
                lastSeen = LocalDate.parse("2026-12-01"),
                updatedAt = now,
            ),
        ),
        settings = BackupSettings(),
    )

    @Test
    fun `bulk tables and sector cap round trip exactly`() {
        val payload = payload()
        val decoded = BackupPayloadCodec.decode(
            BackupPayloadCodec.encode(payload),
        )
        assertEquals(payload, decoded)
        assertEquals(1, decoded.counts.disclosures)
        assertEquals(1, decoded.counts.registry)
        assertTrue(
            decoded.counts.describe().contains("1 disclosure row"),
            decoded.counts.describe(),
        )
    }

    @Test
    fun `older backup without bulk arrays decodes them empty`() {
        val json = BackupPayloadCodec.encode(payload())
            .toString(Charsets.UTF_8)
        // Strip the two optional arrays the way a pre-v7 backup
        // simply never wrote them.
        val stripped = json
            .replace(Regex(""","disclosures":\[.*?\]"""), "")
            .replace(Regex(""","registry":\[.*?\]"""), "")
        val decoded = BackupPayloadCodec.decode(stripped.toByteArray())
        assertTrue(decoded.disclosures.isEmpty())
        assertTrue(decoded.registry.isEmpty())
    }

    @Test
    fun `merge dedupes disclosures by content and keeps registry`() {
        val existing = payload()
        // Same content, fresh random id (as a re-sync mints).
        val incoming = payload(disclosureId = UUID.randomUUID())
        val plan = BackupMergePlanner.plan(existing, incoming)
        assertTrue(plan.disclosuresToInsert.isEmpty())
        assertTrue(plan.registryToInsert.isEmpty())
        assertTrue(plan.isNoOp)
    }

    @Test
    fun `merge inserts unknown registry and disclosure rows`() {
        val empty = payload().copy(
            disclosures = emptyList(), registry = emptyList(),
        )
        val plan = BackupMergePlanner.plan(empty, payload())
        assertEquals(1, plan.disclosuresToInsert.size)
        assertEquals(schemeId, plan.disclosuresToInsert.single().schemeId)
        assertEquals(1, plan.registryToInsert.size)
    }
}
