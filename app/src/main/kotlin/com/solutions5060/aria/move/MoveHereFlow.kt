package com.solutions5060.aria.move

import uniffi.aria_mobile.MobileException

/** How one `pull_call` attempt ended, as "Move here" needs to know it. */
sealed interface PullResult {
    /** The PBX answered the pull: the call is on this device now. */
    data object Connected : PullResult

    /**
     * Nothing to pull where the INVITE landed (SIP 404), or the pull could not
     * be sent at all (a malformed id, no engine yet). The call may be on the
     * other node of a cluster, which only the move API reaches.
     */
    data object NothingToPull : PullResult

    /** A transfer or another move of the call is under way (SIP 491): nothing changed. */
    data object Busy : PullResult

    /** The user hung the pull up before it connected: nothing to say. */
    data object Canceled : PullResult

    /** Refused or failed for any other reason. */
    data class Failed(val error: Throwable) : PullResult
}

/** Where "Move here" ended up. */
sealed interface MoveHereOutcome {
    /** Pulled: the call is up on this device. */
    data object Pulled : MoveHereOutcome

    /** The pull found nothing, so the move API was asked instead; its INVITE is on the way. */
    data object ApiMoveRequested : MoveHereOutcome

    /** Still busy after one retry: "The call is being moved or transferred. Try again in a moment." */
    data object Busy : MoveHereOutcome

    /** The user hung up the pull: nothing to tell. */
    data object Canceled : MoveHereOutcome

    /** It failed; tell the user [message]. */
    data class Failed(val message: MoveMessage) : MoveHereOutcome
}

/**
 * "Move here": pull the call first (`pull_call`, answered at once by the
 * PBX), and only when there is nothing to pull where the pull landed fall
 * back to the move API (`POST /me/calls/{id}/move` with this device's
 * registration), which reaches the cluster node that holds the call. A busy
 * call (another move or a transfer) is tried once more after [RETRY_MS].
 *
 * Pure: the pull, the API move and the wait are injected, so every branch is
 * unit-tested. It plays no sound of its own; the core plays the connecting
 * tick and the handoff chirp.
 */
class MoveHereFlow(
    private val pull: suspend () -> PullResult,
    /** Requests the API move; throws on a refusal (a [com.solutions5060.aria.service.PbxApiClient.HttpException]). */
    private val apiMove: suspend () -> Unit,
    private val sleep: suspend (Long) -> Unit,
    private val messageFor: (Throwable) -> MoveMessage = { MoveMessage.FAILED },
) {

    companion object {
        /** The wait before trying a busy pull again. */
        const val RETRY_MS = 1_000L

        /** How a `pull_call` exception reads for [MoveHereFlow]. */
        fun classify(error: Throwable): PullResult = when (error) {
            is MobileException.NothingToPull -> PullResult.NothingToPull
            is MobileException.PullBusy -> PullResult.Busy
            // Malformed id: nothing was sent, and the move API takes the id as it is.
            is MobileException.InvalidState -> PullResult.NothingToPull
            is MobileException.Cancelled -> PullResult.Canceled
            else -> PullResult.Failed(error)
        }
    }

    suspend fun run(): MoveHereOutcome {
        var result = pull()
        if (result == PullResult.Busy) {
            sleep(RETRY_MS)
            result = pull()
            if (result == PullResult.Busy) return MoveHereOutcome.Busy
        }
        return when (result) {
            PullResult.Connected -> MoveHereOutcome.Pulled
            PullResult.Canceled -> MoveHereOutcome.Canceled
            PullResult.NothingToPull -> try {
                apiMove()
                MoveHereOutcome.ApiMoveRequested
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                MoveHereOutcome.Failed(messageFor(e))
            }
            is PullResult.Failed -> MoveHereOutcome.Failed(MoveMessage.FAILED)
            PullResult.Busy -> MoveHereOutcome.Busy
        }
    }
}
