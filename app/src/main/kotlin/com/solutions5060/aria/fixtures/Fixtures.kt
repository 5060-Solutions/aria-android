package com.solutions5060.aria.fixtures

import android.content.Intent
import android.os.SystemClock
import com.solutions5060.aria.BuildConfig
import com.solutions5060.aria.call.AudioRouteOption
import com.solutions5060.aria.call.AudioRouteState
import com.solutions5060.aria.call.AudioRouteType
import com.solutions5060.aria.call.CallManager
import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.call.CallUiState
import com.solutions5060.aria.messaging.Conversation
import com.solutions5060.aria.messaging.DeliveryStatus
import com.solutions5060.aria.messaging.Inbox
import com.solutions5060.aria.messaging.MessageThread
import com.solutions5060.aria.messaging.ThreadMessage
import com.solutions5060.aria.history.CallHistoryEntry
import com.solutions5060.aria.hold.HoldApi
import com.solutions5060.aria.hold.HoldForMeCoordinator
import com.solutions5060.aria.hold.HoldGreeting
import com.solutions5060.aria.hold.HoldSettings
import com.solutions5060.aria.hold.HoldWait
import com.solutions5060.aria.hold.TranscriptLine
import com.solutions5060.aria.move.ActiveCall
import com.solutions5060.aria.move.CallMoveCoordinator
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.move.MoveEvent
import com.solutions5060.aria.ui.contacts.Contact
import com.solutions5060.aria.voicemail.VoicemailMessage
import uniffi.aria_mobile.CallDirection
import uniffi.aria_mobile.CallQuality
import uniffi.aria_mobile.CallStats
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Debug-only screenshot / test mode: the app renders fixed sample data and
 * never touches the network, the engine, or the saved account.
 *
 * Start it from adb (debug builds only; release builds ignore the extras):
 *
 * ```
 * adb shell am start -S -n com.solutions5060.aria/.MainActivity \
 *     --es aria.fixture in-call --es aria.fixture.tab history
 * ```
 *
 * or from an instrumented test, before launching the activity:
 *
 * ```
 * Fixtures.install(FixtureSet.standard(FixtureScene.MAIN))
 * ```
 *
 * The fixture lives only in memory: killing the process returns the app to
 * its real state.
 */
object Fixtures {

    /** `--es aria.fixture <scene>`: see [FixtureScene.id]. */
    const val EXTRA_SCENE = "aria.fixture"
    const val EXTRA_LINES = "aria.fixture.lines"
    const val EXTRA_TRANSFER = "aria.fixture.transfer"

    val phoneLines = kotlinx.coroutines.flow.MutableStateFlow(com.solutions5060.aria.service.CallingAccounts())

    /** `--es aria.fixture.tab <route>`: dialer, history, contacts, voicemail, settings. */
    const val EXTRA_TAB = "aria.fixture.tab"

    /** `--es aria.fixture.number <digits>`: pre-filled dialer number. */
    const val EXTRA_NUMBER = "aria.fixture.number"

    /** `--ez aria.fixture.playing true`: the first voicemail is expanded and playing. */
    const val EXTRA_PLAYING = "aria.fixture.playing"

    /** `--es aria.fixture.sheet <name>`: a sheet open on top of the scene ("connection", "keypad", "move", "stats"). */
    const val EXTRA_SHEET = "aria.fixture.sheet"

    /** `--ez aria.fixture.noHoldForMe true`: the PBX does not offer Hold for me (its `features` lacks the flag). */
    const val EXTRA_NO_HOLD_FOR_ME = "aria.fixture.noHoldForMe"

    @Volatile
    var current: FixtureSet? = null
        private set

    /** True when sample data replaces the real app state. Always false in release builds. */
    val active: Boolean get() = BuildConfig.DEBUG && current != null

