package com.solutions5060.aria.wear.call

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.curvedComposable
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.TimeTextDefaults
import androidx.wear.compose.material3.timeTextCurvedText
import com.solutions5060.aria.move.MoveDevice
import com.solutions5060.aria.ui.components.PhoneFormat
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.keypad.DtmfPad
import com.solutions5060.aria.wear.ui.components.AriaEdgeButton
import com.solutions5060.aria.wear.ui.components.AriaScreen
import com.solutions5060.aria.wear.ui.components.RoundIconButton
import com.solutions5060.aria.wear.voicemail.AudioOutput
import com.solutions5060.aria.wear.voicemail.AudioOutputs
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Crown or bezel travel, in pixels, for one volume step. */
private const val ROTARY_STEP_PX = 48f

/** How long the volume arc stays after the crown stops. */
private const val VOLUME_SHOWN_MS = 2_000L

/** What the in-call screen shows: the controls, the DTMF ring, or More. */
enum class InCallPane { CONTROLS, KEYPAD, MORE }

/** What the in-call screen asks of the call; [WatchCallActions] is the real one, tests pass a fake. */
interface InCallActions {
    fun setMuted(muted: Boolean)
    fun setHold(on: Boolean)
    fun sendDtmf(digit: Char)
    fun hangup()

    /** One crown step; returns the new call volume (0 to 1), or null when it is unknown. */
    fun adjustVolume(direction: Int): Float?
    fun audioOutput(): AudioOutput
    suspend fun moveTargets(): List<MoveDevice>
    suspend fun moveTo(device: MoveDevice): MoveOutcome
}

/** [InCallActions] on the watch's one call ([WatchCallManager]). */
class WatchCallActions(private val context: Context) : InCallActions {
    override fun setMuted(muted: Boolean) = WatchCallManager.setMuted(muted)
    override fun setHold(on: Boolean) = WatchCallManager.setHold(on)
    override fun sendDtmf(digit: Char) = WatchCallManager.sendDtmf(digit)
    override fun hangup() = WatchCallManager.hangup()
    override fun adjustVolume(direction: Int): Float? = WatchCallManager.adjustVolume(context, direction)
    override fun audioOutput(): AudioOutput = AudioOutputs.current(context)
    override suspend fun moveTargets(): List<MoveDevice> = WatchCallManager.moveTargets(context)
    override suspend fun moveTo(device: MoveDevice): MoveOutcome = WatchCallManager.move(context, device)
}

@Composable
fun rememberWatchCallActions(): InCallActions {
    val context = LocalContext.current.applicationContext
    return remember(context) { WatchCallActions(context) }
}

/**
 * The call after it is answered or dialed: the timer in the curved top text, the name (two lines
 * at most), the number or "Moved from …", then Mute (filled green when on), Keypad and More, and
 * End as the red edge button. The crown sets the call volume, shown as an arc on the right edge.
 * Once over, it says why, and after a failure offers the user's other devices.
 */
@Composable
fun InCallScreen(
    call: WatchCall,
    offer: WatchCallEffect.OfferOtherMode?,
    movedTo: String?,
    connecting: Boolean,
    onTalkElsewhere: (destination: String) -> Unit,
    onClose: () -> Unit,
    actions: InCallActions = rememberWatchCallActions(),
    initialPane: InCallPane = InCallPane.CONTROLS,
    /** Shows the volume arc at this level from the start (the debug gallery). */
    initialVolume: Float? = null,
) {
    var pane by remember(call.key) { mutableStateOf(initialPane) }
    var sent by remember(call.key) { mutableStateOf("") }
    val timer = callTimerText(call, connecting)
    when {
        !call.isLive && !(connecting && call.originate != null) ->
            EndedPane(call, offer, movedTo, onTalkElsewhere, onClose)
        pane == InCallPane.KEYPAD -> {
            BackHandler { pane = InCallPane.CONTROLS }
            DtmfPad(
                sent = sent,
                timerText = timer,
                onKey = { digit ->
                    sent = (sent + digit).takeLast(MAX_SENT)
                    actions.sendDtmf(digit)
                },
                onClose = { pane = InCallPane.CONTROLS },
                onEnd = actions::hangup,
            )
        }
        pane == InCallPane.MORE -> {
            BackHandler { pane = InCallPane.CONTROLS }
            InCallMoreScreen(call = call, timerText = timer, actions = actions, onDone = { pane = InCallPane.CONTROLS })
        }
        else -> ControlsPane(
            call = call,
            connecting = connecting,
            timer = timer,
            actions = actions,
            initialVolume = initialVolume,
            onKeypad = { pane = InCallPane.KEYPAD },
            onMore = { pane = InCallPane.MORE },
        )
    }
}

