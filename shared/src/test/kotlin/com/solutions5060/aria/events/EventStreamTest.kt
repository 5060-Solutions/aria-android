package com.solutions5060.aria.events

import com.solutions5060.aria.pbx.PbxAuth
import java.util.Base64
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventStreamTest {

    private val base = 1_800_000_000_000L

    private fun jwt(expMs: Long, n: Int): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("""{"alg":"HS256"}""".toByteArray())
        val payload = enc.encodeToString("""{"sub":"x","exp":${expMs / 1000},"n":$n}""".toByteArray())
        return "$header.$payload.sig"
    }

    private inner class FakeAuth(private val clock: () -> Long, var jwt: String?) : PbxAuth {
        var relogins = 0
        var fails = false
        override fun savedJwt() = jwt
        override fun relogin(): String {
            relogins++
            if (fails) throw IllegalStateException("401")
            return jwt(clock() + DAY_MS, relogins).also { jwt = it }
        }
        override fun extensionId() = "ext"
        override fun tenantId(): String? = null
    }

    /** The server: every socket is closed with [code] after [openMs]. */
    private class FakeServer(private val openMs: Long, private val code: Int) : EventConnection {
        val opened = mutableListOf<String>()
        override suspend fun run(jwt: String, onOpen: () -> Unit, onText: suspend (String) -> Unit): Int {
            opened += jwt
            onOpen()
            onText("hello")
            delay(openMs)
            return code
        }
    }

    private fun TestScope.collectFor(stream: EventStream, ms: Long): List<String> {
        val texts = mutableListOf<String>()
        val job = launch { stream.texts().collect { texts += it } }
        advanceTimeBy(ms)
        job.cancel()
        return texts
    }

    private fun TestScope.clock(): () -> Long = { base + testScheduler.currentTime }

    @Test
    fun aSocketClosedWith4001Every30SecondsDoesNotLogInEvery30Seconds() = runTest {
        val clock = clock()
        val auth = FakeAuth(clock, jwt(base + DAY_MS, 0))
        val server = FakeServer(openMs = 30_000, code = 4001)
        collectFor(EventStream(auth, server, clock), 15 * 60_000L)
        // At most one login per 5 minutes, however often the session ends.
        assertTrue("logged in ${auth.relogins} times", auth.relogins in 1..3)
    }

    @Test
    fun aSessionEndedLogsInOnceAndReconnectsWithTheNewJwt() = runTest {
        val clock = clock()
        val saved = jwt(base + DAY_MS, 0)
        val auth = FakeAuth(clock, saved)
        val server = object : EventConnection {
            val opened = mutableListOf<String>()
            override suspend fun run(jwt: String, onOpen: () -> Unit, onText: suspend (String) -> Unit): Int {
                opened += jwt
                onOpen()
                if (opened.size == 1) {
                    delay(30_000)
                    return 4001
                }
                awaitCancellation()
            }
        }
        collectFor(EventStream(auth, server, clock), 60_000)
        assertEquals(1, auth.relogins)
        assertEquals(listOf(saved, auth.jwt), server.opened)
    }

    @Test
    fun aValidSavedJwtIsReusedWithoutLoggingIn() = runTest {
        val clock = clock()
        val saved = jwt(base + DAY_MS, 0)
        val auth = FakeAuth(clock, saved)
        val server = EventConnection { _, onOpen, onText -> onOpen(); onText("e"); awaitCancellation() }
        val texts = collectFor(EventStream(auth, server, clock), 60_000)
        assertEquals(0, auth.relogins)
        assertEquals(listOf("e"), texts)
    }

    @Test
    fun aDroppedSocketReconnectsWithTheSameJwt() = runTest {
        val clock = clock()
        val saved = jwt(base + DAY_MS, 0)
        val auth = FakeAuth(clock, saved)
        val server = FakeServer(openMs = 30_000, code = -1)
        collectFor(EventStream(auth, server, clock), 10 * 60_000L)
        assertEquals(0, auth.relogins)
        assertTrue(server.opened.size > 1)
        assertTrue(server.opened.all { it == saved })
    }

    @Test
    fun everySocketOpenedAgainCallsTheReconnectHookButNotTheFirst() = runTest {
        val clock = clock()
        val auth = FakeAuth(clock, jwt(base + DAY_MS, 0))
        val server = FakeServer(openMs = 30_000, code = -1)
        var reconnects = 0
        collectFor(EventStream(auth, server, clock, onReconnect = { reconnects++ }), 10 * 60_000L)
        assertTrue("opened ${server.opened.size} times", server.opened.size > 2)
        assertEquals(server.opened.size - 1, reconnects)
    }

    @Test
    fun aSocketThatNeverOpensIsNoReconnect() = runTest {
        val clock = clock()
        val auth = FakeAuth(clock, jwt(base + DAY_MS, 0))
        // Refused before the upgrade: the PBX never accepted a socket.
        val server = EventConnection { _, _, _ -> delay(1_000); -1 }
        var reconnects = 0
        collectFor(EventStream(auth, server, clock, onReconnect = { reconnects++ }), 10 * 60_000L)
        assertEquals(0, reconnects)
    }

    @Test
    fun anExpiredSavedJwtIsRenewedBeforeConnecting() = runTest {
        val clock = clock()
        val auth = FakeAuth(clock, jwt(base - 1_000, 0))
        val server = EventConnection { _, _, _ -> awaitCancellation() }
        collectFor(EventStream(auth, server, clock), 60_000)
        assertEquals(1, auth.relogins)
    }

    @Test
    fun aSessionEndedAfterALongConnectionLogsInOnceAndReconnects() = runTest {
        val clock = clock()
        val saved = jwt(base + DAY_MS, 0)
        val auth = FakeAuth(clock, saved)
        val server = object : EventConnection {
            val opened = mutableListOf<String>()
            override suspend fun run(jwt: String, onOpen: () -> Unit, onText: suspend (String) -> Unit): Int {
                opened += jwt
                onOpen()
                if (opened.size == 1) {
                    delay(60 * 60_000L)
                    return 4001
                }
                awaitCancellation()
            }
        }
        collectFor(EventStream(auth, server, clock), 2 * 60 * 60_000L)
        assertEquals(1, auth.relogins)
        assertEquals(2, server.opened.size)
        assertEquals(auth.jwt, server.opened[1])
    }

    @Test
    fun aRefusedUpgradeIsNotRenewedMoreThanOncePer5Minutes() = runTest {
        val clock = clock()
        val auth = FakeAuth(clock, null)
        val server = FakeServer(openMs = 0, code = 401)
        collectFor(EventStream(auth, server, clock), 15 * 60_000L)
        assertTrue("logged in ${auth.relogins} times", auth.relogins in 1..3)
    }

    @Test
    fun aFailingLoginStaysUnderTheRateLimit() = runTest {
        val clock = clock()
        val auth = FakeAuth(clock, null).apply { fails = true }
        val server = EventConnection { _, _, _ -> awaitCancellation() }
        collectFor(EventStream(auth, server, clock), 15 * 60_000L)
        // The PBX allows 5 failed logins per 15 minutes per account.
        assertTrue("logged in ${auth.relogins} times", auth.relogins in 1..3)
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60_000L
    }
}
