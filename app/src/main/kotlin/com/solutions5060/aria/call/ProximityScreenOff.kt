package com.solutions5060.aria.call

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Screen off near the ear. The proximity wake lock blanks the display (and
 * ignores touches) while something is close to the sensor, and only while it
 * is held, so it is held for a connected call on the earpiece and nothing else.
 */
object ProximityScreenOff {
    /** True for a connected call on the earpiece; false on speaker, a headset, Bluetooth, or while ringing. */
    fun wanted(connected: Boolean, route: AudioRouteType?): Boolean =
        connected && (route == null || route == AudioRouteType.EARPIECE)
}

/** Holds the proximity wake lock while [enabled] and this composable is on screen. */
@Composable
fun ProximityScreenOffEffect(enabled: Boolean) {
    val context = LocalContext.current
    DisposableEffect(enabled) {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val lock = if (enabled && power?.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) == true) {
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
