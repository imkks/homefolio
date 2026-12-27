package com.homefolio.app.data.backup

import androidx.room.withTransaction
import com.homefolio.app.data.mapper.TaxOverrideStore
import com.homefolio.app.data.persistence.AppPreferences
import com.homefolio.database.HomefolioDatabase
import com.homefolio.database.LedgerEventType
import com.homefolio.database.SettingsEntity
import com.homefolio.database.upsert
import java.time.Instant
import kotlinx.coroutines.flow.first

enum class RestoreMode { REPLACE, MERGE }

data class RestoreResult(
    /** Counts in the backup that was restored. */
    val backupCounts: BackupCounts,
    /** Ledger entries actually inserted (merge skips duplicates). */
    val newEvents: Int,
    /** Ledger entries skipped as already present (merge only). */
    val duplicateEvents: Int,
)

/**
 * Encrypted backup export/restore against the Room/SQLCipher store.
 *
 * Crash-safety: export reads one transaction snapshot; restore —
 * replace or merge — runs as a single Room transaction, so killing
 * the app mid-restore leaves either the old ledger or the fully
 * restored one, never a half-restored mix. The merge plan is
 * recomputed inside that transaction against fresh rows, so the
 * preview can never race a concurrent import into a duplicate.
 *
 * Secrets: saved CAS passwords, the DB key and feed consent are never
 * read here, so they cannot leak into a backup. Replace-restore
 * resets feed consent to NOT_ASKED and clears toggles + request log:
 * network consent belongs to the device that granted it. Display and
 * app-lock settings do travel with the backup.
 *
 * Password ownership: [exportEncrypted] and [decryptPayload] wipe the
 * [CharArray] they are given, success or failure. Plaintext JSON is
 * wiped after encryption/decoding. Nothing here logs.
 */
