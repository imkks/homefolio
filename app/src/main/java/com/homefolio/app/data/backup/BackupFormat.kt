package com.homefolio.app.data.backup

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup file format (`.hfbackup`), version 1.
 *
 * Layout — a fixed binary header followed by AES-256-GCM ciphertext
 * (the GCM tag is appended to the ciphertext by the cipher):
 *
 * ```
 * offset  size  field
 * 0       8     magic "HFOLIOBK"
 * 8       1     format version (1)
 * 9       1     KDF id (1 = PBKDF2-HMAC-SHA256)
 * 10      4     PBKDF2 iterations, big-endian unsigned
 * 14      1     salt length (32)
 * 15      32    random salt
 * 47      1     IV length (12)
 * 48      12    random IV
 * 60      …     AES-256-GCM ciphertext + 16-byte tag
 * ```
 *
 * The whole header is bound into the ciphertext as GCM additional
 * authenticated data, so tampering with the version, iteration count,
 * salt or IV fails authentication exactly like tampering with the
 * payload. A wrong password and a tampered file are therefore
 * indistinguishable — deliberately: the UI says so honestly instead of
 * pretending to know which happened.
 *
 * Key derivation is PBKDF2-HMAC-SHA256 (Argon2 is not a dependency of
 * this app, and adding a native KDF for one file format is not worth
 * the supply-chain surface). [DEFAULT_ITERATIONS] follows the OWASP
 * recommendation for PBKDF2-HMAC-SHA256; decryption refuses counts
 * below [MIN_ITERATIONS] (a downgraded header) and above
 * [MAX_ITERATIONS] (a crafted file must not hang the restore).
 *
 * Passwords are handled as [CharArray] and wiped by the caller; this
 * object never logs, stores or returns them. Plaintext exists only as
 * the byte arrays passed in/out — callers wipe them after use.
 */
object BackupFormat {

    const val FILE_EXTENSION = "hfbackup"
    const val MIME_TYPE = "application/octet-stream"

    const val FORMAT_VERSION = 1
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 210_000
    const val MAX_ITERATIONS = 5_000_000

    /** Refuse absurd files before allocating or deriving anything. */
    const val MAX_FILE_BYTES = 64 * 1024 * 1024

    private val MAGIC = "HFOLIOBK".toByteArray(Charsets.US_ASCII)
    private const val KDF_PBKDF2_SHA256: Byte = 1
    private const val SALT_BYTES = 32
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val HEADER_BYTES = 8 + 1 + 1 + 4 + 1 + SALT_BYTES + 1 + IV_BYTES

    /** Header fields, for display ("created with format v1") and tests. */
    data class Header(
        val version: Int,
        val iterations: Int,
    )

    /**
     * Encrypt [plaintext] under [password]. A fresh random salt and IV
     * are generated per call, so two exports of the same ledger never
     * produce the same file. Does not wipe [password] or [plaintext];
     * ownership stays with the caller.
     */
    fun encrypt(
        plaintext: ByteArray,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        require(password.isNotEmpty()) { "backup password must not be empty" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
            "iterations must be in $MIN_ITERATIONS..$MAX_ITERATIONS"
        }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = buildHeader(iterations, salt, iv)
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(plaintext)
    }

    /**
     * Decrypt a backup file. Throws [BackupException] with a
     * user-presentable, secret-free message for every failure mode:
     * not a backup, unsupported version, weak/absurd KDF parameters, or
     * authentication failure (wrong password or tampered file).
     */
    fun decrypt(fileBytes: ByteArray, password: CharArray): ByteArray {
        val parsed = parseHeader(fileBytes)
        val key = deriveKey(password, parsed.salt, parsed.header.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(GCM_TAG_BITS, parsed.iv),
        )
        cipher.updateAAD(fileBytes.copyOfRange(0, HEADER_BYTES))
        return try {
            cipher.doFinal(fileBytes.copyOfRange(HEADER_BYTES, fileBytes.size))
        } catch (e: AEADBadTagException) {
            throw BackupException.WrongPasswordOrTampered()
        }
    }

    /** Parse and validate only the header (no password needed). */
    fun readHeader(fileBytes: ByteArray): Header = parseHeader(fileBytes).header

    /** True when the bytes start with the backup magic (cheap sniff). */
    fun looksLikeBackup(fileBytes: ByteArray): Boolean =
        fileBytes.size >= MAGIC.size &&
            fileBytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    private class ParsedHeader(
        val header: Header,
        val salt: ByteArray,
        val iv: ByteArray,
    )

    private fun parseHeader(fileBytes: ByteArray): ParsedHeader {
        if (fileBytes.size > MAX_FILE_BYTES) {
            throw BackupException.InvalidFile("This file is too large to be a Homefolio backup.")
        }
        if (!looksLikeBackup(fileBytes) || fileBytes.size <= HEADER_BYTES) {
            throw BackupException.InvalidFile(
                "This is not a Homefolio backup file. Pick the .hfbackup file " +
                    "you saved from Homefolio.",
            )
        }
        val buffer = ByteBuffer.wrap(fileBytes).order(ByteOrder.BIG_ENDIAN)
        buffer.position(MAGIC.size)
        val version = buffer.get().toInt()
        if (version != FORMAT_VERSION) {
            throw BackupException.InvalidFile(
                "This backup was made by a newer version of Homefolio " +
                    "(format $version). Update Homefolio and try again.",
            )
        }
        val kdf = buffer.get()
        if (kdf != KDF_PBKDF2_SHA256) {
            throw BackupException.InvalidFile(
                "This backup uses a key method this version of Homefolio " +
                    "does not understand. Update Homefolio and try again.",
            )
        }
        val iterations = buffer.int
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw BackupException.InvalidFile(
                "This backup's password protection settings look wrong, " +
                    "so Homefolio will not open it.",
            )
        }
        val saltLength = buffer.get().toInt()
        if (saltLength != SALT_BYTES || buffer.remaining() < saltLength + 1) {
            throw BackupException.InvalidFile("This backup file is damaged.")
        }
        val salt = ByteArray(saltLength).also(buffer::get)
        val ivLength = buffer.get().toInt()
        if (ivLength != IV_BYTES || buffer.remaining() <= ivLength) {
            throw BackupException.InvalidFile("This backup file is damaged.")
        }
        val iv = ByteArray(ivLength).also(buffer::get)
        return ParsedHeader(Header(version, iterations), salt, iv)
    }

    private fun buildHeader(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAGIC)
        buffer.put(FORMAT_VERSION.toByte())
        buffer.put(KDF_PBKDF2_SHA256)
        buffer.putInt(iterations)
        buffer.put(salt.size.toByte())
        buffer.put(salt)
        buffer.put(iv.size.toByte())
        buffer.put(iv)
        return buffer.array()
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            try {
                // SecretKeySpec copies the key material; wipe our copy.
                return SecretKeySpec(encoded, "AES")
            } finally {
                encoded.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * Backup failures with messages safe to show verbatim: no passwords, no
 * file contents, no PANs, no stack-trace bait. Callers display
 * [message] and do not log the exception with user data attached.
 */
sealed class BackupException(message: String) : Exception(message) {

    /** Wrong password, or the file was changed after export. Indistinguishable by design. */
    class WrongPasswordOrTampered : BackupException(
        "That password did not open this backup. Either the password is " +
            "wrong, or the file was changed or damaged after it was saved. " +
            "Nothing on this phone was changed.",
    )

    /** Not a backup / unsupported / damaged header / invalid payload. */
    class InvalidFile(message: String) : BackupException(message)
}
