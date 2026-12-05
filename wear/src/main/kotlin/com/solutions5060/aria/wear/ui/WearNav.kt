package com.solutions5060.aria.wear.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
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
    const val TALK_ON = "talk_on/{number}"
    const val REMOTE_CALL = "remote_call"
    const val IN_CALL = "in_call"
    const val VOICEMAIL = "voicemail"
    const val VOICEMAIL_DETAIL = "voicemail/{id}"
    const val FORWARDING = "forwarding"
    const val MESSAGES = "messages"
    const val THREAD = "thread/{didId}/{number}"
    const val CHAT = "chat/{peerId}"
    const val PAIR_FROM_PHONE = "pair_from_phone"

    /**
     * Percent-encodes one route argument. Navigation decodes with `Uri.decode`, which leaves
     * `+` alone, so a space must become `%20` (URLEncoder alone would give `+`). Kept pure so
     * the JVM tests can pin it without Android stubs.
     */
    internal fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun number(number: String, name: String?): String =
        "number/${enc(number)}?name=${enc(name.orEmpty())}"

    fun talkOn(number: String): String = "talk_on/${enc(number)}"

    fun thread(didId: String, number: String): String = "thread/${enc(didId)}/${enc(number)}"
}

private val allRoutes = listOf(
    Routes.HOME,
    Routes.RECENTS,
    Routes.KEYPAD,
    Routes.NUMBER,
    Routes.TALK_ON,
    Routes.REMOTE_CALL,
    Routes.IN_CALL,
    Routes.VOICEMAIL,
    Routes.VOICEMAIL_DETAIL,
    Routes.FORWARDING,
    Routes.MESSAGES,
    Routes.THREAD,
    Routes.CHAT,
)

@Composable
fun WearNav(startRoute: String) {
    val navController = rememberSwipeDismissableNavController()
    AppScaffold {
        SwipeDismissableNavHost(navController = navController, startDestination = startRoute) {
            composable(Routes.PAIR_FROM_PHONE) { PairFromPhoneScreen() }
            for (route in allRoutes) {
                composable(
                    route = route,
                    arguments = placeholderArguments(route),
                ) { Placeholder(route) }
            }
        }
    }
}

/** Every `{name}` in a route is a string argument; `name` and `number` of NUMBER may be empty. */
private fun placeholderArguments(route: String) =
    Regex("\\{(\\w+)\\}").findAll(route).map { it.groupValues[1] }.map { arg ->
        navArgument(arg) {
            type = NavType.StringType
            if (route == Routes.NUMBER && arg == "name") defaultValue = ""
        }
    }.toList()

@Composable
private fun Placeholder(route: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(route, textAlign = TextAlign.Center)
    }
}

@Composable
private fun PairFromPhoneScreen() {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.wear_pair_from_phone_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.wear_pair_from_phone_body),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}
