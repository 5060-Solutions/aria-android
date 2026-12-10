package com.solutions5060.aria.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.solutions5060.aria.R
import com.solutions5060.aria.call.CallerVerificationSetting
import com.solutions5060.aria.ui.components.AriaIcon
import com.solutions5060.aria.ui.components.AriaListItem
import com.solutions5060.aria.ui.components.AriaSwitchRow
import com.solutions5060.aria.ui.components.RowIcon
import com.solutions5060.aria.ui.components.RowShape
import com.solutions5060.aria.ui.forwarding.SelfServiceViewModel
import com.solutions5060.aria.ui.theme.AriaIcons

object CallingSectionTags {
    const val DND = "settings_dnd"
    const val FORWARDING = "settings_forwarding"
    const val CODECS = "settings_codecs"
    const val CALLER_VERIFICATION = "settings_caller_verification"
}

/** "Opus, G.711 µ-law, G.711 A-law": the enabled codecs in order. */
@Composable
private fun codecSummary(): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    val list by com.solutions5060.aria.call.CodecPreferences.state.collectAsState()
    LaunchedEffect(Unit) { com.solutions5060.aria.call.CodecPreferences.load(context) }
    return com.solutions5060.aria.call.CodecOrder.offered(list)
        .joinToString(", ") { com.solutions5060.aria.call.CodecPreferences.label(it) }
}

/** Do Not Disturb: PBX-side, so it applies to every device on the extension. */
@Composable
fun DoNotDisturbRow(vm: SelfServiceViewModel) {
    val state by vm.state.collectAsState()
    AriaSwitchRow(
        headline = stringResource(R.string.settings_dnd),
        supporting = stringResource(R.string.settings_dnd_desc),
        checked = state.doNotDisturb == true,
        enabled = state.doNotDisturb != null,
        onCheckedChange = { vm.setDoNotDisturb(it) },
        leading = { RowIcon(AriaIcons.Dnd) },
        modifier = Modifier.testTag(CallingSectionTags.DND),
    )
}

/** The way into call forwarding, with whether it is on. */
@Composable
fun ForwardingRow(vm: SelfServiceViewModel, onOpen: () -> Unit) {
    val state by vm.state.collectAsState()
    AriaListItem(
        headline = stringResource(R.string.forwarding_title),
        supporting = stringResource(if (state.forwardingOn) R.string.settings_forwarding_on else R.string.settings_forwarding_off),
        leading = { RowIcon(AriaIcons.Forwarding) },
        trailing = { AriaIcon(AriaIcons.ChevronRight, contentDescription = null) },
        onClick = onOpen,
        shape = RowShape.Pill,
        modifier = Modifier.testTag(CallingSectionTags.FORWARDING),
    )
}

/** The way into [CodecsScreen], with the enabled codecs in order. */
@Composable
fun CodecsRow(onOpen: () -> Unit) {
    AriaListItem(
        headline = stringResource(R.string.codecs_title),
        supporting = codecSummary(),
        leading = { RowIcon(AriaIcons.Codecs) },
        trailing = { AriaIcon(AriaIcons.ChevronRight, contentDescription = null) },
        onClick = onOpen,
        shape = RowShape.Pill,
        modifier = Modifier.testTag(CallingSectionTags.CODECS),
    )
}

/** "Show caller verification": off until the user opts in (see [CallerVerificationSetting]). */
@Composable
fun CallerVerificationRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var on by remember { mutableStateOf(CallerVerificationSetting.isEnabled(context)) }
    AriaSwitchRow(
        headline = stringResource(R.string.settings_caller_verification),
        supporting = stringResource(R.string.settings_caller_verification_desc),
        checked = on,
        onCheckedChange = {
            on = it
            CallerVerificationSetting.setEnabled(context, it)
        },
        leading = { RowIcon(AriaIcons.CheckCircle) },
        modifier = Modifier.testTag(CallingSectionTags.CALLER_VERIFICATION),
    )
}
