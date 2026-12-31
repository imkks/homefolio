package com.homefolio.feeds

import io.airlift.compress.zstd.ZstdInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * captn3m0 bulk archives: historical MF NAVs + MF portfolio disclosures.
 *
 * Transliteration of Chavanni `core/feeds/historical_mf.py`
 * (`sync_historical_mf_navs` bulk half) and `core/feeds/mf_portfolios.py`
 * (`sync_mf_portfolios`): same GitHub release API URLs, same asset choice
 * (first asset whose name ends `.db.zst`), same 4 GiB decompressed cap,
 * same table/column probing, same cutoff/newest-month/fraction-scale/
 * delete+insert rules. Cited per function below.
 *
 * Phone differences, deliberate and documented (never silent):
 * - The archive is streamed download -> zstd -> temp file; the whole
 *   archive is never in RAM and the compressed file is never stored
 *   (Chavanni reads `resp.content` into memory for historical MF).
 * - Only held schemes' rows are extracted into Room; the temp database
 *   is deleted in a finally, success or failure.
 * - A storage guard runs before the download (free space vs compressed
 *   size + decompressed estimate) and the release asset's SHA-256 digest
 *   is verified while streaming when GitHub publishes one. Chavanni
 *   does neither; both only ever refuse, never change figures.
 * - zstd is aircompressor (pure Java, Apache-2.0): zstd-jni ships no
 *   Android/bionic native library, so it cannot load on a phone.
 */

enum class BulkArchiveKind(
    val source: FeedSource,
    /** Exact Chavanni release API URL. */
    val releaseApiUrl: String,
    val displayName: String,
    /** Price/disclosure source string stored in Room (Chavanni verbatim). */
    val storedSource: String,
) {
    HISTORICAL_MF(
        source = FeedSource.HISTORICAL_MF_BULK,
        // historical_mf.py HISTORICAL_MF_RELEASE_API
        releaseApiUrl =
            "https://api.github.com/repos/captn3m0/historical-mf-data/releases/latest",
        displayName = "Historical NAVs",
        storedSource = "historical_mf_db",
    ),
    MF_PORTFOLIO(
        source = FeedSource.MF_PORTFOLIO_BULK,
        // mf_portfolios.py PORTFOLIO_DB_RELEASE_API
        releaseApiUrl =
            "https://api.github.com/repos/captn3m0/india-mutual-funds-info/releases/latest",
        displayName = "Fund disclosures",
        storedSource = "india_mf_info",
    ),
}

/** One GitHub release asset, as the release API reports it. */
data class BulkReleaseAsset(
    val name: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    /** `sha256:<hex>` when GitHub publishes a digest, else null. */
    val digest: String? = null,
)

data class BulkRelease(
    val kind: BulkArchiveKind,
    val tag: String?,
    val publishedAt: String?,
    val asset: BulkReleaseAsset,
)

object BulkArchives {
    /** Chavanni MAX_DECOMPRESSED_BYTES (both bulk feeds): 4 GiB cap. */
    const val MAX_DECOMPRESSED_BYTES: Long = 4L * 1024 * 1024 * 1024

    /**
     * Decompressed-size estimate factor for the pre-download storage
     * guard. The true size is only known while unpacking (the zstd frame
     * need not carry it), so the guard asks for compressed + 6x
     * compressed free and labels it an estimate in the UI; the hard
     * 4 GiB cap still aborts mid-stream and deletes the temp file.
     */
    const val DECOMPRESSED_ESTIMATE_FACTOR: Long = 6

    /**
     * Wire-size tolerance over the approved (shown) compressed
     * size: the asset size GitHub reported is exact, so anything
     * materially larger on the wire is not what the user approved
     * and the download aborts instead of spending more data.
     */
    const val COMPRESSED_SIZE_TOLERANCE_BYTES: Long = 64L * 1024

