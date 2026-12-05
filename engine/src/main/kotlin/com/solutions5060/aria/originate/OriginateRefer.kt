package com.solutions5060.aria.originate

import com.solutions5060.aria.move.MoveDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.aria_mobile.MobileException

/** Ids already dialed, so a re-poll or a relaunch can never dial one twice. */
interface HandledOriginateIds {
    /** True the first time [id] is seen, and records it; false afterwards. */
    fun markIfNew(id: String): Boolean
}

class InMemoryHandledOriginateIds(
    private val limit: Int = 50,
    initial: List<String> = emptyList(),
    /** Called with the kept ids, oldest first, after each new one. */
    private val persist: (List<String>) -> Unit = {},
) : HandledOriginateIds {
    private val ids = LinkedHashSet(initial.takeLast(limit))

    @Synchronized
    override fun markIfNew(id: String): Boolean {
        if (!ids.add(id)) return false
        while (ids.size > limit) ids.remove(ids.first())
        persist(ids.toList())
        return true
    }
}

/** How the wait for the PBX's REFER ended. */
sealed interface ReferOutcome {
    /** Place an ordinary outgoing call to exactly [to]. */
    data class Dial(val to: String) : ReferOutcome

    /** No REFER came in time, or the call ended without one: dial nothing. */
    data object NotPlaced : ReferOutcome

    /** The REFER named another id or number than the ring did: dial nothing. */
    data object Mismatch : ReferOutcome

    /** This id was already dialed. */
    data object AlreadyHandled : ReferOutcome

    /** The target is an emergency number; those are only dialed by the user on this phone. */
    data object Refused : ReferOutcome
}

/**
 * After the user answers an originate ring, asks the core for the gateway's
 * `originate_refer` until it carries one, then says what to dial. The core owns
 * the status request (auth, routing, 401 handling) and checks the REFER against
 * the accepted offer's marker; this adds the app's own checks. It dials only on
 * that REFER, only when its id and number equal the ring's marker, never to an
 * emergency number, and at most once per id.
 *
 * The wait is bounded by an elapsed-time deadline ([timeoutMillis]), not a
 * count of polls, so slow or failing requests cannot stretch it.
 */
class OriginateReferWatcher(
    /**
     * One poll: the REFER the gateway reported, or null for not yet. Throws the core's
     * [MobileException]: InvalidState (never dial) and CallFailed (no REFER is coming) end the wait;
     * anything else is transient.
     */
    private val fetch: suspend () -> OriginatePush?,
    private val handled: HandledOriginateIds,
    private val pause: suspend (millis: Long) -> Unit,
    private val isEmergency: (String) -> Boolean = { false },
    private val pollMillis: Long = 500L,
    private val timeoutMillis: Long = 15_000L,
    /** Where the id is recorded: the write is a blocking disk commit, kept off the caller's (main) thread. */
    private val io: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) {
    suspend fun await(marker: OriginatePush): ReferOutcome =
        withTimeoutOrNull(timeoutMillis) { poll(marker) } ?: ReferOutcome.NotPlaced

    /**
     * As [await], for a ring whose offer marker may not be cached yet (the user answered first):
     * waits for [offer] to report one, within the same deadline, then requires it to equal [push].
     * A marker that never arrives dials nothing; one that disagrees is refused.
     */
    suspend fun await(push: OriginatePush, offer: suspend () -> OriginatePush?): ReferOutcome =
        withTimeoutOrNull(timeoutMillis) {
            var cached = offer()
            while (cached == null) {
                pause(pollMillis)
                cached = offer()
            }
            val marker = OriginateCall.agreedMarker(push, cached) ?: return@withTimeoutOrNull ReferOutcome.Mismatch
            poll(marker)
        } ?: ReferOutcome.NotPlaced

    private suspend fun poll(marker: OriginatePush): ReferOutcome {
        while (true) {
            val refer = try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (_: MobileException.InvalidState) {
                return ReferOutcome.Mismatch
            } catch (_: MobileException.CallFailed) {
                // The call ended and no REFER was reported: none is coming.
                return ReferOutcome.NotPlaced
            } catch (_: Exception) {
                null
            }
            if (refer != null) {
                if (refer.id != marker.id || refer.to != marker.to) return ReferOutcome.Mismatch
                if (isEmergency(refer.to)) return ReferOutcome.Refused
                // Awaited, so the id is durable before anything is dialed.
                val isNew = withContext(io) { handled.markIfNew(refer.id) }
                return if (isNew) ReferOutcome.Dial(refer.to) else ReferOutcome.AlreadyHandled
            }
            pause(pollMillis)
        }
    }
}

/** The wording shown to the user who asked another device to place the call. */
object OriginateHint {
    private val PHONE = Regex("iphone|ipad|android|\\bios\\b|mobile", RegexOption.IGNORE_CASE)

    /**
     * True while the call waits on a phone that needs a tap: a mobile device
     * (named so by its label or user agent) and a status that is still pending or ringing.
     */
    fun answerOnPhone(device: MoveDevice, status: OriginateStatus?): Boolean {
        val waiting = status == null || status == OriginateStatus.PENDING || status == OriginateStatus.RINGING
        return waiting && (PHONE.containsMatchIn(device.label) || PHONE.containsMatchIn(device.userAgent.orEmpty()))
    }
}

/** [HandledOriginateIds] kept in app-private preferences, so a relaunch cannot dial an id twice. */
class PrefsHandledOriginateIds(context: android.content.Context) : HandledOriginateIds {
    private val prefs = context.applicationContext.getSharedPreferences("originate_handled", android.content.Context.MODE_PRIVATE)
    private val inner = InMemoryHandledOriginateIds(
        initial = prefs.getString("ids", "").orEmpty().split('\n').filter { it.isNotEmpty() },
        persist = { prefs.edit().putString("ids", it.joinToString("\n")).commit() },
    )

    override fun markIfNew(id: String): Boolean = inner.markIfNew(id)
}
