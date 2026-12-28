package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Stream B robustness: depository (CDSL/NSDL) tabular statements and
 * broker CSV/XLSX shapes cross-checked against the Chavanni oracle
 * (CDSL Easi CSV SOT+SOH, ISO UDiFF tags, Zerodha delivery segments).
 * All fixtures synthetic; assertions are field-by-field.
 */
class DepositoryCasRobustnessTest {

    private fun assertBd(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected got $actual")

    @Test
    fun `cdsl legacy sot and soh sections field by field`() {
        val csv = """
            BO ID,1200000087654321
            PAN,ABCDE1234F
            Txn Date,ISIN,Security Description,Debit/Credit,Quantity,Settlement Id,Description,Amount,BO ID,PAN
            01-04-2024,INE002A01018,RELIANCE INDUSTRIES LTD,CR,10,SET1001,ON-CR Market purchase,,1200000087654321,ABCDE1234F
            02-04-2024,INE467B01029,TATA CONSULTANCY SERVICES LTD,DR,5,SET1002,ON-DR Market sale,,1200000087654321,ABCDE1234F
            03-04-2024,INE002A01018,RELIANCE INDUSTRIES LTD,CR,10,SET1003,Bonus corporate action,,1200000087654321,ABCDE1234F
            04-04-2024,INE040A01034,HDFC BANK LTD,DR,40,SET1004,Pledge debit,,1200000087654321,ABCDE1234F
            05-04-2024,INE040A01034,HDFC BANK LTD,CR,15,SET1005,Dividend credit,1500.00,1200000087654321,ABCDE1234F
            ISIN,Security Description,Free Quantity,Locked Quantity,Pledged Quantity,Earmarked Quantity,Total Holding Quantity,Market Price,Market Value (INR),BO ID,PAN
            INE002A01018,RELIANCE INDUSTRIES LTD,90,0,10,0,100,1228.80,122880.00,1200000087654321,ABCDE1234F
            INE467B01029,TATA CONSULTANCY SERVICES LTD,5,0,0,0,7,4100.00,28700.00,1200000087654321,ABCDE1234F
            IN0020200104,2.5% GOLDBONDS 2028 SR III,10,0,0,0,,12440.61,124406.10,1200000087654321,ABCDE1234F
            Total,,,,,,,999999.00,,
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.CDSL_CAS, result.source)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        assertFalse(result.toString().contains(SYNTHETIC_PAN), "raw PAN leaked")
        assertFalse(result.toString().contains("1200000087654321"), "raw BO id leaked")

        assertEquals(5, result.transactions.size)
        val buy = result.transactions[0]
        // A depository credit is a transfer, not a priced buy.
        assertEquals(TxType.TRANSFER_IN, buy.type)
        assertEquals("INE002A01018", buy.instrument.isin)
        assertEquals("RELIANCE INDUSTRIES LTD", buy.instrument.name)
        assertEquals(LocalDate.of(2024, 4, 1), buy.tradeDate)
        assertBd("10", buy.quantity)
        assertNull(buy.price)
        assertNull(buy.amount)
        assertEquals("SET1001", buy.externalId)
        assertEquals("••••••4321", buy.accountMasked)
        assertEquals(SYNTHETIC_PAN_MASKED, buy.panMasked)
        assertEquals(TxType.TRANSFER_OUT, result.transactions[1].type)
        // Literal port (cdsl_dpc9.py:1047-1075): legacy SOT rows are
        // always transfers; bonus quality rides in rawFields, pledge
        // and dividend narrations do not retype the leg.
        assertEquals(TxType.TRANSFER_IN, result.transactions[2].type)
        assertEquals("true", result.transactions[2].rawFields["cost_known"])
        assertNull(result.transactions[2].amount)
        assertEquals(TxType.TRANSFER_OUT, result.transactions[3].type)
        assertTrue(result.transactions[3].warnings.any { "Pledge/earmark" in it })
        val dividend = result.transactions[4]
        assertEquals(TxType.TRANSFER_IN, dividend.type)
        assertNull(dividend.amount)
        assertBd("15", dividend.quantity)

        assertEquals(3, result.holdings.size)
        // Snapshots sort by (BO, ISIN, date) (cdsl_dpc9.py:1196-1209).
        val reliance = result.holdings.first {
            it.instrument.isin == "INE002A01018"
        }
        // Total (100), not free balance (90): pledged units are still owned.
        assertBd("100", reliance.quantity)
        // Snapshot carries value only; market price column is not read.
        assertNull(reliance.price)
        assertBd("122880.00", reliance.currentValue)
        assertEquals("••••••4321", reliance.accountMasked)
        // Stated total 7 vs breakup 5: total kept, mismatch named.
        val tcs = result.holdings.first { it.instrument.isin == "INE467B01029" }
        assertBd("7", tcs.quantity)
        assertTrue(tcs.warnings.any { "breakup" in it })
        // No total column value: summed from the breakup, SGB grams kept.
        val sgb = result.holdings.first { it.instrument.isin == "IN0020200104" }
        assertBd("10", sgb.quantity)
        assertTrue(sgb.warnings.any { "summed" in it })
        // Section header + totals row skipped and counted.
        assertEquals(2, result.skippedRows)
        assertTrue(result.warnings.any { "without execution" in it })
    }

    @Test
    fun `cdsl iso udiff sot and soh summary not double counted`() {
        val csv = """
            Src,BnfclOwnrId,ISIN,ExecDt,CdtDbtInd,PossBookd,AcctTp,BookgNrrtnCd,SctiesSttlmTxId,TxnDesc,StmtFrmDt,StmtToDt,RjctnRsnCd
            CDSL,1200000087654321,INE002A01018,2024-04-01,CR,10,CB,ONCR,SET2001,Market purchase,2024-04-01,2024-04-30,
            CDSL,1200000087654321,INE002A01018,2024-04-03,CR,10,CB,BON,SET2002,Bonus corporate action,2024-04-01,2024-04-30,
            CDSL,1200000087654321,INE040A01034,2024-04-04,DR,40,PSB,PLGS,SET2003,Pledge,2024-04-01,2024-04-30,
            CDSL,1200000087654321,INE009A01021,2024-04-05,CR,20,CB,ONCR,SET2004,Market purchase,2024-04-01,2024-04-30,R01
            Src,BnfclOwnrId,ISIN,RcrdTp,CurBal,StmtDt
            CDSL,1200000087654321,INE002A01018,S,100,2024-04-30
            CDSL,1200000087654321,INE002A01018,B,90,2024-04-30
            CDSL,1200000087654321,INE002A01018,B,10,2024-04-30
        """.trimIndent() + "\n"
        // Trailing newline: without it the oracle truncation guard
        // (cdsl_dpc9.py:66-69,884-889) rightly skips the open last
        // row, which is not what this test is about.
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.CDSL_CAS, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.TRANSFER_IN, result.transactions[0].type)
        // BON booking code: TRANSFER_IN + bonus quality, not a
        // corporate-action leg (cdsl_dpc9.py:640-660,46-57).
        assertEquals(TxType.TRANSFER_IN, result.transactions[1].type)
        assertEquals("true", result.transactions[1].rawFields["cost_known"])
        assertEquals(LocalDate.of(2024, 4, 1), result.periodStart)
        assertEquals(LocalDate.of(2024, 4, 30), result.periodEnd)
        val holding = result.holdings.single()
        assertBd("100", holding.quantity)
        assertEquals(LocalDate.of(2024, 4, 30), holding.asOfDate)
        assertTrue(holding.warnings.any { "not double-counted" in it })
        // Section header + internal pledge + rejected row, all counted.
        assertEquals(3, result.skippedRows)
        assertTrue(result.warnings.any { "internal pledge" in it })
        assertTrue(result.warnings.any { "rejected" in it })
    }

    @Test
    fun `nsdl holdings current balance is a holding not a trade`() {
        val csv = """
            ISIN,Security Name,Current Balance,Market Price,Market Value,Source,Client ID
            INE002A01018,RELIANCE INDUSTRIES LTD,100,1228.80,122880.00,NSDL,12345678
            INE040A01034,HDFC BANK LTD,15,1600.00,24000.00,NSDL,12345678
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.NSDL_CAS, result.source)
        assertEquals(0, result.transactions.size)
        assertEquals(2, result.holdings.size)
        assertBd("100", result.holdings[0].quantity)
        assertBd("122880.00", result.holdings[0].currentValue)
        assertEquals("••••••5678", result.holdings[0].accountMasked)
        assertTrue(result.warnings.any { "Holdings-only" in it })
    }

