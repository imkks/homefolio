package com.homefolio.ingest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression guard for the v0.4.8 device crash: patterns carried the
 * Java-only (?U) UNICODE_CHARACTER_CLASS flag, which Android's ICU
 * regex engine rejects (U_REGEX_RULE_SYNTAX). The first CAS import
 * touched DepositoryParityKt, its static initializer threw
 * PatternSyntaxException, and the app died with
 * ExceptionInInitializerError at MutualFundCasParser.parse — while
 * every JVM test stayed green, because the JVM accepts (?U).
 *
 * JVM compilation alone cannot catch this class of bug, so this test
 * (a) initializes every ingest parser object and runs the exact
 * crash-path parse, and (b) is paired with the app-module source
 * scan that forbids ICU-incompatible constructs in main sources.
 */
class AndroidRegexCompatTest {

    @Test
    fun `every ingest parser object initializes`() {
        // Touching each object runs its <clinit>, compiling every
        // pattern it owns. A pattern the device engine rejects must
        // never reach a static initializer again.
        val objects = listOf<Any>(
            CasTextParsers,
            MutualFundCasParser,
            DepositoryCasParser,
            CdslCasParser,
            TabularParsers,
            ZerodhaTradebookParser,
            GrowwParser,
            KuveraParser,
            UpstoxParser,
            KotakNeoParser,
            GenericCsvParser,
            DepositoryTabularParser,
            CsvParser,
            StatementV1Parser,
            ChavanniCsvParser,
            ColumnMapper,
            ZipXmlXlsxReader,
            XlsxImport,
        )
        assertEquals(18, objects.size)
        objects.forEach { assertTrue(it.toString().isNotEmpty()) }
    }

    @Test
    fun `mf cas parse crash path runs`() {
        // v0.4.8 stack: MutualFundCasParser.parse -> first call into
        // DepositoryParityKt (positionedCellsToLines) -> <clinit>
        // threw on (?U) DPC9 patterns. Parse a real fixture through
        // both entry points so that path is exercised.
        val text = fixtureText("cams_cas.txt")
        val direct = MutualFundCasParser.parse(text)
        assertTrue(direct.transactions.isNotEmpty())
        val routed = CasTextParsers.parseText(text)
        assertEquals(SourceKind.CAMS_CAS, routed.source)
        assertTrue(routed.transactions.isNotEmpty())
    }

    @Test
    fun `depository parse initializes parity patterns`() {
        val result = CasTextParsers.parseText(fixtureText("cdsl_cas.txt"))
        assertTrue(
            result.transactions.isNotEmpty() || result.holdings.isNotEmpty(),
            "CDSL fixture produced no rows: ${result.warnings}",
        )
    }
}
