package com.solutions5060.aria.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchCallLinkTest {
    @Test
    fun takeRoundTrips() {
        val take = WatchCallTake("c1", "+13035550142", "Alexandra Montgomery-Smith", 1_700_000_000_000L, "Pixel 9 Pro")
        assertEquals(take, WatchCallTake.fromBytes(take.toBytes()))
        val bare = WatchCallTake(null, "+13035550142", null, null, "")
        assertEquals(bare, WatchCallTake.fromBytes(bare.toBytes()))
        val sent = take.copy(sentAtMillis = 1_700_000_000_500L)
        assertEquals(sent, WatchCallTake.fromBytes(sent.toBytes()))
    }

    @Test
    fun aTakeOlderThanThePhonesAckWindowIsStale() {
        val take = WatchCallTake(null, "+13035550142", null, null, "Pixel 9 Pro", sentAtMillis = 10_000L)
        assertFalse(take.isStale(10_000L))
        assertFalse(take.isStale(10_000L + WatchCallTake.ACK_WINDOW_MS - 1))
        assertTrue(take.isStale(10_000L + WatchCallTake.ACK_WINDOW_MS + 1))
        // An older phone sends no time: never stale.
        assertFalse(take.copy(sentAtMillis = null).isStale(Long.MAX_VALUE))
        assertFalse(WatchCallTake.fromBytes("""{"remote_number":"102"}""".toByteArray())!!.isStale(Long.MAX_VALUE))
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
        val stamped = state.copy(updatedAtMillis = 9_000L)
        assertEquals(stamped, PhoneCallState.fromBytes(stamped.toBytes()))
    }

    @Test
    fun aPhoneCallNotRepublishedForThreeMinutesIsStale() {
        val state = PhoneCallState(true, "c1", "+13035550142", "Alex", 5L, "Pixel 9 Pro", updatedAtMillis = 100_000L)
        assertTrue(state.isFresh(100_000L + PhoneCallState.STALE_AFTER_MS))
        assertFalse(state.isFresh(100_000L + PhoneCallState.STALE_AFTER_MS + 1))
        // The phone republishes well within the stale time.
        assertTrue(PhoneCallState.REPUBLISH_MS * 2 < PhoneCallState.STALE_AFTER_MS)
        // An older phone sends no time: kept.
        assertTrue(state.copy(updatedAtMillis = null).isFresh(Long.MAX_VALUE))
    }

    @Test
    fun settingsRoundTripAndBlankIsSystem() {
        assertEquals(PhoneSettings("de"), PhoneSettings.fromBytes(PhoneSettings("de").toBytes()))
        assertEquals(PhoneSettings(null), PhoneSettings.fromBytes(PhoneSettings(null).toBytes()))
        assertEquals(PhoneSettings(null), PhoneSettings.fromBytes("""{"language":""}""".toByteArray()))
        assertNull(PhoneSettings.fromBytes("[]".toByteArray()))
    }
}
