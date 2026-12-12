package com.solutions5060.aria.move

import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.proximity.ContextResult
import com.solutions5060.aria.proximity.HandoffNotifier
import com.solutions5060.aria.proximity.HandoffPrefs
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.DiagLog
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/**
 * Moving a call between the user's devices (call-move contract). Holds what
 * the banner shows, this device's PBX registration, the move this device
 * asked for (so its INVITE is answered with no ring), and what is needed to
 * say "Moved to <device>" when the leg here ends.
 *
 * Network work runs in [AppScope]; the state is exposed as flows.
 */
object CallMoveCoordinator {

    private const val TAG = "CallMove"
    const val POLL_MS = 15_000L

    /** How long "Moving to…" outlasts a confirmed move, in case the leg here is not hung up. */
    private const val MOVING_GRACE_MS = 10_000L

    private lateinit var appContext: Context

    private val _calls = MutableStateFlow<List<ActiveCall>>(emptyList())

    /** Every active call the PBX reports, this device's own included. */
    val calls: StateFlow<List<ActiveCall>> = _calls.asStateFlow()

    private val _banner = MutableStateFlow<List<ActiveCall>>(emptyList())

    /** The calls on other devices, for the banner. */
    val banner: StateFlow<List<ActiveCall>> = _banner.asStateFlow()

    private val _suggested = MutableStateFlow<ActiveCall?>(null)

    /** The call the PBX suggested continuing here ([MoveEvent.HandoffSuggested]). */
    val suggested: StateFlow<ActiveCall?> = _suggested.asStateFlow()

    private val _notices = Channel<MoveNotice>(Channel.BUFFERED)

    /** Things to tell the user (a refused or failed move), each delivered once, so a repeat still shows. */
    val notices: Flow<MoveNotice> = _notices.receiveAsFlow()

    private val _movingTo = MutableStateFlow<MovingTo?>(null)

    /**
     * The device this phone's own call is being sent to, from the tap until
     * that call ends or goes from the screen (or the move fails): the call
     * screen shows "Moving to <device>…" for it, for that call only.
     */
    val movingTo: StateFlow<MovingTo?> = _movingTo.asStateFlow()

    /** The call with [remoteUri] is gone from this phone: a move that was sending it elsewhere is over. */
    fun onLocalCallRemoved(remoteUri: String) {
        _movingTo.update { if (it?.appliesTo(remoteUri) == true) null else it }
    }

    private val _movingHere = MutableStateFlow<String?>(null)

    /**
     * The PBX's id of the call "Move here" is bringing to this phone, from the
     * tap until the call is up here or the move fails: the banner shows
     * "Moving call here…" for it and no other "Move here" can start meanwhile.
     */
    val movingHere: StateFlow<String?> = _movingHere.asStateFlow()

    /** Tell the user [notice]; [moveHere]: it ends "Move here" (another move's failure leaves its progress alone). */
    private fun tell(notice: MoveNotice, moveHere: Boolean = false) {
        _movingTo.value = null
        if (moveHere) _movingHere.value = null
        _notices.trySend(notice)
    }

    private val session = MoveSession(
        scope = AppScope.scope,
        fetch = { id ->
            withContext(Dispatchers.IO) {
                val auth = StoredPbxAuth(appContext)
                MoveWatcher.parse(auth.withAuth { PbxApiClient(auth.apiUrl()).moveStatus(it, id) })
            }
        },
        notify = {
            DiagLog.log("call", "move failed")
            // A failed API move that "Move here" fell back to ends its progress too.
            tell(it, moveHere = _movingHere.value != null && pendingMoveHereFailed())
        },
        onConfirmedLabel = { number, label -> CallManager.markMovedForNumber(number, label) },
        // A confirmed move keeps "Moving to…" up until the leg here ends; a failed one has told already.
        onSettled = {
            _movingTo.value?.let { moving ->
                AppScope.scope.launch {
                    delay(MOVING_GRACE_MS)
                    // Only this move's state: a later one is not ours to clear.
                    _movingTo.compareAndSet(moving, null)
                }
            }
            refresh()
        },
    )

    /** Whether the move that just failed is the API move "Move here" fell back to (this device was its target). */
    private fun pendingMoveHereFailed(): Boolean = session.pending.get()?.callId.let { it == null || it == _movingHere.value }

    private val _devices = MutableStateFlow<List<MoveDevice>>(emptyList())
    val devices: StateFlow<List<MoveDevice>> = _devices.asStateFlow()

