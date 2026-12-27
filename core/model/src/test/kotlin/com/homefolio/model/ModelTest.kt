package com.homefolio.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class MoneyTest {
    @Test fun `indian grouping lakh crore`() {
        assertEquals("₹1,23,456.78", Money.of("123456.78").formatIndian())
        assertEquals("₹12,34,567.80", Money.of("1234567.8").formatIndian())
        assertEquals("₹1,00,00,000.00", Money.of("10000000").formatIndian())
        assertEquals("₹999.00", Money.of("999").formatIndian())
        assertEquals("₹1,000.00", Money.of("1000").formatIndian())
        assertEquals("-₹1,234.50", Money.of("-1234.5").formatIndian())
        assertEquals("1,23,456", formatIndianAmount(BigDecimal("123456"), decimals = 0))
    }

    @Test fun `paisa rounding half up`() {
        assertEquals(BigDecimal("10.01"), Money.of("10.005").roundedToPaisa().amount)
        assertEquals(BigDecimal("10.00"), Money.of("10.004").roundedToPaisa().amount)
        assertEquals(1001L, Money.of("10.005").toPaise())
        assertEquals(Money.of("12.34"), Money.ofPaise(1234))
    }

    @Test fun `compact indian format`() {
        assertEquals("₹1.25 Cr", formatIndianCompact(BigDecimal("12500000")))
        assertEquals("₹3.4 L", formatIndianCompact(BigDecimal("340000")))
        assertEquals("₹500", formatIndianCompact(BigDecimal("500")))
        assertEquals("-₹2 Cr", formatIndianCompact(BigDecimal("-20000000")))
    }

    @Test fun `currency mismatch rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            Money.of("1") + Money.of("1", "USD")
        }
    }
}

class PersonTest {
    @Test fun `pan masking keeps only first three and last`() {
        assertEquals("ABC****F", PanMasking.mask("ABCDE1234F"))
        assertEquals("ABC****F", PanMasking.mask(" abcde1234f "))
        assertNull(PanMasking.mask(null))
        assertNull(PanMasking.mask("not-a-pan"))
        assertNull(PanMasking.mask(""))
    }

    @Test fun `person rejects raw pan`() {
        assertThrows(IllegalArgumentException::class.java) {
            Person(displayName = "A", panMasked = "ABCDE1234F")
        }
        // masked is fine
        Person(displayName = "A", panMasked = PanMasking.mask("ABCDE1234F"))
        Person(displayName = "A", panMasked = null)
    }

    @Test fun `pan scope family includes everyone, person only self`() {
        val id = UUID.randomUUID()
        assertTrue(PanScope.Family.includes(id))
        assertTrue(PanScope.Family.includes(null))
        assertTrue(PanScope.PersonScope(id).includes(id))
        assertFalse(PanScope.PersonScope(id).includes(UUID.randomUUID()))
        assertFalse(PanScope.PersonScope(id).includes(null))
    }
}

class DatesQualityTest {
    @Test fun `ist business date rolls over at midnight ist not utc`() {
        // 2026-01-01T19:00Z is 2026-01-02 00:30 IST
        assertEquals(
            LocalDate.of(2026, 1, 2),
            BusinessDates.toBusinessDate(Instant.parse("2026-01-01T19:00:00Z")),
        )
        assertEquals(
            LocalDate.of(2026, 1, 1),
            BusinessDates.toBusinessDate(Instant.parse("2026-01-01T18:29:00Z")),
        )
    }

    @Test fun `financial year`() {
        assertEquals(LocalDate.of(2026, 4, 1), BusinessDates.financialYearStart(LocalDate.of(2027, 2, 1)))
        assertEquals("FY 2026-27", BusinessDates.financialYearLabel(LocalDate.of(2026, 12, 25)))
        assertEquals("FY 2025-26", BusinessDates.financialYearLabel(LocalDate.of(2026, 3, 31)))
        // Century boundary pads to two digits, never "FY 2099-0".
        assertEquals("FY 2099-00", BusinessDates.financialYearLabel(LocalDate.of(2099, 6, 1)))
    }

    @Test fun `unknown cost and date are partial never complete`() {
        val q = DataQuality.of(cost = null, date = null)
        assertEquals(QualityState.PARTIAL, q.state)
        assertEquals(setOf(QualityReason.UNKNOWN_COST, QualityReason.UNKNOWN_DATE), q.reasons)
        assertTrue(DataQuality.of(BigDecimal.TEN, LocalDate.now()).isComplete)
    }

    @Test fun `quality merge worst wins`() {
        val merged = DataQuality.COMPLETE.merge(DataQuality.partial(QualityReason.UNKNOWN_COST))
        assertEquals(QualityState.PARTIAL, merged.state)
        val conflict = merged.merge(DataQuality(QualityState.CONFLICT))
        assertEquals(QualityState.CONFLICT, conflict.state)
    }
}

class LedgerEventModelTest {
    private fun meta() = EventMeta(accountId = UUID.randomUUID(), instrumentId = UUID.randomUUID())

    @Test fun `buy unknown cost is null not zero`() {
        val buy = Buy(meta(), quantity = BigDecimal("10"))
        assertNull(buy.resolvedTotalCost)
        assertNull(buy.unitCost)
    }

    @Test fun `buy cost includes fees, total takes precedence`() {
        val buy = Buy(meta(), BigDecimal("10"), pricePerUnit = BigDecimal("100"), fees = Money.of("5"))
        assertEquals(0, BigDecimal("1005").compareTo(buy.resolvedTotalCost!!.amount))
        val withTotal = buy.copy(totalCost = Money.of("999"))
        assertEquals(Money.of("999"), withTotal.resolvedTotalCost)
    }

    @Test fun `sell proceeds net of fees`() {
        val sell = Sell(meta(), BigDecimal("10"), pricePerUnit = BigDecimal("110"), fees = Money.of("5"))
        assertEquals(0, BigDecimal("1095").compareTo(sell.resolvedProceeds!!.amount))
        assertNull(Sell(meta(), BigDecimal("10")).resolvedProceeds)
    }

    @Test fun `invalid quantities and ratios rejected`() {
        assertThrows(IllegalArgumentException::class.java) { Buy(meta(), BigDecimal.ZERO) }
        assertThrows(IllegalArgumentException::class.java) { Sell(meta(), BigDecimal("-1")) }
        assertThrows(IllegalArgumentException::class.java) { Split(meta(), 1, 1) }
        assertThrows(IllegalArgumentException::class.java) { Bonus(meta(), 0, 1) }
    }

    @Test fun `split and bonus factors`() {
        assertEquals(0, BigDecimal("2").compareTo(Split(meta(), 2, 1).factor))
        assertEquals(0, BigDecimal("0.5").compareTo(Split(meta(), 1, 2).factor))
        assertEquals(0, BigDecimal("2").compareTo(Bonus(meta(), 1, 1).factor))
        assertEquals(0, BigDecimal("1.5").compareTo(Bonus(meta(), 1, 2).factor))
    }

    @Test fun `dedup identity includes occurrence index`() {
        val m = meta().copy(dedupKey = "cas:abc", occurrenceIndex = 2)
        assertEquals("cas:abc#2", m.dedupIdentity)
        assertNull(meta().dedupIdentity)
    }

    @Test fun `negative totals and fees rejected`() {
        // A negative totalCost/fees silently manufactured negative
        // invested amounts and inflated gains; pricePerUnit was the
        // only field validated before the audit.
        assertThrows(IllegalArgumentException::class.java) {
            Buy(meta(), BigDecimal("10"), totalCost = Money.of("-100"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Buy(meta(), BigDecimal("10"), BigDecimal("100"), fees = Money.of("-5"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Sell(meta(), BigDecimal("10"), totalProceeds = Money.of("-100"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            OpeningLot(meta(), BigDecimal("10"), totalCost = Money.of("-1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TransferIn(meta(), BigDecimal("10"), totalCost = Money.of("-1"))
        }
    }

    @Test fun `instrument isin validation`() {
        Instrument(assetClass = AssetClass.EQUITY, name = "X", isin = "INE002A01018")
        assertThrows(IllegalArgumentException::class.java) {
            Instrument(assetClass = AssetClass.EQUITY, name = "X", isin = "bad")
        }
    }
}
