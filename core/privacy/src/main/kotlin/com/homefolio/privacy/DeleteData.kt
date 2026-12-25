package com.homefolio.privacy

/** Everything Homefolio can hold on-device. No server copy exists to delete. */
enum class DataCategory(val label: String, val detail: String) {
    HOLDINGS_AND_TRANSACTIONS("Holdings & transactions", "Imported statements, folios, quantities and amounts"),
    IDENTITY("Identity details", "PAN and name, if you saved them"),
    PRICE_CACHE("Cached prices", "Downloaded NAVs and closing prices"),
    REQUEST_LOG("Network request log", "The \"what left this phone\" history"),
    CONSENT_AND_SETTINGS("Consent & settings", "Feed toggles, app-lock and display preferences"),
    IMPORTED_FILES("Imported files", "Copies of statements you imported, if kept"),
}

data class DeleteStep(val category: DataCategory, val action: String)

/**
 * A delete-data plan: an ordered, reviewable list the UI shows before the
 * user confirms. Building a plan deletes nothing; executing it is the app
 * layer's job, step by step, so partial failure is reportable.
 */
data class DeleteDataPlan(
    val steps: List<DeleteStep>,
    val irreversible: Boolean = true,
    val confirmationPhrase: String = "DELETE",
) {
    val categories: List<DataCategory> get() = steps.map { it.category }

    fun summaryLines(): List<String> =
        steps.map { "• ${it.category.label} — ${it.category.detail}" } +
            "This cannot be undone. Homefolio has no server copy of your data, so nothing can be restored from us."

    fun isConfirmed(typed: String): Boolean =
        typed.trim().equals(confirmationPhrase, ignoreCase = true)

    companion object {
        /** Full wipe: every category, identity first so a crash mid-way leaves the least sensitive remainder. */
        fun everything(): DeleteDataPlan = planFor(DataCategory.entries.toSet())

        fun planFor(selected: Set<DataCategory>): DeleteDataPlan {
            require(selected.isNotEmpty()) { "Nothing selected to delete" }
            // Deleting holdings/identity must also drop derived price cache
            // keys and the request log, or remnants reveal what was held.
            val expanded = selected.toMutableSet()
            if (DataCategory.HOLDINGS_AND_TRANSACTIONS in expanded ||
                DataCategory.IDENTITY in expanded
            ) {
                expanded += DataCategory.PRICE_CACHE
                expanded += DataCategory.REQUEST_LOG
            }
            val order = listOf(
                DataCategory.IDENTITY,
                DataCategory.HOLDINGS_AND_TRANSACTIONS,
                DataCategory.IMPORTED_FILES,
                DataCategory.PRICE_CACHE,
                DataCategory.REQUEST_LOG,
                DataCategory.CONSENT_AND_SETTINGS,
            )
            return DeleteDataPlan(
                steps = order.filter { it in expanded }.map {
                    DeleteStep(it, "Permanently delete ${it.label.lowercase()} from this phone")
                },
            )
        }
    }
}
