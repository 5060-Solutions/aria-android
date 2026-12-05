package com.solutions5060.aria.wear.glance

import android.content.Context
import com.solutions5060.aria.wear.R
import kotlin.coroutines.cancellation.CancellationException

/** Brings the stored glance up to date from the three sources; a source that fails keeps its stored count. */
class GlanceRefresher(
    private val store: GlanceStore,
    private val unreadVoicemail: () -> Int,
    private val missedSince: (sinceIso: String?) -> Int,
    private val unreadMessages: () -> Int,
    private val onChanged: (WatchGlance) -> Unit,
) {
    /** Fetches what it can; a part that fails keeps its stored value. Returns the glance shown. */
    fun refresh(): WatchGlance {
        val stored = store.load()
        val next = WatchGlance(
            unreadVoicemail = attempt { unreadVoicemail() } ?: stored.unreadVoicemail,
            missedCalls = attempt { missedSince(store.recentsSeenAt) } ?: stored.missedCalls,
            unreadMessages = attempt { unreadMessages() } ?: stored.unreadMessages,
        )
        if (next != stored) {
            store.save(next)
            onChanged(next)
        }
        return next
    }

    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // The stored count stays; the caller shows it rather than a false zero.
        null
    }
}

object GlanceText {
    private const val CAP = 99

    /** Complication short text: voicemail plus missed calls, "" when nothing, capped at "99+". */
    fun short(glance: WatchGlance): String {
        val total = glance.unreadVoicemail + glance.missedCalls
        return when {
            total <= 0 -> ""
            total > CAP -> "$CAP+"
            else -> total.toString()
        }
    }

    fun contentDescription(context: Context, glance: WatchGlance): String =
        context.getString(R.string.wear_complication_description, glance.unreadVoicemail, glance.missedCalls)
}

/** The tile asks the network at most once per freshness interval, however often the system redraws it. */
object RefreshGate {
    fun due(lastAtMillis: Long, nowMillis: Long, intervalMillis: Long): Boolean =
        nowMillis < lastAtMillis || nowMillis - lastAtMillis >= intervalMillis
}
