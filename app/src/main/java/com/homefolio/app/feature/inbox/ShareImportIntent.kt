package com.homefolio.app.feature.inbox

/**
 * Pure share-sheet intake decision (CAS from mail): which stream
 * URIs a SEND / SEND_MULTIPLE intent contributes to the import
 * queue. Kept Android-free so the journey is unit-testable; the
 * activity only extracts EXTRA_STREAM parcelables and hands the
 * strings here. Text shares (EXTRA_TEXT, no stream) import
 * nothing and launch normally; duplicates and blanks drop out so
 * one file shared twice is queued once.
 */
object ShareImportIntent {

    const val ACTION_SEND: String = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE: String =
        "android.intent.action.SEND_MULTIPLE"

    fun uriStrings(
        action: String?,
        singleStream: String?,
        multipleStreams: List<String>,
    ): List<String> = when (action) {
        ACTION_SEND -> listOfNotNull(singleStream)
        ACTION_SEND_MULTIPLE -> multipleStreams
        else -> emptyList()
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