    /** Installs [set] and publishes its calls. No-op in release builds. */
    fun install(set: FixtureSet) {
        if (!BuildConfig.DEBUG) return
        current = set
        phoneLines.value = if (set.multipleLines) FixtureData.phoneLines else com.solutions5060.aria.service.CallingAccounts()
        CallManager.showFixtureCalls(if (set.multipleLines) set.calls.map {
            val second = FixtureData.phoneLines.lines.last()
            if (it.direction == CallDirection.INBOUND) {
                it.copy(lineId = second.id, lineLabel = phoneLines.value.incomingLabel(second.id),
                    remoteUri = "sip:1002@office.example:5061;transport=tls", remoteName = "1002@office.example")
            } else it.copy(lineId = second.id, lineLabel = phoneLines.value.outgoingLabel(second.id),
                remoteUri = "sips:204@office.example:5061", remoteName = "office.example", contactName = null, company = null)
        } else set.calls)
        FakeHoldApi.reset()
        HoldForMeCoordinator.installFixture(
            FakeHoldApi,
            set.holdForMe,
            when (set.scene) {
                FixtureScene.HOLD_WAITING -> listOf(FakeHoldApi.waiting(System.currentTimeMillis() - 754_000L))
                FixtureScene.INCOMING_HOLD_RETURN -> listOf(FakeHoldApi.returning())
                else -> emptyList()
            },
            if (set.scene == FixtureScene.INCOMING_HOLD_RETURN) {
                mapOf(FakeHoldApi.RETURN_CALL_ID to FixtureData.holdReturnTranscript)
            } else {
                emptyMap()
            },
        )
        if (set.scene == FixtureScene.IN_CALL_HOLD_FOR_ME) {
            // The PBX's own record of the call on screen, so the button can resolve its id.
            CallMoveCoordinator.onEvent(MoveEvent.CallActiveElsewhere(FixtureData.pbxCall))
        }
    }

    fun clear() {
        if (!BuildConfig.DEBUG) return
        current = null
        phoneLines.value = com.solutions5060.aria.service.CallingAccounts()
        CallManager.showFixtureCalls(emptyList())
        HoldForMeCoordinator.clearFixture()
        FakeHoldApi.reset()
        CallMoveCoordinator.reset()
    }

    /** The gateway connection a fixture [account] shows: registered, with its gateway. */
    fun connectionState(account: FixtureAccount) = com.solutions5060.aria.service.ConnectionState(
        status = if (account.registered) {
            com.solutions5060.aria.service.ConnectionStatus.REGISTERED
        } else {
            com.solutions5060.aria.service.ConnectionStatus.ERROR
        },
        gatewayUrl = account.gatewayUrl,
        deviceId = account.deviceId,
    )

    /** Installs the fixture an intent asks for, if any. Returns whether one was installed. */
    fun installFrom(intent: Intent?): Boolean {
        if (!BuildConfig.DEBUG || intent == null) return false
        val sceneId = intent.getStringExtra(EXTRA_SCENE) ?: return false
        val scene = FixtureScene.entries.firstOrNull { it.id == sceneId } ?: FixtureScene.MAIN
        install(
            FixtureSet.standard(
                scene = scene,
                startTab = intent.getStringExtra(EXTRA_TAB),
                multipleLines = intent.getBooleanExtra(EXTRA_LINES, false),
                dialNumber = intent.getStringExtra(EXTRA_NUMBER),
                voicemailPlaying = intent.getBooleanExtra(EXTRA_PLAYING, false),
                sheet = intent.getStringExtra(EXTRA_SHEET),
                holdForMe = !intent.getBooleanExtra(EXTRA_NO_HOLD_FOR_ME, false) &&
                    (scene == FixtureScene.IN_CALL_HOLD_FOR_ME || scene == FixtureScene.HOLD_WAITING || scene == FixtureScene.INCOMING_HOLD_RETURN),
            ).copy(transfer = intent.getBooleanExtra(EXTRA_TRANSFER, false)),
        )
        return true
    }
}

/** What the fixture shows when it starts. */
enum class FixtureScene(val id: String) {
    /** Signed out: the setup / onboarding screen. */
    ONBOARDING("onboarding"),

    /** Signed in, no call: the tabs. */
    MAIN("main"),

    /** A call ringing in. */
    INCOMING("incoming"),

    /** One connected call. */
    IN_CALL("in-call"),

    /** One connected call whose media is not encrypted: the phone system declined SRTP. */
    IN_CALL_UNENCRYPTED("in-call-unencrypted"),

    /** A connected call plus a second one on hold. */
    TWO_CALLS("two-calls"),

    /** A connected call with a second call ringing in (call waiting). */
    CALL_WAITING("call-waiting"),

    /** A connected outgoing call on an account whose PBX offers Hold for me. */
    IN_CALL_HOLD_FOR_ME("in-call-hold-for-me"),

    /** No call: the tabs, with one Hold for me wait that started 12:34 ago. */
    HOLD_WAITING("hold-waiting"),

