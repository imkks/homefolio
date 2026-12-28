package com.homefolio.app.data.backup

import android.content.Context

/**
 * The pre-restore snapshot that makes a restore undoable — the
 * mobile analogue of Chavanni's pre-restore bundle
 * (`core/db/atomic_restore.py` saves the old state before installing
 * the new one; `core/db/restore.py` keeps a checked copy under
 * `backups/pre-restore/`).
 *
 * Before any replace/merge restore, the current ledger payload is
 * sealed into a [KeystoreBlob] in app-private, no-backup storage.
 * "Undo last restore" decrypts it and replace-restores it, then
 * clears it. Only the most recent restore is undoable; the next
 * restore overwrites the snapshot, and delete-all clears it.
 *
 * The snapshot is ledger data, so it never leaves the phone, is
 * never in a backup file, and is wiped after use. Plaintext exists
 * only as wiped byte arrays.
 */
class PreRestoreSnapshot(context: Context) {

    private val blob = KeystoreBlob(
        context,
        keyAlias = "homefolio_pre_restore_snapshot_v1",
        fileName = "pre_restore_snapshot_wrapped.bin",
    )

    fun exists(): Boolean = blob.exists()

    /** Seal [payload]. False instead of throwing: snapshot failure must not block a restore the user asked for — the caller reports undo as unavailable. */
    fun save(payload: BackupPayload): Boolean {
        val plaintext = BackupPayloadCodec.encode(payload)
        return try {
            blob.write(plaintext)
        } finally {
            plaintext.fill(0)
        }
    }

    /** Decoded snapshot, or null when absent/unreadable (blob self-deletes then). */
    fun load(): BackupPayload? {
        val plaintext = blob.read() ?: return null
        return try {
            BackupPayloadCodec.decode(plaintext)
        } catch (e: Exception) {
            clear()
            null
        } finally {
            plaintext.fill(0)
        }
    }

    fun clear() = blob.delete()

    companion object {
        /** Delete-all hook: the snapshot is ledger data and must not survive it. */
        fun clearAll(context: Context) = PreRestoreSnapshot(context).clear()
    }
}
