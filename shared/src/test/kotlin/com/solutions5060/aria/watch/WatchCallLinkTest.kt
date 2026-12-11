package com.solutions5060.aria.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchCallLinkTest {
    @Test
    fun takeRoundTrips() {
        val take = WatchCallTake("c1", "+13035550142", "Alexandra Montgomery-Smith", 1_700_000_000_000L, "Pixel 9 Pro")
        assertEquals(take, WatchCallTake.fromBytes(take.toBytes()))
        val bare = WatchCallTake(null, "+13035550142", null, null, "")
        assertEquals(bare, WatchCallTake.fromBytes(bare.toBytes()))
    }

    @Test
    fun takeNeedsANumber() {
        assertNull(WatchCallTake.fromBytes("""{"call_id":"c1"}""".toByteArray()))
        assertNull(WatchCallTake.fromBytes("not json".toByteArray()))
    }

    @Test
    fun resultRoundTrips() {
        val ack = WatchCallTakeResult(true, null, null)
        assertEquals(ack, WatchCallTakeResult.fromBytes(ack.toBytes()))
        val moved = WatchCallTakeResult(true, "m1", null, "c1")
        assertEquals(moved, WatchCallTakeResult.fromBytes(moved.toBytes()))
        val failed = WatchCallTakeResult(false, null, WatchCallTakeResult.NOT_READY)
        assertEquals(failed, WatchCallTakeResult.fromBytes(failed.toBytes()))
        assertNull(WatchCallTakeResult.fromBytes("{}".toByteArray()))
    }

    @Test
    fun phoneCallRoundTrips() {
        val state = PhoneCallState(true, "c1", "+13035550142", "Alex", 5L, "Pixel 9 Pro")
        assertEquals(state, PhoneCallState.fromBytes(state.toBytes()))
        assertEquals(PhoneCallState.NONE, PhoneCallState.fromBytes(PhoneCallState.NONE.toBytes()))
        assertNull(PhoneCallState.fromBytes(byteArrayOf(1, 2)))
    }

    @Test
    fun settingsRoundTripAndBlankIsSystem() {
        assertEquals(PhoneSettings("de"), PhoneSettings.fromBytes(PhoneSettings("de").toBytes()))
        assertEquals(PhoneSettings(null), PhoneSettings.fromBytes(PhoneSettings(null).toBytes()))
        assertEquals(PhoneSettings(null), PhoneSettings.fromBytes("""{"language":""}""".toByteArray()))
        assertNull(PhoneSettings.fromBytes("[]".toByteArray()))
    }
}
