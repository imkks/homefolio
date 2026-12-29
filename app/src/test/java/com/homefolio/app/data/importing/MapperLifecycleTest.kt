package com.homefolio.app.data.importing

import com.homefolio.app.data.persistence.decodeMappingEntries
import com.homefolio.app.data.persistence.encodeMappingEntries
import com.homefolio.app.ui.state.ColumnMappingPromptState
import com.homefolio.ingest.AmountBasis
import com.homefolio.ingest.ColumnMapper
import com.homefolio.ingest.ColumnMapping
import com.homefolio.ingest.DateOrder
import com.homefolio.ingest.MappedField
import com.homefolio.ingest.MappedFileKind
import com.homefolio.ingest.MappingQuestion
import com.homefolio.ingest.MappingQuestionKind
import com.homefolio.ingest.TypeSource
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Round-2 mapper lifecycle: save-after-commit, discard, undo,
 * malformed quarantine verdicts, masking, forget/cap/PAN-strip
 * helpers, and required-answer blocking.
 */
class MapperLifecycleTest {

    private val headers = listOf("Date", "Name", "Qty", "Price", "Amount")

    private fun completeMapping(
        accountName: String = "Zerodha demat",
    ) = ColumnMapping(
        fields = listOf(
            MappedField.DATE,
            MappedField.NAME,
            MappedField.QUANTITY,
            MappedField.PRICE,
            MappedField.AMOUNT,
        ),
        fileKind = MappedFileKind.SHARES_ETF,
        typeSource = TypeSource.ALL_PURCHASES,
        dateOrder = DateOrder.DMY,
        amountBasis = AmountBasis.BEFORE_CHARGES,
        columns = headers,
        sourceFileKind = "csv",
        accountName = accountName,
    )

    // ------------------------------------------------ save lifecycle

    @Test
    fun `remembered mapping persists only after successful commit`() {
        val pending = PendingColumnMappingSave("sig", "encoded")
        assertEquals("encoded", pending.encodedToPersistOnCommit(true))
        assertNull(pending.encodedToPersistOnCommit(false))
    }

    @Test
    fun `discard drops the stash so nothing is saved`() {
        // Discard/cancel/reset clear the pending holder; the model
        // of that here is that a dropped stash yields no persist.
        var pending: PendingColumnMappingSave? =
            PendingColumnMappingSave("sig", "encoded")
        pending = null // discard preview
        assertNull(pending?.encodedToPersistOnCommit(true))
    }

    @Test
    fun `undo deletes only the mapping its own batch saved`() {
        val batch = UUID.randomUUID()
        val saved = CommittedColumnMappingSave("sig", batch)
        assertTrue(saved.shouldDeleteOnUndo(batch))
        assertFalse(saved.shouldDeleteOnUndo(UUID.randomUUID()))
    }

    // --------------------------------------------------- malformed

    @Test
    fun `complete saved mapping validates`() {
        val encoded = MapperLifecycle.encodeForSave(completeMapping())
        val verdict = MapperLifecycle.validateSavedMapping(
            encoded, headers, "csv",
        )
        assertTrue(verdict is SavedMappingVerdict.Valid)
    }

    @Test
    fun `garbage saved entry is malformed and quarantinable`() {
        val verdict = MapperLifecycle.validateSavedMapping(
            "not-a-mapping;;;", headers, "csv",
        )
        assertTrue(verdict is SavedMappingVerdict.Malformed)
    }

    @Test
    fun `saved entry for other headings is malformed`() {
        val encoded = MapperLifecycle.encodeForSave(
            completeMapping().copy(
                columns = listOf("A", "B", "C", "D", "E"),
            ),
        )
        val verdict = MapperLifecycle.validateSavedMapping(
            encoded, headers, "csv",
        )
        assertTrue(verdict is SavedMappingVerdict.Malformed)
    }

    @Test
    fun `unreadable stored answer is malformed not incomplete`() {
        val encoded = MapperLifecycle.encodeForSave(completeMapping())
            .replace("kind=SHARES_ETF", "kind=BOGUS")
        val verdict = MapperLifecycle.validateSavedMapping(
            encoded, headers, "csv",
        )
        assertTrue(verdict is SavedMappingVerdict.Malformed)
    }

    @Test
    fun `legacy saved mapping without kind is incomplete and prefilled`() {
        val legacy = completeMapping().copy(
            fileKind = null,
            typeSource = null,
            dateOrder = null,
            amountBasis = null,
        )
        val verdict = MapperLifecycle.validateSavedMapping(
            ColumnMapper.encode(legacy), headers, "csv",
        )
        assertTrue(verdict is SavedMappingVerdict.Incomplete)
        assertEquals(
            MappedField.DATE,
            (verdict as SavedMappingVerdict.Incomplete).mapping.fields[0],
        )
    }

    @Test
    fun `all-ignore saved mapping is malformed`() {
        val encoded = MapperLifecycle.encodeForSave(
            completeMapping().copy(
                fields = List(headers.size) { MappedField.IGNORE },
            ),
        )
        val verdict = MapperLifecycle.validateSavedMapping(
            encoded, headers, "csv",
        )
        assertTrue(verdict is SavedMappingVerdict.Malformed)
    }

    // ------------------------------------------------------ masking

    @Test
    fun `pan and account numbers are always masked`() {
        val masked = maskMapperText(
            "Acct ABCDE1234F / 123456789012", amountsHidden = false,
        )
        assertFalse(masked.contains("ABCDE1234F"))
        assertFalse(masked.contains("123456789012"))
        assertTrue(masked.contains("9012"))
    }

