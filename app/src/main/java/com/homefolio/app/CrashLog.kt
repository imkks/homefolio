package com.homefolio.app

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Writes uncaught crashes to filesDir so the next launch can show them. */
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
        runCatching { file(context).writeText(sw.toString().take(8000)) }
    }

    fun readAndClear(context: Context): String? {
        val f = file(context)
        if (!f.isFile) return null
        val text = runCatching { f.readText() }.getOrNull()
        runCatching { f.delete() }
        return text?.takeIf { it.isNotBlank() }
    }
}
