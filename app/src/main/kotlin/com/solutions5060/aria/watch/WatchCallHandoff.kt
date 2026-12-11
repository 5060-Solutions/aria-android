package com.solutions5060.aria.watch

import com.solutions5060.aria.move.MoveDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How "Move to watch" went from the phone's side. */
enum class HandoffOutcome {
    /** The watch is moving the call to itself. */
    WATCH_PULLING,

    /** No watch could be asked: the phone moved the call itself. */
    NO_WATCH,

    /** The watch did not answer in time: the phone moved the call itself. */
    NO_ANSWER,

    /** The watch could not take it (not set up, or its move failed): the phone moved the call itself. */
    REFUSED,

    /** The watch has a call of its own: the call stays on the phone. */
    WATCH_BUSY,

    /** The watch said it was on it, then never said the PBX took the move: the phone stops saying "Moving to …". */
    NO_RESULT,
}

/**
 * "Move to watch": the phone asks its watch to take the call, and the watch moves the call to
 * itself with the PBX and answers it with no ring. If the watch cannot be reached, says nothing
 * within [ackTimeoutMillis], or reports that it could not, [fallback] moves the call from here
 * (as "Move to…" does), except to a busy watch, which would only ring. [follow] gets the PBX's
 * move id once the watch has one, so the call here ends as "Moved to <watch>". [giveUp] ends
 * "Moving to <watch>…" when no move follows. [results] carries the watch's answers
 * ([WatchPaths.CALL_TAKE_RESULT]). The request is stamped with [now], so a watch that gets it
 * after the phone stopped waiting leaves it alone.
 */
class WatchCallHandoff(
    private val link: WatchLink,
    private val results: Flow<WatchCallTakeResult>,
    private val fallback: suspend () -> Unit,
    private val follow: (moveId: String, callId: String?) -> Unit,
    private val giveUp: () -> Unit,
    private val ackTimeoutMillis: Long = ACK_TIMEOUT_MS,
    private val resultTimeoutMillis: Long = RESULT_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun moveToWatch(take: WatchCallTake): HandoffOutcome = coroutineScope {
        val inbox = Channel<WatchCallTakeResult>(Channel.UNLIMITED)
        // Listening before the message goes out, so an answer cannot be missed.
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { results.collect { inbox.send(it) } }
        try {
            val node = try {
                link.watchNode()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val sent = node != null && try {
                link.send(node.id, WatchPaths.CALL_TAKE, take.copy(sentAtMillis = now()).toBytes())
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!sent) {
                fallback()
                return@coroutineScope HandoffOutcome.NO_WATCH
            }
            val ack = withTimeoutOrNull(ackTimeoutMillis) { inbox.receive() }
            val ackMove = ack?.moveId
            when {
                ack == null -> {
                    fallback()
                    return@coroutineScope HandoffOutcome.NO_ANSWER
                }
                ack.isBusy -> {
                    giveUp()
                    return@coroutineScope HandoffOutcome.WATCH_BUSY
                }
                !ack.ok -> {
                    fallback()
                    return@coroutineScope HandoffOutcome.REFUSED
                }
                ackMove != null -> {
                    follow(ackMove, ack.callId)
                    return@coroutineScope HandoffOutcome.WATCH_PULLING
                }
            }
            // The watch is on it: its next answer says whether the PBX took the move.
            val result = withTimeoutOrNull(resultTimeoutMillis) { inbox.receive() }
            val moveId = result?.moveId
            when {
                result != null && result.ok && moveId != null -> {
                    follow(moveId, result.callId)
                    HandoffOutcome.WATCH_PULLING
                }
                // No move to follow: "Moving to <watch>…" would otherwise stay up for the call.
                result == null || result.ok -> {
                    giveUp()
                    HandoffOutcome.NO_RESULT
                }
                result.isBusy -> {
                    giveUp()
                    HandoffOutcome.WATCH_BUSY
                }
                else -> {
                    fallback()
                    HandoffOutcome.REFUSED
                }
            }
        } finally {
            listening.cancel()
        }
    }

    private val WatchCallTakeResult.isBusy get() = !ok && error == WatchCallTakeResult.BUSY

    companion object {
        /** The watch says it is on it within this, or the phone moves the call itself. */
        const val ACK_TIMEOUT_MS = WatchCallTake.ACK_WINDOW_MS

        /** How long the phone waits for the watch to say whether the PBX took its move. */
        const val RESULT_TIMEOUT_MS = 15_000L

        /**
         * The paired watch among the user's devices: the PBX labels the watch's registration
         * "Wear OS watch" (or by its user agent); matched by that, or by [watchName]. Null when
         * there is not exactly one.
         */
        fun watchTarget(devices: List<MoveDevice>, watchName: String?): MoveDevice? {
            val online = devices.filter { it.online }
            fun matches(d: MoveDevice, needle: String) =
                d.label.contains(needle, ignoreCase = true) || d.userAgent?.contains(needle, ignoreCase = true) == true
            val named = watchName?.takeIf { it.isNotBlank() }?.let { name -> online.filter { matches(it, name) } }.orEmpty()
            if (named.size == 1) return named.single()
            val watches = online.filter { matches(it, "watch") || matches(it, "wear") }
            return watches.singleOrNull()
        }
    }
}
