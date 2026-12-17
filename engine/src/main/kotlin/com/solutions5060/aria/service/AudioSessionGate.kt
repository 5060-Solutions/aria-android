package com.solutions5060.aria.service

/**
 * Decides when [AudioBridge] may open the microphone and speaker.
 *
 * The engine starts audio lazily, on its first media callback, and that can
 * come after the call was already hung up: an answer still in flight when the
 * user hangs up completes later and starts media. Without this gate the bridge
 * would reopen the microphone and voice-call mode for a call that is over, and
 * nothing would close them again.
 *
 * A session is opened with [open] when a call begins and closed with [close]
 * when it ends; once closed, audio stays off until the next [open].
 */
class AudioSessionGate {
    private var open = false
    private var started = false
    private var captureAllowed = false
    private var inputRate = 0
    private var outputRate = 0

    /** A call is beginning: audio may start on the next media callback. */
    @Synchronized
    fun open() {
        open = true
    }

    /** True exactly once per session, when audio should be started now. */
    @Synchronized
    fun tryStart(): Boolean {
        if (!open || started) return false
        started = true
        return true
    }

    /** Independent devices. A provisional packet can open only the output. */
    @Synchronized
    fun tryPlayback(sampleRate: Int): Boolean {
        if (!open || sampleRate <= 0 || outputRate == sampleRate) return false
        outputRate = sampleRate
        return true
    }

    @Synchronized
    fun setCaptureEnabled(enabled: Boolean): Boolean {
        captureAllowed = enabled && open
        if (captureAllowed || inputRate == 0) return false
        inputRate = 0
        return true
    }

    @Synchronized
    fun tryCapture(sampleRate: Int): Boolean {
        if (!open || !captureAllowed || sampleRate <= 0 || inputRate == sampleRate) return false
        inputRate = sampleRate
        return true
    }

    /** Ends the session. Returns whether audio had been started and needs stopping. */
    @Synchronized
    fun close(): Boolean {
        open = false
        captureAllowed = false
        inputRate = 0
        outputRate = 0
        val wasStarted = started
        started = false
        return wasStarted
    }
}
