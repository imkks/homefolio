package com.homefolio.app.data.feeds

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import androidx.room.withTransaction
import com.homefolio.database.FeedSourceToggleEntity
import com.homefolio.database.FeedStateEntity
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.IsinRegistryEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.MfPortfolioHoldingEntity
import com.homefolio.database.PriceEntity
import com.homefolio.database.RequestLogEntity
import com.homefolio.feeds.BulkArchiveKind
import com.homefolio.feeds.BulkArchives
import com.homefolio.feeds.BulkCancelledException
import com.homefolio.feeds.BulkDbReader
import com.homefolio.feeds.BulkProgress
import com.homefolio.feeds.BulkRelease
import com.homefolio.feeds.BulkSyncState
import com.homefolio.app.data.chavannicopy.ChavanniJson
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.EquityMetadataFeed
import com.homefolio.feeds.EquityMetadata
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedGateway
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.HistoricalMf
import com.homefolio.feeds.InstrumentIdentity
import com.homefolio.feeds.IsinRegistryEntry
import com.homefolio.feeds.MfDisclosureRow
import com.homefolio.feeds.MfPortfolioMatching
import com.homefolio.feeds.RateLimitPolicy
import com.homefolio.feeds.RecognitionReport
import com.homefolio.feeds.RegistryKind
import com.homefolio.feeds.RegistrySource
import com.homefolio.feeds.RequestLog
import com.homefolio.feeds.RequestOutcome
import com.homefolio.feeds.RequestPurpose
import com.homefolio.feeds.equitySectorVotes
import com.homefolio.feeds.extractDisclosures
import com.homefolio.feeds.extractHistoricalNavs
import com.homefolio.feeds.mergeRegistryEntries
import com.homefolio.feeds.readPortfolioRegistry
import com.homefolio.feeds.reRecognize
import com.homefolio.feeds.streamDecompressToFile
import com.homefolio.feeds.validIsin
import com.homefolio.model.AssetClass
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Bulk archive sync (captn3m0 historical NAVs + MF disclosures, plus
 * equity-metadata constituents): the app-layer pipeline around
 * core:feeds BulkArchives.
 *
 * Invariants:
 * - Nothing downloads before overall feed consent is GRANTED, and each
 *   bulk source is default-off: the explicit download tap (size shown)
 *   is the opt-in that switches that source on.
 * - Wi-Fi-only is on unless the user switches it off; on a metered
 *   connection the sync refuses honestly instead of spending data.
 * - The archive streams download -> zstd -> cacheDir temp file, never
 *   whole in RAM; the temp file (and SQLite sidecars) is deleted in a
 *   finally. Only held schemes' rows are kept, in one Room transaction:
 *   failure/corrupt/cancel leaves saved data exactly as it was.
 * - Every request is request-logged (NONE_BULK: nothing about the user
 *   is sent — the same archive for everyone).
 * - After a successful sync, stored instruments are re-recognised from
 *   the local ISIN registry: unknown-ISIN imports heal without
 *   re-import; truly unknown ISINs stay needs-review.
 */

class BulkBlockedException(message: String) : IOException(message)

/**
 * Shared with PriceRefreshRunner: recognition/registry writes from
 * a bulk sync and a price-refresh pass must never interleave
 * (lost registry merges, instrument backfills racing). Bulk
 * downloads themselves do not hold it — only the recognition
 * pass does — so a long download never blocks price refresh.
 */
object FeedRecognitionLock {
    val mutex = Mutex()
}

/** Wi-Fi gate shared by every bulk entry point. Null = allowed. */
internal fun bulkWifiBlock(
    wifiOnly: Boolean,
    isUnmetered: Boolean,
): String? = if (wifiOnly && !isUnmetered) {
    "Wi-Fi only is on and this connection is metered, so " +
        "nothing was downloaded. Connect to Wi-Fi or switch " +
        "Wi-Fi only off."
} else {
    null
}

/**
 * Per-source gate. An explicit off (the Bulk downloads switch)
 * blocks everything, even a download tap, until switched back
 * on. Never-opted-in (no toggle row, default off) blocks unless
 * this call is the explicit opt-in tap with the size shown.
 * Null = allowed; [needsOptInWrite] tells the caller to persist
 * the opt-in before fetching.
 */
internal data class BulkSourceGate(
    val blockMessage: String?,
    val needsOptInWrite: Boolean,
)

internal fun bulkSourceGate(
    consent: FeedConsent,
    source: FeedSource,
    explicitOptIn: Boolean,
    displayName: String,
): BulkSourceGate {
    val explicit = consent.toggles[source]
    return when {
        explicit == false -> BulkSourceGate(
            "$displayName is switched off in Bulk downloads. " +
                "Switch it on there to download.",
            needsOptInWrite = false,
        )
        explicit == true -> BulkSourceGate(null, false)
        explicitOptIn -> BulkSourceGate(null, needsOptInWrite = true)
        else -> BulkSourceGate(
            "$displayName download is off. Switch it on to " +
                "download the bulk archive.",
            needsOptInWrite = false,
        )
    }
}

data class BulkSyncResult(
    val kind: BulkArchiveKind,
    val tag: String?,
    val downloadedBytes: Long,
    val rowsKept: Long,
    val recognition: RecognitionReport?,
    val message: String,
)

/** Streaming transport; tests inject a fake, production is HTTPS. */
interface BulkTransport {
    /** Small JSON GET (release check). Returns status to body text. */
    fun getText(url: String): Pair<Int, String>

    /** Open a streaming GET; caller closes [BulkHttpStream.input]. */
    fun openStream(url: String): BulkHttpStream
}

data class BulkHttpStream(
    val status: Int,
    val contentLength: Long,
    val input: InputStream,
    val finalHost: String?,
)

/**
 * HTTPS transport pinned to GitHub hosts. Redirects are followed
 * manually and only within [BulkArchives.ALLOWED_HOSTS] (github.com
 * release downloads redirect to GitHub's asset hosts; anything else is
 * refused before a byte is read).
 */
