package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Mirrors Chavanni mapped/mapped_columns/status_columns cases. */
class ColumnMapperTest {

    private fun table(
        headers: List<String>,
        vararg rows: List<String>,
    ) = TabularData(
        headers = headers,
        rows = rows.mapIndexed { i, fields -> TabularRow(i + 2, fields) },
    )

    @Test
    fun `suggest field follows chavanni hints`() {
        assertEquals(MappedField.ISIN, ColumnMapper.suggestField("ISIN Code"))
        assertEquals(MappedField.STT, ColumnMapper.suggestField("STT"))
        assertEquals(
            MappedField.TRANSACTION_ID,
            ColumnMapper.suggestField("Trade ID"),
        )
        assertEquals(MappedField.PRICE, ColumnMapper.suggestField("Unit Price"))
        assertEquals(MappedField.QUANTITY, ColumnMapper.suggestField("Units"))
        assertEquals(
            MappedField.BUY_QUANTITY,
            ColumnMapper.suggestField("Buy Quantity"),
        )
        assertEquals(
            MappedField.SELL_QUANTITY,
            ColumnMapper.suggestField("Sell Qty"),
        )
        assertEquals(MappedField.FEES, ColumnMapper.suggestField("Brokerage"))
        assertEquals(MappedField.DATE, ColumnMapper.suggestField("Trade Date"))
        assertEquals(MappedField.IGNORE, ColumnMapper.suggestField("PRAN"))
        // Single fields used once; fees repeat.
        val fields = ColumnMapper.suggestFields(
            listOf("Amount", "Total Amount", "Brokerage", "GST"),
        )
        assertEquals(
            listOf(
                MappedField.AMOUNT, MappedField.IGNORE,
                MappedField.FEES, MappedField.FEES,
            ),
            fields,
        )
    }

