package com.solutions5060.aria.wear.call

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.solutions5060.aria.call.EmergencyNumbers

/**
 * Emergency numbers never go over VoIP and never to the PBX: the gateway cannot
 * give a dispatcher a location or a callback path. The watch only hands the
 * number to a dialer when it has telephony; otherwise the screen says to use a phone.
 */
object WatchEmergency {
    /** The shared check's core seam, kept here so tests can set it. */
    internal var coreCheck: (String) -> Boolean
        get() = EmergencyNumbers.coreCheck
        set(value) {
            EmergencyNumbers.coreCheck = value
        }

    /** Core's answer; when the core cannot answer, the fallback set after normalizing (fails closed). */
    fun isEmergency(dial: String): Boolean = EmergencyNumbers.isEmergency(dial)

    /** The digits to dial: no scheme, host, parameters or separators. */
    internal fun dialNumber(dial: String): String = EmergencyNumbers.normalize(dial)

    /** ACTION_DIAL tel: when the watch has FEATURE_TELEPHONY; else null and the screen says to use a phone. */
    fun dialIntent(context: Context, dial: String): Intent? {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return null
        return Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", dialNumber(dial), null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
