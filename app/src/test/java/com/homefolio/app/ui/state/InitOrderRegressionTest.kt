package com.homefolio.app.ui.state

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression guard for the v2 startup crash: HomefolioStateHolder's
 * init block launched a collector on the `privacy` property, which is
 * declared hundreds of lines below the init block. viewModelScope is
 * Main.immediate, so the launch body can execute during construction,
 * before `privacy` is initialised — NPE inside a root launch, crash on
 * every start, bypassing MainActivity's error handling.
 *
 * No Robolectric needed: this statically scans the holder source and
 * fails if any init block references a property declared after it.
 * (Deferred lambda bodies in property initializers, e.g. onDeleteData,
 * are intentionally out of scope: they only run after construction.)
 */
class InitOrderRegressionTest {

    private fun holderSource(): List<String> {
        val relative = "src/main/java/com/homefolio/app/ui/state/HomefolioState.kt"
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../app/$relative"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("HomefolioState.kt not found from ${File(".").absolutePath}")
        return file.readLines()
    }

    @Test
    fun `init blocks only reference properties declared above them`() {
        val lines = holderSource()
        val propertyDecl = Regex("""^    (?:private )?(?:val|var) (\w+)""")
        val declaredAt = mutableMapOf<String, Int>()
        lines.forEachIndexed { index, line ->
            propertyDecl.find(line)?.let { declaredAt.putIfAbsent(it.groupValues[1], index) }
        }
        assertTrue(declaredAt.containsKey("privacy"), "scan sanity: privacy property found")

        var index = 0
        var initBlocks = 0
        while (index < lines.size) {
            if (lines[index].trim() == "init {") {
                initBlocks++
                val initStart = index
                var depth = 0
                val body = StringBuilder()
                do {
                    val line = lines[index]
                    // Strip line comments so prose can't false-positive.
                    body.appendLine(line.substringBefore("//"))
                    depth += line.count { it == '{' } - line.count { it == '}' }
                    index++
                } while (depth > 0 && index < lines.size)
                // Exclude member accesses (prefs.scopeId) and qualified
                // names: only bare identifiers can be holder properties.
                val identifiers = Regex("""(?<![\w.])[A-Za-z_]\w*""")
                    .findAll(body.toString()).map { it.value }.toSet()
                val violations = identifiers.filter { name ->
                    val decl = declaredAt[name]
                    decl != null && decl > initStart
                }
                assertTrue(
                    violations.isEmpty(),
                    "init block at line ${initStart + 1} references properties " +
                        "declared below it (uninitialised during construction): $violations",
                )
            } else {
                index++
            }
        }
        assertTrue(initBlocks > 0, "scan sanity: at least one init block found")
    }

    @Test
    fun `catchStartupError routes failures to onError and completes`() = runBlocking {
        val boom = IllegalStateException("db open failed")
        var reported: Throwable? = null
        val values = flow<Int> {
            emit(1)
            throw boom
        }.catchStartupError { reported = it }.toList()
        assertEquals(listOf(1), values)
        assertEquals(boom, reported)
    }

    @Test
    fun `catchStartupError never swallows cancellation`() {
        var reported: Throwable? = null
        assertThrows(CancellationException::class.java) {
            runBlocking {
                flow<Int> { throw CancellationException("cancelled") }
                    .catchStartupError { reported = it }
                    .toList()
            }
        }
        assertEquals(null, reported)
    }
}
