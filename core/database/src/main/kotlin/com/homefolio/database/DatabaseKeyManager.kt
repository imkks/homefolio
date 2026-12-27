package com.homefolio.database

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The wrapped database passphrase could not be recovered (Keystore key
 * invalidated, wrapped blob missing/corrupt, ...). This is a data-loss
 * situation in V1 — there is no server copy and no recovery key — so the
 * app must say so honestly and offer re-import from original statements.
 * It must NEVER silently generate a fresh key over an existing database:
 * that would orphan the encrypted ledger while looking like a fresh start.
 *
 * Messages here carry no PAN, amount, or key material, and callers must
 * not log the passphrase or wrapped blob.
 */
class DatabaseKeyUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * SQLCipher passphrase lifecycle (architecture §7):
 *
 * - On first run a random 32-byte passphrase is generated on-device. It is
 *   never derived from a PAN, DOB, PIN, or anything guessable, and it
 *   never leaves the phone.
 * - The passphrase is wrapped (AES-256-GCM) by a key that lives in the
 *   Android Keystore (hardware-backed / StrongBox where available) and
 *   cannot be exported. Only the wrapped blob is stored, in
 *   `noBackupFilesDir`, so Android cloud backup / device transfer cannot
 *   copy it even if `allowBackup` were ever flipped by mistake.
 * - The unwrapped passphrase exists only in memory. The caller zeroes its
 *   copy after handing one to the SQLCipher open-helper factory, which
 *   retains its own copy for the process lifetime (needed to reopen).
 *
 * Biometric binding is deliberately OFF by default
 * (`setUserAuthenticationRequired(false)`): app lock (core:privacy
 * AppLockPolicy, BiometricPrompt / device credential) gates the UI, while
 * background price refresh (WorkManager) still needs to write price
 * observations + request-log rows when nobody is present to authenticate.
 * Binding the wrap key to biometric auth would also raise the data-loss
 * risk (biometric enrolment changes can invalidate auth-bound keys).
 * A future "strict" mode may offer a biometric-bound wrap key as an
 * explicit opt-in with that trade-off disclosed, plus PIN fallback —
 * never a home-grown PIN hash as sole protection for the DB key.
 *
 * Key loss = data loss: if the Keystore key is invalidated (e.g. some
 * lock-screen resets), the encrypted database is unrecoverable. Onboarding
 * copy must say data lives only on this phone; recovery is re-import.
 * There is no backdoor/recovery key in V1.
 */
class DatabaseKeyManager(context: Context) {

    private val appContext = context.applicationContext

    /**
     * Wrapped-blob file. Neutral name, app-private, no-backup directory:
     * no PAN or account detail in any filename, ever.
     */
    private val wrappedKeyFile: File
        get() = File(appContext.noBackupFilesDir, WRAPPED_KEY_FILE_NAME)

    /**
     * Returns the database passphrase, generating and wrapping one on
     * genuine first run only.
     *
     * @param databaseFileExists whether the SQLCipher database file is
     *   already on disk. If it exists but the wrapped passphrase does not,
     *   this throws instead of minting a new key over existing data.
     * @throws DatabaseKeyUnavailableException if an existing passphrase
     *   cannot be unwrapped.
     */
    fun getOrCreatePassphrase(databaseFileExists: Boolean): ByteArray =
        // Process-wide lock: the UI holder and the WorkManager worker can
        // both open the database on a fresh install. Without serialising
        // check-then-mint, each could mint a different passphrase and the
        // last wrapped-blob rename would orphan the database the other
        // instance created (key mismatch on next launch = data loss).
        synchronized(PROCESS_LOCK) { getOrCreatePassphraseLocked(databaseFileExists) }

    private fun getOrCreatePassphraseLocked(databaseFileExists: Boolean): ByteArray {
        val wrapped = wrappedKeyFile
        when (passphraseDecision(wrapped.isFile, databaseFileExists)) {
            PassphraseDecision.UNWRAP_EXISTING -> return unwrap(wrapped.readBytes())
            PassphraseDecision.DISCARD_ORPHAN_AND_MINT -> Unit // handled below
            PassphraseDecision.REFUSE_MISSING_KEY -> throw DatabaseKeyUnavailableException(
                "Database exists but its wrapped key is missing; refusing to " +
                    "generate a new key over existing data.",
            )
            PassphraseDecision.MINT_FRESH -> Unit
        }
        if (wrapped.isFile && !databaseFileExists) {
            // Wrapped key but no database: a previous launch died before
            // creating/opening the DB, so no user data exists yet. Discard
            // the orphaned key and mint a fresh hex passphrase (below)
            // instead of reusing a possibly raw-byte passphrase.
            destroyKeyMaterial()
        }
        // Hex-encoded (64 ASCII chars), never raw random bytes: a raw
        // passphrase can contain 0x00 bytes, which native key handling
        // may treat as a C-string terminator.
        val raw = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        val passphrase = raw.joinToString("") { "%02x".format(it) }
            .toByteArray(Charsets.US_ASCII)
        raw.fill(0)
        try {
            writeAtomically(wrapped, wrap(passphrase))
        } catch (e: Exception) {
            passphrase.fill(0)
            throw DatabaseKeyUnavailableException("Could not create the database key.", e)
        }
        return passphrase
    }

