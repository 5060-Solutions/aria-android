package com.solutions5060.aria.history

import android.content.Context
import com.solutions5060.aria.security.AtRestKeys
import com.solutions5060.aria.security.PrefsStringStore
import com.solutions5060.aria.provisioning.DeepLinks
import com.solutions5060.aria.security.SealedStringStore
import com.solutions5060.aria.R
import com.solutions5060.aria.Txt
import com.solutions5060.aria.call.CallerVerification
import com.solutions5060.aria.call.IncomingIdentity
import com.solutions5060.aria.call.EndReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import uniffi.aria_mobile.CallDirection
import java.util.UUID

data class CallHistoryEntry(
    val id: String,
    val remoteUri: String,
    val remoteName: String?,
    val direction: String,
    /** Wall-clock time the call started (rang, or was dialled). */
    val timestamp: Long,
    /** Connected time; 0 for a call that never connected. */
    val durationSeconds: Int,
    /** An incoming call nobody answered. */
    val missed: Boolean,
    /** An incoming call this user declined. */
    val rejected: Boolean = false,
    /** A call this user handed on to someone else. */
    val transferred: Boolean = false,
    /** An incoming call picked up on another of this user's devices. */
    val answeredElsewhere: Boolean = false,
    /**
     * A missed call this phone turned away busy because the user was on another call. The PBX
     * cannot cancel a ring to a device that already answered busy, so whether someone else
     * picked it up is unknown: it is labeled for what this phone saw.
     */
    val onAnotherCall: Boolean = false,
    /** What the PBX said about the caller ID of an incoming carrier call; null when it said nothing. */
    val callerVerification: CallerVerification? = null,
    /** Null for the signed-in account, including entries saved before multiple accounts. */
    val lineId: String? = null,
) {
    /** Keep the original fields for matching server records. Withheld parties have
     * neither a directory lookup key nor a dial target, including on older rows. */
    internal val incoming = if (direction == "inbound") IncomingIdentity(remoteUri, remoteName) else null
    val dialNumber: String? = if (incoming != null) incoming.number
        else remoteUri.removePrefix("sips:").removePrefix("sip:").substringBefore("@").takeIf { it.isNotBlank() }

    /** The label is only the user part. Keep the destination of a public incoming
     * address, never its display text, parameters or headers. Some PBX rows have
     * only an extension. Those go through the account that took the call. */
    internal val callbackAddress: String? = dialNumber?.let { user ->
        if (incoming == null) return@let user
        val address = remoteUri.substringAfter('<').substringBefore('>').trim()
        if ('@' !in address) return@let user
        val uri = if (':' in address.substringBefore('@')) address else "sip:$address"
        val target = DeepLinks.dialTarget(uri)?.takeIf { it.startsWith("sip:") } ?: return@let null
        if (uri.startsWith("sips:", ignoreCase = true)) "sips:" + target.removePrefix("sip:") else target
    }

    internal fun callbackLine(selected: String?): String? = if (incoming != null) lineId else selected

    internal val displayLabel = when {
        incoming != null -> incoming.name
        '@' in remoteUri -> IncomingIdentity(remoteUri, remoteName).name
        else -> remoteName
    }
    val displayName: String get() = if (incoming != null) {
        incoming.title() ?: Txt.get(R.string.caller_unknown, "Unknown")
    } else displayLabel ?: dialNumber ?: Txt.get(R.string.caller_unknown, "Unknown")

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("remoteUri", remoteUri)
        put("remoteName", remoteName ?: JSONObject.NULL)
        put("direction", direction)
        put("timestamp", timestamp)
        put("durationSeconds", durationSeconds)
        put("missed", missed)
        put("rejected", rejected)
        put("transferred", transferred)
        put("answeredElsewhere", answeredElsewhere)
        put("onAnotherCall", onAnotherCall)
        callerVerification?.let { put("callerVerification", it.toJson()) }
        lineId?.let { put("lineId", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): CallHistoryEntry = CallHistoryEntry(
            id = json.getString("id"),
            remoteUri = json.getString("remoteUri"),
            remoteName = if (json.isNull("remoteName")) null else json.optString("remoteName").takeIf { it.isNotEmpty() },
            direction = json.getString("direction"),
            timestamp = json.getLong("timestamp"),
            durationSeconds = json.getInt("durationSeconds"),
            missed = json.getBoolean("missed"),
            // Absent in entries written before these fields existed.
            rejected = json.optBoolean("rejected", false),
            transferred = json.optBoolean("transferred", false),
            answeredElsewhere = json.optBoolean("answeredElsewhere", false),
            onAnotherCall = json.optBoolean("onAnotherCall", false),
            callerVerification = CallerVerification.fromJson(json.optJSONObject("callerVerification")),
            lineId = json.optString("lineId").takeIf { !json.isNull("lineId") && it.isNotBlank() },
        )
    }
}

/**
 * Turns a finished call into a history entry and keeps the list bounded.
 * Pure, so the rules for what gets recorded are unit-tested.
 */
object CallHistoryRecorder {

    const val MAX_ENTRIES = 100

