package com.homefolio.feeds

import io.airlift.compress.zstd.ZstdOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Bulk archive pipeline tests (synthetic fixtures only): release asset
 * selection, storage guard, streaming zstd extract of a small SQLite
 * fixture built in-test, corrupt/cancel keeping old data, disclosure
 * newest-month + fraction scale, equity-metadata fallback order, and
 * ISIN recognition before/after with backfill counts.
 */
class BulkArchivesTest {

    // ---------------------------------------------------------- fixtures

    /** JDBC reader over a fixture DB file (test twin of Android reader). */
    private class JdbcReader(file: File) : BulkDbReader {
        private val conn = DriverManager.getConnection(
            "jdbc:sqlite:${file.absolutePath}",
        )

        override fun tables(): Set<String> =
            query("SELECT name FROM sqlite_master WHERE type='table'")
                .mapNotNull { it["name"] }.toSet()

        override fun columns(table: String): Set<String> =
            query("PRAGMA table_info($table)").mapNotNull { it["name"] }.toSet()

        override fun query(
            sql: String,
            args: List<String>,
        ): Sequence<Map<String, String?>> = sequence {
            conn.prepareStatement(sql).use { stmt ->
                args.forEachIndexed { i, arg -> stmt.setString(i + 1, arg) }
                stmt.executeQuery().use { rs ->
                    val meta = rs.metaData
                    while (rs.next()) {
                        val row = HashMap<String, String?>()
                        for (i in 1..meta.columnCount) {
                            val value = rs.getObject(i)
                            row[meta.getColumnLabel(i)] = when (value) {
                                null -> null
                                is Double ->
                                    BigDecimal.valueOf(value).toPlainString()
                                is Float ->
                                    BigDecimal.valueOf(value.toDouble())
                                        .toPlainString()
                                else -> value.toString()
                            }
                        }
                        yield(row)
                    }
                }
            }
        }

        override fun close() = conn.close()
    }

    private fun fixtureDb(build: (java.sql.Connection) -> Unit): File {
        val file = Files.createTempFile("bulk-fixture", ".db").toFile()
        file.delete()
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
            .use { conn ->
                conn.autoCommit = false
                build(conn)
                conn.commit()
            }
        return file
    }

    private fun zstdBytes(file: File): ByteArray {
        val out = ByteArrayOutputStream()
        ZstdOutputStream(out).use { it.write(file.readBytes()) }
        return out.toByteArray()
    }

    private fun historicalFixture(): File = fixtureDb { conn ->
        conn.createStatement().use { st ->
            st.execute(
                "CREATE TABLE funds (scheme_code TEXT, date TEXT, nav REAL)",
            )
            st.execute(
                "INSERT INTO funds VALUES " +
                    "('122639','2020-01-01',50.5)," + // before cutoff
                    "('122639','2026-12-29',122.1)," +
                    "('122639','2026-12-30',123.4567)," + // AMFI already has
                    "('122639','2026-12-31',-1)," + // non-positive drops
                    "('999999','2026-12-30',1.5)", // not held
            )
        }
    }

