package com.solutions5060.aria.wear.ui.components

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.animation.core.Easing
import androidx.compose.ui.unit.em
import androidx.compose.ui.platform.LocalConfiguration
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.solutions5060.aria.wear.ui.WrapText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.Composable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.timeTextCurvedText
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.ui.FitText
import com.solutions5060.aria.wear.ui.fitsOneLine
import com.solutions5060.aria.wear.ui.theme.AriaWearColors

// On a round display the usable width falls away quickly above and below the centre.
@Composable
internal fun roundListInset() = with(LocalConfiguration.current) {
    if (isScreenRound) screenWidthDp.dp * 0.09f else 0.dp
}

// Keep complete rows at their system size. Fade the following row on its way out, before the
// narrow ends of the circle cut through its label. Use the height of the row to start the fade
// at the same distance from the glass for a wrapped row as for a single-line row.
private val RoundListScaling = ScalingLazyColumnDefaults.scalingParams(
    edgeAlpha = 0f,
    // A transparent row with nonzero size still accepts taps at the bezel.
    edgeScale = 0f,
    minElementHeight = 0f,
    maxElementHeight = 0.55f,
    minTransitionArea = 0.13f,
    maxTransitionArea = 0.68f,
    // Finish the transition in the first third so readable rows remain at full size.
    scaleInterpolator = Easing { (it * it * 9f).coerceAtMost(1f) },
)

/**
 * The frame every watch screen is built on: curved clock (with [title] as curved leading text
 * when given), a scrolling list with round-safe, screen-size-scaled padding and rotary (crown)
 * scrolling, and an optional [edgeButton] slot for the screen's one primary action.
 */
