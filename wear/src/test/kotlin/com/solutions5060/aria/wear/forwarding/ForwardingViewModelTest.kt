package com.solutions5060.aria.wear.forwarding

import com.solutions5060.aria.pbx.ForwardType
import com.solutions5060.aria.pbx.SelfServiceRepository
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.wear.account.WatchPbxAuth
import com.solutions5060.aria.wear.account.testStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForwardingViewModelTest {
    private val pbx = MockWebServer()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        pbx.start()
    }

    @After
    fun tearDown() {
        pbx.shutdown()
        Dispatchers.resetMain()
    }

    private fun api() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private fun model(): ForwardingViewModel {
        val store = testStore().also { it.saveLogin(PbxApiClient.LoginResult("jwt1", "e1", "t1")) }
        val auth = WatchPbxAuth(store, { api() }) {}
        return ForwardingViewModel(SelfServiceRepository(api(), auth), dispatcher)
    }

    private fun features(dnd: Boolean) = MockResponse().setBody(
        """{"id":"x","extension_id":"e1","tenant_id":"t","do_not_disturb":$dnd,"max_concurrent_calls":2,"updated_at":"2026-12-01T10:00:00Z"}""",
    )

    private fun forwardJson(type: String, enabled: Boolean, id: String = "f1", destination: String = "+13035550100") =
        """{"id":"$id","extension_id":"e1","tenant_id":"t","forward_type":"$type","destination":"$destination","ring_timeout_secs":20,"enabled":$enabled,"created_at":"2026-12-01T10:00:00Z"}"""

    private fun loaded(vm: ForwardingViewModel, dnd: Boolean = false, forwards: String = "[]") {
        pbx.enqueue(features(dnd))
        pbx.enqueue(MockResponse().setBody(forwards))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        pbx.takeRequest()
        pbx.takeRequest()
    }

    @Test
    fun loadsDndAndForwards() = runTest(dispatcher) {
        val vm = model()
        loaded(vm, dnd = true, forwards = "[${forwardJson("busy", true)}]")
        assertEquals(true, vm.state.value.dnd)
        assertEquals(listOf(ForwardType.BUSY), vm.state.value.forwards.map { it.type })
        assertFalse(vm.state.value.busy)
        assertNull(vm.state.value.error)
    }

    @Test
    fun dndToggleSendsPut() = runTest(dispatcher) {
        val vm = model()
        loaded(vm)
        pbx.enqueue(MockResponse().setResponseCode(204))
        vm.setDnd(true)
        dispatcher.scheduler.advanceUntilIdle()
        val req = pbx.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/v1/extensions/e1/features", req.path)
        assertEquals("""{"do_not_disturb":true}""", req.body.readUtf8())
        assertEquals(true, vm.state.value.dnd)
    }

    @Test
    fun disablingKeepsDestination() = runTest(dispatcher) {
        val vm = model()
        loaded(vm, forwards = "[${forwardJson("unconditional", true)}]")
        pbx.enqueue(MockResponse().setBody(forwardJson("unconditional", false)))
        vm.setEnabled(ForwardType.UNCONDITIONAL, false)
        dispatcher.scheduler.advanceUntilIdle()
        val req = pbx.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/v1/forwards/f1", req.path)
        val body = JSONObject(req.body.readUtf8())
        assertEquals("+13035550100", body.getString("destination"))
        assertFalse(body.getBoolean("enabled"))
        assertEquals(20, body.getInt("ring_timeout_secs"))
        assertFalse(vm.state.value.forwards.single().enabled)
    }

    @Test
    fun newForwardUsesDefaultTimeout() = runTest(dispatcher) {
        val vm = model()
        loaded(vm)
        pbx.enqueue(MockResponse().setResponseCode(201).setBody(forwardJson("no_answer", true)))
        vm.setDestination(ForwardType.NO_ANSWER, "+13035550100")
        dispatcher.scheduler.advanceUntilIdle()
        val req = pbx.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/extensions/e1/forwards", req.path)
        val body = JSONObject(req.body.readUtf8())
        assertEquals(20, body.getInt("ring_timeout_secs"))
        assertTrue(body.getBoolean("enabled"))
        assertEquals(ForwardType.NO_ANSWER, vm.state.value.forwards.single().type)
    }

    @Test
    fun refusedFieldShowsServerMessage() = runTest(dispatcher) {
        val vm = model()
        loaded(vm, forwards = "[${forwardJson("busy", false)}]")
        pbx.enqueue(MockResponse().setResponseCode(422).setBody("""{"error":"Not a valid number","status":422,"field":"destination"}"""))
        vm.setEnabled(ForwardType.BUSY, true)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("Not a valid number", vm.state.value.error)
        assertFalse(vm.state.value.forwards.single().enabled)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun refusedDndLeavesTheSwitchUnchanged() = runTest(dispatcher) {
        val vm = model()
        loaded(vm, dnd = false)
        pbx.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"Not allowed","status":403}"""))
        vm.setDnd(true)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(false, vm.state.value.dnd)
        assertEquals("Not allowed", vm.state.value.error)
    }

    @Test
    fun aRefreshStartedDuringASaveWaitsAndDoesNotOverwriteIt() = runTest(dispatcher) {
        val vm = model()
        loaded(vm)
        pbx.enqueue(MockResponse().setResponseCode(201).setBody(forwardJson("busy", true)))
        pbx.enqueue(features(false))
        pbx.enqueue(MockResponse().setBody("[${forwardJson("busy", true)}]"))
        vm.setDestination(ForwardType.BUSY, "+13035550100")
        vm.refresh()
        assertTrue(vm.state.value.busy)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("POST", "GET", "GET"), List(3) { pbx.takeRequest().method })
        assertEquals(listOf(ForwardType.BUSY), vm.state.value.forwards.map { it.type })
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun aFailedLoadIsMarkedAndForwardsStillLoadWithoutDnd() = runTest(dispatcher) {
        val vm = model()
        pbx.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
        pbx.enqueue(MockResponse().setBody("[${forwardJson("busy", true)}]"))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.loadFailed)
        assertNull(vm.state.value.dnd)
        assertEquals(1, vm.state.value.forwards.size)
        pbx.enqueue(features(true))
        pbx.enqueue(MockResponse().setBody("[]"))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.loadFailed)
        assertEquals(true, vm.state.value.dnd)
    }

    @Test
    fun aFailureWithoutAServerReasonIsEmptyForTheScreenToWord() = runTest(dispatcher) {
        val vm = model()
        loaded(vm)
        pbx.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"internal detail"}"""))
        vm.setDnd(true)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("", vm.state.value.error)
        assertEquals(false, vm.state.value.dnd)
    }

    @Test
    fun enablingAMissingForwardSendsNothing() = runTest(dispatcher) {
        val vm = model()
        loaded(vm)
        vm.setEnabled(ForwardType.BUSY, true)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, pbx.requestCount)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun anEmptyDestinationSendsNothing() = runTest(dispatcher) {
        val vm = model()
        loaded(vm, forwards = "[${forwardJson("busy", true)}]")
        vm.setDestination(ForwardType.BUSY, "")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, pbx.requestCount)
        assertEquals(1, vm.state.value.forwards.size)
    }
}