    private fun portfolioFixture(): File = fixtureDb { conn ->
        conn.createStatement().use { st ->
            st.execute(
                "CREATE TABLE schemes (scheme_id TEXT, name TEXT, amc TEXT)",
            )
            st.execute(
                "CREATE TABLE scheme_isins (scheme_id TEXT, isin TEXT)",
            )
            st.execute(
                "CREATE TABLE scheme_amfi_codes " +
                    "(scheme_id TEXT, amfi_code TEXT)",
            )
            st.execute(
                "CREATE TABLE holdings (scheme_id TEXT, isin TEXT, " +
                    "name TEXT, pct_nav REAL, period TEXT, as_on TEXT, " +
                    "section TEXT, subsection TEXT, industry TEXT)",
            )
            st.execute(
                "INSERT INTO schemes VALUES " +
                    "('S1','Acme Flexicap Fund','Acme')," +
                    "('S2','Other Fund','Other')",
            )
            st.execute(
                "INSERT INTO scheme_isins VALUES ('S1','INF000A01001')",
            )
            st.execute(
                "INSERT INTO scheme_amfi_codes VALUES ('S1','122639')",
            )
            // Old month in percent, newest month as fractions of 1,
            // plus a future month that must never win.
            st.execute(
                "INSERT INTO holdings VALUES " +
                    "('S1','INE000A01001','Alpha Ltd',60.0,'2026-10'," +
                    "'2026-10-31','Equity','','Banks')," +
                    "('S1','INE000A01001','Alpha Ltd',0.6,'2026-11'," +
                    "'2026-11-30','Equity','','Banks')," +
                    "('S1','INE000B01002','Beta Ltd',0.35,'2026-11'," +
                    "'2026-11-30','Equity','','IT')," +
                    "('S1','','Cash',0.05,'2026-11','2026-11-30'," +
                    "'Cash','','')," +
                    "('S1','INE000A01001','Alpha Ltd',99.0,'2099-12'," +
                    "'2099-12-31','Equity','','Banks')," +
                    "('S2','INE000A01001','Alpha Ltd',10.0,'2026-11'," +
                    "'2026-11-30','Equity','','Banks')",
            )
        }
    }

    // ------------------------------------------------------------ release

    @Test
    fun `release asset selection is first db zst and refuses none`() {
        val json = """
            {"tag_name":"v2026.12.31","published_at":"2026-12-31T04:21:46Z",
             "assets":[
               {"name":"notes.txt","size":10,
                "browser_download_url":"https://github.com/x/notes.txt"},
               {"name":"funds.db.zst","size":384011766,
                "digest":"sha256:abc",
                "browser_download_url":"https://github.com/captn3m0/historical-mf-data/releases/download/v2026.12.31/funds.db.zst"},
               {"name":"other.db.zst","size":5,
                "browser_download_url":"https://github.com/x/other.db.zst"}]}
        """.trimIndent()
        val release = BulkArchives.parseRelease(
            BulkArchiveKind.HISTORICAL_MF, json,
        )
        assertEquals("funds.db.zst", release.asset.name)
        assertEquals(384011766L, release.asset.sizeBytes)
        assertEquals("v2026.12.31", release.tag)
        assertThrows<IllegalStateException> {
            BulkArchives.parseRelease(
                BulkArchiveKind.MF_PORTFOLIO,
                """{"tag_name":"v1","assets":[]}""",
            )
        }
        // Off-GitHub asset host is refused.
        assertThrows<IllegalArgumentException> {
            BulkArchives.parseRelease(
                BulkArchiveKind.HISTORICAL_MF,
                """{"assets":[{"name":"funds.db.zst","size":10,""" +
                    """"browser_download_url":"https://evil.example/f.db.zst"}]}""",
            )
        }
    }

    @Test
    fun `storage guard refuses before download and labels estimate`() {
        val size = 384_011_766L
        assertNull(
            BulkArchives.storageGuardError(
                size, BulkArchives.requiredFreeBytes(size),
            ),
        )
        val error = BulkArchives.storageGuardError(size, size)
        assertTrue(error!!.contains("Not enough free space"))
        assertTrue(error.contains("Nothing was downloaded"))
        assertEquals("366 MB", BulkArchives.formatBytes(size))
    }

    @Test
    fun `bulk sources are off by default after consent`() {
        val consent = FeedConsent(ConsentState.GRANTED, Instant.now())
        assertFalse(consent.canFetch(FeedSource.HISTORICAL_MF_BULK))
        assertFalse(consent.canFetch(FeedSource.MF_PORTFOLIO_BULK))
        assertFalse(consent.canFetch(FeedSource.EQUITY_METADATA))
    }

    // ---------------------------------------------------------- streaming