private const val MAX_SENT = 16

@Composable
private fun ControlsPane(
    call: WatchCall,
    connecting: Boolean,
    timer: String,
    actions: InCallActions,
    initialVolume: Float?,
    onKeypad: () -> Unit,
    onMore: () -> Unit,
) {
    val context = LocalContext.current
    val answered = call.connectedAtElapsed != null && call.isLive
    val active = call.phase == WatchCallPhase.Active
    val focus = remember { FocusRequester() }
    var rotary by remember { mutableFloatStateOf(0f) }
    var volume by remember { mutableStateOf(initialVolume) }
    var volumeStep by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(volumeStep) {
        if (volumeStep > 0) {
            delay(VOLUME_SHOWN_MS)
            volume = null
        }
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // The crown is the call volume here (and only here: the keypad ring and the More
            // list use it themselves).
            .onRotaryScrollEvent { event ->
                if (!call.isLive) return@onRotaryScrollEvent false
                rotary += event.verticalScrollPixels
                if (abs(rotary) >= ROTARY_STEP_PX) {
                    val direction = if (rotary > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                    actions.adjustVolume(direction)?.let { volume = it }
                    volumeStep++
                    rotary = 0f
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        val side = maxWidth
        val small = side < SMALL_SCREEN
        CallTimeText(timer, live = answered && call.phase != WatchCallPhase.Held)
        Column(
            Modifier
                .fillMaxSize()
                // The buttons row is the widest thing: on a 192 dp round it needs nearly the full chord.
                .padding(start = side * 0.03f, end = side * 0.03f, top = side * 0.11f, bottom = EDGE_BUTTON_RESERVE),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = side * 0.07f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CallerName(IncomingCallNotification.title(context, call), Modifier.weight(1f, fill = false))
                Spacer(Modifier.height(2.dp))
                when {
                    call.movedHere -> {
                        val from = call.movingFrom?.ifBlank { null } ?: stringResource(R.string.wear_another_device)
                        MovedChip(stringResource(R.string.wear_moved_from, from), short = from)
                    }
                    call.remoteName != null && call.originate == null && call.visibleNumber != null ->
                        CallSubline(PhoneFormat.display(call.visibleNumber))
                }
            }
            Spacer(Modifier.height(if (small) 2.dp else 8.dp))
            // 48 dp on a 41 mm round (still the minimum touch target), so the name keeps two lines
            // at the largest font size.
            val buttonSize = if (small) 48.dp else 52.dp
            Row(horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 8.dp)) {
                RoundIconButton(
                    icon = if (call.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription = stringResource(if (call.muted) R.string.wear_unmute else R.string.wear_mute),
                    onClick = { actions.setMuted(!call.muted) },
                    checked = call.muted,
                    enabled = answered,
                    size = buttonSize,
                )
                RoundIconButton(
                    icon = Icons.Filled.Dialpad,
                    contentDescription = stringResource(R.string.wear_keypad),
                    onClick = onKeypad,
                    enabled = active,
                    size = buttonSize,
                )
                RoundIconButton(
                    icon = Icons.Filled.MoreHoriz,
                    contentDescription = stringResource(R.string.wear_more),
                    onClick = onMore,
                    enabled = answered,
                    size = buttonSize,
                )
            }
        }
        AriaEdgeButton(
            text = stringResource(R.string.wear_end),
            icon = Icons.Filled.CallEnd,
            onClick = actions::hangup,
            danger = true,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        volume?.let { VolumeArc(it) }
    }
}

/** Room kept above the screen's bottom for the edge button (Small, 56 dp, plus its padding). */
private val EDGE_BUTTON_RESERVE = 62.dp

/** The curved top text of a call: a green dot and the timer while it runs, else its state. */
@Composable
fun CallTimeText(text: String, live: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val style = TimeTextDefaults.timeTextStyle(color = if (live) scheme.primary else scheme.onSurfaceVariant)
    TimeText { _ ->
        if (live) {
            curvedComposable {
                Box(Modifier.padding(end = 4.dp).size(6.dp).clip(CircleShape).background(scheme.primary))
            }
        }
        timeTextCurvedText(text, style = style)
    }
}

/** The timer ("1:27", counted from the original start of a moved call) or the call's state. */
@Composable
internal fun callTimerText(call: WatchCall, connecting: Boolean): String {
    val connectedAt = call.connectedAtElapsed
    val original = call.originalStartMillis
    var nowElapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var nowEpoch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connectedAt, original) {
        while (connectedAt != null || original != null) {
            nowElapsed = SystemClock.elapsedRealtime()
            nowEpoch = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val seconds = if (connectedAt != null) CallClock.elapsedSeconds(connectedAt, nowElapsed, original, nowEpoch) else null
    return when {
        call.originate != null && connecting -> stringResource(R.string.wear_connecting)
        call.phase == WatchCallPhase.Held -> stringResource(R.string.wear_on_hold)
        call.phase == WatchCallPhase.Dialing -> stringResource(R.string.wear_calling)
        seconds == null -> stringResource(R.string.wear_connecting)
        else -> CallClock.format(seconds)
    }
}

@Composable
private fun EndedPane(
    call: WatchCall,
    offer: WatchCallEffect.OfferOtherMode?,
    movedTo: String?,
    onTalkElsewhere: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val reason = (call.phase as? WatchCallPhase.Ended)?.reason
    val name = if (call.originate != null) PhoneFormat.display(call.originate.to) else IncomingCallNotification.title(context, call)
    AriaScreen {
        item { CallAvatar(name = call.remoteName, number = call.visibleNumber.orEmpty(), size = 36.dp) }
        item { CallerName(name) }
        if (reason != null) {
            item {
                Text(
                    text = endedText(reason, movedTo, call.originate?.to),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (offer != null) {
            item {
                Text(
                    text = stringResource(R.string.wear_offer_other_mode),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            item {
                Button(onClick = { onTalkElsewhere(offer.destination) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_choose_another), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
            item {
                FilledTonalButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_cancel), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
internal fun endedText(reason: WatchEndReason, movedTo: String?, originateTo: String? = null): String = when (reason) {
    WatchEndReason.HUNG_UP, WatchEndReason.REMOTE_HUNG_UP -> stringResource(R.string.wear_call_ended)
    WatchEndReason.DECLINED -> stringResource(R.string.wear_call_declined)
    WatchEndReason.ANSWERED_ELSEWHERE -> stringResource(R.string.wear_answered_elsewhere)
    WatchEndReason.CALLER_CANCELED -> stringResource(R.string.wear_missed_call)
    WatchEndReason.MOVED ->
        movedTo?.let { stringResource(R.string.wear_moved_to, it) } ?: stringResource(R.string.wear_call_moved)
    WatchEndReason.BUSY -> stringResource(R.string.wear_call_busy)
    WatchEndReason.STAYED_ELSEWHERE -> stringResource(R.string.wear_call_stayed)
    // A call another device asked for, to an emergency number: refused, and the user is told why.
    WatchEndReason.FAILED ->
        if (originateTo != null && WatchEmergency.isEmergency(originateTo)) {
            stringResource(R.string.wear_err_emergency)
        } else {
            stringResource(R.string.wear_err_failed)
        }
    WatchEndReason.NO_NETWORK -> stringResource(R.string.wear_reason_no_network)
    WatchEndReason.NO_MICROPHONE -> stringResource(R.string.wear_reason_no_microphone)
    WatchEndReason.ENGINE_UNAVAILABLE -> stringResource(R.string.wear_reason_not_registered)
}
