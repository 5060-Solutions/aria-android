package com.solutions5060.aria.wear.call

import com.solutions5060.aria.wear.R
import org.junit.Assert.assertEquals
import org.junit.Test

class MissedNoticeTest {

    @Test
    fun aRingTurnedAwayBusySaysItCameWhileOnAnotherCall() {
        assertEquals(R.string.wear_missed_while_on_another_call, IncomingCallNotification.missedTitle(onAnotherCall = true))
    }

    @Test
    fun aRingThatEndedUnansweredIsAPlainMissedCall() {
        assertEquals(R.string.wear_missed_call, IncomingCallNotification.missedTitle(onAnotherCall = false))
    }
}
