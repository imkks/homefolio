package com.homefolio.ledger

import com.homefolio.model.LedgerEvent
import com.homefolio.model.Reversal
import java.time.LocalDate
import java.util.UUID

enum class RejectReason {
    REVERSAL_TARGET_NOT_FOUND,
    REVERSAL_OF_REVERSAL,
    ALREADY_REVERSED,
}

sealed interface AppendResult {
    data class Appended(val event: LedgerEvent) : AppendResult

    /** Idempotent no-op: same event id, or same (dedupKey, occurrenceIndex). */
    data class Duplicate(val existingEventId: UUID, val dedupIdentity: String?) : AppendResult

    data class Rejected(val reason: RejectReason, val message: String) : AppendResult
}

/**
 * Append-only ledger. Events are never edited or removed; a [Reversal] negates
 * its target while both remain in [events] for audit. Re-importing the same
 * source data is idempotent via (dedupKey, occurrenceIndex).
 */
class AppendOnlyLedger(initial: Collection<LedgerEvent> = emptyList()) {
    private val stored = mutableListOf<LedgerEvent>()
    private val byId = mutableMapOf<UUID, LedgerEvent>()
    private val byDedupIdentity = mutableMapOf<String, LedgerEvent>()
    private val reversedIds = mutableSetOf<UUID>()

    init {
        for (event in initial) {
            val result = append(event)
            require(result is AppendResult.Appended) {
                "initial events must all append cleanly; $event -> $result"
            }
        }
    }

    val size: Int get() = stored.size

    /** All events ever appended, in append order (including reversed ones). */
    val events: List<LedgerEvent> get() = stored.toList()

    @Synchronized
    fun append(event: LedgerEvent): AppendResult {
        byId[event.id]?.let { return AppendResult.Duplicate(it.id, event.meta.dedupIdentity) }
        event.meta.dedupIdentity?.let { identity ->
            byDedupIdentity[identity]?.let { return AppendResult.Duplicate(it.id, identity) }
        }
        if (event is Reversal) {
            val target = byId[event.reversesEventId]
                ?: return AppendResult.Rejected(
                    RejectReason.REVERSAL_TARGET_NOT_FOUND,
                    "reversal target ${event.reversesEventId} not in ledger",
                )
            if (target is Reversal) {
                return AppendResult.Rejected(
                    RejectReason.REVERSAL_OF_REVERSAL,
                    "reversals cannot be reversed; append a fresh corrected event instead",
                )
            }
            if (event.reversesEventId in reversedIds) {
                return AppendResult.Rejected(
                    RejectReason.ALREADY_REVERSED,
                    "event ${event.reversesEventId} is already reversed",
                )
            }
        }
        stored.add(event)
        byId[event.id] = event
        event.meta.dedupIdentity?.let { byDedupIdentity[it] = event }
        if (event is Reversal) reversedIds.add(event.reversesEventId)
        return AppendResult.Appended(event)
    }

    fun appendAll(events: Collection<LedgerEvent>): List<AppendResult> = events.map { append(it) }

    fun isReversed(eventId: UUID): Boolean = eventId in reversedIds

    /**
     * Events that currently take effect: reversals and their targets excluded,
     * in deterministic projection order. With [asOf], a reversal only applies
     * once its business date is reached (undated reversals always apply), and
     * dated events after [asOf] are excluded; undated events are included.
     */
    fun effectiveEvents(asOf: LocalDate? = null): List<LedgerEvent> =
        effectiveEventsOf(stored, asOf)
}

/** Shared effective-event computation for [AppendOnlyLedger] and the projector. */
internal fun effectiveEventsOf(
    events: Collection<LedgerEvent>,
    asOf: LocalDate?,
): List<LedgerEvent> {
    fun reached(date: LocalDate?): Boolean =
        asOf == null || date == null || !date.isAfter(asOf)
    val reversed = events.filterIsInstance<Reversal>()
        .filter { reached(it.meta.businessDate) }
        .map { it.reversesEventId }
        .toSet()
    return LedgerOrdering.sorted(
        events.filter { event ->
            event !is Reversal && event.id !in reversed && reached(event.meta.businessDate)
        },
    )
}
