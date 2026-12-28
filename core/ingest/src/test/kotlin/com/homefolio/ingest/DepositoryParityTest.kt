package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Parser parity Round 1 stream B: depository NSDL/CDSL/DPC9.
 * Oracle: Chavanni cdsl_dpc9.py (static plain text), cited per test.
 * All fixtures synthetic.
 */
class DepositoryParityTest {

    private fun assertBd(expected: String, actual: BigDecimal?) =
        assertEquals(
            0, BigDecimal(expected).compareTo(actual),
            "expected $expected got $actual",
        )

    // --- X-mask canonicalisation -------------------------------------------

    @Test
    fun `canonical depository mask from raw x-mask and bullet forms`() {
        assertEquals("••••••4321", canonicalDepositoryMask("1200000087654321"))
        assertEquals("••••••4321", canonicalDepositoryMask("XXXXXXXXXXXX4321"))
        assertEquals("••••••4321", canonicalDepositoryMask("••••••4321"))
        assertEquals("••••••5678", canonicalDepositoryMask("XXXX5678"))
        // PAN masks are not account masks and pass through untouched.
        assertEquals("XXXXX1234F", canonicalDepositoryMask("XXXXX1234F"))
        assertNull(canonicalDepositoryMask(null))
        assertNull(canonicalDepositoryMask("  "))
    }

    // --- DPC9 literal port + truncation guard (cdsl_dpc9.py:67,183,397,486)

    @Test
    fun `dpc9 open ended holding value is unknown not truncated`() {
        val closed = "01~1200000087654321~ABCDE1234F~30042024\n" +
            "04~INE002A01018~RELIANCE INDUSTRIES LTD~120~147456.00\n"
        val closedResult = TabularParsers.parseCsv(closed.toByteArray())
        assertBd("147456.00", closedResult.holdings.single().currentValue)

        // Same bytes without the final newline: last field may have
        // lost digits, so Chavanni drops the value (cdsl_dpc9.py:397).
        val openResult = TabularParsers.parseCsv(
            closed.trimEnd('\n').toByteArray(),
        )
        val holding = openResult.holdings.single()
        assertBd("120", holding.quantity)
        assertNull(holding.currentValue)
        assertEquals("••••••4321", holding.accountMasked)
    }

    @Test
    fun `dpc9 hybrid row ending in quantity is rejected`() {
        // cdsl_dpc9.py:237-239: qty as last field = cut off.
        val text = "01~1200000087654321~ABCDE1234F~31032024\n" +
            "04~INE002A01018~RELIANCE INDUSTRIES LTD~CR~01042024~" +
            "ON-CR Market purchase~SET1~ABC~100.00\n"
        val result = TabularParsers.parseCsv(text.toByteArray())
        assertTrue(result.transactions.isEmpty(), result.warnings.toString())
        assertTrue(result.warnings.any { "unparseable DPC9 04" in it })
        assertEquals(1, result.skippedRows)
    }

    @Test
    fun `dpc9 cut off iso date is rejected`() {
        // cdsl_dpc9.py:76-77: "2024-04-3" may have been the 30th.
        val text = "01~1200000087654321~ABCDE1234F~30042024\n" +
            "02~INE002A01018~RELIANCE INDUSTRIES LTD\n" +
            "04~2024-04-3~ON-CR Market purchase~CR~10~110~SET1\n"
        val result = TabularParsers.parseCsv(text.toByteArray())
        assertTrue(result.transactions.isEmpty(), result.warnings.toString())
    }

    @Test
    fun `dpc9 per bo pan statement date and account maps`() {
        val text = """
            01~1200000087654321~ABCDE1234F~30042024
            07~INE002A01018~RELIANCE INDUSTRIES LTD~120~147456.00
            01~1200000098765432~FGHIJ5678K~31032024
            07~INE040A01034~HDFC BANK LTD~15~24000.00
        """.trimIndent() + "\n"
        val result = TabularParsers.parseCsv(text.toByteArray())
        assertEquals(2, result.holdings.size)
        val first = result.holdings.first { it.instrument.isin == "INE002A01018" }
        assertEquals("••••••4321", first.accountMasked)
        assertEquals("XXXXX1234F", first.panMasked)
        assertEquals(LocalDate.of(2024, 4, 30), first.asOfDate)
        val second = result.holdings.first { it.instrument.isin == "INE040A01034" }
        assertEquals("••••••5432", second.accountMasked)
        assertEquals("XXXXX5678K", second.panMasked)
        assertEquals(LocalDate.of(2024, 3, 31), second.asOfDate)
        assertTrue(result.warnings.any { "2 PANs" in it })
    }

    @Test
    fun `dpc9 snapshot aggregation sums units and nulls partial value`() {
        // cdsl_dpc9.py:525-545
        val text = """
            01~1200000087654321~ABCDE1234F~30042024
            07~INE002A01018~RELIANCE INDUSTRIES LTD~60~70000.00
            07~INE002A01018~RELIANCE INDUSTRIES LTD~60~END
        """.trimIndent() + "\n"
        val holding = TabularParsers.parseCsv(text.toByteArray())
            .holdings.single()
        assertBd("120", holding.quantity)
        assertNull(holding.currentValue)
    }

