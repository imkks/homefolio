package com.homefolio.app.feature.healthdepth

/**
 * User-editable freshness limits (Chavanni Settings → Sync &
 * Backups thresholds). Defaults are Chavanni's settings.py
 * values, already the hard-coded [Staleness] limits; an
 * override replaces the default for its whole category, and
 * an explicit "no limit" override turns the due check off
 * for that category. Categories with no on-device pipeline
 * (corporate-action announcements, MF portfolio disclosures)
 * deliberately have no field here — a threshold nothing
 * checks would be a fake control.
 */
enum class ThresholdCategory(
    val key: String,
    val label: String,
    val defaultDays: Int,
    val maxDays: Int,
) {
    CAS_MF(
        key = "cas_mf",
        label = "CAS statements (CAMS, KFintech & MFCentral)",
        defaultDays = 35,
        maxDays = 3650,
    ),
    BROKER_DEPOSITORY(
        key = "broker_depository",
        label = "Broker & depository statements (Zerodha & CDSL)",
        defaultDays = 35,
        maxDays = 3650,
    ),
    CSV(
        key = "csv",
        label = "CSV statements",
        defaultDays = 90,
        maxDays = 3650,
    ),
    AMFI_NAV(
        key = "amfi_nav",
        label = "AMFI NAV feed",
        defaultDays = 3,
        maxDays = 365,
    ),
    NSE_BHAVCOPY(
        key = "nse_bhavcopy",
        label = "NSE bhavcopy feed",
        defaultDays = 4,
        maxDays = 365,
    ),
}

/**
 * Overrides by [ThresholdCategory.key]: absent = default,
 * null value = no limit, otherwise days. Persisted encoded
 * in preferences (category names and day counts only).
 */
data class FreshnessThresholds(
    val overrides: Map<String, Int?> = emptyMap(),
) {
    fun daysFor(category: ThresholdCategory): Int? =
        if (category.key in overrides) {
            overrides[category.key]
        } else {
            category.defaultDays
        }

    fun isOverridden(category: ThresholdCategory): Boolean =
        category.key in overrides

    fun withOverride(
        category: ThresholdCategory,
        days: Int?,
    ): FreshnessThresholds =
        copy(overrides = overrides + (category.key to days))

    fun withoutOverride(
        category: ThresholdCategory,
    ): FreshnessThresholds =
        copy(overrides = overrides - category.key)

    /** `cas_mf=35;csv=none` — empty string when all defaults. */
    fun encode(): String = overrides.entries
        .sortedBy { it.key }
        .joinToString(";") { (key, days) ->
            "$key=${days?.toString() ?: "none"}"
        }

    companion object {
        val DEFAULTS = FreshnessThresholds()

        /** Malformed entries are dropped, never guessed. */
        fun decode(encoded: String): FreshnessThresholds {
            if (encoded.isBlank()) return DEFAULTS
            val known = ThresholdCategory.entries.associateBy { it.key }
            val parsed = encoded.split(';').mapNotNull { entry ->
                val idx = entry.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val category = known[entry.substring(0, idx)]
                    ?: return@mapNotNull null
                val raw = entry.substring(idx + 1)
                val days = if (raw == "none") {
                    null
                } else {
                    raw.toIntOrNull()
                        ?.takeIf { it in 1..category.maxDays }
                        ?: return@mapNotNull null
                }
                category.key to days
            }.toMap()
            return FreshnessThresholds(parsed)
        }

        /** Statement source kind -> threshold category, if any. */
        fun categoryForSourceKind(sourceKind: String): ThresholdCategory? =
            when {
                sourceKind in setOf(
                    "cas_cams", "cas_kfintech", "cas_mfcentral",
                ) -> ThresholdCategory.CAS_MF
                sourceKind in setOf(
                    "cas_cdsl", "cas_nsdl", "zerodha_tradebook",
                    "cdsl_dpc9",
                ) -> ThresholdCategory.BROKER_DEPOSITORY
                sourceKind == "chavanni_csv" ||
                    sourceKind.contains("csv", ignoreCase = true) ->
                    ThresholdCategory.CSV
                sourceKind.startsWith("cas_") ||
                    sourceKind.contains("cas", ignoreCase = true) ->
                    ThresholdCategory.CAS_MF
                sourceKind.contains("broker", ignoreCase = true) ->
                    ThresholdCategory.BROKER_DEPOSITORY
                else -> null
            }

        /** Alert feed name -> threshold category, if any. */
        fun categoryForFeed(feed: String): ThresholdCategory? = when (feed) {
            "sync-nav", "sync-nps-nav" -> ThresholdCategory.AMFI_NAV
            "sync-bhavcopy" -> ThresholdCategory.NSE_BHAVCOPY
            else -> null
        }
    }
}
