package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class AuditV044Test {
    private val account = UUID.randomUUID()
    private val instrument = UUID.randomUUID()
    private var seq = 0L
    private fun meta(date: String?, personId: UUID? = null) = EventMeta(
        accountId = account, instrumentId = instrument, personId = personId,
        businessDate = date?.let { LocalDate.parse(it) },
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
    )
    private fun bd(expected: String, actual: BigDecimal?) =
        assertTrue(actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected was $actual")

    @Test fun `bonus is separate nil cost lot dated credit date`() {
        val r = HoldingsProjector.project(listOf(
            Buy(meta("2024-01-01"), BigDecimal("10"), BigDecimal("100")),
            Bonus(meta("2024-06-01"), 1, 1),
        ))
        val lots = r.holdings.single().lots
        assertEquals(2, lots.size)
        bd("1000", lots[0].totalCostRemaining)
        bd("0", lots[1].totalCostRemaining)
        assertEquals(LocalDate.of(2024, 6, 1), lots[1].acquiredDate)
        assertTrue(lots[1].isBonusLot)
    }

    @Test fun `bonus whole unit floor for equity fractional for mf`() {
        val events = listOf(
            Buy(meta("2024-01-01"), BigDecimal("7"), BigDecimal("100")),
            Bonus(meta("2024-06-01"), 1, 2),
        )
        bd("10", HoldingsProjector.project(
            events, wholeUnitInstrumentIds = setOf(instrument),
        ).holdings.single().quantity)
        bd("10.5", HoldingsProjector.project(events).holdings.single().quantity)
    }

    @Test fun `split carries split date and original date`() {
        val r = HoldingsProjector.project(listOf(
            Buy(meta("2020-01-01"), BigDecimal("10"), BigDecimal("100")),
            Split(meta("2024-01-01"), 2, 1),
            Sell(meta("2024-06-01"), BigDecimal("5"), BigDecimal("80")),
        ))
        val c = r.realizedGains.single().consumptions.single()
        assertEquals(LocalDate.of(2020, 1, 1), c.acquiredDate)
        assertEquals(LocalDate.of(2024, 1, 1), c.splitDate)
    }

    @Test fun `unknown acquisition date stays null`() {
        val r = HoldingsProjector.project(listOf(
            OpeningLot(meta("2024-01-01"), BigDecimal("10"),
                costPerUnit = BigDecimal("50"), acquiredDate = null),
            TransferIn(meta("2024-02-01"), BigDecimal("5"),
                costPerUnit = BigDecimal("60"), acquiredDate = null),
        ))
        assertTrue(r.holdings.single().lots.all { it.acquiredDate == null })
    }

    @Test fun `fifo key ignores person attribution`() {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val r = HoldingsProjector.project(listOf(
            Buy(meta("2024-01-01", alice), BigDecimal("10"), BigDecimal("100")),
            Buy(meta("2024-02-01", null), BigDecimal("10"), BigDecimal("200")),
            Sell(meta("2024-06-01", bob), BigDecimal("15"), BigDecimal("300")),
        ))
        // One queue: oldest lot first regardless of person labels.
        val consumptions = r.realizedGains.single().consumptions
        assertEquals(alice, consumptions[0].personId)
        assertNull(consumptions[1].personId)
        bd("5", r.holdings.single().quantity)
    }

    @Test fun `person scope reports unattributed excluded count`() {
        val alice = UUID.randomUUID()
        val r = HoldingsProjector.project(
            listOf(
                Buy(meta("2024-01-01", alice), BigDecimal("10"), BigDecimal("100")),
                Buy(meta("2024-01-02", null), BigDecimal("5"), BigDecimal("100")),
            ),
            scope = PanScope.PersonScope(alice),
        )
        assertEquals(1, r.unattributedExcludedCount)
    }
}
