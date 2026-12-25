package com.homefolio.model

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Data-quality state carried by events, lots and projections.
 * Core rule: unknown cost or unknown date is `null`, never zero / epoch.
 * Anything derived from unknown inputs is [PARTIAL] or [UNKNOWN], never silently
 * presented as complete.
 */
enum class QualityState { COMPLETE, PARTIAL, UNKNOWN, STALE, CONFLICT }

enum class QualityReason {
    UNKNOWN_COST,
    UNKNOWN_DATE,
    MISSING_PRICE,
    STALE_PRICE,
    DUPLICATE_SUSPECTED,
    UNRECONCILED,
    CORPORATE_ACTION_UNAPPLIED,
    OVERSOLD,
    MANUAL_ENTRY,
}

data class DataQuality(
    val state: QualityState = QualityState.COMPLETE,
    val reasons: Set<QualityReason> = emptySet(),
) {
    val isComplete: Boolean get() = state == QualityState.COMPLETE

    fun with(reason: QualityReason, state: QualityState = QualityState.PARTIAL): DataQuality =
        DataQuality(worseOf(this.state, state), reasons + reason)

    /** Worst state wins; reasons union. */
    fun merge(other: DataQuality): DataQuality =
        DataQuality(worseOf(state, other.state), reasons + other.reasons)

    companion object {
        val COMPLETE = DataQuality()

        fun partial(vararg reasons: QualityReason): DataQuality =
            DataQuality(QualityState.PARTIAL, reasons.toSet())

        /** Quality implied by nullable cost/date on an event or lot. */
        fun of(cost: BigDecimal?, date: LocalDate?): DataQuality {
            val reasons = buildSet {
                if (cost == null) add(QualityReason.UNKNOWN_COST)
                if (date == null) add(QualityReason.UNKNOWN_DATE)
            }
            return if (reasons.isEmpty()) COMPLETE else DataQuality(QualityState.PARTIAL, reasons)
        }

        private fun rank(state: QualityState): Int = when (state) {
            QualityState.COMPLETE -> 0
            QualityState.STALE -> 1
            QualityState.PARTIAL -> 2
            QualityState.UNKNOWN -> 3
            QualityState.CONFLICT -> 4
        }

        fun worseOf(a: QualityState, b: QualityState): QualityState =
            if (rank(a) >= rank(b)) a else b
    }
}
