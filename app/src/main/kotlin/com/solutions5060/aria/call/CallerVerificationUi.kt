package com.solutions5060.aria.call

import android.content.Context
import androidx.core.content.edit

/**
 * Settings > Calling > "Show caller verification". Off by default; the
 * verdict is kept either way, and only shown when this is on. Its own prefs
 * file, so signing out does not reset it.
 */
object CallerVerificationSetting {
    private const val PREFS = "aria_ui_prefs"
    private const val KEY = "show_caller_verification"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, enabled) }
    }

    /** The badge to show: the verdict's, only when the setting is on. */
    fun badgeToShow(enabled: Boolean, verification: CallerVerification?): CallerBadge? =
        if (enabled) verification?.badge() else null
}

/** The words for each badge. */
object CallerBadges {
    @androidx.annotation.StringRes
    fun stringRes(badge: CallerBadge): Int = when (badge) {
        CallerBadge.VERIFIED -> com.solutions5060.aria.R.string.caller_verified
        CallerBadge.PARTIAL -> com.solutions5060.aria.R.string.caller_partially_verified
        CallerBadge.FAILED -> com.solutions5060.aria.R.string.caller_not_verified
    }

    fun label(badge: CallerBadge): String = when (badge) {
        CallerBadge.VERIFIED -> com.solutions5060.aria.Txt.get(stringRes(badge), "Verified caller")
        CallerBadge.PARTIAL -> com.solutions5060.aria.Txt.get(stringRes(badge), "Partially verified")
        CallerBadge.FAILED -> com.solutions5060.aria.Txt.get(stringRes(badge), "Caller ID could not be verified")
    }
}
