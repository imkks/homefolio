package com.homefolio.app.data.chavannicopy

import com.homefolio.database.PriceEntity
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Fix-round regressions: preserved-tenant exactness, legs-meet
 * (disclosures/registry/sector-cap), reversal FK safety, cash
 * balance clearing, double-count flag order, scoped bonus
 * suppression, copied-price fetched-at honesty, custom
 * valuation rounding flag, unknown-table flag.
 */
class ChavanniCopyFixRoundTest {

    private val now: Instant = Instant.parse("2026-12-31T00:00:00Z")

    private fun plan(
        source: ChavanniSourceSnapshot = ChavanniFixture.snapshot(),
        existing: ChavanniExistingState = ChavanniExistingState(),
    ): ChavanniCopyPlan = ChavanniCopyPlanner.plan(source, existing, now)

    private fun existingFrom(
        first: ChavanniCopyPlan,
    ): ChavanniExistingState = ChavanniExistingState(
        people = first.peopleToInsert,
        accounts = first.accountsToInsert,
        instruments = first.instrumentsToInsert,
        events = first.eventsToInsert,
        prices = first.pricesToUpsert,
        feedState = first.tenantRowsToUpsert,
        disclosures = first.disclosuresToInsert,
        registry = first.registryToUpsert,
    )

    private fun tenantText(plan: ChavanniCopyPlan): String =
        plan.tenantRowsToUpsert.joinToString("\n") { it.value }

    // ------------------------------------------------ item 2

    @Test
    fun `preserved numeric hash and timestamp values stay verbatim exact`() {
        val base = ChavanniFixture.snapshot()
        val fx = base.rows.getValue("fx_rates").map {
            it + ("rate" to "83.1234567")
        }
        val nav = base.rows.getValue("nav_2018_01_31").map {
            it + ("fmv" to "1234.5678901")
        }
        val source = base.copy(
            rows = base.rows + ("fx_rates" to fx) +
                ("nav_2018_01_31" to nav),
        )
        val text = tenantText(plan(source))
        assertTrue(text.contains("83.1234567"), text)
        assertTrue(text.contains("1234.5678901"), text)
        // Disclosure weight (7+ digit run in a structured column).
        assertTrue(text.contains("4.2500"), text)
        assertFalse(text.contains("83.••••"), text)
    }

    @Test
    fun `identifier columns are still masked in preserved tenant`() {
        // A preserved table (accounts is mapped, never preserved,
        // so it cannot prove this): the raw folio must not land.
        val base = ChavanniFixture.snapshot()
        val mappings = base.rows.getValue("column_mappings").map {
            it + ("folio_number" to "12345678901")
        }
        val text = tenantText(
            plan(
                base.copy(
                    rows = base.rows +
                        ("column_mappings" to mappings),
                ),
            ),
        )
        assertFalse(text.contains("12345678901"), text)
        assertTrue(text.contains("8901"), text)
    }

    @Test
    fun `changed preserved row rewrites tenant even when nothing added`() {
        val first = plan()
        val base = ChavanniFixture.snapshot()
        val fx = base.rows.getValue("fx_rates").map {
            it + ("rate" to "84.5000001")
        }
        val second = plan(
            base.copy(rows = base.rows + ("fx_rates" to fx)),
            existingFrom(first),
        )
        val fxTenant = second.tenantRowsToUpsert.firstOrNull {
            it.key.endsWith("table:fx_rates")
        }
        assertTrue(fxTenant != null, second.tenantRowsToUpsert.toString())
        assertTrue(fxTenant!!.value.contains("84.5000001"))
    }

    // ------------------------------------------------ item 3

