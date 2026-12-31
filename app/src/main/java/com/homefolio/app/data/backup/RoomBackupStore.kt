package com.homefolio.app.data.backup

import android.content.Context
import androidx.room.withTransaction
import com.homefolio.app.data.importing.CasPasswordStore
import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.app.data.mapper.TaxOverrideStore
import com.homefolio.app.data.persistence.AppPreferences
import com.homefolio.app.data.persistence.AppPrefs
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
    /**
     * Set when the ledger commit succeeded but a post-commit
     * store (tax overrides / display prefs / saved-password
     * clear) failed: the restore DID happen, so the message
     * must never claim nothing changed.
     */
    val postCommitWarning: String? = null,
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
    private val context: Context? = null,
) {
    private val preRestoreSnapshot: PreRestoreSnapshot? =
        context?.let { PreRestoreSnapshot(it) }

    /**
     * Whole-ledger snapshot, archived rows included.
     *
     * Atomicity: DB rows read in one transaction. Display prefs
     * and tax overrides live in DataStore, outside that
     * transaction, so they are captured BEFORE it starts —
     * never read mid-transaction, where a concurrent prefs edit
     * could pair new display settings with the pre-edit ledger.
     * The residual window is display-only (amounts-hidden,
     * scope — scope is revalidated against the snapshot's
     * people) and tax overrides are replaced wholesale on
     * restore; ledger rows themselves are exact.
     */
    suspend fun snapshot(): BackupPayload {
        val prefs = preferences.prefs.first()
        val overrides = taxOverrideStore?.overrides?.first()
            ?.values?.sortedBy { it.key }.orEmpty()
        return db.withTransaction { snapshotLocked(prefs, overrides) }
    }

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
            // Sample data must never become a backup: restoring
            // it would seed fictional rows as a real ledger.
            // (Scheduled backup already refuses sample data.)
            check(!preferences.prefs.first().isSample) {
                "Sample data cannot be backed up. Add or restore " +
                    "your real ledger first."
            }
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
                // Full content equality, not counts alone: a codec
                // field dropped on encode keeps every count while
                // losing data, and must fail here, not on restore.
                // Compare canonical forms: decode normalises
                // (symbolExchange case, benchmark identifiers),
                // so raw equality failed exports the codec had
                // in fact written faithfully.
                check(reopened == BackupPayloadCodec.canonical(payload)) {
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
            // Disclosures FK-reference instruments (RESTRICT):
            // wipe bulk tables before instruments, then restore
            // the backup's copies below (older backups carry
            // none, so theirs stay wiped — replaceable reference
            // data, re-syncable from Bulk downloads).
            db.bulkDao().wipeAllDisclosures()
            db.bulkDao().wipeAllRegistry()
            db.importDao().wipeAllCancelledLegs()
            db.importDao().wipeAllImportItems()
            db.ledgerEventDao().wipeAllEvents()
            db.importDao().wipeAllImports()
            db.priceDao().wipeAllPrices()
            db.requestLogDao().wipeAllRequestLog()
            // Feed bookkeeping belongs to the old ledger/device:
            // stale no-data days, gap cooldown, lookup rotation and
            // the consent-trap repair record must not suppress or
            // misdirect refreshes for the restored ledger (the
            // delete-data wipe clears it for the same reason).
            db.feedStateDao().wipeAllFeedState()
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
            if (payload.cancelledLegs.isNotEmpty()) {
                db.importDao().insertCancelledLegs(payload.cancelledLegs)
            }
            payload.prices.forEach { db.priceDao().upsert(it) }
            if (payload.disclosures.isNotEmpty()) {
                payload.disclosures.chunked(500).forEach {
                    db.bulkDao().insertDisclosures(it)
                }
            }
            if (payload.registry.isNotEmpty()) {
                payload.registry.chunked(500).forEach {
                    db.bulkDao().upsertRegistry(it)
                }
            }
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
        // flips in the same prefs edit as the display settings,
        // which also clears saved column mappings. The saved CAS
        // password belongs to the replaced ledger's owner, so it
        // is cleared too — never carried into the restored one.
        // A failure here is post-commit: the ledger HAS been
        // replaced, so report success with a warning, never
        // "nothing was changed".
        val warning = runCatching {
            taxOverrideStore?.replaceAll(payload.taxOverrides)
            preferences.applyRestored(
                amountsHidden = payload.settings.amountsHidden,
                hideAmountsOnOpen = payload.settings.hideAmountsOnOpen,
                scopeId = payload.settings.scopeId,
            )
            context?.let { CasPasswordStore(it).delete() }
        }.exceptionOrNull()?.let {
            "The backup was restored, but finishing touches " +
                "(display settings, tax overrides or clearing the " +
                "saved statement password) did not complete. " +
                "Check Privacy centre before importing again."
        }
        return RestoreResult(
            backupCounts = payload.counts,
            newEvents = payload.events.size,
            duplicateEvents = 0,
            postCommitWarning = warning,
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
            if (plan.cancelledLegsToInsert.isNotEmpty()) {
                db.importDao().insertCancelledLegs(plan.cancelledLegsToInsert)
            }
            plan.pricesToUpsert.forEach { db.priceDao().upsert(it) }
            if (plan.disclosuresToInsert.isNotEmpty()) {
                plan.disclosuresToInsert.chunked(500).forEach {
                    db.bulkDao().insertDisclosuresIgnore(it)
                }
            }
            if (plan.registryToInsert.isNotEmpty()) {
                plan.registryToInsert.chunked(500).forEach {
                    db.bulkDao().upsertRegistry(it)
                }
            }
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
                cancelledLegs = before.counts.cancelledLegs +
                    plan.cancelledLegsToInsert.size,
                disclosures = before.counts.disclosures +
                    plan.disclosuresToInsert.size,
                registry = before.counts.registry +
                    plan.registryToInsert.size,
            )
            check(after == expected && after.prices >= before.counts.prices) {
                "merge verification failed; nothing was changed"
            }
            plan
        }
        // Post-commit, as in replace: a failure here must not
        // report the merge as not having happened.
        val warning = runCatching {
            taxOverrideStore?.addMissing(plan.taxOverridesToSave)
            // First-run merge-restore must onboard too: without
            // this the restored ledger sat behind the first-run
            // screen on every restart. Merging into an onboarded
            // install is a no-op; merging while exploring sample
            // data exits sample mode.
            preferences.setOnboarded(onboarded = true, isSample = false)
        }.exceptionOrNull()?.let {
            "The backup was merged, but finishing touches (tax " +
                "overrides or first-run setup) did not complete."
        }
        return RestoreResult(
            backupCounts = payload.counts,
            newEvents = plan.newEvents,
            duplicateEvents = plan.duplicateEvents,
            postCommitWarning = warning,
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

    /**
     * Caller must hold a transaction for the DB rows. Prefs and
     * tax overrides are passed in when the caller captured them
     * before the transaction (see [snapshot]); internal
     * verification calls read them here, where only counts
     * matter and display prefs cannot affect the check.
     */
    private suspend fun snapshotLocked(
        capturedPrefs: AppPrefs? = null,
        capturedOverrides: List<TaxOverride>? = null,
    ): BackupPayload {
        val settings = db.settingsDao().get()
        val prefs = capturedPrefs ?: preferences.prefs.first()
        val people = db.personDao().getAllSnapshot()
        val taxOverrides = capturedOverrides
            ?: taxOverrideStore?.overrides?.first()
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
            // Canonical: benchmark placeholder identifiers are
            // stripped even if a legacy row still carries them,
            // so our own backup can never collide with a real
            // holding of the proxy fund on restore.
            instruments = BackupPayloadCodec.canonicalInstruments(
                db.instrumentDao().observeAllSnapshot(),
            ),
            events = db.ledgerEventDao().getAll(),
            prices = db.priceDao().getAllSnapshot(),
            imports = db.importDao().getAllSnapshot(),
            importItems = db.importDao().getAllItemsSnapshot(),
            cancelledLegs = db.importDao().getAllCancelledLegsSnapshot(),
            disclosures = db.bulkDao().getAllDisclosures(),
            registry = db.bulkDao().getAllRegistry(),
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
