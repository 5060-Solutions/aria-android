package com.solutions5060.aria.ui.settings

import androidx.annotation.StringRes
import com.solutions5060.aria.R

/**
 * What Settings shows, top to bottom: the things people change most first
 * (who they are, how calls reach them), then the watch, security, recordings
 * and looks, then the technical rows, About, and Sign out at the very bottom.
 *
 * Kept apart from the composables so the order, and the rule that a group
 * never shows a header with nothing under it, can be unit tested.
 */
enum class SettingsGroup {
    /** Who you are (and your directory photo), the server, Connect and the QR code. */
    ACCOUNT,

    /** Do Not Disturb, forwarding, moving calls, Hold for me, caller verification. */
    CALLING,

    /** Only while a watch with Aria is connected, paired, or being paired. */
    WATCH,

    /** App lock and Require encryption. */
    SECURITY,

    /** Recordings, on-device transcription and transcripts. */
    RECORDING_TRANSCRIPTION,

    /** Theme, language and wallpaper colors. */
    APPEARANCE,

    /** Codecs, transport, diagnostics and the device identifiers. */
    ADVANCED,

    /** Version and developer. */
    ABOUT,

    /** The Sign out button, with no header. */
    SIGN_OUT,
}

/** One row (or one self-contained block of rows) in a [SettingsGroup]. */
enum class SettingsRow {
    PROFILE,
    YOUR_PHOTO,
    LAST_ERROR,
    SERVER,
    CONNECT_OR_SCAN,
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
)

object SettingsLayout {

    /** Every row each group can hold, in order. */
    fun rows(group: SettingsGroup, inputs: SettingsInputs): List<SettingsRow> = buildList {
        when (group) {
            SettingsGroup.ACCOUNT -> {
                add(SettingsRow.PROFILE)
                if (inputs.signedIn && inputs.directoryAvailable) add(SettingsRow.YOUR_PHOTO)
                if (inputs.hasError) add(SettingsRow.LAST_ERROR)
                if (inputs.signedIn) add(SettingsRow.SERVER)
                add(SettingsRow.CONNECT_OR_SCAN)
            }
            SettingsGroup.CALLING -> {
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
                if (inputs.signedIn) add(SettingsRow.VIDEO_CALLS)
                if (inputs.signedIn) add(SettingsRow.TRANSPORT)
                add(SettingsRow.DIAGNOSTICS)
                if (inputs.hasDeviceId) add(SettingsRow.DEVICE_ID)
                if (inputs.hasExtensionId) add(SettingsRow.EXTENSION_ID)
            }
            SettingsGroup.ABOUT -> {
                add(SettingsRow.VERSION)
                add(SettingsRow.DEVELOPER)
            }
            SettingsGroup.SIGN_OUT -> if (inputs.signedIn) add(SettingsRow.SIGN_OUT)
        }
    }

    /** The groups to show, in order, each with its rows; a group with no rows is left out whole. */
    fun groups(inputs: SettingsInputs): List<Pair<SettingsGroup, List<SettingsRow>>> =
        SettingsGroup.entries
            .map { it to rows(it, inputs) }
            .filter { (_, rows) -> rows.isNotEmpty() }
}

/** The header over each group; Sign out has none. */
val SettingsGroup.title: Int?
    @StringRes get() = when (this) {
        SettingsGroup.ACCOUNT -> R.string.ui_settings_account
        SettingsGroup.CALLING -> R.string.settings_calling
        SettingsGroup.WATCH -> R.string.ui_settings_watch
        SettingsGroup.SECURITY -> R.string.settings_security
        SettingsGroup.RECORDING_TRANSCRIPTION -> R.string.settings_recording_transcription
        SettingsGroup.APPEARANCE -> R.string.ui_settings_appearance
        SettingsGroup.ADVANCED -> R.string.settings_advanced
        SettingsGroup.ABOUT -> R.string.ui_settings_about
        SettingsGroup.SIGN_OUT -> null
    }

object SettingsTags {
    fun group(group: SettingsGroup) = "settings_group_${group.name.lowercase()}"
}
