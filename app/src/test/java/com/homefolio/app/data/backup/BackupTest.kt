package com.homefolio.app.data.backup

import com.homefolio.database.AccountEntity
import com.homefolio.database.ImportCancelledLegEntity
import com.homefolio.database.ImportEntity
import com.homefolio.database.ImportItemEntity
import com.homefolio.database.InstrumentEntity
import com.homefolio.database.LedgerEventEntity
import com.homefolio.database.LedgerEventType
import com.homefolio.database.PersonEntity
import com.homefolio.database.PriceEntity
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.EventSource
import com.homefolio.model.QualityReason
import com.homefolio.model.QualityState
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Encrypted backup: format, payload codec and merge planning.
 * Crypto tests use the minimum allowed iteration count so the suite
 * stays fast while still exercising the real KDF path.
 */
class BackupTest {

    private val iterations = BackupFormat.MIN_ITERATIONS
    private val now: Instant = Instant.parse("2026-12-26T06:30:00Z")

    // ------------------------------------------------------------ format

    @Test
    fun `encrypt decrypt round trip`() {
        val plaintext = "ledger-json-bytes".toByteArray()
        val file = BackupFormat.encrypt(
            plaintext, "correct horse battery".toCharArray(), iterations,
        )
        assertTrue(BackupFormat.looksLikeBackup(file))
        assertEquals(
            BackupFormat.Header(BackupFormat.FORMAT_VERSION, iterations),
            BackupFormat.readHeader(file),
        )
        // Ciphertext must not contain the plaintext.
        assertFalse(file.toString(Charsets.ISO_8859_1).contains("ledger-json"))
        assertArrayEquals(
            plaintext,
            BackupFormat.decrypt(file, "correct horse battery".toCharArray()),
        )
    }

    @Test
    fun `same plaintext encrypts differently every time`() {
        val plaintext = "same".toByteArray()
        val a = BackupFormat.encrypt(plaintext, "password-123".toCharArray(), iterations)
        val b = BackupFormat.encrypt(plaintext, "password-123".toCharArray(), iterations)
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun `wrong password is rejected with honest message`() {
        val file = BackupFormat.encrypt(
            "secret".toByteArray(), "right-password".toCharArray(), iterations,
        )
        val error = assertThrows(BackupException.WrongPasswordOrTampered::class.java) {
            BackupFormat.decrypt(file, "wrong-password".toCharArray())
        }
        assertTrue(error.message!!.contains("wrong"))
        assertFalse(error.message!!.contains("wrong-password"))
    }

    @Test
    fun `tampered ciphertext is detected`() {
        val file = BackupFormat.encrypt(
            "secret".toByteArray(), "right-password".toCharArray(), iterations,
        )
        val tampered = file.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 1).toByte()
        assertThrows(BackupException.WrongPasswordOrTampered::class.java) {
            BackupFormat.decrypt(tampered, "right-password".toCharArray())
        }
    }

    @Test
    fun `tampered header is detected`() {
        val file = BackupFormat.encrypt(
            "secret".toByteArray(), "right-password".toCharArray(), iterations,
        )
        // Flip a salt byte: header is GCM additional authenticated data.
        val tampered = file.copyOf()
        tampered[20] = (tampered[20].toInt() xor 1).toByte()
        assertThrows(BackupException::class.java) {
            BackupFormat.decrypt(tampered, "right-password".toCharArray())
        }
    }

    @Test
    fun `non backup and truncated files are rejected`() {
        assertThrows(BackupException.InvalidFile::class.java) {
            BackupFormat.decrypt("not a backup".toByteArray(), "password-123".toCharArray())
        }
        val file = BackupFormat.encrypt(
            "secret".toByteArray(), "right-password".toCharArray(), iterations,
        )
        assertThrows(BackupException::class.java) {
            BackupFormat.decrypt(file.copyOf(30), "right-password".toCharArray())
        }
    }

