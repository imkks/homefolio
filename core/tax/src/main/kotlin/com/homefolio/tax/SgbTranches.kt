package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** One Sovereign Gold Bond tranche: 8-year tenor, issued by RBI for the government. */
data class SgbTranche(
    val isin: String,
    val symbol: String,
    val issueDate: LocalDate,
    val maturityDate: LocalDate,
)

/**
 * SGB tranche table (67 tranches, 2015-I to 2023-24 Series IV) from
 * Chavanni's `sgb_tranches.csv`, whose rows cite RBI/NSE/BSE sources.
 * Used to work out the two exemption conditions the classifier needs:
 * held from original issue, and redeemed at maturity. Both stay
 * overridable per holding; unknown stays null, never assumed.
 */
object SgbTranches {

    private fun d(text: String): LocalDate = LocalDate.parse(text)

    val all: List<SgbTranche> = listOf(
        SgbTranche("IN0020150085", "SGBNOV23", d("2015-11-30"), d("2023-11-30")),
        SgbTranche("IN0020150101", "SGBFEB24", d("2016-02-08"), d("2024-02-08")),
        SgbTranche("IN0020150119", "SGBMAR24", d("2016-03-29"), d("2024-03-29")),
        SgbTranche("IN0020160027", "SGBAUG24", d("2016-08-05"), d("2024-08-05")),
        SgbTranche("IN0020160043", "SGBSEP24", d("2016-09-30"), d("2024-09-30")),
        SgbTranche("IN0020160076", "SGBNOV24", d("2016-11-17"), d("2024-11-17")),
        SgbTranche("IN0020160126", "SGBMAR25", d("2017-03-17"), d("2025-03-17")),
        SgbTranche("IN0020170018", "SGBMAY25", d("2017-05-12"), d("2025-05-12")),
        SgbTranche("IN0020170034", "SGBJUL25", d("2017-07-28"), d("2025-07-28")),
        SgbTranche("IN0020170059", "SGBOCT25", d("2017-10-16"), d("2025-10-16")),
        SgbTranche("IN0020170067", "SGBOCT25IV", d("2017-10-23"), d("2025-10-23")),
        SgbTranche("IN0020170075", "SGBOCT25V", d("2017-10-30"), d("2025-10-30")),
        SgbTranche("IN0020170083", "SGBNOV25VI", d("2017-11-06"), d("2025-11-06")),
        SgbTranche("IN0020170091", "SGBNOV25", d("2017-11-13"), d("2025-11-13")),
        SgbTranche("IN0020170109", "SGBNOV258", d("2017-11-20"), d("2025-11-20")),
        SgbTranche("IN0020170117", "SGBNOV25IX", d("2017-11-27"), d("2025-11-27")),
        SgbTranche("IN0020170125", "SGBDEC25", d("2017-12-04"), d("2025-12-04")),
        SgbTranche("IN0020170133", "SGBDEC25XI", d("2017-12-11"), d("2025-12-11")),
        SgbTranche("IN0020170141", "SGBDEC2512", d("2017-12-18"), d("2025-12-18")),
        SgbTranche("IN0020170158", "SGBDEC2513", d("2017-12-26"), d("2025-12-26")),
        SgbTranche("IN0020170166", "SGBJAN26", d("2018-01-01"), d("2026-01-01")),
        SgbTranche("IN0020180033", "SGBMAY26", d("2018-05-04"), d("2026-05-04")),
        SgbTranche("IN0020180249", "SGBOCT26", d("2018-10-23"), d("2026-10-23")),
        SgbTranche("IN0020180314", "SGBNOV26", d("2018-11-13"), d("2026-11-13")),
        SgbTranche("IN0020180389", "SGBDEC26", d("2019-01-01"), d("2027-01-01")),
        SgbTranche("IN0020180462", "SGBJAN27", d("2019-01-22"), d("2027-01-22")),
        SgbTranche("IN0020180561", "SGBFEB27", d("2019-02-12"), d("2027-02-12")),
        SgbTranche("IN0020190073", "SGBJUN27", d("2019-06-11"), d("2027-06-11")),
        SgbTranche("IN0020190081", "SGBJUL27", d("2019-07-16"), d("2027-07-16")),
        SgbTranche("IN0020190107", "SGBAUG27", d("2019-08-14"), d("2027-08-14")),
        SgbTranche("IN0020190115", "SGBSEP27", d("2019-09-17"), d("2027-09-17")),
        SgbTranche("IN0020190370", "SGBOCT27", d("2019-10-15"), d("2027-10-15")),
        SgbTranche("IN0020190388", "SGBOCT27VI", d("2019-10-30"), d("2027-10-30")),
        SgbTranche("IN0020190461", "SGBDC27VII", d("2019-12-10"), d("2027-12-10")),
        SgbTranche("IN0020190537", "SGBJ28VIII", d("2020-01-21"), d("2028-01-21")),
        SgbTranche("IN0020190545", "SGBFEB28IX", d("2020-02-11"), d("2028-02-11")),
        SgbTranche("IN0020190552", "SGBMAR28X", d("2020-03-11"), d("2028-03-11")),
        SgbTranche("IN0020200062", "SGBAPR28I", d("2020-04-28"), d("2028-04-28")),
        SgbTranche("IN0020200088", "SGBMAY28", d("2020-05-19"), d("2028-05-19")),
        SgbTranche("IN0020200104", "SGBJUN28", d("2020-06-16"), d("2028-06-16")),
        SgbTranche("IN0020200146", "SGBJUL28IV", d("2020-07-14"), d("2028-07-14")),
        SgbTranche("IN0020200161", "SGBAUG28V", d("2020-08-11"), d("2028-08-11")),
        SgbTranche("IN0020200195", "SGBSEP28VI", d("2020-09-08"), d("2028-09-08")),
        SgbTranche("IN0020200203", "SGBOC28VII", d("2020-10-20"), d("2028-10-20")),
        SgbTranche("IN0020200286", "SGBN28VIII", d("2020-11-18"), d("2028-11-18")),
        SgbTranche("IN0020200377", "SGBJAN29IX", d("2021-01-05"), d("2029-01-05")),
        SgbTranche("IN0020200385", "SGBJAN29X", d("2021-01-19"), d("2029-01-19")),
        SgbTranche("IN0020200393", "SGBFEB29XI", d("2021-02-09"), d("2029-02-09")),
        SgbTranche("IN0020200427", "SGBMR29XII", d("2021-03-09"), d("2029-03-09")),
        SgbTranche("IN0020210053", "SGBMAY29I", d("2021-05-25"), d("2029-05-25")),
        SgbTranche("IN0020210061", "SGBJUN29II", d("2021-06-01"), d("2029-06-01")),
        SgbTranche("IN0020210087", "SGBJU29III", d("2021-06-08"), d("2029-06-08")),
        SgbTranche("IN0020210111", "SGBJUL29IV", d("2021-07-20"), d("2029-07-20")),
        SgbTranche("IN0020210129", "SGBAUG29V", d("2021-08-17"), d("2029-08-17")),
        SgbTranche("IN0020210145", "SGBSEP29VI", d("2021-09-07"), d("2029-09-07")),
        SgbTranche("IN0020210178", "SGBNV29VII", d("2021-11-02"), d("2029-11-02")),
        SgbTranche("IN0020210228", "SGBD29VIII", d("2021-12-07"), d("2029-12-07")),
        SgbTranche("IN0020210236", "SGBJAN30IX", d("2022-01-18"), d("2030-01-18")),
        SgbTranche("IN0020210319", "SGBMAR30X", d("2022-03-08"), d("2030-03-08")),
        SgbTranche("IN0020220045", "SGBJUN30", d("2022-06-28"), d("2030-06-28")),
        SgbTranche("IN0020220078", "SGBAUG30", d("2022-08-30"), d("2030-08-30")),
        SgbTranche("IN0020220110", "SGBDE30III", d("2022-12-27"), d("2030-12-27")),
        SgbTranche("IN0020220169", "SGBMAR31IV", d("2023-03-14"), d("2031-03-14")),
        SgbTranche("IN0020230069", "SGBJUN31I", d("2023-06-27"), d("2031-06-27")),
        SgbTranche("IN0020230093", "SGBSEP31II", d("2023-09-20"), d("2031-09-20")),
        SgbTranche("IN0020230168", "SGBDE31III", d("2023-12-28"), d("2031-12-28")),
        SgbTranche("IN0020230184", "SGBFEB32IV", d("2024-02-21"), d("2032-02-21")),
    )

