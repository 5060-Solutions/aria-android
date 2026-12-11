package com.solutions5060.aria.wear.settings

import android.content.Context
import com.solutions5060.aria.watch.PhoneSettings

/** The watch's app language. Task: follows the phone's by default (see [onPhoneSettings]). */
object WatchLanguage {
    private const val PREFS = "watch_language"
    private const val KEY_PHONE_TAG = "phone_tag"

    /** The phone app's language as it last said ("" or absent: the phone follows its system). */
    fun phoneTag(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PHONE_TAG, null)?.ifEmpty { null }

    /** The phone sent its settings: keep its language for "Same as phone". */
    fun onPhoneSettings(context: Context, settings: PhoneSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PHONE_TAG, settings.languageTag.orEmpty())
            .apply()
    }
}
