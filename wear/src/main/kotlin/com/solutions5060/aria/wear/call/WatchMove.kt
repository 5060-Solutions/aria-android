package com.solutions5060.aria.wear.call

import android.content.Context
import com.solutions5060.aria.move.CallMovePolicy
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.move.MoveJson
import com.solutions5060.aria.move.MoveStatus
import com.solutions5060.aria.move.MoveWatcher
import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.WatchApi
import kotlinx.coroutines.CancellationException

/** How a "Move" from the watch ended. */
sealed interface MoveOutcome {
    data class Moved(val label: String) : MoveOutcome

    /** The move did not complete; [detail] is the PBX's reason when it gave one. */
    data class Failed(val detail: String?) : MoveOutcome

    /** 409: the PBX refused to move it right now (for example mid-transfer or already there). */
    data object NotMovable : MoveOutcome

    /** 422: the device is unknown or offline. */
    data object TargetUnavailable : MoveOutcome

    /** No server call matches this one. */
    data object NotFound : MoveOutcome
}

/** How a "Move here" (the watch pulling one of the user's calls to itself) began. */
sealed interface PullOutcome {
    /** The PBX took the request; its INVITE carries [moveId]. */
    data class Requested(val moveId: String, val callId: String, val callStartedAtMillis: Long?) : PullOutcome

    /** No call of the user's on another device matches. */
    data object NotFound : PullOutcome

    /** 409: the PBX refused to move it right now. */
    data object NotMovable : PullOutcome

    /** Anything else (no registration for the watch yet, network, another status). */
    data class Failed(val detail: String?) : PullOutcome
}

/**
 * Moves the watch's answered call to another of the user's devices over the
 * PBX's REST API, then follows the move until it is done. Polls only while a
 * move runs, bounded by [timeoutMillis] of pauses (no event socket on the watch).
 * Blocks on the network: call it off the main thread.
 */
class WatchMove(
    private val client: () -> PbxApiClient,
    private val auth: PbxAuth,
    private val sipInstance: () -> String?,
    private val ownRegistrationId: () -> String?,
    private val pause: suspend (Long) -> Unit,
    private val pollMillis: Long = MoveWatcher.POLL_MS,
    private val timeoutMillis: Long = MoveWatcher.TIMEOUT_MS,
) {
    /** The user's online devices other than this watch. */
    suspend fun targets(): List<MoveDevice> {
        val own = ownRegistrationId()
        val devices = MoveJson.devices(auth.withAuth { client().devices(it, sipInstance()) })
        return CallMovePolicy.targets(devices, own, own)
    }

    suspend fun move(localRemoteNumber: String, sipCallId: String?, target: MoveDevice): MoveOutcome = try {
        val own = ownRegistrationId()
        val calls = MoveJson.activeCalls(auth.withAuth { client().activeCalls(it) })
        val call = CallMovePolicy.ownCall(calls, own, setOfNotNull(sipCallId), localRemoteNumber)
        if (call == null) {
            MoveOutcome.NotFound
        } else {
            val moveId = MoveJson.moveId(auth.withAuth { client().moveCall(it, call.id, target.registrationId) })
            follow(moveId, target)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: PbxApiClient.HttpException) {
        when (e.code) {
            404 -> MoveOutcome.NotFound
            409 -> MoveOutcome.NotMovable
            422 -> MoveOutcome.TargetUnavailable
            else -> MoveOutcome.Failed(null)
        }
    } catch (_: Exception) {
        MoveOutcome.Failed(null)
    }

    /**
     * "Move here": asks the PBX to move the user's call with [remoteNumber] (or the call [callId])
     * from another device to this watch. Only asks: the INVITE that follows is answered by the
     * call manager when its move id matches.
     */
    suspend fun pullHere(remoteNumber: String, callId: String?): PullOutcome = try {
        val own = ownRegistrationId()
        if (own == null) {
            PullOutcome.Failed("no_registration")
        } else {
            val calls = MoveJson.activeCalls(auth.withAuth { client().activeCalls(it) })
            val call = calls.firstOrNull { callId != null && it.id == callId && it.deviceRegistrationId != own }
                ?: calls.firstOrNull { it.deviceRegistrationId != own && CallMovePolicy.sameNumber(remoteNumber, it.remoteNumber) }
            if (call == null) {
                PullOutcome.NotFound
            } else {
                val moveId = MoveJson.moveId(auth.withAuth { client().moveCall(it, call.id, own) })
                PullOutcome.Requested(moveId, call.id, call.startedAtMillis)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: PbxApiClient.HttpException) {
        when (e.code) {
            404 -> PullOutcome.NotFound
            409 -> PullOutcome.NotMovable
            else -> PullOutcome.Failed(null)
        }
    } catch (_: Exception) {
        PullOutcome.Failed(null)
    }

    private suspend fun follow(moveId: String, target: MoveDevice): MoveOutcome {
        var waited = 0L
        while (waited < timeoutMillis) {
            pause(pollMillis)
            waited += pollMillis
            val progress = try {
                MoveWatcher.parse(auth.withAuth { client().moveStatus(it, moveId) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed poll neither ends nor extends the wait.
                continue
            }
            when (progress.status) {
                MoveStatus.MOVED -> return MoveOutcome.Moved(target.label)
                MoveStatus.FAILED -> return MoveOutcome.Failed(progress.detail)
                MoveStatus.PENDING, MoveStatus.RINGING -> Unit
            }
        }
        return MoveOutcome.Failed(null)
    }
}

/**
 * This watch's own PBX registration id, found by its `+sip.instance` urn and
 * cached per urn; null when the PBX has none. Shared by the Talk on list and Move.
 */
object WatchOwnRegistration {
    @Volatile
    private var cache: Pair<String, String>? = null

    /** Blocks on the network. */
    fun resolve(context: Context): String? {
        val urn = GatewayDeviceIds.of(context).sipInstance() ?: return null
        cache?.takeIf { it.first == urn }?.let { return it.second }
        val auth = WatchApi.auth(context)
        val id = try {
            MoveJson.device(auth.withAuth { WatchApi.client(context).currentDevice(it, urn) })?.registrationId
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (id != null) cache = urn to id
        return id
    }
}
