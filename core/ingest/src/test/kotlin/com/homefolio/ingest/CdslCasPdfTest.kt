package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * Real-layout CDSL/NSDL e-CAS text: Current/Free/Pledge/Rate/Value
 * holdings columns, grouped Credit/Debit/Balance transactions, MF
 * folio section. The old parser read Free Balance as price and
 * Pledge as value, and dropped grouped transaction rows.
 */
class CdslCasPdfTest {

    private fun bd(expected: String, actual: BigDecimal?) {
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")
    }

    private val cdsl = """
        CENTRAL DEPOSITORY SERVICES (INDIA) LIMITED
        Consolidated Account Statement
        PAN: ABCDE1234F
        Statement Period: 01-Apr-2024 to 30-Apr-2024
        Summary of Holdings
        Equity Shares 1 1,22,880.00
        Holdings as on 30-Apr-2024
        DP ID: 12081600 Client ID: 12345678
        ISIN Security Name Current Balance Free Balance Pledge Balance Rate Value
        INE002A01018 RELIANCE INDUSTRIES LTD 100 90 10 1,228.80 1,22,880.00
        INE040A01034 HDFC BANK LTD 15 15 - 1,600.00 24,000.00
        Mutual Fund Folios
        Folio No ISIN Scheme Name Units NAV Value
        12345678/90 INF204K01UN5 Example Flexi Cap Fund Direct Growth 100.123 120.50 12,064.82
        Transaction Statement
        ISIN: INE002A01018 Security Name: RELIANCE INDUSTRIES LTD
        Date Particulars Credit Debit Balance
        02-Apr-2024 On-Market Purchase 10 110
        03-Apr-2024 Off-Market Transfer To Clearing Member 5 105
        04-Apr-2024 By Bonus 20 125
        05-Apr-2024 Pledge Creation 10 125
    """.trimIndent()

    @Test
    fun `cdsl holdings columns mapped by header not position`() {
        val result = CasTextParsers.parseText(cdsl)
        assertEquals(SourceKind.CDSL_CAS, result.source)
        val reliance = result.holdings.first { it.instrument.isin == "INE002A01018" }
        bd("100", reliance.quantity)
        bd("1228.80", reliance.price)
        bd("122880.00", reliance.currentValue)
        assertTrue(reliance.accountMasked!!.endsWith("5678"))
        val hdfc = result.holdings.first { it.instrument.isin == "INE040A01034" }
        bd("15", hdfc.quantity)
        bd("1600.00", hdfc.price)
        bd("24000.00", hdfc.currentValue)
    }

    @Test
    fun `cdsl mf folio section keeps folio identity`() {
        val result = CasTextParsers.parseText(cdsl)
        val mf = result.holdings.first { it.instrument.isin == "INF204K01UN5" }
        bd("100.123", mf.quantity)
        bd("120.50", mf.price)
        bd("12064.82", mf.currentValue)
        assertTrue(mf.instrument.folioMasked!!.endsWith("90"))
    }

    @Test
    fun `cdsl grouped transactions credit debit balance no invented amount`() {
        val result = CasTextParsers.parseText(cdsl)
        assertEquals(4, result.transactions.size)
        val buy = result.transactions[0]
        assertEquals(TxType.TRANSFER_IN, buy.type)
        bd("10", buy.quantity)
        assertNull(buy.price)
        assertNull(buy.amount)
        bd("110", buy.printedBalance())
        val out = result.transactions[1]
        assertEquals(TxType.TRANSFER_OUT, out.type)
        bd("5", out.quantity)
        bd("105", out.printedBalance())
        assertEquals(TxType.CORPORATE_ACTION, result.transactions[2].type)
        assertNull(result.transactions[3].type) // pledge: needs review
        assertTrue(result.transactions.all { it.instrument.isin == "INE002A01018" })
    }

    @Test
    fun `cdsl holdings only summary imports snapshot with honest warning`() {
        val text = """
            CDSL Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2024 to 30-Apr-2024
            BO ID: 1208160012345678
            Holdings
            ISIN Security Current Balance Free Balance Rate Value
            INE002A01018 RELIANCE INDUSTRIES LTD 100 100 1,228.80 1,22,880.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.CDSL_CAS, result.source)
        assertEquals(1, result.holdings.size)
        bd("122880.00", result.holdings[0].currentValue)
        assertTrue(result.warnings.any { "opening lots" in it })
    }

    @Test
    fun `nsdl mention of cdsl in particulars does not relabel`() {
        val text = """
            NATIONAL SECURITIES DEPOSITORY LIMITED
            NSDL Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2024 to 30-Apr-2024
            Holdings
            ISIN Security Current Balance Free Balance Rate Value
            INE002A01018 RELIANCE INDUSTRIES LTD 100 100 1,228.80 1,22,880.00
            Transaction Statement
            02-Apr-2024 INE002A01018 RELIANCE Inter-Depository Transfer from CDSL By Transfer 10 110
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(SourceKind.NSDL_CAS, result.source)
        assertEquals(1, result.transactions.size)
        assertEquals(TxType.TRANSFER_IN, result.transactions[0].type)
    }

    @Test
    fun `wrapped name and name before isin`() {
        val text = """
            CDSL Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2024 to 30-Apr-2024
            Holdings
            ISIN Security Current Balance Free Balance Rate Value
            RELIANCE INDUSTRIES LTD INE002A01018 100 90 1,228.80 1,22,880.00
            INE040A01034 HDFC BANK
            15 15 1,600.00 24,000.00
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertEquals(2, result.holdings.size)
        assertTrue(result.holdings[0].instrument.name!!.contains("RELIANCE"))
        bd("15", result.holdings[1].quantity)
        bd("24000.00", result.holdings[1].currentValue)
        assertFalse(result.toString().contains("ABCDE1234F"))
    }

    @Test
    fun `zero holdings statement explains itself`() {
        val text = """
            CDSL Consolidated Account Statement
            PAN: ABCDE1234F
            Period: 01-Apr-2024 to 30-Apr-2024
            No holdings in this account for the period
        """.trimIndent()
        val result = CasTextParsers.parseText(text)
        assertTrue(result.holdings.isEmpty())
        assertTrue(result.warnings.any { "no holdings" in it.lowercase() })
    }
}
