package com.homefolio.model

import java.util.UUID

/**
 * A family member whose holdings are tracked. Only a *masked* PAN display string
 * may be stored here — the raw PAN must never be persisted in the model, and must
 * never be logged. Use [PanMasking.mask] at the ingest boundary and discard the raw.
 */
data class Person(
    val id: UUID = UUID.randomUUID(),
    val displayName: String,
    /** Masked display only, e.g. "ABC****F". Null when unknown. Never a raw PAN. */
    val panMasked: String? = null,
    val relationship: String? = null,
) {
    init {
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(panMasked == null || PanMasking.isMasked(panMasked)) {
            "panMasked must be a masked display string (see PanMasking.mask); raw PANs are not stored"
        }
    }
}

object PanMasking {
    private val RAW_PAN = Regex("^[A-Za-z]{5}[0-9]{4}[A-Za-z]$")

    /**
     * Mask a raw PAN for display/storage: first three letters and last letter kept,
     * e.g. "ABCDE1234F" -> "ABC****F". Returns null for null/blank/invalid input.
     * Callers must not log the raw value.
     */
    fun mask(rawPan: String?): String? {
        val pan = rawPan?.trim()?.uppercase().orEmpty()
        if (!RAW_PAN.matches(pan)) return null
        return pan.take(3) + "****" + pan.takeLast(1)
    }

    /** True if [value] looks like a masked display string rather than a raw PAN. */
    fun isMasked(value: String): Boolean =
        value.isNotBlank() && !RAW_PAN.matches(value.trim()) && value.any { it == '*' || it == '•' }

    fun isRawPan(value: String): Boolean = RAW_PAN.matches(value.trim())
}

/**
 * Scope for queries/reports: the whole family, or one person (one PAN).
 * Tax computation is always per-[PersonScope]; family is a viewing aggregate.
 */
sealed interface PanScope {
    data object Family : PanScope
    data class PersonScope(val personId: UUID) : PanScope

    fun includes(personId: UUID?): Boolean = when (this) {
        Family -> true
        is PersonScope -> this.personId == personId
    }
}
