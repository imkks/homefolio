package com.homefolio.app.data.persistence

import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.SourceKind
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Persisted statement snapshots: capture rules (closing only,
 * dated only, resolved only) and the line codec.
 */
class StatementSnapshotStoreTest {

    private val batchId = UUID.randomUUID()
    private val accountId = UUID.randomUUID()
    private val instrumentId = UUID.randomUUID()
    private val personId = UUID.randomUUID()

    private fun holding(
        quantity: String?,
        kind: String? = "closing",
        closingUnits: String? = null,
        asOf: LocalDate? = LocalDate.of(2026, 3, 31),
        value: String? = "12345.67",
        extraRawFields: Map<String, String> = emptyMap(),
    ) = ParsedHolding(
        source = SourceKind.CAMS_CAS,
        instrument = InstrumentRef(isin = "INF000000001", name = "Fund"),
        quantity = quantity?.let { BigDecimal(it) },
        currentValue = value?.let { BigDecimal(it) },
        asOfDate = asOf,
        rawFields = buildMap {
            kind?.let { put("holdingKind", it) }
            closingUnits?.let { put("closingUnits", it) }
            putAll(extraRawFields)
        },
    )

    private fun preview(
        holdings: List<ParsedHolding>,
        periodEnd: LocalDate? = null,
    ) = ImportPreview(
        source = SourceKind.CAMS_CAS,
        holdings = holdings,
        periodEnd = periodEnd,
    )

    private fun capture(
        preview: ImportPreview,
        resolve: (ParsedHolding) -> Triple<UUID, UUID, UUID?>? = {
            Triple(accountId, instrumentId, personId)
        },
    ) = StatementSnapshotStore.capture(batchId, preview, resolve)

    @Test
    fun `closing holding is captured with value and date`() {
        val snapshots = capture(preview(listOf(holding("150.000"))))
        assertEquals(1, snapshots.size)
        val snapshot = snapshots.single()
        assertEquals(batchId, snapshot.batchId)
        assertEquals(accountId, snapshot.accountId)
        assertEquals(instrumentId, snapshot.instrumentId)
        assertEquals(personId, snapshot.personId)
        assertEquals(LocalDate.of(2026, 3, 31), snapshot.asOf)
        assertEquals(0, BigDecimal("150.000").compareTo(snapshot.quantity))
        assertEquals(
            0,
            BigDecimal("12345.67").compareTo(snapshot.statementValue),
        )
        assertEquals("CAMS_CAS", snapshot.sourceKind)
    }

    @Test
    fun `opening balances are not closing snapshots`() {
        val snapshots = capture(
            preview(
                listOf(
                    holding("10", kind = "opening"),
                    holding("20", kind = "snapshot-reconcile"),
                ),
            ),
        )
        assertTrue(snapshots.isEmpty())
    }

    @Test
    fun `printed closing units win over opening quantity`() {
        // Detailed CAS shape: the snapshot-reconcile holding's
        // own date is the period start (opening date); the
        // closing figure must be dated by the period end.
        val snapshots = capture(
            preview(
                listOf(
                    holding(
                        "10",
                        kind = "snapshot-reconcile",
                        closingUnits = "42.5",
                        asOf = LocalDate.of(2025, 4, 1),
                        value = null,
                        extraRawFields = mapOf(
                            "snapshotReconcile" to "true",
                            "periodEnd" to "2026-03-31",
                        ),
                    ),
                ),
            ),
        )
        assertEquals(1, snapshots.size)
        assertEquals(
            0,
            BigDecimal("42.5").compareTo(snapshots.single().quantity),
        )
        assertEquals(LocalDate.of(2026, 3, 31), snapshots.single().asOf)
    }

    @Test
    fun `closing line and snapshot-reconcile twin collapse to one`() {
        // Detailed CAS emits both holdings for one folio/scheme;
        // keeping both would double-check (or, dated by the
        // opening date, fake a mismatch). The closing line,
        // with the printed value, wins either way round.
        val closing = holding("42.5", kind = "closing")
        val twin = holding(
            "10",
            kind = "snapshot-reconcile",
            closingUnits = "42.5",
            asOf = LocalDate.of(2025, 4, 1),
            value = null,
            extraRawFields = mapOf(
                "snapshotReconcile" to "true",
                "periodEnd" to "2026-03-31",
            ),
        )
        for (holdings in listOf(
            listOf(closing, twin),
            listOf(twin, closing),
        )) {
            val snapshots = capture(preview(holdings))
            assertEquals(1, snapshots.size)
            assertEquals(
                LocalDate.of(2026, 3, 31),
                snapshots.single().asOf,
            )
            assertEquals(
                0,
                BigDecimal("12345.67")
                    .compareTo(snapshots.single().statementValue),
            )
        }
    }

    @Test
    fun `opening closing units without a period end are skipped`() {
        val snapshots = capture(
            preview(
                listOf(
                    holding(
                        "10",
                        kind = "opening",
                        closingUnits = "42.5",
                        asOf = LocalDate.of(2025, 4, 1),
                        value = null,
                    ),
                ),
            ),
        )
        assertTrue(snapshots.isEmpty())
    }

    @Test
    fun `undated balance is skipped, period end dates it`() {
        assertTrue(
            capture(preview(listOf(holding("10", asOf = null)))).isEmpty(),
        )
        val dated = capture(
            preview(
                listOf(holding("10", asOf = null)),
                periodEnd = LocalDate.of(2026, 3, 31),
            ),
        )
        assertEquals(LocalDate.of(2026, 3, 31), dated.single().asOf)
    }

    @Test
    fun `unresolved identity is skipped, never guessed`() {
        val snapshots = capture(
            preview(listOf(holding("10"))),
            resolve = { null },
        )
        assertTrue(snapshots.isEmpty())
    }

    @Test
    fun `zero closing balance is kept, negative is not`() {
        assertEquals(
            1,
            capture(preview(listOf(holding("0")))).size,
        )
        assertTrue(
            capture(preview(listOf(holding("-1")))).isEmpty(),
        )
    }

    @Test
    fun `codec round trips and drops malformed lines`() {
        val snapshots = capture(
            preview(
                listOf(
                    holding("150.000"),
                    holding(
                        "0",
                        value = null,
                        asOf = LocalDate.of(2025, 3, 31),
                    ),
                ),
            ),
        )
        val encoded = StatementSnapshotStore.encode(snapshots)
        val decoded = StatementSnapshotStore.decode(
            batchId,
            encoded + "\nnot|a|valid|line\n\n",
        )
        assertEquals(snapshots, decoded)
        assertNull(decoded[1].statementValue)
    }
}