    /** A call ringing in because the business ("Acme Bank") is back, with the assistant's transcript. */
    INCOMING_HOLD_RETURN("incoming-hold-return"),

    /** No call: the Messages tab with a conversation open. */
    MESSAGES_THREAD("messages-thread"),

    /** One connected call with the Move call sheet open, listing the seat's other devices. */
    MOVE_TO("move-to"),

    /** One connected call losing packets, with the call stats sheet open on its warnings. */
    IN_CALL_POOR_AUDIO("in-call-poor-audio"),
}

data class FixtureAccount(
    val displayName: String,
    val extension: String,
    val domain: String,
    val server: String,
    val transport: String,
    val port: Int,
    val registered: Boolean = true,
    val deviceId: String? = null,
    val extensionId: String? = null,
    val gatewayUrl: String? = null,
)

/** Everything a fixture run shows. Screens read the parts they need. */
data class FixtureSet(
    val scene: FixtureScene,
    /** Null means signed out. */
    val account: FixtureAccount?,
    val history: List<CallHistoryEntry>,
    val contacts: List<Contact>,
    val voicemail: List<VoicemailMessage>,
    val calls: List<CallUiState>,
    val startTab: String? = null,
    val dialNumber: String? = null,
    /** Id of the voicemail shown expanded and playing, if any. */
    val voicemailPlayingId: String? = null,
    val sheet: String? = null,
    /** Whether the PBX offers Hold for me to this account (`/me` `features`). */
    val holdForMe: Boolean = false,
    /** The seat's texting inbox and its conversations; null for a seat without one. */
    val messages: FixtureMessages? = null,
    /** The seat's other devices, as the Move call sheet lists them. */
    val moveTargets: List<MoveDevice> = emptyList(),
    val multipleLines: Boolean = false,
    val transfer: Boolean = false,
) {
    /** The sheet open over the scene: an explicit `aria.fixture.sheet`, else the one the scene is about. */
    val openSheet: String?
        get() = sheet ?: when (scene) {
            FixtureScene.MOVE_TO -> "move"
            FixtureScene.IN_CALL_POOR_AUDIO -> "stats"
            else -> null
        }

    /** The conversation open on start, as (inbox id, remote number). */
    val openThread: Pair<String, String>?
        get() = if (scene == FixtureScene.MESSAGES_THREAD) messages?.let { it.inbox.didId to it.threadNumber } else null

    companion object {
        fun standard(
            scene: FixtureScene = FixtureScene.MAIN,
            startTab: String? = null,
            dialNumber: String? = null,
            voicemailPlaying: Boolean = false,
            sheet: String? = null,
            holdForMe: Boolean = scene == FixtureScene.IN_CALL_HOLD_FOR_ME || scene == FixtureScene.HOLD_WAITING ||
                scene == FixtureScene.INCOMING_HOLD_RETURN,
            nowMillis: Long = System.currentTimeMillis(),
            nowElapsed: Long = SystemClock.elapsedRealtime(),
            multipleLines: Boolean = false,
        ): FixtureSet {
            val voicemail = FixtureData.voicemail(nowMillis)
            return FixtureSet(
                scene = scene,
                account = if (scene == FixtureScene.ONBOARDING) null else FixtureData.account,
                history = FixtureData.history(nowMillis),
                contacts = FixtureData.contacts,
                voicemail = voicemail,
                calls = FixtureData.calls(scene, nowElapsed),
                startTab = startTab ?: if (scene == FixtureScene.MESSAGES_THREAD) "messages" else null,
                dialNumber = dialNumber,
                voicemailPlayingId = if (voicemailPlaying) voicemail.first().id else null,
                sheet = sheet,
                holdForMe = holdForMe,
                messages = FixtureData.messages(nowMillis),
                moveTargets = FixtureData.moveTargets,
                multipleLines = multipleLines,
            )
        }
    }
}

/** A texting seat's one inbox, its conversations (newest first) and their messages. */
data class FixtureMessages(
    val inbox: Inbox,
    val conversations: List<Conversation>,
    /** Remote numbers whose newest message has not been read. */
    val unread: Set<String>,
    /** The conversation the `messages-thread` scene opens. */
    val threadNumber: String,
    private val threads: Map<String, List<ThreadMessage>>,
) {
    /** The messages with [number], newest first as the server sends them. */
    fun thread(number: String) = MessageThread(number, optedOut = false, messages = threads[number].orEmpty())
}

