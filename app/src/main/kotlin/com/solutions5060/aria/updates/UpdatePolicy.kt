package com.solutions5060.aria.updates

import org.json.JSONObject

/**
 * The Android half of https://aria-softphone.com/app-versions.json
 * (aria-website README "App versions"). [minimumVersionCode] is the oldest
 * versionCode still allowed; [message] is optional text for the "Update
 * required" screen keyed by language, with "en" as the fallback.
 */
data class AppVersionConfig(
    val minimumVersionCode: Int,
    val message: Map<String, String> = emptyMap(),
) {
    companion object {
        /** Null for anything that is not a usable config: no prompt is better than a wrong one. */
        fun parse(json: String): AppVersionConfig? = try {
            val android = JSONObject(json).getJSONObject("android")
            val minimum = android.getInt("minimumVersionCode")
            val message = android.optJSONObject("message")?.let { m ->
                m.keys().asSequence()
                    .mapNotNull { k -> m.optString(k).trim().takeIf { it.isNotEmpty() }?.let { k to it } }
                    .toMap()
            } ?: emptyMap()
            if (minimum < 0) null else AppVersionConfig(minimum, message)
        } catch (_: Exception) {
            null
        }
    }
}

/** What the last checks found, as persisted between launches. */
data class UpdateState(
    /** From app-versions.json; null until one has been read successfully. */
    val minimumVersionCode: Int? = null,
    val message: Map<String, String> = emptyMap(),
    /** The versionCode Google Play offers, or null when it offers none (or cannot be asked). */
    val availableVersionCode: Int? = null,
    /** The offered versionCode whose banner the user dismissed. */
    val dismissedVersionCode: Int? = null,
    /** A flexible update has downloaded and waits for a restart. */
    val downloaded: Boolean = false,
)

/** The pure rules behind the update prompts; unit-tested. */
object UpdatePolicy {

    const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

    /**
     * At most one check a day. A last check in the future (the clock moved
     * back) counts as long ago, so a wrong clock cannot stop checks for good.
     */
    fun isDue(lastCheckMs: Long?, nowMs: Long): Boolean =
        lastCheckMs == null || lastCheckMs > nowMs || nowMs - lastCheckMs >= CHECK_INTERVAL_MS

    /** The installed build is older than the published minimum. Unknown minimum: never. */
    fun isRequired(installedVersionCode: Int, state: UpdateState): Boolean {
        val minimum = state.minimumVersionCode ?: return false
        return installedVersionCode < minimum
    }

    /**
     * The full-screen "Update required" shows only with no call at all
     * (ringing, connecting, connected or on hold): the call screen always wins.
     */
    fun showRequiredScreen(installedVersionCode: Int, state: UpdateState, callActive: Boolean): Boolean =
        !callActive && isRequired(installedVersionCode, state)

    /**
     * "A new version of Aria is available": Play offers something newer that
     * the user has not dismissed. Not while the required screen shows, and not
     * once it has downloaded (the restart snackbar takes over).
     */
    fun showBanner(installedVersionCode: Int, state: UpdateState): Boolean {
        val available = state.availableVersionCode ?: return false
        return available > installedVersionCode &&
            available != state.dismissedVersionCode &&
            !state.downloaded &&
            !isRequired(installedVersionCode, state)
    }

    /** Installing a downloaded update restarts the app, which would end a call. */
    fun canRestartNow(callActive: Boolean): Boolean = !callActive

    /** The config's message in [language] (e.g. "de"), else English, else null (the app's own text). */
    fun localizedMessage(message: Map<String, String>, language: String): String? =
        message[language.lowercase().substringBefore('-').substringBefore('_')] ?: message["en"]
}
