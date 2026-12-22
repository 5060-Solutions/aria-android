package com.solutions5060.aria.wear.ui

import androidx.compose.runtime.remember
import com.solutions5060.aria.wear.account.SetupAsk
import com.solutions5060.aria.wear.account.WatchSetup
import com.solutions5060.aria.wear.account.WatchSetupAsker
import com.solutions5060.aria.wear.service.WatchPhoneLink
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.Composable
import com.solutions5060.aria.wear.ui.components.AriaTimeText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavOptionsBuilder
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.messaging.MessageNumbers
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.wear.call.CallRoute
import com.solutions5060.aria.wear.call.EmergencyDialScreen
import com.solutions5060.aria.wear.call.PhoneCallMirror
import com.solutions5060.aria.wear.call.RemoteCallScreen
import com.solutions5060.aria.wear.call.RemoteCallViewModel
import com.solutions5060.aria.wear.call.TalkOnScreen
import com.solutions5060.aria.wear.call.WatchCallActivity
import com.solutions5060.aria.wear.call.WatchCallManager
import com.solutions5060.aria.wear.call.WatchEmergency
import com.solutions5060.aria.wear.forwarding.ForwardDestinationScreen
import com.solutions5060.aria.wear.forwarding.ForwardingScreen
import com.solutions5060.aria.wear.home.HomeScreen
import com.solutions5060.aria.wear.home.HomeViewModel
import com.solutions5060.aria.wear.keypad.KeypadScreen
import com.solutions5060.aria.wear.messages.ChatScreen
import com.solutions5060.aria.wear.messages.MessagesScreen
import com.solutions5060.aria.wear.messages.ThreadScreen
import com.solutions5060.aria.wear.messages.messagesModel
import com.solutions5060.aria.wear.number.NumberScreen
import com.solutions5060.aria.wear.recents.RecentsScreen
import com.solutions5060.aria.wear.service.WatchSignOut
import com.solutions5060.aria.wear.settings.LanguageRoute
import com.solutions5060.aria.wear.settings.SettingsRoute
import com.solutions5060.aria.wear.voicemail.VoicemailDetailScreen
import com.solutions5060.aria.wear.voicemail.VoicemailListScreen
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.solutions5060.aria.wear.R
import java.net.URLEncoder

object Routes {
    const val HOME = "home"
    const val RECENTS = "recents"
    const val KEYPAD = "keypad"
    const val NUMBER = "number/{number}?name={name}"
    const val TALK_ON = "talk_on/{number}?quick={quick}&noWatch={noWatch}"
    const val REMOTE_CALL = "remote_call/{number}/{deviceId}?label={label}"
    const val EMERGENCY = "emergency/{number}"
    const val VOICEMAIL = "voicemail"
    const val VOICEMAIL_DETAIL = "voicemail/{id}"
    const val FORWARDING = "forwarding"
    const val COMPANY = "company"
    const val FORWARD_DESTINATION = "forwarding/{type}"
    const val MESSAGES = "messages"
    const val THREAD = "thread/{didId}/{number}"
    const val CHAT = "chat/{peerId}"
    const val PAIR_FROM_PHONE = "pair_from_phone"
    const val SETTINGS = "settings"
    const val LANGUAGE = "settings/language"

    /**
     * Percent-encodes one route argument. Navigation decodes with `Uri.decode`, which leaves
     * `+` alone, so a space must become `%20` (URLEncoder alone would give `+`). Kept pure so
     * the JVM tests can pin it without Android stubs.
     */
    internal fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun number(number: String, name: String?): String =
        "number/${enc(number)}?name=${enc(name.orEmpty())}"

    /**
     * [quick]: a long-press on Call, which uses the remembered choice instead of asking.
     * [noWatch]: the call just failed on the watch, so the watch is shown but cannot be picked.
     */
    fun talkOn(number: String, quick: Boolean = false, noWatch: Boolean = false): String =
        "talk_on/${enc(number)}?quick=$quick&noWatch=$noWatch"

    fun remoteCall(number: String, deviceId: String, label: String): String =
        "remote_call/${enc(number)}/${enc(deviceId)}?label=${enc(label)}"

    fun emergency(number: String): String = "emergency/${enc(number)}"

    fun forwardDestination(type: ForwardType): String = "forwarding/${enc(type.wire)}"

    fun voicemail(id: String): String = "voicemail/${enc(id)}"

    fun thread(didId: String, number: String): String = "thread/${enc(didId)}/${enc(number)}"

    fun chat(peerId: String): String = "chat/${enc(peerId)}"
}

