package com.solutions5060.aria.messaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsPushTest {
    private val tenant = "7d1f0c2e-3b4a-4c5d-8e9f-0a1b2c3d4e5f"
    private val did = "1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d"
    private val message = "9f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a"
    private val ok = mapOf(
        "type" to "sms",
        "tenant_id" to tenant,
        "did_id" to did,
        "remote_number" to "+13035550111",
        "message_id" to message,
    )

    @Test fun readsAWellFormedPush() {
        assertEquals(SmsPush(tenant, did, "+13035550111", message), SmsPush.parse(ok))
    }

    @Test fun idsAreLowercased() {
        val push = SmsPush.parse(ok + ("tenant_id" to tenant.uppercase()) + ("did_id" to did.uppercase()))!!
        assertEquals(tenant, push.tenantId)
        assertEquals(did, push.didId)
    }

    @Test fun refusesMalformedPushes() {
        assertNull(SmsPush.parse(ok + ("did_id" to "nope")))
        assertNull(SmsPush.parse(ok + ("tenant_id" to "t1")))
        assertNull(SmsPush.parse(ok + ("remote_number" to "../x")))
        assertNull(SmsPush.parse(ok - "message_id"))
        assertNull(SmsPush.parse(ok + ("type" to "call")))
    }

    @Test fun isForTheSignedInTenantOnly() {
        val push = SmsPush.parse(ok)!!
        assertTrue(push.isFor(tenant))
        assertTrue(push.isFor(tenant.uppercase()))
        assertFalse(push.isFor("2d1f0c2e-3b4a-4c5d-8e9f-0a1b2c3d4e5f"))
        // Fails closed: no stored tenant matches nothing.
        assertFalse(push.isFor(null))
        assertFalse(push.isFor(""))
    }
}
