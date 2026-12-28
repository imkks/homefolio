package com.homefolio.app.data.backup

import android.content.Context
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
    /** False when the pre-restore snapshot could not be saved (no undo). */
    val preRestoreSnapshotSaved: Boolean = true,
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
    /**
     * Enables the pre-restore snapshot / undo (see
     * [PreRestoreSnapshot]). Null in unit tests that exercise the
     * codec/merge paths without Android storage.
     */
    context: Context? = null,
) {
    private val preRestoreSnapshot: PreRestoreSnapshot? =
        context?.let { PreRestoreSnapshot(it) }

    /** Whole-ledger snapshot, archived rows included. */
    suspend fun snapshot(): BackupPayload = db.withTransaction { snapshotLocked() }

    /**
     * Snapshot + encode + encrypt + read-back verify. Wipes
     * [password]. The finished file is decrypted and decoded through
     * the same checks restore uses before it is reported as written
     * (Chavanni `full_backup.py:_verify_new_backup`): a backup that
     * cannot be opened must fail here, while the ledger is still on
     * the phone, not on the new phone. Costs one extra KDF run.
     */
    suspend fun exportEncrypted(password: CharArray): ByteArray {
        try {
            val payload = snapshot()
            val plaintext = BackupPayloadCodec.encode(payload)
            val encrypted = try {
                BackupFormat.encrypt(plaintext, password)
            } finally {
                plaintext.fill(0)
            }
            val verifyPassword = password.copyOf()
            try {
                val reopened = decryptPayload(encrypted, verifyPassword)
                check(reopened.counts == payload.counts) {
                    "backup verification failed; nothing was written"
                }
            } finally {
                verifyPassword.fill('\u0000')
            }
            return encrypted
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

    /**
     * Restore, sealing the current ledger into the pre-restore
     * snapshot first (when it holds anything and storage is
     * available) so the restore can be undone once. A snapshot
     * failure never blocks the restore; it only means no undo.
     */
    suspend fun restore(payload: BackupPayload, mode: RestoreMode): RestoreResult {
        // Validate BEFORE sealing the snapshot: an invalid payload
        // must not overwrite the previous restore's undo snapshot.
        BackupPayloadCodec.validate(payload)
        val snapshotSaved = takePreRestoreSnapshot()
        val result = when (mode) {
            RestoreMode.REPLACE -> restoreReplace(payload)
            RestoreMode.MERGE -> restoreMerge(payload)
        }
        return result.copy(preRestoreSnapshotSaved = snapshotSaved)
    }

    /** True when "undo last restore" has a snapshot to go back to. */
    fun hasPreRestoreSnapshot(): Boolean = preRestoreSnapshot?.exists() == true

    /**
     * Undo the most recent restore by replace-restoring its
     * pre-restore snapshot, then clearing it. Null when there is
     * nothing to undo. The undo itself takes no new snapshot.
     */
    suspend fun undoLastRestore(): RestoreResult? {
        val snapshot = preRestoreSnapshot?.load() ?: return null
        val result = restoreReplace(snapshot)
        preRestoreSnapshot.clear()
        return result
    }

    private suspend fun takePreRestoreSnapshot(): Boolean {
        val snapshotStore = preRestoreSnapshot ?: return false
        return runCatching {
            val current = snapshot()
            if (current.events.isNotEmpty() || current.people.isNotEmpty()) {
                snapshotStore.save(current)
            } else {
                snapshotStore.clear()
                true
            }
        }.getOrDefault(false)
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
            // Re-read inside the transaction and compare before
            // commit (Chavanni re-opens + integrity-checks after a
            // restore): any disagreement rolls the whole restore
            // back, leaving the old ledger untouched.
            check(snapshotLocked().counts == payload.counts) {
                "restore verification failed; nothing was changed"
            }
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
            val before = snapshotLocked()
            val plan = BackupMergePlanner.plan(before, payload)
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
            // Same in-transaction verification as replace: row
            // counts must move by exactly what the plan inserted
            // (prices upsert, so they may only grow by new keys —
            // bounded, not exact).
            val after = snapshotLocked().counts
            val expected = BackupCounts(
                people = before.counts.people + plan.peopleToInsert.size,
                accounts = before.counts.accounts + plan.accountsToInsert.size,
                instruments = before.counts.instruments +
                    plan.instrumentsToInsert.size,
                events = before.counts.events + plan.eventsToInsert.size,
                prices = after.prices,
                imports = before.counts.imports + plan.importsToInsert.size,
            )
            check(after == expected && after.prices >= before.counts.prices) {
                "merge verification failed; nothing was changed"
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
        // Replace-restore must not weaken app lock: clamp to the
        // stronger of current vs restored (method, timeout, hiding).
        fun lockStrength(method: String): Int = when (method) {
            "NONE" -> 0
            "BIOMETRIC_OR_DEVICE_CREDENTIAL" -> 1
            "DEVICE_CREDENTIAL" -> 2
            else -> 1
        }
        val currentMethod = existing?.appLockMethod
        val method = if (currentMethod != null &&
            lockStrength(currentMethod) > lockStrength(settings.appLockMethod)
        ) {
            currentMethod
        } else {
            settings.appLockMethod
        }
        val restored = SettingsEntity(
            feedConsentState = "NOT_ASKED",
            feedConsentDecidedAt = null,
            appLockMethod = method,
            autoLockSeconds = minOf(
                existing?.autoLockSeconds ?: settings.autoLockSeconds,
                settings.autoLockSeconds,
            ),
            hideInRecents = (existing?.hideInRecents ?: false) ||
                settings.hideInRecents,
            maskAmountsWhileLocked = (existing?.maskAmountsWhileLocked ?: false) ||
                settings.maskAmountsWhileLocked,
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
