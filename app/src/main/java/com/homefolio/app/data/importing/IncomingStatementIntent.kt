package com.homefolio.app.data.importing

import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * Resolves incoming `ACTION_SEND` / `ACTION_VIEW` statement attachments
 * (for example, tapping a mailback CAS PDF inside Gmail/Outlook and
 * choosing Share or Open with Homefolio).
 *
 * Only `content://` and `file://` URIs are accepted; network schemes
 * (`http://`, `https://`, etc.) are rejected so Homefolio never fetches
 * remote URLs on behalf of another app.
 */
object IncomingStatementIntent {
    private const val ACTION_SEND = "android.intent.action.SEND"
    private const val ACTION_VIEW = "android.intent.action.VIEW"
    private val ALLOWED_SCHEMES = setOf("content", "file")

    fun isAllowedScheme(scheme: String?): Boolean =
        scheme?.lowercase() in ALLOWED_SCHEMES

    /** Pure JVM helper for unit-testing incoming intent routing rules. */
    fun resolveTarget(
        action: String?,
        dataUri: String?,
        dataScheme: String?,
        streamUri: String?,
        streamScheme: String?,
    ): String? = when (action) {
        ACTION_VIEW -> dataUri?.takeIf { isAllowedScheme(dataScheme) }
        ACTION_SEND -> streamUri?.takeIf { isAllowedScheme(streamScheme) }
        else -> null
    }

    /** Extract a safe `content://` or `file://` statement [Uri], or null. */
    fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val dataUri = intent.data
        val streamUri = readStreamUri(intent)
        val resolved = resolveTarget(
            action = intent.action,
            dataUri = dataUri?.toString(),
            dataScheme = dataUri?.scheme,
            streamUri = streamUri?.toString(),
            streamScheme = streamUri?.scheme,
        ) ?: return null
        return if (intent.action == ACTION_VIEW) dataUri else streamUri
            ?.takeIf { it.toString() == resolved }
    }

    @Suppress("DEPRECATION")
    private fun readStreamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
}