@Composable
fun WearNav(
    startRoute: String,
    talkElsewhere: String? = null,
    onTalkElsewhereShown: () -> Unit = {},
    /** A conversation a message notification asked for: the inbox id and the number. */
    openThread: Pair<String, String>? = null,
    onThreadShown: () -> Unit = {},
    /** A route a tile or complication tap asked for, already checked against [StartRoute]. */
    openRoute: String? = null,
    onRouteShown: () -> Unit = {},
) {
    val navController = rememberSwipeDismissableNavController()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // The one place a call on the watch starts: the call screen takes over, and the screen that asked is left.
    val onWatchCall: (String) -> Unit = { destination ->
        WatchCallManager.dial(context, destination)
        navController.popBackStack()
    }
    // A call failed on the watch: pick another device for the same number.
    LaunchedEffect(talkElsewhere) {
        val number = talkElsewhere ?: return@LaunchedEffect
        if (!WatchStatus.needsSetup(WatchStatus.current.value)) navController.navigate(Routes.talkOn(number, noWatch = true))
        onTalkElsewhereShown()
    }
    // A message notification was tapped: open its thread on top of the list.
    LaunchedEffect(openThread) {
        val (didId, number) = openThread ?: return@LaunchedEffect
        if (!WatchStatus.needsSetup(WatchStatus.current.value)) navController.navigate(Routes.thread(didId, number))
        onThreadShown()
    }
    // A tile button was tapped: open its screen on top of Home, so back returns to Home.
    LaunchedEffect(openRoute) {
        val route = openRoute ?: return@LaunchedEffect
        if (!WatchStatus.needsSetup(WatchStatus.current.value)) navController.navigate(route)
        onRouteShown()
    }
    AppScaffold {
        SwipeDismissableNavHost(navController = navController, startDestination = startRoute) {
            composable(Routes.PAIR_FROM_PHONE) {
                // Pairing finishes while this screen is up: open Home in its place.
                val status by WatchStatus.current.collectAsStateWithLifecycle()
                LaunchedEffect(status) {
                    if (StartRoute.forStatus(status) == Routes.HOME) {
                        navController.navigate(Routes.HOME) { popUpTo(Routes.PAIR_FROM_PHONE) { inclusive = true } }
                    }
                }
                PairFromPhoneScreen()
            }
            composable(Routes.HOME) {
                val model: HomeViewModel = viewModel()
                val state by model.state.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { model.refresh() }
                HomeScreen(
                    state = state,
                    onOpen = { route ->
                        if (route == Routes.PAIR_FROM_PHONE) {
                            navController.navigate(route) { popUpTo(Routes.HOME) { inclusive = true } }
                        } else {
                            navController.navigate(route)
                        }
                    },
                    onMoveHere = {
                        PhoneCallMirror.take()?.let { take ->
                            WatchCallActivity.show(context)
                            WatchCallManager.startPull(context, take)
                        }
                    },
                    company = com.solutions5060.aria.wear.directory.WatchDirectory.state.collectAsStateWithLifecycle().value.available,
                )
            }
            composable(Routes.SETTINGS) {
                // Signing out clears the account: leave Settings and Home for the setup screen.
                val status by WatchStatus.current.collectAsStateWithLifecycle()
                LaunchedEffect(status) {
                    if (WatchStatus.needsSetup(status)) {
                        navController.navigate(Routes.PAIR_FROM_PHONE) { popUpTo(Routes.HOME) { inclusive = true } }
                    }
                }
                SettingsRoute(
                    onOpenLanguage = { navController.navigate(Routes.LANGUAGE) },
                    onSignOut = { scope.launch { WatchSignOut.signOut(context) } },
                )
            }
            composable(Routes.COMPANY) {
                com.solutions5060.aria.wear.directory.CompanyScreen(
                    onOpenNumber = { number, name -> navController.navigate(Routes.number(number, name)) },
                )
            }
            composable(Routes.LANGUAGE) { LanguageRoute() }
            composable(Routes.RECENTS) {
                RecentsScreen(onOpenNumber = { number, name -> navController.navigate(Routes.number(number, name)) })
            }
            composable(Routes.KEYPAD) {
                KeypadScreen(
                    onCall = { navController.navigate(Routes.talkOn(it)) },
                    onQuickCall = { navController.navigate(Routes.talkOn(it, quick = true)) },
                )
            }
            composable(
                route = Routes.TALK_ON,
                arguments = listOf(
                    navArgument("number") { type = NavType.StringType },
                    navArgument("quick") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                    navArgument("noWatch") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                ),
            ) { entry ->
                val number = entry.arguments?.getString("number").orEmpty()
                val quick = entry.arguments?.getBoolean("quick") ?: false
                val noWatch = entry.arguments?.getBoolean("noWatch") ?: false
                TalkOnScreen(
                    destination = number,
                    quick = quick,
                    watchDisabled = noWatch,
                    onRoute = { route ->
                        val leavePicker: NavOptionsBuilder.() -> Unit = { popUpTo(Routes.TALK_ON) { inclusive = true } }
                        when (route) {
                            is CallRoute.OnWatch -> onWatchCall(route.destination)
                            is CallRoute.OnDevice ->
                                navController.navigate(Routes.remoteCall(route.destination, route.device.registrationId, route.device.label), leavePicker)
                            is CallRoute.Emergency -> navController.navigate(Routes.emergency(route.destination), leavePicker)
                            is CallRoute.Choose -> Unit
                        }
                    },
                )
            }
            composable(
                route = Routes.REMOTE_CALL,
                arguments = placeholderArguments(Routes.REMOTE_CALL),
            ) { entry ->
                val number = entry.arguments?.getString("number").orEmpty()
                val deviceId = entry.arguments?.getString("deviceId").orEmpty()
                val label = entry.arguments?.getString("label").orEmpty()
                val model: RemoteCallViewModel = viewModel()
                val state by model.state.collectAsStateWithLifecycle()
                val watch by WatchStatus.current.collectAsStateWithLifecycle()
                LaunchedEffect(number, deviceId) {
                    model.start(number, MoveDevice(deviceId, label, null, null, online = true, canPlaceCalls = true))
                }
                // "Talk on the watch?" only when the watch can take the call and it is not an emergency number.
                val tryWatch = (watch == WatchLineStatus.READY && !WatchEmergency.isEmergency(number))
                RemoteCallScreen(
                    state = state,
                    onTryWatch = if (tryWatch) {
                        { onWatchCall(number) }
                    } else {
                        null
                    },
                    onDone = { navController.popBackStack() },
                    onChooseAnother = if (WatchEmergency.isEmergency(number)) {
                        null
                    } else {
                        { navController.navigate(Routes.talkOn(number)) { popUpTo(Routes.REMOTE_CALL) { inclusive = true } } }
                    },
                )
            }
            composable(
                route = Routes.EMERGENCY,
                arguments = placeholderArguments(Routes.EMERGENCY),
            ) { entry ->
                EmergencyDialScreen(
                    destination = entry.arguments?.getString("number").orEmpty(),
                    onDialerOpened = { navController.popBackStack() },
                )
            }
            composable(
                route = Routes.NUMBER,
                arguments = placeholderArguments(Routes.NUMBER),
            ) { entry ->
                val number = entry.arguments?.getString("number").orEmpty()
                val name = entry.arguments?.getString("name")?.ifEmpty { null }
                // Message needs a number the PBX can text and an inbox this seat may use.
                val messages = messagesModel()
                val messageState by messages.state.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { messages.loadInboxes() }
                val textTo = MessageNumbers.toE164(number)
                val inbox = messageState.inboxes.firstOrNull { it.enabled }
                NumberScreen(
                    number = number,
                    name = name,
                    onCall = { navController.navigate(Routes.talkOn(number)) },
                    onQuickCall = { navController.navigate(Routes.talkOn(number, quick = true)) },
                    onMessage = if (inbox != null && textTo != null) {
                        { navController.navigate(Routes.thread(inbox.didId, textTo)) }
                    } else {
                        null
                    },
                )
            }
            composable(Routes.VOICEMAIL) {
                VoicemailListScreen(onOpen = { navController.navigate(Routes.voicemail(it)) })
            }
            composable(
                route = Routes.VOICEMAIL_DETAIL,
                arguments = placeholderArguments(Routes.VOICEMAIL_DETAIL),
            ) { entry ->
                VoicemailDetailScreen(
                    id = entry.arguments?.getString("id").orEmpty(),
                    // Tap semantics: Talk on runs the emergency check first.
                    onCallBack = { navController.navigate(Routes.talkOn(it)) },
                    onDeleted = { navController.popBackStack() },
                )
            }
            composable(Routes.FORWARDING) {
                ForwardingScreen(onPickDestination = { navController.navigate(Routes.forwardDestination(it)) })
            }
            composable(
                route = Routes.FORWARD_DESTINATION,
                arguments = placeholderArguments(Routes.FORWARD_DESTINATION),
            ) { entry ->
                val type = ForwardType.fromWire(entry.arguments?.getString("type").orEmpty())
                if (type != null) {
                    ForwardDestinationScreen(type = type, onDone = { navController.popBackStack() })
                } else {
                    LaunchedEffect(Unit) { navController.popBackStack() }
                }
            }
            composable(Routes.MESSAGES) {
                MessagesScreen(
                    onOpenThread = { didId, number -> navController.navigate(Routes.thread(didId, number)) },
                    onOpenChat = { navController.navigate(Routes.chat(it)) },
                )
            }
            composable(
                route = Routes.THREAD,
                arguments = placeholderArguments(Routes.THREAD),
            ) { entry ->
                ThreadScreen(
                    didId = entry.arguments?.getString("didId").orEmpty(),
                    number = entry.arguments?.getString("number").orEmpty(),
                    // Tap semantics: Talk on runs the emergency check first.
                    onCall = { navController.navigate(Routes.talkOn(it)) },
                )
            }
            composable(
                route = Routes.CHAT,
                arguments = placeholderArguments(Routes.CHAT),
            ) { entry -> ChatScreen(peerId = entry.arguments?.getString("peerId").orEmpty()) }
        }
    }
}

