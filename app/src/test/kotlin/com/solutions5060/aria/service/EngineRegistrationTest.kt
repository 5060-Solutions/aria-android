package com.solutions5060.aria.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.SipCredentials

class EngineRegistrationTest {

    private val creds = SipCredentials("u", "p", "d.example", null, "tls", 5061u, null, "U")

    private val identity = DeviceIdentity("Google Pixel 8", "1.4.2")

    @Test
    fun everyRegistrationAsksTheGatewayForOriginateRings() {
        // The core sends this on every POST /v1/devices, push-token refreshes included, from the stored registration.
        val reg = EngineManager.registration(creds, "fcm-token", identity)
        assertTrue(reg.originate)
        assertEquals("android", reg.platform)
        assertEquals("fcm-token", reg.pushToken)
    }

    @Test
    fun onlyThePrimaryRegistrationReceivesInboxAlerts() {
        val primary = EngineManager.registration(creds, "fcm", identity)
        val other = EngineManager.registration(creds, "fcm", identity, additionalLine = true)
        assertEquals(primary.pushToken, other.pushToken)
        assertNull(primary.alertToken)
        assertEquals("", other.alertToken)
    }

    @Test
    fun registrationCarriesTheDeviceModelAndAppVersion() {
        val reg = EngineManager.registration(creds, "fcm-token", identity)
        assertEquals("Google Pixel 8", reg.deviceModel)
        assertEquals("1.4.2", reg.appVersion)
    }

    @Test
    fun registrationOmitsWhatTheIdentityLacks() {
        val reg = EngineManager.registration(creds, "fcm-token", DeviceIdentity(null, null))
        assertNull(reg.deviceModel)
        assertNull(reg.appVersion)
    }
}
