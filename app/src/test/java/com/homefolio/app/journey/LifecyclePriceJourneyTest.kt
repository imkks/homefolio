package com.homefolio.app.journey

import androidx.sqlite.db.SupportSQLiteDatabase
import com.homefolio.app.data.feeds.PriceRefresher
import com.homefolio.app.data.feeds.isAnyHeldPriceStaleForAppOpen
import com.homefolio.app.data.feeds.isPriceStaleForAppOpen
import com.homefolio.app.feature.datahealth.DataHealth
import com.homefolio.app.feature.datahealth.DataHealthKind
import com.homefolio.app.ui.state.ImportPhase
import com.homefolio.app.ui.state.ImportUiState
import com.homefolio.database.ALL_MIGRATIONS
import com.homefolio.database.PriceEntity
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.FetchResponse
import com.homefolio.feeds.Fetcher
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.RequestOutcome
import com.homefolio.ledger.PriceQuote
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Upgrade/migration, rotation/process-death and price
 * consent/offline/stale/partial journeys. Synthetic only; the
 * network is a fake fetcher, Room migration DDL runs against a
 * recording fake (real SQLite/Room open is device-only here).
 */
class LifecyclePriceJourneyTest {

    private val now: Instant = Instant.parse("2026-12-30T10:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 12, 30) // Wednesday

    @Test
    fun `upgrade migration chain is contiguous additive and non destructive`() {
        // Current schema version is 7 (DB v7 bulk tables:
        // mf_portfolio_holdings, isin_registry, instrument
        // sector/market_cap; schema JSON asserted below;
        // referencing the RoomDatabase class would load Android
        // stubs on the JVM).
        val currentVersion = 7
        assertEquals(
            (1 until currentVersion).toList(),
            ALL_MIGRATIONS.map { it.startVersion },
        )
        assertEquals(
            (2..currentVersion).toList(),
            ALL_MIGRATIONS.map { it.endVersion },
        )
        // Run the whole v1 -> current chain: additive DDL only,
        // no DROP/DELETE/UPDATE can lose the user's only copy.
        val executed = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL") executed += args[0] as String
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        ALL_MIGRATIONS.forEach { it.migrate(db) }
        assertTrue(executed.isNotEmpty())
        assertTrue(
            executed.all {
                it.startsWith("ALTER TABLE") ||
                    it.startsWith("CREATE TABLE") ||
                    it.startsWith("CREATE INDEX")
            },
            executed.toString(),
        )
        val factory = journeySource(
            "../core/database/src/main/kotlin/com/homefolio/database/DatabaseFactory.kt",
        )
        assertTrue("addMigrations(*ALL_MIGRATIONS)" in factory)
        // Code only: the factory documents the ban in a comment
        // ("// FORBIDDEN: .fallbackToDestructiveMigration(...)").
        val factoryCode = factory.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertFalse(".fallbackToDestructiveMigration(" in factoryCode)
        val schema = journeySource(
            "core/database/schemas/com.homefolio.database.HomefolioDatabase/7.json",
        )
        assertTrue("\"version\": 7" in schema)
    }

    @Test
    fun `rotation and process death keep a user exit`() {
        // Process death mid-review: route restores, preview does
        // not. State is honestly empty (Add 0, nothing blocking)
        // and the screen offers Back to Inbox instead of a
        // fabricated review.
        val restored = ImportUiState()
        assertEquals(ImportPhase.IDLE, restored.phase)
        assertEquals(null, restored.preview)
        assertEquals(0, restored.commitCount)
        assertEquals(0, restored.blockingReviewCount)
        assertTrue(restored.blockers.isEmpty())

        val main = journeySource("src/main/java/com/homefolio/app/MainActivity.kt")
        assertTrue("rememberSaveable(stateSaver = RouteSaver)" in main)
        assertTrue("\"import-review\"" in main)
        assertTrue("savedInstanceState == null" in main)
        val review = journeySource(
            "src/main/java/com/homefolio/app/feature/importreview/ImportReviewScreen.kt",
        )
        assertTrue("Nothing to review yet" in review)
        assertTrue("Back to Inbox" in review)
        // Queued files keep read grants across the wait; the
        // holder (ViewModel) survives rotation with queue intact.
        val holder = journeySource(
            "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt",
        )
        assertTrue("takePersistableUriPermission" in holder)
        assertTrue("releaseQueueGrants" in holder)
        // Onboarding/lock state is persisted, not in-memory only.
        assertTrue("preferences.prefs" in holder)
    }

    private fun refresher(
        fetcher: Fetcher,
        written: MutableList<PriceEntity>,
        logged: MutableList<RequestLogEntry>,
    ) = PriceRefresher(
        fetcher = fetcher,
        writePrices = { written += it },
        recordLog = { logged += it },
        clock = { now },
        todayIst = { today },
    )

    private val amfiBody = """
        Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date

        Open Ended Schemes(Equity Scheme - Flexi Cap Fund)

        Parag Parikh Mutual Fund
        120503;INF204K01UN5;-;Parag Parikh Flexi Cap Fund;Direct Plan;Growth Option;420.0000;30-Dec-2026
    """.trimIndent()

    private fun bhavZip(): ByteArray {
        val csv = "TradDt,TckrSymb,SctySrs,OpnPric,HghPric,LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN\n" +
            "2026-12-30,RELIANCE,EQ,2550,2620,2540,2600.00,2550,100000,INE002A01018\n" +
            "2026-12-30,HDFCBANK,EQ,1650,1720,1640,1700.00,1650,90000,INE040A01034\n"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("BhavCopy.csv"))
            zip.write(csv.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun `price consent offline stale and partial journeys`() = runBlocking {
        val world = JourneyWorld()
        world.seedSynthetic()
        val instruments = world.data.instruments
        assertEquals(3, instruments.size)

        // No consent: zero network, blocked honestly, unpriced.
        var calls = 0
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val blocked = refresher(
            Fetcher { calls++; FetchResponse(200, ByteArray(0)) },
            written, logged,
        ).refresh(instruments, FeedConsent())
        assertEquals(0, calls)
        assertTrue(written.isEmpty())
        assertTrue(blocked.blockedNoConsent)
        assertTrue(logged.all { it.outcome == RequestOutcome.BLOCKED_NO_CONSENT })
        assertEquals(null, world.snapshot().netWorth)

        // Consent granted but every source switched off: still
        // zero network, reported as feeds-off, not failure.
        val feedsOff = refresher(
            Fetcher { calls++; FetchResponse(200, ByteArray(0)) },
            written, logged,
        ).refresh(
            instruments,
            FeedConsent().grant(now).copy(
                toggles = FeedSource.entries.associateWith { false },
            ),
        )
        assertEquals(0, calls)
        assertTrue(feedsOff.feedsOff, feedsOff.message)

        // Offline after consent: failures named, old prices kept.
        world.applyStatementPrices()
        val netWorthBefore = world.snapshot().netWorth
        val offlineWritten = mutableListOf<PriceEntity>()
        val offline = refresher(
            Fetcher { throw java.io.IOException("offline") },
            offlineWritten, mutableListOf(),
        ).refresh(instruments, FeedConsent().grant(now))
        assertTrue(offlineWritten.isEmpty())
        assertTrue(offline.sourcesFailed.isNotEmpty(), offline.message)
        assertEquals(netWorthBefore, world.snapshot().netWorth)

        // Partial: AMFI prices the fund, equity sources fail;
        // the fund price lands and the rest stay honestly stale.
        val partialWritten = mutableListOf<PriceEntity>()
        val partial = refresher(
            Fetcher { url ->
                when {
                    url.contains("amfiindia") ->
                        FetchResponse(200, amfiBody.toByteArray())
                    else -> FetchResponse(500, ByteArray(0))
                }
            },
            partialWritten, mutableListOf(),
        ).refresh(instruments, FeedConsent().grant(now))
        assertEquals(1, partial.updatedInstruments, partial.message)
        assertTrue(partial.sourcesFailed.isNotEmpty())
        assertTrue(partialWritten.isNotEmpty())
        assertTrue(
            partialWritten.all {
                world.data.instrumentsById[it.instrumentId]?.isin == "INF204K01UN5"
            },
            partialWritten.toString(),
        )
        assertEquals(
            0, BigDecimal("420").compareTo(partialWritten.first().price),
        )

        // Full pass prices everything from bulk files.
        val fullWritten = mutableListOf<PriceEntity>()
        val full = refresher(
            Fetcher { url ->
                when {
                    url.contains("amfiindia") ->
                        FetchResponse(200, amfiBody.toByteArray())
                    url.contains("nsearchives") ->
                        FetchResponse(200, bhavZip())
                    else -> FetchResponse(500, ByteArray(0))
                }
            },
            fullWritten, mutableListOf(),
        ).refresh(instruments, FeedConsent().grant(now))
        assertEquals(3, full.updatedInstruments, full.message)

        // Stale: Friday close is fresh Monday, stale Tuesday;
        // any held stale/unpriced instrument triggers app-open.
        val friday = LocalDate.of(2026, 12, 25)
        assertFalse(isPriceStaleForAppOpen(friday, LocalDate.of(2026, 12, 28)))
        assertTrue(isPriceStaleForAppOpen(friday, LocalDate.of(2026, 12, 29)))
        assertTrue(isPriceStaleForAppOpen(null, today))
        assertFalse(isPriceStaleForAppOpen(today, today))
        assertTrue(isAnyHeldPriceStaleForAppOpen(listOf(today, null), today))
        assertFalse(isAnyHeldPriceStaleForAppOpen(listOf(today, today), today))
        assertFalse(isAnyHeldPriceStaleForAppOpen(emptyList(), today))

        // Health surfaces the stale price with its date.
        val staleData = world.data.copy(
            prices = world.data.prices.mapValues { (id, quote) ->
                PriceQuote(id, quote.pricePerUnit, asOfDate = friday)
            },
        )
        val health = DataHealth.compute(staleData, asOf = today, today = today)
        assertTrue(
            health.countOf(DataHealthKind.STALE_PRICE) > 0,
            health.groups.map { it.kind }.toString(),
        )
    }
}
