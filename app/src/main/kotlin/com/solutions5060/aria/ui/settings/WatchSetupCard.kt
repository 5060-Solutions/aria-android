package com.solutions5060.aria.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.theme.Spacing
import com.solutions5060.aria.watch.WatchPairing
import com.solutions5060.aria.watch.WatchPresence
import com.solutions5060.aria.watch.WatchSetupCard
import kotlinx.coroutines.launch

object WatchSetupCardTags {
    const val CARD = "watch.setupCard"
    const val SET_UP = "watch.setUp"
    const val NOT_NOW = "watch.notNow"
    const val INSTALL = "watch.install"
}

/** The home card's state, following the connected watches while it is on screen. */
@Composable
fun rememberWatchSetupCard(): State<WatchSetupCard?> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val offer = remember { WatchPairing.setupOffer(context) }
    DisposableEffect(Unit) { onDispose(WatchPresence.listen(context)) }
    val card = remember(offer) { offer.card(scope) }
    return card.collectAsState()
}

/**
 * "Use Aria on your <watch>?" with Set up and Not now, or "Get Aria on <watch>" with
 * Install and Not now, at the top of the home screen.
 */
@Composable
fun WatchSetupCardBanner(card: WatchSetupCard, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val offer = remember { WatchPairing.setupOffer(context) }
    val name = card.watch.displayName
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag(WatchSetupCardTags.CARD),
        ) {
            Column(Modifier.padding(start = Spacing.md, top = Spacing.sm, end = Spacing.xs, bottom = Spacing.xxs)) {
                Text(
                    when {
                        !card.installed && name.isBlank() -> stringResource(R.string.watch_install_card_title_generic)
                        !card.installed -> stringResource(R.string.watch_install_card_title, name)
                        name.isBlank() -> stringResource(R.string.watch_setup_card_title_generic)
                        else -> stringResource(R.string.watch_setup_card_title, name)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(end = Spacing.sm),
                )
                val supporting = when {
                    card.busy -> stringResource(R.string.ui_settings_watch_pairing)
                    card.error != null -> stringResource(watchFailureText(card.error))
                    !card.installed -> stringResource(R.string.watch_install_card_body)
                    else -> stringResource(R.string.watch_setup_card_body)
                }
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = Spacing.xxs, end = Spacing.sm),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (card.busy) {
                        CircularProgressIndicator(modifier = Modifier.padding(Spacing.sm).size(20.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = { offer.notNow(card.watch.id) },
                            modifier = Modifier.testTag(WatchSetupCardTags.NOT_NOW),
                        ) { Text(stringResource(R.string.watch_setup_not_now)) }
                        if (card.installed) {
                            TextButton(
                                // The app scope, so leaving the screen does not abandon the pairing.
                                onClick = { AppScope.scope.launch { offer.setUp(card.watch.id) } },
                                modifier = Modifier.testTag(WatchSetupCardTags.SET_UP),
                            ) {
                                Text(stringResource(if (card.error != null) R.string.watch_setup_try_again else R.string.watch_setup_set_up))
                            }
                        } else {
                            TextButton(
                                onClick = { AppScope.scope.launch { installOnWatch(context.applicationContext, card.watch.id) } },
                                modifier = Modifier.testTag(WatchSetupCardTags.INSTALL),
                            ) { Text(stringResource(R.string.ui_settings_watch_install)) }
                        }
                    }
                }
            }
        }
    }
}