    @Test
    fun `weak iteration count is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupFormat.encrypt("x".toByteArray(), "password-123".toCharArray(), 1_000)
        }
        assertTrue(BackupFormat.DEFAULT_ITERATIONS >= 210_000)
    }

    // ------------------------------------------------------------- codec

    @Test
    fun `payload json round trip is exact`() {
        val payload = fixturePayload()
        val decoded = BackupPayloadCodec.decode(BackupPayloadCodec.encode(payload))
        assertEquals(payload, decoded)
    }

    @Test
    fun `full encrypted backup round trip`() {
        val payload = fixturePayload()
        val file = BackupFormat.encrypt(
            BackupPayloadCodec.encode(payload),
            "family passphrase".toCharArray(),
            iterations,
        )
        val decoded = BackupPayloadCodec.decode(
            BackupFormat.decrypt(file, "family passphrase".toCharArray()),
        )
        assertEquals(payload, decoded)
        assertEquals(1, decoded.counts.people)
        assertEquals(4, decoded.counts.events)
        assertEquals(1, decoded.counts.cancelledLegs)
        assertTrue(
            decoded.counts.describe().contains("1 cancelled leg"),
            decoded.counts.describe(),
        )
    }

    @Test
    fun `old backup without prev close decodes it as unknown`() {
        val json = BackupPayloadCodec.encode(fixturePayload())
            .toString(Charsets.UTF_8)
        assertTrue(json.contains("\"prevClose\":\"129.25\""))
        val oldJson = json.replace(",\"prevClose\":\"129.25\"", "")
        val decoded = BackupPayloadCodec.decode(oldJson.toByteArray())
        assertNull(decoded.prices.single().prevClose)
        // And the current form preserves it exactly.
        val current = BackupPayloadCodec.decode(json.toByteArray())
        assertEquals(BigDecimal("129.25"), current.prices.single().prevClose)
    }

    @Test
    fun `payload never carries secrets or consent`() {
        val json = BackupPayloadCodec.encode(fixturePayload())
            .toString(Charsets.UTF_8)
        assertFalse(json.contains("casPassword", ignoreCase = true))
        assertFalse(json.contains("feedConsent", ignoreCase = true))
        assertFalse(json.contains("requestLog", ignoreCase = true))
        // Masked PAN only.
        assertTrue(json.contains("ABC****F"))
    }

    @Test
    fun `raw pan in payload is rejected`() {
        val json = BackupPayloadCodec.encode(fixturePayload())
            .toString(Charsets.UTF_8)
            .replace("ABC****F", "ABCDE1234F")
        assertThrows(BackupException.InvalidFile::class.java) {
            BackupPayloadCodec.decode(json.toByteArray())
        }
    }

    @Test
    fun `dangling reference in payload is rejected`() {
        val payload = fixturePayload()
        val broken = payload.copy(
            events = payload.events.mapIndexed { index, event ->
                if (index == 0) event.copy(accountId = UUID.randomUUID()) else event
            },
        )
        assertThrows(BackupException.InvalidFile::class.java) {
            BackupPayloadCodec.decode(BackupPayloadCodec.encode(broken))
        }
    }

    @Test
    fun `unknown cost and date stay unknown`() {
        val decoded = BackupPayloadCodec.decode(
            BackupPayloadCodec.encode(fixturePayload()),
        )
        val opening = decoded.events.single { it.type == LedgerEventType.OPENING_LOT }
        assertEquals(null, opening.businessDate)
        assertEquals(null, opening.totalCost)
        assertEquals(null, opening.costPerUnit)
    }

    // ------------------------------------------------------------- merge

    @Test
    fun `merging the same backup twice is a no op`() {
        val payload = fixturePayload()
        val plan = BackupMergePlanner.plan(existing = payload, incoming = payload)
        assertTrue(plan.isNoOp)
        assertEquals(0, plan.newEvents)
        assertEquals(payload.events.size, plan.duplicateEvents)
    }

    @Test
    fun `merge dedups by dedup key and remaps instrument by isin`() {
        val existing = fixturePayload()
        // Same statement re-imported on another phone: fresh UUIDs for
        // person/account/instrument/event, same ISIN + dedup identity.
        val incomingPerson = existing.people[0].copy(id = UUID.randomUUID())
        val incomingAccount = existing.accounts[0].copy(
            id = UUID.randomUUID(), personId = incomingPerson.id,
        )
        val incomingInstrument = existing.instruments[0].copy(id = UUID.randomUUID())
        val duplicateBuy = existing.events[0].copy(
            id = UUID.randomUUID(),
            accountId = incomingAccount.id,
            instrumentId = incomingInstrument.id,
            personId = incomingPerson.id,
            importId = null,
        )
        val newSell = existing.events[1].copy(
            id = UUID.randomUUID(),
            accountId = incomingAccount.id,
            instrumentId = incomingInstrument.id,
            personId = incomingPerson.id,
            dedupKey = "cas|folio|2026-12-01|sell",
            importId = null,
        )
        val incoming = existing.copy(
            people = listOf(incomingPerson),
            accounts = listOf(incomingAccount),
            instruments = listOf(incomingInstrument),
            events = listOf(duplicateBuy, newSell),
            prices = emptyList(),
            imports = emptyList(),
            importItems = emptyList(),
        )
        val plan = BackupMergePlanner.plan(existing, incoming)
        assertEquals(1, plan.newEvents)
        assertEquals(1, plan.duplicateEvents)
        // Instrument matched by ISIN: no new instrument, event remapped.
        assertTrue(plan.instrumentsToInsert.isEmpty())
        assertEquals(
            existing.instruments[0].id,
            plan.eventsToInsert.single().instrumentId,
        )
        // People/accounts are UUID-identity only (masked PAN never merges).
        assertEquals(1, plan.peopleToInsert.size)
        assertEquals(1, plan.accountsToInsert.size)
    }

    @Test
    fun `merge skips reversal of already reversed event`() {
        val existing = fixturePayload()
        val target = existing.events[0]
        val alreadyReversed = existing.copy(
            events = existing.events + LedgerEventEntity(
                id = UUID.randomUUID(),
                type = LedgerEventType.REVERSAL,
                accountId = target.accountId,
                instrumentId = target.instrumentId,
                personId = target.personId,
                recordedAt = now,
                reversalOf = target.id,
            ),
        )
        val incomingReversal = LedgerEventEntity(
            id = UUID.randomUUID(),
            type = LedgerEventType.REVERSAL,
            accountId = target.accountId,
            instrumentId = target.instrumentId,
            personId = target.personId,
            recordedAt = now,
            reversalOf = target.id,
        )
        val incoming = existing.copy(
            events = listOf(incomingReversal),
            prices = emptyList(),
            imports = emptyList(),
            importItems = emptyList(),
        )
        val plan = BackupMergePlanner.plan(alreadyReversed, incoming)
        assertEquals(0, plan.newEvents)
        assertEquals(1, plan.duplicateEvents)
    }

    @Test
    fun `merge into empty ledger inserts everything`() {
        val payload = fixturePayload()
        val empty = payload.copy(
            people = emptyList(),
            accounts = emptyList(),
            instruments = emptyList(),
            events = emptyList(),
            prices = emptyList(),
            imports = emptyList(),
            importItems = emptyList(),
            cancelledLegs = emptyList(),
        )
        val plan = BackupMergePlanner.plan(empty, payload)
        assertEquals(payload.people.size, plan.peopleToInsert.size)
        assertEquals(payload.accounts.size, plan.accountsToInsert.size)
        assertEquals(payload.instruments.size, plan.instrumentsToInsert.size)
        assertEquals(payload.events.size, plan.eventsToInsert.size)
        assertEquals(payload.importItems.size, plan.importItemsToInsert.size)
        assertEquals(
            payload.cancelledLegs.size, plan.cancelledLegsToInsert.size,
        )
        assertEquals(0, plan.duplicateEvents)
        // Reversals insert after their targets.
        val reversalIndex = plan.eventsToInsert.indexOfFirst {
            it.type == LedgerEventType.REVERSAL
        }
        assertEquals(plan.eventsToInsert.lastIndex, reversalIndex)
    }

    @Test
    fun `tax overrides round trip through backup codec and merge without overwriting local`() {
        val overrideA = com.homefolio.app.data.mapper.TaxOverride(
            key = "INF209K01UN8",
            taxAssetClass = com.homefolio.tax.AssetClass.EQUITY_MF,
            fmv31Jan2018PerUnit = BigDecimal("42.50"),
            sttPaidOnTransfer = true,
        )
        val overrideB = com.homefolio.app.data.mapper.TaxOverride(
            key = "IN0020200104",
            sgbHeldFromOriginalIssue = true,
            sgbRedeemedAtMaturity = false,
        )
        val withOverrides = fixturePayload().copy(taxOverrides = listOf(overrideA, overrideB))
        val decoded = BackupPayloadCodec.decode(BackupPayloadCodec.encode(withOverrides))
        assertEquals(listOf(overrideA, overrideB), decoded.taxOverrides)

        val local = fixturePayload().copy(
            taxOverrides = listOf(
                overrideA.copy(taxAssetClass = com.homefolio.tax.AssetClass.MF_OTHER),
            ),
        )
        val plan = BackupMergePlanner.plan(existing = local, incoming = withOverrides)
        // Local overrideA wins; only missing overrideB is added.
        assertEquals(listOf(overrideB), plan.taxOverridesToSave)
        assertFalse(plan.isNoOp)
    }

    @Test
    fun `merge downgrades items for pre-existing events so undo cannot reverse them`() {
        val existing = fixturePayload()
        // A new import batch from the backup whose item points at an
        // event that already exists here. Keeping classification NEW
        // would let undo of the merged batch reverse that old event.
        val newImportId = UUID.randomUUID()
        val incoming = existing.copy(
            imports = listOf(
                existing.imports.single().copy(id = newImportId),
            ),
            importItems = listOf(
                existing.importItems.single().copy(
                    id = UUID.randomUUID(),
                    importId = newImportId,
                ),
            ),
        )
        val plan = BackupMergePlanner.plan(existing, incoming)
        assertEquals(0, plan.newEvents)
        val item = plan.importItemsToInsert.single()
        assertEquals(existing.events[0].id, item.eventId)
        assertEquals(ImportItemEntity.DUPLICATE, item.classification)
    }

    @Test
    fun `merge inserts cancelled legs missing from existing batch`() {
        val payload = fixturePayload()
        // Batch already here (restored before legs were
        // carried); incoming backup has its leg.
        val existing = payload.copy(cancelledLegs = emptyList())
        val plan = BackupMergePlanner.plan(existing, payload)
        assertEquals(
            payload.cancelledLegs, plan.cancelledLegsToInsert,
        )
        assertFalse(plan.isNoOp)
        // Re-merge after landing: content dedup makes it a
        // no-op even under a fresh leg id from another phone.
        val relanded = payload.copy(
            cancelledLegs = payload.cancelledLegs.map {
                it.copy(id = UUID.randomUUID())
            },
        )
        val remerge = BackupMergePlanner.plan(payload, relanded)
        assertTrue(
            remerge.cancelledLegsToInsert.isEmpty(),
            remerge.cancelledLegsToInsert.toString(),
        )
        // Two identical legs in one statement are twins, not
        // duplicates: both land when neither is here.
        val twins = payload.copy(
            cancelledLegs = payload.cancelledLegs +
                payload.cancelledLegs.map {
                    it.copy(id = UUID.randomUUID())
                },
        )
        val twinPlan = BackupMergePlanner.plan(existing, twins)
        assertEquals(2, twinPlan.cancelledLegsToInsert.size)
        // A leg naming an unknown batch never inserts.
        val orphan = payload.copy(
            cancelledLegs = payload.cancelledLegs.map {
                it.copy(
                    id = UUID.randomUUID(),
                    importId = UUID.randomUUID(),
                )
            },
        )
        assertTrue(
            BackupMergePlanner.plan(existing, orphan)
                .cancelledLegsToInsert.isEmpty(),
        )
    }

    @Test
    fun `decode refuses wrong-typed cancelled legs and settings`() {
        // Present-but-wrong-type must not decode as empty/defaults:
        // dropping cancelled legs resurrects reversed rows, and
        // defaulting settings can weaken the carried app lock.
        val json = BackupPayloadCodec.encode(fixturePayload())
            .toString(Charsets.UTF_8)
        val legsAsObject = json.replace(
            Regex(""""cancelledLegs":\[.*?]"""),
            """"cancelledLegs":{}""",
        )
        assertTrue(legsAsObject != json)
        assertThrows(BackupException::class.java) {
            BackupPayloadCodec.decode(legsAsObject.toByteArray(Charsets.UTF_8))
        }
        val settingsAsList = json.replace(
            Regex(""""settings":\{[^}]*\}"""),
            """"settings":[]""",
        )
        assertTrue(settingsAsList != json)
        assertThrows(BackupException::class.java) {
            BackupPayloadCodec.decode(settingsAsList.toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun `merge downgrades item for skipped already-reversed reversal`() {
        val existing = fixturePayload()
        val target = existing.events[0]
        val alreadyReversed = existing.copy(
            events = existing.events + LedgerEventEntity(
                id = UUID.randomUUID(),
                type = LedgerEventType.REVERSAL,
                accountId = target.accountId,
                instrumentId = target.instrumentId,
                personId = target.personId,
                recordedAt = now,
                reversalOf = target.id,
            ),
        )
        val incomingReversal = LedgerEventEntity(
            id = UUID.randomUUID(),
            type = LedgerEventType.REVERSAL,
            accountId = target.accountId,
            instrumentId = target.instrumentId,
            personId = target.personId,
            recordedAt = now,
            reversalOf = target.id,
        )
        val newImportId = UUID.randomUUID()
        val incoming = existing.copy(
            events = listOf(incomingReversal),
            prices = emptyList(),
            imports = listOf(
                existing.imports.single().copy(id = newImportId),
            ),
            importItems = listOf(
                existing.importItems.single().copy(
                    id = UUID.randomUUID(),
                    importId = newImportId,
                    eventId = incomingReversal.id,
                ),
            ),
            cancelledLegs = emptyList(),
        )
        val plan = BackupMergePlanner.plan(alreadyReversed, incoming)
        assertEquals(0, plan.newEvents)
        val item = plan.importItemsToInsert.single()
        // The reversal was already applied here; the item must not
        // stay NEW pointing at an event that never inserted.
        assertNull(item.eventId)
        assertEquals(ImportItemEntity.DUPLICATE, item.classification)
    }

    @Test
    fun `decode rejects oversized plaintext and row floods`() {
        assertThrows(BackupException::class.java) {
            BackupPayloadCodec.decode(ByteArray(64 * 1024 * 1024 + 1))
        }
        val flood = buildString {
            append("{\"schemaVersion\":1,\"exportedAt\":\"2026-12-26T10:00:00Z\",\"events\":[")
            repeat(600_001) { append("{},") }
            append("{}]}")
        }
        assertThrows(BackupException::class.java) {
            BackupPayloadCodec.decode(flood.toByteArray(Charsets.UTF_8))
        }
    }

    // ------------------------------------------------------------ fixture

    private fun fixturePayload(): BackupPayload {
        val personId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val accountId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val instrumentId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val importId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val buyId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val sellId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val openingId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val reversalId = UUID.fromString("88888888-8888-8888-8888-888888888888")

        val person = PersonEntity(
            id = personId,
            displayName = "Asha \"quoted\" \\ test",
            panMasked = "ABC****F",
            relationship = "Self",
            createdAt = now,
            updatedAt = now,
        )
        val account = AccountEntity(
            id = accountId,
            personId = personId,
            type = AccountType.MF_FOLIO,
            label = "MF folio",
            institution = "CAMS",
            identifierMasked = "Folio ••4821",
            createdAt = now,
            updatedAt = now,
        )
        val instrument = InstrumentEntity(
            id = instrumentId,
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Example Flexi Cap Fund — Direct Growth",
            isin = "INF209K01UN8",
            schemeCode = "120503",
            createdAt = now,
            updatedAt = now,
        )
        val buy = LedgerEventEntity(
            id = buyId,
            type = LedgerEventType.BUY,
            accountId = accountId,
            instrumentId = instrumentId,
            personId = personId,
            businessDate = LocalDate.of(2026, 1, 5),
            recordedAt = now,
            dedupKey = "cas|folio-4821|2026-01-05|buy|10",
            occurrenceIndex = 0,
            source = EventSource.CAS_IMPORT,
            importId = importId,
            quantity = BigDecimal("10.500"),
            pricePerUnit = BigDecimal("95.25"),
            totalCost = BigDecimal("1000.13"),
        )
        val sell = LedgerEventEntity(
            id = sellId,
            type = LedgerEventType.SELL,
            accountId = accountId,
            instrumentId = instrumentId,
            personId = personId,
            businessDate = LocalDate.of(2026, 12, 1),
            recordedAt = now,
            dedupKey = "cas|folio-4821|2026-12-01|sell|2",
            source = EventSource.CAS_IMPORT,
            quantity = BigDecimal("2"),
            totalProceeds = BigDecimal("260.00"),
            fees = BigDecimal("1.50"),
        )
        val opening = LedgerEventEntity(
            id = openingId,
            type = LedgerEventType.OPENING_LOT,
            accountId = accountId,
            instrumentId = instrumentId,
            personId = personId,
            businessDate = null,
            recordedAt = now,
            qualityState = QualityState.PARTIAL,
            qualityReasons = setOf(QualityReason.UNKNOWN_COST, QualityReason.UNKNOWN_DATE),
            quantity = BigDecimal("5"),
        )
        val reversal = LedgerEventEntity(
            id = reversalId,
            type = LedgerEventType.REVERSAL,
            accountId = accountId,
            instrumentId = instrumentId,
            personId = personId,
            recordedAt = now,
            reversalOf = sellId,
            reversalReason = "Entered twice",
        )
        val importBatch = ImportEntity(
            id = importId,
            sourceKind = "CAMS_CAS",
            fileNameSanitised = "statement.pdf",
            fileHash = "abc123",
            panMasked = "ABC****F",
            personId = personId,
            committedAt = now,
            totalRows = 1,
            newCount = 1,
        )
        val importItem = ImportItemEntity(
            id = UUID.fromString("99999999-9999-9999-9999-999999999999"),
            importId = importId,
            eventId = buyId,
            classification = ImportItemEntity.NEW,
            sourceRow = 1,
            dedupKey = buy.dedupKey,
            occurrenceIndex = 0,
        )
        val cancelledLeg = ImportCancelledLegEntity(
            id = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            importId = importId,
            accountKey = "AMC:hash",
            instrumentKey = "INF209K01UN8",
            eventType = "BUY",
            tradeDate = LocalDate.of(2026, 1, 5),
            quantity = BigDecimal("10.500"),
            amount = BigDecimal("1000.13"),
            folioMasked = "Folio ••4821",
            panMasked = "ABC****F",
        )
        val price = PriceEntity(
            instrumentId = instrumentId,
            source = "AMFI_NAV",
            asOf = LocalDate.of(2026, 12, 24),
            price = BigDecimal("131.4567"),
            prevClose = BigDecimal("129.25"),
            fetchedAt = now,
            feedInstrumentKey = "120503",
        )
        return BackupPayload(
            exportedAt = now,
            people = listOf(person),
            accounts = listOf(account),
            instruments = listOf(instrument),
            events = listOf(buy, sell, opening, reversal),
            prices = listOf(price),
            imports = listOf(importBatch),
            importItems = listOf(importItem),
            cancelledLegs = listOf(cancelledLeg),
            settings = BackupSettings(
                amountsHidden = true,
                scopeId = personId.toString(),
            ),
        )
    }
}
