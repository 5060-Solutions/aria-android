package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.messaging.DraftKeys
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
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val pbx = MockWebServer()
    private val dispatcher = StandardTestDispatcher()
    private val paths = CopyOnWriteArrayList<String>()
    private val sentIds = CopyOnWriteArrayList<String>()
    private var sendAnswer: () -> MockResponse = {
        MockResponse().setResponseCode(201).setBody(message("m9", "e1", "Sent it", read = true, at = "2026-12-05T10:09:00Z"))
    }

    private fun message(id: String, from: String, body: String, read: Boolean, at: String) =
        """{"id":"$id","from_extension_id":"$from","body":"$body","is_read":$read,"created_at":"$at"}"""

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        pbx.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                paths.add("${request.method} $path")
                return when {
                    request.method == "GET" && path.contains("/messages?peer_id=e2") -> MockResponse().setBody(
                        "[" + message("m2", "e2", "Later", false, "2026-12-05T10:02:00Z") + "," +
                            message("m1", "e1", "Earlier", true, "2026-12-05T10:01:00Z") + "]",
                    )
                    request.method == "PATCH" -> MockResponse().setResponseCode(204)
                    request.method == "POST" -> {
                        sentIds.add(org.json.JSONObject(request.body.clone().readUtf8()).optString("client_message_id"))
                        sendAnswer()
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        pbx.start()
    }

    @After
    fun tearDown() {
        pbx.shutdown()
        Dispatchers.resetMain()
    }

    private fun api() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private fun model(tenant: String? = "t1", drafts: DraftKeys = DraftKeys(MemoryStore())): ChatViewModel {
        val store = testStore().also { it.saveLogin(PbxApiClient.LoginResult("jwt1", "e1", "t1")) }
        return ChatViewModel(ChatApi(api(), WatchPbxAuth(store, { api() }) {}) { tenant }, dispatcher, drafts)
    }

    @Test
    fun opensOldestFirstAndMarksTheirUnreadMessagesRead() = runTest(dispatcher) {
        val vm = model()
        vm.open("e2")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("m1", "m2"), vm.state.value.messages.map { it.id })
        assertTrue(paths.contains("PATCH /api/v1/messages/m2/read"))
        assertFalse("their read and my own messages are not marked", paths.contains("PATCH /api/v1/messages/m1/read"))
    }

    @Test
    fun aFailedOpenIsSaid() = runTest(dispatcher) {
        pbx.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500)
        }
        val vm = model()
        vm.open("e2")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.loadFailed)
    }

    @Test
    fun sendAddsTheMessageAtTheEnd() = runTest(dispatcher) {
        val vm = model()
        vm.open("e2")
        dispatcher.scheduler.advanceUntilIdle()
        vm.send("e2", "  Sent it ")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("m9", vm.state.value.messages.last().id)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.sending)
    }

    @Test
    fun aRefusalShowsThePbxReason() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(422).setBody("""{"error":"Extension is disabled"}""") }
        val vm = model()
        vm.send("e2", "Hi")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("Extension is disabled", vm.state.value.error)
        assertFalse(vm.state.value.noTenant)
        assertFalse(vm.state.value.sending)
    }

    @Test
    fun noReasonFromThePbxIsAnEmptyError() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(503) }
        val vm = model()
        vm.send("e2", "Hi")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("", vm.state.value.error)
    }

    @Test
    fun noTenantIsItsOwnReasonAndSendsNothing() = runTest(dispatcher) {
        val vm = model(tenant = null)
        vm.send("e2", "Hi")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.noTenant)
        assertEquals(0, pbx.requestCount)
    }

    @Test
    fun sendingStaysOnUntilEveryQueuedSendIsDone() = runTest(dispatcher) {
        val vm = model()
        vm.send("e2", "One")
        vm.send("e2", "Two")
        assertTrue(vm.state.value.sending)
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.sending)
        assertEquals(2, vm.state.value.messages.size)
    }

    private fun sendOnce(vm: ChatViewModel, text: String = "Hi") {
        vm.send("e2", text)
        dispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun aRetryAfterAServerErrorReusesTheClientMessageId() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(503) }
        val vm = model()
        sendOnce(vm)
        sendOnce(vm)
        assertEquals(2, sentIds.size)
        assertTrue(sentIds[0].isNotEmpty())
        assertEquals(sentIds[0], sentIds[1])
    }

    @Test
    fun aRetryAfterNoAnswerReusesTheClientMessageId() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        val vm = model()
        sendOnce(vm)
        sendOnce(vm)
        assertEquals("OkHttp must not retry inside one send", 2, sentIds.size)
        assertEquals(sentIds[0], sentIds[1])
    }

    @Test
    fun differentTextAfterAnUnclearSendGetsANewIdEvenAfterARestart() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(503) }
        val store = MemoryStore()
        sendOnce(model(drafts = DraftKeys(store)), "One")
        sendOnce(model(drafts = DraftKeys(store)), "Two")
        assertEquals(2, sentIds.size)
        assertTrue(sentIds[0] != sentIds[1])
    }

    @Test
    fun theSameTextAfterARestartReusesTheId() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(503) }
        val store = MemoryStore()
        sendOnce(model(drafts = DraftKeys(store)), "One")
        sendOnce(model(drafts = DraftKeys(store)), "One")
        assertEquals(sentIds[0], sentIds[1])
    }

    @Test
    fun aStoredIdTheServerWouldRefuseIsRenewedBeforeSending() = runTest(dispatcher) {
        val store = MemoryStore()
        store.put("idem|chat|e2", "not valid\tat all")
        sendOnce(model(drafts = DraftKeys(store)), "Hi")
        assertEquals(1, sentIds.size)
        assertTrue(sentIds[0], isValidClientMessageId(sentIds[0]))
    }

    @Test
    fun aNewMessageAfterASuccessGetsANewId() = runTest(dispatcher) {
        val vm = model()
        sendOnce(vm, "One")
        sendOnce(vm, "Two")
        assertEquals(2, sentIds.size)
        assertTrue(sentIds[0] != sentIds[1])
    }

    @Test
    fun aRefusalEndsTheIdSoTheNextSendGetsANewOne() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(422).setBody("""{"error":"Extension is disabled"}""") }
        val vm = model()
        sendOnce(vm)
        sendOnce(vm)
        assertTrue(sentIds[0] != sentIds[1])
    }

    @Test
    fun otherTextAfterAnUnclearSendIsANewMessage() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(503) }
        val vm = model()
        sendOnce(vm, "One")
        sendOnce(vm, "Two")
        assertTrue(sentIds[0] != sentIds[1])
    }

    @Test
    fun aRepeatAnsweredWith200IsSent() = runTest(dispatcher) {
        sendAnswer = { MockResponse().setResponseCode(503) }
        val vm = model()
        sendOnce(vm)
        sendAnswer = {
            MockResponse().setResponseCode(200).setBody(message("m9", "e1", "Hi", read = true, at = "2026-12-05T10:09:00Z"))
        }
        sendOnce(vm)
        assertNull(vm.state.value.error)
        assertEquals("m9", vm.state.value.messages.last().id)
        assertEquals(sentIds[0], sentIds[1])
    }
}
