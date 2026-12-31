package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.time.LocalDate

/**
 * Deterministic event ordering for projection. Same input set always projects
 * identically, regardless of import/insertion order.
 *
 * Order: business date (IST) → same-day type priority → recordedAt → event id.
 *
 * Same-day priority rationale: opening lots and corporate actions are effective
 * at start of day; acquisitions (transfer-in, buy) precede disposals
 * (transfer-out, sell) so a same-day buy can cover a same-day sell; income/fees
 * are order-neutral; reversals are handled by exclusion, not position.
 *
 * Unknown dates: an [OpeningLot] with no date is pre-existing, so it sorts
 * first; any other undated event sorts after all dated events.
 */
object LedgerOrdering {
    fun priority(event: LedgerEvent): Int = when (event) {
        is OpeningLot -> 0
        is Split -> 1
        is Bonus -> 2
        is TransferIn -> 3
        is Buy -> 4
        // Acquisition like Buy (oracle settlement rank: BUY 2,
        // DIVIDEND_REINVEST 3), before same-day disposals.
        is DividendReinvest -> 5
        is Dividend -> 6
        is Interest -> 7
        is Fee -> 8
        is TransferOut -> 9
        is Sell -> 10
        is Reversal -> 11
    }

    private fun sortDate(event: LedgerEvent): LocalDate = when {
        event is OpeningLot ->
            event.acquiredDate ?: event.meta.businessDate ?: LocalDate.MIN
        else -> event.meta.businessDate ?: LocalDate.MAX
    }

    val comparator: Comparator<LedgerEvent> =
        compareBy<LedgerEvent> { sortDate(it) }
            .thenBy { priority(it) }
            .thenBy { it.meta.recordedAt }
            .thenBy { it.id.toString() }

    fun sorted(events: Collection<LedgerEvent>): List<LedgerEvent> =
        events.sortedWith(comparator)
}
