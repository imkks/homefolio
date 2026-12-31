package com.homefolio.database

import com.homefolio.model.AssetClass
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventMeta
import com.homefolio.model.Money
import com.homefolio.model.QualityReason
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Stream F regression tests for the database layer: key lifecycle
 * decisions, fresh-install retry safety, converter magnitude guards,
 * and entity validation that keeps crafted import/backup rows from
 * poisoning the ledger.
 */
class DatabaseLayerRegressionTest {

    private val now: Instant = Instant.parse("2026-12-27T00:00:00Z")

    @Test
    fun `passphrase decision never mints over an existing database`() {
        assertEquals(
            PassphraseDecision.UNWRAP_EXISTING,
            passphraseDecision(wrappedKeyExists = true, databaseFileExists = true),
        )
        assertEquals(
            PassphraseDecision.REFUSE_MISSING_KEY,
            passphraseDecision(wrappedKeyExists = false, databaseFileExists = true),
        )
        assertEquals(
            PassphraseDecision.DISCARD_ORPHAN_AND_MINT,
            passphraseDecision(wrappedKeyExists = true, databaseFileExists = false),
        )
        assertEquals(
            PassphraseDecision.MINT_FRESH,
            passphraseDecision(wrappedKeyExists = false, databaseFileExists = false),
        )
    }

    @Test
    fun `fresh install retry only when nothing existed`() {
        assertTrue(shouldRetryFreshInstall(databaseExisted = false, wrappedKeyExisted = false))
        assertFalse(shouldRetryFreshInstall(databaseExisted = true, wrappedKeyExisted = false))
        assertFalse(shouldRetryFreshInstall(databaseExisted = false, wrappedKeyExisted = true))
        assertFalse(shouldRetryFreshInstall(databaseExisted = true, wrappedKeyExisted = true))
    }

    @Test
    fun `key minting is serialised process-wide and fsynced`() {
        // UI holder + WorkManager worker can both open the DB on a fresh
        // install; check-then-mint must be atomic within the process or
        // the two instances mint different passphrases and one orphans
        // the other's database.
        val source = readSource(
            "src/main/kotlin/com/homefolio/database/DatabaseKeyManager.kt",
        )
        assertTrue(source.contains("synchronized(PROCESS_LOCK)"), "mint must hold PROCESS_LOCK")
        assertTrue(source.contains("fd.sync()"), "wrapped key write must fsync before rename")
        val factory = readSource(
            "src/main/kotlin/com/homefolio/database/DatabaseFactory.kt",
        )
        assertTrue(
            factory.contains("enableMultiInstanceInvalidation()"),
            "worker writes must invalidate UI Flows",
        )
        assertTrue(
            factory.contains("deleteDatabaseAndKey(appContext, failed)"),
            "fresh-install retry must close the failed instance before deleting files",
        )
    }

    @Test
    fun `converters reject absurd decimal magnitudes`() {
        val converters = Converters()
        // Tiny precision, gigantic plain-string expansion: OOM vector
        // from a crafted backup/import row.
        assertThrows(IllegalArgumentException::class.java) {
            converters.bigDecimalToString(BigDecimal("1E+999999999"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            converters.stringToBigDecimal("1E+999999999")
        }
        assertThrows(IllegalArgumentException::class.java) {
            converters.stringToBigDecimal("0." + "0".repeat(100) + "1")
        }
        // Real ledger values round-trip exactly, scale preserved.
        assertEquals("10.00", converters.bigDecimalToString(BigDecimal("10.00")))
        assertEquals(
            BigDecimal("12345678.123456"),
            converters.stringToBigDecimal("12345678.123456"),
        )
    }

    @Test
    fun `quality reasons parse tolerates blank tokens but not unknown names`() {
        val converters = Converters()
        assertEquals(emptySet<QualityReason>(), converters.stringToQualityReasons(""))
        assertEquals(
            setOf(QualityReason.UNKNOWN_COST),
            converters.stringToQualityReasons("UNKNOWN_COST,"),
        )
        assertEquals(
            setOf(QualityReason.UNKNOWN_COST, QualityReason.UNKNOWN_DATE),
            converters.stringToQualityReasons(" UNKNOWN_COST , UNKNOWN_DATE "),
        )
        assertThrows(IllegalArgumentException::class.java) {
            converters.stringToQualityReasons("NOT_A_REASON")
        }
    }

    @Test
    fun `instrument entity rejects blank isin and bad currency`() {
        fun instrument(isin: String?, currency: String = "INR") = InstrumentEntity(
            id = UUID.randomUUID(),
            assetClass = AssetClass.MUTUAL_FUND,
            name = "Fund",
            isin = isin,
            currency = currency,
            createdAt = now,
            updatedAt = now,
        )
        assertThrows(IllegalArgumentException::class.java) { instrument("") }
        assertThrows(IllegalArgumentException::class.java) { instrument("inf789f01xa0") }
        assertThrows(IllegalArgumentException::class.java) {
            instrument("INF789F01XA0", currency = "inr")
        }
        instrument(null)
        instrument("INF789F01XA0")
    }

    @Test
    fun `ledger and price entities reject absurd decimals`() {
        assertThrows(IllegalArgumentException::class.java) {
            LedgerEventEntity(
                id = UUID.randomUUID(),
                type = LedgerEventType.BUY,
                accountId = UUID.randomUUID(),
                instrumentId = UUID.randomUUID(),
                businessDate = LocalDate.parse("2026-01-01"),
                recordedAt = now,
                quantity = BigDecimal("1E+999999999"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PriceEntity(
                instrumentId = UUID.randomUUID(),
                source = "AMFI_NAV",
                asOf = LocalDate.parse("2026-01-01"),
                price = BigDecimal("1E+999999999"),
                fetchedAt = now,
                feedInstrumentKey = "120716",
            )
        }
    }

    @Test
    fun `dividend reinvestment round-trips through the entity mapper`() {
        val event = DividendReinvest(
            meta = EventMeta(
                accountId = UUID.randomUUID(),
                instrumentId = UUID.randomUUID(),
                businessDate = LocalDate.parse("2025-06-02"),
                recordedAt = now,
                dedupKey = "ingest:synthetic",
            ),
            quantity = BigDecimal("25"),
            pricePerUnit = BigDecimal("20"),
            totalCost = Money.of("500.50"),
            fees = Money.of("0.50"),
        )
        val entity = event.toEntity()
        assertEquals(LedgerEventType.DIVIDEND_REINVEST, entity.type)
        assertEquals(event, entity.toDomain())
        // Gross dividend is the lot cost less separately-stated fees.
        assertEquals(
            0,
            BigDecimal("500").compareTo(event.dividendAmount!!.amount),
        )
    }

    private fun readSource(relative: String): String {
        val candidates = listOf(
            File(relative),
            File("core/database/$relative"),
            File("../core/database/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$relative not found from ${File(".").absolutePath}")
    }
}
