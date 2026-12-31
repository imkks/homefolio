package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Money
import com.homefolio.model.Sell
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Pinned known divergences from the Chavanni oracle (@82c60bf,
 * ledger/engine.py disposal slices). These need representation fields
 * Homefolio does not have yet, so they are NOT half-fixed here: each
 * test asserts Homefolio's current exact values and records the
 * oracle's exact values alongside, so the divergence can never drift
 * silently and the fix, when the fields land, has its expected values
 * ready. See core/ledger README "Known divergences".
 */
class KnownDivergencesTest {

    private val account: UUID = UUID.randomUUID()
    private val instrument: UUID = UUID.randomUUID()
    private var seq = 0L

    private fun meta(date: String) = EventMeta(
        id = UUID.randomUUID(),
        accountId = account,
        instrumentId = instrument,
        personId = null,
        businessDate = LocalDate.parse(date),
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
    )

    private fun buyOneAtTen(date: String) =
        Buy(meta(date), BigDecimal("1"), pricePerUnit = BigDecimal("10"))

    private fun bd(vararg values: String): List<BigDecimal> =
        values.map { BigDecimal(it) }

    @Test
    fun `proceeds net pool vs oracle gross fees stt slices known divergence`() {
        // Oracle (engine.py:7984-7994): gross sale amount, sell fees
        // and STT are three separate remaining-balance pools, each
        // paisa-allocated per slice. For gross 100.00, fees 0.51,
        // STT 0.11 over three 1-unit lots the oracle slices are
        //   sale_amount         [33.33, 33.34, 33.33]
        //   allocated_sell_fees [ 0.17,  0.17,  0.17]
        //   stt                 [ 0.04,  0.04,  0.03]
        // i.e. net of all three [33.12, 33.13, 33.13] (total 99.38).
        //
        // Homefolio has no gross-proceeds or STT field (Sell carries
        // net totalProceeds + fees, LotConsumption one
        // proceedsAllocated), so the single net pool 99.38 is
        // allocated instead: [33.13, 33.13, 33.12]. Same total, the
        // residual paisa lands on different slices. Fixing this needs
        // gross + STT representation on the sell and per-slice
        // gross/fees/STT on LotConsumption (plus ingest mapping);
        // until then this exact behaviour is pinned.
        val result = HoldingsProjector.project(
            listOf(
                buyOneAtTen("2024-01-01"),
                buyOneAtTen("2024-02-01"),
                buyOneAtTen("2024-03-01"),
                Sell(
                    meta("2024-06-01"), BigDecimal("3"),
                    totalProceeds = Money.of("99.38"),
                    fees = Money.of("0.51"),
                ),
            ),
        )
        val gain = result.realizedGains.single()
        assertEquals(BigDecimal("99.38"), gain.proceeds)
        assertEquals(
            bd("33.13", "33.13", "33.12"),
            gain.consumptions.map { it.proceedsAllocated },
        )
        assertEquals(
            bd("10.00", "10.00", "10.00"),
            gain.consumptions.map { it.costBasis },
        )
        assertEquals(
            bd("23.13", "23.13", "23.12"),
            gain.consumptions.map { it.gain },
        )
        assertEquals(BigDecimal("69.38"), gain.gain)
    }

    @Test
    fun `sub paisa proceeds final slice known divergence`() {
        // Oracle: the slice that closes a disposal takes the exact
        // remaining sale amount (engine.py:7984-7987), sub-paisa
        // included. Gross 99.995 over three 1-unit lots slices as
        // [33.33, 33.33, 33.335] — the final slice is sub-paisa and
        // the slices sum to 99.995.
        //
        // Homefolio rounds proceeds to the paisa before allocating
        // (Projection Sell branch), so 99.995 becomes 100.00 and
        // slices [33.33, 33.34, 33.33]. Carrying sub-paisa proceeds
        // needs a representation/policy decision across
        // RealizedGain/ClosedPosition/tax, not a local tweak; pinned
        // exactly until then.
        val result = HoldingsProjector.project(
            listOf(
                buyOneAtTen("2024-01-01"),
                buyOneAtTen("2024-02-01"),
                buyOneAtTen("2024-03-01"),
                Sell(
                    meta("2024-06-01"), BigDecimal("3"),
                    totalProceeds = Money.of("99.995"),
                ),
            ),
        )
        val gain = result.realizedGains.single()
        assertEquals(BigDecimal("100.00"), gain.proceeds)
        assertEquals(
            bd("33.33", "33.34", "33.33"),
            gain.consumptions.map { it.proceedsAllocated },
        )
        assertEquals(BigDecimal("70.00"), gain.gain)
    }

    @Test
    fun `sub paisa lot cost final slice known divergence`() {
        // Oracle: a full-lot take records the exact remaining cost
        // (engine.py full_lot branch), so a 3-unit lot costing
        // 10.004 sold one unit at a time records cost_amount
        // [3.33, 3.34, 3.334] — the exhausting slice is sub-paisa
        // and the slices sum to 10.004.
        //
        // Homefolio's costBasis is paisa-denominated: the exhausting
        // slice takes the residual against the lot's paisa-rounded
        // total, [3.33, 3.34, 3.33], summing to 10.00. Same
        // representation gap as the proceeds case; pinned exactly.
        val result = HoldingsProjector.project(
            listOf(
                Buy(
                    meta("2024-01-01"), BigDecimal("3"),
                    totalCost = Money.of("10.004"),
                ),
                Sell(meta("2024-02-01"), BigDecimal("1"), BigDecimal("20")),
                Sell(meta("2024-03-01"), BigDecimal("1"), BigDecimal("20")),
                Sell(meta("2024-04-01"), BigDecimal("1"), BigDecimal("20")),
            ),
        )
        assertEquals(
            bd("3.33", "3.34", "3.33"),
            result.realizedGains.map { it.costBasisKnown },
        )
        assertEquals(
            bd("16.67", "16.66", "16.67"),
            result.realizedGains.map { it.gain },
        )
        assertEquals(BigDecimal("50.00"), result.totalRealizedGainKnown)
        val closed = result.closedPositions.single()
        assertEquals(BigDecimal("60.00"), closed.proceeds)
        assertEquals(BigDecimal("10.00"), closed.costBasisKnown)
        assertEquals(BigDecimal("50.00"), closed.realisedGain)
    }
}