    /** Hard cap on compressed bytes read for an approved size. */
    fun compressedSizeCap(approvedBytes: Long): Long =
        if (approvedBytes > 0) {
            approvedBytes + COMPRESSED_SIZE_TOLERANCE_BYTES
        } else {
            Long.MAX_VALUE
        }

    /** Hosts a bulk download may talk to, redirects included. */
    val ALLOWED_HOSTS: Set<String> = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    /**
     * Parse a GitHub latest-release JSON body and pick the archive asset
     * exactly as Chavanni does: the first asset whose name ends `.db.zst`
     * (`next((a for a in assets if a["name"].endswith(".db.zst")), None)`),
     * refusing honestly when there is none.
     */
    fun parseRelease(kind: BulkArchiveKind, json: String): BulkRelease {
        val root = MiniJson.parse(json).asJsonObject("release")
        val assets = (root["assets"] as? List<*>) ?: emptyList<Any?>()
        val parsed = assets.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            val name = map["name"] as? String ?: return@mapNotNull null
            val url = map["browser_download_url"] as? String
                ?: return@mapNotNull null
            val size = (map["size"] as? BigDecimal)?.toLong() ?: 0L
            BulkReleaseAsset(
                name = name,
                sizeBytes = size,
                downloadUrl = url,
                digest = map["digest"] as? String,
            )
        }
        val asset = parsed.firstOrNull { it.name.endsWith(".db.zst") }
            ?: throw IllegalStateException(
                "No .db.zst asset in the latest ${kind.displayName} release.",
            )
        require(asset.sizeBytes > 0) {
            "The ${kind.displayName} release asset reports no size; refusing to download blind."
        }
        val host = runCatching { java.net.URI(asset.downloadUrl).host }.getOrNull()
        require(host in ALLOWED_HOSTS) {
            "The ${kind.displayName} release asset points at an unexpected host ($host)."
        }
        return BulkRelease(
            kind = kind,
            tag = root["tag_name"] as? String,
            publishedAt = root["published_at"] as? String,
            asset = asset,
        )
    }

    /** Free bytes the guard asks for before starting: download + unpack. */
    fun requiredFreeBytes(compressedBytes: Long): Long =
        compressedBytes + minOf(
            MAX_DECOMPRESSED_BYTES,
            compressedBytes * DECOMPRESSED_ESTIMATE_FACTOR,
        )

    /** Null when there is room; otherwise the honest refusal message. */
    fun storageGuardError(compressedBytes: Long, freeBytes: Long): String? {
        val required = requiredFreeBytes(compressedBytes)
        if (freeBytes >= required) return null
        return "Not enough free space: this download is " +
            "${formatBytes(compressedBytes)} and needs about " +
            "${formatBytes(required)} free while it unpacks; " +
            "${formatBytes(freeBytes)} is free. Nothing was downloaded."
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 ->
            String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 ->
            String.format(Locale.ROOT, "%.0f MB", bytes / (1024.0 * 1024))
        bytes >= 1024 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/** Progress of one bulk sync, for the settings section. */
sealed interface BulkProgress {
    data object CheckingRelease : BulkProgress
    data class Downloading(val compressedBytes: Long, val totalBytes: Long) : BulkProgress
    data class Extracting(val rowsKept: Long) : BulkProgress
    data object Saving : BulkProgress
}

class BulkCancelledException : IOException("Bulk download cancelled")
class BulkCorruptException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

/**
 * Stream [input] (the compressed archive body) through zstd into
 * [tempFile], counting compressed bytes for progress, verifying the
 * SHA-256 [expectedDigest] (`sha256:<hex>`) when given, aborting past
 * the 4 GiB decompressed cap (Chavanni `_CappedWriter` / historical
 * cap check), and polling [isCancelled] between chunks. The caller owns
 * deleting [tempFile] in a finally; on any throw the file may be
 * partial and must never be read.
 *
 * Returns (compressedBytes, decompressedBytes).
 */
fun streamDecompressToFile(
    input: InputStream,
    tempFile: File,
    totalCompressedBytes: Long,
    expectedDigest: String? = null,
    maxDecompressedBytes: Long = BulkArchives.MAX_DECOMPRESSED_BYTES,
    isCancelled: () -> Boolean = { false },
    onProgress: (BulkProgress) -> Unit = {},
): Pair<Long, Long> {
    val digest = expectedDigest
        ?.takeIf { it.startsWith("sha256:") }
        ?.let { MessageDigest.getInstance("SHA-256") }
    var compressed = 0L
    val sizeCap = BulkArchives.compressedSizeCap(totalCompressedBytes)
    fun checkSizeCap() {
        if (compressed > sizeCap) {
            throw BulkCorruptException(
                "The download is larger than the approved " +
                    "${BulkArchives.formatBytes(totalCompressedBytes)} " +
                    "and was stopped; kept saved data.",
            )
        }
    }
    val counting = object : FilterInputStream(input) {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (isCancelled()) throw BulkCancelledException()
            val n = super.read(b, off, len)
            if (n > 0) {
                compressed += n
                checkSizeCap()
                digest?.update(b, off, n)
                onProgress(BulkProgress.Downloading(compressed, totalCompressedBytes))
            }
            return n
        }

        override fun read(): Int {
            if (isCancelled()) throw BulkCancelledException()
            val n = super.read()
            if (n >= 0) {
                compressed++
                checkSizeCap()
                digest?.update(n.toByte())
            }
            return n
        }
    }
    var decompressed = 0L
    try {
        ZstdInputStream(counting).use { zstd ->
            FileOutputStream(tempFile).use { out ->
                val buf = ByteArray(1024 * 1024)
                while (true) {
                    if (isCancelled()) throw BulkCancelledException()
                    val n = zstd.read(buf)
                    if (n < 0) break
                    decompressed += n
                    if (decompressed > maxDecompressedBytes) {
                        throw BulkCorruptException(
                            "Decompressed archive exceeds the " +
                                "${maxDecompressedBytes / (1024 * 1024)} MiB safety cap.",
                        )
                    }
                    out.write(buf, 0, n)
                }
            }
        }
    } catch (e: BulkCancelledException) {
        throw e
    } catch (e: BulkCorruptException) {
        throw e
    } catch (e: IOException) {
        // Truncated/corrupt zstd frame or a dropped connection: the
        // temp file is partial either way and old data stays intact.
        throw BulkCorruptException(
            "The download did not unpack cleanly (${e.message}); kept saved data.",
            e,
        )
    }
    if (digest != null) {
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expectedDigest!!.removePrefix("sha256:"), ignoreCase = true)) {
            throw BulkCorruptException(
                "The download does not match GitHub's published checksum; kept saved data.",
            )
        }
    }
    if (decompressed == 0L) {
        throw BulkCorruptException("The download unpacked to nothing; kept saved data.")
    }
    return compressed to decompressed
}

