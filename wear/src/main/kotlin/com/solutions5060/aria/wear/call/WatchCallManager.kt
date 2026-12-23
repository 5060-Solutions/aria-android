package com.solutions5060.aria.wear.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.SystemClock
import android.telecom.DisconnectCause
import android.util.Log
import androidx.core.content.ContextCompat
import com.solutions5060.aria.move.CallMovePolicy
import com.solutions5060.aria.move.MoveDecision
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.move.PendingMove
import com.solutions5060.aria.watch.WatchCallTake
import com.solutions5060.aria.watch.WatchCallTakeResult
import com.solutions5060.aria.originate.OriginatePush
import com.solutions5060.aria.originate.OriginateReferWatcher
import com.solutions5060.aria.originate.PrefsHandledOriginateIds
import com.solutions5060.aria.originate.fromOffer
import com.solutions5060.aria.service.GatewayDeviceIds
import com.solutions5060.aria.wear.WatchScope
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.service.WatchEngine
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.aria_mobile.AriaMobileEngine
import uniffi.aria_mobile.CallInfo
import uniffi.aria_mobile.CallOffer
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.EndReason
import uniffi.aria_mobile.MediaStats
import uniffi.aria_mobile.MobileEventHandler
import uniffi.aria_mobile.MobileException
import uniffi.aria_mobile.PushCallPayload
import uniffi.aria_mobile.newOutgoingCallId

/**
 * The watch's one call: holds its state, feeds [WatchCallReducer] with the
 * engine's events, the user's taps and Telecom's requests, and carries out the
 * effects. Engine calls run off the main thread. The engine is
 * only built when a call needs it (a push or a dial), never at launch.
 */
object WatchCallManager {
    private const val TAG = "WatchCallManager"

    /** How long a ring waits for the engine to say anything before it counts as missed. */
    const val RING_TIMEOUT_MS = 60_000L

    /** How long a call waits for the user to answer the microphone request. */
    private const val MICROPHONE_TIMEOUT_MS = 30_000L

    /** How long the watch's own move may stay unanswered (past the microphone request's wait) before it ends. */
    private const val MOVE_ANSWER_TIMEOUT_MS = MICROPHONE_TIMEOUT_MS + 10_000L

    /** How long a move push waits for the watch's own "Move here" request to come back. */
    private const val PULL_WAIT_MS = 5_000L

    private val _call = MutableStateFlow<WatchCall?>(null)
    val call: StateFlow<WatchCall?> = _call.asStateFlow()

    private val _offer = MutableStateFlow<WatchCallEffect.OfferOtherMode?>(null)

    /** Set when a call failed on the watch: "Couldn't connect on the watch. Talk on your phone?" */
    val offer: StateFlow<WatchCallEffect.OfferOtherMode?> = _offer.asStateFlow()

    private val _movedTo = MutableStateFlow<String?>(null)

    /** The device the last call moved to, for "Moved to …". */
    val movedTo: StateFlow<String?> = _movedTo.asStateFlow()

    private val _needsMicrophone = MutableStateFlow(false)

    /** The call screen asks for the microphone while this is true. */
    val needsMicrophone: StateFlow<Boolean> = _needsMicrophone.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    private val lock = Any()

    /** Engine calls block on the network; like the phone's, they run side by side so a hangup never waits on a dial. */
    private val engineDispatcher = Dispatchers.IO

    /**
     * Effects and Telecom steps, one at a time and in the order the reducer produced
     * them, whatever thread the event came from (FCM, the engine, the UI): a stop can
     * never overtake the start before it.
     */
    private val serial = Executors.newSingleThreadExecutor { Thread(it, "WatchCall") }
    private val serialDispatcher = serial.asCoroutineDispatcher()

    @Volatile
    private var microphoneTimeout: Job? = null

    @Volatile
    private var afterMicrophone: (() -> Unit)? = null

    @Volatile
    private var localHangup = false

    /** Created once in [init]. */
    @Volatile
    private var telecom: WatchTelecom? = null

    /** Touched only on [serial]. */
    private var telecomJob: Job? = null

    @Volatile
    private var referJob: Job? = null

    @Volatile
    private var ringTimeout: Job? = null

    /** Ends the watch's own move if it never reaches Connecting. */
    @Volatile
    private var moveGuard: Job? = null

    private val _waitingForRefer = MutableStateFlow(false)