class RoomBackupStore(
    private val db: HomefolioDatabase,
    private val preferences: AppPreferences,
    private val taxOverrideStore: TaxOverrideStore? = null,
) {

    /** Whole-ledger snapshot, archived rows included. */
    suspend fun snapshot(): BackupPayload = db.withTransaction { snapshotLocked() }

    /** Snapshot + encode + encrypt. Wipes [password]. */
    suspend fun exportEncrypted(password: CharArray): ByteArray {
        try {
            val payload = snapshot()
            val plaintext = BackupPayloadCodec.encode(payload)
            try {
                return BackupFormat.encrypt(plaintext, password)
            } finally {
                plaintext.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Decrypt + decode + validate a picked file. Throws
     * [BackupException] with a showable message; the database is not
     * touched. Wipes [password].
     */
    suspend fun decryptPayload(fileBytes: ByteArray, password: CharArray): BackupPayload {
        try {
            val plaintext = BackupFormat.decrypt(fileBytes, password)
            try {
                return BackupPayloadCodec.decode(plaintext)
            } finally {
                plaintext.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    /** What a merge of [payload] into the current ledger would do. */
    suspend fun previewMerge(payload: BackupPayload): MergePlan =
        BackupMergePlanner.plan(snapshot(), payload)

    suspend fun restore(payload: BackupPayload, mode: RestoreMode): RestoreResult =
        when (mode) {
            RestoreMode.REPLACE -> restoreReplace(payload)
            RestoreMode.MERGE -> restoreMerge(payload)
        }

    private suspend fun restoreReplace(payload: BackupPayload): RestoreResult {
        BackupPayloadCodec.validate(payload)
        val now = Instant.now()
        db.withTransaction {
            // FK-safe wipe, same order as the delete-data plan. The
            // request log goes too: it describes the old ledger's
            // device, and keeping it would misstate what left here.
            db.importDao().wipeAllImportItems()
            db.ledgerEventDao().wipeAllEvents()
            db.importDao().wipeAllImports()
            db.priceDao().wipeAllPrices()
            db.requestLogDao().wipeAllRequestLog()
            db.accountDao().wipeAllAccounts()
            db.instrumentDao().wipeAllInstruments()
            db.personDao().wipeAllPeople()

            if (payload.people.isNotEmpty()) {
                db.personDao().insertAllIgnore(payload.people)
            }
            if (payload.accounts.isNotEmpty()) {
                db.accountDao().insertAllIgnore(payload.accounts)
            }
            if (payload.instruments.isNotEmpty()) {
                db.instrumentDao().insertAll(payload.instruments)
            }
            payload.imports.forEach { db.importDao().insertImport(it) }
            insertEventsChecked(payload.events)
            if (payload.importItems.isNotEmpty()) {
                db.importDao().insertItems(payload.importItems)
            }
            payload.prices.forEach { db.priceDao().upsert(it) }
            applyRestoredSettings(payload.settings, now)
        }
        // Only after the ledger commit. Each store is updated in a
        // single edit (no clear-then-save crash window); onboarded
        // flips in the same prefs edit as the display settings.
        taxOverrideStore?.replaceAll(payload.taxOverrides)
        preferences.applyRestored(
            amountsHidden = payload.settings.amountsHidden,
            hideAmountsOnOpen = payload.settings.hideAmountsOnOpen,
            scopeId = payload.settings.scopeId,
        )
        return RestoreResult(
            backupCounts = payload.counts,
            newEvents = payload.events.size,
            duplicateEvents = 0,
        )
    }

    private suspend fun restoreMerge(payload: BackupPayload): RestoreResult {
        BackupPayloadCodec.validate(payload)
        val now = Instant.now()
        val plan = db.withTransaction {
            val plan = BackupMergePlanner.plan(snapshotLocked(), payload)
            if (plan.peopleToInsert.isNotEmpty()) {
                db.personDao().insertAllIgnore(plan.peopleToInsert)
            }
            if (plan.accountsToInsert.isNotEmpty()) {
                db.accountDao().insertAllIgnore(plan.accountsToInsert)
            }
            if (plan.instrumentsToInsert.isNotEmpty()) {
                db.instrumentDao().insertAll(plan.instrumentsToInsert)
            }
            plan.importsToInsert.forEach { db.importDao().insertImport(it) }
            insertEventsChecked(plan.eventsToInsert)
            if (plan.importItemsToInsert.isNotEmpty()) {
                db.importDao().insertItems(plan.importItemsToInsert)
            }
            plan.pricesToUpsert.forEach { db.priceDao().upsert(it) }
            if (plan.eventsToInsert.isNotEmpty()) {
                ensureSettingsRow(now)
                db.settingsDao().incrementLedgerVersion(now)
            }
            plan
        }
        taxOverrideStore?.addMissing(plan.taxOverridesToSave)
        // First-run merge-restore must onboard too: without this the
        // restored ledger sat behind the first-run screen on every
        // restart. Merging into an onboarded install is a no-op;
        // merging while exploring sample data exits sample mode.
        preferences.setOnboarded(onboarded = true, isSample = false)
        return RestoreResult(
            backupCounts = payload.counts,
            newEvents = plan.newEvents,
            duplicateEvents = plan.duplicateEvents,
        )
    }

    /**
     * Insert events reversals-last (reversal FK points at its target)
     * and fail the transaction if any row is ignored: after planning,
     * an IGNORE means the plan and the database disagree, and a
     * silently partial restore is worse than none.
     */
    private suspend fun insertEventsChecked(
        events: List<com.homefolio.database.LedgerEventEntity>,
    ) {
        if (events.isEmpty()) return
        val ordered = events.sortedWith(
            compareBy({ it.type == LedgerEventType.REVERSAL }, { it.recordedAt }, { it.id }),
        )
        val rowIds = db.ledgerEventDao().insertAll(ordered)
        check(rowIds.none { it == -1L }) {
            "backup restore hit an unexpected duplicate; nothing was restored"
        }
    }

    private suspend fun applyRestoredSettings(settings: BackupSettings, now: Instant) {
        val existing = db.settingsDao().get()
        val restored = SettingsEntity(
            feedConsentState = "NOT_ASKED",
            feedConsentDecidedAt = null,
            appLockMethod = settings.appLockMethod,
            autoLockSeconds = settings.autoLockSeconds,
            hideInRecents = settings.hideInRecents,
            maskAmountsWhileLocked = settings.maskAmountsWhileLocked,
            ledgerVersion = (existing?.ledgerVersion ?: 0) + 1,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        if (existing == null) {
            db.settingsDao().insertIfAbsent(restored)
        } else {
            db.settingsDao().update(restored)
        }
        db.settingsDao().clearFeedToggles()
    }

    private suspend fun ensureSettingsRow(now: Instant) {
        if (db.settingsDao().get() == null) {
            db.settingsDao().insertIfAbsent(
                SettingsEntity(createdAt = now, updatedAt = now),
            )
        }
    }

    /** Caller must hold a transaction (or accept a racy read). */
    private suspend fun snapshotLocked(): BackupPayload {
        val settings = db.settingsDao().get()
        val prefs = preferences.prefs.first()
        val people = db.personDao().getAllSnapshot()
        val taxOverrides = taxOverrideStore?.overrides?.first()
            ?.values?.sortedBy { it.key }.orEmpty()
        // A stale scope (person since deleted) must not make our own
        // backup unrestorable; fall back to the family scope.
        val scopeId = prefs.scopeId.takeIf { scope ->
            scope == "family" || people.any { it.id.toString() == scope }
        } ?: "family"
        return BackupPayload(
            exportedAt = Instant.now(),
            people = people,
            accounts = db.accountDao().getAllSnapshot(),
            instruments = db.instrumentDao().observeAllSnapshot(),
            events = db.ledgerEventDao().getAll(),
            prices = db.priceDao().getAllSnapshot(),
            imports = db.importDao().getAllSnapshot(),
            importItems = db.importDao().getAllItemsSnapshot(),
            settings = BackupSettings(
                appLockMethod = settings?.appLockMethod
                    ?: BackupSettings().appLockMethod,
                autoLockSeconds = settings?.autoLockSeconds ?: 60,
                hideInRecents = settings?.hideInRecents ?: true,
                maskAmountsWhileLocked = settings?.maskAmountsWhileLocked ?: true,
                amountsHidden = prefs.amountsHidden,
                hideAmountsOnOpen = prefs.hideAmountsOnOpen,
                scopeId = scopeId,
            ),
            taxOverrides = taxOverrides,
        )
    }
}
