package com.homefolio.app.ui.state

import com.homefolio.app.data.model.PortfolioData
import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Buy
import com.homefolio.model.EventMeta
import com.homefolio.model.Instrument
import com.homefolio.model.Money
import com.homefolio.model.Person
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LedgerCsvAttributionTest {

    @Test
    fun `csv person is account owner first like every total`() {
        val ownerId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val filedId = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val accountId = UUID.fromString("00000000-0000-4000-8000-000000000011")
        val instrumentId = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val data = PortfolioData(
            people = listOf(
                Person(id = ownerId, displayName = "Owner Person"),
                Person(id = filedId, displayName = "Filed Person"),
            ),
            accounts = listOf(
                Account(
                    id = accountId,
                    personId = ownerId,
                    type = AccountType.DEMAT,
                    label = "Demat",
                    identifierMasked = "••••••4821",
                ),
            ),
            instruments = listOf(
                Instrument(
                    id = instrumentId,
                    assetClass = AssetClass.EQUITY,
                    name = "Example Ltd",
                    symbol = "EXAMPLE",
                ),
            ),
            events = listOf(
                Buy(
                    meta = EventMeta(
                        id = UUID.fromString(
                            "00000000-0000-4000-8000-000000000031",
                        ),
                        accountId = accountId,
                        instrumentId = instrumentId,
                        personId = filedId,
                        businessDate = LocalDate.of(2026, 1, 5),
                        recordedAt = Instant.parse("2026-01-05T00:00:00Z"),
                    ),
                    quantity = BigDecimal("10"),
                    totalCost = Money(BigDecimal("10000")),
                ),
            ),
        )
        val csv = ledgerCsvExport(data)
        assertTrue("Owner Person" in csv, csv)
        assertTrue("Filed Person" !in csv, csv)
    }
}
