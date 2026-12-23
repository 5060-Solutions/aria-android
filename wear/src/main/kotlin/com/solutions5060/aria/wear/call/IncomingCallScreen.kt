package com.solutions5060.aria.wear.call

import com.solutions5060.aria.wear.directory.WatchDirectory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.TimeTextDefaults
import androidx.wear.compose.material3.timeTextCurvedText
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.fitsOneLine
import com.solutions5060.aria.wear.ui.components.RoundIconButton
import com.solutions5060.aria.wear.ui.components.RoundStyle
import kotlinx.coroutines.delay

/**
 * The ring: curved "Incoming call", the caller's initials (or a colleague's directory photo),
 * name (two lines at most, never clipped) and number, then round Decline (red) and Answer
 * (green). A move of one of the user's calls rings as "Moving call" with the device it comes
 * from below the name, says how long the call has run, and offers
 * "Take call" (with a watch) instead of Answer. A call coming back after a failed move says
 * "Your call is coming back" below the far party's name.
 */
@Composable
fun IncomingCallScreen(call: WatchCall, onAnswer: () -> Unit, onDecline: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val moving = call.movingFrom != null
    val from = call.movingFrom?.ifBlank { null } ?: stringResource(R.string.wear_another_device)
    BoxWithConstraints(Modifier.fillMaxSize().background(scheme.background)) {
        val side = maxWidth
        // The whole "Moving call from <device>" runs down the side and over the avatar on both
        // watch sizes: the curve says "Moving call" and the device goes on its own line below the name.
        val title = stringResource(if (moving) R.string.wear_moving_call else R.string.wear_incoming_call)
        val titleStyle = TimeTextDefaults.timeTextStyle(color = if (moving) scheme.primary else scheme.onSurface)
        TimeText { _ -> timeTextCurvedText(title, style = titleStyle) }
        // Proportions from the approved mockup, so a 192 dp and a 227 dp round both keep the
        // buttons inside the circle: the round buttons sit low, but their outer edges stay
        // within the bezel (checked for 52 dp buttons on 192 dp).
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = side * 0.12f, end = side * 0.12f, top = side * 0.13f, bottom = side * 0.07f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (!(moving || call.returning) || hasRoomForCallArtwork(side)) {
                    // A colleague's directory photo and name (never on the originate ring, which is the user's own call).
                    val colleague = remember(call.visibleNumber, call.originate) {
                        call.visibleNumber?.takeIf { call.originate == null }?.let { WatchDirectory.match(context, it) }
                    }
                    CallAvatar(
                        name = colleague?.displayName ?: call.remoteName,
                        number = call.visibleNumber.orEmpty(),
                        size = if (side < SMALL_SCREEN) 34.dp else 40.dp,
                        ringed = !moving,
                        moving = moving,
                        colleague = colleague,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                val caller = IncomingCallNotification.title(context, call)
                CallerName(caller, Modifier.weight(1f, fill = false))
                val start = call.originalStartMillis
                if (moving) CallSubline(stringResource(R.string.wear_moving_here_from, from), color = scheme.primary)
                if (call.returning && !moving) CallSubline(stringResource(R.string.wear_call_coming_back), color = scheme.primary)
                when {
                    moving && start != null -> {
                        val elapsed = runningFor(start)
                        val label = stringResource(R.string.wear_already_in, elapsed)
                        val style = LocalTextStyle.current.copy(fontSize = 13.sp)
                        // Keep the duration visible even when its translation or an hour count is long.
                        CallSubline(if (fitsOneLine(label, style, side * 0.76f, minSize = 13.sp)) label else elapsed)
                    }
                    call.originate == null && call.visibleNumber != null -> {
                        val number = PhoneFormat.display(call.visibleNumber)
                        if (caller != number) CallSubline(number)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val buttonSize = if (side < SMALL_SCREEN) 52.dp else 56.dp
            Row(horizontalArrangement = Arrangement.spacedBy(if (side < SMALL_SCREEN) 12.dp else 18.dp)) {
                if (moving) {
                    RoundIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.wear_decline),
                        onClick = onDecline,
                        size = buttonSize,
                    )
                    RoundIconButton(
                        icon = Icons.Filled.Watch,
                        contentDescription = stringResource(R.string.wear_take_call),
                        onClick = onAnswer,
                        size = buttonSize,
                        style = RoundStyle.Primary,
                    )
                } else {
                    RoundIconButton(
                        icon = Icons.Filled.CallEnd,
                        contentDescription = stringResource(R.string.wear_decline),
                        onClick = onDecline,
                        size = buttonSize,
                        style = RoundStyle.Danger,
                    )
                    RoundIconButton(
                        icon = Icons.Filled.Call,
                        contentDescription = stringResource(R.string.wear_answer),
                        onClick = onAnswer,
                        size = buttonSize,
                        style = RoundStyle.Primary,
                    )
                }
            }
        }
    }
}

/** "1:27" since [startMillis] (epoch), ticking each second. */
@Composable
internal fun runningFor(startMillis: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startMillis) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    return CallClock.format(CallClock.elapsedSeconds(null, 0L, startMillis, now) ?: 0L)
}

/** Below this width (a 41 mm class watch) the call screens use their smaller sizes. */
internal val SMALL_SCREEN = 210.dp