/** Every `{name}` in a route is a string argument; the optional `name` (NUMBER) and `label` (REMOTE_CALL) may be empty. */
private fun placeholderArguments(route: String) =
    Regex("\\{(\\w+)\\}").findAll(route).map { it.groupValues[1] }.map { arg ->
        navArgument(arg) {
            type = NavType.StringType
            if ((route == Routes.NUMBER && arg == "name") || (route == Routes.REMOTE_CALL && arg == "label")) defaultValue = ""
        }
    }.toList()

@Composable
private fun PairFromPhoneScreen() {
    val context = LocalContext.current.applicationContext
    val asker = remember { WatchSetup.asker(context) }
    PairFromPhoneScreen(asker) { refresh -> WatchPhoneLink.onPhoneAppChanged(context, refresh) }
}

@Composable
internal fun PairFromPhoneScreen(asker: WatchSetupAsker, listen: (() -> Unit) -> (() -> Unit)) {
    val scope = rememberCoroutineScope()
    // Capture what was drawn, even if discovery changes the state before the tap runs.
    val displayed = asker.state.collectAsStateWithLifecycle().value
    LifecycleResumeEffect(asker) {
        val unsubscribe = runCatching {
            listen { scope.launch { asker.refresh() } }
        }.getOrNull()
        scope.launch { asker.refresh() }
        onPauseOrDispose { unsubscribe?.invoke() }
    }
    PairFromPhoneContent(ask = displayed, onSetUp = { scope.launch { asker.ask(displayed) } })
}