/** The sample data itself. Names and numbers are fictional (555 numbers). */
object FixtureData {

    val account = FixtureAccount(
        displayName = "Alex Rivera",
        extension = "1042",
        domain = "acme.ariaroute.com",
        server = "sip.ariaroute.com",
        transport = "tls",
        port = 5061,
        deviceId = "c0ffee42-5060-4a1e-9b7d-2f8e61d0a9b3",
        extensionId = "6f1d2c3b-aria-1042-8e7f-0a1b2c3d4e5f",
        gatewayUrl = "https://push.ariaroute.com",
    )

    val phoneLines = com.solutions5060.aria.service.CallingAccounts(
        listOf(
            com.solutions5060.aria.service.CallingAccount(
                "a50d91b9-f9b4-4975-b432-2b95661244ea", account.displayName, account.extension, account.domain, true,
            ),
            com.solutions5060.aria.service.CallingAccount(
                "179c75bb-4170-4a35-b6d2-af89b904fc47", "Support", "2085", "support.example.com", false,
                com.solutions5060.aria.service.LineStatus.CONNECTED,
            ),
        ),
    )

    val contacts: List<Contact> = listOf(
        Contact("Amelia Chen", "+1 (555) 201-4410", "Mobile", starred = true, contactId = 1),
        Contact("Amelia Chen", "+1 (555) 201-4499", "Work", starred = true, contactId = 1),
        Contact("Ben Okafor", "+1 (555) 318-2290", "Mobile", starred = true, contactId = 2),
        Contact("Carla Mendes", "+1 (555) 402-7781", "Mobile", contactId = 3),
        Contact("Daniel Weiss", "+1 (555) 610-3345", "Work", contactId = 4),
        Contact("Front Desk", "1000", "Work", contactId = 5),
        Contact("Grace Kim", "+1 (555) 742-1108", "Mobile", contactId = 6),
        Contact("Hiro Tanaka", "+1 (555) 827-5562", "Mobile", contactId = 7),
        Contact("Isabel Ortiz", "+1 (555) 913-0047", "Mobile", contactId = 8),
        Contact("Jonas Berg", "+1 (555) 284-6619", "Home", contactId = 9),
        Contact("Maya Patel", "1017", "Work", starred = true, contactId = 10),
        Contact("Noah Fischer", "+1 (555) 356-9921", "Mobile", contactId = 11),
        Contact("Priya Shah", "+1 (555) 471-2083", "Mobile", contactId = 12),
        Contact("Sam Lee", "1023", "Work", contactId = 13),
    )

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    fun history(now: Long): List<CallHistoryEntry> = listOf(
        entry("h1", "sip:+15552014410@acme.ariaroute.com", "Amelia Chen", "inbound", now - 12 * 60_000L, 342),
        entry("h2", "sip:+15553182290@acme.ariaroute.com", "Ben Okafor", "inbound", now - 2 * HOUR, 0, missed = true),
        entry("h3", "sip:1017@acme.ariaroute.com", "Maya Patel", "outbound", now - 3 * HOUR, 95),
        entry("h4", "sip:+15554027781@acme.ariaroute.com", "Carla Mendes", "outbound", now - DAY - 2 * HOUR, 1260),
        entry("h5", "sip:+15559130047@acme.ariaroute.com", null, "inbound", now - DAY - 5 * HOUR, 0, missed = true),
        entry("h6", "sip:1000@acme.ariaroute.com", "Front Desk", "inbound", now - 2 * DAY, 48, transferred = true),
        entry("h7", "sip:+15558275562@acme.ariaroute.com", "Hiro Tanaka", "outbound", now - 3 * DAY, 0),
        entry("h8", "sip:+15557421108@acme.ariaroute.com", "Grace Kim", "inbound", now - 4 * DAY, 611),
    )

    private fun entry(
        id: String,
        uri: String,
        name: String?,
        direction: String,
        timestamp: Long,
        duration: Int,
        missed: Boolean = false,
        transferred: Boolean = false,
    ) = CallHistoryEntry(
        id = id,
        remoteUri = uri,
        remoteName = name,
        direction = direction,
        timestamp = timestamp,
        durationSeconds = duration,
        missed = missed,
        transferred = transferred,
    )

