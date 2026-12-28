package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.model.roundToPaisa
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs

/**
 * Which transfer units stayed inside the family (Chavanni
 * `analytics/family_gifts.py` + `ledger/moves.py`, issue #177 rule).
 *
 * Homefolio events carry no statement narration or counterparty BO id, so
 * the evidence available here is: the two legs' persons, an explicit
 * `fromAccountId`/`toAccountId` link, the dates, and the quantities
 * (compared after splits/bonuses between the two dates). A pair is only
 * called internal when that evidence explains the units; anything that
 * could pair two ways is [FamilyGiftMatch.unclearEventIds], never guessed.
 *
 * Windows mirror Chavanni: an own-account move credits 0–3 days after the
 * debit (`OWN_TRANSFER_MATCH_DAYS`); a gift between two people may be
 * dated up to 14 days either side (`GIFT_DAY_WINDOW_DAYS`). An explicit
 * account link is the strongest evidence Homefolio has (Chavanni's
 * named-counterparty rows), so it may pair within the gift window even
 * when person attribution is missing.
 */
data class FamilyGiftMatch(
    /** Event id -> units of that row matched inside the family, in the row's own units. */
    val insideUnits: Map<UUID, BigDecimal> = emptyMap(),
    /** Rows that could belong together but cannot be matched clearly. */
    val unclearEventIds: Set<UUID> = emptySet(),
    /** Instruments of the unclear rows (left out of returns as a whole). */
    val ambiguousInstrumentIds: Set<UUID> = emptySet(),
) {
    fun insideUnitsOf(eventId: UUID): BigDecimal = insideUnits[eventId] ?: BigDecimal.ZERO

    /** True when every unit of [event] stayed inside the family. */
    fun isFullyInside(event: LedgerEvent): Boolean {
        val quantity = when (event) {
            is TransferIn -> event.quantity
            is TransferOut -> event.quantity
            else -> return false
        }
        return insideUnitsOf(event.id) >= quantity
    }
}

object FamilyGifts {
    const val OWN_TRANSFER_MATCH_DAYS: Long = 3
    const val GIFT_DAY_WINDOW_DAYS: Long = 14

    /**
     * Quantity tolerance after split/bonus adjustment. Chavanni allows
     * whole-unit rounding for equity-like kinds and 0.001 for funds; the
     * matcher does not know instrument kinds, so it uses the fund
     * tolerance plus statement rounding at 3 decimals.
     */
    private val UNIT_TOLERANCE = BigDecimal("0.0015")

    private data class Row(
        val event: LedgerEvent,
        val isOut: Boolean,
        val date: LocalDate,
        val quantity: BigDecimal,
        val personId: UUID?,
    )