    private val pending get() = session.pending
    private val dismissed = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** This device's registration id and the `+sip.instance` urn it was read for, as one value. */
    private data class OwnRegistration(val urn: String, val id: String)

    @Volatile
    private var ownRegistrationCache: OwnRegistration? = null

    /**
     * This device's registration id, if known for the urn it registers with
     * now: a new gateway id (failover) means a new registration, so the old id
     * is never compared against.
     */
    private val ownRegistrationId: String?
        get() {
            val cached = ownRegistrationCache ?: return null
            val urn = runCatching { sipInstance(appContext) }.getOrNull()
            return cached.id.takeIf { cached.urn == urn }
        }

    private var deviceNames = mapOf<String, String>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** The user closed the banner for [callId]. */
    fun dismiss(callId: String) {
        dismissed.add(callId)
        recompute()
    }

    // ── Reading the PBX ────────────────────────────────────────────────

    /** Fetch the active calls (on resume, every [POLL_MS], and on an event). */
    fun refresh() {
        if (!::appContext.isInitialized) return
        AppScope.scope.launch {
            try {
                val auth = StoredPbxAuth(appContext)
                val json = auth.withAuth { PbxApiClient(auth.apiUrl()).activeCalls(it) }
                _calls.value = MoveJson.activeCalls(json)
                awaitedSuggestion?.let { id -> _calls.value.firstOrNull { it.id == id }?.let(::showSuggestion) }
                recompute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 404 on a PBX that does not have the feature yet: no banner, no noise.
                Log.i(TAG, "Active calls not read: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Apply one WebSocket event. */
    fun onEvent(event: MoveEvent) {
        when (event) {
            is MoveEvent.CallActiveElsewhere -> {
                _calls.update { list -> list.filterNot { it.id == event.call.id } + event.call }
                recompute()
            }
            is MoveEvent.CallEnded -> {
                _calls.update { list -> list.filterNot { it.id == event.callId } }
                if (_suggested.value?.id == event.callId) _suggested.value = null
                _movingHere.compareAndSet(event.callId, null)
                // The call ended (possibly before the "moved" event): nothing is moving any more.
                _movingTo.update { if (it?.callId == event.callId) null else it }
                dismissed.remove(event.callId)
                session.onCallEnded(event.callId)
                recompute()
            }
            is MoveEvent.CallMoveFailed -> session.onFailedEvent(event.moveId, event.detail)
            is MoveEvent.CallMoved -> {
                val held = session.heldLabel(event.callId)
                session.onMovedEvent(event.callId)
                // This device's leg was the one given up: remember where it went.
                if (event.fromRegistrationId.isNotEmpty() && event.fromRegistrationId == ownRegistrationId) {
                    val label = deviceNames[event.toRegistrationId] ?: held
                    if (label != null) CallManager.markMoved(event.callId, label) else refreshDevices()
                }
                refresh()
            }
            is MoveEvent.HandoffSuggested -> onSuggested(event)
        }
    }

    /** The call a suggestion named that is not in the list yet: shown once the list has it. */
    @Volatile
    private var awaitedSuggestion: String? = null

    /**
     * Only a suggestion to move to this device is shown ("Move here"); one
     * naming another device is that device's to show.
     */
    private fun onSuggested(event: MoveEvent.HandoffSuggested) {
        AppScope.scope.launch {
            val own = ownRegistrationId ?: resolveOwnRegistration() ?: return@launch
            if (event.toRegistrationId != own || !HandoffPrefs.load(appContext).enabled) return@launch
            val call = _calls.value.firstOrNull { it.id == event.callId }
            if (call != null) {
                showSuggestion(call)
            } else {
                awaitedSuggestion = event.callId
                refresh()
            }
        }
    }

    private fun showSuggestion(call: ActiveCall) {
        awaitedSuggestion = null
        _suggested.value = call
        recompute()
        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            HandoffNotifier.show(appContext, call)
        }
    }

    /** The answer to a context report: a move this device started must be answered without ringing. */
    fun onContextResult(result: ContextResult) {
        if (result.action == "moved" && result.callId != null && result.moveId != null) {
            val call = _calls.value.firstOrNull { it.id == result.callId }
            session.begin(
                PendingMove(result.moveId, result.callId, call?.startedAtMillis, System.currentTimeMillis(), call?.remoteNumber),
                asPending = true,
            )
            DiagLog.log("call", "move started by a left_network report")
        }
    }

    fun clearSuggestion() {
        _suggested.value = null
    }

    private fun recompute() {
        val local = CallManager.calls.value
        _banner.value = CallMovePolicy.bannerCalls(
            calls = _calls.value,
            ownRegistrationId = ownRegistrationId,
            ownSipCallIds = emptySet(),
            localRemoteNumbers = local.filter { it.phase != com.solutions5060.aria.call.CallPhase.ENDED }
                .map { it.remoteUri }.toSet(),
            dismissedIds = dismissed.toSet(),
        )
    }

    private fun refreshDevices() {
        AppScope.scope.launch {
            runCatching { loadDevices() }
        }
    }

    private fun loadDevices(): List<MoveDevice> {
        val auth = StoredPbxAuth(appContext)
        val list = MoveJson.devices(auth.withAuth { PbxApiClient(auth.apiUrl()).devices(it, sipInstance(appContext)) })
        deviceNames = list.associate { it.registrationId to it.label }
        _devices.value = list
        return list
    }

    /**
     * The PBX's record of this app's own call to [localRemoteUri] for Hold for
     * me, as last read (no network): matched by number, so with two calls on
     * this phone the right one is picked, or none.
     */
    fun holdCallFor(localRemoteUri: String): ActiveCall? =
        CallMovePolicy.holdCall(_calls.value, ownRegistrationId, localRemoteUri)

    /**
     * Read this device's registration and the active calls now, and wait for
     * them (Hold for me reads them just before it starts). Failures leave the
     * last list as it was.
     */
    suspend fun refreshNow() {
        if (!::appContext.isInitialized) return
        withContext(Dispatchers.IO) {
            try {
                resolveOwnRegistration()
                val auth = StoredPbxAuth(appContext)
                _calls.value = MoveJson.activeCalls(auth.withAuth { PbxApiClient(auth.apiUrl()).activeCalls(it) })
                recompute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "Active calls not read: ${e.javaClass.simpleName}")
            }
        }
    }

    /** The label of the device named [registrationId], if devices were read. */
    fun deviceLabel(registrationId: String): String? = deviceNames[registrationId]

    // ── Moving here ────────────────────────────────────────────────────

    /** True while a move this device asked for is waiting for its INVITE. */
    fun hasPending(nowMillis: Long = System.currentTimeMillis()): Boolean =
        pending.get()?.let { nowMillis - it.requestedAtMillis <= CallMovePolicy.PENDING_TTL_MS } == true

    /** The move to match an INVITE against; it stays until [claim]ed or expired. */
    fun pendingMove(): PendingMove? = pending.get()

    /** Consume the pending move once its INVITE has been answered. */
    fun claim(moveId: String) {
        // The API move "Move here" fell back to has landed.
        if (pending.get()?.moveId.equals(moveId, ignoreCase = true)) _movingHere.value = null
        session.claim(moveId)
    }

    /** A move that failed or timed out a moment ago: its INVITE, if it still comes, is refused. */
    fun recentlyFailed(moveId: String?): Boolean = session.recentlyFailed(moveId)

    /**
     * Whether an incoming call from [remoteUri] may wait, silent, for its
     * offer: only the far party of the call being moved. Any other call rings.
     */
    fun mayWaitForMove(remoteUri: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val p = pending.get() ?: return false
        return nowMillis - p.requestedAtMillis <= CallMovePolicy.PENDING_TTL_MS &&
            p.remoteNumber?.let { CallMovePolicy.sameNumber(remoteUri, it) } == true
    }

    /** The label of the device a non-matching move comes from, as best the banner knows. */
    fun movingFromLabel(remoteUri: String): String? =
        _calls.value.firstOrNull { CallMovePolicy.sameNumber(remoteUri, it.remoteNumber) }?.deviceLabel

    /**
     * "Move here": pull the call (`pull_call`, answered at once), and if the
     * PBX the pull reached has nothing to pull, ask the move API instead:
     * find this device, POST the move, keep the move id, and the PBX's INVITE
     * arrives like any call and [CallManager] answers it. "Moving call here…"
     * shows from the tap until the call is here or the move failed.
     */
    fun moveHere(call: ActiveCall) {
        // One at a time: the buttons are disabled meanwhile, and a second tap is ignored.
        if (!_movingHere.compareAndSet(null, call.id)) return
        AppScope.scope.launch {
            val outcome = try {
                MoveHereFlow(
                    pull = { CallManager.pullCall(call) },
                    apiMove = { requestMoveHere(call) },
                    sleep = { delay(it) },
                    messageFor = ::messageFor,
                ).run()
            } catch (e: CancellationException) {
                _movingHere.compareAndSet(call.id, null)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Move here failed: ${e.javaClass.simpleName}")
                MoveHereOutcome.Failed(MoveMessage.FAILED)
            }
            DiagLog.log("call", "move here: ${outcome.javaClass.simpleName.lowercase()}")
            when (outcome) {
                MoveHereOutcome.Pulled -> {
                    _suggested.value = null
                    _movingHere.compareAndSet(call.id, null)
                    refresh()
                }
                MoveHereOutcome.ApiMoveRequested -> {
                    _suggested.value = null
                    // Cleared when its INVITE is answered or the move fails; never left up for good.
                    delay(CallMovePolicy.PENDING_TTL_MS)
                    _movingHere.compareAndSet(call.id, null)
                }
                MoveHereOutcome.Canceled -> _movingHere.compareAndSet(call.id, null)
                MoveHereOutcome.Busy -> tell(MoveNotice(MoveMessage.BUSY), moveHere = true)
                is MoveHereOutcome.Failed -> tell(MoveNotice(outcome.message), moveHere = true)
            }
        }
    }

    /** The move API's "Move here" (the fallback for a pull that found nothing): POST the move to this device. */
    private fun requestMoveHere(call: ActiveCall) {
        val auth = StoredPbxAuth(appContext)
        val own = ownRegistration(auth)
        val json = try {
            auth.withAuth { PbxApiClient(auth.apiUrl()).moveCall(it, call.id, own) }
        } catch (e: Exception) {
            Log.w(TAG, "Move here failed: ${e.javaClass.simpleName}")
            throw e
        }
        val moveId = MoveJson.moveId(json)
        session.begin(
            PendingMove(moveId, call.id, call.startedAtMillis, System.currentTimeMillis(), call.remoteNumber),
            asPending = true,
        )
        DiagLog.log("call", "move requested to this device")
    }

    /** "Move to watch" was tapped: "Moving to <watch>…" shows at once, before the watch answers. */
    fun startMovingTo(localRemoteNumber: String?, label: String) {
        _movingTo.value = MovingTo(localRemoteNumber, label)
    }

    /**
     * The watch moved this phone's call to itself with [moveId]: follow it like a move started
     * here, so the leg here ends as "Moved to <watch>" (and a failure is told).
     */
    fun followWatchPull(moveId: String, callId: String?, localRemoteNumber: String?, label: String) {
        val id = callId ?: _calls.value.let { CallMovePolicy.ownCall(it, ownRegistrationId, emptySet(), localRemoteNumber) }?.id ?: moveId
        _movingTo.update { it?.copy(callId = id) }
        session.begin(
            PendingMove(moveId, id, null, System.currentTimeMillis(), localRemoteNumber),
            asPending = false,
            label = localRemoteNumber to label,
        )
    }

    /** A move that could not start: "Moving to…" goes, and the call screen says it failed. */
    fun failMovingTo() = tell(MoveNotice(MoveMessage.FAILED))

    /** "Move to…": send this device's own call to [target]; the leg here then ends as "Moved to …". */
    fun moveTo(localRemoteNumber: String?, target: MoveDevice) {
        // At once, so the call screen answers the tap before the network does.
        _movingTo.value = MovingTo(localRemoteNumber, target.label)
        AppScope.scope.launch {
            try {
                val auth = StoredPbxAuth(appContext)
                val own = runCatching { ownRegistration(auth) }.getOrNull()
                val calls = MoveJson.activeCalls(auth.withAuth { PbxApiClient(auth.apiUrl()).activeCalls(it) })
                _calls.value = calls
                val call = CallMovePolicy.ownCall(calls, own, emptySet(), localRemoteNumber)
                    ?: throw PbxApiClient.HttpException(404, "No such call")
                val moveId = MoveJson.moveId(
                    auth.withAuth { PbxApiClient(auth.apiUrl()).moveCall(it, call.id, target.registrationId) },
                )
                _movingTo.update { it?.copy(callId = call.id) }
                // "Moved to X" is set when the move is confirmed, not on the 202.
                session.begin(
                    PendingMove(moveId, call.id, call.startedAtMillis, System.currentTimeMillis(), call.remoteNumber),
                    asPending = false,
                    label = localRemoteNumber to target.label,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Move to another device failed: ${e.javaClass.simpleName}")
                tell(MoveNotice(messageFor(e)))
            }
        }
    }

    /** The user's calls on devices other than this one, read fresh (for the proximity trigger). */
    fun fetchOtherDeviceCalls(auth: StoredPbxAuth): List<ActiveCall> {
        val calls = MoveJson.activeCalls(auth.withAuth { PbxApiClient(auth.apiUrl()).activeCalls(it) })
        _calls.value = calls
        val own = ownRegistrationId
        return calls.filter { !CallMovePolicy.isOwn(it, own, emptySet(), emptySet()) && it.deviceRegistrationId != own }
    }

    /** "Move here" for a call by id (the notification's action). */
    fun moveHereById(callId: String) {
        val call = _calls.value.firstOrNull { it.id == callId } ?: return
        moveHere(call)
    }

    /** Load the devices a call can move to, for the sheet. */
    suspend fun targets(localRemoteNumber: String?): List<MoveDevice> = withContext(Dispatchers.IO) {
        val list = loadDevices()
        val auth = StoredPbxAuth(appContext)
        val own = runCatching { ownRegistration(auth) }.getOrNull()
        val current = _calls.value.let { CallMovePolicy.ownCall(it, own, emptySet(), localRemoteNumber) }?.deviceRegistrationId
        CallMovePolicy.targets(list, current, own)
    }

    /** This device's registration id: `/me/devices/current` by its `+sip.instance` urn. */
    fun ownRegistration(auth: StoredPbxAuth): String {
        val urn = sipInstance(appContext)
        ownRegistrationCache?.takeIf { it.urn == urn }?.let { return it.id }
        val api = PbxApiClient(auth.apiUrl())
        // A 404 here means the PBX has no registration under this urn, not that
        // a call ended: report it as a failure, never as "That call has ended".
        val device = try {
            auth.withAuth { api.currentDevice(it, urn) }
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 404) throw IllegalStateException("This device is not registered") else throw e
        }
        val id = MoveJson.device(device)?.registrationId ?: throw IllegalStateException("This device is not registered")
        ownRegistrationCache = OwnRegistration(urn, id)
        return id
    }

    /** Resolve this device's registration (for proximity reports) without throwing. */
    fun resolveOwnRegistration(): String? = try {
        ownRegistration(StoredPbxAuth(appContext))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * The `+sip.instance` urn this install registers with: `urn:uuid:` and
     * the id the push gateway knows this device by, which is what the gateway
     * puts in its REGISTER to the PBX (not the PBX's own device id; the two
     * differ, and asking by the PBX's id finds no device).
     */
    fun sipInstance(context: Context): String =
        GatewayDeviceIds.of(context).sipInstance() ?: throw IllegalStateException("This device is not registered")

    /** This device registered again or the network changed: read its registration id afresh next time. */
    fun forgetOwnRegistration() {
        ownRegistrationCache = null
    }

    /** Clears what belongs to one account (sign-out). */
    fun reset() {
        session.reset()
        while (_notices.tryReceive().isSuccess) { /* drop what was not shown */ }
        ownRegistrationCache = null
        _movingTo.value = null
        _movingHere.value = null
        _calls.value = emptyList()
        _banner.value = emptyList()
        _suggested.value = null
        dismissed.clear()
    }

    private fun messageFor(e: Throwable): MoveMessage = MoveMessage.forHttp((e as? PbxApiClient.HttpException)?.code)

    /** Polls while [active]: used from a lifecycle-aware effect. */
    suspend fun pollWhile() {
        while (true) {
            refresh()
            delay(POLL_MS)
        }
    }
}

/** Why a move did not start; the UI maps each to a string. */
enum class MoveMessage {
    NOT_FOUND, NOT_MOVABLE, DEVICE_UNAVAILABLE, FAILED,

    /** A pull found the call busy twice: another move or a transfer is under way. */
    BUSY;

    companion object {
        /** POST /me/calls/{id}/move: 404 call ended, 409 not movable now, 422 target offline or unknown. */
        fun forHttp(code: Int?): MoveMessage = when (code) {
            404 -> NOT_FOUND
            409 -> NOT_MOVABLE
            422 -> DEVICE_UNAVAILABLE
            else -> FAILED
        }
    }
}

/** A move of this phone's own call under way: the call's number (null: any), the device, and the PBX's id of the call once known. */
data class MovingTo(val remoteNumber: String?, val label: String, val callId: String? = null) {
    /** Whether this is the move of the local call with [remoteUri]. */
    fun appliesTo(remoteUri: String): Boolean = remoteNumber == null || CallMovePolicy.sameNumber(remoteUri, remoteNumber)
}
