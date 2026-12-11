package com.solutions5060.aria.wear.glance

import android.content.Context
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.recents.RecentCall
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/** The latest missed call as the tile shows it: [name] is a name or else a number. */
data class LastMissed(val name: String?, val at: String?) {
    companion object {
        val NONE = LastMissed(null, null)

        fun of(call: RecentCall?): LastMissed = if (call == null) NONE else LastMissed(call.name?.ifBlank { null } ?: call.number, call.startedAt)
    }
}

/** Brings the stored glance up to date from the three sources; a source that fails keeps its stored count. */
class GlanceRefresher(
    private val store: GlanceStore,
    private val unreadVoicemail: () -> Int,
    private val missedSince: (sinceIso: String?) -> Int,
    private val unreadMessages: () -> Int,
    /** The latest missed call, or [LastMissed.NONE]; null keeps what is stored. */
    private val lastMissed: (() -> LastMissed)? = null,
    private val onChanged: (WatchGlance) -> Unit,
    /** Which part failed and with what; callers log the class name only. */
    private val onPartFailed: (part: String, error: Exception) -> Unit = { _, _ -> },
) {
    /** Fetches what it can; a part that fails keeps its stored value. Returns the glance shown. */
    fun refresh(): WatchGlance {
        val stored = store.load()
        val next = WatchGlance(
            unreadVoicemail = attempt("voicemail") { unreadVoicemail() } ?: stored.unreadVoicemail,
            missedCalls = attempt("missed calls") { missedSince(store.recentsSeenAt) } ?: stored.missedCalls,
            unreadMessages = attempt("messages") { unreadMessages() } ?: stored.unreadMessages,
        )
        val last = lastMissed?.let { attempt("last missed call") { it() } }
        val withLast = if (last == null) next else next.copy(lastMissedName = last.name, lastMissedAt = last.at)
        if (withLast != stored) {
            store.save(withLast)
            onChanged(withLast)
        }
        return withLast
    }

    private fun <T> attempt(part: String, block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The stored count stays; the caller shows it rather than a false zero.
        onPartFailed(part, e)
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

    /** "2 voicemail, 1 missed call": the plural follows the missed calls. */
    fun contentDescription(context: Context, glance: WatchGlance): String =
        context.resources.getQuantityString(
            R.plurals.wear_complication_description,
            glance.missedCalls,
            glance.unreadVoicemail,
            glance.missedCalls,
        )
}

/** The tile asks the network at most once per freshness interval, however often the system redraws it. */
object RefreshGate {
    fun due(lastAtMillis: Long, nowMillis: Long, intervalMillis: Long): Boolean =
        nowMillis < lastAtMillis || nowMillis - lastAtMillis >= intervalMillis
}

/** What a tile request does about the network: only a due, completed refresh advances the gate. */
object TileRefresh {
    /**
     * Runs [refresh] when the gate is due, for at most [timeoutMillis]. [markDone] gets [nowMillis]
     * only when the refresh completed, so a timeout or a failure leaves the next request free to retry.
     * Returns whether a refresh completed.
     */
    suspend fun run(
        lastAtMillis: Long,
        nowMillis: Long,
        intervalMillis: Long,
        timeoutMillis: Long,
        markDone: (Long) -> Unit,
        refresh: suspend () -> Unit,
    ): Boolean {
        if (!RefreshGate.due(lastAtMillis, nowMillis, intervalMillis)) return false
        val done = try {
            withTimeoutOrNull(timeoutMillis) {
                refresh()
                true
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (done) markDone(nowMillis)
        return done
    }
}
