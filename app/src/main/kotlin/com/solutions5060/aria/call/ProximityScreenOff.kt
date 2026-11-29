package com.solutions5060.aria.call

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext

/**
 * Screen off near the ear. The proximity wake lock blanks the display (and
 * ignores touches) while something is close to the sensor, and only while it
 * is held, so it is held for a connected call on the earpiece and nothing else.
 */
object ProximityScreenOff {
    /**
     * True for a connected call on the earpiece; false on speaker, a headset, Bluetooth, while
     * ringing, and while the keypad is open (the phone is then held out in front to be tapped).
     */
    fun wanted(connected: Boolean, route: AudioRouteType?, keypadOpen: Boolean = false): Boolean =
        connected && !keypadOpen && (route == null || route == AudioRouteType.EARPIECE)
}

/**
 * Holds the proximity wake lock while [enabled] and the screen is started: it is let go when the
 * app leaves the foreground (Home during an earpiece call), so the lock never outlives the screen.
 */
@Composable
fun ProximityScreenOffEffect(enabled: Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var started by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) started = true
            if (event == Lifecycle.Event.ON_STOP) started = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val hold = enabled && started
    DisposableEffect(hold) {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val lock = if (hold && power?.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) == true) {
            power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "aria:proximity").apply {
                setReferenceCounted(false)
                acquire()
            }
        } else {
            null
        }
        onDispose { lock?.takeIf { it.isHeld }?.release() }
    }
}