/** Keep the instructions between the curved title and the action, even on a small watch. */
@Composable
fun PairFromPhoneContent(ask: SetupAsk, onSetUp: () -> Unit) {
    ScreenScaffold(timeText = { AriaTimeText(stringResource(R.string.wear_setup_on_phone)) }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = maxWidth
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = side * 0.11f, end = side * 0.11f, top = side * 0.21f, bottom = 62.dp),
                contentAlignment = Alignment.Center,
            ) {
                WrapText(
                    text = stringResource(setupAskText(ask)),
                    style = MaterialTheme.typography.bodyMedium.merge(
                        fontSize = 15.sp,
                        lineHeight = 1.2.em,
                        textAlign = TextAlign.Center,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 5,
                )
            }
            AriaEdgeButton(
                text = stringResource(when (ask) {
                    SetupAsk.IDLE, SetupAsk.SENDING, SetupAsk.PLAY_OPENED -> R.string.wear_setup_request
                    SetupAsk.NEEDS_APP, SetupAsk.OPENING_PLAY -> R.string.wear_setup_get_app
                    else -> R.string.wear_setup_retry
                }),
                icon = Icons.Filled.PhoneAndroid,
                onClick = onSetUp,
                enabled = ask != SetupAsk.SENDING && ask != SetupAsk.OPENING_PLAY,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

private fun setupAskText(ask: SetupAsk): Int = when (ask) {
    SetupAsk.IDLE -> R.string.wear_pair_from_phone_body
    SetupAsk.SENDING -> R.string.wear_setup_sending
    SetupAsk.CHECK_PHONE -> R.string.wear_setup_check_phone
    SetupAsk.OPEN_PHONE -> R.string.wear_setup_open_phone
    SetupAsk.NO_PHONE -> R.string.wear_setup_no_phone
    SetupAsk.NEEDS_APP -> R.string.wear_setup_needs_app
    SetupAsk.OPENING_PLAY -> R.string.wear_setup_opening_play
    SetupAsk.PLAY_OPENED -> R.string.wear_setup_play_opened
    SetupAsk.PLAY_FAILED -> R.string.wear_setup_play_failed
    SetupAsk.LINK_ERROR -> R.string.wear_setup_link_error
}
