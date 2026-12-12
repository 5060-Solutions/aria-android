package com.solutions5060.aria.events

import com.solutions5060.aria.service.PbxApiClient
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkHttpEventConnectionTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun connection() = OkHttpEventConnection { PbxApiClient(server.url("/").toString().trimEnd('/')) }

    @Test
    fun deliversFramesAndReturnsTheSessionEndedCode() = runBlocking {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    webSocket.send("one")
                    webSocket.close(4001, "session ended")
                }
            }),
        )
        val texts = mutableListOf<String>()
        var opens = 0
        val code = withTimeout(10_000) { connection().run("token", onOpen = { opens++ }) { texts += it } }
        assertEquals(4001, code)
        assertEquals(listOf("one"), texts)
        assertEquals("the accepted socket opened once", 1, opens)
        assertEquals("Bearer token", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun aRefusedUpgradeReturnsItsStatus() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        var opens = 0
        assertEquals(401, withTimeout(10_000) { connection().run("token", onOpen = { opens++ }) { } })
        assertEquals("a refused upgrade never opened", 0, opens)
    }

    @Test
    fun readsTheExpiryOfAJwt() {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val jwt = "h." + enc.encodeToString("""{"exp":1800000000}""".toByteArray()) + ".s"
        assertEquals(1_800_000_000_000L, Jwt.expiresAtMs(jwt))
        assertTrue(Jwt.expired(jwt, 1_800_000_000_000L))
        assertFalse(Jwt.expired(jwt, 1_799_000_000_000L))
        assertNull(Jwt.expiresAtMs("not a jwt"))
        assertFalse(Jwt.expired("not a jwt", 0))
    }
}
