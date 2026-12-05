package com.solutions5060.aria.wear.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SMS push parsing lives in :shared (SmsPushTest); this covers the thread a notification intent names. */
class WatchMessageNotifierTest {
    @Test fun readsTheThreadFromAWellFormedIntent() {
        assertEquals("d1" to "+13035550100", WatchMessageNotifier.thread(" d1 ", "+13035550100"))
    }

    @Test fun refusesAMalformedThread() {
        assertNull(WatchMessageNotifier.thread("d1", "not a number"))
        assertNull(WatchMessageNotifier.thread(null, "+13035550100"))
        assertNull(WatchMessageNotifier.thread("", "+13035550100"))
        assertNull(WatchMessageNotifier.thread("x".repeat(65), "+13035550100"))
    }
}
