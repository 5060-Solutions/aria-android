package com.solutions5060.aria.wear.keypad

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.material3.ScreenScaffold
import com.solutions5060.aria.wear.R

/**
 * The dial pad screen: the clock-face ring with the number and Call in the middle. A
 * full-screen dialer: the clock would sit on the ring, so it is left out here. DTMF is not
 * sent from here.
 */
@Composable
fun KeypadScreen(
    onCall: (number: String) -> Unit,
    onQuickCall: ((number: String) -> Unit)?,
    /** The middle button's name; Call unless another screen reuses the pad to pick a number. */
    actionLabel: String = stringResource(R.string.wear_call),
    actionIcon: ImageVector = Icons.Filled.Call,
) {
    var typed by rememberSaveable { mutableStateOf("") }
    ScreenScaffold(timeText = {}) {
        DialPad(
            number = typed,
            onKey = { typed = Keypad.append(typed, it) },
            onBackspace = { typed = Keypad.backspace(typed) },
            onClear = { typed = "" },
            onCall = { if (typed.isNotEmpty()) onCall(typed) },
            onQuickCall = onQuickCall?.let { quick -> { if (typed.isNotEmpty()) quick(typed) } },
            actionLabel = actionLabel,
            actionIcon = actionIcon,
        )
    }
}