    @Test
    fun `streaming extract keeps only held scheme subset`() {
        val fixture = historicalFixture()
        val compressed = zstdBytes(fixture)
        val temp = Files.createTempFile("bulk-temp", ".db").toFile()
        try {
            val (compressedBytes, decompressedBytes) = streamDecompressToFile(
                input = ByteArrayInputStream(compressed),
                tempFile = temp,
                totalCompressedBytes = compressed.size.toLong(),
            )
            assertEquals(compressed.size.toLong(), compressedBytes)
            assertEquals(fixture.length(), decompressedBytes)
            val rows = ArrayList<BulkNavRow>()
            JdbcReader(temp).use { reader ->
                extractHistoricalNavs(
                    db = reader,
                    targets = mapOf("122639" to "inst-1"),
                    cutoffByKey = mapOf(
                        "inst-1" to LocalDate.of(2021, 12, 31),
                    ),
                    existingAmfiDates = setOf(
                        "inst-1" to LocalDate.of(2026, 12, 30),
                    ),
                ) { rows += it }
            }
            // Before-cutoff, AMFI-covered, negative and unheld rows drop.
            assertEquals(1, rows.size)
            assertEquals(LocalDate.of(2026, 12, 29), rows.single().date)
            assertEquals("122.1", rows.single().navText)
        } finally {
            temp.delete(); fixture.delete()
        }
    }

    @Test
    fun `corrupt archive and cancel throw and write nothing usable`() {
        val fixture = historicalFixture()
        val compressed = zstdBytes(fixture)
        val temp = Files.createTempFile("bulk-temp", ".db").toFile()
        try {
            // Truncated frame: corrupt, never a partial success.
            assertThrows<BulkCorruptException> {
                streamDecompressToFile(
                    input = ByteArrayInputStream(
                        compressed.copyOf(compressed.size / 2),
                    ),
                    tempFile = temp,
                    totalCompressedBytes = compressed.size.toLong(),
                )
            }
            // Digest mismatch: corrupt.
            assertThrows<BulkCorruptException> {
                streamDecompressToFile(
                    input = ByteArrayInputStream(compressed),
                    tempFile = temp,
                    totalCompressedBytes = compressed.size.toLong(),
                    expectedDigest = "sha256:" + "0".repeat(64),
                )
            }
            // Cancel: distinct exception, caller deletes temp + keeps old.
            assertThrows<BulkCancelledException> {
                streamDecompressToFile(
                    input = ByteArrayInputStream(compressed),
                    tempFile = temp,
                    totalCompressedBytes = compressed.size.toLong(),
                    isCancelled = { true },
                )
            }
            // Decompressed cap (Chavanni 4 GiB, shrunk here).
            assertThrows<BulkCorruptException> {
                streamDecompressToFile(
                    input = ByteArrayInputStream(compressed),
                    tempFile = temp,
                    totalCompressedBytes = compressed.size.toLong(),
                    maxDecompressedBytes = 100,
                )
            }
        } finally {
            temp.delete(); fixture.delete()
        }
    }

    @Test
    fun `unsupported archive schema refuses naming tables`() {
        val fixture = fixtureDb { conn ->
            conn.createStatement().use {
                it.execute("CREATE TABLE something (x TEXT)")
            }
        }
        try {
            JdbcReader(fixture).use { reader ->
                val error = assertThrows<BulkCorruptException> {
                    extractHistoricalNavs(
                        reader, mapOf("1" to "k"),
                        mapOf("k" to LocalDate.of(2020, 1, 1)),
                    ) {}
                }
                assertTrue(error.message!!.contains("something"))
            }
        } finally {
            fixture.delete()
        }
    }

    // --------------------------------------------------------- disclosures