/**
 * Read-only view over the unpacked archive database. The app supplies an
 * Android SQLite implementation; tests supply JDBC over a synthetic
 * fixture. Values arrive as text exactly as stored (REAL columns as
 * their shortest decimal text, mirroring Python `str(row[...])`).
 */
interface BulkDbReader : AutoCloseable {
    fun tables(): Set<String>
    fun columns(table: String): Set<String>

    /** Stream rows; the sequence must be consumed before [close]. */
    fun query(sql: String, args: List<String> = emptyList()): Sequence<Map<String, String?>>
}

/** One historical NAV row kept for a held scheme. */
data class BulkNavRow(
    val instrumentKey: String,
    val schemeCode: String,
    val date: LocalDate,
    /** Exact decimal text (Chavanni stores `str(Decimal)`). */
    val navText: String,
)

/**
 * Historical NAV extraction, transliterated from
 * `historical_mf.py sync_historical_mf_navs` bulk half:
 * - table is `funds` when present else `nav`, else refuse naming tables;
 * - columns must include scheme_code/date/nav, else refuse;
 * - rows for target scheme codes with date >= the earliest cutoff are
 *   read, then each row is kept only at/after its own scheme's cutoff,
 *   with a parseable date and a finite positive NAV;
 * - a date already priced by AMFI (`existingAmfiDates`) is skipped, so
 *   the daily file's NAV is never shadowed by the archive's copy.
 *
 * [targets] maps AMFI scheme code -> instrument key; [cutoffByKey] is
 * [HistoricalMf.historyCutoff] per instrument.
 */