class HttpBulkTransport : BulkTransport {
    override fun getText(url: String): Pair<Int, String> {
        val stream = openStream(url)
        val body = stream.input.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                require(total <= 5 * 1024 * 1024) { "Release response too large" }
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8)
        }
        return stream.status to body
    }

    override fun openStream(url: String): BulkHttpStream {
        var current = URL(url)
        var redirects = 0
        while (true) {
            require(current.protocol == "https" &&
                current.host.lowercase(Locale.ROOT) in BulkArchives.ALLOWED_HOSTS) {
                "Bulk download host ${current.host} is not a GitHub host"
            }
            val connection = current.openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty(
                "User-Agent", "Homefolio/0.1 (offline-first portfolio ledger)",
            )
            connection.setRequestProperty(
                "Accept",
                if (current.host == "api.github.com") {
                    "application/vnd.github+json"
                } else {
                    "application/octet-stream"
                },
            )
            val status = connection.responseCode
            if (status in REDIRECTS) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                val target = runCatching { URL(current, location) }.getOrNull()
                    ?: throw IOException("Bulk download redirect was unreadable")
                require(target.protocol == "https" &&
                    target.host.lowercase(Locale.ROOT) in BulkArchives.ALLOWED_HOSTS) {
                    "Bulk download redirect to ${target.host} was blocked"
                }
                if (++redirects > 5) {
                    throw IOException("Bulk download redirected too many times")
                }
                current = target
                continue
            }
            val input = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
                    ?: java.io.ByteArrayInputStream(ByteArray(0))
            }
            return BulkHttpStream(
                status = status,
                contentLength = connection.contentLengthLong,
                input = input,
                finalHost = current.host.lowercase(Locale.ROOT),
            )
        }
    }

    private companion object {
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

/**
 * Android SQLite reader over the unpacked temp archive (read-only).
 * REAL values render as shortest decimal text (BigDecimal.valueOf),
 * mirroring Python `str(row[...])` in Chavanni's Decimal conversion.
 */
class AndroidBulkDbReader(file: File) : BulkDbReader {
    private val db: SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.absolutePath, null, SQLiteDatabase.OPEN_READONLY,
    )

    override fun tables(): Set<String> =
        query("SELECT name FROM sqlite_master WHERE type='table'")
            .mapNotNull { it["name"] }.toSet()

    override fun columns(table: String): Set<String> {
        require(table.all { it.isLetterOrDigit() || it == '_' }) {
            "Bad table name: $table"
        }
        return query("PRAGMA table_info($table)")
            .mapNotNull { it["name"] }.toSet()
    }

    override fun query(
        sql: String,
        args: List<String>,
    ): Sequence<Map<String, String?>> = sequence {
        db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val names = cursor.columnNames.toList()
            while (cursor.moveToNext()) {
                val row = HashMap<String, String?>()
                for ((index, name) in names.withIndex()) {
                    row[name] = when (cursor.getType(index)) {
                        android.database.Cursor.FIELD_TYPE_NULL -> null
                        android.database.Cursor.FIELD_TYPE_INTEGER ->
                            cursor.getLong(index).toString()
                        android.database.Cursor.FIELD_TYPE_FLOAT ->
                            BigDecimal.valueOf(cursor.getDouble(index))
                                .toPlainString()
                        else -> cursor.getString(index)
                    }
                }
                yield(row)
            }
        }
    }

    override fun close() = db.close()
}

