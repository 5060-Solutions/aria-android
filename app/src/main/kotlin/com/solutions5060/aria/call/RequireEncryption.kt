package com.solutions5060.aria.call

import android.content.Context
import androidx.core.content.edit
import uniffi.aria_mobile.CallState

/**
 * "Require encryption": a call whose audio is not SRTP-encrypted is ended, with
 * a clear reason, instead of being carried in the clear with a warning
 * (desktop's `sdes-required` mode, aria #120). Off by default, as on desktop:
 * best-effort encryption with the amber open-lock notice stays the default.
 *
 * The phone does not speak SIP; the PBX gateway and the core negotiate the
 * media. So the check is on what the core reports as actually negotiated
 * (`CallInfo.encrypted`), on connect and on every later report (a media
 * re-offer that drops the crypto).
 */
object RequireEncryption {
    private const val PREFS = "aria_prefs"
    private const val KEY = "require_encryption"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, enabled) }
    }

    /**
     * Whether a call in [state], reported [encrypted], must be ended because
     * encryption is [required]. Only a state that carries a negotiated answer
     * counts ([CallEncryption.reported]); before Connected `false` means
     * nothing has been negotiated yet.
     */
    fun mustEnd(required: Boolean, state: CallState, encrypted: Boolean): Boolean =
        required && CallEncryption.reported(state, encrypted) == false
}
