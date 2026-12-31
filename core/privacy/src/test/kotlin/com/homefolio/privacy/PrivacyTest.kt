package com.homefolio.privacy

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivacyTest {
    @Test
    fun `pan masking keeps first two and last one, length preserved`() {
        assertEquals("AB•••••••F", PanMask.mask("ABCDE1234F"))
        assertEquals(10, PanMask.mask("ABCDE1234F").length)
        assertEquals("AB•••••••F", PanMask.mask(" abcde1234f "))
        assertTrue(PanMask.isValidPan("ABCDE1234F"))
        assertFalse(PanMask.isValidPan("ABCD1234F"))
        assertThrows<IllegalArgumentException> { PanMask.mask("not-a-pan") }
    }

    @Test
    fun `pan redacted inside free text, other text untouched`() {
        assertEquals(
            "Statement for AB•••••••F failed",
            PanMask.redactInText("Statement for ABCDE1234F failed"),
        )
        assertEquals(
            "folio abcde1234f x",
            PanMask.redactInText("folio abcde1234f x").replace("AB•••••••F", "abcde1234f"),
        )
        assertTrue(PanMask.redactInText("folio abcde1234f").contains("AB•••••••F"))
    }

    @Test
    fun `account masking keeps tail only`() {
        assertEquals("••••••1234", AccountMask.mask("1234561234"))
        assertEquals("•••", AccountMask.mask("123"))
    }

    @Test
    fun `amount masking and indian grouping`() {
        assertEquals("₹ ••••", AmountMask.render(BigDecimal("1234567.8"), AmountVisibility.MASKED))
        assertEquals("₹ 12,34,567.80", AmountMask.render(BigDecimal("1234567.8"), AmountVisibility.SHOWN))
        assertEquals("1,000.00", AmountMask.formatIndian(BigDecimal("1000")))
        assertEquals("1,00,00,000.00", AmountMask.formatIndian(BigDecimal("10000000")))
        assertEquals("-12,345.50", AmountMask.formatIndian(BigDecimal("-12345.5")))
        assertEquals("0.00", AmountMask.formatIndian(BigDecimal.ZERO))
    }

    @Test
    fun `app lock policy cold start, timeout and off`() {
        val now = Instant.parse("2026-12-25T10:00:00Z")
        val policy = AppLockPolicy(autoLockAfter = Duration.ofMinutes(1))
        assertTrue(policy.shouldLock(null, now)) // cold start
        assertFalse(policy.shouldLock(now.minusSeconds(30), now))
        assertTrue(policy.shouldLock(now.minusSeconds(61), now))
        assertTrue(AppLockPolicy.STRICT.shouldLock(now, now))
        assertFalse(AppLockPolicy.OFF.shouldLock(null, now))
        assertTrue(policy.hideInRecents)
    }

    @Test
    fun `delete plan expands holdings deletion to cache and log, identity first`() {
        val plan = DeleteDataPlan.planFor(setOf(DataCategory.HOLDINGS_AND_TRANSACTIONS))
        assertEquals(
            listOf(
                DataCategory.HOLDINGS_AND_TRANSACTIONS,
                DataCategory.PRICE_CACHE,
                DataCategory.REQUEST_LOG,
            ),
            plan.categories,
        )
        val all = DeleteDataPlan.everything()
        assertEquals(DataCategory.IDENTITY, all.categories.first())
        assertEquals(DataCategory.entries.size, all.categories.size)
        assertTrue(all.isConfirmed(" delete "))
        assertFalse(all.isConfirmed("yes"))
        assertTrue(all.summaryLines().any { it.contains("no server copy") })
        assertThrows<IllegalArgumentException> { DeleteDataPlan.planFor(emptySet()) }
    }

    @Test
    fun `disclosure states sources, never-sent list and log`() {
        val disclosure = DisclosureBuilder.build(
            listOf(
                SourceDisclosure(
                    "AMFI daily NAV file", "portal.amfiindia.com",
                    "nothing about you (bulk public file)", "latest mutual fund NAVs", true,
                ),
                SourceDisclosure(
                    "Yahoo Finance chart (fallback)", "query1.finance.yahoo.com",
                    "stock symbols only", "fallback equity prices", false,
                ),
            ),
        )
        val text = disclosure.fullText()
        assertTrue(text.contains("portal.amfiindia.com"))
        assertTrue(text.contains("off unless you turn it on"))
        assertTrue(text.contains("Never sent"))
        assertTrue(text.contains("PAN"))
        // Accurate, not absolute: a per-holding lookup does send
        // the instrument code, so the text must say so instead of
        // claiming what you own is never sent.
        assertTrue(text.contains("only the fund or share code"))
        assertFalse(text.contains("what you own"))
        assertTrue(text.contains("What left this phone"))
        assertTrue(text.contains("No analytics"))
    }
}
