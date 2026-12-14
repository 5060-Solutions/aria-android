package com.solutions5060.aria.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.MobileException

class EndedBeforeOfferTest {
    @Test
    fun theCoresEndedBeforeOfferFailureIsRecognized() {
        // As uniffi lifts it: the error's Display text.
        assertTrue(EndedBeforeOffer.matches(MobileException.CallFailed("Call failed: the call ended before its offer was fetched")))
    }

    @Test
    fun anyOtherFailureIsNot() {
        assertFalse(EndedBeforeOffer.matches(MobileException.CallFailed("Call failed: no call offer (HTTP 404 Not Found)")))
        assertFalse(EndedBeforeOffer.matches(MobileException.GatewayException("the call ended before its offer was fetched")))
        assertFalse(EndedBeforeOffer.matches(IllegalStateException("Not connected")))
    }
}
