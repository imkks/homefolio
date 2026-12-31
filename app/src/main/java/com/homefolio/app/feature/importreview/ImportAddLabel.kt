package com.homefolio.app.feature.importreview

/**
 * Add-button count semantics (SPEC-FIXES §6.1, critique B3).
 *
 * The button always names holdings AND trades; a choice that
 * changes the ledger without changing either count is named on
 * the clause line so Add never silently under-describes itself:
 *
 *   trades   = base trades that will be inserted
 *              (duplicates/conflicts kept-both and fixed
 *              needs-a-look rows are already inside the base
 *              the caller computes from the row plan)
 *   clause   = "Replaces N trades" when conflicts = Replace,
 *              "skips N remainders" when partly-settled =
 *              Skip the remainder, "N file(s) still waiting"
 *              while queued files have not been read yet.
 *
 * The label wraps to at most two lines inside the full-width
 * button (counts line 1, clause line 2 in caption size); the
 * trade count is never dropped and counts never crop.
 */
data class ImportAddLabel(
    val line1: String,
    val clause: String?,
) {
    val spoken: String
        get() = listOfNotNull(line1, clause).joinToString(". ")
}

fun importAddLabel(
    holdings: Int,
    trades: Int,
    replacesTrades: Int = 0,
    skipsRemainders: Int = 0,
    filesStillWaiting: Int = 0,
    filesHeldOut: Int = 0,
): ImportAddLabel {
    val line1 = "Add $holdings " +
        (if (holdings == 1) "holding" else "holdings") +
        " · $trades " +
        (if (trades == 1) "trade" else "trades")
    val clauses = buildList {
        if (replacesTrades > 0) {
            add(
                "Replaces $replacesTrades " +
                    if (replacesTrades == 1) "trade" else "trades",
            )
        }
        if (skipsRemainders > 0) {
            add(
                "skips $skipsRemainders " +
                    if (skipsRemainders == 1) "remainder" else "remainders",
            )
        }
        if (filesHeldOut > 0) {
            add(
                "$filesHeldOut " +
                    (if (filesHeldOut == 1) "file" else "files") +
                    " held out — needs a person",
            )
        }
        if (filesStillWaiting > 0) {
            add(
                "$filesStillWaiting " +
                    (if (filesStillWaiting == 1) "file" else "files") +
                    " still waiting",
            )
        }
    }
    return ImportAddLabel(
        line1 = line1,
        clause = clauses.joinToString(" · ").ifEmpty { null },
    )
}

/**
 * Queue header segments (SPEC-FIXES §6.3): non-zero states only,
 * always summing to the total picked — password/corrupt/skipped
 * files are counted from the moment of picking, never dropped
 * from the header.
 */
fun importQueueHeader(
    total: Int,
    read: Int,
    reading: Int,
    waiting: Int,
    needsPassword: Int,
    couldNotRead: Int,
    skipped: Int,
    added: Int,
): String {
    val segments = buildList {
        add("$total " + if (total == 1) "file" else "files")
        if (added > 0) add("$added added")
        if (read > 0) add("$read read")
        if (reading > 0) add("$reading reading")
        if (needsPassword > 0) add("$needsPassword needs password")
        if (waiting > 0) add("$waiting waiting")
        if (couldNotRead > 0) add("$couldNotRead couldn't read")
        if (skipped > 0) add("$skipped skipped")
    }
    return segments.joinToString(" · ")
}