fun extractHistoricalNavs(
    db: BulkDbReader,
    targets: Map<String, String>,
    cutoffByKey: Map<String, LocalDate>,
    existingAmfiDates: Set<Pair<String, LocalDate>> = emptySet(),
    isCancelled: () -> Boolean = { false },
    onRow: (BulkNavRow) -> Unit,
): Long {
    if (targets.isEmpty()) return 0
    val tables = db.tables()
    val navTable = when {
        "funds" in tables -> "funds"
        "nav" in tables -> "nav"
        else -> throw BulkCorruptException(
            "Unsupported historical-mf-data schema: tables=${tables.sorted()}",
        )
    }
    val navCols = db.columns(navTable)
    if (!navCols.containsAll(setOf("scheme_code", "date", "nav"))) {
        throw BulkCorruptException(
            "Unsupported $navTable columns: ${navCols.sorted()}",
        )
    }
    val minCutoff = cutoffByKey.values.minOrNull() ?: LocalDate.MIN
    val codes = targets.keys.toList()
    var kept = 0L
    // Chunk the IN list: SQLite bind-variable limits vary by build.
    for (chunk in codes.chunked(400)) {
        val placeholders = chunk.joinToString(",") { "?" }
        val rows = db.query(
            "SELECT scheme_code, date, nav FROM $navTable " +
                "WHERE scheme_code IN ($placeholders) AND date >= ?",
            chunk + minCutoff.toString(),
        )
        for (row in rows) {
            if (isCancelled()) throw BulkCancelledException()
            val code = row["scheme_code"]?.trim() ?: continue
            val key = targets[code] ?: continue
            val rawDate = row["date"]?.trim().orEmpty()
            if (rawDate.isEmpty()) continue
            val date = runCatching {
                LocalDate.parse(rawDate.take(10))
            }.getOrNull() ?: continue
            val nav = row["nav"]?.let { pythonDecimalOrNull(it.trim()) }
                ?: continue
            if (date.isBefore(cutoffByKey[key] ?: minCutoff)) continue
            if (nav.signum() <= 0) continue
            if ((key to date) in existingAmfiDates) continue
            onRow(BulkNavRow(key, code, date, nav.toPlainString()))
            kept++
        }
    }
    return kept
}

/** One disclosure row kept for a held scheme (Chavanni mf_portfolio_holdings). */
data class BulkDisclosureRow(
    val instrumentKey: String,
    val month: String,
    val holdingIsin: String,
    val holdingName: String,
    /** Percent of NAV, quantised to 4dp exactly as Chavanni stores it. */
    val weightText: String,
    val section: String,
    val sector: String?,
    val isHedged: Boolean,
)

/** Scheme registry facts read from the portfolio archive. */
data class BulkSchemeRegistry(
    /** ISIN (upper) -> external scheme_id (scheme_isins, then schemes.isin). */
    val isinToSchemeId: Map<String, String>,
    /** AMFI code -> external scheme_id (scheme_amfi_codes, then schemes.amfi_code). */
    val amfiToSchemeId: Map<String, String>,
    val schemes: List<MfPortfolioMatching.ExternalScheme>,
    /** External scheme_id -> (name, amc) for registry persistence. */
    val schemeNames: Map<String, Pair<String, String?>>,
)

