package com.solutions5060.aria.wear.voicemail

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log

/**
 * Streams one voicemail with [MediaPlayer] as media (the system routes it to the speaker or a
 * connected headset). The URL carries a grant token, so it is never logged.
 */
class WatchVoicemailPlayer(context: Context) {
    private var player: MediaPlayer? = null
    private var prepared = false

    /** Starts the message, or resumes it after [pause]. [onDone] runs when it ends or fails. */
    fun play(url: String, onDone: () -> Unit) {
        val existing = player
        if (existing != null && prepared) {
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
            it.start()
        }
        mp.setOnCompletionListener {
            stop()
            onDone()
        }
        mp.setOnErrorListener { _, what, _ ->
            Log.w(TAG, "Playback failed: $what")
            stop()
            onDone()
            true
        }
        try {
            mp.setDataSource(url)
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Playback could not start: ${e.javaClass.simpleName}")
            stop()
            onDone()
        }
    }

    fun pause() {
        val mp = player ?: return
        if (prepared && mp.isPlaying) mp.pause()
    }

    /** Stops and releases; safe to call at any time. */
    fun stop() {
        val mp = player ?: return
        player = null
        prepared = false
        try {
            mp.release()
        } catch (_: IllegalStateException) {
        }
    }

    private companion object {
        const val TAG = "WatchVoicemailPlayer"
    }
}
