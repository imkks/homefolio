package com.homefolio.app

import android.content.Context
import com.homefolio.app.data.diagnostics.DiagnosticsRedactor
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Writes uncaught crashes to filesDir so the next launch can show
 * them. Traces are redacted before they touch disk (Chavanni
 * log_redaction): an exception message can carry a PAN, folio or
 * file path, and the crash file is exactly what a diagnostics
 * report later shares.
 */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(appContext, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(context: Context, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        runCatching {
            file(context).writeText(
                DiagnosticsRedactor.redact(sw.toString()).take(8000),
            )
        }
    }

    /** Last crash without clearing it (diagnostics report). */
    fun peek(context: Context): String? {
        val f = file(context)
        if (!f.isFile) return null
        return runCatching { f.readText() }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { DiagnosticsRedactor.redact(it) }
    }

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    fun readAndClear(context: Context): String? {
        val f = file(context)
        if (!f.isFile) return null
        val text = runCatching { f.readText() }.getOrNull()
        runCatching { f.delete() }
        return text?.takeIf { it.isNotBlank() }?.let { DiagnosticsRedactor.redact(it) }
    }
}
