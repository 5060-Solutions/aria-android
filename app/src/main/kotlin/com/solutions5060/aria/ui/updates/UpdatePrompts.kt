package com.solutions5060.aria.ui.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.R
import com.solutions5060.aria.ui.components.AriaButton
import com.solutions5060.aria.ui.components.AriaButtonStyle
import com.solutions5060.aria.ui.components.EmptyState
import com.solutions5060.aria.ui.theme.AriaIcons
import com.solutions5060.aria.ui.theme.Spacing
import com.solutions5060.aria.updates.StoreUpdates
import com.solutions5060.aria.updates.UpdatePolicy
import com.solutions5060.aria.updates.UpdateState
import kotlinx.coroutines.launch

object UpdateTags {
    const val BANNER = "update.banner"
    const val BANNER_UPDATE = "update.banner.update"
    const val BANNER_DISMISS = "update.banner.dismiss"
    const val REQUIRED = "update.required"
    const val REQUIRED_EMERGENCY = "update.required.emergency"
}

/** What the checks found, or the debug override when one is set. */
@Composable
fun collectUpdateState(): UpdateState {
    val live by StoreUpdates.state.collectAsState()
    val forced by StoreUpdates.testOverride.collectAsState()
    return forced ?: live
}

/**
 * Starts a store update: Play's flow (FLEXIBLE from the banner, IMMEDIATE from
 * the required screen), or the Play listing when Play cannot update this install.
 */
@Composable
fun rememberStoreUpdate(): (immediate: Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The result needs no handling: a FLEXIBLE download reports through its
    // listener, and a canceled IMMEDIATE update leaves the required screen up.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }
    return remember(launcher) {
        { immediate ->
            scope.launch {
                if (!StoreUpdates.startUpdate(launcher, immediate)) StoreUpdates.openStoreListing(context)
            }
        }
    }
}

/** "A new version of Aria is available" with Update and a close button. */
@Composable
fun UpdateBanner(onUpdate: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag(UpdateTags.BANNER),
        ) {
            Row(
                Modifier.padding(start = Spacing.md, top = Spacing.xxs, bottom = Spacing.xxs, end = Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.update_available_title),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss, modifier = Modifier.testTag(UpdateTags.BANNER_DISMISS)) {
                    Text(stringResource(R.string.perm_not_now))
                }
                TextButton(onClick = onUpdate, modifier = Modifier.testTag(UpdateTags.BANNER_UPDATE)) {
                    Text(stringResource(R.string.update_action))
                }
            }
        }
    }
}

/**
 * Full screen, shown instead of the tabs when this version is below the
 * published minimum and no call is up. Emergency calls stay one tap away:
 * they always go to the phone's own dialer.
 */
@Composable
fun UpdateRequiredScreen(state: UpdateState, onUpdate: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val message = UpdatePolicy.localizedMessage(state.message, LocalConfiguration.current.locales[0].language)
    Box(
        modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).testTag(UpdateTags.REQUIRED),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            EmptyState(
                icon = AriaIcons.Refresh,
                title = stringResource(R.string.update_required_title),
                body = message ?: stringResource(R.string.update_required_body),
                actionLabel = stringResource(R.string.update_action),
                onAction = onUpdate,
            )
            Spacer(Modifier.height(Spacing.xs))
            AriaButton(
                text = stringResource(R.string.update_required_emergency),
                onClick = { openEmergencyDialer(context) },
                style = AriaButtonStyle.Plain,
                modifier = Modifier.testTag(UpdateTags.REQUIRED_EMERGENCY),
            )
        }
    }
}

/** The phone's own keypad, empty: emergency calls never go over Aria (EmergencyRouting). */
private fun openEmergencyDialer(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")))
    } catch (e: Exception) {
        Log.w("UpdateRequired", "No dialer: ${e.javaClass.simpleName}")
    }
}