    fun voicemail(now: Long): List<VoicemailMessage> {
        fun at(offset: Long) = OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(now - offset), ZoneOffset.UTC).toString()
        return listOf(
            VoicemailMessage(
                id = "vm1",
                boxId = "box",
                callerId = "+15553182290",
                durationSecs = 38,
                read = false,
                createdAt = at(2 * HOUR),
                transcription = "Hi Alex, it's Ben from Okafor Logistics. The shipment is confirmed for Thursday " +
                    "morning. Give me a call back when you get a chance so we can lock in the delivery window. Thanks!",
            ),
            VoicemailMessage(
                id = "vm2",
                boxId = "box",
                callerId = "+15559130047",
                durationSecs = 72,
                read = false,
                createdAt = at(DAY + 5 * HOUR),
                transcription = "Hello, this is Isabel Ortiz calling about the quote you sent over last week. " +
                    "I have a couple of questions about the support plan.",
            ),
            VoicemailMessage(
                id = "vm3",
                boxId = "box",
                callerId = "sip:1017@acme.ariaroute.com",
                durationSecs = 15,
                read = true,
                createdAt = at(3 * DAY),
                transcription = "Hey, it's Maya. Running five minutes late to the stand-up.",
            ),
        )
    }

    /** The seat's other devices: a desk phone and the Mac app, both online. */
    val moveTargets = listOf(
        MoveDevice("reg-fixture-desk", "Desk phone", userAgent = null, transport = "udp", online = true),
        MoveDevice("reg-fixture-mac", "Aria on Mac", userAgent = null, transport = "tls", online = true),
    )

    /** The seat's texting number and five conversations; the newest, with Amelia Chen, is unread. */
    fun messages(now: Long): FixtureMessages {
        fun at(minutesAgo: Long) =
            OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(now - minutesAgo * 60_000L), ZoneOffset.UTC).toString()
        fun conversation(number: String, count: Int, body: String, direction: String, minutesAgo: Long) = Conversation(
            remoteNumber = number,
            messageCount = count,
            lastBody = body,
            lastDirection = direction,
            lastStatus = if (direction == "inbound") "received" else "delivered",
            lastAt = at(minutesAgo),
            lastHasMedia = false,
            optedOut = false,
        )
        fun message(id: String, outbound: Boolean, body: String, minutesAgo: Long) = ThreadMessage(
            id = id,
            outbound = outbound,
            body = body,
            status = if (outbound) DeliveryStatus.DELIVERED else DeliveryStatus.RECEIVED,
            errorMessage = null,
            autoReply = false,
            createdAt = at(minutesAgo),
            attachments = emptyList(),
        )
        val amelia = "+15552014410"
        val conversations = listOf(
            conversation(amelia, 5, "Perfect, see you at 3. I'll bring the signed copy.", "inbound", 4),
            conversation("+15554027781", 3, "Thanks, contract is attached.", "outbound", 52),
            conversation("+15556103345", 8, "Rack two is in, phones all registered.", "inbound", 5 * 60),
            conversation("+15557421108", 2, "Can we move Thursday's call to 11?", "inbound", 26 * 60),
            conversation("+15553569921", 1, "Your appointment is confirmed for Thursday at 10:30.", "outbound", 50 * 60),
        )
        val threads = conversations.associate { c ->
            c.remoteNumber to listOf(message("fx-${c.remoteNumber}", !c.lastIsInbound, c.lastBody, 60))
        } + mapOf(
            amelia to listOf(
                message("fx-m5", false, "Perfect, see you at 3. I'll bring the signed copy.", 4),
                message("fx-m4", true, "3 works. Room B on the second floor.", 9),
                message("fx-m3", false, "Could we push it to 3? My train is running late.", 14),
                message("fx-m2", true, "Hi Amelia, still on for 2 pm today?", 80),
                message("fx-m1", false, "Morning! Contract is ready for review.", 180),
            ),
        )
        return FixtureMessages(
            inbox = Inbox(didId = "did-fixture-1", number = "+15552000100", enabled = true),
            conversations = conversations,
            unread = setOf(amelia),
            threadNumber = amelia,
            threads = threads,
        )
    }

    /** The PBX's record of [calls]' outgoing call, as `GET /me/calls/active` lists it. */
    val pbxCall = ActiveCall(
        id = "fixture-pbx-call-a",
        state = "active",
        direction = "outbound",
        remoteNumber = "+15552014410",
        remoteName = "Amelia Chen",
        startedAtMillis = null,
        deviceRegistrationId = "fixture-reg",
        deviceLabel = "Aria Android",
        sipCallId = null,
    )

    private val audio = AudioRouteState(
        options = listOf(
            AudioRouteOption(id = "earpiece", label = "Phone", type = AudioRouteType.EARPIECE),
            AudioRouteOption(id = "speaker", label = "Speaker", type = AudioRouteType.SPEAKER),
            AudioRouteOption(id = "bt", label = "Pixel Buds", type = AudioRouteType.BLUETOOTH),
        ),
        currentId = "earpiece",
    )

    /** What the assistant heard from the business, for the `incoming-hold-return` scene. */
    val holdReturnTranscript = listOf(
        TranscriptLine("assistant", "I'm an automated assistant for Sam."),
        TranscriptLine("caller", "Hi, this is Dana from Acme."),
    )

    /**
     * The live stats of a fixture [call]: a healthy call, or for
     * `in-call-poor-audio` one losing packets with unsteady, thin audio on a
     * phone too busy to send on time.
     * Round trip is null as on a real phone (no RTCP).
     */
    fun callStats(scene: FixtureScene, call: CallUiState): CallStats {
        val held = call.phase == CallPhase.HELD
        val healthy = CallStats(
            callId = call.callId ?: call.key,
            codec = call.codec ?: "opus",
            clockRate = if ((call.codec ?: "opus").equals("opus", ignoreCase = true)) 48_000u else 8_000u,
            encrypted = call.encrypted != false,
            onHold = held,
            packetsSent = 37_700u,
            packetsReceived = 37_652u,
            bytesSent = 3_016_000u,
            bytesReceived = 3_012_160u,
            packetsExpected = 37_664u,
            packetsLost = 12u,
            lossPercent = 0.03,
            recentLossPercent = 0.0,
            jitterMs = 3.2,
            sentPerSecond = 50.0, // The core keeps sending silence frames on hold.
            receivedPerSecond = if (held) 0.0 else 49.9,
            micGaps = 3u,
            lateSends = 0u,
            cpuPercent = 6.5,
            heavyLoad = false,
            msSinceLastPacket = 18u,
            rttMs = null,
            remoteAddress = "203.0.113.24:31204",
            localPort = 40_112u,
            mos = if (held) null else 4.4,
            quality = if (held) CallQuality.UNKNOWN else CallQuality.GOOD,
        )
        return if (scene == FixtureScene.IN_CALL_POOR_AUDIO) {
            healthy.copy(
                packetsReceived = 35_120u,
                packetsExpected = 37_664u,
                packetsLost = 2_544u,
                lossPercent = 6.75,
                recentLossPercent = 8.4,
                jitterMs = 46.8,
                sentPerSecond = 41.0,
                receivedPerSecond = 45.6,
                micGaps = 2_260u,
                lateSends = 214u,
                cpuPercent = 87.0,
                heavyLoad = true,
                mos = 2.9,
                quality = CallQuality.POOR,
            )
        } else {
            healthy
        }
    }

    /** Mic gaps over the last few seconds: a dropping-out mic in `in-call-poor-audio`, none elsewhere. */
    fun recentMicGaps(scene: FixtureScene): ULong = if (scene == FixtureScene.IN_CALL_POOR_AUDIO) 40u else 0u

    /** A cool phone with Battery Saver off in every scene: no hot or Battery Saver hints in screenshots. */
    val deviceConditions = com.solutions5060.aria.ui.call.DeviceConditions(thermalStatus = 0, batterySaver = false)

    fun calls(scene: FixtureScene, nowElapsed: Long): List<CallUiState> {
        val amelia = CallUiState(
            key = "fixture-a",
            callId = "fixture-call-a",
            remoteUri = "sip:+15552014410@acme.ariaroute.com",
            remoteName = "Amelia Chen",
            direction = CallDirection.OUTBOUND,
            phase = CallPhase.ACTIVE,
            connectedAtElapsed = nowElapsed - 754_000L,
            audio = audio,
            encrypted = true,
            // As the core reports it: the SDP name.
            codec = "opus",
        )
        val ben = CallUiState(
            key = "fixture-b",
            callId = "fixture-call-b",
            remoteUri = "sip:+15553182290@acme.ariaroute.com",
            remoteName = "Ben Okafor",
            direction = CallDirection.INBOUND,
            phase = CallPhase.INCOMING,
            audio = audio,
        )
        return when (scene) {
            FixtureScene.ONBOARDING, FixtureScene.MAIN, FixtureScene.HOLD_WAITING, FixtureScene.MESSAGES_THREAD -> emptyList()
            FixtureScene.INCOMING -> listOf(ben)
            FixtureScene.INCOMING_HOLD_RETURN -> listOf(
                ben.copy(
                    key = "fixture-hold-return",
                    remoteName = "Acme Bank",
                    remoteUri = "sip:+18005550100@acme.ariaroute.com",
                    holdReturnId = FakeHoldApi.RETURN_WAIT_ID,
                    holdReturnName = "Acme Bank",
                ),
            )
            FixtureScene.IN_CALL, FixtureScene.IN_CALL_HOLD_FOR_ME, FixtureScene.MOVE_TO, FixtureScene.IN_CALL_POOR_AUDIO -> listOf(amelia)
            FixtureScene.IN_CALL_UNENCRYPTED -> listOf(amelia.copy(encrypted = false))
            FixtureScene.TWO_CALLS -> listOf(
                amelia.copy(phase = CallPhase.HELD, onHold = true),
                ben.copy(phase = CallPhase.ACTIVE, connectedAtElapsed = nowElapsed - 83_000L, encrypted = true, codec = "PCMU"),
            )
            FixtureScene.CALL_WAITING -> listOf(amelia, ben)
        }
    }
}

