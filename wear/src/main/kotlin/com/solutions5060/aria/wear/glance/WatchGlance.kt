package com.solutions5060.aria.wear.glance

import android.content.Context
import com.solutions5060.aria.service.EnginePrefs

/** What the home screen, tile and complications show at a glance. */
data class WatchGlance(
    val unreadVoicemail: Int,
    val missedCalls: Int,
    val unreadMessages: Int,
    /** The most recent missed call: its name, else its number; null when there is none. */
    val lastMissedName: String? = null,
    /** When that call started (ISO 8601). */
    val lastMissedAt: String? = null,
)

interface GlanceStore {
    fun load(): WatchGlance
    fun save(glance: WatchGlance)
    var recentsSeenAt: String?
}

/** Kept in `aria_prefs`, so signing out (which clears that file) clears the glance too. */
class PrefsGlanceStore(context: Context) : GlanceStore {
    private val prefs = context.applicationContext.getSharedPreferences(EnginePrefs.NAME, Context.MODE_PRIVATE)

    override fun load() = WatchGlance(
        unreadVoicemail = prefs.getInt(KEY_VOICEMAIL, 0),
        missedCalls = prefs.getInt(KEY_MISSED, 0),
        unreadMessages = prefs.getInt(KEY_MESSAGES, 0),
        lastMissedName = prefs.getString(KEY_LAST_NAME, null),
        lastMissedAt = prefs.getString(KEY_LAST_AT, null),
    )

    override fun save(glance: WatchGlance) {
        prefs.edit()
            .putInt(KEY_VOICEMAIL, glance.unreadVoicemail)
            .putInt(KEY_MISSED, glance.missedCalls)
            .putInt(KEY_MESSAGES, glance.unreadMessages)
            .putString(KEY_LAST_NAME, glance.lastMissedName)
            .putString(KEY_LAST_AT, glance.lastMissedAt)
            .apply()
    }

    override var recentsSeenAt: String?
        get() = prefs.getString(KEY_SEEN, null)
        set(value) {
            prefs.edit().putString(KEY_SEEN, value).apply()
        }

    private companion object {
        const val KEY_VOICEMAIL = "glance_voicemail"
        const val KEY_MISSED = "glance_missed"
        const val KEY_MESSAGES = "glance_messages"
        const val KEY_LAST_NAME = "glance_last_missed_name"
        const val KEY_LAST_AT = "glance_last_missed_at"
        const val KEY_SEEN = "glance_recents_seen_at"
    }
}

private val glanceLock = Any()

/**
 * Changes the stored glance as one step (the screens and the tile both write it) and, when it
 * changed, asks the tile and complication to redraw.
 */
fun GlanceStore.update(context: Context, change: (WatchGlance) -> WatchGlance) {
    if (updateStored(change)) GlanceUpdates.request(context)
}

/** The locked read-modify-write alone; true when the stored glance changed. */
fun GlanceStore.updateStored(change: (WatchGlance) -> WatchGlance): Boolean = synchronized(glanceLock) {
    val current = load()
    val next = change(current)
    if (next == current) {
        false
    } else {
        save(next)
        true
    }
}