@Composable
fun AriaScreen(
    title: String? = null,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    // Opens at the first item (not centered on the second), clear of the curved title.
    listState: ScalingLazyListState = rememberScalingLazyListState(initialCenterItemIndex = 0),
    content: ScalingLazyListScope.() -> Unit,
) {
    // A screen title takes the clock's place at the top (as in the approved mockups); screens
    // without one show the time.
    val timeText: @Composable () -> Unit = { AriaTimeText(title) }
    // The curved text grows with the user's font size but the scaffold's top padding does not: at
    // the largest size the first item would touch it, so the list starts lower by the difference.
    val curveGrowth = CURVED_TEXT_HEIGHT * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    val list: @Composable BoxScope.(PaddingValues) -> Unit = { padding ->
        // The scaffold's padding scales with the screen (192 dp and 227 dp rounds alike) and
        // already reserves room for the curved text and the edge button. ScalingLazyColumn's
        // default rotary behavior stays on, so the crown scrolls the list.
        val direction = LocalLayoutDirection.current
        val inset = roundListInset()
        val config = LocalConfiguration.current
        val round = config.isScreenRound
        val cap = if (round) config.screenHeightDp.dp * 0.17f else 0.dp
        val top = if (round && title != null) maxOf(cap, 34.dp * config.fontScale) else cap
        ScalingLazyColumn(
            state = listState,
            autoCentering = if (round) null else AutoCenteringParams(),
            scalingParams = if (round) RoundListScaling else ScalingLazyColumnDefaults.scalingParams(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = maxOf(padding.calculateStartPadding(direction), inset),
                top = maxOf(padding.calculateTopPadding() + curveGrowth, top),
                end = maxOf(padding.calculateEndPadding(direction), inset),
                bottom = maxOf(padding.calculateBottomPadding(), cap),
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
    if (edgeButton != null) {
        ScreenScaffold(scrollState = listState, timeText = timeText, edgeButton = edgeButton, content = list)
    } else {
        ScreenScaffold(scrollState = listState, timeText = timeText, content = list)
    }
}

/** About the height of the curved text at the default font size. */
private val CURVED_TEXT_HEIGHT = 24.dp

/** The curved text at the top of a screen: [title] when given, else the time. */
@Composable
fun AriaTimeText(title: String? = null) {
    TimeText { time -> timeTextCurvedText(title?.let(::curvedTitle) ?: time) }
}

/** The longest title the top curve holds on a 41 mm round before it runs down the side. */
const val CURVED_TITLE_MAX = 15

/** [title] cut to [CURVED_TITLE_MAX] characters with an ellipsis, so it stays on the top arc. */
fun curvedTitle(title: String): String =
    if (title.length <= CURVED_TITLE_MAX) title else title.take(CURVED_TITLE_MAX - 1).trimEnd() + "…"

/**
 * The screen's one primary action, wrapping the Material 3 EdgeButton. [danger] paints it call
 * red and shows only the icon: white on red is about 3.9:1, enough for a glyph but not for text,
 * so [text] becomes the accessibility label instead.
 */
@Composable
fun AriaEdgeButton(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** A long press (held [LONG_PRESS_MS]); the click that ends it is then ignored. */
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val currentLongClick by rememberUpdatedState(onLongClick)
    var longFired by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    if (enabled && onLongClick != null) {
        LaunchedEffect(interactions) {
            var pending: Job? = null
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        longFired = false
                        pending?.cancel()
                        pending = launch {
                            delay(LONG_PRESS_MS)
                            longFired = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentLongClick?.invoke()
                        }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> pending?.cancel()
                }
            }
        }
    }
    val longAction = onLongClick
    val longModifier = if (enabled && longAction != null) {
        Modifier.semantics {
            this.onLongClick(label = onLongClickLabel) {
                longAction()
                true
            }
        }
    } else {
        Modifier
    }
    val colors = if (danger) {
        ButtonDefaults.buttonColors(
            containerColor = AriaWearColors.CallRed,
            contentColor = AriaWearColors.OnCallRed,
        )
    } else {
        ButtonDefaults.buttonColors()
    }
    EdgeButton(
        enabled = enabled,
        onClick = {
            if (longFired) longFired = false else onClick()
        },
        modifier = modifier.then(longModifier),
        colors = colors,
        interactionSource = interactions,
    ) {
        if (danger) {
            Icon(icon ?: Icons.Filled.CallEnd, contentDescription = text, modifier = Modifier.size(26.dp))
        } else {
            EdgeButtonLabel(text, icon)
        }
    }
}

/**
 * The edge button's label, never cut: the icon and the text when both fit the button's width, the
 * text alone when only it fits, and the icon alone (the text as its spoken label) when even the
 * text does not, as at the largest system font size on a 41 mm round. The text shrinks to 12 sp
 * at most before it gives way to the icon.
 */
@Composable
private fun EdgeButtonLabel(text: String, icon: ImageVector?) {
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val style = LocalTextStyle.current
        val width = maxWidth
        when {
            icon != null && fitsOneLine(text, style, width - EDGE_ICON - EDGE_GAP) -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(EDGE_ICON))
                Box(Modifier.width(EDGE_GAP))
                FitText(text, style = style)
            }
            icon == null || fitsOneLine(text, style, width) -> FitText(text, style = style)
            else -> Icon(icon, contentDescription = text, modifier = Modifier.size(24.dp))
        }
    }
}

private val EDGE_ICON = 20.dp
private val EDGE_GAP = 6.dp

/** How long the edge button is held before it counts as a long press. */
private const val LONG_PRESS_MS = 500L

/** Round avatar with the caller's [Initials], or a person icon when there is no usable name. */
@Composable
fun InitialsAvatar(name: String?, number: String, size: Dp = 32.dp, emphasized: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val container = if (emphasized) scheme.primaryContainer else scheme.surfaceContainerHigh
    val content = if (emphasized) scheme.onPrimaryContainer else scheme.onSurface
    val initials = Initials.of(name, number)
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(container)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (initials != null) {
            Text(
                text = initials,
                color = content,
                // Never below the 12 sp body minimum.
                fontSize = (size.value * 0.4f).coerceAtLeast(12f).sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        } else {
            Icon(
                Icons.Filled.Person,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(size * 0.55f),
            )
        }
    }
}

/**
 * A dark list row: optional [leading] and [trailing] slots around a title (bold with a dot when
 * [unread]) and a 12 sp subtitle. Both take one line at the default font size and wrap at larger
 * ones (a long name, or a number at the largest system font size), so neither is cut; only the
 * title and a preview can end in an ellipsis. Status values like an extension always wrap.
 */