/** A Hold for me service that never touches the network and records what it was asked, as `start:assistant`, `cancel:rejoin`, `still`. */
object FakeHoldApi : HoldApi {

    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())

    /** A snapshot of the calls made, oldest first. */
    val calls: List<String> get() = synchronized(log) { log.toList() }

    /** Test hook: the next `start` is refused with this status and body, as the PBX would. */
    @Volatile
    var refuseNextStart: Pair<Int, String>? = null

    fun reset() {
        log.clear()
        refuseNextStart = null
    }

    const val RETURN_WAIT_ID = "fixture-return-wait"
    const val RETURN_CALL_ID = "fixture-return-call"

    /** The wait behind the `incoming-hold-return` scene: a person is on the line, ringing this phone. */
    fun returning() = wait(RETURN_CALL_ID, "ringing", id = RETURN_WAIT_ID, ringReason = "human")
        .copy(remoteName = "Acme Bank")

    /** The wait the `hold-waiting` scene opens with. */
    fun waiting(startedAtMillis: Long) = wait("fixture-call", "waiting", startedAt = startedAtMillis)

    private fun wait(
        callId: String,
        state: String,
        greeting: HoldGreeting = HoldGreeting.LINE,
        ended: String? = null,
        startedAt: Long? = null,
        id: String = "fixture-wait",
        ringReason: String? = null,
    ) = HoldWait(
        holdWaitId = id,
        callId = callId,
        state = state,
        greeting = greeting,
        startedAtMillis = startedAt,
        stateSinceMillis = null,
        maxWaitSecs = 10_800,
        falseAlarms = 0,
        remoteNumber = "+15552014410",
        remoteName = "Amelia Chen",
        ringReason = ringReason,
        endedReason = ended,
    )

    override suspend fun start(callId: String, greeting: HoldGreeting?, displayName: String?): HoldWait {
        refuseNextStart?.let { (code, body) ->
            refuseNextStart = null
            throw com.solutions5060.aria.service.PbxApiClient.HttpException(code, "refused", body = body)
        }
        log.add("start:${greeting?.wire ?: "default"}")
        return wait(callId, "waiting", greeting ?: HoldGreeting.LINE)
    }

    override suspend fun cancel(callId: String, action: String): HoldWait {
        log.add("cancel:${if (action == "rejoin") "rejoin" else "hang_up"}")
        return wait(callId, "ended", ended = if (action == "rejoin") "rejoined" else "hung_up")
    }

    override suspend fun stillOnHold(callId: String): HoldWait {
        log.add("still")
        return wait(callId, "waiting")
    }

    override suspend fun openWaits(): List<HoldWait> = emptyList()

    override suspend fun settings() = HoldSettings(HoldGreeting.LINE, assistantAvailable = true, maxWaitSecs = 10_800)

    override suspend fun setGreeting(g: HoldGreeting) = HoldSettings(g, assistantAvailable = true, maxWaitSecs = 10_800)
}
