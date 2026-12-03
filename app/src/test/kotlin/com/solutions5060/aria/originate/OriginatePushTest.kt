package com.solutions5060.aria.originate

import com.solutions5060.aria.call.EndReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OriginatePushTest {

    private fun push(id: String? = "c1", to: String? = "+15550100") =
        OriginatePush.from(listOfNotNull(id?.let { "originateId" to it }, to?.let { "originateTo" to it }).toMap())

    @Test
    fun readsBothFields() {
        assertEquals(OriginatePush("c1", "+15550100"), push())
        assertEquals("*67#", push(to = "*67#")!!.to)
    }

    @Test
    fun needsBothFields() {
        assertNull(push(id = null))
        assertNull(push(to = null))
        assertNull(push(id = " ", to = "5"))
        assertNull(push(to = ""))
    }

    @Test
    fun refusesADestinationThatIsNotDialCharacters() {
        assertNull(push(to = "sip:evil@host"))
        assertNull(push(to = "555+0100"))
        assertNull(push(to = "5550100;x"))
        assertNull(push(to = "1".repeat(OriginatePush.MAX_TO_LENGTH + 1)))
    }

    @Test
    fun anUnansweredOrDeclinedOriginatedRingIsAFailedCall() {
        assertEquals(EndReason.FAILED, OriginateCall.historyReason(EndReason.MISSED, true))
        assertEquals(EndReason.FAILED, OriginateCall.historyReason(EndReason.REJECTED, true))
        assertEquals(EndReason.MISSED, OriginateCall.historyReason(EndReason.MISSED, false))
        assertEquals(EndReason.REMOTE_HANGUP, OriginateCall.historyReason(EndReason.REMOTE_HANGUP, true))
    }
}