    /**
     * The entry for a call that ended for [reason]. Null when there is nothing
     * to show (no remote party). [onAnotherCall] marks a missed ring turned away
     * busy while the user was on another call; it applies only to a missed call.
     */
    fun entryFor(
        remoteUri: String,
        remoteName: String?,
        direction: CallDirection,
        startedAtMillis: Long,
        durationSeconds: Int,
        reason: EndReason,
        id: String = UUID.randomUUID().toString(),
        callerVerification: CallerVerification? = null,
        onAnotherCall: Boolean = false,
    ): CallHistoryEntry? {
        if (remoteUri.isBlank()) return null
        return CallHistoryEntry(
            id = id,
            remoteUri = remoteUri,
            remoteName = remoteName?.takeIf { it.isNotBlank() },
            direction = if (direction == CallDirection.INBOUND) "inbound" else "outbound",
            timestamp = startedAtMillis,
            durationSeconds = durationSeconds.coerceAtLeast(0),
            missed = reason == EndReason.MISSED,
            rejected = reason == EndReason.REJECTED,
            // A call moved to another of the user's devices is kept like a transferred one.
            transferred = reason == EndReason.TRANSFERRED || reason == EndReason.MOVED,
            answeredElsewhere = reason == EndReason.ANSWERED_ELSEWHERE,
            onAnotherCall = onAnotherCall && reason == EndReason.MISSED,
            callerVerification = callerVerification,
        )
    }

    /** [history] with [entry] first, trimmed to [MAX_ENTRIES]. */
    fun prepend(history: List<CallHistoryEntry>, entry: CallHistoryEntry): List<CallHistoryEntry> =
        (listOf(entry) + history).take(MAX_ENTRIES)

    fun encode(history: List<CallHistoryEntry>): String =
        JSONArray().apply { history.forEach { put(it.toJson()) } }.toString()

    /** Decodes a stored list, skipping entries that cannot be read rather than losing them all. */
    fun decode(json: String?): List<CallHistoryEntry> {
        if (json.isNullOrEmpty()) return emptyList()
        val array = try {
            JSONArray(json)
        } catch (_: Exception) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { i ->
            try {
                CallHistoryEntry.fromJson(array.getJSONObject(i))
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The secondary line in the history list. */
    fun summary(entry: CallHistoryEntry): String = when {
        entry.missed && entry.onAnotherCall -> Txt.get(R.string.history_missed_on_another_call, "Missed while on another call")
        entry.missed -> Txt.get(R.string.history_missed, "Missed")
        entry.rejected -> Txt.get(R.string.history_declined, "Declined")
        entry.answeredElsewhere -> Txt.get(R.string.history_answered_elsewhere, "Answered elsewhere")
        entry.durationSeconds <= 0 -> if (entry.direction == "outbound") Txt.get(R.string.history_not_answered, "Not answered") else Txt.get(R.string.history_not_connected, "Not connected")
        else -> {
            val duration = "%d:%02d".format(java.util.Locale.ROOT, entry.durationSeconds / 60, entry.durationSeconds % 60)
            if (entry.transferred) Txt.get(R.string.history_transferred, "%1\$s · Transferred", duration) else duration
        }
    }
}

/**
 * Persistence for the call history list, encrypted at rest: the entries carry
 * phone numbers and names, so they are sealed with the app's at-rest key
 * (see [SealedStringStore]). History saved before that is sealed on first read.
 * With no usable key the list is held in memory and never written in the
 * clear; a history that is sealed under a key we cannot use is left untouched
 * and new calls are not added to it until it can be opened.
 */
object CallHistoryStore {
    private const val PREFS = "aria_history"
    private const val KEY = "call_history"
    private const val SEALED_KEY = "call_history_sealed"

    // One instance, so a list held in memory while there is no key survives between calls.
    @Volatile
    private var shared: SealedStringStore? = null

    private val _changes = MutableStateFlow(0L)

    /** Counts saves and clears, so others can follow the list (the watch's Recents). */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun sealedStore(context: Context): SealedStringStore = shared ?: synchronized(this) {
        shared ?: run {
            val app = context.applicationContext
            val keys = AtRestKeys.get(app)
            SealedStringStore(
                PrefsStringStore(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)),
                SEALED_KEY, KEY, "store:call_history", keys::cipherOrNull,
            ).also { shared = it }
        }
    }

    fun load(context: Context): List<CallHistoryEntry> =
        when (val read = sealedStore(context).read()) {
            is SealedStringStore.Read.Value -> CallHistoryRecorder.decode(read.text)
            // No key to open it with: show nothing rather than overwrite it later.
            SealedStringStore.Read.Locked -> emptyList()
        }

    @Synchronized
    fun save(context: Context, history: List<CallHistoryEntry>) {
        sealedStore(context).write(CallHistoryRecorder.encode(history))
        _changes.update { it + 1 }
    }

    @Synchronized
    fun add(context: Context, entry: CallHistoryEntry) {
        save(context, CallHistoryRecorder.prepend(load(context), entry))
    }

    /** Delete against the current list so a concurrent save cannot resurrect a call. */
    @Synchronized
    fun remove(context: Context, id: String) {
        val current = load(context)
        if (current.any { it.id == id }) save(context, current.filterNot { it.id == id })
    }

    /** Forgets every call (sign-out: the next account must not see this one's calls). */
    @Synchronized
    fun clear(context: Context) {
        sealedStore(context).clear()
        _changes.update { it + 1 }
    }
}