    @Test
    fun `dpc9 unclear remark flags narration unclear`() {
        // cdsl_dpc9.py:144-165 _remark_from
        val text = """
            01~1200000087654321~ABCDE1234F~30042024
            05~INE002A01018~RELIANCE INDUSTRIES LTD~CR~01042024~10~0~Some free text remark
        """.trimIndent() + "\n"
        val tx = TabularParsers.parseCsv(text.toByteArray())
            .transactions.single()
        assertEquals(TxType.TRANSFER_IN, tx.type)
        assertEquals("true", tx.rawFields["narration_unclear"])
        assertEquals("false", tx.rawFields["cost_known"])
        assertTrue(tx.confidence < 0.8)
    }

    // --- NSDL legacy critiques ---------------------------------------------

    private fun nsdl(body: String): ParseResult = CasTextParsers.parseText(
        """
        NSDL Consolidated Account Statement
        PAN: ABCDE1234F
        DP ID: IN300000 Client ID: 12345678
        Period: 01-Apr-2023 to 31-Mar-2024
        $body
        """.trimIndent(),
    )

    @Test
    fun `pay in is debit out and pay out is credit in`() {
        val result = nsdl(
            """
            Transaction Details
            02-Apr-2023 INE002A01018 RELIANCE INDUSTRIES LTD Pay-in 10 90
            03-Apr-2023 INE002A01018 RELIANCE INDUSTRIES LTD Pay-out 10 100
            """.trimIndent(),
        )
        assertEquals(2, result.transactions.size, result.warnings.toString())
        assertEquals(TxType.TRANSFER_OUT, result.transactions[0].type)
        assertEquals(TxType.TRANSFER_IN, result.transactions[1].type)
    }

    @Test
    fun `printed debit column beats by wording`() {
        val result = nsdl(
            """
            Transaction Details
            Date Particulars Credit Debit Balance
            02-Apr-2023 INE002A01018 RELIANCE INDUSTRIES LTD By Transfer - 10 90
            """.trimIndent(),
        )
        val tx = result.transactions.single()
        assertEquals(TxType.TRANSFER_OUT, tx.type)
        assertBd("10", tx.quantity)
    }

    @Test
    fun `positioned tab cells preserve blank credit column`() {
        val text = "NSDL Consolidated Account Statement\n" +
            "PAN: ABCDE1234F\n" +
            "DP ID: IN300000 Client ID: 12345678\n" +
            "Period: 01-Apr-2023 to 31-Mar-2024\n" +
            "Transaction Details\n" +
            "02-Apr-2023\tINE002A01018 RELIANCE INDUSTRIES LTD\t" +
            "By Transfer\t\t10\t90\n"
        val tx = CasTextParsers.parseText(text).transactions.single()
        assertEquals(TxType.TRANSFER_OUT, tx.type)
        assertBd("10", tx.quantity)
        assertEquals("••••••5678", tx.accountMasked)
    }

    @Test
    fun `summary holdings superseded by detailed not summed`() {
        val result = nsdl(
            """
            Summary
            INE002A01018 RELIANCE INDUSTRIES LTD 10 2500.00 25000.00
            Holdings
            ISIN Security Current Balance Rate Value
            INE002A01018 RELIANCE INDUSTRIES LTD 10 2600.00 26000.00
            """.trimIndent(),
        )
        val holding = result.holdings.single()
        assertBd("10", holding.quantity)
        assertBd("26000.00", holding.currentValue)
        assertTrue(result.warnings.any { "superseded by the detailed" in it })
    }

    @Test
    fun `stale holdings header not reused for next account`() {
        val result = nsdl(
            """
            Holdings
            ISIN Security Free Balance Pledge Value
            INE002A01018 RELIANCE INDUSTRIES LTD 90 10 25000.00
            Transaction Details
            DP ID: IN300001 Client ID: 87654321
            Holdings
            INE040A01034 HDFC BANK LTD 15 1600.00 24000.00
            """.trimIndent(),
        )
        val hdfc = result.holdings.first { it.instrument.isin == "INE040A01034" }
        assertBd("15", hdfc.quantity)
        assertBd("1600.00", hdfc.price)
        assertBd("24000.00", hdfc.currentValue)
        assertEquals("••••••4321", hdfc.accountMasked)
    }

    @Test
    fun `per bo pan attribution in legacy nsdl`() {
        val result = nsdl(
            """
            Holdings
            INE002A01018 RELIANCE INDUSTRIES LTD 10 2500.00 25000.00
            DP ID: IN300001 Client ID: 87654321
            PAN: FGHIJ5678K
            Holdings
            INE040A01034 HDFC BANK LTD 15 1600.00 24000.00
            """.trimIndent(),
        )
        val reliance = result.holdings.first { it.instrument.isin == "INE002A01018" }
        assertEquals("XXXXX1234F", reliance.panMasked)
        val hdfc = result.holdings.first { it.instrument.isin == "INE040A01034" }
        assertEquals("XXXXX5678K", hdfc.panMasked)
        assertEquals("••••••4321", hdfc.accountMasked)
    }
}
