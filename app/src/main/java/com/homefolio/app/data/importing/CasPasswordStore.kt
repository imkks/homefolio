package com.homefolio.app.data.importing

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Optional remembered CAS password, encrypted with an Android
 * Keystore AES-256-GCM key (StrongBox where available). Only the
 * ciphertext blob is stored, in `noBackupFilesDir` under a neutral
 * name. The plaintext exists only as a CharArray for one extraction
 * and is wiped by the caller. Deletable from the Privacy centre;
 * delete-all removes it too.
 */
class CasPasswordStore(context: Context) {

    private val appContext = context.applicationContext

    private val blobFile: File
        get() = File(appContext.noBackupFilesDir, BLOB_FILE_NAME)

    fun hasSavedPassword(): Boolean = blobFile.isFile

    fun save(password: CharArray) {
        val plain = String(password).toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val blob = cipher.iv + cipher.doFinal(plain)
            blobFile.parentFile?.mkdirs()
            val tmp = File(blobFile.parentFile, blobFile.name + ".tmp")
            tmp.writeBytes(blob)
            if (!tmp.renameTo(blobFile)) {
                tmp.delete()
                error("Could not save the statement password")
            }
        } finally {
            plain.fill(0)
        }
    }

    /** Null when nothing is saved or the blob cannot be decrypted. */
    fun load(): CharArray? {
        if (!blobFile.isFile) return null
        return runCatching {
            val blob = blobFile.readBytes()
            require(blob.size > GCM_IV_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                existingKey() ?: return null,
                GCMParameterSpec(GCM_TAG_BITS, blob.copyOfRange(0, GCM_IV_BYTES)),
            )
            val plain = cipher.doFinal(blob.copyOfRange(GCM_IV_BYTES, blob.size))
            try {
                String(plain, Charsets.UTF_8).toCharArray()
            } finally {
                plain.fill(0)
            }
        }.getOrNull()
    }

    fun delete() {
        if (blobFile.exists()) blobFile.delete()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        existingKey()?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateKey(strongBox = true)
            } catch (e: Exception) {
                // StrongBox unavailable or rejected by OEM keystore: fall
                // through to the regular hardware-backed keystore.
            }
        }
        return generateKey(strongBox = false)
    }

    private fun generateKey(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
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
        const val KEY_ALIAS = "homefolio_cas_password_v1"
        const val BLOB_FILE_NAME = "cas_password_wrapped.bin"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
