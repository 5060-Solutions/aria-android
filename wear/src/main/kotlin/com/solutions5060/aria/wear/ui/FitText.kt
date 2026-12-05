package com.solutions5060.aria.wear.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.LocalTextStyle

/**
 * A one-line label that shrinks (down to 10 sp) before it is cut, for the few labels that sit in a
 * fixed width on a small round screen (home tiles, Answer and Decline). Only past the floor does it end in an ellipsis.
 */
@Composable
fun FitText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified) {
    val shown = if (color != Color.Unspecified) color else style.color.takeIf { it != Color.Unspecified } ?: LocalContentColor.current
    val max = if (style.fontSize.isSp) style.fontSize else 14.sp
    BasicText(
        text = text,
        modifier = modifier,
        // The line height follows the chosen size, so a shrunk line also takes less height.
        style = style.merge(color = shown, textAlign = TextAlign.Center, lineHeight = 1.15.em),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = if (max.value < 10f) max else 10.sp, maxFontSize = max),
    )
}
