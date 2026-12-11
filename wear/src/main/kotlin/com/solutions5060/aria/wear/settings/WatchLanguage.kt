package com.solutions5060.aria.wear.settings

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import com.solutions5060.aria.watch.PhoneSettings
import java.util.Locale

/** What the person picked for the watch app's language. */
sealed interface WatchLanguageChoice {
    /** Follow the language the phone's Aria uses (the default). */
    data object SameAsPhone : WatchLanguageChoice

    /** Ignore the phone: use the watch's own system language. */
    data object WatchSystem : WatchLanguageChoice

    /** One of [WatchLanguage.SUPPORTED]. */
    data class Specific(val tag: String) : WatchLanguageChoice
}

/** The watch's app language: follows the phone's by default, or the watch's system, or one picked language. */
object WatchLanguage {
    private const val PREFS = "watch_language"
    private const val KEY_PHONE_TAG = "phone_tag"
    private const val KEY_CHOICE = "choice"
    private const val CHOICE_PHONE = "phone"
    private const val CHOICE_SYSTEM = "system"

    /** The languages the watch app ships (res/xml/locales_config.xml). */
    val SUPPORTED = listOf("en", "de", "es", "fr")

    /** The shipped language for [tag] ("de-AT" is "de"), or null for anything else. */
    fun supported(tag: String?): String? {
        val language = tag?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT)
        return language?.takeIf { it in SUPPORTED }
    }

    /** The language tag to apply, or null to use the watch's system language. */
    fun resolve(choice: WatchLanguageChoice, phoneTag: String?): String? = when (choice) {
        WatchLanguageChoice.SameAsPhone -> supported(phoneTag)
        WatchLanguageChoice.WatchSystem -> null
        is WatchLanguageChoice.Specific -> supported(choice.tag)
    }

    /** The phone app's language as it last said ("" or absent: the phone follows its system). */
    fun phoneTag(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PHONE_TAG, null)?.ifEmpty { null }

    fun choice(context: Context): WatchLanguageChoice {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CHOICE, null)
        return when {
            saved == null || saved == CHOICE_PHONE -> WatchLanguageChoice.SameAsPhone
            saved == CHOICE_SYSTEM -> WatchLanguageChoice.WatchSystem
            supported(saved) != null -> WatchLanguageChoice.Specific(saved)
            else -> WatchLanguageChoice.SameAsPhone
        }
    }

    fun setChoice(context: Context, choice: WatchLanguageChoice) {
        val value = when (choice) {
            WatchLanguageChoice.SameAsPhone -> CHOICE_PHONE
            WatchLanguageChoice.WatchSystem -> CHOICE_SYSTEM
            is WatchLanguageChoice.Specific -> choice.tag
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_CHOICE, value).apply()
        apply(context)
    }

    /** The phone sent its settings: keep its language for "Same as phone", and follow it when that is the choice. */
    fun onPhoneSettings(context: Context, settings: PhoneSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PHONE_TAG, settings.languageTag.orEmpty())
            .apply()
        if (choice(context) == WatchLanguageChoice.SameAsPhone) apply(context)
    }

    /** Sets the app's language from the saved choice. Only a change touches the system, as it restarts the open screen. */
    fun apply(context: Context) {
        val manager = context.getSystemService(LocaleManager::class.java) ?: return
        val tag = resolve(choice(context), phoneTag(context))
        val wanted = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        if (manager.applicationLocales != wanted) manager.applicationLocales = wanted
    }

    /** A language's own name ("Deutsch"), capitalized the way a list shows it. */
    fun nativeName(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    }

    /** The watch's system language in its own words, whatever the app is currently showing. */
    fun systemName(): String {
        val system = android.content.res.Resources.getSystem().configuration.locales[0]
        return system.getDisplayLanguage(system).replaceFirstChar { it.titlecase(system) }
    }
}