/** True on Wi-Fi / unmetered; false on metered mobile data. */
fun isUnmeteredConnection(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
        ?: return false
    val network = manager.activeNetwork ?: return false
    val caps = manager.getNetworkCapabilities(network) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

internal const val NO_HISTORICAL_TARGETS_MESSAGE: String =
    "No held mutual fund or ETF with a scheme code yet, so there " +
        "is nothing to extract. Import a statement first, or sync " +
        "fund disclosures to learn scheme codes."

internal data class HistoricalTargets(
    /** AMFI scheme code -> instrument key. */
    val targets: Map<String, String>,
    val cutoffByKey: Map<String, LocalDate>,
    val keyToInstrument: Map<String, UUID>,
)

/**
 * Extractable held schemes for the historical archive (Chavanni
 * historical_mf.py: kind IN ('mf', 'etf') — equity ETFs included,
 * not just mutual funds). Duplicate scheme codes: last instrument
 * wins, as the oracle's dict assignment does. Pure, so the
 * pre-download check and the extraction share one definition.
 */
internal fun historicalTargets(
    instruments: List<InstrumentEntity>,
    events: List<LedgerEventEntity>,
    registryByIsin: Map<String, IsinRegistryEntity>,
    today: LocalDate,
): HistoricalTargets {
    val matterIds = events.map { it.instrumentId }.toSet()
    val firstTrade = events.mapNotNull { event ->
        event.businessDate?.let { event.instrumentId to it }
    }.groupBy({ it.first }, { it.second })
        .mapValues { (_, dates) -> dates.min() }
    val targets = LinkedHashMap<String, String>()
    val cutoffByKey = HashMap<String, LocalDate>()
    val keyToInstrument = HashMap<String, UUID>()
    for (instrument in instruments) {
        if (instrument.id !in matterIds) continue
        val isin = instrument.isin?.uppercase(Locale.ROOT)
        val isFundOrEtf =
            instrument.assetClass == AssetClass.MUTUAL_FUND ||
                (instrument.assetClass == AssetClass.EQUITY && (
                    isin?.startsWith("INF") == true ||
                        instrument.name.contains("ETF", ignoreCase = true)
                    )) ||
                (instrument.assetClass == AssetClass.OTHER &&
                    isin?.startsWith("INF") == true)
        if (!isFundOrEtf) continue
        val code = instrument.schemeCode?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: isin?.let { registryByIsin[it]?.amfiCode }
            ?: continue
        if (!code.all { it.isDigit() }) continue
        val key = instrument.id.toString()
        // Duplicate scheme code: last wins (oracle dict order);
        // drop the displaced instrument's cutoff/key so its NAVs
        // are not extracted under the winner's code.
        val displaced = targets.put(code, key)
        if (displaced != null && displaced != key &&
            displaced !in targets.values
        ) {
            cutoffByKey.remove(displaced)
            keyToInstrument.remove(displaced)
        }
        keyToInstrument[key] = instrument.id
        cutoffByKey[key] = HistoricalMf.historyCutoff(
            today, firstTrade[instrument.id],
        )
    }
    return HistoricalTargets(targets, cutoffByKey, keyToInstrument)
}

class BulkSyncRunner(
    private val db: HomefolioDatabase,
    private val cacheDir: File,
    private val transport: BulkTransport = HttpBulkTransport(),
    private val isUnmetered: () -> Boolean = { true },
    private val freeBytes: () -> Long = {
        StatFs(cacheDir.absolutePath).availableBytes
    },
    private val clock: () -> Instant = Instant::now,
    private val todayIst: () -> LocalDate = {
        LocalDate.now(ZoneId.of("Asia/Kolkata"))
    },
) {
    private val mutex = Mutex()

    /**
     * Release check only (small JSON). Honours Wi-Fi-only and an
     * explicit per-source off exactly like the download itself:
     * checking a size must not spend metered data the user told
     * bulk downloads never to spend. Never-opted-in may check —
     * the size is what the opt-in decision is made on.
     */
    suspend fun checkRelease(
        kind: BulkArchiveKind,
        wifiOnly: Boolean,
    ): BulkRelease =
        withContext(Dispatchers.IO) {
            val consent = PriceRefreshRunner.readConsent(db)
            if (consent.state != ConsentState.GRANTED) {
                throw BulkBlockedException(
                    "Price feeds are off. Allow them in Privacy centre first — " +
                        "bulk files send nothing about you.",
                )
            }
            if (consent.toggles[kind.source] == false) {
                throw BulkBlockedException(
                    "${kind.displayName} is switched off in Bulk " +
                        "downloads. Switch it on there first.",
                )
            }
            bulkWifiBlock(wifiOnly, isUnmetered())?.let {
                throw BulkBlockedException(it)
            }
            fetchRelease(kind)
        }

    private suspend fun fetchRelease(kind: BulkArchiveKind): BulkRelease {
        val started = clock()
        try {
            val (status, body) = transport.getText(kind.releaseApiUrl)
            logRequest(
                kind.source, started, body.length.toLong(),
                if (status in 200..299) RequestOutcome.SUCCESS
                else RequestOutcome.HTTP_ERROR,
                status, "api.github.com",
            )
            if (status !in 200..299) {
                throw IOException(
                    "GitHub release check returned HTTP $status; kept saved data.",
                )
            }
            return BulkArchives.parseRelease(kind, body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is IOException && e.message?.contains("HTTP") == true) throw e
            logRequest(
                kind.source, started, 0, RequestOutcome.NETWORK_ERROR,
                null, "api.github.com",
            )
            throw e
        }
    }

    /**
     * Download + extract + save one archive. [explicitOptIn] is the
     * user's download tap with the size shown: it switches the source
     * on (persisted) before anything is fetched.
     */
    suspend fun sync(
        kind: BulkArchiveKind,
        wifiOnly: Boolean,
        explicitOptIn: Boolean,
        onProgress: (BulkProgress) -> Unit = {},
    ): BulkSyncResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val consent = PriceRefreshRunner.readConsent(db)
            if (consent.state != ConsentState.GRANTED) {
                throw BulkBlockedException(
                    "Price feeds are off. Allow them in Privacy centre first — " +
                        "bulk files send nothing about you.",
                )
            }
            val gate = bulkSourceGate(
                consent, kind.source, explicitOptIn, kind.displayName,
            )
            gate.blockMessage?.let { throw BulkBlockedException(it) }
            if (gate.needsOptInWrite) {
                db.settingsDao().upsertFeedToggle(
                    FeedSourceToggleEntity(kind.source.name, true, clock()),
                )
            }
            bulkWifiBlock(wifiOnly, isUnmetered())?.let {
                throw BulkBlockedException(it)
            }
            if (kind == BulkArchiveKind.HISTORICAL_MF) {
                // Chavanni historical_mf.py checks extractable
                // held schemes BEFORE downloading: never spend
                // hundreds of MB to discover there is nothing
                // to extract.
                val targets = historicalTargets(
                    instruments = db.instrumentDao()
                        .observeAllSnapshot(),
                    events = db.ledgerEventDao().getAll(),
                    registryByIsin = db.bulkDao().getAllRegistry()
                        .associateBy {
                            it.isin.uppercase(Locale.ROOT)
                        },
                    today = todayIst(),
                )
                if (targets.targets.isEmpty()) {
                    throw BulkBlockedException(
                        NO_HISTORICAL_TARGETS_MESSAGE,
                    )
                }
            }
            onProgress(BulkProgress.CheckingRelease)
            val release = fetchRelease(kind)
            BulkArchives.storageGuardError(release.asset.sizeBytes, freeBytes())
                ?.let { throw BulkBlockedException(it) }

            val tempFile = File(cacheDir, "bulk-${kind.name.lowercase()}.db.tmp")
            val started = clock()
            var downloaded = 0L
            try {
                val stream = transport.openStream(release.asset.downloadUrl)
                if (stream.status !in 200..299) {
                    stream.input.close()
                    logRequest(
                        kind.source, started, 0, RequestOutcome.HTTP_ERROR,
                        stream.status, stream.finalHost,
                    )
                    throw IOException(
                        "Archive download returned HTTP ${stream.status}; " +
                            "kept saved data.",
                    )
                }
                val ctx = coroutineContext
                val (compressed, _) = stream.input.use { input ->
                    streamDecompressToFile(
                        input = input,
                        tempFile = tempFile,
                        totalCompressedBytes = release.asset.sizeBytes,
                        expectedDigest = release.asset.digest,
                        isCancelled = { !ctx.isActive },
                        onProgress = onProgress,
                    )
                }
                downloaded = compressed
                onProgress(BulkProgress.Extracting(0))
                val rowsKept = when (kind) {
                    BulkArchiveKind.HISTORICAL_MF ->
                        saveHistorical(tempFile, onProgress)
                    BulkArchiveKind.MF_PORTFOLIO ->
                        savePortfolio(tempFile, onProgress)
                }
                onProgress(BulkProgress.Saving)
                // Freshness is recorded BEFORE recognition: the
                // archive rows are already saved, so a cancel or
                // failure in recognition must not leave the sync
                // looking never-run (or, via recordFailure,
                // failed) when its data landed.
                val now = clock()
                recordState(
                    BulkSyncState(
                        kind = kind,
                        tag = release.tag,
                        assetBytes = release.asset.sizeBytes,
                        syncedAt = now,
                        rowsKept = rowsKept,
                        lastAttemptAt = now,
                    ),
                )
                var recognitionNote = ""
                val recognition = try {
                    recognitionBackfill(db, clock())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    recognitionNote = " Saved, but recognising " +
                        "holdings from the registry did not finish."
                    null
                }
                logRequest(
                    kind.source, started, downloaded, RequestOutcome.SUCCESS,
                    stream.status, stream.finalHost,
                )
                BulkSyncResult(
                    kind = kind,
                    tag = release.tag,
                    downloadedBytes = downloaded,
                    rowsKept = rowsKept,
                    recognition = recognition,
                    message = when (kind) {
                        BulkArchiveKind.HISTORICAL_MF ->
                            "Historical NAVs saved for your schemes " +
                                "($rowsKept prices). The archive was deleted."
                        BulkArchiveKind.MF_PORTFOLIO ->
                            "Fund disclosures saved for your schemes " +
                                "($rowsKept rows). The archive was deleted."
                    } + recognitionNote,
                )
            } catch (e: CancellationException) {
                recordFailure(kind, "Cancelled; anything already saved was kept.")
                throw e
            } catch (e: BulkCancelledException) {
                recordFailure(kind, "Cancelled; anything already saved was kept.")
                throw CancellationException("Bulk download cancelled")
            } catch (e: Exception) {
                recordFailure(kind, e.message ?: "Sync failed; kept saved data.")
                if (downloaded == 0L) {
                    logRequest(
                        kind.source, started, 0, RequestOutcome.NETWORK_ERROR,
                        null, null,
                    )
                }
                throw e
            } finally {
                // Archive temp + any SQLite sidecars always go, success
                // or failure: only the extracted subset stays on phone.
                tempFile.delete()
                File(tempFile.path + "-wal").delete()
                File(tempFile.path + "-shm").delete()
                File(tempFile.path + "-journal").delete()
            }
        }
    }

    /** Historical NAV extraction into prices (source historical_mf_db). */
    private suspend fun saveHistorical(
        tempFile: File,
        onProgress: (BulkProgress) -> Unit,
    ): Long {
        val planned = historicalTargets(
            instruments = db.instrumentDao().observeAllSnapshot(),
            events = db.ledgerEventDao().getAll(),
            registryByIsin = db.bulkDao().getAllRegistry()
                .associateBy { it.isin.uppercase(Locale.ROOT) },
            today = todayIst(),
        )
        val targets = planned.targets
        val cutoffByKey = planned.cutoffByKey
        val keyToInstrument = planned.keyToInstrument
        if (targets.isEmpty()) {
            // Pre-download check normally catches this; holdings
            // can change while the archive downloads.
            throw BulkBlockedException(NO_HISTORICAL_TARGETS_MESSAGE)
        }
        val existingAmfi = db.priceDao().datesBySource(FeedSource.AMFI_NAV.name)
            .map { it.instrumentId.toString() to it.asOf }.toSet()
        val fetchedAt = clock()
        // Extract the held subset first (bounded: held schemes x days),
        // then save in one transaction. A corrupt/cancelled extraction
        // therefore writes nothing at all.
        val extracted = ArrayList<PriceEntity>()
        val ctx = coroutineContext
        AndroidBulkDbReader(tempFile).use { reader ->
            extractHistoricalNavs(
                db = reader,
                targets = targets,
                cutoffByKey = cutoffByKey,
                existingAmfiDates = existingAmfi,
                isCancelled = { !ctx.isActive },
            ) { row ->
                extracted += PriceEntity(
                    instrumentId = keyToInstrument.getValue(row.instrumentKey),
                    source = BulkArchiveKind.HISTORICAL_MF.storedSource,
                    asOf = row.date,
                    price = BigDecimal(row.navText),
                    fetchedAt = fetchedAt,
                    feedInstrumentKey = row.schemeCode,
                )
                if (extracted.size % 5000 == 0) {
                    onProgress(BulkProgress.Extracting(extracted.size.toLong()))
                }
            }
        }
        var inserted = 0L
        db.withTransaction {
            for (chunk in extracted.chunked(1000)) {
                val ids = db.priceDao().insertPricesIgnore(chunk)
                inserted += ids.count { it != -1L }
            }
        }
        return inserted
    }

    /** Disclosure + registry extraction (source india_mf_info). */
    private suspend fun savePortfolio(
        tempFile: File,
        onProgress: (BulkProgress) -> Unit,
    ): Long {
        val instruments = db.instrumentDao().observeAllSnapshot()
        val events = db.ledgerEventDao().getAll()
        val matterIds = events.map { it.instrumentId }.toSet()
        // Chavanni held_lookthrough_rows: mutual funds + equity ETFs.
        // Homefolio stores ETFs as EQUITY; an INF ISIN or ETF in the
        // name is the ETF signal available without a kind column.
        val held = instruments.filter { instrument ->
            instrument.id in matterIds && (
                instrument.assetClass == AssetClass.MUTUAL_FUND ||
                    (instrument.assetClass == AssetClass.EQUITY && (
                        instrument.isin?.uppercase(Locale.ROOT)
                            ?.startsWith("INF") == true ||
                            instrument.name.contains("ETF", ignoreCase = true)
                        )) ||
                    (instrument.assetClass == AssetClass.OTHER &&
                        instrument.isin?.uppercase(Locale.ROOT)
                            ?.startsWith("INF") == true)
                )
        }
        val fetchedAt = clock()
        var rowsKept = 0L
        // AMC + AMFI official name for matching (mf_portfolios.py
        // passes both): AMC from the Chavanni-copy instrument
        // details tenant when present, official scheme name from
        // the stored registry. Without them fuzzy matching loses
        // the AMC bonus and the official-name path entirely.
        val amcByInstrument = HashMap<String, String>()
        db.feedStateDao()
            .get("chavanni_copy_v1:table:instrument_details")
            ?.value?.lineSequence()?.forEach { line ->
                val obj = ChavanniJson.parseObject(line)
                val id = obj["instrument_id"] as? String
                val amc = (obj["amc"] as? String)
                    ?.takeIf { it.isNotBlank() }
                if (id != null && amc != null) amcByInstrument[id] = amc
            }
        val registryByIsin = db.bulkDao().getAllRegistry()
            .associateBy { it.isin.uppercase(Locale.ROOT) }
        val ctx = coroutineContext
        AndroidBulkDbReader(tempFile).use { reader ->
            val registry = readPortfolioRegistry(
                reader, isCancelled = { !ctx.isActive },
            )
            val candidates = MfPortfolioMatching.candidateSchemeIds(
                held = held.map { instrument ->
                    MfPortfolioMatching.HeldScheme(
                        instrumentKey = instrument.id.toString(),
                        isin = instrument.isin,
                        amfiCode = instrument.schemeCode,
                        name = instrument.name,
                        amc = amcByInstrument[instrument.id.toString()],
                        amfiName = instrument.isin
                            ?.uppercase(Locale.ROOT)
                            ?.let { registryByIsin[it]?.name },
                    )
                },
                external = registry.schemes,
                isinMap = registry.isinToSchemeId,
                amfiMap = registry.amfiToSchemeId,
            )
            val disclosures = extractDisclosures(
                db = reader,
                candidates = candidates,
                today = todayIst(),
                isCancelled = { !ctx.isActive },
            )
            val missingSector = instruments.filter {
                it.assetClass == AssetClass.EQUITY &&
                    !it.isin.isNullOrBlank() && it.sector.isNullOrBlank()
            }
            val sectorVotes = equitySectorVotes(
                reader, missingSector.mapNotNull { it.isin },
                isCancelled = { !ctx.isActive },
            )
            ctx.ensureActive()

            // Registry entries for every scheme in the archive, merged
            // with what is already stored (Chavanni source order).
            val amfiBySchemeId = HashMap<String, String>()
            for ((code, sid) in registry.amfiToSchemeId) {
                amfiBySchemeId.putIfAbsent(sid, code)
            }
            val freshEntries = registry.isinToSchemeId.mapNotNull { (isin, sid) ->
                val valid = validIsin(isin) ?: return@mapNotNull null
                val (name, _) = registry.schemeNames[sid] ?: (null to null)
                IsinRegistryEntry(
                    isin = valid,
                    kind = RegistryKind.MF_SCHEME,
                    name = name?.takeIf { it.isNotBlank() },
                    amfiCode = amfiBySchemeId[sid],
                    source = RegistrySource.INDIA_MF_INFO,
                )
            }
            val existing = db.bulkDao().getAllRegistry()
                .map { it.toEntry() }
                .groupBy { it.isin.uppercase(Locale.ROOT) }
            val merged = freshEntries.groupBy { it.isin }
                .mapNotNull { (isin, entries) ->
                    mergeRegistryEntries(entries + existing[isin].orEmpty())
                }

            db.withTransaction {
                for (chunk in merged.chunked(500)) {
                    db.bulkDao().upsertRegistry(
                        chunk.map { it.toEntity(fetchedAt) },
                    )
                }
                for ((key, rows) in disclosures) {
                    val schemeId = UUID.fromString(key)
                    for (month in rows.map { it.month }.distinct()) {
                        db.bulkDao().deleteDisclosures(
                            schemeId, month,
                            BulkArchiveKind.MF_PORTFOLIO.storedSource,
                        )
                    }
                    db.bulkDao().insertDisclosures(rows.map { row ->
                        MfPortfolioHoldingEntity(
                            id = UUID.randomUUID(),
                            schemeId = schemeId,
                            month = row.month,
                            holdingIsin = row.holdingIsin,
                            holdingName = row.holdingName,
                            weight = BigDecimal(row.weightText),
                            assetType = row.section,
                            sector = row.sector,
                            isHedged = row.isHedged,
                            source = BulkArchiveKind.MF_PORTFOLIO.storedSource,
                            fetchedAt = fetchedAt,
                        )
                    })
                    rowsKept += rows.size
                    onProgress(BulkProgress.Extracting(rowsKept))
                }
                for (instrument in missingSector) {
                    val sector = instrument.isin?.uppercase(Locale.ROOT)
                        ?.let { sectorVotes[it] } ?: continue
                    db.instrumentDao().backfillSectorCap(
                        instrument.id, sector, null, fetchedAt,
                    )
                }
            }
        }
        return rowsKept
    }

    /**
     * Equity-metadata sync (index constituents, NSE then niftyindices
     * fallback per file — Chavanni equity_metadata.py). Persists
     * sector/cap on instruments + disclosure rows and the registry, so
     * recognition and look-through work offline afterwards. All five
     * lists failing is an honest error. Honours Wi-Fi-only and
     * the per-source off switch like every bulk download; ETF
     * sector/cap classification (classifyEtf) fills instruments
     * the constituent lists do not cover.
     */
    suspend fun syncEquityMetadata(
        wifiOnly: Boolean,
        explicitOptIn: Boolean,
        onProgress: (BulkProgress) -> Unit = {},
    ): RecognitionReport? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val consent = PriceRefreshRunner.readConsent(db)
            if (consent.state != ConsentState.GRANTED) {
                throw BulkBlockedException(
                    "Price feeds are off. Allow them in Privacy centre first.",
                )
            }
            val gate = bulkSourceGate(
                consent, FeedSource.EQUITY_METADATA, explicitOptIn,
                "Index constituents",
            )
            gate.blockMessage?.let { throw BulkBlockedException(it) }
            if (gate.needsOptInWrite) {
                db.settingsDao().upsertFeedToggle(
                    FeedSourceToggleEntity(
                        FeedSource.EQUITY_METADATA.name, true, clock(),
                    ),
                )
            }
            bulkWifiBlock(wifiOnly, isUnmetered())?.let {
                throw BulkBlockedException(it)
            }
            val log = RequestLog()
            val gateway = FeedGateway(
                fetcher = HttpFetcher(),
                consent = {
                    consent.copy(
                        toggles = consent.toggles +
                            (FeedSource.EQUITY_METADATA to true),
                    )
                },
                log = log,
                rateLimit = RateLimitPolicy(minIntervalPerSource = Duration.ZERO),
                clock = clock,
            )
            val lists = ArrayList<Pair<List<com.homefolio.feeds.IndexConstituent>, String?>>()
            var lastFailure: Exception? = null
            for ((fileName, capLabel) in EquityMetadataFeed.INDEX_CAP_SOURCES) {
                coroutineContext.ensureActive()
                try {
                    lists += gateway.equityMetadata(fileName) to capLabel
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastFailure = e
                }
            }
            // Persist the request log whatever happened: those requests
            // really did leave the phone.
            for (entry in log.all()) {
                db.requestLogDao().insert(
                    RequestLogEntity(
                        id = UUID.randomUUID(),
                        timestamp = entry.timestamp,
                        source = entry.source.name,
                        purpose = entry.purpose.name,
                        identifiersSent = RequestLogEntity.IDENTIFIERS_NONE_BULK +
                            (entry.finalHost?.let { ",HOST:$it" } ?: ""),
                        responseBytes = entry.responseBytes,
                        outcome = entry.outcome.name,
                        httpStatus = entry.httpStatus,
                    ),
                )
            }
            db.requestLogDao().pruneToNewest(500)
            if (lists.isEmpty()) {
                throw IOException(
                    "None of the index lists could be read " +
                        "(${lastFailure?.message ?: "no usable rows"}), so " +
                        "sectors and market caps were not updated.",
                )
            }
            onProgress(BulkProgress.Saving)
            val (byIsin, bySymbol) = EquityMetadataFeed.merge(lists)
            val constituents = lists.flatMap { it.first }
            val fetchedAt = clock()
            val freshEntries = constituents.mapNotNull { row ->
                val isin = validIsin(row.isin) ?: return@mapNotNull null
                val meta = byIsin[isin]
                IsinRegistryEntry(
                    isin = isin,
                    kind = RegistryKind.EQUITY,
                    name = row.companyName.takeIf { it.isNotBlank() },
                    symbol = row.symbol.takeIf { it.isNotBlank() },
                    exchange = "NSE",
                    sector = meta?.sector,
                    marketCap = meta?.marketCap,
                    series = row.series.takeIf { it.isNotBlank() },
                    source = RegistrySource.EQUITY_METADATA,
                )
            }.groupBy { it.isin }.values.mapNotNull { mergeRegistryEntries(it) }
            val existing = db.bulkDao().getAllRegistry()
                .map { it.toEntry() }
                .groupBy { it.isin.uppercase(Locale.ROOT) }
            val merged = freshEntries.mapNotNull { entry ->
                mergeRegistryEntries(listOf(entry) + existing[entry.isin].orEmpty())
            }
            val instruments = db.instrumentDao().observeAllSnapshot()
            db.withTransaction {
                for (chunk in merged.chunked(500)) {
                    db.bulkDao().upsertRegistry(chunk.map { it.toEntity(fetchedAt) })
                }
                val disclosureMeta = byIsin.toMutableMap()
                for (instrument in instruments) {
                    if (instrument.assetClass != AssetClass.EQUITY &&
                        instrument.assetClass != AssetClass.OTHER
                    ) {
                        continue
                    }
                    val listed = instrument.isin
                        ?.uppercase(Locale.ROOT)?.let { byIsin[it] }
                        ?: instrument.symbol?.uppercase(Locale.ROOT)
                            ?.let { bySymbol[it] }
                    // ETF classification pass: an equity ETF the
                    // constituent lists miss (or label partially)
                    // still gets sector/cap from its name/ticker/
                    // category, as Chavanni's classifier does.
                    val isEtf = instrument.isin
                        ?.uppercase(Locale.ROOT)
                        ?.startsWith("INF") == true ||
                        instrument.name.contains(
                            "ETF", ignoreCase = true,
                        )
                    val etfMeta = if (isEtf) {
                        EquityMetadataFeed.classifyEtf(
                            instrument.name,
                            instrument.symbol,
                            instrument.amfiCategory,
                        )
                    } else {
                        null
                    }
                    val sector = listed?.sector ?: etfMeta?.sector
                    val marketCap = listed?.marketCap
                        ?: etfMeta?.marketCap
                    if (sector == null && marketCap == null) continue
                    db.instrumentDao().backfillSectorCap(
                        instrument.id, sector, marketCap, fetchedAt,
                    )
                    val isin = instrument.isin?.uppercase(Locale.ROOT)
                    if (isin != null && etfMeta != null &&
                        isin !in disclosureMeta
                    ) {
                        disclosureMeta[isin] = EquityMetadata(
                            sector, marketCap,
                        )
                    }
                }
                for ((isin, meta) in disclosureMeta) {
                    if (meta.sector == null && meta.marketCap == null) continue
                    db.bulkDao().backfillDisclosureMeta(
                        isin, meta.sector, meta.marketCap,
                    )
                }
            }
            // Freshness first, recognition second (same ordering
            // as archive sync): sectors are saved either way.
            db.feedStateDao().upsert(
                FeedStateEntity(
                    BulkSyncState.EQUITY_METADATA_KEY,
                    fetchedAt.toEpochMilli().toString(),
                    fetchedAt,
                ),
            )
            try {
                recognitionBackfill(db, clock())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    suspend fun syncState(kind: BulkArchiveKind): BulkSyncState =
        BulkSyncState.decode(
            kind,
            db.feedStateDao().get(BulkSyncState.feedStateKey(kind))?.value,
        )

    private suspend fun recordState(state: BulkSyncState) {
        db.feedStateDao().upsert(
            FeedStateEntity(
                BulkSyncState.feedStateKey(state.kind),
                state.encode(),
                clock(),
            ),
        )
    }

    private suspend fun recordFailure(kind: BulkArchiveKind, error: String) {
        runCatching {
            val previous = syncState(kind)
            recordState(
                previous.copy(
                    lastError = error,
                    lastAttemptAt = clock(),
                ),
            )
        }
    }

    private suspend fun logRequest(
        source: FeedSource,
        at: Instant,
        bytes: Long,
        outcome: RequestOutcome,
        httpStatus: Int?,
        finalHost: String?,
    ) {
        runCatching {
            db.requestLogDao().insert(
                RequestLogEntity(
                    id = UUID.randomUUID(),
                    timestamp = at,
                    source = source.name,
                    purpose = RequestPurpose.BULK_ARCHIVE.name,
                    identifiersSent = RequestLogEntity.IDENTIFIERS_NONE_BULK +
                        (finalHost?.let { ",HOST:$it" } ?: ""),
                    responseBytes = bytes,
                    outcome = outcome.name,
                    httpStatus = httpStatus,
                ),
            )
            db.requestLogDao().pruneToNewest(500)
        }
    }

    companion object {
        /**
         * Re-recognise stored instruments from the local registry and
         * apply fill-only backfills in one transaction. Returns the
         * before/after counts; instruments the registry cannot prove
         * stay exactly as they were (needs-review remains honest).
         */
        suspend fun recognitionBackfill(
            db: HomefolioDatabase,
            now: Instant = Instant.now(),
            alreadyLocked: Boolean = false,
        ): RecognitionReport =
            if (alreadyLocked) {
                recognitionBackfillLocked(db, now)
            } else {
                // Serialize against price refresh (which holds
                // the same lock for its whole pass).
                FeedRecognitionLock.mutex.withLock {
                    recognitionBackfillLocked(db, now)
                }
            }

        private suspend fun recognitionBackfillLocked(
            db: HomefolioDatabase,
            now: Instant,
        ): RecognitionReport {
            val instruments = db.instrumentDao().observeAllSnapshot()
            val registry = db.bulkDao().getAllRegistry()
                .map { it.toEntry() }
                .groupBy { it.isin.uppercase(Locale.ROOT) }
            val report = reRecognize(
                identities = instruments.map { instrument ->
                    InstrumentIdentity(
                        key = instrument.id.toString(),
                        isin = instrument.isin,
                        name = instrument.name,
                        assetClass = instrument.assetClass.name,
                        schemeCode = instrument.schemeCode,
                        symbol = instrument.symbol,
                        symbolExchange = instrument.symbolExchange,
                        sector = instrument.sector,
                        marketCap = instrument.marketCap,
                    )
                },
                registryByIsin = registry,
            )
            if (report.backfills.isNotEmpty()) {
                db.withTransaction {
                    for (backfill in report.backfills) {
                        db.instrumentDao().applyRecognitionBackfill(
                            id = UUID.fromString(backfill.key),
                            name = backfill.name,
                            assetClass = backfill.assetClass,
                            schemeCode = backfill.schemeCode,
                            symbol = backfill.symbol,
                            symbolExchange = backfill.symbolExchange,
                            sector = backfill.sector,
                            marketCap = backfill.marketCap,
                            at = now,
                        )
                    }
                }
            }
            return report
        }

        /**
         * Stored disclosures as look-through input, keyed by instrument
         * id string (LookThroughHolding.id), sector/cap enriched from
         * the registry where the disclosure itself lacked them.
         * Coordinator: pass this instead of emptyMap() to
         * computeLookThrough.
         */
        suspend fun loadDisclosures(
            db: HomefolioDatabase,
        ): Map<String, List<MfDisclosureRow>> {
            val registry = db.bulkDao().getAllRegistry()
                .associateBy { it.isin.uppercase(Locale.ROOT) }
            return db.bulkDao().getAllDisclosures()
                .groupBy { it.schemeId.toString() }
                .mapValues { (_, rows) ->
                    rows.map { row ->
                        val meta = registry[
                            row.holdingIsin.uppercase(Locale.ROOT)
                        ]
                        MfDisclosureRow(
                            month = row.month,
                            holdingIsin = row.holdingIsin.ifEmpty { null },
                            holdingName = row.holdingName,
                            weightPct = row.weight,
                            section = row.assetType,
                            sector = row.sector ?: meta?.sector,
                            marketCap = row.marketCap ?: meta?.marketCap,
                            isHedged = row.isHedged,
                            source = row.source,
                        )
                    }
                }
        }

        /** Sector/cap per instrument id, for look-through holdings. */
        suspend fun loadSectorCaps(
            db: HomefolioDatabase,
        ): Map<UUID, Pair<String?, String?>> =
            db.instrumentDao().observeAllSnapshot()
                .filter { it.sector != null || it.marketCap != null }
                .associate { it.id to (it.sector to it.marketCap) }
    }
}

