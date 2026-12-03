package com.solutions5060.aria.recording

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.solutions5060.aria.security.AtRestCipher
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One finished (or in-progress) call recording on disk. */
data class Recording(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMillis: Long,
    /** From the WAV header; null when the header is missing or unreadable. */
    val durationSeconds: Int?,
)

/**
 * Call recordings under `filesDir/recordings`: app-private, excluded from
 * backup (data_extraction_rules excludes the whole file domain), shared only
 * when the user asks through a FileProvider grant.
 *
 * Plain JVM file handling around [dir] so it is unit-tested with a temp dir.
 */
class RecordingsRepository(val dir: File, val vault: RecordingVault? = null) {

    constructor(context: Context) : this(File(context.filesDir, DIR_NAME), vaultFor(context))

    companion object {
        const val DIR_NAME = "recordings"
        /** Decrypted copies made for sharing; matches the `<cache-path>` in res/xml/file_paths.xml. */
        const val EXPORT_DIR = "recording-exports"

        /** Removes decrypted copies made for sharing. */
        fun clearExports(context: Context) {
            File(context.cacheDir, EXPORT_DIR).deleteRecursively()
        }

        /** Matches the `<files-path>` in res/xml/file_paths.xml. */
        const val AUTHORITY_SUFFIX = ".recordings"

        /** The vault over the app's at-rest key, for a recordings directory in the app's files. */
        fun vaultFor(context: Context): RecordingVault {
            val keys = com.solutions5060.aria.security.AtRestKeys.get(context)
            return RecordingVault(File(context.filesDir, DIR_NAME), keys::cipherOrNull)
        }

        private val unsafe = Regex("[^A-Za-z0-9_+-]")

        /** A file name from the time and the remote party, with nothing but safe characters. */
        fun fileNameFor(remote: String, atMillis: Long): String {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(atMillis))
            val who = remote.removePrefix("sip:").substringBefore("@").replace(unsafe, "_").take(32)
                .ifEmpty { "call" }
            return "$stamp-$who.wav"
        }

        /**
         * Seconds of audio in a canonical PCM WAV: data size / byte rate.
         * Null for anything that is not a RIFF/WAVE file.
         */
        fun wavDurationSeconds(file: File): Int? = try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 44) return null
                val header = ByteArray(44)
                raf.readFully(header)
                durationFromHeader(header, raf.length() - 44)
            }
        } catch (_: Exception) {
            null
        }

        /** The same, from a decrypted [header] and the number of audio bytes after it in a sealed file. */
        fun durationFromHeader(header: ByteArray, bytesAfterHeader: Long): Int? {
            if (header.size < 44) return null
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE"
            ) return null
            val byteRate = le32(header, 28)
            if (byteRate <= 0) return null
            // The core rewrites the sizes when it finishes the file; an
            // unfinished one has 0 there, so fall back to the file size.
            val dataSize = le32(header, 40).takeIf { it > 0 } ?: bytesAfterHeader
            return (dataSize / byteRate).toInt()
        }

        private fun le32(b: ByteArray, at: Int): Long =
            (b[at].toLong() and 0xff) or
                ((b[at + 1].toLong() and 0xff) shl 8) or
                ((b[at + 2].toLong() and 0xff) shl 16) or
                ((b[at + 3].toLong() and 0xff) shl 24)
    }

    /** A new file for a call with [remote], creating the directory. The core writes it. */
    fun newRecordingFile(remote: String, atMillis: Long = System.currentTimeMillis()): File {
        dir.mkdirs()
        var file = File(dir, fileNameFor(remote, atMillis))
        var n = 1
        while (file.exists()) {
            file = File(dir, fileNameFor(remote, atMillis).removeSuffix(".wav") + "-$n.wav")
            n++
        }
        return file
    }

    /** Every recording, newest first. */
    fun list(): List<Recording> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".wav") } ?: emptyArray())
            .map {
                Recording(
                    file = it,
                    name = it.name,
                    sizeBytes = it.length(),
                    modifiedAtMillis = it.lastModified(),
                    durationSeconds = durationOf(it),
                )
            }
            .sortedByDescending { it.modifiedAtMillis }

    private fun durationOf(file: File): Int? {
        val v = vault ?: return wavDurationSeconds(file)
        if (!v.isSealed(file)) return wavDurationSeconds(file)
        return try {
            v.open(file).use { s ->
                val header = ByteArray(44)
                var n = 0
                while (n < 44) {
                    val r = s.read(header, n, 44 - n)
                    if (r < 0) return null
                    n += r
                }
                // Sealed size is the plain size plus 16 tag bytes per 64 KiB chunk.
                val chunks = (file.length() - AtRestCipher.HEADER_SIZE +
                    AtRestCipher.CHUNK_SIZE + AtRestCipher.TAG_SIZE - 1) /
                    (AtRestCipher.CHUNK_SIZE + AtRestCipher.TAG_SIZE)
                val plainSize = file.length() - AtRestCipher.HEADER_SIZE - chunks * AtRestCipher.TAG_SIZE
                durationFromHeader(header, plainSize - 44)
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Deletes every recording (sign-out). */
    fun deleteAll() {
        dir.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }

    /** Deletes [recording]; false if it was not one of ours or could not be removed. */
    fun delete(recording: Recording): Boolean = owns(recording.file) && recording.file.delete()

    /** Whether [file] lives directly in the recordings directory (no path tricks). */
    fun owns(file: File): Boolean =
        file.canonicalFile.parentFile == dir.canonicalFile

    /**
     * An `ACTION_SEND` chooser for [recording] with a read grant, or null if
     * it is not ours. A sealed recording is decrypted to a short-lived copy in
     * the cache for the share (the one place plaintext is made, at the user's
     * request); [clearExports] removes those copies.
     */
    fun shareIntent(context: Context, recording: Recording): Intent? {
        if (!owns(recording.file)) return null
        val shared = exportFor(context, recording) ?: return null
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, shared)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun exportFor(context: Context, recording: Recording): File? {
        val v = vault
        if (v == null || !v.isSealed(recording.file)) return recording.file
        val out = File(File(context.cacheDir, EXPORT_DIR), recording.name)
        return try {
            v.exportTo(recording.file, out)
            out
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Recording a call without the other party's consent is illegal in many
 * places. Before the first recording the app shows a notice and the user
 * confirms they will tell the other party; [CallManager.startRecording]
 * refuses until then.
 */
object RecordingConsent {
    private const val PREFS = "aria_prefs"
    private const val KEY = "recording_consent_acknowledged"

    fun isAcknowledged(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun acknowledge(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, true) }
    }
}
