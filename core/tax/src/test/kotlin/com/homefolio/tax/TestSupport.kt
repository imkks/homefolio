package com.homefolio.tax

import org.junit.jupiter.api.Assertions.assertEquals
import java.math.BigDecimal
import java.time.LocalDate

fun bd(s: String) = BigDecimal(s)
fun d(s: String): LocalDate = LocalDate.parse(s)

fun assertMoney(expected: String, actual: BigDecimal?) {
    assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected but was $actual")
}

/** Listed-equity lot with STT paid on both legs. */
fun equityLot(
    id: String = "eq1",
    acquired: String = "2023-01-10",
    sold: String = "2025-09-10",
    cost: String? = "400000",
    sale: String = "700000",
    quantity: String? = "100",
    fmv31Jan2018PerUnit: String? = null,
) = RealisedLot(
    id = id, assetClass = AssetClass.LISTED_EQUITY, name = "Example Ltd",
    isin = "INE000A01001", quantity = quantity?.let(::bd),
    acquisitionDate = acquired.let(::d), costTotal = cost?.let(::bd),
    saleDate = d(sold), saleConsiderationTotal = bd(sale),
    fmv31Jan2018PerUnit = fmv31Jan2018PerUnit?.let(::bd),
    sttPaidOnAcquisition = true, sttPaidOnTransfer = true,
)
