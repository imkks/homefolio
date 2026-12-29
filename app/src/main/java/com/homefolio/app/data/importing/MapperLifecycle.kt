package com.homefolio.app.data.importing

import com.homefolio.ingest.ColumnMapper
import com.homefolio.ingest.ColumnMapping
import com.homefolio.ingest.MappedField
import com.homefolio.ingest.MappingQuestion
import com.homefolio.ingest.MappingQuestionKind
import com.homefolio.ingest.maskPansInText
import java.util.UUID

/**
 * Column-mapper lifecycle rules (round-2 mapper fix), kept pure so
 * the save/forget/masking decisions are unit-testable without the
 * ViewModel or DataStore:
 *
 * - Remembering a mapping is opt-in (default off in the dialog) and
 *   the mapping is only persisted after the import it belongs to
 *   commits. Discarding the preview drops the stashed mapping;
 *   undoing that committed batch deletes the mapping it saved.
 * - A malformed saved entry is quarantined (never applied) and the
 *   mapper is offered instead.
 * - Sample/header/sheet text shown in the mapper is masked: PANs
 *   and long account-like digit runs always, amounts whenever the
 *   user has amounts hidden.
 */

/** A mapping the user asked to remember, stashed until commit. */
data class PendingColumnMappingSave(
    val signature: String,
    val encoded: String,
) {
    /**
     * What to persist for a commit outcome: the encoded mapping
     * only when the commit succeeded. A failed commit or a
     * discarded preview (never calling this, dropping the stash)
     * saves nothing.
     */
    fun encodedToPersistOnCommit(commitSucceeded: Boolean): String? =
        if (commitSucceeded) encoded else null
}

/** A mapping persisted by a committed import batch. */
data class CommittedColumnMappingSave(
    val signature: String,
    val batchId: UUID,
) {
    /** Undoing the batch that saved the mapping deletes it too. */
    fun shouldDeleteOnUndo(undoneBatchId: UUID): Boolean =
        undoneBatchId == batchId
}

/** One saved (or quarantined) mapping as listed in Settings/Inbox. */
data class SavedColumnMappingSummary(
    val signature: String,
    /** Masked human label: account name, else headings, else kind. */
    val label: String,
    val detail: String,
    val quarantined: Boolean = false,
    /** Decoded mapping when readable; null for malformed entries. */
    val mapping: ColumnMapping? = null,
)

/** Verdict on a stored mapping entry for the file being imported. */
sealed interface SavedMappingVerdict {
    /** Readable and complete: apply it. */
    data class Valid(val mapping: ColumnMapping) : SavedMappingVerdict

    /**
     * Readable but incomplete (e.g. saved before the holdings-kind
     * answer existed): offer the mapper pre-filled, never guess
     * the missing answers.
     */
    data class Incomplete(
        val mapping: ColumnMapping,
        val reason: String,
    ) : SavedMappingVerdict

    /** Unreadable or inconsistent: quarantine it, offer the mapper. */
    data class Malformed(val reason: String) : SavedMappingVerdict
}

object MapperLifecycle {

    /** Cap on remembered mappings; oldest are evicted first. */
    const val MAX_SAVED_MAPPINGS: Int = 20

