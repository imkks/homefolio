package com.homefolio.app.feature.datahealth

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.Person
import com.homefolio.model.Sell
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Critique fixes: person match, incomplete oversold/proceeds, ids. */
class DataHealthCritiqueFixTest {

    private val asOf: LocalDate = LocalDate.of(2026, 12, 25)
    private val ownerId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val accountId = UUID.fromString("00000000-0000-4000-8000-000000000011")
    private val instrument = Instrument(
        id = UUID.fromString("00000000-0000-4000-8000-000000000021"),
        assetClass = AssetClass.EQUITY,
        name = "Example Ltd",
        symbol = "EXAMPLE",
    )
    private var nextId = 200

    private fun meta(person: UUID?, date: LocalDate) = EventMeta(
        id = UUID.fromString(
            "00000000-0000-4000-8000-" +
                (nextId++).toString().padStart(12, '0'),
        ),
        accountId = accountId,
        instrumentId = instrument.id,
        personId = person,
        businessDate = date,
        recordedAt = Instant.parse("2026-12-25T00:00:00Z"),
    )

    private fun data(events: List<com.homefolio.model.LedgerEvent>) =
        PortfolioData(
            people = listOf(Person(id = ownerId, displayName = "Owner")),
            accounts = listOf(
                Account(
                    id = accountId,
                    personId = ownerId,
                    type = AccountType.DEMAT,
                    label = "Demat",
                    identifierMasked = "••••••4821",
                ),
            ),
            instruments = listOf(instrument),
            events = events,
            prices = mapOf(
                instrument.id to PriceQuote(
                    instrumentId = instrument.id,
                    pricePerUnit = BigDecimal("150"),
                    asOfDate = asOf,
                ),
            ),
        )

    private fun buy(person: UUID?, quantity: String = "10") = Buy(
        meta = meta(person, asOf.minusYears(1)),
        quantity = BigDecimal(quantity),
        totalCost = Money(BigDecimal("10000")),
    )

    @Test
    fun `duplicate match uses effective owner person`() {
        // Same entry twice: once filed under the owner, once with
        // no person. Owner-first attribution makes them one
        // duplicate cluster.
        val report = DataHealth.compute(
            data(listOf(buy(ownerId), buy(null))),
            asOf = asOf,
        )
        assertEquals(1, report.countOf(DataHealthKind.POSSIBLE_DUPLICATE))
    }

    @Test
    fun `sale proceeds unknown counts the open line incomplete`() {
        val sell = Sell(
            meta = meta(ownerId, asOf.minusMonths(1)),
            quantity = BigDecimal("4"),
            totalProceeds = null,
        )
        val report = DataHealth.compute(
            data(listOf(buy(ownerId), sell)),
            asOf = asOf,
        )
        assertEquals(
            1,
            report.countOf(DataHealthKind.SALE_PROCEEDS_UNKNOWN),
        )
        assertEquals(1, report.incompleteHoldings)
    }

    @Test
    fun `oversold counts the open line incomplete`() {
        val sell = Sell(
            meta = meta(ownerId, asOf.minusMonths(1)),
            quantity = BigDecimal("14"),
            totalProceeds = Money(BigDecimal("2100")),
        )
        val report = DataHealth.compute(
            data(listOf(buy(ownerId), sell)),
            asOf = asOf,
        )
        assertTrue(report.countOf(DataHealthKind.OVERSOLD) >= 1)
        assertTrue(report.incompleteHoldings >= 1)
    }

    @Test
    fun `item ids are unique even when a signal repeats`() {
        val fact = Alerts.StatementFact(
            sourceKind = "CAMS_CAS",
            latestImportDate = null,
        )
        val report = DataHealth.compute(
            data(listOf(buy(ownerId))),
            asOf = asOf,
            statementFacts = listOf(fact, fact),
        )
        val ids = report.groups.flatMap { it.items }.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
