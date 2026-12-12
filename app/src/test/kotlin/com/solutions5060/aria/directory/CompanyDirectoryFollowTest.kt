package com.solutions5060.aria.directory

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompanyDirectoryFollowTest {

    @Test
    fun refreshesAtOnceOnANewVersionAndWhenTheSocketReconnects() = runTest {
        val texts = MutableSharedFlow<String>()
        val reconnects = MutableSharedFlow<Unit>()
        var refreshes = 0
        val job = launch {
            CompanyDirectory.follow(texts, reconnects, isNewVersion = { it != "v1" }, refresh = { refreshes++ })
        }
        runCurrent()
        assertEquals("at once", 1, refreshes)

        texts.emit("""{"type":"directory.changed","version":"v1"}""")
        texts.emit("""{"type":"sms_received","id":"m1"}""")
        runCurrent()
        assertEquals("the version held, and another event: no refresh", 1, refreshes)

        texts.emit("""{"type":"directory.changed","version":"v2"}""")
        runCurrent()
        assertEquals("a new version", 2, refreshes)

        // A change sent while the socket was down never arrives: the reconnect refetches.
        reconnects.emit(Unit)
        runCurrent()
        assertEquals("the socket reconnected", 3, refreshes)
        reconnects.emit(Unit)
        runCurrent()
        assertEquals(4, refreshes)
        job.cancel()
    }
}
