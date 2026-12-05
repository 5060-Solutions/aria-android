package com.solutions5060.aria.service

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The extension login POST carries the SIP password in its body: a redirect
 * (307 and 308 re-send the body) must never carry it to another URL. Signed
 * downloads are the one place a redirect is expected, and the JWT must not
 * follow it to the storage host.
 */
class PbxApiClientRedirectTest {

    private val pbx = MockWebServer()
    private val elsewhere = MockWebServer()

    @Before
    fun setUp() {
        pbx.start()
        elsewhere.start()
    }

    @After
    fun tearDown() {
        pbx.shutdown()
        elsewhere.shutdown()
    }

    private fun client() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    @Test
    fun loginDoesNotFollowARedirectWithThePassword() {
        for (code in listOf(301, 302, 307, 308)) {
            pbx.enqueue(MockResponse().setResponseCode(code).setHeader("Location", elsewhere.url("/steal").toString()))
            try {
                client().extensionLogin("101", "s3cret", "tenant.example")
                fail("a $code redirect must be an error")
            } catch (e: PbxApiClient.HttpException) {
                assertEquals(code, e.code)
            }
        }
        assertEquals("nothing may reach the redirect target", 0, elsewhere.requestCount)
    }

    @Test
    fun anAuthenticatedRequestDoesNotFollowARedirectEither() {
        pbx.enqueue(MockResponse().setResponseCode(307).setHeader("Location", elsewhere.url("/x").toString()))
        try {
            client().me("jwt-value")
            fail("expected an error")
        } catch (e: PbxApiClient.HttpException) {
            assertEquals(307, e.code)
        }
        assertEquals(0, elsewhere.requestCount)
    }

    @Test
    fun aSignedAttachmentDownloadStillFollowsItsRedirectWithoutTheJwt() {
        pbx.enqueue(MockResponse().setResponseCode(307).setHeader("Location", elsewhere.url("/signed?sig=abc").toString()))
        elsewhere.enqueue(MockResponse().setBody("picture-bytes"))
        val bytes = client().messageAttachmentBytes("jwt-value", "tenant-1", "att-1")
        assertEquals("picture-bytes", String(bytes))
        val storage = elsewhere.takeRequest()
        assertNull("the JWT must not reach the storage host", storage.getHeader("Authorization"))
        assertTrue(storage.path!!.startsWith("/signed"))
    }
}
