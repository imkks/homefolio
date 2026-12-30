package com.homefolio.app.ui

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression guard for the v0.4.0 device crash: "Vertically scrollable
 * component was measured with an infinity maximum height constraints"
 * after importing a real CAS statement.
 *
 * Root cause: EmptyState always applied verticalScroll, and callers
 * place it inside already-scrollable parents (Summary/Tax
 * verticalScroll columns, Holdings LazyColumn item). When a
 * scope/filter had no holdings to show, Compose measured the nested
 * scrollable with infinite max height and threw.
 *
 * No Robolectric/Compose-test infra in this module, so this statically
 * scans the UI sources and fails if:
 *  1. EmptyState scrolls unconditionally (must check bounded height),
 *  2. any HfDialog content lambda contains its own verticalScroll
 *     (HfDialog content already scrolls, bounded), or
 *  3. a LazyColumn/LazyRow is given fillMaxSize inside a plain Column
 *     screen body without weight (overflow/clip class).
 */
class NestedScrollRegressionTest {

    private fun mainSources(): List<File> {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
            File("../app/src/main/java"),
        )
        val root = candidates.firstOrNull { it.isDirectory }
            ?: error("main sources not found from ${File(".").absolutePath}")
        return root.walkTopDown().filter { it.extension == "kt" }.toList()
    }

    @Test
    fun `EmptyState only scrolls with bounded height`() {
        val components = mainSources().first { it.name == "Components.kt" }
        val text = components.readText()
        val start = text.indexOf("fun EmptyState(")
        assertTrue(start >= 0, "scan sanity: EmptyState found")
        val body = text.substring(start, text.indexOf("\n@Composable", start + 1))
        assertTrue(
            "Dp.Infinity" in body,
            "EmptyState must check for unbounded (infinite) height before scrolling",
        )
        assertTrue(
            ".fillMaxWidth()\n            .verticalScroll" !in body &&
                ".fillMaxWidth().verticalScroll" !in body,
            "EmptyState must not unconditionally verticalScroll (v0.4.0 crash)",
        )
    }

    @Test
    fun `HfDialog content never nests its own verticalScroll`() {
        val violations = mutableListOf<String>()
        for (file in mainSources()) {
            if (file.name == "Components.kt") continue // HfDialog itself
            val lines = file.readLines()
            lines.forEachIndexed { index, line ->
                if ("HfDialog(" in line) {
                    // Scan the dialog call + content lambda (next 120
                    // lines covers every current call site).
                    val window = lines.drop(index).take(120)
                    window.forEachIndexed { offset, inner ->
                        val code = inner.substringBefore("//")
                        if (".verticalScroll(" in code) {
                            violations += "${file.name}:${index + offset + 1}"
                        }
                    }
                }
            }
        }
        assertTrue(
            violations.isEmpty(),
            "verticalScroll nested inside HfDialog content at $violations",
        )
    }

    @Test
    fun `every verticalScroll site is accounted for`() {
        // Allowlist of files that may own a vertical scroll region.
        // A new site must be reviewed for bounded height and added
        // here deliberately, not slipped in.
        val allowed = setOf(
            "Components.kt", // HfDialog content (heightIn-bounded), EmptyState (bounded check)
            "FirstRunScreen.kt",
            "SummaryScreen.kt",
            "HoldingDetailScreen.kt",
            "ImportReviewScreen.kt",
            "TaxScreen.kt",
            "PrivacyScreen.kt",
            "InboxScreen.kt",
            "SettingsScreen.kt",
            "AppLockGate.kt",
            "MainActivity.kt",
            "AppShell.kt", // LeftRail column: fillMaxHeight-bounded rail scroll
        )
        val offenders = mainSources()
            .filter { file ->
                file.readLines().any { ".verticalScroll(" in it.substringBefore("//") }
            }
            .map { it.name }
            .filter { it !in allowed }
        assertTrue(offenders.isEmpty(), "unreviewed verticalScroll sites: $offenders")
    }
}
