package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.messaging.DraftKeys
import com.solutions5060.aria.messaging.MessagingRepository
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class MessagesViewModelTest {
    private val pbx = MockWebServer()
    private val dispatcher = StandardTestDispatcher()
    private val number = "+13035550100"
    private var lastAt = "2026-12-05T10:00:00Z"

    /** What each POST to the send route answers, in order; the last one repeats. */
    private val sendAnswers = ArrayDeque<MockResponse>()
    private val sendKeys = CopyOnWriteArrayList<String?>()
    private var chatAnswer: () -> MockResponse = { MockResponse().setBody("[]") }
    private var inboxesAnswer: () -> MockResponse = { MockResponse().setBody("""[{"did_id":"d1","number":"+13035550111","enabled":true}]""") }

    private fun conversationsJson(vararg numbers: String) = numbers.joinToString(prefix = "[", postfix = "]") {
        """{"remote_number":"$it","message_count":2,"last_body":"Hello","last_direction":"inbound","last_status":"received","last_at":"$lastAt","last_has_media":false,"opted_out":false}"""
    }

    private fun messageJson(id: String, outbound: Boolean, body: String) =
        """{"id":"$id","direction":"${if (outbound) "outbound" else "inbound"}","body":"$body","status":"${if (outbound) "sent" else "received"}","created_at":"2026-12-05T10:0${id.last()}:00Z"}"""

    private fun threadJson(optedOut: Boolean = false, count: Int = 2) = """{"remote_number":"$number","opted_out":$optedOut,"messages":[""" +
        (count downTo 1).joinToString(",") { messageJson("m$it", it % 2 == 0, "Body $it") } + "]}"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        pbx.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.endsWith("/messaging/inboxes") -> inboxesAnswer()
                    path.contains("/messaging/inboxes/d1/conversations/") -> MockResponse().setBody(threadJson())
                    path.contains("/messaging/inboxes/d1/conversations") -> MockResponse().setBody(conversationsJson(number, "+13035550122"))
                    path.endsWith("/messaging/inboxes/d1/messages") -> {
                        sendKeys.add(request.getHeader("Idempotency-Key"))
                        val answer = if (sendAnswers.size > 1) sendAnswers.removeFirst() else sendAnswers.first()
                        answer
                    }
                    path.contains("/chat/conversations") -> chatAnswer()
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        sendAnswers.add(MockResponse().setResponseCode(201).setBody(messageJson("m3", true, "On my way")))
        pbx.start()
    }

    @After
    fun tearDown() {
        pbx.shutdown()
        Dispatchers.resetMain()
    }

    private fun api() = PbxApiClient(pbx.url("").toString().trimEnd('/'))

    private fun model(drafts: DraftKeys = DraftKeys(MemoryStore()), onUnreadCount: (Int) -> Unit = {}): MessagesViewModel {
        val store = testStore().also { it.saveLogin(PbxApiClient.LoginResult("jwt1", "e1", "t1")) }
        val auth = WatchPbxAuth(store, { api() }) {}
        return MessagesViewModel(MessagingRepository(api(), auth), ChatApi(api(), auth) { "t1" }, dispatcher, drafts = drafts, onUnreadCount = onUnreadCount)
    }

    @Test
    fun loadsInboxesAndConversations() = runTest(dispatcher) {
        val vm = model()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        val state = vm.state.value
        assertEquals(listOf("d1"), state.inboxes.map { it.didId })
        assertEquals(listOf(number, "+13035550122"), state.conversations["d1"]?.map { it.remoteNumber })
        assertTrue("an empty chat list is not a failure", state.chats.isEmpty() && !state.chatFailed)
        assertNull(state.error)
        assertFalse(state.loadFailed)
    }

    @Test
    fun chatShowsWhenThePbxHasTheRoute() = runTest(dispatcher) {
        chatAnswer = {
            MockResponse().setBody("""[{"peer_id":"e2","extension_number":"102","display_name":"Sam","last_message_preview":"Hi","last_message_at":"2026-12-05T10:00:00Z","last_message_from_me":false,"unread_count":1}]""")
        }
        val vm = model()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("Sam"), vm.state.value.chats.map { it.name })
    }

    @Test
    fun aBrokenChatListIsStatedAndDoesNotHideSms() = runTest(dispatcher) {
        chatAnswer = { MockResponse().setResponseCode(500).setBody("""{"error":"boom"}""") }
        val vm = model()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.chatFailed)
        assertEquals(listOf(number, "+13035550122"), vm.state.value.conversations["d1"]?.map { it.remoteNumber })
        assertFalse(vm.state.value.loadFailed)
    }

    @Test
    fun noChatAccessHidesChatWithoutAFailure() = runTest(dispatcher) {
        chatAnswer = { MockResponse().setResponseCode(403).setBody("""{"error":"forbidden"}""") }
        val vm = model()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.chatAccess)
        assertFalse(vm.state.value.chatFailed)
        assertEquals(1, vm.state.value.inboxes.size)
    }

    @Test
    fun noChatAccessStillReportsSmsUnread() = runTest(dispatcher) {
        chatAnswer = { MockResponse().setResponseCode(403) }
        val counts = mutableListOf<Int>()
        val vm = model { counts += it }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        lastAt = "2026-12-05T11:00:00Z"
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(0, 2), counts)
    }

    @Test
    fun aChatFailureReportsSmsPlusTheLastKnownChatUnread() = runTest(dispatcher) {
        val counts = mutableListOf<Int>()
        chatAnswer = {
            MockResponse().setBody("""[{"peer_id":"e2","extension_number":"102","display_name":"Sam","last_message_preview":"Hi","last_message_at":"2026-12-05T10:00:00Z","last_message_from_me":false,"unread_count":1}]""")
        }
        val vm = model { counts += it }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        chatAnswer = { MockResponse().setResponseCode(500) }
        lastAt = "2026-12-05T11:00:00Z"
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.chatFailed)
        assertEquals("two SMS threads plus the retained chat message", 3, counts.last())
    }

    @Test
    fun aChatFailureNeverLoadedReportsSmsOnly() = runTest(dispatcher) {
        chatAnswer = { MockResponse().setResponseCode(500) }
        val counts = mutableListOf<Int>()
        val vm = model { counts += it }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(0), counts)
    }

    @Test
    fun aFailedLoadIsSaidNotShownAsEmpty() = runTest(dispatcher) {
        inboxesAnswer = { MockResponse().setResponseCode(500).setBody("""{"error":"down"}""") }
        val vm = model()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.loadFailed)
        assertTrue(vm.state.value.inboxes.isEmpty())
    }

    @Test
    fun theFirstLoadSeedsUnreadAsRead() = runTest(dispatcher) {
        val vm = model()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.unread.isEmpty())
    }

    @Test
    fun opensAThreadNewestFirstTrimmedToTwenty() = runTest(dispatcher) {
        val vm = model()
        vm.openThread("d1", number)
        dispatcher.scheduler.advanceUntilIdle()
        val thread = vm.state.value.thread
        assertNotNull(thread)
        assertEquals(number, thread!!.remoteNumber)
        assertEquals(listOf("m2", "m1"), thread.messages.map { it.id })
    }

    @Test
    fun replySendsWithIdempotencyKey() = runTest(dispatcher) {
        // The first attempt gets no definite answer (a 503: the PBX may have stored it); the retry carries the same key.
        // (A dropped connection would be retried by OkHttp itself, inside one call, with the same key.)
        sendAnswers.clear()
        sendAnswers.add(MockResponse().setResponseCode(503))
        sendAnswers.add(MockResponse().setResponseCode(201).setBody(messageJson("m3", true, "On my way")))
        val vm = model()
        vm.openThread("d1", number)
        dispatcher.scheduler.advanceUntilIdle()

        vm.reply("d1", number, "On my way")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("", vm.state.value.error)
        assertFalse(vm.state.value.sending)

        vm.reply("d1", number, "On my way")
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertEquals(2, sendKeys.size)
        assertNotNull(sendKeys[0])
        assertEquals(sendKeys[0], sendKeys[1])
        assertEquals("m3", vm.state.value.thread?.messages?.first()?.id)

        // After an answer the next message is a new send.
        vm.reply("d1", number, "Thanks")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(3, sendKeys.size)
        assertNotEquals(sendKeys[1], sendKeys[2])
    }

    @Test
    fun differentTextAfterAnUnclearSendGetsANewKeyEvenAfterARestart() = runTest(dispatcher) {
        sendAnswers.clear()
        sendAnswers.add(MockResponse().setResponseCode(503))
        sendAnswers.add(MockResponse().setResponseCode(201).setBody(messageJson("m3", true, "Other")))
        val store = MemoryStore()
        val first = model(drafts = DraftKeys(store))
        first.reply("d1", number, "One")
        dispatcher.scheduler.advanceUntilIdle()
        // A new view model over the same store: the process died between the two sends.
        val second = model(drafts = DraftKeys(store))
        second.reply("d1", number, "Other")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, sendKeys.size)
        assertNotEquals(sendKeys[0], sendKeys[1])
    }

    @Test
    fun carrierRefusalIsShown() = runTest(dispatcher) {
        sendAnswers.clear()
        sendAnswers.add(MockResponse().setResponseCode(502).setBody("""{"error":"Carrier refused"}"""))
        val vm = model()
        vm.reply("d1", number, "Hi")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("Carrier refused", vm.state.value.error)
        assertFalse(vm.state.value.sending)
    }

    @Test
    fun aBlankReplyIsNotSent() = runTest(dispatcher) {
        val vm = model()
        vm.reply("d1", number, "   ")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, sendKeys.size)
    }

    @Test
    fun theErrorClearsOnTheNextTry() = runTest(dispatcher) {
        sendAnswers.clear()
        sendAnswers.add(MockResponse().setResponseCode(422).setBody("""{"error":"Bad number"}"""))
        sendAnswers.add(MockResponse().setResponseCode(201).setBody(messageJson("m3", true, "Hi")))
        val vm = model()
        vm.reply("d1", number, "Hi")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("Bad number", vm.state.value.error)
        vm.reply("d1", number, "Hi")
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(vm.state.value.error)
    }

    @Test
    fun loadsInboxesAloneForTheMessageButton() = runTest(dispatcher) {
        val vm = model()
        vm.loadInboxes()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("d1"), vm.state.value.inboxes.map { it.didId })
        assertEquals(1, pbx.requestCount)
    }

    @Test
    fun aThreadThatWillNotLoadIsSaid() = runTest(dispatcher) {
        pbx.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500).setBody("""{"error":"down"}""")
        }
        val vm = model()
        vm.openThread("d1", number)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.threadLoadFailed)
        assertFalse("the list's flag is its own", vm.state.value.loadFailed)
        assertNull(vm.state.value.thread)
    }

    @Test
    fun reportsUnreadThreadsAndChatAfterACompleteLoad() = runTest(dispatcher) {
        chatAnswer = {
            MockResponse().setBody("""[{"peer_id":"e2","extension_number":"102","display_name":"Sam","last_message_preview":"Hi","last_message_at":"2026-12-05T10:00:00Z","last_message_from_me":false,"unread_count":1}]""")
        }
        val counts = mutableListOf<Int>()
        val vm = model { counts += it }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("the first load seeds SMS as read; only the chat message is unread", listOf(1), counts)
        lastAt = "2026-12-05T11:00:00Z"
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("two SMS threads with newer messages plus one chat message", 3, counts.last())
    }

    @Test
    fun aFailedLoadDoesNotReportAnUndercount() = runTest(dispatcher) {
        inboxesAnswer = { MockResponse().setResponseCode(500).setBody("""{"error":"down"}""") }
        val counts = mutableListOf<Int>()
        val vm = model { counts += it }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(counts.isEmpty())
    }
}