    @Test
    fun `copied disclosures land in disclosure table with scheme uuid`() {
        val plan = plan()
        val mf = plan.instrumentsToInsert.first {
            it.schemeCode == "120503"
        }
        val disclosure = plan.disclosuresToInsert.single()
        assertEquals(mf.id, disclosure.schemeId)
        assertEquals("chavanni_copy", disclosure.source)
        assertEquals("INE002A01018", disclosure.holdingIsin)
        assertEquals("Energy", disclosure.sector)
        assertEquals(0, BigDecimal("4.2500").compareTo(disclosure.weight))
        // Re-copy is a no-op for the disclosure group.
        val second = plan(existing = existingFrom(plan))
        assertTrue(second.disclosuresToInsert.isEmpty())
        assertEquals(
            1,
            second.report.tables.first {
                it.table == "mf_portfolio_holdings"
            }.duplicates,
        )
    }

    @Test
    fun `bse and nse registry rows merge into isin registry`() {
        val base = ChavanniFixture.snapshot()
        val source = base.copy(
            rows = base.rows +
                ("bse_scrip_registry" to listOf(
                    mapOf(
                        "isin" to "INE002A01018",
                        "scrip_code" to "500325",
                        "name" to "Reliance Industries Ltd",
                        "first_seen_at" to "2024-01-01T00:00:00+00:00",
                        "last_seen_at" to "2024-06-01T00:00:00+00:00",
                    ),
                )) +
                ("nse_bhavcopy_isins" to listOf(
                    mapOf(
                        "isin" to "INE002A01018",
                        "symbol" to "RELIANCE",
                        "first_seen_at" to "2024-03-01T00:00:00+00:00",
                        "last_seen_at" to "2025-01-01T00:00:00+00:00",
                    ),
                    mapOf(
                        "isin" to "INE999A01099",
                        "symbol" to "NOTHELD",
                    ),
                )),
        )
        val entry = plan(source).registryToUpsert.single {
            it.isin == "INE002A01018"
        }
        assertEquals("500325", entry.scripCode)
        assertEquals("RELIANCE", entry.symbol)
        // Chavanni resolution order is NSE bhavcopy membership
        // before BSE scrip registry (RegistrySource.priority),
        // so NSE wins the source label and exchange; BSE fills
        // the scrip code, name and seen-window gaps.
        assertEquals("NSE", entry.exchange)
        assertEquals("NSE_BHAVCOPY", entry.source)
        assertEquals("Reliance Industries Ltd", entry.name)
        assertEquals(LocalDate.parse("2024-01-01"), entry.firstSeen)
        assertEquals(LocalDate.parse("2025-01-01"), entry.lastSeen)
    }

    @Test
    fun `instrument sector and cap insert and fill only on existing`() {
        val first = plan()
        val reliance = first.instrumentsToInsert.first {
            it.isin == "INE002A01018"
        }
        assertEquals("Energy", reliance.sector)
        assertEquals("Large", reliance.marketCap)
        // Existing blank sector/cap fills; existing value wins.
        val blanked = first.instrumentsToInsert.map {
            if (it.id == reliance.id) {
                it.copy(sector = null, marketCap = "Custom")
            } else {
                it
            }
        }
        val second = plan(
            existing = existingFrom(first).copy(instruments = blanked),
        )
        val update = second.instrumentsToUpdate.single {
            it.id == reliance.id
        }
        assertEquals("Energy", update.sector)
        assertEquals("Custom", update.marketCap)
    }

    // ------------------------------------------------ item 4

    @Test
    fun `reversal of unmapped target is preserved never queued dangling`() {
        val base = ChavanniFixture.snapshot()
        val template = base.rows.getValue("ledger_events").first()
        // Unique dedup keys: event identity is (source, account,
        // dedup_key, occurrence), so reusing the template's key
        // would alias these rows onto the template event itself.
        val events = base.rows.getValue("ledger_events") + listOf(
            template + mapOf(
                "id" to "90", "event_type" to "SOME_FUTURE_TYPE",
                "related_event_id" to null, "dedup_key" to "dedup-90",
            ),
            template + mapOf(
                "id" to "91", "event_type" to "REVERSAL",
                "related_event_id" to "90", "dedup_key" to "dedup-91",
            ),
            template + mapOf(
                "id" to "92", "event_type" to "REVERSAL",
                "related_event_id" to "91", "dedup_key" to "dedup-92",
            ),
        )
        val plan = plan(
            base.copy(rows = base.rows + ("ledger_events" to events)),
        )
        // Only the fixture's own reversal (15 -> 14) is queued;
        // neither new reversal points at a missing row (FK-safe).
        assertEquals(
            1,
            plan.eventsToInsert.count { it.type.name == "REVERSAL" },
        )
        assertTrue(
            plan.eventsToInsert.none {
                it.reversalOf != null &&
                    plan.eventsToInsert.none { e -> e.id == it.reversalOf }
            },
        )
        // All three rows are preserved as unmapped, not dropped.
        val preserved = plan.tenantRowsToUpsert.first {
            it.key.endsWith("table:ledger_events_unmapped")
        }.value
        for (id in listOf("90", "91", "92")) {
            assertTrue(
                preserved.contains("\"chavanni_event_id\":\"$id\""),
                preserved,
            )
        }
        assertTrue(
            plan.report.flags.any { it.contains("could not be copied") },
            plan.report.flags.toString(),
        )
    }

