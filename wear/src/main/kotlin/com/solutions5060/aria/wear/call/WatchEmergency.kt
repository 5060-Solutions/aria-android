package com.solutions5060.aria.wear.call

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/**
 * Emergency numbers never go over VoIP and never to the PBX: the gateway cannot
 * give a dispatcher a location or a callback path. The watch only hands the
 * number to a dialer when it has telephony; otherwise the screen says to use a phone.
 */
object WatchEmergency {
    private const val TAG = "WatchEmergency"

    /** The desktop list, used only if the core cannot answer. Failing open would route 911 over VoIP. */
    private val FALLBACK_NUMBERS = setOf("911", "112", "999", "000")

    @Volatile
    internal var coreCheck: (String) -> Boolean = { uniffi.aria_mobile.isEmergencyNumber(it) }

    /** Core's answer; when the core cannot answer, the fallback set after normalizing (fails closed). */
    fun isEmergency(dial: String): Boolean = try {
        coreCheck(dial)
    } catch (e: Throwable) {
        runCatching { Log.w(TAG, "Core emergency check unavailable: ${e.javaClass.simpleName}") }
        dialNumber(dial) in FALLBACK_NUMBERS
    }

    /** The digits to dial: no scheme, host, parameters or separators. */
    internal fun dialNumber(dial: String): String {
        var s = dial.trim()
        for (prefix in listOf("sips:", "sip:", "tel:")) {
            if (s.startsWith(prefix, ignoreCase = true)) {
                s = s.substring(prefix.length)
                break
            }
        }
        s = s.substringBefore('@').substringBefore(';')
        return s.filterNot { it == ' ' || it == '-' || it == '.' || it == '(' || it == ')' }
    }

    /** ACTION_DIAL tel: when the watch has FEATURE_TELEPHONY; else null and the screen says to use a phone. */
    fun dialIntent(context: Context, dial: String): Intent? {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return null
        return Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", dialNumber(dial), null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
