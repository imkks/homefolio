package com.homefolio.app.journey

import com.homefolio.app.data.backup.BackupException
import com.homefolio.app.data.backup.BackupFormat
import com.homefolio.app.data.backup.BackupMergePlanner
import com.homefolio.app.data.backup.BackupPayload
import com.homefolio.app.data.backup.BackupPayloadCodec
import com.homefolio.app.data.backup.BackupSettings
import com.homefolio.app.data.importing.ledgerQuantities
import com.homefolio.app.data.importing.reconcileStatement
import com.homefolio.app.data.importing.statementClosingLines
import com.homefolio.app.data.mapper.LedgerTaxMapper
import com.homefolio.app.data.mapper.TaxInstrumentInfo
import com.homefolio.app.feature.datahealth.DataHealth
import com.homefolio.app.feature.datahealth.DataHealthKind
import com.homefolio.app.security.initialLockState
import com.homefolio.database.toDomain
import com.homefolio.database.toEntity
import com.homefolio.feeds.FundAssetClass
import com.homefolio.feeds.LookThroughHolding
import com.homefolio.feeds.LookThroughKind
import com.homefolio.feeds.MfDisclosureRow
import com.homefolio.feeds.UncoveredReason
import com.homefolio.feeds.computeLookThrough
import com.homefolio.ledger.HoldingsProjector
import com.homefolio.model.PanScope
import com.homefolio.privacy.AppLockPolicy
import com.homefolio.privacy.DataCategory
import com.homefolio.privacy.DeleteDataPlan
import com.homefolio.privacy.LockMethod
import com.homefolio.tax.GainsClassifier
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * After-import journeys on the seeded CAMS+Zerodha+CDSL ledger:
 * holding detail, tax, look-through, data health, reconcile,
 * backup/restore, delete and lock state. Synthetic only.
 */
class AfterImportJourneyTest {

