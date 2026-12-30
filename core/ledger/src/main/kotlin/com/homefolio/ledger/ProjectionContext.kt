package com.homefolio.ledger

import com.homefolio.model.Account
import com.homefolio.model.AccountType
import com.homefolio.model.AssetClass
import com.homefolio.model.Instrument
import com.homefolio.model.LedgerEvent
import java.util.UUID

/**
 * Everything a projection needs to know about instruments and
 * accounts, built once and passed to every
 * [HoldingsProjector.project] call site (snapshot, tax, detail,
 * data health, value history, import reconciliation, price-refresh
 * held quantities). Call sites that each re-derived only some of
 * these sets disagreed with each other: a same-day trade was
 * speculative in Holdings but FIFO capital gain in Data Health,
 * and a disposal that pooled in one view oversold in another.
 *
 * - [wholeUnitInstrumentIds]: equity/SGB — bonus credit floors to
 *   whole units.
 * - [intradayInstrumentIds]: equity only (HF has no separate ETF
 *   class; SGB/MF never net same-day). Chavanni
 *   `match_same_day_trades` eligibility.
 * - [pooledInstrumentIds]: demat securities (equity/SGB) eligible
 *   for PAN pooling — a disposal may draw the same person's lots
 *   in another demat account (Chavanni issue #14 pools; MF folios
 *   never pool).
 * - [accountOwnerByAccountId] / [accountTypeByAccountId]: the
 *   account-owner attribution rule (Chavanni `owner_pan`): an
 *   event/lot/slice belongs to the account's owner when known,
 *   else to the person the event itself is attributed to, else
 *   to nobody (the family-unattributed bucket — never guessed).
 */
data class ProjectionContext(
    val wholeUnitInstrumentIds: Set<UUID> = emptySet(),
    val intradayInstrumentIds: Set<UUID> = emptySet(),
    val pooledInstrumentIds: Set<UUID> = emptySet(),
    val accountOwnerByAccountId: Map<UUID, UUID> = emptyMap(),
    val accountTypeByAccountId: Map<UUID, AccountType> = emptyMap(),
) {
    /** Account owner if known, else the event's attributed person. */
    fun effectivePersonId(event: LedgerEvent): UUID? =
        accountOwnerByAccountId[event.meta.accountId] ?: event.meta.personId

    fun effectivePersonId(accountId: UUID, attributedPersonId: UUID?): UUID? =
        accountOwnerByAccountId[accountId] ?: attributedPersonId

    companion object {
        fun from(
            instruments: Collection<Instrument>,
            accounts: Collection<Account>,
        ): ProjectionContext = ProjectionContext(
            wholeUnitInstrumentIds = instruments
                .filter {
                    it.assetClass == AssetClass.EQUITY ||
                        it.assetClass == AssetClass.SGB
                }
                .map { it.id }.toSet(),
            intradayInstrumentIds = instruments
                .filter { it.assetClass == AssetClass.EQUITY }
                .map { it.id }.toSet(),
            pooledInstrumentIds = instruments
                .filter {
                    it.assetClass == AssetClass.EQUITY ||
                        it.assetClass == AssetClass.SGB
                }
                .map { it.id }.toSet(),
            accountOwnerByAccountId = accounts.associate { it.id to it.personId },
            accountTypeByAccountId = accounts.associate { it.id to it.type },
        )
    }
}
