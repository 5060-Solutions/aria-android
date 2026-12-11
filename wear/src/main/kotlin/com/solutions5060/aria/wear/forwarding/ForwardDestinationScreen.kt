package com.solutions5060.aria.wear.forwarding

import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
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
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import com.solutions5060.aria.wear.ui.components.AriaListRow
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.ListAvatar
import com.solutions5060.aria.wear.ui.components.StateNote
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
            actionIcon = Icons.Filled.Check,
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

    ForwardDestinationContent(
        recents = recents,
        refusal = refusal,
        onChoose = { choose(it) },
        onEnterNumber = { typing = true },
    )
}

/** The destination list as drawn: recent numbers, with Enter a number as the primary action. */
@Composable
fun ForwardDestinationContent(
    recents: List<RecentCall>,
    refusal: Int?,
    onChoose: (String) -> Unit,
    onEnterNumber: () -> Unit,
) {
    AriaScreen(
        title = stringResource(R.string.wear_forward_pick),
        edgeButton = {
            AriaEdgeButton(
                text = stringResource(R.string.wear_forward_enter_number),
                icon = Icons.Filled.Dialpad,
                onClick = onEnterNumber,
            )
        },
    ) {
        refusal?.let { message -> item { StateNote(stringResource(message), error = true) } }
        items(recents, key = { it.id }) { call ->
            val dialable = call.dialable.orEmpty()
            val named = !call.name.isNullOrEmpty()
            AriaListRow(
                title = if (named) call.name.orEmpty() else PhoneFormat.display(dialable),
                subtitle = if (named) PhoneFormat.display(dialable) else null,
                onClick = { onChoose(dialable) },
                leading = { ListAvatar(name = call.name, number = call.number) },
            )
        }
    }
}