    private val byIsin: Map<String, SgbTranche> = all.associateBy { it.isin }
    private val bySymbol: Map<String, SgbTranche> = all.associateBy { it.symbol }

    fun lookup(isin: String?, symbol: String?): SgbTranche? =
        isin?.trim()?.uppercase()?.let { byIsin[it] }
            ?: symbol?.trim()?.uppercase()?.let { bySymbol[it] }

    /**
     * True when the acquisition date falls in the original-issue window
     * (subscription shortly before issue, allotment on/just after it);
     * false for a later secondary-market purchase; null when the date is
     * unknown or inconsistent with the tranche.
     */
    fun heldFromOriginalIssue(tranche: SgbTranche, acquisitionDate: LocalDate?): Boolean? =
        when {
            acquisitionDate == null -> null
            acquisitionDate.isBefore(tranche.issueDate.minusDays(30)) -> null
            !acquisitionDate.isAfter(tranche.issueDate.plusDays(7)) -> true
            else -> false
        }

    /**
     * True when the sale/redemption date is at maturity (proceeds can be
     * recorded a little late); false before maturity, including RBI
     * premature-redemption windows; null when unknown or long after.
     */
    fun redeemedAtMaturity(tranche: SgbTranche, saleDate: LocalDate?): Boolean? =
        when {
            saleDate == null -> null
            saleDate.isBefore(tranche.maturityDate) -> false
            !saleDate.isAfter(tranche.maturityDate.plusDays(90)) -> true
            else -> null
        }
    /**
     * Chavanni `sgb_accrued_interest`, line by line: coupon accrued
     * since the last half-yearly coupon date (every six months from
     * issue), for cleaning a dirty exchange price. Face value and
     * coupon rate are inputs: the tranche table above does not carry
     * them, and wiring this into price feeds is outside core/tax
     * (flagged). Zero on/before issue, after maturity, and on a
     * coupon date. Day count is actual days since the last coupon
     * date over 365 (oracle: face * coupon_pct/100 * days/365), NOT
     * half the coupon over the actual period length — the two differ
     * by ~10 paise mid-period in a leap-year half. Oracle
     * quantize(Decimal("0.01")) is HALF_EVEN.
     */
    fun accruedInterest(
        issueDate: LocalDate,
        maturityDate: LocalDate,
        faceValue: BigDecimal,
        couponRate: BigDecimal,
        on: LocalDate,
    ): BigDecimal {
        if (faceValue.signum() <= 0 || couponRate.signum() < 0) {
            return BigDecimal.ZERO
        }
        if (!on.isAfter(issueDate)) return BigDecimal.ZERO
        if (on.isAfter(maturityDate)) return BigDecimal.ZERO
        // Oracle add_months(issue, half_years * 6): each coupon date
        // is computed from issue, so month-end clamping never drifts.
        var halfYears = 0L
        while (!issueDate.plusMonths((halfYears + 1) * 6).isAfter(on)) {
            halfYears++
        }
        val lastCoupon = issueDate.plusMonths(halfYears * 6)
        val days = ChronoUnit.DAYS.between(lastCoupon, on)
        if (days <= 0L) return BigDecimal.ZERO
        return (faceValue * couponRate * BigDecimal(days))
            .divide(BigDecimal(365), 2, RoundingMode.HALF_EVEN)
    }

    /**
     * Chavanni `sgb_clean_price`: dirty price minus accrued coupon,
     * but only when the accrued coupon is positive and below the
     * price; otherwise the price stays as published.
     */
    fun cleanPrice(
        dirtyPrice: BigDecimal,
        issueDate: LocalDate,
        maturityDate: LocalDate,
        faceValue: BigDecimal,
        couponRate: BigDecimal,
        on: LocalDate,
    ): BigDecimal {
        val accrued = accruedInterest(
            issueDate, maturityDate, faceValue, couponRate, on,
        )
        return if (accrued.signum() > 0 && dirtyPrice > accrued) {
            dirtyPrice - accrued
        } else {
            dirtyPrice
        }
    }
}