/**
 * Portfolio archive probing + registry read, transliterated from
 * `mf_portfolios.py sync_mf_portfolios`: requires `schemes` + holdings
 * columns {scheme_id, isin, name, pct_nav} + (period|as_on); scheme_id
 * column may be mf_id in the side tables; first writer wins for
 * schemes.isin/amfi_code (`setdefault`), side tables win overall.
 */
fun readPortfolioRegistry(
    db: BulkDbReader,
    isCancelled: () -> Boolean = { false },
): BulkSchemeRegistry {
    if (isCancelled()) throw BulkCancelledException()
    val tables = db.tables()
    val cols = if ("holdings" in tables) db.columns("holdings") else emptySet()
    val captnCols = setOf("scheme_id", "isin", "name", "pct_nav")
    if ("schemes" !in tables || !captnCols.all { it in cols } ||
        ("period" !in cols && "as_on" !in cols)
    ) {
        throw BulkCorruptException(
            "Unsupported portfolio.db schema: tables=${tables.sorted()}, " +
                "holdings_cols=${cols.sorted()}",
        )
    }
    val schemeCols = db.columns("schemes")
    val isinMap = LinkedHashMap<String, String>()
    val amfiMap = LinkedHashMap<String, String>()

    if ("scheme_isins" in tables) {
        val siCols = db.columns("scheme_isins")
        val sidCol = when {
            "scheme_id" in siCols -> "scheme_id"
            "mf_id" in siCols -> "mf_id"
            else -> null
        }
        if (sidCol != null && "isin" in siCols) {
            for (sr in db.query("SELECT $sidCol AS sid, isin FROM scheme_isins")) {
                if (isCancelled()) throw BulkCancelledException()
                val isin = sr["isin"]?.trim()?.uppercase(Locale.ROOT)
                val sid = sr["sid"]?.trim()
                if (!isin.isNullOrEmpty() && !sid.isNullOrEmpty()) {
                    isinMap[isin] = sid
                }
            }
        }
    }
    if ("scheme_amfi_codes" in tables) {
        val saCols = db.columns("scheme_amfi_codes")
        val sidCol = when {
            "scheme_id" in saCols -> "scheme_id"
            "mf_id" in saCols -> "mf_id"
            else -> null
        }
        val codeCol = when {
            "amfi_code" in saCols -> "amfi_code"
            "scheme_code" in saCols -> "scheme_code"
            else -> null
        }
        if (sidCol != null && codeCol != null) {
            for (sr in db.query("SELECT $sidCol AS sid, $codeCol AS code FROM scheme_amfi_codes")) {
                if (isCancelled()) throw BulkCancelledException()
                val code = sr["code"]?.trim()
                val sid = sr["sid"]?.trim()
                if (!code.isNullOrEmpty() && !sid.isNullOrEmpty()) {
                    amfiMap[code] = sid
                }
            }
        }
    }

    val selCols = mutableListOf(
        "scheme_id", "name",
        if ("amc" in schemeCols) "amc" else "'' AS amc",
    )
    if ("isin" in schemeCols) selCols += "isin"
    if ("amfi_code" in schemeCols) selCols += "amfi_code"
    val schemes = ArrayList<MfPortfolioMatching.ExternalScheme>()
    val schemeNames = LinkedHashMap<String, Pair<String, String?>>()
    for (sr in db.query("SELECT ${selCols.joinToString(", ")} FROM schemes")) {
        if (isCancelled()) throw BulkCancelledException()
        val sid = sr["scheme_id"]?.trim().orEmpty()
        if (sid.isEmpty()) continue
        val name = sr["name"]?.trim().orEmpty()
        val amc = sr["amc"]?.trim()?.ifEmpty { null }
        schemes += MfPortfolioMatching.ExternalScheme(sid, name, amc)
        schemeNames[sid] = name to amc
        if ("isin" in schemeCols) {
            sr["isin"]?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                ?.let { isinMap.putIfAbsent(it, sid) }
        }
        if ("amfi_code" in schemeCols) {
            sr["amfi_code"]?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { amfiMap.putIfAbsent(it, sid) }
        }
    }
    return BulkSchemeRegistry(isinMap, amfiMap, schemes, schemeNames)
}