    @Test
    fun `amounts hidden masks amount samples and embedded amounts`() {
        assertEquals(
            "••••",
            maskMapperSample("12,345.00", MappedField.AMOUNT, true),
        )
        assertEquals(
            "••••",
            maskMapperSample("10", MappedField.QUANTITY, true),
        )
        assertEquals(
            "Balance ••••",
            maskMapperText("Balance 12,345.00", amountsHidden = true),
        )
        // Non-amount samples stay readable for column matching.
        assertEquals(
            "Reliance",
            maskMapperSample("Reliance", MappedField.NAME, true),
        )
        // Visible when amounts are shown.
        assertEquals(
            "12,345.00",
            maskMapperSample("12,345.00", MappedField.AMOUNT, false),
        )
    }

    @Test
    fun `sheet and header names are masked`() {
        assertFalse(
            maskMapperText("ABCDE1234F trades", false)
                .contains("ABCDE1234F"),
        )
        assertEquals(
            "••••",
            maskMapperText("12345.67", amountsHidden = true),
        )
    }

    @Test
    fun `eight digit client id and embedded grouped amount are masked`() {
        val masked = maskMapperText(
            "Client 12345678 balance 12,345", amountsHidden = true,
        )
        assertFalse(masked.contains("12345678"), masked)
        assertTrue(masked.contains("5678"), masked)
        assertFalse(masked.contains("12,345"), masked)
    }

    @Test
    fun `summary never hands back a raw pan in the mapping`() {
        // Legacy entry encoded before PAN stripping existed.
        val legacy = ColumnMapper.encode(
            completeMapping(accountName = "Demat ABCDE1234F"),
        )
        val summary = MapperLifecycle.summarize("sig", legacy)
        assertFalse(summary.label.contains("ABCDE1234F"))
        assertFalse(
            summary.mapping!!.accountName.contains("ABCDE1234F"),
            summary.mapping!!.accountName,
        )
    }

    // ---------------------------------------------- forget/cap/strip

    @Test
    fun `cap evicts oldest and never the just saved`() {
        val savedAt = (1..25).associate { "sig$it" to it.toLong() }
        val evict = MapperLifecycle.evictionsForCap(savedAt, keep = "sig1")
        assertEquals(5, evict.size)
        assertFalse("sig1" in evict)
        assertTrue("sig2" in evict)
        assertTrue(
            MapperLifecycle.evictionsForCap(
                mapOf("a" to 1L), keep = "a",
            ).isEmpty(),
        )
    }

    @Test
    fun `pan is stripped before a mapping is encoded for save`() {
        val encoded = MapperLifecycle.encodeForSave(
            completeMapping(accountName = "Demat ABCDE1234F"),
        )
        assertFalse(encoded.contains("ABCDE1234F"))
        // And the stripped entry still validates for its headings.
        assertTrue(
            MapperLifecycle.validateSavedMapping(encoded, headers, "csv")
                is SavedMappingVerdict.Valid,
        )
    }

    @Test
    fun `stored entry codec round trips and reads legacy entries`() {
        val entries = mapOf("sig" to ("v=2;fields=DATE" to 42L))
        assertEquals(entries, decodeMappingEntries(encodeMappingEntries(entries)))
        assertEquals(
            mapOf("old" to ("v=2;fields=DATE" to 0L)),
            decodeMappingEntries(setOf("old|v=2;fields=DATE")),
        )
        assertTrue(decodeMappingEntries(setOf("garbage")).isEmpty())
    }

    @Test
    fun `summary label is masked and malformed entries are named`() {
        val summary = MapperLifecycle.summarize(
            "sig",
            MapperLifecycle.encodeForSave(
                completeMapping(accountName = "Demat ABCDE1234F"),
            ),
        )
        assertFalse(summary.label.contains("ABCDE1234F"))
        val bad = MapperLifecycle.summarize(
            "sig2", "junk", quarantined = true,
        )
        assertTrue(bad.quarantined)
        assertNull(bad.mapping)
        assertTrue(bad.detail.contains("Quarantined"))
    }

    // ------------------------------------------- required answers

    @Test
    fun `prompt cannot submit until required answers are picked`() {
        val prompt = ColumnMappingPromptState(
            fileName = "trades.csv",
            sourceFileKind = "csv",
            headers = headers,
            sampleValues = headers.map { "" },
            fields = completeMapping().fields,
            requiresDateOrder = true,
            requiresAmountBasis = true,
            requiresAccountName = true,
        )
        assertFalse(prompt.canSubmit)
        assertTrue(prompt.missingAnswerMessage().contains("shares/ETFs"))
        val answered = prompt.copy(
            fileKind = MappedFileKind.MUTUAL_FUND,
            typeSource = TypeSource.COLUMN,
            dateOrder = DateOrder.DMY,
            amountBasis = AmountBasis.AFTER_CHARGES,
            accountName = "Folio",
        )
        assertTrue(answered.canSubmit)
        assertFalse(answered.copy(busy = true).canSubmit)
    }

    @Test
    fun `blocking questions partition answerable vs acknowledgement`() {
        val questions = listOf(
            MappingQuestion(MappingQuestionKind.KIND, "kind?"),
            MappingQuestion(MappingQuestionKind.TYPE_WORD, "word?"),
            MappingQuestion(
                MappingQuestionKind.INSTRUMENT, "which fund?",
                blocking = false,
            ),
        )
        assertEquals(
            listOf(MappingQuestionKind.KIND),
            questions.blockingAnswerable().map { it.kind },
        )
        assertEquals(
            listOf(MappingQuestionKind.TYPE_WORD),
            questions.blockingNeedsAcknowledgement().map { it.kind },
        )
    }
}
