package com.homefolio.app.feature.datahealth

import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.feature.lookthrough.MfDisclosureSync
import com.homefolio.feeds.ConsentState
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.PanScope
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import com.homefolio.tax.AssetClass as TaxAssetClass

/**
 * Batch instrument questions: only unsettled facts are asked,
 * settled tax class (override or AMFI category) is not, and
 * the Sync MF Holdings check reports its pipeline stop.
 */
class InstrumentQuestionsTest {

    private val asOf: LocalDate = LocalDate.of(2026, 12, 25)
    private val personId: UUID = UUID.randomUUID()
    private val accountId: UUID = UUID.randomUUID()

    private fun instrument(
        name: String,
        assetClass: AssetClass,
        schemeCode: String? = null,
    ) = Instrument(
        id = UUID.randomUUID(),
        assetClass = assetClass,
        name = name,
        schemeCode = schemeCode,
    )

    private fun data(
        instruments: List<Instrument>,
        amfiCategories: Map<UUID, String> = emptyMap(),
    ) = PortfolioData(
        people = listOf(Person(id = personId, displayName = "Keshav")),
        accounts = listOf(
            Account(
                id = accountId,
                personId = personId,
                type = AccountType.MF_FOLIO,
                label = "Folio",
                identifierMasked = "••••4821",
            ),
        ),
        instruments = instruments,
        events = instruments.map { instrument ->
            Buy(
                meta = EventMeta(
                    id = UUID.randomUUID(),
                    accountId = accountId,
                    instrumentId = instrument.id,
                    personId = personId,
                    businessDate = asOf.minusYears(1),
                    recordedAt = Instant.parse("2026-12-25T00:00:00Z"),
                ),
                quantity = BigDecimal("10"),
                totalCost = Money(BigDecimal("10000")),
            )
        },
        amfiCategories = amfiCategories,
    )

    @Test
    fun `unsettled fund tax class is asked, settled is not`() {
        val unsettled = instrument(
            "Zeta One Fund", AssetClass.MUTUAL_FUND, schemeCode = "1",
        )
        val categorySettled = instrument(
            "Zeta Liquid Fund", AssetClass.MUTUAL_FUND, schemeCode = "2",
        )
        val overrideSettled = instrument(
            "Zeta Two Fund", AssetClass.MUTUAL_FUND, schemeCode = "3",
        )
        val portfolio = data(
            listOf(unsettled, categorySettled, overrideSettled),
            amfiCategories = mapOf(
                categorySettled.id to
                    "Open Ended Schemes(Debt Scheme - Liquid Fund)",
            ),
        )
        val overrides = mapOf(
            TaxOverride.keyFor(overrideSettled) to TaxOverride(
                key = TaxOverride.keyFor(overrideSettled),
                taxAssetClass = TaxAssetClass.EQUITY_MF,
            ),
        )
        val questions = InstrumentQuestions.taxClassQuestions(
            portfolio, PanScope.Family, asOf, overrides,
        )
        assertEquals(listOf(unsettled.id), questions.map { it.instrument.id })
        assertEquals(
            setOf(categorySettled.id, overrideSettled.id),
            InstrumentQuestions.settledTaxClassInstrumentIds(
                portfolio, asOf, overrides,
            ),
        )
    }

    @Test
    fun `other asset class is asked its kind`() {
        val unknown = instrument("Mystery Holding", AssetClass.OTHER)
        val equity = instrument("Reliance Industries", AssetClass.EQUITY)
        val questions = InstrumentQuestions.kindQuestions(
            data(listOf(unknown, equity)), PanScope.Family, asOf,
        )
        assertEquals(listOf(unknown.id), questions.map { it.instrument.id })
    }

    @Test
    fun `kind answers split ETF from mutual fund`() {
        // ETF is exchange-traded: EQUITY, like import's etf
        // kind hint — never MUTUAL_FUND fund handling.
        assertEquals(
            AssetClass.EQUITY,
            InstrumentQuestions.KindAnswer.ETF.assetClass,
        )
        assertEquals(
            AssetClass.MUTUAL_FUND,
            InstrumentQuestions.KindAnswer.MUTUAL_FUND.assetClass,
        )
        assertEquals(
            AssetClass.EQUITY,
            InstrumentQuestions.KindAnswer.COMPANY_SHARE.assetClass,
        )
    }

    @Test
    fun `sync check stops at sample, consent, then source`() {
        assertEquals(
            MfDisclosureSync.Outcome.SAMPLE,
            MfDisclosureSync.check(
                isSample = true,
                consentState = ConsentState.GRANTED,
            ).outcome,
        )
        assertEquals(
            MfDisclosureSync.Outcome.NO_CONSENT,
            MfDisclosureSync.check(
                isSample = false,
                consentState = ConsentState.NOT_ASKED,
            ).outcome,
        )
        val noSource = MfDisclosureSync.check(
            isSample = false,
            consentState = ConsentState.GRANTED,
        )
        assertEquals(MfDisclosureSync.Outcome.NO_SOURCE, noSource.outcome)
        // The source exists now (bulk archive): the message must
        // point at Settings bulk downloads, not claim there is
        // nothing to sync.
        assertTrue(
            noSource.message.contains("Bulk downloads"),
            noSource.message,
        )
        assertTrue(
            noSource.message.contains("never"),
            noSource.message,
        )
    }
}
