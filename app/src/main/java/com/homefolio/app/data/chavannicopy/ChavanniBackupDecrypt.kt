package com.homefolio.app.data.chavannicopy

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reader for Chavanni's encrypted full backup (`.chavanni-backup`),
 * transliterated from core/db/full_backup.py:
 *
 *   magic "CHAVANNI-ENC-V1\n"
 *   header: salt(16) | scrypt n,r,p,chunk_size (big-endian u32 x4)
 *           | verifier = HMAC-SHA256(key, magic+header-prefix)
 *   records: kind u8 (0 data, 1 end) | index u64be | length u32be
 *            | nonce(12) | AES-256-GCM ciphertext+tag
 *   AAD = full header + kind u8 + index u64be
 *   key = scrypt(passphrase, salt, n=2^15, r=8, p=1, 32 bytes)
 *   plaintext = tar(manifest.json, chavanni.db, installation_id,
 *                   [master.key], [config.toml], [imports/...])
 *
 * Only `chavanni.db` is extracted. The master key, config and raw
 * statements inside the backup are never written anywhere — the
 * copy needs the database and nothing else, and Homefolio must not
 * become a second home for Chavanni's secrets. The passphrase is
 * used to derive the key and then wiped by the caller; it is never
 * stored or logged.
 *
 * scrypt is implemented here (RFC 7914) because Android/JCE has no
 * scrypt provider and adding a crypto dependency for one KDF is
 * worse than 80 lines of well-specified arithmetic, tested against
 * the RFC test vectors. AES-GCM and HMAC-SHA256 are JCE.
 */
object ChavanniBackupDecrypt {

    val MAGIC: ByteArray = "CHAVANNI-ENC-V1\n".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val VERIFIER_BYTES = 32
    private const val HEADER_SIZE = 16 + 16 + 16 + VERIFIER_BYTES
    private const val RECORD_HEADER_SIZE = 1 + 8 + 4
    private const val NONCE_BYTES = 12
    private const val EXPECTED_N = 1 shl 15
    private const val EXPECTED_R = 8
    private const val EXPECTED_P = 1
    private const val EXPECTED_CHUNK = 64 * 1024
    // Phone-sane caps, refused honestly instead of OOM: the tar
    // is held in RAM while decrypting, so 512 MiB total /
    // 256 MiB database is already generous for a portfolio DB.
    internal const val MAX_TAR_BYTES = 512L * 1024 * 1024
    internal const val MAX_DB_BYTES = 256L * 1024 * 1024

    /** ByteArrayOutputStream exposing its buffer (no second copy). */
    private class TarBuffer : ByteArrayOutputStream() {
        fun buffer(): ByteArray = buf
        fun length(): Int = count
    }

    fun looksLikeEncryptedBackup(head: ByteArray): Boolean =
        head.size >= MAGIC.size &&
            MAGIC.indices.all { head[it] == MAGIC[it] }

