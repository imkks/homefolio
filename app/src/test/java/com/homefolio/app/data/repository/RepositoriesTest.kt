package com.homefolio.app.data.repository

import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.MappingContext
import com.homefolio.app.data.sample.SampleData
import com.homefolio.feeds.ConsentState
import com.homefolio.feeds.FeedSource
import com.homefolio.ingest.Classification
import com.homefolio.ingest.ClassifiedTransaction
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.InstrumentRef
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.model.PanScope
import com.homefolio.privacy.AmountVisibility
import com.homefolio.privacy.DataCategory
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Repository tests need kotlinx-coroutines on the test classpath (it is a
 * main dependency of the data layer for Flow/StateFlow).
 */
class RepositoriesTest {

    @Test
    fun `portfolio repository derives sample snapshot from flow`() = runBlocking {
        val source = InMemoryPortfolioDataSource(SampleData.portfolioData())
        val repository = DefaultPortfolioRepository(source) { SampleData.DEFAULT_AS_OF }
        val snapshot = repository.observeSnapshot().first()
        assertEquals(0, BigDecimal("18426540").compareTo(snapshot.netWorth))
        assertEquals(2, snapshot.people.size)

        val keshavOnly = repository.snapshot(PanScope.PersonScope(SampleData.keshavId))
        assertEquals(1, keshavOnly.people.size)
        assertTrue(keshavOnly.netWorth < snapshot.netWorth)
    }

    @Test
    fun `import commit is idempotent and undo reverses`() = runBlocking {
        val source = InMemoryPortfolioDataSource(SampleData.portfolioData())
        val imports = InMemoryImportRepository(source)
        val account = SampleData.accounts().first()
        val instrument = SampleData.instruments().first()
        val resolver = ImportIdentityResolver {
            MappingContext(account.id, instrument.id, SampleData.keshavId)
        }
        val parsed = ParsedTransaction(
            source = SourceKind.CAMS_CAS,
            instrument = InstrumentRef(name = instrument.name),
            type = TxType.PURCHASE,
            tradeDate = LocalDate.of(2026, 12, 1),
            quantity = BigDecimal("10"),
            price = BigDecimal("100"),
            amount = BigDecimal("1000"),
        )
        val preview = ImportPreview(
            source = SourceKind.CAMS_CAS,
            fileName = "statement.txt",
            transactions = listOf(
                ClassifiedTransaction(0, parsed, Classification.New),
                ClassifiedTransaction(
                    1, parsed,
                    Classification.Duplicate("existing-1", "same fingerprint"),
                ),
            ),
        )
        val batch = imports.preview(preview, resolver)
        assertEquals(ImportBatchStatus.PREVIEW, batch.status)
        assertEquals(1, batch.newCount)
        assertEquals(1, batch.duplicateCount)

        val before = source.current.events.size
        val result = imports.commit(batch.id)
        assertEquals(1, result.inserted)
        assertEquals(before + 1, source.current.events.size)
        assertEquals(ImportBatchStatus.COMMITTED, result.batch.status)

        val undone = imports.undo(batch.id)
        assertEquals(ImportBatchStatus.UNDONE, undone.status)
        // Append-only: reversal added, original retained for audit.
        assertEquals(before + 2, source.current.events.size)

        val batches = imports.observeBatches().first()
        assertEquals(ImportBatchStatus.UNDONE, batches.single().status)
    }

    @Test
    fun `privacy repository gates consent masking and delete`() = runBlocking {
        var deleted = false
        val privacy = InMemoryPrivacyRepository(
            onDeleteData = { deleted = true },
        )
        assertEquals(ConsentState.NOT_ASKED, privacy.state.value.feedConsent.state)
        assertFalse(
            privacy.state.value.feedConsent.canFetch(FeedSource.AMFI_NAV),
        )

        privacy.grantFeedConsent()
        assertTrue(privacy.state.value.feedConsent.canFetch(FeedSource.AMFI_NAV))
        // Yahoo stays opt-in even after consent.
        assertFalse(privacy.state.value.feedConsent.canFetch(FeedSource.YAHOO_CHART))
        privacy.setFeedSourceEnabled(FeedSource.AMFI_NAV, false)
        assertFalse(privacy.state.value.feedConsent.canFetch(FeedSource.AMFI_NAV))

        privacy.setAmountVisibility(AmountVisibility.MASKED)
        assertTrue(privacy.state.value.amountsMasked)

        val disclosure = privacy.networkDisclosure()
        assertTrue(disclosure.fullText().contains("Never sent"))

        val plan = privacy.deletePlan(setOf(DataCategory.HOLDINGS_AND_TRANSACTIONS))
        assertFalse(privacy.executeDelete(plan, "nope"))
        assertFalse(deleted)
        assertTrue(privacy.executeDelete(plan, "DELETE"))
        assertTrue(deleted)
    }

    @Test
    fun `replace all clears dedup identities`() = runBlocking {
        val source = InMemoryPortfolioDataSource(SampleData.portfolioData())
        val event = SampleData.events().first()
        // Same dedup identity already present -> duplicate.
        val duplicate = source.appendEvents(listOf(event)).single()
        assertTrue(duplicate is com.homefolio.ledger.AppendResult.Duplicate)

        source.replaceAll(com.homefolio.app.data.model.PortfolioData())
        val appended = source.appendEvents(listOf(event)).single()
        assertTrue(appended is com.homefolio.ledger.AppendResult.Appended)
        assertEquals(UUID::class.java, event.id.javaClass)
    }
}
