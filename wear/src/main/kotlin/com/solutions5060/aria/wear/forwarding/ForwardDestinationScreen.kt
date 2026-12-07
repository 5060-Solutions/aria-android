package com.solutions5060.aria.wear.forwarding

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.account.WatchAccountStore
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.call.WatchEmergency
import com.solutions5060.aria.wear.keypad.KeypadScreen
import com.solutions5060.aria.wear.recents.RecentCall
import com.solutions5060.aria.wear.recents.Recents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Who to forward to: a few recent numbers first, then keypad entry. An emergency number
 * is refused here, before the PBX is asked, and the picker stays open to choose another.
 */
@Composable
fun ForwardDestinationScreen(type: ForwardType, onDone: () -> Unit) {
    val model = forwardingModel()
    val context = LocalContext.current.applicationContext as Application
    var typing by rememberSaveable { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<Int?>(null) }
    var recents by remember { mutableStateOf<List<RecentCall>>(emptyList()) }

    // A failed load only means no shortcuts: the keypad still works.
    LaunchedEffect(Unit) {
        recents = try {
            withContext(Dispatchers.IO) {
                val repo = SelfServiceRepository(WatchApi.client(context), WatchApi.auth(context))
                val own = WatchAccountStore(context).extensionId().orEmpty()
                ForwardingRules.recentDestinations(Recents.from(repo.serverCalls(limit = 50), own))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun choose(number: String): Boolean {
        val error = ForwardingRules.destinationError(number, WatchEmergency::isEmergency)
        refusal = error
        if (error != null) return false
        model.setDestination(type, number)
        onDone()
        return true
    }

    if (typing) {
        KeypadScreen(
            onCall = { choose(it) },
            onQuickCall = null,
            actionLabel = stringResource(R.string.wear_forward_pick),
        )
        // The typed digits stay on the keypad; the reason shows over it.
        AlertDialog(
            visible = refusal != null,
            onDismissRequest = { refusal = null },
            confirmButton = { Button(onClick = { refusal = null }) { Text(stringResource(R.string.wear_done)) } },
            title = { Text(stringResource(refusal ?: R.string.wear_forward_emergency), textAlign = TextAlign.Center) },
        )
        return
    }

    val listState = rememberScalingLazyListState()
    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            item {
                Text(
                    text = stringResource(R.string.wear_forward_pick),
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                )
            }
            refusal?.let { message ->
                item {
                    Text(
                        text = stringResource(message),
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            items(recents, key = { it.id }) { call ->
                val dialable = call.dialable.orEmpty()
                Button(
                    onClick = { choose(dialable) },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            call.name?.takeIf { it.isNotEmpty() } ?: PhoneFormat.display(dialable),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = if (!call.name.isNullOrEmpty()) {
                        { Text(PhoneFormat.display(dialable), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    } else {
                        null
                    },
                )
            }
            item {
                FilledTonalButton(onClick = { typing = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_forward_enter_number), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
