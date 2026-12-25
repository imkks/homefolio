package com.homefolio.model

import java.util.UUID

enum class AccountType {
    DEMAT, MF_FOLIO, BANK, EPF, PPF, NPS, FIXED_DEPOSIT, OTHER
}

/**
 * An account/folio belonging to one [Person]. Identifiers stored here must already
 * be masked display strings (e.g. "••4821"); raw account numbers are not modelled.
 */
data class Account(
    val id: UUID = UUID.randomUUID(),
    val personId: UUID,
    val type: AccountType,
    val label: String,
    val institution: String? = null,
    /** Masked folio/account display only, e.g. "Folio ••4821". */
    val identifierMasked: String? = null,
) {
    init {
        require(label.isNotBlank()) { "label must not be blank" }
    }
}
