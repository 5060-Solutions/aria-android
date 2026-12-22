package com.solutions5060.aria.service

import com.solutions5060.aria.call.CallPhase
import com.solutions5060.aria.call.CallUiState
import com.solutions5060.aria.call.CallWaiting
import com.solutions5060.aria.call.Conference
import com.solutions5060.aria.provisioning.ProvisioningCredentials
import com.solutions5060.aria.ui.components.shortLabel
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallDirection

class CallingAccountsTest {
    private val primary = CallingAccount("a7e6247d-ef15-4b81-8f12-5bec08657188", "Desk", "1001", "one.example", true)
    private val second = CallingAccount("58ac95aa-8675-4bb7-932c-6b2d1c7f73f1", "Desk", "1001", "two.example", false)
    private val both = CallingAccounts(listOf(primary, second))

    @Test
    fun shortOutgoingLabelsAreUnambiguousWithoutRepeatingTheDomain() {
        val other = second.copy(number = "2085", name = "Support")
        val accounts = CallingAccounts(listOf(primary, other))
        assertEquals("Support · 2085", accounts.outgoingLabel(other.id))
        assertEquals("Desk · 1001", accounts.outgoingLabel(null))
        assertEquals(second.address, both.outgoingLabel(second.id))
        assertNull(CallingAccounts(listOf(primary)).outgoingLabel(null))
    }
    private val config = ProvisioningCredentials(
        "sip.example", 5061, "1001", "test secret", "Desk", "tls", "*97", "https://api.example", "two.example",
    )
    private val saved = LineCredentials(second.id, config, "test jwt", "second device", "https://gw.example",
        "test token", "gateway scoped id", "test fcm", "tenant-2")

    @Test
    fun switchingOnlyChangesNewOutgoingCallsAndNeverTheRecipient() {
        assertTrue(both.multiple)
        val dial = both.selecting(second.id)
        assertEquals(second, dial.outgoing)
        assertEquals(primary, dial.recipient(primary.id))
        assertEquals(second, dial.recipient(second.id.uppercase()))
        assertEquals(primary, both.selecting(null).outgoing)
        assertEquals(second, both.recipient(second.id))
        assertEquals("1001@two.example", both.shortLabel(second))
        assertEquals("1001@one.example", both.label(null))
        assertEquals(second, dial.selecting("gone").outgoing)
        assertEquals(2, dial.lines.size)
    }

    @Test
    fun incomingLabelsAreShortStableAndDistinctAcrossAccounts() {
        assertNull(CallingAccounts(listOf(primary)).incomingLabel(null))
        assertNull(both.incomingLabel("removed"))
        assertEquals("Line 1", both.incomingLabel(null))
        assertEquals("Line 2", both.selecting(second.id).incomingLabel(second.id))
        fun other(name: String, number: String = "2085") =
            CallingAccounts(listOf(primary, second.copy(name = name, number = number)))
        assertEquals("Support", other("Support").incomingLabel(second.id))
        assertEquals("Support", other("Support", "1001").incomingLabel(second.id))
        assertEquals("2085", other(" desk ").incomingLabel(second.id))
        assertEquals("2085", other("2085@two.example").incomingLabel(second.id))
        assertEquals("1001", other("Desk").incomingLabel(null))
        assertEquals("1001@two.example", both.label(second.id))
    }

    @Test
    fun missingMalformedAndRemovedIdentifiersCannotRingAnotherLine() {
        val single = both.selecting(second.id).without(second.id)
        assertFalse(single.multiple)
        assertNull(single.label(null))
        assertNull(single.outboundId)
        assertEquals(primary, single.recipient(null))
        assertNull(single.recipient(second.id))
        assertNull(single.recipient(""))
        assertNull(single.recipient("not-a-uuid"))
        assertNull(both.recipient(null))
        assertNull(both.recipient("00000000-0000-0000-0000-000000000000"))
        assertNull(CallingAccounts().recipient(null))
    }

    @Test
    fun secureRecordRestoresOutgoingAndOwnerWithoutExposingSecretsToUi() {
        val raw = SavedCallingAccounts(listOf(saved), second.id).encode(primary.id)
        val restored = SavedCallingAccounts.load(primary.id, raw)
        assertEquals(second.id, restored.selected)
        assertEquals(saved, restored.extra.single())
        assertEquals("two.example", restored.extra.single().sip.domain)
        assertEquals("sip.example", restored.extra.single().sip.registrar)
        assertFalse(saved.toString().contains(config.password))
        assertFalse(saved.account(LineStatus.CONNECTED).toString().contains("test jwt"))
        assertTrue(SavedCallingAccounts.load(second.id, raw).extra.isEmpty())
        assertTrue(SavedCallingAccounts.load(primary.id, "malformed").extra.isEmpty())
    }

    @Test
    fun invalidSavedGatewayCannotChangeTheDialingLine() {
        for (bad in listOf("http://push.example", "https://name@push.example", "https:/missing")) {
            val value = SavedCallingAccounts(listOf(saved.copy(gateway = bad)), second.id).encode(primary.id)
            val restored = SavedCallingAccounts.load(primary.id, value)
            assertTrue(restored.extra.isEmpty())
            assertNull(restored.selected)
        }
    }

    @Test
    fun corruptOrDuplicateEntriesDoNotHideAValidSiblingOrCreateAPhantomPicker() {
        val raw = SavedCallingAccounts(listOf(saved, saved, saved.copy(id = primary.id)), "gone").encode(primary.id)
        val json = JSONObject(raw)
        json.getJSONArray("lines").put(JSONObject())
        val restored = SavedCallingAccounts.load(primary.id, json.toString())
        assertNull(restored.selected)
        assertEquals(listOf(saved), restored.extra)
    }

    @Test
    fun crossLineCallWaitingAllowsSwappingButNeverMergesOrTransfersBetweenAccounts() {
        val held = CallUiState("held", "one", "sip:1002@one.example", null, CallDirection.INBOUND,
            CallPhase.HELD, onHold = true, connectedAtElapsed = 10L)
        val active = held.copy(key = "active", callId = "two", lineId = second.id, phase = CallPhase.ACTIVE, onHold = false)
        val calls = listOf(held, active)
        assertNotNull(CallWaiting.resumeAction(held, active))
        assertNull(CallWaiting.attendedTransferPair(calls))
        assertFalse(Conference.canMerge(calls))
        val same = listOf(held.copy(lineId = second.id), active)
        assertTrue(Conference.canMerge(same))
        assertNotNull(CallWaiting.attendedTransferPair(same))
    }

    @Test
    fun secondaryRegistrationNeverUsesTheTokenTakeoverFieldEvenOnAnOldPbx() {
        MockWebServer().use { server ->
            server.start()
            val client = PbxApiClient(server.url("/").toString().trimEnd('/'))
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"push_token is required"}"""))
            val failure = runCatching { client.registerDevice("second", "same-token", "android", additionalLine = true) }
            assertTrue(failure.exceptionOrNull() is PbxApiClient.HttpException)
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertEquals("Bearer second", request.getHeader("Authorization"))
            val additional = JSONObject(request.body.readUtf8())
            assertEquals("same-token", additional.getString("line_push_token"))
            assertFalse(additional.has("push_token"))
            server.enqueue(MockResponse().setBody("""{"device_id":"one","gateway_token":"test"}"""))
            client.registerDevice("first", "same-token", "android")
            val original = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("same-token", original.getString("push_token"))
            assertFalse(original.has("line_push_token"))
        }
    }
}
