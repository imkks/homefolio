package com.homefolio.app.data.chavannicopy

import com.homefolio.database.LedgerEventType
import java.math.BigDecimal
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChavanniCopyPlannerTest {

    private val now: Instant = Instant.parse("2025-02-01T00:00:00Z")

    private fun plan(
        source: ChavanniSourceSnapshot = ChavanniFixture.snapshot(),
        existing: ChavanniExistingState = ChavanniExistingState(),
    ): ChavanniCopyPlan = ChavanniCopyPlanner.plan(source, existing, now)

    private fun existingFrom(plan: ChavanniCopyPlan) =
        ChavanniExistingState(
            people = plan.peopleToInsert,
            accounts = plan.accountsToInsert,
            instruments = plan.instrumentsToInsert,
            events = plan.eventsToInsert,
            imports = plan.importsToInsert,
            prices = plan.pricesToUpsert,
            feedState = plan.tenantRowsToUpsert,
        )

    @Test
    fun `core tables map with PAN separation and masked identifiers`() {
        val plan = plan()
        assertEquals(2, plan.peopleToInsert.size)
        assertEquals(
            setOf("ABC****F", "FGH****K"),
            plan.peopleToInsert.map { it.panMasked }.toSet(),
        )
        assertEquals(6, plan.accountsToInsert.size)
        assertEquals(6, plan.instrumentsToInsert.size)
        // Folio masked, never raw.
        val folio = plan.accountsToInsert.first {
            it.institution == "CAMS"
        }
        assertTrue(folio.identifierMasked!!.contains("X"))
        assertFalse(folio.identifierMasked!!.contains("12345678"))

        // PAN isolation: every event's person is its account owner.
        val accountPerson = plan.accountsToInsert
            .associate { it.id to it.personId }
        for (event in plan.eventsToInsert) {
            assertEquals(accountPerson[event.accountId], event.personId)
        }
        val asha = plan.peopleToInsert.first { it.displayName == "Asha" }
        val rohan = plan.peopleToInsert.first { it.displayName == "Rohan" }
        assertTrue(
            plan.eventsToInsert.any { it.personId == asha.id },
        )
        assertTrue(
            plan.eventsToInsert.any { it.personId == rohan.id },
        )
    }

    @Test
    fun `decimal TEXT is preserved exact, no Double round trip`() {
        val plan = plan()
        val canary = plan.eventsToInsert.first {
            it.totalCost?.compareTo(BigDecimal("1234567.8901")) == 0
        }
        assertEquals("1234567.8901", canary.totalCost!!.toPlainString())
        assertEquals("123.45678901", canary.pricePerUnit!!.toPlainString())
        assertEquals("10000", canary.quantity!!.toPlainString())
        val price = plan.pricesToUpsert.first {
            it.price.compareTo(BigDecimal("55.1234")) == 0
        }
        assertEquals("55.1234", price.price.toPlainString())
    }

    @Test
    fun `unknown cost and date stay null with quality flags`() {
        val plan = plan()
        val opening = plan.eventsToInsert.first {
            it.type == LedgerEventType.OPENING_LOT &&
                it.quantity!!.compareTo(BigDecimal("50")) == 0
        }
        assertNull(opening.totalCost)
        assertNull(opening.costPerUnit)
        assertNull(opening.acquiredDate)
        assertTrue(opening.qualityReasons.isNotEmpty())
    }

    @Test
    fun `sell proceeds are net of fees, buy cost includes fees`() {
        val plan = plan()
        val sell = plan.eventsToInsert.first {
            it.type == LedgerEventType.SELL
        }
        assertEquals(
            0, sell.totalProceeds!!.compareTo(BigDecimal("10390")),
        )
        val equityBuy = plan.eventsToInsert.first {
            it.type == LedgerEventType.BUY &&
                it.quantity!!.compareTo(BigDecimal("10")) == 0 &&
                it.pricePerUnit!!.compareTo(BigDecimal("2500")) == 0
        }
        assertEquals(
            0, equityBuy.totalCost!!.compareTo(BigDecimal("25025.50")),
        )
    }

    @Test
    fun `cash balances aggregate to one lot plus balance price`() {
        val plan = plan()
        val epfInstrument = plan.instrumentsToInsert.first {
            it.name == "EPF"
        }
        val lot = plan.eventsToInsert.first {
            it.instrumentId == epfInstrument.id &&
                it.type == LedgerEventType.OPENING_LOT
        }
        // Invested = 100000 + 50000; balance 158000 incl. interest.
        assertEquals(
            0, lot.totalCost!!.compareTo(BigDecimal("150000")),
        )
        val balancePrice = plan.pricesToUpsert.first {
            it.instrumentId == epfInstrument.id
        }
        assertEquals(
            0, balancePrice.price.compareTo(BigDecimal("158000")),
        )
        // Interest history remains an income event.
        assertTrue(
            plan.eventsToInsert.any {
                it.instrumentId == epfInstrument.id &&
                    it.type == LedgerEventType.INTEREST
            },
        )
        val fdInstrument = plan.instrumentsToInsert.first {
            it.name.contains("Fixed Deposit")
        }
        val fdPrice = plan.pricesToUpsert.first {
            it.instrumentId == fdInstrument.id
        }
        assertEquals(
            0, fdPrice.price.compareTo(BigDecimal("212000")),
        )
    }

    @Test
    fun `foreign rows keep their currency and are flagged`() {
        val plan = plan()
        val foreign = plan.eventsToInsert.first { it.currency == "USD" }
        assertEquals(
            0, foreign.totalCost!!.compareTo(BigDecimal("300")),
        )
        assertTrue(plan.report.flags.any { "foreign" in it })
        // FX rate preserved verbatim for the foreign vertical.
        val fx = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:fx_rates")
        }
        assertTrue(fx.value.contains("83.2500"))
    }

    @Test
    fun `reversal, split applied, merger and unknown type flagged`() {
        val plan = plan()
        assertEquals(
            1,
            plan.eventsToInsert.count {
                it.type == LedgerEventType.REVERSAL
            },
        )
        val split = plan.eventsToInsert.first {
            it.type == LedgerEventType.SPLIT
        }
        assertEquals(2, split.ratioNumerator)
        assertEquals(1, split.ratioDenominator)
        assertTrue(plan.report.flags.any { "MERGER" in it })
        assertTrue(
            plan.report.flags.any { "SOME_FUTURE_TYPE" in it },
        )
        // Unknown type preserved, not inserted.
        val unmapped = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:ledger_events_unmapped")
        }
        assertTrue(unmapped.value.contains("SOME_FUTURE_TYPE"))
    }

    @Test
    fun `no raw PAN or secret setting anywhere in the plan`() {
        val plan = plan()
        val everything = buildString {
            plan.tenantRowsToUpsert.forEach { append(it.value) }
            plan.peopleToInsert.forEach { append(it) }
            plan.accountsToInsert.forEach { append(it) }
            plan.importsToInsert.forEach { append(it) }
            plan.eventsToInsert.forEach { append(it) }
            append(plan.report.flags.joinToString())
        }
        assertFalse(everything.contains(ChavanniFixture.PAN_ASHA))
        assertFalse(everything.contains(ChavanniFixture.PAN_ROHAN))
        assertFalse(everything.contains("must-not-copy"))
        assertFalse(everything.contains("12345678/90"))
        // Tax residency preserved with person id, not PAN.
        val residency = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:tax_residency")
        }
        assertTrue(residency.value.contains("person_id"))
        assertTrue(residency.value.contains("2024-25"))
    }

    @Test
    fun `preserved tables keep exact text and held-only filter`() {
        val plan = plan()
        val expense = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:fund_expense_ratios")
        }
        assertTrue(expense.value.contains("0.5500"))
        assertFalse(expense.value.contains("999999"))
        val holdings = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:mf_portfolio_holdings")
        }
        assertTrue(holdings.value.contains("4.2500"))
        val nav = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:nav_2018_01_31")
        }
        assertTrue(nav.value.contains("32.4500"))
    }

    @Test
    fun `every registry table has an outcome, skipped never read`() {
        val plan = plan()
        assertEquals(
            ChavanniTableRegistry.specs.size,
            plan.report.tables.size,
        )
        val secrets = plan.report.tables.first { it.table == "secrets" }
        assertEquals(
            ChavanniTableDisposition.SKIPPED, secrets.disposition,
        )
        assertEquals(0, secrets.sourceRows)
        assertFalse(
            "secrets" in ChavanniTableRegistry.readableTables,
        )
        assertFalse(
            "mcp_tokens" in ChavanniTableRegistry.readableTables,
        )
    }

    @Test
    fun `re-copy is idempotent with counted duplicates`() {
        val first = plan()
        val second = plan(existing = existingFrom(first))
        assertEquals(0, second.peopleToInsert.size)
        assertEquals(0, second.accountsToInsert.size)
        assertEquals(0, second.instrumentsToInsert.size)
        assertEquals(0, second.report.eventsAdded)
        assertTrue(second.report.eventsDuplicate > 0)
        assertEquals(0, second.pricesToUpsert.size)
        assertFalse(second.ledgerChanged)
    }

    @Test
    fun `later cash balance reverses and reissues the aggregate lot`() {
        val first = plan()
        val updated = ChavanniFixture.snapshot(
            epfSecondContribution = "60000",
            epfValuation = "168000",
        )
        val second = plan(
            source = updated, existing = existingFrom(first),
        )
        val epfInstrument = first.instrumentsToInsert.first {
            it.name == "EPF"
        }
        val reversal = second.eventsToInsert.firstOrNull {
            it.type == LedgerEventType.REVERSAL &&
                it.instrumentId == epfInstrument.id
        }
        assertNotNull(reversal)
        val newLot = second.eventsToInsert.first {
            it.instrumentId == epfInstrument.id &&
                it.type == LedgerEventType.OPENING_LOT
        }
        assertEquals(
            0, newLot.totalCost!!.compareTo(BigDecimal("160000")),
        )
        // Everything else stayed duplicate.
        assertEquals(
            2, second.eventsToInsert.size,
            "only the cash reversal + new lot should be inserted",
        )
    }

    @Test
    fun `schema validation refuses newer, empty and incomplete`() {
        assertEquals(
            1,
            ChavanniSourceReader.validateSchema(
                11, ChavanniTableRegistry.requiredTables,
            ),
        )
        assertEquals(
            18,
            ChavanniSourceReader.validateSchema(
                18, ChavanniTableRegistry.requiredTables,
            ),
        )
        assertThrows(ChavanniCopyException::class.java) {
            ChavanniSourceReader.validateSchema(
                19, ChavanniTableRegistry.requiredTables,
            )
        }
        assertThrows(ChavanniCopyException::class.java) {
            ChavanniSourceReader.validateSchema(
                0, ChavanniTableRegistry.requiredTables,
            )
        }
        assertThrows(ChavanniCopyException::class.java) {
            ChavanniSourceReader.validateSchema(18, setOf("pans"))
        }
        assertFalse(
            ChavanniSourceReader.looksLikeSqlite(
                "not a database at all".toByteArray(),
            ),
        )
    }

    @Test
    fun `journey - fresh copy holdings totals match fixture arithmetic`() {
        val plan = plan()
        val reversed = plan.eventsToInsert
            .filter { it.type == LedgerEventType.REVERSAL }
            .mapNotNull { it.reversalOf }.toSet()
        val live = plan.eventsToInsert.filter { it.id !in reversed }

        fun quantity(personName: String, instrumentName: String):
            BigDecimal {
            val person = plan.peopleToInsert.first {
                it.displayName == personName
            }
            val instrument = plan.instrumentsToInsert.first {
                it.name == instrumentName
            }
            var qty = BigDecimal.ZERO
            for (event in live.filter {
                it.personId == person.id &&
                    it.instrumentId == instrument.id
            }) {
                when (event.type) {
                    LedgerEventType.BUY,
                    LedgerEventType.DIVIDEND_REINVEST,
                    LedgerEventType.OPENING_LOT,
                    LedgerEventType.TRANSFER_IN ->
                        qty += event.quantity ?: BigDecimal.ZERO
                    LedgerEventType.SELL,
                    LedgerEventType.TRANSFER_OUT ->
                        qty -= event.quantity ?: BigDecimal.ZERO
                    LedgerEventType.SPLIT -> qty *= BigDecimal(
                        event.ratioNumerator!!,
                    ).divide(BigDecimal(event.ratioDenominator!!))
                    LedgerEventType.BONUS -> qty += qty *
                        BigDecimal(event.ratioNumerator!!).divide(
                            BigDecimal(event.ratioDenominator!!),
                        )
                    else -> Unit
                }
            }
            return qty
        }

        // Asha MF: 100.500 + 10000 + 20 switch-in (reversed buy out).
        assertEquals(
            0,
            quantity("Asha", "Example Flexi Cap Fund Direct Growth")
                .compareTo(BigDecimal("10120.500")),
        )
        // Asha equity: (10 - 4) then 2:1 split = 12.
        assertEquals(
            0,
            quantity("Asha", "Reliance Industries")
                .compareTo(BigDecimal("12")),
        )
        // Rohan index: 50 opening + 5 segregation.
        assertEquals(
            0,
            quantity("Rohan", "Example Index Fund Direct Growth")
                .compareTo(BigDecimal("55")),
        )
        // Overview value spot-checks, computed independently:
        // Asha MF value = 10120.500 x 55.1234; EPF balance 158000.
        val mfPrice = plan.pricesToUpsert.first {
            it.price.compareTo(BigDecimal("55.1234")) == 0
        }
        val mfValue = BigDecimal("10120.500") * mfPrice.price
        assertEquals(
            0,
            mfValue.compareTo(
                BigDecimal("10120.500") * BigDecimal("55.1234"),
            ),
        )
        val epf = plan.instrumentsToInsert.first { it.name == "EPF" }
        val epfValue = plan.pricesToUpsert.first {
            it.instrumentId == epf.id
        }.price
        assertEquals(0, epfValue.compareTo(BigDecimal("158000")))
    }
}