@Composable
fun AriaListRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    unread: Boolean = false,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    /** The most lines the title wraps to (shrinking to 12 sp first) before it ends in an ellipsis. */
    titleMaxLines: Int = 3,
    /** The subtitle previews longer content (a message, a transcript): it keeps to [PREVIEW_LINES] and ends in an ellipsis. */
    subtitlePreview: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .semantics { this.selected = selected },
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) scheme.surfaceContainerHigh else scheme.surfaceContainer,
            contentColor = scheme.onSurface,
        ),
        border = if (selected) BorderStroke(1.5.dp, scheme.primary) else null,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (leading != null) {
            leading()
            Box(Modifier.width(8.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WrapText(
                    text = title,
                    color = titleColor,
                    style = LocalTextStyle.current.merge(fontSize = 14.sp, lineHeight = 1.18.em, fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium),
                    maxLines = titleMaxLines,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (unread) {
                    Box(
                        Modifier
                            .padding(start = 6.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = scheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 1.2.em,
                    maxLines = if (subtitlePreview) PREVIEW_LINES else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (subtitlePreview) Modifier.testTag(PREVIEW_TAG) else Modifier,
                )
            }
        }
        if (trailing != null) {
            Box(Modifier.width(6.dp))
            trailing()
        }
    }
}

/** Lines of a list row's preview (a message, a transcript): it ends in an ellipsis, as the next screen shows it whole. */
const val PREVIEW_LINES = 2

/** Test tag of a list row's preview, the one text that may end in an ellipsis. */
const val PREVIEW_TAG = "preview"

enum class RoundStyle { Tonal, Primary, Danger }

/**
 * A round icon button, 52 to 56 dp. [checked] fills a Tonal button with the primary color (for
 * toggles such as Mute). Danger is call red with a white glyph and must never carry text.
 */
@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    size: Dp = 52.dp,
    style: RoundStyle = RoundStyle.Tonal,
    checked: Boolean = false,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when {
        style == RoundStyle.Danger -> AriaWearColors.CallRed to AriaWearColors.OnCallRed
        style == RoundStyle.Primary || checked -> scheme.primary to scheme.onPrimary
        else -> scheme.surfaceContainerHigh to scheme.onSurface
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(size)
            .semantics { this.selected = checked },
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = container,
            contentColor = content,
            // A disabled control (before the call is answered) stays legible on black.
            disabledContainerColor = scheme.surfaceContainerLow,
            disabledContentColor = scheme.outline,
        ),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(24.dp))
    }
}

/**
 * A 52 dp round shortcut with a [label] beneath and a count badge at the top right when
 * [badge] is above zero. The accessibility label includes the count. The label keeps to
 * [labelWidth] (shrinking to 12 sp at most), so three shortcuts share a row evenly; the caller
 * checks that it fits (see [fitsOneLine]).
 */
@Composable
fun BadgedShortcut(icon: ImageVector, label: String, badge: Int, labelWidth: Dp, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            RoundIconButton(icon = icon, contentDescription = shortcutDescription(label, badge), onClick = onClick)
            if (badge > 0) CountBadge(badge, Modifier.align(Alignment.TopEnd))
        }
        FitText(
            text = label,
            color = scheme.onSurfaceVariant,
            style = LocalTextStyle.current.merge(fontSize = 12.sp),
            modifier = Modifier.width(labelWidth).clearAndSetSemantics {},
        )
    }
}

/** "Voicemail, 2 new", or the bare label when there is nothing new. */
@Composable
fun shortcutDescription(label: String, badge: Int): String =
    if (badge > 0) stringResource(R.string.wear_shortcut_badge_description, label, badge) else label

/** The green count of a shortcut ("99+" past 99); silent, as the shortcut's label says the count. */
@Composable
fun CountBadge(badge: Int, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .widthIn(min = 18.dp)
            // At least 18 dp: the count's line grows with the user's font size.
            .heightIn(min = 18.dp)
            .clip(CircleShape)
            .background(scheme.primary)
            .padding(horizontal = 4.dp)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (badge > 99) "99+" else badge.toString(),
            color = scheme.onPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