    /**
     * Decrypt [input] with [passphrase] and return the contained
     * `chavanni.db` bytes. Throws [ChavanniCopyException] with a
     * plain-language reason on any mismatch — wrong passphrase,
     * truncation and tampering are indistinguishable from damage
     * beyond what full_backup.py itself distinguishes, and every
     * message says nothing was changed.
     */
    fun extractDatabase(input: InputStream, passphrase: CharArray): ByteArray {
        val header = readExact(input, HEADER_SIZE)
            ?: throw ChavanniCopyException(
                "That backup file is cut off before its header ends. " +
                    "Nothing was changed.",
            )
        if (!looksLikeEncryptedBackup(header)) {
            throw ChavanniCopyException(
                "That file is not a Chavanni encrypted backup. " +
                    "Nothing was changed.",
            )
        }
        val salt = header.copyOfRange(MAGIC.size, MAGIC.size + SALT_BYTES)
        // Salt sits first in the fixed header; n/r/p/chunk follow it.
        val params = ByteBuffer.wrap(
            header, MAGIC.size + SALT_BYTES, 16,
        ).order(ByteOrder.BIG_ENDIAN)
        val n = params.int
        val r = params.int
        val p = params.int
        val chunkSize = params.int
        if (n != EXPECTED_N || r != EXPECTED_R || p != EXPECTED_P ||
            chunkSize != EXPECTED_CHUNK
        ) {
            throw ChavanniCopyException(
                "That backup uses encryption settings this version " +
                    "does not support. Nothing was changed.",
            )
        }
        val key = scrypt(
            passphrase = String(passphrase).toByteArray(Charsets.UTF_8),
            salt = salt, n = n, r = r, p = p, dkLen = 32,
        )
        val verifier = header.copyOfRange(
            HEADER_SIZE - VERIFIER_BYTES, HEADER_SIZE,
        )
        val expectedVerifier = hmacSha256(
            key, header.copyOfRange(0, HEADER_SIZE - VERIFIER_BYTES),
        )
        if (!MessageDigest.isEqual(verifier, expectedVerifier)) {
            key.fill(0)
            throw ChavanniCopyException(
                "Wrong passphrase, or the backup file has been " +
                    "changed. Nothing was changed.",
            )
        }

        val tar = TarBuffer()
        var expectedIndex = 0L
        var ended = false
        try {
            while (true) {
                val recordHeader = readUpTo(input, RECORD_HEADER_SIZE)
                if (recordHeader.isEmpty()) break
                if (recordHeader.size < RECORD_HEADER_SIZE) {
                    throw damaged("cut off in the middle of a record")
                }
                val kind = recordHeader[0].toInt() and 0xFF
                val index = ByteBuffer.wrap(recordHeader, 1, 8)
                    .order(ByteOrder.BIG_ENDIAN).long
                val length = ByteBuffer.wrap(recordHeader, 9, 4)
                    .order(ByteOrder.BIG_ENDIAN).int
                if (index != expectedIndex) {
                    throw damaged("chunks are out of order or missing")
                }
                if (kind != 0 && kind != 1) {
                    throw damaged("an unknown chunk type was found")
                }
                val maxLength = if (kind == 0) chunkSize + 16 else 16
                if (length < 16 || length > maxLength) {
                    throw damaged("a chunk has an impossible length")
                }
                val nonce = readExact(input, NONCE_BYTES)
                    ?: throw damaged("cut off in the middle of a chunk")
                val ciphertext = readExact(input, length)
                    ?: throw damaged("cut off in the middle of a chunk")
                val aad = header + ByteBuffer.allocate(9)
                    .order(ByteOrder.BIG_ENDIAN)
                    .put(kind.toByte()).putLong(index).array()
                val plaintext = try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        SecretKeySpec(key, "AES"),
                        GCMParameterSpec(128, nonce),
                    )
                    cipher.updateAAD(aad)
                    cipher.doFinal(ciphertext)
                } catch (e: Exception) {
                    throw damaged("a chunk failed its authentication check")
                }
                if (kind == 1) {
                    if (plaintext.isNotEmpty()) {
                        throw damaged("the end marker is wrong")
                    }
                    ended = true
                    break
                }
                if (tar.size().toLong() + plaintext.size > MAX_TAR_BYTES) {
                    throw ChavanniCopyException(
                        "That backup expands past the " +
                            "${MAX_TAR_BYTES / (1024 * 1024)} MB " +
                            "size limit for copying on a phone. " +
                            "Nothing was changed.",
                    )
                }
                tar.write(plaintext)
                expectedIndex++
            }
        } finally {
            key.fill(0)
        }
        if (!ended) {
            throw damaged("cut off before its end marker")
        }
        if (input.read() != -1) {
            throw damaged("unexpected data after the end marker")
        }
        // No tar.toByteArray() second copy: read the entry
        // straight out of the decrypt buffer.
        return extractTarEntry(
            tar.buffer(), "chavanni.db", tar.length(),
        )
            ?: throw ChavanniCopyException(
                "That backup does not contain a Chavanni database. " +
                    "Nothing was changed.",
            )
    }

    private fun damaged(what: String): ChavanniCopyException =
        ChavanniCopyException(
            "That backup file is damaged: $what. Nothing was changed.",
        )

    private fun readExact(input: InputStream, count: Int): ByteArray? {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) return null
            offset += read
        }
        return buffer
    }

    private fun readUpTo(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) break
            offset += read
        }
        return buffer.copyOf(offset)
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * Minimal ustar reader: walks 512-byte headers, returns the
     * named entry's bytes, skips everything else without writing it.
     * Handles the prefix field and GNU longname ('L') entries that
     * Python's tarfile can emit for long import paths.
     */
    internal fun extractTarEntry(
        tar: ByteArray,
        wanted: String,
        tarLength: Int = tar.size,
    ): ByteArray? {
        var offset = 0
        var longName: String? = null
        while (offset + 512 <= tarLength) {
            val header = tar.copyOfRange(offset, offset + 512)
            if (header.all { it == 0.toByte() }) break
            val name = longName ?: tarString(header, 0, 100)
            val prefix = tarString(header, 345, 155)
            val fullName = if (prefix.isNotEmpty() && longName == null) {
                "$prefix/$name"
            } else {
                name
            }
            val size = tarOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()
            val dataStart = offset + 512
            // Size cap first: an oversize database gets the honest
            // limit refusal, not a generic "damaged" (and we never
            // allocate for it).
            if (fullName == wanted && size > MAX_DB_BYTES) {
                throw ChavanniCopyException(
                    "The database inside that backup is larger " +
                        "than the ${MAX_DB_BYTES / (1024 * 1024)} MB " +
                        "limit for copying on a phone. Nothing " +
                        "was changed.",
                )
            }
            if (size < 0 || dataStart + size > tarLength) {
                throw damaged("the contents list is unreadable")
            }
            when {
                typeFlag == 'L' -> {
                    longName = String(
                        tar, dataStart, size.toInt(), Charsets.UTF_8,
                    ).trimEnd('\u0000')
                }
                fullName == wanted && (typeFlag == '0' || typeFlag == '\u0000') -> {
                    return tar.copyOfRange(dataStart, dataStart + size.toInt())
                }
                else -> longName = null
            }
            if (typeFlag != 'L') longName = null
            val blocks = (size + 511) / 512
            offset = dataStart + (blocks * 512).toInt()
        }
        return null
    }

    private fun tarString(
        header: ByteArray,
        offset: Int,
        length: Int,
    ): String {
        val end = (offset until offset + length)
            .firstOrNull { header[it] == 0.toByte() } ?: (offset + length)
        return String(header, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun tarOctal(header: ByteArray, offset: Int, length: Int): Long {
        // Base-256 encoding sets the high bit of the first byte.
        if (header[offset].toInt() and 0x80 != 0) {
            var value = (header[offset].toInt() and 0x7F).toLong()
            for (i in offset + 1 until offset + length) {
                value = (value shl 8) or (header[i].toLong() and 0xFF)
            }
            return value
        }
        val text = String(header, offset, length, Charsets.US_ASCII)
            .trim('\u0000', ' ')
        if (text.isEmpty()) return 0
        return text.toLongOrNull(8) ?: -1
    }

    // -----------------------------------------------------------------
    // scrypt (RFC 7914): PBKDF2-HMAC-SHA256 + ROMix/Salsa20-8.
    // -----------------------------------------------------------------
    internal fun scrypt(
        passphrase: ByteArray,
        salt: ByteArray,
        n: Int,
        r: Int,
        p: Int,
        dkLen: Int,
    ): ByteArray {
        val blockSize = 128 * r
        val derived = pbkdf2Sha256(passphrase, salt, 1, p * blockSize)
        val block = IntArray(blockSize / 4)
        val xy = IntArray(blockSize / 4)
        val v = IntArray(n * blockSize / 4)
        for (i in 0 until p) {
            bytesToInts(derived, i * blockSize, block)
            roMix(block, v, xy, n, r)
            intsToBytes(block, derived, i * blockSize)
        }
        return pbkdf2Sha256(passphrase, derived, 1, dkLen)
    }

    private fun pbkdf2Sha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        dkLen: Int,
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // SecretKeySpec rejects an empty key, but scrypt must
        // accept an empty passphrase (RFC 7914 vector; a Chavanni
        // backup could have one). HMAC zero-pads the key to the
        // block size, so a single zero byte is exactly the empty
        // key, not an approximation.
        mac.init(
            SecretKeySpec(
                if (password.isEmpty()) byteArrayOf(0) else password,
                "HmacSHA256",
            ),
        )
        val out = ByteArray(dkLen)
        var offset = 0
        var blockIndex = 1
        while (offset < dkLen) {
            mac.update(salt)
            mac.update(
                byteArrayOf(
                    (blockIndex ushr 24).toByte(),
                    (blockIndex ushr 16).toByte(),
                    (blockIndex ushr 8).toByte(),
                    blockIndex.toByte(),
                ),
            )
            var u = mac.doFinal()
            val t = u.copyOf()
            repeat(iterations - 1) {
                u = mac.doFinal(u)
                for (i in t.indices) {
                    t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                }
            }
            val take = minOf(t.size, dkLen - offset)
            System.arraycopy(t, 0, out, offset, take)
            offset += take
            blockIndex++
        }
        return out
    }

    private fun roMix(
        block: IntArray,
        v: IntArray,
        xy: IntArray,
        n: Int,
        r: Int,
    ) {
        val blockInts = 32 * r
        for (i in 0 until n) {
            System.arraycopy(block, 0, v, i * blockInts, blockInts)
            blockMix(block, xy, r)
        }
        for (i in 0 until n) {
            val j = (integerify(block, r) and (n - 1).toLong()).toInt()
            for (k in 0 until blockInts) {
                block[k] = block[k] xor v[j * blockInts + k]
            }
            blockMix(block, xy, r)
        }
    }

    private fun integerify(block: IntArray, r: Int): Long {
        val offset = (2 * r - 1) * 16
        return (block[offset].toLong() and 0xFFFFFFFFL) or
            ((block[offset + 1].toLong() and 0xFFFFFFFFL) shl 32)
    }

    private fun blockMix(block: IntArray, xy: IntArray, r: Int) {
        val x = IntArray(16)
        System.arraycopy(block, (2 * r - 1) * 16, x, 0, 16)
        for (i in 0 until 2 * r) {
            for (k in 0 until 16) x[k] = x[k] xor block[i * 16 + k]
            salsa208(x)
            System.arraycopy(x, 0, xy, i * 16, 16)
        }
        for (i in 0 until r) {
            System.arraycopy(xy, (2 * i) * 16, block, i * 16, 16)
            System.arraycopy(
                xy, (2 * i + 1) * 16, block, (r + i) * 16, 16,
            )
        }
    }

    private fun salsa208(b: IntArray) {
        val x = b.copyOf()
        fun rot(v: Int, c: Int): Int = (v shl c) or (v ushr (32 - c))
        repeat(4) {
            // Column rounds.
            x[4] = x[4] xor rot(x[0] + x[12], 7)
            x[8] = x[8] xor rot(x[4] + x[0], 9)
            x[12] = x[12] xor rot(x[8] + x[4], 13)
            x[0] = x[0] xor rot(x[12] + x[8], 18)
            x[9] = x[9] xor rot(x[5] + x[1], 7)
            x[13] = x[13] xor rot(x[9] + x[5], 9)
            x[1] = x[1] xor rot(x[13] + x[9], 13)
            x[5] = x[5] xor rot(x[1] + x[13], 18)
            x[14] = x[14] xor rot(x[10] + x[6], 7)
            x[2] = x[2] xor rot(x[14] + x[10], 9)
            x[6] = x[6] xor rot(x[2] + x[14], 13)
            x[10] = x[10] xor rot(x[6] + x[2], 18)
            x[3] = x[3] xor rot(x[15] + x[11], 7)
            x[7] = x[7] xor rot(x[3] + x[15], 9)
            x[11] = x[11] xor rot(x[7] + x[3], 13)
            x[15] = x[15] xor rot(x[11] + x[7], 18)
            // Row rounds.
            x[1] = x[1] xor rot(x[0] + x[3], 7)
            x[2] = x[2] xor rot(x[1] + x[0], 9)
            x[3] = x[3] xor rot(x[2] + x[1], 13)
            x[0] = x[0] xor rot(x[3] + x[2], 18)
            x[6] = x[6] xor rot(x[5] + x[4], 7)
            x[7] = x[7] xor rot(x[6] + x[5], 9)
            x[4] = x[4] xor rot(x[7] + x[6], 13)
            x[5] = x[5] xor rot(x[4] + x[7], 18)
            x[11] = x[11] xor rot(x[10] + x[9], 7)
            x[8] = x[8] xor rot(x[11] + x[10], 9)
            x[9] = x[9] xor rot(x[8] + x[11], 13)
            x[10] = x[10] xor rot(x[9] + x[8], 18)
            x[12] = x[12] xor rot(x[15] + x[14], 7)
            x[13] = x[13] xor rot(x[12] + x[15], 9)
            x[14] = x[14] xor rot(x[13] + x[12], 13)
            x[15] = x[15] xor rot(x[14] + x[13], 18)
        }
        for (i in 0 until 16) b[i] += x[i]
    }

    private fun bytesToInts(
        bytes: ByteArray,
        offset: Int,
        ints: IntArray,
    ) {
        for (i in ints.indices) {
            val o = offset + i * 4
            ints[i] = (bytes[o].toInt() and 0xFF) or
                ((bytes[o + 1].toInt() and 0xFF) shl 8) or
                ((bytes[o + 2].toInt() and 0xFF) shl 16) or
                ((bytes[o + 3].toInt() and 0xFF) shl 24)
        }
    }

    private fun intsToBytes(
        ints: IntArray,
        bytes: ByteArray,
        offset: Int,
    ) {
        for (i in ints.indices) {
            val o = offset + i * 4
            bytes[o] = ints[i].toByte()
            bytes[o + 1] = (ints[i] ushr 8).toByte()
            bytes[o + 2] = (ints[i] ushr 16).toByte()
            bytes[o + 3] = (ints[i] ushr 24).toByte()
        }
    }
}
