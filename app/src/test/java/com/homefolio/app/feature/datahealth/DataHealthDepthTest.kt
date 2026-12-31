package com.homefolio.app.feature.datahealth

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.data.repository.ImportBatch
import com.homefolio.app.data.repository.ImportBatchStatus
import com.homefolio.ingest.SourceKind
import com.homefolio.app.feature.healthdepth.Alerts
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import com.homefolio.model.Sell
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Stream E depth signals added to DataHealth.compute. */
class DataHealthDepthTest {

    private val asOf: LocalDate = LocalDate.of(2026, 12, 28)
    private val personId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val otherId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val accountId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000011")
    private var nextId = 100

    private fun id(): UUID =
        UUID.fromString("00000000-0000-4000-8000-" + (nextId++).toString().padStart(12, '0'))

    private fun meta(
        instrument: Instrument,
        date: LocalDate? = asOf.minusYears(1),
        account: UUID = accountId,
        person: UUID? = personId,
    ) = EventMeta(
        id = id(),
        accountId = account,
        instrumentId = instrument.id,
        personId = person,
        businessDate = date,
        recordedAt = Instant.parse("2026-12-28T00:00:00Z"),
    )

    private fun baseData(
        instruments: List<Instrument>,
        events: List<com.homefolio.model.LedgerEvent>,
        accounts: List<Account> = listOf(
            Account(accountId, personId, AccountType.DEMAT, "Demat", identifierMasked = "••••4821"),
        ),
        people: List<Person> = listOf(Person(personId, "Keshav")),
        prices: Map<UUID, PriceQuote> = instruments.associate {
            it.id to PriceQuote(it.id, BigDecimal(100), asOfDate = asOf)
        },
    ) = PortfolioData(
        people = people,
        accounts = accounts,
        instruments = instruments,
        events = events,
        prices = prices,
    )

    @Test
    fun `oversold and sale proceeds unknown are listed`() {
        val equity = Instrument(id(), AssetClass.EQUITY, "Reliance", symbol = "RELIANCE")
        val data = baseData(
            instruments = listOf(equity),
            events = listOf(
                Buy(meta(equity), BigDecimal(10), totalCost = Money(BigDecimal(1000))),
                Sell(
                    meta(equity, asOf.minusMonths(1)),
                    BigDecimal(15),
                    totalProceeds = null,
                ),
                Buy(
                    meta(equity, asOf.minusDays(1)),
                    BigDecimal(20),
                    totalCost = Money(BigDecimal(2000)),
                ),
            ),
        )
        val report = DataHealth.compute(data, asOf)
        assertEquals(1, report.countOf(DataHealthKind.OVERSOLD))
        assertEquals(1, report.countOf(DataHealthKind.SALE_PROCEEDS_UNKNOWN))
        // Depth items count toward holdings affected, not only
        // the per-holding groups: never "across 0 holdings"
        // above a non-empty list.
        assertEquals(1, report.holdingsChecked)
        assertEquals(1, report.holdingsAffected)
    }

    @Test
    fun `stale balance and statement due are listed`() {
        val epf = Instrument(id(), AssetClass.EPF, "EPF account")
        val data = baseData(
            instruments = listOf(epf),
            events = listOf(
                OpeningLot(
                    meta(epf, asOf.minusYears(2)),
                    BigDecimal.ONE,
                    totalCost = Money(BigDecimal(100000)),
                    acquiredDate = asOf.minusYears(2),
                ),
            ),
            prices = mapOf(
                epf.id to PriceQuote(
                    epf.id, BigDecimal(108000), asOfDate = asOf.minusYears(2),
                ),
            ),
        )
        val report = DataHealth.compute(
            data,
            asOf,
            statementFacts = listOf(
                Alerts.StatementFact("cas_cams", asOf.minusDays(90)),
            ),
        )
        assertEquals(1, report.countOf(DataHealthKind.BALANCE_STALE))
        assertEquals(1, report.countOf(DataHealthKind.STATEMENT_STALE))
    }

    @Test
    fun `owner mismatch and people suggestions are listed`() {
        val equity = Instrument(id(), AssetClass.EQUITY, "Reliance", symbol = "RELIANCE")
        val data = baseData(
            instruments = listOf(equity),
            events = listOf(
                Buy(
                    meta(equity, person = otherId),
                    BigDecimal(10),
                    totalCost = Money(BigDecimal(1000)),
                ),
            ),
            people = listOf(
                Person(personId, "Keshav Kumar", panMasked = "ABC****F"),
                Person(otherId, "Keshav K", panMasked = "ABC****F"),
            ),
        )
        val report = DataHealth.compute(data, asOf)
        assertEquals(1, report.countOf(DataHealthKind.OWNER_MISMATCH))
        assertTrue(report.countOf(DataHealthKind.PEOPLE_SUGGESTION) >= 1)
        assertEquals(1, report.holdingsAffected)
    }

    @Test
    fun `isin link suggestion for similar names`() {
        val withIsin = Instrument(
            id(), AssetClass.EQUITY, "Reliance Industries",
            isin = "INE002A01018", symbol = "RELIANCE",
        )
        val withoutIsin = Instrument(
            id(), AssetClass.EQUITY, "Reliance Industries Ltd",
            symbol = "RELIANCE",
        )
        val otherAccount = UUID.fromString("00000000-0000-4000-8000-000000000012")
        val data = baseData(
            instruments = listOf(withIsin, withoutIsin),
            accounts = listOf(
                Account(accountId, personId, AccountType.DEMAT, "Demat", identifierMasked = "••••4821"),
                Account(otherAccount, personId, AccountType.DEMAT, "Demat 2", identifierMasked = "••••9999"),
            ),
            events = listOf(
                Buy(meta(withIsin), BigDecimal(10), totalCost = Money(BigDecimal(1000))),
                Buy(
                    meta(withoutIsin, account = otherAccount),
                    BigDecimal(5),
                    totalCost = Money(BigDecimal(500)),
                ),
            ),
        )
        val report = DataHealth.compute(data, asOf)
        assertEquals(1, report.countOf(DataHealthKind.ISIN_LINK_SUGGESTION))
    }
    @Test
    fun `statement facts carry no fabricated coverage periods`() {
        fun batch(at: String) = ImportBatch(
            id = id(), source = SourceKind.CAMS_CAS, fileName = null,
            createdAt = Instant.parse(at),
            status = ImportBatchStatus.COMMITTED,
            newCount = 0, duplicateCount = 0, conflictCount = 0,
            needsReviewCount = 0,
        )
        val facts = statementFactsFrom(
            listOf(
                batch("2026-01-10T00:00:00Z"),
                batch("2026-06-10T00:00:00Z"),
            ),
        )
        // Import days are not coverage: no gap may be derived.
        assertEquals(emptyList<Pair<LocalDate, LocalDate>>(), facts.single().coverage)
        assertEquals(LocalDate.of(2026, 6, 10), facts.single().latestImportDate)
    }

}