    @Test
    fun `unknown broker csv imports through column matching`() {
        val csv = """
            Day,Scrip,Side,Qty,Rate,Net Amt,Brokerage,Order Status
            2024-04-01,RELIANCE,BUY,10,2500,25020,20,Completed
            2024-04-02,RELIANCE,SELL,5,2600,12990,10,Completed
            2024-04-03,TCS,BUY,2,4000,8000,0,Rejected
            Total,,,,,46010,,
        """.trimIndent()
        val document = CsvParser.parse(csv.toByteArray())
        val data = TabularData.fromCsv(document)
        // Default mapping guesses nothing: kind/account/instrument
        // are questions, the amount basis is proven by every row.
        val analysis = ColumnMapper.analyze(data, ColumnMapper.defaultMapping(data))
        assertTrue(analysis.questions.any {
            it.kind == MappingQuestionKind.KIND && it.blocking
        })
        assertTrue(analysis.questions.any {
            it.kind == MappingQuestionKind.INSTRUMENT && it.blocking
        })
        assertEquals(AmountBasis.AFTER_CHARGES, analysis.mapping.amountBasis)
        val answered = analysis.mapping.copy(
            fileKind = MappedFileKind.SHARES_ETF,
            accountName = "Broker",
            instruments = mapOf(
                "name:reliance" to InstrumentAnswer(existing = true),
                "name:tcs" to InstrumentAnswer(existing = true),
            ),
        )
        val result = ColumnMapper.parse(data, answered)
        assertEquals(SourceKind.COLUMN_MAPPING, result.source)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.BUY, result.transactions[0].type)
        assertEquals(TxType.SELL, result.transactions[1].type)
        // After-charges amount stored gross; rejected + total left out.
        assertEquals(
            0,
            BigDecimal("25000").compareTo(result.transactions[0].amount),
        )
        assertEquals(2, result.skippedRows)
        assertTrue(result.warnings.any { "Left out 2" in it })
    }

    @Test
    fun `type words restricted and unknown stay needs review`() {
        val data = table(
            listOf("Date", "Scheme", "Type", "Units", "NAV"),
            listOf("2024-04-01", "Fund A", "SIP", "100", "50"),
            listOf("2024-04-02", "Fund A", "Switch In", "10", "50"),
            listOf("2024-04-03", "Fund A", "Mystery", "10", "50"),
        )
        val mapping = ColumnMapper.defaultMapping(data).copy(
            fileKind = MappedFileKind.MUTUAL_FUND,
            accountName = "AMC",
            instruments = mapOf("name:funda" to InstrumentAnswer(existing = true)),
        )
        val analysis = ColumnMapper.analyze(data, mapping)
        assertTrue(
            analysis.questions.any {
                it.kind == MappingQuestionKind.TYPE_WORD && it.word == "Mystery"
            },
        )
        val result = ColumnMapper.parse(data, mapping)
        assertEquals(2, result.transactions.size)
        assertEquals(TxType.PURCHASE, result.transactions[0].type)
        assertEquals(null, result.transactions[1].type)
        assertEquals(1, result.skippedRows) // switch left out
    }

    @Test
    fun `quantity sign and buy sell columns and all purchases`() {
        val signed = table(
            listOf("Date", "Symbol", "Quantity", "Price"),
            listOf("2024-04-01", "RELIANCE", "-10", "2500"),
            listOf("2024-04-02", "RELIANCE", "5", "2400"),
        )
        // Signed quantities are a type-source answer, not a guess.
        assertEquals(null, ColumnMapper.defaultMapping(signed).typeSource)
        val signedResult = ColumnMapper.parse(
            signed,
            ColumnMapper.defaultMapping(signed).copy(
                fileKind = MappedFileKind.SHARES_ETF,
                accountName = "Broker",
                typeSource = TypeSource.QUANTITY_SIGN,
            ),
        )
        assertEquals(TxType.SELL, signedResult.transactions[0].type)
        assertEquals(BigDecimal("10"), signedResult.transactions[0].quantity)
        assertEquals(TxType.BUY, signedResult.transactions[1].type)

        val both = table(
            listOf("Date", "Symbol", "Buy Qty", "Sell Qty", "Price"),
            listOf("2024-04-01", "TCS", "3", "", "4000"),
            listOf("2024-04-02", "TCS", "", "1", "4100"),
            listOf("2024-04-03", "TCS", "1", "1", "4100"),
        )
        val bothResult = ColumnMapper.parse(
            both,
            ColumnMapper.defaultMapping(both).copy(
                fileKind = MappedFileKind.SHARES_ETF,
                accountName = "Broker",
                typeSource = TypeSource.BUY_SELL_COLUMNS,
            ),
        )
        assertEquals(TxType.BUY, bothResult.transactions[0].type)
        assertEquals(TxType.SELL, bothResult.transactions[1].type)
        assertEquals(null, bothResult.transactions[2].type)

        val all = ColumnMapper.parse(
            signed,
            ColumnMapper.defaultMapping(signed)
                .copy(
                    fileKind = MappedFileKind.SHARES_ETF,
                    accountName = "Broker",
                    typeSource = TypeSource.ALL_PURCHASES,
                ),
        )
        assertTrue(all.transactions.all { it.type == TxType.BUY })
    }

    @Test
    fun `date order evidence ambiguity and mdy`() {
        val ambiguous = table(
            listOf("Date", "Symbol", "Type", "Qty"),
            listOf("01/04/2024", "TCS", "BUY", "1"),
        )
        val analysis = ColumnMapper.analyze(
            ambiguous, ColumnMapper.defaultMapping(ambiguous),
        )
        assertTrue(
            analysis.questions.any { it.kind == MappingQuestionKind.DATE_ORDER },
        )
        val mdy = ColumnMapper.parse(
            ambiguous,
            ColumnMapper.defaultMapping(ambiguous)
                .copy(
                    fileKind = MappedFileKind.SHARES_ETF,
                    accountName = "Broker",
                    dateOrder = DateOrder.MDY,
                ),
        )
        assertEquals(
            LocalDate.parse("2024-01-04"),
            mdy.transactions.single().tradeDate,
        )
        val proven = table(
            listOf("Date", "Symbol", "Type", "Qty"),
            listOf("13/04/2024", "TCS", "BUY", "1"),
            listOf("01/05/2024", "TCS", "BUY", "1"),
        )
        // Default guesses no date order; analysis proves DMY.
        assertEquals(null, ColumnMapper.defaultMapping(proven).dateOrder)
        val provenAnalysis = ColumnMapper.analyze(
            proven, ColumnMapper.defaultMapping(proven),
        )
        assertEquals(DateOrder.DMY, provenAnalysis.mapping.dateOrder)
        assertEquals(
            LocalDate.parse("2024-05-01"),
            ColumnMapper.parse(
                proven,
                provenAnalysis.mapping.copy(
                    fileKind = MappedFileKind.SHARES_ETF,
                    accountName = "Broker",
                ),
            ).transactions[1].tradeDate,
        )
        // 01/01 can still be read both ways in Chavanni: it asks.
        val sameDay = table(
            listOf("Date", "Symbol", "Type", "Qty"),
            listOf("01/01/2024", "TCS", "BUY", "1"),
        )
        assertTrue(
            ColumnMapper.analyze(sameDay, ColumnMapper.defaultMapping(sameDay))
                .questions.any { it.kind == MappingQuestionKind.DATE_ORDER },
        )
    }

    @Test
    fun `fees and stt sum, negative charges need credits answer`() {
        val data = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price", "Brokerage", "STT"),
            listOf("2024-04-01", "TCS", "BUY", "10", "4000", "20", "40"),
        )
        val answered = ColumnMapper.defaultMapping(data).copy(
            fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
        )
        val result = ColumnMapper.parse(data, answered)
        assertEquals(
            0,
            BigDecimal("60").compareTo(result.transactions.single().charges),
        )
        val negative = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price", "Brokerage"),
            listOf("2024-04-01", "TCS", "BUY", "10", "4000", "-20"),
        )
        val negativeAnswered = ColumnMapper.defaultMapping(negative).copy(
            fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
        )
        val noAnswer = ColumnMapper.parse(negative, negativeAnswered)
        assertEquals(null, noAnswer.transactions.single().charges)
        val credits = ColumnMapper.parse(
            negative,
            negativeAnswered.copy(chargesAreCredits = true),
        )
        // A credit is a signed charge, not a positive cost.
        assertEquals(
            0,
            BigDecimal("-20").compareTo(credits.transactions.single().charges),
        )
    }

    @Test
    fun `status columns detector headings and damaged cells`() {
        assertTrue(looksLikeStatusHeading("Order Status"))
        assertTrue(looksLikeStatusHeading("Order State"))
        assertTrue(!looksLikeStatusHeading("State"))
        assertEquals(
            StatusMeaning.LEAVE_OUT,
            statusWordSuggestion("Cancelled/Rejected"),
        )
        assertEquals(StatusMeaning.USE, statusWordSuggestion("Filled"))
        assertEquals(null, statusWordSuggestion("Partially filled"))
        val result = detectStatusColumns(
            headings = listOf("Date", "Remark"),
            rows = listOf(
                StatusRow(2, listOf("2024-04-01", "Rejected")),
                StatusRow(3, listOf("2024-04-02", "Completed")),
            ),
            knownColumns = setOf(0),
        )
        assertEquals(listOf(1), result.columns)
        val mixed = detectStatusColumns(
            headings = listOf("Date", "Remark"),
            rows = listOf(StatusRow(2, listOf("2024-04-01", "Rejected by exchange"))),
            knownColumns = setOf(0),
        )
        assertTrue(mixed.issues.any { it.kind == StatusIssueKind.MIXED })
    }

    @Test
    fun `saved mapping signature and encode round trip`() {
        val columns = listOf("When", "Scrip", "Qty")
        assertEquals(
            ColumnMapper.signature("csv", columns),
            ColumnMapper.signature("csv", listOf(" when ", "SCRIP", "qty")),
        )
        val mapping = ColumnMapping(
            fields = listOf(MappedField.DATE, MappedField.TICKER, MappedField.QUANTITY),
            fileKind = MappedFileKind.SHARES_ETF,
            typeSource = TypeSource.QUANTITY_SIGN,
            wordMeanings = mapOf("acquire" to WordMeaning.BUY),
            // Status column index must exist in fields (3 columns:
            // indexes 0..2); an out-of-range index is dropped.
            statusMeanings = mapOf(2 to mapOf("done" to StatusMeaning.USE)),
            dateOrder = DateOrder.DMY,
            amountBasis = AmountBasis.AFTER_CHARGES,
            chargesAreCredits = true,
            chargesTotalChoice = ChargesTotalChoice.COMPONENTS,
        )
        assertEquals(mapping, ColumnMapper.decode(ColumnMapper.encode(mapping), 3))
        assertEquals(null, ColumnMapper.decode(ColumnMapper.encode(mapping), 4))
    }

    @Test
    fun `instrument name and kind rules`() {
        assertEquals(
            "Reliance Industries",
            fullerInstrumentName(
                MappedInstrumentKind.EQUITY, "RELIANCE",
                "Reliance Industries", listOf("RELIANCE", "INE002A01018"),
            ),
        )
        assertEquals(
            null,
            fullerInstrumentName(
                MappedInstrumentKind.EQUITY, "Reliance Industries",
                "Reliance", listOf("RELIANCE"),
            ),
        )
        val (kind, refusal) = instrumentKindForRow(
            isin = "INF204KB14I2", fileKind = MappedFileKind.SHARES_ETF,
        )
        assertEquals(null, kind)
        assertTrue(refusal!!.contains("mutual fund"))
        assertEquals(
            MappedInstrumentKind.SGB,
            instrumentKindForRow(
                name = "Sovereign Gold Bond 2028",
                fileKind = MappedFileKind.SHARES_ETF,
            ).first,
        )
    }

    @Test
    fun `unknown file guidance masks columns and names brand`() {
        val info = unknownFileGuidance(
            "a,b\n1,2".toByteArray(),
            "groww-export.csv",
            listOf("Trade Date", "Quantity", "My Secret Column 123456789"),
        )
        assertEquals("csv", info.kind)
        assertEquals("Groww", info.brand)
        assertTrue(info.columns.contains("Trade Date"))
        assertTrue(info.message.contains("Supported formats"))
        assertTrue(!info.message.contains("123456789"))
    }

    @Test
    fun `critique zero price unknown, bad isin ignored, foreign currency warned`() {
        val data = table(
            listOf("Date", "Symbol", "ISIN", "Type", "Quantity", "Price", "Currency"),
            listOf("2024-04-01", "ACME", "NOTANISIN123", "BUY", "10", "0", "USD"),
        )
        val result = ColumnMapper.parse(
            data,
            ColumnMapper.defaultMapping(data).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
        )
        val tx = result.transactions.single()
        assertEquals(null, tx.price)
        assertEquals(null, tx.instrument.isin)
        assertTrue(tx.warnings.any { "zero or negative" in it })
        assertTrue(result.warnings.any { "USD" in it && "INR" in it })
    }


    @Test
    fun `default mapping guesses nothing beyond field suggestions`() {
        val data = table(
            listOf("Folio", "Scheme", "NAV Date", "Units", "NAV", "Amount"),
            listOf("F1", "Fund A", "01/04/2024", "-10", "50", "500"),
        )
        val mapping = ColumnMapper.defaultMapping(data)
        assertEquals(null, mapping.fileKind)
        assertEquals(null, mapping.typeSource)
        assertEquals(null, mapping.dateOrder)
        assertEquals(null, mapping.amountBasis)
        assertEquals("", mapping.accountName)
        assertTrue(mapping.wordMeanings.isEmpty())
        // A column holding both buy and sell words becomes TYPE;
        // one word alone proves nothing.
        val both = table(
            listOf("Date", "Symbol", "Remark", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "BUY", "1", "100"),
            listOf("2024-04-02", "TCS", "SELL", "1", "100"),
        )
        assertEquals(
            MappedField.TYPE,
            ColumnMapper.defaultMapping(both).fields[2],
        )
        val oneWord = table(
            listOf("Date", "Symbol", "Remark", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "SIP", "1", "100"),
        )
        assertEquals(
            MappedField.IGNORE,
            ColumnMapper.defaultMapping(oneWord).fields[2],
        )
    }

    @Test
    fun `strict mapped numbers refuse ambiguity`() {
        fun value(raw: String) = ColumnMapper.parseMappedNumber(raw).value
        fun error(raw: String) = ColumnMapper.parseMappedNumber(raw).error
        assertEquals(BigDecimal("123456.78"), value("1,23,456.78"))
        assertEquals(BigDecimal("123456.78"), value("123,456.78"))
        assertEquals(BigDecimal("5000.00"), value("₹5,000.00"))
        assertEquals(BigDecimal("5000"), value("5000 INR"))
        assertEquals(BigDecimal("-2200.00"), value("(2,200.00)"))
        assertEquals(BigDecimal("-500"), value("-₹500"))
        assertEquals(BigDecimal("100"), value("1E+2"))
        assertEquals("ambiguous", error("1,23"))
        assertEquals("ambiguous", error("1.234,56"))
        assertEquals("ambiguous", error("12,34,56"))
        assertEquals("ambiguous", error("1.2.3"))
        assertEquals("invalid", error("(-5)"))
        assertEquals("invalid", error("1 000"))
        assertEquals("invalid", error("500-"))
        assertEquals("invalid", error("NA"))
        assertEquals("invalid", error("123456789012345678901"))
        assertEquals("invalid", error("0.123456789012345678901"))
        assertEquals("blank", error("  "))
        // In a row, an ambiguous quantity stays unknown.
        val data = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "BUY", "1,23", "100"),
        )
        val result = ColumnMapper.parse(
            data,
            ColumnMapper.defaultMapping(data).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
        )
        assertEquals(null, result.transactions.single().quantity)
        assertTrue(
            result.transactions.single().warnings.any {
                "can be read in two ways" in it
            },
        )
    }

    @Test
    fun `date classification fixed numeric month names and pivots`() {
        val ist = ColumnMapper.classifyMappedDate("2024-03-31T20:00:00Z")
        assertEquals(DateCellKind.FIXED, ist.kind)
        assertEquals(LocalDate.parse("2024-04-01"), ist.dmy)
        val numeric = ColumnMapper.classifyMappedDate("13/04/2024")
        assertEquals(DateCellKind.NUMERIC, numeric.kind)
        assertEquals(LocalDate.parse("2024-04-13"), numeric.dmy)
        assertEquals(null, numeric.mdy)
        val mdy = ColumnMapper.classifyMappedDate("04/13/2024")
        assertEquals(LocalDate.parse("2024-04-13"), mdy.mdy)
        assertEquals(
            DateCellKind.INVALID,
            ColumnMapper.classifyMappedDate("31/02/2024").kind,
        )
        // Numeric two-digit years pivot at 70, month names at 69.
        assertEquals(
            LocalDate.parse("2069-04-10"),
            ColumnMapper.classifyMappedDate("10/04/69").dmy,
        )
        assertEquals(
            LocalDate.parse("1969-04-10"),
            ColumnMapper.classifyMappedDate("10-Apr-69").dmy,
        )
        assertEquals(
            "has no year",
            ColumnMapper.classifyMappedDate("10 Apr").error,
        )
        assertEquals(
            DateCellKind.INVALID,
            ColumnMapper.classifyMappedDate("29 Feb").kind,
        )
        assertEquals(
            LocalDate.parse("2024-04-10"),
            ColumnMapper.classifyMappedDate("Apr 10, 2024").dmy,
        )
    }

    @Test
    fun `date order resolve conflicts saved and answered`() {
        val conflict = table(
            listOf("Date", "Symbol", "Type", "Qty"),
            listOf("13/04/2024", "TCS", "BUY", "1"),
            listOf("04/13/2024", "TCS", "BUY", "1"),
        )
        val conflictAnalysis = ColumnMapper.analyze(
            conflict, ColumnMapper.defaultMapping(conflict),
        )
        assertTrue(conflictAnalysis.errors.any { "Check the date order" in it })
        assertEquals(null, conflictAnalysis.mapping.dateOrder)

        val proven = table(
            listOf("Date", "Symbol", "Type", "Qty"),
            listOf("13/04/2024", "TCS", "BUY", "1"),
            listOf("01/05/2024", "TCS", "BUY", "1"),
        )
        // Supplied order contradicted by evidence: error, order kept.
        val supplied = ColumnMapper.analyze(
            proven,
            ColumnMapper.defaultMapping(proven).copy(dateOrder = DateOrder.MDY),
        )
        assertTrue(supplied.errors.any { "doesn't fit the chosen" in it })
        // Saved order contradicted: re-asked, order cleared.
        val saved = ColumnMapper.analyze(
            proven,
            ColumnMapper.defaultMapping(proven).copy(
                dateOrder = DateOrder.MDY,
                usedSavedMapping = true,
                dateOrderFromSaved = true,
            ),
            fromSaved = true,
        )
        assertEquals(null, saved.mapping.dateOrder)
        assertTrue(saved.questions.any {
            it.kind == MappingQuestionKind.DATE_ORDER && it.blocking &&
                "saved order contradicts" in it.message
        })
        // Answered ambiguity stays changeable (question, not blocking).
        val ambiguous = table(
            listOf("Date", "Symbol", "Type", "Qty"),
            listOf("01/04/2024", "TCS", "BUY", "1"),
        )
        val answered = ColumnMapper.analyze(
            ambiguous,
            ColumnMapper.defaultMapping(ambiguous)
                .copy(dateOrder = DateOrder.DMY),
        )
        val question = answered.questions.single {
            it.kind == MappingQuestionKind.DATE_ORDER
        }
        assertEquals(false, question.blocking)
        assertEquals("dmy", question.value)
        // Unanswered ambiguity: row stays dateless, never DMY-guessed.
        val parsed = ColumnMapper.parse(
            ambiguous,
            ColumnMapper.defaultMapping(ambiguous).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
        )
        assertEquals(null, parsed.transactions.single().tradeDate)
    }

    @Test
    fun `questions cover structure instruments basis and charges`() {
        val data = table(
            listOf("When", "Thing", "Stuff"),
            listOf("2024-04-01", "TCS", "1"),
        )
        val analysis = ColumnMapper.analyze(data, ColumnMapper.defaultMapping(data))
        val kinds = analysis.questions.filter { it.blocking }.map { it.kind }
        assertTrue(MappingQuestionKind.KIND in kinds)
        assertTrue(MappingQuestionKind.DATE_COLUMN in kinds)
        assertTrue(MappingQuestionKind.IDENTITY_COLUMN in kinds)
        assertTrue(MappingQuestionKind.PRICE_OR_AMOUNT in kinds)
        assertTrue(MappingQuestionKind.TYPE_SOURCE in kinds)
        assertTrue(MappingQuestionKind.QUANTITY_COLUMN in kinds)
        assertEquals(false, analysis.canPreview)

        // Both amount readings fit within rounding: ask, don't pick.
        val bothFit = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price", "Amount", "Brokerage"),
            listOf("2024-04-01", "TCS", "BUY", "10", "100", "1000", "0.01"),
        )
        val bothAnalysis = ColumnMapper.analyze(
            bothFit, ColumnMapper.defaultMapping(bothFit),
        )
        assertTrue(bothAnalysis.questions.any {
            it.kind == MappingQuestionKind.AMOUNT_BASIS && it.blocking
        })
        assertTrue(bothAnalysis.questions.any {
            it.kind == MappingQuestionKind.CHARGES_CREDITS && !it.blocking
        })
        // Neither reading fits: error naming the row.
        val neither = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price", "Amount", "Brokerage"),
            listOf("2024-04-01", "TCS", "BUY", "10", "100", "2000", "10"),
        )
        val neitherAnalysis = ColumnMapper.analyze(
            neither, ColumnMapper.defaultMapping(neither),
        )
        assertTrue(neitherAnalysis.errors.any { "doesn't match" in it })

        // Instrument: partial ISIN asks for the rest; a known exact
        // catalogue key resolves without a blocking question.
        val named = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "BUY", "1", "100"),
        )
        val partial = ColumnMapper.analyze(
            named,
            ColumnMapper.defaultMapping(named).copy(
                fileKind = MappedFileKind.SHARES_ETF,
                accountName = "Broker",
                instruments = mapOf(
                    "ticker:tcs" to InstrumentAnswer(isin = "INE467"),
                ),
            ),
        )
        assertTrue(partial.questions.any {
            it.kind == MappingQuestionKind.INSTRUMENT && it.blocking &&
                "full 12-character ISIN" in it.message
        })
        val known = ColumnMapper.analyze(
            named,
            ColumnMapper.defaultMapping(named).copy(
                fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
            ),
            knownInstrumentKeys = setOf("ticker:tcs"),
        )
        assertTrue(known.questions.none {
            it.kind == MappingQuestionKind.INSTRUMENT && it.blocking
        })
    }

    @Test
    fun `duplicate fields declared columns and restricted answers error`() {
        val data = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "Switch In", "1", "100"),
        )
        val duplicate = ColumnMapper.defaultMapping(data).copy(
            fields = listOf(
                MappedField.DATE, MappedField.DATE, MappedField.TYPE,
                MappedField.QUANTITY, MappedField.PRICE,
            ),
            columns = listOf("Other", "Columns", "Here", "Now", "Please"),
        )
        val analysis = ColumnMapper.analyze(data, duplicate)
        assertTrue(analysis.errors.any { "more than one column" in it })
        assertTrue(analysis.errors.any { "different columns" in it })

        val restricted = ColumnMapper.analyze(
            data,
            ColumnMapper.defaultMapping(data).copy(
                wordMeanings = mapOf("switchin" to WordMeaning.BUY),
            ),
        )
        assertTrue(restricted.errors.any { "can only be left out" in it })
        assertTrue(restricted.questions.any {
            it.kind == MappingQuestionKind.TYPE_WORD && it.restricted && it.blocking
        })
    }

    @Test
    fun `saved mapping persistence merge find list delete and encoding`() {
        val data = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price"),
            listOf("2024-04-01", "TCS", "BUY", "1", "100"),
        )
        val answered = ColumnMapper.defaultMapping(data).copy(
            fileKind = MappedFileKind.SHARES_ETF,
            accountName = "Broker; One, Ltd.",
            sourceFileKind = "csv",
            sheet = "Trades|2024",
            instruments = mapOf(
                "ticker:tcs" to InstrumentAnswer(
                    isin = "INE467B01029", name = "Tata; Consultancy, Ltd.",
                ),
            ),
        )
        // Encoding round-trips separators in free text.
        assertEquals(
            answered,
            ColumnMapper.decode(ColumnMapper.encode(answered), data.headers.size),
        )
        val uncommitted = ColumnMapper.saveMapping(
            emptyList(), 7L, answered, "2026-12-28T10:00:00+05:30",
        )
        assertEquals(
            null,
            ColumnMapper.findSavedMapping(
                listOf(uncommitted), "csv", data.headers,
            ),
        )
        val committed = uncommitted.copy(committed = true)
        val newer = ColumnMapper.saveMapping(
            listOf(committed), 8L, answered, "2026-12-28T11:00:00+05:30",
            committed = true,
        )
        val all = listOf(committed, newer)
        assertEquals(
            newer.id,
            ColumnMapper.findSavedMapping(all, "csv", data.headers)?.id,
        )
        assertEquals(1, ColumnMapper.listSavedMappings(all).size)
        val (remaining, deleted) = ColumnMapper.deleteSavedMapping(all, committed.id)
        assertEquals(2, deleted)
        assertTrue(remaining.isEmpty())
        // Saved fields that do not cover the columns are not applied.
        val merged = ColumnMapper.mergeMapping(
            data,
            saved = answered.copy(fields = listOf(MappedField.DATE)),
            supplied = null,
            fromSaved = true,
        )
        assertEquals(data.headers.size, merged.fields.size)
        assertEquals(true, merged.usedSavedMapping)
        // Analyze/parse through the saved mapping.
        val analysis = ColumnMapper.analyzeWithSaved(data, all, "csv")
        assertEquals(newer.id, analysis.savedMappingId)
        assertEquals(true, analysis.usedSavedMapping)
        val parsed = ColumnMapper.parseWithSavedMapping(data, all, "csv")
        assertEquals(1, parsed?.transactions?.size)
        assertEquals(
            "INE467B01029",
            parsed?.transactions?.single()?.instrument?.isin,
        )
        assertEquals(
            null,
            ColumnMapper.parseWithSavedMapping(data, emptyList(), "csv"),
        )
    }

    @Test
    fun `saved status use answer for a closed word is re-asked`() {
        val data = table(
            listOf("Date", "Symbol", "Type", "Qty", "Price", "Order Status"),
            listOf("2024-04-01", "TCS", "BUY", "1", "100", "Rejected"),
            listOf("2024-04-02", "TCS", "BUY", "1", "100", "Completed"),
        )
        val mapping = ColumnMapper.defaultMapping(data).copy(
            fileKind = MappedFileKind.SHARES_ETF,
            accountName = "Broker",
            statusMeanings = mapOf(
                5 to mapOf("rejected" to StatusMeaning.USE),
            ),
            usedSavedMapping = true,
        )
        val analysis = ColumnMapper.analyze(data, mapping, fromSaved = true)
        assertTrue(analysis.questions.any {
            it.kind == MappingQuestionKind.STATUS_WORD && it.blocking &&
                it.word == "Rejected"
        })
    }

    @Test
    fun `round2 total plus component charges questioned until answered`() {
        val data = table(
            listOf(
                "Date", "Symbol", "Type", "Qty", "Price",
                "Total Charges", "Brokerage", "STT",
            ),
            listOf("2024-04-01", "TCS", "BUY", "10", "4000", "60", "20", "40"),
        )
        val base = ColumnMapper.defaultMapping(data).copy(
            fileKind = MappedFileKind.SHARES_ETF, accountName = "Broker",
        )
        val analysis = ColumnMapper.analyze(data, base)
        assertTrue(analysis.questions.any {
            it.kind == MappingQuestionKind.CHARGES_TOTAL && it.blocking
        })
        assertEquals(
            null,
            ColumnMapper.parse(data, base).transactions.single().charges,
        )
        val total = ColumnMapper.parse(
            data, base.copy(chargesTotalChoice = ChargesTotalChoice.TOTAL),
        )
        assertEquals(
            0,
            BigDecimal("60").compareTo(total.transactions.single().charges),
        )
        val components = ColumnMapper.parse(
            data, base.copy(chargesTotalChoice = ChargesTotalChoice.COMPONENTS),
        )
        assertEquals(
            0,
            BigDecimal("60").compareTo(components.transactions.single().charges),
        )
        val sum = ColumnMapper.parse(
            data, base.copy(chargesTotalChoice = ChargesTotalChoice.SUM),
        )
        assertEquals(
            0,
            BigDecimal("120").compareTo(sum.transactions.single().charges),
        )
    }
}
