package com.solutions5060.aria.wear.account

import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class WatchPbxAuthTest {

    private val pbx = MockWebServer()
    private var needsPairingCalls = 0

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    private fun auth(store: WatchAccountStore) = WatchPbxAuth(
        session = store,
        client = { PbxApiClient(pbx.url("").toString().trimEnd('/')) },
        onNeedsPairing = { needsPairingCalls++ },
    )

    private val loginOk = """{"token":"jwt2","extension_id":"e1","tenant_id":"t1"}"""

    private fun PbxApiClient.getMe(jwt: String) = me(jwt)

    private fun storeWithJwt() = testStore().also { it.saveLogin(PbxApiClient.LoginResult("jwt1", "e1", "t1")) }

    @Test
    fun reloginOnceOn401() {
        val store = storeWithJwt()
        pbx.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"expired"}"""))
        pbx.enqueue(MockResponse().setBody(loginOk))
        pbx.enqueue(MockResponse().setBody("{}"))
        val a = auth(store)
        a.withAuth { jwt -> PbxApiClient(pbx.url("").toString().trimEnd('/')).getMe(jwt) }
        assertEquals(3, pbx.requestCount)
        pbx.takeRequest()
        assertEquals("/api/v1/auth/extension-login", pbx.takeRequest().path)
        assertEquals("Bearer jwt2", pbx.takeRequest().getHeader("Authorization"))
        assertEquals("jwt2", store.jwt())
        assertEquals(0, needsPairingCalls)
    }

    @Test
    fun reloginRefusedMeansNeedsPairing() {
        pbx.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"bad password"}"""))
        try {
            auth(testStore()).relogin()
            fail("expected NeedsPairingException")
        } catch (_: NeedsPairingException) {
        }
        assertEquals(1, needsPairingCalls)
        assertEquals(1, pbx.requestCount)
    }

    @Test
    fun twoFactorRefusalMeansNeedsPairing() {
        pbx.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"two factor"}"""))
        try {
            auth(testStore()).relogin()
            fail("expected NeedsPairingException")
        } catch (e: NeedsPairingException) {
            assertTrue(e.message!!.isNotEmpty())
        }
        assertEquals(1, needsPairingCalls)
    }

    @Test
    fun noAccountMeansNeedsPairing() {
        try {
            auth(testStore(null)).relogin()
            fail("expected NeedsPairingException")
        } catch (_: NeedsPairingException) {
        }
        assertEquals(1, needsPairingCalls)
        assertEquals(0, pbx.requestCount)
    }
}
