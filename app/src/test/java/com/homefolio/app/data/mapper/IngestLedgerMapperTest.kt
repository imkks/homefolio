package com.homefolio.app.data.mapper

import com.homefolio.ingest.Classification
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.ClassifiedTransaction
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.ledger.AppendOnlyLedger
import com.homefolio.ledger.AppendResult
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.EventSource
import com.homefolio.model.OpeningLot
import com.homefolio.model.QualityReason
import com.homefolio.model.Sell
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IngestLedgerMapperTest {

    private val context = MappingContext(
        accountId = UUID.randomUUID(),
        instrumentId = UUID.randomUUID(),
        personId = UUID.randomUUID(),
    )

    private fun tx(
        type: TxType? = TxType.PURCHASE,
        tradeDate: LocalDate? = LocalDate.of(2026, 1, 15),
        quantity: String? = "100",
        price: String? = "50",
        amount: String? = "5000",
        charges: String? = null,
        currency: String? = null,
        source: SourceKind = SourceKind.CAMS_CAS,
    ) = ParsedTransaction(
        source = source,
        instrument = InstrumentRef(isin = "INF204K01XI5", name = "Sample Fund"),
        type = type,
        tradeDate = tradeDate,
        quantity = quantity?.let { BigDecimal(it) },
        price = price?.let { BigDecimal(it) },
        amount = amount?.let { BigDecimal(it) },
        charges = charges?.let { BigDecimal(it) },
        currency = currency,
    )

    private fun mapped(result: MappingResult) =
        (result as MappingResult.Mapped).event

    @Test
    fun `purchase maps to buy with dedup key preserved`() {
        val parsed = tx(charges = "25")
        val event = mapped(IngestLedgerMapper.map(parsed, context)) as Buy
        assertEquals(BigDecimal("100"), event.quantity)
        // totalCost includes charges: 5000 + 25
        assertEquals(0, BigDecimal("5025").compareTo(event.totalCost!!.amount))
        assertEquals("ingest:" + parsed.fingerprint(), event.meta.dedupKey)
        assertEquals(0, event.meta.occurrenceIndex)
        assertEquals(EventSource.CAS_IMPORT, event.meta.source)
        assertEquals(LocalDate.of(2026, 1, 15), event.meta.businessDate)
        assertTrue(event.meta.quality.isComplete)
    }

    @Test
    fun `unknown cost and date stay null never zero`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(tradeDate = null, price = null, amount = null), context,
            ),
        ) as Buy
        assertNull(event.pricePerUnit)
        assertNull(event.totalCost)
        assertNull(event.resolvedTotalCost)
        assertNull(event.meta.businessDate)
        assertTrue(QualityReason.UNKNOWN_COST in event.meta.quality.reasons)
        assertTrue(QualityReason.UNKNOWN_DATE in event.meta.quality.reasons)
    }

    @Test
    fun `zero price and amount are treated as unknown`() {
        val event = mapped(
            IngestLedgerMapper.map(tx(price = "0", amount = "0"), context),
        ) as Buy
        assertNull(event.pricePerUnit)
        assertNull(event.totalCost)
        assertNull(event.resolvedTotalCost)
    }

    @Test
    fun `sell proceeds are net of charges`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(type = TxType.REDEMPTION, amount = "6000", charges = "30"),
                context,
            ),
        ) as Sell
        assertEquals(0, BigDecimal("5970").compareTo(event.totalProceeds!!.amount))
    }

    @Test
    fun `missing quantity dividend amount and unmapped type need review`() {
        assertTrue(
            IngestLedgerMapper.map(tx(quantity = null), context)
                is MappingResult.NeedsReview,
        )
        assertTrue(
            IngestLedgerMapper.map(
                tx(type = TxType.DIVIDEND, amount = null), context,
            ) is MappingResult.NeedsReview,
        )
        assertTrue(
            IngestLedgerMapper.map(tx(type = null), context)
                is MappingResult.NeedsReview,
        )
        assertTrue(
            IngestLedgerMapper.map(tx(type = TxType.CORPORATE_ACTION), context)
                is MappingResult.NeedsReview,
        )
        assertTrue(
            IngestLedgerMapper.map(tx(), context = null)
                is MappingResult.NeedsReview,
        )
        assertTrue(
            IngestLedgerMapper.map(tx(currency = "USD"), context)
                is MappingResult.NeedsReview,
        )
    }

    @Test
    fun `dividend maps with amount and quantity held`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(type = TxType.DIVIDEND, amount = "750", price = null), context,
            ),
        ) as Dividend
        assertEquals(0, BigDecimal("750").compareTo(event.amount.amount))
        assertEquals(BigDecimal("100"), event.quantityHeld)
    }

    @Test
    fun `identical rows get distinct occurrence indexes and reimport dedups`() {
        val rows = listOf(tx(), tx())
        val resolver = ImportIdentityResolver { context }
        val first = IngestLedgerMapper.mapBatch(rows, resolver)
            .map { mapped(it) }
        assertEquals(first[0].meta.dedupKey, first[1].meta.dedupKey)
        assertEquals(0, first[0].meta.occurrenceIndex)
        assertEquals(1, first[1].meta.occurrenceIndex)
        assertNotEquals(first[0].meta.dedupIdentity, first[1].meta.dedupIdentity)

        val ledger = AppendOnlyLedger()
        assertTrue(ledger.append(first[0]) is AppendResult.Appended)
        assertTrue(ledger.append(first[1]) is AppendResult.Appended)

        // Re-importing the same batch reproduces the same identities.
        val second = IngestLedgerMapper.mapBatch(rows, resolver)
            .map { mapped(it) }
        assertTrue(second.all { ledger.append(it) is AppendResult.Duplicate })
        assertEquals(2, ledger.size)
    }

    @Test
    fun `holding snapshot maps to opening lot with unknown acquisition`() {
        val holding = ParsedHolding(
            source = SourceKind.NSDL_CAS,
            instrument = InstrumentRef(symbol = "RELIANCE", name = "Reliance"),
            quantity = BigDecimal("10"),
            averageCost = null,
            asOfDate = LocalDate.of(2026, 12, 1),
        )
        val event = mapped(IngestLedgerMapper.mapHolding(holding, context))
            as OpeningLot
        assertNull(event.costPerUnit)
        assertNull(event.totalCost)
        assertNull(event.acquiredDate)
        assertEquals(LocalDate.of(2026, 12, 1), event.meta.businessDate)
        assertTrue(QualityReason.UNKNOWN_COST in event.meta.quality.reasons)
    }

    @Test
    fun `preview counts flow through batch mapping`() {
        val preview = ImportPreview(
            source = SourceKind.GROWW,
            transactions = listOf(
                ClassifiedTransaction(0, tx(source = SourceKind.GROWW), Classification.New),
                ClassifiedTransaction(
                    1, tx(source = SourceKind.GROWW, quantity = null), Classification.New,
                ),
            ),
        )
        val results = IngestLedgerMapper.mapBatch(
            preview.transactions.map { it.transaction },
            ImportIdentityResolver { context },
        )
        assertEquals(1, results.count { it is MappingResult.Mapped })
        assertEquals(1, results.count { it is MappingResult.NeedsReview })
        val event = mapped(results[0])
        assertEquals(EventSource.BROKER_IMPORT, event.meta.source)
    }
}
