package com.homefolio.ledger

import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Instrument
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import com.homefolio.model.Sell
import com.homefolio.model.Split
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Synthetic fix-round-2 tests: PAN pooling, account-owner
 * attribution (speculative + realised slices), duplicate
 * corporate-action price dedup, person-scope reconciliation.
 */
class OverviewRound2Test {

    private val owner = UUID.randomUUID()
    private val spouse = UUID.randomUUID()
    private val broker = UUID.randomUUID()
    private val demat = UUID.randomUUID()
    private val spouseDemat = UUID.randomUUID()
    private val folio = UUID.randomUUID()
    private val stock = UUID.randomUUID()
    private var seq = 0L

    private val instrument = Instrument(stock, AssetClass.EQUITY, "Stock")
    private val accounts = listOf(
        Account(broker, owner, AccountType.DEMAT, "Broker"),
        Account(demat, owner, AccountType.DEMAT, "Demat"),
        Account(spouseDemat, spouse, AccountType.DEMAT, "Spouse demat"),
        Account(folio, owner, AccountType.MF_FOLIO, "Folio"),
    )
    private val context = ProjectionContext.from(listOf(instrument), accounts)

    private fun meta(
        date: String,
        accountId: UUID,
        personId: UUID? = owner,
        source: EventSource = EventSource.BROKER_IMPORT,
    ) = EventMeta(
        accountId = accountId,
        instrumentId = stock,
        personId = personId,
        businessDate = LocalDate.parse(date),
        recordedAt = Instant.ofEpochSecond(1_700_000_000 + seq++),
        source = source,
    )

    private fun buy(
        qty: String, price: String, date: String, accountId: UUID,
        personId: UUID? = owner,
    ) = Buy(meta(date, accountId, personId), BigDecimal(qty), BigDecimal(price))

    private fun sell(
        qty: String, price: String, date: String, accountId: UUID,
        personId: UUID? = owner,
        source: EventSource = EventSource.BROKER_IMPORT,
    ) = Sell(meta(date, accountId, personId, source), BigDecimal(qty), BigDecimal(price))

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    @Test fun `disposal pools same person demat accounts own first`() {
        // Tradebook buy sits in the broker account; the CAS demat
        // debit sells from the demat account. Same PAN, same
        // shares: no oversell, gain from the broker lot.
        val result = HoldingsProjector.project(
            listOf(
                buy("100", "10", "2024-01-01", broker),
                sell(
                    "60", "15", "2024-06-01", demat,
                    source = EventSource.CAS_IMPORT,
                ),
            ),
            context = context,
        )
        assertEquals(1, result.holdings.size)
        assertEquals(broker, result.holdings[0].key.accountId)
        assertBd("40", result.holdings[0].quantity)
        assertBd("300", result.realizedGains[0].gain)
        assertEquals(
            broker,
            result.realizedGains[0].consumptions[0].accountId,
        )
        assertTrue(result.issues.none { it.reason == QualityReason.OVERSOLD })
    }

    @Test fun `pooling never crosses people or into folios`() {
        val result = HoldingsProjector.project(
            listOf(
                buy("100", "10", "2024-01-01", broker),
                sell("60", "15", "2024-06-01", spouseDemat, personId = spouse),
                sell("10", "15", "2024-06-02", folio),
            ),
            context = context,
        )
        // Owner's broker holding untouched by either disposal.
        val held = result.holdings.single { it.key.accountId == broker }
        assertBd("100", held.quantity)
        assertEquals(
            2,
            result.issues.count { it.reason == QualityReason.OVERSOLD },
        )
        // Oversold excess is attributed to the disposal account's
        // owner, so it lands in that person's tax, not nowhere.
        val spouseGain = result.realizedGains[0]
        assertEquals(spouse, spouseGain.consumptions[0].personId)
        assertNull(spouseGain.gain)
    }

    @Test fun `speculative match belongs to account owner not buy person`() {
        val result = HoldingsProjector.project(
            listOf(
                buy("10", "100", "2024-06-03", broker, personId = spouse),
                sell("10", "110", "2024-06-03", broker, personId = spouse),
            ),
            context = context,
        )
        assertEquals(1, result.speculativeMatches.size)
        assertEquals(owner, result.speculativeMatches[0].personId)
        assertBd("100", result.speculativeMatches[0].gain)
        // Person scope: owner's, not spouse's.
        val spouseScope = HoldingsProjector.project(
            listOf(
                buy("10", "100", "2024-06-03", broker, personId = spouse),
                sell("10", "110", "2024-06-03", broker, personId = spouse),
            ),
            scope = PanScope.PersonScope(spouse),
            context = context,
        )
        assertTrue(spouseScope.speculativeMatches.isEmpty())
    }

