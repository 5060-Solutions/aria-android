package com.solutions5060.aria.wear.debug

import android.content.res.Configuration
import android.os.Bundle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import androidx.compose.ui.res.stringResource
import com.solutions5060.aria.wear.R
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.wear.compose.material3.AppScaffold
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.tiles.renderer.TileRenderer
import com.solutions5060.aria.wear.glance.AriaTileLayout
import com.solutions5060.aria.messaging.Conversation
import com.solutions5060.aria.messaging.DeliveryStatus
import com.solutions5060.aria.messaging.MessageThread
import com.solutions5060.aria.messaging.ThreadMessage
import com.solutions5060.aria.originate.OriginateError
import com.solutions5060.aria.originate.OriginateState
import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.voicemail.VoicemailMessage
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.watch.WatchCallTake
import com.solutions5060.aria.wear.call.InCallActions
import com.solutions5060.aria.wear.call.InCallPane
import com.solutions5060.aria.wear.call.InCallScreen
import com.solutions5060.aria.wear.call.IncomingCallScreen
import com.solutions5060.aria.wear.call.MoveOutcome
import com.solutions5060.aria.wear.call.MovingHereScreen
import com.solutions5060.aria.wear.call.WatchEndReason
import com.solutions5060.aria.wear.number.NumberScreen
import com.solutions5060.aria.wear.call.TalkOn
import com.solutions5060.aria.wear.call.TalkOnContent
import com.solutions5060.aria.wear.call.TalkOnOption
import com.solutions5060.aria.wear.call.TalkOnReason
import com.solutions5060.aria.wear.call.WatchCall
import com.solutions5060.aria.wear.call.WatchCallDirection
import com.solutions5060.aria.wear.call.WatchCallPhase
import com.solutions5060.aria.wear.forwarding.ForwardDestinationContent
import com.solutions5060.aria.wear.forwarding.ForwardingContent
import com.solutions5060.aria.wear.recents.RecentCall
import com.solutions5060.aria.wear.recents.RecentDirection
import com.solutions5060.aria.wear.recents.RecentsContent
import com.solutions5060.aria.wear.recents.RecentsState
import com.solutions5060.aria.wear.forwarding.ForwardingUiState
import com.solutions5060.aria.wear.glance.WatchGlance
import com.solutions5060.aria.wear.home.ForwardingSummary
import com.solutions5060.aria.wear.home.HomeScreen
import com.solutions5060.aria.wear.home.HomeState
import com.solutions5060.aria.wear.keypad.KeypadScreen
import com.solutions5060.aria.wear.account.SetupAsk
import com.solutions5060.aria.wear.settings.LanguageScreen
import com.solutions5060.aria.wear.settings.SettingsScreen
import com.solutions5060.aria.wear.settings.WatchLanguageChoice
import com.solutions5060.aria.wear.ui.PairFromPhoneContent
import com.solutions5060.aria.watch.PhoneCallState
import com.solutions5060.aria.wear.messages.ChatContent
import com.solutions5060.aria.wear.messages.ChatMessage
import com.solutions5060.aria.wear.messages.ChatPeer
import com.solutions5060.aria.wear.messages.ChatUiState
import com.solutions5060.aria.wear.messages.MessagesContent
import com.solutions5060.aria.wear.messages.MessagesUiState
import com.solutions5060.aria.wear.messages.ThreadContent
import com.solutions5060.aria.wear.messages.unreadKey
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.ui.theme.WearTheme
import com.solutions5060.aria.wear.voicemail.AudioOutput
import com.solutions5060.aria.wear.voicemail.PlaybackState
import com.solutions5060.aria.wear.voicemail.VoicemailDetailContent
import com.solutions5060.aria.wear.voicemail.VoicemailListContent
import com.solutions5060.aria.wear.voicemail.VoicemailState

/**
 * Debug builds only: draws one real screen with made-up data so it can be screenshotted on an
 * emulator without a phone or a PBX. Start it from the shell:
 * `adb shell am start -n com.solutions5060.aria/com.solutions5060.aria.wear.debug.ScreenGalleryActivity --es screen home`.
 * "tile" and "tile_setup" draw the tile through the tile renderer.
 */
class ScreenGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = intent?.getStringExtra(EXTRA_SCREEN) ?: "home"
        // Render a translated gallery without changing the watch's language or the app's settings.
        val language = intent?.getStringExtra("language")?.takeIf { it in setOf("en", "de", "es", "fr") }
        val localized = if (language == null) this else createConfigurationContext(
            Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
        )
        setContent {
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
            ) {
                WearTheme {
                    // The call screens are drawn by the call activity, outside the app scaffold.
                    when (screen) {
                        in CALL_SCREENS -> CallScreen(screen)
                        in TILE_SCREENS -> Tile(screen)
                        else -> AppScaffold { Screen(screen) }
                    }
                }
            }
        }
    }

    @Composable
    private fun CallScreen(screen: String) {
        val active = WatchCall(
            key = "k2",
            callId = "c2",
            callToken = null,
            remote = "+13035550142",
            remoteName = "Alexandra Montgomery-Smith",
            direction = WatchCallDirection.INCOMING,
            phase = WatchCallPhase.Active,
            connectedAtElapsed = SystemClock.elapsedRealtime() - 87_000L,
        )
        val inCall: @Composable (WatchCall, InCallPane, Float?) -> Unit = { call, pane, volume ->
            InCallScreen(
                call = call,
                offer = null,
                movedTo = null,
                connecting = false,
                onTalkElsewhere = {},
                onClose = {},
                actions = GalleryActions,
                initialPane = pane,
                initialVolume = volume,
            )
        }
        when (screen) {
            "incoming_moving" -> IncomingCallScreen(
                call = RINGING.copy(movingFrom = "Pixel 9 Pro", originalStartMillis = System.currentTimeMillis() - 87_000L),
                onAnswer = {},
                onDecline = {},
            )
            "incall" -> inCall(active, InCallPane.CONTROLS, null)
            "incall_muted" -> inCall(active.copy(muted = true), InCallPane.CONTROLS, null)
            "incall_volume" -> inCall(active, InCallPane.CONTROLS, 0.6f)
            "incall_more" -> inCall(active, InCallPane.MORE, null)
            "incall_moved" -> inCall(
                active.copy(movingFrom = "Pixel 9 Pro", movedHere = true, originalStartMillis = System.currentTimeMillis() - 87_000L),
                InCallPane.CONTROLS,
                null,
            )
            "dtmf" -> inCall(active, InCallPane.KEYPAD, null)
            "ended" -> inCall(active.copy(phase = WatchCallPhase.Ended(WatchEndReason.REMOTE_HUNG_UP)), InCallPane.CONTROLS, null)
            "moving_here" -> MovingHereScreen(take = TAKE, failed = false, onTryAgain = {}, onClose = {})
            "moving_here_failed" -> MovingHereScreen(take = TAKE, failed = true, onTryAgain = {}, onClose = {})
            else -> IncomingCallScreen(call = RINGING, onAnswer = {}, onDecline = {})
        }
    }

    /** The tile as the system draws it, at this screen's size and font scale. */
    @Composable
    private fun Tile(screen: String) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                FrameLayout(context).also { parent ->
                    val config = context.resources.configuration
                    val device = DeviceParametersBuilders.DeviceParameters.Builder()
                        .setScreenWidthDp(config.screenWidthDp)
                        .setScreenHeightDp(config.screenHeightDp)
                        .setScreenDensity(context.resources.displayMetrics.density)
                        .setFontScale(config.fontScale)
                        .setScreenShape(
                            if (config.isScreenRound) DeviceParametersBuilders.SCREEN_SHAPE_ROUND else DeviceParametersBuilders.SCREEN_SHAPE_RECT,
                        )
                        .build()
                    val status = if (screen == "tile_setup") WatchLineStatus.UNPAIRED else WatchLineStatus.READY
                    val layout = LayoutElementBuilders.Layout.fromLayoutElement(AriaTileLayout.build(context, device, TILE_GLANCE, status))
                    TileRenderer(context, ContextCompat.getMainExecutor(context)) {}
                        .inflateAsync(layout, AriaTileLayout.resources("gallery"), parent)
                }
            },
        )
    }

    /** Stands in for the call: a nearby phone and a desk phone to move to, and nothing sent. */
    private object GalleryActions : InCallActions {
        override fun setMuted(muted: Boolean) = Unit
        override fun setHold(on: Boolean) = Unit
        override fun sendDtmf(digit: Char) = Unit
        override fun hangup() = Unit
        override fun adjustVolume(direction: Int): Float? = null
        override fun audioOutput(): AudioOutput = AudioOutput.SPEAKER
        override suspend fun moveTargets(): List<MoveDevice> = listOf(
            MoveDevice("r1", "Pixel 9 Pro", null, null, online = true, canPlaceCalls = true, nearby = true),
            MoveDevice("r2", "Desk phone", "Yealink SIP-T54W", null, online = true, canPlaceCalls = true),
        )
        override suspend fun moveTo(device: MoveDevice): MoveOutcome = MoveOutcome.Moved(device.label)
    }

    @Composable
    private fun Screen(screen: String) {
        when (screen) {
            "number" -> NumberScreen(
                number = "+13035550142",
                name = "Alexandra Montgomery-Smith",
                onCall = {},
                onQuickCall = {},
                onMessage = {},
            )
            "keypad" -> KeypadScreen(onCall = {}, onQuickCall = {})
            "talkon" -> TalkOnContent(
                destination = "+13035550142",
                options = listOf(
                    TalkOnOption(TalkOn.Watch, enabled = true, reason = null),
                    TalkOnOption(TalkOn.Device("r1", "Pixel 9 Pro"), enabled = true, reason = null),
                    TalkOnOption(TalkOn.Device("r2", "Desk phone"), enabled = false, reason = TalkOnReason.DEVICE_UNAVAILABLE),
                ),
                note = null,
                noteLabel = "",
                failed = null,
                lastUsed = TalkOn.Watch,
                devices = listOf(
                    MoveDevice("r1", "Pixel 9 Pro", null, null, online = true, canPlaceCalls = true, nearby = true),
                    MoveDevice("r2", "Desk phone", "Yealink SIP-T54W", null, online = false, canPlaceCalls = true),
                ),
                onPick = {},
            )
            "talkon_failed" -> TalkOnContent(
                destination = "+13035550142",
                options = listOf(TalkOnOption(TalkOn.Watch, enabled = false, reason = TalkOnReason.NO_NETWORK)),
                note = TalkOnReason.DEVICE_UNAVAILABLE,
                noteLabel = "Pixel 9 Pro",
                failed = OriginateState.Failed(OriginateError.entries.first()),
                onPick = {},
            )
            "recents_incoming" -> RecentsContent(
                RecentsState.Loaded(
                    List(4) { index ->
                        RecentCall("demo$index", "Demo Line 1", "1001", "1001", RecentDirection.IN, missed = false, startedAt = "2026-11-30T18:10:00Z")
                    },
                ),
                onOpenNumber = { _, _ -> },
                onRetry = {},
            )
            "recents" -> RecentsContent(RecentsState.Loaded(RECENTS), onOpenNumber = { _, _ -> }, onRetry = {})
            "forward_destination" -> ForwardDestinationContent(RECENTS, refusal = null, onChoose = {}, onEnterNumber = {})
            "voicemail_playing" -> VoicemailDetailContent(
                message = VOICEMAILS.first(),
                output = AudioOutput.SPEAKER,
                playback = PlaybackState.PLAYING,
                deleteFailed = false,
                onBluetoothSettings = {},
                onPlay = {},
                onCallBack = {},
                onDelete = {},
                positionMs = 31_000,
                durationMs = 74_000,
            )
            "voicemail" -> VoicemailListContent(VoicemailState.Loaded(VOICEMAILS), onOpen = {}, onRetry = {})
            "voicemail_detail" -> VoicemailDetailContent(
                message = VOICEMAILS.first(),
                output = AudioOutput.SPEAKER,
                playback = PlaybackState.IDLE,
                deleteFailed = false,
                onBluetoothSettings = {},
                onPlay = {},
                onCallBack = {},
                onDelete = {},
            )
            "voicemail_no_output" -> VoicemailDetailContent(
                message = VOICEMAILS.first(),
                output = AudioOutput.NONE,
                playback = PlaybackState.IDLE,
                deleteFailed = false,
                onBluetoothSettings = {},
                onPlay = {},
                onCallBack = {},
                onDelete = {},
            )
            "forwarding_unset" -> ForwardingContent(
                ForwardingUiState(dnd = false), onRetry = {}, onDnd = {}, onToggle = { _, _, _ -> }, onPickDestination = {},
            )
            "forwarding" -> ForwardingContent(FORWARDING, onRetry = {}, onDnd = {}, onToggle = { _, _, _ -> }, onPickDestination = {})
            "forwarding_error" -> ForwardingContent(
                FORWARDING.copy(error = "Forwarding to this number is not allowed by your administrator"),
                onRetry = {},
                onDnd = {},
                onToggle = { _, _, _ -> },
                onPickDestination = {},
            )
            "forwarding_load_failed" -> ForwardingContent(
                ForwardingUiState(loadFailed = true),
                onRetry = {},
                onDnd = {},
                onToggle = { _, _, _ -> },
                onPickDestination = {},
            )
            "messages" -> MessagesContent(MESSAGES, onOpenThread = { _, _ -> }, onOpenChat = {}, onRetry = {})
            "messages_failed" -> MessagesContent(
                MESSAGES.copy(loadFailed = true, conversations = emptyMap(), chatFailed = true, chats = emptyList()),
                onOpenThread = { _, _ -> },
                onOpenChat = {},
                onRetry = {},
            )
            "thread" -> ThreadContent(
                number = "+13035550199",
                state = MESSAGES.copy(thread = THREAD),
                replying = false,
                problem = null,
                onRetry = {},
                onCall = {},
                onStartReply = {},
                onQuickReply = {},
                onDictate = {},
            )
            "thread_replying", "reply" -> ThreadContent(
                number = "+13035550199",
                state = MESSAGES.copy(thread = THREAD, error = "Recipient has opted out"),
                replying = true,
                problem = null,
                onRetry = {},
                onCall = {},
                onStartReply = {},
                onQuickReply = {},
                onDictate = {},
            )
            "chat" -> ChatContent(
                peerId = "e2",
                title = "Maria Gonzalez-Whitfield",
                state = ChatUiState(messages = CHAT),
                replying = false,
                problem = null,
                onRetry = {},
                onStartReply = {},
                onQuickReply = {},
                onDictate = {},
            )
            "home_callbanner" -> HomeScreen(
                state = HOME.copy(phoneCall = PhoneCallState(true, "c1", "+13035550142", "Alexandra Montgomery-Smith", 1_765_000_000_000L, "Pixel 9 Pro")),
                onOpen = {},
                onMoveHere = {},
            )
            "home_waiting_for_push" -> HomeScreen(
                state = HomeState(WatchLineStatus.WAITING_FOR_PUSH, WatchGlance(0, 0, 0)),
                onOpen = {},
                onMoveHere = {},
            )
            "home_offline" -> HomeScreen(
                state = HomeState(WatchLineStatus.NOT_REGISTERED, WatchGlance(0, 0, 0)),
                onOpen = {},
                onMoveHere = {},
            )
            "settings_offline" -> SettingsScreen(
                languageSummary = stringResource(R.string.wear_language_same_as_phone_value, "English"),
                lineStatus = stringResource(R.string.wear_status_not_registered),
                extension = "1001",
                onLanguage = {},
                onSignOut = {},
            )
            "settings" -> SettingsScreen(
                languageSummary = stringResource(R.string.wear_language_same_as_phone_value, "English"),
                lineStatus = stringResource(R.string.wear_status_ready),
                extension = "101",
                onLanguage = {},
                onSignOut = {},
            )
            "language" -> LanguageScreen(
                choice = WatchLanguageChoice.SameAsPhone,
                phoneLanguage = "English",
                watchLanguage = "Deutsch",
                onChoose = {},
            )
            "setup" -> PairFromPhoneContent(ask = SetupAsk.IDLE, onSetUp = {})
            "setup_sending" -> PairFromPhoneContent(ask = SetupAsk.SENDING, onSetUp = {})
            "setup_no_phone" -> PairFromPhoneContent(ask = SetupAsk.NO_PHONE, onSetUp = {})
            "setup_check_phone" -> PairFromPhoneContent(ask = SetupAsk.CHECK_PHONE, onSetUp = {})
            "setup_open_phone" -> PairFromPhoneContent(ask = SetupAsk.OPEN_PHONE, onSetUp = {})
            "setup_needs_app" -> PairFromPhoneContent(ask = SetupAsk.NEEDS_APP, onSetUp = {})
            "setup_opening_play" -> PairFromPhoneContent(ask = SetupAsk.OPENING_PLAY, onSetUp = {})
            "setup_play_opened" -> PairFromPhoneContent(ask = SetupAsk.PLAY_OPENED, onSetUp = {})
            "setup_play_failed" -> PairFromPhoneContent(ask = SetupAsk.PLAY_FAILED, onSetUp = {})
            "setup_link_error" -> PairFromPhoneContent(ask = SetupAsk.LINK_ERROR, onSetUp = {})
            else -> HomeScreen(state = HOME, onOpen = {}, onMoveHere = {})
        }
    }

    private companion object {
        const val EXTRA_SCREEN = "screen"

        val TILE_SCREENS = setOf("tile", "tile_setup")

        val TILE_GLANCE = WatchGlance(unreadVoicemail = 1, missedCalls = 12, unreadMessages = 3)

        val CALL_SCREENS = setOf(
            "incoming", "incoming_moving", "incall", "incall_muted", "incall_volume", "incall_more",
            "incall_moved", "dtmf", "ended", "moving_here", "moving_here_failed",
        )

        val TAKE = WatchCallTake(
            callId = "c9",
            remoteNumber = "+13035550142",
            name = "Alexandra Montgomery-Smith",
            startedAtMillis = null,
            fromLabel = "Pixel 9 Pro",
        )

        val HOME = HomeState(
            WatchLineStatus.READY,
            WatchGlance(unreadVoicemail = 1, missedCalls = 2, unreadMessages = 3),
            forwarding = ForwardingSummary.DND,
        )

        val RINGING = WatchCall(
            key = "k1",
            callId = "incoming-1",
            callToken = "t1",
            remote = "+13035550142",
            remoteName = "Alexandra Montgomery-Smith",
            direction = WatchCallDirection.INCOMING,
            phase = WatchCallPhase.Ringing,
        )

        val RECENTS = listOf(
            RecentCall("r1", "Alexandra Montgomery-Smith", "+13035550142", "+13035550142", RecentDirection.IN, missed = true, startedAt = "2026-12-11T09:41:00Z"),
            RecentCall("r2", null, "+17205550123", "+17205550123", RecentDirection.OUT, missed = false, startedAt = "2026-12-11T08:10:00Z"),
            RecentCall("r3", "Maria Gonzalez-Whitfield", "102", "102", RecentDirection.IN, missed = false, startedAt = "2026-12-10T16:00:00Z"),
            RecentCall("r4", null, "anonymous", null, RecentDirection.IN, missed = true, startedAt = "2026-12-09T12:00:00Z"),
        )

        val VOICEMAILS = listOf(
            VoicemailMessage("v1", "b1", "+13035550142", 74, read = false, createdAt = "2026-12-05T09:41:00Z", transcription = "Hi, it's Alex. Call me back about the install on Thursday, thanks."),
            VoicemailMessage("v2", "b1", "+17205550123", 12, read = true, createdAt = "2026-12-04T16:02:00Z", transcription = null),
        )

        val FORWARDING = ForwardingUiState(
            dnd = true,
            forwards = listOf(
                CallForward("f1", ForwardType.UNCONDITIONAL, "+442071234567890", 20, enabled = true),
                CallForward("f3", ForwardType.NO_ANSWER, "+13035550142", 20, enabled = true),
            ),
        )

        val MESSAGES = MessagesUiState(
            conversations = mapOf(
                "d1" to listOf(
                    Conversation("+13035550199", 4, "Running ten minutes late, sorry!", "inbound", "received", "2026-12-05T10:12:00Z", false, false),
                    Conversation("+17205550123", 2, "Thanks, see you then", "outbound", "delivered", "2026-12-04T18:30:00Z", false, false),
                ),
            ),
            chats = listOf(
                ChatPeer("e2", "Maria Gonzalez-Whitfield", "102", unread = 1, lastBody = "Can you take the 2pm?", lastAt = "2026-12-05T09:58:00Z"),
                ChatPeer("e3", "", "103", unread = 0, lastBody = "Done", lastAt = "2026-12-03T14:00:00Z"),
            ),
            unread = setOf(unreadKey("d1", "+13035550199")),
            loaded = true,
        )

        val THREAD = MessageThread(
            remoteNumber = "+13035550199",
            optedOut = false,
            messages = listOf(
                ThreadMessage("m3", false, "Running ten minutes late, sorry! Call 303-555-0142 if needed", DeliveryStatus.RECEIVED, null, false, "2026-12-05T10:12:00Z", emptyList()),
                ThreadMessage("m2", true, "Sounds good", DeliveryStatus.FAILED, "Carrier rejected", false, "2026-12-05T10:05:00Z", emptyList()),
                ThreadMessage("m1", false, "Are we still on for 10?", DeliveryStatus.RECEIVED, null, false, "2026-12-05T09:50:00Z", emptyList()),
            ),
        )

        val CHAT = listOf(
            ChatMessage("c1", "e2", "Can you take the 2pm?", read = false, createdAt = "2026-12-05T09:58:00Z"),
            ChatMessage("c2", "e1", "Yes, I'll grab it", read = true, createdAt = "2026-12-05T10:01:00Z"),
        )
    }
}
