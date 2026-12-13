package com.solutions5060.aria.wear.call

import com.solutions5060.aria.originate.OriginatePush

/** A call push from the gateway, read with the same keys and fallbacks as the phone's FCM service. */
data class CallPush(
    val callToken: String,
    val callerUri: String,
    val callerName: String?,
    val gatewayUrl: String,
    /** The PBX ringing the watch so the user can place a call from it; dial only on its REFER. */
    val originate: OriginatePush?,
    /** `X-Aria-Move`: the PBX is moving one of the user's calls here; the id of that move. */
    val moveId: String? = null,
    /** The device the call is moving from, for "Moving call from …". */
    val moveFrom: String? = null,
    /** `X-Aria-Returning`: the PBX is ringing the user's own call back after a move failed. */
    val returning: Boolean = false,
) {
    companion object {
        private const val DEFAULT_GATEWAY_URL = "https://push.ariaroute.com"

        /** The gateway sends camelCase keys; older builds sent snake_case. No token means not a call. */
        fun from(data: Map<String, String>): CallPush? {
            val token = (data["callToken"] ?: data["call_token"])?.trim()?.ifEmpty { null } ?: return null
            return CallPush(
                callToken = token,
                callerUri = data["callerUri"] ?: data["caller_uri"] ?: "Unknown",
                callerName = (data["callerName"] ?: data["caller_name"])?.ifBlank { null },
                gatewayUrl = data["gatewayUrl"] ?: data["gateway_url"] ?: DEFAULT_GATEWAY_URL,
                originate = OriginatePush.from(data),
                moveId = (data["moveId"] ?: data["move_id"])?.trim()?.ifEmpty { null },
                moveFrom = (data["moveFrom"] ?: data["move_from"])?.trim()?.ifEmpty { null },
                returning = !data["returning"].isNullOrBlank(),
            )
        }

        /**
         * A call push this watch should ring for: none without an account (not
         * set up yet, or signed out), so an old push never rings or leaves a
         * missed call from the previous account.
         */
        fun forWatch(data: Map<String, String>, hasAccount: Boolean): CallPush? =
            if (hasAccount) from(data) else null

        /** `sip:+13035550100@pbx;user=phone` -> `+13035550100`: what the watch shows and dials back. */
        fun number(uri: String): String =
            uri.trim().removePrefix("sip:").removePrefix("sips:").removePrefix("tel:")
                .substringBefore('@').substringBefore(';')
    }
}
