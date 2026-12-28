package com.homefolio.app.ui.state

import android.content.Context
import android.content.Intent
import com.homefolio.app.ui.components.MASKED_AMOUNT
import com.homefolio.app.ui.components.UNKNOWN_VALUE
import com.homefolio.model.AssetClass
import com.homefolio.model.Money
import com.homefolio.model.QualityReason
import com.homefolio.model.formatIndianAmount
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * BigDecimal-first display formatting for feature screens.
 *
 * Locked rules: unknown (null) renders as "—", never ₹0; hidden amounts
 * render as [MASKED_AMOUNT]; money is never routed through Double except
 * where a component API (DeltaText) requires a Long/Double, in which case
 * the value is rounded to whole rupees / percent points first.
 */

fun BigDecimal?.moneyText(hidden: Boolean = false, decimals: Int = 0): String {
    if (hidden) return MASKED_AMOUNT
    if (this == null) return UNKNOWN_VALUE
    return Money(this).formatIndian(decimals = decimals)
}

/** +₹86,420 / −₹48,210 / ₹0 ; null -> "—". */
fun BigDecimal?.signedMoneyText(hidden: Boolean = false): String {
    if (hidden) return MASKED_AMOUNT
    if (this == null) return UNKNOWN_VALUE
    return when {
        signum() > 0 -> "+" + Money(this).formatIndian(decimals = 0)
        signum() < 0 -> "−" + Money(abs()).formatIndian(decimals = 0)
        else -> "₹0"
    }
}

/** Percent points (39.17 -> "+39.2%"); null -> "—". */
fun BigDecimal?.percentPointsText(hidden: Boolean = false, decimals: Int = 1): String {
    if (hidden) return "•••••"
    if (this == null) return UNKNOWN_VALUE
    val scaled = setScale(decimals, RoundingMode.HALF_UP)
    val sign = when {
        scaled.signum() > 0 -> "+"
        scaled.signum() < 0 -> "−"
        else -> ""
    }
    // Bounded width like Money.formatSignedPercent: absurd magnitudes
    // cap instead of pushing figure columns apart.
    if (scaled.abs() > BigDecimal("9999.9")) return ">$sign" + "9,999.9%"
    return "$sign${scaled.abs().toPlainString()}%"
}

/** Percent points as Double (XIRR); null -> "—", never a fabricated 0%. */
fun Double?.percentText(hidden: Boolean = false, suffix: String = ""): String {
    if (hidden) return "•••••"
    if (this == null || !isFinite()) return UNKNOWN_VALUE
    val sign = if (this > 0) "+" else if (this < 0) "−" else ""
    if (abs(this) > 9999.9) return ">$sign" + "9,999.9%$suffix"
    return "$sign${"%.1f".format(Locale.ENGLISH, abs(this))}%$suffix"
}

/** Whole rupees for DeltaText's Long API; null stays null. */
fun BigDecimal?.toLongRupeesOrNull(): Long? =
    this?.setScale(0, RoundingMode.HALF_UP)?.toLong()

/** Units/quantity with Indian grouping, trailing zeros stripped. */
fun BigDecimal.quantityText(): String {
    val stripped = stripTrailingZeros()
    val decimals = maxOf(0, stripped.scale()).coerceAtMost(4)
    return formatIndianAmount(stripped, decimals = decimals, symbol = "")
}

private val DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val DATE_SHORT_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val INSTANT_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH)

fun LocalDate?.dateText(): String = this?.format(DATE_FORMAT) ?: UNKNOWN_VALUE

fun LocalDate.dateShortText(): String = format(DATE_SHORT_FORMAT)

fun Instant.instantText(): String =
    atZone(ZoneId.of("Asia/Kolkata")).format(INSTANT_FORMAT)

fun AssetClass.label(): String = when (this) {
    AssetClass.MUTUAL_FUND -> "Mutual fund"
    AssetClass.EQUITY -> "Stock"
    AssetClass.SGB -> "Gold (SGB)"
    AssetClass.EPF -> "EPF"
    AssetClass.PPF -> "PPF"
    AssetClass.NPS -> "NPS"
    AssetClass.FIXED_DEPOSIT -> "Fixed deposit"
    AssetClass.CASH -> "Cash"
    AssetClass.OTHER -> "Other"
}

/** Plain-words data-quality reasons for badges and notes. */
fun QualityReason.label(): String = when (this) {
    QualityReason.UNKNOWN_COST -> "purchase cost unknown"
    QualityReason.UNKNOWN_DATE -> "purchase date unknown"
    QualityReason.MISSING_PRICE -> "no current price"
    QualityReason.STALE_PRICE -> "price may be stale"
    QualityReason.DUPLICATE_SUSPECTED -> "possible duplicate"
    QualityReason.UNRECONCILED -> "not reconciled with statement"
    QualityReason.CORPORATE_ACTION_UNAPPLIED -> "corporate action not applied"
    QualityReason.OVERSOLD -> "sold more than held"
    QualityReason.MANUAL_ENTRY -> "entered manually"
}

/**
 * Share generated text (CSV exports) through the Android share sheet.
 * Nothing is written to storage and nothing leaves the phone until the
 * user picks a destination in the chooser.
 */
fun shareText(context: Context, title: String, text: String) {
    // FileProvider EXTRA_STREAM, never EXTRA_TEXT: a large ledger CSV
    // in a binder extra crashes with TransactionTooLargeException.
    val dir = java.io.File(context.cacheDir, "backup").apply { mkdirs() }
    val safeName = title.lowercase()
        .replace(Regex("[^a-z0-9]+"), "-").trim('-')
        .ifEmpty { "homefolio-export" } + ".csv"
    val file = java.io.File(dir, safeName)
    file.writeText(text)
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, title))
}
