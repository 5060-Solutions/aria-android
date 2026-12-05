package com.solutions5060.aria.call

import org.json.JSONObject

/** What the PBX concluded about a carrier call's caller ID (`X-Aria-Caller-Verification`). */
enum class VerificationResult(val wire: String) {
    PASSED("passed"),
    FAILED("failed"),
    NONE("none");

    companion object {
        fun fromWire(value: String?): VerificationResult? = entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
    }
}

/** The badge a result earns. A call with no header, or a result of none, earns none. */
enum class CallerBadge { VERIFIED, PARTIAL, FAILED }

/**
 * The PBX's caller-verification verdict as it reaches the phone: the push's
 * `callerVerification` / `callerAttest` strings, the offer's
 * `caller_verification` object, or a call record's. The app never reads
 * Identity or verstat itself; the PBX strips caller-supplied copies.
 */
data class CallerVerification(val result: VerificationResult, val attest: String? = null) {

    /** The attestation level, only with a passed result, only A, B or C. */
    val level: String? get() = attest.takeIf { result == VerificationResult.PASSED }

    /** passed + A: verified; passed + B, C or no level: partial; failed: failed; else none. */
    fun badge(): CallerBadge? = when (result) {
        VerificationResult.PASSED -> if (level == "A") CallerBadge.VERIFIED else CallerBadge.PARTIAL
        VerificationResult.FAILED -> CallerBadge.FAILED
        VerificationResult.NONE -> null
    }

    fun toJson(): JSONObject = JSONObject().put("result", result.wire).put("attest", attest ?: JSONObject.NULL)

    companion object {
        const val PUSH_RESULT = "callerVerification"
        const val PUSH_ATTEST = "callerAttest"

        /** Null when there is no readable result: the PBX sent nothing, or a value this app does not know. */
        fun of(result: String?, attest: String?): CallerVerification? {
            val r = VerificationResult.fromWire(result) ?: return null
            val a = attest?.trim()?.uppercase()?.takeIf { it == "A" || it == "B" || it == "C" }
            return CallerVerification(r, a)
        }

        /** An FCM data map (APNs-style nesting is not used on Android: two flat strings). */
        fun fromPush(data: Map<String, String>): CallerVerification? =
            of(data[PUSH_RESULT], data[PUSH_ATTEST])

        /** `{"result":"passed","attest":"A"}`, from the offer or a call record; null for null or unreadable. */
        fun fromJson(o: JSONObject?): CallerVerification? {
            o ?: return null
            return of(
                o.optString("result", "").ifEmpty { null },
                if (o.isNull("attest")) null else o.optString("attest", "").ifEmpty { null },
            )
        }
    }
}
