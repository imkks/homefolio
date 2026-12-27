package com.homefolio.app

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Regression guard for the v0.3.4 file-picker crash (27 Dec 2026):
 * tapping statement import crashed with
 * "IllegalArgumentException: Can only use lower 16 bits for requestCode"
 * in FragmentActivity.checkForValidRequestCode.
 *
 * Root cause: MainActivity is a FragmentActivity (BiometricPrompt), but
 * no fragment dependency was declared, so biometric 1.1.0's transitive
 * fragment 1.2.5 (2020) was packaged. Activity 1.9.3's
 * ActivityResultRegistry always generates request codes >= 0x10000
 * (65536 + random), and fragment 1.2.5's FragmentActivity rejects any
 * code above 0xFFFF — so every ActivityResultLauncher launch (statement
 * import, backup export/restore, first-run restore) crashed on device.
 * Unit tests never launched a picker, so nothing caught it.
 *
 * Fix: explicit androidx.fragment:fragment-ktx 1.8.5. This test fails if
 * that explicit dependency is removed or downgraded below 1.6, which
 * would silently reintroduce the crash. See docs/crash-investigation.md.
 */
class FragmentVersionRegressionTest {

    private fun readFirst(vararg candidates: String): String {
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("none of ${candidates.toList()} found from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `explicit fragment dependency at safe version`() {
        val catalog = readFirst(
            "gradle/libs.versions.toml",
            "../gradle/libs.versions.toml",
            "app/../gradle/libs.versions.toml",
        )
        val version = Regex("""(?m)^fragment\s*=\s*"(\d+)\.(\d+)\.(\d+)"""")
            .find(catalog)?.groupValues
            ?: error("no explicit fragment version in libs.versions.toml — " +
                "biometric would drag in fragment 1.2.5 and file pickers crash")
        val (major, minor) = version[1].toInt() to version[2].toInt()
        assertTrue(
            major > 1 || (major == 1 && minor >= 6),
            "fragment ${version.drop(1).joinToString(".")} is too old: " +
                "FragmentActivity must cooperate with ActivityResultRegistry " +
                "request codes (>= 0x10000); need fragment >= 1.6",
        )
        assertTrue(
            catalog.contains("androidx.fragment:fragment-ktx"),
            "fragment-ktx library alias missing from libs.versions.toml",
        )

        val appGradle = readFirst("build.gradle.kts", "app/build.gradle.kts")
        assertTrue(
            appGradle.contains("libs.androidx.fragment.ktx"),
            "app/build.gradle.kts must depend on libs.androidx.fragment.ktx " +
                "explicitly, not rely on biometric's transitive fragment",
        )
    }
}
