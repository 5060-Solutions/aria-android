package com.solutions5060.aria.wear.ui

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.LocalTextStyle

/**
 * A one-line label that shrinks (down to [minSize]) before it is cut, for the few labels that sit in a
 * fixed width on a small round screen (home tiles, Answer and Decline). Only past the floor does it end
 * in an ellipsis. The default floor, 12 sp, is the smallest size Wear's own type scale uses for labels,
 * so a shrunk label stays readable at a glance.
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    minSize: TextUnit = 12.sp,
) {
    val shown = if (color != Color.Unspecified) color else style.color.takeIf { it != Color.Unspecified } ?: LocalContentColor.current
    val max = if (style.fontSize.isSp) style.fontSize else 14.sp
    BasicText(
        text = text,
        modifier = modifier,
        // The line height follows the chosen size, so a shrunk line also takes less height.
        style = style.merge(color = shown, textAlign = TextAlign.Center, lineHeight = 1.15.em),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = if (max.value < minSize.value) max else minSize, maxFontSize = max),
    )
}

/**
 * Whether [text] fits on one line of [width] at [style], or at [minSize] when that is smaller (the
 * size [FitText] can shrink to). The measure uses the current density, so it follows the user's
 * font size: a label that fits at the default size may not at the largest.
 */
@Composable
fun fitsOneLine(text: String, style: TextStyle, width: Dp, minSize: TextUnit = 12.sp): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val size = if (style.fontSize.isSp && style.fontSize.value > minSize.value) minSize else style.fontSize
    return remember(text, style, size, widthPx, density) {
        measurer.measure(text, style.merge(fontSize = size), maxLines = 1, softWrap = false).size.width <= widthPx
    }
}

/**
 * Text that wraps to [maxLines] and, only when it would still be cut or would have to break a word
 * in two, shrinks (down to [minSize], 12 sp) until it fits, so a narrow slot (a split switch's
 * label, a list row beside an avatar) shows the whole text at the largest system font size. At the
 * floor it ends in an ellipsis if it must; a string with no spaces (a long number) may then break.
 */
@Composable
fun WrapText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 3,
    minSize: TextUnit = 12.sp,
) {
    val shown = if (color != Color.Unspecified) color else style.color.takeIf { it != Color.Unspecified } ?: LocalContentColor.current
    val max = if (style.fontSize.isSp) style.fontSize else 14.sp
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(color = shown),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        autoSize = if (max.value > minSize.value) WholeWords(minSize, max) else null,
    )
}

/** Steps the size down from [max] to [min] until the text fits without cutting or splitting a word. */
private class WholeWords(private val min: TextUnit, private val max: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = max.value
        while (size > min.value) {
            val layout = performLayout(constraints, text, size.sp)
            if (!layout.hasVisualOverflow && !layout.splitsAWord()) return size.sp
            size -= STEP
        }
        return min
    }

    private fun TextLayoutResult.splitsAWord(): Boolean {
        val chars = layoutInput.text.text
        return (0 until lineCount - 1).any { line ->
            val end = getLineEnd(line)
            end in 1 until chars.length && chars[end - 1].isLetterOrDigit() && chars[end].isLetterOrDigit()
        }
    }

    override fun equals(other: Any?): Boolean = other is WholeWords && other.min == min && other.max == max

    override fun hashCode(): Int = 31 * min.hashCode() + max.hashCode()

    private companion object {
        const val STEP = 0.5f
    }
}