    @Test
    fun `zero cash balance clears previous copied price`() {
        val first = plan()
        val epf = first.instrumentsToInsert.first { it.assetClass == com.homefolio.model.AssetClass.EPF }
        assertTrue(
            first.pricesToUpsert.any {
                it.instrumentId == epf.id &&
                    it.source == "CHAVANNI_COPY"
            },
        )
        val zeroed = ChavanniFixture.snapshot(epfValuation = "0")
        val second = plan(zeroed, existingFrom(first))
        assertTrue(second.cashPriceDeletes.contains(epf.id))
        assertTrue(
            second.pricesToUpsert.none { it.instrumentId == epf.id },
        )
        assertTrue(
            second.report.flags.any { it.contains("zero balance") },
            second.report.flags.toString(),
        )
    }

    @Test
    fun `balance only change reissues cash lot`() {
        val first = plan()
        val changed = ChavanniFixture.snapshot(epfValuation = "160000")
        val second = plan(changed, existingFrom(first))
        val epf = first.instrumentsToInsert.first { it.assetClass == com.homefolio.model.AssetClass.EPF }
        val price = second.pricesToUpsert.single {
            it.instrumentId == epf.id
        }
        assertEquals(0, BigDecimal("160000").compareTo(price.price))
        assertTrue(second.eventsToInsert.isNotEmpty())
    }

    // ------------------------------------------------ item 7

    @Test
    fun `double counting warning is the first flag`() {
        val first = plan()
        val existing = ChavanniExistingState(
            events = first.eventsToInsert.take(1),
        )
        val plan = plan(existing = existing)
        assertTrue(plan.report.flags.isNotEmpty())
        assertTrue(
            plan.report.flags.first().contains("double-counting"),
            plan.report.flags.toString(),
        )
        // WAL warning also present for a plain .db source.
        assertTrue(
            plan.report.flags.any { it.contains("-wal") },
            plan.report.flags.toString(),
        )
    }

    @Test
    fun `unknown extra tables are flagged by name`() {
        val base = ChavanniFixture.snapshot()
        val source = base.copy(
            presentTables = base.presentTables + "mystery_table",
            rows = base.rows + ("mystery_table" to listOf(
                mapOf("id" to "1"),
            )),
        )
        val plan = plan(source)
        assertTrue(
            plan.report.flags.any { it.contains("mystery_table") },
            plan.report.flags.toString(),
        )
    }

    // ------------------------------------------------ divergences

