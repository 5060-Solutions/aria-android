package com.solutions5060.aria.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WatchAccountPayloadTest {
    private val p = payload(generation = 42)

    private fun json(edit: JSONObject.() -> Unit): ByteArray =
        JSONObject(String(p.toBytes(), Charsets.UTF_8)).apply(edit).toString().toByteArray(Charsets.UTF_8)

    @Test fun roundTrips() = assertEquals(p, WatchAccountPayload.fromBytes(p.toBytes()))

    @Test fun roundTripsWithoutOptionalFields() {
        val bare = p.copy(sipRegistrar = null, gatewayUrl = null, voicemailAccess = null)
        assertEquals(bare, WatchAccountPayload.fromBytes(bare.toBytes()))
    }

    @Test fun usesSnakeCaseKeys() {
        val obj = JSONObject(String(p.toBytes(), Charsets.UTF_8))
        assertEquals("s3cret-pw", obj.getString("sip_password"))
        assertEquals("https://pbx.example.com", obj.getString("api_url"))
    }

    @Test fun toStringHidesThePassword() = assertFalse(p.toString().contains(p.sipPassword))

    @Test fun sameAccountIgnoresGenerationAndPassword() =
        assertEquals(true, p.sameAccountAs(p.copy(generation = 1, sipPassword = "other")))

    @Test fun missingRequiredFieldIsNull() {
        assertNull(WatchAccountPayload.fromBytes(json { remove("sip_password") }))
        assertNull(WatchAccountPayload.fromBytes(json { remove("api_url") }))
        assertNull(WatchAccountPayload.fromBytes(json { put("extension", " ") }))
    }

    @Test fun jsonNullTextFieldsBecomeEmptyNotTheWordNull() {
        val parsed = WatchAccountPayload.fromBytes(
            json {
                put("tenant_domain", JSONObject.NULL)
                put("display_name", JSONObject.NULL)
            },
        )!!
        assertEquals("", parsed.tenantDomain)
        assertEquals("", parsed.displayName)
    }

    @Test fun garbageIsNull() = assertNull(WatchAccountPayload.fromBytes("not json".toByteArray()))

    @Test fun pairResultRoundTripsWithError() {
        val r = WatchPairResult(7, null, WatchPairError.PLATFORM_UNSUPPORTED)
        assertEquals(r, WatchPairResult.fromBytes(r.toBytes()))
    }

    @Test fun pairResultRoundTripsWithDevice() {
        val r = WatchPairResult(7, "dev-w", null)
        assertEquals(r, WatchPairResult.fromBytes(r.toBytes()))
    }

    @Test fun pairingStateRoundTrips() {
        val s = WatchPairingState(9, false)
        assertEquals(s, WatchPairingState.fromBytes(s.toBytes()))
        assertNull(WatchPairingState.fromBytes("x".toByteArray()))
    }

    @Test fun unknownErrorWireIsNull() {
        assertNull(WatchPairError.fromWire("bogus"))
        assertEquals(WatchPairError.NETWORK, WatchPairError.fromWire("network"))
    }
}
