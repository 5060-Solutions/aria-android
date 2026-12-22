package com.solutions5060.aria.ui.settings

import androidx.annotation.StringRes
import com.solutions5060.aria.R

/** A destination is listed only when at least one of its rows is available. */
enum class SettingsGroup(@StringRes val title: Int) {
    ACCOUNT(R.string.ui_settings_account),
    CALLING(R.string.settings_calls_video),
    RECORDING_TRANSCRIPTION(R.string.settings_recording_transcription),
    WATCH(R.string.ui_settings_watch),
    SECURITY(R.string.settings_security),
    APPEARANCE(R.string.settings_appearance_language),
    ADVANCED(R.string.settings_advanced),
    ABOUT(R.string.ui_settings_about),
}

/** One row (or one self-contained block of rows) in a [SettingsGroup]. */
enum class SettingsRow {
    PROFILE,
    YOUR_PHOTO,
    LAST_ERROR,
    SERVER,
    CONNECT_OR_SCAN,
    ACCOUNT_TRANSFER,
    DO_NOT_DISTURB,
    FORWARDING,
    CALL_HANDOFF,
    HOLD_GREETING,
    CALLER_VERIFICATION,
    WATCH_STATUS,
    WATCH_AUTO_SETUP,
    APP_LOCK,
    REQUIRE_ENCRYPTION,
    RECORDINGS,
    ON_DEVICE_TRANSCRIPTION,
    TRANSCRIPTS,
    THEME,
    LANGUAGE,
    WALLPAPER_COLORS,
    CODECS,
    VIDEO_CALLS,
    TRANSPORT,
    DIAGNOSTICS,
    DEVICE_ID,
    EXTENSION_ID,
    VERSION,
    DEVELOPER,
    SIGN_OUT,
}

/** The facts that decide which rows show. */
data class SettingsInputs(
    val signedIn: Boolean,
    val hasError: Boolean = false,
    /** The Watch group; it always shows, except in fixture mode, which never touches the Data Layer. */
    val watchShown: Boolean = false,
    val holdForMeAvailable: Boolean = false,
    val wallpaperColorsSupported: Boolean = true,
    val hasDeviceId: Boolean = false,
    val hasExtensionId: Boolean = false,
    /** The PBX serves the company directory, so the user's photo can be set. */
    val directoryAvailable: Boolean = false,
    val multipleAccounts: Boolean = false,
    val transferAvailable: Boolean = false,
)

object SettingsLayout {

    /** Every row each group can hold, in order. */
    fun rows(group: SettingsGroup, inputs: SettingsInputs): List<SettingsRow> = buildList {
        when (group) {
            SettingsGroup.ACCOUNT -> {
                add(SettingsRow.PROFILE)
                val photo = inputs.signedIn && inputs.directoryAvailable
                if (photo && !inputs.multipleAccounts) add(SettingsRow.YOUR_PHOTO)
                if (inputs.hasError) add(SettingsRow.LAST_ERROR)
                add(SettingsRow.CONNECT_OR_SCAN)
                if (inputs.signedIn && inputs.transferAvailable) add(SettingsRow.ACCOUNT_TRANSFER)
                if (photo && inputs.multipleAccounts) add(SettingsRow.YOUR_PHOTO)
                if (inputs.signedIn) add(SettingsRow.SERVER)
                if (inputs.signedIn) add(SettingsRow.SIGN_OUT)
            }
            SettingsGroup.CALLING -> {
                if (inputs.signedIn) add(SettingsRow.VIDEO_CALLS)
                add(SettingsRow.DO_NOT_DISTURB)
                add(SettingsRow.FORWARDING)
                add(SettingsRow.CALL_HANDOFF)
                if (inputs.holdForMeAvailable) add(SettingsRow.HOLD_GREETING)
                add(SettingsRow.CALLER_VERIFICATION)
            }
            SettingsGroup.WATCH -> if (inputs.watchShown) {
                add(SettingsRow.WATCH_STATUS)
                add(SettingsRow.WATCH_AUTO_SETUP)
            }
            SettingsGroup.SECURITY -> {
                add(SettingsRow.APP_LOCK)
                add(SettingsRow.REQUIRE_ENCRYPTION)
            }
            SettingsGroup.RECORDING_TRANSCRIPTION -> {
                add(SettingsRow.RECORDINGS)
                add(SettingsRow.ON_DEVICE_TRANSCRIPTION)
                add(SettingsRow.TRANSCRIPTS)
            }
            SettingsGroup.APPEARANCE -> {
                add(SettingsRow.THEME)
                add(SettingsRow.LANGUAGE)
                if (inputs.wallpaperColorsSupported) add(SettingsRow.WALLPAPER_COLORS)
            }
            SettingsGroup.ADVANCED -> {
                add(SettingsRow.CODECS)
                if (inputs.signedIn) add(SettingsRow.TRANSPORT)
                add(SettingsRow.DIAGNOSTICS)
                if (inputs.hasDeviceId) add(SettingsRow.DEVICE_ID)
                if (inputs.hasExtensionId) add(SettingsRow.EXTENSION_ID)
            }
            SettingsGroup.ABOUT -> {
                add(SettingsRow.VERSION)
                add(SettingsRow.DEVELOPER)
            }
        }
    }

    /** The groups to show, in order, each with its rows; a group with no rows is left out whole. */
    fun groups(inputs: SettingsInputs): List<Pair<SettingsGroup, List<SettingsRow>>> =
        SettingsGroup.entries
            .map { it to rows(it, inputs) }
            .filter { (_, rows) -> rows.isNotEmpty() }
}

object SettingsTags {
    const val SEARCH = "settings_search"
    fun group(group: SettingsGroup) = "settings_group_${group.name.lowercase()}"
    fun page(group: SettingsGroup) = "settings_page_${group.name.lowercase()}"
}