    @Test
    fun `disclosure extract newest month fraction scale registry`() {
        val fixture = portfolioFixture()
        try {
            JdbcReader(fixture).use { reader ->
                val registry = readPortfolioRegistry(reader)
                assertEquals("S1", registry.isinToSchemeId["INF000A01001"])
                assertEquals("S1", registry.amfiToSchemeId["122639"])
                val candidates = MfPortfolioMatching.candidateSchemeIds(
                    held = listOf(
                        MfPortfolioMatching.HeldScheme(
                            instrumentKey = "inst-1",
                            isin = "INF000A01001",
                            amfiCode = null,
                            name = "Whatever Name",
                            amc = null,
                        ),
                    ),
                    external = registry.schemes,
                    isinMap = registry.isinToSchemeId,
                    amfiMap = registry.amfiToSchemeId,
                )
                assertEquals(listOf("S1"), candidates["inst-1"])
                val disclosures = extractDisclosures(
                    reader, candidates, LocalDate.of(2026, 12, 31),
                )
                val rows = disclosures.getValue("inst-1")
                assertEquals(3, rows.size)
                assertTrue(rows.all { it.month == "2026-11" })
                // Fractions scaled x100, quantised 4dp.
                assertEquals(
                    listOf("60.0000", "35.0000", "5.0000"),
                    rows.map { it.weightText },
                )
                assertEquals("Banks", rows.first().sector)
                // Sector votes from the whole holdings table.
                val votes = equitySectorVotes(
                    reader, listOf("INE000A01001", "INE000B01002"),
                )
                assertEquals("Banks", votes["INE000A01001"])
                assertEquals("IT", votes["INE000B01002"])
            }
        } finally {
            fixture.delete()
        }
    }

    // -------------------------------------------------- equity fallback

    private fun equityGateway(
        responses: Map<String, Pair<Int, String>>,
        asked: MutableList<String>,
    ): FeedGateway = FeedGateway(
        fetcher = { url ->
            asked += url
            val (status, body) = responses[url] ?: (404 to "not found")
            FetchResponse(status, body.toByteArray())
        },
        consent = {
            FeedConsent(
                ConsentState.GRANTED, Instant.now(),
                mapOf(FeedSource.EQUITY_METADATA to true),
            )
        },
        log = RequestLog(),
    )

    private val constituentCsv =
        "Company Name,Industry,Symbol,Series,ISIN Code\n" +
            "Alpha Ltd,Banks,ALPHA,EQ,INE000A01001\n"

    @Test
    fun `niftyindices fallback only after nse archive failure`() {
        val file = "ind_nifty100list.csv"
        val nse = Endpoints.equityMetadataCsv(file)
        val fallback = Endpoints.equityMetadataFallbackCsv(file)

        // NSE answers: fallback never asked.
        var asked = mutableListOf<String>()
        var rows = equityGateway(
            mapOf(nse to (200 to constituentCsv)), asked,
        ).equityMetadata(file)
        assertEquals(listOf(nse), asked)
        assertEquals("ALPHA", rows.single().symbol)

        // NSE 403: fallback asked second, same file.
        asked = mutableListOf()
        rows = equityGateway(
            mapOf(
                nse to (403 to "blocked"),
                fallback to (200 to constituentCsv),
            ),
            asked,
        ).equityMetadata(file)
        assertEquals(listOf(nse, fallback), asked)
        assertEquals("INE000A01001", rows.single().isin)

        // NSE 200 HTML challenge (no ISIN in first 300): falls through.
        asked = mutableListOf()
        rows = equityGateway(
            mapOf(
                nse to (200 to "<html>challenge</html>"),
                fallback to (200 to constituentCsv),
            ),
            asked,
        ).equityMetadata(file)
        assertEquals(listOf(nse, fallback), asked)

        // Both fail: honest throw naming the file.
        asked = mutableListOf()
        assertThrows<Exception> {
            equityGateway(emptyMap(), asked).equityMetadata(file)
        }
        assertEquals(listOf(nse, fallback), asked)
    }

    // ------------------------------------------------------- recognition

