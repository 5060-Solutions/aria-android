package com.solutions5060.aria.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.aria_mobile.CallState

class RequireEncryptionTest {

    @Test
    fun offByDefaultNeverEndsACall() {
        for (state in CallState.entries) {
            assertFalse(RequireEncryption.mustEnd(false, state, false))
        }
    }

    @Test
    fun aConnectedCallWithPlainMediaMustEnd() {
        assertTrue(RequireEncryption.mustEnd(true, CallState.CONNECTED, false))
    }

    @Test
    fun aHeldCallThatLostEncryptionMustEnd() {
        assertTrue(RequireEncryption.mustEnd(true, CallState.ON_HOLD, false))
    }

    @Test
    fun anEncryptedCallIsLeftAlone() {
        assertFalse(RequireEncryption.mustEnd(true, CallState.CONNECTED, true))
        assertFalse(RequireEncryption.mustEnd(true, CallState.ON_HOLD, true))
    }

    @Test
    fun beforeConnectNothingHasBeenNegotiatedSoNothingEnds() {
        // The core says encrypted = false until Connected; that is "not yet", not "plain".
        for (state in CallState.entries.filter { it != CallState.CONNECTED && it != CallState.ON_HOLD }) {
            assertFalse(state.name, RequireEncryption.mustEnd(true, state, false))
        }
    }
}
