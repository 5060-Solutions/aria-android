package com.solutions5060.aria.proximity

import com.solutions5060.aria.move.ActiveCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityTest {

    private val EXT = "ce0284f1-9c1e-420e-8bff-3b7b1f33cc25"

    /** The vector every app asserts: gateway 192.168.1.1, network 192.168.1.0/24. */
    @Test
    fun theHashMatchesTheSharedVector() {
        assertEquals(
            "c220200c4e27272ef046b841eba83e316a8c004fd8c5a91289d6df1936ba90a3",
            NetworkIdentity.hash(EXT.uppercase(), "192.168.1.57", 24, "192.168.1.1", true),
        )
    }

    @Test
    fun noDefaultRouteOrExtensionMeansNoHash() {
        assertNull(NetworkIdentity.hash(EXT, "192.168.1.57", 24, null, true))
        assertNull(NetworkIdentity.hash(null, "192.168.1.57", 24, "192.168.1.1", true))
    }

    @Test
    fun theHashIsSha256HexAndStable() {
        val a = NetworkIdentity.hash(EXT, "192.168.1.57", 24, "192.168.1.1", true)
        val b = NetworkIdentity.hash(EXT, "192.168.1.200", 24, "192.168.1.1", true)
        assertNotNull(a)
        assertEquals(64, a!!.length)
        assertTrue(a.all { it in "0123456789abcdef" })
        // Two hosts on the same subnet and gateway share the identity.
        assertEquals(a, b)
    }

    @Test
    fun anotherSubnetOrGatewayIsAnotherNetwork() {
        val home = NetworkIdentity.hash(EXT, "192.168.1.57", 24, "192.168.1.1", true)
        assertNotEquals(home, NetworkIdentity.hash(EXT, "10.0.0.5", 24, "10.0.0.1", true))
        assertNotEquals(home, NetworkIdentity.hash(EXT, "192.168.1.57", 24, "192.168.1.254", true))
        assertNotEquals(home, NetworkIdentity.hash(EXT, "192.168.1.57", 16, "192.168.1.1", true))
    }

    @Test
    fun mobileDataAndUnusableAddressesHaveNoIdentity() {
        assertNull(NetworkIdentity.hash(EXT, "10.20.30.40", 24, "10.20.30.1", wifiOrEthernet = false))
        assertNull(NetworkIdentity.hash(EXT, null, 24, null, true))
        assertNull(NetworkIdentity.hash(EXT, "not-an-ip", 24, null, true))
        assertNull(NetworkIdentity.hash(EXT, "192.168.1.5", 32, null, true))
    }

    @Test
    fun theSubnetIsMasked() {
        assertEquals("192.168.1.0", NetworkIdentity.maskedIpv4("192.168.1.57", 24))
        assertEquals("172.16.0.0", NetworkIdentity.maskedIpv4("172.16.200.3", 12))
        assertNull(NetworkIdentity.maskedIpv4("300.1.1.1", 24))
    }

    private fun call(id: String) = ActiveCall(id, "active", "inbound", "5", null, null, "reg-desk", "Desk", null)

    @Test
    fun leavingANetworkDuringAnotherDevicesCallIsReportedOncePerCall() {
        val s = HandoffSettings()
        val calls = listOf(call("a"), call("b"))
        assertEquals(listOf("a", "b"), LeftNetworkPolicy.callsToReport("h1", "h2", s, calls, emptySet()).map { it.id })
        assertEquals(listOf("b"), LeftNetworkPolicy.callsToReport("h1", null, s, calls, setOf("a")).map { it.id })
    }

    @Test
    fun nothingIsReportedWithoutALeaveOrWhenTheUserSaidNo() {
        val calls = listOf(call("a"))
        assertTrue(LeftNetworkPolicy.callsToReport(null, "h2", HandoffSettings(), calls, emptySet()).isEmpty())
        assertTrue(LeftNetworkPolicy.callsToReport("h1", "h1", HandoffSettings(), calls, emptySet()).isEmpty())
        assertTrue(LeftNetworkPolicy.callsToReport("h1", "h2", HandoffSettings(enabled = false), calls, emptySet()).isEmpty())
        assertTrue(LeftNetworkPolicy.callsToReport("h1", "h2", HandoffSettings(), emptyList(), emptySet()).isEmpty())
    }

    @Test
    fun settingsUseTheContractsNamesAndDefaults() {
        val d = HandoffSettings()
        assertTrue(d.enabled)
        assertFalse(d.autoMoveOnLeave)
        assertFalse(d.ble)
        assertEquals(d, ProximityJson.settings("{}"))
        val s = ProximityJson.settings("""{"suggest_nearby":false,"auto_move_on_leave":true,"auto_move_on_desktop_lock":true,"ble_opt_in":true}""")
        assertEquals(HandoffSettings(enabled = false, autoMoveOnLeave = true, ble = true), s)
        val body = JSONObject(ProximityJson.settingsBody(s))
        assertEquals(setOf("suggest_nearby", "auto_move_on_leave", "ble_opt_in"), body.keys().asSequence().toSet())
        assertTrue(body.getBoolean("ble_opt_in"))
    }

    @Test
    fun theProximityBodyCarriesTheHashAndAtMost32Tokens() {
        val hash = NetworkIdentity.hash(EXT, "192.168.1.5", 24, "192.168.1.1", true)
        val none = JSONObject(ProximityJson.proximityBody(hash))
        assertEquals(hash, none.getString("network_hash"))
        assertFalse(none.has("ble_seen"))
        assertFalse(JSONObject(ProximityJson.proximityBody(null)).has("network_hash"))
        val many = (1..40).map { BleSeen("%024x".format(it), 7, -60) }
        val seen = JSONObject(ProximityJson.proximityBody(hash, many)).getJSONArray("ble_seen")
        assertEquals(32, seen.length())
        assertEquals(-60, seen.getJSONObject(0).getInt("rssi"))
        assertEquals(7, seen.getJSONObject(0).getInt("age_secs"))
        assertEquals("%024x".format(1), seen.getJSONObject(0).getString("token"))
    }

    @Test
    fun leftNetworkIsAContextEventAndItsAnswerParses() {
        assertEquals("left_network", JSONObject(ProximityJson.leftNetworkBody()).getString("event"))
        val moved = ProximityJson.contextResult("""{"action":"moved","call_id":"c","move_id":"m"}""")
        assertEquals(ContextResult("moved", "c", "m"), moved)
        assertEquals(ContextResult("none", null, null), ProximityJson.contextResult("""{"action":"none","call_id":null,"move_id":null}"""))
    }

    @Test
    fun theTokenResponseParsesWithTheNextToken() {
        val g = ProximityJson.bleToken(
            """{"service_uuid":"a642376b-8d80-4796-94ab-c41817c6e2b7","token":"00112233445566778899aabb",
               "payload":"0100112233445566778899aabb","token_uuid":"01001122-3344-5566-7788-99aabb000000",
               "rotates_at":"2026-12-01T12:15:00Z","next":{"token":"ffeeddccbbaa998877665544","payload":"x","token_uuid":"y"}}""",
        )
        assertEquals(BleGrant("00112233445566778899aabb", 1_796_127_300_000L, "ffeeddccbbaa998877665544"), g)
    }

    @Test
    fun aTokenResponseWithoutNextStillParses() {
        val g = ProximityJson.bleToken("""{"token":"00112233445566778899aabb","rotates_at":"2026-12-01T12:15:00Z"}""")
        assertNull(g.nextToken)
    }

    @Test
    fun aMalformedTokenResponseIsRefused() {
        // The old 16-byte token, an uppercase one, no rotation time.
        assertFails { ProximityJson.bleToken("""{"token":"00112233445566778899aabbccddeeff","rotates_at":"2026-12-01T12:15:00Z"}""") }
        assertFails { ProximityJson.bleToken("""{"token":"00112233445566778899AABB","rotates_at":"2026-12-01T12:15:00Z"}""") }
        assertFails { ProximityJson.bleToken("""{"token":"00112233445566778899aabb"}""") }
    }

    private fun assertFails(block: () -> Unit) {
        val failed = runCatching(block).isFailure
        assertTrue(failed)
    }
}