/**
 * Disclosure extraction for matched held schemes, transliterated from
 * `mf_portfolios.py sync_mf_portfolios` candidate half:
 * - newest valid month not after [today]'s month, judged only on months
 *   carrying a non-zero weight (`CAST(pct_nav AS REAL) != 0`);
 * - a fund listed under several entries is read from the newest entry;
 * - rows keep published order; blank/zero/unparseable weights drop;
 * - fraction-of-1 weights scale x100 judged on gross size (<= 1.5);
 * - stored weight quantised 0.0001 (HALF_EVEN, Python Decimal default).
 *
 * Returns rows grouped by instrument key; the caller delete+inserts per
 * scheme/month/source in one transaction, only for keys present here —
 * a scheme the archive no longer covers keeps its saved disclosure.
 */
fun extractDisclosures(
    db: BulkDbReader,
    candidates: Map<String, List<String>>,
    today: LocalDate,
    isCancelled: () -> Boolean = { false },
): Map<String, List<BulkDisclosureRow>> {
    if (candidates.isEmpty()) return emptyMap()
    val cols = db.columns("holdings")
    val periodCol = if ("period" in cols) "period" else "as_on"
    val asOnExpr = if ("as_on" in cols) "as_on" else "NULL AS as_on"
    val secExpr = if ("section" in cols) "section" else "'' AS section"
    val subExpr = if ("subsection" in cols) "subsection" else "'' AS subsection"
    val indCol = when {
        "industry_rating" in cols -> "industry_rating"
        "industry" in cols -> "industry"
        else -> null
    }
    val indExpr = indCol ?: "NULL AS industry_rating"
    val currentMonth = String.format(
        Locale.ROOT, "%04d-%02d", today.year, today.monthValue,
    )

    val extSids = candidates.values.flatten().distinct().sorted()
    val bestByExt = HashMap<String, Pair<String, String?>>()
    for (chunk in extSids.chunked(400)) {
        val ph = chunk.joinToString(",") { "?" }
        val groupAsOn = if ("as_on" in cols) "as_on" else periodCol
        val pairs = db.query(
            "SELECT scheme_id, $periodCol AS p_val, $asOnExpr FROM holdings " +
                "WHERE scheme_id IN ($ph) AND CAST(pct_nav AS REAL) != 0 " +
                "GROUP BY scheme_id, $periodCol, $groupAsOn",
            chunk,
        )
        for (pr in pairs) {
            val month = MfPortfolioMatching.normalizeMonth(pr["p_val"])
                ?: MfPortfolioMatching.normalizeMonth(pr["as_on"])
                ?: continue
            if (month > currentMonth) continue
            val sid = pr["scheme_id"]?.trim() ?: continue
            val prev = bestByExt[sid]
            if (prev == null || month > prev.first) {
                bestByExt[sid] = month to pr["p_val"]
            }
        }
    }

    val latestMonth = bestByExt.mapValues { it.value.first }
    val extToKeys = LinkedHashMap<String, MutableList<String>>()
    for ((key, sids) in candidates) {
        val chosen = MfPortfolioMatching.newestEntry(sids, latestMonth)
        extToKeys.getOrPut(chosen) { ArrayList() } += key
    }

    val out = LinkedHashMap<String, MutableList<BulkDisclosureRow>>()
    for ((extSid, keys) in extToKeys) {
        if (isCancelled()) throw BulkCancelledException()
        val best = bestByExt[extSid] ?: continue
        val latestP = best.second ?: continue
        data class Parsed(
            val month: String, val isin: String, val name: String,
            val weight: BigDecimal, val section: String,
            val sector: String?, val hedged: Boolean,
        )
        val batch = ArrayList<Parsed>()
        val hrows = db.query(
            "SELECT isin, name, pct_nav, $periodCol AS p_val, $asOnExpr, " +
                "$secExpr, $subExpr, $indExpr AS ind FROM holdings " +
                "WHERE scheme_id = ? AND $periodCol = ?",
            listOf(extSid, latestP),
        )
        for (r in hrows) {
            val hIsin = MfPortfolioMatching.cleanIsin(r["isin"])
            val month = MfPortfolioMatching.normalizeMonth(r["p_val"])
                ?: MfPortfolioMatching.normalizeMonth(r["as_on"])
                ?: continue
            if (month > currentMonth) continue
            val rawWeight = r["pct_nav"]?.trim().orEmpty()
            if (rawWeight.isEmpty()) continue
            val w = pythonDecimalOrNull(rawWeight) ?: continue
            if (w.signum() == 0) continue
            val hName = r["name"]?.trim()?.ifEmpty { null }
                ?: hIsin.ifEmpty { "Unnamed holding" }
            batch += Parsed(
                month = month,
                isin = hIsin,
                name = hName,
                weight = w,
                section = MfPortfolioMatching.rowSection(r["section"], r["subsection"]),
                sector = MfPortfolioMatching.cleanIndustry(r["ind"]),
                hedged = MfPortfolioMatching.isHedgedRow(
                    r["section"], r["subsection"], hName,
                ),
            )
        }
        if (batch.isEmpty()) continue
        val gross = batch.fold(BigDecimal.ZERO) { acc, r -> acc + r.weight.abs() }
        val scale = if (gross <= BigDecimal("1.5")) BigDecimal(100) else BigDecimal.ONE
        for (key in keys) {
            val rows = out.getOrPut(key) { ArrayList() }
            for (r in batch) {
                rows += BulkDisclosureRow(
                    instrumentKey = key,
                    month = r.month,
                    holdingIsin = r.isin,
                    holdingName = r.name,
                    weightText = (r.weight * scale)
                        .setScale(4, RoundingMode.HALF_EVEN).toPlainString(),
                    section = r.section,
                    sector = r.sector,
                    isHedged = r.hedged,
                )
            }
        }
    }
    return out
}

