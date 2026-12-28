package com.homefolio.app.data.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Formula-safe CSV cells (Chavanni export_format.escape_csv_cell port). */
class CsvSafetyTest {

    @Test
    fun `formula starts are apostrophe escaped`() {
        assertEquals("'=SUM(A1:A2)", CsvSafety.escapeCell("=SUM(A1:A2)"))
        assertEquals("'+91 fund", CsvSafety.escapeCell("+91 fund"))
        assertEquals("'-dividend", CsvSafety.escapeCell("-dividend"))
        assertEquals("'@handle", CsvSafety.escapeCell("@handle"))
        assertEquals("'  =cmd", CsvSafety.escapeCell("  =cmd"))
        assertEquals("'\t=cmd", CsvSafety.escapeCell("\t=cmd"))
    }

    @Test
    fun `leading apostrophe doubles so escaping is reversible`() {
        assertEquals("''quoted name", CsvSafety.escapeCell("'quoted name"))
        assertEquals("'quoted name", CsvSafety.unescapeCell("''quoted name"))
        assertEquals("=SUM(A1)", CsvSafety.unescapeCell("'=SUM(A1)"))
        assertEquals("plain", CsvSafety.unescapeCell("plain"))
    }

    @Test
    fun `quoting still applies after escaping`() {
        assertEquals("\"'=a,b\"", CsvSafety.escapeCell("=a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvSafety.escapeCell("say \"hi\""))
        assertEquals("plain name", CsvSafety.escapeCell("plain name"))
        assertEquals("", CsvSafety.escapeCell(""))
    }
}
