package com.solutions5060.aria.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

class AtRestCipherTest {

    private val key = ByteArray(32) { it.toByte() }
    private val cipher = AtRestCipher(key)

    private fun bytes(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    private fun seal(plain: ByteArray, context: String = "recording:a.wav", c: AtRestCipher = cipher): ByteArray =
        ByteArrayOutputStream().also { c.seal(ByteArrayInputStream(plain), it, context) }.toByteArray()

    private fun open(sealed: ByteArray, context: String = "recording:a.wav", c: AtRestCipher = cipher): ByteArray =
        c.open(ByteArrayInputStream(sealed), context).use { it.readBytes() }

    @Test
    fun roundTripsAcrossChunkBoundaries() {
        val chunk = AtRestCipher.CHUNK_SIZE
        for (n in listOf(0, 1, 43, 44, chunk - 1, chunk, chunk + 1, 2 * chunk, 2 * chunk + 17, 5 * chunk + 3)) {
            val plain = bytes(n)
            assertArrayEquals("size $n", plain, open(seal(plain)))
        }
    }

    @Test
    fun sealedDataIsMarkedAndHidesThePlaintext() {
        val plain = "RIFF....WAVE-sensitive-audio-sensitive-audio".toByteArray()
        val sealed = seal(plain)
        assertTrue(AtRestCipher.isSealed(sealed))
        assertFalse(AtRestCipher.isSealed(plain))
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("sensitive"))
    }

    @Test
    fun theSamePlaintextSealsDifferentlyEachTime() {
        val plain = bytes(1000)
        assertFalse(seal(plain).contentEquals(seal(plain)))
    }

    @Test
    fun aFlippedBitIsDetected() {
        val sealed = seal(bytes(3000))
        sealed[sealed.size - 20] = (sealed[sealed.size - 20].toInt() xor 1).toByte()
        assertRejected { open(sealed) }
    }

    @Test
    fun aTruncatedFileIsDetected() {
        val chunk = AtRestCipher.CHUNK_SIZE
        val sealed = seal(bytes(3 * chunk + 5))
        assertRejected { open(sealed.copyOf(sealed.size - 1)) }
        // A cut exactly on a chunk boundary must not read as a complete file.
        val whole = AtRestCipher.HEADER_SIZE + 2 * (chunk + AtRestCipher.TAG_SIZE)
        assertRejected { open(sealed.copyOf(whole)) }
    }

    @Test
    fun reorderedChunksAreDetected() {
        val chunk = AtRestCipher.CHUNK_SIZE
        val sealed = seal(bytes(3 * chunk + 5))
        val size = chunk + AtRestCipher.TAG_SIZE
        val start = AtRestCipher.HEADER_SIZE
        val swapped = sealed.copyOf()
        System.arraycopy(sealed, start + size, swapped, start, size)
        System.arraycopy(sealed, start, swapped, start + size, size)
        assertRejected { open(swapped) }
    }

    @Test
    fun aWrongKeyOrContextIsRejected() {
        val sealed = seal(bytes(500))
        assertRejected { open(sealed, c = AtRestCipher(ByteArray(32) { 9 })) }
        // A file moved under another name does not open.
        assertRejected { open(sealed, context = "recording:b.wav") }
    }

    @Test
    fun aKeyOfTheWrongSizeIsRefused() {
        try {
            AtRestCipher(ByteArray(16))
            fail("expected a refusal")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun stringsRoundTrip() {
        val text = "{\"calls\":[\"+15551234567\"]}"
        val sealed = cipher.sealString(text, "store:history")
        assertFalse(sealed.contains("5551234567"))
        assertEquals(text, cipher.openString(sealed, "store:history"))
        assertRejected { cipher.openString(sealed, "store:other") }
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("expected the data to be rejected")
        } catch (_: AtRestCipher.UnreadableException) {
        }
    }
}