/**
 * Direct-equity sector votes from the whole holdings table, transliterated
 * from `mf_portfolios.py _backfill_direct_equity_sectors`: only unhedged
 * rows the disclosure classifier calls a share vote, most-common industry
 * wins per ISIN. Returns ISIN -> sector for [missingSectorIsins].
 */
fun equitySectorVotes(
    db: BulkDbReader,
    missingSectorIsins: Collection<String>,
    isCancelled: () -> Boolean = { false },
): Map<String, String> {
    if (isCancelled()) throw BulkCancelledException()
    if (missingSectorIsins.isEmpty()) return emptyMap()
    val cols = db.columns("holdings")
    val indCol = when {
        "industry_rating" in cols -> "industry_rating"
        "industry" in cols -> "industry"
        else -> return emptyMap()
    }
    val secExpr = if ("section" in cols) "section" else "''"
    val subExpr = if ("subsection" in cols) "subsection" else "''"
    val counts = HashMap<String, LinkedHashMap<String, Int>>()
    val isins = missingSectorIsins.map { it.uppercase(Locale.ROOT) }.distinct()
    for (chunk in isins.chunked(400)) {
        val ph = chunk.joinToString(",") { "?" }
        val rows = db.query(
            "SELECT UPPER(isin) AS isin, $indCol AS ind, $secExpr AS sec, " +
                "$subExpr AS sub, name FROM holdings WHERE UPPER(isin) IN ($ph) " +
                "AND $indCol IS NOT NULL AND trim($indCol) != ''",
            chunk,
        )
        for (r in rows) {
            if (isCancelled()) throw BulkCancelledException()
            val ind = MfPortfolioMatching.cleanIndustry(r["ind"]) ?: continue
            val isin = r["isin"]?.trim()?.uppercase(Locale.ROOT) ?: continue
            val name = r["name"].orEmpty()
            val section = MfPortfolioMatching.rowSection(r["sec"], r["sub"])
            if (MfPortfolioMatching.isHedgedRow(r["sec"], r["sub"], name)) continue
            if (classifyListedRow(isin, name, section, industry = ind) !=
                DisclosureRowKind.SHARE
            ) {
                continue
            }
            val byInd = counts.getOrPut(isin) { LinkedHashMap() }
            byInd[ind] = (byInd[ind] ?: 0) + 1
        }
    }
    // Counter.most_common(1): highest count, first-seen wins ties.
    return counts.mapValues { (_, byInd) ->
        byInd.entries.maxByOrNull { it.value }!!.key
    }
}