    private fun registryFixtures(): Map<String, List<IsinRegistryEntry>> =
        listOf(
            // MF scheme ISIN from the portfolio archive.
            IsinRegistryEntry(
                isin = "INF000A01001", kind = RegistryKind.MF_SCHEME,
                name = "Acme Flexicap Fund", amfiCode = "122639",
                source = RegistrySource.INDIA_MF_INFO,
            ),
            // Equity only in the BSE registry.
            IsinRegistryEntry(
                isin = "INE000B01002", kind = RegistryKind.EQUITY,
                name = "Beta Ltd", symbol = "BETA", exchange = "BSE",
                scripCode = "500002", source = RegistrySource.BSE_BHAVCOPY,
            ),
            // Equity only in index constituents (niftyindices fallback).
            IsinRegistryEntry(
                isin = "INE000C01003", kind = RegistryKind.EQUITY,
                name = "Gamma Ltd", symbol = "GAMMA", exchange = "NSE",
                sector = "IT", marketCap = "Large Cap",
                source = RegistrySource.EQUITY_METADATA,
            ),
            // Equity in NSE bhavcopy + constituents: symbol from NSE,
            // sector/cap filled from constituents (merge order).
            IsinRegistryEntry(
                isin = "INE000A01001", kind = RegistryKind.EQUITY,
                symbol = "ALPHA", exchange = "NSE", series = "EQ",
                source = RegistrySource.NSE_BHAVCOPY,
            ),
            IsinRegistryEntry(
                isin = "INE000A01001", kind = RegistryKind.EQUITY,
                name = "Alpha Ltd", symbol = "ALPHA", exchange = "NSE",
                sector = "Banks", marketCap = "Large Cap",
                source = RegistrySource.EQUITY_METADATA,
            ),
        ).groupBy { it.isin }

    @Test
    fun `recognition resolves mf bse-only nifty-only and unknown`() {
        val registry = registryFixtures()
        val mf = recognizeIsin("INF000A01001", registry["INF000A01001"]!!)
        assertEquals("122639", mf!!.amfiCode)
        assertEquals(RegistryKind.MF_SCHEME, mf.kind)
        val bse = recognizeIsin("INE000B01002", registry["INE000B01002"]!!)
        assertEquals("BETA", bse!!.symbol)
        assertEquals("BSE", bse.exchange)
        val nifty = recognizeIsin("INE000C01003", registry["INE000C01003"]!!)
        assertEquals("Large Cap", nifty!!.marketCap)
        val merged = recognizeIsin("INE000A01001", registry["INE000A01001"]!!)
        assertEquals("ALPHA", merged!!.symbol)
        assertEquals("Banks", merged.sector)
        assertEquals(RegistrySource.NSE_BHAVCOPY, merged.source)
        // Truly unknown: stays unknown.
        assertNull(recognizeIsin("INE999Z01009", emptyList()))
        assertNull(recognizeIsin("not-an-isin", emptyList()))
    }

    @Test
    fun `backfill clears needs-review counts and failure leaves it`() {
        // Persisted form of unknown-ISIN imports: placeholder name,
        // OTHER class, no codes. Plus one already-recognised holding.
        val identities = listOf(
            InstrumentIdentity(
                key = "mf", isin = "INF000A01001",
                name = "INF000A01001", assetClass = "OTHER",
            ),
            InstrumentIdentity(
                key = "bse", isin = "INE000B01002",
                name = "Unknown instrument", assetClass = "OTHER",
            ),
            InstrumentIdentity(
                key = "nifty", isin = "INE000C01003",
                name = "INE000C01003", assetClass = "OTHER",
            ),
            InstrumentIdentity(
                key = "unknown", isin = "INE999Z01009",
                name = "INE999Z01009", assetClass = "OTHER",
            ),
            InstrumentIdentity(
                key = "known", isin = "INE000A01001",
                name = "Alpha Ltd", assetClass = "EQUITY",
                symbol = "ALPHA", sector = "Banks",
                marketCap = "Large Cap",
            ),
        )
        // Before sync: empty registry, nothing recognised, no backfill.
        val before = reRecognize(identities, emptyMap())
        assertEquals(5, before.considered)
        assertEquals(1, before.recognizedBefore)
        assertEquals(1, before.recognizedAfter)
        assertTrue(before.backfills.isEmpty())

        // After sync: 3 of 4 unknowns heal, truly unknown remains.
        val after = reRecognize(identities, registryFixtures())
        assertEquals(1, after.recognizedBefore)
        assertEquals(4, after.recognizedAfter)
        assertEquals(1, after.stillUnknown)
        assertEquals(3, after.backfills.size)
        val mfBackfill = after.backfills.single { it.key == "mf" }
        assertEquals("Acme Flexicap Fund", mfBackfill.name)
        assertEquals("MUTUAL_FUND", mfBackfill.assetClass)
        assertEquals("122639", mfBackfill.schemeCode)
        val bseBackfill = after.backfills.single { it.key == "bse" }
        assertEquals("BETA", bseBackfill.symbol)
        assertEquals("BSE", bseBackfill.symbolExchange)
        assertEquals("EQUITY", bseBackfill.assetClass)
    }

