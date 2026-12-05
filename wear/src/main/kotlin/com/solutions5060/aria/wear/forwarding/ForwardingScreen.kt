package com.solutions5060.aria.wear.forwarding

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SplitSwitchButton
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.pbx.CallForward
import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.account.WatchApi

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
    // No header: the first item rests in the center, not half under the clock.
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val message = when {
        state.loadFailed -> stringResource(R.string.wear_forward_load_failed)
        state.error != null -> state.error.orEmpty().ifEmpty { stringResource(R.string.wear_forward_save_failed) }
        else -> null
    }

    ScreenScaffold(scrollState = listState) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth(), autoCentering = AutoCenteringParams(itemIndex = 0)) {
            // Above the chips so a refused change shows its reason without scrolling.
            message?.let { text ->
                item {
                    Text(
                        text = text,
                        modifier = Modifier.fillMaxWidth().then(if (state.loadFailed) Modifier.clickable { onRetry() } else Modifier),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            item {
                SwitchButton(
                    checked = state.dnd == true,
                    onCheckedChange = onDnd,
                    enabled = state.dnd != null && !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.wear_dnd), maxLines = 2, overflow = TextOverflow.Ellipsis) },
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
        modifier = Modifier.fillMaxWidth(),
        // The title may wrap at a word ("Always / forward") but is never cut; the destination keeps to one
        // line and ends in an ellipsis (the picker shows it whole).
        label = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = { Text(secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}