    private fun bd(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")

    @Test
    fun `detail tax lookthrough health reconcile after import`() = runBlocking {
        val world = JourneyWorld()
        world.seedSynthetic()
        world.applyStatementPrices()
        val snapshot = world.snapshot()

        // Detail: merged Reliance row spans Zerodha + CDSL
        // accounts; per-account rows and lots cover both.
        val reliance = snapshot.holdings.first {
            world.data.instrumentsById[it.instrumentId]?.isin == "INE002A01018"
        }
        bd("110", reliance.quantity)
        assertEquals(2, reliance.accountIds.size)
        val accountRows = snapshot.accountRows.filter {
            it.instrumentId == reliance.instrumentId
        }
        assertEquals(2, accountRows.size)
        assertTrue(accountRows.any { it.quantity.compareTo(BigDecimal("10")) == 0 })
        assertTrue(accountRows.any { it.quantity.compareTo(BigDecimal("100")) == 0 })
        val projection = HoldingsProjector.project(
            world.data.events,
            asOf = JourneyWorld.AS_OF,
            scope = PanScope.Family,
            context = world.data.projectionContext(),
        )
        val lots = projection.holdings
            .filter { it.key.instrumentId == reliance.instrumentId }
            .flatMap { it.lots }
        assertTrue(lots.isNotEmpty())
        // Detail route wiring trace (Compose rendering is device-only).
        val main = journeySource("src/main/java/com/homefolio/app/MainActivity.kt")
        assertTrue("Route.Detail" in main && "HoldingDetailScreen" in main)
        assertTrue("fun holdingDetail(" in journeySource(
            "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
        ))

        // Tax: sell the Zerodha Reliance lot, realised gain flows
        // through the tax mapper/classifier.
        val sellCsv = ZERODHA_CSV
            .replace("2026-04-02", "2026-12-01")
            .replace(",buy,", ",sell,")
            .replace("2500.00", "3000.00")
            .replace("T1001", "T2001")
        val sell = journeyParser(FakePdfExtractor("")).parse(
            sellCsv.toByteArray(), "zerodha-sell.csv", "text/csv", null,
        )
        world.add(world.stage(sell, "zerodha-sell.csv", sellCsv.toByteArray()))
        val afterSell = HoldingsProjector.project(
            world.data.events,
            asOf = JourneyWorld.AS_OF,
            scope = PanScope.Family,
            context = world.data.projectionContext(),
        )
        val gain = afterSell.realizedGains.single()
        bd("5000", gain.gain)
        val mapped = LedgerTaxMapper.mapRealizedGains(listOf(gain)) { id ->
            world.data.instrumentsById[id]?.let { instrument ->
                TaxInstrumentInfo(
                    name = instrument.name,
                    isin = instrument.isin,
                    modelAssetClass = instrument.assetClass,
                    symbol = instrument.symbol,
                )
            }
        }
        assertTrue(mapped.excluded.isEmpty(), mapped.excluded.toString())
        val classified = GainsClassifier.classify(mapped.lots.single())
        bd("5000", classified.gain)

        // Look-through: fund disclosure exposes Reliance inside
        // the fund beside the direct holding; an undisclosed
        // holding is uncovered with a reason, never zero-filled.
        val fundRow = snapshot.holdings.first {
            world.data.instrumentsById[it.instrumentId]?.isin == "INF204K01UN5"
        }
        val report = computeLookThrough(
            holdings = listOf(
                LookThroughHolding(
                    id = "fund",
                    name = fundRow.name,
                    isin = "INF204K01UN5",
                    kind = LookThroughKind.MUTUAL_FUND,
                    marketValue = fundRow.marketValue,
                    fundAssetClass = FundAssetClass.EQUITY,
                ),
                LookThroughHolding(
                    id = "direct",
                    name = reliance.name,
                    isin = "INE002A01018",
                    kind = LookThroughKind.EQUITY,
                    marketValue = BigDecimal("260000"),
                ),
                LookThroughHolding(
                    id = "hdfc-fund",
                    name = "Undisclosed Fund",
                    isin = "INF000A00002",
                    kind = LookThroughKind.MUTUAL_FUND,
                    marketValue = BigDecimal("10000"),
                    fundAssetClass = FundAssetClass.EQUITY,
                ),
            ),
            disclosures = mapOf(
                "fund" to listOf(
                    MfDisclosureRow(
                        month = "2026-11",
                        holdingIsin = "INE002A01018",
                        holdingName = "Reliance Industries Ltd",
                        weightPct = BigDecimal("10"),
                        section = "Equity",
                    ),
                ),
            ),
            asOf = JourneyWorld.AS_OF,
        )
        val exposure = report.underlyingStocks.first { it.isin == "INE002A01018" }
        bd("260000", exposure.directValue)
        bd("5250", exposure.fundValue) // 10% of 52,500 fund value
        assertTrue(
            report.uncoveredHoldings.any {
                it.holdingId == "hdfc-fund" &&
                    it.reason == UncoveredReason.NO_DISCLOSURE
            },
            report.uncoveredHoldings.toString(),
        )

        // Health: unknown-cost opening lots and unconfirmed MF
        // tax class surface; priced holdings are not "missing".
        val health = DataHealth.compute(
            world.data, asOf = JourneyWorld.AS_OF, today = JourneyWorld.AS_OF,
        )
        assertTrue(health.holdingsChecked >= 3)
        assertTrue(
            health.countOf(DataHealthKind.UNKNOWN_COST) > 0,
            health.groups.map { it.kind }.toString(),
        )
        assertEquals(0, health.countOf(DataHealthKind.MISSING_PRICE))
        assertTrue(
            health.groups.flatMap { it.items }
                .none { "ABCDE1234F" in (it.context ?: "") },
            "health context must stay masked",
        )

        // Reconcile: CDSL closing lines vs ledger after import.
        val cdsl = journeyParser(FakePdfExtractor(CDSL_TEXT, "ABCDE1234F")).parse(
            "%PDF-1.7 cdsl-synthetic".toByteArray(), "03-cdsl.pdf",
            "application/pdf", "ABCDE1234F".toCharArray(),
        )
        val previewState = world.stage(
            cdsl, "03-cdsl.pdf", "%PDF-1.7 cdsl-synthetic".toByteArray(),
        )
        val closing = statementClosingLines(
            previewState.preview!!, previewState.resolver,
        )
        assertEquals(2, closing.size)
        val summary = reconcileStatement(
            closing,
            ledgerQuantities(world.data.events, world.data.projectionContext()),
        )
        // Reliance ledger (100 after the sell) matches CDSL 100;
        // HDFC 15 matches. Statement total is stated, not zero.
        bd("285500", summary.statementTotal)
        assertTrue(summary.lines.isNotEmpty())
        assertTrue(summary.explanation.isNotBlank())
    }

    @Test
    fun `backup restore delete and lock state after import`() = runBlocking {
        val world = JourneyWorld()
        world.seedSynthetic()
        world.applyStatementPrices()
        val now = Instant.parse("2026-12-30T06:30:00Z")
        val payload = BackupPayload(
            exportedAt = now,
            people = world.data.people.map { it.toEntity(now, now) },
            accounts = world.data.accounts.map { it.toEntity(now, now) },
            instruments = world.data.instruments.map { it.toEntity(now, now) },
            events = world.data.events.map { it.toEntity() },
            prices = emptyList(),
            imports = emptyList(),
            importItems = emptyList(),
            settings = BackupSettings(),
        )
        // Encrypted backup: wrong password changes nothing,
        // right password restores the exact ledger.
        val file = BackupFormat.encrypt(
            BackupPayloadCodec.encode(payload),
            "family passphrase".toCharArray(),
            BackupFormat.MIN_ITERATIONS,
        )
        assertTrue(BackupFormat.looksLikeBackup(file))
        assertFalse(file.toString(Charsets.ISO_8859_1).contains("ABCDE1234F"))
        assertThrows(BackupException.WrongPasswordOrTampered::class.java) {
            BackupFormat.decrypt(file, "wrong passphrase".toCharArray())
        }
        val restored = BackupPayloadCodec.decode(
            BackupFormat.decrypt(file, "family passphrase".toCharArray()),
        )
        assertEquals(payload.counts, restored.counts)
        assertEquals(
            world.data.events.map { it.id }.toSet(),
            restored.events.map { it.id }.toSet(),
        )
        // Restore into an empty phone: merge inserts everything;
        // merging again is a no-op.
        val empty = payload.copy(
            people = emptyList(), accounts = emptyList(),
            instruments = emptyList(), events = emptyList(),
        )
        val plan = BackupMergePlanner.plan(empty, restored)
        assertEquals(restored.events.size, plan.eventsToInsert.size)
        assertFalse(plan.isNoOp)
        assertTrue(BackupMergePlanner.plan(restored, restored).isNoOp)
        // Restored domain rows rebuild the same holdings.
        val restoredData = world.data.copy(
            people = restored.people.map { it.toDomain() },
            accounts = restored.accounts.map { it.toDomain() },
            instruments = restored.instruments.map { it.toDomain() },
            events = restored.events.map { it.toDomain() },
        )
        val restoredSnapshot = com.homefolio.app.data.model
            .PortfolioSnapshotBuilder.build(restoredData, JourneyWorld.AS_OF)
        assertEquals(
            world.snapshot().holdings.map { it.quantity }.toSet(),
            restoredSnapshot.holdings.map { it.quantity }.toSet(),
        )

        // Delete: plan expands to derived data, typed confirmation
        // gates execution, identity deletes first.
        val deleteAll = DeleteDataPlan.everything()
        assertEquals(DataCategory.entries.toSet(), deleteAll.categories.toSet())
        assertEquals(DataCategory.IDENTITY, deleteAll.categories.first())
        assertTrue(deleteAll.isConfirmed("DELETE"))
        assertFalse(deleteAll.isConfirmed("delete everything"))
        val holdingsOnly = DeleteDataPlan.planFor(
            setOf(DataCategory.HOLDINGS_AND_TRANSACTIONS),
        )
        assertTrue(DataCategory.PRICE_CACHE in holdingsOnly.categories)
        assertTrue(DataCategory.REQUEST_LOG in holdingsOnly.categories)
        assertThrows(IllegalArgumentException::class.java) {
            DeleteDataPlan.planFor(emptySet())
        }
        // Executing delete-all in state terms: empty ledger,
        // first-run again (holder wipe + restart is source-traced).
        world.source.replaceAll(com.homefolio.app.data.model.PortfolioData())
        assertTrue(world.snapshot().holdings.isEmpty())
        val holder = journeySource(
            "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
        )
        assertTrue("requestPendingWipe" in holder)
        assertTrue("preferences.clearAll()" in holder)

        // Lock state: fresh install never prompts, onboarded
        // waits for policy, timeout relocks, off never locks.
        assertEquals(
            false,
            initialLockState(onboarded = false, privacyLoaded = false, policyEnabled = true),
        )
        assertNull(
            initialLockState(onboarded = null, privacyLoaded = true, policyEnabled = true),
        )
        assertNull(
            initialLockState(onboarded = true, privacyLoaded = false, policyEnabled = true),
        )
        assertEquals(
            true,
            initialLockState(onboarded = true, privacyLoaded = true, policyEnabled = true),
        )
        assertEquals(
            false,
            initialLockState(onboarded = true, privacyLoaded = true, policyEnabled = false),
        )
        val policy = AppLockPolicy(autoLockAfter = Duration.ofMinutes(1))
        val backgrounded = Instant.parse("2026-12-30T06:30:00Z")
        assertFalse(policy.shouldLock(backgrounded, backgrounded.plusSeconds(30)))
        assertTrue(policy.shouldLock(backgrounded, backgrounded.plusSeconds(61)))
        assertTrue(policy.shouldLock(null, backgrounded))
        assertFalse(AppLockPolicy.OFF.shouldLock(null, backgrounded))
        assertEquals(LockMethod.NONE, AppLockPolicy.OFF.method)
        assertEquals(
            LocalDate.of(2026, 12, 30), JourneyWorld.AS_OF,
        )
    }
}