    @Test
    fun `bonus suppression is scoped to its action date not forever`() {
        val base = ChavanniFixture.snapshot()
        val template = base.rows.getValue("ledger_events").first()
        fun sourceWith(creditDate: String): ChavanniSourceSnapshot {
            // Credit in account 2, the demat that holds Reliance:
            // suppression is per holding account, so a credit in
            // another account must not (and does not) suppress.
            val events = base.rows.getValue("ledger_events") + listOf(
                template + mapOf(
                    "id" to "93", "event_type" to "BUY",
                    "account_id" to "2", "instrument_id" to "2",
                    "trade_date" to creditDate,
                    "dedup_key" to "dedup-93",
                    "detail" to """{"bonus_credit":true}""",
                ),
            )
            val actions = base.rows.getValue("corporate_actions") +
                listOf(
                    mapOf(
                        "id" to "9", "instrument_id" to "2",
                        "action_kind" to "BONUS",
                        "ex_date" to "2025-01-01",
                        "ratio_num" to "1",
                        "ratio_den" to "1",
                        "detail" to "{}", "source" to "manual",
                        "created_at" to "2025-01-01T00:00:00+00:00",
                    ),
                )
            return base.copy(
                rows = base.rows + ("ledger_events" to events) +
                    ("corporate_actions" to actions),
            )
        }
        // Old credit (2020) must not suppress the 2025 bonus.
        val applied = plan(sourceWith("2020-01-01"))
        assertTrue(
            applied.eventsToInsert.any {
                it.businessDate == LocalDate.parse("2025-01-01") &&
                    it.type.name == "BONUS"
            },
            applied.report.flags.toString(),
        )
        // Credit on the ex-date is the same bonus: suppressed.
        val suppressed = plan(sourceWith("2025-01-01"))
        assertFalse(
            suppressed.eventsToInsert.any {
                it.businessDate == LocalDate.parse("2025-01-01") &&
                    it.type.name == "BONUS"
            },
        )
    }

    @Test
    fun `copied price counts duplicate when fetched at guard would drop it`() {
        val first = plan()
        val mf = first.instrumentsToInsert.first {
            it.schemeCode == "120503"
        }
        val newer = PriceEntity(
            instrumentId = mf.id,
            asOf = LocalDate.parse("2025-01-31"),
            price = BigDecimal("99"),
            currency = "INR",
            source = "AMFI_NAV",
            feedInstrumentKey = "120503",
            fetchedAt = Instant.parse("2025-02-15T00:00:00Z"),
        )
        val plan = plan(
            existing = existingFrom(first).copy(
                prices = first.pricesToUpsert.map {
                    if (it.instrumentId == mf.id &&
                        it.source == "AMFI_NAV"
                    ) {
                        newer
                    } else {
                        it
                    }
                },
            ),
        )
        assertTrue(
            plan.pricesToUpsert.none {
                it.instrumentId == mf.id &&
                    it.source == "AMFI_NAV"
            },
        )
        assertTrue(
            plan.report.tables.first { it.table == "prices" }
                .duplicates >= 1,
        )
    }

    @Test
    fun `custom valuation divide flags inexact rounding`() {
        val base = ChavanniFixture.snapshot()
        val instruments = base.rows.getValue("instruments") + listOf(
            mapOf(
                "id" to "7", "name" to "Odd Lot Co", "kind" to "custom",
                "asset_class" to "OTHER", "currency" to "INR",
            ),
        )
        val template = base.rows.getValue("ledger_events").first()
        val events = base.rows.getValue("ledger_events") + listOf(
            template + mapOf(
                "id" to "94", "event_type" to "VALUATION",
                "account_id" to "1", "instrument_id" to "7",
                "quantity" to "3", "amount" to "100",
                "dedup_key" to "dedup-94",
            ),
        )
        val plan = plan(
            base.copy(
                rows = base.rows + ("instruments" to instruments) +
                    ("ledger_events" to events),
            ),
        )
        assertTrue(
            plan.report.flags.any { it.contains("rounded") },
            plan.report.flags.toString(),
        )
        assertTrue(
            plan.pricesToUpsert.any {
                it.price.compareTo(BigDecimal("33.333333333333")) == 0
            },
        )
        // UUID sanity: no dangling instrument reference.
        val instrumentIds = plan.instrumentsToInsert.map { it.id }.toSet()
        assertTrue(
            plan.pricesToUpsert.all { it.instrumentId in instrumentIds },
        )
        assertTrue(UUID.fromString(mfId(plan)) != null)
    }

    private fun mfId(plan: ChavanniCopyPlan): String =
        plan.instrumentsToInsert.first { it.schemeCode == "120503" }
            .id.toString()
}