    @Test fun `speculative falls back to attributed person then unattributed`() {
        val unknownAccount = UUID.randomUUID()
        val attributed = HoldingsProjector.project(
            listOf(
                buy("10", "100", "2024-06-03", unknownAccount, personId = spouse),
                sell("10", "110", "2024-06-03", unknownAccount, personId = null),
            ),
            context = context,
        )
        assertEquals(spouse, attributed.speculativeMatches[0].personId)
        val unattributed = HoldingsProjector.project(
            listOf(
                buy("10", "100", "2024-06-03", unknownAccount, personId = null),
                sell("10", "110", "2024-06-03", unknownAccount, personId = null),
            ),
            context = context,
        )
        assertNull(unattributed.speculativeMatches[0].personId)
    }

    @Test fun `realised slice attribution follows account owner`() {
        val events = listOf(
            buy("10", "100", "2024-01-01", broker, personId = spouse),
            sell("10", "150", "2024-06-01", broker, personId = spouse),
        )
        val family = HoldingsProjector.project(events, context = context)
        assertEquals(owner, family.realizedGains[0].consumptions[0].personId)
        val ownerScope = HoldingsProjector.project(
            events, scope = PanScope.PersonScope(owner), context = context,
        )
        assertBd("500", ownerScope.realizedGains[0].gain)
        val spouseScope = HoldingsProjector.project(
            events, scope = PanScope.PersonScope(spouse), context = context,
        )
        assertTrue(spouseScope.realizedGains.isEmpty())
    }

    @Test fun `duplicate corporate action near dates dedups for prices`() {
        val actions = canonicalPriceCorporateActions(
            listOf(
                Split(meta("2024-06-05", broker), 2, 1),
                // Same split, credit date in the demat account.
                Split(meta("2024-06-24", demat), 4, 2),
                // A 1:1 bonus in the same window is a different action.
                Bonus(meta("2024-06-10", broker), 1, 1),
                // A genuine repeat a year later counts again.
                Split(meta("2025-06-05", broker), 2, 1),
            ),
        ).getValue(stock)
        assertEquals(3, actions.size)
        assertEquals(LocalDate.of(2024, 6, 5), actions[0].date)
        assertEquals(false, actions[0].isBonus)
        assertEquals(true, actions[1].isBonus)
        assertEquals(LocalDate.of(2025, 6, 5), actions[2].date)
    }

    @Test fun `value history adjusts pre split price once despite duplicate actions`() {
        val events = listOf(
            buy("10", "100", "2024-01-02", broker),
            Split(meta("2024-02-01", broker), 2, 1),
            Split(meta("2024-02-15", demat), 2, 1),
        )
        val series = PortfolioAnalytics.valueSeries(
            events = events,
            prices = listOf(
                DatedPrice(stock, LocalDate.of(2024, 1, 2), BigDecimal("100")),
            ),
            from = LocalDate.of(2024, 1, 2),
            to = LocalDate.of(2024, 3, 1),
            context = context,
        )
        // 20 post-split shares x 50 adjusted price = 1000, not 500.
        assertBd("1000", series.last().knownValue)
    }

    @Test fun `person scopes plus unattributed reconcile to family`() {
        val unknownAccount = UUID.randomUUID()
        val events = listOf(
            buy("10", "100", "2024-01-01", broker, personId = spouse),
            buy("5", "100", "2024-01-01", spouseDemat, personId = null),
            buy("7", "100", "2024-01-01", unknownAccount, personId = null),
        )
        val family = HoldingsProjector.project(events, context = context)
        val familyQty = family.holdings.fold(BigDecimal.ZERO) { a, h -> a + h.quantity }
        fun personQty(personId: UUID): BigDecimal =
            HoldingsProjector.project(
                events, scope = PanScope.PersonScope(personId), context = context,
            ).holdings.fold(BigDecimal.ZERO) { a, h -> a + h.quantity }
        val unattributedQty = family.holdings
            .flatMap { it.lots }
            .filter { it.personId == null }
            .fold(BigDecimal.ZERO) { a, lot -> a + lot.quantityRemaining }
        assertBd("22", familyQty)
        assertBd("10", personQty(owner))
        assertBd("5", personQty(spouse))
        assertBd("7", unattributedQty)
        assertBd(
            "22",
            personQty(owner) + personQty(spouse) + unattributedQty,
        )
    }

    @Test fun `intraday set from context nets in every projection`() {
        // The shared context is what DataHealth/ValueHistory/etc.
        // now pass: same-day equity trades net, older lots stand.
        val events = listOf(
            buy("50", "10", "2024-01-01", broker),
            buy("10", "20", "2024-06-03", broker),
            sell("10", "25", "2024-06-03", broker),
        )
        val result = HoldingsProjector.project(events, context = context)
        assertBd("50", result.holdings[0].quantity)
        assertEquals(1, result.speculativeMatches.size)
        assertTrue(result.realizedGains.isEmpty())
    }
}
