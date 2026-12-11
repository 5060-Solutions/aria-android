package com.solutions5060.aria.wear.call

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.items
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.originate.OriginateState
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.ui.components.AriaScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Where to talk: the watch, or one of the user's other devices. Tap on Call lands
 * here; a long-press lands here with [quick] set and goes straight on when the
 * remembered choice still works. Only a pick in this list is remembered.
 * With [watchDisabled] (the call just failed on the watch) the watch is shown
 * but cannot be picked, and nothing is chosen without the user.
 */
@Composable
fun TalkOnScreen(destination: String, onRoute: (CallRoute) -> Unit, quick: Boolean = false, watchDisabled: Boolean = false) {
    val context = LocalContext.current.applicationContext
    val model: RemoteCallViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val watch by WatchStatus.current.collectAsStateWithLifecycle()
    val store = remember { PrefsLastChoiceStore(context) }
    var settled by rememberSaveable { mutableStateOf(false) }
    var awaitingList by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<TalkOnReason?>(null) }
    var noteLabel by remember { mutableStateOf("") }
    var lastUsed by remember { mutableStateOf<TalkOn?>(null) }

    // The emergency check runs first and needs neither the watch status nor the PBX.
    LaunchedEffect(Unit) {
        val last = withContext(Dispatchers.IO) { store.load() }
        lastUsed = last
        val quickPick = quick && !watchDisabled
        var step = TalkOnEntry.start(destination, quickPick, last, null, WatchEmergency::isEmergency)
        if (step == TalkOnStart.Go(CallRoute.Emergency(destination))) {
            onRoute((step as TalkOnStart.Go).route)
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) { WatchStatus.refresh(context) }
        if (step == TalkOnStart.NeedStatus) {
            step = TalkOnEntry.start(destination, quickPick, last, WatchStatus.current.value, WatchEmergency::isEmergency)
        }
        when (step) {
            is TalkOnStart.Go -> onRoute(step.route)
            is TalkOnStart.Ask -> {
                settled = true
                note = step.note
                noteLabel = (last as? TalkOn.Device)?.label.orEmpty()
                model.load()
            }
            else -> {
                awaitingList = quickPick && !settled
                model.load()
            }
        }
    }

    val devices: List<MoveDevice> = (state as? OriginateState.Choosing)?.devices.orEmpty()
    val listed = state is OriginateState.Choosing || state is OriginateState.Failed
    val options = TalkOnOptions.build(destination, watch, devices, ownRegistrationId = null).map {
        if (watchDisabled && it.target == TalkOn.Watch) it.copy(enabled = false, reason = null) else it
    }

    // Long-press with a remembered device (or nothing): once the list is in, the router decides.
    LaunchedEffect(awaitingList, listed) {
        if (!awaitingList || !listed || settled) return@LaunchedEffect
        settled = true
        awaitingList = false
        val last = withContext(Dispatchers.IO) { store.load() }
        val route = CallRouter.quick(destination, last, options, devices, WatchEmergency::isEmergency)
        if (route is CallRoute.Choose) {
            note = route.note
            noteLabel = (last as? TalkOn.Device)?.label.orEmpty()
        } else {
            onRoute(route)
        }
    }

    val waiting = !listed || awaitingList
    val shown = options.filter { it.target == TalkOn.Watch || !waiting }
    TalkOnContent(
        destination = destination,
        options = shown,
        note = note,
        noteLabel = noteLabel,
        failed = state as? OriginateState.Failed,
        lastUsed = lastUsed,
        devices = devices,
    ) { option ->
        val route = CallRouter.chosen(destination, option.target, devices, WatchEmergency::isEmergency)
        when (route) {
            is CallRoute.Choose -> {
                note = route.note
                noteLabel = (option.target as? TalkOn.Device)?.label.orEmpty()
            }
            is CallRoute.OnWatch, is CallRoute.OnDevice -> {
                store.save(option.target)
                onRoute(route)
            }
            is CallRoute.Emergency -> onRoute(route)
        }
    }
}

/**
 * The picker as drawn: [options] in order (each with its device icon; "Last used" with a check
 * on the remembered choice, "Nearby" on a device the PBX says is near, the reason on one that
 * cannot be used), [note] in red above them, [failed] (the device list did not load) below.
 */
@Composable
fun TalkOnContent(
    destination: String,
    options: List<TalkOnOption>,
    note: TalkOnReason?,
    noteLabel: String,
    failed: OriginateState.Failed?,
    lastUsed: TalkOn? = null,
    devices: List<MoveDevice> = emptyList(),
    onPick: (TalkOnOption) -> Unit,
) {
    AriaScreen(title = stringResource(R.string.wear_talk_on)) {
        item {
            Text(
                text = PhoneFormat.display(destination),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        note?.let { reason ->
            item {
                Text(
                    text = reasonText(reason, noteLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
        // The watch can always be offered at once; devices appear when the PBX has answered.
        items(options) { option ->
            val device = (option.target as? TalkOn.Device)?.let { target -> devices.firstOrNull { it.registrationId == target.registrationId } }
            OptionRow(
                option = option,
                last = option.target == lastUsed,
                nearby = device?.nearby == true,
                userAgent = device?.userAgent,
            ) { onPick(option) }
        }
        failed?.let { failure ->
            item {
                Text(
                    text = originateErrorText(failure.error, failure.detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun OptionRow(option: TalkOnOption, last: Boolean, nearby: Boolean, userAgent: String?, onClick: () -> Unit) {
    val label = when (val target = option.target) {
        TalkOn.Watch -> stringResource(R.string.wear_talk_on_watch)
        is TalkOn.Device -> target.label
    }
    val kind = if (option.target == TalkOn.Watch) DeviceKind.WATCH else DeviceKinds.of(label, userAgent)
    val subtitle = when {
        option.reason != null -> reasonText(option.reason, label)
        last && option.enabled -> stringResource(R.string.wear_last_used)
        nearby -> stringResource(R.string.wear_nearby)
        else -> null
    }
    val chosen = last && option.enabled
    CallRow(
        title = label,
        subtitle = subtitle,
        icon = deviceIcon(kind),
        onClick = onClick,
        emphasized = chosen,
        enabled = option.enabled,
        trailing = if (chosen) {
            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(22.dp)) }
        } else {
            null
        },
        modifier = Modifier.semantics { selected = chosen },
    )
}

@Composable
internal fun reasonText(reason: TalkOnReason, deviceLabel: String): String = when (reason) {
    TalkOnReason.NO_NETWORK -> stringResource(R.string.wear_reason_no_network)
    TalkOnReason.NOT_REGISTERED -> stringResource(R.string.wear_reason_not_registered)
    TalkOnReason.NEEDS_PAIRING -> stringResource(R.string.wear_reason_needs_pairing)
    TalkOnReason.NOT_A_NUMBER -> stringResource(R.string.wear_reason_not_a_number)
    TalkOnReason.DEVICE_UNAVAILABLE -> stringResource(R.string.wear_reason_device_unavailable, deviceLabel)
    TalkOnReason.NO_DEVICES -> stringResource(R.string.wear_reason_no_devices)
}
