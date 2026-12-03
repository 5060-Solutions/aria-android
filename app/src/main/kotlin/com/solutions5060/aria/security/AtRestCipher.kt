package com.solutions5060.aria.security

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated encryption for data kept on the phone (recordings, call
 * history), the same format as desktop's encryption at rest (aria #128).
 *
 * Layout: the 8-byte header `ARIAENC1`, a 7-byte random per-file prefix, then
 * the data in 64 KiB chunks, each sealed with AES-256-GCM. The nonce is the
 * prefix, a 4-byte chunk counter and a last-chunk flag byte; the
 * associated data is the header, the prefix and a caller-supplied context
 * (`recording:<file name>`, `store:<name>`). So a reordered chunk, a file cut
 * at a chunk boundary, or a file moved under another name all fail to open
 * instead of yielding wrong audio.
 *
 * Plain JVM (javax.crypto) so every rule is unit-tested; the key itself comes
 * from [AtRestKeys], which keeps it behind the Android keystore.
 */
class AtRestCipher(key: ByteArray) {

    /** The data cannot be opened: tampered, truncated, moved, sealed under another key, or not sealed at all. */
    class UnreadableException(message: String) : Exception(message)

    private val secretKey = run {
        require(key.size == KEY_SIZE) { "an at-rest key is $KEY_SIZE bytes" }
        SecretKeySpec(key.copyOf(), "AES")
    }
    private val random = SecureRandom()

    private fun cipher(mode: Int, prefix: ByteArray, counter: Int, last: Boolean): Cipher {
        val nonce = ByteBuffer.allocate(NONCE_SIZE).put(prefix).putInt(counter).put(if (last) 1 else 0).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, secretKey, GCMParameterSpec(TAG_SIZE * 8, nonce))
        }
    }

    private fun aad(prefix: ByteArray, context: String): ByteArray =
        MAGIC + prefix + context.toByteArray(Charsets.UTF_8)

    /** Seals everything [input] yields into [output]. Neither stream is closed. */
    fun seal(input: InputStream, output: OutputStream, context: String) {
        val prefix = ByteArray(PREFIX_SIZE).also(random::nextBytes)
        output.write(MAGIC)
        output.write(prefix)
        val aad = aad(prefix, context)
        var current = readChunk(input, CHUNK_SIZE)
        var counter = 0
        while (true) {
            // Peek ahead: the chunk before end of input carries the last flag.
            val next = if (current.size < CHUNK_SIZE) ByteArray(0) else readChunk(input, CHUNK_SIZE)
            val last = next.isEmpty()
            val c = cipher(Cipher.ENCRYPT_MODE, prefix, counter, last)
            c.updateAAD(aad)
            output.write(c.doFinal(current))
            if (last) return
            current = next
            counter++
        }
    }

    /**
     * A stream of the plaintext in [input], opened lazily chunk by chunk.
     * Throws [UnreadableException] from the first read that meets bad data.
     */
    fun open(input: InputStream, context: String): InputStream {
        val header = ByteArray(HEADER_SIZE)
        if (readFully(input, header) != HEADER_SIZE || !header.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            throw UnreadableException("not sealed data")
        }
        val prefix = header.copyOfRange(MAGIC.size, HEADER_SIZE)
        val aad = aad(prefix, context)
        return object : InputStream() {
            private var plain = ByteArray(0)
            private var pos = 0
            private var counter = 0
            private var done = false
            private var pending: ByteArray = readChunk(input, SEALED_CHUNK_SIZE)

            private fun fill(): Boolean {
                if (done) return false
                val chunk = pending
                if (chunk.size < TAG_SIZE) throw UnreadableException("truncated")
                // A short read means this is the last chunk; a full one is last only at end of input.
                val next = if (chunk.size < SEALED_CHUNK_SIZE) ByteArray(0) else readChunk(input, SEALED_CHUNK_SIZE)
                val last = next.isEmpty()
                try {
                    val c = cipher(Cipher.DECRYPT_MODE, prefix, counter, last)
                    c.updateAAD(aad)
                    plain = c.doFinal(chunk)
                } catch (e: GeneralSecurityException) {
                    throw UnreadableException("authentication failed")
                }
                pos = 0
                counter++
                pending = next
                done = last
                return true
            }

            override fun read(): Int {
                while (pos >= plain.size) {
                    if (!fill()) return -1
                }
                return plain[pos++].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos >= plain.size) {
                    if (!fill()) return -1
                }
                val n = minOf(len, plain.size - pos)
                System.arraycopy(plain, pos, b, off, n)
                pos += n
                return n
            }

            override fun close() = input.close()
        }
    }

    /** [text] sealed to a base64 string for a preferences value. */
    fun sealString(text: String, context: String): String {
        val out = java.io.ByteArrayOutputStream()
        seal(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)), out, context)
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    /** The text [sealString] sealed; [UnreadableException] when it cannot be opened. */
    fun openString(sealed: String, context: String): String {
        val raw = try {
            Base64.getDecoder().decode(sealed)
        } catch (_: IllegalArgumentException) {
            throw UnreadableException("not sealed data")
        }
        return String(open(ByteArrayInputStream(raw), context).use { it.readBytes() }, Charsets.UTF_8)
    }

    companion object {
        const val KEY_SIZE = 32
        const val CHUNK_SIZE = 64 * 1024
        const val TAG_SIZE = 16
        private const val PREFIX_SIZE = 7
        private const val NONCE_SIZE = 12
        private val MAGIC = "ARIAENC1".toByteArray(Charsets.US_ASCII)
        const val HEADER_SIZE = 8 + PREFIX_SIZE
        private const val SEALED_CHUNK_SIZE = CHUNK_SIZE + TAG_SIZE

        /** Whether [head] (at least the first 8 bytes of a file) starts sealed data. */
        fun isSealed(head: ByteArray): Boolean =
            head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)

        private fun readChunk(input: InputStream, size: Int): ByteArray {
            val buf = ByteArray(size)
            val n = readFully(input, buf)
            return if (n == size) buf else buf.copyOf(n)
        }

        private fun readFully(input: InputStream, buf: ByteArray): Int {
            var total = 0
            while (total < buf.size) {
                val n = input.read(buf, total, buf.size - total)
                if (n < 0) break
                total += n
            }
            return total
        }
    }
}
