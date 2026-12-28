package com.homefolio.app.data.backup

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One AES-256-GCM blob in `noBackupFilesDir`, keyed by an Android
 * Keystore key (StrongBox where available) — the same pattern as
 * the remembered CAS password (`CasPasswordStore`), generalised for
 * the two backup secrets that must survive process death:
 *
 * - the scheduled-backup password (Chavanni keeps its second-folder
 *   passphrase in its encrypted `secrets` table for the same reason:
 *   a scheduled run cannot ask), and
 * - the pre-restore snapshot that makes a restore undoable.
 *
 * The key requires no user authentication: a scheduled backup must
 * run while the phone is locked. That is the honest trade-off, and
 * the UI copy says so — anyone who can unlock the phone and open
 * Homefolio is already past the app lock; this blob adds no new
 * reader beyond the app itself. Plaintext exists only in memory and
 * is wiped by callers.
 */
internal class KeystoreBlob(
    context: Context,
    private val keyAlias: String,
    private val fileName: String,
) {
    private val appContext = context.applicationContext

    private val blobFile: File
        get() = File(appContext.noBackupFilesDir, fileName)

    fun exists(): Boolean =
        blobFile.isFile && blobFile.length() > GCM_IV_BYTES + GCM_TAG_BYTES

    /** Atomic-ish write (tmp + rename). False instead of throwing. */
    fun write(plaintext: ByteArray): Boolean = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val blob = cipher.iv + cipher.doFinal(plaintext)
        blobFile.parentFile?.mkdirs()
        val tmp = File(blobFile.parentFile, blobFile.name + ".tmp")
        try {
            tmp.writeBytes(blob)
            if (!tmp.renameTo(blobFile)) {
                blobFile.delete()
                tmp.renameTo(blobFile)
            } else {
                true
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Null when absent. A blob that no longer decrypts (key gone
     * after a lock-screen/OEM change, corruption) is deleted so the
     * app stops claiming the secret is saved.
     */
    fun read(): ByteArray? {
        if (!exists()) return null
        val loaded = runCatching {
            val blob = blobFile.readBytes()
            require(blob.size > GCM_IV_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                existingKey() ?: error("keystore key is gone"),
                GCMParameterSpec(GCM_TAG_BITS, blob.copyOfRange(0, GCM_IV_BYTES)),
            )
            cipher.doFinal(blob.copyOfRange(GCM_IV_BYTES, blob.size))
        }.getOrNull()
        if (loaded == null) runCatching { blobFile.delete() }
        return loaded
    }

    fun delete() {
        if (blobFile.exists()) blobFile.delete()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(keyAlias)) keyStore.deleteEntry(keyAlias)
        }
    }

    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        existingKey()?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateKey(strongBox = true)
            } catch (e: Exception) {
                // StrongBox unavailable/rejected: fall through.
            }
        }
        return generateKey(strongBox = false)
    }

    private fun generateKey(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .apply {
                if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    setIsStrongBoxBacked(true)
                }
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    }
}
