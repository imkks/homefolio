package com.homefolio.tax

import java.math.BigDecimal
import java.security.MessageDigest

/** Where a 31-Jan-2018 fair market value came from. */
enum class Fmv2018Source(val label: String) {
    NSE_BSE_LOW("NSE and BSE highs, 31 Jan 2018 (not verified)"),
    NSE_HIGH("NSE high, 31 Jan 2018"),
    BSE_HIGH("BSE high, 31 Jan 2018"),
    USER("Entered by you"),
}

data class Fmv2018Entry(
    val isin: String,
    /** Fair market value per unit on 31 Jan 2018, in rupees. */
    val valuePerUnit: BigDecimal,
    val source: Fmv2018Source,
)

/**
 * Bundled 31-Jan-2018 FMV table for listed shares and equity ETFs/units,
 * for s.112A grandfathering of assets acquired before 1 Feb 2018.
 *
 * Data: `fmv_2018_01_31.csv` on the classpath (3,102 ISINs), built in
 * Chavanni from the official NSE/BSE bhavcopy files for 31 Jan 2018 —
 * highest price quoted that day, lower of the two highs for a dual
 * listing (not verified). Source file hashes are in the CSV header.
 * Mutual-fund NAVs are not in this table: an equity fund's 31-Jan-2018
 * NAV stays unknown until the user enters it per holding.
 *
 * Lookup is by exact ISIN only. A share whose ISIN changed after
 * 31 Jan 2018 (split, face-value change) gets no value from the old
 * ISIN — the old price may be per old share. Unknown stays null,
 * never zero. The whole table is ignored if its SHA-256 does not match
 * or any row is malformed; there are no partial values.
 */
object Fmv2018 {

    private const val RESOURCE = "/fmv_2018_01_31.csv"
    private const val EXPECTED_SHA256 =
        "dc03c3427f8ba83579c7511accdefb726fe1191747e3568874ed94feede7c855"

    private val table: Map<String, Fmv2018Entry> by lazy { load() }

    /** Number of ISINs in the bundled table; 0 if it failed verification. */
    val size: Int get() = table.size

    fun lookup(isin: String?): Fmv2018Entry? {
        val key = isin?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        return table[key]
    }

    private fun load(): Map<String, Fmv2018Entry> {
        val bytes = Fmv2018::class.java.getResourceAsStream(RESOURCE)
            ?.use { it.readBytes() } ?: return emptyMap()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        if (digest != EXPECTED_SHA256) return emptyMap()
        return parse(String(bytes, Charsets.UTF_8)) ?: emptyMap()
    }

    /** All-or-nothing parse; null on any malformed row. Visible for tests. */
    internal fun parse(csv: String): Map<String, Fmv2018Entry>? {
        val rows = csv.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        if (rows.isEmpty() || rows.first() != "isin,fmv,source") return null
        val out = HashMap<String, Fmv2018Entry>(rows.size)
        for (row in rows.drop(1)) {
            val parts = row.split(',')
            if (parts.size != 3) return null
            val isin = parts[0].trim().uppercase()
            val value = parts[1].trim().toBigDecimalOrNull() ?: return null
            val source = when (parts[2].trim()) {
                "nse_bse_low" -> Fmv2018Source.NSE_BSE_LOW
                "nse_high" -> Fmv2018Source.NSE_HIGH
                "bse_high" -> Fmv2018Source.BSE_HIGH
                else -> return null
            }
            if (isin.length != 12 || value.signum() <= 0 || out.put(
                    isin, Fmv2018Entry(isin, value, source),
                ) != null
            ) {
                return null
            }
        }
        return out
    }
}
