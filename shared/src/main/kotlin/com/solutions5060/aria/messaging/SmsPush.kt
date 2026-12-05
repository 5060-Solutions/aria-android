package com.solutions5060.aria.messaging

/**
 * The push the gateway sends when a text arrives:
 * `{type: "sms", tenant_id, did_id, remote_number, message_id}`. Ids only;
 * the message itself is fetched through the API when the thread opens.
 * Parsed here for both the phone and the watch.
 */
data class SmsPush(val tenantId: String, val didId: String, val remoteNumber: String, val messageId: String) {

    companion object {
        private val UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun isUuid(value: String): Boolean = UUID.matches(value)

        /** The push [data] carries, or null when it is not a well-formed SMS push. */
        fun parse(data: Map<String, String>): SmsPush? {
            if (data["type"] != "sms") return null
            val tenant = data["tenant_id"] ?: return null
            val did = data["did_id"] ?: return null
            val number = data["remote_number"] ?: return null
            val message = data["message_id"] ?: return null
            if (!UUID.matches(tenant) || !UUID.matches(did) || !UUID.matches(message)) return null
            if (!MessageNumbers.isRemoteNumber(number)) return null
            return SmsPush(tenant.lowercase(), did.lowercase(), number, message.lowercase())
        }
    }

    /** Whether this push is for [tenantId], the signed-in account's; fails closed when none is stored. */
    fun isFor(tenantId: String?): Boolean = !tenantId.isNullOrEmpty() && tenantId.equals(this.tenantId, ignoreCase = true)
}
