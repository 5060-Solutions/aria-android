package com.solutions5060.aria.recording

import com.solutions5060.aria.security.AtRestCipher
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Encrypts call recordings at rest, in place: a recording keeps its name and
 * path, only its bytes change. The core writes a plain WAV; [seal] runs when
 * the recording is finished, and [sweep] seals anything left over (a recording
 * from before this existed, or one sealed while the key was out of reach).
 *
 * Crash safety: the sealed copy is written beside the original as
 * `<name>.enc-tmp`, flushed to disk, read back and checked against the
 * original's SHA-256, and only then renamed over it. At every instant the
 * plain file or a verified sealed one exists. A recording that cannot be
 * sealed stays plain and is tried again: losing a call to a keystore hiccup is
 * worse than a late seal.
 *
 * [cipher] is null while there is no usable key.
 */
class RecordingVault(
    private val dir: File,
    private val cipher: () -> AtRestCipher?,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private fun context(file: File) = "recording:${file.name}"

    fun isSealed(file: File): Boolean = try {
        FileInputStream(file).use { input ->
            val head = ByteArray(8)
            val n = input.read(head)
            n == 8 && AtRestCipher.isSealed(head)
        }
    } catch (_: Exception) {
        false
    }

    /**
     * Seals [file] in place. True when it is sealed afterwards (including
     * already), false when it was left as it was: no key, or a write failed.
     */
    @Synchronized
    fun seal(file: File): Boolean {
        if (!file.isFile) return false
        if (isSealed(file)) return true
        val c = cipher() ?: return false
        val tmp = File(file.parentFile, file.name + TMP_SUFFIX)
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileOutputStream(tmp).use { out ->
                DigestInputStream(FileInputStream(file), digest).use { input -> c.seal(input, out, context(file)) }
                out.fd.sync()
            }
            val original = digest.digest()
            val check = MessageDigest.getInstance("SHA-256")
            c.open(FileInputStream(tmp), context(file)).use { s ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    check.update(buf, 0, n)
                }
            }
            if (!MessageDigest.isEqual(original, check.digest())) {
                tmp.delete()
                return false
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    /**
     * Seals every plain recording that is not in [skip] (calls being
     * recorded now) and was last written more than [YOUNG_MS] ago, and removes
     * leftovers of an interrupted seal. Returns how many it sealed.
     */
    fun sweep(skip: Set<File>): Int {
        val files = dir.listFiles() ?: return 0
        val live = skip.map { it.absoluteFile }.toSet()
        var sealed = 0
        for (f in files) {
            val old = now() - f.lastModified() > YOUNG_MS
            when {
                f.name.endsWith(TMP_SUFFIX) -> if (old) f.delete()
                f.isFile && f.name.endsWith(".wav") && old && f.absoluteFile !in live &&
                    !isSealed(f) && seal(f) -> sealed++
            }
        }
        return sealed
    }

    /** The audio of [file] as plain bytes, whether it is sealed or not. [AtRestCipher.UnreadableException] when it cannot be opened. */
    fun open(file: File): InputStream {
        if (!isSealed(file)) return FileInputStream(file)
        val c = cipher() ?: throw AtRestCipher.UnreadableException("no key")
        return c.open(FileInputStream(file), context(file))
    }

    /** Writes the plain audio of [file] to [dest]: the one place plaintext is made, at the user's request. */
    fun exportTo(file: File, dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".part")
        try {
            open(file).use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    companion object {
        const val TMP_SUFFIX = ".enc-tmp"

        /** A file written to this recently may still be open in the core. */
        const val YOUNG_MS = 60_000L
    }
}
