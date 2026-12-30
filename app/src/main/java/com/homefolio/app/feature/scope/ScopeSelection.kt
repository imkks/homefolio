package com.homefolio.app.feature.scope

import com.homefolio.app.data.model.HoldingRow
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.app.ui.components.ScopeOption
import com.homefolio.model.AssetClass
import com.homefolio.model.LedgerEvent
import com.homefolio.model.PanScope
import com.homefolio.model.Person
import java.util.UUID

/**
 * PAN scope + fund chooser rules (Chavanni web shell, map §1.3):
 * one shared scope — "Family (All PANs)" plus one option per
 * person/PAN, labelled `name · masked PAN` (`lib/pan.ts`
 * panOptionLabel) — and a fund chooser over the mutual funds in
 * that scope. Pure functions so the no-mixing rules are unit
 * tested without Compose or Room.
 *
 * Two rules the UI must never break:
 *  - the masked PAN beside a person is that person's PAN, never an
 *    account/folio/demat identifier (the first account's masked
 *    identifier used to be shown as if it were the PAN);
 *  - a scope or fund that no longer exists in the current data
 *    resolves back to Family / All funds (web App.tsx clears a
 *    selected PAN that meta no longer lists) instead of silently
 *    filtering to nobody while the label still says Family.
 */
object ScopeSelection {

    const val FAMILY_ID: String = "family"
    const val FAMILY_LABEL: String = "Family (All PANs)"

    /** Family first, then one option per person, in data order. */
    fun options(people: List<Person>): List<ScopeOption> =
        listOf(ScopeOption(id = FAMILY_ID, name = "Family")) +
            people.distinctBy { it.id }.map { person ->
                ScopeOption(
                    id = person.id.toString(),
                    name = person.displayName,
                    // The person's masked PAN only. An account
                    // identifier is a folio/demat number, not a PAN.
                    maskedPan = person.panMasked,
                )
            }

    /** Web panOptionLabel: `label · masked PAN`; Family is fixed. */
    fun label(option: ScopeOption): String = when {
        option.id == FAMILY_ID -> FAMILY_LABEL
        option.maskedPan != null -> "${option.name} · ${option.maskedPan}"
        else -> option.name
    }

    fun labelFor(people: List<Person>, scope: PanScope): String =
        when (scope) {
            PanScope.Family -> FAMILY_LABEL
            is PanScope.PersonScope -> people
                .firstOrNull { it.id == scope.personId }
                ?.let { person ->
                    label(
                        ScopeOption(
                            id = person.id.toString(),
                            name = person.displayName,
                            maskedPan = person.panMasked,
                        ),
                    )
                }
                // Stale scope: say so, never claim Family while
                // filtering to a person who is not there.
                ?: "Selected PAN"
        }

    /**
     * A person scope whose person is gone (deleted, archived,
     * replaced by a restore/import) resolves to Family, exactly
     * like the web clearing a PAN meta no longer lists.
     */
    fun resolved(scope: PanScope, people: List<Person>): PanScope =
        when (scope) {
            PanScope.Family -> PanScope.Family
            is PanScope.PersonScope ->
                if (people.any { it.id == scope.personId }) {
                    scope
                } else {
                    PanScope.Family
                }
        }

    /**
     * Events belonging to [scope] under the same attribution every
     * total uses (account owner first, else the event's person —
     * ProjectionContext.effectivePersonId). Unattributed events
     * belong to Family only, never guessed into a PAN.
     */
    fun scopedEvents(
        data: PortfolioData,
        scope: PanScope,
    ): List<LedgerEvent> {
        if (scope == PanScope.Family) return data.events
        val context = data.projectionContext()
        return data.events.filter {
            scope.includes(context.effectivePersonId(it))
        }
    }
}

/** One mutual fund the user can choose in Holdings. */
data class FundOption(
    val instrumentId: UUID,
    val name: String,
)

/**
 * Fund chooser over the holdings already in PAN scope + bucket:
 * mutual funds only, one option per instrument (a fund held in
 * several folios is still one choice), name order.
 */
object FundSelection {

    fun options(holdings: List<HoldingRow>): List<FundOption> =
        holdings
            .filter { it.assetClass == AssetClass.MUTUAL_FUND }
            .distinctBy { it.instrumentId }
            .map { FundOption(it.instrumentId, it.name) }
            .sortedBy { it.name.lowercase() }

    /**
     * The chosen fund, or null for All funds. A fund that is not
     * in the current scope's options (switched PAN, switched
     * bucket, sold out) resolves to All funds instead of leaving
     * an empty list filtered by another PAN's fund.
     */
    fun resolved(
        selectedInstrumentId: UUID?,
        options: List<FundOption>,
    ): UUID? = selectedInstrumentId?.takeIf { selected ->
        options.any { it.instrumentId == selected }
    }

    fun filter(
        holdings: List<HoldingRow>,
        selectedInstrumentId: UUID?,
    ): List<HoldingRow> = if (selectedInstrumentId == null) {
        holdings
    } else {
        holdings.filter { it.instrumentId == selectedInstrumentId }
    }
}
