package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.account.testStore
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ChatApiTest {
    private val pbx = MockWebServer()

    @Before fun setUp() = pbx.start()

    @After fun tearDown() = pbx.shutdown()

    private fun api() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private fun chat(tenant: String? = "t1"): ChatApi {
        val store = testStore().also { it.saveLogin(PbxApiClient.LoginResult("jwt1", "e1", "t1")) }
        return ChatApi(api(), WatchPbxAuth(store, { api() }) {}) { tenant }
    }

    @Test
    fun listsConversationsFromThePublishedRoute() {
        pbx.enqueue(MockResponse().setBody("[]"))
        assertEquals(emptyList<ChatPeer>(), chat().conversations())
        assertEquals("/api/v1/extensions/e1/chat/conversations?limit=50", pbx.takeRequest().path)
    }

    @Test
    fun noAccessIsItsOwnState() {
        pbx.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"forbidden"}"""))
        try {
            chat().conversations()
            fail("expected no access")
        } catch (_: NoChatAccessException) {
            // The 403 is not an HttpException failure.
        }
    }

    @Test
    fun unknownExtensionIsAFailureToo() {
        pbx.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        try {
            chat().conversations()
            fail("expected the failure")
        } catch (e: PbxApiClient.HttpException) {
            assertEquals(404, e.code)
        }
    }

    @Test
    fun parsesPeers() {
        pbx.enqueue(
            MockResponse().setBody(
                """[{"peer_id":"e2","extension_number":"102","display_name":"Sam","last_message_preview":"Hi","last_message_at":"2026-12-05T10:00:00Z","last_message_from_me":true,"unread_count":2}]""",
            ),
        )
        val peers = chat().conversations()
        assertEquals(listOf(ChatPeer("e2", "Sam", "102", 2, "Hi", "2026-12-05T10:00:00Z")), peers)
    }

    @Test
    fun parsesMessages() {
        pbx.enqueue(
            MockResponse().setBody(
                """[{"id":"m1","from_extension_id":"e2","body":"Hello","is_read":false,"created_at":"2026-12-05T10:00:00Z"}]""",
            ),
        )
        val messages = chat().messages("e2")
        assertEquals(listOf(ChatMessage("m1", "e2", "Hello", false, "2026-12-05T10:00:00Z")), messages)
        assertEquals("/api/v1/extensions/e1/messages?peer_id=e2&limit=50", pbx.takeRequest().path)
    }

    @Test
    fun sendPostsWithTheTenant() {
        pbx.enqueue(
            MockResponse().setResponseCode(201).setBody(
                """{"id":"m2","from_extension_id":"e1","body":"On my way","is_read":true,"created_at":"2026-12-05T10:01:00Z"}""",
            ),
        )
        val sent = chat().send("e2", "On my way")
        assertEquals("m2", sent.id)
        assertEquals("t1", JSONObject(pbx.takeRequest().body.readUtf8()).getString("tenant_id"))
    }

    @Test
    fun sendPostsTheClientMessageIdAndTakesA200AsSent() {
        pbx.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"m7","from_extension_id":"e1","body":"Hi"}"""))
        val sent = chat().send("e2", "Hi", "c-1")
        assertEquals("m7", sent.id)
        assertEquals("c-1", JSONObject(pbx.takeRequest().body.readUtf8()).getString("client_message_id"))
    }

    @Test
    fun sendWithoutTenantFails() {
        try {
            chat(tenant = null).send("e2", "Hi")
            fail("expected IllegalStateException")
        } catch (_: IllegalStateException) {
        }
        assertEquals(0, pbx.requestCount)
    }

    @Test
    fun markReadPatches() {
        pbx.enqueue(MockResponse().setResponseCode(204))
        chat().markRead("m1")
        assertEquals("/api/v1/messages/m1/read", pbx.takeRequest().path)
        assertEquals(1, pbx.requestCount)
    }
}