    @Test
    fun `sync state codec roundtrip and staleness`() {
        val now = Instant.parse("2026-12-31T00:00:00Z")
        val state = BulkSyncState(
            kind = BulkArchiveKind.MF_PORTFOLIO,
            tag = "v2026.12.26",
            assetBytes = 245_817_056,
            syncedAt = now,
            rowsKept = 1234,
            lastAttemptAt = now,
            lastError = "boom | with pipe",
        )
        val decoded = BulkSyncState.decode(
            BulkArchiveKind.MF_PORTFOLIO, state.encode(),
        )
        assertEquals(state, decoded)
        assertFalse(state.isStale(now))
        assertTrue(
            state.isStale(now.plusSeconds(41L * 24 * 3600)),
        )
        assertTrue(BulkSyncState(BulkArchiveKind.HISTORICAL_MF).isStale(now))
        assertEquals(
            BulkSyncState(BulkArchiveKind.HISTORICAL_MF),
            BulkSyncState.decode(BulkArchiveKind.HISTORICAL_MF, "garbage"),
        )
    }

    @Test
    fun `compressed size beyond approved plus tolerance aborts`() {
        // Incompressible payload so the wire size really exceeds
        // the approved size + 64 KiB tolerance.
        val raw = ByteArray(300_000)
        java.util.Random(42).nextBytes(raw)
        val out = ByteArrayOutputStream()
        ZstdOutputStream(out).use { it.write(raw) }
        val compressed = out.toByteArray()
        assertTrue(
            compressed.size >
                BulkArchives.compressedSizeCap(1L),
        )
        val temp = Files.createTempFile("bulk-cap", ".db").toFile()
        try {
            assertThrows<BulkCorruptException> {
                streamDecompressToFile(
                    ByteArrayInputStream(compressed),
                    temp,
                    totalCompressedBytes = 1L,
                )
            }
            // Same bytes with the honest approved size succeed.
            val (wire, plain) = streamDecompressToFile(
                ByteArrayInputStream(compressed),
                temp,
                totalCompressedBytes = compressed.size.toLong(),
            )
            assertEquals(compressed.size.toLong(), wire)
            assertEquals(raw.size.toLong(), plain)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun `blank sector cap alone does not need recognition`() {
        val recognised = InstrumentIdentity(
            key = "k1",
            isin = "INE002A01018",
            name = "Reliance Industries",
            assetClass = "EQUITY",
            symbol = "RELIANCE",
            sector = null,
            marketCap = null,
        )
        assertFalse(needsRecognition(recognised))
        assertTrue(
            needsRecognition(
                recognised.copy(name = "INE002A01018", symbol = null),
            ),
        )
    }

    @Test
    fun `registry and sector vote reads honour cancellation`() {
        val db = portfolioFixture()
        try {
            assertThrows<BulkCancelledException> {
                readPortfolioRegistry(JdbcReader(db)) { true }
            }
            assertThrows<BulkCancelledException> {
                equitySectorVotes(
                    JdbcReader(db), setOf("INE002A01018"),
                ) { true }
            }
        } finally {
            db.delete()
        }
    }
}
