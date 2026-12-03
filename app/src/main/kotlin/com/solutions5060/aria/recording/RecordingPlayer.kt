package com.solutions5060.aria.recording

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.solutions5060.aria.security.AtRestCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** The audio format of a 16-bit PCM WAV, as the core writes it. */
data class WavFormat(val channels: Int, val sampleRate: Int) {
    companion object {
        /** From the 44-byte canonical header; null for anything that is not 16-bit PCM mono or stereo. */
        fun parse(header: ByteArray): WavFormat? {
            if (header.size < 44) return null
            if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" || String(header, 8, 4, Charsets.US_ASCII) != "WAVE") return null
            fun le16(at: Int) = (header[at].toInt() and 0xff) or ((header[at + 1].toInt() and 0xff) shl 8)
            fun le32(at: Int) = le16(at) or (le16(at + 2) shl 16)
            val pcm = le16(20) == 1
            val channels = le16(22)
            val rate = le32(24)
            val bits = le16(34)
            if (!pcm || bits != 16 || channels !in 1..2 || rate <= 0) return null
            return WavFormat(channels, rate)
        }
    }
}

/**
 * Plays a recording inside the app, decrypting it as it goes. A sealed
 * recording is never written back out as plain audio to be handed to another
 * app's player; the one place plaintext is made is [RecordingVault.exportTo],
 * when the user shares a recording.
 */
class RecordingPlayer(private val vault: RecordingVault) {

    enum class Failure { UNREADABLE, UNSUPPORTED }

    class PlaybackException(val failure: Failure) : Exception(failure.name)

    /**
     * Plays [file] to the end, or until the calling coroutine is canceled
     * (stop). Blocks on the audio output, so it runs on [Dispatchers.IO].
     */
    suspend fun play(file: File) = withContext(Dispatchers.IO) {
        val input = try {
            vault.open(file)
        } catch (_: AtRestCipher.UnreadableException) {
            throw PlaybackException(Failure.UNREADABLE)
        }
        input.use { stream ->
            val header = ByteArray(44)
            try {
                if (readFully(stream, header) < 44) throw PlaybackException(Failure.UNSUPPORTED)
            } catch (_: AtRestCipher.UnreadableException) {
                throw PlaybackException(Failure.UNREADABLE)
            }
            val format = WavFormat.parse(header) ?: throw PlaybackException(Failure.UNSUPPORTED)
            val channelMask = if (format.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuffer = AudioTrack.getMinBufferSize(format.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(format.sampleRate)
                        .setChannelMask(channelMask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuffer, 16 * 1024))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            try {
                track.play()
                val buf = ByteArray(8 * 1024)
                val context = currentCoroutineContext()
                while (true) {
                    context.ensureActive()
                    val n = try {
                        stream.read(buf)
                    } catch (_: AtRestCipher.UnreadableException) {
                        throw PlaybackException(Failure.UNREADABLE)
                    }
                    if (n < 0) break
                    var written = 0
                    while (written < n) {
                        context.ensureActive()
                        val w = track.write(buf, written, n - written)
                        if (w < 0) throw PlaybackException(Failure.UNSUPPORTED)
                        written += w
                    }
                }
                // Let the last buffered audio play out.
                track.stop()
            } catch (e: CancellationException) {
                track.pause()
                track.flush()
                throw e
            } finally {
                track.release()
            }
        }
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