    @Test
    fun `depository unknown direction and invalid isin are skipped named`() {
        val csv = """
            Txn Date,ISIN,Security Description,Debit/Credit,Quantity,Description
            01-04-2024,INE002A01018,RELIANCE INDUSTRIES LTD,XX,10,Mystery movement
            02-04-2024,NOT-AN-ISIN,UNKNOWN SECURITY,CR,25,Credit
        """.trimIndent()
        // Literal port: unsupported Debit/Credit marker and invalid
        // ISIN rows are skipped with named warnings
        // (cdsl_dpc9.py:1014-1027,1056-1063), never guessed.
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(0, result.transactions.size)
        assertTrue(result.warnings.any { "unsupported Debit/Credit" in it })
        // Unknown marker + incomplete open last row, both counted.
        assertEquals(2, result.skippedRows)
    }

    @Test
    fun `zerodha fno segment skipped mf segment and symbol suffix`() {
        val csv = """
            symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time
            NIFTY24APR24000CE,,2024-04-01,NSE,FO,,buy,false,50,120.00,T2001,O1,2024-04-01 09:15:00
            RELIANCE-EQ,INE002A01018,2024-04-01,NSE,EQ,EQ,buy,false,10,2500.50,T2002,O2,2024-04-01 09:16:00
            INF000A00001,INF000A00001,2024-04-01,NSE,MF,,buy,false,50.000,100.00,T2003,O3,2024-04-01 10:00:00
            TCS,INE467B01029,2024-04-02,NSE,EQ,EQ,buy,false,5,0,T2004,O4,2024-04-02 09:15:00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.ZERODHA_TRADEBOOK, result.source)
        assertEquals(3, result.transactions.size)
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.any { "non-delivery segment" in it && "FO:1" in it })
        assertEquals("RELIANCE", result.transactions[0].instrument.symbol)
        assertEquals(TxType.PURCHASE, result.transactions[1].type)
        assertTrue(result.transactions[2].warnings.any { "Price is zero" in it })
    }

    @Test
    fun `groww bonus and dividend amounts are never derived`() {
        val csv = """
            Stock Name,Symbol,ISIN,Order Type,Quantity,Price,Amount,Date,Order Id,Status,Exchange
            Reliance Industries,RELIANCE,INE002A01018,Bonus,10,1228.80,,01-04-2024,GW1,Executed,NSE
            HDFC Bank,HDFCBANK,INE040A01034,Dividend,15,19.50,292.50,02-04-2024,GW2,Executed,NSE
            Infosys,INFY,INE009A01021,Buy,20,1500.25,30005.00,03-04-2024,GW3,Partially Cancelled,NSE
            Tata Consultancy Services,TCS,INE467B01029,Buy,5,4100.00,20500.00,04-04-2024,GW4,Under Review,NSE
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GrowwParser)
        assertEquals(4, result.transactions.size)
        val bonus = result.transactions[0]
        assertEquals(TxType.CORPORATE_ACTION, bonus.type)
        assertBd("10", bonus.quantity)
        assertNull(bonus.price)
        assertNull(bonus.amount)
        val dividend = result.transactions[1]
        assertEquals(TxType.DIVIDEND, dividend.type)
        assertBd("292.50", dividend.amount)
        assertNull(dividend.quantity)
        assertNull(dividend.price)
        // Unknown status words are a question (Chavanni blocks):
        // rows kept unclassified for review, never imported as buys.
        assertNull(result.transactions[2].type)
        assertTrue(result.transactions[2].warnings.any { "status question" in it })
        assertNull(result.transactions[3].type)
        assertTrue(result.transactions[3].warnings.any { "status question" in it })
    }

    @Test
    fun `generic buy sell quantity columns serial date and cr suffix`() {
        val csv = """
            date,symbol,isin,buy quantity,sell quantity,price,amount
            45383,RELIANCE,INE002A01018,10,,2500.50,"25,005.00"
            2024-04-02,TCS,INE467B01029,,5,4100.00,"20,500.00 Cr"
            2024-04-03,INFY,INE009A01021,20,20,1500.25,30005.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertEquals(3, result.transactions.size)
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(LocalDate.of(2024, 4, 1), result.transactions[0].tradeDate)
        assertTrue(result.transactions[0].warnings.any { "Excel serial" in it })
        assertEquals(TxType.SELL, result.transactions[1].type)
        assertTrue(result.transactions[1].warnings.any { "suffix" in it })
        assertNull(result.transactions[2].type)
        assertTrue(result.transactions[2].warnings.any { "Both Buy Quantity" in it })
    }

    @Test
    fun `column swap guards name the likely confusion`() {
        val csv = """
            date,type,symbol,quantity,price,amount
            2024-04-01,buy,RELIANCE,2500.50,10,25005.00
            2024-04-02,buy,TCS,5,4100.00,5.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertTrue(
            result.transactions[0].warnings.any { "Fractional quantity" in it },
            result.transactions[0].warnings.toString(),
        )
        assertTrue(
            result.transactions[1].warnings.any { "equals quantity" in it },
            result.transactions[1].warnings.toString(),
        )
    }

    @Test
    fun `summary preamble and reordered section header`() {
        val csv = """
            Name,Date,Amount
            Synthetic User,01-04-2024,45505.00
            date,type,symbol,quantity,price,amount
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00
            Equity,,,,,
            amount,price,quantity,symbol,type,date
            20500.00,4100.00,5,TCS,sell,2024-04-02
            Note: generated for review,,,,,
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertEquals(2, result.transactions.size)
        assertEquals("RELIANCE", result.transactions[0].instrument.symbol)
        val second = result.transactions[1]
        assertEquals(TxType.SELL, second.type)
        assertEquals("TCS", second.instrument.symbol)
        assertBd("5", second.quantity)
        assertBd("4100.00", second.price)
        assertBd("20500.00", second.amount)
        assertEquals(LocalDate.of(2024, 4, 2), second.tradeDate)
        assertTrue(result.warnings.any { "new section header" in it })
        assertTrue(result.warnings.any { "footnote/section banner" in it })
    }

    @Test
    fun `ambiguous groww mf versus kuvera routing is named`() {
        val csv = """
            Scheme Name,Folio Number,ISIN,Transaction Type,Amount,NAV,Units,Date,Status
            Synthetic Flexi Cap Fund,12345678,INF000A00001,SIP Purchase,5000.00,100.00,50.000,01-Apr-2024,Completed
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.GROWW, result.source)
        assertTrue(
            result.warnings.any { "match both" in it && "KUVERA" in it },
            result.warnings.toString(),
        )
    }

    @Test
    fun `duplicate header column is named not silently dropped`() {
        val csv = """
            date,type,symbol,quantity,price,amount,amount
            2024-04-01,buy,RELIANCE,10,2500.50,25005.00,999.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray(), forced = GenericCsvParser)
        assertBd("25005.00", result.transactions.single().amount)
        assertTrue(result.warnings.any { "Duplicate header" in it })
    }

    @Test
    fun `kuvera idcw payout is dividend with stated amount only`() {
        val csv = """
            Date,Folio Number,Name of the Fund,ISIN,Order,Units,NAV,Amount (INR)
            01/04/2024,87654321,Synthetic IDCW Fund,INF000B00002,IDCW Payout,80.000,12.50,1000.00
        """.trimIndent()
        val result = TabularParsers.parseCsv(csv.toByteArray())
        assertEquals(SourceKind.KUVERA, result.source)
        val tx = result.transactions.single()
        assertEquals(TxType.DIVIDEND, tx.type)
        assertBd("1000.00", tx.amount)
        assertNull(tx.quantity)
        assertNull(tx.price)
    }

    @Test
    fun `cdsl dpc9 tilde records field by field`() {
        val text = """
            01~1200000087654321~ABCDE1234F~30042024
            02~INE002A01018~RELIANCE INDUSTRIES LTD
            04~01042024~ON-CR Market purchase~CR~10~110~SET3001
            04~03042024~Bonus corporate action~CR~10~120~SET3002
            05~INE040A01034~HDFC BANK LTD~DR~04042024~5~1650.00~ON-DR Market sale
            07~INE002A01018~RELIANCE INDUSTRIES LTD~120~147456.00
            99~mystery record
        """.trimIndent()
        val result = TabularParsers.parseCsv(text.toByteArray())
        assertEquals(SourceKind.CDSL_CAS, result.source)
        assertEquals(SYNTHETIC_PAN_MASKED, result.panMasked)
        assertFalse(result.toString().contains(SYNTHETIC_PAN))
        assertFalse(result.toString().contains("1200000087654321"))
        assertEquals(3, result.transactions.size)
        val first = result.transactions[0]
        assertEquals(TxType.TRANSFER_IN, first.type)
        assertEquals("INE002A01018", first.instrument.isin)
        assertEquals(LocalDate.of(2024, 4, 1), first.tradeDate)
        assertBd("10", first.quantity)
        assertNull(first.amount)
        assertEquals("••••••4321", first.accountMasked)
        // cdsl_dpc9.py: bonus credit is TRANSFER_IN, cost_known=true
        // (transfer_quality), not a corporate-action leg.
        assertEquals(TxType.TRANSFER_IN, result.transactions[1].type)
        assertEquals("true", result.transactions[1].rawFields["cost_known"])
        assertEquals(TxType.TRANSFER_OUT, result.transactions[2].type)
        assertBd("1650.00", result.transactions[2].price)
        assertBd("8250.00", result.transactions[2].amount)
        val holding = result.holdings.single()
        assertBd("120", holding.quantity)
        assertBd("147456.00", holding.currentValue)
        assertEquals(LocalDate.of(2024, 4, 30), holding.asOfDate)
        assertEquals(1, result.skippedRows)
        assertTrue(result.warnings.any { "unknown DPC9 record" in it })
    }
}
