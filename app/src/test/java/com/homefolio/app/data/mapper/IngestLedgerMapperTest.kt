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
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventSource
import com.homefolio.model.OpeningLot
import com.homefolio.model.QualityReason
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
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
        rawType: String? = null,
        notes: String? = null,
        rawFields: Map<String, String> = emptyMap(),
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
        rawType = rawType,
        notes = notes,
        rawFields = rawFields,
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
    fun `dividend reinvestment maps to reinvest event not buy`() {
        val parsed = tx(
            type = TxType.DIVIDEND_REINVEST,
            quantity = "25", price = "20", amount = "500",
            charges = "0.50",
        )
        val event = mapped(IngestLedgerMapper.map(parsed, context))
            as DividendReinvest
        assertEquals(BigDecimal("25"), event.quantity)
        // Lot cost includes charges; gross dividend excludes them.
        assertEquals(
            0, BigDecimal("500.50").compareTo(event.totalCost!!.amount),
        )
        assertEquals(
            0, BigDecimal("500").compareTo(event.dividendAmount!!.amount),
        )
        // Legacy re-import dedup: the fingerprint is the PURCHASE
        // form older builds stored for this row, so re-importing
        // over a legacy Buy dedups instead of double-counting.
        val legacy = tx(
            type = TxType.PURCHASE,
            quantity = "25", price = "20", amount = "500",
            charges = "0.50",
        )
        assertEquals(legacy.fingerprint(), parsed.fingerprint())
        assertEquals("ingest:" + legacy.fingerprint(), event.meta.dedupKey)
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
    fun `sell where charges exceed sale amount goes to needs review`() {
        val result = IngestLedgerMapper.map(
            tx(type = TxType.SELL, amount = "100", charges = "150"),
            context,
        )
        assertTrue(result is MappingResult.NeedsReview)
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

    @Test
    fun `bonus row with stated ratio is applied not skipped`() {
        val parsed = tx(
            type = TxType.CORPORATE_ACTION,
            quantity = "50",
            price = null,
            amount = "0",
            rawType = "Bonus 1:2",
        )
        val result = IngestLedgerMapper.map(parsed, context)
        val event = mapped(result) as Bonus
        assertEquals(1, event.ratioNumerator)
        assertEquals(2, event.ratioDenominator)
        assertEquals("ingest:" + parsed.fingerprint(), event.meta.dedupKey)
        assertTrue(
            (result as MappingResult.Mapped).warnings
                .any { it.contains("bonus 1:2") },
        )
    }

    @Test
    fun `split row with for-every and face value wording is applied`() {
        val forEvery = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "100",
                    price = null,
                    amount = null,
                    rawType = "Stock split 2 for 1",
                ),
                context,
            ),
        ) as Split
        assertEquals(2, forEvery.ratioNumerator)
        assertEquals(1, forEvery.ratioDenominator)

        val faceValue = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = null,
                    price = null,
                    amount = null,
                    notes = "Sub-division of shares, face value Rs 10 to Rs 2",
                ),
                context,
            ),
        ) as Split
        assertEquals(5, faceValue.ratioNumerator)
        assertEquals(1, faceValue.ratioDenominator)

        val ratioColumn = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "30",
                    price = null,
                    amount = null,
                    rawType = "Bonus issue",
                    rawFields = mapOf("Ratio" to "3:2"),
                ),
                context,
            ),
        ) as Bonus
        assertEquals(3, ratioColumn.ratioNumerator)
        assertEquals(2, ratioColumn.ratioDenominator)
    }

    @Test
    fun `bonus ratio derived exactly from credited and held quantity`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "25",
                    price = null,
                    amount = "0",
                    rawType = "Bonus credit",
                ),
                context.copy(heldQuantityBefore = BigDecimal("50")),
            ),
        ) as Bonus
        assertEquals(1, event.ratioNumerator)
        assertEquals(2, event.ratioDenominator)
    }

    @Test
    fun `ratio-less bonus split and rights rows need review not a guess`() {
        // No ratio in wording and no held quantity: never invented.
        assertTrue(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "50",
                    price = null,
                    amount = "0",
                    rawType = "Bonus credit",
                ),
                context,
            ) is MappingResult.NeedsReview,
        )
        // Split quantity alone is ambiguous (credit vs post-split total).
        assertTrue(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "100",
                    price = null,
                    amount = null,
                    rawType = "Split credit",
                ),
                context.copy(heldQuantityBefore = BigDecimal("50")),
            ) is MappingResult.NeedsReview,
        )
        // Rights are not a ratio action.
        assertTrue(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "10",
                    price = "500",
                    amount = "5000",
                    rawType = "Rights issue 1:4",
                ),
                context,
            ) is MappingResult.NeedsReview,
        )
        // A 1:1 "split" changes nothing and is not applied.
        assertTrue(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = null,
                    price = null,
                    amount = null,
                    rawType = "Split 1:1",
                ),
                context,
            ) is MappingResult.NeedsReview,
        )
    }

    @Test
    fun `mf bonus maps to nil cost buy not ratio bonus`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "10",
                    price = "100",
                    amount = "0",
                    charges = "0.25",
                    rawType = "Bonus Units Allotted",
                    rawFields = mapOf(
                        "mfRawType" to "BONUS",
                        "bonusCredit" to "true",
                    ),
                ),
                context,
            ),
        ) as Buy
        assertEquals(BigDecimal("10"), event.quantity)
        assertEquals(0, BigDecimal.ZERO.compareTo(event.pricePerUnit!!))
        assertEquals(
            0, BigDecimal("0.25").compareTo(event.totalCost!!.amount),
        )
        assertTrue(event.meta.quality.isComplete)
    }

    @Test
    fun `mf segregation maps to transfer in with quality flags`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.CORPORATE_ACTION,
                    quantity = "2",
                    price = "100",
                    amount = null,
                    rawFields = mapOf(
                        "mfRawType" to "SEGREGATION",
                        "costKnown" to "false",
                        "acquiredKnown" to "false",
                    ),
                ),
                context,
            ),
        ) as TransferIn
        assertEquals(BigDecimal("2"), event.quantity)
        assertNull(event.totalCost)
        assertNull(event.acquiredDate)
        assertTrue(
            QualityReason.UNKNOWN_COST in event.meta.quality.reasons,
        )
        assertTrue(
            QualityReason.UNKNOWN_DATE in event.meta.quality.reasons,
        )
    }

    @Test
    fun `gift transfer in ignores statement amount as cost`() {
        val event = mapped(
            IngestLedgerMapper.map(
                tx(
                    type = TxType.TRANSFER_IN,
                    quantity = "5",
                    price = "100",
                    amount = "500",
                    rawFields = mapOf(
                        "mfRawType" to "GIFT_IN",
                        "costKnown" to "false",
                        "acquiredKnown" to "false",
                    ),
                ),
                context,
            ),
        ) as TransferIn
        assertNull(event.totalCost)
        assertNull(event.costPerUnit)
        assertTrue(
            QualityReason.UNKNOWN_COST in event.meta.quality.reasons,
        )
    }

    @Test
    fun `holding dedup key includes account folio and amount`() {
        fun holding(
            accountId: UUID,
            hash: String,
            value: String,
        ): OpeningLot {
            val result = IngestLedgerMapper.mapHolding(
                ParsedHolding(
                    source = SourceKind.CAMS_CAS,
                    instrument = InstrumentRef(
                        isin = "INF204K01XI5",
                        name = "Sample Fund",
                        folioMasked = "XXXX5678",
                    ),
                    quantity = BigDecimal("25"),
                    averageCost = BigDecimal("80"),
                    currentValue = BigDecimal(value),
                    asOfDate = LocalDate.of(2024, 3, 31),
                    rawFields = mapOf(
                        "holdingKind" to "closing",
                        "amc" to "Alpha Mutual Fund",
                        "mfIdentityHash" to hash,
                    ),
                ),
                context.copy(accountId = accountId),
            )
            return mapped(result) as OpeningLot
        }
        val base = holding(context.accountId, "hash-a", "2500")
        assertNotEquals(
            base.meta.dedupKey,
            holding(UUID.randomUUID(), "hash-a", "2500").meta.dedupKey,
        )
        assertNotEquals(
            base.meta.dedupKey,
            holding(context.accountId, "hash-b", "2500").meta.dedupKey,
        )
        assertNotEquals(
            base.meta.dedupKey,
            holding(context.accountId, "hash-a", "2600").meta.dedupKey,
        )
        assertEquals(
            base.meta.dedupKey,
            holding(context.accountId, "hash-a", "2500").meta.dedupKey,
        )
    }
}
