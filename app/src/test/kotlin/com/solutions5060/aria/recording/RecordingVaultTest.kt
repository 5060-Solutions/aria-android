package com.solutions5060.aria.recording

import com.solutions5060.aria.security.AtRestCipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RecordingVaultTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val cipher = AtRestCipher(ByteArray(32) { 7 })
    private var clock = 1_000_000L
    private var cipherAvailable = true

    private fun dir() = File(tmp.root, "recordings").also { it.mkdirs() }
    private fun vault(d: File = dir()) = RecordingVault(d, { if (cipherAvailable) cipher else null }, { clock })

    private fun wav(file: File, seconds: Int = 2, rate: Int = 8000): ByteArray {
        val data = ByteArray(seconds * rate * 2) { (it % 251).toByte() }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + data.size)
        h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray()); h.putInt(16)
        h.putShort(1); h.putShort(1); h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(data.size)
        return (h.array() + data).also { file.writeBytes(it) }
    }

    @Test
    fun sealingReplacesTheFileWithEncryptedBytesAndKeepsTheName() {
        val d = dir()
        val f = File(d, "20260101-120000-1001.wav")
        val plain = wav(f)
        assertTrue(vault(d).seal(f))
        assertTrue(f.exists())
        assertTrue(vault(d).isSealed(f))
        assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).startsWith("RIFF"))
        assertArrayEquals(plain, vault(d).open(f).use { it.readBytes() })
        assertEquals(listOf(f.name), d.list()!!.toList())
    }

    @Test
    fun sealingIsIdempotent() {
        val d = dir()
        val f = File(d, "a.wav")
        val plain = wav(f)
        assertTrue(vault(d).seal(f))
        val once = f.readBytes()
        assertTrue(vault(d).seal(f))
        assertArrayEquals(once, f.readBytes())
        assertArrayEquals(plain, vault(d).open(f).use { it.readBytes() })
    }

    @Test
    fun withoutAKeyTheFileStaysPlainAndIsRetriedLater() {
        val d = dir()
        val f = File(d, "a.wav")
        val plain = wav(f)
        cipherAvailable = false
        assertFalse(vault(d).seal(f))
        assertArrayEquals(plain, f.readBytes())
        cipherAvailable = true
        assertEquals(0, vault(d).sweep(setOf()))
        clock += 120_000
        f.setLastModified(clock - 90_000)
        assertEquals(1, vault(d).sweep(setOf()))
        assertTrue(vault(d).isSealed(f))
    }

    @Test
    fun theSweepSkipsYoungFilesAndFilesStillBeingRecorded() {
        val d = dir()
        val young = File(d, "young.wav").also { wav(it); it.setLastModified(clock - 5_000) }
        val live = File(d, "live.wav").also { wav(it); it.setLastModified(clock - 600_000) }
        val old = File(d, "old.wav").also { wav(it); it.setLastModified(clock - 600_000) }
        assertEquals(1, vault(d).sweep(setOf(live)))
        assertFalse(vault(d).isSealed(young))
        assertFalse(vault(d).isSealed(live))
        assertTrue(vault(d).isSealed(old))
    }

    @Test
    fun theSweepRemovesStaleLeftoversOfAnInterruptedSeal() {
        val d = dir()
        val stale = File(d, "a.wav.enc-tmp").also { it.writeBytes(ByteArray(10)); it.setLastModified(clock - 600_000) }
        val fresh = File(d, "b.wav.enc-tmp").also { it.writeBytes(ByteArray(10)); it.setLastModified(clock - 1_000) }
        vault(d).sweep(setOf())
        assertFalse(stale.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun aSealedFileMovedUnderAnotherNameDoesNotOpen() {
        val d = dir()
        val f = File(d, "a.wav").also { wav(it) }
        vault(d).seal(f)
        val moved = File(d, "b.wav")
        f.renameTo(moved)
        try {
            vault(d).open(moved).use { it.readBytes() }
            org.junit.Assert.fail("expected the file to be refused")
        } catch (_: AtRestCipher.UnreadableException) {
        }
    }

    @Test
    fun openingAPlainFileReadsItAsIs() {
        val d = dir()
        val f = File(d, "a.wav")
        val plain = wav(f)
        assertArrayEquals(plain, vault(d).open(f).use { it.readBytes() })
    }

    @Test
    fun exportWritesPlaintextToTheGivenFile() {
        val d = dir()
        val f = File(d, "a.wav")
        val plain = wav(f)
        vault(d).seal(f)
        val out = File(tmp.root, "export/a.wav")
        vault(d).exportTo(f, out)
        assertArrayEquals(plain, out.readBytes())
    }

    @Test
    fun aSealedFileStillReportsItsDuration() {
        val d = dir()
        val f = File(d, "a.wav").also { wav(it, seconds = 5) }
        vault(d).seal(f)
        assertEquals(5, RecordingsRepository(d, vault(d)).list().single().durationSeconds)
        // No key: the entry still lists, without a duration.
        cipherAvailable = false
        assertNull(RecordingsRepository(d, vault(d)).list().single().durationSeconds)
    }
}