internal fun IsinRegistryEntity.toEntry(): IsinRegistryEntry =
    IsinRegistryEntry(
        isin = isin,
        kind = runCatching { RegistryKind.valueOf(kind) }
            .getOrDefault(RegistryKind.EQUITY),
        name = name,
        amfiCode = amfiCode,
        symbol = symbol,
        exchange = exchange,
        sector = sector,
        marketCap = marketCap,
        scripCode = scripCode,
        series = series,
        source = runCatching { RegistrySource.valueOf(source) }
            .getOrDefault(RegistrySource.EQUITY_METADATA),
        firstSeen = firstSeen,
        lastSeen = lastSeen,
    )

internal fun IsinRegistryEntry.toEntity(now: Instant): IsinRegistryEntity =
    IsinRegistryEntity(
        isin = isin.uppercase(Locale.ROOT),
        kind = kind.name,
        name = name,
        amfiCode = amfiCode,
        symbol = symbol,
        exchange = exchange,
        sector = sector,
        marketCap = marketCap,
        scripCode = scripCode,
        series = series,
        source = source.name,
        firstSeen = firstSeen,
        lastSeen = lastSeen,
        updatedAt = now,
    )

/** UI state for the bulk-download settings section. */
data class BulkUiState(
    val consentGranted: Boolean = false,
    val wifiOnly: Boolean = true,
    val releases: Map<BulkArchiveKind, BulkRelease> = emptyMap(),
    val states: Map<BulkArchiveKind, BulkSyncState> = emptyMap(),
    val equityMetadataSyncedAt: Instant? = null,
    val busyKind: BulkArchiveKind? = null,
    val busyEquityMetadata: Boolean = false,
    val progress: BulkProgress? = null,
    val message: String? = null,
    val error: String? = null,
    /** Per-source switch: true = on, false = explicitly off,
     *  absent = never opted in (default off, size-check flow). */
    val sourceToggles: Map<FeedSource, Boolean> = emptyMap(),
) {
    val busy: Boolean get() = busyKind != null || busyEquityMetadata
}