    /** An answered originate ring waits for the PBX's REFER: the screen says it is connecting. */
    val waitingForRefer: StateFlow<Boolean> = _waitingForRefer.asStateFlow()

    /** The offer's originate marker per call token, as the gateway reported it. */
    private val offerOriginates = ConcurrentHashMap<String, OriginatePush>()

    /** Keeps the application context; builds nothing. */
    fun init(context: Context) {
        if (appContext != null) return
        synchronized(lock) {
            if (appContext == null) {
                val app = context.applicationContext
                telecom = WatchTelecom(app)
                appContext = app
            }
        }
    }

    // ── Engine events ───────────────────────────────────────────────

    val eventHandler: MobileEventHandler = object : MobileEventHandler {
        override fun onRegistrationChanged(deviceId: String, status: String, error: String?) {
            appContext?.let { WatchStatus.refresh(it) }
        }

        override fun onIncomingCall(offer: CallOffer) {
            OriginatePush.fromOffer(offer.originate)?.let { offerOriginates[offer.callToken] = it }
        }

        override fun onCallStateChanged(info: CallInfo) {
            dispatch(WatchCallEvent.Engine(info.callId, info.state, info.endReason, info.cancelReason))
        }

        override fun onMediaStats(callId: String, stats: MediaStats) = Unit

        // The core plays the reconnecting beep and the chirp; the watch shows nothing more.
        override fun onMediaRecovering(callId: String, recovering: Boolean) = Unit

        override fun onError(context: String, message: String) {
            // The message can name the call id, which embeds the call token: not logged.
            Log.w(TAG, "Engine error in $context")
        }

        override fun onAuthRequired() {
            appContext?.let { WatchEngine.renewTokenInBackground(it) }
        }
    }

    // ── Incoming ────────────────────────────────────────────────────

    /** Each call's push is handled once. */
    private val pushGate = WatchPushGate()

    /** What to do with a call that may be a move: see [CallMovePolicy.decide]. */
    private fun moveDecision(moveId: String?): MoveDecision {
        val now = System.currentTimeMillis()
        return CallMovePolicy.decide(moveId, WatchPendingMove.get(), now, WatchPendingMove.recentlyFailed(moveId, now))
    }

