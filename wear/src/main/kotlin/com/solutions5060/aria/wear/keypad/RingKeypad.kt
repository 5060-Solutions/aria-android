package com.solutions5060.aria.wear.keypad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.solutions5060.aria.wear.R
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** How long a key is held, without moving off it, before it counts as a long press. */
private const val LONG_PRESS_MS = 600L

/** Crown travel, in pixels, for one step around the ring. */
private const val ROTARY_STEP_PX = 40f

/** How long a key chosen with the crown stays chosen without another turn. */
private const val CROWN_IDLE_MS = 4_000L

/** Test tag of the ring's touch surface. */
const val RING_KEYPAD_TAG = "ring_keypad"

/** Test tag of one key's accessibility node. */
fun ringKeyTag(key: Char) = "ring_key_$key"

/** What a key is called aloud: the digit, or the symbol's name. */
@Composable
fun ringKeyLabel(key: Char): String = when (key) {
    '*' -> stringResource(R.string.wear_key_star)
    '#' -> stringResource(R.string.wear_key_pound)
    else -> key.toString()
}

/**
 * The clock-face keypad (see [RingGeometry]). Touching a key highlights it and shows it big in
 * the middle; sliding moves to another key; the key under the finger is sent only on lift, so a
 * wrong touch costs nothing. [onLongKey] fires once a key is held still (lift then sends nothing).
 * The crown steps around the ring; tapping the middle then sends the chosen key.
 *
 * Every move of a touch that starts on the ring is consumed, so the screen is not swiped away
 * while sliding around it. TalkBack sees one button per key, and a custom action shows the
 * keys as a plain list instead.
 *
 * [center] draws the middle while no key is chosen (the number and Call, or the sent digits).
 */