    /**
     * Validate a stored entry against the file's headings. Decode
     * alone is tolerant (unknown enum values silently become
     * null), so a stored entry is only [SavedMappingVerdict.Valid]
     * when every answer the mapper now requires is present and
     * consistent: headings match (PAN-masked comparison, since
     * saved headings are PAN-stripped), source kind matches, and
     * the holdings kind / type source / date order / amount basis
     * answers are all there. Anything structurally unreadable is
     * [SavedMappingVerdict.Malformed] and must be quarantined.
     */
    fun validateSavedMapping(
        encoded: String,
        headers: List<String>,
        sourceFileKind: String,
    ): SavedMappingVerdict {
        if (encoded.isBlank() || encoded.length > MAX_ENCODED_LENGTH) {
            return SavedMappingVerdict.Malformed("saved mapping is empty or oversized")
        }
        val mapping = ColumnMapper.decode(encoded, headers.size)
            ?: return SavedMappingVerdict.Malformed("saved mapping could not be read")
        if (mapping.fields.none { it != MappedField.IGNORE }) {
            return SavedMappingVerdict.Malformed("saved mapping matches no columns")
        }
        if (mapping.columns.isNotEmpty() &&
            mapping.columns != headers.map { maskPansInText(it) }
        ) {
            return SavedMappingVerdict.Malformed(
                "saved mapping was made for different headings",
            )
        }
        if (mapping.sourceFileKind != null &&
            mapping.sourceFileKind != sourceFileKind
        ) {
            return SavedMappingVerdict.Malformed(
                "saved mapping was made for a different file kind",
            )
        }
        // A present-but-unreadable answer decodes to null; that is
        // malformed, not merely incomplete.
        val parts = encoded.split(';').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq)
        }.toSet()
        val unreadable = listOf(
            "kind" to (mapping.fileKind == null),
            "typeSource" to (mapping.typeSource == null),
            "dateOrder" to (mapping.dateOrder == null),
            "amountBasis" to (mapping.amountBasis == null),
        ).firstOrNull { (key, missing) -> key in parts && missing }
        if (unreadable != null) {
            return SavedMappingVerdict.Malformed(
                "saved mapping has an unreadable ${unreadable.first} answer",
            )
        }
        val missing = buildList {
            if (mapping.fileKind == null) add("holdings kind")
            if (mapping.typeSource == null) add("buy/sell direction")
            if (mapping.dateOrder == null) add("date order")
            if (mapping.amountBasis == null) add("amount basis")
        }
        if (missing.isNotEmpty()) {
            return SavedMappingVerdict.Incomplete(
                mapping,
                "Your saved mapping for this format does not say the " +
                    missing.joinToString(", ") +
                    ". Confirm below; nothing was guessed.",
            )
        }
        return SavedMappingVerdict.Valid(mapping)
    }

    /**
     * The mapping as it may be persisted: PANs stripped from every
     * free-text part (account name, sheet, headings, instrument
     * labels). Headings are only ever compared PAN-masked (see
     * [validateSavedMapping]), so stripping cannot break matching.
     */
    fun sanitizedForSave(mapping: ColumnMapping): ColumnMapping =
        mapping.copy(
            columns = mapping.columns.map { maskPansInText(it) },
            sheet = mapping.sheet?.let { maskPansInText(it) },
            accountName = maskPansInText(mapping.accountName),
            instruments = mapping.instruments.mapValues { (_, answer) ->
                answer.copy(
                    name = answer.name?.let { maskPansInText(it) },
                    ticker = answer.ticker?.let { maskPansInText(it) },
                )
            },
            usedSavedMapping = false,
            dateOrderFromSaved = false,
        )

    /** Encode for persistence, PAN-stripped. */
    fun encodeForSave(mapping: ColumnMapping): String =
        stripPans(ColumnMapper.encode(sanitizedForSave(mapping)))

    /**
     * Last-line PAN strip over an already-encoded entry (the
     * encoding leaves letters/digits plain, so a PAN that slipped
     * into any free-text part is still visible to the masker).
     */
    fun stripPans(encoded: String): String = maskPansInText(encoded)

    /**
     * Signatures to evict so at most [MAX_SAVED_MAPPINGS] remain,
     * oldest (smallest saved-at) first, never evicting [keep].
     */
    fun evictionsForCap(
        savedAtBySignature: Map<String, Long>,
        keep: String,
        max: Int = MAX_SAVED_MAPPINGS,
    ): Set<String> {
        if (savedAtBySignature.size <= max) return emptySet()
        val excess = savedAtBySignature.size - max
        return savedAtBySignature.entries
            .filter { it.key != keep }
            .sortedBy { it.value }
            .take(excess)
            .map { it.key }
            .toSet()
    }

    /** Summary row for a stored entry; label/detail always masked. */
    fun summarize(
        signature: String,
        encoded: String,
        quarantined: Boolean = false,
    ): SavedColumnMappingSummary {
        // Column count unknown here: decode against the stored
        // headings when present, else try the field count.
        val fieldCount = encoded.split(';')
            .firstOrNull { it.startsWith("fields=") }
            ?.removePrefix("fields=")
            ?.split(',')
            ?.count { it.isNotBlank() }
        val mapping = fieldCount?.takeIf { it > 0 }
            ?.let { ColumnMapper.decode(encoded, it) }
        if (mapping == null) {
            return SavedColumnMappingSummary(
                signature = signature,
                label = "Unreadable saved mapping",
                detail = if (quarantined) {
                    "Quarantined — it is never applied. Forget it to remove it."
                } else {
                    "It cannot be read and will be quarantined on next use."
                },
                quarantined = quarantined,
            )
        }
        val headings = mapping.columns.filter { it.isNotBlank() }
        val label = mapping.accountName.takeIf { it.isNotBlank() }
            ?: headings.take(3).joinToString(", ")
                .takeIf { it.isNotBlank() }
            ?: "Saved column mapping"
        val detail = buildList {
            mapping.fileKind?.let {
                add(
                    if (it.name == "MUTUAL_FUND") {
                        "Mutual funds"
                    } else {
                        "Shares / ETFs"
                    },
                )
            }
            mapping.sourceFileKind?.let {
                add(if (it == "excel") "Excel" else it.uppercase())
            }
            mapping.sheet?.takeIf { it.isNotBlank() }?.let { add("Sheet $it") }
            if (headings.isNotEmpty()) add("${headings.size} columns")
            if (quarantined) add("Quarantined — never applied")
        }.joinToString(" · ")
        return SavedColumnMappingSummary(
            signature = signature,
            // Amounts always masked here: the summary lists in
            // Settings/Inbox have no amounts-hidden context, and a
            // heading/label is never an amount the user needs.
            label = maskMapperText(label, amountsHidden = true),
            detail = maskMapperText(detail, amountsHidden = true),
            quarantined = quarantined,
            // Never hand back a raw stored mapping: a legacy entry
            // may carry an unstripped PAN in its account name or
            // headings, and the Settings edit dialog shows it.
            mapping = sanitizedForSave(mapping),
        )
    }

    private const val MAX_ENCODED_LENGTH: Int = 64 * 1024
}

