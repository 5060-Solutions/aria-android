package com.solutions5060.aria.call

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.util.Log
import uniffi.aria_mobile.CallDirection
import java.util.Locale

/** The ringback cadence played to the caller while the far end rings. */
enum class RingbackPattern {
    /** 440 + 480 Hz, 2 s on, 4 s off (North American Numbering Plan countries). */
    NORTH_AMERICA,

    /** 425 Hz, 1 s on, 4 s off (the CEPT tone most other countries use or resemble). */
    INTERNATIONAL,
}

/**
 * Pure decisions for the local ringback tone. The core reports `Ringing` for
 * an outgoing call and starts media only once it is answered, so the PBX
 * sends no early media: without a local tone the caller hears nothing while
 * the far end rings.
 */
object RingbackPolicy {

    /** Countries on the North American Numbering Plan, by ISO 3166 code. */
    private val NANP_COUNTRIES = setOf(
        "US", "CA", "PR", "VI", "GU", "AS", "MP", "UM",
        "AG", "AI", "BB", "BM", "BS", "DM", "DO", "GD", "JM", "KN", "KY",
        "LC", "MS", "SX", "TC", "TT", "VC", "VG",
    )

    /**
     * Ringback plays while any live outgoing call is ringing at the far end.
     * Never for a "Move here" pull: the PBX answers it at once, and the core
     * plays its own connecting tick and handoff chirp.
     */
    fun shouldPlay(liveCalls: List<CallUiState>): Boolean =
        liveCalls.any { it.direction == CallDirection.OUTBOUND && it.phase == CallPhase.RINGING && !it.pulling }

    /** The pattern for a country code (SIM, network or locale); North American when unknown. */
    fun patternFor(countryIso: String?): RingbackPattern {
        val country = countryIso?.trim()?.uppercase(Locale.ROOT)
        if (country.isNullOrEmpty()) return RingbackPattern.NORTH_AMERICA
        return if (country in NANP_COUNTRIES) RingbackPattern.NORTH_AMERICA else RingbackPattern.INTERNATIONAL
    }
}

/** Plays and stops the tone itself. */
interface RingbackOutput {
    /** Starts [pattern], looping until [stop]. False when the tone could not be started. */
    fun start(pattern: RingbackPattern): Boolean

    /** Stops the tone and frees what it held. Safe to call when nothing is playing. */
    fun stop()
}

/** Runs an action later on the caller's thread. */
fun interface RingbackScheduler {
    /** Runs [action] after [delayMs]; the returned function cancels it if it has not run. */
    fun schedule(delayMs: Long, action: () -> Unit): () -> Unit
}

/** Schedules on the main looper, where CallManager publishes call state. */
internal class MainLooperScheduler : RingbackScheduler {
    private val handler = Handler(Looper.getMainLooper())

    override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
        val runnable = Runnable(action)
        handler.postDelayed(runnable, delayMs)
        return { handler.removeCallbacks(runnable) }
    }
}

/**
 * Starts the tone [startDelayMs] after ringback becomes wanted and stops it
 * (or cancels the pending start) as soon as it no longer is, whatever the
 * call state updates in between. One start attempt per ringing period: a
 * tone that fails to start is not retried on every update.
 *
 * The delay is there because the core reports `Ringing` for an outgoing call
 * as soon as it is dialed, before the far end sends 180 or 183. A call that
 * fails at once (busy, not found, unreachable) must not ring first; a call
 * that really rings loses only the first moment of the tone.
 */
class RingbackController(
    private val output: RingbackOutput,
    private val scheduler: RingbackScheduler,
    private val startDelayMs: Long = START_DELAY_MS,
) {

    /** Ringback is wanted (an outgoing call is ringing). */
    var wanted = false
        private set

    /** The tone is playing. */
    var playing = false
        private set

    /** Cancels the delayed start, while one is pending. */
    private var pendingStart: (() -> Unit)? = null

    fun update(shouldPlay: Boolean, pattern: () -> RingbackPattern) {
        if (shouldPlay == wanted) return
        wanted = shouldPlay
        if (shouldPlay) {
            pendingStart = scheduler.schedule(startDelayMs) {
                pendingStart = null
                if (wanted) playing = output.start(pattern())
            }
        } else {
            pendingStart?.invoke()
            pendingStart = null
            if (playing) {
                playing = false
                output.stop()
            }
        }
    }

    companion object {
        /** How long after dialing the tone starts: longer than an instant failure takes to come back. */
        const val START_DELAY_MS = 1_500L
    }
}

/**
 * A [ToneGenerator] on the voice-call stream: in MODE_IN_COMMUNICATION it is
 * routed with the call's audio, so it follows the route Telecom (or the
 * no-Telecom speaker fallback) set on the communication device, earpiece,
 * speaker, Bluetooth or wired headset, and moves when that route changes.
 * Main thread only.
 */
internal class ToneGeneratorRingback(
    /** Runs just before the tone starts, to put the audio in the call's mode. */
    private val beforeStart: () -> Unit = {},
) : RingbackOutput {

    private var generator: ToneGenerator? = null

    override fun start(pattern: RingbackPattern): Boolean {
        stop()
        beforeStart()
        return try {
            val tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, VOLUME)
            val type = when (pattern) {
                RingbackPattern.NORTH_AMERICA -> ToneGenerator.TONE_CDMA_NETWORK_USA_RINGBACK
                RingbackPattern.INTERNATIONAL -> ToneGenerator.TONE_SUP_RINGTONE
            }
            // Both tones repeat until stopped.
            if (!tone.startTone(type)) {
                tone.release()
                Log.w(TAG, "Ringback tone did not start")
                return false
            }
            generator = tone
            true
        } catch (e: RuntimeException) {
            // ToneGenerator throws when the audio system cannot create it.
            Log.w(TAG, "Could not create the ringback tone: ${e.message}")
            false
        }
    }

    override fun stop() {
        val tone = generator ?: return
        generator = null
        try {
            tone.stopTone()
        } catch (_: RuntimeException) {}
        tone.release()
    }

    companion object {
        private const val TAG = "Ringback"

        /** Of [ToneGenerator.MAX_VOLUME], relative to the voice-call volume: clear on a speaker, not harsh at the ear. */
        private const val VOLUME = 70

        /** The device's country: the SIM's, then the network's, then the locale's. */
        fun countryIso(context: Context): String? {
            val telephony = context.getSystemService(TelephonyManager::class.java)
            return listOfNotNull(
                telephony?.simCountryIso,
                telephony?.networkCountryIso,
                Locale.getDefault().country,
            ).firstOrNull { it.isNotBlank() }
        }
    }
}