    /**
     * Match transfer legs among [events] up to [cutoff] (null = all).
     * Reversals and duplicate identities are excluded first, exactly as
     * the projector sees them. [personByAccount] supplies the account
     * owner when an event itself carries no person attribution.
     */
    fun match(
        events: Collection<LedgerEvent>,
        cutoff: LocalDate? = null,
        personByAccount: Map<UUID, UUID> = emptyMap(),
    ): FamilyGiftMatch {
        val effective = effectiveEventsOf(events, asOf = cutoff)
        val rows = effective.mapNotNull { event ->
            val date = event.meta.businessDate ?: return@mapNotNull null
            if (cutoff != null && date.isAfter(cutoff)) return@mapNotNull null
            val person = event.meta.personId ?: personByAccount[event.meta.accountId]
            when (event) {
                is TransferOut -> Row(event, true, date, event.quantity, person)
                is TransferIn -> Row(event, false, date, event.quantity, person)
                else -> null
            }
        }
        if (rows.isEmpty()) return FamilyGiftMatch()

        // Split/bonus factors per instrument, for comparing units across dates.
        val actions = effective.filter { it is Split || it is Bonus }
            .mapNotNull { event ->
                val date = event.meta.businessDate ?: return@mapNotNull null
                val factor = when (event) {
                    is Split -> event.factor
                    is Bonus -> event.factor
                    else -> return@mapNotNull null
                }
                Triple(event.meta.instrumentId, date, factor)
            }
            // The same split/bonus recorded once per account is one
            // corporate action, not a factor applied per account.
            .distinct()
            .groupBy { it.first }

        /** Units of [row] expressed on [day] (only forward adjustment is exact). */
        fun unitsOn(row: Row, day: LocalDate): BigDecimal {
            var units = row.quantity
            for ((_, exDate, factor) in actions[row.event.meta.instrumentId].orEmpty()) {
                if (exDate.isAfter(row.date) && !exDate.isAfter(day)) units *= factor
            }
            return units
        }

        fun quantitiesEqual(a: Row, b: Row): Boolean {
            val day = maxOf(a.date, b.date)
            return (unitsOn(a, day) - unitsOn(b, day)).abs() <= UNIT_TOLERANCE
        }

        fun explicitlyLinked(out: Row, into: Row): Boolean {
            val outEvent = out.event as TransferOut
            val inEvent = into.event as TransferIn
            return outEvent.toAccountId == into.event.meta.accountId ||
                inEvent.fromAccountId == out.event.meta.accountId
        }

        /** An explicit link naming a third account is evidence against pairing. */
        fun explicitlyElsewhere(out: Row, into: Row): Boolean {
            val outEvent = out.event as TransferOut
            val inEvent = into.event as TransferIn
            return (outEvent.toAccountId != null &&
                outEvent.toAccountId != into.event.meta.accountId) ||
                (inEvent.fromAccountId != null &&
                    inEvent.fromAccountId != out.event.meta.accountId)
        }

        /** May these two legs belong to one internal move at all (any quantity)? */
        fun canPair(out: Row, into: Row): Boolean {
            if (out.event.meta.instrumentId != into.event.meta.instrumentId) return false
            if (out.event.meta.accountId == into.event.meta.accountId) return false
            val days = ChronoUnit.DAYS.between(out.date, into.date)
            if (explicitlyElsewhere(out, into)) return false
            if (explicitlyLinked(out, into)) return abs(days) <= GIFT_DAY_WINDOW_DAYS
            val outPerson = out.personId ?: return false
            val inPerson = into.personId ?: return false
            return if (outPerson == inPerson) {
                days in 0..OWN_TRANSFER_MATCH_DAYS
            } else {
                abs(days) <= GIFT_DAY_WINDOW_DAYS
            }
        }

        val outs = rows.filter { it.isOut }
        val ins = rows.filter { !it.isOut }
        val edges = mutableMapOf<Row, MutableSet<Row>>() // out -> ins
        val reverse = mutableMapOf<Row, MutableSet<Row>>() // in -> outs
        for (out in outs) for (into in ins) {
            if (canPair(out, into)) {
                edges.getOrPut(out) { mutableSetOf() } += into
                reverse.getOrPut(into) { mutableSetOf() } += out
            }
        }

        val inside = mutableMapOf<UUID, BigDecimal>()
        val unclear = mutableSetOf<UUID>()

        fun markInside(row: Row, unitsInRowUnits: BigDecimal) {
            if (unitsInRowUnits.signum() <= 0) return
            val capped = minOf(unitsInRowUnits, row.quantity)
            inside[row.event.id] = (inside[row.event.id] ?: BigDecimal.ZERO) + capped
        }

        // Connected components over candidate edges. Rows with no edge are
        // plain external flows: no inside units, not unclear.
        val neighbours = mutableMapOf<Row, MutableSet<Row>>()
        for ((out, intoSet) in edges) for (into in intoSet) {
            neighbours.getOrPut(out) { mutableSetOf() } += into
            neighbours.getOrPut(into) { mutableSetOf() } += out
        }
        val visited = mutableSetOf<Row>()
        for (start in neighbours.keys) {
            if (!visited.add(start)) continue
            val component = mutableListOf<Row>()
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) {
                val row = queue.removeFirst()
                component += row
                for (next in neighbours[row].orEmpty()) {
                    if (visited.add(next)) queue.addLast(next)
                }
            }
            resolveComponent(
                component, edges, reverse, ::unitsOn, ::quantitiesEqual,
                ::markInside, unclear,
            )
        }

