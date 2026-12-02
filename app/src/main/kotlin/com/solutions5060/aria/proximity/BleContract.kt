package com.solutions5060.aria.proximity

import java.util.UUID

/**
 * The Bluetooth proximity wire format, from the PBX's `docs/ble-proximity.md`.
 * Nothing here touches a radio.
 *
 * Every advertisement carries the fixed [SERVICE_UUID] in its advertising data
 * and, in its scan response, 13 bytes of service data under that UUID: a
 * version byte (`0x01`) and the device's 12-byte token. A scanner reads the
 * token from the service data, or, from a macOS desktop that cannot send
 * service data, from a second service UUID that spells the token out
 * (`01 <12 token bytes> 00 00 00`).
 */
object BleContract {
    val SERVICE_UUID: UUID = UUID.fromString("a642376b-8d80-4796-94ab-c41817c6e2b7")

    const val VERSION: Byte = 0x01
    const val TOKEN_BYTES = 12
    const val PAYLOAD_BYTES = 13

    /** Tokens rotate on 15 minute windows aligned to the Unix epoch. */
    const val WINDOW_MS = 900_000L

    /** The PBX believes a token this long before and after its window; an advertiser past that is heard by nobody. */
    const val GRACE_MS = 30_000L

    private val TOKEN = Regex("^[0-9a-f]{24}$")

    /** A token is 24 lowercase hex digits (12 bytes). */
    fun isToken(hex: String?): Boolean = hex != null && TOKEN.matches(hex)

    /** The 13-byte service data for [tokenHex], or null when it is not a token. */
    fun payload(tokenHex: String): ByteArray? {
        if (!isToken(tokenHex)) return null
        val out = ByteArray(PAYLOAD_BYTES)
        out[0] = VERSION
        for (i in 0 until TOKEN_BYTES) {
            out[1 + i] = tokenHex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    /** The token in [data], or null for a payload of another length or version (a future one is ignored). */
    fun tokenFromPayload(data: ByteArray?): String? {
        if (data == null || data.size != PAYLOAD_BYTES || data[0] != VERSION) return null
        return hex(data, 1, TOKEN_BYTES)
    }

    /** The token UUID form for [tokenHex] (what a macOS desktop advertises), or null. */
    fun tokenUuid(tokenHex: String): UUID? {
        val p = payload(tokenHex) ?: return null
        val h = hex(p, 0, PAYLOAD_BYTES) + "000000"
        return UUID.fromString("${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}")
    }

    /** The token carried by [uuid] as a token UUID (first byte 01, last three 00), or null for any other UUID. */
    fun tokenFromUuid(uuid: UUID): String? {
        val h = uuid.toString().replace("-", "")
        if (!h.startsWith("01") || !h.endsWith("000000")) return null
        return h.substring(2, 26)
    }

    /**
     * The token an advertisement carries: service data under [SERVICE_UUID]
     * first, then, if there is none, a token UUID among [serviceUuids].
     */
    fun tokenFrom(serviceData: ByteArray?, serviceUuids: Collection<UUID>?): String? {
        if (serviceData != null) return tokenFromPayload(serviceData)
        return serviceUuids.orEmpty().firstNotNullOfOrNull { if (it == SERVICE_UUID) null else tokenFromUuid(it) }
    }

    private fun hex(bytes: ByteArray, from: Int, length: Int): String {
        val sb = StringBuilder(length * 2)
        for (i in from until from + length) sb.append("%02x".format(bytes[i].toInt() and 0xff))
        return sb.toString()
    }
}

/** What `GET .../ble-token` gave: the token for now, when it rotates (wall clock, epoch ms), and the one after. */
data class BleGrant(val token: String, val rotatesAtMillis: Long, val nextToken: String?)

/** What to put on the air at a moment, and until when. */
sealed interface BleStep {
    data class Advertise(val token: String, val untilMillis: Long) : BleStep
    data object Idle : BleStep
}

/** Rotation: switch to `next` at `rotates_at` by this device's clock, and never send an expired token. */
object BleRotation {

    fun step(grant: BleGrant?, nowMillis: Long): BleStep {
        if (grant == null) return BleStep.Idle
        if (nowMillis < grant.rotatesAtMillis) return BleStep.Advertise(grant.token, grant.rotatesAtMillis)
        val next = grant.nextToken ?: return BleStep.Idle
        val nextEnds = grant.rotatesAtMillis + BleContract.WINDOW_MS
        // The next token's window is over, and more than the grace has gone by: nobody hears it.
        if (nowMillis > nextEnds + BleContract.GRACE_MS) return BleStep.Idle
        return BleStep.Advertise(next, nextEnds)
    }

    /** The first token fetch is allowed to be this soon after the last one (the PBX answers 429 sooner). */
    const val MIN_FETCH_GAP_MS = 5_000L

    private const val AFTER_ROTATION_MS = 1_000L
    private const val BACKOFF_FIRST_MS = 30_000L
    private const val BACKOFF_MAX_MS = 300_000L

    /**
     * When to fetch again (a delay from [nowMillis], never less than the gap
     * since [lastAttemptMillis]): right after the rotation when there is a grant,
     * otherwise on a backoff that doubles with each of [failures].
     */
    fun fetchDelayMs(grant: BleGrant?, nowMillis: Long, lastAttemptMillis: Long?, failures: Int): Long {
        val gap = if (lastAttemptMillis == null) 0L else (lastAttemptMillis + MIN_FETCH_GAP_MS - nowMillis).coerceAtLeast(0L)
        val wanted = when {
            failures > 0 -> (BACKOFF_FIRST_MS shl (failures - 1).coerceAtMost(4)).coerceAtMost(BACKOFF_MAX_MS)
            grant == null -> 0L
            else -> (grant.rotatesAtMillis + AFTER_ROTATION_MS - nowMillis).coerceAtLeast(0L)
        }
        return maxOf(gap, wanted)
    }
}