    /** True once a wrapped passphrase has been stored (i.e. not first run). */
    fun hasWrappedPassphrase(): Boolean = wrappedKeyFile.isFile

    /**
     * Destroy the wrapped passphrase and its Keystore key. Only for the
     * user-confirmed delete-everything flow, after the database is closed
     * and its files deleted (see DatabaseFactory.deleteDatabaseAndKey).
     * Irreversible: any database file left behind becomes unreadable.
     */
    fun destroyKeyMaterial() {
        if (wrappedKeyFile.exists()) wrappedKeyFile.delete()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    // --- Wrap / unwrap --------------------------------------------------------
    // Blob format v1: 12-byte GCM IV || AES-GCM ciphertext (incl. auth tag).

    private fun wrap(passphrase: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrapKey())
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "unexpected GCM IV length" }
        return iv + cipher.doFinal(passphrase)
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        if (blob.size <= GCM_IV_BYTES) {
            throw DatabaseKeyUnavailableException("Wrapped database key is corrupt.")
        }
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                existingWrapKey()
                    ?: throw DatabaseKeyUnavailableException(
                        "Database key is missing from the Android Keystore.",
                    ),
                GCMParameterSpec(GCM_TAG_BITS, iv),
            )
            cipher.doFinal(ciphertext)
        } catch (e: DatabaseKeyUnavailableException) {
            throw e
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw DatabaseKeyUnavailableException(
                "Database key was invalidated by the Android Keystore.",
                e,
            )
        } catch (e: Exception) {
            // AEADBadTagException etc.: tampered/corrupt blob or wrong key.
            // Do not distinguish further in user-facing copy or logs.
            throw DatabaseKeyUnavailableException("Database key could not be unwrapped.", e)
        }
    }

    private fun existingWrapKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateWrapKey(): SecretKey {
        existingWrapKey()?.let { return it }
        // Prefer StrongBox (discrete secure element) where present; fall
        // back to the TEE-backed Keystore on devices without it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateWrapKey(strongBox = true)
            } catch (e: Exception) {
                // StrongBoxUnavailableException, plus OEM ProviderException /
                // GeneralSecurityException variants on devices without StrongBox.
                // Fall through to the regular hardware-backed keystore.
            }
        }
        return generateWrapKey(strongBox = false)
    }

    private fun generateWrapKey(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            // Not auth-bound: see class doc (background refresh + data-loss risk).
            .setUserAuthenticationRequired(false)
            .apply {
                if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    setIsStrongBoxBacked(true)
                }
            }
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(spec)
        return generator.generateKey()
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        // fsync before rename: a power loss after rename but before the
        // bytes reach storage would leave a zero-length/corrupt wrapped
        // key next to a real database — unrecoverable by design.
        java.io.FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw DatabaseKeyUnavailableException("Could not store the wrapped database key.")
        }
    }

    companion object {
        private val PROCESS_LOCK = Any()
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "homefolio_db_wrap_v1"
        private const val WRAPPED_KEY_FILE_NAME = "db_key_wrapped.bin"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PASSPHRASE_BYTES = 32
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

/** What [DatabaseKeyManager.getOrCreatePassphrase] must do for each on-disk state. */
internal enum class PassphraseDecision {
    UNWRAP_EXISTING,
    DISCARD_ORPHAN_AND_MINT,
    REFUSE_MISSING_KEY,
    MINT_FRESH,
}

internal fun passphraseDecision(
    wrappedKeyExists: Boolean,
    databaseFileExists: Boolean,
): PassphraseDecision = when {
    wrappedKeyExists && databaseFileExists -> PassphraseDecision.UNWRAP_EXISTING
    wrappedKeyExists && !databaseFileExists -> PassphraseDecision.DISCARD_ORPHAN_AND_MINT
    !wrappedKeyExists && databaseFileExists -> PassphraseDecision.REFUSE_MISSING_KEY
    else -> PassphraseDecision.MINT_FRESH
}
