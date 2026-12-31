package com.homefolio.app.data.chavannicopy

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Encrypted-backup reader against a test-side writer that mirrors
 * full_backup.py byte for byte (magic, header, verifier, chunked
 * AES-GCM records, tar payload). scrypt itself is pinned to the
 * RFC 7914 test vector, independent of both implementations.
 */
class ChavanniBackupDecryptTest {

    @Test
    fun `scrypt matches RFC 7914 vector`() {
        val derived = ChavanniBackupDecrypt.scrypt(
            passphrase = ByteArray(0),
            salt = ByteArray(0),
            n = 16, r = 1, p = 1, dkLen = 64,
        )
        assertEquals(
            "77d6576238657b203b19ca42c18a0497" +
                "f16b4844e3074ae8dfdffa3fede21442" +
                "fcd0069ded0948f8326a753a0fc81f17" +
                "e8d3e0fb2e0d3628cf35e20c38d18906",
            derived.joinToString("") { "%02x".format(it) },
        )
    }

    @Test
    fun `extracts only chavanni db from encrypted backup`() {
        val dbBytes = "SQLite format 3\u0000fake-db-bytes"
            .toByteArray(Charsets.US_ASCII)
        val backup = encryptBackup(
            passphrase = "correct horse battery",
            entries = listOf(
                "manifest.json" to """{"format":"chavanni-full-backup"}"""
                    .toByteArray(),
                "chavanni.db" to dbBytes,
                "master.key" to ByteArray(32) { 7 },
                "imports/cas.pdf" to "statement".toByteArray(),
            ),
        )
        val extracted = ChavanniBackupDecrypt.extractDatabase(
            backup.inputStream(),
            "correct horse battery".toCharArray(),
        )
        assertArrayEquals(dbBytes, extracted)
    }

    @Test
    fun `wrong passphrase and tampering refuse honestly`() {
        val backup = encryptBackup(
            passphrase = "correct horse battery",
            entries = listOf("chavanni.db" to ByteArray(100) { 1 }),
        )
        val wrong = assertThrows(ChavanniCopyException::class.java) {
            ChavanniBackupDecrypt.extractDatabase(
                backup.inputStream(), "wrong passphrase!!".toCharArray(),
            )
        }
        assertTrue(wrong.message!!.contains("Wrong passphrase"))

        val tampered = backup.copyOf()
        tampered[tampered.size - 20] =
            (tampered[tampered.size - 20].toInt() xor 1).toByte()
        assertThrows(ChavanniCopyException::class.java) {
            ChavanniBackupDecrypt.extractDatabase(
                tampered.inputStream(),
                "correct horse battery".toCharArray(),
            )
        }

        val truncated = backup.copyOf(backup.size - 40)
        assertThrows(ChavanniCopyException::class.java) {
            ChavanniBackupDecrypt.extractDatabase(
                truncated.inputStream(),
                "correct horse battery".toCharArray(),
            )
        }
    }

    @Test
    fun `oversize database entry refuses with the limit not oom`() {
        assertEquals(512L * 1024 * 1024, ChavanniBackupDecrypt.MAX_TAR_BYTES)
        assertEquals(256L * 1024 * 1024, ChavanniBackupDecrypt.MAX_DB_BYTES)
        // Header claims a >256 MB chavanni.db; no payload follows.
        val header = tarHeader(
            "chavanni.db",
            (ChavanniBackupDecrypt.MAX_DB_BYTES + 1).toInt(),
        )
        val error = assertThrows(ChavanniCopyException::class.java) {
            ChavanniBackupDecrypt.extractTarEntry(header, "chavanni.db")
        }
        assertTrue(error.message!!.contains("256 MB"), error.message)
    }

    @Test
    fun `plain database is not mistaken for encrypted backup`() {
        assertEquals(
            false,
            ChavanniBackupDecrypt.looksLikeEncryptedBackup(
                "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII),
            ),
        )
        assertTrue(
            ChavanniSourceReader.looksLikeSqlite(
                "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII),
            ),
        )
    }

    // -----------------------------------------------------------------
    // Test writer mirroring full_backup.py.
    // -----------------------------------------------------------------
    private fun encryptBackup(
        passphrase: String,
        entries: List<Pair<String, ByteArray>>,
    ): ByteArray {
        val tar = ByteArrayOutputStream()
        for ((name, content) in entries) {
            tar.write(tarHeader(name, content.size))
            tar.write(content)
            val padding = (512 - content.size % 512) % 512
            tar.write(ByteArray(padding))
        }
        tar.write(ByteArray(1024))

        val salt = ByteArray(16) { it.toByte() }
        val n = 1 shl 15
        val r = 8
        val p = 1
        val chunkSize = 64 * 1024
        val prefix = ByteArrayOutputStream().apply {
            write(ChavanniBackupDecrypt.MAGIC)
            write(salt)
            write(
                ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
                    .putInt(n).putInt(r).putInt(p).putInt(chunkSize)
                    .array(),
            )
        }.toByteArray()
        val key = ChavanniBackupDecrypt.scrypt(
            passphrase.toByteArray(Charsets.UTF_8), salt, n, r, p, 32,
        )
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val header = prefix + mac.doFinal(prefix)

        val out = ByteArrayOutputStream()
        out.write(header)
        val random = SecureRandom()
        var index = 0L
        val payload = tar.toByteArray()
        var offset = 0
        while (offset < payload.size) {
            val take = minOf(chunkSize, payload.size - offset)
            writeRecord(
                out, header, key, kind = 0, index = index++,
                plaintext = payload.copyOfRange(offset, offset + take),
                random = random,
            )
            offset += take
        }
        writeRecord(
            out, header, key, kind = 1, index = index,
            plaintext = ByteArray(0), random = random,
        )
        return out.toByteArray()
    }

    private fun writeRecord(
        out: ByteArrayOutputStream,
        header: ByteArray,
        key: ByteArray,
        kind: Int,
        index: Long,
        plaintext: ByteArray,
        random: SecureRandom,
    ) {
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val aad = header + ByteBuffer.allocate(9)
            .order(ByteOrder.BIG_ENDIAN)
            .put(kind.toByte()).putLong(index).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, nonce),
        )
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        out.write(
            ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
                .put(kind.toByte()).putLong(index)
                .putInt(ciphertext.size).array(),
        )
        out.write(nonce)
        out.write(ciphertext)
    }

    private fun tarHeader(name: String, size: Int): ByteArray {
        val header = ByteArray(512)
        fun put(offset: Int, text: String) {
            val bytes = text.toByteArray(Charsets.US_ASCII)
            System.arraycopy(bytes, 0, header, offset, bytes.size)
        }
        put(0, name)
        put(100, "0000600\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, size.toString(8).padStart(11, '0') + "\u0000")
        put(136, "00000000000\u0000")
        put(148, "        ")
        header[156] = '0'.code.toByte()
        put(257, "ustar\u0000")
        put(263, "00")
        var checksum = 0
        for (byte in header) checksum += byte.toInt() and 0xFF
        put(148, checksum.toString(8).padStart(6, '0') + "\u0000 ")
        return header
    }

}