@Composable
fun RingKeypad(
    onKey: (Char) -> Unit,
    modifier: Modifier = Modifier,
    onLongKey: ((Char) -> Unit)? = null,
    center: @Composable BoxScope.() -> Unit,
) {
    var asList by remember { mutableStateOf(false) }
    if (asList) {
        KeyList(onKey = onKey, onRing = { asList = false })
        return
    }
    val haptics = LocalHapticFeedback.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val currentOnKey by rememberUpdatedState(onKey)
    val currentOnLongKey by rememberUpdatedState(onLongKey)
    var pressed by remember { mutableStateOf<Char?>(null) }
    var crown by remember { mutableStateOf<Char?>(null) }
    var crownTurn by remember { mutableStateOf(0) }
    var rotary by remember { mutableFloatStateOf(0f) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(crownTurn) {
        if (crown != null) {
            delay(CROWN_IDLE_MS)
            crown = null
        }
    }
    val scheme = MaterialTheme.colorScheme
    val listLabel = stringResource(R.string.wear_keypad_as_list)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .testTag(RING_KEYPAD_TAG)
            .semantics {
                customActions = listOf(CustomAccessibilityAction(listLabel) { asList = true; true })
            }
            .onRotaryScrollEvent { event ->
                rotary += event.verticalScrollPixels
                if (abs(rotary) >= ROTARY_STEP_PX) {
                    val step = if (rotary > 0) 1 else -1
                    val keys = RingGeometry.KEYS
                    val from = crown?.let { keys.indexOf(it) } ?: if (step > 0) -1 else 0
                    crown = keys[(from + step + keys.size) % keys.size]
                    crownTurn++
                    rotary = 0f
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
                true
            }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) {
                val side = size.width.toFloat()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var key = RingGeometry.keyAt(down.position.x, down.position.y, side)
                    if (key == null) {
                        // A touch in the middle belongs to its buttons; only a drag is kept from
                        // reaching swipe-to-dismiss (a tap there is left alone).
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if ((change.position - down.position).getDistance() > touchSlop) change.consume()
                        }
                        return@awaitEachGesture
                    }
                    down.consume()
                    crown = null
                    pressed = key
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    var longFired = false
                    var since = down.uptimeMillis
                    var last = down.uptimeMillis
                    fun fireLong(on: Char) {
                        longFired = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentOnLongKey?.invoke(on)
                    }
                    while (true) {
                        val held = key
                        // A finger held still sends no events: the long press fires when its time is up.
                        val waitsForLong = !longFired && held != null && currentOnLongKey != null
                        val event = if (waitsForLong) {
                            withTimeoutOrNull((LONG_PRESS_MS - (last - since)).coerceAtLeast(0L)) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            if (held != null) fireLong(held)
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        last = change.uptimeMillis
                        val now = RingGeometry.keyAt(change.position.x, change.position.y, side)
                        val longDue = !longFired && now != null && now == key && currentOnLongKey != null &&
                            change.uptimeMillis - since >= LONG_PRESS_MS
                        if (!change.pressed) {
                            if (longDue) {
                                // Held long enough on the same key, even if no timeout ran (events came late).
                                if (now != null) fireLong(now)
                            } else if (!longFired && now != null) {
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                currentOnKey(now)
                            }
                            break
                        }
                        if (now != key) {
                            key = now
                            pressed = now
                            since = change.uptimeMillis
                            if (now != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        } else if (longDue) {
                            if (now != null) fireLong(now)
                        }
                    }
                    pressed = null
                }
            },
    ) {
        val side = constraints.maxWidth.toFloat()
        val density = LocalDensity.current
        val gap = with(density) { 3.dp.toPx() }
        val shown = pressed ?: crown
        Canvas(Modifier.fillMaxSize()) {
            val mid0 = this.center
            val r = size.minDimension / 2
            val inner = r * RingGeometry.INNER_RADIUS_FRACTION
            val band = r - inner
            val mid = inner + band / 2
            for (k in RingGeometry.KEYS) {
                drawArc(
                    color = if (k == shown) scheme.primary else scheme.surfaceContainerHigh,
                    startAngle = RingGeometry.startAngle(k) - 90f,
                    sweepAngle = 30f,
                    useCenter = false,
                    topLeft = Offset(mid0.x - mid, mid0.y - mid),
                    size = Size(mid * 2, mid * 2),
                    style = Stroke(width = band),
                )
            }
            // Black spokes between the wedges.
            for (i in 0 until 12) {
                val a = Math.toRadians(i * 30.0 + 15.0)
                val dx = kotlin.math.sin(a).toFloat()
                val dy = -kotlin.math.cos(a).toFloat()
                drawLine(
                    color = Color.Black,
                    start = Offset(mid0.x + dx * inner, mid0.y + dy * inner),
                    end = Offset(mid0.x + dx * r, mid0.y + dy * r),
                    strokeWidth = gap,
                )
            }
        }
        // One node per key, for its label and for TalkBack: no pointer handling of its own.
        val keySizePx = with(density) { 40.dp.toPx() }
        for (k in RingGeometry.KEYS) {
            val (x, y) = RingGeometry.keyCenter(k, side)
            val label = ringKeyLabel(k)
            val longLabel = if (k == '0' && onLongKey != null) stringResource(R.string.wear_key_plus) else null
            Box(
                Modifier
                    .offset { IntOffset((x - keySizePx / 2).roundToInt(), (y - keySizePx / 2).roundToInt()) }
                    .size(40.dp)
                    .testTag(ringKeyTag(k))
                    .clearAndSetSemantics {
                        role = Role.Button
                        contentDescription = label
                        onClick(label) { currentOnKey(k); true }
                        if (longLabel != null) onLongClick(longLabel) { currentOnLongKey?.invoke(k); true }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = k.toString(),
                    color = if (k == shown) scheme.onPrimary else scheme.onSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        // The middle: the chosen key big ("Lift to send"), or the caller's own content.
        val innerDp = with(density) { (side / 2 * RingGeometry.INNER_RADIUS_FRACTION * 2).toDp() }
        Box(Modifier.align(Alignment.Center).size(innerDp), contentAlignment = Alignment.Center) {
            when {
                pressed != null -> KeyPreview(pressed!!, stringResource(R.string.wear_keypad_lift_to_send))
                crown != null -> {
                    val chosen = crown!!
                    Box(
                        Modifier.fillMaxSize().clip(CircleShape).clickable(onClickLabel = ringKeyLabel(chosen)) {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            currentOnKey(chosen)
                            crownTurn++
                        },
                        contentAlignment = Alignment.Center,
                    ) { KeyPreview(chosen, stringResource(R.string.wear_keypad_tap_to_send)) }
                }
                else -> center()
            }
        }
    }
}

@Composable
private fun KeyPreview(key: Char, hint: String) {
    val scheme = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(scheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(key.toString(), color = scheme.onPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        }
        Text(hint, color = scheme.onSurface, fontSize = 12.sp, maxLines = 1)
    }
}

/** The accessibility fallback: the twelve keys as an ordinary list, and a way back to the ring. */
@Composable
private fun KeyList(onKey: (Char) -> Unit, onRing: () -> Unit) {
    val state = rememberScalingLazyListState()
    ScreenScaffold(scrollState = state) { padding ->
        ScalingLazyColumn(state = state, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            items(RingGeometry.KEYS) { k ->
                val label = ringKeyLabel(k)
                Button(onClick = { onKey(k) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }) {
                    Text(k.toString(), fontSize = 20.sp)
                }
            }
            item {
                Button(onClick = onRing, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wear_keypad_as_ring))
                }
            }
        }
    }
}
