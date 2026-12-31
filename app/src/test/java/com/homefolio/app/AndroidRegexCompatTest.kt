package com.homefolio.app

import com.homefolio.app.feature.healthdepth.CorporateActions
import com.homefolio.app.feature.healthdepth.InstrumentDepth
import com.homefolio.feeds.CaRatios
import com.homefolio.feeds.CorporateActionsFeed
import com.homefolio.feeds.MfPortfolioMatching
import com.homefolio.feeds.classifyListedRow
import com.homefolio.feeds.detectPlanType
import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression guard for the v0.4.8 device crash. Main sources carried
 * the Java-only (?U) UNICODE_CHARACTER_CLASS flag in 32 patterns
 * (DepositoryParity, Disclosure, LookThrough, CorporateActionsFeed,
 * MfPortfolioMatching, HealthDepth). Android's ICU regex engine
 * rejects (?U) with U_REGEX_RULE_SYNTAX, so the first CAS import —
 * including from the onboarding/first-run screen — died with
 * ExceptionInInitializerError while all JVM tests stayed green.
 *
 * The JVM accepts these constructs, so compilation here proves
 * nothing about the device. This scan forbids the constructs ICU
 * rejects or older Android ICU does not support, in every main
 * source file. Android ICU \d \w \s \b are already Unicode, so the
 * flag was never needed on device; where JVM parity needs Unicode
 * semantics, patterns now use explicit classes (\p{Nd}, \p{L}, …).
 */
class AndroidRegexCompatTest {

    private fun repoRoot(): File {
        val candidates = listOf(File("."), File("app"), File(".."))
        return candidates.firstOrNull { File(it, "core/ingest/src/main").isDirectory }
            ?: error("repo root not found from ${File(".").absolutePath}")
    }

    @Test
    fun `main sources contain no icu incompatible regex constructs`() {
        val root = repoRoot()
        val mainDirs = listOf(
            File(root, "app/src/main"),
            File(root, "core/model/src/main"),
            File(root, "core/ledger/src/main"),
            File(root, "core/tax/src/main"),
            File(root, "core/ingest/src/main"),
            File(root, "core/feeds/src/main"),
            File(root, "core/privacy/src/main"),
            File(root, "core/database/src/main"),
        ).filter { it.isDirectory }
        assertTrue(mainDirs.size >= 7, "scan sanity: main dirs found: $mainDirs")

        // (?U / (?u embedded flags, UNICODE_CHARACTER_CLASS API,
        // Java character-class intersection &&[, named groups
        // (?<name> / (?P<name> (lookbehind (?<= (?<! stays legal).
        val forbidden = listOf(
            "(?U" to "Java (?U) flag — ICU rejects it",
            "UNICODE_CHARACTER_CLASS" to "Java UNICODE_CHARACTER_CLASS — unsupported on Android",
            "CANON_EQ" to "Java CANON_EQ — unsupported on Android",
            "&&[" to "Java class intersection — ICU uses set subtraction",
            "(?P<" to "Python named group — not Java/Android syntax",
        )
        val namedGroup = Regex("""\(\?<[A-Za-z]""")

        val violations = mutableListOf<String>()
        var scanned = 0
        for (dir in mainDirs) {
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    scanned++
                    file.readLines().forEachIndexed { index, line ->
                        // Comments may explain the ban; code may not use it.
                        val code = line.substringBefore("//")
                        for ((needle, why) in forbidden) {
                            if (needle in code) {
                                violations += "${file.path}:${index + 1}: $why"
                            }
                        }
                        if (namedGroup.containsMatchIn(code)) {
                            violations += "${file.path}:${index + 1}: " +
                                "named capture group — older Android ICU unsupported"
                        }
                    }
                }
        }
        assertTrue(scanned > 100, "scan sanity: files scanned=$scanned")
        assertTrue(
            violations.isEmpty(),
            "ICU-incompatible regex constructs in main sources:\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `feeds and health pattern owners initialize and run`() {
        // Each call runs the owning file/object <clinit>, compiling
        // the patterns that previously carried (?U).
        assertTrue(CorporateActionsFeed.isPurelyRoutinePurpose("Dividend Rs 5"))
        assertTrue(
            CorporateActions.parsePurpose("Bonus\u00A01:1").bonusRatio == (1 to 1),
        )
        assertTrue(CaRatios.toString().isNotEmpty())
        assertTrue(MfPortfolioMatching.toString().isNotEmpty())
        assertTrue(InstrumentDepth.toString().isNotEmpty())
        // Disclosure.kt / LookThrough.kt top-level patterns.
        classifyListedRow(
            isin = null,
            name = "Cash and cash equivalents",
            section = null,
            industry = null,
        )
        detectPlanType(plan = null, schemeName = "Alpha Fund - Direct Plan")
    }
}
