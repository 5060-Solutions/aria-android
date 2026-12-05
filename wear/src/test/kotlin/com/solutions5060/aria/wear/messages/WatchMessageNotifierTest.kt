package com.solutions5060.aria.wear.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchMessageNotifierTest {
    private val sms = mapOf(
        "type" to "sms",
        "tenant_id" to "t1",
        "did_id" to "d1",
        "remote_number" to "+13035550100",
        "message_id" to "m1",
    )

    @Test fun acceptsOwnTenantSms() = assertTrue(WatchMessageNotifier.accepts(sms, "t1"))

    @Test fun rejectsOtherTenant() = assertFalse(WatchMessageNotifier.accepts(sms, "t2"))

    @Test fun rejectsWhenNoTenantIsSaved() {
        assertFalse(WatchMessageNotifier.accepts(sms, null))
        assertFalse(WatchMessageNotifier.accepts(sms, ""))
    }

    @Test fun ignoresNonSms() = assertFalse(WatchMessageNotifier.accepts(mapOf("type" to "hold_wait", "tenant_id" to "t1"), "t1"))

    @Test fun tenantMatchIgnoresCase() =
        assertTrue(WatchMessageNotifier.accepts(sms + ("tenant_id" to "ABC"), "abc"))

    @Test fun readsTheThreadFromAWellFormedPush() {
        assertEquals("d1" to "+13035550100", WatchMessageNotifier.thread(sms))
    }

    @Test fun refusesAMalformedNumber() {
        assertNull(WatchMessageNotifier.thread(sms + ("remote_number" to "not a number")))
        assertNull(WatchMessageNotifier.thread(sms - "did_id"))
    }
}
