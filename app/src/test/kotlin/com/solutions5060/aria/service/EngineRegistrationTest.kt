package com.solutions5060.aria.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.SipCredentials

class EngineRegistrationTest {

    private val creds = SipCredentials("u", "p", "d.example", null, "tls", 5061u, null, "U")

    @Test
    fun everyRegistrationAsksTheGatewayForOriginateRings() {
        // The core sends this on every POST /v1/devices, push-token refreshes included, from the stored registration.
        val reg = EngineManager.registration(creds, "fcm-token")
        assertTrue(reg.originate)
        assertEquals("android", reg.platform)
        assertEquals("fcm-token", reg.pushToken)
    }
}