/**
 * Mask text shown by the mapper/sheet picker: PANs and long
 * account-like digit runs always; when [amountsHidden], any
 * amount-like value (a number with optional currency/grouping/
 * sign) collapses to bullets. Headings and sheet names go through
 * the same path, so a sheet named after an account number or a
 * PAN never renders raw.
 */
fun maskMapperText(text: String, amountsHidden: Boolean): String {
    val trimmed = text.trim()
    if (amountsHidden && isAmountLike(trimmed)) return "••••"
    var masked = maskPansInText(text)
    masked = LONG_DIGIT_RUN.replace(masked) { match ->
        val digits = match.value.filter { it.isDigit() }
        "••••" + digits.takeLast(4)
    }
    if (amountsHidden) {
        // Amounts embedded in a longer label ("Balance 12,345.00").
        masked = EMBEDDED_AMOUNT.replace(masked, "••••")
    }
    return masked
}

/** Sample-cell masking: amount/price/quantity columns hide fully. */
fun maskMapperSample(
    sample: String,
    field: MappedField,
    amountsHidden: Boolean,
): String {
    if (amountsHidden && field in AMOUNT_LIKE_FIELDS &&
        sample.isNotBlank()
    ) {
        return "••••"
    }
    return maskMapperText(sample, amountsHidden)
}

private val AMOUNT_LIKE_FIELDS: Set<MappedField> = setOf(
    MappedField.QUANTITY,
    MappedField.BUY_QUANTITY,
    MappedField.SELL_QUANTITY,
    MappedField.PRICE,
    MappedField.AMOUNT,
    MappedField.FEES,
    MappedField.STT,
)

/**
 * 8+ digit runs (DP/client/folio/account numbers; an 8-digit
 * client id is as identifying as a 12-digit account number),
 * separators allowed.
 */
private val LONG_DIGIT_RUN = Regex("""\d(?:[\s-]?\d){7,}""")

private val EMBEDDED_AMOUNT = Regex(
    """(?<![\w.])-?(?:[\d,]+\.\d{2}|\d{1,3}(?:,\d{2,3})+)(?![\w])""",
)

private fun isAmountLike(text: String): Boolean {
    if (text.isEmpty()) return false
    val cleaned = text
        .replace(Regex("""^(?:₹|rs\.?|inr)\s*""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s*(?:₹|rs\.?|inr)$""", RegexOption.IGNORE_CASE), "")
        .trim()
        .removePrefix("(").removeSuffix(")")
        .trim()
    return Regex("""^[+-]?[\d,]+(?:\.\d+)?$""").matches(cleaned) &&
        cleaned.any { it.isDigit() }
}

/**
 * Blocking questions the mapper dialog can answer directly (chips,
 * column assignment, account name). Any other blocking question
 * (type/status words, instruments, charges) must be surfaced and
 * explicitly acknowledged — never silently defaulted — before the
 * preview is staged with those rows needing review.
 */
val ANSWERABLE_QUESTION_KINDS: Set<MappingQuestionKind> = setOf(
    MappingQuestionKind.KIND,
    MappingQuestionKind.ACCOUNT_NAME,
    MappingQuestionKind.DATE_COLUMN,
    MappingQuestionKind.IDENTITY_COLUMN,
    MappingQuestionKind.PRICE_OR_AMOUNT,
    MappingQuestionKind.TYPE_SOURCE,
    MappingQuestionKind.QUANTITY_COLUMN,
    MappingQuestionKind.BUY_SELL_COLUMNS,
    MappingQuestionKind.DATE_ORDER,
    MappingQuestionKind.AMOUNT_BASIS,
    MappingQuestionKind.SHEET,
)

fun List<MappingQuestion>.blockingAnswerable(): List<MappingQuestion> =
    filter { it.blocking && it.kind in ANSWERABLE_QUESTION_KINDS }

fun List<MappingQuestion>.blockingNeedsAcknowledgement(): List<MappingQuestion> =
    filter { it.blocking && it.kind !in ANSWERABLE_QUESTION_KINDS }
