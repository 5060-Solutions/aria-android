package com.solutions5060.aria.call

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Connection
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import android.util.Log
import android.widget.Toast
import com.solutions5060.aria.video.VideoCodecs
import com.solutions5060.aria.video.VideoOffers
import com.solutions5060.aria.video.VideoOptions
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.R
import com.solutions5060.aria.Txt
import com.solutions5060.aria.ai.CallTranscription
import com.solutions5060.aria.originate.OriginateCall
import com.solutions5060.aria.originate.fromOffer
import com.solutions5060.aria.security.SecurePrefs
import com.solutions5060.aria.service.AriaConnection
import com.solutions5060.aria.service.EngineManager
import com.solutions5060.aria.service.IncomingCallService
import com.solutions5060.aria.service.SipEngineHolder
import com.solutions5060.aria.service.PhoneLines
import com.solutions5060.aria.history.CallHistoryRecorder
import com.solutions5060.aria.history.CallHistoryStore
import com.solutions5060.aria.recording.RecordingConsent
import com.solutions5060.aria.recording.RecordingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.aria_mobile.CallDirection
import uniffi.aria_mobile.CallInfo
import uniffi.aria_mobile.CallOffer
import uniffi.aria_mobile.CallState
import uniffi.aria_mobile.MediaStats
import uniffi.aria_mobile.MobileEventHandler
import uniffi.aria_mobile.MobileException
import uniffi.aria_mobile.newOutgoingCallId
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask

/** A one-off message about a call, shown as a snackbar. */
enum class CallNotice {
    /** The connection to the gateway was lost and the call could not be kept. */
    DROPPED,

    /** "Require encryption" is on and the call's media was not encrypted, so it was ended. */
    ENCRYPTION_REQUIRED,
}

/** What the call screen renders. Immutable; a new value is published on every change. */
data class CallUiState(
    val key: String,
    val callId: String?,
    val remoteUri: String,
    val remoteName: String?,
    val direction: CallDirection,
    val phase: CallPhase,
    /** Bound before Telecom starts. Changing the dialer selection cannot move a live call. */
    val lineId: String? = null,
    val lineLabel: String? = null,
    val muted: Boolean = false,
    val onHold: Boolean = false,
    /** [SystemClock.elapsedRealtime] when the call connected; null until then. */
    val connectedAtElapsed: Long? = null,
    /** Audio outputs Telecom offers, and the one in use. */
    val audio: AudioRouteState = AudioRouteState(),
    /**
     * Whether media is SRTP-encrypted as negotiated (`CallInfo.encrypted`),
     * null until the core has reported it on Connected. See [CallEncryption].
     */
    val encrypted: Boolean? = null,
    /** A blind transfer is waiting for its outcome (up to about 45 s). */
    val transferring: Boolean = false,
    /** Why the last transfer attempt failed; the call is still up. */
    val transferError: String? = null,
    /** Mixed into a local three-way conference with the other call ([CallManager.mergeCalls]). */
    val inConference: Boolean = false,
    /** Being recorded to a WAV file ([CallManager.startRecording]). */
    val recording: Boolean = false,
    /** The name of the matching phone contact, if contacts access was granted. */
    val contactName: String? = null,
    /** The company directory's entry for the far party (an extension or one of its numbers), if any. */
    val company: com.solutions5060.aria.directory.DirectoryEntry? = null,
    /** The negotiated codec by its SDP name ("PCMU", "PCMA", "opus", "G729"); null before media. */
    val codec: String? = null,
    /** The device a call that is being moved here comes from, when it rings for the user to decide. */
    val movingFrom: String? = null,
    /** The device this call was moved to; the call ended here because of it. */
    val movedTo: String? = null,
    /**
     * The PBX ended this call here because it moved to another of the user's
     * devices (core `EndReason.Moved`), whether or not [movedTo] is known.
     */
    val moved: Boolean = false,
    /**
     * The PBX ended this call, moved or pulled here, because its audio never
     * connected here (core `EndReason.NoMedia`): it stayed on [movingFrom].
     */
    val stayedElsewhere: Boolean = false,
    /**
     * "Move here" is pulling this call to this phone (`pull_call`) and it has
     * not connected yet: it reads "Moving call here…", with no ringback.
     */
    val pulling: Boolean = false,
    /** The call's audio stopped arriving and the core is recovering it (`on_media_recovering`). */
    val reconnecting: Boolean = false,
    /** When the call began on the device it moved from, in epoch milliseconds. */
    val originalStartMillis: Long? = null,
    /** The PBX ended this call into a Hold for me wait: show "Holding for you", not a normal end. */
    val heldForYou: Boolean = false,
    /** Hold for me: the wait this ring is for (the far party is back), else null. */
    val holdReturnId: String? = null,
    /** Hold for me: who is back, as the PBX named them. */
    val holdReturnName: String? = null,
    /**
     * The PBX is ringing the user's own call back to them after a move failed (`X-Aria-Returning`).
     * The caller is the far party; the ring says "Your call is coming back".
     */
    val returning: Boolean = false,
    /** When this device joined a hold-return call, in epoch milliseconds; null until then. */
    val joinedAtMillis: Long? = null,
    /** What the PBX said about the caller ID of an incoming carrier call; shown only if the user opted in. */
    val callerVerification: CallerVerification? = null,
    /**
     * The number the user is calling from another device: this call is the PBX ringing this phone so it
     * can place that call. It rings as "Your call to …" and, once answered, reads as a call to it.
     */
    val originateTo: String? = null,
    val videoOffered: Boolean = false,
    val videoRequested: Boolean = false,
) {
    /** The contact's name, else the company directory's, else the name the network sent, else the user part of the URI. */
    val displayName: String
        get() = if (direction == CallDirection.INBOUND || '@' in remoteUri) {
            IncomingCaller(remoteUri, remoteName).title(contactName, company?.displayName)
        } else contactName?.takeIf { it.isNotBlank() }
            ?: company?.displayName?.takeIf { it.isNotBlank() }
            ?: remoteName?.takeIf { it.isNotBlank() }
            ?: remoteUri.removePrefix("sips:").removePrefix("sip:").substringBefore("@")
}

/**
 * Owns the lifecycle of every call (at most [CallWaiting.MAX_CALLS], the
 * core's limit) and keeps three views of each in step: the engine, its
 * Telecom [Connection], and the Compose UI.
 *
 * Calls are keyed by a record key chosen here. Engine events carry the
 * engine's call id and are routed to the record with that id; Telecom
 * callbacks carry the connection and are routed to the record that owns it.
 * The core keeps at most one connected call off hold and reports each hold
 * change as an event, which is mirrored onto that call's connection.
 *
 * Telecom is the only path in and out. Outgoing calls go through
 * [TelecomManager.placeCall], so `onCreateOutgoingConnection` runs and the
 * connection starts the SIP call; incoming pushes go through
 * `addNewIncomingCall`, and the connection's `onShowIncomingCallUi` posts the
 * one incoming-call notification. Engine callbacks
 * ([MobileEventHandler.onCallStateChanged]) are the only source of call state
 * after that — nothing polls.
 *
 * All state lives on the main thread. Engine callbacks arrive on arbitrary
 * threads and are posted there; blocking engine calls run on [engineExecutor].
 */
object CallManager {

    private const val TAG = "CallManager"

    /** Extra carrying our record key through Telecom's outgoing request. */
    const val EXTRA_RECORD_KEY = "com.solutions5060.aria.RECORD_KEY"
    const val EXTRA_LINE = "calling_line"
    const val EXTRA_CALL_TOKEN = "call_token"
    const val EXTRA_CALLER_URI = "caller_uri"
    const val EXTRA_CALLER_NAME = "caller_name"
    const val EXTRA_HOLD_RETURN_ID = "hold_return_id"
    const val EXTRA_HOLD_RETURN_NAME = "hold_return_name"
    const val EXTRA_RETURNING = "returning"
    const val EXTRA_VERIFICATION_RESULT = "caller_verification_result"
    const val EXTRA_VERIFICATION_ATTEST = "caller_verification_attest"
    const val EXTRA_ORIGINATE_TO = "originate_to"
    const val EXTRA_ORIGINATE_ID = "originate_id"

    /** How long "Call Ended" stays on screen before the call screen closes. */
    private const val ENDED_LINGER_MS = 1_000L

    /** A call that was moved to another device says "Moved to …" for this much longer, so it reads. */
    private const val MOVED_LINGER_MS = 1_500L

    /**
     * Ring for at most this long. The engine reports a caller who gives up,
     * so this is only a backstop for a push whose call the gateway lost. The
     * gateway answers an unanswered push with 480 after 30 s, so ringing much
     * past that only rings for a call that no longer exists.
     */
    private const val RING_TIMEOUT_MS = 35_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineExecutor = Executors.newCachedThreadPool()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var appContext: Context

    private val _state = MutableStateFlow<CallUiState?>(null)

    /** The call on screen (see [CallWaiting.foreground]), or null when there is none. */
    val state: StateFlow<CallUiState?> = _state.asStateFlow()

    private val _calls = MutableStateFlow<List<CallUiState>>(emptyList())

