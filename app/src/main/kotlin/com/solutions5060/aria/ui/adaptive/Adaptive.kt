package com.solutions5060.aria.ui.adaptive

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowSize
import androidx.compose.foundation.layout.Box
import androidx.window.core.layout.WindowSizeClass

/** The window's width class (Material window size classes: under 600 dp, 600 to 839, 840 and up). */
enum class WidthClass { Compact, Medium, Expanded }

@Composable
fun rememberWidthClass(): WidthClass {
    val sizeClass = currentWindowAdaptiveInfo().windowSizeClass
    return when {
        sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> WidthClass.Expanded
        sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> WidthClass.Medium
        else -> WidthClass.Compact
    }
}

/** Medium and expanded windows: a navigation rail and list-detail screens. */
@Composable
fun isWideWindow(): Boolean = rememberWidthClass() != WidthClass.Compact

/**
 * How the list-detail screens (History, Voicemail, Messages) split the width.
 * The list takes 40 % of the width, between [ListMin] and [ListMax]; two panes
 * are only used when the detail still gets [DetailMin] beside the list, so a
 * 7-inch tablet in portrait (600 dp, about 500 dp beside the rail) keeps the
 * single-column phone layout instead of a detail pane too narrow for its
 * buttons. [ListMin] is the narrowest list whose rows keep a readable name.
 */
object PaneLayout {
    val ListMin = 340.dp
    val ListMax = 420.dp
    val DetailMin = 360.dp

    /** The collapsed navigation rail beside the content on medium and expanded windows. */
    val RailWidth = 96.dp

    /** The list pane's width in [total], the width both panes share. */
    fun listWidth(total: Dp): Dp = (total * 0.4f).coerceIn(ListMin, ListMax)

    /** True when [total] holds the list and a detail of at least [DetailMin]. */
    fun fitsTwoPanes(total: Dp): Boolean = total - listWidth(total) >= DetailMin

    /** True when a window of [windowWidth], less the rail, holds both panes. */
    fun twoPaneWindow(windowWidth: Dp): Boolean = fitsTwoPanes(windowWidth - RailWidth)
}

/** True when the list-detail screens show their detail beside the list (see [PaneLayout]). */
@Composable
fun isTwoPaneWindow(): Boolean {
    val width = with(LocalDensity.current) { currentWindowSize().width.toDp() }
    return isWideWindow() && PaneLayout.twoPaneWindow(width)
}

/**
 * List on the left, detail on the right, side by side. The list's width comes
 * from [PaneLayout.listWidth].
 */
@Composable
fun ListDetail(
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val listWidth = PaneLayout.listWidth(maxWidth)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(listWidth).fillMaxHeight()) { list() }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
        }
    }
}

/**
 * The widest a single column of rows, fields or text runs on a tablet: the
 * same width Settings uses, so its sub-screens line up with it. Any window
 * wider than this (a tablet, a phone in landscape, a split screen) is
 * capped; narrower ones (every phone in portrait) are not changed.
 */
val ReadableMaxWidth = 640.dp

/**
 * Fills the incoming width up to [maxWidth] and centers the result; put it
 * first, before the screen's own fillMaxSize / padding / scroll, so a
 * sub-screen does not stretch its rows and fields across a tablet.
 */
fun Modifier.readableWidth(maxWidth: Dp = ReadableMaxWidth): Modifier =
    this.fillMaxWidth()
        .wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = maxWidth)
        .fillMaxWidth()

/**
 * The item a detail pane shows: the one the user chose while it is still in
 * the list, else the first (newest), so a wide window never opens on an empty
 * "select something" pane while there is something to show.
 */
fun selectedOrFirst(chosenId: String?, ids: List<String>): String? =
    chosenId?.takeIf { it in ids } ?: ids.firstOrNull()