    /** A call push: ring first, then hand the push to the engine so it knows the call. Blocks; FCM's thread. */
    fun onPush(context: Context, incoming: CallPush) {
        init(context)
        // A push delivered twice: the call was already rung, answered, turned away or ended here.
        if (!pushGate.admit(incoming)) {
            Log.i(TAG, "Ignoring a repeated push for a call already handled")
            return
        }
        // The PBX can send the INVITE for the watch's own "Move here" before the request's answer
        // (the move id) is back: wait a moment for it, so the move is answered with no ring.
        pullJob?.takeIf { it.isActive }?.let { inFlight ->
            if (WatchCallSteps.waitsForPull(incoming.moveId, incoming.callerUri, WatchPendingMove.get(), _pulling.value?.take)) {
                runBlocking { withTimeoutOrNull(PULL_WAIT_MS) { inFlight.join() } }
            }
        }
        // The watch's own pull knows where the call comes from even when the push does not say.
        val push = if (incoming.moveId != null && incoming.moveFrom == null) {
            incoming.copy(moveFrom = _pulling.value?.take?.fromLabel?.ifEmpty { null })
        } else {
            incoming
        }
        val pull = _pulling.value
        val effects = dispatch(WatchCallEvent.Push(push, moveDecision(push.moveId)))
        val rings = effects.any { it is WatchCallEffect.ShowIncoming }
        var accept = effects.any { it is WatchCallEffect.AcceptMove }
        val busy = effects.any { it is WatchCallEffect.RejectBusy }
        if (!rings && !busy && !accept) return
        // A ring takes the watch: a move still pending here can no longer be answered.
        if (rings) WatchPendingMove.get()?.let { WatchPendingMove.markFailed(it.moveId) }
        val app = context.applicationContext
        val engine = WatchEngine.ensureEngine(app)
        if (engine == null) {
            if (rings || accept) _call.value?.takeIf { it.callToken == push.callToken }?.let { failIfCurrent(it.key, WatchEndReason.ENGINE_UNAVAILABLE) }
            if (accept) failMovedHere(push.moveId, pull)
            return
        }
        val payload = PushCallPayload(push.callToken, push.callerUri, push.callerName, push.gatewayUrl)
        var offerMove: String? = null
        try {
            val offer = WatchEngine.withAuthRetry(app) { engine.handlePushNotification(payload) }
            OriginatePush.fromOffer(offer.originate)?.let { offerOriginates[offer.callToken] = it }
            if (busy) WatchEngine.withAuthRetry(app) { engine.rejectIncomingCall(push.callToken) }
            // An older gateway may leave the move id out of the push: the INVITE's own header decides then.
            offerMove = offer.moveId?.trim()?.ifEmpty { null }
            if (rings && push.moveId == null && offerMove != null) {
                val from = pull?.take?.fromLabel?.ifEmpty { null }
                val more = dispatch(WatchCallEvent.MoveOffer(push.callToken, moveDecision(offerMove), from))
                accept = more.any { it is WatchCallEffect.AcceptMove }
                if (more.any { it is WatchCallEffect.RejectBusy }) WatchEngine.withAuthRetry(app) { engine.rejectIncomingCall(push.callToken) }
            }
            if (accept) {
                val call = _call.value?.takeIf { it.callToken == push.callToken && it.movedHere && it.phase == WatchCallPhase.Ringing }
                if (call != null) {
                    val moveId = push.moveId ?: offerMove
                    moveId?.let { WatchPendingMove.claim(it) }
                    startMoveGuard(call, moveId, pull)
                    // No ring for it: this silent call notification brings the call screen up when
                    // the system refuses to start it from the background.
                    IncomingCallNotification.showMovedHere(app, call)
                    WatchCallActivity.show(app)
                    withMicrophone(call.key) { startAnswer(call.key) }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "The push could not be handed to the engine: ${e.javaClass.simpleName}")
            if (!rings && !accept) return
            val call = _call.value?.takeIf { it.callToken == push.callToken && it.phase == WatchCallPhase.Ringing } ?: return
            // No offer: the caller is already gone. Network trouble keeps ringing (Answer tries again),
            // but not the watch's own move, which has no ring.
            WatchCallSteps.pushFailure(call.callId ?: return, e, accepting = call.movedHere)?.let { dispatch(it) }
            if (call.movedHere) failMovedHere(push.moveId ?: offerMove, pull)
        }
    }

    /**
     * The watch's own move that never reached Connecting (the engine never said anything, the
     * accept never started): it ends rather than holding the watch, so later calls are not refused.
     */
    private fun startMoveGuard(call: WatchCall, moveId: String?, pull: PullProgress?) {
        moveGuard?.cancel()
        moveGuard = WatchScope.scope.launch {
            delay(MOVE_ANSWER_TIMEOUT_MS)
            if (_call.value?.let { it.key == call.key && it.phase == WatchCallPhase.Ringing } == true) {
                rejectToken(call.callToken)
                dispatch(WatchCallEvent.Failed(WatchEndReason.FAILED))
                failMovedHere(moveId, pull)
            }
        }
    }

    /** The watch's own move could not be taken here: a late INVITE for it is refused, and "Moving here…" says it failed. */
    private fun failMovedHere(moveId: String?, pull: PullProgress?) {
        moveId?.let { WatchPendingMove.markFailed(it) }
        pullTimeout?.cancel()
        if (pull != null && _pulling.value == null) _pulling.value = pull.copy(failed = true)
    }

    fun answer() {
        val call = _call.value?.takeIf { it.phase == WatchCallPhase.Ringing } ?: return
        withMicrophone(call.key) { startAnswer(call.key) }
    }

    private fun startAnswer(key: String) {
        dispatch(WatchCallEvent.Answer)
        val call = _call.value?.takeIf { it.key == key && it.phase == WatchCallPhase.Connecting } ?: return
        val token = call.callToken ?: return
        val context = appContext ?: return
        localHangup = false
        WatchScope.scope.launch(engineDispatcher) {
            val engine = WatchEngine.ensureEngine(context)
            if (engine == null) {
                failIfCurrent(key, WatchEndReason.ENGINE_UNAVAILABLE)
                return@launch
            }
            try {
                // The originate leg is answered with no audio.
                if (call.originate == null) WatchEngine.beginCallAudio()
                val steps = object : WatchCallSteps.CallEngine {
                    override fun accept(token: String): String =
                        WatchEngine.withAuthRetry(context) { engine.acceptIncomingCall(token, WatchEngine.CODECS) }.callId

                    override fun hangup(callId: String) = engine.hangup(callId)
                }
                // End tapped while the accept ran (the engine refuses a hangup then): hang up now that it is done.
                val wanted = WatchCallSteps.acceptOrHangUp(steps, token) {
                    !localHangup && _call.value?.let { it.key == key && it.isLive } == true
                }
                if (!wanted) return@launch
                call.originate?.let { marker -> watchForRefer(context, engine, token, marker) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Answer failed: ${e.javaClass.simpleName}")
                failIfCurrent(key, reasonFor(e))
            }
        }
    }

    fun decline() {
        val call = _call.value?.takeIf { it.phase == WatchCallPhase.Ringing } ?: return
        dispatch(WatchCallEvent.Decline)
        val token = call.callToken ?: return
        val context = appContext ?: return
        WatchScope.scope.launch(engineDispatcher) {
            val engine = WatchEngine.current() ?: WatchEngine.ensureEngine(context) ?: return@launch
            try {
                WatchEngine.withAuthRetry(context) { engine.rejectIncomingCall(token) }
            } catch (e: Exception) {
                Log.w(TAG, "Decline failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** After the user answered an originate ring: dial only on the PBX's REFER for this same id and number. */
    private fun watchForRefer(context: Context, engine: AriaMobileEngine, token: String, marker: OriginatePush) {
        referJob?.cancel()
        _waitingForRefer.value = true
        referJob = WatchScope.scope.launch(Dispatchers.IO) {
            val watcher = OriginateReferWatcher(
                fetch = { engine.fetchOriginateRefer(token)?.let { OriginatePush(it.id, it.to) } },
                handled = PrefsHandledOriginateIds(context),
                pause = { delay(it) },
                isEmergency = WatchEmergency::isEmergency,
            )
            try {
                // The offer's marker must agree with the ring's, as on the phone.
                val outcome = watcher.await(marker) { offerOriginates[token] }
                val leg = _call.value?.takeIf { it.isLive && it.originate == marker }
                dispatch(WatchCallEvent.Refer(outcome))
                // No call follows (refused, already placed, no REFER): the leg still up here is hung up too.
                if (leg != null && _call.value?.key == leg.key && _call.value?.isLive == false) leg.callId?.let { endLeg(it) }
            } finally {
                _waitingForRefer.value = false
            }
        }
    }

    // ── Outgoing ────────────────────────────────────────────────────

    /**
     * A call on the watch to [destination]. Emergency numbers are refused here:
     * they never go over VoIP, only to a dialer from the emergency screen.
     */
    fun dial(context: Context, destination: String) {
        init(context)
        val app = context.applicationContext
        if (WatchEmergency.isEmergency(destination)) {
            Log.w(TAG, "Refused to place an emergency call over VoIP")
            return
        }
        if (_call.value?.let { it.isLive && it.originate == null } == true) {
            // One call at a time: show the one already here.
            WatchCallActivity.show(app)
            return
        }
        _offer.value = null
        val callId = try {
            newOutgoingCallId()
        } catch (e: Throwable) {
            Log.w(TAG, "The engine is not available: ${e.javaClass.simpleName}")
            null
        }
        if (callId == null) {
            // Still a call screen that says why, and offers the user's other devices.
            dispatch(WatchCallEvent.Dial(destination, "unavailable-${SystemClock.elapsedRealtime()}"))
            dispatch(WatchCallEvent.Failed(WatchEndReason.ENGINE_UNAVAILABLE))
            WatchCallActivity.show(app)
            return
        }
        val previous = _call.value
        dispatch(WatchCallEvent.Dial(destination, callId))
        val call = _call.value?.takeIf { it.callId == callId } ?: return
        WatchCallActivity.show(app)
        // The originate leg this call replaces has done its job.
        previous?.takeIf { it.isLive && it.originate != null }?.callId?.let { endLeg(it) }
        withMicrophone(call.key) { startOutgoing(call.key, callId, destination) }
    }

    private fun startOutgoing(key: String, callId: String, destination: String) {
        val context = appContext ?: return
        localHangup = false
        WatchScope.scope.launch(engineDispatcher) {
            WatchStatus.refresh(context)
            when (WatchStatus.current.value) {
                WatchLineStatus.NO_NETWORK -> {
                    failIfCurrent(key, WatchEndReason.NO_NETWORK)
                    return@launch
                }
                WatchLineStatus.UNPAIRED, WatchLineStatus.NEEDS_PAIRING -> {
                    failIfCurrent(key, WatchEndReason.ENGINE_UNAVAILABLE)
                    return@launch
                }
                WatchLineStatus.READY, WatchLineStatus.WAITING_FOR_PUSH, WatchLineStatus.NOT_REGISTERED -> Unit
            }
            val engine = WatchEngine.ensureEngine(context)
            val credentials = WatchAccountStore(context).sipCredentials()
            if (engine == null || credentials == null) {
                failIfCurrent(key, WatchEndReason.ENGINE_UNAVAILABLE)
                return@launch
            }
            if (_call.value?.key != key || localHangup) return@launch
            val uri = if (destination.startsWith("sip:")) destination else "sip:$destination@${credentials.domain}"
            try {
                WatchEngine.beginCallAudio()
                // Not retried on an auth failure: a retry could ring the callee twice.
                engine.makeCallWithId(callId, uri, credentials, WatchEngine.CODECS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: MobileException.Cancelled) {
                // Hung up before it was answered: already ended here.
            } catch (e: Exception) {
                Log.w(TAG, "Dial failed: ${e.javaClass.simpleName}")
                if (e is MobileException.AuthenticationException) WatchEngine.renewTokenInBackground(context)
                failIfCurrent(key, reasonFor(e))
            }
        }
    }

    // ── In call ─────────────────────────────────────────────────────

    fun hangup() {
        if (_waitingForRefer.value) {
            // The originate leg may already be gone while the REFER is awaited: End stops the wait, so nothing is dialed.
            localHangup = true
            referJob?.cancel()
            _waitingForRefer.value = false
        }
        val call = _call.value?.takeIf { it.isLive } ?: return
        if (call.phase == WatchCallPhase.Ringing) {
            decline()
            return
        }
        localHangup = true
        referJob?.cancel()
        _waitingForRefer.value = false
        dispatch(WatchCallEvent.Hangup)
        call.callId?.let { endLeg(it) }
    }

    private fun endLeg(callId: String) {
        WatchScope.scope.launch(engineDispatcher) {
            try {
                WatchEngine.current()?.hangup(callId)
            } catch (e: Exception) {
                Log.w(TAG, "Hangup failed: ${e.javaClass.simpleName}")
            }
        }
    }

    fun setMuted(muted: Boolean) {
        val callId = _call.value?.takeIf { it.isLive }?.callId ?: return
        dispatch(WatchCallEvent.Muted(muted))
        engineCall("mute") { it.setMute(callId, muted) }
    }

    fun setHold(on: Boolean) {
        val callId = _call.value?.takeIf { it.isLive }?.callId ?: return
        dispatch(WatchCallEvent.Hold(on))
        engineCall("hold") { it.setHold(callId, on) }
    }

    fun sendDtmf(digit: Char) {
        val callId = _call.value?.takeIf { it.phase == WatchCallPhase.Active }?.callId ?: return
        engineCall("dtmf") { it.sendDtmf(callId, digit.toString()) }
    }

    /**
     * One volume step on the call stream, without the system's volume panel (the call screen
     * draws its own arc). Returns the new level as a fraction of the range, or null without audio.
     */
    fun adjustVolume(context: Context, direction: Int): Float? {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null
        audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, direction, 0)
        return callVolume(context)
    }

    /** The call stream's volume as a fraction of its range, or null without audio. */
    fun callVolume(context: Context): Float? {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null
        val stream = AudioManager.STREAM_VOICE_CALL
        return VolumeLevel.fraction(audio.getStreamVolume(stream), audio.getStreamMinVolume(stream), audio.getStreamMaxVolume(stream))
    }

    private fun engineCall(what: String, block: (AriaMobileEngine) -> Unit) {
        val context = appContext ?: return
        WatchScope.scope.launch(engineDispatcher) {
            try {
                WatchEngine.current()?.let { engine -> WatchEngine.withAuthRetry(context) { block(engine) } }
            } catch (e: Exception) {
                Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
            }
        }
    }

    // ── Move ────────────────────────────────────────────────────────

    private fun watchMove(context: Context) = WatchMove(
        client = { WatchApi.client(context) },
        auth = WatchApi.auth(context),
        sipInstance = { GatewayDeviceIds.of(context).sipInstance() },
        ownRegistrationId = { WatchOwnRegistration.resolve(context) },
        pause = { delay(it) },
    )

    /** The devices the answered call can move to. */
    suspend fun moveTargets(context: Context): List<MoveDevice> = withContext(Dispatchers.IO) {
        watchMove(context.applicationContext).targets()
    }

    /** Moves the answered call to [target]; the leg here then ends as "Moved to …". */
    suspend fun move(context: Context, target: MoveDevice): MoveOutcome {
        val call = _call.value?.takeIf { it.connectedAtElapsed != null && it.isLive } ?: return MoveOutcome.NotFound
        val outcome = withContext(Dispatchers.IO) {
            watchMove(context.applicationContext).move(call.remote, call.sipCallId, target)
        }
        if (outcome is MoveOutcome.Moved && _call.value?.key == call.key) {
            _movedTo.value = outcome.label
            dispatch(WatchCallEvent.MovedTo(outcome.label))
        }
        return outcome
    }

    /** A "Move here" under way: the call being pulled, and whether the pull failed. */
    data class PullProgress(val take: WatchCallTake, val failed: Boolean = false)

    private val _pulling = MutableStateFlow<PullProgress?>(null)

    /** Drives "Moving here…": set from the request until the call is answered here, or failed. */
    val pulling: StateFlow<PullProgress?> = _pulling.asStateFlow()

    @Volatile
    private var pullTimeout: Job? = null

    /** The move request under way, until the PBX answered it. */
    @Volatile
    private var pullJob: Job? = null

    /**
     * "Move here" (from watch Home, or the phone's "Move to watch"): asks the PBX to move the
     * call to this watch and keeps the move id, so its INVITE is answered with no ring. Runs in
     * [WatchScope], so it outlives the screen that asked; "Moving here…" shows at once. False
     * (and nothing done) while another request is under way. [onOutcome] gets how it went.
     */
    fun startPull(context: Context, take: WatchCallTake, onOutcome: (PullOutcome) -> Unit = {}): Boolean {
        init(context)
        val app = context.applicationContext
        synchronized(lock) {
            if (pullJob?.isActive == true) return false
            // One call at a time: a watch with a call refuses, and shows no "Moving here…" for it.
            if (_call.value?.isLive != true) {
                pullTimeout?.cancel()
                _pulling.value = PullProgress(take)
                pullJob = WatchScope.scope.launch { runPull(app, take, onOutcome) }
                return true
            }
        }
        onOutcome(PullOutcome.Failed(WatchCallTakeResult.BUSY))
        return true
    }

    private suspend fun runPull(app: Context, take: WatchCallTake, onOutcome: (PullOutcome) -> Unit) {
        var outcome: PullOutcome? = null
        try {
            outcome = try {
                pullHere(app, take)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Move here failed: ${e.javaClass.simpleName}")
                PullOutcome.Failed(null)
            }
        } finally {
            // Never left showing "Moving here…" with nothing under way (failed, or canceled).
            if (outcome !is PullOutcome.Requested && _pulling.value == PullProgress(take)) {
                _pulling.value = PullProgress(take, failed = true)
            }
        }
        onOutcome(outcome ?: return)
    }

    private suspend fun pullHere(app: Context, take: WatchCallTake): PullOutcome {
        val outcome = withContext(Dispatchers.IO) { watchMove(app).pullHere(take.remoteNumber, take.callId) }
        if (outcome is PullOutcome.Requested) {
            if (_call.value?.isLive == true) {
                // A call came in meanwhile: this move can no longer be answered here.
                WatchPendingMove.markFailed(outcome.moveId)
                return outcome
            }
            WatchPendingMove.set(
                PendingMove(outcome.moveId, outcome.callId, outcome.callStartedAtMillis ?: take.startedAtMillis, System.currentTimeMillis(), take.remoteNumber),
            )
            pullTimeout?.cancel()
            pullTimeout = WatchScope.scope.launch {
                delay(CallMovePolicy.PENDING_TTL_MS)
                // The INVITE never came: the move is over, and a late one is refused rather than rung.
                if (_pulling.value?.take == take) {
                    WatchPendingMove.markFailed(outcome.moveId)
                    _pulling.value = PullProgress(take, failed = true)
                }
            }
        }
        return outcome
    }

    /** The user closed "Moving here…" (or its failure). */
    fun clearPull() {
        pullTimeout?.cancel()
        _pulling.value = null
    }

    // ── Microphone ──────────────────────────────────────────────────

    private fun withMicrophone(key: String, then: () -> Unit) {
        val context = appContext ?: return
        if (hasMicrophone(context)) {
            then()
            return
        }
        afterMicrophone = { if (_call.value?.key == key) then() }
        _needsMicrophone.value = true
        WatchCallActivity.show(context)
        microphoneTimeout?.cancel()
        microphoneTimeout = WatchScope.scope.launch {
            delay(MICROPHONE_TIMEOUT_MS)
            // No answer to the request (the screen never came up, or was left): the call cannot wait.
            if (_needsMicrophone.value && _call.value?.key == key) onMicrophoneResult(false)
        }
    }

    /** The call screen's answer to the microphone request. */
    fun onMicrophoneResult(granted: Boolean) {
        microphoneTimeout?.cancel()
        val next = afterMicrophone
        afterMicrophone = null
        _needsMicrophone.value = false
        if (granted) {
            next?.invoke()
        } else {
            val call = _call.value?.takeIf { it.isLive } ?: return
            // Never left ringing here or anywhere else: the caller is declined from this watch.
            if (call.direction == WatchCallDirection.INCOMING) rejectToken(call.callToken)
            dispatch(WatchCallEvent.Failed(WatchEndReason.NO_MICROPHONE))
        }
    }

    private fun rejectToken(token: String?) {
        token ?: return
        val context = appContext ?: return
        WatchScope.scope.launch(engineDispatcher) {
            try {
                val engine = WatchEngine.current() ?: return@launch
                WatchEngine.withAuthRetry(context) { engine.rejectIncomingCall(token) }
            } catch (e: Exception) {
                Log.w(TAG, "Reject failed: ${e.javaClass.simpleName}")
            }
        }
    }

    fun hasMicrophone(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The screen showed the offer, or the user closed it. */
    fun clearOffer() {
        _offer.value = null
    }

    /**
     * The call service could not run in the foreground. A call still being set up
     * cannot go on without it: it ends with a reason (and the offer). An answered call goes on.
     */
    fun onForegroundRefused() {
        val call = _call.value?.takeIf { it.isLive && WatchCallSteps.failsWithoutForeground(it.phase) } ?: return
        localHangup = true
        dispatch(WatchCallEvent.Failed(WatchEndReason.FAILED))
        call.callId?.let { endLeg(it) }
    }

    // ── State and effects ───────────────────────────────────────────

    private fun failIfCurrent(key: String, reason: WatchEndReason) {
        if (_call.value?.key == key) dispatch(WatchCallEvent.Failed(reason))
    }

    private fun reasonFor(e: Exception): WatchEndReason = when (e) {
        is MobileException.NetworkException, is MobileException.Timeout, is java.io.IOException -> WatchEndReason.NO_NETWORK
        else -> WatchEndReason.FAILED
    }

    private fun dispatch(event: WatchCallEvent): List<WatchCallEffect> {
        val previous: WatchCall?
        val update: WatchCallUpdate
        synchronized(lock) {
            previous = _call.value
            update = WatchCallReducer.reduce(previous, event, SystemClock.elapsedRealtime(), WatchEmergency::isEmergency)
            _call.value = update.call
            // A call is now on the watch (rung, moved here or dialed): "Moving here…" is over,
            // so it never comes back when that call ends.
            if (update.call?.isLive == true && update.call.key != previous?.key) {
                pullTimeout?.cancel()
                _pulling.value = null
            }
            // Queued under the lock, so the effects run in the order the state changed.
            if (update.effects.isNotEmpty() || previous != update.call) {
                serial.execute {
                    update.effects.forEach(::run)
                    onTransition(previous, update.call)
                }
            }
        }
        return update.effects
    }

    private fun run(effect: WatchCallEffect) {
        val context = appContext ?: return
        when (effect) {
            is WatchCallEffect.ShowIncoming -> {
                _offer.value = null
                _movedTo.value = null
                IncomingCallNotification.show(context, effect.call)
                startRingTimeout(effect.call)
            }
            WatchCallEffect.StopRinging -> {
                ringTimeout?.cancel()
                IncomingCallNotification.cancel(context)
            }
            // Carried out by onPush, which has the push for the engine.
            is WatchCallEffect.RejectBusy, is WatchCallEffect.AcceptMove -> Unit
            is WatchCallEffect.DialOut -> dial(context, effect.destination)
            is WatchCallEffect.OfferOtherMode -> {
                _offer.value = effect
                WatchCallActivity.show(context)
            }
            is WatchCallEffect.ReleaseMissed -> ReturningMissedNotices.release(effect.remote)
            is WatchCallEffect.PostMissed ->
                if (!effect.returning || ReturningMissedNotices.claim(effect.remote)) {
                    IncomingCallNotification.postMissed(context, effect.visibleNumber, effect.remoteName, effect.onAnotherCall)
                }
            WatchCallEffect.StartForeground -> WatchCallService.start(context)
            WatchCallEffect.StopForeground -> WatchCallService.stop(context)
        }
    }

    private fun startRingTimeout(call: WatchCall) {
        ringTimeout?.cancel()
        val callId = call.callId ?: return
        ringTimeout = WatchScope.scope.launch {
            delay(RING_TIMEOUT_MS)
            // The engine never said the caller gave up: count it as missed rather than ring forever.
            if (_call.value?.let { it.key == call.key && it.phase == WatchCallPhase.Ringing } == true) {
                dispatch(WatchCallEvent.Engine(callId, CallState.ENDED, EndReason.CALLER_CANCELLED))
            }
        }
    }

    /** Keeps Telecom and the audio in step with the call. */
    private fun onTransition(previous: WatchCall?, current: WatchCall?) {
        val context = appContext ?: return
        if (current == null || previous?.phase == current.phase && previous.key == current.key) return
        if (current.key != previous?.key && current.isLive) addToTelecom(current)
        if (current.phase is WatchCallPhase.Ended) {
            WatchEngine.endCallAudio()
            ringTimeout?.cancel()
            moveGuard?.cancel()
            IncomingCallNotification.cancelMovedHere(context)
            afterMicrophone = null
            _needsMicrophone.value = false
        }
        val telecom = telecom ?: return
        when (val phase = current.phase) {
            WatchCallPhase.Connecting ->
                if (current.direction == WatchCallDirection.INCOMING) WatchScope.scope.launch(serialDispatcher) { telecom.answer() }
            WatchCallPhase.Active -> WatchScope.scope.launch(serialDispatcher) { telecom.setActive() }
            WatchCallPhase.Held -> WatchScope.scope.launch(serialDispatcher) { telecom.setInactive() }
            is WatchCallPhase.Ended -> WatchScope.scope.launch(serialDispatcher) { telecom.disconnect(disconnectCause(phase.reason)) }
            else -> Unit
        }
    }

    private fun addToTelecom(call: WatchCall) {
        val telecom = telecom ?: return
        telecomJob?.cancel()
        telecomJob = WatchScope.scope.launch(serialDispatcher) {
            telecom.addCall(
                call,
                onAnswer = { if (_call.value?.key == call.key) answer() },
                onDisconnect = { if (_call.value?.key == call.key) hangup() },
                onSetActive = { if (_call.value?.key == call.key && _call.value?.phase == WatchCallPhase.Held) setHold(false) },
                onSetInactive = { if (_call.value?.key == call.key && _call.value?.phase == WatchCallPhase.Active) setHold(true) },
            )
        }
    }

    private fun disconnectCause(reason: WatchEndReason): Int = when (reason) {
        WatchEndReason.HUNG_UP, WatchEndReason.MOVED -> DisconnectCause.LOCAL
        WatchEndReason.REMOTE_HUNG_UP -> DisconnectCause.REMOTE
        WatchEndReason.DECLINED -> DisconnectCause.REJECTED
        WatchEndReason.ANSWERED_ELSEWHERE -> DisconnectCause.ANSWERED_ELSEWHERE
        WatchEndReason.CALLER_CANCELED -> DisconnectCause.MISSED
        WatchEndReason.BUSY -> DisconnectCause.BUSY
        WatchEndReason.STAYED_ELSEWHERE -> DisconnectCause.OTHER
        WatchEndReason.FAILED, WatchEndReason.NO_NETWORK, WatchEndReason.NO_MICROPHONE,
        WatchEndReason.ENGINE_UNAVAILABLE,
        -> DisconnectCause.ERROR
    }
}