    /** Every call, oldest first, including one that just ended and is still on screen. */
    val calls: StateFlow<List<CallUiState>> = _calls.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)

    /** The last call-setup failure, for the dialer to show. */
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<CallNotice?>(null)

    /** Something to tell the user after a call, as a snackbar; cleared with [clearNotice]. */
    val notice: StateFlow<CallNotice?> = _notice.asStateFlow()

    fun clearNotice() {
        _notice.value = null
    }

    private val _actionError = MutableStateFlow<String?>(null)

    /**
     * Why the last in-call action (merge, split, start or stop recording)
     * failed, for the call screen to show; the calls are unchanged. Cleared
     * with [clearActionError].
     */
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    /** Mutable bookkeeping for one call. Main-thread only. */
    private class CallRecord(
        val key: String,
        val direction: CallDirection,
        var remoteUri: String,
        var remoteName: String?,
        /** The SIP URI dialled (outgoing only). */
        val dialUri: String? = null,
        /** The gateway call token (incoming only). */
        val callToken: String? = null,
        val lineId: String? = null,
    ) {
        var callId: String? = null
        var videoRequested = false
        var connection: AriaConnection? = null
        var phase: CallPhase = if (direction == CallDirection.INBOUND) CallPhase.INCOMING else CallPhase.CONNECTING
        var muted = false
        var onHold = false
        val startedAtMillis: Long = System.currentTimeMillis()
        var connectedAtElapsed: Long? = null
        var localHangupRequested = false
        var finished = false
        var audio = AudioRouteState()
        var encrypted: Boolean? = null
        var transferring = false
        var transferError: String? = null
        /** Ended arrived while a transfer was in flight; its result decides why. */
        var endedDuringTransfer = false
        /** makeCallWithId is still running; an Ended now may mean it is about to throw. */
        var dialInFlight = false
        var endedDuringDial = false
        /** acceptIncomingCall is still running; an Ended now may mean it is about to throw. */
        var answerInFlight = false
        /** acceptIncomingCall returned: the engine holds this call, so a hangup must reach it. */
        var accepted = false
        var endedDuringAnswer = false
        /** The core's reason on an Ended held back for a method's result. */
        var deferredEndReason: EndReason? = null
        /** Ends the call as missed if it rings too long; null once it stops ringing. */
        var ringTimeout: Runnable? = null
        var inConference = false
        var recording = false
        /** The WAV the core is writing for this call, until it is sealed. */
        var recordingFile: java.io.File? = null
        var contactName: String? = null
        var company: com.solutions5060.aria.directory.DirectoryEntry? = null
        var codec: String? = null
        var movingFrom: String? = null
        var movedTo: String? = null
        var movedLingered = false
        var finishedAtElapsed: Long? = null
        var originalStartMillis: Long? = null
        var holdReturnId: String? = null
        var holdReturnName: String? = null
        /** The PBX is ringing the user's own call back after a failed move: from the push, or the offer. */
        var returning = false
        var joinedAtMillis: Long? = null
        var callerVerification: CallerVerification? = null
        /** Set when the PBX rang this phone to place a call to this number. */
        var originateTo: String? = null
        /** The marker's id; with [originateTo] it is all a REFER from the gateway must equal before anything is dialed. */
        var originateId: String? = null
        /** The wait for the PBX's REFER after the user answered an originate ring. */
        var originateWatch: kotlinx.coroutines.Job? = null
        /** The incoming-call notification has been posted for this record. */
        var incomingShown = false
        var heldForYou = false
        /** A move was asked for here: stay silent until the offer says whether this INVITE is it. */
        var awaitingMoveOffer = false
        var moveAutoAnswer = false
        /** The PBX's id of the call "Move here" pulls with this record (`pull_call`), else null. */
        var pullId: String? = null
        /** Told how the pull went, once. */
        var pullResult: CompletableDeferred<com.solutions5060.aria.move.PullResult>? = null
        /** The direction of the pulled call as it began, for history; null: [direction]. */
        var historyDirection: CallDirection? = null
        /** The pull reported Connected: the call is here now, whatever happens next. */
        var pullConnected = false
        /** Ended by the PBX because the call moved to another device. */
        var moved = false
        /** Ended by the PBX because no audio arrived from here: the call stayed on [movingFrom]. */
        var stayedElsewhere = false
        /** `on_media_recovering`: the core is recovering this call's audio. */
        var reconnecting = false
    }

    /** Every call by record key, oldest first. Main-thread only. */
    private val records = LinkedHashMap<String, CallRecord>()

    /** The local ringback tone for an outgoing call that is ringing. Main-thread only. */
    private val ringback = RingbackController(
        // Telecom normally has the call in MODE_IN_COMMUNICATION by now; make
        // sure of it so the tone takes the call's route, not the media one.
        // Only when the tone really starts, so a call that fails at once
        // never touches the audio mode.
        ToneGeneratorRingback { SipEngineHolder.audioBridge?.enterCommunicationMode() },
    )

    /** Originate ids already dialed; kept on disk so a relaunch cannot dial one again. */
    private val handledOriginateIds by lazy { com.solutions5060.aria.originate.PrefsHandledOriginateIds(appContext) }

    /** The most recently ended record matching [match] that ended within [MOVED_LABEL_WINDOW_MS]. */
    private fun recentlyFinished(match: (CallRecord) -> Boolean): CallRecord? {
        val now = SystemClock.elapsedRealtime()
        return records.values.lastOrNull {
            it.finished && it.movedTo == null && it.finishedAtElapsed?.let { t -> now - t <= MOVED_LABEL_WINDOW_MS } == true && match(it)
        }
    }

    private fun CallRecord.updateNetworkName(value: String?, fillOnly: Boolean = false): Boolean {
        if (value.isNullOrBlank() || value == remoteName) return false
        if (direction == CallDirection.INBOUND && originateTo == null) {
            val next = IncomingCaller(remoteUri, remoteName).updatedName(value, fillOnly)
            if (next == remoteName) return false
            if (IncomingIdentity(remoteUri, next).isWithheld) {
                contactName = null
                company = null
                holdReturnName = null
            }
            remoteName = next
        } else {
            if (fillOnly && !remoteName.isNullOrBlank()) return false
            remoteName = value
        }
        return true
    }

    private fun liveRecords(): List<CallRecord> = records.values.filter { !it.finished }

    private fun uiStates(): List<CallUiState> = records.values.map { it.toUiState() }

    /** The record behind the call on screen. */
    private fun foregroundRecord(): CallRecord? = CallWaiting.foreground(uiStates())?.let { records[it.key] }

    /** The call ringing here, if any; [callToken], when given, must match it. */
    private fun ringingRecord(callToken: String? = null): CallRecord? =
        liveRecords().firstOrNull {
            it.phase == CallPhase.INCOMING && (callToken == null || callToken == it.callToken)
        }

    private fun recordFor(connection: AriaConnection): CallRecord? =
        records.values.firstOrNull { it.connection === connection && !it.finished }

    private fun armRingTimeout(rec: CallRecord) {
        cancelRingTimeout(rec)
        val timeout = Runnable {
            if (rec.phase != CallPhase.INCOMING || rec.finished) return@Runnable
            finish(rec, EndReason.MISSED)
            // The gateway has given up by now; tell it anyway, so a call it
            // still holds is not left waiting on this device.
            rec.callToken?.takeIf { it.isNotEmpty() }?.let { rejectToken(it, rec.lineId) }
        }
        rec.ringTimeout = timeout
        mainHandler.postDelayed(timeout, RING_TIMEOUT_MS)
    }

    private fun cancelRingTimeout(rec: CallRecord) {
        rec.ringTimeout?.let { mainHandler.removeCallbacks(it) }
        rec.ringTimeout = null
    }

    /** Takes down the incoming-call notification once no call is ringing here. */
    private fun syncIncomingNotifier() {
        if (ringingRecord() == null) IncomingCallNotifier.cancel(appContext)
    }

    /** Pushes already handled; a repeat for the same call must not ring, reject or log it again. */
    private val handledCallTokens = RecentCallTokens()

    /** Ends reported for offered calls before their record existed; main thread only. */
    private val earlyEnds = EarlyEnds()

    fun init(context: Context) {
        appContext = context.applicationContext
        com.solutions5060.aria.move.CallMoveCoordinator.init(appContext)
        com.solutions5060.aria.hold.HoldForMeCoordinator.init(appContext)
    }

    private val videoOffers = VideoOffers()

    private fun CallRecord.offeredVideo() = videoOffers.available(
        callToken,
        phase == CallPhase.INCOMING && !finished && !returning && originateTo == null &&
            movingFrom == null && holdReturnId == null && pullId == null,
    )

    /** `X-Aria-Move` per offered call token (null: the offer carried none). */
    private val offerMoveIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** `X-Aria-Hold-Return` and its name per offered call token (absent: the offer carried none). */
    /** The marker each offer carried (`x_aria_originate`); a ring's own push marker must equal it before anything is dialed. */
    private val offerOriginates = java.util.concurrent.ConcurrentHashMap<String, com.solutions5060.aria.originate.OriginatePush>()

    private val offerHoldReturns = java.util.concurrent.ConcurrentHashMap<String, com.solutions5060.aria.hold.HoldReturnPush>()

    /** How long an INVITE waits, silent, for its offer when a move is pending. */
    private const val MOVE_OFFER_WAIT_MS = 4_000L

    /** How long after a leg ends here a confirmed move may still label it "Moved to …". */
    private const val MOVED_LABEL_WINDOW_MS = 30_000L

    /** Records that the call [callId] (the PBX's id) was moved to [label], for "Moved to …". */
    fun markMoved(callId: String, label: String) {
        // The PBX's call id is not the engine's; the leg that is up here is the one.
        mainHandler.post {
            val rec = liveRecords().firstOrNull {
                it.lineId == null && (it.phase == CallPhase.ACTIVE || it.phase == CallPhase.HELD)
            } ?: recentlyFinished { it.lineId == null }
            rec?.let { it.movedTo = label; publishAll() }
        }
    }

    /** The user asked to move the call with [remoteNumber] to [label]; its end here will say so. */
    fun markMovedForNumber(remoteNumber: String?, label: String) {
        mainHandler.post {
            val matches = { r: CallRecord ->
                r.lineId == null && (remoteNumber == null ||
                    com.solutions5060.aria.move.CallMovePolicy.sameNumber(r.remoteUri, remoteNumber))
            }
            // The PBX hangs this leg up when the move completes, which can be before the confirmation arrives.
            val rec = liveRecords().firstOrNull(matches) ?: recentlyFinished(matches) ?: return@post
            rec.movedTo = label
            publishAll()
        }
    }

    /**
     * Decide an incoming call once its offer is known: ring, ring labelled
     * "Moving call from …", or (for the move this device asked for) answer
     * with no ring, with Telecom told the call is active straight away.
     */
    private fun applyMoveDecision(rec: CallRecord) {
        if (rec.finished || rec.phase != CallPhase.INCOMING) return
        val token = rec.callToken.orEmpty()
        if (rec.lineId != null) return
        val moveId = offerMoveIds[token]
        val pending = com.solutions5060.aria.move.CallMoveCoordinator.pendingMove()
        when (val d = com.solutions5060.aria.move.CallMovePolicy.decide(
            moveId, pending, System.currentTimeMillis(),
            recentlyFailed = com.solutions5060.aria.move.CallMoveCoordinator.recentlyFailed(moveId),
        )) {
            com.solutions5060.aria.move.MoveDecision.Reject -> {
                // The move this device asked for already failed: do not ring it as "Moving call from…".
                rec.awaitingMoveOffer = false
                reject(rec)
            }
            is com.solutions5060.aria.move.MoveDecision.AutoAnswer -> {
                rec.awaitingMoveOffer = false
                rec.moveAutoAnswer = true
                rec.originalStartMillis = d.callStartedAtMillis
                // "Moved from <device>" on the call screen once it is up here.
                rec.movingFrom = com.solutions5060.aria.move.CallMoveCoordinator.movingFromLabel(rec.remoteUri)
                com.solutions5060.aria.move.CallMoveCoordinator.claim(moveId.orEmpty())
                cancelRingTimeout(rec)
                rec.connection?.let { if (it.state != Connection.STATE_ACTIVE) it.setActive() }
                answer(rec)
            }
            com.solutions5060.aria.move.MoveDecision.RingMoving -> {
                rec.movingFrom = com.solutions5060.aria.move.CallMoveCoordinator.movingFromLabel(rec.remoteUri)
                    ?: Txt.get(R.string.move_unknown_device, "another device")
                ringAfterMoveCheck(rec)
            }
            com.solutions5060.aria.move.MoveDecision.Ring -> ringAfterMoveCheck(rec)
        }
    }

    private fun ringAfterMoveCheck(rec: CallRecord) {
        if (!rec.awaitingMoveOffer) {
            publishAll()
            return
        }
        rec.awaitingMoveOffer = false
        rec.connection?.setRinging()
        publishAll()
        showIncoming(rec)
    }

    fun clearError() {
        _error.value = null
    }

    fun clearActionError() {
        _actionError.value = null
    }

    // ── Engine events ───────────────────────────────────────────────────

    /** Installed on every engine by [EngineManager]. */
    val eventHandler: MobileEventHandler = object : MobileEventHandler {
        override fun onRegistrationChanged(deviceId: String, status: String, error: String?) {
            // A new registration may be a new PBX registration id.
            com.solutions5060.aria.move.CallMoveCoordinator.forgetOwnRegistration()
            Log.i(TAG, "Registration $status${error?.let { " ($it)" } ?: ""}")
            com.solutions5060.aria.service.GatewayConnection.onCoreRegistration(appContext, deviceId, status, error)
        }

        override fun onIncomingCall(offer: CallOffer) {
            // Codec discovery runs off the UI thread and only for opted-in video offers.
            val video = if ("m=video " in offer.sdpOffer && VideoOptions.enabled(appContext) &&
                offer.moveId.isNullOrEmpty() && offer.holdReturnId.isNullOrEmpty() &&
                offer.returning == null && offer.originate == null
            ) {
                uniffi.aria_mobile.offeredVideoCodecs(offer.sdpOffer).filter { it in VideoCodecs.supported }
            } else emptyList()
            offer.moveId?.takeIf { it.isNotEmpty() }?.let { offerMoveIds[offer.callToken] = it }
            com.solutions5060.aria.originate.OriginatePush.fromOffer(offer.originate)?.let { offerOriginates[offer.callToken] = it }
            val holdId = offer.holdReturnId?.takeIf { it.isNotEmpty() }
            val holdName = offer.holdReturnName?.takeIf { it.isNotBlank() }
            if (holdId != null || holdName != null) {
                offerHoldReturns[offer.callToken] = com.solutions5060.aria.hold.HoldReturnPush(holdId, holdName)
            }
            mainHandler.post {
                videoOffers.update(offer.callToken, video)
                val rec = records.values.firstOrNull { it.callToken == offer.callToken } ?: return@post
                if (rec.originateTo == null && rec.updateNetworkName(offer.callerName, fillOnly = true)) publishAll()
                offerHoldReturns[offer.callToken]?.takeIf { rec.lineId == null }?.let { hr ->
                    // The offer is the gateway's word; the push may have been first.
                    val wasHoldReturn = rec.holdReturnId != null
                    hr.id?.let { rec.holdReturnId = it }
                    hr.name?.let { rec.holdReturnName = it }
                    publishAll()
                    // Only the offer knew: the heads-up already up must now read "They're back".
                    if (!wasHoldReturn && rec.holdReturnId != null && rec.incomingShown &&
                        rec.phase == CallPhase.INCOMING && !rec.finished
                    ) {
                        showIncoming(rec)
                    }
                }
                // The push did not say the call is coming back (an older gateway), but the offer does.
                // A move or hold return on the same offer keeps its own label.
                if (!rec.returning && offer.returning != null && offer.moveId.isNullOrEmpty() &&
                    ReturningCall.applies(true, rec.holdReturnId, rec.originateTo, rec.movingFrom)
                ) {
                    rec.returning = true
                    publishAll()
                    if (rec.incomingShown && rec.phase == CallPhase.INCOMING && !rec.finished) showIncoming(rec)
                }
                applyMoveDecision(rec)
                publishAll()
            }
        }

        override fun onCallStateChanged(info: CallInfo) {
            mainHandler.post { onEngineCallState(info) }
        }

        override fun onMediaStats(callId: String, stats: MediaStats) {}

        override fun onMediaRecovering(callId: String, recovering: Boolean) {
            // The core plays the reconnecting beep and the chirp when audio is back; the app only shows it.
            mainHandler.post {
                val rec = CallWaiting.recordFor(callId, records.values, { it.callId }, { it.finished }) ?: return@post
                if (rec.finished || rec.reconnecting == recovering) return@post
                rec.reconnecting = recovering
                com.solutions5060.aria.service.DiagLog.log("call", if (recovering) "media recovering" else "media recovered")
                publishAll()
            }
        }

        override fun onError(context: String, message: String) {
            // The message names the call_id, which embeds an incoming call's
            // token, so it is not logged.
            Log.w(TAG, "Engine error in $context")
            if (context == "hangup") {
                // The call ended here, but the gateway did not confirm hanging
                // it up. Not a registration problem; just let the user know.
                mainHandler.post {
                    Toast.makeText(
                        appContext,
                        Txt.get(R.string.call_err_hangup_unconfirmed, "The call ended on this phone, but the other party may still be connected."),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }

        override fun onAuthRequired() {
            // Fired from the core's background work (status polls, heartbeat)
            // when the gateway rejects the token. Renewal runs elsewhere.
            Log.i(TAG, "Gateway asked for a new token")
            EngineManager.onAuthRequired(appContext)
        }
    }

    private fun onEngineCallState(info: CallInfo) {
        // Outgoing ids are chosen before dialling and incoming ids come from
        // the push, so every event can be matched; one without a match is
        // for some other call (or one already finished here).
        val rec = CallWaiting.recordFor(info.callId, records.values, { it.callId }, { it.finished })
        if (rec == null) {
            rememberEarlyEnd(info)
            return
        }

        // A pull's far end is `*11`: it keeps the pulled call's party.
        if (rec.pullId == null) rec.updateNetworkName(info.remoteName)
        if (info.onHold) rec.reconnecting = false
        // The PBX has swapped the legs: from here on a pull is the user's call, ended or not.
        if (info.state == CallState.CONNECTED) rec.pullConnected = true
        rec.muted = info.muted
        rec.onHold = info.onHold
        rec.inConference = info.inConference
        rec.recording = info.recording
        info.codec?.let { rec.codec = it }
        // Every event once connected carries the negotiated encryption, and a
        // change mid-call is re-sent with the state unchanged; the call screen
        // re-evaluates its callout on each published state.
        CallEncryption.reported(info.state, info.encrypted)?.let { rec.encrypted = it }
        if (!rec.finished && RequireEncryption.mustEnd(RequireEncryption.isEnabled(appContext), info.state, info.encrypted)) {
            endForRequiredEncryption(rec)
            return
        }

        if (info.state == CallState.ENDED) {
            info.endReason?.let { rec.deferredEndReason = CallStateMapping.endReasonFor(it) }
            if (CallStateMapping.isConnectionLoss(info.endReason, rec.connectedAtElapsed != null, rec.localHangupRequested)) {
                // A gateway instance died and no other took the call over
                // (the core waits 15 s, or 60 s with no instance answering).
                _notice.value = CallNotice.DROPPED
            }
            // Events arrive asynchronously, before or after the engine method
            // that caused them returns. While one is running its result says
            // why the call ended, so an Ended now waits for that result.
            if (rec.dialInFlight && !rec.localHangupRequested) {
                // makeCallWithId reports Ended and throws, so the user sees
                // why and Telecom gets ERROR, not REMOTE.
                rec.endedDuringDial = true
                // It no longer rings, whatever the dial result turns out to be.
                syncRingback()
                return
            }
            if (rec.answerInFlight && !rec.localHangupRequested) {
                // An accept with an unknown outcome reports Ended and throws.
                rec.endedDuringAnswer = true
                return
            }
            if (rec.transferring) {
                // A successful transfer reports Ended; the result says whether
                // this was the transfer or a hangup that raced it.
                rec.endedDuringTransfer = true
                return
            }
            // A local hangup or decline was finished before this arrived and
            // is ignored above, so nothing is recorded twice.
            finish(
                rec,
                CallStateMapping.endReasonForEngineEnd(
                    localHangupRequested = rec.localHangupRequested,
                    wasAnswered = rec.connectedAtElapsed != null,
                    direction = rec.direction,
                    coreReason = info.endReason,
                    cancelReason = info.cancelReason,
                ),
            )
            return
        }

        if (info.state == CallState.CONNECTED && rec.connectedAtElapsed == null) {
            onConnected(rec)
        }
        CallStateMapping.phaseFor(info.state, info.direction)?.let { rec.phase = it }
        applyTelecom(rec, CallStateMapping.telecomUpdateFor(info.state, info.direction))
        publishAll()
    }

    /**
     * The engine ended an offered call this app has no record of at all yet: a call that ended before its
     * offer was fetched, reported before Telecom created its connection. Kept, so its ring ends at once.
     */
    private fun rememberEarlyEnd(info: CallInfo) {
        if (info.state != CallState.ENDED || info.direction != CallDirection.INBOUND) return
        val token = EarlyEnds.tokenOf(info.callId) ?: return
        if (records.values.any { it.callToken == token }) return
        earlyEnds.put(
            token,
            CallStateMapping.endReasonForEngineEnd(
                localHangupRequested = false,
                wasAnswered = false,
                direction = CallDirection.INBOUND,
                coreReason = info.endReason,
                cancelReason = info.cancelReason,
            ),
        )
    }

    /** Why [rec]'s call ended before it rang, when the engine already said (see [rememberEarlyEnd]); once. */
    private fun earlyEndFor(rec: CallRecord): EndReason? =
        rec.callToken?.takeIf { it.isNotEmpty() }?.let { earlyEnds.take(it) }?.also {
            Log.i(TAG, "Incoming call ended before it rang: $it")
        }

    /**
     * "Require encryption" is on and the call's media is not encrypted: stop
     * sending our audio at once and hang up, and say why. The core has
     * already connected the media when it reports this, so mute goes first,
     * ahead of the hangup's round trip to the gateway.
     */
    private fun endForRequiredEncryption(rec: CallRecord) {
        com.solutions5060.aria.service.DiagLog.log("call", "call ended: encryption required, media not encrypted")
        _notice.value = CallNotice.ENCRYPTION_REQUIRED
        val callId = rec.callId
        if (callId != null) {
            engineExecutor.execute {
                try {
                    PhoneLines.engine(rec.lineId)?.setMute(callId, true)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not mute an unencrypted call: ${e.javaClass.simpleName}")
                }
            }
        }
        hangup(rec)
    }

    private fun onConnected(rec: CallRecord) {
        com.solutions5060.aria.service.DiagLog.log("call", "${rec.direction.name.lowercase()} call connected")
        // CallInfo.duration_secs is not maintained by the core, so the call is
        // timed from here.
        rec.connectedAtElapsed = SystemClock.elapsedRealtime()
        if (rec.holdReturnId != null) rec.joinedAtMillis = System.currentTimeMillis()
        // A moved call keeps counting from when it began on the other device.
        rec.originalStartMillis?.let { start ->
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0)
            rec.connectedAtElapsed = SystemClock.elapsedRealtime() - elapsed
        }
        cancelRingTimeout(rec)
        syncIncomingNotifier()
        val callId = rec.callId ?: return
        // Encryption comes with the call's events (CallInfo.encrypted), as
        // negotiated; see onEngineCallState.
        // Opt-in and a no-op unless the user turned transcription on and a
        // speech model is installed.
        if (OriginateCall.runsPostCallWork(rec.originateTo != null)) {
            scope.launch { CallTranscription.onCallStarted(appContext, callId, rec.lineId) }
        }
    }

    private fun applyTelecom(rec: CallRecord, update: TelecomUpdate) {
        val connection = rec.connection ?: return
        when (update) {
            TelecomUpdate.None -> {}
            TelecomUpdate.Dialing -> if (connection.state != Connection.STATE_DIALING) connection.setDialing()
            TelecomUpdate.Ringing -> if (connection.state != Connection.STATE_RINGING) connection.setRinging()
            TelecomUpdate.Active -> if (connection.state != Connection.STATE_ACTIVE) connection.setActive()
            TelecomUpdate.Hold -> if (connection.state != Connection.STATE_HOLDING) connection.setOnHold()
            is TelecomUpdate.Disconnect -> {
                connection.setDisconnected(DisconnectCause(update.cause, null, null, update.reason))
                connection.destroy()
                rec.connection = null
            }
        }
    }

    // ── Outgoing ───────────────────────────────────────────────────────

    /**
     * Starts an outgoing call through Telecom. Returns a user-facing error, or
     * null when the call is under way.
     */
    fun placeCall(
        context: Context,
        number: String,
        video: Boolean = false,
        lineId: String? = PhoneLines.accounts.value.outboundId,
    ): String? {
        // Before anything else, including the two-call limit: an emergency
        // number always reaches the native dialer, never the gateway.
        if (EmergencyRouting.isEmergency(number)) {
            Log.i(TAG, "Emergency number: handing off to the native dialer")
            return EmergencyRouting.handOff(context, number)
        }
        // A second call is allowed next to an answered one; the core holds
        // the first when this one is dialled (see startOutgoing).
        CallWaiting.outgoingRefusal(uiStates())?.let { return it }
        if (lineId != null && PhoneLines.accounts.value.lines.none {
                it.route == lineId && it.status == com.solutions5060.aria.service.LineStatus.CONNECTED
            }
        ) {
            PhoneLines.retry(lineId)
            return Txt.get(R.string.line_unavailable, "This line is offline. Reconnect or choose another line.")
        }
        if (PhoneLines.engine(lineId) == null) return Txt.get(R.string.call_err_not_connected, "Not connected. Go to Settings and connect first.")
        val credentials = PhoneLines.credentials(context, lineId)
            ?: return Txt.get(R.string.call_err_no_credentials, "Missing SIP credentials. Scan a QR code in Settings.")

        // Normalize: if already a SIP URI, use as-is; otherwise construct one.
        val sipUri = CallStateMapping.dialAddress(number, credentials.domain)
        val rec = CallRecord(
            key = UUID.randomUUID().toString(),
            direction = CallDirection.OUTBOUND,
            remoteUri = sipUri,
            remoteName = null,
            dialUri = sipUri,
            lineId = lineId,
        )
        // Known before dialling, so hangup(id) works at any point, even before
        // makeCallWithId runs (it then never dials).
        rec.videoRequested = video && liveRecords().isEmpty() && VideoOptions.enabled(context) && VideoOptions.dialable(number)
        rec.callId = newOutgoingCallId()
        rec.contactName = ContactNames.nameFor(appContext, sipUri)
        if (lineId == null) rec.company = com.solutions5060.aria.directory.CompanyDirectory.match(appContext, sipUri)
        records[rec.key] = rec
        _error.value = null
        publishAll()
        placeThroughTelecom(context, rec, sipUri)
        return null
    }

    /** Hands [rec] to Telecom, whose connection then dials it; without Telecom when it refuses the account. */
    private fun placeThroughTelecom(context: Context, rec: CallRecord, sipUri: String) {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val extras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, TelecomAccount.handle(context))
            putBundle(
                TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS,
                Bundle().apply {
                    putString(EXTRA_RECORD_KEY, rec.key)
                    putString(EXTRA_LINE, rec.lineId)
                },
            )
        }
        try {
            telecom.placeCall(Uri.fromParts("sip", sipUri.substringAfter(':'), null), extras)
        } catch (e: SecurityException) {
            // Telecom refused the account (disabled or not registered). Still
            // place the call rather than fail it; it just has no system
            // integration.
            Log.w(TAG, "Telecom placeCall refused, calling without it: ${e.message}")
            rec.audio = SpeakerFallback.routes(speaker = false)
            startOutgoing(rec)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Telecom placeCall rejected, calling without it: ${e.message}")
            rec.audio = SpeakerFallback.routes(speaker = false)
            startOutgoing(rec)
        }
    }

    /**
     * "Move here" by pull: places `pull_call` for the PBX's call [call] as an
     * outgoing call that shows the call's party (name, number, where it came
     * from and when it began), never `*11`, on the call screen, in Telecom and
     * in history. Returns how the pull went; a refused pull leaves no trace
     * (no failed call, no history row), since the caller decides what to say.
     */
    suspend fun pullCall(call: com.solutions5060.aria.move.ActiveCall): com.solutions5060.aria.move.PullResult {
        val result = CompletableDeferred<com.solutions5060.aria.move.PullResult>()
        withContext(Dispatchers.Main) { startPull(call, result) }
        return result.await()
    }

    private fun startPull(call: com.solutions5060.aria.move.ActiveCall, result: CompletableDeferred<com.solutions5060.aria.move.PullResult>) {
        CallWaiting.outgoingRefusal(uiStates())?.let {
            result.complete(com.solutions5060.aria.move.PullResult.Failed(IllegalStateException(it)))
            return
        }
        val credentials = EngineManager.savedCredentials(appContext)
        if (SipEngineHolder.engine == null || credentials == null) {
            // No engine to pull with: the move API can still bring the call here.
            result.complete(com.solutions5060.aria.move.PullResult.NothingToPull)
            return
        }
        val number = call.remoteNumber.ifBlank { "unknown" }
        val sipUri = CallStateMapping.dialAddress(number, credentials.domain)
        val rec = CallRecord(
            key = UUID.randomUUID().toString(),
            direction = CallDirection.OUTBOUND,
            remoteUri = sipUri,
            remoteName = call.remoteName?.takeIf { it.isNotBlank() },
            dialUri = sipUri,
        )
        rec.pullId = call.id
        rec.pullResult = result
        rec.historyDirection = if (call.direction.equals("inbound", ignoreCase = true)) CallDirection.INBOUND else CallDirection.OUTBOUND
        rec.movingFrom = call.deviceLabel.takeIf { it.isNotBlank() }
        rec.originalStartMillis = call.startedAtMillis
        rec.callId = newOutgoingCallId()
        rec.contactName = ContactNames.nameFor(appContext, sipUri)
        rec.company = com.solutions5060.aria.directory.CompanyDirectory.match(appContext, sipUri)
        records[rec.key] = rec
        publishAll()
        if (EmergencyRouting.isEmergency(number)) {
            // Telecom would route an emergency number to the native dialer; this call is already up, so keep it here.
            rec.audio = SpeakerFallback.routes(speaker = false)
            startOutgoing(rec)
        } else {
            placeThroughTelecom(appContext, rec, sipUri)
        }
    }

    /** A pull that did not connect: tell [rec]'s caller [result] and drop the record without a trace. */
    private fun endPull(rec: CallRecord, result: com.solutions5060.aria.move.PullResult) {
        rec.pullResult?.complete(result)
        if (!rec.finished) finish(rec, EndReason.LOCAL_HANGUP, quiet = true)
    }

    /** Telecom accepted the outgoing call: bind its connection and dial. */
    fun onOutgoingConnectionCreated(connection: AriaConnection, recordKey: String?) {
        val rec = recordKey?.let { records[it] }
        if (rec == null || rec.finished || rec.direction != CallDirection.OUTBOUND || rec.key != recordKey) {
            // Not ours (a stale request); refuse it rather than leave it hanging.
            connection.setDisconnected(DisconnectCause(DisconnectCause.CANCELED))
            connection.destroy()
            return
        }
        rec.connection = connection
        if (rec.pullId != null) {
            // The system's call UI names the pulled call's party, as the call screen does.
            connection.setCallerDisplayName(rec.displayName(), TelecomManager.PRESENTATION_ALLOWED)
        }
        connection.setDialing()
        startOutgoing(rec)
    }

    /** Telecom refused the outgoing call (e.g. an emergency call is in progress). */
    fun onOutgoingConnectionFailed(recordKey: String?) {
        val rec = recordKey?.let { records[it] } ?: return
        if (rec.finished) return
        if (rec.pullId != null) {
            endPull(rec, com.solutions5060.aria.move.PullResult.Failed(IllegalStateException("Telecom refused the call")))
            return
        }
        _error.value = Txt.get(R.string.call_err_system_refused, "The system could not place the call.")
        finish(rec, EndReason.FAILED)
    }

    private fun startOutgoing(rec: CallRecord) {
        val uri = rec.dialUri ?: return
        val credentials = PhoneLines.credentials(appContext, rec.lineId)
        val engine = PhoneLines.engine(rec.lineId)
        if (credentials == null || engine == null) {
            if (rec.pullId != null) {
                endPull(rec, com.solutions5060.aria.move.PullResult.NothingToPull)
                return
            }
            _error.value = Txt.get(R.string.call_err_not_connected, "Not connected. Go to Settings and connect first.")
            finish(rec, EndReason.FAILED)
            return
        }
        rec.dialInFlight = true
        // Main thread, call not finished: audio may start for this call.
        SipEngineHolder.audioBridge?.beginCall()
        startActiveCallService(rec)
        val callId = rec.callId ?: return
        // Hold the call already up while this one rings, as a phone does; the
        // core would only hold it once this call is answered.
        val requestVideo = rec.videoRequested && liveRecords().size == 1 && VideoOptions.enabled(appContext)
        val toHold = liveRecords()
            .filter { it !== rec && it.connectedAtElapsed != null && !it.onHold }
            .mapNotNull { other -> other.callId?.let { other.lineId to it } }
        engineExecutor.execute {
            try {
                for ((line, heldId) in toHold) holdOther(line, heldId, true)
                // The dialled number is not logged.
                Log.d(TAG, "Placing call")
                // An empty codec list defers to the engine's preferences.
                val pullId = rec.pullId
                if (pullId != null) {
                    engine.pullCall(callId, pullId, credentials, emptyList())
                } else if (requestVideo && VideoCodecs.supported.isNotEmpty()) {
                    engine.makeVideoCallWithId(callId, uri, credentials, emptyList(), VideoCodecs.supported)
                } else {
                    engine.makeCallWithId(callId, uri, credentials, emptyList())
                }
                mainHandler.post {
                    rec.dialInFlight = false
                    rec.pullResult?.complete(com.solutions5060.aria.move.PullResult.Connected)
                    // Connected arrives as an event, before or after this.
                    if (!rec.finished && rec.endedDuringDial) {
                        // Answered and hung up before makeCallWithId returned.
                        finish(rec, rec.deferredEndReason ?: EndReason.REMOTE_HANGUP)
                    }
                }
            } catch (e: Exception) {
                if (rec.pullId != null) {
                    // A refused pull also reports Ended/Failed; it is not a failed call, and the
                    // move coordinator says what happened (or falls back to the move API).
                    Log.i(TAG, "pullCall refused: ${e.javaClass.simpleName}")
                    if (e is MobileException.AuthenticationException) PhoneLines.authRequired(appContext, rec.lineId)
                    mainHandler.post {
                        rec.dialInFlight = false
                        endPull(rec, com.solutions5060.aria.move.MoveHereFlow.classify(e))
                    }
                    return@execute
                }
                val reason = CallStateMapping.endReasonForDialFailure(e)
                if (reason == EndReason.FAILED) {
                    Log.e(TAG, "makeCallWithId failed: ${e.javaClass.simpleName}")
                } else {
                    Log.i(TAG, "Outgoing call cancelled before it was answered")
                }
                if (e is MobileException.AuthenticationException) {
                    // Renew in the background and let the user redial: retrying
                    // here could ring the callee twice.
                    PhoneLines.authRequired(appContext, rec.lineId)
                }
                mainHandler.post {
                    rec.dialInFlight = false
                    if (!rec.finished) {
                        CallStateMapping.dialFailureMessage(e)?.let { _error.value = it }
                        finish(rec, reason)
                    }
                }
            }
        }
    }

    /** Runs [block] on the main thread and waits for it. Never call from the main thread. */
    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(block)
        mainHandler.post(task)
        return task.get()
    }

    // ── Incoming ───────────────────────────────────────────────────────

    /**
     * Reports a pushed call to Telecom, which calls back into
     * [onIncomingConnectionCreated]. Falls back to ringing without Telecom only
     * when Telecom refuses the account, so there is always exactly one
     * incoming-call UI.
     */
    fun reportIncomingCall(
        context: Context,
        callToken: String,
        callerUri: String,
        callerName: String?,
        holdReturnId: String? = null,
        holdReturnName: String? = null,
        callerVerification: CallerVerification? = null,
        originateTo: String? = null,
        originateId: String? = null,
        returning: Boolean = false,
        lineId: String? = null,
    ): Boolean {
        // FCM can deliver the same push twice. A repeat for the ringing (or
        // answered, or just-ended) call would otherwise reach Telecom as a
        // second call and be rejected as busy, taking the real call with it.
        if (!handledCallTokens.claim(callToken)) {
            Log.i(TAG, "Ignoring a repeated push for a call already handled")
            return false
        }
        val extras = Bundle().apply {
            putString(EXTRA_CALL_TOKEN, callToken)
            putString(EXTRA_LINE, lineId)
            putString(EXTRA_CALLER_URI, callerUri)
            putString(EXTRA_CALLER_NAME, callerName)
            putString(EXTRA_HOLD_RETURN_ID, holdReturnId)
            putString(EXTRA_HOLD_RETURN_NAME, holdReturnName)
            putBoolean(EXTRA_RETURNING, returning)
            putString(EXTRA_VERIFICATION_RESULT, callerVerification?.result?.wire)
            putString(EXTRA_VERIFICATION_ATTEST, callerVerification?.attest)
            putString(EXTRA_ORIGINATE_TO, originateTo)
            putString(EXTRA_ORIGINATE_ID, originateId)
            putParcelable(
                TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                Uri.fromParts("sip", callerUri.removePrefix("sip:"), null),
            )
        }
        try {
            context.getSystemService(TelecomManager::class.java)
                .addNewIncomingCall(TelecomAccount.handle(context), extras)
        } catch (e: Exception) {
            Log.e(TAG, "Telecom addNewIncomingCall failed, ringing without it: $e")
            mainHandler.post {
                val rec = createIncomingRecord(extras) ?: return@post
                rec.audio = SpeakerFallback.routes(speaker = false)
                earlyEndFor(rec)?.let { finish(rec, it); return@post }
                showIncoming(rec)
            }
        }
        return true
    }

    /** Telecom created the incoming connection. Returns false when we are busy. */
    fun onIncomingConnectionCreated(connection: AriaConnection, extras: Bundle?): Boolean {
        val rec = createIncomingRecord(extras ?: Bundle()) ?: return false
        rec.connection = connection
        // Answered elsewhere (or the caller gave up) before the offer could be fetched: it never rings, and ends
        // once Telecom has the connection (it is still being created here).
        earlyEndFor(rec)?.let { reason ->
            mainHandler.post { finish(rec, reason) }
            return true
        }
        val token = rec.callToken.orEmpty()
        if (rec.lineId == null && com.solutions5060.aria.move.CallMoveCoordinator.mayWaitForMove(rec.remoteUri)) {
            // A move to this device is on its way and this call is from the
            // far party being moved: do not ring until the offer says whether
            // it is the move. If the offer is slow, ring. Any other call rings now.
            rec.awaitingMoveOffer = true
            if (offerMoveIds.containsKey(token)) {
                applyMoveDecision(rec)
            } else {
                mainHandler.postDelayed({
                    if (rec.awaitingMoveOffer && !rec.finished && rec.phase == CallPhase.INCOMING) ringAfterMoveCheck(rec)
                }, MOVE_OFFER_WAIT_MS)
            }
            return true
        }
        connection.setRinging()
        if (offerMoveIds.containsKey(token)) applyMoveDecision(rec)
        return true
    }

    /** Telecom refused the incoming call (another call is up somewhere). */
    fun onIncomingConnectionFailed(extras: Bundle?) {
        val token = extras?.getString(EXTRA_CALL_TOKEN) ?: return
        // Never decline a call already here.
        if (token.isNotEmpty() && records.values.any { it.callToken == token }) return
        Log.w(TAG, "Telecom refused incoming call; declining as busy")
        val callerUri = extras.getString(EXTRA_CALLER_URI) ?: Txt.get(R.string.caller_unknown, "Unknown")
        if (filesBusyMiss(extras, callerUri)) {
            recordHistory(
                remoteUri = callerUri,
                remoteName = extras.getString(EXTRA_CALLER_NAME),
                direction = CallDirection.INBOUND,
                startedAtMillis = System.currentTimeMillis(),
                durationSeconds = 0,
                reason = EndReason.MISSED,
                onAnotherCall = true,
                lineId = extras.getString(EXTRA_LINE),
            )
        }
        rejectToken(token, extras.getString(EXTRA_LINE))
    }

    /**
     * Whether a ring turned away busy is filed as missed: never the originate ring (plumbing), and a round
     * of a call coming back only once per far party in [ReturningCall.MISSED_WINDOW_MS].
     */
    private fun filesBusyMiss(extras: Bundle, callerUri: String): Boolean {
        if (!OriginateCall.recordsHistory(extras.getString(EXTRA_ORIGINATE_TO) != null)) return false
        val returning = ReturningCall.applies(
            extras.getBoolean(EXTRA_RETURNING, false), extras.getString(EXTRA_HOLD_RETURN_ID),
            extras.getString(EXTRA_ORIGINATE_TO), null,
        )
        return !returning || ReturningCall.missedRows.claim(callerUri)
    }

    private fun createIncomingRecord(extras: Bundle): CallRecord? {
        val token = extras.getString(EXTRA_CALL_TOKEN).orEmpty()
        val callerUri = extras.getString(EXTRA_CALLER_URI) ?: Txt.get(R.string.caller_unknown, "Unknown")
        val callerName = extras.getString(EXTRA_CALLER_NAME)
        if (token.isNotEmpty() && records.values.any { it.callToken == token }) {
            // A call already here (ringing, answered or just ended), reported
            // again: neither a new call nor a busy one.
            Log.i(TAG, "Ignoring a second report of a call already here")
            return null
        }
        if (CallWaiting.shouldRejectIncomingAsBusy(uiStates())) {
            // Two calls already (the core's limit), or another call is still
            // ringing, dialling or being answered: this caller gets busy and
            // a missed entry, and Telecom a failed connection (BUSY).
            // The originate ring is plumbing, never a missed call; a round of a call coming back is filed once.
            if (filesBusyMiss(extras, callerUri)) {
                recordHistory(
                    callerUri, callerName, CallDirection.INBOUND, System.currentTimeMillis(), 0, EndReason.MISSED,
                    onAnotherCall = CallWaiting.busyOnAnotherCall(uiStates()),
                    lineId = extras.getString(EXTRA_LINE),
                )
            }
            if (token.isNotEmpty()) rejectToken(token, extras.getString(EXTRA_LINE))
            return null
        }
        val rec = CallRecord(
            key = UUID.randomUUID().toString(),
            direction = CallDirection.INBOUND,
            remoteUri = callerUri,
            remoteName = callerName,
            callToken = token,
            lineId = extras.getString(EXTRA_LINE),
        )
        rec.holdReturnId = extras.getString(EXTRA_HOLD_RETURN_ID)?.takeIf { rec.lineId == null && it.isNotEmpty() }
        rec.holdReturnName = extras.getString(EXTRA_HOLD_RETURN_NAME)?.takeIf { rec.lineId == null && it.isNotBlank() }
        rec.callerVerification = CallerVerification.of(
            extras.getString(EXTRA_VERIFICATION_RESULT), extras.getString(EXTRA_VERIFICATION_ATTEST),
        )
        // Both or neither: a ring with half a marker is an ordinary call.
        val marker = com.solutions5060.aria.originate.OriginatePush.from(
            mapOf(
                com.solutions5060.aria.originate.OriginatePush.KEY_ID to extras.getString(EXTRA_ORIGINATE_ID).orEmpty(),
                com.solutions5060.aria.originate.OriginatePush.KEY_TO to extras.getString(EXTRA_ORIGINATE_TO).orEmpty(),
            ),
        )
        rec.originateTo = marker?.to
        rec.originateId = marker?.id
        rec.returning = ReturningCall.applies(
            extras.getBoolean(EXTRA_RETURNING, false), rec.holdReturnId, rec.originateTo, rec.movingFrom,
        )
        // The engine names an offered call after its token, so a caller who
        // hangs up before we answer can be matched before accept.
        if (token.isNotEmpty()) rec.callId = "incoming-$token"
        // Respect withheld numbers before a directory match can reveal a name or photo.
        IncomingCaller(callerUri, callerName).number?.let { number ->
            rec.contactName = ContactNames.nameFor(appContext, number)
            if (rec.originateTo == null && rec.lineId == null) {
                rec.company = com.solutions5060.aria.directory.CompanyDirectory.match(appContext, number)
            }
        }
        // The PBX's own display text for this ring is not the far party's name: the far party is the number
        // being called, which the title shows as "Your call to …".
        rec.originateTo?.let { rec.remoteName = com.solutions5060.aria.originate.OriginateCall.shownNumber(it) }
        records[rec.key] = rec
        armRingTimeout(rec)
        publishAll()
        return rec
    }

    /** Telecom asked us to show our ringing UI (self-managed calls draw their own). */
    fun onShowIncomingCallUi(connection: AriaConnection) {
        val rec = recordFor(connection) ?: return
        if (rec.phase != CallPhase.INCOMING || rec.awaitingMoveOffer || rec.moveAutoAnswer) return
        showIncoming(rec)
    }

    private fun showIncoming(rec: CallRecord) {
        rec.incomingShown = true
        // Next to another call this is call waiting: a quieter alert, since
        // the user is already on the phone.
        val waiting = liveRecords().any { it !== rec }
        val label = rec.originateTo?.let { Txt.get(R.string.originate_ringing, "Your call to %1\$s", rec.displayName()) }
            ?: rec.movingFrom?.let { Txt.get(R.string.move_incoming_from, "Moving call from %1\$s", it) }
            // The far party of a Hold for me wait is back; the push alone says so. Once the wait is
            // known, a Rejoin now or final ring is labelled with the plain name: nobody is back.
            ?: rec.holdReturnId?.let { holdId ->
                com.solutions5060.aria.hold.HoldReturn.label(
                    Txt.get(R.string.ui_hold_theyre_back, "They're back — %1\$s"),
                    rec.toUiState(),
                    com.solutions5060.aria.hold.HoldForMeCoordinator.waitForHoldReturn(holdId)?.ringReason,
                )
            }
        val badge = CallerVerificationSetting.badgeToShow(CallerVerificationSetting.isEnabled(appContext), rec.callerVerification)
        // A colleague's photo, when it is on the device already; a personal contact's name wins over it.
        val company = rec.company?.takeIf { rec.contactName.isNullOrBlank() }
        val photo = company?.let {
            com.solutions5060.aria.directory.CompanyDirectory.cachedBitmap(appContext, it, com.solutions5060.aria.directory.DirectoryRepository.MEDIUM)
        }
        if (company != null && photo == null) {
            com.solutions5060.aria.directory.CompanyDirectory.prefetch(appContext, company, com.solutions5060.aria.directory.DirectoryRepository.MEDIUM)
        }
        // A call coming back after a failed move: the far party by name, under "Your call is coming back".
        val comingBack = if (label == null && rec.toUiState().returning) {
            Txt.get(R.string.call_coming_back, "Your call is coming back")
        } else {
            null
        }
        val call = rec.toUiState()
        val title = label ?: call.displayName
        val number = IncomingCaller(call.remoteUri, call.remoteName).formattedNumber
            ?.takeIf { label == null && it != title }
        IncomingCallNotifier.show(
            appContext, rec.key, title, rec.callToken ?: "", waiting,
            verification = badge?.let { CallerBadges.label(it) },
            photo = photo,
            text = listOfNotNull(comingBack ?: number, IncomingCaller.receiving(call.lineLabel))
                .joinToString(" · ").ifEmpty { null },
        )
    }

    /**
     * Answer the ringing call. [callToken], when given, must match it. Any
     * call already up is put on hold by the core when this one connects.
     */
    fun answer(callToken: String? = null) {
        ringingRecord(callToken)?.let { answer(it) }
    }

    /** Answer the ringing call with record [key] (the one the screen showed). */
    fun answerByKey(key: String, video: Boolean = false) {
        records[key]?.let { answer(it, video) }
    }

    /** Telecom (a headset, a watch, the car) answered [connection]. */
    fun answer(connection: AriaConnection) {
        recordFor(connection)?.let { answer(it) }
    }

    /** Hang up every other call, then answer the ringing call with record [key]. */
    fun endOthersAndAnswer(key: String) {
        val rec = records[key]?.takeIf { it.phase == CallPhase.INCOMING && !it.finished } ?: return
        liveRecords().filter { it !== rec }.forEach { hangup(it) }
        answer(rec)
    }

    private fun answer(rec: CallRecord, video: Boolean = false) {
        if (rec.phase != CallPhase.INCOMING || rec.finished) return
        val token = rec.callToken ?: return
        val codecs = if (video && liveRecords().size == 1 && VideoOptions.enabled(appContext)) {
            rec.offeredVideo()
        } else emptyList()
        rec.videoRequested = codecs.isNotEmpty()
        videoOffers.forget(token)
        cancelRingTimeout(rec)
        rec.phase = CallPhase.CONNECTING
        syncIncomingNotifier()
        publishAll()
        // Now, while the user's answer still counts as foreground use; see
        // IncomingCallService for why the microphone type depends on it. The originate leg has no audio.
        val usesAudio = OriginateCall.usesAudio(rec.originateTo != null)
        if (usesAudio) startActiveCallService(rec)
        // The native core holds a second call within one engine. Coordinate different lines here.
        val other = liveRecords().firstOrNull {
            it.lineId != rec.lineId && it.connectedAtElapsed != null && !it.onHold && usesAudio
        }?.let { active -> active.callId?.let { active.lineId to it } }

        engineExecutor.execute {
            try {
                // A push can start this process with no engine; build it from
                // the saved account before accepting.
                val engine = PhoneLines.ensure(appContext, rec.lineId)
                    ?: throw IllegalStateException("Not connected")
                // Let audio start for this call, unless it was hung up while
                // the engine was being built. Checked on the main thread, where
                // finish() runs, so the two cannot interleave.
                val stillWanted = onMain {
                    if (!rec.finished) {
                        if (usesAudio) SipEngineHolder.audioBridge?.beginCall()
                        rec.answerInFlight = true
                    }
                    !rec.finished
                }
                if (!stillWanted) {
                    // Nothing was accepted yet: decline rather than answer and hang up.
                    PhoneLines.withAuthRetry(appContext, rec.lineId) { engine.rejectIncomingCall(token) }
                    return@execute
                }
                // An empty codec list defers to the engine's preferences.
                other?.let { holdOther(it.first, it.second, true) }
                val info = PhoneLines.withAuthRetry(appContext, rec.lineId) {
                    if (codecs.isEmpty()) engine.acceptIncomingCall(token, emptyList())
                    else engine.acceptVideoCall(token, emptyList(), codecs)
                }
                mainHandler.post {
                    rec.answerInFlight = false
                    rec.accepted = true
                    // Also when the leg already ended during the accept: the PBX hangs up right after its REFER.
                    if (com.solutions5060.aria.originate.OriginateCall.watchAfterAnswer(rec.originateId != null, rec.localHangupRequested)) {
                        watchForOriginateRefer(rec, token)
                    }
                    if (rec.finished) {
                        // Hung up while the accept was in flight: the engine
                        // only holds the call now, so end it now.
                        engineExecutor.execute { hangupLate(info.callId, rec.lineId) }
                    } else if (rec.endedDuringAnswer) {
                        // Connected and hung up before the accept returned.
                        finish(rec, rec.deferredEndReason ?: EndReason.REMOTE_HANGUP)
                    }
                }
            } catch (e: Exception) {
                other?.let { runCatching { holdOther(it.first, it.second, false) } }
                Log.e(TAG, "Failed to accept call: ${e.javaClass.simpleName}")
                if (CallStateMapping.acceptFailureNeedsReject(e)) {
                    // Refused: the call is still offered and the caller still
                    // hears it ring. Timeout/NetworkError are resolved by the core.
                    try {
                        PhoneLines.engine(rec.lineId)?.rejectIncomingCall(token)
                    } catch (r: Exception) {
                        Log.w(TAG, "Could not decline after a failed answer: ${r.javaClass.simpleName}")
                    }
                }
                mainHandler.post {
                    rec.answerInFlight = false
                    if (!rec.finished) {
                        // Answered on another device, or the caller gave up, as the user tapped Answer: the
                        // gateway then refuses the accept, but the call ended for that reason, not this failure.
                        val ended = CallStateMapping.endAfterFailedAnswer(rec.endedDuringAnswer, rec.deferredEndReason)
                        if (ended != null) {
                            finish(rec, ended)
                        } else {
                            _error.value = Txt.get(R.string.call_err_answer_failed, "Failed to answer: %1\$s", e.message ?: e.javaClass.simpleName)
                            finish(rec, EndReason.FAILED)
                        }
                    }
                }
            }
        }
    }

    /**
     * The user answered an originate ring: wait for the gateway to report the PBX's REFER, then place an
     * ordinary outgoing call to exactly that number, once per id. Nothing is dialed on the ring's own fields.
     */
    private fun watchForOriginateRefer(rec: CallRecord, callToken: String) {
        val push = rec.originateId?.let { id -> rec.originateTo?.let { to -> com.solutions5060.aria.originate.OriginatePush(id, to) } }
        if (push == null) {
            Log.w(TAG, "Originate: the ring carries no usable marker; nothing dialed")
            _error.value = Txt.get(R.string.originate_err_not_placed, "Could not place the call")
            return
        }
        val watcher = com.solutions5060.aria.originate.OriginateReferWatcher(
            fetch = { fetchOriginateRefer(callToken, rec.lineId) },
            handled = handledOriginateIds,
            pause = { kotlinx.coroutines.delay(it) },
            isEmergency = EmergencyRouting::isEmergency,
        )
        rec.originateWatch = AppScope.scope.launch {
            // The offer's marker may not be cached yet if the user answered first; the watcher waits for it
            // within its deadline and still refuses a marker that disagrees with the ring's.
            val outcome = watcher.await(push) { offerOriginates[callToken] }
            onMain {
                // The user ended the leg before the REFER came: they no longer want the call.
                if (rec.localHangupRequested) return@onMain
                // The PBX hangs up its leg right after the REFER, so the leg may already be over; end it if not.
                if (!rec.finished) {
                    finish(rec, EndReason.REMOTE_HANGUP)
                    rec.callId?.let { id2 -> engineExecutor.execute { safeHangup(id2, rec.lineId) } }
                }
                if (outcome is com.solutions5060.aria.originate.ReferOutcome.Dial) {
                    placeCall(appContext, outcome.to, lineId = rec.lineId)?.let { _error.value = it }
                } else {
                    Log.w(TAG, "Originate: nothing dialed ($outcome)")
                    _error.value = Txt.get(R.string.originate_err_not_placed, "Could not place the call")
                }
            }
        }
    }

    /**
     * One poll of the gateway's status through the core, which owns the request, its auth and the check
     * against the accepted offer. Run apart from the caller so the watcher's elapsed-time deadline still
     * holds while the blocking request is in flight; a result that arrives late is dropped with it.
     */
    private suspend fun fetchOriginateRefer(callToken: String, lineId: String?): com.solutions5060.aria.originate.OriginatePush? {
        val engine = PhoneLines.engine(lineId) ?: throw IllegalStateException("Not connected")
        val request = AppScope.scope.async(kotlinx.coroutines.Dispatchers.IO) { engine.fetchOriginateRefer(callToken) }
        val refer = request.await() ?: return null
        return com.solutions5060.aria.originate.OriginatePush.from(
            mapOf(
                com.solutions5060.aria.originate.OriginatePush.KEY_ID to refer.id,
                com.solutions5060.aria.originate.OriginatePush.KEY_TO to refer.to,
            ),
        ) ?: throw uniffi.aria_mobile.MobileException.InvalidState("Unusable originate refer")
    }

    /** Decline the ringing call. [callToken], when given, must match it. */
    fun reject(callToken: String? = null) {
        ringingRecord(callToken)?.let { reject(it) }
    }

    /** Decline the ringing call with record [key]. */
    fun rejectByKey(key: String) {
        records[key]?.let { reject(it) }
    }

    /** Telecom declined [connection]. */
    fun reject(connection: AriaConnection) {
        recordFor(connection)?.let { reject(it) }
    }

    private fun reject(rec: CallRecord) {
        if (rec.phase != CallPhase.INCOMING || rec.finished) return
        finish(rec, EndReason.REJECTED)
        rec.callToken?.let { rejectToken(it, rec.lineId) }
    }

    private fun rejectToken(token: String, lineId: String?) {
        engineExecutor.execute {
            try {
                val engine = PhoneLines.ensure(appContext, lineId)
                if (engine != null) PhoneLines.withAuthRetry(appContext, lineId) { engine.rejectIncomingCall(token) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to reject call: ${e.message}")
            }
        }
    }

    // ── In-call controls ─────────────────────────────────────────────────

    /** Hang up (or cancel, or decline) the call on screen. */
    fun hangup() {
        foregroundRecord()?.let { hangup(it) }
    }

    /** Hang up the call with record [key]. */
    fun hangup(key: String) {
        records[key]?.let { hangup(it) }
    }

    /** Telecom ended [connection] (a headset button, the system). */
    fun hangup(connection: AriaConnection) {
        recordFor(connection)?.let { hangup(it) }
    }

    private fun hangup(rec: CallRecord) {
        if (rec.finished) return
        if (rec.phase == CallPhase.INCOMING) {
            reject(rec)
            return
        }
        rec.localHangupRequested = true
        rec.originateWatch?.cancel()
        val callId = rec.callId
        // hangup never waits on the gateway, so the call ends here at once;
        // the Ended it reports is then ignored. A pull given up before it
        // connected was never a call here: no history row.
        finish(rec, EndReason.LOCAL_HANGUP, quiet = rec.pullId != null && !rec.pullConnected)
        val accepted = rec.accepted || rec.connectedAtElapsed != null
        if (callId == null || !CallWaiting.hangupReachesEngine(rec.direction, true, accepted)) {
            // An answer still in flight: answer() hangs the call up when the
            // accept returns (or declines it if the accept has not started).
            return
        }
        // Valid at any point for an outgoing call, even before makeCallWithId
        // runs: the core then never dials, and cancels a ringing call.
        engineExecutor.execute { safeHangup(callId, rec.lineId) }
    }

    fun setMuted(muted: Boolean) {
        foregroundRecord()?.let { setMuted(it, muted) }
    }

    /** Mute the call with record [key]: the screen names the call it showed when tapped. */
    fun setMuted(key: String, muted: Boolean) {
        records[key]?.let { setMuted(it, muted) }
    }

    private fun setMuted(rec: CallRecord, muted: Boolean) {
        if (rec.finished) return
        val callId = rec.callId ?: return
        rec.muted = muted
        publishAll()
        engineExecutor.execute {
            try {
                PhoneLines.engine(rec.lineId)?.let { engine -> PhoneLines.withAuthRetry(appContext, rec.lineId) { engine.setMute(callId, muted) } }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to set mute: $e")
            }
        }
    }

    /** Hold or resume the call on screen. */
    fun setHold(onHold: Boolean) {
        foregroundRecord()?.let { setHold(it, onHold) }
    }

    /** Hold or resume the call with record [key]. */
    fun setHold(key: String, onHold: Boolean) {
        records[key]?.let { setHold(it, onHold) }
    }

    /** Telecom asked to hold or resume [connection] (Bluetooth, Android Auto, the system). */
    fun setHold(connection: AriaConnection, onHold: Boolean) {
        recordFor(connection)?.let { setHold(it, onHold) }
    }

    /** Bring the held call with record [key] back, holding whichever call is active. */
    fun swapTo(key: String) {
        // The core refuses a swap while conferenced; Split first.
        if (!Conference.canSwap(uiStates())) return
        records[key]?.let { setHold(it, false) }
    }

    private fun holdOther(lineId: String?, id: String, held: Boolean) {
        val engine = checkNotNull(PhoneLines.engine(lineId))
        PhoneLines.withAuthRetry(appContext, lineId) { engine.setHold(id, held) }
    }

    private fun setHold(rec: CallRecord, onHold: Boolean) {
        val callId = rec.callId ?: return
        if (rec.finished || rec.connectedAtElapsed == null) return
        val action: (engine: uniffi.aria_mobile.AriaMobileEngine) -> Unit = if (onHold) {
            { engine -> engine.setHold(callId, true) }
        } else {
            val states = uiStates()
            val target = states.firstOrNull { it.key == rec.key } ?: return
            val active = states.firstOrNull { it.key != rec.key && it.phase == CallPhase.ACTIVE }
            when (val resume = CallWaiting.resumeAction(target, active) ?: return) {
                is CallWaiting.ResumeAction.Swap -> { engine ->
                    if (active?.lineId == rec.lineId) engine.swapCalls(resume.activeCallId, resume.heldCallId)
                    else {
                        holdOther(active?.lineId, resume.activeCallId, true)
                        try {
                            engine.setHold(resume.heldCallId, false)
                        } catch (e: Exception) {
                            runCatching { holdOther(active?.lineId, resume.activeCallId, false) }
                            throw e
                        }
                    }
                }
                is CallWaiting.ResumeAction.Resume -> { engine -> engine.setHold(resume.callId, false) }
            }
        }
        engineExecutor.execute {
            try {
                // Emits OnHold / Connected for each call whose hold changed,
                // which updates Telecom and the UI.
                PhoneLines.engine(rec.lineId)?.let { engine -> PhoneLines.withAuthRetry(appContext, rec.lineId) { action(engine) } }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to set hold: ${e.javaClass.simpleName}")
            }
        }
    }

    fun sendDtmf(digit: String) {
        foregroundRecord()?.let { sendDtmf(it, digit) }
    }

    /** Send a DTMF digit on the call with record [key]. */
    fun sendDtmf(key: String, digit: String) {
        records[key]?.let { sendDtmf(it, digit) }
    }

    /** Telecom asked [connection] to play a DTMF tone. */
    fun sendDtmf(connection: AriaConnection, digit: String) {
        recordFor(connection)?.let { sendDtmf(it, digit) }
    }

    private fun sendDtmf(rec: CallRecord, digit: String) {
        if (rec.finished) return
        val callId = rec.callId ?: return
        engineExecutor.execute {
            try {
                PhoneLines.engine(rec.lineId)?.let { engine -> PhoneLines.withAuthRetry(appContext, rec.lineId) { engine.sendDtmf(callId, digit) } }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send DTMF: $e")
            }
        }
    }

    // ── Transfer ──────────────────────────────────────────────────────

    /**
     * Blind-transfers the connected call to [target]. On success the engine
     * ends the call and the screen closes; on failure the call stays up and
     * [CallUiState.transferError] says why.
     */
    fun transfer(target: String) {
        foregroundRecord()?.let { transfer(it, target) }
    }

    /** Blind-transfers the call with record [key]. */
    fun transfer(key: String, target: String) {
        records[key]?.let { transfer(it, target) }
    }

    private fun transfer(rec: CallRecord, target: String) {
        val callId = rec.callId ?: return
        if (rec.finished || rec.transferring || rec.connectedAtElapsed == null) return
        val dial = CallStateMapping.normalizeTransferTarget(target)
        if (dial.isEmpty()) {
            rec.transferError = Txt.get(R.string.call_err_enter_transfer_target, "Enter a number to transfer to.")
            publishAll()
            return
        }
        rec.transferring = true
        rec.endedDuringTransfer = false
        rec.transferError = null
        publishAll()

        engineExecutor.execute {
            val failure = try {
                val engine = PhoneLines.engine(rec.lineId) ?: throw IllegalStateException("Not connected")
                PhoneLines.withAuthRetry(appContext, rec.lineId) { engine.transferCall(callId, dial) }
                null
            } catch (e: Exception) {
                Log.w(TAG, "Transfer failed: ${e.javaClass.simpleName}: ${e.message}")
                e
            }
            mainHandler.post { onTransferResult(rec, failure) }
        }
    }

    private fun onTransferResult(
        rec: CallRecord,
        failure: Exception?,
        message: (Throwable) -> String = CallStateMapping::transferErrorMessage,
    ) {
        rec.transferring = false
        if (rec.finished) return
        if (failure == null) {
            finish(rec, EndReason.TRANSFERRED)
            return
        }
        if (rec.endedDuringTransfer) {
            // The call ended another way while the transfer was attempted.
            finish(rec, rec.deferredEndReason ?: EndReason.REMOTE_HANGUP)
            return
        }
        rec.transferError = message(failure)
        publishAll()
    }

    /**
     * Consult first: places a call to [target] from the answered call on
     * screen (incoming or outgoing), which the core holds. Once it is answered, "Complete
     * transfer" ([transferAttended]) joins the two.
     */
    fun consult(target: String) {
        foregroundRecord()?.let { consult(it, target) }
    }

    /** Consult first from the call with record [key]. */
    fun consult(key: String, target: String) {
        records[key]?.let { consult(it, target) }
    }

    private fun consult(rec: CallRecord, target: String) {
        if (rec.finished || rec.transferring) return
        val states = uiStates()
        val ui = states.firstOrNull { it.key == rec.key } ?: return
        if (!CallWaiting.canConsult(ui, states)) return
        val dial = CallStateMapping.normalizeTransferTarget(target)
        rec.transferError = if (dial.isEmpty()) Txt.get(R.string.call_err_enter_number, "Enter a number to call.") else placeCall(appContext, dial, lineId = rec.lineId)
        publishAll()
    }

    /**
     * Joins the two connected calls ([CallWaiting.attendedTransferPair]),
     * whichever way each went. On success the core ends both (Transferred) and they are logged
     * as transferred; on failure both stay up and each says why.
     */
    fun transferAttended() {
        val pair = CallWaiting.attendedTransferPair(uiStates()) ?: return
        val transferred = records[pair.transferred.key] ?: return
        val consult = records[pair.consult.key] ?: return
        val both = listOf(transferred, consult)
        if (both.any { it.finished || it.transferring }) return
        val callId = transferred.callId ?: return
        val consultId = consult.callId ?: return
        both.forEach {
            it.transferring = true
            it.endedDuringTransfer = false
            it.transferError = null
        }
        publishAll()

        engineExecutor.execute {
            val failure = try {
                val engine = PhoneLines.engine(transferred.lineId) ?: throw IllegalStateException("Not connected")
                PhoneLines.withAuthRetry(appContext, transferred.lineId) { engine.transferAttended(callId, consultId) }
                null
            } catch (e: Exception) {
                Log.w(TAG, "Attended transfer failed: ${e.javaClass.simpleName}")
                e
            }
            mainHandler.post {
                both.forEach { rec ->
                    val partner = if (rec === transferred) consult else transferred
                    onTransferResult(rec, failure) { e ->
                        CallWaiting.attendedTransferErrorMessage(e, partner.finished || partner.endedDuringTransfer)
                    }
                }
            }
        }
    }

    fun clearTransferError() {
        var changed = false
        records.values.forEach {
            if (it.transferError != null) {
                it.transferError = null
                changed = true
            }
        }
        if (changed) publishAll()
    }

    // ── Conference ──────────────────────────────────────────────────────

    /**
     * Merges the two connected calls into a local three-way conference
     * (`conference_merge`). Both come off hold and report
     * [CallUiState.inConference]. Returns why not when there is no pair to
     * merge; an engine failure is reported through [actionError].
     */
    fun mergeCalls(): String? {
        if (com.solutions5060.aria.fixtures.Fixtures.active) return fixtureMerge()
        val pair = Conference.mergePair(uiStates()) ?: return Txt.get(R.string.call_err_merge_needs_two, "Merge needs two connected calls.")
        val a = pair.first.callId ?: return null
        val b = pair.second.callId ?: return null
        _actionError.value = null
        engineExecutor.execute {
            try {
                val engine = PhoneLines.engine(pair.first.lineId) ?: throw IllegalStateException("Not connected")
                // Local mixing only (no gateway request); events update both calls.
                engine.conferenceMerge(a, b)
            } catch (e: Exception) {
                Log.w(TAG, "Merge failed: ${e.javaClass.simpleName}")
                mainHandler.post { _actionError.value = Txt.get(R.string.call_err_merge_failed, "The calls could not be merged.") }
            }
        }
        return null
    }

    /**
     * Ends the conference, keeping both calls (`conference_split`): the newer
     * one stays connected, the older goes on hold. Returns why not when there
     * is no conference.
     */
    fun splitConference(): String? {
        if (com.solutions5060.aria.fixtures.Fixtures.active) return fixtureSplit()
        if (!Conference.canSplit(uiStates())) return Txt.get(R.string.call_err_no_conference, "There is no conference to split.")
        val lineId = liveRecords().firstOrNull { it.inConference }?.lineId
        _actionError.value = null
        engineExecutor.execute {
            try {
                val engine = PhoneLines.engine(lineId) ?: throw IllegalStateException("Not connected")
                engine.conferenceSplit()
            } catch (e: Exception) {
                Log.w(TAG, "Split failed: ${e.javaClass.simpleName}")
                mainHandler.post { _actionError.value = Txt.get(R.string.call_err_split_failed, "The conference could not be split.") }
            }
        }
        return null
    }

    // ── Recording ───────────────────────────────────────────────────────

    /** Whether the user still has to confirm the recording notice ([RecordingConsent]). */
    fun recordingConsentNeeded(): Boolean = !RecordingConsent.isAcknowledged(appContext)

    /**
     * Starts recording the connected call with record [key] into
     * `filesDir/recordings` (`start_recording`). [consentGiven] is true when
     * the user has just confirmed the recording notice; it is remembered.
     * Without it, and without an earlier confirmation, nothing is recorded.
     * Returns why not; an engine failure is reported through [actionError].
     */
    fun startRecording(key: String, consentGiven: Boolean = false): String? {
        if (consentGiven) RecordingConsent.acknowledge(appContext)
        if (recordingConsentNeeded()) return Txt.get(R.string.call_err_record_consent, "Confirm the recording notice first.")
        val rec = records[key] ?: return null
        if (rec.finished || rec.connectedAtElapsed == null) return Txt.get(R.string.call_err_record_not_connected, "Only a connected call can be recorded.")
        if (rec.recording) return null
        val callId = rec.callId ?: return null
        val file = RecordingsRepository(appContext).newRecordingFile(rec.remoteUri)
        rec.recordingFile = file
        _actionError.value = null
        engineExecutor.execute {
            try {
                val engine = PhoneLines.engine(rec.lineId) ?: throw IllegalStateException("Not connected")
                // Reports the call with recording = true.
                engine.startRecording(callId, file.absolutePath)
            } catch (e: Exception) {
                Log.w(TAG, "Start recording failed: ${e.javaClass.simpleName}")
                if (file.length() == 0L) file.delete()
                rec.recordingFile = null
                mainHandler.post { _actionError.value = Txt.get(R.string.call_err_record_start, "Recording could not start.") }
            }
        }
        return null
    }

    /**
     * Stops recording the call with record [key] (`stop_recording`). The file
     * stays in the recordings list. Recording also stops by itself when the
     * call ends.
     */
    fun stopRecording(key: String) {
        val rec = records[key] ?: return
        if (rec.finished || !rec.recording) return
        val callId = rec.callId ?: return
        engineExecutor.execute {
            try {
                PhoneLines.engine(rec.lineId)?.stopRecording(callId)
                // The core has finished the file: encrypt it now.
                rec.recordingFile?.let { sealRecording(it) }
                rec.recordingFile = null
            } catch (e: Exception) {
                Log.w(TAG, "Stop recording failed: ${e.javaClass.simpleName}")
                mainHandler.post { _actionError.value = Txt.get(R.string.call_err_record_incomplete, "The recording may be incomplete.") }
            }
        }
    }

    /**
     * Encrypts a finished recording at rest, but not at once: the core may
     * still be flushing the file when stopRecording returns, so it is left to
     * the sweep, which skips files written to within the last minute. One that
     * cannot be sealed stays as it is and is retried by the next sweep.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun sealRecording(file: java.io.File) {
        sweepRecordings(afterMillis = com.solutions5060.aria.recording.RecordingVault.YOUNG_MS + 2_000)
    }

    /**
     * Seals recordings left plain (older ones, or a key that was out of reach),
     * except calls recording now. Safe from any thread; the work is on IO.
     */
    fun sweepRecordings(afterMillis: Long = 0) {
        scope.launch {
            val live = records.values.filter { !it.finished && it.recordingFile != null }.mapNotNull { it.recordingFile }.toSet()
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                if (afterMillis > 0) kotlinx.coroutines.delay(afterMillis)
                RecordingsRepository.vaultFor(appContext).sweep(live)
            }
        }
    }

    // ── Audio routing ──────────────────────────────────────────────────

    /** Telecom changed the available or active audio route. */
    fun onAudioRoutesChanged(connection: AriaConnection, routes: AudioRouteState) {
        val rec = recordFor(connection) ?: return
        rec.audio = routes
        publishAll()
    }

    /** Moves call audio to [option]. */
    fun selectAudioRoute(option: AudioRouteOption) {
        foregroundRecord()?.let { selectAudioRoute(it, option) }
    }

    /** Moves call audio to [option], through the connection of the call with record [key]. */
    fun selectAudioRoute(key: String, option: AudioRouteOption) {
        (records[key] ?: foregroundRecord())?.let { selectAudioRoute(it, option) }
    }

    private fun selectAudioRoute(rec: CallRecord, option: AudioRouteOption) {
        val connection = rec.connection
        if (connection != null) {
            connection.requestRoute(option)
            return
        }
        // No Telecom connection (the account was refused): route directly.
        val speaker = option.type == AudioRouteType.SPEAKER
        SpeakerFallback.setSpeaker(appContext, speaker)
        rec.audio = SpeakerFallback.routes(speaker)
        publishAll()
    }

    // ── Teardown ────────────────────────────────────────────────────────

    /**
     * Hangs up a call that was already finished here before the engine took it
     * on, and closes the audio its media may have opened in the meantime.
     */
    private fun hangupLate(callId: String, lineId: String?) {
        safeHangup(callId, lineId)
        mainHandler.post {
            // Unless another call is up, which still needs the audio.
            if (liveRecords().isEmpty()) SipEngineHolder.audioBridge?.stop()
        }
    }

    private fun safeHangup(callId: String, lineId: String?) {
        try {
            PhoneLines.engine(lineId)?.hangup(callId)
        } catch (e: MobileException.AuthenticationException) {
            // Only when there is no gateway token at all: the call has ended
            // here and nothing was sent. A rejected token is reported through
            // on_auth_required instead.
            Log.w(TAG, "Hangup without a gateway token; renewing")
            PhoneLines.authRequired(appContext, lineId)
        } catch (e: Exception) {
            Log.w(TAG, "Hangup failed: ${e.message}")
        }
    }

    /**
     * Ends [rec] for [reason]. [quiet]: a pull that never connected; it leaves
     * no history row and no post-call work, and goes from the screen at once.
     */
    private fun finish(rec: CallRecord, reason: EndReason, quiet: Boolean = false) {
        if (rec.finished) return
        rec.finished = true
        videoOffers.forget(rec.callToken)
        rec.reconnecting = false
        if (reason == EndReason.MOVED) rec.moved = true
        if (reason == EndReason.NO_MEDIA) rec.stayedElsewhere = true
        // Whatever ended a pull that had not reported yet (a hangup here, Require encryption).
        rec.pullResult?.complete(com.solutions5060.aria.move.PullResult.Canceled)
        // Silence ringback first, before the audio mode is released below.
        syncRingback()
        rec.finishedAtElapsed = SystemClock.elapsedRealtime()
        rec.heldForYou = reason == EndReason.HELD_FOR_YOU
        Log.i(TAG, "Call ${rec.key} ended: $reason")

        cancelRingTimeout(rec)
        syncIncomingNotifier()
        if (rec.lineId == null && rec.holdReturnId != null) com.solutions5060.aria.hold.HoldForMeCoordinator.releasePushListener(appContext)
        val remaining = liveRecords()
        // Only a call still ringing here is left: nothing needs the audio.
        val onlyRinging = CallWaiting.onlyRingingLeft(remaining.map { it.toUiState() })
        val releaseAudio = remaining.isEmpty() || onlyRinging
        // Telecom resets its own routing; only the no-Telecom fallback needs undoing.
        if (releaseAudio && rec.connection == null && rec.audio.isSpeaker) SpeakerFallback.setSpeaker(appContext, false)
        // The originate leg is plumbing: no row, answered or not. The outgoing call it leads to is recorded on its own.
        // A call that stayed on the device it came from is that device's call, not this one's.
        val files = !quiet && reason != EndReason.NO_MEDIA && OriginateCall.recordsHistory(rec.originateTo != null)
        // A call coming back rings in 30 s rounds until answered: one missed row stands for a far party's rounds.
        // Only a row that would be written claims the party.
        val repeatRound = files && reason == EndReason.MISSED && rec.returning && !ReturningCall.missedRows.claim(rec.remoteUri)
        if (rec.returning && (rec.connectedAtElapsed != null || reason == EndReason.ANSWERED_ELSEWHERE)) {
            ReturningCall.missedRows.release(rec.remoteUri)
        }
        // A quiet end is a pull that never connected: CANCELED keeps it out of the system call log, and so does
        // a repeated round of a call coming back.
        applyTelecom(
            rec,
            if (quiet || repeatRound) TelecomUpdate.Disconnect(DisconnectCause.CANCELED) else CallStateMapping.disconnectFor(reason),
        )

        if (releaseAudio) {
            // Release the audio hardware (and the microphone service) so
            // other apps can use it. A held call left behind keeps both: it
            // stays held until the user resumes it. Answering a call left
            // ringing begins audio and starts the service again, in that
            // order, as for any incoming call.
            SipEngineHolder.audioBridge?.stop()
            stopActiveCallService()
        }
        if (onlyRinging) {
            // It was announced as call waiting (a single quiet alert); with
            // no call left it must ring like any incoming call.
            remaining.filter { it.phase == CallPhase.INCOMING }.forEach { showIncoming(it) }
        }

        val connectedAt = rec.connectedAtElapsed
        val durationSeconds = connectedAt?.let { ((SystemClock.elapsedRealtime() - it) / 1000).toInt() } ?: 0
        if (files && !repeatRound) {
            recordHistory(
                rec.remoteUri, rec.contactName ?: rec.company?.displayName ?: rec.remoteName, rec.historyDirection ?: rec.direction,
                rec.startedAtMillis, durationSeconds, CallStateMapping.historyReason(reason, rec.movedTo), rec.callerVerification,
                lineId = rec.lineId,
            )
        }
        // A caller sent to voicemail leaves the message after this.
        if (!quiet && OriginateCall.runsPostCallWork(rec.originateTo != null)) {
            com.solutions5060.aria.voicemail.VoicemailMonitor.afterCall(appContext)
        }

        if (rec.recordingFile != null) {
            // A local hangup finishes the call before the core closes the file;
            // seal once it has surely been written out (and again at next launch if the app is gone by then).
            rec.recordingFile = null
            sweepRecordings(afterMillis = com.solutions5060.aria.recording.RecordingVault.YOUNG_MS + 5_000)
        }

        val callId = rec.callId
        if (!quiet && callId != null && connectedAt != null && OriginateCall.runsPostCallWork(rec.originateTo != null)) {
            // Transcribing takes longer than the teardown around it.
            scope.launch {
                val insight = CallTranscription.onCallEnded(appContext, callId, rec.lineId)
                if (insight != null) {
                    Log.i(TAG, "Transcript ready: ${insight.segments.size} segments (${insight.status})")
                }
            }
        }

        rec.phase = CallPhase.ENDED
        // No numbers or names in the diagnostics log.
        com.solutions5060.aria.service.DiagLog.log(
            "call",
            "${rec.direction.name.lowercase()} call ended: ${reason.name.lowercase()}" +
                (connectedAt?.let { ", ${durationSeconds}s" } ?: "") + (rec.codec?.let { ", $it" } ?: ""),
        )
        if (quiet) {
            records.remove(rec.key)
            publishAll()
            return
        }
        publishAll()
        mainHandler.postDelayed({
            if (records[rec.key] !== rec) return@postDelayed
            if ((rec.movedTo != null || rec.moved || rec.stayedElsewhere) && !rec.movedLingered) {
                // Moved: let "Moved to …" be read before the screen closes.
                rec.movedLingered = true
                mainHandler.postDelayed({
                    if (records[rec.key] === rec) {
                        records.remove(rec.key)
                        if (rec.lineId == null) com.solutions5060.aria.move.CallMoveCoordinator.onLocalCallRemoved(rec.remoteUri)
                        publishAll()
                    }
                }, MOVED_LINGER_MS)
                return@postDelayed
            }
            records.remove(rec.key)
            if (rec.lineId == null) com.solutions5060.aria.move.CallMoveCoordinator.onLocalCallRemoved(rec.remoteUri)
            publishAll()
        }, ENDED_LINGER_MS)
    }

    private fun recordHistory(
        remoteUri: String,
        remoteName: String?,
        direction: CallDirection,
        startedAtMillis: Long,
        durationSeconds: Int,
        reason: EndReason,
        callerVerification: CallerVerification? = null,
        onAnotherCall: Boolean = false,
        lineId: String? = null,
    ) {
        val entry = CallHistoryRecorder.entryFor(
            remoteUri, remoteName, direction, startedAtMillis, durationSeconds, reason,
            callerVerification = callerVerification, onAnotherCall = onAnotherCall,
        ) ?: return
        try {
            CallHistoryStore.add(appContext, entry.copy(lineId = lineId))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save call history: ${e.message}")
        }
    }

    private fun startActiveCallService(rec: CallRecord) {
        // Keeps the process (and microphone access) alive while the call is up. The
        // notification is about the call in progress, which a second call must not replace.
        val shown = OngoingCallNotification.pick(uiStates())
        val target = shown ?: rec.toUiState()
        IncomingCallService.start(appContext, target.displayName, wallStart(target), target.key)
        lastOngoing = OngoingShown(target.key, target.displayName, wallStart(target))
    }

    private fun stopActiveCallService() {
        lastOngoing = null
        IncomingCallService.stop(appContext)
    }

    private data class OngoingShown(val key: String, val name: String, val wallStart: Long?)

    /** What the in-call notification shows now, to post it again only on a change. */
    private var lastOngoing: OngoingShown? = null

    /** The wall-clock time a connected call began, for the notification's chronometer. */
    private fun wallStart(call: CallUiState): Long? = call.connectedAtElapsed?.let {
        System.currentTimeMillis() - (SystemClock.elapsedRealtime() - it)
    }

    /**
     * Keeps the in-call notification on the call in progress as calls come, connect, hold and end.
     * Never replaces a running chronometer with none for the same call.
     */
    private fun refreshOngoingNotification(states: List<CallUiState>) {
        if (!IncomingCallService.isRunning()) return
        val target = OngoingCallNotification.pick(states) ?: return
        val previous = lastOngoing?.takeIf { it.key == target.key }
        // The start is read from the clock once and kept, so the same call is not posted again for jitter.
        val wall = if (target.connectedAtElapsed == null) previous?.wallStart else previous?.wallStart ?: wallStart(target)
        val shown = OngoingShown(target.key, target.displayName, wall)
        if (previous == shown) return
        lastOngoing = shown
        OngoingCallNotification.refresh(appContext, shown.name, wall, shown.key)
    }

    private fun CallRecord.displayName(): String = toUiState().displayName

    private fun CallRecord.toUiState() = CallUiState(
        key = key,
        lineId = lineId,
        lineLabel = if (direction == CallDirection.INBOUND) PhoneLines.accounts.value.incomingLabel(lineId)
            else PhoneLines.accounts.value.outgoingLabel(lineId),
        callId = callId,
        remoteUri = remoteUri,
        remoteName = remoteName,
        direction = direction,
        phase = phase,
        muted = muted,
        onHold = onHold,
        connectedAtElapsed = connectedAtElapsed,
        audio = audio,
        encrypted = encrypted,
        transferring = transferring,
        transferError = transferError,
        inConference = inConference,
        recording = recording,
        contactName = contactName,
        company = company,
        codec = codec,
        movingFrom = movingFrom,
        movedTo = movedTo,
        moved = moved,
        stayedElsewhere = stayedElsewhere,
        pulling = pullId != null && connectedAtElapsed == null && phase != CallPhase.ENDED,
        reconnecting = reconnecting,
        originalStartMillis = originalStartMillis,
        heldForYou = heldForYou,
        holdReturnId = holdReturnId,
        holdReturnName = holdReturnName,
        // Decided here, so a move or hold return the offer reveals later takes the line.
        returning = ReturningCall.applies(returning, holdReturnId, originateTo, movingFrom),
        joinedAtMillis = joinedAtMillis,
        callerVerification = callerVerification,
        originateTo = originateTo,
        videoOffered = offeredVideo().isNotEmpty() && VideoOptions.enabled(appContext),
        videoRequested = videoRequested,
    )

    /**
     * Debug fixture mode only ([com.solutions5060.aria.fixtures.Fixtures]):
     * shows [calls] on screen without any engine or Telecom call behind them.
     * Actions on them find no record and do nothing.
     */
    fun showFixtureCalls(calls: List<CallUiState>) {
        if (!com.solutions5060.aria.BuildConfig.DEBUG) return
        _calls.value = calls
        _state.value = CallWaiting.foreground(calls)
    }

    /** Fixture mode: what the core reports after `conference_merge` (both connected, conferenced). */
    private fun fixtureMerge(): String? {
        val calls = _calls.value
        val pair = Conference.mergePair(calls) ?: return Txt.get(R.string.call_err_merge_needs_two, "Merge needs two connected calls.")
        val keys = setOf(pair.first.key, pair.second.key)
        showFixtureCalls(
            calls.map {
                if (it.key in keys) it.copy(inConference = true, phase = CallPhase.ACTIVE, onHold = false) else it
            },
        )
        return null
    }

    /** Fixture mode: what the core reports after `conference_split` (older held, newer connected). */
    private fun fixtureSplit(): String? {
        val calls = _calls.value
        if (!Conference.canSplit(calls)) return Txt.get(R.string.call_err_no_conference, "There is no conference to split.")
        val newest = calls.lastOrNull { it.inConference }?.key
        showFixtureCalls(
            calls.map {
                when {
                    !it.inConference -> it
                    it.key == newest -> it.copy(inConference = false, phase = CallPhase.ACTIVE, onHold = false)
                    else -> it.copy(inConference = false, phase = CallPhase.HELD, onHold = true)
                }
            },
        )
        return null
    }

    private fun publishAll() {
        syncRingback()
        SipEngineHolder.audioBridge?.setCaptureEnabled(liveRecords().any {
            !it.endedDuringDial && it.phase == CallPhase.ACTIVE && !it.onHold
        })
        val states = uiStates()
        _calls.value = states
        _state.value = CallWaiting.foreground(states)
        refreshOngoingNotification(states)
    }

    /** Stop ringback on any other state, including remote early audio. */
    private fun syncRingback() {
        val play = RingbackPolicy.shouldPlay(liveRecords().filterNot { it.endedDuringDial }.map { it.toUiState() })
        ringback.update(play) { RingbackPolicy.patternFor(ToneGeneratorRingback.countryIso(appContext)) }
    }
}
