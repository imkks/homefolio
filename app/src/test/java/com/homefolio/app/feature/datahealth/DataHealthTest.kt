package com.homefolio.app.feature.datahealth

import com.homefolio.app.data.feeds.SourceMatchStats
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.RequestOutcome
import com.homefolio.feeds.RequestPurpose
import com.homefolio.feeds.SentIdentifier
import com.homefolio.app.data.sample.SampleData
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.Person
import com.homefolio.model.QualityReason
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DataHealthTest {

    private val asOf: LocalDate = LocalDate.of(2026, 12, 25)
    private val personId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val otherPersonId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val accountId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000011")
    private val recordedAt: Instant = Instant.parse("2026-12-25T00:00:00Z")
    private var nextId = 100

    private fun id(): UUID =
        UUID.fromString("00000000-0000-4000-8000-" + (nextId++).toString().padStart(12, '0'))

    private fun person(person: UUID = personId) =
        Person(id = person, displayName = "Keshav")

    private fun account(
        account: UUID = accountId,
        owner: UUID = personId,
        masked: String? = "••••••4821",
    ) = Account(
        id = account,
        personId = owner,
        type = AccountType.DEMAT,
        label = "Keshav — Demat",
        identifierMasked = masked,
    )

    private fun equity(symbol: String? = "RELIANCE", isin: String? = null) = Instrument(
        id = id(),
        assetClass = AssetClass.EQUITY,
        name = "Reliance Industries",
        isin = isin,
        symbol = symbol,
    )

    private fun fund(schemeCode: String? = "122639", isin: String? = null) = Instrument(
        id = id(),
        assetClass = AssetClass.MUTUAL_FUND,
        name = "Parag Parikh Flexi Cap Fund",
        isin = isin,
        schemeCode = schemeCode,
    )

    private fun meta(
        instrument: Instrument,
        date: LocalDate? = asOf.minusYears(1),
        account: UUID = accountId,
        person: UUID? = personId,
        dedupKey: String? = null,
        occurrenceIndex: Int = 0,
        quality: DataQuality = DataQuality.COMPLETE,
    ) = EventMeta(
        id = id(),
        accountId = account,
        instrumentId = instrument.id,
        personId = person,
        businessDate = date,
        recordedAt = recordedAt,
        dedupKey = dedupKey,
        occurrenceIndex = occurrenceIndex,
        quality = quality,
    )

    private fun buy(
        instrument: Instrument,
        quantity: String = "10",
        totalCost: String? = "10000",
        date: LocalDate? = asOf.minusYears(1),
        account: UUID = accountId,
        person: UUID? = personId,
        dedupKey: String? = null,
        occurrenceIndex: Int = 0,
        quality: DataQuality = DataQuality.COMPLETE,
    ) = Buy(
        meta = meta(instrument, date, account, person, dedupKey, occurrenceIndex, quality),
        quantity = BigDecimal(quantity),
        totalCost = totalCost?.let { Money(BigDecimal(it)) },
    )

    private fun price(
        instrument: Instrument,
        price: String = "1500",
        priceDate: LocalDate? = asOf,
    ) = instrument.id to PriceQuote(
        instrumentId = instrument.id,
        pricePerUnit = BigDecimal(price),
        asOfDate = priceDate,
    )

    private fun data(
        instruments: List<Instrument>,
        events: List<LedgerEvent>,
        prices: Map<UUID, PriceQuote> = emptyMap(),
        accounts: List<Account> = listOf(account()),
        people: List<Person> = listOf(person()),
    ) = PortfolioData(
        people = people,
        accounts = accounts,
        instruments = instruments,
        events = events,
        prices = prices,
    )

    private fun compute(
        portfolio: PortfolioData,
        scope: PanScope = PanScope.Family,
        today: LocalDate = asOf,
        classified: Set<UUID> = emptySet(),
    ) = DataHealth.compute(
        data = portfolio,
        asOf = asOf,
        scope = scope,
        today = today,
        taxClassifiedInstrumentIds = classified,
    )

    @Test
    fun `empty portfolio is all clear with nothing checked`() {
        val report = compute(PortfolioData())
        assertTrue(report.isAllClear)
        assertEquals(0, report.totalItems)
        assertEquals(0, report.holdingsChecked)
        assertEquals(0, report.incompleteHoldings)
    }

    @Test
    fun `complete priced equity with symbol needs no attention`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(buy(instrument)),
                prices = mapOf(price(instrument)),
            ),
        )
        assertTrue(report.isAllClear, "groups: ${report.groups}")
        assertEquals(1, report.holdingsChecked)
    }

    @Test
    fun `unknown cost date price and identifier group on one holding`() {
        val instrument = equity(symbol = null)
        val opening = OpeningLot(
            meta = meta(instrument, date = null),
            quantity = BigDecimal("125"),
            costPerUnit = null,
            totalCost = null,
            acquiredDate = null,
        )
        val report = compute(data(listOf(instrument), listOf(opening)))

        assertEquals(1, report.countOf(DataHealthKind.UNKNOWN_COST))
        assertEquals(1, report.countOf(DataHealthKind.UNKNOWN_DATE))
        assertEquals(1, report.countOf(DataHealthKind.MISSING_PRICE))
        assertEquals(1, report.countOf(DataHealthKind.MISSING_IDENTIFIER))
        assertEquals(4, report.totalItems)
        assertEquals(1, report.holdingsAffected)
        assertEquals(1, report.incompleteHoldings)
        // Groups come out in display order, counts attached.
        assertEquals(
            listOf(
                DataHealthKind.UNKNOWN_COST,
                DataHealthKind.UNKNOWN_DATE,
                DataHealthKind.MISSING_PRICE,
                DataHealthKind.MISSING_IDENTIFIER,
            ),
            report.groups.map { it.kind },
        )
        val costItem = report.groups.first().items.single()
        assertEquals(
            DataHealthTarget.Holding("${instrument.id}|$accountId"),
            costItem.target,
        )
        assertEquals(0, BigDecimal("125").compareTo(costItem.quantityAffected))
        assertEquals(0, BigDecimal("125").compareTo(costItem.quantityTotal))
    }

    @Test
    fun `partial unknown cost reports only the affected quantity`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(
                    buy(instrument, quantity = "10", totalCost = "10000"),
                    buy(
                        instrument,
                        quantity = "5",
                        totalCost = null,
                        date = asOf.minusMonths(6),
                    ),
                ),
                prices = mapOf(price(instrument)),
            ),
        )
        val item = report.groups
            .first { it.kind == DataHealthKind.UNKNOWN_COST }
            .items.single()
        assertEquals(0, BigDecimal("5").compareTo(item.quantityAffected))
        assertEquals(0, BigDecimal("15").compareTo(item.quantityTotal))
        assertTrue(item.detail.startsWith("Part of this holding"))
        assertEquals(1, report.incompleteHoldings)
    }

    @Test
    fun `stale boundary future dated and undated prices`() {
        val fresh = equity()
        val stale = equity()
        val future = equity()
        val undated = equity()
        val instruments = listOf(fresh, stale, future, undated)
        val report = compute(
            data(
                instruments = instruments,
                events = instruments.mapIndexed { index, instrument ->
                    buy(instrument, date = asOf.minusYears(1).minusDays(index.toLong()))
                },
                prices = mapOf(
                    // Two days old is still fresh (weekend allowance).
                    price(fresh, priceDate = asOf.minusDays(2)),
                    price(stale, priceDate = asOf.minusDays(3)),
                    price(future, priceDate = asOf.plusDays(1)),
                    price(undated, priceDate = null),
                ),
            ),
        )
        val staleItems = report.groups
            .first { it.kind == DataHealthKind.STALE_PRICE }
            .items
        assertEquals(3, staleItems.size)
        assertEquals(setOf(stale.id, future.id, undated.id), staleItems.map { it.instrumentId }.toSet())
        // A stale price alone does not make a holding incomplete.
        assertEquals(0, report.incompleteHoldings)
        assertEquals(0, report.countOf(DataHealthKind.MISSING_PRICE))
    }

    @Test
    fun `zero price counts as missing never as a value`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(buy(instrument)),
                prices = mapOf(price(instrument, price = "0")),
            ),
        )
        assertEquals(1, report.countOf(DataHealthKind.MISSING_PRICE))
        assertEquals(1, report.incompleteHoldings)
    }

    @Test
    fun `mutual fund is unclassified until its tax class is confirmed`() {
        val instrument = fund()
        val portfolio = data(
            instruments = listOf(instrument),
            events = listOf(buy(instrument)),
            prices = mapOf(price(instrument, price = "80")),
        )
        val unclassified = compute(portfolio)
        assertEquals(1, unclassified.countOf(DataHealthKind.UNCLASSIFIED_MF_TAX))
        // Scheme code present, so no identifier item; not incomplete.
        assertEquals(0, unclassified.countOf(DataHealthKind.MISSING_IDENTIFIER))
        assertEquals(0, unclassified.incompleteHoldings)

        val classified = compute(portfolio, classified = setOf(instrument.id))
        assertTrue(classified.isAllClear)
    }

    @Test
    fun `identifier expectations follow asset class`() {
        val fundNoCode = fund(schemeCode = null)
        val fundWithIsin = fund(schemeCode = null, isin = "INF879O01027")
        val nps = Instrument(
            id = id(),
            assetClass = AssetClass.NPS,
            name = "NPS Tier I — Equity (Scheme E)",
        )
        val instruments = listOf(fundNoCode, fundWithIsin, nps)
        val report = compute(
            data(
                instruments = instruments,
                events = instruments.mapIndexed { index, instrument ->
                    buy(instrument, date = asOf.minusYears(1).minusDays(index.toLong()))
                },
                prices = instruments.associate { price(it, price = "50") },
            ),
            classified = instruments.map { it.id }.toSet(),
        )
        val identifierItems = report.groups
            .first { it.kind == DataHealthKind.MISSING_IDENTIFIER }
            .items
        assertEquals(listOf(fundNoCode.id), identifierItems.map { it.instrumentId })
    }

    @Test
    fun `account without masked identifier points at settings`() {
        val instrument = equity()
        val emptyAccountId = id()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(buy(instrument)),
                prices = mapOf(price(instrument)),
                accounts = listOf(
                    account(masked = null),
                    // No holdings: not listed.
                    account(account = emptyAccountId, masked = null),
                ),
            ),
        )
        val item = report.groups
            .first { it.kind == DataHealthKind.MISSING_IDENTIFIER }
            .items.single()
        assertEquals(DataHealthTarget.AccountSettings, item.target)
        assertEquals(accountId, item.accountId)
    }

    @Test
    fun `identical dated entries are a possible duplicate`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(
                    buy(instrument, dedupKey = "manual:one"),
                    buy(instrument, dedupKey = "manual:two"),
                ),
                prices = mapOf(price(instrument)),
            ),
        )
        val item = report.groups
            .first { it.kind == DataHealthKind.POSSIBLE_DUPLICATE }
            .items.single()
        assertEquals(2, item.entryCount)
        assertEquals(asOf.minusYears(1), item.eventDate)
        assertEquals(
            DataHealthTarget.Holding("${instrument.id}|$accountId"),
            item.target,
        )
    }

    @Test
    fun `same dedup identity twice is a possible duplicate`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(
                    buy(instrument, dedupKey = "ingest:abc", occurrenceIndex = 0),
                    // Different amount, same identity: still one entry twice.
                    buy(
                        instrument,
                        totalCost = "10001",
                        dedupKey = "ingest:abc",
                        occurrenceIndex = 0,
                    ),
                ),
                prices = mapOf(price(instrument)),
            ),
        )
        assertEquals(1, report.countOf(DataHealthKind.POSSIBLE_DUPLICATE))
    }

    @Test
    fun `identical instalments distinguished by occurrence are not flagged`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(
                    buy(instrument, dedupKey = "ingest:sip", occurrenceIndex = 0),
                    buy(instrument, dedupKey = "ingest:sip", occurrenceIndex = 1),
                ),
                prices = mapOf(price(instrument)),
            ),
        )
        assertEquals(0, report.countOf(DataHealthKind.POSSIBLE_DUPLICATE))
        assertTrue(report.isAllClear)
    }

    @Test
    fun `reversed duplicate is not flagged`() {
        val instrument = equity()
        val first = buy(instrument, dedupKey = "manual:one")
        val second = buy(instrument, dedupKey = "manual:two")
        val reversal = Reversal(
            meta = meta(instrument, date = asOf.minusMonths(1)),
            reversesEventId = second.id,
            reason = "duplicate",
        )
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(first, second, reversal),
                prices = mapOf(price(instrument)),
            ),
        )
        assertEquals(0, report.countOf(DataHealthKind.POSSIBLE_DUPLICATE))
    }

    @Test
    fun `duplicate in a closed holding falls back to holdings list`() {
        val instrument = equity()
        val sell = Sell(
            meta = meta(instrument, date = asOf.minusMonths(2)),
            quantity = BigDecimal("20"),
            totalProceeds = Money(BigDecimal("30000")),
        )
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(
                    buy(instrument, dedupKey = "manual:one"),
                    buy(instrument, dedupKey = "manual:two"),
                    sell,
                ),
                prices = mapOf(price(instrument)),
            ),
        )
        val item = report.groups
            .first { it.kind == DataHealthKind.POSSIBLE_DUPLICATE }
            .items.single()
        assertEquals(DataHealthTarget.HoldingsList, item.target)
        assertEquals(0, report.holdingsChecked)
    }

    @Test
    fun `person scope only checks that person`() {
        val mine = equity(symbol = null)
        val theirs = equity(symbol = null)
        val otherAccountId = id()
        val portfolio = data(
            instruments = listOf(mine, theirs),
            events = listOf(
                OpeningLot(
                    meta = meta(mine, date = null),
                    quantity = BigDecimal("10"),
                ),
                OpeningLot(
                    meta = meta(
                        theirs,
                        date = null,
                        account = otherAccountId,
                        person = otherPersonId,
                    ),
                    quantity = BigDecimal("10"),
                ),
            ),
            accounts = listOf(
                account(),
                account(account = otherAccountId, owner = otherPersonId),
            ),
            people = listOf(person(), person(otherPersonId)),
        )
        val family = compute(portfolio)
        assertEquals(2, family.holdingsChecked)
        assertEquals(2, family.incompleteHoldings)

        val scoped = compute(portfolio, scope = PanScope.PersonScope(personId))
        assertEquals(1, scoped.holdingsChecked)
        assertEquals(1, scoped.incompleteHoldings)
        assertEquals(1, scoped.countOf(DataHealthKind.UNKNOWN_COST))
    }

    @Test
    fun `other quality reasons surface as other incomplete`() {
        val instrument = equity()
        val report = compute(
            data(
                instruments = listOf(instrument),
                events = listOf(
                    buy(
                        instrument,
                        quality = DataQuality.partial(QualityReason.UNRECONCILED),
                    ),
                ),
                prices = mapOf(price(instrument)),
            ),
        )
        val item = report.groups
            .first { it.kind == DataHealthKind.OTHER_INCOMPLETE }
            .items.single()
        assertTrue(item.detail.contains("reconciled"))
        assertEquals(1, report.incompleteHoldings)
    }

    @Test
    fun `missing instrument and account rows do not crash`() {
        val ghost = equity(symbol = null)
        val report = compute(
            PortfolioData(
                people = emptyList(),
                accounts = emptyList(),
                instruments = emptyList(),
                events = listOf(buy(ghost, totalCost = null)),
                prices = emptyMap(),
            ),
        )
        assertEquals(1, report.holdingsChecked)
        assertEquals(1, report.countOf(DataHealthKind.UNKNOWN_COST))
        assertEquals(1, report.countOf(DataHealthKind.MISSING_PRICE))
        assertTrue(report.groups.all { group ->
            group.items.all { it.title == "Unknown holding" }
        })
    }

    @Test
    fun `sample portfolio report matches its known gaps`() {
        val report = DataHealth.compute(
            data = SampleData.portfolioData(asOf),
            asOf = asOf,
            today = asOf,
        )
        assertEquals(10, report.holdingsChecked)
        assertEquals(1, report.incompleteHoldings)
        assertEquals(1, report.countOf(DataHealthKind.UNKNOWN_COST))
        assertEquals(1, report.countOf(DataHealthKind.UNKNOWN_DATE))
        assertEquals(1, report.countOf(DataHealthKind.MISSING_PRICE))
        assertEquals(0, report.countOf(DataHealthKind.STALE_PRICE))
        // No tax classification store yet: all three sample funds list.
        assertEquals(3, report.countOf(DataHealthKind.UNCLASSIFIED_MF_TAX))
        // Only the old demat holding lacks a market identifier.
        assertEquals(1, report.countOf(DataHealthKind.MISSING_IDENTIFIER))
        assertEquals(0, report.countOf(DataHealthKind.POSSIBLE_DUPLICATE))
        assertEquals(7, report.totalItems)
        assertEquals(4, report.holdingsAffected)
        assertTrue(report.isSample)
        // Item ids are unique, so they are safe as lazy-list keys.
        val ids = report.groups.flatMap { group -> group.items.map { it.id } }
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun `source health rows show last run stats and consent block`() {
        val log = listOf(
            RequestLogEntry(
                timestamp = Instant.parse("2026-12-24T00:00:00Z"),
                source = FeedSource.AMFI_NAV,
                purpose = RequestPurpose.LATEST_NAV_BULK,
                identifiersSent = listOf(SentIdentifier.NoneBulk),
                responseBytes = 10,
                outcome = RequestOutcome.NETWORK_ERROR,
            ),
            RequestLogEntry(
                timestamp = Instant.parse("2026-12-25T00:00:00Z"),
                source = FeedSource.AMFI_NAV,
                purpose = RequestPurpose.LATEST_NAV_BULK,
                identifiersSent = listOf(SentIdentifier.NoneBulk),
                responseBytes = 100,
                outcome = RequestOutcome.SUCCESS,
            ),
        )
        val blocked = sourceHealthRows(log, FeedConsent())
        val amfi = blocked.single { it.source == FeedSource.AMFI_NAV }
        assertEquals(RequestOutcome.SUCCESS, amfi.lastOutcome)
        assertEquals(SourceBlock.NO_CONSENT, amfi.block)
        // No pass this session: matched unknown, never zero.
        assertNull(amfi.matched)
        // Off-by-default, never attempted: omitted.
        assertTrue(blocked.none { it.source == FeedSource.NPS_NAV })

        val granted = sourceHealthRows(
            log,
            FeedConsent(
                state = ConsentState.GRANTED,
                toggles = mapOf(FeedSource.YAHOO_CHART to false),
            ),
            lastPassStats = mapOf(
                FeedSource.AMFI_NAV to SourceMatchStats(3, 1),
            ),
        )
        val amfiGranted = granted.single { it.source == FeedSource.AMFI_NAV }
        assertNull(amfiGranted.block)
        assertEquals(3, amfiGranted.matched)
        assertEquals(1, amfiGranted.unmatched)
        assertEquals(
            SourceBlock.SWITCHED_OFF,
            granted.single { it.source == FeedSource.YAHOO_CHART }.block,
        )
    }
}
