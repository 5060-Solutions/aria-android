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
) {
    fun toBytes(): ByteArray = JSONObject().apply {
        put("call_id", callId.orNull())
        put("remote_number", remoteNumber)
        put("name", name.orNull())
        put("started_at", startedAtMillis.orNull())
        put("from_label", fromLabel)
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
        fun fromBytes(bytes: ByteArray): WatchCallTake? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchCallTake(
                callId = o.text("call_id"),
                remoteNumber = o.text("remote_number") ?: return null,
                name = o.text("name"),
                startedAtMillis = o.millis("started_at"),
                fromLabel = o.text("from_label").orEmpty(),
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
 * false with the [error] when it was not.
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

        fun fromBytes(bytes: ByteArray): WatchCallTakeResult? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            WatchCallTakeResult(o.getBoolean("ok"), o.text("move_id"), o.text("error"), o.text("call_id"))
        } catch (_: Exception) {
            null
        }
    }
}

/** The call the phone has now, so the watch can offer "Move here". [active] false: none. */
data class PhoneCallState(
    val active: Boolean,
    val callId: String?,
    val remoteNumber: String?,
    val name: String?,
    val startedAtMillis: Long?,
    val deviceLabel: String,
) {
    fun toBytes(): ByteArray = JSONObject().apply {
        put("active", active)
        put("call_id", callId.orNull())
        put("remote_number", remoteNumber.orNull())
        put("name", name.orNull())
        put("started_at", startedAtMillis.orNull())
        put("device_label", deviceLabel)
    }.toString().toByteArray(Charsets.UTF_8)

    companion object {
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
