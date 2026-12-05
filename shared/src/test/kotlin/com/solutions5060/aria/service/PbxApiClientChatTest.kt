package com.solutions5060.aria.service

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class PbxApiClientChatTest {

    private val pbx = MockWebServer()

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    private fun client() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    @Test
    fun listsOneConversation() {
        pbx.enqueue(MockResponse().setBody("[]"))
        assertEquals("[]", client().chatMessages("jwt", "e1", "e2"))
        val request = pbx.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/extensions/e1/messages?peer_id=e2&limit=50", request.path)
        assertEquals("Bearer jwt", request.getHeader("Authorization"))
    }

    @Test
    fun sendCarriesTenant() {
        pbx.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"m1"}"""))
        client().sendChat("jwt", "e1", "t1", "e2", "On my way")
        val request = pbx.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/extensions/e1/messages", request.path)
        val body = JSONObject(request.body.readUtf8())
        assertEquals("t1", body.getString("tenant_id"))
        assertEquals("e2", body.getString("to_extension_id"))
        assertEquals("On my way", body.getString("body"))
        assertEquals(3, body.length())
    }

    @Test
    fun sendCarriesTheClientMessageIdWhenGiven() {
        pbx.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"m1"}"""))
        client().sendChat("jwt", "e1", "t1", "e2", "Hi", clientMessageId = "c-1")
        val body = JSONObject(pbx.takeRequest().body.readUtf8())
        assertEquals("c-1", body.getString("client_message_id"))
        assertEquals(4, body.length())
    }

    @Test
    fun marksRead() {
        pbx.enqueue(MockResponse().setResponseCode(204))
        client().markChatRead("jwt", "m1")
        val request = pbx.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/v1/messages/m1/read", request.path)
    }

    @Test
    fun conversationListTakesACustomLimit() {
        pbx.enqueue(MockResponse().setBody("[]"))
        client().chatConversations("jwt", "e1", limit = 100)
        assertEquals("/api/v1/extensions/e1/chat/conversations?limit=100", pbx.takeRequest().path)
    }

    @Test
    fun conversationListIsThePublishedRoute() {
        pbx.enqueue(MockResponse().setBody("[]"))
        client().chatConversations("jwt", "e1")
        assertEquals("/api/v1/extensions/e1/chat/conversations?limit=50", pbx.takeRequest().path)
    }
}
