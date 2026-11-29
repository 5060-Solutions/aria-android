package com.solutions5060.aria.call

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log
import com.solutions5060.aria.service.AriaConnectionService

/**
 * The app's Telecom phone account.
 *
 * On API 30+ the account asks Telecom to write its calls to the system call
 * log ([PhoneAccount.EXTRA_LOG_SELF_MANAGED_CALLS]), so Aria calls show in
 * the Phone app's recents. Telecom does the writing as the platform, so the
 * app needs no call-log permission; the user may still hide a self-managed
 * account's calls in the Phone app's settings.
 *
 * Aria is a self-managed ConnectionService: it draws its own call UI and
 * Telecom arbitrates audio focus, routing and interaction with other calls.
 * A self-managed account must not also claim CAPABILITY_CALL_PROVIDER, which
 * would ask Telecom to route system-dialer calls here.
 */
object TelecomAccount {
    private const val TAG = "TelecomAccount"
    private const val ACCOUNT_ID = "aria_voip"
    private const val LABEL = "Aria VoIP"

    /** Extras of the account. */
    private fun accountExtras(sdkInt: Int): Bundle = Bundle().apply {
        if (sdkInt >= Build.VERSION_CODES.R) putBoolean(PhoneAccount.EXTRA_LOG_SELF_MANAGED_CALLS, true)
    }

    fun handle(context: Context): PhoneAccountHandle =
        PhoneAccountHandle(ComponentName(context, AriaConnectionService::class.java), ACCOUNT_ID)

    /** Registers (or refreshes) the account. Safe to call repeatedly. */
    fun register(context: Context) {
        try {
            val account = PhoneAccount.builder(handle(context), LABEL)
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_SIP, PhoneAccount.SCHEME_TEL))
                .setExtras(accountExtras(Build.VERSION.SDK_INT))
                .build()
            // registerPhoneAccount replaces the account with the same handle, extras
            // included, so an install that registered without the flag picks it up
            // the next time the app starts.
            context.getSystemService(TelecomManager::class.java).registerPhoneAccount(account)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register phone account: $e")
        }
    }
}
