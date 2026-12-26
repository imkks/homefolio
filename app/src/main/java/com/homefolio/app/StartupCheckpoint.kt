package com.homefolio.app

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists the last startup step reached to filesDir, synchronously, so
 * even a native crash (SQLCipher) leaves evidence: on the next launch the
 * loading screen shows "Last launch stopped at: <step>".
 */
object StartupCheckpoint {
    const val FIRST_SCREEN = "first_screen"

    private val _current = MutableStateFlow("starting")
    val current: StateFlow<String> = _current.asStateFlow()

    private fun file(context: Context) = File(context.filesDir, "startup_checkpoint.txt")

    fun write(context: Context, step: String) {
        _current.value = step
        runCatching {
            val f = file(context)
            // Write-then-rename so a crash mid-write can't corrupt the record.
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(step)
            if (!tmp.renameTo(f)) f.writeText(step)
        }
    }

    /** Checkpoint left by the previous launch, or null on first install. */
    fun readPrevious(context: Context): String? =
        runCatching { file(context).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf { it.isNotBlank() }
}
