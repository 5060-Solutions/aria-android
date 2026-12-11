package com.solutions5060.aria.wear.voicemail

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log

/**
 * Streams one voicemail with [MediaPlayer] as media (the system routes it to the speaker or a
 * connected headset). The URL carries a grant token, so it is never logged.
 */
class WatchVoicemailPlayer(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    private var player: MediaPlayer? = null
    private var prepared = false

    /**
     * Starts the message, or resumes it after [pause]. [onStarted] runs once audio is playing,
     * [onDone] when it ends, [onError] when it cannot play or fails midway.
     */
    fun play(url: String, onStarted: () -> Unit, onDone: () -> Unit, onError: () -> Unit) {
        val existing = player
        if (existing != null && prepared) {
            requestFocus()
            existing.start()
            return
        }
        stop()
        val mp = MediaPlayer()
        player = mp
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        mp.setOnPreparedListener {
            prepared = true
            requestFocus()
            it.start()
            onStarted()
        }
        mp.setOnCompletionListener {
            stop()
            onDone()
        }
        mp.setOnErrorListener { _, what, _ ->
            Log.w(TAG, "Playback failed: $what")
            stop()
            onError()
            true
        }
        try {
            mp.setDataSource(url)
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Playback could not start: ${e.javaClass.simpleName}")
            stop()
            onError()
        }
    }

    /** How far into the message playback is, in milliseconds; 0 when nothing is loaded. */
    fun positionMs(): Int = try {
        val mp = player
        if (mp != null && prepared) mp.currentPosition else 0
    } catch (_: IllegalStateException) {
        0
    }

    /** The audio's own length in milliseconds, or 0 when nothing is loaded. */
    fun durationMs(): Int = try {
        val mp = player
        if (mp != null && prepared) mp.duration.coerceAtLeast(0) else 0
    } catch (_: IllegalStateException) {
        0
    }

    fun pause() {
        val mp = player ?: return
        if (prepared && mp.isPlaying) mp.pause()
    }

    /** Stops and releases; safe to call at any time. */
    fun stop() {
        abandonFocus()
        val mp = player ?: return
        player = null
        prepared = false
        try {
            mp.release()
        } catch (_: IllegalStateException) {
        }
    }

    private fun requestFocus() {
        if (focus != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        audio.requestAudioFocus(request)
        focus = request
    }

    private fun abandonFocus() {
        val request = focus ?: return
        focus = null
        audio.abandonAudioFocusRequest(request)
    }

    private companion object {
        const val TAG = "WatchVoicemailPlayer"
    }
}
