package com.solutions5060.aria.watch

import org.json.JSONObject

private fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

private fun JSONObject.millis(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key, -1L).takeIf { it >= 0 } else null

private fun Any?.orNull(): Any = this ?: JSONObject.NULL

/**
 * The phone asks the watch to take its call ("Move to watch"). The watch moves the call to
 * itself with the PBX and answers the move with no ring. [callId] is the PBX's call id when
 * the phone knows it; otherwise the watch finds the call by [remoteNumber].
 */
data class WatchCallTake(
    val callId: String?,
    val remoteNumber: String,
    val name: String?,
    val startedAtMillis: Long?,
    /** The phone's name, for "Moving here… from <phone>". */
    val fromLabel: String,
    /** When the phone sent it (wall time); null from an older phone. */
    val sentAtMillis: Long? = null,
) {
    /**
     * The phone has already moved the call itself: it waits [ACK_WINDOW_MS] for the watch's
     * answer, so a request older than that must not be pulled as well. Unknown age: not stale.
     */
    fun isStale(nowMillis: Long): Boolean = sentAtMillis?.let { nowMillis - it > ACK_WINDOW_MS } == true

    fun toBytes(): ByteArray = JSONObject().apply {
        put("call_id", callId.orNull())
        put("remote_number", remoteNumber)
        put("name", name.orNull())
        put("started_at", startedAtMillis.orNull())
        put("from_label", fromLabel)
        put("sent_at", sentAtMillis.orNull())
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        /** The phone waits this long for the watch to say it is on it, then moves the call itself. */
        const val ACK_WINDOW_MS = 1_500L

        fun fromBytes(bytes: ByteArray): WatchCallTake? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchCallTake(
                callId = o.text("call_id"),
                remoteNumber = o.text("remote_number") ?: return null,
                name = o.text("name"),
                startedAtMillis = o.millis("started_at"),
                fromLabel = o.text("from_label").orEmpty(),
                sentAtMillis = o.millis("sent_at"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * The watch's answer to [WatchCallTake]. It answers at once ([ok] true, no [moveId]) so the
 * phone does not move the call itself, then once more: [ok] true with the PBX's [moveId] and
 * [callId] when the move was accepted (the phone follows it to say "Moved to …"), or [ok]
 * false with the [error] when it was not. [BUSY] (the watch has a call) tells the phone to keep
 * the call rather than move it to the watch itself.
 */
data class WatchCallTakeResult(val ok: Boolean, val moveId: String?, val error: String?, val callId: String? = null) {
    fun toBytes(): ByteArray = JSONObject().apply {
        put("ok", ok)
        put("move_id", moveId.orNull())
        put("error", error.orNull())
        put("call_id", callId.orNull())
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        /** The watch is not set up to take calls (no account or no line). */
        const val NOT_READY = "not_ready"

        /** The watch already has a call: the phone keeps its call and must not move it there itself. */
        const val BUSY = "busy"

        /** The request reached the watch after the phone had moved the call itself: the watch did nothing. */
        const val STALE = "stale"

        fun fromBytes(bytes: ByteArray): WatchCallTakeResult? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchCallTakeResult(o.getBoolean("ok"), o.text("move_id"), o.text("error"), o.text("call_id"))
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * The call the phone has now, so the watch can offer "Move here". [active] false: none. The phone
 * republishes it every [REPUBLISH_MS] while a call is up, so the watch can tell an item left
 * behind by a phone app that died ([isFresh]).
 */
data class PhoneCallState(
    val active: Boolean,
    val callId: String?,
    val remoteNumber: String?,
    val name: String?,
    val startedAtMillis: Long?,
    val deviceLabel: String,
    /** When the phone last wrote it (wall time); null from an older phone. */
    val updatedAtMillis: Long? = null,
) {
    /** Whether the phone wrote it recently enough to trust. Unknown age: trusted. */
    fun isFresh(nowMillis: Long): Boolean = updatedAtMillis?.let { nowMillis - it <= STALE_AFTER_MS } != false

    fun toBytes(): ByteArray = JSONObject().apply {
        put("active", active)
        put("call_id", callId.orNull())
        put("remote_number", remoteNumber.orNull())
        put("name", name.orNull())
        put("started_at", startedAtMillis.orNull())
        put("device_label", deviceLabel)
        put("updated_at", updatedAtMillis.orNull())
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        /** How often the phone rewrites its live call. */
        const val REPUBLISH_MS = 60_000L

        /** An item not rewritten for this long is from a phone app that is gone. */
        const val STALE_AFTER_MS = 180_000L

        val NONE = PhoneCallState(false, null, null, null, null, "")

        fun fromBytes(bytes: ByteArray): PhoneCallState? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            PhoneCallState(
                active = o.getBoolean("active"),
                callId = o.text("call_id"),
                remoteNumber = o.text("remote_number"),
                name = o.text("name"),
                startedAtMillis = o.millis("started_at"),
                deviceLabel = o.text("device_label").orEmpty(),
                updatedAtMillis = o.millis("updated_at"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Phone settings the watch follows. [languageTag] null: the phone app uses the system language. */
data class PhoneSettings(val languageTag: String?) {
    fun toBytes(): ByteArray = JSONObject().put("language", languageTag.orNull()).toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun fromBytes(bytes: ByteArray): PhoneSettings? = try {
            PhoneSettings(JSONObject(String(bytes, Charsets.UTF_8)).text("language"))
        } catch (_: Exception) {
            null
        }
    }
}
