package com.homefolio.ingest

/**
 * PAN / account masking. Applied at parse time, before anything is stored,
 * shown, logged or put in a file name. There is deliberately no function
 * here that returns a raw PAN, and no logging anywhere in this module.
 */

// Lookarounds, not \b: CAS file names embed the PAN between underscores
// ("CAS_ABCDE1234F_2024.pdf"), and '_' is a word character so \b misses it.
private val PAN_PATTERN = Regex("""(?i)(?<![A-Z0-9])[A-Z]{5}[0-9]{4}[A-Z](?![A-Z0-9])""")

// Statements and hand-typed CSVs also print PANs spaced/hyphenated
// ("ABCDE 1234F", "ABCDE-1234-F"); those must not survive in raw fields,
// warnings or file names either.
private val SPACED_PAN_PATTERN =
    Regex("""(?i)(?<![A-Z0-9])[A-Z]{5}[\s-][0-9]{4}[\s-]?[A-Z](?![A-Z0-9])""")

/**
 * `ABCDE1234F` -> `XXXXX1234F`. Keeps only the 4 digits + final letter,
 * enough for a user to recognise which PAN a statement belongs to.
 * Returns null for anything that is not PAN-shaped (unknown = null).
 */
fun maskPan(raw: String?): String? {
    val candidate = raw?.trim()?.uppercase()?.replace(Regex("""[\s-]"""), "") ?: return null
    if (!PAN_PATTERN.matches(candidate)) return null
    return "XXXXX" + candidate.substring(5)
}

fun containsPan(text: String): Boolean =
    PAN_PATTERN.containsMatchIn(text) || SPACED_PAN_PATTERN.containsMatchIn(text)

/** Mask every PAN-shaped token inside free text (warnings, notes, names). */
fun maskPansInText(text: String): String =
    SPACED_PAN_PATTERN.replace(PAN_PATTERN.replace(text) { match ->
        maskPan(match.value) ?: "XXXXX0000X"
    }) { match -> maskPan(match.value) ?: "XXXXX0000X" }

/** First PAN found in [text], returned masked only. */
fun findMaskedPan(text: String): String? =
    (PAN_PATTERN.find(text) ?: SPACED_PAN_PATTERN.find(text))?.value?.let(::maskPan)

/**
 * Mask an account / folio / DP-client reference: keep the last 4 characters.
 * Short references are fully masked. Null/blank stays null.
 */
fun maskAccountRef(raw: String?): String? {
    val value = raw?.trim()?.replace(Regex("""\s+"""), "") ?: return null
    if (value.isEmpty()) return null
    if (containsPan(value)) return maskPansInText(value)
    return if (value.length <= 4) "XXXX" else "X".repeat(value.length - 4) + value.takeLast(4)
}

/**
 * Safe display/storage file name: PANs masked, path separators and control
 * characters removed, length capped. Callers must use this (or nothing)
 * instead of a raw picked-file name, which often embeds a PAN.
 */
fun sanitizeFileName(raw: String?): String? {
    val base = raw?.trim()?.substringAfterLast('/')?.substringAfterLast('\\') ?: return null
    if (base.isEmpty()) return null
    val cleaned = maskPansInText(base)
        .replace(Regex("""[\u0000-\u001F\u007F]"""), "")
        .trim()
    return cleaned.take(120).ifEmpty { null }
}

/** Sanitise a raw-field map destined for the review UI. */
fun sanitizeRawFields(fields: Map<String, String>): Map<String, String> =
    fields.entries.associate { (key, value) ->
        maskPansInText(key) to maskPansInText(value)
    }