/** Persisted bulk-sync freshness (feed_state rows, one per archive). */
data class BulkSyncState(
    val kind: BulkArchiveKind,
    val tag: String? = null,
    val assetBytes: Long? = null,
    val syncedAt: Instant? = null,
    val rowsKept: Long? = null,
    val lastError: String? = null,
    val lastAttemptAt: Instant? = null,
) {
    /** Stale when never synced, or older than the archive's cadence. */
    fun isStale(now: Instant): Boolean {
        val at = syncedAt ?: return true
        val maxAgeDays = when (kind) {
            // Historical NAV archive publishes daily; a week-old copy
            // still prices history, but say it is stale.
            BulkArchiveKind.HISTORICAL_MF -> 7L
            // Disclosures are monthly; 40 days matches the look-through
            // disclosure-staleness rule (DEFAULT_DISCLOSURE_STALE_DAYS).
            BulkArchiveKind.MF_PORTFOLIO -> 40L
        }
        return at.isBefore(now.minusSeconds(maxAgeDays * 24 * 3600))
    }

    fun encode(): String = listOf(
        tag.orEmpty(),
        assetBytes?.toString().orEmpty(),
        syncedAt?.toEpochMilli()?.toString().orEmpty(),
        rowsKept?.toString().orEmpty(),
        lastAttemptAt?.toEpochMilli()?.toString().orEmpty(),
        // Error text last: it may contain '|' and must survive intact.
        lastError.orEmpty(),
    ).joinToString("|")

    companion object {
        fun decode(kind: BulkArchiveKind, value: String?): BulkSyncState {
            if (value.isNullOrEmpty()) return BulkSyncState(kind)
            val parts = value.split("|", limit = 6)
            // Encoded form always has six fields; anything else is
            // corrupt and degrades to never-synced, never a guess.
            if (parts.size < 6) return BulkSyncState(kind)
            fun part(i: Int): String = parts.getOrNull(i).orEmpty()
            return BulkSyncState(
                kind = kind,
                tag = part(0).ifEmpty { null },
                assetBytes = part(1).toLongOrNull(),
                syncedAt = part(2).toLongOrNull()?.let(Instant::ofEpochMilli),
                rowsKept = part(3).toLongOrNull(),
                lastAttemptAt = part(4).toLongOrNull()?.let(Instant::ofEpochMilli),
                lastError = part(5).ifEmpty { null },
            )
        }

        fun feedStateKey(kind: BulkArchiveKind): String = when (kind) {
            BulkArchiveKind.HISTORICAL_MF -> "bulk_historical_mf_sync"
            BulkArchiveKind.MF_PORTFOLIO -> "bulk_mf_portfolio_sync"
        }

        const val EQUITY_METADATA_KEY = "bulk_equity_metadata_sync"
        const val WIFI_ONLY_KEY = "bulk_download_wifi_only"
    }
}