/**
 * Controller the settings section binds to. Owned by
 * HomefolioStateHolder as a single lazy instance (never
 * `remember` in a tab): leaving Settings must not orphan a
 * running download or mint a second controller/temp file.
 */
interface BulkDownloadController {
    val state: StateFlow<BulkUiState>
    fun refresh()
    fun checkSizes()
    fun sync(kind: BulkArchiveKind)
    fun syncEquityMetadata()
    fun cancel()
    fun setWifiOnly(wifiOnly: Boolean)
    fun setSourceEnabled(source: FeedSource, enabled: Boolean)
}

class BulkDownloadControllerImpl(
    private val db: HomefolioDatabase,
    cacheDir: File,
    private val scope: CoroutineScope,
    isUnmetered: () -> Boolean = { true },
    transport: BulkTransport = HttpBulkTransport(),
    /** Called after a sync lands, so disclosures/sector-caps
     *  StateFlows refresh while other screens are open. */
    private val onSyncComplete: () -> Unit = {},
) : BulkDownloadController {
    private val runner = BulkSyncRunner(
        db = db,
        cacheDir = cacheDir,
        transport = transport,
        isUnmetered = isUnmetered,
    )
    private val mutableState = MutableStateFlow(BulkUiState())
    override val state: StateFlow<BulkUiState> = mutableState
    private var job: Job? = null

    override fun refresh() {
        scope.launch(Dispatchers.IO) {
            val consent = PriceRefreshRunner.readConsent(db)
            val wifiOnly = db.feedStateDao()
                .get(BulkSyncState.WIFI_ONLY_KEY)?.value != "false"
            val states = BulkArchiveKind.entries.associateWith {
                runner.syncState(it)
            }
            val equityAt = db.feedStateDao()
                .get(BulkSyncState.EQUITY_METADATA_KEY)?.value
                ?.toLongOrNull()?.let(Instant::ofEpochMilli)
            mutableState.value = mutableState.value.copy(
                consentGranted = consent.state == ConsentState.GRANTED,
                wifiOnly = wifiOnly,
                states = states,
                equityMetadataSyncedAt = equityAt,
                sourceToggles = consent.toggles.filterKeys {
                    it in BULK_SOURCES
                },
            )
        }
    }

    override fun checkSizes() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            mutableState.value = mutableState.value.copy(
                progress = BulkProgress.CheckingRelease,
                error = null, message = null,
            )
            try {
                val releases = BulkArchiveKind.entries
                    .filter {
                        mutableState.value.sourceToggles[it.source] !=
                            false
                    }
                    .associateWith {
                        runner.checkRelease(
                            it, mutableState.value.wifiOnly,
                        )
                    }
                mutableState.value = mutableState.value.copy(
                    releases = releases,
                    progress = null,
                    consentGranted = true,
                )
            } catch (e: CancellationException) {
                mutableState.value = mutableState.value.copy(progress = null)
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(
                    progress = null,
                    error = e.message ?: "Could not check download sizes.",
                )
            }
        }
    }

    override fun sync(kind: BulkArchiveKind) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            mutableState.value = mutableState.value.copy(
                busyKind = kind, error = null, message = null,
            )
            try {
                val result = runner.sync(
                    kind = kind,
                    wifiOnly = mutableState.value.wifiOnly,
                    // Explicit opt-in ONLY on the download tap
                    // with the size shown (release checked);
                    // a programmatic sync without that is not
                    // consent and the runner refuses it.
                    explicitOptIn =
                        mutableState.value.releases[kind] != null,
                ) { progress ->
                    mutableState.value =
                        mutableState.value.copy(progress = progress)
                }
                mutableState.value = mutableState.value.copy(
                    busyKind = null, progress = null,
                    message = result.message,
                )
                onSyncComplete()
            } catch (e: CancellationException) {
                mutableState.value = mutableState.value.copy(
                    busyKind = null, progress = null,
                    message = "Cancelled. Anything already saved was " +
                        "kept — check the updated date above.",
                )
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(
                    busyKind = null, progress = null,
                    error = e.message ?: "Sync failed; kept saved data.",
                )
            }
            refresh()
        }
    }

    override fun syncEquityMetadata() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            mutableState.value = mutableState.value.copy(
                busyEquityMetadata = true, error = null, message = null,
            )
            try {
                runner.syncEquityMetadata(
                    wifiOnly = mutableState.value.wifiOnly,
                    // The "Update sectors & market caps" tap is
                    // the explicit opt-in for these small files;
                    // an explicit off switch still blocks it.
                    explicitOptIn = true,
                ) { progress ->
                    mutableState.value =
                        mutableState.value.copy(progress = progress)
                }
                mutableState.value = mutableState.value.copy(
                    busyEquityMetadata = false, progress = null,
                    message = "Sectors and market caps updated.",
                )
                onSyncComplete()
            } catch (e: CancellationException) {
                mutableState.value = mutableState.value.copy(
                    busyEquityMetadata = false, progress = null,
                    message = "Cancelled. Anything already saved was " +
                        "kept — check the updated date above.",
                )
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(
                    busyEquityMetadata = false, progress = null,
                    error = e.message ?: "Sync failed; kept saved data.",
                )
            }
            refresh()
        }
    }

    override fun cancel() {
        job?.cancel()
    }

    companion object {
        val BULK_SOURCES: Set<FeedSource> = setOf(
            FeedSource.HISTORICAL_MF_BULK,
            FeedSource.MF_PORTFOLIO_BULK,
            FeedSource.EQUITY_METADATA,
        )
    }

    override fun setSourceEnabled(source: FeedSource, enabled: Boolean) {
        if (source !in BULK_SOURCES) return
        mutableState.value = mutableState.value.copy(
            sourceToggles = mutableState.value.sourceToggles +
                (source to enabled),
        )
        scope.launch(Dispatchers.IO) {
            db.settingsDao().upsertFeedToggle(
                FeedSourceToggleEntity(source.name, enabled, Instant.now()),
            )
            refresh()
        }
    }

    override fun setWifiOnly(wifiOnly: Boolean) {
        mutableState.value = mutableState.value.copy(wifiOnly = wifiOnly)
        scope.launch(Dispatchers.IO) {
            db.feedStateDao().upsert(
                FeedStateEntity(
                    BulkSyncState.WIFI_ONLY_KEY,
                    wifiOnly.toString(),
                    Instant.now(),
                ),
            )
        }
    }
}
