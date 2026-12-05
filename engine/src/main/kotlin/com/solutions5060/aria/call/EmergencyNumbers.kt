package com.solutions5060.aria.call

import android.util.Log

/**
 * The one emergency-number check for the phone and the watch. The core
 * (`isEmergencyNumber`) decides; when it cannot answer (its native library
 * failed to load) a fixed set decides after normalizing, so a broken core can
 * never make an emergency number look ordinary.
 */
object EmergencyNumbers {
    private const val TAG = "EmergencyNumbers"

    /** The desktop list, used only if the core cannot answer. Failing open would route 911 over VoIP. */
    private val FALLBACK_NUMBERS = setOf("911", "112", "999", "000")

    /** The core's answer. A test seam: the native core is not loaded in JVM tests. */
    @Volatile
    var coreCheck: (String) -> Boolean = { uniffi.aria_mobile.isEmergencyNumber(it) }

    fun isEmergency(dial: String): Boolean = try {
        coreCheck(dial)
    } catch (e: Throwable) {
        // Logging must not be what fails.
        runCatching { Log.w(TAG, "Core emergency check unavailable: ${e.javaClass.simpleName}") }
        fallbackIsEmergency(dial)
    }

    fun fallbackIsEmergency(dial: String): Boolean = FALLBACK_NUMBERS.contains(normalize(dial))

    /** The digits to dial: no scheme, host, parameters, spaces, dashes, dots or parentheses. */
    fun normalize(dial: String): String {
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
}
