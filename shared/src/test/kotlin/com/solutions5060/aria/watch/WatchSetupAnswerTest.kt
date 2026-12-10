package com.solutions5060.aria.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchSetupAnswerTest {
    @Test fun answersRoundTrip() {
        for (answer in WatchSetupAnswer.entries) assertEquals(answer, WatchSetupAnswer.fromBytes(answer.toBytes()))
    }

    @Test fun wireFormatIsStable() {
        assertEquals("{\"answer\":\"notified\"}", String(WatchSetupAnswer.NOTIFIED.toBytes(), Charsets.UTF_8))
        assertEquals("{\"answer\":\"open_phone\"}", String(WatchSetupAnswer.OPEN_PHONE.toBytes(), Charsets.UTF_8))
    }

    @Test fun unknownOrBrokenAnswersAreNull() {
        assertNull(WatchSetupAnswer.fromBytes("{\"answer\":\"maybe\"}".toByteArray()))
        assertNull(WatchSetupAnswer.fromBytes("not json".toByteArray()))
        assertNull(WatchSetupAnswer.fromBytes(ByteArray(0)))
    }

    @Test fun setupPathsSitUnderTheAriaPrefix() {
        // The phone's listener filters on the /aria/ prefix; the watch's on exact paths.
        assertEquals("/aria/setup-request", WatchPaths.SETUP_REQUEST)
        assertEquals("/aria/setup-request-result", WatchPaths.SETUP_REQUEST_RESULT)
    }
}
