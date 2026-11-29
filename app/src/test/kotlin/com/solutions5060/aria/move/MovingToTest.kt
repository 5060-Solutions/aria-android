package com.solutions5060.aria.move

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovingToTest {

    @Test
    fun theStatusBelongsToTheCallThatIsMovingAndNoOtherCall() {
        val moving = MovingTo("+1 (555) 010-0100", "Desk phone")
        assertTrue(moving.appliesTo("sip:15550100100@pbx"))
        assertFalse(moving.appliesTo("sip:15550100200@pbx"))
    }

    @Test
    fun aMoveWithNoNumberAppliesToTheCallOnScreen() {
        assertTrue(MovingTo(null, "Desk phone").appliesTo("sip:anyone@pbx"))
    }
}
