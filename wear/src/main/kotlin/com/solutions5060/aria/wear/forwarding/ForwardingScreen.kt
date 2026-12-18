package com.solutions5060.aria.wear.forwarding

import com.solutions5060.aria.wear.ui.WrapText
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PhoneForwarded
import androidx.compose.material.icons.automirrored.filled.PhoneMissed
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.em
import androidx.wear.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SplitSwitchButton
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.account.WatchApi
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.StateNote

/**
 * One ForwardingViewModel for the forwarding screen and its destination picker, so the
 * list is already current when the picker closes.
 */
@Composable
internal fun forwardingModel(): ForwardingViewModel {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val owner = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<ComponentActivity>().firstOrNull()
    val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ForwardingViewModel(SelfServiceRepository(WatchApi.client(app), WatchApi.auth(app))) as T
    }
    return if (owner != null) viewModel(owner, factory = factory) else viewModel(factory = factory)
}

@Composable
fun ForwardingScreen(onPickDestination: (ForwardType) -> Unit) {
    val model = forwardingModel()
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.refresh() }
    ForwardingContent(
        state = state,
        onRetry = { model.refresh() },
        onDnd = { model.setDnd(it) },
        onToggle = { type, forward, on ->
            if (ForwardingRules.needsDestination(forward, on)) onPickDestination(type) else model.setEnabled(type, on)
        },
        onPickDestination = onPickDestination,
    )
}

@Composable
fun ForwardingContent(
    state: ForwardingUiState,
    onRetry: () -> Unit,
    onDnd: (Boolean) -> Unit,
    onToggle: (type: ForwardType, forward: CallForward?, on: Boolean) -> Unit,
    onPickDestination: (ForwardType) -> Unit,
) {
    val showIcons = showForwardingIcons()
    val message = when {
        state.loadFailed -> stringResource(R.string.wear_forward_load_failed)
        state.error != null -> state.error.orEmpty().ifEmpty { stringResource(R.string.wear_forward_save_failed) }
        else -> null
    }

    AriaScreen(title = stringResource(R.string.wear_home_forwarding)) {
        // Above the rows so a refused change shows its reason without scrolling.
        message?.let { text ->
            item { StateNote(text, onTap = if (state.loadFailed) onRetry else null, error = true) }
        }
        item {
            // Checked rows take the tonal green fill, so Do Not Disturb reads as on at a glance.
            SwitchButton(
                checked = state.dnd == true,
                onCheckedChange = onDnd,
                enabled = state.dnd != null && !state.busy,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = SwitchPadding,
                icon = if (showIcons) ({ Icon(Icons.Filled.DoNotDisturbOn, contentDescription = null, modifier = Modifier.size(24.dp)) }) else null,
                label = { WrapText(stringResource(R.string.wear_dnd), style = LocalTextStyle.current.merge(lineHeight = 1.15.em)) },
                secondaryLabel = {
                    WrapText(
                        stringResource(if (state.dnd == true) R.string.wear_dnd_on_summary else R.string.wear_forward_off),
                        style = LocalTextStyle.current.merge(lineHeight = 1.2.em),
                        maxLines = 5,
                    )
                },
            )
        }
        for (type in ForwardingRules.ORDER) {
            item(key = type.wire) {
                val forward = state.forwards.firstOrNull { it.type == type }
                ForwardRow(
                    type = type,
                    forward = forward,
                    enabled = !state.busy,
                    onToggle = { on -> onToggle(type, forward, on) },
                    onPick = { onPickDestination(type) },
                )
            }
        }
    }
}

private val SwitchPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)

// Keep the user's font size and make room for both halves of a switch before adding decoration.
@Composable
private fun showForwardingIcons(): Boolean = with(LocalConfiguration.current) {
    screenWidthDp >= 200 * fontScale
}

@Composable
private fun ForwardRow(
    type: ForwardType,
    forward: CallForward?,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onPick: () -> Unit,
) {
    val title = stringResource(
        when (type) {
            ForwardType.UNCONDITIONAL -> R.string.wear_forward_always
            ForwardType.BUSY -> R.string.wear_forward_busy
            ForwardType.NO_ANSWER -> R.string.wear_forward_no_answer
        },
    )
    val icon = when (type) {
        ForwardType.UNCONDITIONAL -> Icons.AutoMirrored.Filled.PhoneForwarded
        ForwardType.BUSY -> Icons.Filled.PhoneInTalk
        ForwardType.NO_ANSWER -> Icons.AutoMirrored.Filled.PhoneMissed
    }
    val destination = forward?.destination?.takeIf { it.isNotBlank() }?.let { PhoneFormat.display(it) }
    val secondary = when {
        destination == null -> stringResource(R.string.wear_forward_not_set)
        type == ForwardType.NO_ANSWER -> "$destination, " + stringResource(R.string.wear_forward_after, forward.ringTimeoutSecs)
        else -> destination
    }
    SplitSwitchButton(
        checked = forward?.enabled == true,
        onCheckedChange = onToggle,
        onContainerClick = onPick,
        toggleContentDescription = title,
        enabled = enabled,
        contentPadding = SwitchPadding,
        modifier = Modifier.fillMaxWidth(),
        // Leave room for both the destination and the translated no-answer timeout.
        label = {
            // A 41 mm screen has no room for the icon beside the switch: the title would break mid-word.
            if (showForwardingIcons()) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                WrapText(title, style = LocalTextStyle.current.merge(lineHeight = 1.15.em))
                WrapText(
                    secondary,
                    style = MaterialTheme.typography.bodySmall.merge(lineHeight = 1.2.em),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                )
            }
        },
    )
}
