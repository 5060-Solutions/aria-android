package com.solutions5060.aria.wear.voicemail

import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.account.testStore
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class WatchVoicemailRepositoryTest {

    private val pbx = MockWebServer()

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    private fun api() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private fun repo(): WatchVoicemailRepository {
        val store = testStore().also { it.saveLogin(PbxApiClient.LoginResult("jwt1", "e1", "t1")) }
        val auth = WatchPbxAuth(store, { api() }) {}
        return WatchVoicemailRepository(api(), auth)
    }

    private val box = """{"id":"b1"}"""
    private val oneRead = """{"id":"m1","box_id":"b1","caller_id":"sip:102@pbx","duration_secs":12,"read":true,"created_at":"2026-12-01T10:00:00Z"}"""
    private val oneUnread = """{"id":"m2","box_id":"b1","caller_id":"+15552014410","duration_secs":5,"read":false,"created_at":"2026-12-02T10:00:00Z"}"""

    @Test
    fun findsBoxThenLists() {
        pbx.enqueue(MockResponse().setBody(box))
        pbx.enqueue(MockResponse().setBody("[$oneRead]"))
        val messages = repo().messages()
        assertEquals(listOf("m1"), messages.map { it.id })
        assertEquals("/api/v1/extensions/e1/voicemail", pbx.takeRequest().path)
        assertEquals("/api/v1/voicemail/boxes/b1/messages?limit=100", pbx.takeRequest().path)
    }

    @Test
    fun boxIsCached() {
        pbx.enqueue(MockResponse().setBody(box))
        pbx.enqueue(MockResponse().setBody("[]"))
        pbx.enqueue(MockResponse().setBody("[]"))
        val repo = repo()
        repo.messages()
        repo.messages()
        assertEquals(3, pbx.requestCount)
        pbx.takeRequest()
        pbx.takeRequest()
        assertTrue(pbx.takeRequest().path!!.contains("/boxes/b1/messages"))
    }

    @Test
    fun noBoxIsExplained() {
        pbx.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"none"}"""))
        try {
            repo().messages()
            fail("expected NoVoicemailBoxException")
        } catch (_: NoVoicemailBoxException) {
        }
    }

    @Test
    fun aMessages404IsNotANoBox() {
        pbx.enqueue(MockResponse().setBody(box))
        pbx.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"gone"}"""))
        try {
            repo().messages()
            fail("expected HttpException")
        } catch (e: PbxApiClient.HttpException) {
            assertEquals(404, e.code)
        }
    }

    @Test
    fun unreadCountsUnread() {
        pbx.enqueue(MockResponse().setBody(box))
        pbx.enqueue(MockResponse().setBody("[$oneRead,$oneUnread]"))
        assertEquals(1, repo().unreadCount())
    }

    @Test
    fun audioUrlUsesTheGrant() {
        pbx.enqueue(MockResponse().setBody("""{"token":"t"}"""))
        val url = repo().audioUrl("m1")
        assertTrue(url, url.endsWith("/api/v1/voicemail/messages/m1/audio?token=t"))
        val request = pbx.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/voicemail/messages/m1/audio-grant", request.path)
        assertFalse(url.contains("jwt1"))
    }

    @Test
    fun reloginOn401() {
        pbx.enqueue(MockResponse().setBody(box))
        pbx.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"expired"}"""))
        pbx.enqueue(MockResponse().setBody("""{"token":"jwt2","extension_id":"e1","tenant_id":"t1"}"""))
        pbx.enqueue(MockResponse().setBody("[$oneUnread]"))
        assertEquals(1, repo().messages().size)
        val paths = (1..pbx.requestCount).map { pbx.takeRequest().path }
        assertEquals(1, paths.count { it == "/api/v1/auth/extension-login" })
    }

    @Test
    fun markReadAndDeleteUseTheMessageRoutes() {
        pbx.enqueue(MockResponse().setResponseCode(204))
        pbx.enqueue(MockResponse().setResponseCode(204))
        val repo = repo()
        repo.markRead("m1")
        repo.delete("m1")
        val read = pbx.takeRequest()
        assertEquals("PATCH", read.method)
        assertEquals("/api/v1/voicemail/messages/m1/read", read.path)
        val del = pbx.takeRequest()
        assertEquals("DELETE", del.method)
        assertEquals("/api/v1/voicemail/messages/m1", del.path)
    }
}