        return FamilyGiftMatch(
            insideUnits = inside,
            unclearEventIds = unclear,
            ambiguousInstrumentIds = rows
                .filter { it.event.id in unclear }
                .map { it.event.meta.instrumentId }
                .toSet(),
        )
    }

    /**
     * Resolve one connected group, Chavanni's order of evidence:
     * whole group explaining itself, then unique equal pairs, then one
     * side giving more than arrived (partial gift), else unclear.
     */
    private fun resolveComponent(
        component: List<Row>,
        edges: Map<Row, Set<Row>>,
        reverse: Map<Row, Set<Row>>,
        unitsOn: (Row, LocalDate) -> BigDecimal,
        quantitiesEqual: (Row, Row) -> Boolean,
        markInside: (Row, BigDecimal) -> Unit,
        unclear: MutableSet<UUID>,
    ) {
        var remaining = component.toMutableList()

        fun totals(rows: List<Row>): Pair<BigDecimal, BigDecimal> {
            val day = rows.maxOf { it.date }
            val outTotal = rows.filter { it.isOut }
                .fold(BigDecimal.ZERO) { acc, r -> acc + unitsOn(r, day) }
            val inTotal = rows.filter { !it.isOut }
                .fold(BigDecimal.ZERO) { acc, r -> acc + unitsOn(r, day) }
            return outTotal to inTotal
        }

        // 1. The whole group explains itself: every unit out arrived in.
        val (outTotal, inTotal) = totals(remaining)
        if ((outTotal - inTotal).abs() <= UNIT_TOLERANCE &&
            remaining.any { it.isOut } && remaining.any { !it.isOut }
        ) {
            remaining.forEach { markInside(it, it.quantity) }
            return
        }

        // 2. Unique equal pairs, repeatedly (equal units pair first even
        //    with a nearby outsider leg in the same group).
        var progressed = true
        while (progressed && remaining.isNotEmpty()) {
            progressed = false
            val remainingSet = remaining.toSet()
            for (out in remaining.filter { it.isOut }) {
                val candidates = edges[out].orEmpty().intersect(remainingSet)
                // Unique candidate, or an equal-units pair whose quantity
                // no other remaining row shares (equal units pair first
                // even with a nearby outsider leg, Chavanni _take_equal).
                val into = candidates.firstOrNull { candidate ->
                    quantitiesEqual(out, candidate) && (
                        (candidates.size == 1 &&
                            reverse[candidate].orEmpty().intersect(remainingSet).size == 1) ||
                            (remaining.count { it.isOut && quantitiesEqual(it, out) } == 1 &&
                                remaining.count { !it.isOut && quantitiesEqual(it, candidate) } == 1)
                        )
                } ?: continue
                markInside(out, out.quantity)
                markInside(into, into.quantity)
                remaining = remaining.filter { it != out && it != into }.toMutableList()
                progressed = true
                break
            }
        }
        if (remaining.isEmpty()) return

        // Re-check the whole-group rule on what is left.
        if (remaining.any { it.isOut } && remaining.any { !it.isOut }) {
            val (o, i) = totals(remaining)
            if ((o - i).abs() <= UNIT_TOLERANCE) {
                remaining.forEach { markInside(it, it.quantity) }
                return
            }
        }

        // 3. One debit of more units than arrived: the arrived part is a
        //    gift, the rest went outside. (And the mirror image.)
        val remOuts = remaining.filter { it.isOut }
        val remIns = remaining.filter { !it.isOut }
        val day = remaining.maxOf { it.date }
        if (remOuts.size == 1 && remIns.isNotEmpty() &&
            remIns.all { reverse[it].orEmpty().intersect(remaining.toSet()) == setOf(remOuts.single()) }
        ) {
            val arrived = remIns.fold(BigDecimal.ZERO) { acc, r -> acc + unitsOn(r, day) }
            val sent = unitsOn(remOuts.single(), day)
            if (arrived < sent - UNIT_TOLERANCE) {
                remIns.forEach { markInside(it, it.quantity) }
                // Inside units back in the debit row's own (pre-action) units.
                val ratio = if (sent.signum() == 0) BigDecimal.ZERO
                else arrived.divide(sent, 12, RoundingMode.HALF_UP)
                markInside(remOuts.single(), remOuts.single().quantity * ratio)
                return
            }
        }
        if (remIns.size == 1 && remOuts.isNotEmpty() &&
            remOuts.all { edges[it].orEmpty().intersect(remaining.toSet()) == setOf(remIns.single()) }
        ) {
            val sent = remOuts.fold(BigDecimal.ZERO) { acc, r -> acc + unitsOn(r, day) }
            val arrived = unitsOn(remIns.single(), day)
            if (sent < arrived - UNIT_TOLERANCE) {
                remOuts.forEach { markInside(it, it.quantity) }
                val ratio = if (arrived.signum() == 0) BigDecimal.ZERO
                else sent.divide(arrived, 12, RoundingMode.HALF_UP)
                markInside(remIns.single(), remIns.single().quantity * ratio)
                return
            }
        }

        // 4. Anything else could pair two ways: unclear, never guessed.
        //    A leftover row whose only candidates were resolved above is a
        //    plain external flow, not unclear.
        val remainingSet = remaining.toSet()
        for (row in remaining) {
            val live = if (row.isOut) {
                edges[row].orEmpty().intersect(remainingSet)
            } else {
                reverse[row].orEmpty().intersect(remainingSet)
            }
            if (live.isNotEmpty()) unclear += row.event.id
        }
    }

    /**
     * The part of [amount] belonging to units outside the family, exact
     * to the paisa: the inside part is rounded half-up and the outside
     * part is the remainder, so inside + outside = [amount] always
     * (Chavanni `gift_cashflow_outside`).
     */
    fun outsideAmount(amount: BigDecimal, insideUnits: BigDecimal, quantity: BigDecimal): BigDecimal {
        if (amount.signum() <= 0) return BigDecimal.ZERO
        if (insideUnits.signum() <= 0 || quantity.signum() <= 0) return amount
        if (insideUnits >= quantity) return BigDecimal.ZERO
        val inside = (amount * insideUnits)
            .divide(quantity, 12, RoundingMode.HALF_UP).roundToPaisa()
        return amount - minOf(inside, amount)
    }
}
